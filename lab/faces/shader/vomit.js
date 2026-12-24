// "Vomit" face effect. WebGL2 / GLSL ES 3.00, written to be ported verbatim to Android OpenGL ES 3.0.
// CPU: strands of ballistic nodes coupled through a coarse velocity grid, droplets, chin rivulets, verlet drool strings; fixed 1/60 s step.
// GPU: skin film (face UV) -> field splat -> liquid surface -> shading over the face and liquid boxes only.
// Every tuning constant is relative to the face height S (landmark 10 to 152), so small and large faces look the same.
// Screen coordinates on the CPU are canvas pixels, y down; time is in seconds from the start of the effect.

// ---------------------------------------------------------------- constants
const FACES = 4                          // faces at once; also tiles of the skin film
const POINTS = 468                       // face mesh without the irises
const TILE = 192                         // skin film: one square tile per face
const TX = 0.72, TY0 = -0.16, TY1 = 0.56 // film tile in face units: x in [-TX/2, TX/2], y in [TY0, TY1]
const STEP = 1 / 60                      // fixed simulation step, the rest of the frame is extrapolated
const MAX_STEPS = 4                      // steps per draw; a slower frame skips simulation time instead of piling up work
const MINI = 8                           // canvas pixels per texel of the blurred thickness
const READY = .355                       // no loose drops before the first mass reaches the lip
const JAW = .078                         // how far the lower lip drops, in face heights
const EDGE_Y = .05                       // height below the mouth where the width of the face is measured
const NODES = 48, STRANDS = 24, CORE = 9 // the first CORE strands are the heavy sheet, the others are fibres
const STRANDS_LESS = 15                  // strands per face in the light mode or with several faces in the frame
const STRANDS_LEAST = 12                 // both together
const MAX_SEG = 5200, MAX_DROP = 700, MAX_FREE = 620, MAX_DAB = 900, MAX_MASK = FACES * 800
const GRID_W = 28, GRID_H = 40           // velocity grid around the stream
const RUNNERS = 6, ROPES = 8, ROPE_N = 13

const GUSH = [.29, 1.41, 2.39]           // starts of the gushes, s
const GUSH_SIZE = [1, .62, .52]
// threads between the lips, 5 numbers each: start, place, life, slant, thickness
const LIPS = [
  1.06, -.60, .40, .34, 1.25,
  1.17, -.22, .22, -.10, .55,
  1.12, .64, .27, -.22, .8,
  2.02, -.12, .32, -.20, 1.0,
  2.08, .55, .24, .10, .7,
  2.0, -.70, .20, .06, .8,
  2.94, -.42, .66, .22, .8,
  3.0, .30, .92, -.10, 1.2,
  2.98, .66, .44, .04, .7,
]
// drool strings, 5 numbers each: place, length, start, life, radius
const ROPE_SPEC = [
  .10, .46, .98, .62, .0100,
  -.55, .24, 1.10, .50, .0074,
  .45, .30, 2.02, .52, .0084,
  -.12, .50, 2.98, 1.36, .0118,
  .32, .32, 3.02, .80, .0084,
  -.74, .19, 3.08, 1.40, .0072,
  .72, .25, 3.18, .62, .0076,
  .04, .24, 3.50, .80, .0080,
]
// rivulets on the chin
const RUN_PLACE = [-.78, -.46, -.14, .20, .52, .82]
const RUN_RADIUS = [.0145, .0062, .0125, .0054, .0092, .0070]
const RUN_END = [.72, 1, .55, 1, .64, .85]
// the sheet strands: place across the mouth, delay, order of dying
const CORE_PLACE = [-.36, .38, .01, -.92, .92, -.64, .66, -.18, .20]
const CORE_DELAY = [0, .035, .01, .05, .02, .045, .0, .03, .02]
const CORE_LATE = [.04, .08, .0, .20, .24, .18, .14, .02, .05]
// radius at the ends of a piece, by the number of nodes to the end: the heavy sheet is rounded, a fibre runs out to a point with a drop on it
const LEAD_CORE = [1, 1.30, 1.36, 1.26, 1.12, 1]
const TRAIL_CORE = [.78, 1, 1.06, 1.04, 1, 1]
const LEAD_FIBRE = [.45, .62, .78, .90, .97, 1]

// face mesh landmarks
const INNER = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const CORNERS = [78, 308, 61, 291, 62, 292, 76, 306, 185, 409, 191, 415, 183, 407, 184, 408, 80, 310, 81, 311, 82, 312, 13, 95, 324, 88, 318] // the skin film must not climb here
const NEAR_CORNERS = [146, 375, 77, 307, 96, 325, 89, 319]
const UPPER = [191, 80, 81, 82, 13, 312, 311, 310, 415, 185, 40, 39, 37, 0, 267, 269, 270, 409]
const LOWER = [95, 88, 178, 87, 14, 317, 402, 318, 324]
const LOWER_IN = [78, 95, 88, 178, 87, 14, 317, 402, 318, 324, 308]
const LOWER_OUT = [61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291]
const CHIN = [150, 149, 176, 148, 152, 377, 400, 378, 379]
const CHEEKS = [205, 425]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]

// ---------------------------------------------------------------- palettes, linear light
export const palettes = {
  // ramp: 6 stops; stripe: 0 - colour follows the flow noise, 1 - colour follows the position across the stream; absorb: filter of the thin clear areas
  natural: {
    stripe: 0,
    ramp: [[.125, .180, .018], [.185, .255, .026], [.275, .325, .036], [.43, .395, .045], [.54, .38, .050], [.70, .60, .26]],
    absorb: [1.9, .62, 4.2],
    tint: 0,
    chunk: [[.62, .20, .035], [.66, .50, .17], [.17, .15, .035]],
  },
  rainbow: {
    stripe: 1,
    ramp: [[.80, .020, .06], [.95, .25, .012], [.92, .72, .025], [.07, .60, .09], [.020, .30, .85], [.38, .05, .74]],
    absorb: [1, 1, 1],
    tint: 1,
    chunk: [[1, .85, .9], [1, .95, .6], [.7, .95, 1]],
  },
}

// ---------------------------------------------------------------- small math
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { // smoothstep
  const t = clamp((x - a) / (b - a), 0, 1)
  return t * t * (3 - 2 * t)
}
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const hash = (x, y) => { // integer lattice -> [0, 1)
  let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0
  h = Math.imul(h ^ (h >>> 13), 1274126177)
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296
}
const noise = (x, y) => { // smooth value noise
  const i = Math.floor(x)
  const j = Math.floor(y)
  let u = x - i
  let v = y - j
  u = u * u * (3 - 2 * u)
  v = v * v * (3 - 2 * v)
  return mix(mix(hash(i, j), hash(i + 1, j), u), mix(hash(i, j + 1), hash(i + 1, j + 1), u), v)
}

// ---------------------------------------------------------------- timeline
const gush = t => Math.min(1.1, 1.05 * bump(t, .30, .40, .92, 1.36) + .98 * bump(t, 1.42, 1.52, 1.88, 2.3) + .88 * bump(t, 2.4, 2.5, 2.78, 3.2))
const flow = t => Math.max(gush(t), .20 * bump(t, .4, .5, 2.9, 3.25))
// the solid sheet leaves the mouth together with the first drops
const sheet = t => 1.05 * bump(t, .31, .40, .95, 1.34) + 1.0 * bump(t, 1.42, 1.51, 1.92, 2.26) + 1.0 * bump(t, 2.40, 2.49, 2.84, 3.15)
const puff = t => bump(t, .02, .15, .18, .29) + .75 * bump(t, 1.26, 1.37, 1.41, 1.50) + .65 * bump(t, 2.25, 2.35, 2.39, 2.48)
const jaw = t => bump(t, .17, .32, 3.0, 3.6) * (.72 + .28 * gush(t)) * (1 - .5 * bump(t, 1.24, 1.35, 1.40, 1.48) - .45 * bump(t, 2.23, 2.33, 2.38, 2.46)) + .1 * bump(t, 3.3, 3.6, 4.1, 4.6)
// before the first gush a dark mass rises in the throat and hangs over the lower lip
const rise = t => bump(t, .20, .36, .44, .56)
const bulge = t => bump(t, .27, .37, .42, .54)
const depths = t => 1 - smooth(.31, .46, t) // the rising mass is still in the dark
const queasy = t => bump(t, .02, .3, 3.6, 4.75)
// the end: the film on the chin runs off from the top down, its gloss goes first
const drain = t => clamp((t - 3.92) / .93, 0, 1) ** 1.25
const wet = t => 1 - .92 * smooth(3.95, 4.5, t)
const fade = t => 1 - smooth(4.88, 4.98, t) // only a safety net, everything has run off by now

// ---------------------------------------------------------------- shaders
// LIGHT - light quality; CELL - canvas pixels per field pixel
const head = (light, field) => `#version 300 es
precision highp float; precision highp sampler2D;
${light ? '#define LIGHT' : ''}
const float CELL = ${(1 / field).toFixed(4)};
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `

const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){
  vec3 s=vec3(0);
  for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb;
  o=vec4(s/16.,1); } `

// one texel per face: colour and side of the key light, from the brighter cheek; blended into the old value, so it moves slowly
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks[4]; out vec4 o;
void main(){
  vec4 k=cheeks[int(gl_FragCoord.x)];
  vec3 a=textureLod(env,k.xy,2.).rgb, b=textureLod(env,k.zw,2.).rgb;
  float la=dot(a,vec3(.3,.6,.1)), lb=dot(b,vec3(.3,.6,.1)), m=max(la,lb);
  float side=clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.);
  vec3 all=textureLod(env,vec2(.5,.6),7.).rgb; all*=all;
  vec3 c=mix(all,max(a*a,b*b),.35); c/=max(max(c.r,c.g),max(c.b,.02));
  o=vec4(c*clamp(m*m*3.5+.20,.17,1.35), side); } `

// skin film: slow creep down along gravity, surface-tension smoothing, drying
const FS_FILM = `in vec2 uv; uniform sampler2D film, noiseT; uniform vec4 grav[4]; uniform float dt; out vec4 o; // grav: direction, drying, draining
void main(){
  float tile=floor(uv.x*4.); vec4 k=grav[int(tile)]; vec2 g=k.xy; float dry=k.z;
  vec2 t=vec2(uv.x*4.-tile, uv.y);
  float ch=texture(noiseT, t*vec2(2.6,.5)+tile*.31).r; // uneven channels
  float h0=texture(film, uv).r;
  vec2 v=g*(.004+.05*h0*h0)*(.2+1.6*ch) + g*.42*k.w*(.25+1.3*ch)*smoothstep(.05,.9,h0); // at the end the thick runs slide off
  vec2 q=clamp(t-v*dt, .004, .996);
  vec2 e=vec2(1./${TILE * FACES}.,1./${TILE}.);
  vec2 s=vec2((q.x+tile)/4., q.y);
  vec4 c=texture(film, s);
  vec4 b=(texture(film,s+vec2(e.x,0))+texture(film,s-vec2(e.x,0))+texture(film,s+vec2(0,e.y))+texture(film,s-vec2(0,e.y)))*.25;
  c=mix(c,b,1.-exp(-dt*18.*dry)); // drying stops after the last gush, so the stain keeps its outline
  float m=smoothstep(.0,.03,t.x)*(1.-smoothstep(.97,1.,t.x))*(1.-smoothstep(.97,1.,t.y));
  o=vec4(max(0.,c.r-dt*dry*(.35+c.r))*m, 0, c.b, 1); } `

const VS_DAB = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; out vec2 q; flat out vec4 v;
void main(){ vec2 c=vec2(gl_VertexID&1, gl_VertexID>>1)*2.-1.; q=c; v=b; vec2 t=a.xy+c*a.zw; gl_Position=vec4((b.x+clamp(t.x,0.,1.))/2.-1., t.y*2.-1., 0,1);} `
const FS_DAB = `in vec2 q; flat in vec4 v; out vec4 o;
void main(){ float d=dot(q,q); if(d>1.) discard; float k=1.-d; o=vec4(v.y*k*sqrt(k), v.y*k, v.z, 1);} `

// mask: r - upper lip that covers the liquid, g - throat, b - pale skin, a - depth of the throat
const VS_MASK = `layout(location=0) in vec2 a; layout(location=1) in vec4 b; uniform vec2 size; out vec4 v;
void main(){ v=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);} `
const FS_MASK = `in vec4 v; out vec4 o; void main(){ o=v; } `

// field: line-integrated gaussian segments (consecutive segments add up to a seamless cylinder) and blobs
// a: ends; b: radii, ages; c: place across, colour, amplitude, S; d: kind, seed, share of the flowing liquid
const VS_SEG = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; layout(location=3) in vec4 d; uniform vec2 size;
out vec2 q; flat out vec4 vb, vc, vd;
void main(){
  vec2 k=vec2(gl_VertexID&1, gl_VertexID>>1), e=a.zw-a.xy; float L=length(e);
  vec2 x=L>.01?e/L:vec2(0,1), y=vec2(-x.y,x.x);
  float R=max(b.x,b.y)*2.0; q=vec2(mix(-R,L+R,k.x), mix(-R,R,k.y));
  vb=b; vc=c; vd=vec4(L,d.xyz); vec2 p=a.xy+x*q.x+y*q.y;
  gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);} `
// A: F, F*r, F*u, F*age (age, not time: half floats are too coarse for seconds); B: F*colour, F*S, height of the lumps, F of the flowing liquid
const FS_SEG = `in vec2 q; flat in vec4 vb, vc, vd; uniform sampler2D noiseT; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
void main(){
  float L=vd.x, F, r, v;
  if(vd.y<.5){ // segment
    float t=clamp(q.x/max(L,.01),0.,1.); r=mix(vb.x,vb.y,t); v=mix(vb.z,vb.w,t);
    F=exp(-q.y*q.y/(r*r))*(smoothstep(-1.2,1.2,q.x/r)-smoothstep(-1.2,1.2,(q.x-L)/r)); }
  else {
    r=vb.x; v=vb.z;
    if(vd.y>1.5){ // lump: a dome with a valley around it; the flow pattern of the sheet runs over it
      float an=atan(q.y,q.x), w=mix(1.,.55+.90*texture(noiseT, vec2(an*.159155+vd.z, vd.z*3.7)).g,smoothstep(.1,1.1,length(q)/r));
      float dd=dot(q,q)/(r*r*w*w); if(dd>4.) discard;
      float k=exp(-dd)*vc.z; F=k*.8;
      A=vec4(F, F*r*.5, 0, 0); B=vec4(F*vc.y, F*vc.w*.001, k*(1.-.55*dd)*(1.-smoothstep(2.6,4.,dd))*r/vc.w, 0); return; }
    F=exp(-dot(q,q)/(r*r)); }
  F*=vc.z; if(F<.004) discard;
  float w=F*vd.w;
  A=vec4(F, F*r, w*(vc.x-(vd.y<.5?clamp(q.y/r,-1.6,1.6)*.15:0.)), w*v); B=vec4(F*vc.y, F*vc.w*.001, 0., w);} `

