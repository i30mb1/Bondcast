// "Crying a river" face effect, second version: only the face and the tears. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// CPU: face frame, timeline of sobs, two hoses of tears as strands of ballistic points, drops, drops on the glass of the camera, one bubble.
// GPU: small blurred camera -> key light -> room for reflections -> head map (normals, quarter size) -> folds of the skin (half size) -> water as merged blobs (half size)
//      -> ONE full-size picture (the water bends the look-up, the face is computed at the bent place, then the water is lit) -> drops, glass, bubble as small quads.
// Up to four faces, each with its own water; the same passes for all, only the folds and the picture go face by face.
// Units. Canvas: pixels, y down. q - face units: 1 = S (landmark 10 to 152), origin between the lips, x along the face, y down.
// World: X, Y - canvas pixels in the plane of the head measured from the point (xc, yc) the camera looks at, Y down; z - in S, grows AWAY from the viewer, 0 = the ears.
// A world point is seen at (xc, yc) + (X, Y) * DIST / (DIST + z).

const POINTS = 468, END = 5.45
const DIST = 3.4                                  // camera distance in S
const GRAV = 27, STEP = 1 / 120
const STRANDS = 9, NODES = 72, F_NODE = 9         // per eye; x y z vx vy vz r time state
const MAX_SEG = 5200, MAX_DROPS = 420, MAX_QUADS = 2000, F_DROP = 11, MAX_GLASS = 6, F_GLASS = 7
const SOBS = [[.90, 1.62, 1], [1.86, 2.44, .92], [2.70, 3.42, 1.12]]   // from, to, strength: "waah - (gasp) - waah - (gasp) - WAAAH"
const T = {burst: .90, stop: 3.42, sniff: 3.74, blow: 4.10, hic: 4.60, pop: 4.70, lastTear: 4.84}

const INNER = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const EYES = [[7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163], [249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390]]
const EYE = [[33, 133, [160, 159, 158], [144, 145, 153]], [362, 263, [385, 386, 387], [380, 374, 373]]] // left end, right end, upper lid, lower lid
const BROW = [[[55, 107], [105, 63]], [[285, 336], [334, 293]]]  // inner end, outer half
const NOSTRIL = [[97, 98, 2], [326, 327, 2]]
// paths of the tears over the cheeks, by landmarks; the first two of each eye end under the chin and drip
const PATHS = [[[230, 119, 101, 205, 207, 214, 210, 169, 150, 149], [229, 118, 50, 187, 192, 138, 136, 150], [231, 120, 100, 203, 206, 216, 212, 202, 204, 194, 201]],
  [[450, 348, 330, 425, 427, 434, 430, 394, 379, 378], [449, 347, 280, 411, 416, 367, 365, 379], [451, 349, 329, 423, 426, 436, 432, 422, 424, 418, 421]]]

const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const tail = (a, w, d) => a < 0 ? 0 : Math.exp(-a * d) * Math.cos(a * w)
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }
const wobble = (x, k) => { const i = Math.floor(x), f = x - i, u = f * f * (3 - 2 * f); return mix(hash(i, k), hash(i + 1, k), u) } // smooth noise 0..1

// ---------------------------------------------------------------- timeline
const each = f => { let m = 0; for (const s of SOBS) m = Math.max(m, f(s)); return m }
const sobbing = t => each(([a, b]) => smooth(a - .05, a + .05, t) * (1 - smooth(b - .10, b + .10, t)))                 // the voice is on: mouth torn open, eyes shut
const heave = t => { let h = 0; for (const [a, , k] of SOBS) if (t > a) h += k * tail(t - a, 21, 6); return h }           // the blow with which a sob starts
const storm = t => smooth(T.burst - .05, T.burst + .06, t) * (1 - smooth(T.stop - .06, T.stop + .20, t))                  // from the first sob to the last, gasps too
const quake = t => sobbing(t) * Math.sin(6.2832 * 6.3 * t)                                                                // a-ha-ha-ha inside one sob
const puppy = t => clamp(smooth(.04, .50, t) * (1 - smooth(.74, .84, t)) + .95 * smooth(T.stop + .10, T.stop + .28, t) * (1 - smooth(5.10, 5.34, t)), 0, 1)
const breath = t => Math.max(bump(t, .66, .82, T.burst - .03, T.burst + .02), .75 * bump(t, 1.68, 1.80, 1.82, 1.88), .85 * bump(t, 2.50, 2.63, 2.66, 2.72)) // drawn in before every sob
const power = t => { let p = 0; for (const [a, b, k] of SOBS) p = Math.max(p, k * smooth(a - .015, a + .004, t) * (1 - smooth(b - .16, b + .06, t)) * (1 + .40 * Math.exp(-Math.max(t - a, 0) * 7))); return p }
const sniff = t => bump(t, T.sniff, T.sniff + .09, T.sniff + .20, T.sniff + .32)
const hiccup = t => t < T.hic ? 0 : tail(t - T.hic, 26, 9)
const bubbleSize = t => t < T.blow || t >= T.pop ? 0 : .055 * smooth(T.blow, T.blow + .16, t) - .026 * bump(t, T.blow + .17, T.blow + .25, T.blow + .25, T.blow + .36) + .030 * smooth(T.blow + .26, T.blow + .44, t) + .062 * smooth(T.hic, T.hic + .07, t) // blown, drawn back, blown; the hiccup is too much for it

// ---------------------------------------------------------------- shaders
const HEAD = `#version 300 es
precision highp float; precision highp sampler2D; precision highp int;
`
const COLOR = `float sq(float x){ return x*x; } vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `
// colour and side of the key light from the brighter cheek, the average of the picture, the skin; blended into the old value, so it moves slowly
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks[4], share, lamp; out vec4 o; // a row for every face, texels: key, mean, side, skin
void main(){ int f=int(gl_FragCoord.y), i=int(gl_FragCoord.x); vec4 q=cheeks[f];
  vec3 a=textureLod(env,q.xy,2.5).rgb, b=textureLod(env,q.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6); // the cheek without the colour of the skin
  vec3 r=i==0?c*clamp(m*m*lamp.x+dot(mean,w)*.35+lamp.y,lamp.z,lamp.w):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):max(a*a,b*b);
  o=vec4(r, f==0?share.x:f==1?share.y:f==2?share.z:share.w); } `
const LAMP = `uniform sampler2D lightT; flat out vec4 key, sun; flat out vec3 amb, skin;
void lamp(int s){ float side=texelFetch(lightT,ivec2(2,s),0).r*2.-1.; key=vec4(texelFetch(lightT,ivec2(0,s),0).rgb,side); amb=texelFetch(lightT,ivec2(1,s),0).rgb; skin=texelFetch(lightT,ivec2(3,s),0).rgb; sun=vec4(normalize(vec3(side*.42,-.62,.78)),0.); } // sun: towards the lamp, y down, z to the viewer
`
const LIT = `flat in vec4 key, sun; flat in vec3 amb, skin;
` + COLOR
// the room that water and vinyl reflect, indexed by the half vector (a ball seen from the front); made from the camera frame, with real lamp-like contrast
const VS_ROOM = `uniform sampler2D lightT; uniform int slot; out vec2 uv; flat out vec4 key; flat out vec3 mean;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); key=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb, texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); mean=texelFetch(lightT,ivec2(1,slot),0).rgb; } `
const FS_ROOM = COLOR + `in vec2 uv; flat in vec4 key; flat in vec3 mean; uniform sampler2D env; uniform vec2 at; out vec4 o;
vec3 frame(vec2 u,float l){ vec3 c=textureLod(env,clamp(u,.01,.99),l).rgb; return c*c; }
float box(vec2 p,vec2 c,vec2 h,float s){ vec2 q=abs(p-c)-h; float d=length(max(q,0.))+min(max(q.x,q.y),0.); return 1.-smoothstep(-s,s,d); }
void main(){
  vec2 p=uv*2.-1.; float r=min(dot(p,p),.999); vec3 n=vec3(p,sqrt(1.-r)), R=vec3(2.*n.z*p, 2.*n.z*n.z-1.);
  float el=asin(clamp(-R.y,-1.,1.)), az=atan(R.x,R.z+1e-4); vec3 W=vec3(.3,.59,.11);
  vec2 fu=vec2(.5)+vec2(R.x,-R.y)*vec2(.52,.5); // the street behind the camera looks like the one in front of it
  float face=1.-smoothstep(.12,.36,length(vec2(fu.x-at.x, max(fu.y-at.y,0.))));
  vec3 c=mix(frame(fu,.6),mix(frame(vec2(.06,fu.y),3.),frame(vec2(.94,fu.y),3.),smoothstep(.25,.75,fu.x)),face*.85); float ml=dot(mean,W), l=dot(c,W);
  vec3 K=key.rgb; float unit=dot(K,W);
  c*=pow((l+.004)/(ml+.004),.8); c=mix(c,mean*l/(ml+.01),.2); c*=unit*.44/(ml*.9+unit*.25); // the same scene with the range of a real one
  float sky=smoothstep(-.02,.10,el), ground=1.-sky; vec3 skyC=mix(K,mean/max(ml,.01)*unit,.35);
  c=c*mix(.34,1.,sky)+skyC*sky*(.16+.60*exp(-sq((el-.24)/.15))+.42*smoothstep(.45,1.4,el));
  c+=K*vec3(1.,.74,.48)*ground*(.012+.11*smoothstep(-.45,-1.0,el)*smoothstep(-1.62,-1.15,el)+.10*smoothstep(.10,.0,abs(el+.36)));
  float me=exp(-az*az/.10-sq((el+.18)/.50)); c*=1.-.80*me;       // the phone and the person holding it
  float roofs=.13+.07*sin(az*2.3+.8)+.05*sin(az*5.9+2.)+.035*smoothstep(-.2,.2,sin(az*13.)); c*=1.-.82*(1.-smoothstep(roofs-.02,roofs+.02,el))*smoothstep(-.10,-.02,el); // dark skyline
  float side=key.w, kaz=side*.95+(side>=0.?.12:-.12);
  float lamp=box(vec2(az,el),vec2(kaz,.78),vec2(.46,.27),.04), big=exp(-sq((az-kaz)/.95)-sq((el-.85)/.60));
  float strip=box(vec2(az,el),vec2(-sign(kaz)*1.50,-.05),vec2(.20,.95),.09), rim=box(vec2(az,el),vec2(sign(kaz)*2.05,-.05),vec2(.24,1.05),.10);
  c+=K*(lamp*4.4+big*.55+strip*2.2+rim*1.7);
  o=vec4(min(c,vec3(8.)),1); } `

// head: face mesh with filled eyes, two outer rings for the hair, a guess of the body; normal, height towards the viewer, cover: 2 face, 2..1 hair, 1..0 margin
const VS_GEO = `layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float depth; out vec4 v; out float z;
void main(){ v=b; z=-a.z*depth; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., clamp(a.z*depth*.4,-.98,.98), 1);} `
const FS_GEO = `in vec4 v; in float z; out vec4 o; void main(){ vec3 n=normalize(v.xyz+vec3(0,0,1e-4)); o=vec4(n.xy, z, v.w); } `

// ---------------------------------------------------------------- the face: the picture with the emotion turned up. Shared by the folds and the picture
// water: the lamp of the nearest face, one for all water, otherwise it would change on the border between two faces
const VS_FACE = LAMP + `uniform int slot, near; out vec2 uv; flat out vec4 key1, sun1; flat out vec3 amb1;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); lamp(near); key1=key; sun1=sun; amb1=amb; lamp(slot); } `
// other faces: middle of the head, height, 1 when it is there; own - distance to the own one in its heights
const OTHERS = `uniform vec4 other[3];
float ownAt(vec2 p, float own){ float a=1.; for(int j=0;j<3;j++) if(other[j].w>0.) a*=mix(1.,smoothstep(.0,.10,length(p-other[j].xy)/max(other[j].z,1.)-own),other[j].w); return a; }
`
const FACE = LIT + OTHERS + `in vec2 uv; out vec4 o; uniform sampler2D noiseT; uniform vec2 size; uniform float time;
uniform vec4 fO, fA, fL;      // ox oy S chin | ex ey wl wr | the lips of the picture: up low cornerLeft cornerRight
uniform vec4 mT, mU;          // the mouth to show: width up low power | corners down, fat lip, tremble, cave
uniform vec4 hd; uniform vec2 ro; // head: shift, stretch | roll about the neck, slow wave of the wailing lips
uniform vec4 bR, bL, bA;      // brows: inner xy, outer xy | inner up, outer down, furrow, squeeze of the eyes
uniform vec4 nS;              // nose xy, squash, cheeks
uniform vec4 eC[2], eS[2], eD[2], eB[2]; // eyes: middle, axis | in the picture: half-width up down margin | shown: the same, power of the curve | growth, seam, wet pool, glints
uniform vec4 gz;              // where the pupils go: right eye xy, left eye xy
uniform vec4 cry;             // redness, crumpled chin, wet skin, show
uniform float fade;           // the face is in the frame
vec4 lens(vec2 q){ // up and low lip of the output at this column, share of the half width, height of the corner
  float x=q.x, w=(x>0.?fA.w:fA.z)*mT.x, t=min(abs(x)/w,1.), i2=1.-t*t, c=(x>0.?fL.w:fL.z)+mU.x, m=pow(max(i2,0.),mT.w), tr=mU.z*(sin(x*41.+time*61.)+.7*sin(x*23.-time*47.))*i2, wv=ro.y*i2;
  return vec4(c+(mT.y-c)*pow(max(i2,0.),mix(1.,mT.w,.6))+tr*.4+wv*sin(x*15.+time*31.)*.55, c+(mT.z-c)*m+tr+wv*sin(x*17.-time*36.), t, m); }
