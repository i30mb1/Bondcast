// "Rage" face effect: the streamer boils over like a kettle. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const step01 = (a, b, x) => clamp((x - a) / (b - a), 0, 1)
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const back = (x, k = 1.9) => 1 + (k + 1) * (x - 1) ** 3 + k * (x - 1) ** 2                  // ease out with overshoot
const ring = (t, at, rate, freq) => t < at ? 0 : Math.exp(-(t - at) * rate) * Math.cos((t - at) * freq)
const ringS = (t, at, rate, freq) => t < at ? 0 : Math.exp(-(t - at) * rate) * Math.sin((t - at) * freq)
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }

const HEAD = `#version 300 es
precision highp float; precision highp sampler2D;
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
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

// ---------------------------------------------------------------- the smoke: a baked atlas of real little volumes
// 4 shapes x 16 ages. Every cell is a cloud of 3D density marched once with six lamps around it (left, right, top, bottom, front, back),
// so a sprite can later be lit from any side and shades itself like a volume. On the phone the two pictures ship as assets.
const CELL = 160, GRID = 8, NOISE3 = 64
const FS_NOISE3 = `in vec2 uv; uniform float layer; out vec4 o;
float h1(ivec3 p){ uint n=uint(p.x)*1597334677u^uint(p.y)*3812015801u^uint(p.z)*2798796415u; n=(n^(n>>15u))*2246822519u; n=(n^(n>>13u))*3266489917u; return float(n^(n>>16u))/4294967295.; }
vec3 h3(ivec3 p,int s){ return vec3(h1(p+ivec3(s,0,0)*101),h1(p+ivec3(0,s+3,0)*103),h1(p+ivec3(0,0,s+7)*107)); }
float worley(vec3 p,int n,int s){ p*=float(n); ivec3 i=ivec3(floor(p)); vec3 f=fract(p); float d=9.; for(int z=-1;z<=1;z++) for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ ivec3 c=ivec3(x,y,z), k=(i+c+n)%n; vec3 r=vec3(c)+h3(k,s)-f; d=min(d,dot(r,r)); } return 1.-min(sqrt(d),1.); }
float value(vec3 p,int n,int s){ p*=float(n); ivec3 i=ivec3(floor(p)); vec3 f=fract(p); f=f*f*f*(f*(f*6.-15.)+10.); float r=0.; for(int k=0;k<8;k++){ ivec3 c=ivec3(k&1,(k>>1)&1,k>>2); vec3 w=mix(1.-f,f,vec3(c)); r+=w.x*w.y*w.z*h1((i+c)%n+ivec3(s*31,s*17,s*7)); } return r; }
void main(){ vec3 p=vec3(uv,(layer+.5)/${NOISE3}.);
  float a=worley(p,4,1), b=worley(p,8,2), c=worley(p,16,3);
  o=vec4(a*.62+b*.27+c*.11, value(p,4,5)*.55+value(p,8,6)*.3+value(p,16,7)*.15, value(p,4,8)*.55+value(p,8,9)*.3+value(p,16,10)*.15, b*.6+c*.4); } `
const FS_PUFF = `layout(location=0) out vec4 A; layout(location=1) out vec4 B; uniform highp sampler3D noise3;
float age; vec3 off; vec4 blobs[5];
float smax(float a,float b,float k){ float h=max(k-abs(a-b),0.)/k; return max(a,b)+h*h*k*.25; }
float field(vec3 p){ // above zero inside
  vec3 w=texture(noise3,p*.16+off).gbg-.5; w.z=texture(noise3,p*.16+off.zxy+.37).g-.5; vec3 q=p+w*(.45+.70*age);
  float d=-9.; for(int i=0;i<5;i++) d=smax(d,blobs[i].w*(1.+.10*age)-length(q-blobs[i].xyz*(1.+.12*age)),.10);
  float b=texture(noise3,q*.40+off.yzx-vec3(0,age*.10,0)).r, f=texture(noise3,q*.95+off.zyx+vec3(0,age*.16,0)).r;
  d+=(b-.50)*mix(.62,.86,age)+(f-.50)*mix(.24,.40,age); 
  return d-age*age*.10; }
float dens(vec3 p){ float r=length(p); if(r>.97) return 0.; float d=field(p); return smoothstep(0.,mix(.10,.42,age),d)*(1.-smoothstep(.80,.97,r)); }
void main(){
  vec2 g=gl_FragCoord.xy/${CELL}.; ivec2 c=ivec2(g); vec2 q=(fract(g)*2.-1.)*1.03; int n=c.y*${GRID}+c.x, v=n/16; age=float(n%16)/15.; float s=float(v);
  off=vec3(.13,.47,.71)*(s+1.)*1.37;
  for(int i=0;i<5;i++){ float a=float(i)*2.4+s*1.9, k=i==0?0.:.26+.14*fract(sin(float(i)*7.1+s*3.3)*43.7); blobs[i]=vec4(cos(a)*k,sin(a)*k*.9,(fract(sin(float(i)*3.7+s*9.1)*91.3)-.5)*.34,i==0?.50:.27+.13*fract(sin(float(i)*5.3+s*2.1)*57.1)); }
  float T=1., heat=0.; vec3 la=vec3(0), lb=vec3(0); const float dz=.0475; float SG=mix(15.,6.,age);
  vec3 dirs[6]; dirs[0]=vec3(1,0,0); dirs[1]=vec3(-1,0,0); dirs[2]=vec3(0,1,0); dirs[3]=vec3(0,-1,0); dirs[4]=vec3(0,0,1); dirs[5]=vec3(0,0,-1);
  if(dot(q,q)<.96) for(int i=0;i<40;i++){
    vec3 p=vec3(q,.95-dz*float(i)); float d=dens(p); if(d<.004) continue;
    float st=d*SG*dz, tr=exp(-st); float l[6];
    for(int k=0;k<6;k++){ float od=0., at=.03, w=.055; for(int j=0;j<5;j++){ od+=dens(p+dirs[k]*(at+w*.5))*w; at+=w; w*=1.6; } od*=SG; l[k]=.62*exp(-od)+.25*exp(-od*.30)+.13*exp(-od*.08); }
    float gain=T*(1.-tr); la+=vec3(l[0],l[1],l[2])*gain; lb+=vec3(l[3],l[4],l[5])*gain;
    float b=texture(noise3,p*.33+off.zxy+vec3(0,age*.2,0)).r, dd=field(p); heat+=gain*clamp(smoothstep(.0,.42,dd)*.75+(.60-b)*1.6+.25,0.,1.);
    T*=tr; if(T<.01) break; }
  A=vec4(la,lb.x); B=vec4(lb.yz,1.-T,heat); } `

// one puff on the screen: two ages of the atlas mixed, lit by the lamp of the scene, the light from everywhere, the fire and the red face
const VS_SMOKE = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; layout(location=3) in vec4 d; // x y z(S) opacity | two half-axes, px | age shape shadow heat | albedo seed erosion red
uniform vec2 size; uniform sampler2D env; uniform vec4 fire, blush; uniform float S; uniform sampler2D lightT; uniform vec3 lampD; // fire, blush: x y z(S) power
out vec2 q, u0, u1, un; out float mixA; flat out float al, heat, erode; flat out vec3 alb, key, kdir, amb, back, hot, hdir, red, rdir; out vec3 w; out vec2 suv;
const vec2 K=vec2(1./${GRID}.);
vec3 turn(vec3 L,vec2 u,vec2 v){ return vec3(dot(L.xy,u),dot(L.xy,v),L.z); }
void main(){
  q=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; vec2 p=a.xy+b.xy*q.x+b.zw*q.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); suv=vec2(p.x/size.x,1.-p.y/size.y);
  float f=clamp(c.x,0.,1.)*14.999, i=floor(f), s=c.y*16.; mixA=f-i; vec2 z=q*.5+.5; float n0=s+i, n1=n0+1.; u0=(vec2(mod(n0,${GRID}.),floor(n0/${GRID}.))+z)*K; u1=(vec2(mod(n1,${GRID}.),floor(n1/${GRID}.))+z)*K;
  un=q*.17+vec2(d.y,d.y*.37); al=a.w; heat=c.w; erode=d.z; alb=vec3(d.x);
  vec2 u=normalize(b.xy), v=normalize(b.zw); w=vec3(p,a.z);
  vec4 lampK=vec4(texelFetch(lightT,ivec2(0),0).rgb,texelFetch(lightT,ivec2(2,0),0).r*2.-1.); key=mix(vec3(dot(lampK.rgb,vec3(.3,.59,.11))),lampK.rgb,.6)*c.z*1.45; kdir=turn(normalize(vec3(lampK.w*.75,-.62,.55)),u,v);
  vec2 cu=vec2(a.x/size.x,1.-a.y/size.y); vec3 m=textureLod(env,vec2(.5,.62),7.).rgb, e=textureLod(env,clamp(cu,.03,.97),4.5).rgb; amb=m*m*(.55+.45*c.z); back=e*e;
  vec3 F=vec3(fire.xy-a.xy,(fire.z-a.z)*S)/S; float l=length(F); hdir=turn(F/max(l,.01),u,v); hot=vec3(1.,.36,.08)*fire.w/(.06+l*l);
  vec3 R=vec3(blush.xy-a.xy,(blush.z-a.z)*S)/S; l=length(R); rdir=turn(R/max(l,.01),u,v); red=vec3(1.,.10,.05)*blush.w/(.12+l*l); } `
const FS_SMOKE = `in vec2 q, u0, u1, un, suv; in float mixA; in vec3 w; flat in float al, heat, erode; flat in vec3 alb, key, kdir, amb, back, hot, hdir, red, rdir; uniform sampler2D puffA, puffB, noiseT, geo; out vec4 o;
float six(vec4 A,vec4 B,vec3 L){ vec3 k=L*L; return k.x*(L.x>0.?A.x:A.y)+k.y*(L.y>0.?A.z:A.w)+k.z*(L.z>0.?B.x:B.y); }
vec3 blackbody(float t){ return vec3(1.,.20,.018)*t*t*1.15+vec3(1.,.50,.09)*pow(t,5.)*1.15+vec3(1.,.80,.40)*pow(t,12.)*.7; }
void main(){
  vec4 A=mix(texture(puffA,u0),texture(puffA,u1),mixA), B=mix(texture(puffB,u0),texture(puffB,u1),mixA); if(B.z<.004) discard;
  float n=texture(noiseT,un).r*.6+texture(noiseT,un*2.7).g*.4, k=smoothstep(0.,.55+.75*erode,B.z*(1.+erode)+ (n-1.)*erode*1.45+.02); k*=al;
  vec4 g=texture(geo,suv); k*=mix(1.,smoothstep(-.11,.07,w.z-g.z),smoothstep(.3,1.3,g.a)); // hidden behind the head, soft where it touches it
  vec3 c=alb*(key*six(A,B,kdir)*1.25 + amb*(A.x+A.y+A.z*2.+A.w*.6+B.x*1.4)*.17 + back*B.y*.55 + hot*six(A,B,hdir) + red*six(A,B,rdir));
  float t=clamp((B.w/max(B.z,.02)-.12+(n-.5)*.5)*heat,0.,1.3); c=c*(1.-.85*min(heat,1.))+blackbody(t)*B.z*1.35;
  o=vec4(c,B.z)*k; } `
// its shadow and heat for the picture behind
const VS_SHADE = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform vec3 lampD; uniform float S; out vec2 q; flat out vec2 k;
void main(){ q=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; float h=clamp(a.z-.12,.03,.55); vec2 p=a.xy-lampD.xy/lampD.z*h*S*.8+(b.xy*q.x+b.zw*q.y)*1.15; k=vec2(a.w*.55*smoothstep(-.4,.1,a.z)/(1.+h*1.2),a.w); gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); } `
const FS_SHADE = `in vec2 q; flat in vec2 k; out vec4 o; void main(){ float r=dot(q,q), g=max(exp(-r*3.2)-.041,0.); o=vec4(g*k.y,0,0,g*k.x); } `

// the tired ring: a small torus of smoke, marched directly, it rolls through itself
const VS_RING = `uniform vec4 at, form; uniform vec2 size; out vec3 X; uniform sampler2D lightT; flat out vec4 lampK; flat out vec3 amb; uniform sampler2D env; // at: x y px, z(S), px in one S | form: radius, thickness, tilt, roll
void main(){ vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; float e=form.x+form.y*2.1; X=vec3(z*e,0.); vec2 p=at.xy+z*e*at.w; lampK=vec4(texelFetch(lightT,ivec2(0),0).rgb,texelFetch(lightT,ivec2(2,0),0).r*2.-1.); amb=textureLod(env,vec2(.5,.62),7.).rgb; amb*=amb; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); } `
const FS_RING = `in vec3 X; flat in vec4 lampK; flat in vec3 amb; uniform vec4 form; uniform vec2 fade; uniform sampler2D noiseT; out vec4 o; // fade: opacity, falling apart
mat3 M;
float dens(vec3 p){ p=M*p; float a=atan(p.y,p.x+1e-5), l=length(p.xy)-form.x*(1.+.05*sin(a*3.+form.w*.6)+.03*sin(a*5.-form.w)), r=length(vec2(l,p.z)), b=atan(p.z,l+1e-5)-form.w; if(r>form.y*2.) return 0.;
  float n=textureLod(noiseT,vec2(a*.4774648,b*.1591549+a*.1591549),0.).r*.62+textureLod(noiseT,vec2(a*1.1140846+.3,b*.3183099),0.).g*.38; // whole numbers of turns: no seam
  return smoothstep(0.,.45,1.-r/form.y+(n-.5)*(1.1+fade.y)-fade.y*.30); }