const VS_SKIN = `layout(location=0) in vec2 a; layout(location=1) in vec3 b; uniform vec2 size; out vec3 t;
void main(){ t=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);} `
const FS_SKIN = `in vec3 t; uniform sampler2D film, noiseT; uniform float tile, S, drain; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
void main(){
  if(t.x<0.||t.x>1.||t.y<0.||t.y>1.) discard;
  vec4 f=texture(film, vec2((tile+clamp(t.x,.01,.99))/4., t.y));
  float n=texture(noiseT,t.xy*vec2(1.5,.62)+tile*.37).r*.6+texture(noiseT,t.xy*vec2(4.1,1.9)+tile*.21).g*.4;
  // draining: the level drops first at the lip, later at the chin; thick runs outlive the thin skin between them
  float low=clamp((t.y-.22)/.32,0.,1.), h=max(f.r-max(drain*2.35-low*.80,0.)*(.62+.62*n),0.);
  float F=max(h-(n-.30)*1.05*(1.-smoothstep(.45,.95,h)),0.)*1.3*smoothstep(.0,.6,t.z); if(F<.004) discard;
  float w=texture(noiseT,t.xy*vec2(3.3,1.9)+tile*.43).b*.5+texture(noiseT,t.xy*vec2(5.7,3.4)+tile*.13).a*.5;
  A=vec4(F, F*S*(.0055+.0075*h)*(.10+1.9*w)*(1.-.35*drain), 0, 0); B=vec4(F*f.b, F*S*.001, 0, 0);} `

// surface: x - signed height in pixels / 20 (negative outside: gives a smooth sub-pixel edge), y - S / 1000, z - colour, w - 1 flowing liquid, 0 film and threads
const FS_SURF = `in vec2 uv; uniform sampler2D A, B, mask, noiseT; uniform vec2 px; uniform float S0, stripe, time; out vec4 o;
vec2 flowAt(vec2 p){ return texture(A,p).zw/max(texture(B,p).w,1e-4); }
void main(){
  vec4 a=texture(A,uv);
#ifdef LIGHT
  vec4 b=texture(B,uv); vec2 fl=a.zw/max(b.w,1e-4), fw=(abs(dFdx(fl))+abs(dFdy(fl)))*4.; // before the early exit: derivatives need all four pixels
#endif
  if(a.x<.02){ o=vec4(-.2,S0*.001,.5,0); return; }
#ifdef LIGHT
  float occ=texture(mask,uv).r;
#else
  vec4 b=texture(B,uv); vec2 fl=a.zw/max(b.w,1e-4), h2=px*2., fw=abs(flowAt(uv+vec2(h2.x,0))-flowAt(uv-vec2(h2.x,0)))+abs(flowAt(uv+vec2(0,h2.y))-flowAt(uv-vec2(0,h2.y)));
  float occ=0.; for(int i=0;i<4;i++) occ+=texture(mask, uv+(vec2(i&1,i>>1)-.5)*px*2.6).r*.25;
#endif
  float F=a.x*(1.-occ), r=a.y/a.x, wb=smoothstep(.01,.10,b.w/a.x), S=max(b.y/a.x*1000.,1.), col=b.x/a.x, age=fl.y;
  fw*=2./CELL*S/2600.; vec2 fc=vec2(fl.x, time-fl.y);
  // every octave fades before its bumps get smaller than a drop, and where the flow coordinates are torn between layers
  float k1=wb*(1.-smoothstep(.05,.13,fw.x))*(1.-smoothstep(.006,.018,fw.y)), k3=wb*(1.-smoothstep(.022,.06,fw.x));
  vec4 t1=texture(noiseT, vec2(fc.x*.24, fc.y*1.55)); float n1=mix(.5,t1.r,k1), a1=2.*n1-1., fold=sqrt(a1*a1+.03); // cells about .12 S: rounded lumps with valleys between them
#ifdef LIGHT
  float n2=.5, k2=0., fold2=.34, tear=texture(noiseT, vec2(fc.x*.34+.7, fc.y*1.5)).b;
#else
  vec4 t2=texture(noiseT, vec2(fc.x*.50+.3, fc.y*3.3)); // cells about .06 S
  float k2=wb*(1.-smoothstep(.03,.08,fw.x))*(1.-smoothstep(.0014,.0046,fw.y)), n2=mix(.5,t2.g,k2), a2=2.*n2-1., fold2=sqrt(a2*a2+.04);
  float tear=texture(noiseT, vec2(fc.x*.34+.7, fc.y*1.5)).b*.65+texture(noiseT, vec2(fc.x*.8+.1, fc.y*2.9)).r*.35;
#endif
  // the falling sheet opens into rounded holes, the middle holds longer
  float torn=max(smoothstep(.30,.72,age),(1.-smoothstep(.55,1.7,F))*smoothstep(.10,.30,age)*.6)*mix(.3,1.,smoothstep(.25,.75,abs(fc.x)));
  F*=mix(1., clamp((tear-.24-.30*smoothstep(.36,.78,age))*3.2,.01,1.3), torn*max(k1,k3)*.92);
  float q=log(max(F,1e-4)/.30)+wb*(1.0*(fold-.34)+.5*(fold2-.34)), rr=min(r,S*.034), d=q*rr/2.2, Rs=min(r,S*.022);
  float H=d>0. ? Rs*(1.-exp(-2.2*d/Rs)) : 2.2*d;
  float body=smoothstep(.1,1.0,q)*smoothstep(.006,.020,r/S)*smoothstep(2.*CELL,4.5*CELL,r)*wb; // no relief on strands thinner than a few field pixels
  float relief=S*body*(.074*(fold-.34)+.034*(fold2-.34)*k2) + S*.008*body*min(max(q,0.),2.6), lump=b.z*wb*S*.40;
  H*=1.-.8*occ; if(d>0.) H=max(H+relief+lump*smoothstep(0.,.7,q), H*.5);
  // mustard and ochre in broad streaks along the flow, a little cream foam
  float streak=smoothstep(.50,.72,texture(noiseT, vec2(fc.x*.17+.53, fc.y*.40)).a)*wb;
  float c0=clamp(.24+(fold-.34)*.45+(n2-.5)*.25+(col-.5)*.45,0.,.6), c1=clamp(mix(col,.5+.5*fc.x*.95,wb)+(n1-.5)*.16,0.,1.);
  c0=mix(c0,.66+(n1-.5)*.4,streak*.85);
#ifndef LIGHT
  c0=mix(c0,.96,smoothstep(.62,.90,texture(noiseT, vec2(fc.x*.36+.2+(t2.a-.5)*.10, fc.y*.9+(t2.r-.5)*.16)).g+(t2.b-.5)*.55)*k1*.6);
#endif
  o=vec4(clamp(H,-4.,80.)*.05, S*.001, mix(c0,c1,stripe), wb);} `

const FS_BLUR = `in vec2 uv; uniform sampler2D src; uniform vec2 d; out vec4 o;
float at(vec2 p){ return max(texture(src,p).x,0.); }
void main(){ vec2 a=d*1.385, b=d*3.231; o=vec4(at(uv)*.227+(at(uv+a)+at(uv-a))*.316+(at(uv+b)+at(uv-b))*.0703);} `

// envK: short side of the canvas / its size, so reflections and refraction keep their length in pixels in any aspect
const SHADE = `
uniform sampler2D cam, env, noiseT; uniform vec2 size, envK; uniform vec3 ramp[6], absorbK; uniform float tintK; flat in vec3 amb;
vec3 lin(vec3 c){ return c*c; } vec3 envAt(vec2 u,float l){ return lin(textureLod(env, clamp(u,.01,.99), l).rgb); } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec3 rampAt(float c){ float x=clamp(c,0.,1.)*4.999; int i=int(x); return mix(ramp[i],ramp[i+1<6?i+1:5],fract(x)); }
// n: normal (y down, z to the viewer); T: thickness / face height; back: what is behind, already refracted; k: key light colour and side
vec3 liquid(vec2 u, vec3 n, float T, float col, float cav, vec3 back, vec4 k, float gloss){
  vec3 L=normalize(vec3(k.w*.75,-.55,.58)), L2=normalize(vec3(-k.w*.7+.12,-.40,.62)), key=k.rgb; vec2 dir=vec2(n.x,-n.y);
  vec3 al=rampAt(col), filt=mix(absorbK, (1.05-al/max(max(al.r,al.g),al.b))*2.6, tintK);
  float dif=dot(n,L)*.68+.32; dif=.5*(dif+.24+sqrt((dif-.24)*(dif-.24)+.02)); // soft floor: the shadow side of a lump stays green
  vec3 ambient=mix(amb,envAt(u+dir*vec2(.21333,.12)*envK,4.),.45); ambient=mix(vec3(lum(ambient)),ambient,.28)*(.78-.36*n.y);
  vec3 light=(ambient*1.05+mix(vec3(lum(key)),key,.24)*dif*1.36)*cav*.95;
  vec3 tr=exp(-filt*T*170.); float mur=1.-exp(-(T/.0085)*(T/.0085));
  vec3 body=al*light+al*mix(vec3(lum(key)),key,.2)*.16*exp(-T*55.)*cav; // light passing through the thinner parts
  vec3 c=mix(back*tr+al*light*.40*(1.-tr), body, mur);
  float gate=smoothstep(.0004,.0036,T)*cav*gloss; vec3 R=reflect(vec3(0,0,-1),n);
  vec3 er=envAt(u+(vec2(R.x,-R.y)*vec2(.49778,.42)+vec2(0,.08))*envK,2.5);
#ifndef LIGHT
  er=mix(er,envAt(u,4.5),.35);
#endif
  float fr=.03+.97*pow(1.-clamp(n.z,0.,1.),4.); c=mix(c, er*1.2, min(fr*.8,.55)*gate);
  float nh=max(dot(n,normalize(L+vec3(0,0,1))),0.), nh2=max(dot(n,normalize(L2+vec3(0,0,1))),0.);
  c+=(key*(pow(nh,190.)*2.6+pow(nh,34.)*.20)+mix(amb,key,.3)*pow(nh2,90.)*.55)*gate;
  return c; }
`
const WARP = `
uniform int faces; uniform vec4 fO[4], fA[4], fJ[4], fK[4]; // O.xy S seamY, ex.xy wLeft wRight, jaw puff cornerYLeft cornerYRight, growthLeft growthRight lowerLipY -
// opening profile: 1 in the middle, 0 with zero slope at the mouth corner; x - value, y - derivative along the height
vec2 lipShift(float x, float y, float w, float k, float a, float b){
  float W=w+y*k, g=x/W, e=max(0.,1.-g*g), t=clamp((y-a)/(b-a),0.,1.);
  float p=e*e*(3.-2.*e), dp=6.*e*(1.-e)*2.*g*g*k/W, f=1.-t*t*(3.-2.*t), df=-6.*t*(1.-t)/(b-a);
  return vec2(p*f, dp*f+p*df); }
vec2 warp(vec2 P){
  for(int i=0;i<faces;i++){
    vec2 O=fO[i].xy; float S=fO[i].z; vec2 ex=fA[i].xy, ey=vec2(-ex.y,ex.x), d=(P-O)/S; if(dot(d,d)>.6) continue;
    vec2 q=vec2(dot(d,ex),dot(d,ey)); bool right=q.x>=0.; float x=abs(q.x), J=fJ[i].x;
    float w=right?fA[i].w:fA[i].z, corner=right?fJ[i].w:fJ[i].z, k=right?fK[i].y:fK[i].x, t=min(x/w,1.);
    float seam=mix(fO[i].w,corner,t*t), y0=q.y-seam; bool low=y0>0.; y0=abs(y0);
    vec4 z=low?vec4(k,.04,.42,1.):vec4(1.,.02,.15,.28); float y=y0; // the lower lip moves down, the upper one a little up
    for(int n=0;n<3;n++){ vec2 m=lipShift(x,y,w,z.x,z.y,z.z)*J*z.w; y=max(y-(y+m.x-y0)/(1.+m.y),0.); } // Newton
    vec2 s=vec2(q.x, low?seam+y:seam-y);
    float p=fJ[i].y; if(p>.001) for(int n=0;n<2;n++){ vec2 c=vec2(n==0?-.19:.19,.02), e=s-c; float g=exp(-dot(e,e)/.012); s=c+e*(1.-.30*p*g); }
    P=O+(ex*s.x+ey*s.y)*S; }
  return P; }
`
const VS_COMP = `uniform sampler2D lightT, env; uniform int slot[4]; out vec2 uv; flat out vec4 lit[4]; flat out vec3 amb;
void main(){
  vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p;
  for(int i=0;i<4;i++) lit[i]=texelFetch(lightT,ivec2(slot[i],0),0);
  amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COMP = SHADE + WARP + `in vec2 uv; flat in vec4 lit[4]; uniform sampler2D surf, mask, blurT; uniform vec2 px, mini; uniform float amount, depths, wet; out vec4 o;
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, Q=warp(P), cu=vec2(Q.x/size.x,1.-Q.y/size.y);
#ifdef LIGHT
  vec4 m=texture(mask,uv);
#else
  vec4 m=vec4(0); for(int i=0;i<4;i++) m+=texture(mask, uv+(vec2(i&1,i>>1)-.5)*px*1.3)*.25;
#endif
  // light and scale of the nearest face
  vec4 k=vec4(0); float ws=0., near=0., SS=0., inside=0.;
  for(int i=0;i<faces;i++){
    vec2 v=P-fO[i].xy; float S=fO[i].z, d=length(v)/S, w=1./(.02+d*d*d*d);
    k+=lit[i]*w; ws+=w; SS+=S*w; near=max(near,1.-smoothstep(.40,.95,d));
    inside+=w*(1.-smoothstep(-.07,.03,dot(v,vec2(-fA[i].y,fA[i].x))/S-fK[i].z)); }
  ws=max(ws,1e-4); k/=ws; SS/=ws; inside/=ws;
  vec3 c=lin(texture(cam,cu).rgb);
  // sick pale skin: keeps the light and texture, takes the blood out
  float l=lum(c); c=mix(c, mix(vec3(l),c,.60)*vec3(.97,1.04,.90), m.b*.55);
  float depth=m.a/max(m.g,.05), hole=clamp(m.g,0.,1.);
  vec3 throat=envAt(uv,5.)*mix(vec3(.045,.011,.008),vec3(.006,.003,.002),smoothstep(.05,.65,depth)); c=mix(c,throat,hole);
  // contact shadow, away from the key light
  float b0=texture(blurT,uv).x, b1=texture(blurT, uv+vec2(k.w*.028444,.034)*envK*SS/min(size.x,size.y)).x, hs=20./SS;
  vec3 dark=1.-.62*near*(1.-exp(-b1*hs*22.))*amount*vec3(.92,1.,1.05); c*=dark;
  vec4 s=texture(surf,uv); float Hp=s.x*20., edge=.5*CELL;
  if(Hp>-1.7*edge){
    vec2 e=px*1.5; float S=max(s.y*1000.,1.), x0=texture(surf,uv-vec2(e.x,0)).x, x1=texture(surf,uv+vec2(e.x,0)).x, y0=texture(surf,uv+vec2(0,e.y)).x, y1=texture(surf,uv-vec2(0,e.y)).x;
    float cov=smoothstep(-1.7*edge,2.1*edge,Hp)*amount, T=max((s.x*2.+x0+x1+y0+y1)/6.*20.,0.)/S;
#ifdef LIGHT
    vec2 mg=vec2(texture(blurT,uv+vec2(mini.x,0)).x-b0, texture(blurT,uv-vec2(0,mini.y)).x-b0)*2.*20./(2.*${MINI}.);
#else
    vec2 mg=vec2(texture(blurT,uv+vec2(mini.x,0)).x-texture(blurT,uv-vec2(mini.x,0)).x, texture(blurT,uv-vec2(0,mini.y)).x-texture(blurT,uv+vec2(0,mini.y)).x)*20./(2.*${MINI}.);
#endif
    vec2 g=vec2(x1-x0,y1-y0)*20./(2.*e.x*size.x)*.95+mg*1.8; g/=1.+length(g)*.16; vec3 n=normalize(vec3(-g,1.));
    // only valleys and the throat are dark
    float cav=clamp(1.04-(b0-s.x)*hs*17.,.5,1.12); cav=max(cav*(1.-.40*clamp((b1-b0)*hs*26.,0.,1.)),.74);
    cav*=mix(1.,.07,smoothstep(.10,.80,depth)*clamp(m.g*1.3,0.,1.)*mix(.45,1.,s.w)); cav*=1.-depths*(.45+.42*inside);
    vec2 ru=cu+vec2(n.x,-n.y)*envK*1.77778*min(T*1.3,.022); vec3 back=lin(texture(cam,ru).rgb)*dark; back=mix(back,throat,hole*.9);
    c=mix(c,liquid(uv,n,T,s.z,cav,back,k,mix(wet,1.,s.w)),cov); }
  o=vec4(sqrt(max(c,0.)),1);} `

// small free droplets: analytic, full resolution, stretched along the velocity
// a: position, stretch; b: radius, S, colour; c: seed, opacity, face, kind of food (0 - liquid)
const VS_DROP = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform sampler2D lightT, env;
out vec2 q, u; flat out vec4 vb, vc, k; flat out vec2 ax; flat out vec3 amb;
void main(){
  vec2 z=vec2(gl_VertexID&1, gl_VertexID>>1)*2.-1.; float L=length(a.zw); q=z*(1.12+1.2/b.x);
  vec2 x=L>.01?a.zw/L:vec2(0,1), y=vec2(-x.y,x.x); ax=x; vb=vec4(b.xyz,L); vc=c; k=texelFetch(lightT,ivec2(int(c.z),0),0);
  amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb;
  vec2 p=a.xy+x*q.x*(b.x+L)+y*q.y*b.x; u=vec2(p.x/size.x,1.-p.y/size.y); gl_Position=vec4(u*2.-1.,0,1);} `
