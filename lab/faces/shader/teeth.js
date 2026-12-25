// "The teeth ran away" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// CPU: face frame, story (keyed poses of the dentures and of the mouth). The dentures are a mesh made once in create().
// GPU: small blurred camera (environment) -> key light -> warped face with relief -> dentures into an MSAA tile -> tile on the picture with motion blur and shadows -> drops, glint.
// Lengths of the face are in face heights S (landmark 10 to 152), origin between the lips, y down. The dentures: 1 = their width, y up, z to the viewer.

const FACES = 4, TILE = 896, COVER = .92, LENS = 4.2, DROPS = 40
const END = 5.4
// story, seconds
const T = {
  open: .60, out: .70, free: .80, land: 1.08, land2: 1.28,     // squeezed out, on the floor, second bounce
  run: 1.36, stop: 1.86, laugh: 2.00, laughEnd: 2.52,          // waddles aside, turns, laughs
  leapA: 2.66, bite: 2.82, release: 3.20, floorA: 3.37,        // bites the chin and pulls
  leapB: 3.52, nose: 3.68, floorB: 4.00,                       // misses the mouth, hits the nose
  leapC: 4.26, gulp: 4.44, shut: 4.50, smile: 4.82, back: 5.18,// home, proud smile, plain face
}
const KNOCKS = [.05, -1, .19, 1, .31, 0, .42, -1, .50, 1]     // time, side: something knocks from inside

const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const step01 = (a, b, x) => clamp((x - a) / (b - a), 0, 1)
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const back = (x, k = 1.9) => 1 + (k + 1) * (x - 1) ** 3 + k * (x - 1) ** 2                  // ease out with overshoot
const ring = (t, at, rate, freq) => t < at ? 0 : Math.exp(-(t - at) * rate) * Math.cos((t - at) * freq)
const ringS = (t, at, rate, freq) => t < at ? 0 : Math.exp(-(t - at) * rate) * Math.sin((t - at) * freq)
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }

// ---------------------------------------------------------------- dentures: geometry, once
// one jaw is built with the teeth up: tips at y = 0, the base at y = BASE; the upper jaw is its mirror
const RA = .385, RB = .46, BASE = -.315, HINGE_Z = -.10, PIVOT_Z = .16
const LOWER = [.098, .125, .062, .104, .125, .064, .112, .140, .076, .108, .115, .096, .140, .100, .120] // width, height, depth from the middle to the back
const UPPER = [.150, .172, .068, .112, .146, .064, .108, .160, .078, .100, .122, .098, .130, .104, .122]
const POWER = 3.3
function smax(a, b, k) { const h = Math.max(k - Math.abs(a - b), 0) / k; return Math.max(a, b) + h * h * k * .25 }
function smin(a, b, k) { return -smax(-a, -b, k) }

function jawModel(upper) {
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
    const barrel = smax(Math.hypot(y, z - HINGE_Z) - .062, Math.abs(x) - .345 * k, .04) // the hinge: a roll both jaws share, so nothing shines through behind
    return smin(smin(d, smin(plate, wall, .06), .05), barrel, .035) }
  const all = (x, y, z) => { let d = gum(x, y, z); for (const t of teeth) if (Math.abs(x - t.x) + Math.abs(z - t.z) < .34) d = Math.min(d, toothField(t, x, y, z)); return d }

  const vertices = [], index = [] // x y z nx ny nz ao kind tip cavity
  const flip = upper ? -1 : 1
  function put(x, y, z, nx, ny, nz, kind, tip) {
    let occ = 0, a = .9; for (let i = 1; i <= 5; i++) { const h = .012 * i * i * .55 + .004; occ += Math.max(h - all(x + nx * h, y + ny * h, z + nz * h), 0) / h * a * (kind ? .27 : .40); a *= .78 }
    along(x, z); const cav = smooth(.02, -.05, near[1]) * smooth(.0, -.06, y - .02 + (kind ? 0 : -.0)) + smooth(.0, -.35, nx * x + nz * (z - .1)) * .5
    vertices.push(x, y * flip, z, nx, ny * flip, nz, clamp(1 - occ, .05, 1), kind, tip, clamp(cav, 0, 1)); return vertices.length / 10 - 1 }
  // teeth: a cube blown into a rounded box
  const G = 11, P = [0, 0, 0], Q = [0, 0, 0], R = [0, 0, 0]
  teeth.forEach((t, id) => { for (let face = 0; face < 6; face++) { const base = vertices.length / 10, dirs = (u, v) => { u = Math.tan(u * .7854); v = Math.tan(v * .7854); return face === 0 ? [1, v, -u] : face === 1 ? [-1, v, u] : face === 2 ? [u, 1, -v] : face === 3 ? [u, -1, v] : face === 4 ? [u, v, 1] : [-u, v, -1] }
    if (face === 3) continue
    let sign = 0
    for (let j = 0; j <= G; j++) for (let i = 0; i <= G; i++) { const u = i / G * 2 - 1, v = j / G * 2 - 1, e = .02, d = dirs(u, v), l = Math.hypot(...d); toothPoint(t, d[0], d[1], d[2], P); const d1 = dirs(u + e, v), d2 = dirs(u, v + e); toothPoint(t, ...d1, Q); toothPoint(t, ...d2, R)
      const ax = Q[0] - P[0], ay = Q[1] - P[1], az = Q[2] - P[2], bx = R[0] - P[0], by = R[1] - P[1], bz = R[2] - P[2]; let nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx; const m = Math.hypot(nx, ny, nz) || 1; nx /= m; ny /= m; nz /= m
      if (!sign) sign = nx * (P[0] - t.x) + ny * (P[1] + t.h * .5) + nz * (P[2] - t.z) < 0 ? -1 : 1; nx *= sign; ny *= sign; nz *= sign // one sign for the whole side: the cusps have hollows
      put(P[0], P[1], P[2], nx, ny, nz, 1 + id, clamp((P[1] - lift(t) + t.h) / t.h, 0, 1)) }
    for (let j = 0; j < G; j++) for (let i = 0; i < G; i++) { const a = base + j * (G + 1) + i; index.push(a, a + 1, a + G + 1, a + 1, a + G + 2, a + G + 1) } } })
  // gum: surface nets over the distance field
  const C = .0135, x0 = -.56, y0 = -.36, z0 = -.18, nx = 84, ny = 34, nz = 60, F = new Float32Array(nx * ny * nz), id = new Int32Array(nx * ny * nz).fill(-1), at = (i, j, l) => (l * ny + j) * nx + i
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

// ---------------------------------------------------------------- shaders
const HEAD = '#version 300 es\nprecision highp float; precision highp sampler2D;\n'
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `
// one texel per face: colour and side of the key light from the brighter cheek; blended into the old value
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks[4]; out vec4 o;
void main(){
  vec4 k=cheeks[int(gl_FragCoord.x)];
  vec3 a=textureLod(env,k.xy,2.).rgb, b=textureLod(env,k.zw,2.).rgb;
  float la=dot(a,vec3(.3,.6,.1)), lb=dot(b,vec3(.3,.6,.1)), m=max(la,lb), side=clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.);
  vec3 e=textureLod(env,vec2(.5,.6),7.).rgb; e*=e;
  vec3 c=mix(e,max(a*a,b*b)/vec3(1.35,1.,.85),.5); c/=max(max(c.r,c.g),max(c.b,.02));
  o=vec4(c*clamp(m*m*3.2+.16,.16,1.25), side); } `