vec2 headBack(vec2 q){ vec2 e=q-vec2(0,-.25); float g=1.-smoothstep(.42,1.12,length(e*vec2(.95,.82))); return q-(hd.xy+e*hd.zw+ro.x*vec2(.65-q.y,q.x))*g; }
vec2 lids(int i, vec2 q, out vec4 r){ // the lids slide and stretch like skin; r: inside the opening, distance to its edge, place inside
  r=vec4(0.,-1.,0.,0.); vec2 a=eC[i].zw, b=vec2(-a.y,a.x), d=q-eC[i].xy; float u=dot(d,a), v=dot(d,b); if(u*u+v*v>.12) return q;
  vec4 s=eS[i], k=eD[i]; float x=u/k.x, f0=max(1.-x*x,0.), fd=pow(max(f0,1e-5),k.w), up=-k.y*fd, lo=k.z*fd;
  float us=u*mix(1.,s.x/k.x,exp(-(u*u+v*v)*36.)), xs=us/s.x, fs=max(1.-xs*xs,0.), mg=s.w*pow(fs,.35), su=-(s.y*fs+mg), sl=s.z*fs+mg, vs=v;
  float g=k.w*pow(max(f0,.03),k.w-1.)*2.*abs(x)/k.x, e=min((v-up)/sqrt(1.+g*g*k.y*k.y),(lo-v)/sqrt(1.+g*g*k.z*k.z)); if(f0<=0.) e=-length(vec2((abs(x)-1.)*k.x,v))-.001;
  float xw=x*.70, fw=max(1.-xw*xw,0.); fw=fw*fw*fw*1.25;
  if(v<up){ float B=-(max(s.y,k.y)+.125), t=clamp((v-up)/(B-up),0.,1.); vs=v+mix(su-up,(k.y-s.y)*min(fw,1.),smoothstep(.0,.30*(.12+.88*f0),t))*(1.-t)*(1.-t)*(1.+2.*t); }
  else if(v>lo){ float B=max(s.z,k.z)+.11, t=clamp((v-lo)/(B-lo),0.,1.); vs=v+mix(sl-lo,(s.z-k.z)*min(fw,1.),smoothstep(.0,.30*(.12+.88*f0),t))*(1.-t)*(1.-t)*(1.+2.*t); }
  else { float y=(v-up)/max(lo-up,1e-4), k1=f0*4.*y*(1.-y); vec2 z=i==0?gz.xy:gz.zw; vs=mix(su,sl,y)-z.y*k1; us-=z.x*k1; } // the pupil slides between the lids
  float ins=smoothstep(-.9,.9,e*fO.z)*smoothstep(.004,.014,lo-up); r=vec4(ins,e,x,(v-.5*(up+lo))/max(.5*(lo-up),.002)); return eC[i].xy+a*us+b*vs; }
// brows, eyes, nose and cheeks reach no further than .62 from the bridge of the nose
bool central(vec2 q){ vec2 e=q-vec2(0,-.20); return dot(e,e)<.3844; }
vec2 warp(vec2 q, out vec4 r0, out vec4 r1){
  r0=r1=vec4(0.,-1.,0.,0.); if(central(q)){
  // brows: the inner ends go up, the outer halves hang
  for(int n=0;n<2;n++){ vec4 b=n==0?bR:bL; vec2 d=q-b.xy-vec2(0,-.55*bA.x); float g=exp(-d.x*d.x/.0068-d.y*d.y/(d.y<0.?.016:.0034)); q.y+=bA.x*g; q.x+=(n==0?-1.:1.)*bA.z*.020*g;
    d=q-b.zw; g=exp(-d.x*d.x/.0060-d.y*d.y/(d.y<0.?.014:.0040)); q.y-=bA.y*g; }
  // eyes grow
  for(int n=0;n<2;n++){ vec2 d=q-eC[n].xy; float w=dot(d,d), g=exp(-w*w/.00052); q-=d*eB[n].x*g; }
  q=lids(0,q,r0); q=lids(1,q,r1);
  // sniffing nose
  { vec2 e=q-nS.xy-vec2(0,-.045*nS.z); float g=exp(-dot(e*vec2(1.,.85),e*vec2(1.,.85))/.0070); q.x-=e.x*.34*nS.z*g; q.y+=(e.y*.45+.042)*nS.z*g; }
  // cheeks: soft balls under the squeezed eyes
  for(int n=0;n<2;n++){ float w=n==0?-fA.z:fA.w; vec2 e=q-vec2(w*2.05,-.10); float g=exp(-dot(e,e)/.0135); q-=e*.30*nS.w*g; q.y+=.018*nS.w*g; } }
  // mouth and jaw
  float s=q.x>0.?1.:-1., w=s>0.?fA.w:fA.z, wo=w*mT.x, a=abs(q.x), cs=s>0.?fL.w:fL.z; vec4 l=lens(q); float t2=l.z*l.z;
  float out1=max(max(l.x-q.y,q.y-l.y),0.), gy=1.-(q.y<l.x?smoothstep(.03,.22,out1):smoothstep(.03,.21,out1)), xs=a<wo?mix(a,a/mT.x,gy):a+(w-wo)*(1.-smoothstep(wo,wo+.24,a))*gy;
  float su=mix(fL.x,cs,t2), sl=mix(fL.y,cs,t2), hx=1.-smoothstep(wo,wo*2.2,a), y=q.y;
  if(q.y<l.x){ float d=l.x-q.y; y=q.y+(su-l.x)*(1.-smoothstep(.012,.150,d))*hx; }
  else if(q.y>l.y){ float d=q.y-l.y, fat=d*mU.y*exp(-d*d/.0030)*hx*(1.-t2), i2=max(1.-a*a/(wo*wo*1.7),0.), c0=cs+mU.x, ls=c0+(mT.z-c0)*i2*(2.-i2); float ss=cs+(fL.y-cs)*i2*(2.-i2), aw=smoothstep(.005,.10,d); ls=mix(l.y,ls,aw); d=max(q.y-ls,0.); // away from the lip its steep corners are forgotten
    float jaw=(fL.y-mT.z)*(1.-smoothstep(.25,.58,a)), lip=(mix(sl,ss,aw)-ls)*hx, sh=mix(lip,jaw,smoothstep(0.,.24,d)); y=q.y-fat+sh*(1.-smoothstep(fO.w*.80,fO.w+.30,d)); }
  else y=mix(su,sl,(q.y-l.x)/max(l.y-l.x,1e-4));
  return vec2(s*xs,y); }
vec2 local(vec2 P){ vec2 d=(P-fO.xy)/fO.z; return vec2(dot(d,fA.xy),dot(d,vec2(-fA.y,fA.x))); }
vec2 place(vec2 P, out float edge){ // canvas -> face units with the head thrown about; edge: 0 where the picture stays as it is
  vec2 q=local(P); float r=length(q-vec2(0,-.22)); edge=1.-smoothstep(.80,1.12,r); if(edge>0.) edge*=ownAt(P,r/max(fade,.001)); return edge<.004?q:mix(q,headBack(q),edge); }
`
// folds of the skin, half size: normal for the wet shine, light on the folds, cover of the head
const FS_FOLDS = FACE + `uniform sampler2D geo;
float relief(vec2 q){ // height of the folds in face units; nothing of it further than .72 from the nose
  float h=0., squeeze=bA.w; vec4 l=lens(q);
  // chin: the skin over the trembling muscle looks like a peach stone
  { vec2 e=q-vec2(0.,mix(mT.z,fO.w,.56)); float g=exp(-e.x*e.x/.0070-e.y*e.y/.0034); vec4 n=textureLod(noiseT,q*vec2(1.7,1.5)+vec2(0.,mU.z*.5*sin(time*50.)),2.6); h+=cry.y*g*.62*(.022-.019*exp(-sq((n.r-.5)*4.6))-.007*exp(-sq((n.g-.5)*4.6))); }
  // lower lip rolled out
  { float d=q.y-l.y; h+=mU.y*.034*exp(-sq((d-.024)/.022))*l.w; h-=mU.y*.020*exp(-sq((d-.066)/.020))*l.w; }
  for(int n=0;n<2;n++){ float w=n==0?fA.z:fA.w, s=n==0?-1.:1.; vec2 p=vec2(q.x*s/w*.115,q.y), e;
    float v=clamp((p.y+.175)/.27,0.,1.), d=(p.x-max(mT.x-1.,0.)*.10*v-(.072+.105*pow(v,.62)))*.8; h+=min(nS.w*.8+cry.y*.25,1.1)*sin(v*3.1416)*(-.013*exp(-d*d/.00024)+.012*exp(-sq((d-.028)/.024))); // fold from the nose to the corner of the mouth
    e=vec2(p.x-.115*2.05,p.y+.11); h+=nS.w*.040*exp(-dot(e,e)/.0070);
    // eyes pressed shut: a roll above and below, fans of short folds at the outer corners
    vec2 c=eC[n].xy, z=vec2(dot(q-c,eC[n].zw),dot(q-c,vec2(-eC[n].w,eC[n].z))); float wx=eD[n].x, o=z.x*s/wx; h+=squeeze*(.016*exp(-sq((z.y-.040)/.020))+.012*exp(-sq((z.y+.046)/.024)))*exp(-o*o*(o<0.?2.6:.8)); // not over the bridge of the nose
    float f=z.y/max(o*wx+.01,.02), far=smoothstep(.85,1.15,o)*(1.-smoothstep(1.15,1.6,o)); h-=squeeze*.0045*far*(exp(-sq((f-.02)/.05))+exp(-sq((f-.34)/.06))+exp(-sq((f+.30)/.06)));
    vec4 b=n==0?bR:bL; e=q-b.xy-vec2(0,-bA.x-.045); h+=bA.x*.072*sin((e.y+e.x*e.x*2.)*175.)*exp(-e.x*e.x/.0060-sq((e.y+.03)/.045)); } // the forehead folds over the inner brows
  { float m=(bR.x+bL.x)*.5; vec2 e=q-vec2(m,(bR.y+bL.y)*.5+.015-bA.x*.5); h-=bA.z*.010*(exp(-sq((abs(e.x)-.018)/.0070)))*exp(-e.y*e.y/.0012); }
  { vec2 e=q-nS.xy-vec2(0,-.06*nS.z); h+=max(nS.z,0.)*(.0030*sin(e.y*150.+e.x*e.x*900.)*exp(-(e.x*e.x/.0010+sq(e.y+.085)/.0010))+.026*exp(-dot(e,e)/.0040)); }
  return h; }