void main(){ float c=cos(form.z), s=sin(form.z); M=mat3(1,0,0, 0,c,s, 0,-s,c); vec3 L=normalize(vec3(lampK.w*.75,-.62,.55)); float h=form.x*abs(s)+form.y*1.8, dz=2.*h/26., T=1., lit=0., up=0., k=30./(.05+form.y);
  for(int i=0;i<26;i++){ vec3 p=vec3(X.xy,h-dz*(float(i)+.5)); float d=dens(p); if(d<.01) continue; float q=dz*k*.045, tr=exp(-d*q*2.2), od=0.; for(int j=1;j<4;j++) od+=dens(p+L*form.y*.42*float(j)); float g=T*(1.-tr); lit+=g*(.70*exp(-od*.85)+.30*exp(-od*.18)); up+=g*(.6-.4*clamp(p.y/form.x,-1.,1.)); T*=tr; }
  o=vec4((lampK.rgb*lit*1.35+amb*up*.9)*.92,1.-T)*fade.x; } `

function bakeSmoke(gl, full, triangle) {
  const pN = program(gl, VS_FULL, FS_NOISE3), pP = program(gl, VS_FULL, FS_PUFF), n3 = gl.createTexture(), fb = gl.createFramebuffer()
  gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_3D, n3); gl.texStorage3D(gl.TEXTURE_3D, 1, gl.RGBA8, NOISE3, NOISE3, NOISE3); for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR]]) gl.texParameteri(gl.TEXTURE_3D, a, b) // wrap is REPEAT
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb); gl.viewport(0, 0, NOISE3, NOISE3); full(pN)
  for (let i = 0; i < NOISE3; i++) { gl.framebufferTextureLayer(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, n3, 0, i); gl.uniform1f(pN.u.layer, i); triangle() }
  gl.deleteFramebuffer(fb)
  const side = CELL * GRID, t = target(gl, side, side, [gl.RGBA8, gl.RGBA8], true); gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, side, side); full(pP); gl.uniform1i(pP.u.noise3, 0); gl.enable(gl.SCISSOR_TEST)
  for (let y = 0; y < GRID; y++) for (let x = 0; x < GRID; x += 2) { gl.scissor(x * CELL, y * CELL, CELL * 2, CELL); triangle() } gl.disable(gl.SCISSOR_TEST) // in small pieces: no long stop
  gl.bindTexture(gl.TEXTURE_3D, null)
  for (const x of t.tex) { gl.bindTexture(gl.TEXTURE_2D, x); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAX_LEVEL, 4); gl.generateMipmap(gl.TEXTURE_2D) }
  gl.deleteTexture(n3); return t
}
// ---------------------------------------------------------------- shaders of the face and of the final picture
const VS_GEO = `layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float depth; out vec4 v; out float z;
void main(){ v=b; z=-a.z*depth; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., clamp(a.z*depth*.4,-.98,.98), 1);} `
const FS_GEO = `in vec4 v; in float z; out vec4 o; void main(){ vec3 n=normalize(v.xyz+vec3(0,0,1e-4)); o=vec4(n.xy, z, v.w); } `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `
// texels: key light, mean of the picture, side of the light, skin of the brighter cheek; blended into the old value, so it moves slowly
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks; uniform float k; out vec4 o;
void main(){ vec3 a=textureLod(env,cheeks.xy,2.5).rgb, b=textureLod(env,cheeks.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6);
  int i=int(gl_FragCoord.x); vec3 r=i==0?c*clamp(m*m*1.9+dot(mean,w)*.35+.24,.32,.95):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):(la>lb?a:b); o=vec4(r,k); } `

const WARP = `
uniform vec4 fO, fA, fL, mA, mB, fC, fN, fE, fH, fB[2], fV[4]; uniform vec4 mood, stir; uniform vec2 eyeW; uniform vec4 eyeH; uniform vec2 drop;
// fO ox oy S chin | fA ex ey wl wr | fL up low cornerL cornerR of the picture | mA width up low round | mB rollUp rollLow raise shift | fC puffL puffR jaw muscles, frown of the mouth
// fN nose x y, flare, wrinkles | fE eyes x y x y | fH middle of the head x y, growth x y | fB brow: inner x y, outer x y | mood: anger of the brows, innocence, squint, blink | stir: shift of the head x y, turn, -
vec2 face(vec2 P){ vec2 d=(P-fO.xy)/fO.z; return vec2(dot(d,fA.xy),dot(d,vec2(-fA.y,fA.x))); }
vec4 lens(vec2 q){ // up and low lip of the output at this column, share of the half width, height of the opening
  float x=q.x-mB.w, w=(x>0.?fA.w:fA.z)*mA.x, t=min(abs(x)/w,1.), c=(x>0.?fL.w:fL.z)+mB.z, m=pow(max(1.-t*t,0.),mA.w);
  return vec4(c+(mA.y-c)*m, c+(mA.z-c)*m, t, m); }
float holeAt(vec2 q){ vec4 l=lens(q); float v=min(q.y-l.x,l.y-q.y); return smoothstep(-1.2,1.2,v*fO.z)*smoothstep(.0,.006,l.y-l.x); }
vec2 before(vec2 q){ // the whole head: trembling, swelling, stretching
  vec2 e=q-fH.xy; float g=exp(-pow(dot(e,e)/.40,1.6)); q-=stir.xy*g; q+=vec2(-e.y,e.x)*stir.z*g; q-=e*fH.zw*g; return q; }
vec2 warp(vec2 q){
  for(int n=0;n<2;n++){ float s=n==0?-1.:1., k=eyeW[n]/.105; vec4 b=fB[n]; // brows: the inner ends go down and together, the outer ends up; innocent - all up
    vec2 di=vec2(-s*.026*k,drop[n])*mood.x+vec2(s*.004,-.062)*mood.y, dm=vec2(-s*.012*k,drop[n]*.55)*mood.x+vec2(0.,-.052)*mood.y, dx=vec2(0,-.020)*mood.x+vec2(0,-.020)*mood.y, mid=mix(b.xy,b.zw,.45);
    vec2 r=vec2(max(k,.55),1.); vec2 a=(q-b.xy-di)/r; float wd=max(drop[n]/.075,1.); wd=mix(1.,wd,min(mood.x,1.)); float g=exp(-dot(a,a)/(.0060*wd)); q-=di*g; a=(q-mid-dm)/r; g=exp(-dot(a,a)/(.0048*wd))*.8; q-=dm*g; a=(q-b.zw-dx)/r; q-=dx*exp(-dot(a,a)/.0055);
    vec2 c=n==0?fE.xy:fE.zw, e=q-c; g=exp(-e.x*e.x/(.0085*k*k+.001)-e.y*e.y/.0052); q.y+=e.y*min(mood.z,2.)*g; q.x+=e.x*.10*min(mood.z,1.)*g;
    if(mood.w>.001){ vec2 h=n==0?eyeH.xy:eyeH.zw; e=q-c; float t=e.x/(eyeW[n]*1.22), v=sqrt(max(1.-t*t,0.)), yc=mix(-h.x,h.y*1.05,mood.w)*v, sh=yc+h.x*v+.011*smoothstep(0.,.25,mood.w)*step(.002,h.x)*min(v*3.,1.); if(e.y<yc) q.y-=sh*(1.-smoothstep(0.,max(.125,(h.x+h.y)*1.75),yc-e.y)); } } // the lid slides down like skin
  { vec2 e=q-fN.xy; float g=exp(-e.x*e.x/.0075-pow(e.y-.012,2.)/.0022); q.x-=e.x*.36*fN.z*g; q.y+=(.010+e.y*.25)*fN.z*g; q.y+=.020*fN.w*exp(-e.x*e.x/.004-pow(e.y+.05,2.)/.008); } // nostrils
  for(int n=0;n<2;n++){ float w=n==0?-fA.z:fA.w, k=n==0?fC.x:fC.y; vec2 e=q-vec2(w*mix(1.80,2.05,clamp(k-1.,0.,1.)),.015); float g=exp(-dot(e,e)/(.0165+.013*clamp(k-1.,0.,1.))); q-=e*clamp(.36*k*g,-.3,.52); }
  float x=q.x-mB.w*exp(-q.y*q.y/.03), s=x>0.?1.:-1., w=s>0.?fA.w:fA.z, wo=w*mA.x, a=abs(x); vec4 l=lens(vec2(x+mB.w,q.y)); float t2=l.z*l.z, cs=s>0.?fL.w:fL.z;
  float out1=max(max(l.x-q.y,q.y-l.y),0.), gy=1.-(q.y<l.x?smoothstep(.02,.125,out1):smoothstep(.03,.21,out1)), xs=a<wo?mix(a,a/mA.x,gy):a+(w-wo)*(1.-smoothstep(wo,wo+.24,a))*gy;
  float su=mix(fL.x,cs,t2), sl=mix(fL.y,cs,t2), hx=1.-smoothstep(wo,wo*2.2,a), y=q.y;
  if(q.y<l.x){ float d=l.x-q.y; y=q.y+(su-mB.x*l.w-l.x)*(1.-smoothstep(.012,.150,d))*hx; }
  else if(q.y>l.y){ float d=q.y-l.y, jaw=(fL.y+mB.y-mA.z)*(1.-smoothstep(.22,.56,a)), lip=(sl+mB.y*l.w-l.y)*hx, sh=mix(lip,jaw,smoothstep(0.,mix(.24,.08,clamp(mB.y*20.,0.,1.)),d)); y=q.y+sh*(1.-smoothstep(fO.w*.80,fO.w+.34,d)); }
  else y=mix(su,sl,(q.y-l.x)/max(l.y-l.x,1e-4));
  return vec2(s*xs,y); }
`
// is the forehead bare where the vessel goes, or is there hair over it
const VS_FACE = `uniform sampler2D env; uniform vec4 fO, fA, fV[4]; uniform vec2 size, brow; out vec2 uv; flat out vec2 bare;
vec3 at(vec2 q){ vec2 p=fO.xy+(fA.xy*q.x+vec2(-fA.y,fA.x)*q.y)*fO.z; return textureLod(env,vec2(p.x/size.x,1.-p.y/size.y),.8).rgb; }
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); vec3 k=at(brow)+.03; float lk=dot(k,vec3(1));
  for(int n=0;n<2;n++){ float worst=0.; for(int i=0;i<4;i++){ vec4 a=fV[n*2+(i>>1)]; vec3 c=at((i&1)==0?a.xy:a.zw)+.03; float l=dot(c,vec3(1)); worst+=abs(log(l/lk))*.8+length(c/l-k/lk)*5.; } bare[n]=1.-smoothstep(.30,.60,worst*.25); } } `
// half-size buffers around the face. A: where to take the picture from (S), mouth, height of the opening here | B: slope of the relief, folds, vein | C: place in the face, eyes, -
const FS_FACE = WARP + `in vec2 uv; uniform vec2 size; uniform sampler2D noiseT; uniform vec2 vein; uniform float time; layout(location=0) out vec4 A; layout(location=1) out vec4 B; layout(location=2) out vec4 C;
float seg(vec2 p,vec2 a,vec2 b){ vec2 d=b-a; return length(p-a-d*clamp(dot(p-a,d)/dot(d,d),0.,1.)); }
flat in vec2 bare; vec2 veinAt(vec2 q,int n){ // swollen branching vessel: height, core
  vec4 a=fV[n*2], b=fV[n*2+1]; float w=.0135*(1.+.35*vein.x); q+=(textureLod(noiseT,q*1.7+float(n)*.3,0.).rg-.5)*.034;
  vec2 m=mix(a.xy,a.zw,.5), e=a.zw-a.xy, p=vec2(-e.y,e.x); float d=min(seg(q,a.xy,m+p*.16),seg(q,m+p*.16,a.zw)), d2=min(seg(q,m+p*.16,b.xy),seg(q,mix(m+p*.16,b.xy,.6),b.zw)); d=min(d,d2+.0030);
  float r=d/w; return vec2(exp(-r*r)*w*1.25, exp(-r*r*.55)); }