const COMMON = `
uniform sampler2D cam, env, noiseT; uniform vec2 size, envK;
vec3 lin(vec3 c){ return c*c; } vec3 envAt(vec2 u,float l){ return lin(textureLod(env, clamp(u,.01,.99), l).rgb); } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec3 keyDir(vec4 k){ return normalize(vec3(k.w*.75,-.62,.62)); }
vec3 mirror(vec2 u, vec3 R, float l){ vec3 e=envAt(vec2(.5)+(vec2(R.x,-R.y)*vec2(.42,.40)+vec2(0,.06)),l)*.75+envAt(u+vec2(R.x,-R.y)*.25*envK,l+.8)*.25; float m=lum(e); return e*(1.+4.*m*m); }
`
const VS_COMP = `uniform sampler2D lightT, env; uniform int slot; out vec2 uv; flat out vec4 lit; flat out vec3 amb;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; lit=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(p*2.-1.,0,1);} `
// output place -> camera place, face units. The mouth: output lens (up, low lip) and the lips of the picture; between them is the hole
const WARP = `
uniform vec4 fO, fA, fL, mA, mB, fC, fN, fP, fD, fE; uniform vec2 eyeK, kick;
// fO ox oy S chin | fA ex ey wl wr | fL up low cornerL cornerR of the picture | mA width up low round | mB rollUp rollLow raise shift | fC puffL puffR sink pucker
// fN nose x y, squash, side | fP bite x y (output), its move x y | fD bulge x y amount hollow | fE eye right, eye left
vec2 face(vec2 P){ vec2 d=(P-fO.xy)/fO.z; return vec2(dot(d,fA.xy),dot(d,vec2(-fA.y,fA.x))); }
vec4 lens(vec2 q){ // up and low lip of the output at this column, share of the half width, corner height
  float x=q.x-mB.w, w=(x>0.?fA.w:fA.z)*mA.x, t=min(abs(x)/w,1.), c=(x>0.?fL.w:fL.z)+mB.z, m=pow(max(1.-t*t,0.),mA.w);
  return vec4(c+(mA.y-c)*m, c+(mA.z-c)*m, t, m); }
float holeAt(vec2 q){ vec4 l=lens(q); float v=min(q.y-l.x,l.y-q.y); return smoothstep(-1.,1.,v*fO.z)*smoothstep(.0,.006,l.y-l.x); }
vec2 before(vec2 q){ // the head is knocked, the chin is pulled: everything else rides on it
  { vec2 e=q-vec2(0,-.2); q-=kick*exp(-dot(e,e)/.22); } // the whole head is knocked
  // the bitten chin follows the teeth
  { vec2 e=q-fP.xy; float l=length(fP.zw); if(l>1e-4){ vec2 w=fP.zw/l; float a=dot(e,w), b=dot(e,vec2(-w.y,w.x)); q-=fP.zw*exp(-a*a/(a>0.?.030:.075)-b*b/.0150); } }
  return q; }
vec2 warp(vec2 q){
  // nose: pressed in, spreads
  { vec2 e=q-fN.xy-vec2(0,-.045*fN.z); float g=exp(-dot(e*vec2(1.,.85),e*vec2(1.,.85))/.0062); q.x-=e.x*.42*fN.z*g; q.y+=(e.y*.55+.050)*fN.z*g; q.x+=fN.w*.02*g; }
  // eyes
  for(int n=0;n<2;n++){ vec2 c=n==0?fE.xy:fE.zw, e=q-c; float g=exp(-dot(e,e)/.0070); q-=e*vec2(eyeK.x,eyeK.x+eyeK.y)*g; }
  // cheeks: soft balls or hollows; the outline goes in too
  for(int n=0;n<2;n++){ float w=n==0?-fA.z:fA.w, k=n==0?fC.x:fC.y; vec2 e=q-vec2(w*1.75,.02); float g=exp(-dot(e,e)/.0150); q-=e*clamp(.36*k*g,-.3,.58);
    vec2 h=q-vec2(w*2.55,-.01); q.x+=sign(w)*(.050*fC.z-.046*max(k-.45,0.))*exp(-h.x*h.x/.020-h.y*h.y/.022); }
  { vec2 e=q-fD.xy; float g=exp(-dot(e,e)/.0065); q-=e*clamp(.42*fD.z*g,-.3,.58); }
  // mouth and jaw
  float x=q.x-mB.w*exp(-q.y*q.y/.03), s=x>0.?1.:-1., w=s>0.?fA.w:fA.z, wo=w*mA.x, a=abs(x); vec4 l=lens(vec2(x+mB.w,q.y)); float t2=l.z*l.z, cs=s>0.?fL.w:fL.z;
  float out1=max(max(l.x-q.y,q.y-l.y),0.), gy=1.-(q.y<l.x?smoothstep(.02,.125,out1):smoothstep(.03,.21,out1)), xs=a<wo?mix(a,a/mA.x,gy):a+(w-wo)*(1.-smoothstep(wo,wo+.24,a))*gy;
  float su=mix(fL.x,cs,t2), sl=mix(fL.y,cs,t2), hx=1.-smoothstep(wo,wo*2.2,a), y=q.y;
  if(q.y<l.x){ float d=l.x-q.y; y=q.y+(su-mB.x*l.w-l.x)*(1.-smoothstep(.012,.150,d))*hx; }
  else if(q.y>l.y){ float d=q.y-l.y, jaw=(fL.y+mB.y-mA.z)*(1.-smoothstep(.25,.58,a)), lip=(sl+mB.y*l.w-l.y)*hx, sh=mix(lip,jaw,smoothstep(0.,mix(.24,.08,clamp(mB.y*20.,0.,1.)),d)); y=q.y+sh*(1.-smoothstep(fO.w*.80,fO.w+.30,d)); }
  else y=mix(su,sl,(q.y-l.x)/max(l.y-l.x,1e-4));
  return vec2(s*xs,y); }
`
// the face: warped picture, throat, and a relief that is lit by the key light of the scene
const FS_COMP = COMMON + WARP + `in vec2 uv; flat in vec4 lit; flat in vec3 amb; uniform float cave, old; out vec4 o;
float relief(vec2 q){ // height in face units
  float h=0.; vec4 l=lens(q); float mid=(l.x+l.y)*.5, x=q.x-mB.w, y=q.y-mid, w=x>0.?fA.w:fA.z, u=x/w;
  float r=length(vec2(u*.72,y/.092));
  // puckered skin: folds run into the mouth
  float fan=x/(.060+.62*abs(y)+.10*abs(x)), nz=texture(noiseT,vec2(fan*.085+.13,y*.30+(y>0.?.5:.1))).r, nf=texture(noiseT,vec2(fan*.19+.6,y*.5+.2)).g;
  float fold=-(exp(-pow((nz-.5)*5.,2.))*.0110+exp(-pow((nf-.5)*5.,2.))*.0032);
  h+=old*fold*smoothstep(1.,.35,r)*smoothstep(-.0,.018,abs(y)+.004);
  h-=old*.020*exp(-y*y/.00016)*smoothstep(1.5,.7,abs(u));              // the lips are folded in
  h+=old*.012*exp(-pow((abs(y)-.034)/.022,2.))*smoothstep(1.3,.4,abs(u));  // the roll beside the fold
  h+=old*.024*exp(-(x*x/.0060+pow(q.y-(fO.w+mA.z)*.72,2.)/.0040));         // round chin
  for(int n=0;n<2;n++){ float s=n==0?-1.:1., ww=n==0?fA.z:fA.w; vec2 p=vec2(x*s/ww,q.y);
    vec2 e=vec2((p.x-2.15)*.115,p.y-.01); h-=fC.z*.040*exp(-(e.x*e.x/.0060+e.y*e.y/.0085)); // hollow cheeks
    e=vec2((p.x-2.1)*.115,p.y+.115); h+=fC.z*.012*exp(-(e.x*e.x/.008+e.y*e.y/.0016));  // cheek bone
    float v=clamp((p.y+.155)/.235,0.,1.), d=(p.x*.115-max(mA.x-1.,0.)*.15*v-(.074+.092*pow(v,.62)))*.8; h+=(old*.8+min(max(mB.z*-7.,0.),.45))*sin(v*3.1416)*(-.011*exp(-d*d/.00022)+.009*exp(-pow((d-.026)/.022,2.))); // fold from the nose and the roll beside it
    float k=n==0?fC.x:fC.y; e=vec2((p.x-1.75)*.115,p.y-.02); h+=k*.050*exp(-dot(e,e)/.0085); }
  { vec2 e=q-fD.xy; h+=fD.z*.032*exp(-dot(e,e)/.0045); }
  { vec2 e=q-fN.xy-vec2(0,-.06*fN.z); h+=max(fN.z,0.)*(.0028*sin(e.y*150.+e.x*e.x*900.)*exp(-(e.x*e.x/.0009+pow(e.y+.085,2.)/.0009))+.030*exp(-dot(e,e)/.0040)); } // wrinkled bridge
  return h; }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, b=min(P,size-P)/min(size.x,size.y); float edge=smoothstep(0.,.06,min(b.x,b.y)); vec2 q=face(P); float far=1.-smoothstep(.62,.85,length(q-vec2(0,-.05))); edge*=far;
  vec2 q0=q; q=mix(q,before(q),edge); vec2 s=mix(q0,warp(q),edge), Q=fO.xy+(fA.xy*s.x+vec2(-fA.y,fA.x)*s.y)*fO.z; vec3 c=lin(texture(cam,vec2(Q.x/size.x,1.-Q.y/size.y)).rgb);
  float e=1.6/fO.z, h=relief(q); vec2 g=vec2(relief(q+vec2(e,0))-h,relief(q+vec2(0,e))-h)/e; g/=1.+length(g)*.55; vec3 L=keyDir(lit); vec2 Lf=vec2(dot(L.xy,fA.xy),dot(L.xy,vec2(-fA.y,fA.x)));
  vec3 n=normalize(vec3(-g,1.)); float d=(dot(n.xy,Lf)+n.z*L.z)/L.z, occ=exp(min(h,0.)*26.), sh=mix(1.,clamp(d,.12,1.9),.85); vec3 dark=vec3(sh*occ); dark=pow(max(dark,.02),vec3(.80,1.06,1.12)); // skin glows red in the folds
  c*=mix(vec3(1),dark,edge);
  { vec4 l=lens(q); float dy=(q.y-(l.x+l.y)*.5)/.0055; c*=1.-.80*old*edge*exp(-dy*dy)*smoothstep(1.,.7,l.z); } // the seam of the folded lips
  float shine=pow(max(dot(n,normalize(vec3(Lf,L.z)+vec3(0,0,1))),0.),40.)-pow(max(normalize(vec3(Lf,L.z)+vec3(0,0,1)).z,0.),40.); c+=lit.rgb*max(shine,0.)*.10*edge*smoothstep(.0,.004,length(g)*.01);
  vec4 l=lens(q); float hole=holeAt(q)*cave*edge, in1=min(q.y-l.x,l.y-q.y), depth=smoothstep(0.,.05,in1);
  if(length(s-q0)*fO.z<.12&&hole<.004&&length(g)<.004) discard; // untouched: the warp of another face may already be here
  c=mix(c,mix(lit.rgb*vec3(.045,.011,.010),amb*vec3(.030,.006,.006),depth),hole);
  o=vec4(sqrt(max(c,0.)),1.); } `

