// The dentures of rage.js: two jaws as triangles, seen by everybody from the front only. Too long for a phone, so jaws.mjs writes them into a file.
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
/** The axis both jaws turn around: its depth. */
export const HINGE = -.10
// one jaw is built with the teeth up: tips at y = 0, the base at y = BASE; the upper jaw is its mirror
const RA = .385, RB = .46, BASE = -.315
const LOWER = [.098, .125, .062, .104, .125, .064, .112, .140, .076, .108, .115, .096, .140, .100, .120] // width, height, depth from the middle to the back
const UPPER = [.150, .172, .068, .112, .146, .064, .108, .160, .078, .100, .122, .098, .130, .104, .122]
const POWER = 3.3
function smax(a, b, k) { const h = Math.max(k - Math.abs(a - b), 0) / k; return Math.max(a, b) + h * h * k * .25 }
function smin(a, b, k) { return -smax(-a, -b, k) }

/** @param grid cells on a side of a tooth @param cell step of the net over the gum */
function jawModel(upper, {grid, cell}) {
  const list = upper ? UPPER : LOWER, k = upper ? 1.055 : 1, ra = RA * k, rb = RB * k, N = 80
  const cx = new Float32Array(N + 1), cz = new Float32Array(N + 1), cs = new Float32Array(N + 1)
  for (let i = 0; i <= N; i++) { const a = -1.78 + 3.56 * i / N; cx[i] = ra * Math.sin(a); cz[i] = rb * Math.cos(a); if (i) cs[i] = cs[i - 1] + Math.hypot(cx[i] - cx[i - 1], cz[i] - cz[i - 1]) }
  const middle = cs[N] / 2; for (let i = 0; i <= N; i++) cs[i] -= middle
  const teeth = []
  for (const side of [-1, 1]) { let s = upper ? .004 : .002; for (let i = 0; i < list.length; i += 3) {
    const w = list[i], at = side * (s + w / 2); s += w + .001
    let n = 0; while (n < N - 1 && cs[n + 1] < at) n++; const u = (at - cs[n]) / (cs[n + 1] - cs[n]), x = mix(cx[n], cx[n + 1], u), z = mix(cz[n], cz[n + 1], u), l = Math.hypot(cx[n + 1] - cx[n], cz[n + 1] - cz[n]), tx = (cx[n + 1] - cx[n]) / l, tz = (cz[n + 1] - cz[n]) / l
    teeth.push({s: at, w, h: list[i + 1], d: list[i + 2], kind: i / 3, x, z, tx, tz, nx: -tz, nz: tx, side}) } }
  teeth.sort((a, b) => a.s - b.s); for (const t of teeth) if (t.nx * t.x + t.nz * t.z < 0) { t.nx = -t.nx; t.nz = -t.nz }
  const over = upper ? .020 : 0 // the upper front teeth cover the lower ones
  const lift = t => t.kind < 3 ? over : over * .2
  // profile of a tooth: v from -1 (root) to 1 (tip)
  const wide = (t, v) => (t.kind < 2 ? mix(.80, 1, smooth(-.7, .5, v)) : t.kind === 2 ? mix(.84, 1, smooth(-.7, .1, v)) * mix(1, .80, smooth(.2, 1, v)) : mix(.88, 1, smooth(-.7, .3, v))) * .5 * t.w
  const deep = (t, v) => (t.kind < 3 ? mix(1.10, .56, smooth(-.8, 1, v)) : mix(1, .90, smooth(0, 1, v))) * .5 * t.d
  const root = .06 // hidden in the gum
  function toothPoint(t, a, b, c, o) {
    const r = (Math.abs(a) ** POWER + Math.abs(b) ** POWER + Math.abs(c) ** POWER) ** (-1 / POWER); a *= r; b *= r; c *= r
    const hh = (t.h + root) / 2, X = a * wide(t, b); let y = lift(t) - hh + hh * b, Z = c * deep(t, b) - .16 * X * X / t.w - .010 * smooth(.0, 1, b) * (t.kind < 3 ? 1 : 0) + .006
    if (t.kind >= 3 && b > 0) y -= .022 * smooth(.3, 1, b) * (1 - Math.cos(X / t.w * 12.5) * .5 - Math.cos(Z / t.d * 7) * .5 + .4) * .7 // chewing cusps
    if (t.kind === 2 && b > 0) y -= .16 * Math.abs(X) * b
    o[0] = t.x + t.tx * X + t.nx * Z; o[1] = y; o[2] = t.z + t.tz * X + t.nz * Z }
  function toothField(t, x, y, z) {
    const px = x - t.x, pz = z - t.z, X = px * t.tx + pz * t.tz, Z0 = px * t.nx + pz * t.nz, hh = (t.h + root) / 2, v = (y - lift(t) + hh) / hh, cv = clamp(v, -1, 1), Z = Z0 + .16 * X * X / t.w - .006
    const w = wide(t, cv), d = deep(t, cv); return ((Math.abs(X / w) ** POWER + Math.abs(v) ** POWER + Math.abs(Z / d) ** POWER) ** (1 / POWER) - 1) * Math.min(w, d) }
  const near = [0, 0]
  function along(x, z) { let best = 1e9; for (let i = 0; i < N; i++) { const ex = cx[i + 1] - cx[i], ez = cz[i + 1] - cz[i], u = clamp(((x - cx[i]) * ex + (z - cz[i]) * ez) / (ex * ex + ez * ez), 0, 1), dx = x - cx[i] - ex * u, dz = z - cz[i] - ez * u, d = dx * dx + dz * dz; if (d < best) { best = d; near[0] = mix(cs[i], cs[i + 1], u); near[1] = Math.sqrt(d) * ((dx * ez - dz * ex) < 0 ? 1 : -1) } } }
  const first = teeth[0], last = teeth[teeth.length - 1]
  function gum(x, y, z) {
    along(x, z); const s = near[0], n = near[1]
    let i = 0; while (i < teeth.length - 1 && s > teeth[i].s + teeth[i].w / 2) i++
    const t = teeth[i], e = clamp((s - t.s) / (t.w / 2), -1.6, 1.6), nb = teeth[clamp(i + (e > 0 ? 1 : -1), 0, teeth.length - 1)], ae = Math.min(Math.abs(e), 1)
    const inside = n < 0 ? 1 : 0, h = mix(t.h, nb.h, .5 * ae ** 2.5), line = -h + (inside ? .030 : .046) * ae ** 2.4 - (Math.abs(e) > 1 ? (Math.abs(e) - 1) * .10 : 0)
    const under = line - y, hug = smooth(0, .055, under), bulge = .013 * Math.cos(Math.min(ae, 1) * 1.5708) ** 2 * smooth(.0, .05, under) * (1 - smooth(.09, .17, under))
    const outer = mix(t.d * .52 + .006, .088, hug) + bulge + .010 * smooth(-.24, -.31, y), inner = mix(t.d * .5 + .002, .075, hug)
    let d = smax(n - outer, -inner - n, .03); d = smax(d, y - line, .026); d = smax(d, BASE - y, .07); d = smax(d, -.135 - z, .05)
    const plate = smax(smax(y - (BASE + .055 + .5 * Math.max(.09 + n, 0)), BASE - y, .03), smax(n - .02, -.12 - z, .02), .02) // floor of the jaw
    const wall = smax(smax(Math.abs(z + .085) - .045, Math.abs(x) - .37 * k, .05), smax(y + .035, BASE - y, .05), .05)
    const barrel = smax(Math.hypot(y, z - HINGE) - .062, Math.abs(x) - .345 * k, .04) // the hinge: a roll both jaws share, so nothing shines through behind
    return smin(smin(d, smin(plate, wall, .06), .05), barrel, .035) }
  const all = (x, y, z) => { let d = gum(x, y, z); for (const t of teeth) if (Math.abs(x - t.x) + Math.abs(z - t.z) < .34) d = Math.min(d, toothField(t, x, y, z)); return d }

  const vertices = [], index = [] // x y z nx ny nz ao kind tip cavity
  const flip = upper ? -1 : 1
  function put(x, y, z, nx, ny, nz, kind, tip) {
    let occ = 0, a = .9; for (let i = 1; i <= 5; i++) { const h = .012 * i * i * .55 + .004; occ += Math.max(h - all(x + nx * h, y + ny * h, z + nz * h), 0) / h * a * (kind ? .27 : .40); a *= .78 }
    along(x, z); const cav = smooth(.02, -.05, near[1]) * smooth(.0, -.06, y - .02 + (kind ? 0 : -.0)) + smooth(.0, -.35, nx * x + nz * (z - .1)) * .5
    vertices.push(x, y * flip, z, nx, ny * flip, nz, clamp(1 - occ, .05, 1), kind, tip, clamp(cav, 0, 1)); return vertices.length / 10 - 1 }
  // teeth: a cube blown into a rounded box
  const G = grid, P = [0, 0, 0], Q = [0, 0, 0], R = [0, 0, 0]
  teeth.forEach((t, id) => { for (let face = 0; face < 6; face++) { const base = vertices.length / 10, dirs = (u, v) => { u = Math.tan(u * .7854); v = Math.tan(v * .7854); return face === 0 ? [1, v, -u] : face === 1 ? [-1, v, u] : face === 2 ? [u, 1, -v] : face === 3 ? [u, -1, v] : face === 4 ? [u, v, 1] : [-u, v, -1] }
    if (face === 3) continue
    let sign = 0
    for (let j = 0; j <= G; j++) for (let i = 0; i <= G; i++) { const u = i / G * 2 - 1, v = j / G * 2 - 1, e = .02, d = dirs(u, v), l = Math.hypot(...d); toothPoint(t, d[0], d[1], d[2], P); const d1 = dirs(u + e, v), d2 = dirs(u, v + e); toothPoint(t, ...d1, Q); toothPoint(t, ...d2, R)
      const ax = Q[0] - P[0], ay = Q[1] - P[1], az = Q[2] - P[2], bx = R[0] - P[0], by = R[1] - P[1], bz = R[2] - P[2]; let nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx; const m = Math.hypot(nx, ny, nz) || 1; nx /= m; ny /= m; nz /= m
      if (!sign) sign = nx * (P[0] - t.x) + ny * (P[1] + t.h * .5) + nz * (P[2] - t.z) < 0 ? -1 : 1; nx *= sign; ny *= sign; nz *= sign // one sign for the whole side: the cusps have hollows
      put(P[0], P[1], P[2], nx, ny, nz, 1 + id, clamp((P[1] - lift(t) + t.h) / t.h, 0, 1)) }
    for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) { const a = base + j * (G + 1) + i; index.push(a, a + 1, a + G + 1, a + 1, a + G + 2, a + G + 1) } } })
  // gum: surface nets over the distance field
  const C = cell, x0 = -.56, y0 = -.36, z0 = -.18, nx = Math.ceil(1.122 / C - .01) + 1, ny = Math.ceil(.4455 / C - .01) + 1, nz = Math.ceil(.792 / C - .01) + 1, F = new Float32Array(nx * ny * nz), id = new Int32Array(nx * ny * nz).fill(-1), at = (i, j, l) => (l * ny + j) * nx + i
  for (let l = 0; l < nz; l++) for (let j = 0; j < ny; j++) for (let i = 0; i < nx; i++) F[at(i, j, l)] = gum(x0 + i * C, y0 + j * C, z0 + l * C)
  for (let l = 0; l < nz - 1; l++) for (let j = 0; j < ny - 1; j++) for (let i = 0; i < nx - 1; i++) {
    let sx = 0, sy = 0, sz = 0, n = 0
    for (let a = 0; a < 8; a++) for (let axis = 0; axis < 3; axis++) { if (a >> axis & 1) continue; const b = a | 1 << axis, fa = F[at(i + (a & 1), j + (a >> 1 & 1), l + (a >> 2))], fb = F[at(i + (b & 1), j + (b >> 1 & 1), l + (b >> 2))]; if (fa < 0 === fb < 0) continue
      const u = fa / (fa - fb); sx += (a & 1) + (axis === 0 ? u : 0); sy += (a >> 1 & 1) + (axis === 1 ? u : 0); sz += (a >> 2) + (axis === 2 ? u : 0); n++ }
    if (!n) continue; const x = x0 + (i + sx / n) * C, y = y0 + (j + sy / n) * C, z = z0 + (l + sz / n) * C, e = .008
    let gx = gum(x + e, y, z) - gum(x - e, y, z), gy = gum(x, y + e, z) - gum(x, y - e, z), gz = gum(x, y, z + e) - gum(x, y, z - e); const m = Math.hypot(gx, gy, gz) || 1
    id[at(i, j, l)] = put(x, y, z, gx / m, gy / m, gz / m, 0, clamp((y - BASE) / .3, 0, 1)) }
  for (let l = 1; l < nz - 1; l++) for (let j = 1; j < ny - 1; j++) for (let i = 1; i < nx - 1; i++) { const f = F[at(i, j, l)] < 0
    if (f !== F[at(i + 1, j, l)] < 0) quad(id[at(i, j - 1, l - 1)], id[at(i, j, l - 1)], id[at(i, j, l)], id[at(i, j - 1, l)])
    if (f !== F[at(i, j + 1, l)] < 0) quad(id[at(i - 1, j, l - 1)], id[at(i, j, l - 1)], id[at(i, j, l)], id[at(i - 1, j, l)])
    if (f !== F[at(i, j, l + 1)] < 0) quad(id[at(i - 1, j - 1, l)], id[at(i, j - 1, l)], id[at(i, j, l)], id[at(i - 1, j, l)]) }
  function quad(a, b, c, d) { if (Math.min(a, b, c, d) >= 0) index.push(a, b, c, a, c, d) }
  return {vertices, index, teeth}
}