void main(){
  float edge; vec2 q=place(vec2(uv.x,1.-uv.y)*size,edge); if(edge<.004) discard;
  vec4 g4=textureLod(geo,uv,0.); float cover=smoothstep(1.45,1.95,g4.a), e=1.8/fO.z, h=0.; vec2 g=vec2(0), z=q-vec2(0,-.10); if(dot(z,z)<.5184){ h=relief(q); g=vec2(relief(q+vec2(e,0))-h,relief(q+vec2(0,e))-h)/e; g/=1.+length(g)*.5; }
  vec2 Lf=vec2(dot(sun.xy,fA.xy),dot(sun.xy,vec2(-fA.y,fA.x))); vec3 n=normalize(vec3(-g,1.)); float d=(dot(n.xy,Lf)+n.z*sun.z)/sun.z, sh=mix(1.,clamp(d,.12,1.85),.85)*exp(min(h,0.)*22.);
  vec3 N=normalize(vec3(g4.xy*.85-g*.6,.35+sqrt(max(0.,1.-dot(g4.xy,g4.xy))))); o=vec4(N.xy,mix(1.,sh,edge),cover*edge); } `

const FS_PICTURE = FACE + `uniform sampler2D cam, folds, wet, room; uniform vec3 gate; uniform float nearS; flat in vec4 key1, sun1; flat in vec3 amb1; // gate: water on, wet skin shines, drawn over the picture of another face
vec3 mirror(vec3 R,float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
vec3 shot(vec2 P){ float m=clamp(distance(P,vec2(uv.x,1.-uv.y)*size)-.5,0.,4.); vec2 low=step(P,vec2(m)), high=step(size-m,P); P=mix(mix(P,2.*m-P,low),2.*(size-m)-P,high); return lin(textureLod(cam,vec2(P.x/size.x,1.-P.y/size.y),0.).rgb); }
vec3 inside(vec2 q, vec4 l, vec3 K){ // the wailing mouth: throat, uvula, tongue, teeth
  float H=max(mT.z-mT.y,.001), v=(q.y-mT.y)/H, x=q.x/((q.x>0.?fA.w:fA.z)*mT.x), op=smoothstep(.04,.13,H), dU=q.y-l.x, dL=l.y-q.y; vec3 hv=normalize(sun.xyz+vec3(0,0,1.));
  vec3 A=amb*.8+K*.20; float r=length(vec2(x*1.02,(v-.42)*1.65)); vec3 c=(A*vec3(.34,.050,.045)+K*vec3(.13,.014,.012))*smoothstep(.18,1.0,r)*(.25+.9*smoothstep(.15,.9,v))*(.55+.9*textureLod(noiseT,vec2(x*.35,q.y*3.),1.).g); // walls glow red, the throat is black
  float sw=.045*sin(time*39.6)*mU.w, hang=.37+.03*sin(time*38.), y0=max(v-hang+.07,0.), ux=(x-sw*smoothstep(.10,.4,v))/mix(.085,.115,smoothstep(.2,.36,v)); // uvula
  { float k=max(1.-ux*ux-y0*y0/.0056,0.)*step(.05,v), z=sqrt(k); vec3 n=normalize(vec3(ux,y0*8.,z+.2)); vec3 u=vec3(.50,.10,.09)*(A*.55+K*max(dot(n,sun.xyz)*.7+.3,0.)*.40)*smoothstep(.02,.34,v+.02); u+=K*.30*pow(max(dot(n,hv),0.),44.); c=mix(c,u,smoothstep(0.,.25,k)*op); }
  // tongue: two soft hills with a groove, shakes with the voice, dark towards the throat
  { float wob=.03*sin(time*43.+x*5.)*op, tw=1.-pow(abs(x)/.76,2.6), top=mix(1.,.61-.05*cos(x*4.)+wob,sqrt(max(tw,0.))), d=(v-top)*H; if(tw>0.){ float g=smoothstep(-.001,.004,d), y=clamp(d/.060,0.,1.); vec4 tx=textureLod(noiseT,q*vec2(9.,7.),1.); vec3 n=normalize(vec3(x*.8-x/(abs(x)+.07)*.6*exp(-abs(x)*9.)+(tx.g-.5)*.7,-(1.-y)*1.2+.25*y+(tx.b-.5)*.6,.75));
      vec3 t=vec3(.47,.125,.115)*(A*.80+K*max(dot(n,sun.xyz)*.75+.25,0.)*.95)*(.72+.55*tx.r)*mix(.16,1.,smoothstep(-.02,.085,d+.012)); t+=K*(.34*pow(max(dot(n,hv),0.),30.)*(.30+.7*tx.r))*smoothstep(0.,.04,d); c=mix(c,t,g*op); } }
  // lower teeth stand behind the lip
  { float a=abs(x), z=a*5.6, f=fract(z)-.5, ed=.019*(1.-.7*x*x)*op, lo=dL-ed+.0035*f*f*4.; float k=(1.-smoothstep(-.0022,.0014,lo))*smoothstep(.74,.60,a); vec3 t=vec3(.70,.60,.48)*(A*.65+K*.34)*(1.-.60*exp(-(abs(f)-.5)*(abs(f)-.5)/.004))*mix(.55,1.,smoothstep(0.,.010,dL))*(1.-.5*x*x); c=mix(c*(1.-.45*smoothstep(.030,.012,dL)*smoothstep(.8,.5,a)*op),t,k); }
  // upper teeth: wide in the middle, narrow to the corners
  { float a=abs(x), z=a*3.85*(1.+.28*a), id=floor(z), f=fract(z)-.5, ed=.034*(1.-.42*x*x)*(id==1.?.90:id==2.?1.03:1.), lo=dU-ed+.0075*pow(abs(f)*2.,3.5); float k=(1.-smoothstep(-.0022,.0014,lo))*smoothstep(.985,.86,a); vec3 n=normalize(vec3(f*1.3*sign(x)+x*.8,(dU/ed-.45)*.6,1.)); float gap=abs(f)-.5;
    vec3 t=mix(vec3(.80,.72,.60),vec3(.86,.83,.78),smoothstep(.2,.9,dU/ed))*(A*.70+K*max(dot(n,sun.xyz)*.75+.25,0.)*.72)*(1.-.55*exp(-gap*gap/.0022))*mix(.42,1.,smoothstep(0.,ed*.75,dU))*(1.-.55*x*x); t+=K*.42*pow(max(dot(n,hv),0.),50.); c=mix(c,t,k*op); }
  return c*mix(.36,1.,smoothstep(0.,.018,dU))*mix(.50,1.,smoothstep(0.,.010,dL)); }
vec3 person(vec2 P){ // the picture at a canvas place, with the face acting
  float edge; vec2 q=place(P,edge); if(edge<.004) return shot(P);
  float S=fO.z; vec2 ex=fA.xy, ey=vec2(-ex.y,ex.x); vec4 r0, r1; vec2 s=mix(q,warp(q,r0,r1),edge); vec3 c=shot(fO.xy+(ex*s.x+ey*s.y)*S), K=key.rgb;
  vec4 sk=textureLod(folds,vec2(P.x/size.x,1.-P.y/size.y),0.), l=lens(q); float in1=min(q.y-l.x,l.y-q.y), hole=smoothstep(-1.,1.,in1*S)*smoothstep(.0,.006,l.y-l.x)*mU.w*edge, ins=max(r0.x,r1.x), bare=(1.-ins)*(1.-hole);
  c*=mix(vec3(1),pow(vec3(max(sk.z,.02)),vec3(.80,1.06,1.12)),bare); // folds lit by the key light of the scene
  // a face that has cried: red nose, lids and cheeks
  if(central(q)){ float red=0.; vec2 z=q-nS.xy; red+=exp(-dot(z,z)/.0050); for(int n=0;n<2;n++){ z=q-eC[n].xy-vec2(0,.015); red+=.75*exp(-dot(z,z)/.0120); z=q-vec2(n==0?-fA.z:fA.w,0.)*2.1-vec2(0,-.10); red+=.60*exp(-dot(z,z)/.0110); }
    red=min(red,1.)*cry.x*edge*bare; float L=lum(c); c=mix(c,vec3(L)*vec3(1.75,.70,.68)+c*vec3(.18,0.,0.),red*.50); }
  // wet eyes: the room on a trembling film, a pool on the lower lid
  for(int i=0;i<2;i++){ vec4 r=i==0?r0:r1; if(r.x<=0.) continue; vec4 B=eB[i]; float wy=r.w, tr=sin(time*52.+float(i)*2.)*.5+sin(time*71.+1.)*.5;
    float sA=smoothstep(0.,.012,r.y); c*=mix(1.,(.55+.45*sA)*1.12,B.w*r.x); // shade of the lids
    vec2 p=vec2(r.z*eD[i].x,wy*(eD[i].y+eD[i].z)*.5)/.078; vec4 nz=textureLod(noiseT,p*.11+vec2(time*.07,-time*.05),1.); vec3 N=normalize(vec3(p*.80+(nz.rg-.5)*.22+vec2(tr,-tr)*.030,1.)); N=vec3(N.xy,sqrt(max(1.-dot(N.xy,N.xy),0.))); vec3 R=reflect(vec3(0,0,-1),N), m=mirror(R,3.4);
    c+=m*.055*B.w*r.x*smoothstep(.002,.012,r.y); float hx=sign(sun.x+.01);
    vec2 z=(p-vec2(hx*.19,-.13)-vec2(tr,-tr)*.022-(nz.rg-.5)*.05-(i==0?gz.xy:gz.zw)*3.4)/vec2(.150,.165)/(1.+.08*tr); z.x+=z.y*.18*hx; float bent=pow(abs(z.x*z.x*z.x)+abs(z.y*z.y*z.y),.333); c+=(K*1.35+.08)*(1.-smoothstep(.45,1.2,bent))*(.80+.20*z.y*-1.)*B.w*r.x*smoothstep(.0,.008,r.y); // the sky, bent over the eye
    z=(p-vec2(-sign(sun.x+.01)*.26,.34-tr*.03))/vec2(.17,.085); c+=(K*.9+.05)*exp(-dot(z,z)*1.4)*.55*B.w*r.x;                      // light that went through the lens comes out low on the other side
    float top=1.-B.z*.56+.10*(nz.b-.5)*B.z+.04*sin(r.z*7.+time*19.)*B.z, pool=smoothstep(top-.06,top+.06,wy)*step(.01,B.z), bead=exp(-(wy-top)*(wy-top)/.0040)*smoothstep(.95,.35,abs(r.z))*smoothstep(.30,.75,nz.g+.25*sign(sun.x)*r.z); c=mix(c,c*1.30+K*(.045+.75*bead)+amb*.03,pool*r.x*min(B.z*4.,1.)); }
  if(central(q)) for(int i=0;i<2;i++){ vec4 r=i==0?r0:r1; vec2 z=q-eC[i].xy; float v=dot(z,vec2(-eC[i].w,eC[i].z)); c*=1.-eB[i].y*edge*.80*exp(-sq((v-eD[i].z*max(1.-r.z*r.z,0.))/.0075))*smoothstep(1.05,.85,abs(r.z))*step(-.4,r.y); } // the seam of the closed lids
  if(hole>0.) c=mix(c,inside(q,l,K),hole);
#ifndef LIGHT
  if(gate.y>.01){ vec4 nz=textureLod(noiseT,q*vec2(3.1,1.3)+vec2(0.,-time*.06),1.); vec3 N=vec3(sk.xy,sqrt(max(1.-dot(sk.xy,sk.xy),0.))); N=normalize(N+vec3(nz.rg-.5,0.)*.35); vec3 m=mirror(reflect(vec3(0,0,-1),N),2.6); // wet skin shines
    float w=gate.y*sk.a*bare, f=1.-max(N.z,0.); f*=f; c=c*(1.-.14*w)+m*(.030+.4*f*f)*w*(.45+.35*smoothstep(.2,.8,nz.b))*clamp(lum(c)*9.,.06,1.); }
#endif
  return fade<1.?mix(shot(P),c,fade):c; }
// height of the water in pixels: hoses are round, streams on the skin are low soft ridges
float waterHeight(vec4 w){ float s=min(w.r,1.), m=1.7*sqrt(max(1.-sqrt(s),0.)), kr=w.g*100., R=kr/max(w.r,.02), fo=min(w.b/max(w.r,.02),1.); return mix(R*((m<1.?sqrt(1.-m*m):0.)+.55*log(max(w.r,1.))),kr*.62/(1.+kr/nearS*10.),fo); }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, P1=P; vec4 w0=vec4(0); float cov=0., film=0., hgt=0., S=nearS, shade=0.; vec3 N=vec3(0,0,1), K=key1.rgb;
  if(gate.z>.5&&ownAt(P,length(local(P)-vec2(0,-.22))/max(fade,.001))<=0.) discard;
  if(gate.x>.5){ w0=textureLod(wet,uv,0.);
    if(w0.r>.02){ film=min(w0.b/max(w0.r,.02),1.); hgt=waterHeight(w0); vec2 e=1.6/vec2(textureSize(wet,0)); vec2 g=vec2(waterHeight(textureLod(wet,uv+vec2(e.x,0),0.))-waterHeight(textureLod(wet,uv-vec2(e.x,0),0.)),waterHeight(textureLod(wet,uv-vec2(0,e.y),0.))-waterHeight(textureLod(wet,uv+vec2(0,e.y),0.)))/(2.*e*size);
      cov=mix(smoothstep(.17,.34,w0.r),smoothstep(.02,.30,w0.r),film); g*=1.3*mix(1.,smoothstep(.03,.60,w0.r),film); 
#ifndef LIGHT
      if(film>.05){ vec4 nz=textureLod(noiseT,local(P)*vec2(4.6,1.25)-vec2(0.,time*1.25),.5); g+=(nz.rg-.5)*vec2(1.7,.80)*film*cov*smoothstep(.05,.5,w0.r); } // ripples run down with the water
#endif
      N=normalize(vec3(-g,1.)); P1=P-N.xy*mix(hgt*1.9+S*.040,hgt*1.3+S*.010,film)*cov; }
    vec4 ws=textureLod(wet,uv+vec2(sun1.x*.016,-sun1.y*.020)*S/size,0.); shade=smoothstep(.10,.75,ws.r)*(1.-cov)*textureLod(folds,uv,0.).a; }
  if(cov<.004&&cry.w>=1.){ float ed; place(P,ed); if(ed<.004){ o=vec4(textureLod(cam,uv,0.).rgb,1.); return; } }
  vec3 c=person(P1); c*=1.-.42*shade; // water throws a small shadow on the skin
  if(cov>0.){ // clear water: the world bent behind it, light gathered on the side away from the lamp, lamps and sky on the ripples
    float f=dot(N.xy,sun1.xy)/max(length(sun1.xy),.01), nz=N.z, F=.03+.80*pow(max(1.-nz,0.),3.2); vec3 R=reflect(vec3(0,0,-1),N), m=mirror(R,mix(1.6,2.2,film)); float Lm=lum(m)/max(lum(K),.01);
    vec3 b=c*(1.+mix(.55,.95,film)*max(-f,0.)-mix(.35,.22,film)*max(f,0.)), a=b*(1.-mix(.42,.0,film)*smoothstep(.80,.25,nz))*mix(1.,.90,film); a=mix(a,m*1.10,min(F,.85)*mix(.80,.22,film)); float sp=max(dot(N,normalize(sun1.xyz+vec3(0,0,1.))),0.); sp*=sp; sp*=sp; sp*=sp; sp*=sp; sp*=sp; a+=K*(smoothstep(1.3,2.9,Lm)*.95*(1.-film)+film*(1.10*sp*sp*sp+.10*sp+.012));
#ifndef LIGHT
    if(film<.99){ float froth=(1.-smoothstep(.004,.030,hgt/S))*(.35+.65*smoothstep(.35,.75,textureLod(noiseT,P/S*vec2(4.6,2.2)+vec2(0.,-time*2.),0.).g)); a=mix(a,amb1+K*.85,froth*.50*(1.-film)); }
#endif
    a/=1.+max(lum(a)-.80,0.)*.55; c=mix(c,a,cov); }
  c=sqrt(max(c,0.)); o=vec4(cry.w<1.?mix(textureLod(cam,uv,0.).rgb,c,cry.w):c,1.); } `

// ---------------------------------------------------------------- hoses and streams: merged blobs. a: two ends, b: radii, texture along the flow, share
const VS_BLOB = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec2 c; uniform vec2 size; out vec2 q; flat out vec4 vb; flat out vec2 vc; flat out float L;
void main(){ vec2 e=a.zw-a.xy; L=max(length(e),.01); vec2 x=e/L, y=vec2(-x.y,x.x), k=vec2(gl_VertexID&1,gl_VertexID>>1); float R=max(b.x,b.y)*1.7+1.5; q=vec2(mix(-R,L+R,k.x),mix(-R,R,k.y)); vb=b; vc=c;
  vec2 p=a.xy+x*q.x+y*q.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_BLOB = `in vec2 q; flat in vec4 vb; flat in vec2 vc; flat in float L; uniform sampler2D noiseT; out vec4 o; // vc: share, flat film on the skin (below 0: a smooth hose)