float relief(vec2 q,out float fold,out float ves){
  float h=0.; fold=0.; ves=0.; vec2 g0=mix(fB[0].xy,fB[1].xy,.5); float gap=max(abs(fB[1].x-fB[0].x),.05);
  { vec2 e=q-g0-vec2(0,.030); float a=mood.x*.95, l=exp(-e.y*e.y/.0030); // two folds between the brows and the wrinkled bridge
    for(int n=0;n<2;n++){ float s=n==0?-1.:1., d=e.x-s*(gap*.27+e.y*.16*-1.)-.003; float f=exp(-d*d/.00007)*l*a; h-=.0125*f; fold+=f; }
    h+=.010*exp(-e.x*e.x/(gap*gap*.02+.0002))*l*a; for(int n=0;n<2;n++){ vec2 c=(n==0?fB[0].xy:fB[1].xy)+vec2(0.,.055)*mood.x-q; h+=.012*a*exp(-dot(c,c)/.0026); }
    vec2 b=q-vec2(mix(g0.x,fN.x,.35),mix(g0.y,fN.y,.42)); float f=exp(-b.x*b.x/.0011-b.y*b.y/.0007)*max(fN.w,0.); h+=.0045*sin(b.y*230.+b.x*b.x*1500.)*f; }
  { vec2 e=q-g0+vec2(0,.105); float yy=e.y+.55*e.x*e.x+.012*sin(e.x*23.); float f=exp(-e.x*e.x/.013-yy*yy/.0013)*mood.y; h+=.0040*cos(yy*175.)*f; } // surprised forehead
  for(int n=0;n<2;n++){ float s=n==0?-1.:1., ww=n==0?fA.z:fA.w, k=ww/.115; float px=(q.x-mB.w)*s/ww, y=q.y;
    float v=clamp((y+.165)/.215,0.,1.), d=(px*.115-max(mA.x-1.,0.)*.13*v-(.070+.085*pow(v,.62)))*.9, a=fN.w*sin(v*3.1416); float f=exp(-d*d/.00022)*a; h+=-.0095*f+.011*exp(-pow((d-.026)/.022,2.))*a; fold+=f*.6; // from the nostril round the mouth
    vec2 e=vec2((px-1.80)*.115,y-.015); h+=(n==0?fC.x:fC.y)*.046*exp(-dot(e,e)/.0090);
    e=vec2((px-2.75)*.115,y-.085); h+=fC.z*.020*exp(-e.x*e.x/.0016-e.y*e.y/.0060); // jaw muscle
    vec2 vn=veinAt(q,n)*vein.x*bare[n]; h+=vn.x; ves=max(ves,vn.y); }
  { float dy=q.y-(fL.y+mA.z)*.5-fO.w*.40, x=q.x-mB.w; float f=exp(-dy*dy/.00025-x*x/.006)*fC.w; h-=.008*f; fold+=f*.4; h+=.014*exp(-pow(q.y-fO.w*.78-mA.z,2.)/.0030-x*x/.0050)*fC.w; } // the chin is pushed up
  return h; }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, b=min(P,size-P)/min(size.x,size.y); vec2 be=1.-exp(-b/.05); vec2 q=face(P); float edge=be.x*be.y*(1.-smoothstep(.70,1.0,length(q-vec2(0,-.12))));
  vec2 q0=q; q=mix(q,before(q),edge); vec2 s=mix(q0,warp(q),edge), d=s-q0;
  float f,v,f1,v1,e=2./fO.z, h=relief(q,f,v); vec2 g=vec2(relief(q+vec2(e,0),f1,v1)-h,relief(q+vec2(0,e),f1,v1)-h)/e; g/=1.+length(g)*.45; g*=edge;
  vec4 l=lens(q); A=vec4(d, holeAt(q)*edge, min(q.y-l.x,l.y-q.y)); B=vec4(g,f*edge,v*edge);
  float ey=0.; for(int n=0;n<2;n++){ vec2 c=(s-(n==0?fE.xy:fE.zw))/vec2(eyeW[n]*1.18,.034); ey=max(ey,1.-smoothstep(.7,1.15,length(c))); }
  float lx=(q.x-mB.w)/((q.x>mB.w?fA.w:fA.z)*mA.x); 
  C=vec4(s*.4+.5,ey,l.w); } `

const VS_COMP = `uniform sampler2D lightT; out vec2 uv; flat out vec4 key; flat out vec3 mean, skin, sun;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); key=vec4(texelFetch(lightT,ivec2(0),0).rgb,texelFetch(lightT,ivec2(2,0),0).r*2.-1.); mean=texelFetch(lightT,ivec2(1,0),0).rgb; skin=texelFetch(lightT,ivec2(3,0),0).rgb; sun=normalize(vec3(key.w*.55,-.62,.72)); } `
const FS_COMP = `in vec2 uv; flat in vec4 key; flat in vec3 mean, skin, sun; out vec4 o;
uniform sampler2D cam, env, fA_, fB_, fC_, geo, noiseT, smoke, shade, tile; uniform vec2 size; uniform vec4 fO, fA;
uniform vec4 shake;   // shift px, zoom, heat of the air
uniform vec4 wave;    // blast: x y radius px, strength px
uniform vec4 flush;   // height of the column (face units, y), strength, beat, glow in the mouth
uniform vec4 sootK;   // strength, height from which it has fallen off, time, smoke is hot 0..1
uniform vec4 fire;    // x y z(S) power
uniform vec4 teeth;   // centre px, size px, on
uniform vec4 mouth;   // cave, how far it is open, low lip, shift
uniform vec4 look;    // eyes right, left (face units)
uniform float show;
vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); } vec2 toUv(vec2 p){ return vec2(p.x/size.x,1.-p.y/size.y); }
vec4 soft(sampler2D t,vec2 u){ // smooth enlargement of the small smoke picture: four reads
  vec2 ts=vec2(textureSize(t,0)), p=u*ts-.5, i=floor(p), f=p-i, f2=f*f, f3=f2*f; vec2 w0=(1.-3.*f+3.*f2-f3)/6., w1=(4.-6.*f2+3.*f3)/6., w3=f3/6., w2=1.-w0-w1-w3, g0=w0+w1, g1=w2+w3, h0=(i-.5+w1/g0)/ts, h1=(i+1.5+w3/g1)/ts;
  return (textureLod(t,h0,0.)*g0.x+textureLod(t,vec2(h1.x,h0.y),0.)*g1.x)*g0.y+(textureLod(t,vec2(h0.x,h1.y),0.)*g0.x+textureLod(t,h1,0.)*g1.x)*g1.y; }
vec3 tone(vec3 c){ return mix(c,.60+.40*(1.-exp(-(c-.60)/.40)),step(.60,c)); }
void main(){
  float mn=min(size.x,size.y), S=fO.z; vec2 P=vec2(uv.x,1.-uv.y)*size, mid=size*.5; P=mid+(P-mid)/shake.z+shake.xy; vec2 us=toUv(P);
  vec2 b=min(P,size-P)/mn, be=1.-exp(-b/.05); float edge=be.x*be.y;
  // hot air bends what is behind it
  vec4 sh=texture(shade,us); vec2 n1=textureLod(noiseT,P/S*vec2(1.5,.9)+vec2(0,sootK.z*1.5),0.).rg-.5, n2=textureLod(noiseT,P/S*vec2(3.4,2.2)+vec2(.3,sootK.z*2.6),0.).ba-.5; vec2 hz=(n1*.6+n2*.4)*(sh.r*.030+shake.w)*S*edge;
  { vec2 d=P-wave.xy; float r=length(d)+1., k=(r-wave.z)/(S*.13); hz+=d/r*wave.w*exp(-k*k)*k*edge; }
  P+=hz; vec2 u=toUv(P);
  vec4 A=texture(fA_,u), B=texture(fB_,u), C=texture(fC_,u), G=texture(geo,u); vec2 ey=vec2(-fA.y,fA.x); vec2 s=(C.xy-.5)*2.5, Q=P+(fA.xy*A.x+ey*A.y)*S; G=texture(geo,toUv(Q)); vec3 raw=texture(cam,toUv(Q)).rgb, c=lin(raw); float cover=smoothstep(.2,1.2,G.a);
  // what is skin: the colour of the cheek, on the face or below it
  float lc=dot(raw,vec3(1)), ls=dot(skin,vec3(1)); vec3 dq=raw/(lc+.05)-skin/(ls+.05); vec2 q=(P-fO.xy)/S; q=vec2(dot(q,fA.xy),dot(q,ey));
  float faceIn=smoothstep(1.25,1.9,G.a), neck=smoothstep(.10,.30,q.y)*(1.-smoothstep(.30,.62,abs(q.x)))*(1.-smoothstep(.75,1.25,q.y)); // the neck too
  float like=(1.-smoothstep(.26,.62,length(dq)*3.4*smoothstep(.10,.5,lc)))*smoothstep(.08,.30,lc/ls), sk=max(like*max(faceIn,neck),faceIn*.80*smoothstep(.02,.16,lc/ls)); sk*=1.-C.z*.85;
  vec3 N0=vec3(G.xy,sqrt(max(0.,1.-dot(G.xy,G.xy)))), N=normalize(vec3(-(fA.xy*B.x+ey*B.y),1.)); float big=max(texture(noiseT,s*1.3+.2).r*.55+texture(noiseT,s*3.1).g*.45,0.);
  // relief of the folds and the swelling, lit by the lamp of the scene
  float df=dot(N,sun)/sun.z; vec3 dark=pow(vec3(clamp(df,.10,1.9)),vec3(.80,1.05,1.10)); c*=mix(vec3(1),dark,.92*mix(.45,1.,like)*step(.001,cover)); c*=1.-vec3(.30,.45,.45)*clamp(B.z,0.,1.);
  // blood: a hot column that rises like in a thermometer
  float yy=q.y+(big-.5)*.16+.018*sin(q.x*21.+sootK.z*5.), col=1.-smoothstep(-.05,.10,flush.x-yy), front=exp(-pow((flush.x+.03-yy)/.075,2.)); 
  float blood=clamp(col*(.80+.45*(big-.4))+.0,0.,1.)*flush.y*sk; float lv=lum(c); vec3 al=c/max(lv,.002);
  vec3 redc=vec3(1.18,.30,.235)*mix(vec3(lv),c,.35)*1.10; c=mix(c,redc,blood*.90); 
  float heat=flush.y*sk*(front*.9+col*(.30+.40*flush.z)); c+=vec3(.34,.030,.012)*heat*(.18+.82*lv/(lv+.12))*(.35+lum(key.rgb));  // glows from inside
  { vec3 H=normalize(sun+vec3(0,0,1)); vec3 Nn=normalize(vec3(N0.xy*.9+N.xy*.8,N0.z)); c+=key.rgb*(pow(max(dot(Nn,H),0.),38.)*.16)*blood*(.5+big)*smoothstep(.25,.8,lc/ls); } // hot skin sweats
  c=mix(c,c*vec3(.86,.62,.74),clamp(B.w,0.,1.)*.55*sk);
  // soot: black dust, thick round the mouth, clean where the eyes were shut
  if(sootK.x>0.){ float n=texture(noiseT,s*2.3+.4).b*.5+texture(noiseT,mat2(.8,.6,-.6,.8)*s*5.3).a*.3+texture(noiseT,mat2(.6,.8,-.8,.6)*s*9.7).r*.2, rm=length((s-vec2(0,-.03))*vec2(1.,.85)), eyes=0.; for(int i=0;i<2;i++){ vec2 e=(s-(i==0?look.xy:look.zw))/vec2(.125,.070); eyes=max(eyes,exp(-pow(dot(e,e),1.5))); }
    // director: a blast mark, not a mask - soot rays from the mouth and a few smudges, most of the skin stays clean
    vec2 v=s-vec2(0,-.02); float a=atan(v.y,v.x+1e-5)*.1591549, ray=textureLod(noiseT,vec2(a*3.,rm*.35+.17),1.).r*.6+textureLod(noiseT,vec2(a*7.,rm*.55+.6),1.).g*.4, big2=textureLod(noiseT,s*.9+.63,1.).r;
    float core=smoothstep(.30,.72,1.02-rm*2.15+(ray-.5)*1.5+(n-.5)*.35), spot=smoothstep(.60,.76,big2*.62+n*.42)*(1.-smoothstep(.62,.85,rm))*(1.-smoothstep(.20,.29,abs(s.x)))*.75;
    float m=max(core,spot)*(1.-eyes)*(.72+.56*(n-.3)), fall=smoothstep(-.02,.05,s.y-sootK.y+(n-.5)*.35); m*=sootK.x*max(like,faceIn*.55)*faceIn*(1.-C.z)*fall;
    vec3 sc=vec3(.030,.027,.025)*(.35+lum(c)/max(lum(lin(skin)),.02))+.004*key.rgb; c=mix(c,mix(c*.30,sc,.55),clamp(m,0.,.86)); }
  // light of the fire on the head, the neck and what is near
  if(fire.w>0.){ vec3 F=vec3((fire.xy-P)/S,fire.z-max(G.z,-.3)*cover-.0); float l2=dot(F,F); vec3 nn=normalize(vec3(N0.xy+N.xy*.6,N0.z)); float nl=mix(.5,max(dot(nn,F/sqrt(l2))*.85+.15,0.),cover); c+=(c/(lum(c)*.55+.06)*.10+.05)*vec3(1.,.42,.13)*fire.w*nl/(.10+l2)*mix(.25,1.,cover); }
  // shadow of the smoke
  c*=1.-vec3(.62,.58,.55)*min(sh.a*1.1,1.)*edge;
  // mouth
  float hole=A.z*mouth.x; if(hole>.002){
    float in1=A.w, deep=smoothstep(0.,.07,in1); vec3 e=lin(textureLod(env,u,5.).rgb), K=key.rgb*.6; vec2 l=q-vec2(mouth.w,mouth.z);
    vec3 t=mix(vec3(.06,.011,.010)*(K*.8+e),vec3(.012,.003,.003),deep); float g=flush.w, tw=.62*(fA.z+fA.w)*.9;
    float tx=l.x/(tw*.62), ty=(l.y+.030)/.085, tn=1.-tx*tx*tx*tx-ty*ty; if(tn>0.){ float gr=textureLod(noiseT,q*13.,1.5).r, bk=smoothstep(-1.02,-.1,ty); vec3 nt=normalize(vec3(tx*.8-sign(tx)*.5*exp(-abs(tx)*9.),ty*1.1-.25,.65)); vec3 tg=vec3(.34,.070,.065)*(K*max(dot(nt,sun)+.25,0.)+e)*mix(.10,1.,bk*bk)*(.8+.4*gr)+K*.28*pow(max(dot(nt,normalize(sun+vec3(0,0,1))),0.),26.)*(.4+1.2*gr*gr)*bk; t=mix(t,tg,smoothstep(0.,.3,tn)*smoothstep(.075,.14,mouth.y)); t+=vec3(1.,.25,.04)*g*.5*(1.-bk)*smoothstep(0.,.3,tn); }
    vec2 gc=(q-vec2(mouth.w,mouth.z-mouth.y*.52))/vec2(tw*.75,mouth.y*.36+.01); float gd=dot(gc,gc), fl=textureLod(noiseT,q*5.+vec2(0,sootK.z*2.5),0.).r; t+=(vec3(1.,.20,.02)*exp(-gd*1.1)*1.3+vec3(1.,.62,.18)*exp(-gd*3.)*1.6)*g*(.5+fl); // fire coming up the throat
    vec2 tq=(P-teeth.xy)/(teeth.z*.92); tq.y=-tq.y; if(teeth.w>0.&&max(abs(tq.x),abs(tq.y))<1.){ vec4 T=texture(tile,tq*.5+.5); vec3 tc=lin(T.rgb/max(T.a,.01)); tc*=mix(vec3(.16,.10,.09),vec3(1.),smoothstep(-.002,.030,in1)); tc+=tc*vec3(1.,.35,.08)*g*1.5; t=mix(t,tc,T.a*teeth.w); }
    c=mix(c,t,hole); }
  // smoke and fire over everything
  vec2 us2=toUv(P-hz*.6); vec4 m=soft(smoke,us2); vec3 mc=tone(m.rgb/max(m.a,.002))*min(m.a,1.); c=c*(1.-min(m.a,1.))+mc;
  if(sootK.w>0.){ vec3 g=textureLod(smoke,us2,3.).rgb*.55+textureLod(smoke,us2,4.6).rgb*.6; c+=max(g-g.b*1.4,0.)*.16*sootK.w; } // glow of the flame in the lens
  c=mix(lin(texture(cam,uv).rgb),c,show); o=vec4(sqrt(max(c,0.)),1.); } `

// sparks and falling soot, full size
const VS_BIT = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 z; flat out vec4 k; void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; k=b; float l=length(a.zw); vec2 e=l>.01?a.zw/l:vec2(1,0), n=vec2(-e.y,e.x); vec2 p=a.xy+e*z.x*(l*.5+b.x)+n*z.y*b.x; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); } ` // place, streak | radius, light, darkness, heat
const FS_BIT = `in vec2 z; flat in vec4 k; out vec4 o; void main(){ float d=max(1.-dot(z,z),0.); vec3 c=(vec3(1.,.42,.09)*k.w+vec3(1.,.85,.5)*k.w*k.w*pow(d,3.))*k.y*d; o=vec4(c,min(k.z*d*2.,1.)); } `

