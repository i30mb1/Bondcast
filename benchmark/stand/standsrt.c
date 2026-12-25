// SRT-концы стенда: "send" повторяет отправку с телефона (SendTimeSrtSink), "recv" — чтение из OBS.
// Вместо видео идут TS-пакеты с номером и временем отправки: потерю и задержку видно точно.
#include <srt/srt.h>
#include <arpa/inet.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define CHUNK 1316
#define FPS 24
#define GOP 48
#define VOICE_PID 1
#define STILL_EVERY 3 // замершую картинку кодер получает 8 раз в секунду
#define I_WEIGHT 6.0 // ключевой кадр во столько раз тяжелее обычного

static int64_t now_ns(void) {
    struct timespec t;
    clock_gettime(CLOCK_REALTIME, &t);
    return t.tv_sec * 1000000000LL + t.tv_nsec;
}

static void sleep_until(int64_t at) {
    int64_t d = at - now_ns();
    if (d <= 0) return;
    struct timespec t = {d / 1000000000LL, d % 1000000000LL};
    nanosleep(&t, NULL);
}

static SRTSOCKET dial_for(const char *host, int port, const char *sid, int latency, int timeout) {
    SRTSOCKET s = srt_create_socket();
    int tt = SRTT_LIVE, payload = CHUNK;
    srt_setsockflag(s, SRTO_TRANSTYPE, &tt, sizeof tt);
    srt_setsockflag(s, SRTO_PAYLOADSIZE, &payload, sizeof payload);
    srt_setsockflag(s, SRTO_LATENCY, &latency, sizeof latency);
    srt_setsockflag(s, SRTO_STREAMID, sid, (int)strlen(sid));
    srt_setsockflag(s, SRTO_CONNTIMEO, &timeout, sizeof timeout);
    struct sockaddr_in a = {0};
    a.sin_family = AF_INET;
    a.sin_port = htons(port);
    inet_pton(AF_INET, host, &a.sin_addr);
    if (srt_connect(s, (struct sockaddr *)&a, sizeof a) == SRT_ERROR) {
        fprintf(stderr, "connect %d: %s\n", port, srt_getlasterror_str());
        srt_close(s);
        return SRT_INVALID_SOCK;
    }
    return s;
}

static SRTSOCKET dial(const char *host, int port, const char *sid, int latency) {
    return dial_for(host, port, sid, latency, 3000);
}

// live host port streamid latencyMs timeoutMs kbps — одна попытка выйти в эфир и поток до обрыва
static int run_live(char **v) {
    SRTSOCKET s = dial_for(v[0], atoi(v[1]), v[2], atoi(v[3]), atoi(v[4]));
    if (s == SRT_INVALID_SOCK) return 1;
    puts("U");
    fflush(stdout);
    unsigned char b[CHUNK];
    memset(b, 0xFF, sizeof b);
    for (int p = 0; p < 7; p++) b[p * 188] = 0x47;
    int64_t step = (int64_t)(CHUNK * 8e6 / atof(v[5]));
    for (int64_t at = now_ns();; at += step) {
        sleep_until(at);
        if (srt_sendmsg2(s, (char *)b, CHUNK, NULL) != SRT_ERROR) continue;
        if (srt_getsockstate(s) != SRTS_CONNECTED) return 2;
    }
}

// Один SRT-пакет из count пакетов TS. pes — номер потока (0xE0 видео, 0xC0 звук), если тут начинается кадр: по нему
// планировщик отличает картинку от голоса. Без него (0) содержимое ни на что не похоже.
static int put(SRTSOCKET s, unsigned char *b, int count, int pid, int pes, uint8_t *cc, uint64_t *seq, int f, long long *handed) {
    for (int p = 0; p < count; p++) {
        unsigned char *t = b + p * 188;
        t[0] = 0x47; t[1] = 0x01; t[2] = pid; t[3] = 0x10 | ((*cc)++ & 15);
        memset(t + 4, 0xFF, 4);
    }
    if (pes) {
        b[1] |= 0x40;
        b[4] = b[5] = 0; b[6] = 1; b[7] = pes;
    }
    int64_t ts = now_ns();
    uint32_t frame = f;
    memcpy(b + 8, "BNDC", 4);
    memcpy(b + 12, seq, 8);
    memcpy(b + 20, &ts, 8);
    memcpy(b + 28, &frame, 4);
    // пакет, кадр, звук ли это, сколько байт
    printf("P %llu %d %d %d\n", (unsigned long long)(*seq)++, f, pid == VOICE_PID, count * 188 + 44);
    if (srt_sendmsg2(s, (char *)b, count * 188, NULL) == SRT_ERROR) {
        fprintf(stderr, "send: %s\n", srt_getlasterror_str());
        return 0;
    }
    *handed += count * 188 + 44;
    return 1;
}

