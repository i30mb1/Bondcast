"""Улучшение картинки живого эфира: SRS -> NVIDIA VSR -> SRS.

Забирает live/<ENHANCE_SOURCE> из SRS по SRT и решает сам (app/plan.py):
- вход 1080p и выше — ничего не делает и ничего не публикует: OBS берёт
  исходный поток, видеокарта свободна. Кадры при этом не декодируются — только
  ключевые, чтобы заметить, что телефон опустил разрешение;
- вход меньше — увеличивает до 1080p (или до цели эксперта) режимом HIGH,
  кодирует NVENC и публикует live/<ENHANCE_OUTPUT>. Звук идёт копией с исходными
  метками времени — картинка и звук не разъезжаются.

Смена разрешения посреди эфира не рвёт выход: размер выхода тот же, меняется
только маршрут кадра (новый объект VSR, растягивание или просто перекодирование).
Когда улучшать стало нечего, выход ещё HOLD_SEC живёт — панель за это время
возвращает OBS на исходный поток, — и только потом закрывается.

Состояние — строки STATE (сразу при смене) и STATS (раз в 5 с), их читает панель.

Обратно публикуем по RTMP, а не по SRT: приём SRT у SRS держит пол задержки
recvlatency (см. srs/srs.conf) — это полторы секунды сверху ни за что, ведь
воркер и SRS на одной машине. OBS всё равно смотрит HTTP-FLV.

Падение любого звена (телефон пропал, SRS перезапустился) — не выход из
процесса: сессия закрывается и через секунду начинается заново. Панель
пересоздаёт контейнер только при смене стрима/настроек эксперта.
"""

import io
import logging
import os
import queue
import signal
import subprocess
import sys
import threading
import time
from fractions import Fraction

import av
import cupy as cp
import nvvfx

from .colors import BT601, BT709, rgb_to_nv12, yuv420_to_rgb
from .plan import SOURCE_GAP_SEC, Planner, goal_short, worker_behind

logging.basicConfig(level=logging.INFO, format='%(asctime)s %(levelname)s %(message)s', stream=sys.stdout)
log = logging.getLogger('enhance')

SOURCE = os.environ['ENHANCE_SOURCE']
OUTPUT = os.environ.get('ENHANCE_OUTPUT', f'{SOURCE}_enh')
# auto — 1080p; 1440 / 2160 — цель эксперта. Старые значения (same, 1080) — как auto.
# ENHANCE_STYLE, ENHANCE_STRENGTH, ENHANCE_CLEAN, ENHANCE_PRECLEAN от старой панели
# молча не читаем: очистка и «резкий» режим картинке вредили (см. app/plan.py).
TARGET = os.environ.get('ENHANCE_TARGET', 'auto')
GOAL = goal_short(TARGET)
# Плавность: между каждой парой кадров дорисовывается промежуточный, частота
# кадров на выходе вдвое выше (24 -> 48, 30 -> 60).
SMOOTH = os.environ.get('ENHANCE_SMOOTH', '0') == '1'
# Пауза между кадрами дольше этой — кадры потерялись или эфир замер: дорисовывать
# «середину» между далёкими кадрами нельзя, выйдет каша.
SMOOTH_MAX_GAP_SEC = 0.1
SRT_IN = os.environ.get('ENHANCE_SRT', 'srs:10080')
RTMP_OUT = os.environ.get('ENHANCE_RTMP', 'srs:1935')
# Нет пакетов дольше этого — считаем, что источник пропал, и переподключаемся.
STALL_SEC = 5.0
STATS_EVERY_SEC = 5.0

Q = nvvfx.VideoSuperRes.QualityLevel


def open_vsr(iw, ih, ow, oh):
    """Увеличение режимом HIGH, сила 1 — единственное, что по замерам помогает.

    Замер на живом эфире (720p HEVC ~1 Мбит -> 1080p, RTX 4070 Ti): 2,2–2,4 мс на
    кадр, +2…+3,5 VMAF NEG к растягиванию в OBS. Не загрузился (нет видеопамяти) —
    исключение, воркер отдаёт исходный поток.
    """
    sr = nvvfx.VideoSuperRes(quality=Q.HIGH, strength=1.0, device=0)
    sr.output_width = ow
    sr.output_height = oh
    try:
        sr.load()
    except Exception:
        sr.close()
        raise
    return sr