// the denture tile
const VS_TEETH = `layout(location=0) in vec3 a; layout(location=1) in vec3 b; layout(location=2) in vec4 c; uniform sampler2D lightT; uniform vec2 jaw; uniform mat3 R; uniform float side;
out vec3 n, m; out vec4 info; flat out vec4 key; flat out vec3 amb, sun; const float LENS=4.2;
void main(){ float t=side>0.?jaw.x:-jaw.y, co=cos(t), si=sin(t); vec3 p=a, v=b; p.z-=HINGE; p.yz=vec2(p.y*co+p.z*si,p.z*co-p.y*si); v.yz=vec2(v.y*co+v.z*si,v.z*co-v.y*si); p.z+=HINGE-.16;
  p=R*p; v=R*v; n=vec3(v.x,-v.y,v.z); m=a; info=c; vec2 s=p.xy*LENS/(LENS-p.z); key=vec4(texelFetch(lightT,ivec2(0),0).rgb,texelFetch(lightT,ivec2(2,0),0).r*2.-1.); amb=texelFetch(lightT,ivec2(1,0),0).rgb; sun=normalize(vec3(key.w*.55,-.62,.72)); gl_Position=vec4(s/.92,-p.z*.6,1); } `
const FS_TEETH = `in vec3 n, m; in vec4 info; flat in vec4 key; flat in vec3 amb, sun; uniform sampler2D noiseT; out vec4 o; float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
void main(){ bool tooth=info.y>.5; vec4 nz=texture(noiseT,(tooth?vec2(info.y*.37+m.x*.55+m.z*.4,m.y*.5):vec2(m.x*1.3+m.z*.9,m.y*1.6+m.z*.5))); vec3 N=normalize(normalize(n)+vec3(nz.xy-.5,0.)*(tooth?.07:.14)); N.z=max(N.z,.02); N=normalize(N);
  vec3 K=mix(vec3(lum(key.rgb)),key.rgb,.4), am=mix(vec3(lum(amb)),amb,.4)*1.1+K*.14; float nl=dot(N,sun), occ=info.x*mix(1.,.35,info.w); vec3 c;
  if(tooth){ float v=info.z; vec3 base=mix(vec3(.90,.74,.52),vec3(1.,.95,.85),smoothstep(.0,.42,v)), w=vec3(.50,.42,.34), d=max((nl+w)/(1.+w),0.); c=base*(K*d*.95+am)*pow(vec3(occ),vec3(.75,1.02,1.12)); }
  else { vec3 w=vec3(.62,.24,.26), d=max((nl+w)/(1.+w),0.); c=mix(vec3(.55,.12,.12),vec3(.80,.28,.27),nz.z)*(K*d*.9+am*.8)*pow(vec3(occ),vec3(.80,1.10,1.06)); }
  vec3 H=normalize(sun+vec3(0,0,1)); float nh=max(dot(N,H),0.); c+=K*(pow(nh,160.)*.9+pow(nh,24.)*.10)*smoothstep(.15,.75,occ); if(!tooth) c*=mix(.025,1.,smoothstep(-.03,.20,m.z)); o=vec4(sqrt(c),1.); } `
// ---------------------------------------------------------------- GL helpers
function program(gl, vertex, fragment) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type)
    gl.shaderSource(h, HEAD + body); gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + body.slice(0, 160))
    gl.attachShader(p, h); gl.deleteShader(h)
  }
  gl.linkProgram(p)
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p))
  const u = {}
  for (let i = 0, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i < n; i++) { const name = gl.getActiveUniform(p, i).name; u[name.replace('[0]', '')] = gl.getUniformLocation(p, name) }
  return {p, u}
}

function target(gl, w, h, formats, mip, depth) {
  const fb = gl.createFramebuffer(), tex = [], buffers = []
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb)
  for (let i = 0; i < formats.length; i++) {
    const t = gl.createTexture()
    gl.bindTexture(gl.TEXTURE_2D, t)
    gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, formats[i], w, h)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, t, 0)
    tex.push(t); buffers.push(gl.COLOR_ATTACHMENT0 + i)
  }
  if (depth) { const d = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, d); gl.renderbufferStorage(gl.RENDERBUFFER, gl.DEPTH_COMPONENT16, w, h); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, d) }
  gl.drawBuffers(buffers)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('eyes effect: framebuffer')
  return {fb, tex, w, h}
}

function stream(gl, count, sizes, instanced, indices) {
  let stride = 0
  for (const s of sizes) stride += s
  const va = gl.createVertexArray(), bo = gl.createBuffer(), data = new Float32Array(count * stride)
  gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, bo); gl.bufferData(gl.ARRAY_BUFFER, data.byteLength, gl.DYNAMIC_DRAW)
  let offset = 0
  for (let i = 0; i < sizes.length; i++) {
    gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, sizes[i], gl.FLOAT, false, stride * 4, offset * 4)
    if (instanced) gl.vertexAttribDivisor(i, 1)
    offset += sizes[i]
  }
  if (indices) gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, indices)
  gl.bindVertexArray(null)
  return {va, bo, data, stride, max: count, n: 0}
}

function upload(gl, s) {
  gl.bindVertexArray(s.va); gl.bindBuffer(gl.ARRAY_BUFFER, s.bo)
  gl.bufferData(gl.ARRAY_BUFFER, s.data.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, s.data, 0, s.n * s.stride)
}

// tileable smooth noise, the same as in the liquid effect
function noiseTexture(gl) {
  const N = 256, d = new Float32Array(N * N * 4)
  for (let c = 0; c < 4; c++) {
    let lo = 9, hi = -9
    for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) {
      let sum = 0, amp = 1
      for (let cells = 8; cells <= 32; cells *= 2) {
        const u = x / N * cells, v = y / N * cells, i = Math.floor(u), j = Math.floor(v)
        let a = u - i, b = v - j
        a = a * a * a * (a * (a * 6 - 15) + 10); b = b * b * b * (b * (b * 6 - 15) + 10)
        const x0 = i + c * 101 + cells * 7, x1 = (i + 1) % cells + c * 101 + cells * 7, y0 = j + c * 57, y1 = (j + 1) % cells + c * 57
        sum += amp * mix(mix(hash(x0, y0), hash(x1, y0), a), mix(hash(x0, y1), hash(x1, y1), a), b)
        amp *= .45
      }
      d[(y * N + x) * 4 + c] = sum; lo = Math.min(lo, sum); hi = Math.max(hi, sum)
    }
    for (let i = c; i < d.length; i += 4) d[i] = (d[i] - lo) / (hi - lo)
  }
  const t = gl.createTexture()
  gl.bindTexture(gl.TEXTURE_2D, t)
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, N, N, 0, gl.RGBA, gl.FLOAT, d); gl.generateMipmap(gl.TEXTURE_2D)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.REPEAT); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.REPEAT)
  return t
}

// all triangles of the mesh turned the same way, so that normals can be summed
function orient(tri) {
  const n = tri.length / 3, edges = new Map(), done = new Uint8Array(n), queue = [0]
  const key = (a, b) => a < b ? a * 1000 + b : b * 1000 + a
  for (let i = 0; i < n; i++) for (let k = 0; k < 3; k++) { const e = key(tri[i * 3 + k], tri[i * 3 + (k + 1) % 3]); if (!edges.has(e)) edges.set(e, []); edges.get(e).push(i) }
  done[0] = 1
  while (queue.length) {
    const i = queue.pop()
    for (let k = 0; k < 3; k++) {
      const a = tri[i * 3 + k], b = tri[i * 3 + (k + 1) % 3]
      for (const j of edges.get(key(a, b))) {
        if (done[j]) continue
        done[j] = 1; queue.push(j)
        for (let m = 0; m < 3; m++) if (tri[j * 3 + m] === a && tri[j * 3 + (m + 1) % 3] === b) { const s = tri[j * 3]; tri[j * 3] = tri[j * 3 + 1]; tri[j * 3 + 1] = s; break }
      }
    }
  }
  return tri
}

// ---------------------------------------------------------------- story, seconds
const T = {
  full: 1.10, jets: [1.20, 1.58, 1.72, 2.08, 2.20, 2.62], // the column is at the top; three blows of steam: from, to
  hold: 2.62, roar: 2.80, fire: 2.99, shut: 3.70, calm: 3.84,          // cheeks full; mouth torn open; closed; silence
  blink: 3.98, ring: 4.26, fall: 4.62, clean: 5.06, end: 5.45 }
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const FILL = [[7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163], [249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390], [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]]
const POINTS = 468, PUFFS = 340, BITS = 200, TILE = 640, CAMERA = 2.6, NONE = -99
const jetPower = t => { let p = 0; for (let i = 0; i < 6; i += 2) p = Math.max(p, bump(t, T.jets[i], T.jets[i] + .04, T.jets[i + 1] - .10, T.jets[i + 1]) * (.72 + .14 * i / 1)); return Math.min(p, 1.25) }
const roarOpen = t => t < T.roar ? 0 : back(step01(T.roar, T.roar + .13, t), 2.0) * (1 - smooth(T.shut - .16, T.shut + .04, t))
const firePower = t => bump(t, T.fire, T.fire + .07, T.fire + .36, T.fire + .56)

