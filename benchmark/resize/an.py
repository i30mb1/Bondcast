# Разбор прогона: $1 — папка с rec.ts и arr.txt. Стыки размеров, паузы видео и звука по меткам и по стенным часам.
import sys, subprocess, json, collections
d = sys.argv[1]
arr = [l.split() for l in open(d + '/arr.txt')]
v = [(float(w), int(p), int(k)) for w, kind, p, k in arr if kind == 'v' and int(p) >= 0]
a = [(float(w), int(p)) for w, kind, p, k in arr if kind == 'a' and int(p) >= 0]
out = subprocess.run(['ffprobe', '-v', 'quiet', '-select_streams', 'v', '-show_entries', 'frame=pts,width,height,key_frame', '-of', 'json', d + '/rec.ts'], capture_output=True, text=True).stdout
frames = json.loads(out).get('frames', [])
size = {f['pts']: (f['width'], f['height']) for f in frames if 'pts' in f}
wall = {p: w for w, p, k in v}
key = {p: k for w, p, k in v}
seq = [(p, size[p]) for w, p, k in v if p in size]
print(f"кадров видео {len(v)}, раскодировано {len(seq)}, звука {len(a)}; размеры: {dict(collections.Counter(s for p, s in seq))}")
for i in range(1, len(seq)):
    (p0, s0), (p1, s1) = seq[i - 1], seq[i]
    if s0 != s1:
        print(f"стык {s0[1]}p -> {s1[1]}p: метки {(p1 - p0) / 90:.1f} мс ({p1 - p0} тиков), стенные {1000 * (wall[p1] - wall[p0]):.0f} мс, первый ключевой={key[p1]} (кадр в норме {1000/30:.0f} мс)")
# дыры
vp = sorted(p for w, p, k in v)
gaps = [(vp[i] - vp[i - 1]) / 90 for i in range(1, len(vp))]
print(f"видео: шаг меток медиана {sorted(gaps)[len(gaps)//2]:.1f} мс, больше 70 мс: {[round(g) for g in gaps if g > 70]}")
vw = [w for w, p, k in v]
wg = [1000 * (vw[i] - vw[i - 1]) for i in range(1, len(vw))]
print(f"видео: стенные паузы больше 150 мс: {[round(g) for g in wg if g > 150]}")
ap = [p for w, p in a]
ag = [(ap[i] - ap[i - 1]) / 90 for i in range(1, len(ap))]
print(f"звук: шаг меток медиана {sorted(ag)[len(ag)//2]:.1f} мс, дыры больше 50 мс: {[round(g) for g in ag if g > 50]}, назад: {sum(1 for g in ag if g <= 0)}")
aw = [w for w, p in a]
awg = [1000 * (aw[i] - aw[i - 1]) for i in range(1, len(aw))]
print(f"звук: стенные паузы больше 200 мс: {[round(g) for g in awg if g > 200]}")
