# Запись программы OBS: чёрное, повтор кадра (стоп-кадр), где картинка на холсте, тишина звука. $1 — файл mkv
import sys, av, numpy as np
c = av.open(sys.argv[1]); vs = c.streams.video[0]
rows = []; prev = None
for f in c.decode(vs):
    g = f.to_ndarray(format='gray').astype(np.int16)
    t = float(f.pts * f.time_base)
    diff = float(np.abs(g - prev).mean()) if prev is not None else 99
    lit = g > 20
    cols = np.where(lit.mean(0) > 0.05)[0]; rws = np.where(lit.mean(1) > 0.05)[0]
    box = (int(cols[-1] - cols[0] + 1), int(rws[-1] - rws[0] + 1)) if len(cols) and len(rws) else (0, 0)
    rows.append((t, float(g.mean()), diff, box)); prev = g
c.close()
H = rows[0] and len(rows)
def runs(pred, n=1):
    out, s = [], None
    for i in range(len(rows)):
        if pred(i): s = i if s is None else s
        else:
            if s is not None and i - s >= n: out.append((rows[s][0], rows[i-1][0], i - s))
            s = None
    if s is not None and len(rows) - s >= n: out.append((rows[s][0], rows[-1][0], len(rows) - s))
    return out
print(f'кадров {len(rows)}, {rows[0][0]:.2f}–{rows[-1][0]:.2f} с, разница кадров медиана {sorted(r[2] for r in rows)[len(rows)//2]:.2f}')
for name, rr in (('ЧЁРНОЕ', runs(lambda i: rows[i][1] < 12)), ('ПОВТОР КАДРА 3+', runs(lambda i: rows[i][2] < 0.02, 3))):
    print(f'{name}: {len(rr)} раз, всего {sum(b - a + 1/30 for a, b, n in rr):.2f} с ' + ' '.join(f'[{a:.2f}–{b:.2f}]' for a, b, n in rr))
boxes = []
for t, l, d, b in rows:
    if not boxes or abs(boxes[-1][1][0] - b[0]) > 40 or abs(boxes[-1][1][1] - b[1]) > 40: boxes.append((t, b))
print('картинка на холсте (ширина x высота светлой области):', ' '.join(f'{t:.2f}:{b[0]}x{b[1]}' for t, b in boxes))
c = av.open(sys.argv[1])
if c.streams.audio:
    win = []; 
    for f in c.decode(c.streams.audio[0]):
        a = f.to_ndarray().astype(np.float32); win.append((float(f.pts * f.time_base), float(np.sqrt((a ** 2).mean()))))
    sil = []; s = None
    for i, (t, r) in enumerate(win):
        if r < 1e-4: s = t if s is None else s
        else:
            if s is not None and t - s > 0.1: sil.append((s, t))
            s = None
    print('ТИШИНА >0,1 с:', ' '.join(f'[{a:.2f}–{b:.2f} {b-a:.2f}]' for a, b in sil) or 'нет')