// ---------------------------------------------------------------- the face
class Face {
  constructor() { this.raw = new Float32Array(478 * 3); this.nrm = new Float32Array(POINTS * 3); this.flip = 0; this.has = false }
  across(i) { return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S }
  down(i) { return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S }
  at(i) { return [this.across(i), this.down(i)] }
  toScreen(x, y) { return [this.ox + (x * this.ex - y * this.ey) * this.S, this.oy + (x * this.ey + y * this.ex) * this.S] }
  moved(x, y) { const m = this.m, h = this.head; return this.toScreen(h[0] + (x - h[0]) * (1 + m.gx) + m.sx, h[1] + (y - h[1]) * (1 + m.gy) + m.sy) } // a point of the skin after the stretching of the head
  update(p, dt) {
    const r = this.raw, px = this.ox, py = this.oy; for (let i = 0; i < r.length; i++) r[i] = p[i]
    const v = (a, b, k) => r[b * 3 + k] - r[a * 3 + k]; let xx = v(234, 454, 0), xy = v(234, 454, 1), xz = v(234, 454, 2); const xl = Math.hypot(xx, xy, xz) || 1; xx /= xl; xy /= xl; xz /= xl
    const yx = v(10, 152, 0), yy = v(10, 152, 1), yz = v(10, 152, 2); this.S = Math.hypot(yx, yy, yz) || 1; const e = Math.hypot(xx, xy) || 1; this.ex = xx / e; this.ey = xy / e
    this.pitch = Math.atan2(yz, Math.hypot(yx, yy)); this.yaw = -Math.atan2(xz, e)
    let nx = xy * yz / this.S - xz * yy / this.S, ny = xz * yx / this.S - xx * yz / this.S, nz = xx * yy / this.S - xy * yx / this.S; const nl = Math.hypot(nx, ny, nz) || 1; this.fwd = [-nx / nl, -ny / nl, nz / nl] // where the face looks, z to the viewer
    this.ox = (r[78 * 3] + r[308 * 3] + r[13 * 3] + r[14 * 3]) / 4; this.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[13 * 3 + 1] + r[14 * 3 + 1]) / 4; this.oz = (r[234 * 3 + 2] + r[454 * 3 + 2]) / 2
    this.vx = this.has ? (this.ox - px) / dt : 0; this.vy = this.has ? (this.oy - py) / dt : 0
    this.wl = Math.max(-this.across(78), .035) * 1.04; this.wr = Math.max(this.across(308), .035) * 1.04; this.yl = this.down(78); this.yr = this.down(308); this.up = this.down(13); this.low = this.down(14); if (this.low < this.up) this.low = this.up = (this.low + this.up) / 2
    this.chin = this.down(152); this.has = true
    const mid = (a, b) => [(this.across(a) + this.across(b)) / 2, (this.down(a) + this.down(b)) / 2]; this.eyes = [...mid(33, 133), ...mid(362, 263)]; this.eyes[1] = mid(159, 145)[1]; this.eyes[3] = mid(386, 374)[1]
    this.eyeH = [Math.max(this.eyes[1] - this.down(159), 0), Math.max(this.down(145) - this.eyes[1], 0), Math.max(this.eyes[3] - this.down(386), 0), Math.max(this.down(374) - this.eyes[3], 0)]
    this.eyeW = [Math.max(Math.abs(this.across(133) - this.across(33)) / 2, .03), Math.max(Math.abs(this.across(263) - this.across(362)) / 2, .03)]
    const tip = this.at(1), a = this.at(48), b = this.at(278); this.nose = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2 + .012]; this.nostril = [[mix(a[0], tip[0], .50), mix(a[1], this.down(2), .55)], [mix(b[0], tip[0], .50), mix(b[1], this.down(2), .55)]]
    const pt = (i, j, u) => { const A = this.at(i), B = this.at(j); return [mix(A[0], B[0], u), mix(A[1], B[1], u)] }
    this.brows = new Float32Array([...pt(107, 55, .35), ...pt(70, 105, .35), ...pt(336, 285, .35), ...pt(300, 334, .35)])
    this.drop = [clamp(this.eyes[1] - .055 - this.brows[1], .048, .094), clamp(this.eyes[3] - .055 - this.brows[5], .048, .094)]
    this.veins = new Float32Array([...pt(105, 104, .30), ...pt(69, 67, .55), ...pt(104, 103, .75), ...pt(103, 67, .2), ...pt(334, 333, .30), ...pt(299, 297, .55), ...pt(333, 332, .75), ...pt(332, 297, .2)])
    const c = pt(10, 152, .42); this.head = [c[0], c[1] - .03] }
  normals(tri) { const n = this.nrm, r = this.raw; n.fill(0)
    for (let i = 0; i < tri.length; i += 3) { const a = tri[i] * 3, b = tri[i + 1] * 3, c = tri[i + 2] * 3, ux = r[b] - r[a], uy = r[b + 1] - r[a + 1], uz = r[b + 2] - r[a + 2], vx = r[c] - r[a], vy = r[c + 1] - r[a + 1], vz = r[c + 2] - r[a + 2], x = uy * vz - uz * vy, y = uz * vx - ux * vz, z = ux * vy - uy * vx; for (const k of [a, b, c]) { n[k] += x; n[k + 1] += y; n[k + 2] += z } }
    if (!this.flip) this.flip = n[6 * 3 + 2] + n[151 * 3 + 2] + n[1 * 3 + 2] + n[4 * 3 + 2] < 0 ? 1 : -1
    for (let i = 0; i < POINTS; i++) { const x = n[i * 3] * this.flip, y = n[i * 3 + 1] * this.flip, z = n[i * 3 + 2] * this.flip, l = Math.sqrt(x * x + y * y + z * z) || 1; n[i * 3] = x / l; n[i * 3 + 1] = y / l; n[i * 3 + 2] = -z / l } }

  // ---------- acting: everything the face does at this moment
  act(t, seed) {
    const seam = mix(this.up, this.low, .4), wide = (this.wl + this.wr) / 2, end = 1 - smooth(T.clean, T.end - .06, t), live = this.low - this.up
    const grow = smooth(.05, T.full, t), jet = jetPower(t), hold = bump(t, T.hold - .02, T.roar - .10, T.roar - .02, T.roar + .03), roar = roarOpen(t), calm = smooth(T.calm - .10, T.calm + .02, t)
    const angry = grow * (1 - smooth(T.shut - .05, T.calm, t)), tremble = (.0022 * smooth(.25, T.full, t) + .0035 * jet + .0045 * hold) * (1 - smooth(T.roar, T.roar + .05, t)) + .006 * firePower(t)
    let k = 1, up = this.up, low = this.low, round = 1, rollU = 0, rollL = 0, raise = 0, shift = 0, puffL = 0, puffR = 0, jawM = 0, chinUp = 0, cave = 0
    // 1. lips pressed together, corners down
    const press = smooth(.06, .40, t); up = mix(up, seam, press); low = mix(low, seam + .002, press); k = mix(k, .90, press); const corner = (this.yl + this.yr) / 2, fall = d => seam + d - corner; raise = fall(.017) * press; rollU = .008 * press; rollL = .010 * press; chinUp = press; jawM = press * (.7 + .3 * Math.sin(t * 21)); puffL = puffR = .35 * smooth(.6, 1.15, t)
    // 2. bared clenched teeth while the steam is out, cheeks full of pressure
    const grit = smooth(T.jets[0] - .05, T.jets[0] + .06, t) * (1 - smooth(T.hold - .04, T.hold + .06, t)); if (grit > 0) { const g = grit * (.86 + .14 * Math.min(jet, 1)); cave = Math.max(cave, smooth(0, .25, grit)); up = mix(up, seam - .046, g); low = mix(low, seam + .056, g); k = mix(k, Math.max(1.32, .150 / wide), g); round = mix(round, .40, g); raise = mix(raise, fall(.010), g); rollU *= 1 - g; rollL *= 1 - g; puffL += .55 * jet; puffR += .55 * jet; chinUp *= 1 - g * .6 }
    // 3. mouth shut again, cheeks like balloons
    if (hold > 0) { puffL += hold * 2.0; puffR += hold * 2.0; k = mix(k, .74, hold); up = mix(up, seam, hold); low = mix(low, seam + .004, hold); raise = mix(raise, fall(.012), hold); chinUp = Math.max(chinUp, hold) }
    // 4. the roar
    if (roar > 0) { const o = Math.min(roar, 1.2), w = .010 * Math.sin(t * 61) * firePower(t); cave = Math.max(cave, smooth(0, .15, roar)); up = mix(up, seam - .088, o); low = mix(low, seam + .225 + w, o); k = mix(k, Math.max(1.22, .140 / wide), o); round = mix(1, .50, clamp(o, 0, 1)); raise = mix(raise, fall(.030), o); chinUp *= 1 - clamp(o, 0, 1); rollU = rollL = 0; jawM = 0 }
    // 5. silence, a small round mouth lets the ring go
    if (t > T.shut) { const s = smooth(T.shut - .02, T.calm, t); chinUp *= 1 - s; jawM *= 1 - s; puffL *= 1 - s; puffR *= 1 - s; if (roar <= 0) { up = seam; low = seam + .003 } 
      raise = mix(raise, fall(.002), s) * (1 - smooth(T.ring + .40, T.end - .1, t)); const o = bump(t, T.ring - .14, T.ring - .02, T.ring + .22, T.ring + .40), pf = bump(t, T.ring - .24, T.ring - .13, T.ring - .07, T.ring); puffL += .9 * pf; puffR += .9 * pf; k = mix(mix(k, .92, s), Math.min(.050 / wide, .55), o); up = mix(up, seam - .020, o); low = mix(low, seam + .030, o); round = mix(1, .62, o); cave = Math.max(cave, smooth(.02, .3, o)); rollL += .004 * o
      if (t > T.ring + .40) { const b = smooth(T.clean - .1, T.end - .08, t); up = mix(seam, this.up, b); low = mix(seam + .003, this.low, b); k = mix(k, 1, b); rollU *= 1 - b; rollL *= 1 - b; cave = 0 } }
    const ph = seed * 1.7, sx = tremble * (Math.sin(t * 151 + ph) + .6 * Math.sin(t * 97)), sy = tremble * (Math.sin(t * 133 + 2 + ph) + .5 * Math.sin(t * 83)) + .020 * hold - .030 * ringS(t, T.roar, 8, 26) - .018 * ringS(t, T.jets[0], 9, 26) - .016 * ringS(t, T.jets[2], 9, 26) - .020 * ringS(t, T.jets[4], 9, 26) - .012 * ringS(t, T.calm, 8, 22)
    const beat = Math.pow(Math.max(0, Math.sin(t * 9.5)), 3)
    return this.m = {k, up, low, round, rollU, rollL, raise, shift, puffL, puffR, jawM, chinUp, cave, seam, jet, hold, roar, beat, live,
      brow: angry * (.80 + .20 * beat) * 1 + .35 * hold + .25 * Math.min(roar, 1), innocent: back(step01(T.blink + .14, T.blink + .34, t), 2.4) * end, squint: (clamp(((this.eyeH[0] + this.eyeH[1]) / this.eyeW[0] + (this.eyeH[2] + this.eyeH[3]) / this.eyeW[1]) * 1.25, .4, 1.5) * grow + .20 * jet + .70 * hold) * (1 - smooth(T.calm - .1, T.calm + .06, t)) - .22 * back(step01(T.blink + .14, T.blink + .34, t)) * end,
      blink: bump(t, T.blink - .06, T.blink, T.blink + .03, T.blink + .10) + bump(t, T.blink + .76, T.blink + .82, T.blink + .85, T.blink + .93), flare: angry * (.45 + .75 * jet), wrinkles: angry * (.7 + .3 * jet) + .3 * Math.min(roar, 1),
      sx, sy, turn: tremble * 1.2 * Math.sin(t * 71 + ph), gx: .05 * smooth(.5, 1.15, t) * (1 - smooth(T.roar, T.calm, t)) + .045 * hold + .05 * jet - .05 * ring(t, T.roar + .03, 8, 24) * smooth(T.roar, T.roar + .03, t), gy: .02 * grow * (1 - smooth(T.roar, T.calm, t)) - .055 * hold + .04 * jet + .07 * Math.min(roar, 1.2) + .04 * ringS(t, T.calm, 8, 24),
      column: mix(.95, -.86, smooth(.0, 1, step01(.02, T.full, t)) * .55 + .45 * step01(.02, T.full, t)), blood: (1 - .75 * smooth(T.roar + .2, T.calm, t)) * (1 - smooth(T.fall, T.clean, t)), vein: smooth(.55, 1.0, t) * (1 - smooth(T.shut, T.calm + .1, t)) * (.75 + .35 * beat) }
  }
}