void main(){ float h=clamp(q.x/L,0.,1.), r=mix(vb.x,vb.y,h)*1.7+.01; vec2 d=vec2(q.x-h*L,q.y)/r; bool chain=vb.z>-.5; float k=max(1.-dot(d,d),0.); k*=k*vc.x; if(chain){ float c=max(1.-q.y*q.y/(r*r),0.), s=sqrt(c), x0=clamp(-q.x/r,-s,s), x1=clamp((L-q.x)/r,-s,s); k=.9375*vc.x*((c*c*x1-.6667*c*x1*x1*x1+.2*x1*x1*x1*x1*x1)-(c*c*x0-.6667*c*x0*x0*x0+.2*x0*x0*x0*x0*x0)); } // a drop drawn along the link: chains meet without beads at any angle
  float u=mix(vb.z,vb.w,h), n=textureLod(noiseT,vec2(u,q.y/r*.13+u*.37),0.).r+.7*textureLod(noiseT,vec2(u*2.3+.4,q.y/r*.30),0.).g; k*=mix(1.,.05+1.15*n,chain?vc.y>0.?.45:1.+vc.y:0.); // ropes run along the hose
  o=vec4(k,k*r*.01,k*max(vc.y,0.),0.); } `

// ---------------------------------------------------------------- small drops, drops on the glass, the bubble. a: place, radius, alpha; b: movement (glass: tail; bubble: torn), kind (0 drop, 1 glass, 2 bubble, 3 tear on the skin), seed
const VS_DROP = LAMP + `uniform int slot; layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 z; flat out vec4 v; flat out vec4 mid;
void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; v=vec4(a.zw,b.z,b.w); mid=vec4(a.x/size.x,1.-a.y/size.y,b.xy); lamp(slot); vec2 p=z*(a.z*(b.z>.5?1.25:1.)+1.5);
  if(b.z<.5){ float l=length(b.xy); if(l>.1){ vec2 e=b.xy/l; float s=dot(p,e); p+=e*s*min(l/a.z*.55,2.6); } } else if(b.z<1.5||b.z>2.5){ p.y=z.y<0.?p.y*(1.+b.x):p.y; } p+=a.xy; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_DROP = LIT + `in vec2 z; flat in vec4 v; flat in vec4 mid; uniform sampler2D cam, env, room, noiseT; uniform vec2 size; out vec4 o;
vec3 mirror(vec3 R,float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
void main(){ float r=v.x; vec3 K=key.rgb;
  if(v.z<.5){ float d=length(z)*(r+1.5), cov=1.-smoothstep(r-1.,r+1.,d); if(cov<.01) discard; vec2 u=gl_FragCoord.xy/size, w=z*(r+1.5)/max(r,1.); float zz=sqrt(max(1.-dot(w,w),0.)); vec3 N=normalize(vec3(w,zz+.05)), R=reflect(vec3(0,0,-1),N), m=mirror(R,2.);
    vec3 c=lin(textureLod(cam,u+vec2(-N.x,N.y)*r*2.2/size,0.).rgb)*(.75+.6*max(N.y,0.))*(.6+.4*zz)+amb*.10+m*(.06+.55*pow(max(1.-zz,0.),3.))+K*smoothstep(1.4,2.6,lum(m)/max(lum(K),.01))*1.1; float l=length(mid.zw), ln=min(l/r*.55,2.6), al=l>.1?dot(w,mid.zw)/l:0., ac=l>.1?(w.x*mid.w-w.y*mid.z)/l:w.x; ac=(ac-.25)/.24; c+=K*.55*exp(-ac*ac)*(1.-al*al)*min(ln,1.); float a=clamp(.16+.22*sq(1.-zz)+lum(c)*.7,0.,.95)*mix(1.,(1.-al*al)*1.25/(1.+.30*ln),min(ln*1.2,1.)); o=vec4(sqrt(max(c,0.)),1.)*a*cov*v.y; return; }
  vec2 w=z*(r*1.25+1.5)/r;
  if(v.z<1.5){ // a drop on the lens: too close to be sharp, it shows the whole street upside down
    float up=max(-w.y,0.); w.x/=mix(1.,.62,smoothstep(.1,1.1,up)*min(mid.z,1.)); float an=atan(w.y,w.x+1e-4), d=length(w)*(1.+.055*sin(an*2.+v.w*40.)+.045*sin(an*3.+v.w*70.)), cov=1.-smoothstep(.70,1.05,d); if(cov<.01) discard;
    float b=d*d; vec2 g=w*(.55+.45*b); vec3 c=lin(textureLod(env,clamp(mid.xy+vec2(-g.x,g.y)*vec2(.34,.40),.02,.98),1.2).rgb); c=mix(c,lin(textureLod(env,mid.xy+vec2(w.x,-w.y)*r*.5/size,1.).rgb),.30); float f=dot(w,sun.xy)/max(length(sun.xy),.01);
    c*=(1.10+.60*smoothstep(-.2,-.9,f)*b)*(1.-.50*smoothstep(.55,1.,d)*(.45+.55*smoothstep(-.6,.5,f))); vec2 s=(w-sun.xy*.62)/vec2(.24,.15); c+=K*.48*exp(-dot(s,s)*1.1)+K*.18*exp(-dot(w+sun.xy*.6,w+sun.xy*.6)*9.);
    o=vec4(sqrt(max(c,0.)),1.)*cov*v.y; return; }
  if(v.z>2.5){ // a tear: a lens of water on the skin
    w.x/=mix(1.,.45,smoothstep(.0,1.15,-w.y)); float d=length(w), aa=1.6/r, cov=1.-smoothstep(1.-aa*2.,1.+aa,d); if(cov<.01) discard; float zz=sqrt(max(1.-d*d,0.)), f=dot(w,sun.xy)/max(length(sun.xy),.01); vec3 N=normalize(vec3(w,zz+.25)), m=mirror(reflect(vec3(0,0,-1),N),2.);
    vec3 c=lin(textureLod(cam,gl_FragCoord.xy/size+vec2(-w.x,w.y)*r*.7/size,0.).rgb)*(.88+.90*smoothstep(.1,-.95,f)*(.4+.6*d))*(1.-.45*smoothstep(.55,1.,d)*smoothstep(-.3,.6,f))+K*.030; c+=m*(.03+.45*pow(max(1.-zz,0.),3.)); vec2 s=(w-sun.xy*vec2(.55,.42))/vec2(.16,.13); c+=K*1.05*exp(-dot(s,s));
    o=vec4(sqrt(max(c,0.)),1.)*cov*v.y*mix(1.,.80,smoothstep(.6,1.,d)); return; }
  // the bubble: a thin film, both its walls mirror the room
  float d=length(w), aa=1.5/r, cov=1.-smoothstep(1.-aa,1.+aa,d); if(cov<.01) discard; float zz=sqrt(max(1.-d*d,0.)), rim=1.-zz; vec3 N=vec3(w,zz), B=vec3(-w*.92,sqrt(max(1.-d*d*.85,0.))); vec4 nz=textureLod(noiseT,w*.10+v.w+vec2(0.,mid.w*.12),0.);
  float hole=mid.z>0.?smoothstep(mid.z-.12,mid.z+.02,nz.r*.8+.2*nz.g):1.; vec3 m=mirror(reflect(vec3(0,0,-1),N),1.1), m2=mirror(reflect(vec3(0,0,-1),B),1.6); float F=.045+.55*rim*rim*rim, ph=9.*rim+nz.g*7.+w.y*2.;
  vec3 tint=.62+.38*cos(ph+vec3(0.,2.1,4.2)), c=(m*F*1.9+m2*F*.9)*mix(vec3(1),tint*1.35,.75)+K*(smoothstep(1.6,3.2,lum(m)/max(lum(K),.01))*.85+smoothstep(1.8,3.2,lum(m2)/max(lum(K),.01))*.28)+(amb*.5+K*.35)*tint*.85*pow(rim,1.8)+K*.45*smoothstep(1.-aa*3.5,1.-aa,d);
  float a=clamp(.05+.30*pow(rim,2.5)+lum(c)*.55,0.,.95); o=vec4(sqrt(max(c,0.)),1.)*a*cov*hole*v.y; } `