def open_framegen(w, h):
    """Генератор промежуточных кадров под размер ВХОДА или None, если не завёлся.

    Дорисовываем до увеличения, а не после: кадр для генератора тогда меньше,
    и на 4K плавность стоит столько же, сколько на 1080p.

    Режим LOW, хотя есть MEDIUM и HIGH. Замер на RTX 4070 Ti, 720p, вперемешку
    с апскейлом, как в эфире: LOW — 1 мс на кадр, худший кадр 2.3 мс. MEDIUM в
    среднем 2.5 мс, но срывается: отдельные кадры по 70-250 мс, а в живом
    воркере держался на 20+ мс и эфир начинал отставать. HIGH — 15 мс. На глаз
    дорисованные кадры LOW и MEDIUM на этой записи не различались.

    Плавность — приятная добавка, а не основа: не загрузилась (старая карта,
    нехватка памяти) — эфир идёт дальше без неё.
    """
    FG = nvvfx.VideoFrameGeneration
    try:
        fg = FG(mode=FG.Mode.LOW, device=0)
        fg.input_width = w
        fg.input_height = h
        fg.load()
        return fg
    except Exception as e:  # noqa: BLE001
        log.warning('плавность не включилась (%s) — продолжаю без неё', e)
        return None


# Коды AVColorSpace: 1 — BT.709, 5/6 — варианты BT.601.
_COLORSPACE_601 = (5, 6)
_COLORSPACE_709 = (1,)


def pick_matrix(frame):
    cs = int(getattr(frame, 'colorspace', 2) or 2)
    if cs in _COLORSPACE_709:
        return BT709
    if cs in _COLORSPACE_601:
        return BT601
    return BT709 if frame.height >= 720 or frame.width >= 1280 else BT601


def pick_fps(vin):
    # После ремукса TS через ffmpeg average_rate бывает равен тактам таймбазы
    # (90000) — с таким gop_size ключевых кадров не было бы вовсе. Берём первое
    # правдоподобное значение.
    for rate in (vin.average_rate, vin.guessed_rate, vin.base_rate):
        if rate and 1 <= float(rate) <= 120:
            return Fraction(rate)
    return Fraction(30)


def spawn_input():
    url = f'srt://{SRT_IN}?streamid=#!::r=live/{SOURCE},m=request&latency=120000&connect_timeout=3000'
    cmd = [
        'ffmpeg', '-hide_banner', '-nostdin', '-loglevel', 'error',
        '-fflags', 'nobuffer', '-probesize', '500000', '-analyzeduration', '500000',
        '-i', url,
        '-map', '0:v:0', '-map', '0:a:0?', '-c', 'copy',
        '-f', 'mpegts', '-muxdelay', '0', '-muxpreload', '0', '-flush_packets', '1', 'pipe:1',
    ]
    return subprocess.Popen(cmd, stdout=subprocess.PIPE, stdin=subprocess.DEVNULL)


def spawn_output(audio_codec):
    # AAC копируем как есть (ffmpeg сам переупакует ADTS для FLV); всё остальное
    # FLV не возьмёт — перекодируем в AAC.
    audio_args = ['-c:a', 'copy'] if audio_codec in (None, 'aac') else ['-c:a', 'aac', '-b:a', '192k']
    cmd = [
        'ffmpeg', '-hide_banner', '-nostdin', '-loglevel', 'error',
        # Пробинг заканчивается, как только у всех дорожек есть параметры (это
        # первые же миллисекунды), а лимиты — только потолок. Маленький потолок
        # ломал старт на 1440p/4K: 40 Мбит видео забивали его раньше, чем
        # приходил первый кадр звука, и FLV не открывался («sample rate not set»).
        '-fflags', 'nobuffer', '-probesize', '20000000', '-analyzeduration', '2000000',
        '-f', 'mpegts', '-i', 'pipe:0',
        '-map', '0', '-c:v', 'copy', *audio_args,
        '-f', 'flv', '-flvflags', 'no_duration_filesize', f'rtmp://{RTMP_OUT}/live/{OUTPUT}',
    ]
    return subprocess.Popen(cmd, stdin=subprocess.PIPE)