const FS_DROP = SHADE + `in vec2 q, u; flat in vec4 vb, vc, k; flat in vec2 ax; uniform sampler2D surf; uniform vec3 chunkC[3]; out vec4 o;
void main(){
  float r=vb.x, S=vb.y; vec2 y=vec2(-ax.y,ax.x);
  if(vc.w>.5){ // a piece of food: crisp faceted edge, own light, dark contact line, partly under the slime
    float an=atan(q.y,q.x)*.159155, w=.78+.60*(texture(noiseT,vec2(an*.5+vc.x,vc.x*3.)).g-.5)+.20*(texture(noiseT,vec2(an*1.3+vc.x*2.,vc.x*5.)).b-.5), d=length(q*vec2(1.,1.28))/w, e=.9/r;
    float cov=(1.-smoothstep(1.-e,1.+e,d))*vc.y; if(cov<=0.) discard;
    vec2 nu=q*.10+vc.x*7.; float st=.012;
    vec2 bump=vec2(texture(noiseT,nu+vec2(st,0)).r-texture(noiseT,nu-vec2(st,0)).r,texture(noiseT,nu+vec2(0,st)).r-texture(noiseT,nu-vec2(0,st)).r);
    vec2 g=q*(.35+.9*smoothstep(.45,1.,d))-bump*2.2; vec3 n=normalize(vec3(ax*g.x+y*g.y,.85)), L=normalize(vec3(k.w*.75,-.55,.58)), key=k.rgb;
    float slime=smoothstep(.50,.56,texture(noiseT,q*.055+vc.x*3.+.4).b+q.y*.10); vec3 al=chunkC[int(vc.w+.5)-1]*(.80+.45*texture(noiseT,nu*2.3).g);
    vec3 c=al*(mix(vec3(lum(amb)),amb,.4)*1.1+mix(vec3(lum(key)),key,.25)*clamp(dot(n,L)*.85+.15,0.,1.)*1.5); c*=1.-.62*smoothstep(1.-3.2*e,1.-e*.6,d); // contact line
    c+=key*(pow(max(dot(n,normalize(L+vec3(0,0,1))),0.),60.)*.9); o=vec4(sqrt(max(c,0.)),cov*(1.-slime)); return; }
  float a=vc.y*(1.-smoothstep(-.02,.10,texture(surf,u).x)); if(a<.01) discard; // hidden behind the stream
  float w=mix(1.,.72+.5*texture(noiseT,vec2(atan(q.y,q.x)*.159155+vc.x,vc.x*3.)).g,.8), d=length(q)/sqrt(w)*(1.+.22*q.x*smoothstep(0.,2.,vb.w/r)); // tail behind, blunt head
  float e=.9/r+.22*min(vb.w/r*.3,1.), cov=1.-smoothstep(1.-e,1.+e*.6,d); if(cov<=0.) discard;
  d=min(d,1.); float z=sqrt(max(0.,1.-d*d)); vec3 n=normalize(vec3(ax*q.x+y*q.y, z+.2));
  float T=r*z*1.1/S; vec2 ru=u-vec2(n.x,-n.y)*r*1.2/size; vec3 back=lin(texture(cam,ru).rgb), c=liquid(u,n,T+.005,vb.z,1.,back,k,1.);
  o=vec4(sqrt(c),cov*a); } `

// ---------------------------------------------------------------- GL helpers
function program(gl, header, vertex, fragment) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type)
    gl.shaderSource(h, header + body)
    gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + body.slice(0, 200))
    gl.attachShader(p, h)
    gl.deleteShader(h) // freed together with the program
  }
  gl.linkProgram(p)
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p))
  const u = {} // uniform locations by name
  const n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS)
  for (let i = 0; i < n; i++) {
    const name = gl.getActiveUniform(p, i).name
    u[name.replace('[0]', '')] = gl.getUniformLocation(p, name)
  }
  return {p, u}
}

// framebuffer with cleared textures; mip: with a full mip chain
function target(gl, w, h, formats, mip) {
  const fb = gl.createFramebuffer()
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb)
  const tex = []
  const buffers = []
  const levels = mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1
  for (let i = 0; i < formats.length; i++) {
    const t = gl.createTexture()
    gl.bindTexture(gl.TEXTURE_2D, t)
    gl.texStorage2D(gl.TEXTURE_2D, levels, formats[i], w, h)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, t, 0)
    tex.push(t)
    buffers.push(gl.COLOR_ATTACHMENT0 + i)
  }
  gl.drawBuffers(buffers)
  const status = gl.checkFramebufferStatus(gl.FRAMEBUFFER)
  if (status !== gl.FRAMEBUFFER_COMPLETE) throw new Error('vomit effect: framebuffer ' + status)
  gl.clearColor(0, 0, 0, 0)
  gl.clear(gl.COLOR_BUFFER_BIT)
  return {fb, tex, w, h}
}

// interleaved float buffer refilled every frame; sizes - components per attribute, n - filled vertices or instances
function stream(gl, count, sizes, instanced, indices) {
  let stride = 0
  for (const s of sizes) stride += s
  const va = gl.createVertexArray()
  const bo = gl.createBuffer()
  const data = new Float32Array(count * stride)
  gl.bindVertexArray(va)
  gl.bindBuffer(gl.ARRAY_BUFFER, bo)
  gl.bufferData(gl.ARRAY_BUFFER, data.byteLength, gl.DYNAMIC_DRAW)
  let offset = 0
  for (let i = 0; i < sizes.length; i++) {
    gl.enableVertexAttribArray(i)
    gl.vertexAttribPointer(i, sizes[i], gl.FLOAT, false, stride * 4, offset * 4)
    if (instanced) gl.vertexAttribDivisor(i, 1)
    offset += sizes[i]
  }
  if (indices) gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, indices)
  gl.bindVertexArray(null)
  return {va, bo, data, stride, max: count, n: 0}
}

// binds the buffer and sends its filled part; the old storage is dropped, so the driver does not wait for the previous frame
function upload(gl, s) {
  gl.bindVertexArray(s.va)
  gl.bindBuffer(gl.ARRAY_BUFFER, s.bo)
  gl.bufferData(gl.ARRAY_BUFFER, s.data.byteLength, gl.DYNAMIC_DRAW)
  gl.bufferSubData(gl.ARRAY_BUFFER, 0, s.data, 0, s.n * s.stride)
}

// tileable smooth noise, 256 x 256, 4 independent channels, 3 octaves; 16F because it is stretched a lot along the flow (8 bits show steps)
function noiseTexture(gl) {
  const N = 256
  const d = new Float32Array(N * N * 4)
  for (let c = 0; c < 4; c++) {
    let lo = 9
    let hi = -9
    for (let y = 0; y < N; y++) {
      for (let x = 0; x < N; x++) {
        let sum = 0
        let amp = 1
        for (let cells = 8; cells <= 32; cells *= 2) {
          const u = x / N * cells
          const v = y / N * cells
          const i = Math.floor(u)
          const j = Math.floor(v)
          let a = u - i
          let b = v - j
          a = a * a * a * (a * (a * 6 - 15) + 10)
          b = b * b * b * (b * (b * 6 - 15) + 10)
          const x0 = i + c * 101 + cells * 7
          const x1 = (i + 1) % cells + c * 101 + cells * 7
          const y0 = j + c * 57
          const y1 = (j + 1) % cells + c * 57
          sum += amp * mix(mix(hash(x0, y0), hash(x1, y0), a), mix(hash(x0, y1), hash(x1, y1), a), b)
          amp *= .45
        }
        d[(y * N + x) * 4 + c] = sum
        lo = Math.min(lo, sum)
        hi = Math.max(hi, sum)
      }
    }
    for (let i = c; i < d.length; i += 4) d[i] = (d[i] - lo) / (hi - lo)
  }
  const t = gl.createTexture()
  gl.bindTexture(gl.TEXTURE_2D, t)
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, N, N, 0, gl.RGBA, gl.FLOAT, d)
  gl.generateMipmap(gl.TEXTURE_2D)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.REPEAT)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.REPEAT)
  return t
}

// ---------------------------------------------------------------- layout of the flat arrays
// node of a strand: position, velocity (pixels, z to the viewer is negative), start radius, start length of the piece, time of birth, age, colour,
// 1 if joined to the older neighbour, random, radius of a lump or 0, kind of food or 0
const N_X = 0, N_Y = 1, N_Z = 2, N_VX = 3, N_VY = 4, N_VZ = 5, N_R = 6, N_LEN = 7, N_BORN = 8, N_AGE = 9, N_COL = 10, N_LINK = 11, N_RND = 12, N_LUMP = 13, N_FOOD = 14, NF = 15
// strand: constants, then the smoothed exit speed (along, sideways, down)
const S_PLACE = 0, S_LAYER = 1, S_SEED = 2, S_SIZE = 3, S_DELAY = 4, S_WILD = 5, S_LATE = 6, S_TAPER = 7, S_SPEED = 8, S_SIDE = 9, S_DOWN = 10, SF = 11
// free droplet; face is the index of the slot
const D_X = 0, D_Y = 1, D_Z = 2, D_VX = 3, D_VY = 4, D_VZ = 5, D_R = 6, D_COL = 7, D_LAST = 8, D_AGE = 9, D_SEED = 10, D_FACE = 11, DF = 12
// rivulet: place across, way down 0..1, start, speed, radius, end of the way, seed, colour, earliest restart, start of the last run, 1 in the last run, 1 when gone, farthest point, phase of the trail
const R_L = 0, R_K = 1, R_WAIT = 2, R_V = 3, R_R = 4, R_END = 5, R_SEED = 6, R_COL = 7, R_AGAIN = 8, R_LAST = 9, R_RUN = 10, R_GONE = 11, R_FAR = 12, R_FILL = 13, RF = 14
// drool string; its points are x, y, previous x, previous y
const P_L = 0, P_LEN = 1, P_AT = 2, P_LIFE = 3, P_R = 4, P_COL = 5, P_SEED = 6, P_LIVE = 7, P_CUT = 8, P_CUT_AT = 9, P_DEAD = 10, PF = 11

// ---------------------------------------------------------------- one face
class Face {
  constructor(id) {
    this.id = id
    this.seed = 7919 * (id + 1)
    this.has = false                                  // ever seen
    this.lost = 0                                     // seconds since the detector lost it
    this.raw = new Float32Array(478 * 3)              // landmarks of this frame, pixels
    this.pts = new Float32Array(POINTS * 2)           // the same after the jaw warp, x y
    this.canon = new Float32Array(POINTS * 2)         // face shape at the first sight, face units: coordinates of the skin film
    this.ox = this.oy = this.prevOx = this.prevOy = 0 // middle of the mouth
    this.S = 1                                        // face height
    this.ex = 1                                       // axis across the face on the screen; the axis down the face is (-ey, ex)
    this.ey = 0
    this.fx = this.fy = 0                             // face normal, to the viewer
    this.fz = 1
    this.mvx = this.mvy = 0                           // speed of the head, pixels / s
    this.w = .1                                       // half-width of the mouth; the rest is for the warp, see measureMouth
    this.wl = this.wr = this.yl = this.yr = this.seam = this.kl = this.kr = this.low = 0
    this.box = new Float32Array(4)                    // bounds of the liquid, pixels
    this.nodes = new Float32Array(STRANDS * NODES * NF)
    this.head = new Int32Array(STRANDS)               // newest node
    this.len = new Int32Array(STRANDS)                // live nodes
    this.run = new Int32Array(STRANDS)                // nodes since the strand started
    this.strand = new Float32Array(STRANDS * SF)
    this.grid = new Float32Array(GRID_W * GRID_H * 3) // mass, velocity x, y
    this.row = new Float32Array(GRID_H)               // middle of the stream in every row
    this.runners = new Float32Array(RUNNERS * RF)
    this.ropes = new Float32Array(ROPES * PF)
    this.ropeP = new Float32Array(ROPES * ROPE_N * 4)
    this.chinReady = false
    this.nextLump = this.nextFood = 0
    // sheet strands lie side by side; fibres are spread by the golden ratio, so any first N of them cover the width evenly
    for (let i = 0; i < STRANDS; i++) {
      const core = i < CORE
      const st = this.strand
      const o = i * SF
      st[o + S_PLACE] = core ? CORE_PLACE[i] : ((i - CORE) * .61803 + .3 + .1 * this.random()) % 1 * 2 - 1
      st[o + S_LAYER] = core ? .35 + .3 * this.random() : this.random()
      st[o + S_SEED] = this.random() * 100
      st[o + S_SIZE] = core ? .85 + .35 * this.random() : .34 * (1 - this.random() * .93) ** -.42
      st[o + S_DELAY] = core ? CORE_DELAY[i] + .01 * this.random() : .05 + .07 * this.random()
      st[o + S_WILD] = this.random()
      st[o + S_LATE] = CORE_LATE[i % CORE]
      st[o + S_TAPER] = 4 + this.random() * 7
    }
  }

  random() { // mulberry32
    this.seed = (this.seed + 0x6D2B79F5) | 0
    let t = Math.imul(this.seed ^ (this.seed >>> 15), 1 | this.seed)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }

  // landmarks -> stable frame: mouth centre, axis on the screen, face height, face normal
  update(p, dt) {
    const raw = this.raw
    for (let i = 0; i < raw.length; i++) raw[i] = p[i]
    // across: from ear to ear
    let xx = raw[454 * 3] - raw[234 * 3]
    let xy = raw[454 * 3 + 1] - raw[234 * 3 + 1]
    let xz = raw[454 * 3 + 2] - raw[234 * 3 + 2]
    const xl = Math.hypot(xx, xy, xz) || 1
    xx /= xl
    xy /= xl
    xz /= xl
    // down: from the forehead to the chin, made square to the first one
    let yx = raw[152 * 3] - raw[10 * 3]
    let yy = raw[152 * 3 + 1] - raw[10 * 3 + 1]
    let yz = raw[152 * 3 + 2] - raw[10 * 3 + 2]
    const S = Math.hypot(yx, yy, yz) || 1
    const k = yx * xx + yy * xy + yz * xz
    yx -= xx * k
    yy -= xy * k
    yz -= xz * k
    const yl = Math.hypot(yx, yy, yz) || 1
    yx /= yl
    yy /= yl
    yz /= yl
    this.fx = xz * yy - xy * yz
    this.fy = xx * yz - xz * yx
    this.fz = xy * yx - xx * yy
    // the mouth: corners 78 and 308, lips 13 and 14
    const ox = (raw[78 * 3] + raw[308 * 3] + raw[13 * 3] + raw[14 * 3]) / 4
    const oy = (raw[78 * 3 + 1] + raw[308 * 3 + 1] + raw[13 * 3 + 1] + raw[14 * 3 + 1]) / 4
    const oz = (raw[78 * 3 + 2] + raw[308 * 3 + 2] + raw[13 * 3 + 2] + raw[14 * 3 + 2]) / 4
    const e = Math.hypot(xx, xy) || 1
    this.ex = xx / e
    this.ey = xy / e
    this.prevOx = this.has ? this.ox : ox
    this.prevOy = this.has ? this.oy : oy
    this.ox = ox
    this.oy = oy
    this.mvx = (ox - this.prevOx) / dt
    this.mvy = (oy - this.prevOy) / dt
    this.S = S
    this.w = Math.hypot(raw[308 * 3] - raw[78 * 3], raw[308 * 3 + 1] - raw[78 * 3 + 1]) / 2 / S * 1.02
    if (!this.has) {
      for (let i = 0; i < POINTS; i++) {
        const dx = raw[i * 3] - ox
        const dy = raw[i * 3 + 1] - oy
        const dz = raw[i * 3 + 2] - oz
        this.canon[i * 2] = (dx * xx + dy * xy + dz * xz) / S
        this.canon[i * 2 + 1] = (dx * yx + dy * yy + dz * yz) / S
      }
    }
    this.has = true
  }

  // the detector does not see the face: it stands still
  hold(dt) {
    this.lost += dt
    this.prevOx = this.ox
    this.prevOy = this.oy
    this.mvx = this.mvy = 0
  }

  // landmark in the axes of the face, face units
  across(i) {
    return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S
  }

  down(i) {
    return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S
  }

  // height of a warped landmark below the middle of the mouth, face units
  height(i) {
    return ((this.pts[i * 2 + 1] - this.oy) * this.ex - (this.pts[i * 2] - this.ox) * this.ey) / this.S
  }

  // mouth corners measured separately on each side, and how fast the moving zone may widen below them without touching the outline of the face
  measureMouth() {
    this.wl = Math.max(-this.across(78), .02) * 1.03
    this.wr = Math.max(this.across(308), .02) * 1.03
    this.yl = this.down(78)
    this.yr = this.down(308)
    this.seam = (this.down(13) + this.down(14)) / 2
    let left = .3 // half-width of the face just below the mouth
    let right = .3
    for (let i = 0; i < OVAL.length; i++) {
      const a = OVAL[i]
      const b = OVAL[(i + 1) % OVAL.length]
      const ya = this.down(a) - EDGE_Y
      const yb = this.down(b) - EDGE_Y
      if (ya * yb > 0 || ya === yb) continue
      const x = mix(this.across(a), this.across(b), ya / (ya - yb))
      if (x < 0) left = -x
      else right = x
    }
    this.kl = clamp((left * .82 - this.wl) / EDGE_Y, .05, 1.15)
    this.kr = clamp((right * .82 - this.wr) / EDGE_Y, .05, 1.15)
  }

  // forward version of the shader jaw warp for the landmarks; J - drop of the lower lip
  place(J) {
    this.measureMouth()
    for (let i = 0; i < POINTS; i++) {
      const qx = this.across(i)
      const x = Math.abs(qx)
      const right = qx >= 0
      const w = right ? this.wr : this.wl
      const t = Math.min(x / w, 1)
      const seam = mix(this.seam, right ? this.yr : this.yl, t * t)
      let y = this.down(i) - seam
      if (SIDE[i] === 1) y = Math.min(y, -.0005) // on a closed mouth the lips may cross the middle line by a pixel
      if (SIDE[i] === 2) y = Math.max(y, .0005)
      if (y > 0) y += J * lipShift(x, y, w, right ? this.kr : this.kl, .04, .42)
      else y -= J * .28 * lipShift(x, -y, w, 1, .02, .15)
      const qy = seam + y
      this.pts[i * 2] = this.ox + (qx * this.ex - qy * this.ey) * this.S
      this.pts[i * 2 + 1] = this.oy + (qx * this.ey + qy * this.ex) * this.S
    }
  }

  // way from the inner lower lip over the chin -> out x, y; l: -1..1 across, k: 0 inner lip, .14 lip edge, 1 jaw line; from: canon (film) or pts (screen)
  path(l, k, from, out) {
    const lip = k < .14
    const upper = lip ? LOWER_IN : LOWER_OUT
    const lower = lip ? LOWER_OUT : CHIN
    const t = lip ? k / .14 : (k - .14) / .86
    along(upper, .5 + l * .41, from, out)
    const x = out[0]
    const y = out[1]
    along(lower, .5 + l * (lip ? .41 : .34), from, out)
    out[0] = mix(x, out[0], t)
    out[1] = mix(y, out[1], t)
  }
}

// which lip a landmark belongs to: 1 upper, 2 lower
const SIDE = new Uint8Array(POINTS)
for (const i of UPPER) SIDE[i] = 1
for (const i of LOWER) SIDE[i] = 2

// share of the opening at a point; the same profile is in the shader
function lipShift(x, y, w, k, a, b) {
  const g = x / (w + y * k)
  const e = Math.max(0, 1 - g * g)
  return e * e * (3 - 2 * e) * (1 - smooth(a, b, y))
}

// point of a polyline of landmarks, x: 0..1
function along(ids, x, from, out) {
  const n = ids.length - 1
  const i = clamp(Math.floor(x * n), 0, n - 1)
  const t = clamp(x * n - i, 0, 1)
  const a = ids[i] * 2
  const b = ids[i + 1] * 2
  out[0] = mix(from[a], from[b], t)
  out[1] = mix(from[a + 1], from[b + 1], t)
}