// ---------------------------------------------------------------- GL helpers
function program(gl, vertex, fragment, light) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type)
    gl.shaderSource(h, HEAD + (light ? '#define LIGHT\n' : '') + body); gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + body.slice(0, 160))
    gl.attachShader(p, h); gl.deleteShader(h)
  }
  gl.linkProgram(p)
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p) + vertex.slice(0, 100))
  const u = {}
  for (let i = 0, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i < n; i++) { const name = gl.getActiveUniform(p, i).name; u[name.replace('[0]', '')] = gl.getUniformLocation(p, name) }
  return {p, u}
}
function target(gl, w, h, format, mip, depth) {
  const fb = gl.createFramebuffer(), tex = gl.createTexture()
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb); gl.bindTexture(gl.TEXTURE_2D, tex); gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, format, w, h)
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, a, b)
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0)
  if (depth) { const d = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, d); gl.renderbufferStorage(gl.RENDERBUFFER, gl.DEPTH_COMPONENT16, w, h); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, d) }
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('cry: framebuffer')
  return {fb, tex, w, h}
}
function stream(gl, count, sizes, instanced, indices) {
  const stride = sizes.reduce((a, b) => a + b, 0), va = gl.createVertexArray(), bo = gl.createBuffer(), data = new Float32Array(count * stride)
  gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, bo); gl.bufferData(gl.ARRAY_BUFFER, data.byteLength, gl.DYNAMIC_DRAW)
  let offset = 0
  for (let i = 0; i < sizes.length; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, sizes[i], gl.FLOAT, false, stride * 4, offset * 4); if (instanced) gl.vertexAttribDivisor(i, 1); offset += sizes[i] }
  if (indices) { const b = gl.createBuffer(); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, b); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(indices), gl.STATIC_DRAW) }
  gl.bindVertexArray(null)
  return {va, bo, data, stride, max: count, n: 0, indices: indices ? indices.length : 0}
}
function upload(gl, s) { gl.bindVertexArray(s.va); gl.bindBuffer(gl.ARRAY_BUFFER, s.bo); gl.bufferData(gl.ARRAY_BUFFER, s.data.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, s.data, 0, s.n * s.stride) }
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
  gl.bindTexture(gl.TEXTURE_2D, t); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, N, N, 0, gl.RGBA, gl.FLOAT, d); gl.generateMipmap(gl.TEXTURE_2D)
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.REPEAT], [gl.TEXTURE_WRAP_T, gl.REPEAT]]) gl.texParameteri(gl.TEXTURE_2D, a, b)
  return t
}
// all triangles of the mesh turned the same way, so that normals can be summed
function orient(tri) {
  const n = tri.length / 3, edges = new Map(), done = new Uint8Array(n), queue = [0], key = (a, b) => a < b ? a * 1000 + b : b * 1000 + a
  for (let i = 0; i < n; i++) for (let k = 0; k < 3; k++) { const e = key(tri[i * 3 + k], tri[i * 3 + (k + 1) % 3]); if (!edges.has(e)) edges.set(e, []); edges.get(e).push(i) }
  done[0] = 1
  while (queue.length) {
    const i = queue.pop()
    for (let k = 0; k < 3; k++) { const a = tri[i * 3 + k], b = tri[i * 3 + (k + 1) % 3]
      for (const j of edges.get(key(a, b))) { if (done[j]) continue
        done[j] = 1; queue.push(j)
        for (let m = 0; m < 3; m++) if (tri[j * 3 + m] === a && tri[j * 3 + (m + 1) % 3] === b) { const s = tri[j * 3]; tri[j * 3] = tri[j * 3 + 1]; tri[j * 3 + 1] = s; break } } }
  }
  return tri
}

// ---------------------------------------------------------------- effect
const FACES = 4
const nothing = () => new Float32Array(8)

// Everything one face needs. The place in the list never changes: it is also the row of the light table.
class Face {
  constructor(slot) {
    this.slot = slot; this.raw = new Float32Array(478 * 3); this.nrm = new Float32Array(POINTS * 3)
    this.eyes = [0, 1].map(i => ({i, side: i ? 1 : -1, c: [0, 0], ax: [1, 0], w: .1, U: .03, L: .02, at: [0, 0], was: [0, 0], vel: [0, 0], z: 0}))
    this.nodes = new Float32Array(2 * STRANDS * NODES * F_NODE); this.head = new Int32Array(2 * STRANDS); this.drops = new Float32Array(MAX_DROPS * F_DROP)
    this.ends = new Float32Array(4 * 4)     // where the streams leave the chin: x y, how good the place is, speed of the head
    this.nose = [0, 0, 0]                   // bubble: x y r in pixels
    this.act = {hd: [0, 0, 0, 0], ro: [0, 0], mT: [1, 0, 0, 1], mU: [0, 0, 0, 0], bA: [0, 0, 0, 0], nS: [0, 0, 0, 0], gz: [0, 0, 0, 0], cry: [0, 0, 0, 1], eS: nothing(), eD: nothing(), eC: nothing(), eB: nothing()}
    this.seed = 0; this.rnd = []; this.flip = 0; this.forget()
  }
  forget() { this.has = false; this.lost = 0; this.shown = 1; this.lit = false; this.lo = 1e9; this.hi = -1e9; this.S = 1; this.yc = 0; this.wS = 1; this.dry() }
  dry() { this.started = false; this.simTime = 0; this.dropN = 0; this.nodes.fill(0); this.head.fill(0); this.ends.fill(0) } // the water of a face that has left does not hang in the air
  get seen() { return this.has && this.shown > 0 }
}