// send host port streamid latencyMs kbps seconds inputbwScale oheadbw
// VOICE=1 — как в приложении: голос отдельными пакетами, а кадр начинается с заголовка видео
static int run_send(char **v) {
    int latency = atoi(v[3]);
    double kbps = atof(v[4]);
    int seconds = atoi(v[5]);
    double scale = atof(v[6]); // 8 — как сейчас в приложении (биты вместо байтов), 1 — по документации
    int oheadbw = atoi(v[7]);
    SRTSOCKET s = SRT_INVALID_SOCK;
    for (int i = 0; i < 5 && s == SRT_INVALID_SOCK; i++) s = dial(v[0], atoi(v[1]), v[2], latency);
    if (s == SRT_INVALID_SOCK) return 1;
    int64_t maxbw = 0, inbw = (int64_t)(kbps * 125 * scale);
    srt_setsockflag(s, SRTO_MAXBW, &maxbw, sizeof maxbw);
    srt_setsockflag(s, SRTO_INPUTBW, &inbw, sizeof inbw);
    srt_setsockflag(s, SRTO_OHEADBW, &oheadbw, sizeof oheadbw);
    fcntl(0, F_SETFL, O_NONBLOCK);

    unsigned char b[CHUNK];
    memset(b, 0xFF, sizeof b);
    uint8_t cc = 0;
    uint64_t seq = 0;
    int64_t start = now_ns();
    double carry = 0;
    int voice = getenv("VOICE") != NULL, thin = 0, still = 0, since_key = GOP;
    double voice_at = 0; // мс от начала
    long long handed = 0; // сколько байт отдали libsrt
    for (int f = 0; f < seconds * FPS; f++) {
        sleep_until(start + f * 1000000000LL / FPS);
        char cmd[128];
        ssize_t n = read(0, cmd, sizeof cmd - 1);
        if (n > 0) {
            cmd[n] = 0;
            // b — битрейт кодера, p — темп для libsrt; их решает код приложения
            char *last = strrchr(cmd, 'b');
            if (last) kbps = atof(last + 1);
            // s — картинка стоит, a — звук сжат сильнее
            last = strrchr(cmd, 's');
            if (last) still = last[1] == '1';
            last = strrchr(cmd, 'a');
            if (last) thin = last[1] == '1';
            last = strrchr(cmd, 'p');
            if (last) {
                inbw = (int64_t)(atof(last + 1) * 125 * scale);
                srt_setsockflag(s, SRTO_INPUTBW, &inbw, sizeof inbw);
            }
        }
        for (; voice && voice_at <= f * 1000.0 / FPS; voice_at += 1024 / 44.1)
            if (!put(s, b, thin ? 1 : 3, VOICE_PID, 0xC0, &cc, &seq, f, &handed)) return 2;
        int idle = still && f % STILL_EVERY;
        int key = voice ? !idle && since_key >= GOP : f % GOP == 0;
        if (!idle) since_key = key ? 1 : since_key + 1;
        double unit = kbps * 125.0 * GOP / FPS / (GOP - 1 + I_WEIGHT);
        carry += unit * (key ? I_WEIGHT : 1);
        int chunks = (int)(carry / CHUNK);
        carry -= (double)chunks * CHUNK;
        if (voice) {
            // кадр режется на пакеты TS целиком, и последний пакет кадра короткий
            carry = 0;
            int left = idle ? 0 : still && !key ? 1 : (int)(unit * (key ? I_WEIGHT : 1) / 184) + 1;
            for (int first = 1; left > 0; left -= 7, first = 0)
                if (!put(s, b, left < 7 ? left : 7, 0, first ? 0xE0 : 0, &cc, &seq, f, &handed)) return 2;
            chunks = 0;
        }
        for (int c = 0; c < chunks; c++)
            if (!put(s, b, 7, 0, 0, &cc, &seq, f, &handed)) return 2;
        if (f % 5 == 0) { // ~5 раз в секунду
            SRT_TRACEBSTATS st;
            srt_bistats(s, &st, 1, 1);
            printf("S %.1f %d %d %d %d %d %.3f %.0f %lld %lld\n", st.msRTT, st.pktSndLossTotal, st.pktRetransTotal,
                   st.pktSndDropTotal, st.msSndBuf, st.pktFlightSize, st.mbpsSendRate, kbps,
                   (long long)st.byteSentUniqueTotal - (long long)st.pktFlightSize * (CHUNK + 44),
                   // подтверждено: отдали, в буфере уже нет и не выброшено — как ConfirmedBytes в приложении
                   handed - (long long)st.byteSndBuf - (long long)st.byteSndDropTotal);
        }
        fflush(stdout);
    }
    sleep_until(now_ns() + (int64_t)(latency + 500) * 1000000LL);
    srt_close(s);
    return 0;
}

// recv host port streamid latencyMs outFile
static int run_recv(char **v) {
    SRTSOCKET s = SRT_INVALID_SOCK;
    for (int i = 0; i < 40 && s == SRT_INVALID_SOCK; i++) {
        s = dial(v[0], atoi(v[1]), v[2], atoi(v[3]));
        if (s == SRT_INVALID_SOCK) usleep(250000);
    }
    if (s == SRT_INVALID_SOCK) return 1;
    FILE *o = fopen(v[4], "w");
    unsigned char b[2048];
    for (;;) {
        int n = srt_recvmsg(s, (char *)b, sizeof b);
        if (n <= 0) break;
        int64_t t = now_ns();
        for (int i = 0; i + 188 <= n; i += 188) {
            if (b[i] != 0x47 || memcmp(b + i + 8, "BNDC", 4)) continue;
            uint64_t seq;
            int64_t ts;
            memcpy(&seq, b + i + 12, 8);
            memcpy(&ts, b + i + 20, 8);
            fprintf(o, "%llu %lld\n", (unsigned long long)seq, (long long)(t - ts));
        }
        fflush(o);
    }
    fclose(o);
    return 0;
}

int main(int c, char **v) {
    srt_startup();
    srt_setloglevel(2);
    if (c >= 10 && !strcmp(v[1], "send")) return run_send(v + 2);
    if (c >= 7 && !strcmp(v[1], "recv")) return run_recv(v + 2);
    if (c >= 8 && !strcmp(v[1], "live")) return run_live(v + 2);
    fprintf(stderr, "send host port sid latency kbps sec scale oheadbw | recv host port sid latency out\n");
    return 64;
}