// dentures into the tile
const VS_TEETH = `layout(location=0) in vec3 a; layout(location=1) in vec3 b; layout(location=2) in vec4 c; uniform sampler2D lightT, env; uniform int slot; uniform vec2 jaw; uniform mat3 R; uniform vec3 pull; uniform float side;
out vec3 n, m; out vec4 info; flat out vec4 k; flat out vec3 amb; out vec2 s;
void main(){
  float t=side>0.?jaw.x:-jaw.y, co=cos(t), si=sin(t); vec3 p=a, v=b; p.z-=${HINGE_Z.toFixed(3)}; p.yz=vec2(p.y*co+p.z*si,p.z*co-p.y*si); v.yz=vec2(v.y*co+v.z*si,v.z*co-v.y*si); p.z+=${(HINGE_Z - PIVOT_Z).toFixed(3)};
  p=R*p; v=R*v; vec2 e=pull.xy, f=vec2(-e.y,e.x); float g=pull.z, h=1./sqrt(g); p=vec3(e*dot(p.xy,e)*g+f*dot(p.xy,f)*h,p.z*h); v=normalize(vec3(e*dot(v.xy,e)/g+f*dot(v.xy,f)/h,v.z/h));
  n=vec3(v.x,-v.y,v.z); m=a; info=c; s=p.xy*${LENS.toFixed(2)}/(${LENS.toFixed(2)}-p.z); k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb;
  gl_Position=vec4(s/${COVER.toFixed(3)},-p.z*.6,1); } `
const FS_TEETH = COMMON + `in vec3 n, m; in vec4 info; flat in vec4 k; flat in vec3 amb; in vec2 s; uniform vec3 at; uniform vec2 jaw; uniform float hidden, gold, grin; out vec4 o; // grin: the gaps between the teeth go dark behind the smile; at: centre px, size px
void main(){
  bool tooth=info.y>.5; vec3 N=normalize(n), L=keyDir(k), tint=tooth?vec3(.30):vec3(.50), key=mix(vec3(lum(k.rgb)),k.rgb,tint), am=mix(vec3(lum(amb)),amb,tint)*1.15+key*.12; vec2 u=vec2(at.x+s.x*at.z,size.y-at.y+s.y*at.z)/size;
  float ao=info.x, open=clamp((jaw.x+jaw.y)*1.7,0.,1.), cav=info.w; float shut=mix(1.,.10+.55*open,cav);
  vec3 q=m*vec3(1.,1.,1.); vec4 nz=texture(noiseT,(tooth?vec2(info.y*.37+m.x*.55+m.z*.4,m.y*.5):vec2(m.x*1.3+m.z*.9,m.y*1.6+m.z*.5))), n2=texture(noiseT,vec2(m.x*3.1+m.z*2.3,m.y*3.4-m.z));
  N=normalize(N+vec3(nz.x-.5,nz.y-.5,0.)*(tooth?.07:.13)+vec3(n2.z-.5,n2.w-.5,0.)*(tooth?.02:.10)); N.z=max(N.z,.02); N=normalize(N);
  float nl=dot(N,L), back=dot(N,normalize(vec3(-L.x,L.y*.3,-.25)));
  vec3 c; float occ=ao*shut*(1.-.55*hidden), so1=1.;
  if(tooth){
    float v=info.z; vec3 base=mix(vec3(.93,.80,.62),vec3(1.,.965,.89),smoothstep(.0,.42,v)); base=mix(base,vec3(.88,.915,.94),smoothstep(.72,1.,v)*.55); base*=.96+.08*fract(info.y*.618);
    vec3 w=vec3(.50,.42,.34), d=max((nl+w)/(1.+w),0.); // light soaks into the enamel, red farther
    vec3 bounce=mix(vec3(1.,.62,.56),vec3(1.),smoothstep(.0,.65,v)*.7+.3*ao);
    c=base*(key*d*1.30+am*(1.0-.30*N.y)*bounce)*pow(vec3(occ),vec3(.75,1.02,1.12));
    c+=base*key*vec3(1.,.72,.50)*max(back,0.)*.12*smoothstep(.5,1.,v);
    if(abs(info.y-gold)<.5){ vec3 G=vec3(1.,.66,.20), e=mirror(u,reflect(vec3(0,0,-1),N),2.6); c=G*(e*1.1+key*(.16+.55*pow(max(nl,0.),2.))+am*.35)*occ; }
  } else {
    float thin=smoothstep(.55,.95,info.z); vec3 base=mix(vec3(.66,.175,.180),vec3(.86,.345,.335),clamp(.35+.9*(nz.z-.4)+.4*thin,0.,1.)); vec3 w=vec3(.62,.24,.26), d=max((nl+w)/(1.+w),0.);
    c=base*(key*d*1.05+am*(.80-.30*N.y))*pow(vec3(occ),vec3(.80,1.10,1.06)); c*=mix(1.,.10,grin); so1=1.-grin; }
  // wet film: mirrors the scene, a soft window of the key light with a crisp heart
  vec3 V=vec3(0,0,1), H=normalize(L+V); float nv=clamp(N.z,0.,1.), f=.045+.62*pow(1.-nv,4.5), nh=max(dot(N,H),0.); float so=smoothstep(.15,.75,occ)*so1;
  c+=mirror(u,reflect(-V,N),tooth?1.6:2.4)*f*so*1.15;
  vec3 hx=normalize(cross(vec3(0,1,0),H)), hy=cross(H,hx); vec2 b=abs(vec2(dot(N,hx),dot(N,hy)))-(tooth?vec2(.050,.110):vec2(.045,.050)); float box=length(max(b,0.))+min(max(b.x,b.y),0.), win=1.-smoothstep(-.02,.045,box);
  c+=key*(win*(tooth?.55:.42)+pow(nh,220.)*.9+pow(nh,18.)*(tooth?.05:.09))*so;
  vec3 L2=normalize(vec3(-L.x*.9-.25,-.30,.55)), H2=normalize(L2+V); float nb=max(dot(N,H2),0.); c+=mix(am,key,.4)*(pow(nb,160.)*.75+pow(nb,30.)*.07)*so;
  c=c/(1.+.16*lum(c));
  o=vec4(sqrt(max(c,0.)),1.); } `

// tile on the picture: motion blur, shadow on the floor and on what is behind; hole clips it while it is in the mouth
const VS_OBJ = `uniform vec2 size; uniform vec4 box; out vec2 P; void main(){ vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1); P=mix(box.xy,box.zw,z); gl_Position=vec4(P.x/size.x*2.-1.,1.-P.y/size.y*2.,0,1);} `
const FS_OBJ = COMMON + WARP + `in vec2 P; uniform sampler2D tile; uniform vec4 at, move, shade, ground; uniform float clip, on; out vec4 o; // at: centre, size px, - | move: smear px | shade: offset px, blur level, strength | ground: point, strength, spread
vec4 take(vec2 p){ vec2 q=(p-at.xy)/(at.z*${COVER.toFixed(3)}); q.y=-q.y; vec2 u=q*.5+.5; vec2 b=step(abs(q),vec2(1)); return texture(tile,u)*b.x*b.y; }
void main(){
  vec4 c=vec4(0); if(dot(move.xy,move.xy)<4.) c=take(P); else { for(int i=0;i<10;i++) c+=take(P+move.xy*((float(i)+.5)/10.-.5)); c/=10.; }
  float mask=1.; vec2 q=face(P); if(clip>0.) mask=mix(1.,holeAt(before(q)),clip); c*=mask*on;
  vec2 d=(P-shade.xy-at.xy)/(at.z*${COVER.toFixed(3)}); d.y=-d.y; vec2 b=1.-smoothstep(.80,1.1,abs(d)); float sh=textureLod(tile,d*.5+.5,shade.z).a*b.x*b.y*shade.w;
  vec2 g=(P-ground.xy)/(at.z*vec2(.50,.105)*ground.w); float gr=ground.z*exp(-dot(g,g)*1.1), g2=ground.z*exp(-dot(g,g)*4.5)*.5; sh=1.-(1.-sh)*(1.-gr)*(1.-g2); sh*=(1.-clip)*on;
  float inner=0.; if(clip>0.){ q=before(q); vec4 l=lens(q); inner=1.-smoothstep(0.,.020,min(q.y-l.x,l.y-q.y)); c.rgb*=1.-.62*inner*clip; } // shadow of the lips on the teeth
  o=vec4(c.rgb,c.a+(1.-c.a)*sh); } `