def stop_proc(proc):
    if proc is None:
        return
    try:
        if proc.stdin:
            proc.stdin.close()
    except Exception:
        pass
    try:
        proc.terminate()
        proc.wait(timeout=2)
    except Exception:
        proc.kill()


def close_quietly(obj):
    try:
        if obj is not None:
            obj.close()
    except Exception:
        pass


_last_state = None


def log_state(state, in_size=(0, 0), out_size=None):
    """Строка STATE для панели — только когда что-то поменялось."""
    global _last_state
    key = (state, in_size, out_size)
    if key != _last_state:
        _last_state = key
        log.info('STATE state=%s in=%dx%d out=%dx%d', state, *in_size, *(out_size or (0, 0)))


class Output:
    """Улучшенный поток в SRS: NVENC + мукс в своём потоке, ffmpeg шлёт по RTMP.

    Живёт дольше одного разрешения входа: пока он открыт, OBS смотрит его без
    переподключений. Кодер и мукс — третьей ступенью конвейера: иначе основной
    поток ждал бы кодировщик после каждого кадра (на 60 к/с 1080p->1440p
    упиралось в ~56 к/с, 4K — в ~39). Выходной контейнер трогает только этот
    поток, поэтому звук идёт сюда же, в общей очереди с картинкой.
    """

    def __init__(self, ow, oh, fps, time_base, ain):
        self.ow, self.oh = ow, oh
        self.error = None
        self.dst = spawn_output(ain.codec_context.name if ain else None)
        self.out = av.open(io.FileIO(self.dst.stdin.fileno(), 'wb', closefd=False), 'w', format='mpegts')
        self.vout = self.out.add_stream('h264_nvenc', rate=fps)
        cc = self.vout.codec_context
        cc.width = ow
        cc.height = oh
        cc.pix_fmt = 'nv12'
        cc.time_base = time_base
        cc.framerate = fps
        # Ключевой кадр раз в секунду: OBS, переключённый на этот поток посреди
        # эфира, получит картинку максимум через секунду (gop_cache в SRS).
        cc.gop_size = max(1, int(round(float(fps))))
        cc.max_b_frames = 0
        # Это локальный хоп (до OBS на этой же машине) — полосу не экономим,
        # иначе потеряем то, что только что вытащили из картинки.
        cc.bit_rate = 40_000_000 if max(ow, oh) <= 1920 else 80_000_000
        cc.options = {
            'preset': 'p4', 'tune': 'll', 'rc': 'vbr', 'cq': '19', 'bf': '0',
            'zerolatency': '1', 'delay': '0', 'maxrate': str(cc.bit_rate * 2),
        }
        cc.color_primaries = 1  # BT.709 — колоры считаем в colors.py именно в ней
        cc.color_trc = 1
        cc.colorspace = 1
        cc.color_range = 1  # ограниченный (tv)
        self.aout = self.out.add_stream_from_template(ain) if ain is not None else None
        self.last_vpts = None
        self.last_adts = None
        self.q = queue.Queue(maxsize=4)
        self.thread = threading.Thread(target=self._run, daemon=True)
        self.thread.start()

    def _run(self):
        key_type = av.video.frame.PictureType.I
        while True:
            item = self.q.get()
            if item is None:
                return
            kind, payload = item
            try:
                if kind == 'a':
                    self.out.mux(payload)
                    continue
                nv12, pts, time_base, key, due = payload
                # Плавность: настоящий кадр приходит вместе с дорисованным
                # перед ним — придерживаем его на полкадра, иначе зритель
                # получал бы кадры парами, и плавности бы не было.
                if due is not None:
                    wait = due - time.monotonic()
                    if 0 < wait < SMOOTH_MAX_GAP_SEC:
                        time.sleep(wait)
                out_frame = av.VideoFrame.from_ndarray(nv12, format='nv12')
                out_frame.pts = pts
                out_frame.time_base = time_base
                if key:
                    out_frame.pict_type = key_type
                for out_packet in self.vout.encode(out_frame):
                    self.out.mux(out_packet)
            except (av.error.FFmpegError, ValueError):
                pass  # одиночный битый пакет/метка — не повод рвать эфир
            except Exception as e:  # noqa: BLE001 — выход умер (сломанная труба)
                self.error = e
                return

    def put(self, item):
        while True:
            if self.error is not None:
                raise self.error
            try:
                self.q.put(item, timeout=0.5)
                return
            except queue.Full:
                continue

    def audio(self, packet):
        if self.aout is None:
            return
        if self.last_adts is not None and packet.dts <= self.last_adts:
            return
        self.last_adts = packet.dts
        packet.stream = self.aout
        self.put(('a', packet))

    def close(self):
        try:
            self.q.put(None, timeout=2)
        except queue.Full:
            pass
        self.thread.join(timeout=3)
        if not self.thread.is_alive():
            try:
                for out_packet in self.vout.encode(None):
                    self.out.mux(out_packet)
            except Exception:
                pass
        close_quietly(self.out)
        stop_proc(self.dst)


