# Приём TS из ffmpeg (stdin): пишет файл и журнал прихода каждого PES: стенное время, pid, тип, pts(90k), ключевой.
import sys, time
out = open(sys.argv[1], 'wb'); log = open(sys.argv[2], 'w')
inp = sys.stdin.buffer
pmt_pids = set(); types = {}
buf = b''
def pts_of(p):
    return ((p[0] >> 1) & 7) << 30 | p[1] << 22 | (p[2] >> 1) << 15 | p[3] << 7 | p[4] >> 1
while True:
    chunk = inp.read(188 * 7)
    if not chunk: break
    now = time.time()
    out.write(chunk)
    buf += chunk
    while len(buf) >= 188:
        pk, buf = buf[:188], buf[188:]
        if pk[0] != 0x47: continue
        pusi = pk[1] & 0x40; pid = ((pk[1] & 0x1f) << 8) | pk[2]; afc = (pk[3] >> 4) & 3
        off = 4
        if afc & 2: off += 1 + pk[4]
        if not (afc & 1) or off >= 188: continue
        pl = pk[off:]
        if pid == 0 and pusi:
            p = pl[1 + pl[0]:]; n = ((p[1] & 0xf) << 8) | p[2]
            i = 8
            while i < 3 + n - 4:
                prog = (p[i] << 8) | p[i+1]; ppid = ((p[i+2] & 0x1f) << 8) | p[i+3]
                if prog: pmt_pids.add(ppid)
                i += 4
        elif pid in pmt_pids and pusi:
            p = pl[1 + pl[0]:]; n = ((p[1] & 0xf) << 8) | p[2]
            pil = ((p[10] & 0xf) << 8) | p[11]; i = 12 + pil
            while i < 3 + n - 4:
                st = p[i]; epid = ((p[i+1] & 0x1f) << 8) | p[i+2]; esl = ((p[i+3] & 0xf) << 8) | p[i+4]
                types[epid] = st; i += 5 + esl
        elif pid in types and pusi and pl[:3] == b'\x00\x00\x01':
            flags = pl[7]
            pts = pts_of(pl[9:14]) if flags & 0x80 else -1
            st = types[pid]
            kind = 'v' if st in (0x1b, 0x24) else 'a'
            key = 0
            if kind == 'v':
                body = pl[9 + pl[8]:]
                # ключевой: в начале есть VPS (HEVC, nal 32) или SPS (AVC, nal 7)
                key = 1 if (b'\x00\x00\x01\x40' in body[:120] or b'\x00\x00\x01\x67' in body[:120]) else 0
            log.write(f"{now:.3f} {kind} {pts} {key}\n")
    log.flush()