// ---------------------------------------------------------------- effect
// gl: WebGL2; W, H: size of the camera frame and of the picture, any aspect; palette: 'natural', 'rainbow' or an object of the same shape
// quality: 1 - full look, 0 - light: field at 1/3 of the size, fewer strands, one octave of relief less, fewer texture reads
export async function create(gl, W, H, palette = palettes.natural, quality = 1) {
  if (typeof palette === 'string') palette = palettes[palette] ?? palettes.natural
  // blending into 16-bit float targets is required; on ES 3.0 it comes with one of these extensions
  const half = gl.getExtension('EXT_color_buffer_half_float')
  const float = gl.getExtension('EXT_color_buffer_float')
  if (!half && !float) throw new Error('vomit effect: no renderable half-float textures')
  const triangles = new Uint16Array((await (await fetch('/data/triangles.json')).json()).flat())

  const light = quality < 1
  const field = light ? 1 / 3 : 1 / 2 // liquid buffers relative to the canvas
  const fw = Math.round(W * field)
  const fh = Math.round(H * field)
  const stripe = palette.stripe
  const rampData = new Float32Array(palette.ramp.flat())
  const chunkData = new Float32Array(palette.chunk.flat())
  const absorbData = new Float32Array(palette.absorb)

  // ---------- GPU objects
  resetState()
  gl.bindBuffer(gl.PIXEL_UNPACK_BUFFER, null)
  gl.pixelStorei(gl.UNPACK_ALIGNMENT, 4)
  gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false)
  gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false)
  const header = head(light, field)
  const pCopy = program(gl, header, VS_FULL, FS_COPY)
  const pEnv = program(gl, header, VS_FULL, FS_ENV)
  const pLight = program(gl, header, VS_FULL, FS_LIGHT)
  const pFilm = program(gl, header, VS_FULL, FS_FILM)
  const pDab = program(gl, header, VS_DAB, FS_DAB)
  const pMask = program(gl, header, VS_MASK, FS_MASK)
  const pSeg = program(gl, header, VS_SEG, FS_SEG)
  const pSkin = program(gl, header, VS_SKIN, FS_SKIN)
  const pSurf = program(gl, header, VS_FULL, FS_SURF)
  const pBlur = program(gl, header, VS_FULL, FS_BLUR)
  const pComp = program(gl, header, VS_COMP, FS_COMP)
  const pDrop = program(gl, header, VS_DROP, FS_DROP)

  const long = Math.max(W, H)
  const short = Math.min(W, H)
  const bw = Math.max(1, Math.round(W / MINI))
  const bh = Math.max(1, Math.round(H / MINI))
  const env = target(gl, Math.round(256 * W / long), Math.round(256 * H / long), [gl.RGBA8], true) // small blurred camera
  const lightT = target(gl, FACES, 1, [gl.RGBA16F], false)       // key light of every face
  const filmA = target(gl, TILE * FACES, TILE, [gl.RGBA16F], false) // skin film, two buffers in turn
  const filmB = target(gl, TILE * FACES, TILE, [gl.RGBA16F], false)
  const mask = target(gl, fw, fh, [gl.RGBA8], false)
  const liquid = target(gl, fw, fh, [gl.RGBA16F, gl.RGBA16F], false)
  const surf = target(gl, fw, fh, [gl.RGBA16F], false)
  const blurA = target(gl, bw, bh, [gl.RGBA16F], false)
  const blurB = target(gl, bw, bh, [gl.RGBA16F], false)
  const noiseT = noiseTexture(gl)

  // the camera texture may come with any filtering
  const smoothClamp = gl.createSampler()
  gl.samplerParameteri(smoothClamp, gl.TEXTURE_MIN_FILTER, gl.LINEAR)
  gl.samplerParameteri(smoothClamp, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.samplerParameteri(smoothClamp, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE)
  gl.samplerParameteri(smoothClamp, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)

  const indices = gl.createBuffer()
  gl.bindVertexArray(null)
  gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, indices)
  gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, triangles, gl.STATIC_DRAW)
  const empty = gl.createVertexArray()
  const segs = stream(gl, MAX_SEG, [4, 4, 4, 4], true, null)
  const dabs = stream(gl, MAX_DAB, [4, 4], true, null)
  const drops = stream(gl, MAX_DROP, [4, 4, 4], true, null)
  const maskV = stream(gl, MAX_MASK, [2, 4], false, null)
  const toneV = stream(gl, POINTS, [2, 4], false, indices)
  const skinV = stream(gl, POINTS, [2, 3], false, indices)

  // ---------- CPU state
  const slots = []
  for (let i = 0; i < FACES; i++) slots.push(new Face(i))
  const free = new Float32Array(MAX_FREE * DF) // free droplets of all faces
  let freeN = 0
  let simTime = 0   // time reached by the simulation
  let rest = 0      // from there to the frame, the motion is extrapolated
  let now = 0       // time of the frame
  let lightOn = false
  let many = false  // several faces
  let filmFlip = false
  let S0 = 1        // the biggest face

  // weights of the landmarks: skin film (0 at the outline and at the mouth corners) and pale skin (0 at the outline)
  const skinW = new Float32Array(POINTS).fill(1)
  const toneW = new Float32Array(POINTS).fill(1)
  for (const i of NEAR_CORNERS) skinW[i] = .4
  for (const i of INNER) skinW[i] = .22
  for (const i of CORNERS) skinW[i] = 0
  for (const i of OVAL) skinW[i] = 0
  for (const i of OVAL) toneW[i] = 0

  // scratch, reused every frame
  const used = new Uint8Array(FACES)
  const pa = new Float32Array(3)                      // projected points: x, y, scale
  const pb = new Float32Array(3)
  const at3 = new Float32Array(3)
  const at2 = new Float32Array(2)
  const lead = new Uint8Array(NODES)                  // nodes to the front end of the piece
  const trail = new Uint8Array(NODES)                 // nodes to the back end
  const RING = INNER.length * 3                       // smoothed inner contour of the lips
  const ring = new Float32Array(RING * 2)
  const ringDeep = new Float32Array(RING)
  const boxes = new Float32Array(FACES * 4)           // canvas regions that need the full shader
  let boxN = 0
  const uCheeks = new Float32Array(FACES * 4)
  const uGrav = new Float32Array(FACES * 4)
  const uO = new Float32Array(FACES * 4)
  const uA = new Float32Array(FACES * 4)
  const uJ = new Float32Array(FACES * 4)
  const uK = new Float32Array(FACES * 4)
  const uSlot = new Int32Array(FACES)

  // ---------- tracking: the detector order is not stable, match by distance
  function track(faces, dt) {
    used.fill(0)
    for (let i = 0; i < faces.length; i++) {
      const p = faces[i]
      let best = -1
      let near = 1e9
      for (let j = 0; j < FACES; j++) {
        if (used[j]) continue
        const f = slots[j]
        const d = f.has ? Math.hypot(p[3] - f.raw[3], p[4] - f.raw[4]) / f.S : 1.2 // landmark 1, the nose
        if (d < near) {
          near = d
          best = j
        }
      }
      if (best < 0) continue
      used[best] = 1
      if (near > 1.3 && slots[best].has) continue
      slots[best].update(p, dt)
      slots[best].lost = 0
    }
    let count = 0
    S0 = 1
    for (let j = 0; j < FACES; j++) {
      const f = slots[j]
      if (!f.has) continue
      if (!used[j]) f.hold(dt)
      count++
      S0 = Math.max(S0, f.S)
    }
    many = count > 1
  }

  // ---------- emission
  function drop(f, x, y, z, vx, vy, vz, r, col, last) { // last: 1 for the drop of a torn drool string, it is always drawn in full
    if (freeN >= MAX_FREE) return
    const o = freeN++ * DF
    free[o + D_X] = x
    free[o + D_Y] = y
    free[o + D_Z] = z
    free[o + D_VX] = vx
    free[o + D_VY] = vy
    free[o + D_VZ] = vz
    free[o + D_R] = r
    free[o + D_COL] = col
    free[o + D_LAST] = last
    free[o + D_AGE] = 0
    free[o + D_SEED] = f.random()
    free[o + D_FACE] = f.id
  }

  // Pareto sizes: a lot of mist, few big drops
  function power(u, lo, hi, a) {
    const k = (lo / hi) ** a
    return lo * (1 - u * (1 - k)) ** (-1 / a)
  }

  // a torn piece of liquid breaks into a group flying almost together
  function cluster(f, x, y, z, vx, vy, vz, n, big, col, spread) {
    const S = f.S
    for (let i = 0; i < n; i++) {
      const e = (f.random() - .5) * .035
      const a = (f.random() + f.random() - 1) * S * .75 * spread
      const b = (f.random() + f.random() - 1) * S * .70 * spread
      const m = .55 + .75 * f.random()
      const r = power(f.random(), S * .0025, S * big, .85)
      const c = stripe ? clamp(col, 0, 1) : clamp(col + .35 * (f.random() - .5), 0, .75)
      drop(f, x + vx * e, y + vy * e, z, vx * m + a, vy * m + b, vz * m, r, c, 0)
    }
  }

  // colour of the liquid leaving the mouth: s - place across, c - number of the layer
  function tintOf(s, t, c) {
    if (stripe) return .5 + .47 * s
    return clamp(.50 + 1.0 * (noise(t * 1.7, c * 7.7) - .5) + .5 * (noise(t * 1.1, 5) - .5), .05, .75)
  }

  // spray at the start of every gush
  function burst(f, t, ox, oy) {
    const S = f.S
    for (let g = 0; g < GUSH.length; g++) {
      const e = t - GUSH[g]
      if (e < 0 || e > .16) continue
      const amount = GUSH_SIZE[g] * (many ? .7 : 1)
      for (let i = 0; i < 2; i++) {
        if (f.random() >= .52 * amount * (1 - e * 3.5)) continue
        const a = (f.random() + f.random() - 1) * 1.15 + .55 * (hash(g * 7 + 3, f.id * 5 + Math.floor(e * 24)) - .5) // angle
        const s = clamp(a * .8, -1, 1)
        const speed = S * (1.3 + 4.2 * f.random() ** 1.6) * (1 - e * 2.2)
        const q = s * f.w * .7 * S
        const side = speed * Math.sin(a) * .62
        const down = speed * (-.02 + .50 * f.random())
        const n = 2 + Math.floor(f.random() * 4)
        cluster(f, ox + f.ex * q, oy + f.ey * q + S * .012, -S * .05, f.ex * side + f.fx * speed * .60, f.ey * side + down, -f.fz * speed * .75, n, .021, tintOf(s, t, g + s * 3), 1)
      }
    }
  }

  // one new node for every strand that flows now; k: part of the video frame already passed
  function emit(f, t, k) {
    const S = f.S
    const n = f.nodes
    const st = f.strand
    const g = gush(t)
    const ox = mix(f.prevOx, f.ox, k)
    const oy = mix(f.prevOy, f.oy, k)
    const top = f.height(13) * .8
    const low = f.height(14) - .004
    burst(f, t, ox, oy)
    const total = light ? (many ? STRANDS_LEAST : STRANDS_LESS) : many ? STRANDS_LESS : STRANDS
    const pulse = noise(t * 6.1, f.id * 13 + 2)
    const sway = noise(t * 1.9, f.id * 9 + 3) - .5
    let push = 0
    for (let i = 0; i < GUSH.length; i++) push = Math.max(push, bump(t, GUSH[i] - .02, GUSH[i] + .01, GUSH[i] + .12, GUSH[i] + .34))
    const strong = Math.max(g, push * .95) // the first liquid is the fastest: nothing overtakes it and curls
    for (let i = 0; i < total; i++) {
      const c = i * SF
      const core = i < CORE
      const place = st[c + S_PLACE]
      const seed = st[c + S_SEED]
      const own = t - st[c + S_DELAY]
      let amount
      if (core) {
        const p = sheet(own)
        const late = sheet(own + .03) < p ? st[c + S_LATE] : 0
        amount = p * smooth(late - .02, late + .45, p) * (.78 + .42 * noise(t * 9.5, place * 1.3 + f.id * 9))
        if (Math.abs(place) >= .4) amount *= smooth(.10, .32, noise(t * 3.1, place * 1.6 + 7) + g * .45)
      } else {
        amount = flow(own) * smooth(.30, .56, noise(t * 3.3, seed) + g * .33 + push * .15 - Math.abs(place) * .10) * (.45 + .9 * noise(t * 7.3, seed * 1.7))
      }
      if (amount < .07) {
        f.run[i] = 0
        continue
      }
      // where it leaves the mouth
      const s = clamp(place + (core ? .16 : .34) * (noise(t * 2.3, seed) - .5), -1.05, 1.05)
      const a = s * f.w * .74
      const b = mix(top, low, mix(.50 + .40 * st[c + S_LAYER], .95, 1 - smooth(.15, .55, g))) * (1 - .45 * s * s)
      // speed along the face normal, sideways and down, in face heights / s
      const slow = noise(t * 2.4, seed * .13 + f.id)
      let speed
      let fan
      let turn
      let dive
      if (core) {
        speed = .72 + .50 * pulse + .32 * noise(t * 5.7, place * .9 + 31)
        fan = .20 + .42 * strong
        turn = (noise(t * 5.1 + 9, place * .8 + 60) - .5) * .20
        dive = .80 + .45 * noise(place * 2.2 + 5, t * 1.3 + f.id * 3)
      } else {
        speed = .55 + .42 * slow + .42 * pulse + .44 * noise(t * 5.7, seed * 1.9)
        fan = .16 + (.42 + .40 * st[c + S_WILD]) * strong
        turn = (noise(t * 5.1 + 9, seed * 2.3) - .5) * .62
        dive = 1
      }
      speed *= (1 + .75 * push) * (.62 + 1.25 * strong)
      const side0 = s * fan + turn * (.6 + .4 * strong) + sway * .55
      const down0 = (1 + 1.5 * push) * dive * (.12 + .26 * strong + .26 * st[c + S_LAYER] + .26 * (pulse - .5))
      const old = (i * NODES + f.head[i]) * NF
      f.run[i]++
      f.head[i] = (f.head[i] + 1) % NODES
      f.len[i] = Math.min(NODES, f.len[i] + 1)
      const run = f.run[i]
      const o = (i * NODES + f.head[i]) * NF
      // neighbours of one run leave almost in the same direction, and never faster than the liquid in front of them
      const follow = run > 1 ? 1 - Math.exp(-STEP / (run < 9 ? .09 : .04)) : 1
      st[c + S_SPEED] += (speed - st[c + S_SPEED]) * follow
      st[c + S_SIDE] += (side0 - st[c + S_SIDE]) * follow
      st[c + S_DOWN] += (down0 - st[c + S_DOWN]) * follow
      if (run > 1 && run < 16) st[c + S_DOWN] = Math.min(st[c + S_DOWN], n[old + N_VY] / S - f.ey * st[c + S_SIDE])
      const sp = S * st[c + S_SPEED]
      const side = S * st[c + S_SIDE]
      const down = S * st[c + S_DOWN]
      n[o + N_X] = ox + (f.ex * a - f.ey * b) * S
      n[o + N_Y] = oy + (f.ey * a + f.ex * b) * S
      n[o + N_Z] = -S * .05
      n[o + N_VX] = f.ex * side + f.fx * sp * .75
      n[o + N_VY] = f.ey * side + down
      n[o + N_VZ] = -f.fz * sp * 1.1
      let r = S * st[c + S_SIZE] * (.72 + .55 * noise(t * 8, seed * 3))
      if (core) r *= .0345 * Math.min(amount, 1.2) ** .95 * mix(.6, 1, smooth(0, 4, run))
      else r *= .0195 * Math.min(amount, 1.2) ** .5 * mix(.16, 1, smooth(0, st[c + S_TAPER], run)) // thin leading end
      n[o + N_R] = r
      n[o + N_LEN] = Math.hypot(n[o + N_VX], n[o + N_VY], n[o + N_VZ]) * STEP
      n[o + N_BORN] = t
      n[o + N_AGE] = 0
      n[o + N_COL] = tintOf(s, t, core ? i % 3 : i)
      n[o + N_LINK] = run > 1 ? 1 : 0
      n[o + N_RND] = f.random()
      n[o + N_LUMP] = 0
      n[o + N_FOOD] = 0
      if (core && g > .45 && t > f.nextLump && f.random() < .3) {
        f.nextLump = t + .045 + .05 * f.random()
        n[o + N_LUMP] = S * (.034 + .034 * f.random())
      } else if (core && g > .35 && Math.abs(s) < .85 && t > f.nextFood && f.random() < .3) {
        f.nextFood = t + .022 + .035 * f.random()
        n[o + N_FOOD] = 1 + Math.floor(f.random() * 2.999)
      }
      if (!core && f.random() < .020 * g) {
        cluster(f, n[o + N_X], n[o + N_Y], n[o + N_Z], n[o + N_VX] * 1.1 + s * S * .25, n[o + N_VY], n[o + N_VZ] * 1.1, 2 + Math.floor(f.random() * 3), .011, n[o + N_COL], 1)
      }
    }
  }

  // index of a node in the flat array; j - how many nodes back from the newest one
  const nodeAt = (f, i, j) => (i * NODES + (f.head[i] - j + NODES) % NODES) * NF

  // ---------- motion of the strands
  function stepStrands(f, dt) {
    const S = f.S
    const n = f.nodes
    const G = f.grid
    const cell = S * .075
    const gx = f.ox - GRID_W * cell / 2
    const gy = f.oy - cell * 3
    const line = GRID_W * 3
    // particle -> grid: mass and momentum; the coarse grid is what makes neighbouring strands move as one liquid
    G.fill(0)
    for (let i = 0; i < STRANDS; i++) {
      for (let j = 0; j < f.len[i]; j++) {
        const o = nodeAt(f, i, j)
        const u = (n[o + N_X] - gx) / cell - .5
        const v = (n[o + N_Y] - gy) / cell - .5
        const a = Math.floor(u)
        const b = Math.floor(v)
        if (a < 0 || b < 0 || a >= GRID_W - 1 || b >= GRID_H - 1) continue
        for (let k = 0; k < 4; k++) {
          const kx = k & 1
          const ky = k >> 1
          const w = (kx ? u - a : 1 - u + a) * (ky ? v - b : 1 - v + b)
          const c = ((b + ky) * GRID_W + a + kx) * 3
          G[c] += w
          G[c + 1] += w * n[o + N_VX]
          G[c + 2] += w * n[o + N_VY]
        }
      }
    }
    // middle of the stream in every row; below -1e8 - the row is empty
    for (let j = 0; j < GRID_H; j++) {
      let m = 0
      let x = 0
      for (let i = 0; i < GRID_W; i++) {
        const w = G[(j * GRID_W + i) * 3]
        m += w
        x += w * i
      }
      f.row[j] = m > .5 ? gx + (x / m + .5) * cell : -1e9
    }
    for (let c = 0; c < G.length; c += 3) {
      if (G[c] <= 1e-4) continue
      G[c + 1] /= G[c]
      G[c + 2] /= G[c]
    }
    // grid -> particle, forces, motion
    for (let i = 0; i < STRANDS; i++) {
      const core = i < CORE
      for (let j = 0; j < f.len[i]; j++) {
        const o = nodeAt(f, i, j)
        const age = n[o + N_AGE]
        const a = Math.floor((n[o + N_X] - gx) / cell - .5)
        const b = Math.floor((n[o + N_Y] - gy) / cell - .5)
        if (a > 0 && b > 0 && a < GRID_W - 2 && b < GRID_H - 2) {
          const c = (b * GRID_W + a) * 3
          const m0 = G[c]
          const m1 = G[c + 3]
          const m2 = G[c + line]
          const m3 = G[c + line + 3]
          const m = m0 + m1 + m2 + m3
          if (m > .01) {
            const mx = (m0 * G[c + 1] + m1 * G[c + 4] + m2 * G[c + line + 1] + m3 * G[c + line + 4]) / m
            const my = (m0 * G[c + 2] + m1 * G[c + 5] + m2 * G[c + line + 2] + m3 * G[c + line + 5]) / m
            n[o + N_VX] += (mx - n[o + N_VX]) * (1 - Math.exp(-dt * (core ? 6 : 2.4)))
            n[o + N_VY] += (my - n[o + N_VY]) * (1 - Math.exp(-dt * 2.4))
            if (age > .1) n[o + N_VX] += (m1 + m3 - m0 - m2) / m * S * (core ? .12 : .40) * dt // cohesion pulls to the denser side
          }
          if (core && f.row[b] > -1e8) n[o + N_VX] += (f.row[b] - n[o + N_X]) * (1.5 + 7 * smooth(.12, .45, age)) * dt
        }
        const wob = smooth(.05, .5, age) * S * (core ? 9 : 15) * dt
        const sx = n[o + N_X] / S * 5.5
        const sy = n[o + N_Y] / S * 3.6 - simTime * 3.0
        n[o + N_VX] += (noise(sx, sy + 40) - noise(sx + 9.3, sy + 11)) * wob
        n[o + N_VY] += (noise(sx + 5, sy) - .5) * wob * .6 + S * 5.2 * dt
        const hold = mix(1, .5, smooth(.0, .35, age)) * dt // the liquid partly follows the head
        n[o + N_X] += n[o + N_VX] * dt + f.mvx * hold
        n[o + N_Y] += n[o + N_VY] * dt + f.mvy * hold
        n[o + N_Z] += n[o + N_VZ] * dt
        n[o + N_AGE] += dt
      }
    }
    // surface tension along the strand: straightens kinks
    for (let i = 0; i < STRANDS; i++) {
      for (let j = 1; j < f.len[i] - 1; j++) {
        const a = nodeAt(f, i, j - 1)
        const o = nodeAt(f, i, j)
        const b = nodeAt(f, i, j + 1)
        if (!n[a + N_LINK] || !n[o + N_LINK]) continue
        n[o + N_X] += ((n[a + N_X] + n[b + N_X]) * .5 - n[o + N_X]) * .25
        n[o + N_Y] += ((n[a + N_Y] + n[b + N_Y]) * .5 - n[o + N_Y]) * .08
        n[o + N_VX] += ((n[a + N_VX] + n[b + N_VX]) * .5 - n[o + N_VX]) * .18
      }
    }
    for (let i = 0; i < STRANDS; i++) tear(f, i)
  }

  // a strand thins out and tears, every tear throws a group of droplets
  function tear(f, i) {
    const S = f.S
    const n = f.nodes
    const core = i < CORE
    const middle = core && Math.abs(f.strand[i * SF + S_PLACE]) < .4
    // the oldest nodes die
    while (f.len[i] > 0) {
      const o = nodeAt(f, i, f.len[i] - 1)
      if (n[o + N_AGE] <= .79 && n[o + N_Y] <= H + S * .3) break
      f.len[i]--
    }
    for (let j = 0; j < f.len[i] - 1; j++) {
      const o = nodeAt(f, i, j)
      if (!n[o + N_LINK]) continue
      const p = nodeAt(f, i, j + 1) // older
      const age = n[o + N_AGE]
      const dx = n[p + N_X] - n[o + N_X]
      const dy = n[p + N_Y] - n[o + N_Y]
      const long3 = Math.hypot(dx, dy, n[p + N_Z] - n[o + N_Z])
      const long2 = Math.hypot(dx, dy)
      // too thin
      const r = n[o + N_R] * Math.sqrt(n[o + N_LEN] / Math.max(long3, .1))
      const limit = S * .0034 * (.6 + 1.2 * n[o + N_RND]) + S * .011 * smooth(.25, .7, age) * n[o + N_RND] * (middle ? .3 : 1)
      const thin = r < limit && age > .06
      // folded back or bent too sharply
      let curl = false
      if (long2 > S * .003) {
        curl = dx * (n[o + N_VX] + n[p + N_VX]) + dy * (n[o + N_VY] + n[p + N_VY]) < 0
        if (j > 0) {
          const q = nodeAt(f, i, j - 1) // newer
          const ux = n[o + N_X] - n[q + N_X]
          const uy = n[o + N_Y] - n[q + N_Y]
          const ul = Math.hypot(ux, uy)
          if (n[q + N_LINK] && ul > S * .003 && dx * ux + dy * uy < .64 * long2 * ul) curl = true
        }
      }
      // a neck of a fibre
      const born = n[o + N_BORN]
      const neck = !core && Math.sin(born * 46 + i * 2.1 + 3 * noise(born * 5, i)) < -.8 && age > .16 + .40 * f.strand[i * SF + S_LAYER]
      // lies across the stream
      const flat = age > .06 && Math.abs(dx) > S * .030 && Math.abs(dx) > 1.3 * Math.abs(dy)
      if (!thin && !curl && !neck && !flat) continue
      n[o + N_LINK] = 0
      if (f.random() < .09 + .13 * gush(simTime)) {
        cluster(f, n[o + N_X], n[o + N_Y], n[o + N_Z], n[o + N_VX], n[o + N_VY], n[o + N_VZ], 1 + Math.floor(f.random() * 4), .011, n[o + N_COL], .8)
      }
    }
  }

  // ---------- dirty chin: rivulets in face coordinates (drawn into the skin film) and drool strings on the screen
  function prepareChin(f) {
    const R = f.runners
    for (let i = 0; i < RUNNERS; i++) {
      const o = i * RF
      const l = RUN_PLACE[i]
      const mixed = (i * 5) % 6 // neighbours do not start one after another
      R[o + R_L] = l + (f.random() - .5) * .12
      R[o + R_K] = .05
      R[o + R_WAIT] = GUSH[0] + .10 + .16 * mixed + f.random() * .08
      R[o + R_V] = .50 + .75 * f.random()
      R[o + R_R] = RUN_RADIUS[i]
      R[o + R_END] = RUN_END[i]
      R[o + R_SEED] = f.random() * 90
      R[o + R_COL] = stripe ? .5 + .47 * l : .12 + .30 * f.random()
      R[o + R_LAST] = 3.72 + .085 * mixed + .05 * hash(i, 77)
      R[o + R_FILL] = .1
    }
    const P = f.ropes
    for (let i = 0; i < ROPES; i++) {
      const o = i * PF
      const l = ROPE_SPEC[i * 5]
      P[o + P_L] = l + (f.random() - .5) * .08
      P[o + P_LEN] = ROPE_SPEC[i * 5 + 1] * (.88 + .24 * f.random())
      P[o + P_AT] = ROPE_SPEC[i * 5 + 2]
      P[o + P_LIFE] = ROPE_SPEC[i * 5 + 3]
      P[o + P_R] = ROPE_SPEC[i * 5 + 4]
      P[o + P_COL] = stripe ? .5 + .47 * l : .14 + .28 * f.random()
      P[o + P_SEED] = f.random() * 50
    }
    f.chinReady = true
  }

  function stepRunner(f, o, t, dt) {
    const R = f.runners
    const S = f.S
    if (t < R[o + R_WAIT] || R[o + R_GONE]) return
    if (t > R[o + R_LAST]) {
      // the last run: a heavy bead slides to the edge of the chin and drips off
      if (!R[o + R_RUN]) {
        R[o + R_RUN] = 1
        if (R[o + R_K] > .7) R[o + R_K] = .25
      }
      R[o + R_K] += (.65 + 1.3 * smooth(0, .5, t - R[o + R_LAST])) * (.6 + .8 * noise(t * 5, R[o + R_SEED])) * dt
      if (R[o + R_K] <= 1) return
      R[o + R_GONE] = 1
      f.path(runX(R, o, 1), 1, f.pts, at2)
      drop(f, at2[0], at2[1], -S * .02, 0, S * .05, 0, S * (.0062 + .004 * f.random()), R[o + R_COL], 0)
      return
    }
    const fed = t < 3.2
    const slip = smooth(.30, .70, noise(t * 3.1, R[o + R_SEED])) // stops and slides
    R[o + R_K] += R[o + R_V] * (.08 + 1.05 * slip) * dt * (fed ? 1 : .4)
    if (R[o + R_K] <= R[o + R_END]) return
    R[o + R_K] = R[o + R_END]
    if (!fed || t <= R[o + R_AGAIN]) return
    f.path(R[o + R_L], R[o + R_END], f.pts, at2)
    if (R[o + R_END] > .9) drop(f, at2[0], at2[1], -S * .02, 0, S * .05, 0, S * (.0055 + .004 * f.random()), R[o + R_COL], 0)
    R[o + R_AGAIN] = t + .5 + f.random() * .6
    R[o + R_K] = .05
    R[o + R_END] = clamp(R[o + R_END] + (f.random() - .35) * .35, .5, 1)
  }

  // place of a rivulet across the chin at the height k: it winds a little
  const runX = (R, o, k) => R[o + R_L] + .05 * Math.sin(k * 5 + R[o + R_SEED]) * k

  // verlet string hanging from the lower lip
  function stepRope(f, i, t, dt) {
    const P = f.ropes
    const X = f.ropeP
    const S = f.S
    const o = i * PF
    const first = i * ROPE_N * 4
    const e = t - P[o + P_AT]
    if (e < 0 || P[o + P_DEAD]) return
    f.path(P[o + P_L], .10, f.pts, at2)
    const ax = at2[0]
    const ay = at2[1]
    if (!P[o + P_LIVE]) {
      P[o + P_LIVE] = 1
      for (let p = first; p < first + ROPE_N * 4; p += 4) {
        X[p] = X[p + 2] = ax
        X[p + 1] = X[p + 3] = ay
      }
    }
    if (!P[o + P_CUT] && e > P[o + P_LIFE]) { // tears near the lip, the end flies down as a drop
      P[o + P_CUT] = 2 + Math.floor(f.random() * 3)
      P[o + P_CUT_AT] = t
      const p = first + (ROPE_N - 1) * 4
      drop(f, X[p], X[p + 1], -S * .02, 0, S * .15, 0, S * P[o + P_R] * 1.6, P[o + P_COL], 1)
    }
    const cut = P[o + P_CUT]
    const after = cut ? t - P[o + P_CUT_AT] : 0
    if (after > .6) {
      P[o + P_DEAD] = 1
      return
    }
    // motion: air drag, swinging, gravity
    const wind = (noise(t * 1.3, f.id * 5 + 1) - .5) * S * 1.6 + (noise(t * 2.1, P[o + P_SEED]) - .5) * S * .7
    for (let j = 0; j < ROPE_N; j++) {
      const p = first + j * 4
      const loose = j / (ROPE_N - 1)
      const vx = (X[p] - X[p + 2]) * .915
      const vy = (X[p + 1] - X[p + 3]) * .975
      const hold = (1 - .07 * loose) * dt
      X[p + 2] = X[p] + f.mvx * hold
      X[p + 3] = X[p + 1] + f.mvy * hold
      X[p] = X[p + 2] + vx + wind * loose * dt * dt
      X[p + 1] = X[p + 3] + vy + S * 6.5 * dt * dt
    }
    // length; both halves of a torn string shrink
    const seg = P[o + P_LEN] * S * smooth(-.05, P[o + P_LIFE] * .95, e) / (ROPE_N - 1)
    const segUp = cut ? seg * mix(1, .3, smooth(0, .3, after)) : seg
    const segDown = cut ? seg * mix(1, .22, smooth(0, .22, after)) : seg
    for (let pass = 0; pass < 6; pass++) {
      X[first] = ax
      X[first + 1] = ay
      for (let j = 1; j < ROPE_N; j++) {
        if (cut === j) continue
        const b = first + j * 4
        const a = b - 4
        const dx = X[b] - X[a]
        const dy = X[b + 1] - X[a + 1]
        const L = Math.hypot(dx, dy) || 1
        const want = j < cut ? segUp : segDown
        if (L <= want) continue
        const c = (L - want) / L
        const m = j === 1 ? 1 : .5 // the first point is held by the lip
        X[b] -= dx * c * m
        X[b + 1] -= dy * c * m
        if (j === 1) continue
        X[a] += dx * c * .5
        X[a + 1] += dy * c * .5
      }
    }
  }

  function stepDrops(dt) {
    let kept = 0
    for (let i = 0; i < freeN; i++) {
      const o = i * DF
      const f = slots[free[o + D_FACE]]
      free[o + D_AGE] += dt
      free[o + D_VY] += f.S * 5.2 * dt
      const hold = mix(1, .5, smooth(0, .35, free[o + D_AGE])) * dt
      free[o + D_X] += free[o + D_VX] * dt + f.mvx * hold
      free[o + D_Y] += free[o + D_VY] * dt + f.mvy * hold
      free[o + D_Z] += free[o + D_VZ] * dt
      free[o + D_VX] *= .995
      if (free[o + D_AGE] > 1.2 || free[o + D_Y] > H + f.S * .2) continue // gone
      if (kept < i) free.copyWithin(kept * DF, o, o + DF)
      kept++
    }
    freeN = kept
  }

  // t: time of the step; k: part of the video frame already passed
  function step(t, dt, k) {
    for (let i = 0; i < FACES; i++) {
      const f = slots[i]
      if (!f.has) continue
      if (f.lost < .6 && t < 3.3) emit(f, t, k)
      stepStrands(f, dt)
      if (!f.chinReady) prepareChin(f)
      for (let j = 0; j < RUNNERS; j++) stepRunner(f, j * RF, t, dt)
      for (let j = 0; j < ROPES; j++) stepRope(f, j, t, dt)
    }
    stepDrops(dt)
  }

  // ---------- geometry for the GPU
  // perspective: nearer to the viewer is bigger and farther from the mouth
  function project(f, x, y, z, out) {
    const p = 1 / (1 - clamp(z / (3.4 * f.S), -.2, .5))
    out[0] = f.ox + (x - f.ox) * p
    out[1] = f.oy + (y - f.oy) * p
    out[2] = p
  }

  // node extrapolated from the last step to the frame
  function ahead(f, o, out) {
    const n = f.nodes
    const hold = mix(1, .5, smooth(0, .35, n[o + N_AGE])) * rest
    out[0] = n[o + N_X] + n[o + N_VX] * rest + f.mvx * hold
    out[1] = n[o + N_Y] + n[o + N_VY] * rest + f.mvy * hold
    out[2] = n[o + N_Z] + n[o + N_VZ] * rest
  }

  // piece of liquid; kind: 0 segment, 1 blob, 2 lump; born: times of birth of the ends; u: place across the stream; share: part of the flowing liquid
  function seg(f, x0, y0, x1, y1, r0, r1, born0, born1, u, col, amp, kind, seed, share) {
    if (segs.n >= segs.max) return
    const thinnest = 1.4 / field // thinner ones get fainter instead
    if (r0 < thinnest) {
      if (kind === 0 || r1 < thinnest) amp *= Math.max(r0, r1) / thinnest
      r0 = thinnest
    }
    if (r1 < thinnest) r1 = thinnest
    const R = Math.max(r0, r1) * 2
    const box = f.box
    box[0] = Math.min(box[0], x0 - R, x1 - R)
    box[1] = Math.min(box[1], y0 - R, y1 - R)
    box[2] = Math.max(box[2], x0 + R, x1 + R)
    box[3] = Math.max(box[3], y0 + R, y1 + R)
    const d = segs.data
    const o = segs.n++ * 16
    d[o] = x0
    d[o + 1] = y0
    d[o + 2] = x1
    d[o + 3] = y1
    d[o + 4] = r0
    d[o + 5] = r1
    d[o + 6] = now - born0
    d[o + 7] = now - born1
    d[o + 8] = u
    d[o + 9] = col
    d[o + 10] = amp
    d[o + 11] = f.S
    d[o + 12] = kind
    d[o + 13] = seed
    d[o + 14] = share
  }

  // small drop or a piece of food (food: 1..3) drawn on its own
  function put(f, x, y, dx, dy, r, col, seed, alpha, food) {
    if (drops.n >= drops.max) return
    const d = drops.data
    const o = drops.n++ * 12
    d[o] = x
    d[o + 1] = y
    d[o + 2] = dx
    d[o + 3] = dy
    d[o + 4] = r
    d[o + 5] = f.S
    d[o + 6] = col
    d[o + 8] = seed
    d[o + 9] = alpha
    d[o + 10] = f.id
    d[o + 11] = food
  }

  // radius of a node: necks along a fibre, thinning with age, thinner at torn ends
  function radius(f, i, j, o, scale) {
    const n = f.nodes
    const front = Math.min(lead[j], 5)
    const back = Math.min(trail[j], 5)
    if (i < CORE) {
      const fat = .85 + .70 * hash(i * 7 + f.id, 31)
      return n[o + N_R] * scale * mix(fat, 1, Math.min(lead[j], 6) / 6) * LEAD_CORE[front] * TRAIL_CORE[back]
    }
    const born = n[o + N_BORN]
    const neck = 1 + .55 * smooth(.08, .45, n[o + N_AGE]) * Math.sin(born * 46 + i * 2.1 + 3 * noise(born * 5, i))
    return n[o + N_R] * scale * neck * mix(.35, 1, smooth(0, .07, n[o + N_AGE])) * LEAD_FIBRE[front] * LEAD_FIBRE[back]
  }

  function buildStrand(f, i) {
    const S = f.S
    const n = f.nodes
    const core = i < CORE
    const place = f.strand[i * SF + S_PLACE]
    const len = f.len[i]
    for (let j = len - 1; j >= 0; j--) {
      lead[j] = j < len - 1 && n[nodeAt(f, i, j) + N_LINK] ? Math.min(lead[j + 1] + 1, 200) : 0
    }
    for (let j = 0; j < len; j++) {
      if (j === 0) trail[j] = f.run[i] > 0 ? 99 : 0
      else trail[j] = n[nodeAt(f, i, j - 1) + N_LINK] ? Math.min(trail[j - 1] + 1, 200) : 0
    }
    for (let j = 0; j < len - 1; j++) {
      const o = nodeAt(f, i, j)
      if (!n[o + N_LINK]) continue
      const p = nodeAt(f, i, j + 1) // older
      const age = n[o + N_AGE]
      ahead(f, o, at3)
      const x = at3[0]
      const y = at3[1]
      const z = at3[2]
      project(f, x, y, z, pa)
      ahead(f, p, at3)
      project(f, at3[0], at3[1], at3[2], pb)
      const long3 = Math.hypot(x - at3[0], y - at3[1], z - at3[2])
      // the volume is kept: a longer piece is thinner; the sheet swells a little while it falls
      let thick = Math.sqrt(n[o + N_LEN] / Math.max(long3, .1))
      if (core) thick = clamp(thick, .82, 1.25) * (1 + (Math.abs(place) < .5 ? 1.7 : 1.3) * age * smooth(.010, .024, n[o + N_R] / S))
      else thick = clamp(thick, .3, 1.4)
      const end = 1 - smooth(.55, .79, age) * .75
      const r0 = radius(f, i, j, o, thick * pa[2] * end)
      const r1 = radius(f, i, j + 1, p, thick * pb[2] * end)
      const born = n[o + N_BORN]
      const amp = core ? mix(1, .30 + .95 * smooth(.25, .75, noise(born * 13, place * 2.6 + 20)), smooth(.12, .55, age)) : 1
      seg(f, pa[0], pa[1], pb[0], pb[1], r0, r1, born, n[p + N_BORN], place, n[o + N_COL], amp, 0, 0, core ? 1 : .12)
      if (lead[j + 1] === 0 && trail[j + 1] > 3) { // drop on the tip
        let R
        if (core) R = n[p + N_R] * pb[2] * 1.15 * (.85 + .70 * hash(i * 7 + f.id, 31)) * end
        else R = Math.min(n[p + N_R] * thick * pb[2] * 1.1, S * .0135) * end
        if (R > S * .003) seg(f, pb[0], pb[1], pb[0], pb[1], R, 0, n[p + N_BORN], 0, place, n[p + N_COL], 1, 1, 0, core ? .5 : .06)
      }
    }
    if (!core) return
    for (let j = 0; j < len; j++) {
      const o = nodeAt(f, i, j)
      const age = n[o + N_AGE]
      const col = n[o + N_COL]
      const rnd = n[o + N_RND]
      const born = n[o + N_BORN]
      ahead(f, o, at3)
      project(f, at3[0], at3[1], at3[2], pa)
      if (trail[j] === 0 && lead[j] > 4 && age < .6) { // the torn upper edge is drawn back into beads
        seg(f, pa[0], pa[1], pa[0], pa[1], n[o + N_R] * pa[2] * (.65 + .5 * rnd), 0, born, 0, place, col, 1, 1, 0, .5)
      }
      if (n[o + N_LUMP]) {
        const r = n[o + N_LUMP] * pa[2] * smooth(-.04, .16, age) * (1 - smooth(.6, .79, age))
        if (r > 1) seg(f, pa[0], pa[1], pa[0], pa[1], r, 0, born, 0, place, col, 1, 2, rnd, 1)
      } else if (n[o + N_FOOD] && age > .03 && now > READY) {
        const r = S * (.0125 + .0095 * rnd) * pa[2] * smooth(.02, .10, age)
        put(f, pa[0], pa[1], n[o + N_VX] * .001, n[o + N_VY] * .001, r, 0, rnd, 1 - smooth(.70, .78, age), n[o + N_FOOD])
      }
    }
  }

  // liquid in the opening of the mouth: a - across, b - down, face units
  function atMouth(f, a, b, out) {
    out[0] = f.ox + (f.ex * a - f.ey * b) * f.S
    out[1] = f.oy + (f.ey * a + f.ex * b) * f.S
  }

  // liquid rising from the throat: lanes from the middle of the opening down to the lip; their age is negative, so the flow pattern runs on into the sheet
  function buildThroat(f, t) {
    const top = f.height(13)
    const low = f.height(14)
    f.low = low
    const flood = smooth(.12, .7, sheet(t))
    const hang = bulge(t)
    const fill = Math.max(flood, .92 * rise(t))
    if (fill <= (flood > .02 ? .02 : .12)) return
    const narrow = mix(.70, 1, flood)
    for (let i = 0; i < 6; i++) {
      const n1 = noise(t * 3.4, i * 7 + f.id)
      const n2 = noise(t * 4.6 + 9, i * 5)
      const s = (i - 2.5) / 2.75 + .22 * (n2 - .5)
      const a = s * f.w * narrow
      const up = 1 - fill * (.80 + .14 * (n1 - .5)) * (1 - .25 * s * s)
      const R = f.S * .0285 * (1 + .6 * (n2 - .5)) * Math.sqrt(fill)
      atMouth(f, a * .78, mix(top * (1 - .8 * s * s), low, up), pa)
      atMouth(f, a * .82, low - .004 - .012 * (1 - s * s) + hang * .078 * (1 - s * s) * (.35 + 1.1 * n1), pb)
      seg(f, pa[0], pa[1], pb[0], pb[1], R * .85, R * (1 + .45 * hang * (n2 - .2)), t + .11, t, s, tintOf(s, t, 1), 1, 0, 0, 1)
    }
  }

  // radius of a thread between the lips, u: 0..1 along it; it breaks near the middle
  const lipRadius = (w, open, u) => w * (.42 + .9 * (2 * u - 1) ** 2) * (1 - smooth(0, .25, open * .75 - Math.abs(u - .55)))

  // wet threads between the lips when a gush dies
  function buildLips(f, t) {
    const top = f.height(13)
    const low = f.height(14)
    for (let k = 0; k < LIPS.length / 5; k++) {
      const e = t - LIPS[k * 5] - .02 * f.id
      const s = LIPS[k * 5 + 1]
      const life = LIPS[k * 5 + 2]
      if (e < 0 || e > life) continue
      const a = s * f.w * .8
      const y0 = mix(top, 0, s * s * .8) - .006
      const y1 = mix(low, 0, s * s * .8) + .004
      const open = smooth(.55, 1, e / life)
      const w = f.S * .0072 * LIPS[k * 5 + 4] * (1 - .45 * e / life)
      const tilt = LIPS[k * 5 + 3] * f.w
      const bow = .016 * Math.sin(t * 6 + k * 2) + s * .02
      for (let j = 0; j < 6; j++) {
        const u0 = j / 6
        const u1 = (j + 1) / 6
        const r0 = lipRadius(w, open, u0)
        const r1 = lipRadius(w, open, u1)
        if (Math.max(r0, r1) < f.S * .0008) continue
        atMouth(f, a + tilt * u0 + bow * Math.sin(Math.PI * u0), mix(y0, y1, u0), pa)
        atMouth(f, a + tilt * u1 + bow * Math.sin(Math.PI * u1), mix(y0, y1, u1), pb)
        seg(f, pa[0], pa[1], pb[0], pb[1], r0, r1, 0, 0, s, stripe ? .5 + .47 * s : .4, 1, 0, 0, .004)
      }
    }
  }

  // radius of a drool string at its point j
  function ropeRadius(P, o, j, t) {
    const h = j / (ROPE_N - 1)
    const cut = P[o + P_CUT]
    const after = t - P[o + P_CUT_AT]
    let k = mix(.92, .46, smooth(0, .5, h))
    if (cut && j >= cut) k *= 1 - smooth(0, .2, after)
    if (cut && j < cut) k *= 1 - smooth(.05, .42, after)
    k *= 1 + .3 * Math.sin(j * 2.3 + P[o + P_SEED]) * smooth(.2, .5, h)
    return k * smooth(0, .25, t - P[o + P_AT])
  }

  function buildRope(f, i, t) {
    const P = f.ropes
    const X = f.ropeP
    const o = i * PF
    if (!P[o + P_LIVE] || P[o + P_DEAD]) return
    const first = i * ROPE_N * 4
    const cut = P[o + P_CUT]
    const after = t - P[o + P_CUT_AT]
    const R = f.S * P[o + P_R]
    const u = P[o + P_L]
    const col = P[o + P_COL]
    const e = rest / STEP // extrapolation from the previous step
    let x0 = 0
    let y0 = 0
    let r0 = 0
    let px = 0 // previous point, one before the last at the end of the loop
    let py = 0
    for (let j = 0; j < ROPE_N; j++) {
      const p = first + j * 4
      const x = X[p] + (X[p] - X[p + 2]) * e
      const y = X[p + 1] + (X[p + 1] - X[p + 3]) * e
      const r = R * ropeRadius(P, o, j, t)
      const torn = cut && (j === cut || (j > cut && after > .2))
      if (j > 0 && !torn) seg(f, x0, y0, x, y, r0, r, 0, 0, u, col, 1, 0, 0, .004)
      if (cut && j === cut - 1) { // bead on the torn end
        const bead = R * .8 * (1 - smooth(.05, .42, after))
        if (bead > .3) seg(f, x, y, x, y, bead, 0, 0, 0, u, col, 1, 1, 0, .004)
      }
      px = x0
      py = y0
      x0 = x
      y0 = y
      r0 = r
    }
    if (cut) return
    const grow = smooth(.05, .5, t - P[o + P_AT]) // heavy drop on the end
    seg(f, px * .4 + x0 * .6, py * .4 + y0 * .6, x0, y0 + R * .5, R * .8 * grow, R * 1.75 * grow, 0, 0, u, col, 1.1, 0, 0, .004)
  }

  function buildDrops(t) {
    const visible = fade(t)
    for (let i = 0; i < freeN; i++) {
      const o = i * DF
      const f = slots[free[o + D_FACE]]
      const S = f.S
      const vx = free[o + D_VX]
      const vy = free[o + D_VY]
      const col = free[o + D_COL]
      const seed = free[o + D_SEED]
      project(f, free[o + D_X] + vx * rest, free[o + D_Y] + vy * rest, free[o + D_Z] + free[o + D_VZ] * rest, pa)
      const r = free[o + D_R] * pa[2]
      if (free[o + D_LAST]) {
        put(f, pa[0], pa[1], vx * .004, vy * .004, r, col, seed, 1 - smooth(4.8, 4.95, t), 0)
        continue
      }
      const stretch = .0075 * clamp(S * .0065 / r, .45, 1.3)
      const dx = vx * stretch
      const dy = vy * stretch
      if (r > S * .0115) { // a big one belongs to the liquid surface
        seg(f, pa[0] - dx * 1.2, pa[1] - dy * 1.2, pa[0], pa[1], r * .5, r * .92, 0, 0, col * 2 - 1, col, 1, 0, 0, .004)
        continue
      }
      const alpha = smooth(.02, .07, free[o + D_AGE]) * clamp(r / 1.5, .3, 1) * mix(1, .65, clamp(Math.hypot(dx, dy) / r / 7, 0, 1))
      put(f, pa[0], pa[1], dx, dy, Math.max(r, 1), col, seed, alpha * visible, 0)
    }
  }

  function build(t) {
    now = t
    segs.n = 0
    drops.n = 0
    for (let k = 0; k < FACES; k++) {
      const f = slots[k]
      if (!f.has) continue
      f.box[0] = f.box[1] = 1e9
      f.box[2] = f.box[3] = -1e9
      for (let i = 0; i < STRANDS; i++) buildStrand(f, i)
      buildThroat(f, t)
      buildLips(f, t)
      for (let i = 0; i < ROPES; i++) buildRope(f, i, t)
    }
    if (t > READY) buildDrops(t)
  }

  // ---------- masks: throat and the upper lip in front of the liquid
  function maskVertex(x, y, lip, hole, deep) {
    if (maskV.n >= maskV.max) return
    const d = maskV.data
    const o = maskV.n++ * 6
    d[o] = x
    d[o + 1] = y
    d[o + 2] = lip
    d[o + 3] = hole
    d[o + 4] = 0
    d[o + 5] = deep
  }

  // Catmull-Rom through four values
  const curve = (a, b, c, d, u) => .5 * (2 * b + (c - a) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (3 * b - a - 3 * c + d) * u * u * u)

  function buildMask(t) {
    maskV.n = 0
    const open = clamp(jaw(t) * 2.2, 0, 1)
    if (open < .02) return
    const N = INNER.length
    const soft = 1.5 / field // width of the soft edge, one and a half field pixels
    for (let s = 0; s < FACES; s++) {
      const f = slots[s]
      if (!f.has) continue
      const p = f.pts
      // smoothed contour of the lips, clockwise from the left corner, and the depth of the throat along it
      for (let i = 0; i < N; i++) {
        const a = INNER[(i + N - 1) % N] * 2
        const b = INNER[i] * 2
        const c = INNER[(i + 1) % N] * 2
        const d = INNER[(i + 2) % N] * 2
        for (let k = 0; k < 3; k++) {
          const u = k / 3
          const o = i * 3 + k
          ring[o * 2] = curve(p[a], p[b], p[c], p[d], u)
          ring[o * 2 + 1] = curve(p[a + 1], p[b + 1], p[c + 1], p[d + 1], u)
          ringDeep[o] = i + u <= 10 ? open * Math.sin(Math.PI * (i + u) / 10) : 0 // points 0..10 are the upper lip
        }
      }
      const cx = f.ox - f.ey * f.S * .02
      const cy = f.oy + f.ex * f.S * .02
      for (let i = 0; i < RING; i++) {
        const j = (i + 1) % RING
        const h = (i + RING - 1) % RING
        const l = (i + 2) % RING
        const ax = ring[i * 2]
        const ay = ring[i * 2 + 1]
        const bx = ring[j * 2]
        const by = ring[j * 2 + 1]
        maskVertex(cx, cy, 0, open, open * .34)
        maskVertex(ax, ay, 0, open, ringDeep[i])
        maskVertex(bx, by, 0, open, ringDeep[j])
        // soft outer edge: along the normals at both ends
        let tx = bx - ring[h * 2]
        let ty = by - ring[h * 2 + 1]
        let tl = Math.hypot(tx, ty) || 1
        const ux = ax + ty / tl * soft
        const uy = ay - tx / tl * soft
        tx = ring[l * 2] - ax
        ty = ring[l * 2 + 1] - ay
        tl = Math.hypot(tx, ty) || 1
        const vx = bx + ty / tl * soft
        const vy = by - tx / tl * soft
        maskVertex(ax, ay, 0, open, ringDeep[i])
        maskVertex(bx, by, 0, open, ringDeep[j])
        maskVertex(ux, uy, 0, 0, 0)
        maskVertex(ux, uy, 0, 0, 0)
        maskVertex(bx, by, 0, open, ringDeep[j])
        maskVertex(vx, vy, 0, 0, 0)
      }
      // band above the upper lip: hides the liquid behind it
      const upx = f.ey * f.S * .22
      const upy = -f.ex * f.S * .22
      for (let i = 0; i < 30; i++) {
        const ax = ring[i * 2]
        const ay = ring[i * 2 + 1]
        const bx = ring[i * 2 + 2]
        const by = ring[i * 2 + 3]
        maskVertex(ax, ay, 1, 0, 0)
        maskVertex(bx, by, 1, 0, 0)
        maskVertex(ax + upx, ay + upy, 1, 0, 0)
        maskVertex(ax + upx, ay + upy, 1, 0, 0)
        maskVertex(bx, by, 1, 0, 0)
        maskVertex(bx + upx, by + upy, 1, 0, 0)
      }
    }
  }

  // ---------- boxes that need the full shader: a face with its liquid; overlapping ones are joined
  function buildBoxes() {
    boxN = 0
    const B = boxes
    for (let s = 0; s < FACES; s++) {
      const f = slots[s]
      if (!f.has) continue
      let x0 = f.box[0]
      let y0 = f.box[1]
      let x1 = f.box[2]
      let y1 = Math.max(f.box[3], f.oy + f.S * .46)
      for (const i of OVAL) {
        x0 = Math.min(x0, f.pts[i * 2])
        y0 = Math.min(y0, f.pts[i * 2 + 1])
        x1 = Math.max(x1, f.pts[i * 2])
        y1 = Math.max(y1, f.pts[i * 2 + 1])
      }
      const m = f.S * .06
      x0 = clamp(x0 - m, 0, W)
      y0 = clamp(y0 - m, 0, H)
      x1 = clamp(x1 + m, 0, W)
      y1 = clamp(y1 + m, 0, H)
      if (x1 - x0 <= 1 || y1 - y0 <= 1) continue
      // swallow every box it touches, and check again, because it has grown
      for (let i = 0; i < boxN; i++) {
        const o = i * 4
        if (x0 >= B[o + 2] || B[o] >= x1 || y0 >= B[o + 3] || B[o + 1] >= y1) continue
        x0 = Math.min(x0, B[o])
        y0 = Math.min(y0, B[o + 1])
        x1 = Math.max(x1, B[o + 2])
        y1 = Math.max(y1, B[o + 3])
        boxN--
        B.copyWithin(o, boxN * 4, boxN * 4 + 4)
        i = -1
      }
      const o = boxN++ * 4
      B[o] = x0
      B[o + 1] = y0
      B[o + 2] = x1
      B[o + 3] = y1
    }
  }

  // ---------- skin film: new liquid for this frame
  function dab(f, l, k, r, h, col) { // l, k: place on the chin, see Face.path; r: radius, face units; h: thickness
    if (dabs.n >= dabs.max) return
    f.path(l, k, f.canon, at2)
    const d = dabs.data
    const o = dabs.n++ * 8
    d[o] = at2[0] / TX + .5
    d[o + 1] = (at2[1] - TY0) / (TY1 - TY0)
    d[o + 2] = r / TX
    d[o + 3] = r / (TY1 - TY0)
    d[o + 4] = f.id
    d[o + 5] = h
    d[o + 6] = col
  }

  // while it flows, the chin gets wet from the lip down
  function wetChin(f, t) {
    const spread = smooth(.36, 1.0, t)
    const strength = smooth(READY - .02, .5, t)
    for (let i = 0; i < 15; i++) {
      const l = (i / 14 * 2 - 1) * .80
      const deep = .12 + (.12 + .80 * noise(i * 1.1, f.id * 11 + 3) ** 1.6) * spread * (1 - .45 * l * l)
      const col = stripe ? .5 + .47 * l : .10 + .28 * noise(l * 3, f.id + 2)
      for (let j = 0; j < 5; j++) {
        const n = noise(i * 1.7 + 4, j * 1.3 + f.id * 5)
        const h = (.52 + .34 * n) * (1 - .55 * l ** 4) * strength * (1 - .42 * j / 4)
        dab(f, l + .06 * (n - .5), .02 + (deep - .02) * j / 4, .036 - .010 * j / 4, h, col)
      }
    }
  }

  function wetRunner(f, o, t) {
    const R = f.runners
    if (!f.chinReady || t <= R[o + R_WAIT] || R[o + R_GONE]) return
    const k = R[o + R_K]
    const col = R[o + R_COL]
    const seed = R[o + R_SEED]
    const wide = .45 + .85 * noise(k * 7, seed)
    if (t > R[o + R_LAST]) { // heavy bead with a short tail
      const r = Math.max(R[o + R_R], .0085)
      dab(f, runX(R, o, k), k, r * (1.15 + .3 * wide), 2.4, col)
      for (let j = 1; j < 5; j++) {
        const b = k - j * .035
        if (b > .04) dab(f, runX(R, o, b), b, r * (1 - .15 * j), 2.2 - .28 * j, col)
      }
      return
    }
    dab(f, runX(R, o, k), k, R[o + R_R] * 1.1 * wide * smooth(0, .12, k), 1.25, col)
    R[o + R_FAR] = Math.max(R[o + R_FAR], k)
    for (let j = 0; j < 4; j++) { // the trail is fed at scattered points, so it never breaks
      R[o + R_FILL] = (R[o + R_FILL] + .381966) % 1
      const b = mix(.04, R[o + R_FAR], R[o + R_FILL])
      dab(f, runX(R, o, b), b, R[o + R_R] * (.42 + .75 * noise(b * 7, seed)), 1.05, col)
    }
  }

  function buildDabs(t) {
    dabs.n = 0
    for (let i = 0; i < FACES; i++) {
      const f = slots[i]
      if (!f.has) continue
      if (t > READY && t < 3.3) wetChin(f, t)
      for (let j = 0; j < RUNNERS; j++) wetRunner(f, j * RF, t)
    }
  }

  // ---------- drawing
  // everything the passes rely on; the caller may leave any state behind
  function resetState() {
    gl.disable(gl.DEPTH_TEST)
    gl.disable(gl.STENCIL_TEST)
    gl.disable(gl.CULL_FACE)
    gl.disable(gl.BLEND)
    gl.disable(gl.SCISSOR_TEST)
    gl.disable(gl.POLYGON_OFFSET_FILL)
    gl.disable(gl.SAMPLE_ALPHA_TO_COVERAGE)
    gl.disable(gl.SAMPLE_COVERAGE)
    gl.disable(gl.RASTERIZER_DISCARD)
    gl.colorMask(true, true, true, true)
    gl.blendEquation(gl.FUNC_ADD)
    gl.clearColor(0, 0, 0, 0)
    for (let i = 0; i < 7; i++) gl.bindSampler(i, null)
    gl.activeTexture(gl.TEXTURE0)
  }

  function bind(unit, tex, location) {
    gl.activeTexture(gl.TEXTURE0 + unit)
    gl.bindTexture(gl.TEXTURE_2D, tex)
    gl.uniform1i(location, unit)
  }

  function output(t) {
    gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb)
    gl.viewport(0, 0, t.w, t.h)
  }

  // program for a full-screen triangle
  function full(program) {
    gl.useProgram(program.p)
    gl.bindVertexArray(empty)
  }

  const triangle = () => gl.drawArrays(gl.TRIANGLES, 0, 3)

  // full-screen triangle inside the boxes; k: scale of the target
  function inBoxes(k) {
    gl.enable(gl.SCISSOR_TEST)
    for (let i = 0; i < boxN; i++) {
      const x = Math.floor(boxes[i * 4] * k)
      const y = Math.floor((H - boxes[i * 4 + 3]) * k)
      const x1 = Math.ceil(boxes[i * 4 + 2] * k)
      const y1 = Math.ceil((H - boxes[i * 4 + 1]) * k)
      gl.scissor(x, y, x1 - x, y1 - y)
      triangle()
    }
    gl.disable(gl.SCISSOR_TEST)
  }

  function setPalette(u) {
    gl.uniform3fv(u.ramp, rampData)
    gl.uniform3fv(u.absorbK, absorbData)
    gl.uniform1f(u.tintK, palette.tint)
    gl.uniform2f(u.size, W, H)
    gl.uniform2f(u.envK, short / W, short / H)
  }

  // blurred camera and the light of every face
  function drawLight(camera, dt) {
    output(env)
    full(pEnv)
    bind(0, camera, pEnv.u.cam)
    gl.bindSampler(0, smoothClamp)
    gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h)
    triangle()
    gl.bindSampler(0, null)
    gl.bindTexture(gl.TEXTURE_2D, env.tex[0])
    gl.generateMipmap(gl.TEXTURE_2D)

    uCheeks.fill(.5)
    let count = 0
    for (let i = 0; i < FACES; i++) {
      const f = slots[i]
      if (!f.has) continue
      count++
      for (let j = 0; j < 2; j++) {
        uCheeks[i * 4 + j * 2] = f.raw[CHEEKS[j] * 3] / W
        uCheeks[i * 4 + j * 2 + 1] = 1 - f.raw[CHEEKS[j] * 3 + 1] / H
      }
    }
    output(lightT)
    full(pLight)
    bind(0, env.tex[0], pLight.u.env)
    gl.uniform4fv(pLight.u.cheeks, uCheeks)
    gl.enable(gl.BLEND)
    gl.blendColor(0, 0, 0, lightOn ? 1 - Math.exp(-dt * 4) : 1)
    gl.blendFunc(gl.CONSTANT_ALPHA, gl.ONE_MINUS_CONSTANT_ALPHA)
    triangle()
    gl.disable(gl.BLEND)
    lightOn = count > 0
  }

  // moves the skin film and adds new liquid; returns the texture with the result
  function drawFilm(t, dt) {
    const from = filmFlip ? filmB : filmA
    const to = filmFlip ? filmA : filmB
    filmFlip = !filmFlip
    uGrav.fill(0)
    for (let i = 0; i < FACES; i++) {
      const f = slots[i]
      if (!f.has) continue
      uGrav[i * 4] = f.ey / TX
      uGrav[i * 4 + 1] = f.ex / (TY1 - TY0)
      uGrav[i * 4 + 2] = mix(.10, .012, smooth(3.0, 3.35, t))
      uGrav[i * 4 + 3] = smooth(0, .5, drain(t))
    }
    output(to)
    full(pFilm)
    bind(0, from.tex[0], pFilm.u.film)
    bind(1, noiseT, pFilm.u.noiseT)
    gl.uniform1f(pFilm.u.dt, dt)
    gl.uniform4fv(pFilm.u.grav, uGrav)
    triangle()
    if (dabs.n > 0) {
      gl.useProgram(pDab.p)
      upload(gl, dabs)
      gl.enable(gl.BLEND)
      gl.blendEquation(gl.MAX)
      gl.blendFunc(gl.ONE, gl.ONE)
      gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, dabs.n)
      gl.blendEquation(gl.FUNC_ADD)
      gl.disable(gl.BLEND)
    }
    return to.tex[0]
  }

  function drawMask(t) {
    output(mask)
    gl.clearColor(0, 0, 0, 0)
    gl.clear(gl.COLOR_BUFFER_BIT)
    gl.useProgram(pMask.p)
    gl.uniform2f(pMask.u.size, W, H)
    gl.enable(gl.BLEND)
    gl.blendFunc(gl.ONE, gl.ONE)
    gl.blendEquation(gl.MAX)
    const tone = queasy(t)
    for (let s = 0; s < FACES && tone > .01; s++) {
      const f = slots[s]
      if (!f.has) continue
      const d = toneV.data
      for (let i = 0; i < POINTS; i++) {
        d[i * 6] = f.pts[i * 2]
        d[i * 6 + 1] = f.pts[i * 2 + 1]
        d[i * 6 + 4] = tone * toneW[i]
      }
      toneV.n = POINTS
      upload(gl, toneV)
      gl.drawElements(gl.TRIANGLES, triangles.length, gl.UNSIGNED_SHORT, 0)
    }
    if (maskV.n > 0) {
      upload(gl, maskV)
      gl.drawArrays(gl.TRIANGLES, 0, maskV.n)
    }
    gl.blendEquation(gl.FUNC_ADD)
    gl.disable(gl.BLEND)
  }

  // sum of the skin film and of all pieces of liquid
  function drawField(t, film) {
    output(liquid)
    gl.clearColor(0, 0, 0, 0)
    gl.clear(gl.COLOR_BUFFER_BIT)
    gl.enable(gl.BLEND)
    gl.blendFunc(gl.ONE, gl.ONE)
    if (t > READY && drain(t) < 1) {
      gl.useProgram(pSkin.p)
      gl.uniform2f(pSkin.u.size, W, H)
      gl.uniform1f(pSkin.u.drain, drain(t))
      bind(0, film, pSkin.u.film)
      bind(1, noiseT, pSkin.u.noiseT)
      for (let s = 0; s < FACES; s++) {
        const f = slots[s]
        if (!f.has) continue
        const d = skinV.data
        for (let i = 0; i < POINTS; i++) {
          d[i * 5] = f.pts[i * 2]
          d[i * 5 + 1] = f.pts[i * 2 + 1]
          d[i * 5 + 2] = f.canon[i * 2] / TX + .5
          d[i * 5 + 3] = (f.canon[i * 2 + 1] - TY0) / (TY1 - TY0)
          d[i * 5 + 4] = skinW[i]
        }
        skinV.n = POINTS
        upload(gl, skinV)
        gl.uniform1f(pSkin.u.tile, s)
        gl.uniform1f(pSkin.u.S, f.S)
        gl.drawElements(gl.TRIANGLES, triangles.length, gl.UNSIGNED_SHORT, 0)
      }
    }
    if (segs.n > 0) {
      gl.useProgram(pSeg.p)
      gl.uniform2f(pSeg.u.size, W, H)
      bind(0, noiseT, pSeg.u.noiseT)
      upload(gl, segs)
      gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, segs.n)
    }
    gl.disable(gl.BLEND)
  }

  // height and colour of the liquid, then its blurred height for the shadows
  function drawSurface(t) {
    output(surf)
    gl.clearColor(-.2, S0 * .001, .5, 0)
    gl.clear(gl.COLOR_BUFFER_BIT)
    full(pSurf)
    bind(0, liquid.tex[0], pSurf.u.A)
    bind(1, liquid.tex[1], pSurf.u.B)
    bind(2, mask.tex[0], pSurf.u.mask)
    bind(3, noiseT, pSurf.u.noiseT)
    gl.uniform2f(pSurf.u.px, 1 / fw, 1 / fh)
    gl.uniform1f(pSurf.u.S0, S0)
    gl.uniform1f(pSurf.u.stripe, stripe)
    gl.uniform1f(pSurf.u.time, t)
    inBoxes(field)

    const radius = clamp(S0 / 650, .5, 1.7) * 1.3
    full(pBlur)
    output(blurA)
    bind(0, surf.tex[0], pBlur.u.src)
    gl.uniform2f(pBlur.u.d, radius / bw, 0)
    triangle()
    output(blurB)
    bind(0, blurA.tex[0], pBlur.u.src)
    gl.uniform2f(pBlur.u.d, 0, radius / bh)
    triangle()
  }

  // plain camera everywhere, then the warped face with the liquid in the boxes, then the droplets
  function drawPicture(t, camera, framebuffer) {
    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer)
    gl.viewport(0, 0, W, H)
    gl.bindSampler(0, smoothClamp)
    full(pCopy)
    bind(0, camera, pCopy.u.cam)
    triangle()
    if (boxN > 0) {
      const u = pComp.u
      const open = JAW * jaw(t)
      const cheeks = puff(t)
      let n = 0
      for (let i = 0; i < FACES; i++) {
        const f = slots[i]
        if (!f.has) continue
        const o = n * 4
        uO[o] = f.ox
        uO[o + 1] = f.oy
        uO[o + 2] = f.S
        uO[o + 3] = f.seam
        uA[o] = f.ex
        uA[o + 1] = f.ey
        uA[o + 2] = f.wl
        uA[o + 3] = f.wr
        uJ[o] = open
        uJ[o + 1] = cheeks
        uJ[o + 2] = f.yl
        uJ[o + 3] = f.yr
        uK[o] = f.kl
        uK[o + 1] = f.kr
        uK[o + 2] = f.low
        uSlot[n] = i
        n++
      }
      full(pComp)
      bind(0, camera, u.cam)
      bind(1, env.tex[0], u.env)
      bind(2, surf.tex[0], u.surf)
      bind(3, mask.tex[0], u.mask)
      bind(4, blurB.tex[0], u.blurT)
      bind(5, noiseT, u.noiseT)
      bind(6, lightT.tex[0], u.lightT)
      setPalette(u)
      gl.uniform1f(u.amount, fade(t))
      gl.uniform1f(u.depths, depths(t))
      gl.uniform1f(u.wet, wet(t))
      gl.uniform2f(u.px, 1 / fw, 1 / fh)
      gl.uniform2f(u.mini, 1 / bw, 1 / bh)
      gl.uniform1i(u.faces, n)
      gl.uniform4fv(u.fO, uO)
      gl.uniform4fv(u.fA, uA)
      gl.uniform4fv(u.fJ, uJ)
      gl.uniform4fv(u.fK, uK)
      gl.uniform1iv(u.slot, uSlot)
      inBoxes(1)
    }
    if (drops.n > 0) {
      const u = pDrop.u
      gl.useProgram(pDrop.p)
      upload(gl, drops)
      bind(0, camera, u.cam)
      bind(1, env.tex[0], u.env)
      bind(2, noiseT, u.noiseT)
      bind(3, surf.tex[0], u.surf)
      bind(6, lightT.tex[0], u.lightT)
      setPalette(u)
      gl.uniform3fv(u.chunkC, chunkData)
      gl.enable(gl.BLEND)
      gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ZERO, gl.ONE)
      gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, drops.n)
      gl.disable(gl.BLEND)
    }
    gl.bindSampler(0, null)
    gl.bindVertexArray(null)
  }

  // camera: texture with the first row at the bottom, W x H; faces: arrays of 478 landmarks x, y, z in canvas pixels, y down
  // time: seconds from the start; dt: length of this frame; target: framebuffer for the result, null - the canvas
  function draw(opts) {
    const time = opts.time
    const dt = clamp(opts.dt, .001, .1)
    const framebuffer = opts.target ?? null
    track(opts.faces, dt)
    for (let i = 0; i < FACES; i++) if (slots[i].has) slots[i].place(JAW * jaw(time))

    // fixed steps; when the frame is too long, the time that does not fit is skipped
    let steps = Math.max(0, Math.floor((time - simTime) / STEP + 1e-4))
    if (steps > MAX_STEPS) {
      simTime += (steps - MAX_STEPS) * STEP
      steps = MAX_STEPS
    }
    for (let i = 0; i < steps; i++) {
      simTime += STEP
      step(simTime, STEP, clamp((simTime - time + dt) / dt, 0, 1))
    }
    rest = clamp(time - simTime, 0, STEP)

    build(time)
    buildMask(time)
    buildBoxes()
    buildDabs(time)

    resetState()
    drawLight(opts.camera, dt)
    const film = drawFilm(time, dt)
    drawMask(time)
    drawField(time, film)
    drawSurface(time)
    drawPicture(time, opts.camera, framebuffer)
  }

  return {draw}
}