// ---------------------------------------------------------------- only what can be seen
const SIDE = 900, LENS = 4.2, FIT = .92
/** Turns the head and opens the jaw as far as rage.js does, keeps the triangles that were in front at least once, and their neighbours. */
function seen(jaws) {
  const marks = jaws.map(j => new Uint8Array(j.index.length / 3)), depth = new Float32Array(SIDE * SIDE), owner = new Int32Array(SIDE * SIDE)
  for (const open of [0, .15, .3, .5, .8]) for (const yaw of [-.75, -.5, -.25, 0, .25, .5, .75]) for (const pitch of [-.3, 0, .3]) {
    depth.fill(-9); owner.fill(-1)
    jaws.forEach(({vertices: v, index}, which) => {
      const turn = which ? open * .75 : -open * 1.25, co = Math.cos(turn), si = Math.sin(turn), n = v.length / 10, p = new Float32Array(n * 3)
      for (let i = 0; i < n; i++) {
        const x = v[i * 10], y0 = v[i * 10 + 1], z0 = v[i * 10 + 2] - HINGE, y = y0 * co + z0 * si, z = z0 * co - y0 * si + HINGE - .16
        const X = Math.cos(yaw) * x + Math.sin(yaw) * z, Z0 = Math.cos(yaw) * z - Math.sin(yaw) * x, Y = Math.cos(pitch) * y - Math.sin(pitch) * Z0, Z = Math.cos(pitch) * Z0 + Math.sin(pitch) * y, k = LENS / (LENS - Z) / FIT
        p[i * 3] = (X * k * .5 + .5) * SIDE; p[i * 3 + 1] = (Y * k * .5 + .5) * SIDE; p[i * 3 + 2] = Z
      }
      for (let t = 0; t < index.length; t += 3) {
        const a = index[t] * 3, b = index[t + 1] * 3, c = index[t + 2] * 3, ax = p[a], ay = p[a + 1], bx = p[b], by = p[b + 1], cx = p[c], cy = p[c + 1], area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
        if (Math.abs(area) < 1e-6) continue
        for (let y = Math.max(0, Math.ceil(Math.min(ay, by, cy))); y <= Math.min(SIDE - 1, Math.max(ay, by, cy)); y++) for (let x = Math.max(0, Math.ceil(Math.min(ax, bx, cx))); x <= Math.min(SIDE - 1, Math.max(ax, bx, cx)); x++) {
          const u = ((bx - x) * (cy - y) - (by - y) * (cx - x)) / area, w = ((cx - x) * (ay - y) - (cy - y) * (ax - x)) / area
          if (u < 0 || w < 0 || u + w > 1) continue
          const z = u * p[a + 2] + w * p[b + 2] + (1 - u - w) * p[c + 2], o = y * SIDE + x
          if (z > depth[o]) { depth[o] = z; owner[o] = which * 1e6 + t / 3 }
        }
      }
    })
    for (const o of owner) if (o >= 0) marks[Math.floor(o / 1e6)][o % 1e6] = 1
  }
  return marks
}

/** For one face near the camera, and for several or for a weak phone. */
export const FINE = {grid: 8, cell: .0165}, ROUGH = {grid: 4, cell: .05}

/** @return for the lower jaw and the upper one: vertices - place, normal, light in the hollows, tooth 1..10 or gum 0, share of the height, depth of the mouth; triangles by numbers */
export function bake(detail) {
  const jaws = [false, true].map(upper => jawModel(upper, detail)), marks = seen(jaws)
  return jaws.map(({vertices, index}, which) => {
    const near = new Uint8Array(vertices.length / 10), names = new Map(), kept = [], triangles = []
    for (let t = 0; t < index.length; t++) if (marks[which][Math.floor(t / 3)]) near[index[t]] = 1
    for (let t = 0; t < index.length; t += 3) {
      const three = index.slice(t, t + 3)
      if (!three.some(i => near[i])) continue
      for (const i of three) {
        if (!names.has(i)) { names.set(i, names.size); kept.push(...vertices.slice(i * 10, i * 10 + 10)) }
        triangles.push(names.get(i))
      }
    }
    return {vertices: kept, triangles}
  })
}