class Session:
    """Одна непрерывная сессия: от подключения к источнику до его пропажи."""

    def __init__(self, planner):
        self.planner = planner
        self.src = None
        self.inp = None
        self.output = None
        self.vsr = {}       # (вход, выход) -> VideoSuperRes; при смене входа старые закрываем
        self.fg = None      # (размер, генератор) — плавность под текущий вход
        self.fps = Fraction(30)
        self.last_packet_at = time.monotonic()
        self.idle_at = time.monotonic()  # когда основной поток последний раз ждал вход
        self.closed = False
        self.last = (None, None, None)  # прошлый кадр для плавности, его метка, время следующего ключевого

    def watchdog(self):
        # ffmpeg на входе может висеть на мёртвом SRT-сокете дольше, чем нам
        # нужно — убиваем его, чтобы demux() получил EOF и сессия закрылась.
        while not self.closed:
            time.sleep(1)
            if time.monotonic() - self.last_packet_at > STALL_SEC and self.src and self.src.poll() is None:
                log.warning('источник молчит %d с — переподключаюсь', STALL_SEC)
                self.src.kill()
                return

    def note_state(self, in_size):
        if self.planner.state is None:
            return  # первого кадра ещё не было
        out = self.output
        log_state(self.planner.state, in_size, (out.ow, out.oh) if out else None)

    def effect(self, in_size, out_size):
        key = (in_size, out_size)
        sr = self.vsr.get(key)
        if sr is None:
            # Вход сменился — прежний объект больше не нужен, видеопамять отдаём.
            for old in self.vsr.values():
                close_quietly(old)
            self.vsr = {}
            sr = open_vsr(*in_size, *out_size)
            self.vsr[key] = sr
            log.info('VSR HIGH %dx%d -> %dx%d', *in_size, *out_size)
        return sr

    def framegen(self, in_size):
        if not SMOOTH or float(self.fps) >= 50:
            return None
        if self.fg is None or self.fg[0] != in_size:
            if self.fg is not None:
                close_quietly(self.fg[1])
            self.fg = (in_size, open_framegen(*in_size))
        return self.fg[1]

    def open_output(self, out_size, in_size):
        self.close_output()
        fps = self.fps
        # Плавность пробуем до открытия: не завелась — выход с частотой входа.
        if self.framegen(in_size) is not None:
            fps *= 2
        self.output = Output(*out_size, fps, self.vin.time_base, self.ain)
        log.info('READY вход %dx%d -> выход %dx%d, %.2f к/с', *in_size, *out_size, float(fps))

    def close_output(self):
        if self.output is not None:
            self.output.close()
            self.output = None
            log.info('выход закрыт — OBS смотрит исходный поток')
        self.free_gpu()

    def free_gpu(self):
        # Улучшать нечего — видеопамять отдаём игре и OBS: модели VSR и плавности
        # закрываем, кэш CuPy чистим. Понадобятся снова — загрузка ~0,5 с.
        for effect in self.vsr.values():
            close_quietly(effect)
        self.vsr = {}
        if self.fg is not None:
            close_quietly(self.fg[1])
            self.fg = None
        cp.get_default_memory_pool().free_all_blocks()

    def run_vsr(self, sr, rgb):
        result = sr.run(rgb)
        # RGB8-путь SDK может дописывать выход на нулевом потоке — ждём его
        # явно, прежде чем читать буфер (так советует документация DLPack).
        cp.cuda.runtime.deviceSynchronize()
        return cp.from_dlpack(result.image)

    def decoded(self, demux_streams):
        """Демукс и декод — в отдельном потоке, обработка — в основном.

        Пока видеокарта и NVENC заняты кадром N, процессор уже декодирует N+1:
        при последовательной работе 1080p->4K стоил 26 мс на кадр и не влезал
        в 60 к/с (16.7 мс). Очередь короткая — если не успеваем, декодер
        притормаживает, и это честно видно в lag_ms, а не копится в памяти.
        Звук идёт через ту же очередь, чтобы не перемешать порядок с картинкой.

        Когда улучшать нечего, декодируем только ключевые кадры — отдельным
        однопоточным декодером, без задержки: разрешение меняется только на них,
        и этого хватает, чтобы заметить смену. Решение «декодировать всё» тоже
        принимается только на ключевом кадре — опорные кадры не теряются.
        """
        q = queue.Queue(maxsize=8)
        vin = self.vin
        probe = av.CodecContext.create(vin.codec_context.name, 'r')
        probe.thread_count = 1  # без покадровых потоков: кадр выходит сразу, а не следующим пакетом
        if vin.codec_context.extradata:
            probe.extradata = vin.codec_context.extradata

        # Сессию могут бросить посреди потока — тогда читателя никто не ждёт, и
        # вечный q.put() оставил бы висеть поток.
        def put(item):
            while not self.closed:
                try:
                    q.put(item, timeout=0.5)
                    return True
                except queue.Full:
                    continue
            return False

        def reader():
            decode_all = False
            # Разрыв считаем только по ожиданию источника: время, пока reader сам
            # стоял в очереди (воркер не успевал) или декодировал, — не в счёт.
            waited_from = time.monotonic()
            gap = False
            try:
                for packet in self.inp.demux(*demux_streams):
                    self.last_packet_at = time.monotonic()
                    if self.last_packet_at - waited_from > SOURCE_GAP_SEC:
                        gap = True
                    if packet.dts is None:
                        waited_from = time.monotonic()
                        continue
                    if packet.stream.type == 'audio':
                        if not put(('a', packet)):
                            return
                        waited_from = time.monotonic()
                        continue
                    if packet.is_keyframe:
                        size = None
                        try:
                            for f in probe.decode(packet):
                                size = (f.width, f.height)
                        except av.error.FFmpegError:
                            pass
                        if size is not None:
                            want = self.planner.wants_frames(size, time.monotonic(), float(self.fps))
                            if decode_all and not want:
                                vin.codec_context.flush_buffers()
                            decode_all = want
                            if not decode_all and not put(('k', size)):
                                return
                    if decode_all:
                        for frame in packet.decode():
                            if not put(('v', (frame, gap))):
                                return
                            gap = False
                    waited_from = time.monotonic()
            except Exception as e:  # noqa: BLE001 — передаём в основной поток
                put(('err', e))
            finally:
                put(('end', None))

        threading.Thread(target=reader, daemon=True).start()
        while True:
            try:
                kind, item = q.get_nowait()
            except queue.Empty:
                # Воркер ждёт вход — значит, успевает: отставание, если оно есть, не его.
                self.idle_at = time.monotonic()
                kind, item = q.get()
            if kind == 'end':
                return
            if kind == 'err':
                raise item
            yield kind, item

    def run(self):
        self.src = spawn_input()
        threading.Thread(target=self.watchdog, daemon=True).start()
        self.inp = av.open(io.FileIO(self.src.stdout.fileno(), 'rb', closefd=False), format='mpegts',
                           options={'fflags': 'nobuffer', 'probesize': '500000', 'analyzeduration': '500000'})
        vin = self.vin = self.inp.streams.video[0]
        ain = self.ain = self.inp.streams.audio[0] if self.inp.streams.audio else None
        # Покадровые потоки декодера дают задержку в (потоки-1) кадров — два
        # потока = один лишний кадр, а 1080p HEVC в один поток на CPU успевает.
        vin.codec_context.thread_type = 'FRAME'
        vin.codec_context.thread_count = 2
        self.fps = pick_fps(vin)
        planner = self.planner
        time_base = vin.time_base

        in_size = (0, 0)
        last_vpts = None
        stats_at = time.monotonic()
        frames = frames_out = 0
        gpu_time = loop_time = 0.0
        prev_rgb = prev_pts = None
        clock0 = None
        lag_ms = 0.0
        min_lag_ms = None
        next_key_sec = None
        route = None

        demux_streams = [vin] + ([ain] if ain else [])
        for kind, item in self.decoded(demux_streams):
            now = time.monotonic()
            if kind == 'a':
                if self.output is not None:
                    self.output.audio(item)
            elif kind == 'k':
                # Улучшать нечего — только узнаём, что сейчас шлёт телефон.
                in_size = item
                planner.idle(in_size, now)
            else:
                frame, source_gap = item
                t_start = now
                if source_gap:
                    # Источник молчал и теперь догоняет — его отставание не наше.
                    clock0 = None
                    min_lag_ms = None
                in_size = (frame.width, frame.height)
                _, route, op = planner.on_frame(in_size, now, float(self.fps))
                if op is not None:
                    if op[0] == 'open':
                        self.open_output(op[1], in_size)
                        clock0 = None
                        min_lag_ms = None
                        lag_ms = 0.0
                        prev_rgb = prev_pts = next_key_sec = None
                    else:
                        self.close_output()
                if route is not None and self.output is not None and frame.pts is not None \
                        and (last_vpts is None or frame.pts > last_vpts):
                    last_vpts = frame.pts
                    t_gpu = time.monotonic()
                    frames_out += self.process(frame, route, prev_rgb, prev_pts, next_key_sec)
                    gpu_time += time.monotonic() - t_gpu
                    prev_rgb, prev_pts, next_key_sec = self.last
                    now = time.monotonic()
                    loop_time += now - t_start
                    frames += 1
                    # Отставание = сколько реального времени прошло минус сколько
                    # прошло по меткам потока, от лучшего момента (на старте ffmpeg
                    # отдаёт пачку накопленного при пробинге — это не отставание).
                    media_sec = float(frame.pts * time_base)
                    if clock0 is None:
                        clock0 = (now, media_sec)
                    raw_lag = ((now - clock0[0]) - (media_sec - clock0[1])) * 1000
                    min_lag_ms = raw_lag if min_lag_ms is None else min(min_lag_ms, raw_lag)
                    lag_ms = raw_lag - min_lag_ms
                    if planner.state == 'enhance' and worker_behind(lag_ms, now - self.idle_at):
                        log.warning('не успеваю: отстаю на %.1f с и %.1f с не ждал вход — отдаю исходный поток',
                                    lag_ms / 1000, now - self.idle_at)
                        planner.mark_slow(now, in_size)

            self.note_state(in_size)
            if now - stats_at >= STATS_EVERY_SEC:
                elapsed = now - stats_at
                out = self.output
                # fps — кадры на выходе (с плавностью их вдвое больше, чем пришло);
                # gpu_ms и frame_ms — на один пришедший кадр, это и есть бюджет.
                log.info('STATS state=%s fps=%.1f in=%dx%d out=%dx%d mode=%s gpu_ms=%.1f frame_ms=%.1f lag_ms=%.0f',
                         planner.state, frames_out / elapsed, *in_size, *((out.ow, out.oh) if out else (0, 0)),
                         (route or 'none') if out else 'none',
                         gpu_time / frames * 1000 if frames else 0.0,
                         loop_time / frames * 1000 if frames else 0.0, lag_ms if out else 0)
                stats_at = now
                frames = frames_out = 0
                gpu_time = loop_time = 0.0

    def process(self, frame, route, prev_rgb, prev_pts, next_key_sec):
        """Кадр в выход по маршруту; возвращает, сколько кадров ушло (с плавностью — два).

        Прошлый кадр для плавности и время следующего ключевого кладёт в self.last.
        """
        out = self.output
        ow, oh = out.ow, out.oh
        time_base = self.vin.time_base
        in_size = (frame.width, frame.height)
        if route == 'resize':
            # Передышка: улучшать нечего, но OBS ещё смотрит этот выход. Только
            # растягиваем/сжимаем на процессоре, видеокарту не трогаем.
            frame = frame.reformat(width=ow, height=oh, format='yuv420p', interpolation='BICUBIC')
        fmt = frame.format.name
        full_range = fmt == 'yuvj420p' or int(getattr(frame, 'color_range', 0) or 0) == 2
        matrix = pick_matrix(frame)
        if fmt not in ('yuv420p', 'yuvj420p'):
            frame = frame.reformat(format='yuv420p')
        yuv = cp.asarray(frame.to_ndarray().reshape(-1))
        rgb = yuv420_to_rgb(yuv, frame.width, frame.height, full_range, matrix)

        sr = None
        if route == 'vsr':
            try:
                sr = self.effect(in_size, (ow, oh))
            except Exception as e:  # noqa: BLE001 — нет видеопамяти и т. п.
                log.warning('VSR не загрузился (%s) — видеокарта не тянет, отдаю исходный поток', e)
                self.planner.mark_slow(time.monotonic(), in_size)
                sr = None

        def finish(img):
            if sr is not None:
                img = self.run_vsr(sr, img)
            elif img.shape[1:] != (oh, ow):
                # VSR отвалился посреди кадра — растягиваем этот кадр на процессоре
                # не будем: проще пропустить его, следующий уже пойдёт «передышкой».
                return None
            return rgb_to_nv12(img, ow, oh).get().reshape(oh * 3 // 2, ow)

        sent = 0
        due = None
        fg = self.framegen(in_size) if route in ('vsr', 'copy') and self.planner.state == 'enhance' else None
        if fg is not None and prev_rgb is not None and prev_rgb.shape == rgb.shape:
            # Плавность: дорисованный кадр встаёт ровно посередине между прошлым
            # и этим — по меткам потока, поэтому со звуком ничего не разъезжается.
            gap = frame.pts - prev_pts
            gap_sec = float(gap * time_base)
            if gap >= 2 and gap_sec <= SMOOTH_MAX_GAP_SEC:
                middle = fg.run(prev_rgb, rgb, frame_index=1)
                cp.cuda.runtime.deviceSynchronize()
                mid = finish(cp.from_dlpack(middle.image))
                if mid is not None:
                    out.put(('v', (mid, prev_pts + gap // 2, time_base, False, None)))
                    due = time.monotonic() + gap_sec / 2
                    sent += 1

        nv12 = finish(rgb)
        # Ключевой кадр раз в секунду по времени потока — не полагаемся
        # только на gop_size: частота кадров с телефона плавает.
        media_sec = float(frame.pts * time_base)
        key = next_key_sec is None or media_sec >= next_key_sec
        if key:
            next_key_sec = media_sec + 1.0
        if nv12 is not None:
            out.put(('v', (nv12, frame.pts, time_base, key, due)))
            sent += 1
        self.last = (rgb if fg is not None else None, frame.pts, next_key_sec)
        return sent

    def close(self):
        self.closed = True
        self.close_output()
        close_quietly(self.inp)
        stop_proc(self.src)


def main():
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
    log.info('улучшение картинки: live/%s -> live/%s, цель %dp%s, VFX SDK %s',
             SOURCE, OUTPUT, GOAL, ', плавность x2' if SMOOTH else '', nvvfx.get_sdk_version())
    # Планировщик один на весь воркер: «не успевает» помнится и через переподключения.
    planner = Planner(GOAL, SMOOTH)
    while True:
        planner.reset()
        log_state('wait')
        session = Session(planner)
        try:
            session.run()
            log.info('источник закончился — жду его снова')
        except (av.error.InvalidDataError, av.error.EOFError, BrokenPipeError) as e:
            log.info('сессия прервалась (%s) — жду источник снова', e)
        except Exception as e:  # noqa: BLE001 — воркер не должен умирать от одной плохой сессии
            log.exception('сессия упала: %s', e)
        finally:
            session.close()
        time.sleep(1)


if __name__ == '__main__':
    main()