// ---------------------------------------------------------------- effect
export async function create(gl, W, H, options = {}) {
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('rage: no renderable half-float textures')
  const empty = gl.createVertexArray(), full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }, triangle = () => gl.drawArrays(gl.TRIANGLES, 0, 3)
  const mesh = (await (await fetch('/data/triangles.json')).json()).flat(2); for (const r of FILL) for (let i = 1; i < r.length - 1; i++) mesh.push(r[0], r[i], r[i + 1]); orient(mesh)
  const N = OVAL.length, all = mesh.slice(); for (let i = 0; i < N; i++) { const j = (i + 1) % N, a = OVAL[i], b = OVAL[j], c = POINTS + i, d = POINTS + j, e = c + N, f = d + N; all.push(a, b, c, b, d, c, c, d, e, d, f, e) } // plus two outer rings
  const BODY = POINTS + N * 2, COLS = 6, ROWS = 4, BODY_Y = [.28, .60, .95, 2.4], BODY_W = [.36, .46, 1.02, 1.28]; for (let y = 0; y < ROWS - 1; y++) for (let x = 0; x < COLS - 1; x++) { const a = BODY + y * COLS + x; all.push(a, a + 1, a + COLS, a + 1, a + COLS + 1, a + COLS) }
  const index = list => { const b = gl.createBuffer(); gl.bindVertexArray(null); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, b); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(list), gl.STATIC_DRAW); return b }, meshTri = new Uint16Array(mesh)
  const hinge = s => s.replaceAll('HINGE', '(' + HINGE_Z.toFixed(3) + ')')
  const pCopy = program(gl, VS_FULL, FS_COPY), pGeo = program(gl, VS_GEO, FS_GEO), pEnv = program(gl, VS_FULL, FS_ENV), pLight = program(gl, VS_FULL, FS_LIGHT), pFace = program(gl, VS_FACE, FS_FACE), pComp = program(gl, VS_COMP, FS_COMP), pSmoke = program(gl, VS_SMOKE, FS_SMOKE), pShade = program(gl, VS_SHADE, FS_SHADE), pBit = program(gl, VS_BIT, FS_BIT), pTeeth = program(gl, hinge(VS_TEETH), FS_TEETH), pRing = program(gl, VS_RING, FS_RING)
  const f16 = gl.RGBA16F, long = Math.max(W, H), short = Math.min(W, H), r = x => Math.round(x)
  const env = target(gl, r(256 * W / long), r(256 * H / long), [gl.RGBA8], true), lightT = target(gl, 4, 1, [f16]), geo = target(gl, r(W / 4), r(H / 4), [f16], false, true), faceT = target(gl, r(W / 2), r(H / 2), [f16, f16, f16]), smokeT = target(gl, r(W / 3), r(H / 3), [f16], true), shadeT = target(gl, r(W / 8), r(H / 8), [gl.RGBA8]), tile = target(gl, TILE, TILE, [gl.RGBA8], true), noiseT = noiseTexture(gl), puff = bakeSmoke(gl, full, triangle)
  const ms = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, ms)
  for (const [format, at] of [[gl.RGBA8, gl.COLOR_ATTACHMENT0], [gl.DEPTH_COMPONENT24, gl.DEPTH_ATTACHMENT]]) { const b = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, b); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, 4, format, TILE, TILE); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, at, gl.RENDERBUFFER, b) }
  const jaws = [false, true].map(upper => { const {vertices, index: ix} = jawModel(upper), va = gl.createVertexArray(), vb = gl.createBuffer(), ib = index(ix); gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, vb); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(vertices), gl.STATIC_DRAW); [3, 3, 4].reduce((o, n, i) => { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, n, gl.FLOAT, false, 40, o * 4); return o + n }, 0); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib); gl.bindVertexArray(null); return {va, count: ix.length} })
  const geoV = stream(gl, BODY + COLS * ROWS, [3, 4], false, index(all)), puffV = stream(gl, PUFFS + 12, [4, 4, 4, 4], true), bitV = stream(gl, BITS, [4, 4], true)
  const smp = gl.createSampler(); for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)
  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }, out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }

  // ---------- state
  // puff: x y z (px, z to the viewer from the ears) | vx vy vz | radius growth | age life | angle spin | shape, kind, seed, heat, opacity, wind
  const F = 19, puffs = new Float32Array(PUFFS * F), bits = new Float32Array(BITS * 10), order = new Int32Array(PUFFS), shade = new Float32Array(PUFFS)
  let puffN = 0, bitN = 0, seed = 1, state = 1, lightOn = false, f = new Face(), owed = [0, 0, 0, 0, 0, 0, 0], ringDone = false, side = 1, last = -1, ringFrom = null
  const random = () => { state = (state + 0x6D2B79F5) | 0; let x = Math.imul(state ^ (state >>> 15), 1 | state); x = (x + Math.imul(x ^ (x >>> 7), 61 | x)) ^ x; return ((x ^ (x >>> 14)) >>> 0) / 4294967296 }, spread = a => (random() - .5) * 2 * a
  function restart(s) { seed = s ?? seed + 1; state = Math.imul(seed, 7919) + 13 | 0; puffN = bitN = 0; lightOn = false; f = new Face(); owed.fill(0); ringDone = false; ringFrom = null; last = -1; side = random() < .5 ? -1 : 1 } restart(1)

  function puffAt(x, y, z, vx, vy, vz, radius, growth, life, kind, heat, opacity, age, floor = -1e9) { if (puffN >= PUFFS) return
    const o = puffN++ * F; puffs[o] = x + vx * age; puffs[o + 1] = y + vy * age; puffs[o + 2] = z + vz * age; puffs[o + 3] = vx; puffs[o + 4] = vy; puffs[o + 5] = vz; puffs[o + 6] = radius; puffs[o + 7] = growth; puffs[o + 8] = age; puffs[o + 9] = life; puffs[o + 10] = random() * 6.2832; puffs[o + 11] = spread(2.2); puffs[o + 12] = Math.floor(random() * 4); puffs[o + 13] = kind; puffs[o + 14] = random(); puffs[o + 15] = heat; puffs[o + 16] = opacity; puffs[o + 17] = random() < .5 ? -1 : 1; puffs[o + 18] = floor }
  function bitAt(x, y, vx, vy, radius, life, light, dark, heat, g) { if (bitN >= BITS) return; const o = bitN++ * 10; bits[o] = x; bits[o + 1] = y; bits[o + 2] = vx; bits[o + 3] = vy; bits[o + 4] = radius; bits[o + 5] = 0; bits[o + 6] = life; bits[o + 7] = heat; bits[o + 8] = dark; bits[o + 9] = g }
  const wind = (x, y, z, t, o) => { // divergence-free swirl from a few turning sines; arguments in face heights
    let a = 0, b = 0, c = 0; for (let i = 0, k = 4.2, w = 1; i < 3; i++, k *= 2.1, w *= .62) { const p = t * (1.6 + i * 1.4) + i * 2.1; a += w * (Math.sin(k * y + p) + Math.cos(k * z * 1.1 - p * .7)); b += w * (Math.sin(k * z + p * .8 + 1.3) + Math.cos(k * x * 1.05 + p)); c += w * (Math.sin(k * x - p * .9 + .4) + Math.cos(k * y * .95 + p * 1.1)) } o[0] = a; o[1] = b; o[2] = c }
  const air = [0, 0, 0]

  // ---------- where the steam comes from
  const place = (x, y, z) => { const w = Math.max(1 - z / f.S / CAMERA, .3); return [W / 2 + (x - W / 2) * w, H / 2 + (y - H / 2) * w] }
  function ear(n) { const s = n ? 1 : -1, i = n ? 454 : 234, S = f.S, a = f.raw[i * 3], b = f.raw[i * 3 + 1], q = f.moved(f.across(i) + s * .035, f.down(i) - .015), m = short * .035
    const x = clamp(q[0], m, W - m), cut = Math.abs(x - q[0]) / S, far = smooth(.12, .40, (f.raw[i * 3 + 2] - f.raw[(n ? 234 : 454) * 3 + 2]) / S), room = (s * f.ex > 0 ? W - x : x) / S, z = -(f.raw[i * 3 + 2] - f.oz) - (.02 + .24 * far) * S
    const lift = mix(1.75, .42, smooth(.12, .75, room)), lean = cut > .01 ? -.12 : mix(.55, 1, smooth(.05, .4, room)); let dx = s * f.ex * lean + f.ey * lift * -0, dy = -lift + s * f.ey * lean; const l = Math.hypot(dx, dy, .1); return cut > .01 ? [...place(x, q[1] + .10 * S, .14 * S), .14 * S, -s * f.ex * .34, -.74, .10, .48, 1] : [...place(x, q[1], z), z, dx / l, dy / l, .10 / l, 1, 1 - far] } // an ear outside the frame: the steam still comes in from the side
  function nostril(n) { const s = n ? 1 : -1, w = f.nostril[n], q = f.moved(w[0], w[1] - .008), z = -(f.raw[2 * 3 + 2] - f.oz) + .06 * f.S, k = 1.02 * s; const dx = f.fwd[0] * .75 + f.ex * k - f.ey * .8, dy = f.fwd[1] * .4 + f.ey * k + f.ex * .85, dz = .55, l = Math.hypot(dx, dy, dz); return [...place(q[0], q[1], z), z, dx / l, dy / l, dz / l] }

  function step(t, dt) {
    const S = f.S, m = f.m
    // births; every puff is born at its own moment inside the step
    const many = (i, rate) => { owed[i] += rate * dt; const n = Math.floor(owed[i]); owed[i] -= n; return n }
    const jet = m.jet
    if (jet > .05) {
      for (let e = 0; e < 2; e++) { const q = ear(e), hiss = 1 + .22 * Math.sin(t * 47 + e * 2); let n = many(e, 66); while (n--) { const v = S * 6.4 * q[6] * Math.sqrt(jet) * hiss * (.75 + .45 * random()), a = dt * (n + random()) / (n + 1), w = .15; puffAt(q[0], q[1], q[2], q[3] * v + spread(w) * v, q[4] * v + spread(w) * v, q[5] * v + spread(w) * v, .020 * S, .215, (1.05 + .75 * random()) * (q[6] < 1 ? .74 : 1), 0, 0, 1, a, q[7] > .5 ? q[2] - .05 * S : -1e9) } }
      for (let e = 0; e < 2; e++) { const q = nostril(e); let n = many(2 + e, 58); while (n--) { const v = S * 3.9 * Math.sqrt(jet) * (.75 + .5 * random()), a = dt * (n + random()) / (n + 1), w = .13; puffAt(q[0], q[1], q[2], q[3] * v + spread(w) * v, q[4] * v + spread(w) * v, q[5] * v + spread(w) * v, .011 * S, .165, .55 + .45 * random(), 0, 0, .85, a, q[2]) } } }
    const fire = firePower(t); if (fire > .02) {
      const z = -(f.raw[14 * 3 + 2] - f.oz) - .02 * S, q = place(...f.toScreen(m.shift, mix(m.up, m.low, .55)), z), d = f.fwd; let n = many(4, 112)
      while (n--) { const v = S * 4.6 * fire * (.55 + .7 * random()), a = dt * (n + random()) / (n + 1), w = .30; puffAt(q[0] + spread(.05) * S, q[1] + spread(.05) * S, z, (d[0] * .9 + spread(w)) * v, (d[1] * .35 + .42 + spread(w * .8)) * v, (.95 + spread(.2)) * v, .050 * S, .20, .40 + .40 * random(), 1, 1.02 + .45 * random(), 1, a, z) }
      n = many(5, 120); while (n--) { const v = S * 5 * (.4 + random()); bitAt(q[0], q[1], (d[0] * .5 + spread(.9)) * v, (d[1] * .5 + spread(.8)) * v - .5 * S, S * (.0016 + .003 * random() ** 2), .35 + .6 * random(), 1, 0, 1 + random() * .6, 1.6) } }
    const tail = bump(t, T.fire + .40, T.fire + .50, T.shut, T.calm); if (tail > .05) { const q = f.toScreen(m.shift, mix(m.up, m.low, .4)), z = -(f.raw[14 * 3 + 2] - f.oz) + .01 * S; let n = many(6, 34 * tail); while (n--) puffAt(q[0] + spread(.05) * S, q[1], z, spread(.25) * S, (-1.1 + spread(.3)) * S, (.4 + .3 * random()) * S, .032 * S, .13, .45 + .3 * random(), 1, .10, .6, dt * random()) }
    // the tired ring
    if (!ringDone && t >= T.ring) { ringDone = true; const q = f.toScreen(m.shift, mix(m.up, m.low, .5)); ringFrom = q; for (let i = 0; i < 7; i++) puffAt(q[0], q[1], -(f.raw[13 * 3 + 2] - f.oz) + .04 * S, (f.fwd[0] * .5 + spread(.35)) * S, (.1 + spread(.25)) * S, .7 * S, .016 * S, .12, .3 + .2 * random(), 0, 0, .55, 0) }
    if (t > T.fall && t < T.clean && f.m) { const y = mix(-.62, .42, step01(T.fall, T.clean - .06, t)), k = many(5, 420); for (let i = 0; i < k; i++) { const x = spread(.36) * Math.sqrt(Math.max(1 - ((y + .15) / .62) ** 2, .1)), q = f.toScreen(x + f.head[0], y + spread(.04)); bitAt(q[0], q[1], spread(.25) * S, (.2 + .5 * random()) * S, S * (.0009 + .0022 * random() ** 3), .30 + .35 * random(), 0, .8, 0, 4.5) } }
    // motion
    let n = 0
    for (let i = 0; i < puffN; i++) { const o = i * F; puffs[o + 8] += dt; const age = puffs[o + 8] / puffs[o + 9]; if (age >= 1) continue
      const kind = puffs[o + 13]
      if (kind !== 2) { const x = puffs[o], y = puffs[o + 1], z = puffs[o + 2], rad = puffs[o + 6], sp = Math.hypot(puffs[o + 3], puffs[o + 4], puffs[o + 5]); wind(x / S, y / S, z / S, t, air)
        const drag = Math.exp(-dt * (kind === 0 ? 4.3 : 3.6)), curl = Math.min(rad / (.09 * S), 1) * S * (kind === 0 ? 2.3 : 2.1) * dt, rise = -(kind === 0 ? .85 : .45) * S * dt * Math.min(rad / (.06 * S), 1) * 2.2
        puffs[o + 3] = puffs[o + 3] * drag + air[0] * curl; puffs[o + 4] = puffs[o + 4] * drag + air[1] * curl + rise; puffs[o + 5] = puffs[o + 5] * drag + air[2] * curl * .6
        const near = (1 - age) ** 4 * .9; puffs[o] += (puffs[o + 3] + f.vx * near) * dt; puffs[o + 1] += f.vy * near * dt; puffs[o + 1] += puffs[o + 4] * dt; puffs[o + 2] = Math.min(puffs[o + 2] + puffs[o + 5] * dt, S * 1.45); puffs[o + 6] = Math.min(rad + (sp * puffs[o + 7] + .07 * S) * dt, S * .34); puffs[o + 10] += puffs[o + 11] * dt * (1 + sp / S * .6); puffs[o + 2] = Math.max(puffs[o + 2], puffs[o + 18] + puffs[o + 6] * .7) }
      if (n !== i) puffs.copyWithin(n * F, o, o + F); n++ } puffN = n
    n = 0; for (let i = 0; i < bitN; i++) { const o = i * 10; bits[o + 5] += dt; if (bits[o + 5] >= bits[o + 6]) continue; const d = Math.exp(-dt * (bits[o + 7] > 0 ? 2.6 : 1.4)); wind(bits[o] / S, bits[o + 1] / S, 0, t, air); bits[o + 2] = bits[o + 2] * d + air[0] * S * 2.4 * dt; bits[o + 3] = bits[o + 3] * d + (bits[o + 9] * (bits[o + 7] > 0 ? -.4 : 1) + air[1] * 2.4) * S * dt; bits[o] += bits[o + 2] * dt; bits[o + 1] += bits[o + 3] * dt; if (n !== i) bits.copyWithin(n * 10, o, o + 10); n++ } bitN = n
  }

  function fillPuffs(t, sun) { // sort from the back, shadows of one on another, corners on the screen
    const S = f.S, d = puffV.data, cx = W / 2, cy = H / 2; let n = 0
    for (let i = 0; i < puffN; i++) { order[i] = i } const list = order.subarray(0, puffN); list.sort((a, b) => puffs[a * F + 2] - puffs[b * F + 2])
    for (let i = 0; i < puffN; i++) { const o = i * F; let od = 0; for (let j = 0; j < puffN; j++) { if (j === i) continue; const p = j * F, x = puffs[p] - puffs[o], y = puffs[p + 1] - puffs[o + 1], z = puffs[p + 2] - puffs[o + 2], l = x * sun[0] + y * sun[1] + z * sun[2]; if (l < 0) continue; const R = puffs[p + 6], e = x * x + y * y + z * z - l * l; if (e < R * R) od += (1 - e / (R * R)) * puffs[p + 16] * Math.min(l / R, 1) * (1 - puffs[p + 8] / puffs[p + 9]) } shade[i] = .16 + .84 * Math.exp(-od * .42) }
    for (const i of list) { const o = i * F, kind = puffs[o + 13], age = puffs[o + 8], u = age / puffs[o + 9], z = puffs[o + 2] / S, w = Math.max(1 - z / CAMERA, .3); let rad = Math.min(puffs[o + 6] * 1.68 / w, short * .52); const x = cx + (puffs[o] - cx) / (w), y = cy + (puffs[o + 1] - cy) / (w)
      if (x + rad < 0 || x - rad > W || y + rad < 0 || y - rad > H) continue
      const a = puffs[o + 10], c = Math.cos(a) * rad, s = Math.sin(a) * rad, mir = puffs[o + 17]; let ax = c * mir, ay = s * mir, bx = s, by = -c
      if (kind !== 2) { const vx = puffs[o + 3], vy = puffs[o + 4], v = Math.hypot(vx, vy) || 1, k = Math.min(v * .022 / rad, 1.9), e = vx / v, g = vy / v, p = ax * e + ay * g, q = bx * e + by * g; ax += e * p * k; ay += g * p * k; bx += e * q * k; by += g * q * k }
      const near = clamp(puffs[o + 6] / (.05 * S), 0, 1), heat = kind === 1 ? puffs[o + 15] * (1 - smooth(.26, .80, u)) * (1 + .15 * Math.sin(age * 40 + puffs[o + 14] * 9)) : 0
      let al = puffs[o + 16] * (kind === 0 ? mix(1, .60, near) * Math.pow(1 - u, 1.15) : kind === 1 ? smooth(0, .05, u) * (1 - smooth(.35, 1, u)) * .90 : smooth(0, .05, u) * (1 - smooth(.35, 1, u))); if (kind !== 2) al *= 1 - .75 * smooth(.95, 1.45, z)
      if (kind !== 2 && z > .05) { const ey = f.toScreen((f.eyes[0] + f.eyes[2]) / 2, (f.eyes[1] + f.eyes[3]) / 2 - .03), ex = (x - ey[0]) / S, eY = (y - ey[1]) / S, big = rad / S; al *= 1 - (kind ? .85 : .72) * Math.exp(-(ex * ex / (.09 + big * big * .5) + eY * eY / (.022 + big * big * .35))) } // the furious eyes stay in sight
      const k = n++ * 16; d[k] = x; d[k + 1] = y; d[k + 2] = z; d[k + 3] = al; d[k + 4] = ax; d[k + 5] = ay; d[k + 6] = bx; d[k + 7] = by; d[k + 8] = kind === 2 ? u * .8 : clamp(u * 1.1, 0, 1); d[k + 9] = puffs[o + 12]; d[k + 10] = shade[i]; d[k + 11] = heat; d[k + 12] = kind === 0 ? .96 : kind === 1 ? .13 + .10 * u : .42; d[k + 13] = puffs[o + 14]; d[k + 14] = kind === 2 ? .3 : mix(.15, 1.1, u); d[k + 15] = 0 }
    if (f.m.jet > .05) for (let e = 0; e < 4; e++) { // the root of every jet: always there, however fast the puffs fly away
      const q = e < 2 ? ear(e) : nostril(e - 2), L = (e < 2 ? .085 : .060) * S * (.8 + .4 * hash(t * 97 | 0, e)), R = (e < 2 ? .040 : .026) * S, l = Math.hypot(q[3], q[4]) || 1, x = q[3] / l, y = q[4] / l, k = n++ * 16, w = Math.max(1 - q[2] / S / CAMERA, .3); d[k] = cx + (q[0] + x * L * .55 - cx) / w; d[k + 1] = cy + (q[1] + y * L * .55 - cy) / w; d[k + 2] = q[2] / S + .02; d[k + 3] = smooth(.35, .85, f.m.jet) * .95; d[k + 4] = x * L; d[k + 5] = y * L; d[k + 6] = -y * R; d[k + 7] = x * R; d[k + 8] = .1; d[k + 9] = (Math.floor(t * 24) + e) % 4; d[k + 10] = .9; d[k + 11] = 0; d[k + 12] = .96; d[k + 13] = hash(t * 53 | 0, e); d[k + 14] = .2; d[k + 15] = 0 }
    puffV.n = n; return n }
  let dtNow = .04
  const ringAt = s => { const q = f.toScreen(f.m.shift, f.m.seam), d = 1 - Math.exp(-s * 2.2), S = f.S; if (!ringFrom) ringFrom = q; return [mix(q[0], ringFrom[0], .5) + (f.fwd[0] * .25 + .03 * side) * S * d, mix(q[1], ringFrom[1], .5) + (.02 - .16 * d) * S, -(f.raw[13 * 3 + 2] - f.oz) + (.05 + .5 * d) * S] }

  function drawGeo() {
    out(geo); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LESS); gl.useProgram(pGeo.p); gl.uniform2f(pGeo.u.size, W, H)
    const d = geoV.data, r = f.raw, cx = (r[234 * 3] + r[454 * 3]) / 2, cy = (r[10 * 3 + 1] + r[152 * 3 + 1]) / 2
    for (let i = 0; i < POINTS; i++) { d[i * 7] = r[i * 3]; d[i * 7 + 1] = r[i * 3 + 1]; d[i * 7 + 2] = r[i * 3 + 2] - f.oz; d[i * 7 + 3] = f.nrm[i * 3]; d[i * 7 + 4] = f.nrm[i * 3 + 1]; d[i * 7 + 5] = f.nrm[i * 3 + 2]; d[i * 7 + 6] = 2 }
    for (let i = 0; i < N; i++) { const k = OVAL[i], px = r[k * 3], py = r[k * 3 + 1], dx = px - cx, dy = py - cy, l = Math.sqrt(dx * dx + dy * dy) || 1, up = -(dx * -f.ey + dy * f.ex) / l, w1 = f.S * mix(.03, .19, smooth(-1, -.6, up)), w2 = w1 + f.S * mix(.05, .26, smooth(-1, -.6, up))
      for (let m = 0; m < 2; m++) { const o = (POINTS + m * N + i) * 7, w = m ? w2 : w1, nz = m ? .10 : .45; d[o] = px + dx / l * w; d[o + 1] = py + dy / l * w; d[o + 2] = (r[k * 3 + 2] - f.oz) + f.S * (m ? mix(2, .42, smooth(-.35, .1, up)) : .10); d[o + 3] = dx / l * (1 - nz * .4); d[o + 4] = dy / l * (1 - nz * .4); d[o + 5] = nz; d[o + 6] = m ? 0 : 1 } }
    for (let y = 0; y < ROWS; y++) for (let x = 0; x < COLS; x++) { const o = (BODY + y * COLS + x) * 7, sx = x < 3 ? -1 : 1, k = [2, 1, 0][x < 3 ? x : 5 - x], half = BODY_W[y], bx = r[152 * 3] * .6 + cx * .4; d[o] = bx + sx * f.S * (k === 2 ? half + .22 : k === 1 ? half : half * .4); d[o + 1] = cy + f.S * BODY_Y[y]; d[o + 2] = f.S * .6; d[o + 3] = sx * (k ? .55 : .15); d[o + 4] = -.45; d[o + 5] = .7; d[o + 6] = k === 2 ? 0 : 1 }
    geoV.n = BODY + COLS * ROWS; upload(gl, geoV); gl.uniform1f(pGeo.u.depth, 1 / f.S); gl.drawElements(gl.TRIANGLES, all.length, gl.UNSIGNED_SHORT, 0); gl.disable(gl.DEPTH_TEST) }

  function dentures(m) { // where they stand; result: centre and size on the screen
    const S = f.S, w = (f.wl + f.wr) * m.k * 1.04, open = Math.max(m.low - m.up, 0), size = w * S, half = open / 2 / w, a = clamp((half - .17) / .52, 0, .8), q = f.toScreen((f.wr - f.wl) * m.k / 2 + m.shift, (m.up + m.low) / 2 + .004 + m.sy)
    const yaw = f.yaw * .8, pitch = f.pitch * .4, roll = -Math.atan2(f.ey, f.ex), cy = Math.cos(yaw), sy = Math.sin(yaw), cx = Math.cos(pitch), sx = Math.sin(pitch), cz = Math.cos(roll), sz = Math.sin(roll), M = [cy, sx * sy, -cx * sy, 0, cx, sx, sy, -sx * cy, cx * cy], R = new Float32Array(9); for (let i = 0; i < 3; i++) { const x = M[i * 3], y = M[i * 3 + 1]; R[i * 3] = cz * x - sz * y; R[i * 3 + 1] = sz * x + cz * y; R[i * 3 + 2] = M[i * 3 + 2] }
    gl.bindFramebuffer(gl.FRAMEBUFFER, ms); gl.viewport(0, 0, TILE, TILE); gl.clearColor(0, 0, 0, 0); gl.clearDepth(1); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL); gl.useProgram(pTeeth.p); bind(0, noiseT, pTeeth.u.noiseT); bind(1, lightT.tex[0], pTeeth.u.lightT); gl.uniform2f(pTeeth.u.jaw, a * .75, a * 1.25); gl.uniformMatrix3fv(pTeeth.u.R, false, R)
    jaws.forEach((j, i) => { gl.uniform1f(pTeeth.u.side, i ? 1 : -1); gl.bindVertexArray(j.va); gl.drawElements(gl.TRIANGLES, j.count, gl.UNSIGNED_SHORT, 0) }); gl.disable(gl.DEPTH_TEST)
    gl.bindFramebuffer(gl.READ_FRAMEBUFFER, ms); gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, tile.fb); gl.blitFramebuffer(0, 0, TILE, TILE, 0, 0, TILE, TILE, gl.COLOR_BUFFER_BIT, gl.NEAREST); bind(0, tile.tex[0]); gl.generateMipmap(gl.TEXTURE_2D); return [q[0], q[1], size, 1] }

  function draw({camera, faces, time: t, dt, target: framebuffer = null}) {
    dt = dtNow = clamp(dt, .001, .1)
    for (const s of [gl.DEPTH_TEST, gl.STENCIL_TEST, gl.CULL_FACE, gl.BLEND, gl.SCISSOR_TEST]) gl.disable(s); gl.colorMask(true, true, true, true); gl.depthMask(true); gl.blendEquation(gl.FUNC_ADD); for (let i = 0; i < 12; i++) gl.bindSampler(i, null)
    if (faces.length) { let best = 0, score = -1e9 // the biggest face; after the start - the nearest to the old one
      for (let i = 0; i < faces.length; i++) { const p = faces[i], s = f.has ? -Math.hypot(p[12] - f.raw[12], p[13] - f.raw[13]) : Math.hypot(p[456] - p[30], p[457] - p[31]); if (s > score) { score = s; best = i } } f.update(faces[best], dt) }
    if (!f.has || t <= 0 || t >= T.end) { gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pCopy); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); triangle(); gl.bindSampler(0, null); gl.bindVertexArray(null); return }
    const S = f.S, m = f.act(t, seed), fire = firePower(t); f.normals(meshTri)
    { const n = Math.max(1, Math.ceil(dt * 50)), s = dt; for (let i = 1; i <= n; i++) { f.m = m; step(t - s + s * i / n, s / n) } last = t }
    // small camera, light, head map
    out(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); triangle(); gl.bindSampler(0, null); bind(0, env.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)
    const cheek = i => [f.raw[i * 3] / W, 1 - f.raw[i * 3 + 1] / H]; out(lightT); full(pLight); bind(0, env.tex[0], pLight.u.env); gl.uniform4f(pLight.u.cheeks, ...cheek(205), ...cheek(425)); gl.uniform1f(pLight.u.k, lightOn ? 1 - Math.exp(-dt * 4) : 1); lightOn = true
    gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); gl.colorMask(true, true, true, false); triangle(); gl.colorMask(true, true, true, true); gl.disable(gl.BLEND); drawGeo()
    // the face
    const warpU = u => { gl.uniform4f(u.fO, f.ox, f.oy, S, f.chin - f.low); gl.uniform4f(u.fA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.fL, f.up, f.low, f.yl, f.yr); gl.uniform4f(u.mA, m.k, m.up, m.low, m.round); gl.uniform4f(u.mB, m.rollU, m.rollL, m.raise, m.shift); gl.uniform4f(u.fC, m.puffL, m.puffR, m.jawM, m.chinUp); gl.uniform4f(u.fN, f.nose[0], f.nose[1], m.flare, m.wrinkles); gl.uniform4fv(u.fE, f.eyes); gl.uniform2fv(u.eyeW, f.eyeW); gl.uniform4fv(u.eyeH, f.eyeH); gl.uniform2fv(u.drop, f.drop); gl.uniform4f(u.fH, f.head[0], f.head[1], m.gx, m.gy); gl.uniform4fv(u.fB, f.brows); gl.uniform4fv(u.fV, f.veins); gl.uniform4f(u.mood, m.brow, m.innocent, m.squint, m.blink); gl.uniform4f(u.stir, m.sx, m.sy, m.turn, 0) }
    out(faceT); full(pFace); bind(0, noiseT, pFace.u.noiseT); gl.uniform2f(pFace.u.size, W, H); gl.uniform2f(pFace.u.vein, m.vein, 0); gl.uniform1f(pFace.u.time, t); warpU(pFace.u); bind(1, env.tex[0], pFace.u.env); gl.uniform2f(pFace.u.brow, f.across(8), f.down(8)); triangle()
    const tooth = m.cave > .01 && t < T.calm ? dentures(m) : [0, 0, 1, 0]
    // smoke
    let sun = [0, 0, 1]
    { const l = .55 * sideNow(); const k = Math.hypot(l, .62, .72); sun = [l / k, -.62 / k, .72 / k] }
    const n = fillPuffs(t, sun), hotX = f.toScreen(m.shift, mix(m.up, m.low, .6)), mz = -(f.raw[14 * 3 + 2] - f.oz) / S, flick = fire * (.85 + .15 * Math.sin(t * 57) + .10 * Math.sin(t * 91)), d = f.fwd
    { const h = smooth(.35, 1.1, t) * (1 - smooth(T.roar + .5, T.calm, t)), top = f.toScreen(f.head[0], -.80); for (let i = 0; i < 4 && h > 0; i++) { const o = (n + i) * 16, e = puffV.data; e.fill(0, o, o + 16); e[o] = top[0] + (i % 2 ? .2 : -.2) * S; e[o + 1] = top[1] - (i >> 1) * .28 * S; e[o + 2] = -3; e[o + 3] = .55 * h; e[o + 4] = S * .42; e[o + 7] = S * .42; puffV.n = n + i + 1 } }
    upload(gl, puffV)
    out(shadeT); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); gl.useProgram(pShade.p); gl.bindVertexArray(puffV.va); gl.uniform2f(pShade.u.size, W, H); gl.uniform3f(pShade.u.lampD, ...sun); gl.uniform1f(pShade.u.S, S); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); if (puffV.n) gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, puffV.n)
    out(smokeT); gl.clear(gl.COLOR_BUFFER_BIT); if (n) { const u = pSmoke.u; gl.useProgram(pSmoke.p); gl.bindVertexArray(puffV.va); bind(0, puff.tex[0], u.puffA); bind(1, puff.tex[1], u.puffB); bind(2, noiseT, u.noiseT); bind(3, geo.tex[0], u.geo); bind(4, env.tex[0], u.env); bind(5, lightT.tex[0], u.lightT)
      gl.uniform2f(u.size, W, H); gl.uniform1f(u.S, S); gl.uniform3f(u.lampD, ...sun); const hq = [hotX[0] + d[0] * .3 * S, hotX[1] + .05 * S]; gl.uniform4f(u.fire, hq[0], hq[1], mz + .30, flick * .75); const nose = f.toScreen(f.nose[0], f.nose[1] - .05); gl.uniform4f(u.blush, nose[0], nose[1], 0, .030 * m.blood * smooth(.6, 1.1, t)); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, n) }
    const rs = t - T.ring; if (rs > 0 && rs < 1.12) { const u = pRing.u, c = ringAt(rs), e = 1 - Math.exp(-rs * 3.4), z = c[2] / S, w = Math.max(1 - (z + (f.raw[13 * 3 + 2] - f.oz) / S) / CAMERA, .4); gl.useProgram(pRing.p); gl.bindVertexArray(empty); bind(0, noiseT, u.noiseT); bind(1, lightT.tex[0], u.lightT); bind(2, env.tex[0], u.env); gl.uniform2f(u.size, W, H); gl.uniform4f(u.at, c[0], c[1], z, S / w); gl.uniform4f(u.form, .022 + .118 * e + .03 * rs, .016 + .024 * e + .012 * rs, .45 + .25 * Math.sin(rs * 3 + seed), rs * 7 + seed); gl.uniform2f(u.fade, smooth(0, .05, rs) * (1 - smooth(.62, 1.1, rs)), smooth(.35, 1.1, rs) * 1.3); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4) }
    gl.disable(gl.BLEND); if (fire > 0) { bind(0, smokeT.tex[0]); gl.generateMipmap(gl.TEXTURE_2D) }
    // the picture
    const amp = (.0022 * m.jet + .0060 * fire + .0045 * Math.max(0, ring(t, T.roar, 6, 40))) * short, zoom = 1 + amp * 3.2 / short + .012 * m.jet + .035 * smooth(T.roar - .22, T.roar, t) * (1 - smooth(T.roar + .1, T.calm, t)), w = t - T.roar
    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pComp); const u = pComp.u
    bind(0, camera, u.cam); gl.bindSampler(0, smp); bind(1, env.tex[0], u.env); bind(2, faceT.tex[0], u.fA_); bind(3, faceT.tex[1], u.fB_); bind(4, faceT.tex[2], u.fC_); bind(5, geo.tex[0], u.geo); bind(6, noiseT, u.noiseT); bind(7, smokeT.tex[0], u.smoke); bind(8, shadeT.tex[0], u.shade); bind(9, tile.tex[0], u.tile); bind(10, lightT.tex[0], u.lightT)
    gl.uniform2f(u.size, W, H); gl.uniform4f(u.fO, f.ox, f.oy, S, 0); gl.uniform4f(u.fA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.shake, amp * Math.sin(t * 113), amp * Math.sin(t * 89 + 1), zoom, .006 * fire); gl.uniform4f(u.wave, hotX[0], hotX[1], w > 0 ? w * S * 4.2 : 0, w > 0 ? .055 * S * Math.exp(-w * 5.5) : 0)
    gl.uniform4f(u.flush, m.column, m.blood, m.beat, (.35 * bump(t, T.roar + .04, T.fire, T.fire + .02, T.fire + .1) + bump(t, T.fire - .06, T.fire + .05, T.shut - .15, T.shut)) * (.6 + .5 * flick)); gl.uniform4f(u.sootK, smooth(T.fire + .10, T.fire + .5, t) * (1 - smooth(T.clean, T.clean + .1, t)), t < T.fall ? -9 : mix(-.95, .75, step01(T.fall, T.clean, t)), t, fire); gl.uniform4f(u.fire, hotX[0] + d[0] * .25 * S, hotX[1] + .06 * S, mz + .22, flick * .40)
    gl.uniform4f(u.teeth, ...tooth); gl.uniform4f(u.mouth, m.cave, m.low - m.up, m.low, m.shift); gl.uniform4fv(u.look, f.eyes); gl.uniform1f(u.show, smooth(0, .05, t) * (1 - smooth(T.end - .06, T.end - .005, t))); triangle(); gl.bindSampler(0, null)
    if (bitN) { const e = bitV.data; for (let i = 0; i < bitN; i++) { const o = i * 10, k = i * 8, a = bits[o + 5] / bits[o + 6], l = bits[o + 7] > 0 ? .030 : .012; e[k] = bits[o]; e[k + 1] = bits[o + 1]; e[k + 2] = bits[o + 2] * l; e[k + 3] = bits[o + 3] * l; e[k + 4] = Math.max(bits[o + 4], .9); e[k + 5] = bits[o + 7] > 0 ? 1.6 * (1 - a) : 0; e[k + 6] = bits[o + 8] * (1 - a * a) * (1 - smooth(T.end - .2, T.end - .04, t)); e[k + 7] = bits[o + 7] * (1 - a) }
      bitV.n = bitN; upload(gl, bitV); gl.useProgram(pBit.p); gl.bindVertexArray(bitV.va); gl.uniform2f(pBit.u.size, W, H); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, bitN); gl.disable(gl.BLEND) }
    gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  const sideNow = () => .4 // a rough side of the lamp for the shadows between puffs and on the ground; the shaders light the puffs with the measured one
  return {draw, restart, length: T.end, get load() { let a = 0; for (let i = 0; i < puffV.n; i++) { const o = i * 16, d = puffV.data, hx = Math.abs(d[o + 4]) + Math.abs(d[o + 6]), hy = Math.abs(d[o + 5]) + Math.abs(d[o + 7]), bw = Math.min(W, d[o] + hx) - Math.max(0, d[o] - hx), bh = Math.min(H, d[o + 1] + hy) - Math.max(0, d[o + 1] - hy); if (bw > 0 && bh > 0 && d[o + 2] > -2) a += bw * bh * Math.abs(d[o + 4] * d[o + 7] - d[o + 5] * d[o + 6]) / (hx * hy) } return [puffN, bitN, a / W / H] } }
}