// quality below 1 is for weak phones: water and folds in thirds, dry skin does not shine, no froth and ripples
export async function create(gl, W, H, quality = 1) {
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('cry: no renderable half-float textures')
  const mesh = (await (await fetch('/data/triangles.json')).json()).flat(2), light = quality < 1
  for (const ring of [...EYES, INNER]) for (let i = 1; i < ring.length - 1; i++) mesh.push(ring[0], ring[i], ring[i + 1])
  orient(mesh)
  const N = OVAL.length, all = mesh.slice(), meshTri = new Uint16Array(mesh) // plus two outer rings for the hair
  for (let i = 0; i < N; i++) { const j = (i + 1) % N, a = OVAL[i], b = OVAL[j], c = POINTS + i, d = POINTS + j, e = c + N, f = d + N; all.push(a, b, c, b, d, c, c, d, e, d, f, e) }
  const make = (v, f) => program(gl, v, f, light), part = light ? 3 : 2, share = (x, k) => Math.max(1, Math.round(x / k))
  const pCopy = make(VS_FULL, FS_COPY), pEnv = make(VS_FULL, FS_ENV), pLight = make(VS_FULL, FS_LIGHT), pRoom = make(VS_ROOM, FS_ROOM), pGeo = make(VS_GEO, FS_GEO)
  const pFolds = make(VS_FACE, FS_FOLDS), pBlob = make(VS_BLOB, FS_BLOB), pPic = make(VS_FACE, FS_PICTURE), pDrop = make(VS_DROP, FS_DROP)
  const long = Math.max(W, H), side = light ? 64 : 128, env = target(gl, share(256 * W, long), share(256 * H, long), gl.RGBA8, true), lightT = target(gl, 4, FACES, gl.RGBA16F), room = target(gl, side, side, gl.RGBA16F, true)
  const geo = target(gl, share(W, 4), share(H, 4), gl.RGBA16F, false, true), folds = target(gl, share(W, part), share(H, part), gl.RGBA16F), wet = target(gl, share(W, part), share(H, part), gl.RGBA16F), noiseT = noiseTexture(gl)
  const geoV = stream(gl, POINTS + N * 2, [3, 4], false, all), blobV = stream(gl, MAX_SEG, [4, 4, 2], true), dropV = stream(gl, MAX_QUADS, [4, 4], true), empty = gl.createVertexArray()
  const smp = gl.createSampler()
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)
  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }
  const tri = () => gl.drawArrays(gl.TRIANGLES, 0, 3)

  // ---------------------------------------------------------------- state
  const slots = Array.from({length: FACES}, (_, i) => new Face(i)), glass = new Float32Array(MAX_GLASS * F_GLASS) // glass: x y r born hold speed seed
  let live = [], near = slots[0], glassN = 0, glassNext = 0, fixed, begun = false, seed = 0, counter = 1, thin = 1
  const random = () => hash(counter++, seed * 7919 + 31)
  // seed picks the lean of the head, the nostril and the splashes; without it every show takes its own from where the first face stands
  function begin(s) { begun = true; seed = s; counter = 25; for (const f of slots) { f.seed = seed + f.slot * 977; f.rnd = Array.from({length: 24}, (_, i) => hash(i + 1, f.seed * 7919 + 31)) } }
  function restart(s) { fixed = s; begun = false; glassN = glassNext = 0; live = []; for (const f of slots) f.forget() }
  restart()

  // ---------------------------------------------------------------- the face
  const across = (f, i) => ((f.raw[i * 3] - f.ox) * f.ex + (f.raw[i * 3 + 1] - f.oy) * f.ey) / f.S, down = (f, i) => ((f.raw[i * 3 + 1] - f.oy) * f.ex - (f.raw[i * 3] - f.ox) * f.ey) / f.S
  const canvas = (f, x, y) => [f.ox + (f.ex * x - f.ey * y) * f.S, f.oy + (f.ey * x + f.ex * y) * f.S]
  function update(f, p, t, dt) {
    if (f.lost > 0) f.started = false // it came back somewhere else: this is not a jerk of the head
    if (!f.has) f.shown = t > .1 ? 0 : 1
    f.has = true; f.lost = 0; f.shown = Math.min(1, f.shown + dt / .15)
    f.raw.set(p.subarray ? p.subarray(0, 1434) : p); const r = f.raw, nrm = f.nrm
    const xx = r[454 * 3] - r[234 * 3], xy = r[454 * 3 + 1] - r[234 * 3 + 1], yx = r[152 * 3] - r[30], yy = r[152 * 3 + 1] - r[31], yz = r[152 * 3 + 2] - r[32], e = Math.sqrt(xx * xx + xy * xy) || 1
    f.S = Math.sqrt(yx * yx + yy * yy + yz * yz) || 1; f.ex = xx / e; f.ey = xy / e
    f.ox = (r[78 * 3] + r[308 * 3] + r[39] + r[42]) / 4; f.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[40] + r[43]) / 4; f.oz = (r[234 * 3 + 2] + r[454 * 3 + 2]) / 2; f.lo = Math.min(f.lo, f.ox); f.hi = Math.max(f.hi, f.ox) // where the face has been: no drops on the glass there
    f.wl = Math.max(-across(f, 78), .02) * 1.03; f.wr = Math.max(across(f, 308), .02) * 1.03; f.chin = down(f, 152)
    f.up = down(f, 13); f.low = down(f, 14); f.cl = down(f, 78); f.cr = down(f, 308)
    for (const e of f.eyes) {
      const m = EYE[e.i], ax = across(f, m[0]), ay = down(f, m[0]), bx = across(f, m[1]), by = down(f, m[1]), l = Math.hypot(bx - ax, by - ay) || 1
      e.ax = [(bx - ax) / l, (by - ay) / l]; e.c = [(ax + bx) / 2, (ay + by) / 2]; e.w = Math.max(l / 2 * 1.12, .035)
      const v = i => (down(f, i) - e.c[1]) * e.ax[0] - (across(f, i) - e.c[0]) * e.ax[1]
      e.U = Math.max(-(v(m[2][0]) + v(m[2][1]) + v(m[2][2])) / 3 * 1.08, .008); e.L = Math.max((v(m[3][0]) + v(m[3][1]) + v(m[3][2])) / 3 * 1.08, .006); e.z = (r[(e.i ? 374 : 145) * 3 + 2] - f.oz) / f.S
    }
    nrm.fill(0)
    for (let i = 0; i < meshTri.length; i += 3) {
      const a = meshTri[i] * 3, b = meshTri[i + 1] * 3, c = meshTri[i + 2] * 3, ux = r[b] - r[a], uy = r[b + 1] - r[a + 1], uz = r[b + 2] - r[a + 2], vx = r[c] - r[a], vy = r[c + 1] - r[a + 1], vz = r[c + 2] - r[a + 2], x = uy * vz - uz * vy, y = uz * vx - ux * vz, z = ux * vy - uy * vx
      nrm[a] += x; nrm[a + 1] += y; nrm[a + 2] += z; nrm[b] += x; nrm[b + 1] += y; nrm[b + 2] += z; nrm[c] += x; nrm[c + 1] += y; nrm[c + 2] += z
    }
    if (!f.flip) f.flip = nrm[6 * 3 + 2] + nrm[151 * 3 + 2] + nrm[5] + nrm[14] < 0 ? 1 : -1
    for (let i = 0; i < POINTS; i++) { const x = nrm[i * 3] * f.flip, y = nrm[i * 3 + 1] * f.flip, z = nrm[i * 3 + 2] * f.flip, l = Math.sqrt(x * x + y * y + z * z) || 1; nrm[i * 3] = x / l; nrm[i * 3 + 1] = y / l; nrm[i * 3 + 2] = -z / l }
  }
  const grain = x => Math.floor(x * 64 + .5)
  // every face goes to its nearest slot; a lost one fades out in .3 s and keeps the slot for a while
  function track(list, t, dt) {
    const used = [false, false, false, false]
    if (!begun && list.length) begin(fixed ?? Math.floor(hash(grain(list[0][13 * 3]), grain(list[0][13 * 3 + 1])) * 65536))
    for (const p of list) {
      let best = -1, score = 1.2 * Math.hypot(p[152 * 3] - p[30], p[152 * 3 + 1] - p[31])
      for (const f of slots) if (f.has && !used[f.slot]) { const d = Math.hypot(p[12] - f.raw[12], p[13] - f.raw[13]); if (d < score) { score = d; best = f.slot } }
      if (best < 0) for (const f of slots) if (!f.has && !used[f.slot]) { best = f.slot; break }
      if (best < 0) continue
      used[best] = true; update(slots[best], p, t, dt)
    }
    for (const f of slots) if (f.has && !used[f.slot]) { f.lost += dt; f.shown = Math.max(0, f.shown - dt / .3); if (f.lost > 1.6) f.forget(); else if (!f.shown) f.dry() }
    live = slots.filter(f => f.seen).sort((a, b) => a.S - b.S); near = live[live.length - 1] // the nearest gives its lamp to the water and to the room
  }
  function drawGeo() {
    out(geo); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LESS); gl.useProgram(pGeo.p); gl.uniform2f(pGeo.u.size, W, H)
    for (const f of slots) if (f.seen) {
      const d = geoV.data, r = f.raw, nrm = f.nrm, S = f.S, cx = (r[234 * 3] + r[454 * 3]) / 2, cy = (r[31] + r[152 * 3 + 1]) / 2
      for (let i = 0; i < POINTS; i++) { const o = i * 7, q = forward(f, across(f, i), down(f, i)); d[o] = q[0]; d[o + 1] = q[1]; d[o + 2] = r[i * 3 + 2] - f.oz; d[o + 3] = nrm[i * 3]; d[o + 4] = nrm[i * 3 + 1]; d[o + 5] = nrm[i * 3 + 2]; d[o + 6] = 2 }
      for (let i = 0; i < N; i++) {
        const k = OVAL[i], px = d[k * 7], py = d[k * 7 + 1], dx = px - cx, dy = py - cy, l = Math.sqrt(dx * dx + dy * dy) || 1, up = -(dx * -f.ey + dy * f.ex) / l
        const w1 = S * mix(.03, .19, smooth(-1, -.6, up)), w2 = w1 + S * mix(.05, .26, smooth(-1, -.6, up))
        for (let m = 0; m < 2; m++) { const o = (POINTS + m * N + i) * 7, w = m ? w2 : w1, nz = m ? .10 : .45; d[o] = px + dx / l * w; d[o + 1] = py + dy / l * w; d[o + 2] = (r[k * 3 + 2] - f.oz) + S * (m ? mix(1.2, .30, smooth(-.35, .1, up)) : .10); d[o + 3] = dx / l * (1 - nz * .4); d[o + 4] = dy / l * (1 - nz * .4); d[o + 5] = nz; d[o + 6] = m ? 0 : 1 }
      }
      geoV.n = POINTS + N * 2; upload(gl, geoV); gl.uniform1f(pGeo.u.depth, 1 / S); gl.drawElements(gl.TRIANGLES, geoV.indices, gl.UNSIGNED_SHORT, 0)
    }
    gl.disable(gl.DEPTH_TEST)
  }

  // ---------------------------------------------------------------- acting: everything the face shader needs at this moment
  const jawAt = (f, x, y) => { const a = Math.abs(x), d = y - f.low; return d <= 0 ? 0 : (f.act.mT[2] - f.low) * smooth(0, .20, d + .06) * (1 - smooth(.25, .58, a)) } // how far the skin of the jaw goes down
  function play(f, t) {
    const act = f.act, rnd = f.rnd, p = puppy(t), sb = sobbing(t), st = storm(t), br = breath(t), sn = sniff(t), h = heave(t), qk = quake(t), hi = hiccup(t), gasp = st * (1 - sb) * (1 - smooth(T.stop - .05, T.stop, t)), startled = bump(t, T.pop, T.pop + .05, 4.98, 5.16)
    let lean = 0; SOBS.forEach(([a, b, k], i) => lean += (i & 1 ? -1 : 1) * (rnd[0] < .5 ? -1 : 1) * k * smooth(a - .02, a + .16, t) * (1 - smooth(b - .05, b + .22, t)))
    act.hd = [.006 * Math.sin(t * 47) * sb + .012 * Math.sin(t * 5.3 + rnd[1] * 6) * st, -.034 * br + .046 * h - .022 * sb + .021 * qk - .040 * sn + .005 * Math.sin(t * 31) * p * .3 - .034 * hi, -.022 * br + .014 * h - .012 * sn, .050 * br - .050 * h + .030 * sb - .016 * qk + .040 * sn + .030 * hi]
    const tight = smooth(.72, 1.0, f.S / W) // the head fills the frame: it may not swing far, it grows a little, so that nothing is missing at the edge
    act.hd[2] += .055 * tight * storm(t); act.hd[0] *= 1 - .5 * tight
    act.ro = [.052 * lean * (1 - .55 * tight) + .010 * Math.sin(t * 25) * sb + .020 * hi * (rnd[5] < .5 ? -1 : 1), .0105 * sb + .003 * gasp]
    // mouth: own -> pressed and rolled out -> the wail; between the sobs it half closes and trembles
    const gap = Math.max(f.low - f.up, 0), mid = (f.up + f.low) / 2, w = Math.max(sb, .30 * gasp * (1 - br * .7)), po = clamp(Math.max(p * (1 - .35 * startled), br, gasp) + sn * .3, 0, 1) * (1 - w), room = mix(1, .66, smooth(.03, .12, gap))
    let W1 = mix(1, .90 - .10 * startled, po), U = mix(f.up, mid - .014 - .010 * startled, po), L = mix(f.low, mid - .013 + .018 * startled, po), P = mix(1, .8, po), C = .032 * po * (1 - startled) - .016 * sn
    U = mix(U, f.up - .048 - .010 * qk, w); L = mix(L, f.low + (.162 + .024 * qk + .035 * h) * room, w); W1 = mix(W1, 1.42 + .04 * qk, w); P = mix(P, .42, w); C = mix(C, .058, w)
    U -= .026 * sn + .006 * hi
    act.mT = [W1, U, Math.max(L, U + .0005), P]; act.mU = [C, .54 * po + .30 * w, (.0024 * po * smooth(.2, .7, t) + .0036 * w + .0030 * bump(t, T.stop, T.stop + .1, T.sniff - .05, T.sniff) + .0016 * gasp) * (1 - .6 * sn) * (1 - startled), smooth(.05, .5, w)]
    act.bA = [.058 * Math.max(p, sb, gasp * .9) + .012 * br + .012 * startled, .021 * Math.max(p * .8, sb), .95 * sb + .45 * p * (1 - startled), sb * (1 - .10 * Math.abs(qk)) + .8 * br + .60 * sn]
    act.nS = [across(f, 4), down(f, 4), 1.35 * sn + sb * (.30 + .12 * qk) + .25 * Math.max(hi, 0), .90 * sb + .10 * qk + .75 * br + .25 * sn]
    act.cry = [smooth(.25, 1.1, t) * (1 - smooth(5.10, END - .04, t)), Math.max(p * .9 * (1 - .6 * startled), sb * .55, gasp * .9), smooth(T.burst, T.burst + .5, t) * (1 - smooth(5.10, END - .04, t)), 1 - smooth(END - .10, END - .01, t)]
    const look = bump(t, T.blow + .05, T.blow + .18, T.pop + .01, T.pop + .05), wide = clamp(Math.max(p, .80 * gasp * (1 - br)), 0, 1), shut = clamp(Math.max(.93 * sb * (1 - .05 * qk), br) + .50 * sn, 0, .97)
    const blink = Math.max(bump(t, 3.60, 3.63, 3.65, 3.70), bump(t, T.pop + .10, T.pop + .13, T.pop + .14, T.pop + .19)), cl = clamp(Math.max(shut, blink * .95), 0, 1)
    // the bubble sits in one nostril
    const n = NOSTRIL[rnd[6] < .5 ? 0 : 1], s = rnd[6] < .5 ? -1 : 1, bx = (across(f, n[0]) + across(f, n[1])) / 2, by = (down(f, n[0]) + down(f, n[1]) + down(f, n[2])) / 3 + .004, b = bubbleSize(Math.min(t, T.pop - .001)) * (1 + .03 * Math.sin(t * 60)), q = forward(f, bx + s * b * .30, by + b * .88)
    f.nose[0] = q[0]; f.nose[1] = q[1]; f.nose[2] = b * f.S
    for (const e of f.eyes) {
      const i = e.i * 4, on = smooth(0, .15, Math.max(wide, cl))
      let U = mix(e.U, Math.max(e.U * 1.18, .062) * (1 + .12 * startled), wide * (1 + .05 * Math.sin(t * 9))), L = mix(e.L, Math.max(e.L * 1.15, .038) * (1 + .10 * startled), wide)
      const Lc = Math.max(e.L, .018); U = mix(U, -Lc * .55, cl); L = mix(L, Lc * .62, cl)
      act.eC.set([e.c[0], e.c[1], e.ax[0], e.ax[1]], i); act.eS.set([e.w * (1 + .12 * cl), e.U, e.L, (.004 + .20 * (e.U + e.L)) * on], i)
      act.eD.set([mix(e.w * (1 + .12 * wide), e.w * 1.10, cl), U, L, mix(1, .72, wide * (1 - cl))], i)
      act.eB.set([.30 * wide * (1 - cl) + .08 * startled - .10 * sb, smooth(.45, .9, cl) * .95, clamp(smooth(.18, .74, t) * wide * .75 + .30 * bump(t, 4.2, 4.5, 5.0, 5.2), 0, 1) * (1 - cl), clamp(smooth(.05, .35, t), 0, 1) * smooth(.02, .4, wide) * (1 - cl)], i)
      const gx = bx - e.c[0], gy = by + b - e.c[1], l = Math.hypot(gx, gy) || 1; act.gz[e.i * 2] = look * gx / l * e.w * .55; act.gz[e.i * 2 + 1] = look * gy / l * (e.U + e.L) * .15 // both look at the bubble
    }
  }
  const forward = (f, x, y) => { const hd = f.act.hd, ro = f.act.ro; return canvas(f, x + hd[0] + x * hd[2] * .8 + ro[0] * (.65 - y), y + hd[1] + (y + .25) * hd[3] * .8 + ro[0] * x + jawAt(f, x, y)) }

  // ---------------------------------------------------------------- hoses and drops
  const xc = W / 2, project = (f, x, y, z) => { const k = DIST / Math.max(DIST + z, .4); return [xc + x * k, f.yc + y * k, k] }
  const VX = 3, VY = 4, VZ = 5, R = 6, BORN = 7, STATE = 8 // node: 0 unused, 1 flies
  function drop(f, x, y, z, vx, vy, vz, r) { if (f.dropN >= MAX_DROPS) return; const o = f.dropN++ * F_DROP, d = f.drops; d[o] = x; d[o + 1] = y; d[o + 2] = z; d[o + 3] = vx; d[o + 4] = vy; d[o + 5] = vz; d[o + 6] = r; d[o + 7] = 0; d[o + 8] = 0; d[o + 9] = random(); d[o + 10] = 0 }
  function emit(f, e, t, u) {
    const S = f.wS, p = power(t) * smooth(.3, .9, f.shown), {nodes, head, rnd, seed} = f; if (p < .03) return
    let fresh = 9; for (const [a] of SOBS) if (t >= a - .02) fresh = t - a
    if (fresh < .03 && p < .85) return // a sob starts at full power: slow first points would be pulled out into a spear
    const first = fresh < .0495, burst = 1 + .22 * Math.exp(-Math.max(fresh, 0) * 8), X0 = mix(e.was[0], e.at[0], u) - xc, Y0 = mix(e.was[1], e.at[1], u) - f.yc, s = e.side
    // the arc goes to the side and towards the viewer; as far as the frame allows
    const space = (s > 0 ? W - e.at[0] : e.at[0]) / S, wide = smooth(.30, .80, space), wave = Math.sin(t * 7.6 + e.i * 1.9 + rnd[2] * 6), wave2 = Math.sin(t * 12.7 + e.i * 2.6 + rnd[3] * 6)
    const reach = mix(Math.min(space * 1.2, .60), Math.min(space * .80, 1.10), wide) * (1 + .10 * wave) * mix(.6, 1, Math.min(p, 1)) * burst, top = e.at[1] / S
    const apex = clamp(Math.min(mix(.24, .20, wide), top * .62), .06, .30) * (1 + .05 * wave2 + .03 * Math.sin(39.6 * t)) * Math.min(p * p, 1.7) * burst, fall = Math.max((H - f.yc - Y0) / S, .7), vy = -Math.sqrt(2 * GRAV * apex), time = -vy / GRAV + Math.sqrt(2 * (apex + fall) / GRAV)
    const vx = s * reach / time, vz = -mix(1.15, .80, wide) / time
    for (let j = 0; j < STRANDS; j++) {
      const id = e.i * STRANDS + j, k = head[id] = (head[id] + 1) % NODES, o = (id * NODES + k) * F_NODE, a = j / (STRANDS - 1) * 2 - 1, core = j > 1 && j < 7, n1 = wobble(t * 17, id * 3 + seed) - .5, n2 = wobble(t * 15, id * 3 + 1 + seed) - .5, n3 = wobble(t * 23, id * 3 + 2 + seed)
      const off = a * e.w * .56 * S, sag = (Math.max(e.L, .018) * .62 * (1 - .75 * a * a) - e.L * .35) * S, loose = core ? .07 : .17
      nodes[o] = X0 + off * f.ex - sag * f.ey; nodes[o + 1] = Y0 + off * f.ey + sag * f.ex; /* squeezed out along the whole line of the lids */ nodes[o + 2] = e.z - .05
      nodes[o + VX] = (vx * (1 + n1 * loose * 1.6 + .10 * a * s) - a * .17) * S; nodes[o + VY] = vy * (1 + n2 * loose - .03 * a * s) * S; nodes[o + VZ] = vz * (1 + n1 * .4)
      nodes[o + R] = (core ? .0165 : .0105) * mix(.72, 1.28, n3) * smooth(0, .02, fresh + .012 - .04 * hash(id, seed + 5)) * mix(.45, 1.1, clamp(p, 0, 1)); nodes[o + BORN] = t; nodes[o + STATE] = 1
    }
    for (let k = 0; k < (first ? 5 : 2); k++) if (random() < .6 * p) { const q = .6 + .8 * random(); drop(f, X0, Y0, e.z - .08, (vx * q + (random() - .5) * (first ? 2.4 : 1.2)) * S, vy * (.6 + .8 * random()) * S, vz * (.5 + random()), .0022 + .0070 * random() ** 3) }
  }
  function step(f, h, t, u) {
    const S = f.wS, {nodes, drops} = f
    for (let id = 0; id < 2 * STRANDS; id++) for (let k = 0; k < NODES; k++) {
      const o = (id * NODES + k) * F_NODE; if (nodes[o + STATE] !== 1) continue
      const e = f.eyes[id < STRANDS ? 0 : 1], age = t - nodes[o + BORN], ride = mix(.95, .35, smooth(0, .40, age)) * h // the arcs follow the head, the far end less: that is the sway
      nodes[o + VY] += GRAV * S * h; nodes[o] += e.vel[0] * ride + nodes[o + VX] * h; nodes[o + 1] += e.vel[1] * ride * .6 + nodes[o + VY] * h; nodes[o + 2] += nodes[o + VZ] * h
      if (age > .16 && random() < 1.1 * h) drop(f, nodes[o], nodes[o + 1], nodes[o + 2], nodes[o + VX] + (random() - .5) * .7 * S, nodes[o + VY] * (.8 + .3 * random()), nodes[o + VZ], .0022 + .0085 * random() ** 2.4) // the falling half throws off drops
      if (nodes[o + 1] > (H - f.yc) * 1.15 + .1 * S || age > .62) nodes[o + STATE] = 0
    }
    for (let i = 0; i < f.dropN; i++) { const o = i * F_DROP; drops[o + 4] += GRAV * S * h * .85; drops[o] += drops[o + 3] * h; drops[o + 1] += drops[o + 4] * h; drops[o + 2] += drops[o + 5] * h; drops[o + 8] += h; if (drops[o + 1] > (H - f.yc) * 1.2 + .1 * S || drops[o + 8] > 2) drops[o + 10] = 1 }
    if (t > T.burst - .02 && t < T.stop + .06) for (const e of f.eyes) emit(f, e, t, u) // after the move: a new point starts exactly where the eye is now
    let n = 0; for (let i = 0; i < f.dropN; i++) if (!drops[i * F_DROP + 10]) { if (n !== i) drops.copyWithin(n * F_DROP, i * F_DROP, (i + 1) * F_DROP); n++ } f.dropN = n
  }
  // the chin drips: four places, each in its own rhythm, faster while the voice is on
  const dripAt = (f, k, t) => (t - T.burst - .34) * (4.6 + 1.1 * hash(k, f.seed)) + hash(k, f.seed + 3), dripping = t => t > T.burst + .38 && t < T.stop + .42
  const crossed = (a, b, x) => a < x && b >= x
  function simulate(f, t, dt) {
    const {eyes, ends, nose, seed} = f
    if (!f.started) { f.started = true; f.simTime = Math.max(0, t - dt); for (const e of eyes) { e.was = [...e.at]; e.vel = [0, 0] } }
    for (const e of eyes) e.vel = [clamp((e.at[0] - e.was[0]) / dt, -9 * f.S, 9 * f.S), clamp((e.at[1] - e.was[1]) / dt, -9 * f.S, 9 * f.S)]
    const S = f.S, span = Math.min(t - f.simTime, .12), n = Math.max(1, Math.round(span / STEP)), h = span / n, t0 = t - span
    if (dripping(t)) for (let k = 0; k < 4; k++) if (ends[k * 4 + 2] > .3 && Math.floor(dripAt(f, k, t)) > Math.floor(dripAt(f, k, t - span))) { const r = .0105 + .0085 * hash(k + Math.floor(dripAt(f, k, t)) * 5, seed); drop(f, ends[k * 4] - xc, ends[k * 4 + 1] - f.yc + r * S, -.02, eyes[0].vel[0] * .5, .25 * S, -.1, r); for (let j = 0; j < 2; j++) drop(f, ends[k * 4] - xc + (random() - .5) * .01 * S, ends[k * 4 + 1] - f.yc - j * .012 * S, -.02, eyes[0].vel[0] * .5, .1 * S, -.1, .003 + .003 * random()) }
    if (crossed(f.simTime, t, T.pop) && t - T.pop < .3) for (let k = 0; k < 16; k++) { const a = random() * 6.283, v = .5 + .9 * random(); drop(f, nose[0] - xc + Math.cos(a) * nose[2] * .95, nose[1] - f.yc + Math.sin(a) * nose[2] * .95, -.05, Math.cos(a) * v * S, (Math.sin(a) * v - .5) * S, -.3 * random(), .0016 + .0038 * random() ** 2) }
    for (let i = 0; i < n; i++) step(f, h, t0 + h * (i + 1), (i + 1) / n)
    f.simTime = t; for (const e of eyes) e.was = [...e.at]
  }
  // a few drops reach the camera: one glass for all, away from every face
  function splashGlass(t, dt) {
    const m = Math.min(W, H)
    while (glassNext < MAX_GLASS && t >= GLASS[glassNext]) {
      if (t - GLASS[glassNext++] >= .15) continue // the camera was silent or there was no face: the missed ones do not fall all at once
      let best = -1, X = 0, Y = 0
      for (let k = 0; k < 12; k++) { const v = random() * 2 - 1, x = (.5 + .46 * Math.sign(v) * Math.sqrt(Math.abs(v))) * W, y = (.06 + .72 * random()) * H; let d = 1.5; for (const f of live) { const a = (x - clamp(x, f.lo, f.hi)) / f.S, b = (y - f.oy) / f.S + .28; d = Math.min(d, Math.sqrt(a * a / .26 + b * b / .50)) } for (let j = 0; j < glassN; j++) d = Math.min(d, Math.hypot(x - glass[j * F_GLASS], y - glass[j * F_GLASS + 1]) / m * 2.4); if (d > best) { best = d; X = x; Y = y } }
      glass.set([X, Y, m * (.022 + .030 * random() ** 1.6), t, .10 + .45 * random(), 0, random()], glassN++ * F_GLASS)
    }
    for (let i = 0; i < glassN; i++) { const o = i * F_GLASS, a = t - glass[o + 3] - glass[o + 4]; if (a > 0) { const goal = m * (.10 + 1.1 * smooth(.25, .75, wobble(a * 5 + glass[o + 6] * 9, 17 + i))) * (glass[o + 2] / m * 28) * Math.min(a * 5, 1); glass[o + 5] += (goal - glass[o + 5]) * Math.min(1, dt * 12); glass[o + 1] += glass[o + 5] * dt; glass[o] += Math.sin(glass[o + 1] / m * 26 + glass[o + 6] * 6) * glass[o + 5] * dt * .12 } }
  }
  const GLASS = [T.burst + .30, T.burst + .52, SOBS[1][0] + .24, SOBS[1][0] + .44, SOBS[2][0] + .20, SOBS[2][0] + .36]

  // ---------------------------------------------------------------- hoses, streams on the cheeks and big drops into the blob buffer
  function seg(x0, y0, x1, y1, r0, r1, u0, u1, k, film) { r0 *= thin; r1 *= thin; if (blobV.n >= MAX_SEG || Math.max(r0, r1) < .35) return; const d = blobV.data, o = blobV.n++ * 10; d[o] = x0; d[o + 1] = y0; d[o + 2] = x1; d[o + 3] = y1; d[o + 4] = r0; d[o + 5] = r1; d[o + 6] = u0; d[o + 7] = u1; d[o + 8] = k; d[o + 9] = film }
  function put(x, y, r, alpha, bx, by, kind, sd) { if (dropV.n >= dropV.max) return; const d = dropV.data, w = dropV.n++ * 8; d[w] = x; d[w + 1] = y; d[w + 2] = r; d[w + 3] = alpha * thin; d[w + 4] = bx; d[w + 5] = by; d[w + 6] = kind; d[w + 7] = sd }
  const curve = (a, b, c, d, u) => .5 * (2 * b + (c - a) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (3 * b - a - 3 * c + d) * u * u * u)
  const PTS = 34, path = new Float32Array(PTS * 2), skin = new Float32Array(PTS)
  function trace(f, list, x0, y0) { for (let i = 0; i < PTS; i++) { const s = i / (PTS - 1) * (list.length - 1), k = Math.min(Math.floor(s), list.length - 2), g = j => list[clamp(j, 0, list.length - 1)], a = g(k - 1), b = g(k), c = g(k + 1), d = g(k + 2), u = s - k, q = forward(f, curve(across(f, a), across(f, b), across(f, c), across(f, d), u), curve(down(f, a), down(f, b), down(f, c), down(f, d), u)); path[i * 2] = q[0]; path[i * 2 + 1] = q[1]; const m = list[Math.round(s)] * 3; skin[i] = Math.min(smooth(.34, .62, f.nrm[m + 2]), i ? skin[i - 1] : 1) } if (x0 !== undefined) { path[0] = x0; path[1] = y0 } for (let n = 0; n < 7; n++) for (let k = 0; k < 2; k++) { let last = path[k]; for (let i = 1; i < PTS - 1; i++) { const c = path[i * 2 + k]; path[i * 2 + k] = (last + 2 * c + path[i * 2 + 2 + k]) / 4; last = c } } }
  function build(f, t) {
    thin = f.shown; const S = f.wS, p = power(t), {nodes, head, drops, eyes, ends, nose, seed, rnd, simTime} = f
    const width = (o, id, k, core) => { const te = nodes[o + BORN], age = simTime - te, n = wobble(te * 30, id * 5 + seed), n2 = wobble(te * 57, id * 5 + 2 + seed), tear = core ? .85 * smooth(.20, .46, age) : 1.15 * smooth(.05, .24, age); const w = nodes[o + R] * (1 + (core ? .75 : .55) * smooth(.14, .40, age)) * clamp((.50 + n * .8 + n2 * .35 - tear * .95) / .75, 0, 1.25) ; return w * smooth(.0030, .0065, w) * mix(.80, 1, smooth(0, .05, age)) * S * k } // no wires
    for (let id = 0; id < 2 * STRANDS; id++) {
      const j0 = head[id], core = id % STRANDS > 1 && id % STRANDS < 7
      for (let i = 0; i < NODES - 1; i++) {
        const a = (id * NODES + (j0 - i + NODES) % NODES) * F_NODE, b = (id * NODES + (j0 - i - 1 + 2 * NODES) % NODES) * F_NODE
        if (nodes[a + STATE] !== 1 || !nodes[b + STATE] || nodes[a + BORN] - nodes[b + BORN] > .02 || nodes[a + BORN] < nodes[b + BORN]) continue
        const dx = (nodes[a + VX] - nodes[b + VX]) / S, dy = (nodes[a + VY] - nodes[b + VY]) / S + GRAV * STEP; const pull = 1 - smooth(.22, .60, Math.sqrt(dx * dx + dy * dy)); if (pull < .05) continue // torn off: no wires
        const old = simTime - nodes[a + BORN], root = 1 - smooth(.004, .044, old), calm = root > .01 ? root : -.55 * (1 - smooth(.06, .26, old)) // it leaves the lids as a wet film, grows into a smooth hose, the ropes come later
        const A = project(f, nodes[a], nodes[a + 1], nodes[a + 2]), B = project(f, nodes[b], nodes[b + 1], nodes[b + 2]); seg(A[0], A[1], B[0], B[1], width(a, id, A[2], core) * pull, width(b, id, B[2], core) * pull, nodes[a + BORN] * 1.5 + id * .13, nodes[b + BORN] * 1.5 + id * .13, 1 - .52 * root, calm)
      }
    }
    const run = clamp((t - T.burst - .02) * 2.6, 0, 1), dry = 1 - smooth(T.stop + .02, T.stop + .62, t)
    if (run > 0 && dry > .02) for (const e of eyes) for (let k = 0; k < 7; k++) { // it wells up along the whole lid
      const q = k => { const a = (k / 7 * 2 - 1) * .62, sag = .012 * (1 - a * a * 3) + .007 * (wobble(t * 9 + k * 1.3, 77 + e.i * 5) - .5); return [e.at[0] + f.ex * a * e.w * f.S, e.at[1] + (f.ey * a * e.w + .002 + sag) * f.S, f.S * .0115 * mix(.6, 1.1, Math.min(p, 1)) * run * (.5 + .9 * wobble(t * 22 + k * 1.7, 50 + e.i * 9)) * (1 - .5 * a * a)] }, a = q(k), b = q(k + 1); seg(a[0], a[1], b[0], b[1], a[2], b[2], t * 2 + k * .1, t * 2 + k * .1 + .1, .8 * dry, 1) }
    for (let i = 0; i < f.dropN; i++) { const o = i * F_DROP, q = project(f, drops[o], drops[o + 1], drops[o + 2]), r = drops[o + 6] * S * q[2], b = 1 / 60, k = q[2]; put(q[0], q[1], Math.max(r, .9), Math.min(1, r / .9), drops[o + 3] * b * k, drops[o + 4] * b * k, 0, drops[o + 9]) }
    // cheeks
    if (run > 0 && dry > 0) for (const e of eyes) for (let k = 0; k < 3; k++) { const front = run >= 1 ? 9 : run * (.75 + .35 * hash(k + e.i * 3, seed + 9)) + .02, soft = i => smooth(front, front - .16, i / (PTS - 1)), a = [0, -.5, .5][k] * e.w * f.S; trace(f, PATHS[e.i][k], e.at[0] + f.ex * a, e.at[1] + f.ey * a - .003 * f.S); const main = [1.30, .85, .95][k]
      for (let i = 0; i < PTS - 1; i++) { const w = i => { const s = i / (PTS - 1); return f.S * .0320 * main * skin[i] * (.40 + .95 * wobble(s * 6 - t * 9.5, k * 7 + e.i * 31 + seed)) * (.5 + .5 * soft(i)) * mix(1, .80, s) * mix(.72, 1.08, Math.min(p, 1)) * mix(.6, 1, dry) * (1 + .5 * (1 - smooth(0, .14, s))) }; seg(path[i * 2], path[i * 2 + 1], path[i * 2 + 2], path[i * 2 + 3], w(i), w(i + 1), i * .035 - t * 1.5 + 40 + k * .37, (i + 1) * .035 - t * 1.5 + 40 + k * .37, .62 * dry * soft(i) * smooth(0, .4, skin[i]), 1) }
      if (k < 2) { const c = e.i * 2 + k, x = path[PTS * 2 - 2], y = path[PTS * 2 - 1], ok = run >= 1 && skin[14] > .25 ? 1 : 0; ends[c * 4] = x; ends[c * 4 + 1] = y; ends[c * 4 + 2] = ok; if (ok && dripping(t)) { const g = dripAt(f, c, t) % 1, r = f.S * .0135 * (.35 + .65 * g); put(x, y + f.S * .012 * g, r * 1.4, .62 * smooth(0, .3, g) * dry, .25 + .5 * g * g, 0, 3, 0) } } }
    // the last tear: it swells on the lid, rolls, leaves a wet track
    if (t > T.lastTear - .22 && t < 5.36) { const e = eyes[seed & 1 ^ 1], s = mix(0, .72, smooth(T.lastTear, 5.30, t) ** 1.25), g = smooth(T.lastTear - .22, T.lastTear, t) * (1 - smooth(5.24, 5.35, t)); trace(f, PATHS[e.i][0]); const at = s * (PTS - 1), i = Math.min(Math.floor(at), PTS - 2), x = mix(path[i * 2], path[i * 2 + 2], at - i), y = mix(path[i * 2 + 1], path[i * 2 + 3], at - i)
      if (g > .02) put(x, y, f.S * .0215 * g, Math.min(g * 3, 1), .30 + .5 * smooth(.02, .3, s) * (1 - smooth(.6, .72, s)), 0, 3, 0); for (let j = Math.max(0, i - 12); j < i; j++) { const r = f.S * .0085 * g * smooth(i - 13, i - 2, j); seg(path[j * 2], path[j * 2 + 1], path[j * 2 + 2], path[j * 2 + 3], r, r * 1.05, j * .03, (j + 1) * .03, .8, 1) } }
    // the bubble
    if (t > T.blow && t < T.pop + .085) { const gone = t - T.pop; put(nose[0], nose[1], nose[2] * (gone > 0 ? 1 + gone * 1.6 : 1), 1, gone > 0 ? .30 + gone * 7 : 0, t, 2, rnd[7]) }
  }
  function buildGlass(t) {
    thin = Math.max(...live.map(f => f.shown))
    for (let i = 0; i < glassN; i++) { const o = i * F_GLASS, age = t - glass[o + 3], end = (1 - smooth(3.5, 4.1, t)) * smooth(0, .03, age), r = glass[o + 2] * mix(1, .75, smooth(.4, 2, age)) * (1 + .25 * Math.exp(-age * 16) * Math.cos(age * 60)); if (end > 0 && glass[o + 1] < H * 1.1) put(glass[o], glass[o + 1], r, end, clamp(glass[o + 5] / Math.min(W, H) * .9, 0, 1.3), 0, 1, glass[o + 6]) }
  }

  // ---------------------------------------------------------------- one frame
  const uv4 = (u, v) => gl.uniform4f(u, v[0], v[1], v[2], v[3])
  // where the face acts, y down; several faces share the picture by the distance to the middle of the head, a fading one gives its place to the others
  const middle = f => canvas(f, 0, -.22), cutOf = (f, reach, t) => { const c = middle(f), r = reach * f.S, k = W / t.w, l = H / t.h, x0 = clamp(Math.floor((c[0] - r) / k), 0, t.w), y0 = clamp(Math.floor((H - c[1] - r) / l), 0, t.h); return [x0, y0, clamp(Math.ceil((c[0] + r) / k), 0, t.w) - x0, clamp(Math.ceil((H - c[1] + r) / l), 0, t.h) - y0] }
  const drawIn = cut => { if (cut[2] <= 0 || cut[3] <= 0) return; gl.enable(gl.SCISSOR_TEST); gl.scissor(...cut); tri(); gl.disable(gl.SCISSOR_TEST) }
  function faceUniforms(f, u, t) {
    const act = f.act; gl.uniform2f(u.size, W, H); gl.uniform1f(u.time, t); gl.uniform1i(u.slot, f.slot); gl.uniform4f(u.fO, f.ox, f.oy, f.S, f.chin); gl.uniform4f(u.fA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.fL, f.up, f.low, f.cl, f.cr)
    const br = i => { const [a, b] = BROW[i]; return [(across(f, a[0]) + across(f, a[1])) / 2, (down(f, a[0]) + down(f, a[1])) / 2, (across(f, b[0]) + across(f, b[1])) / 2, (down(f, b[0]) + down(f, b[1])) / 2] }
    uv4(u.mT, act.mT); uv4(u.mU, act.mU); uv4(u.hd, act.hd); gl.uniform2f(u.ro, act.ro[0], act.ro[1]); uv4(u.bR, br(0)); uv4(u.bL, br(1)); uv4(u.bA, act.bA); uv4(u.nS, act.nS); uv4(u.gz, act.gz); uv4(u.cry, act.cry); gl.uniform1f(u.fade, f.shown)
    gl.uniform4fv(u.eC, act.eC); gl.uniform4fv(u.eS, act.eS); gl.uniform4fv(u.eD, act.eD); gl.uniform4fv(u.eB, act.eB)
    const other = new Float32Array(12); live.filter(b => b !== f).forEach((b, i) => other.set([...middle(b), b.S * b.shown, 1], i * 4)); gl.uniform4fv(u.other, other)
  }
  function draw({camera, faces, time: t, dt, target: framebuffer = null}) {
    dt = clamp(dt, .001, .1)
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.disable(gl.SCISSOR_TEST); gl.disable(gl.CULL_FACE); gl.colorMask(true, true, true, true); gl.depthMask(true); for (let i = 0; i < 8; i++) gl.bindSampler(i, null)
    track(faces, t, dt)
    if (!live.length || t <= 0 || t >= END) { gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pCopy); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); tri(); gl.bindSampler(0, null); gl.bindVertexArray(null); return }
    blobV.n = dropV.n = 0
    for (const f of slots) if (f.seen) {
      play(f, t)
      { const eyeY = (f.raw[33 * 3 + 1] + f.raw[263 * 3 + 1]) / 2 - .13 * f.S; f.wS = mix(f.wS, f.S, f.started ? 1 - Math.exp(-dt * 6) : 1); f.yc = mix(f.yc, eyeY, f.started ? 1 - Math.exp(-dt * 2.2) : 1) } // slow: flying water does not shake with the head
      for (const e of f.eyes) e.at = forward(f, e.c[0] + e.side * .004, e.c[1] + e.L * .35)
      simulate(f, t, dt); build(f, t)
    }
    splashGlass(t, dt); buildGlass(t)
    // light
    out(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); tri(); gl.bindSampler(0, null); bind(0, env.tex); gl.generateMipmap(gl.TEXTURE_2D)
    const cheeks = new Float32Array(16).fill(.5), k = new Float32Array(4), cheek = (f, i) => [f.raw[i * 3] / W, 1 - f.raw[i * 3 + 1] / H]
    for (const f of slots) if (f.has) { cheeks.set([...cheek(f, 205), ...cheek(f, 425)], f.slot * 4); if (!f.lost) { k[f.slot] = f.lit ? 1 - Math.exp(-dt * 4) : 1; f.lit = true } }
    out(lightT); full(pLight); bind(0, env.tex, pLight.u.env); gl.uniform4fv(pLight.u.cheeks, cheeks); gl.uniform4fv(pLight.u.share, k); gl.uniform4f(pLight.u.lamp, 1.35, .20, .27, .72)
    gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); gl.colorMask(true, true, true, false); tri(); gl.colorMask(true, true, true, true); gl.disable(gl.BLEND)
    { const r = near.raw; out(room); full(pRoom); bind(0, env.tex, pRoom.u.env); bind(1, lightT.tex, pRoom.u.lightT); gl.uniform1i(pRoom.u.slot, near.slot); gl.uniform2f(pRoom.u.at, (r[234 * 3] + r[454 * 3]) / 2 / W, 1 - (r[31] + r[152 * 3 + 1]) / 2 / H); tri(); bind(0, room.tex); gl.generateMipmap(gl.TEXTURE_2D) }
    drawGeo()
    // folds, only round the heads
    out(folds); gl.clearColor(0, 0, 1, 0); gl.clear(gl.COLOR_BUFFER_BIT); full(pFolds); bind(0, lightT.tex, pFolds.u.lightT); bind(1, noiseT, pFolds.u.noiseT); bind(2, geo.tex, pFolds.u.geo)
    for (const f of live) { faceUniforms(f, pFolds.u, t); drawIn(cutOf(f, 1.13, folds)) }
    // water
    const hoses = blobV.n > 0
    if (hoses) { out(wet); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); gl.useProgram(pBlob.p); gl.uniform2f(pBlob.u.size, W, H); bind(0, noiseT, pBlob.u.noiseT); upload(gl, blobV); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, blobV.n); gl.disable(gl.BLEND) }
    // the picture: the nearest face and the water of all of them, then the places of the others
    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pPic); let u = pPic.u; bind(0, lightT.tex, u.lightT); bind(1, noiseT, u.noiseT); bind(2, camera, u.cam); gl.bindSampler(2, smp); bind(3, folds.tex, u.folds); bind(4, wet.tex, u.wet); bind(5, room.tex, u.room); gl.uniform1i(u.near, near.slot); gl.uniform1f(u.nearS, near.S)
    for (const f of [...live].reverse()) { faceUniforms(f, u, t); gl.uniform3f(u.gate, hoses ? 1 : 0, f.act.cry[2], f === near ? 0 : 1); if (f === near) tri(); else drawIn(cutOf(f, 1.25, {w: W, h: H})) }
    if (dropV.n) { gl.useProgram(pDrop.p); u = pDrop.u; bind(0, lightT.tex, u.lightT); bind(1, noiseT, u.noiseT); bind(2, camera, u.cam); bind(3, env.tex, u.env); bind(5, room.tex, u.room); gl.uniform1i(u.slot, near.slot); gl.uniform2f(u.size, W, H); upload(gl, dropV); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, dropV.n); gl.disable(gl.BLEND) }
    gl.bindSampler(2, null); gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart, length: END, get load() { return [blobV.n, dropV.n, 0] }}
}