const VS_DROP = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; uniform sampler2D lightT, env; out vec2 z; flat out vec4 k; flat out vec3 amb; flat out float al, r; // place, radius, alpha | motion, slot, kind
void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; r=a.z; al=a.w; k=texelFetch(lightT,ivec2(int(b.z),0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; vec2 p=z*(a.z+1.5); float l=length(b.xy); if(l>.1){ vec2 e=b.xy/l; float s=dot(p,e); p+=e*s*min(l/a.z,3.); } p+=a.xy; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_DROP = COMMON + `in vec2 z; flat in vec4 k; flat in vec3 amb; flat in float al, r; out vec4 o;
void main(){ float d=length(z)*(r+1.5), cov=1.-smoothstep(r-1.,r+1.,d); if(cov<.01) discard; vec2 v=z*(r+1.5)/max(r,1.); float zz=sqrt(max(1.-dot(v,v),0.)); vec3 N=normalize(vec3(v,zz+.05)); vec2 u=gl_FragCoord.xy/size;
  vec3 c=lin(texture(cam,u+vec2(-N.x,N.y)*r*1.5/size).rgb)*(.85+.7*max(N.y,0.))*(.7+.3*zz)+amb*.12; float nh=max(dot(N,normalize(keyDir(k)+vec3(0,0,1))),0.); c+=k.rgb*(pow(nh,90.)*1.1)+mirror(u,reflect(vec3(0,0,-1),N),2.)*(.05+.6*pow(1.-N.z,3.));
  o=vec4(sqrt(max(c,0.)),1.)*cov*al; } `
const VS_STAR = `uniform vec2 size; uniform vec4 star; out vec2 z; void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; vec2 p=star.xy+z*star.z; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_STAR = `in vec2 z; uniform vec4 star; uniform vec3 tint; uniform vec2 turn; out vec4 o;
void main(){ vec2 p=mat2(turn.x,turn.y,-turn.y,turn.x)*z; float r=length(z), f=max(1.-r,0.); vec2 a=abs(p), d=abs(vec2(p.x+p.y,p.x-p.y))*.7071;
  float s=exp(-r*r*260.)*1.6+exp(-r*r*26.)*.20+(exp(-a.y*150.)*exp(-a.x*4.2)+exp(-a.x*150.)*exp(-a.y*4.2))*.95+(exp(-d.y*130.)*exp(-d.x*11.)+exp(-d.x*130.)*exp(-d.y*11.))*.5;
  s*=f*f*star.w; o=vec4(mix(vec3(1),tint,smoothstep(.0,.5,r))*s,0.); } `

// ---------------------------------------------------------------- GL helpers
function program(gl, vertex, fragment) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type); gl.shaderSource(h, HEAD + body); gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + body.slice(0, 160))
    gl.attachShader(p, h); gl.deleteShader(h) }
  gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p))
  const u = {}, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS)
  for (let i = 0; i < n; i++) { const name = gl.getActiveUniform(p, i).name; u[name.replace('[0]', '')] = gl.getUniformLocation(p, name) }
  return {p, u}
}
function target(gl, w, h, format, mip) {
  const fb = gl.createFramebuffer(), tex = gl.createTexture(); gl.bindFramebuffer(gl.FRAMEBUFFER, fb); gl.bindTexture(gl.TEXTURE_2D, tex)
  gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, format, w, h)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('teeth: framebuffer')
  gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); return {fb, tex, w, h}
}
function noiseTexture(gl) { // tileable smooth noise, 4 independent channels, 3 octaves (the same as in the liquid effect)
  const N = 256, d = new Float32Array(N * N * 4)
  for (let c = 0; c < 4; c++) { let lo = 9, hi = -9
    for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) { let sum = 0, amp = 1
      for (let cells = 8; cells <= 32; cells *= 2) { const u = x / N * cells, v = y / N * cells, i = Math.floor(u), j = Math.floor(v); let a = u - i, b = v - j; a = a * a * a * (a * (a * 6 - 15) + 10); b = b * b * b * (b * (b * 6 - 15) + 10)
        const x0 = i + c * 101 + cells * 7, x1 = (i + 1) % cells + c * 101 + cells * 7, y0 = j + c * 57, y1 = (j + 1) % cells + c * 57
        sum += amp * mix(mix(hash(x0, y0), hash(x1, y0), a), mix(hash(x0, y1), hash(x1, y1), a), b); amp *= .45 }
      d[(y * N + x) * 4 + c] = sum; lo = Math.min(lo, sum); hi = Math.max(hi, sum) }
    for (let i = c; i < d.length; i += 4) d[i] = (d[i] - lo) / (hi - lo) }
  const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, N, N, 0, gl.RGBA, gl.FLOAT, d); gl.generateMipmap(gl.TEXTURE_2D)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR); return t // wrap is REPEAT by default
}

const tugShake = t => Math.sin((t - T.bite) * 44) * bump(t, T.bite, T.bite + .05, T.release - .03, T.release)

// ---------------------------------------------------------------- one face and its runaway teeth
// extreme points of the closed dentures: they stand on the lowest of them
const FEET = [[-.40, BASE, -.10], [.40, BASE, -.10], [-.42, BASE, .16], [.42, BASE, .16], [-.28, BASE, .42], [.28, BASE, .42], [0, BASE, .50]]
class Face {
  constructor(id, seed) { const chance = k => hash(hash(seed * 7919 + id * 104729, k * 15485863) * 1e6, k * 31 + 7); this.id = id; this.has = false; this.lost = 0; this.raw = new Float32Array(478 * 3); this.S = 1; this.ox = this.oy = 0; this.ex = 1; this.ey = 0; this.vx = this.vy = 0; this.dir = chance(1) < .5 ? -1 : 1; this.seed = seed * 7 + id; this.R = new Float32Array(9); this.last = null
    this.steps = 3 + Math.floor(chance(2) * 3); this.haha = mix(.112, .140, chance(3)); this.big = mix(.95, 1.06, chance(4)); this.gold = chance(5) < .4 ? (this.dir < 0 ? 4 : 7) : 0 }
  across(i) { return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S }
  down(i) { return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S }
  toScreen(x, y) { return [this.ox + (x * this.ex - y * this.ey) * this.S, this.oy + (x * this.ey + y * this.ex) * this.S] }
  update(p, dt, W, H) {
    const r = this.raw; for (let i = 0; i < r.length; i++) r[i] = p[i]; const px = this.ox, py = this.oy
    const v = (a, b, k) => r[b * 3 + k] - r[a * 3 + k]; let xx = v(234, 454, 0), xy = v(234, 454, 1), xz = v(234, 454, 2); const xl = Math.hypot(xx, xy, xz) || 1; xx /= xl; xy /= xl; xz /= xl
    const yx = v(10, 152, 0), yy = v(10, 152, 1), yz = v(10, 152, 2); this.S = Math.hypot(yx, yy, yz) || 1; this.pitch = Math.atan2(yz, Math.hypot(yx, yy)); this.yaw = -Math.atan2(xz, Math.hypot(xx, xy))
    this.ox = (r[78 * 3] + r[308 * 3] + r[13 * 3] + r[14 * 3]) / 4; this.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[13 * 3 + 1] + r[14 * 3 + 1]) / 4; const e = Math.hypot(xx, xy) || 1; this.ex = xx / e; this.ey = xy / e
    this.vx = this.has ? (this.ox - px) / dt : 0; this.vy = this.has ? (this.oy - py) / dt : 0
    this.wl = Math.max(-this.across(78), .035) * 1.04; this.wr = Math.max(this.across(308), .035) * 1.04; this.yl = this.down(78); this.yr = this.down(308); this.up = this.down(13); this.low = this.down(14); if (this.low < this.up) this.low = this.up = (this.low + this.up) / 2
    this.chin = this.down(152); this.nose = [this.across(1), this.down(1)]; const eye = (a, b) => [(this.across(a) + this.across(b)) / 2, (this.down(a) + this.down(b)) / 2]; this.eyes = [...eye(159, 145), ...eye(386, 374)]
    if (!this.has) { this.size = this.big * clamp(this.S * .58, Math.min(W, H) * .24, Math.min(W, H) * .455); this.x0 = this.ox } // the floor does not follow the head
    this.has = true; this.lost = 0 }

  // ---------- the mouth
  mouth(t) {
    const {dir} = this, slack = clamp(this.low - this.up, 0, .2), wide = (this.wl + this.wr) / 2
    let k = 1, up = this.up, low = this.low, round = 1, rollU = 0, rollL = 0, raise = 0, shift = 0, puffL = 0, puffR = 0, sink = 0, old = 0, cave = 0, nose = 0, noseSide = 0, eye = 0, squint = 0, bx = 0, by = 0, bulge = 0
    // 1. something is alive in there
    const alive = 1 - smooth(T.open, T.open + .08, t)
    for (let i = 0; i < KNOCKS.length; i += 2) { const a = t - KNOCKS[i], h = a < 0 ? 0 : (a < .05 ? a / .05 : Math.exp(-(a - .05) * 13)) * (.55 + .12 * i / 2) * alive, s = KNOCKS[i + 1] * dir; if (s < 0) puffL += h * 2.3; else if (s > 0) puffR += h * 2.3; else { bulge += h * 1.9; bx = .02 * dir; by = this.low + .030 } }
    const tremble = smooth(.02, .5, t) * alive; shift += tremble * .010 * Math.sin(t * 95); const closed = smooth(.0, .16, t) * (1 - smooth(T.open - .02, T.open + .06, t)); { const m = mix(this.up, this.low, .35); up = mix(up, m + .004 * Math.sin(t * 120) * tremble, closed); low = mix(low, m + .004 * Math.sin(t * 120) * tremble, closed) }
    const purse = bump(t, T.open - .14, T.open - .03, T.open, T.open + .07); k -= .22 * purse; puffL += .5 * purse; puffR += .5 * purse
    // 2. wide open for the way out and for the way home
    const seam = mix(this.up, this.low, .35), need = .185 / wide, wideOpen = (o, from) => { const h = back(clamp(o, 0, 1), 1.4) * Math.min(o * 8, 1); k = mix(k, Math.max(need, 1), h); up = mix(up, seam - .070, h); low = mix(low, seam + .175, h); round = mix(1, .62, clamp(h, 0, 1)); cave = Math.max(cave, smooth(.02, .2, o)) }
    const out = step01(T.open, T.open + .13, t) * (1 - smooth(T.free, T.free + .10, t)), home = step01(T.leapC + .02, T.leapC + .14, t) * (1 - step01(T.gulp - .01, T.shut, t) ** 1.6)
    // 3. toothless
    old = smooth(T.free + .02, T.free + .12, t) * (1 - smooth(T.leapC, T.leapC + .12, t)); const pop = 1 + .55 * ring(t, T.free + .12, 9, 26)
    if (old > 0) {
      const o = old * pop, chew = smooth(T.free + .4, T.free + .7, t) * (1 - bump(t, T.bite - .1, T.bite, T.release, T.release + .1)) * (1 - bump(t, T.nose - .06, T.nose, T.nose + .25, T.nose + .4)), ph = t * 13.5
      const y = seam - .030 - .012 * chew * Math.sin(ph) , gasp = .020 * bump(t, T.nose, T.nose + .03, T.nose + .10, T.nose + .24) + .014 * bump(t, T.laugh, T.laugh + .1, T.laughEnd - .1, T.laughEnd)
      up = mix(up, y - gasp, Math.min(o, 1.3)); low = mix(low, y + gasp * 1.6, Math.min(o, 1.3)); k = mix(k, Math.min(.115 / wide, 1) * (1 + .10 * chew * Math.cos(ph)), old); shift += old * chew * .022 * Math.sin(ph * .5) * dir
      rollU = .030 * o; rollL = .034 * o + .026 * o + .020 * chew * old * (.5 + .5 * Math.sin(ph + .6)); raise = .016 * old; sink = old * (1 + .45 * ring(t, T.free + .12, 8, 22)) * (1 - .15 * chew * Math.sin(ph)); cave = Math.max(cave, smooth(.004, .02, gasp)) }
    if (out > 0) wideOpen(out); if (home > 0) { wideOpen(home) }
    // 4. shut over them: full cheeks, wobble, the proud smile
    const inn = smooth(T.gulp, T.shut, t), chewIn = ring(t, T.shut, 7, 30), full = inn * (1 - smooth(T.smile - .06, T.smile + .10, t))
    if (full > 0) { puffL += full * (1.7 + .7 * chewIn + .5 * Math.sin((t - T.shut) * 34)); puffR += full * (1.7 + .7 * chewIn - .5 * Math.sin((t - T.shut) * 34)); if (t > T.shut) { up = mix(up, seam, full); low = mix(low, seam + .004, full); k = mix(k, .86, full) } shift += full * .012 * Math.sin((t - T.shut) * 34) }
    const grin = back(step01(T.smile, T.smile + .16, t), 1.7) * (1 - smooth(T.back, END - .04, t))
    if (t > T.smile) { k = mix(k, Math.max(.205 / wide, 1.12), grin); up = mix(up, seam - .040, grin); low = mix(low, seam + .078, grin); raise += Math.min(seam - .080 - (this.yl + this.yr) / 2, -.03) * grin; round = mix(round, .72, clamp(grin, 0, 1)); puffL += .42 * grin; puffR += .42 * grin; squint = .30 * grin; cave = Math.max(cave, clamp(grin * 1.6, 0, 1)) }
    const seal = bump(t, T.back, T.back + .09, T.back + .11, END - .02); if (seal > 0) { up = mix(up, seam, seal); low = mix(low, seam + .003, seal); if (t > T.back + .09) cave *= 1 - smooth(T.back + .09, T.back + .12, t) } // lips close, the picture comes back
    { const o = clamp(cave, 0, 1) * (1 - old); rollU += .010 * o; rollL += .010 * o } // the dark line between the real lips stays out
    // 5. blows
    nose = t < T.nose ? 0 : bump(t, T.nose - .001, T.nose + .001, T.nose + .05, T.nose + .16) * 1.15 + .35 * ringS(t, T.nose + .10, 9, 40); noseSide = dir
    eye = .34 * bump(t, T.out, T.out + .06, T.out + .20, T.land + .1) + .30 * bump(t, T.bite - .02, T.bite + .03, T.release - .05, T.release + .1); squint += .55 * bump(t, T.nose - .03, T.nose, T.nose + .14, T.nose + .30)
    const kickY = -.030 * bump(t, T.nose - .001, T.nose + .02, T.nose + .04, T.nose + .16) + .010 * ringS(t, T.nose + .1, 8, 30) - .018 * ringS(t, T.shut, 7, 26) - .014 * ringS(t, T.free, 8, 24) + .016 * bump(t, T.bite, T.bite + .1, T.release - .02, T.release) - .022 * ringS(t, T.release, 8, 30), kickX = dir * (.010 * bump(t, T.bite, T.bite + .1, T.release - .02, T.release) + .006 * tugShake(t))
    // the chin is pulled like rubber
    const jawY = low + (this.chin - this.low) - rollL, limit = 0
    let tug = t < T.bite ? 0 : t < T.release ? .05 + .20 * smooth(T.bite + .02, T.release - .02, t) + .016 * Math.sin((t - T.bite) * 44) : -.075 * ringS(t, T.release, 9, 34) + .25 * (1 - smooth(T.release, T.release + .035, t))
    this.biteAt = [this.dir * .03, jawY - .030]; const way = this.pullWay ?? [.4 * dir, .92], bite = [this.biteAt[0] + way[0] * tug, this.biteAt[1] + way[1] * tug]; this.bitten = bite
    return this.m = {kickX, kickY, k, up, low, round, rollU, rollL, raise, shift, puffL, puffR, sink, old: clamp(old, 0, 1), cave, nose, noseSide, eye, squint, bx, by, bulge, tug, way, bite, seam}
  }

  // ---------- the runaway. Result: centre, size, angles, jaws, stretch, clip by the lips, distance to what is behind
  pose(t, W, H) {
    const {S, size, dir, m} = this, floor = H - Math.min(W, H) * .030, side = size * .62, lo = side, hi = W - side, X = x => clamp(x, lo, hi)
    const a = X(this.x0 + dir * size * .10), room = dir > 0 ? hi - a : a - lo, b = X(a + dir * Math.min(Math.max(size * 1.6, S * .75), W * .27, Math.max(room, size * .3))), c = X(this.x0 - dir * size * .22)
    const p = {x: a, y: 0, size, yaw: 0, pitch: 0, roll: 0, up: 0, low: 0, px: 0, py: 1, pull: 1, hop: 0, floor: true, clip: 0, on: 1, near: 0}
    const inMouth = (wide) => { const k = wide ? Math.max(.370 / (this.wl + this.wr), 1) : m.k, w = (this.wr - this.wl) * k / 2 + (wide ? 0 : m.shift), [x, y] = this.toScreen(w, wide ? m.seam + .052 : (m.up + m.low) / 2); p.floor = false; p.x = x; p.y = y; p.size = S * (this.wl + this.wr) * k * 1.02; p.roll = -Math.atan2(this.ey, this.ex); p.yaw = this.yaw * .8; p.pitch = this.pitch * .4; p.clip = 1 }
    const fly = (from, to, u, high) => { p.floor = false; p.x = mix(from[0], to[0], u); p.y = mix(from[1], to[1], u) - high * 4 * u * (1 - u) }
    const stand = -BASE * size, squash = (at, k) => k * (ring(t, at, 13, 30)), ground = x => [x, floor - stand]
    const chatter = (f, s) => Math.abs(Math.sin(t * Math.PI * f)) ** .8 * s
    if (t < T.free) { // squeezed out between the lips
      inMouth(1); const u = step01(T.out - .06, T.free, t); p.size *= mix(.80, 1.22, u); p.up = .10 * u; p.low = .10 * u; p.pull = mix(1.2, 1.0, u); p.px = 0; p.py = 1; p.on = t > T.open ? 1 : 0; p.pitch += .1; p.clip = 1 - smooth(T.free - .035, T.free, t); p.near = u
    } else if (t < T.land) {
      const u = step01(T.free, T.land, t); inMouth(1); const from = [p.x, p.y], s0 = p.size * 1.22; Object.assign(p, {yaw: mix(p.yaw, dir * .5, smooth(0, .8, u)), clip: 0}); fly(from, ground(a), u * u * .35 + u * .65, S * .10); p.size = mix(s0, size, smooth(0, .8, u)); p.roll = mix(p.roll, 0, u) + dir * .55 * Math.sin(u * Math.PI); p.pitch = .35 * Math.sin(u * 5); p.up = .55 * Math.sin(u * Math.PI); p.low = .15 * Math.sin(u * Math.PI); p.pull = 1 + .16 * smooth(.3, .9, u); p.near = 1 + u * 2
    } else if (t < T.run) {
      const u = step01(T.land + .03, T.land2, t); p.yaw = dir * mix(.5, .25, u); p.hop = t < T.land2 ? 4 * u * (1 - u) * size * .30 : 0; p.pull = 1 - (t < T.land + .05 ? .40 * Math.sin(step01(T.land, T.land + .06, t) * Math.PI * .75) : 0) - squash(T.land2, .20); p.up = t < T.land + .04 ? 0 : t < T.land2 ? .42 * Math.sin(u * Math.PI) : chatter(9, .22); p.roll = -dir * .16 * Math.sin(u * Math.PI)
    } else if (t < T.stop) { // waddles away
      const u = step01(T.run, T.stop, t), steps = this.steps, f = u * steps, n = Math.min(Math.floor(f), steps - 1), h = f - n, sgn = n & 1 ? 1 : -1; p.x = mix(a, b, u); p.yaw = dir * mix(.25, .95, smooth(0, .15, u)) * 1; p.hop = 4 * h * (1 - h) * size * .17; p.roll = sgn * .20 * Math.sin(h * Math.PI) - dir * .08; p.up = .50 * Math.sin(h * Math.PI); p.pull = 1 - .16 * Math.exp(-h * 7) + .07 * Math.sin(h * Math.PI); p.pitch = .05
    } else if (t < T.leapA) {
      p.x = b; const turn = step01(T.stop, T.laugh, t); p.yaw = dir * mix(.95, -.12, back(turn, 2.2)); p.pull = 1 - squash(T.stop, .15); const la = bump(t, T.laugh, T.laugh + .05, T.laughEnd - .04, T.laughEnd + .04), ha = (t - T.laugh) / this.haha, beat = Math.abs(Math.sin(ha * Math.PI)); p.up = la * (.42 + .42 * beat); p.pitch = -la * (.16 + .10 * beat); p.hop = la * beat * size * .075; p.roll = la * .10 * Math.sin(ha * Math.PI * .5); p.pull *= 1 + la * .07 * (beat - .5)
      const cr = smooth(T.laughEnd, T.leapA - .02, t); p.pull *= 1 - .26 * cr; p.yaw += -dir * .7 * cr; p.pitch -= .25 * cr; p.up += .25 * cr
    } else if (t < T.release) { // leaps at the chin, hangs on it
      const yaw = -dir * 1.05, roll = -dir * 1.15, bit = this.toScreen(...m.bite), sm = size * .92, u = step01(T.leapA, T.bite, t), wob = .20 * Math.sin((t - T.bite) * 22) * bump(t, T.bite, T.bite + .06, T.release, T.release + .1)
      const at = this.holdAt(bit, yaw, 0, roll + wob, sm)
      if (t < T.bite) { fly(ground(b), at, u, S * .02); p.yaw = mix(-dir * .82, yaw, u); p.roll = mix(0, roll, smooth(0, .9, u)); p.pitch = mix(-.41, 0, u); p.up = .30 + .60 * Math.sin(Math.min(u * 1.25, 1) * Math.PI * .5); p.size = mix(size, sm, u); this.stretchTo(p, 1 + .22 * Math.sin(u * Math.PI), at[0] - b, at[1] - floor); p.near = 2 }
      else { p.floor = false; p.x = at[0]; p.y = at[1]; p.size = sm; p.yaw = yaw; p.roll = roll + wob; p.up = .20 + .05 * Math.sin((t - T.bite) * 44); p.low = .10; p.near = .5; this.stretchTo(p, 1 + .10 * step01(T.bite, T.release, t), m.way[0], m.way[1]) }
    } else if (t < T.leapB) {
      const from = this.toScreen(...this.biteAt), u = step01(T.release, T.floorA, t); if (t < T.floorA) { fly(this.holdAt([from[0] + m.way[0] * S * .17, from[1] + m.way[1] * S * .17], -dir * 1.05, 0, -dir * 1.15, size * .92), ground(c), u ** 1.3, 0); p.yaw = -dir * mix(1.05, .3, u); p.roll = -dir * 1.15 * (1 - u); p.up = .5 * (1 - u); p.pull = 1 + .1 * u; p.size = mix(size * .92, size, u); p.near = 1 + u * 2 }
      else { p.x = c; p.yaw = -dir * .3; p.pull = 1 - squash(T.floorA, .30); const cr = smooth(T.floorA + .03, T.leapB, t); p.pull -= .24 * cr; p.pitch = -.45 * cr; p.up = chatter(10, .15) * (1 - cr); p.yaw *= 1 - cr }
    } else if (t < T.floorB) { // misses
      const n = this.toScreen(this.nose[0], this.nose[1] + .005), hit = [n[0], n[1] + size * .19]
      if (t < T.nose) { const u = step01(T.leapB, T.nose, t); fly(ground(c), hit, u ** .9, 0); p.pitch = mix(-.45, -.10, u); p.up = .80 * bump(u, 0, .4, .6, 1) + .08; p.low = .1; this.stretchTo(p, 1 + .28 * Math.sin(u * Math.PI * .8), hit[0] - c, hit[1] - floor); p.near = 3 * (1 - u) + .2; p.size = mix(size, size * .92, u) }
      else { const u = step01(T.nose, T.floorB, t), v = step01(T.nose + .05, T.floorB, t), stay = t < T.nose + .05; fly(hit, ground(a), stay ? 0 : mix(v, v * v, .6), stay ? 0 : S * .16); p.size = mix(size * .92, size, v); p.pull = stay ? .62 : 1 + .12 * v; p.pitch = -.25 * (1 - v); p.roll = -dir * 6.2832 * smooth(0, 1, v); p.up = stay ? .15 : .55 * Math.sin(v * Math.PI); p.near = .3 + 3 * v }
    } else if (t < T.leapC) {
      p.x = a; p.pull = 1 - (t < T.floorB + .07 ? .46 * Math.sin(step01(T.floorB, T.floorB + .06, t) * Math.PI * .6) : .46 * .95 * ring(t, T.floorB + .07, 12, 30)); const d = bump(t, T.floorB + .03, T.floorB + .08, T.leapC - .13, T.leapC - .06), cr = smooth(T.leapC - .11, T.leapC - .01, t); p.roll = d * .16 * Math.sin((t - T.floorB) * 42); p.yaw = d * .35 * Math.sin((t - T.floorB) * 42 + 1); p.pull -= .30 * cr; p.pitch = -.35 * cr; p.up = d * chatter(12, .2)
    } else if (t < T.gulp) {
      const u = step01(T.leapC, T.gulp, t), v = u ** .85; inMouth(1); const to = [p.x, p.y], e = {...p}; Object.assign(p, {yaw: e.yaw * v, roll: e.roll * v}); fly(ground(a), to, v, S * .03); p.size = mix(size, e.size * .86, smooth(.25, 1, u)); p.pitch = mix(-.35, e.pitch, u); p.up = .25 * (1 - u); p.clip = smooth(.80, .95, u); p.near = 3 * (1 - u); this.stretchTo(p, 1 + .25 * Math.sin(u * Math.PI * .85), to[0] - a, to[1] - floor)
    } else { inMouth(t < T.shut ? 1 : 0); p.size *= t < T.smile ? .86 : 1.0; const g = step01(T.smile, T.smile + .2, t); p.up = t < T.shut ? .1 : 0; p.on = t < T.shut ? 1 : smooth(T.smile - .01, T.smile + .02, t) * (1 - smooth(T.back + .08, T.back + .11, t)); p.y += S * (.012 * ring(t, T.smile + .05, 9, 40) - (t < T.smile ? 0 : .015)); p.size *= t < T.smile ? 1 : 1.20; p.roll += .05 * ringS(t, T.smile + .04, 7, 36) }
    p.pitch += p.clip > 0 ? 0 : .14 * smooth(0, 1, p.floor ? 1 : clamp(p.near / 3, 0, 1)) // the floor is seen from above a little
    this.rotation(p)
    if (p.floor) { let low = 9; for (const f of FEET) { const z = f[2] - PIVOT_Z, y = this.R[1] * f[0] + this.R[4] * f[1] + this.R[7] * z; low = Math.min(low, y) } p.y = floor - p.hop + low * p.pull * p.size }
    p.lift = clamp((floor + (BASE) * p.size - p.y) / size, 0, 3); p.ground = floor; this.p = p; return p
  }
  // the centre of the dentures when their front teeth hold the point
  holdAt(point, yaw, pitch, roll, size) { this.rotation({yaw, pitch, roll}); return [point[0] - this.R[6] * .21 * size, point[1] + this.R[7] * .21 * size] }
  stretchTo(p, k, x, y) { const l = Math.hypot(x, y) || 1; p.px = x / l; p.py = -y / l; p.pull = k }
  rotation(p) { // columns; roll * pitch * yaw, y up
    const cy = Math.cos(p.yaw), sy = Math.sin(p.yaw), cx = Math.cos(p.pitch), sx = Math.sin(p.pitch), cz = Math.cos(p.roll), sz = Math.sin(p.roll)
    const m = [cy, sx * sy, -cx * sy, 0, cx, sx, sy, -sx * cy, cx * cy] // pitch * yaw, columns
    for (let i = 0; i < 3; i++) { const x = m[i * 3], y = m[i * 3 + 1]; this.R[i * 3] = cz * x - sz * y; this.R[i * 3 + 1] = sz * x + cz * y; this.R[i * 3 + 2] = m[i * 3 + 2] } }
}

// ---------------------------------------------------------------- effect
export async function create(gl, W, H, options = {}) {
  if (!gl.getExtension('EXT_color_buffer_float') && !gl.getExtension('EXT_color_buffer_half_float')) throw new Error('teeth: no renderable half-float textures')
  const pCopy = program(gl, VS_FULL, FS_COPY), pEnv = program(gl, VS_FULL, FS_ENV), pLight = program(gl, VS_FULL, FS_LIGHT), pComp = program(gl, VS_COMP, FS_COMP), pTeeth = program(gl, VS_TEETH, FS_TEETH), pObj = program(gl, VS_OBJ, FS_OBJ), pDrop = program(gl, VS_DROP, FS_DROP), pStar = program(gl, VS_STAR, FS_STAR)
  const noiseT = noiseTexture(gl), k = 256 / Math.max(W, H), env = target(gl, Math.round(W * k), Math.round(H * k), gl.RGBA8, true), lightT = target(gl, FACES, 1, gl.RGBA16F, false), tile = target(gl, TILE, TILE, gl.RGBA8, true), short = Math.min(W, H)
  const ms = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, ms)
  for (const [format, at] of [[gl.RGBA8, gl.COLOR_ATTACHMENT0], [gl.DEPTH_COMPONENT24, gl.DEPTH_ATTACHMENT]]) { const r = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, r); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, 4, format, TILE, TILE); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, at, gl.RENDERBUFFER, r) }
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('teeth: samples')
  const born = performance.now(), jaws = [false, true].map(upper => { const {vertices, index} = jawModel(upper), va = gl.createVertexArray(), vb = gl.createBuffer(), ib = gl.createBuffer(); gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, vb); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(vertices), gl.STATIC_DRAW); [3, 3, 4].reduce((o, n, i) => { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, n, gl.FLOAT, false, 40, o * 4); return o + n }, 0); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(index), gl.STATIC_DRAW); gl.bindVertexArray(null); if (vertices.length / 10 > 65535) throw new Error('teeth: mesh is too big'); return {va, count: index.length, size: vertices.length / 10} })
  if (options.debug) console.warn("mesh ms", Math.round(performance.now() - born), "jaws", jaws.map(j => j.size + ' / ' + j.count / 3).join(', '))
  const empty = gl.createVertexArray(), dropV = gl.createVertexArray(), dropB = gl.createBuffer(), dropD = new Float32Array(DROPS * FACES * 8); let dropN = 0; gl.bindVertexArray(dropV); gl.bindBuffer(gl.ARRAY_BUFFER, dropB); gl.bufferData(gl.ARRAY_BUFFER, dropD.byteLength, gl.DYNAMIC_DRAW); for (let i = 0; i < 2; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, 4, gl.FLOAT, false, 32, i * 16); gl.vertexAttribDivisor(i, 1) } gl.bindVertexArray(null)
  const soft = gl.createSampler(); for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(soft, a, b)
  let seed = options.seed ?? 1, slots = [], lightOn = false; const restart = s => { seed = s ?? seed + 1; slots = Array.from({length: FACES}, (_, i) => new Face(i, seed)); lightOn = false }; restart(seed)

  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const output = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }, full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }, triangle = () => gl.drawArrays(gl.TRIANGLES, 0, 3)
  const common = (p, camera) => { const u = p.u; if (u.cam) { bind(0, camera, u.cam); gl.bindSampler(0, soft) } if (u.env) bind(1, env.tex, u.env); if (u.noiseT) bind(2, noiseT, u.noiseT); if (u.lightT) bind(3, lightT.tex, u.lightT); gl.uniform2f(u.size, W, H); if (u.envK) gl.uniform2f(u.envK, short / W, short / H) }

  function track(faces, dt) {
    const used = [0, 0, 0, 0]
    for (const p of faces) { const x = (p[39] + p[42]) / 2, y = (p[40] + p[43]) / 2; let best = -1, far = 1e9
      for (let i = 0; i < FACES; i++) { if (used[i] || !slots[i].has) continue; const d = Math.hypot(x - slots[i].ox, y - slots[i].oy) / slots[i].S; if (d < far) { far = d; best = i } }
      if (best < 0 || far > 1.2) best = slots.findIndex((s, i) => !s.has && !used[i]); if (best < 0) continue; used[best] = 1; slots[best].update(p, dt, W, H) }
    for (let i = 0; i < FACES; i++) if (slots[i].has && !used[i]) slots[i].lost += dt }

  function warpUniforms(u, f) { const m = f.m
    gl.uniform4f(u.fO, f.ox, f.oy, f.S, f.chin - f.low); gl.uniform4f(u.fA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.fL, f.up, f.low, f.yl, f.yr); gl.uniform4f(u.mA, m.k, m.up, m.low, m.round); gl.uniform4f(u.mB, m.rollU, m.rollL, m.raise, m.shift)
    gl.uniform4f(u.fC, m.puffL, m.puffR, m.sink, 0); gl.uniform4f(u.fN, f.nose[0], f.nose[1], m.nose, m.noseSide); gl.uniform4f(u.fP, m.bite[0], m.bite[1], m.way[0] * m.tug, m.way[1] * m.tug); gl.uniform4f(u.fD, m.bx, m.by, m.bulge, 0); gl.uniform4fv(u.fE, f.eyes); gl.uniform2f(u.eyeK, m.eye, -m.squint); gl.uniform2f(u.kick, m.kickX, m.kickY) }

  // spit: closed form, any frame without the previous one. Bursts: time, count, speed
  const BURSTS = [T.free - .03, 14, 1.5, T.nose, 8, 1.1, T.shut, 6, .9, T.land, 5, .7]
  function drops(f, t) {
    for (let b = 0; b < BURSTS.length; b += 3) { const s = t - BURSTS[b]; if (s < 0 || s > .7) continue
      const c = b === 3 ? f.toScreen(f.nose[0], f.nose[1] + .03) : b === 9 ? [f.p.x, f.p.ground] : f.toScreen(0, f.m.seam); if (!f['at' + b]) f['at' + b] = c; const o = f['at' + b]
      for (let i = 0; i < BURSTS[b + 1] && dropN < DROPS * FACES; i++) { const h = j => hash(i * 13 + j + b * 7, f.seed * 31 + 5), an = b === 9 ? Math.PI * (h(0) < .5 ? .08 + h(1) * .2 : .72 + h(1) * .2) : h(0) * 6.2832, v = BURSTS[b + 2] * (.35 + .9 * h(1)) * f.S, vx = Math.cos(an) * v, vy = -Math.abs(Math.sin(an)) * v * .8 - .15 * f.S, d = 2.2, q = (1 - Math.exp(-d * s)) / d, g = 5.5 * f.S
        const x = o[0] + vx * q, y = o[1] + vy * q + g * s * s / 2, r = f.S * (.0035 + .0075 * h(2) ** 2), n = dropN++ * 8; dropD[n] = x; dropD[n + 1] = y; dropD[n + 2] = Math.max(r, 1.2); dropD[n + 3] = smooth(0, .03, s) * (1 - smooth(.5, .7, s)); dropD[n + 4] = vx * Math.exp(-d * s) * .008; dropD[n + 5] = (vy * Math.exp(-d * s) + g * s) * .008; dropD[n + 6] = f.id; dropD[n + 7] = 0 } } }

  function dentures(f, t, camera, out) {
    const p = f.p, u = pTeeth.u; if (p.on <= 0) return
    gl.bindFramebuffer(gl.FRAMEBUFFER, ms); gl.viewport(0, 0, TILE, TILE); gl.clearColor(0, 0, 0, 0); gl.clearDepth(1); gl.depthMask(true); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL); gl.disable(gl.BLEND)
    gl.useProgram(pTeeth.p); common(pTeeth, camera); gl.uniform1i(u.slot, f.id); gl.uniform2f(u.jaw, p.up, p.low); gl.uniformMatrix3fv(u.R, false, f.R); gl.uniform3f(u.pull, p.px, p.py, p.pull); gl.uniform3f(u.at, p.x, p.y, p.size); gl.uniform1f(u.grin, t < T.shut ? 0 : 1); gl.uniform1f(u.hidden, p.clip * (t < 1 ? 1 - smooth(T.out, T.free, t) : t < T.smile ? 1 : 1 - smooth(T.smile, T.smile + .08, t)))
    jaws.forEach((j, i) => { gl.uniform1f(u.side, i ? 1 : -1); gl.uniform1f(u.gold, i ? f.gold : 0); gl.bindVertexArray(j.va); gl.drawElements(gl.TRIANGLES, j.count, gl.UNSIGNED_SHORT, 0) })
    gl.disable(gl.DEPTH_TEST); gl.bindFramebuffer(gl.READ_FRAMEBUFFER, ms); gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, tile.fb); gl.blitFramebuffer(0, 0, TILE, TILE, 0, 0, TILE, TILE, gl.COLOR_BUFFER_BIT, gl.NEAREST); gl.bindSampler(0, null); bind(0, tile.tex); gl.generateMipmap(gl.TEXTURE_2D)
    gl.bindFramebuffer(gl.FRAMEBUFFER, out); gl.viewport(0, 0, W, H); const o = pObj.u; gl.useProgram(pObj.p); gl.bindVertexArray(empty); common(pObj, camera); bind(4, tile.tex, o.tile); warpUniforms(o, f)
    let mx = 0, my = 0; if (f.last && f.last.t < t && t - f.last.t < .12) { const s = .5; mx = (p.x - f.last.x) * s; my = (p.y - f.last.y) * s; const l = Math.hypot(mx, my), c = Math.min(1, size(p) * .30 / Math.max(l, 1)); mx *= c; my *= c } f.last = {x: p.x, y: p.y, t}
    const r = p.size * COVER, l = p.floor ? .5 + p.hop / f.size : p.near, off = p.size * (.035 + .05 * Math.min(l, 3)), g = p.floor ? Math.exp(-p.hop / f.size * 3.2) : Math.exp(-p.lift * 2.6)
    gl.uniform4f(o.at, p.x, p.y, p.size, 0); gl.uniform4f(o.move, mx, my, 0, 0); gl.uniform4f(o.shade, off * .4 * f.dir * 0, off, 4.6 + .5 * Math.min(l, 3), (1 - p.clip) * .80 / (1 + .35 * l)); gl.uniform4f(o.ground, p.x, p.ground - p.size * .012, .92 * g * (1 - p.clip), 1 + .5 * (1 - g)); gl.uniform1f(o.clip, p.clip); gl.uniform1f(o.on, p.on)
    const e = r * 1.12 + Math.abs(mx) * .6, h = r * 1.12 + Math.abs(my) * .6 + off; gl.uniform4f(o.box, p.x - e, p.y - h, p.x + e, Math.max(p.y + h, 0)); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4); gl.disable(gl.BLEND)
  }
  const size = p => p.size

  function draw({camera, faces, time: t, dt, target: out = null}) {
    dt = clamp(dt, .001, .1); track(faces, dt)
    for (const s of [gl.DEPTH_TEST, gl.STENCIL_TEST, gl.CULL_FACE, gl.BLEND, gl.SCISSOR_TEST]) gl.disable(s); gl.colorMask(true, true, true, true); gl.blendEquation(gl.FUNC_ADD); for (let i = 0; i < 5; i++) gl.bindSampler(i, null)
    const on = t < END ? slots.filter(f => f.has && f.lost < .6) : []
    if (on.length) {
      output(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, soft); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); triangle(); gl.bindSampler(0, null); gl.bindTexture(gl.TEXTURE_2D, env.tex); gl.generateMipmap(gl.TEXTURE_2D)
      const c = new Float32Array(16).fill(.5); for (const f of on) [205, 425].forEach((q, j) => { c[f.id * 4 + j * 2] = f.raw[q * 3] / W; c[f.id * 4 + j * 2 + 1] = 1 - f.raw[q * 3 + 1] / H })
      output(lightT); full(pLight); bind(0, env.tex, pLight.u.env); gl.uniform4fv(pLight.u.cheeks, c); gl.enable(gl.BLEND); gl.blendColor(0, 0, 0, lightOn ? 1 - Math.exp(-dt * 4) : 1); gl.blendFunc(gl.CONSTANT_ALPHA, gl.ONE_MINUS_CONSTANT_ALPHA); triangle(); gl.disable(gl.BLEND); lightOn = true }
    gl.bindFramebuffer(gl.FRAMEBUFFER, out); gl.viewport(0, 0, W, H); full(pCopy); bind(0, camera, pCopy.u.cam); gl.bindSampler(0, soft); triangle(); dropN = 0
    for (const f of on) { // a bitten chin near the lower edge is pulled aside
      const c = f.toScreen(0, f.chin)[1] / H, d = smooth(.86, .72, c); f.pullWay = [f.dir * mix(.9, .35, d), mix(.25, .94, d)]
      f.mouth(t); f.pose(t, W, H); full(pComp); common(pComp, camera); warpUniforms(pComp.u, f); gl.uniform1i(pComp.u.slot, f.id); gl.uniform1f(pComp.u.cave, f.m.cave); gl.uniform1f(pComp.u.old, f.m.old)
      const m = f.S * .88, x0 = Math.floor(clamp(f.ox - m, 0, W)), x1 = Math.ceil(clamp(f.ox + m, 0, W)), y0 = Math.floor(clamp(f.oy - m, 0, H)), y1 = Math.ceil(clamp(f.oy + m, 0, H)); gl.enable(gl.SCISSOR_TEST); gl.scissor(x0, H - y1, x1 - x0, y1 - y0); triangle(); gl.disable(gl.SCISSOR_TEST) }
    for (const f of on) drops(f, t)
    if (dropN) { gl.useProgram(pDrop.p); common(pDrop, camera); gl.bindVertexArray(dropV); gl.bindBuffer(gl.ARRAY_BUFFER, dropB); gl.bufferData(gl.ARRAY_BUFFER, dropD.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, dropD, 0, dropN * 8); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, dropN); gl.disable(gl.BLEND) }
    for (const f of on) dentures(f, t, camera, out)
    const g = t - T.smile - .12; if (g > 0 && g < .34) for (const f of on) { const a = Math.sin(clamp(g / .34, 0, 1) * Math.PI) ** .8 * (1 - smooth(T.back - .05, T.back + .01, t)), [x, y] = f.toScreen(f.dir * -.045 + f.m.shift, f.m.up + .022), u = pStar.u; gl.useProgram(pStar.p); gl.bindVertexArray(empty); gl.uniform2f(u.size, W, H); gl.uniform4f(u.star, x, y, f.S * .34 * (.5 + .5 * a), a); gl.uniform3f(u.tint, 1, .93, .80); const r = .25 + g * 1.6; gl.uniform2f(u.turn, Math.cos(r), Math.sin(r)); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4); gl.disable(gl.BLEND) }
    gl.bindSampler(0, null); gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart}
}
