// "Crying a river" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// CPU: face frame, timeline, two hoses of tears as strands of ballistic points, drops, a small wave grid of the flood, the pose of the duck.
// GPU: small blurred camera -> key light -> room for reflections -> head map (normals, height) -> THE FACE (warps, relief, mouth) -> wave grid upload
//      -> hoses as merged blobs, half size -> duck into a 4x MSAA tile (dry half, wet half) -> one full-size picture (flood, refraction, duck, hoses) -> small drops and bubbles.
// Units. Canvas: pixels, y down. q - face units: 1 = S (landmark 10 to 152), origin between the lips, x along the face, y down.
// World: X, Y - canvas pixels in the plane of the head measured from the point (xc, yc) the camera looks at, Y down; z - in S, grows AWAY from the viewer, 0 = the ears.
// A world point is seen at (xc, yc) + (X, Y) * DIST / (DIST + z).

const POINTS = 468, END = 5.42
const DIST = 3.4, NEAR = .62, FAR = 1.25          // camera distance; the flood fills the frame from the glass (NEAR) to the back (FAR)
const GRAV = 27, STEP = 1 / 120
const STRANDS = 13, NODES = 96, F_NODE = 9        // per eye; x y z vx vy vz r time state
const MAX_SEG = 3400, MAX_DROPS = 900, F_DROP = 11, MAX_BUB = 90
const NX = 128, NZ = 44, WAVE = 1.75              // wave grid, speed of the waves in S per second
const TILE = 640
const T = {
  burst: .90, water: 1.10, duck: 1.62, stop: 3.30,  // the dam breaks, water at the lower edge, the duck swims in, the tears run out
  plips: [3.56, 3.80], sniff: 3.90, plug: 4.20, out: 4.98, lastTear: 4.62,
}

const INNER = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const EYES = [[7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163], [249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390]]
const EYE = [[33, 133, [160, 159, 158], [144, 145, 153]], [362, 263, [385, 386, 387], [380, 374, 373]]] // left end, right end, upper lid, lower lid
const BROW = [[[55, 107], [105, 63]], [[285, 336], [334, 293]]]  // inner end, outer half
// paths of the tears over the cheeks, by landmarks
const PATHS = [[[145, 230, 119, 101, 205, 207, 214, 210, 169, 150], [144, 229, 118, 50, 187, 192, 138, 136], [153, 231, 120, 100, 203, 206, 216, 212, 202, 204]],
  [[374, 450, 348, 330, 425, 427, 434, 430, 394, 379], [373, 449, 347, 280, 411, 416, 367, 365], [380, 451, 349, 329, 423, 426, 436, 432, 422, 424]]]

const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const tail = (a, w, d) => a < 0 ? 0 : Math.exp(-a * d) * Math.cos(a * w)
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }
const wobble = (x, k) => { const i = Math.floor(x), f = x - i, u = f * f * (3 - 2 * f); return mix(hash(i, k), hash(i + 1, k), u) } // smooth noise 0..1

// ---------------------------------------------------------------- timeline
const SOB = 2.7 // sobs per second
const sobPhase = t => (t - T.burst) * SOB
const sob = t => { const p = sobPhase(t); return Math.pow(.5 + .5 * Math.sin(6.2832 * (p - .1)), 1.4) }
const wail = t => smooth(T.burst - .05, T.burst + .06, t) * (1 - smooth(T.stop - .10, T.stop + .16, t))
const puppy = t => clamp(smooth(.04, .50, t) * (1 - smooth(.74, .84, t)) + .95 * bump(t, T.stop + .08, T.stop + .30, 5.02, 5.28), 0, 1)
const breath = t => bump(t, .66, .82, T.burst - .03, T.burst + .02) // the last breath before the dam breaks
const power = t => smooth(T.burst - .015, T.burst + .004, t) * (1 - smooth(T.stop - .16, T.stop + .10, t)) * (1 + .5 * Math.exp(-Math.max(t - T.burst, 0) * 7))
const sniff = t => bump(t, T.sniff, T.sniff + .10, T.sniff + .20, T.sniff + .33)
const drain = t => clamp((t - T.plug) / (T.out - T.plug), 0, 1)

// ---------------------------------------------------------------- shaders
const HEAD = `#version 300 es
precision highp float; precision highp sampler2D;
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `
// colour and side of the key light from the brighter cheek, the average of the picture, the skin; blended into the old value, so it moves slowly
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks; uniform float k; out vec4 o; // texels: key, mean, side, skin
void main(){ vec3 a=textureLod(env,cheeks.xy,2.5).rgb, b=textureLod(env,cheeks.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6); // the cheek without the colour of the skin
  int i=int(gl_FragCoord.x); vec3 r=i==0?c*clamp(m*m*1.35+dot(mean,w)*.35+.20,.27,.72):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):max(a*a,b*b); o=vec4(r,k); } `
const LAMP = `uniform sampler2D lightT; flat out vec4 key, sun; flat out vec3 amb, skin;
void lamp(){ float side=texelFetch(lightT,ivec2(2,0),0).r*2.-1.; key=vec4(texelFetch(lightT,ivec2(0),0).rgb,side); amb=texelFetch(lightT,ivec2(1,0),0).rgb; skin=texelFetch(lightT,ivec2(3,0),0).rgb; sun=vec4(normalize(vec3(side*.42,-.62,.78)),0.); } // sun: towards the lamp, y down, z to the viewer
`
const LIT = `flat in vec4 key, sun; flat in vec3 amb, skin; vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
`
// the room that water and vinyl reflect, indexed by the half vector (a ball seen from the front); made from the camera frame, with real lamp-like contrast
const VS_ROOM = `uniform sampler2D lightT; out vec2 uv; flat out vec4 key; flat out vec3 mean;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); key=vec4(texelFetch(lightT,ivec2(0),0).rgb, texelFetch(lightT,ivec2(2,0),0).r*2.-1.); mean=texelFetch(lightT,ivec2(1,0),0).rgb; } `
const FS_ROOM = `in vec2 uv; flat in vec4 key; flat in vec3 mean; uniform sampler2D env; uniform vec2 at; out vec4 o;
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
  c=c*mix(.34,1.,sky)+skyC*sky*(.16+.60*exp(-pow((el-.24)/.15,2.))+.42*smoothstep(.45,1.4,el));
  c+=K*vec3(1.,.74,.48)*ground*(.012+.11*smoothstep(-.45,-1.0,el)*smoothstep(-1.62,-1.15,el)+.10*smoothstep(.10,.0,abs(el+.36)));
  float me=exp(-az*az/.10-pow((el+.18)/.50,2.)); c*=1.-.80*me;       // the phone and the person holding it
  float roofs=.13+.07*sin(az*2.3+.8)+.05*sin(az*5.9+2.)+.035*smoothstep(-.2,.2,sin(az*13.)); c*=1.-.82*(1.-smoothstep(roofs-.02,roofs+.02,el))*smoothstep(-.10,-.02,el); // dark skyline
  float side=key.w, kaz=side*.95+(side>=0.?.12:-.12);
  float lamp=box(vec2(az,el),vec2(kaz,.78),vec2(.46,.27),.04), big=exp(-pow((az-kaz)/.95,2.)-pow((el-.85)/.60,2.));
  float strip=box(vec2(az,el),vec2(-sign(kaz)*1.50,-.05),vec2(.20,.95),.09), rim=box(vec2(az,el),vec2(sign(kaz)*2.05,-.05),vec2(.24,1.05),.10);
  c+=K*(lamp*4.4+big*.55+strip*2.2+rim*1.7);
  o=vec4(min(c,vec3(8.)),1); } `

// head: face mesh with filled eyes, two outer rings for the hair, a guess of the body; normal, height towards the viewer, cover: 2 face, 2..1 hair, 1..0 margin
const VS_GEO = `layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float depth; out vec4 v; out float z;
void main(){ v=b; z=-a.z*depth; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., clamp(a.z*depth*.4,-.98,.98), 1);} `
const FS_GEO = `in vec4 v; in float z; out vec4 o; void main(){ vec3 n=normalize(v.xyz+vec3(0,0,1e-4)); o=vec4(n.xy, z, v.w); } `

// ---------------------------------------------------------------- the face: the picture with the emotion turned up
const VS_FACE = LAMP + `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); lamp(); } `
const FS_FACE = LIT + `in vec2 uv; out vec4 o; uniform sampler2D cam, geo, noiseT, room; uniform vec2 size; uniform float time;
uniform vec4 fO, fA, fL;      // ox oy S chin | ex ey wl wr | the lips of the picture: up low cornerLeft cornerRight
uniform vec4 mT, mU;          // the mouth to show: width up low power | corners down, fat lip, tremble, cave
uniform vec4 hd;              // head: shift, stretch
uniform vec4 bR, bL, bA;      // brows: inner xy, outer xy | inner up, outer down, furrow, squeeze of the eyes
uniform vec4 nS;              // nose xy, squash, cheeks
uniform vec4 eC[2], eS[2], eD[2], eB[2]; // eyes: middle, axis | in the picture: half-width up down margin | shown: the same, power of the curve | growth, seam, wet pool, glints
uniform vec4 cry;             // redness, crumpled chin, wet skin, show
vec4 lens(vec2 q){ // up and low lip of the output at this column, share of the half width, height of the corner
  float x=q.x, w=(x>0.?fA.w:fA.z)*mT.x, t=min(abs(x)/w,1.), c=(x>0.?fL.w:fL.z)+mU.x, m=pow(max(1.-t*t,0.),mT.w), tr=mU.z*(sin(q.x*41.+time*61.)+.7*sin(q.x*23.-time*47.))*(1.-t*t);
  return vec4(c+(mT.y-c)*pow(max(1.-t*t,0.),mix(1.,mT.w,.6))+tr*.4, c+(mT.z-c)*m+tr, t, m); }
vec2 headBack(vec2 q){ vec2 e=q-vec2(0,-.25); float g=1.-smoothstep(.42,1.12,length(e*vec2(.95,.82))); return q-(hd.xy+e*hd.zw)*g; }
vec2 lids(int i, vec2 q, out vec4 r){ // the lids slide and stretch like skin; r: inside the opening, distance to its edge, place inside
  r=vec4(0.,-1.,0.,0.); vec2 a=eC[i].zw, b=vec2(-a.y,a.x), d=q-eC[i].xy; float u=dot(d,a), v=dot(d,b); if(u*u+v*v>.12) return q;
  vec4 s=eS[i], k=eD[i]; float x=u/k.x, f0=max(1.-x*x,0.), fd=pow(max(f0,1e-5),k.w), up=-k.y*fd, lo=k.z*fd;
  float us=u*mix(1.,s.x/k.x,exp(-(u*u+v*v)*36.)), xs=us/s.x, fs=max(1.-xs*xs,0.), mg=s.w*pow(fs,.35), su=-(s.y*fs+mg), sl=s.z*fs+mg, vs=v;
  float g=k.w*pow(max(f0,.03),k.w-1.)*2.*abs(x)/k.x, e=min((v-up)/sqrt(1.+g*g*k.y*k.y),(lo-v)/sqrt(1.+g*g*k.z*k.z)); if(f0<=0.) e=-length(vec2((abs(x)-1.)*k.x,v))-.001;
  float xw=x*.70, fw=max(1.-xw*xw,0.); fw=fw*fw*fw*1.25;
  if(v<up){ float B=-(max(s.y,k.y)+.125), t=clamp((v-up)/(B-up),0.,1.); vs=v+mix(su-up,(k.y-s.y)*min(fw,1.),smoothstep(.0,.30*(.12+.88*f0),t))*(1.-t)*(1.-t)*(1.+2.*t); }
  else if(v>lo){ float B=max(s.z,k.z)+.11, t=clamp((v-lo)/(B-lo),0.,1.); vs=v+mix(sl-lo,(s.z-k.z)*min(fw,1.),smoothstep(.0,.30*(.12+.88*f0),t))*(1.-t)*(1.-t)*(1.+2.*t); }
  else vs=mix(su,sl,(v-up)/max(lo-up,1e-4));
  float ins=smoothstep(-.9,.9,e*fO.z)*smoothstep(.004,.014,lo-up); r=vec4(ins,e,x,(v-.5*(up+lo))/max(.5*(lo-up),.002)); return eC[i].xy+a*us+b*vs; }
vec2 warp(vec2 q, out vec4 r0, out vec4 r1){
  // brows: the inner ends go up, the outer halves hang
  for(int n=0;n<2;n++){ vec4 b=n==0?bR:bL; vec2 d=q-b.xy-vec2(0,-.55*bA.x); float g=exp(-d.x*d.x/.0068-d.y*d.y/(d.y<0.?.016:.0034)); q.y+=bA.x*g; q.x+=(n==0?-1.:1.)*bA.z*.020*g;
    d=q-b.zw; g=exp(-d.x*d.x/.0060-d.y*d.y/(d.y<0.?.014:.0040)); q.y-=bA.y*g; }
  // eyes grow
  for(int n=0;n<2;n++){ vec2 d=q-eC[n].xy; float w=dot(d,d), g=exp(-w*w/.00052); q-=d*eB[n].x*g; }
  q=lids(0,q,r0); q=lids(1,q,r1);
  // sniffing nose
  { vec2 e=q-nS.xy-vec2(0,-.045*nS.z); float g=exp(-dot(e*vec2(1.,.85),e*vec2(1.,.85))/.0070); q.x-=e.x*.34*nS.z*g; q.y+=(e.y*.45+.042)*nS.z*g; }
  // cheeks: soft balls under the squeezed eyes
  for(int n=0;n<2;n++){ float w=n==0?-fA.z:fA.w; vec2 e=q-vec2(w*2.05,-.10); float g=exp(-dot(e,e)/.0135); q-=e*.30*nS.w*g; q.y+=.018*nS.w*g; }
  // mouth and jaw
  float s=q.x>0.?1.:-1., w=s>0.?fA.w:fA.z, wo=w*mT.x, a=abs(q.x), cs=s>0.?fL.w:fL.z; vec4 l=lens(q); float t2=l.z*l.z;
  float out1=max(max(l.x-q.y,q.y-l.y),0.), gy=1.-(q.y<l.x?smoothstep(.02,.125,out1):smoothstep(.03,.21,out1)), xs=a<wo?mix(a,a/mT.x,gy):a+(w-wo)*(1.-smoothstep(wo,wo+.24,a))*gy;
  float su=mix(fL.x,cs,t2), sl=mix(fL.y,cs,t2), hx=1.-smoothstep(wo,wo*2.2,a), y=q.y;
  if(q.y<l.x){ float d=l.x-q.y; y=q.y+(su-l.x)*(1.-smoothstep(.012,.150,d))*hx; }
  else if(q.y>l.y){ float d=q.y-l.y, fat=d*mU.y*exp(-d*d/.0030)*hx*l.w, jaw=(fL.y-mT.z)*(1.-smoothstep(.25,.58,a)), lip=(sl-l.y)*hx, sh=mix(lip,jaw,smoothstep(0.,.24,d)); y=q.y-fat+sh*(1.-smoothstep(fO.w*.80,fO.w+.30,d)); }
  else y=mix(su,sl,(q.y-l.x)/max(l.y-l.x,1e-4));
  return vec2(s*xs,y); }
float relief(vec2 q){ // height of the folds in face units
  float h=0., sq=bA.w; vec4 l=lens(q);
  // chin: the skin over the trembling muscle looks like a peach stone
  { vec2 e=q-vec2(0.,mix(mT.z,fO.w,.56)); float g=exp(-e.x*e.x/.0070-e.y*e.y/.0034); vec4 n=textureLod(noiseT,q*vec2(1.7,1.5)+vec2(0.,mU.z*.5*sin(time*50.)),2.6); h+=cry.y*g*.62*(.022-.019*exp(-pow((n.r-.5)*4.6,2.))-.007*exp(-pow((n.g-.5)*4.6,2.))); }
  // lower lip rolled out
  { float d=q.y-l.y; h+=mU.y*.034*exp(-pow((d-.024)/.022,2.))*l.w; h-=mU.y*.020*exp(-pow((d-.066)/.020,2.))*l.w; }
  for(int n=0;n<2;n++){ float w=n==0?fA.z:fA.w, s=n==0?-1.:1.; vec2 p=vec2(q.x*s/w*.115,q.y), e;
    float v=clamp((p.y+.175)/.27,0.,1.), d=(p.x-max(mT.x-1.,0.)*.10*v-(.072+.105*pow(v,.62)))*.8; h+=min(nS.w*.8+cry.y*.25,1.1)*sin(v*3.1416)*(-.013*exp(-d*d/.00024)+.012*exp(-pow((d-.028)/.024,2.))); // fold from the nose to the corner of the mouth
    e=vec2(p.x-.115*2.05,p.y+.11); h+=nS.w*.040*exp(-dot(e,e)/.0070);
    // eyes pressed shut: a roll above and below, fans of short folds at the outer corners
    vec2 c=eC[n].xy, z=vec2(dot(q-c,eC[n].zw),dot(q-c,vec2(-eC[n].w,eC[n].z))); float wx=eD[n].x, o=z.x*s/wx; h+=sq*(.016*exp(-pow((z.y-.040)/.020,2.))+.012*exp(-pow((z.y+.046)/.024,2.)))*exp(-o*o*.8);
    float f=z.y/max(o*wx+.01,.02), far=smoothstep(.85,1.15,o)*(1.-smoothstep(1.15,1.6,o)); h-=sq*.0045*far*(exp(-pow((f-.02)/.05,2.))+exp(-pow((f-.34)/.06,2.))+exp(-pow((f+.30)/.06,2.)));
    vec4 b=n==0?bR:bL; e=q-b.xy-vec2(0,-bA.x-.045); h+=bA.x*.10*sin((e.y+e.x*e.x*2.)*175.)*exp(-e.x*e.x/.0060-pow((e.y+.03)/.045,2.)); } // the forehead folds over the inner brows
  { float m=(bR.x+bL.x)*.5; vec2 e=q-vec2(m,(bR.y+bL.y)*.5+.015-bA.x*.5); h-=bA.z*.010*(exp(-pow((abs(e.x)-.018)/.0070,2.)))*exp(-e.y*e.y/.0012); }
  { vec2 e=q-nS.xy-vec2(0,-.06*nS.z); h+=max(nS.z,0.)*(.0030*sin(e.y*150.+e.x*e.x*900.)*exp(-(e.x*e.x/.0010+pow(e.y+.085,2.)/.0010))+.026*exp(-dot(e,e)/.0040)); }
  return h; }
vec3 inside(vec2 q, vec4 l, vec3 K){ // the wailing mouth: throat, uvula, tongue, upper teeth, threads of saliva
  float H=max(mT.z-mT.y,.001), v=(q.y-mT.y)/H, x=q.x/((q.x>0.?fA.w:fA.z)*mT.x), op=smoothstep(.04,.13,H), dU=q.y-l.x, dL=l.y-q.y; vec2 Ls=sun.xy;
  vec3 A=amb*.9+K*.22; float r=length(vec2(x*.95,(v-.40)*1.75)); vec3 c=(A*vec3(.33,.055,.050)+K*vec3(.10,.012,.010))*smoothstep(.12,.95,r)*(.35+.9*smoothstep(.1,.8,v)); // walls glow red, the throat is black
  float hang=.40+.035*sin(time*38.), ux=(x-.035*sin(time*57.)*smoothstep(.12,.4,v))/mix(.10,.125,smoothstep(.2,.36,v)); // uvula
  { float k=max(1.-ux*ux-pow(max(v-hang+.07,0.)/.075,2.),0.)*step(.05,v); float z=sqrt(k); vec3 n=normalize(vec3(ux,max(v-hang+.07,0.)*8.,z+.2)); vec3 u=vec3(.55,.12,.105)*(A*.75+K*max(dot(n,sun.xyz)*.7+.3,0.)*.55)*smoothstep(.02,.30,v+.05); u+=K*.35*pow(max(dot(n,normalize(sun.xyz+vec3(0,0,1))),0.),40.); c=mix(c,u,smoothstep(0.,.25,k)*op); }
  // tongue: two soft hills with a groove, shakes with the voice
  { float wob=.03*sin(time*43.+x*5.)*op, tw=1.-pow(abs(x)/.74,2.6), top=mix(1.,.60-.06*cos(x*4.)+wob,sqrt(max(tw,0.))), d=(v-top)*H; if(tw>0.){ float g=smoothstep(-.001,.004,d), y=clamp(d/.050,0.,1.); vec3 n=normalize(vec3(x*.75-sign(x)*.55*exp(-abs(x)*11.),-(1.-y)*1.1+.15*y,.75)); float tx=textureLod(noiseT,q*13.,1.).r;
      vec3 t=vec3(.62,.150,.140)*(A*.85+K*max(dot(n,sun.xyz)*.75+.25,0.)*1.0)*(.82+.36*tx)*mix(.40,1.,smoothstep(-.02,.09,d+.02)); t+=K*(.55*pow(max(dot(n,normalize(sun.xyz+vec3(0,0,1.))),0.),34.)*(.4+1.2*tx)); c=mix(c,t,g*op); } }
  // upper teeth
  { float ed=.030*(1.-.45*x*x), z=x*4.6, id=floor(z), f=fract(z)-.5; float lo=dU-ed+.006*pow(abs(f)*2.,4.); float k=(1.-smoothstep(-.0022,.0012,lo))*smoothstep(.97,.84,abs(x)); vec3 n=normalize(vec3(f*1.0+x*.7,(dU/ed-.5)*.5,1.)); vec3 t=vec3(.80,.74,.63)*(A*.75+K*max(dot(n,sun.xyz)*.7+.3,0.)*.85)*(1.-.62*exp(-pow((abs(f)-.5)/.055,2.)))*mix(.62,1.,smoothstep(0.,ed*.6,dU))*(1.-.45*x*x); t+=K*.5*pow(max(dot(n,normalize(sun.xyz+vec3(0,0,1.))),0.),60.); c=mix(c,t,k*op); }
  // threads of saliva between the lips
  for(int n=0;n<3;n++){ float s=n==0?-.60:n==1?.56:.70, px=(x-s-.02*sin(time*21.+float(n)*2.)+.05*(v-.5)*float(n-1))*fA.w*mT.x*fO.z, th=mix(1.6,.9,sin(clamp(v,0.,1.)*3.1416))*(fO.z/900.+.35); c+=(K*.42+A*.3)*exp(-px*px/(th*th))*smoothstep(.09,.14,H)*(.55+.45*sin(v*19.+float(n)*3.)); }
  float sh=min(dU,dL); return c*mix(.42,1.,smoothstep(0.,.016,dU))*mix(.55,1.,smoothstep(0.,.012,dL)); }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, b=min(P,size-P)/min(size.x,size.y); float S=fO.z, edge=(1.-exp(-b.x/.05))*(1.-exp(-b.y/.05)); vec2 d0=(P-fO.xy)/S, ex=fA.xy, ey=vec2(-ex.y,ex.x), q0=vec2(dot(d0,ex),dot(d0,ey));
  float far=1.-smoothstep(.80,1.12,length(q0-vec2(0,-.22))); edge*=far;
  if(edge<.004){ o=vec4(texture(cam,uv).rgb,1.); return; }
  vec2 q=mix(q0,headBack(q0),edge); vec4 r0, r1; vec2 s=mix(q,warp(q,r0,r1),edge), Q=fO.xy+(ex*s.x+ey*s.y)*S; vec3 c=lin(texture(cam,vec2(Q.x/size.x,1.-Q.y/size.y)).rgb), K=key.rgb;
  vec4 g4=texture(geo,uv); float cover=smoothstep(1.45,1.95,g4.a);
  // folds lit by the key light of the scene
  float e=1.6/S, h=relief(q); vec2 g=vec2(relief(q+vec2(e,0))-h,relief(q+vec2(0,e))-h)/e; g/=1.+length(g)*.5; vec2 Lf=vec2(dot(sun.xy,ex),dot(sun.xy,ey)); vec3 n=normalize(vec3(-g,1.));
  float d=(dot(n.xy,Lf)+n.z*sun.z)/sun.z, sh=mix(1.,clamp(d,.12,1.85),.85)*exp(min(h,0.)*22.); vec3 dark=pow(vec3(max(sh,.02)),vec3(.80,1.06,1.12)); vec4 l=lens(q); float in1=min(q.y-l.x,l.y-q.y), hole=smoothstep(-1.,1.,in1*S)*smoothstep(.0,.006,l.y-l.x)*mU.w*edge;
  float ins=max(r0.x,r1.x); c*=mix(vec3(1),dark,edge*(1.-ins)*(1.-hole));
  // a face that has cried: red nose, lids and cheeks
  { float red=0.; vec2 z=q-nS.xy; red+=exp(-dot(z,z)/.0050); for(int n=0;n<2;n++){ z=q-eC[n].xy-vec2(0,.015); red+=.75*exp(-dot(z,z)/.0120); z=q-vec2(n==0?-fA.z:fA.w,0.)*2.1-vec2(0,-.10); red+=.60*exp(-dot(z,z)/.0110); }
    red=min(red,1.)*cry.x*edge*(1.-ins)*(1.-hole); float L=lum(c); c=mix(c,vec3(L)*vec3(1.75,.70,.68)+c*vec3(.18,0.,0.),red*.52); }
  // wet eyes: a pool on the lower lid, trembling lamps in the film
  for(int i=0;i<2;i++){ vec4 r=i==0?r0:r1; if(r.x<=0.) continue; vec4 B=eB[i]; float wy=r.w, tr=sin(time*52.+float(i)*2.)*.5+sin(time*71.+1.)*.5;
    float sA=smoothstep(0.,.020,r.y); c*=mix(1.,.45+.55*sA,B.w*r.x); // shade of the lids
    c=mix(c,c*1.18+K*.012,B.w*r.x);
    float top=1.-B.z*.62+.05*sin(r.z*7.+time*19.)*B.z, pool=smoothstep(top-.05,top+.03,wy)*step(.01,B.z); vec3 wa=c*1.25+K*.05; wa+=K*(.85*exp(-pow((wy-top)/.055,2.))*smoothstep(1.,.3,abs(r.z-.25*sign(sun.x+.01)))+.10*exp(-pow((wy-.90)/.06,2.))); c=mix(c,wa,pool*r.x*min(B.z*4.,1.));
    vec2 p=vec2(r.z*eD[i].x/.085,(r.y>0.?wy:0.)*(eD[i].y+eD[i].z)*.5/.085); vec2 at=vec2(sign(sun.x+.01)*.20,-.30)+vec2(tr,-tr)*.022; vec2 z=(p-at)/vec2(.155,.185)/(1.+.10*tr); float sq=length(max(abs(z)-.55,0.))/.45, g1=1.-smoothstep(.55,1.15,sq);
    z=(p-vec2(-at.x*1.15,.30-tr*.03))/vec2(.095,.075); float g2=exp(-dot(z,z)*1.6); z=(p-vec2(-at.x*.9,-.12+tr*.02))/.045; float g3=exp(-dot(z,z)); c+=(K*1.9+.12)*(g1*.95+g2*.62+g3*.5)*B.w*r.x*smoothstep(.0,.006,r.y); }
  for(int i=0;i<2;i++){ vec4 r=i==0?r0:r1; float o1=max(-r.y,0.); vec2 z=q-eC[i].xy; float v=dot(z,vec2(-eC[i].w,eC[i].z)); c*=1.-eB[i].y*edge*.80*exp(-pow((v-eD[i].z*max(1.-r.z*r.z,0.))/.0075,2.))*smoothstep(1.05,.85,abs(r.z))*step(-.4,r.y); } // the seam of the closed lids
  if(hole>0.) c=mix(c,inside(q,l,K),hole);
  // wet skin shines
  { vec3 N=normalize(vec3(g4.xy*.85-g*.6,.35+sqrt(max(0.,1.-dot(g4.xy,g4.xy))))); vec4 nz=textureLod(noiseT,q*vec2(3.1,1.3)+vec2(0.,-time*.06),1.); N=normalize(N+vec3(nz.rg-.5,0.)*.35); vec3 R=reflect(vec3(0,0,-1),N), hv=normalize(R+vec3(0,0,1.02)); vec3 m=textureLod(room,hv.xy*.5+.5,2.6).rgb; float w=cry.z*cover*edge*(1.-ins)*(1.-hole); c=c*(1.-.14*w)+m*(.030+.4*pow(1.-max(N.z,0.),4.))*w*(.45+.35*smoothstep(.2,.8,nz.b))*clamp(lum(c)*9.,.06,1.); }
  c=sqrt(max(c,0.)); o=vec4(cry.w<1.?mix(texture(cam,uv).rgb,c,cry.w):c,1.); } `

// ---------------------------------------------------------------- hoses and streams: merged blobs. a: two ends, b: radii, texture along the flow, share
const VS_BLOB = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec2 c; uniform vec2 size; out vec2 q; flat out vec4 vb; flat out vec2 vc; flat out float L;
void main(){ vec2 e=a.zw-a.xy; L=max(length(e),.01); vec2 x=e/L, y=vec2(-x.y,x.x), k=vec2(gl_VertexID&1,gl_VertexID>>1); float R=max(b.x,b.y)*1.7+1.5; q=vec2(mix(-R,L+R,k.x),mix(-R,R,k.y)); vb=b; vc=c;
  vec2 p=a.xy+x*q.x+y*q.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_BLOB = `in vec2 q; flat in vec4 vb; flat in vec2 vc; flat in float L; uniform sampler2D noiseT; out vec4 o; // vc: share, flat film on the skin
void main(){ float h=clamp(q.x/L,0.,1.), r=mix(vb.x,vb.y,h)*1.7+.01; vec2 d=vec2(q.x-h*L,q.y)/r; bool chain=vb.z>-.5; float k=max(1.-dot(d,d),0.); k*=k*vc.x; if(chain){ float c=max(1.-q.y*q.y/(r*r),0.), s=sqrt(c), x0=clamp(-q.x/r,-s,s), x1=clamp((L-q.x)/r,-s,s); k=.9375*vc.x*((c*c*x1-.6667*c*x1*x1*x1+.2*x1*x1*x1*x1*x1)-(c*c*x0-.6667*c*x0*x0*x0+.2*x0*x0*x0*x0*x0)); } // a drop drawn along the link: chains meet without beads at any angle
  float u=mix(vb.z,vb.w,h), n=textureLod(noiseT,vec2(u,q.y/r*.13+u*.37),0.).r+.7*textureLod(noiseT,vec2(u*2.3+.4,q.y/r*.30),0.).g; k*=mix(1.,.05+1.15*n,chain?vc.y<.5?1.:.45:0.); // ropes run along the hose
  o=vec4(k,k*r*.01,k*vc.y,0.); } `

// ---------------------------------------------------------------- the rubber duck. A tile with two halves: the part above the water and the part under it
const VS_DUCK = LAMP + `layout(location=0) in vec3 a; layout(location=1) in vec3 b; layout(location=2) in vec3 c; uniform mat3 body, head; uniform vec4 form, plane; uniform float wetHalf; // form: beak, squash, - , pitch | plane: the water seen from the duck
out vec3 N, M, V; out vec2 info; out float dry; flat out float kind;
void main(){ vec3 p=a, n=b; kind=c.z; info=c.xy;
  if(kind>.5){ float t=kind<1.5?form.x*.35:-form.x*.65, co=cos(t), si=sin(t); p.xy-=vec2(.40,.425); p.xy=vec2(p.x*co-p.y*si,p.x*si+p.y*co); n.xy=vec2(n.x*co-n.y*si,n.x*si+n.y*co); p.xy+=vec2(.40,.425); }
  const vec3 piv=vec3(.16,.22,0.); float w=c.y; p=mix(p,head*(p-piv)+piv,w); n=normalize(mix(n,head*n,w));
  p.y*=form.y; p.xz/=sqrt(form.y); p=body*p; n=body*n; dry=p.y-(plane.x+plane.y*p.x+plane.z*p.z); M=a;
  float co=cos(form.w), si=sin(form.w); p.yz=vec2(p.y*co-p.z*si,p.y*si+p.z*co); n.yz=vec2(n.y*co-n.z*si,n.y*si+n.z*co); // the camera looks a little from above
  N=vec3(n.x,-n.y,n.z); V=p; vec2 s=(p.xy-vec2(0.,.17))*4./(4.-p.z)/.80; lamp();
  gl_Position=vec4(clamp(s.x,-1.,1.)*.5+(wetHalf>.5?.5:-.5), s.y, -p.z*.5, 1.); } `
const FS_DUCK = LIT + `in vec3 N, M, V; in vec2 info; in float dry; flat in float kind; uniform sampler2D room, noiseT; uniform vec4 gaze; uniform float wetHalf; out vec4 o; // gaze: pupils along, up, lids, -
vec3 mirror(vec3 R,float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
void main(){ if((dry<0.)!=(wetHalf>.5)||N.z<-.02) discard; // never the inside of the hull
  vec3 n=normalize(N), K=key.rgb, W=vec3(.3,.59,.11), K1=mix(vec3(lum(K)),K,.55), A=mix(vec3(lum(amb)),amb,.6)+K1*.07; float ao=info.x; vec3 alb=vec3(.98,.60,.022), deep=vec3(.95,.27,.004); float coat=1.;
  if(kind>.5){ alb=vec3(.93,.20,.018); deep=vec3(.75,.05,.004); float m=(M.y-.425); alb*=mix(1.,.25,exp(-m*m/.00006)*smoothstep(.40,.46,M.x)); }
  else { vec3 d=normalize(M-vec3(.20,.475,0.)); float s=d.z>0.?1.:-1.; vec3 c=normalize(vec3(.80,.27,s*.60)), rt=normalize(cross(vec3(0,1,0),c)), up=cross(c,rt); vec2 e=vec2(dot(d,rt)*s,dot(d,up))/vec2(.230,.300); float r=length(e), aa=fwidth(r)+.02; // painted eyes
    if(dot(d,c)>.6 && r<1.3){ float in0=1.-smoothstep(1.-aa,1.,r); vec2 g=e-vec2(gaze.x*s,gaze.y); float pr=length(g)/.60; vec3 ey=mix(vec3(.93),vec3(.006,.005,.008),1.-smoothstep(1.-aa*1.6,1.,pr)); float gl=length(g-vec2(-.20*s,.24))/.17; ey=mix(ey,vec3(1.3),1.-smoothstep(.75,1.,gl)); alb=mix(alb,ey,in0); deep=mix(deep,ey*.6,in0);
      float lid=e.y-(1.-gaze.z*2.); float k=smoothstep(-.05,.05,lid)*(1.-smoothstep(1.06,1.14,r)); alb=mix(alb,vec3(.93,.50,.012),k); deep=mix(deep,vec3(.95,.27,.004),k); alb*=1.-.55*exp(-lid*lid/.004)*step(r,1.05)*step(.02,gaze.z); } }
  float nl=dot(n,sun.xyz), w1=max((nl+.45)/1.45,0.), up=.5-.5*n.y; vec3 occ=pow(vec3(ao),vec3(.7,1.,1.3));
  vec3 c=mix(deep,alb,smoothstep(.0,.75,w1))*(K1*w1*w1*1.55)*occ+mix(deep,alb,.6)*A*(.45+.75*up)*occ; c+=deep*K1*.10*pow(1.-max(n.z,0.),2.)*(1.-.5*up); // light goes through the thin vinyl at the edges
  c+=alb*vec3(.55,1.,.95)*K1*.16*smoothstep(.30,.0,dry)*smoothstep(.2,-.6,-n.y)*(.4+1.2*textureLod(noiseT,V.xz*1.7+V.y*.4+gaze.w,1.).r); // the water throws light from below
  vec3 R=reflect(vec3(0,0,-1),n); float F=.045+.70*pow(1.-max(n.z,0.),4.5); vec3 m=mirror(R,.9), m2=mirror(R,3.6); c=c*(1.-F*.7)+(m*.85+m2*.25)*F*mix(.35,1.,ao); c+=K*smoothstep(1.7,3.3,lum(m)/max(lum(K),.01))*.42;
  if(wetHalf<.5) c*=1.-.22*smoothstep(.055,.0,dry); // the wet belt
  c=mix(c,.70+.30*(1.-exp(-(c-.70)/.30)),step(.70,c)); o=vec4(sqrt(max(c,0.)),1.); } `

// ---------------------------------------------------------------- the picture
const FS_COMP = LIT + `in vec2 uv; out vec4 o;
uniform sampler2D face, env, geo, sim, wet, duck, noiseT, room; uniform vec2 size; uniform float time;
uniform vec4 cm;   // the point the camera looks at, distance, S
uniform vec4 wt;   // level of the flood under the camera in pixels, flood on, caustics, show
uniform vec4 gr;   // wave grid: scale x, scale z, near, far
uniform vec4 dk;   // duck: middle of the tile, half its size, on
uniform vec4 dw;   // duck: depth, water line in pixels, strength of the shadow, blur
uniform vec4 vx;   // whirlpool: x in the plane of the head, strength, phase, depth z
uniform vec4 fO, fA; uniform vec2 gate; // gate: hoses on, water on the skin
vec2 toUv(vec2 p){ return vec2(p.x/size.x,1.-p.y/size.y); }
vec3 seen(vec2 p){ p=size-abs(size-abs(p)); return lin(textureLod(face,toUv(p),0.).rgb); }
vec3 mirror(vec3 R,float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
vec4 wave(vec2 w){ return texture(sim,vec2(w.x*gr.x+.5,(w.y+gr.z)*gr.y)); }                  // height, slopes, foam
float lineY(float sx,float z){ float k=(cm.z+z)/cm.z; return cm.y+(wt.x-wave(vec2((sx-cm.x)/cm.w*k,z)).x*cm.w)/k; } // where the water stands on something at this depth
float web(vec2 p){ float a=textureLod(noiseT,p+time*vec2(.050,.034),0.).r, b=textureLod(noiseT,p*1.17+vec2(.37,.71)-time*vec2(.041,.052),0.).g, c=textureLod(noiseT,p*.83+vec2(.11,.23)+time*vec2(-.036,.047),0.).b; float e=1.-min(abs(a-b),abs(b-c))*5.; return pow(max(e,0.),4.)*.8; } // net of light under the waves
vec3 through(vec3 c,float len,float deep){ vec3 L=amb*.75+key.rgb*.30; return mix(c,vec3(lum(c)),.22*(1.-exp(-len)))*exp(-vec3(.42,.100,.075)*len)+L*vec3(.10,.35,.43)*(1.-exp(-len*.42))*exp(-max(deep,0.)*.5); } // clear water: it takes the red first
float blob(vec2 u,out vec4 w){ w=texture(wet,u); float s=min(w.r,1.), m=1.7*sqrt(max(1.-sqrt(s),0.)), rad=w.g/max(w.r,.02)*100.; return rad*(m<1.?sqrt(1.-m*m):0.)+rad*.55*log(max(w.r,1.)); }
vec4 duckAt(vec2 p,float half_,float l){ vec2 q=(p-dk.xy)/dk.z; if(max(abs(q.x),abs(q.y))>.985||dk.w<.5) return vec4(0); return textureLod(duck,vec2(clamp(q.x,-.97,.97)*.25+.25+half_*.5,.5-.5*q.y),l); }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; float S=cm.w, D=cm.z, W0=wt.x; vec3 K=key.rgb; vec2 ey=vec2(-fA.y,fA.x);
  // hoses and streams bend everything behind them
  vec4 w0; vec2 P1=P; float cov=0., hgt=0.; vec3 Nw=vec3(0,0,1);
  if(gate.x>.5){ hgt=blob(uv,w0); if(w0.r>.05){ vec2 e=1.6/vec2(textureSize(wet,0)); vec4 t; vec2 g=vec2(blob(uv+vec2(e.x,0),t)-blob(uv-vec2(e.x,0),t),blob(uv-vec2(0,e.y),t)-blob(uv+vec2(0,e.y),t))/(2.*e*size); cov=smoothstep(.17,.34,w0.r); g*=mix(1.3,.62,w0.b/max(w0.r,.02)); Nw=normalize(vec3(-g,1.)); P1=P-Nw.xy*(hgt*.8+S*.016)*cov*(1.-.6*w0.b/max(w0.r,.02)); } }
  float film=w0.b/max(w0.r,.02); if(gate.x<.5) film=0.;
  vec2 u1=toUv(P1), e4=vec2(8.,8.)/size; vec4 g4=.25*(texture(geo,u1+e4)+texture(geo,u1-e4)+texture(geo,u1+vec2(e4.x,-e4.y))+texture(geo,u1+vec2(-e4.x,e4.y))); float cover=smoothstep(.1,1.,g4.a), zh=mix(gr.w,-g4.z,cover); vec3 c=vec3(0); float X1=(P1.x-cm.x)/S;
  bool flood=wt.y>.5; zh=min(zh,gate.y); float yC=1e6, yF=1e6; if(flood){ yC=lineY(P1.x,zh); yF=lineY(P1.x,-gr.z); }
  float dryA=0.;
  // duck shadow on the face behind it
  float shade=dk.w>.5?duckAt(P1+vec2(sun.x*.55,-.35)*S*.13,0.,4.6).a*dw.z*cover:0.;
  if(P1.y<max(yC,yF)+1.){ // the dry world
    vec3 a=seen(P1); a*=1.-.55*shade;
    if(flood){ float up=(yC-P1.y)/S; float lit=smoothstep(.02,.42,g4.y+.18)*exp(-max(up,0.)*6.5)*smoothstep(1.3,1.9,g4.a); vec2 cp=vec2(P1.x-fO.x,-(P1.y-yC)*1.35)/S; a+=a*K*web(cp*.85+.3)*lit*wt.z*3.4; a+=a*vec3(.0,.10,.09)*lit; // light thrown up from the waves
      a*=1.-.34*exp(-max(up,0.)/.012)*step(P1.y,yC+2.); }
    c=a; }
  if(flood && P1.y>yC-2.){
    vec3 b; float y=P1.y;
    if(y<yF+1.){ // the surface between the head and the glass
      float dy=max(y-cm.y,S*.05), z=clamp(D*(W0/dy-1.),-gr.z,zh), X; vec4 w; for(int i=0;i<2;i++){ X=X1*(D+z)/D; w=wave(vec2(X,z)); z=clamp(D*((W0-w.x*S)/dy-1.),-gr.z,zh+.02); }
      vec2 q=vec2(X,z); vec2 r1=textureLod(noiseT,q*vec2(.42,.60)+time*vec2(.030,-.050),1.).rg-.5, r2=textureLod(noiseT,q*vec2(1.05,1.45)-time*vec2(.055,.075),1.).ba-.5; vec2 sl=w.yz+r1*.20+r2*.13;
      vec3 n=normalize(vec3(-sl.x,1.,-sl.y)), I=normalize(vec3(X,-W0/S,D+z)); if(dot(n,I)>-.03) n=normalize(n-I*(dot(n,I)+.03)); // x right, y up, z away
      vec3 R=reflect(I,n), Tr=refract(I,n,.752); float fr=.02+.98*pow(1.-max(-dot(I,n),0.),5.);
      // mirror: the head stands in the water, behind it - the scene
      float up=max(R.y,.02), t=max(.02-z,0.)/max(R.z,.12); vec3 hp=vec3(X+R.x*t,-W0/S+R.y*t,0.); vec2 hs=cm.xy+vec2(hp.x,-hp.y)*S; vec4 hg=texture(geo,toUv(hs)); float hc=smoothstep(.3,1.,hg.a)*step(z,.0); vec3 rs=mirror(vec3(R.x,-R.y,-R.z),1.6); vec2 bs=clamp(vec2(.5)+vec2(R.x*.55,R.y*.62-.05),.02,.98); rs=mix(rs,lin(textureLod(env,bs,2.).rgb)*1.25,.55); rs=mix(rs,seen(hs),hc);
      if(dk.w>.5 && z<dw.x){ vec2 dp=vec2(P1.x+sl.x*S*.16,2.*dw.y-P1.y-sl.y*S*.10); vec4 dd=duckAt(dp,0.,1.5); rs=mix(rs,lin(dd.rgb/max(dd.a,.01)),dd.a); }
      // looking into the water
      float t2=clamp((zh-z)/max(Tr.z,.2),0.,.85); vec2 dp=vec2(X+Tr.x*t2,W0/S-Tr.y*t2)*S*D/(D+min(zh,z+Tr.z*t2)); vec2 pb=cm.xy+dp; pb=mix(P1,pb,vec2(.8,.55)); pb+=-sl*S*vec2(.07,.05); pb.y=min(pb.y,size.y*1.35);
      b=seen(pb); vec4 gb=texture(geo,toUv(pb)); float cs=web(vec2(X+Tr.x*t2,z+Tr.y*t2*.6)*.9)*wt.z; b+=b*K*cs*2.6*mix(.35,1.,smoothstep(.25,.95,gb.a)); b=through(b,t2*1.3+.05,-Tr.y*t2);
      if(dk.w>.5 && z<dw.x+.12){ vec4 dd=duckAt(P1-sl*S*vec2(.10,.07),1.,0.); b=mix(b,through(lin(dd.rgb),.35,.1),dd.a*.92); }
      b*=1.-.30*exp(-abs(P1.y-yC)/(S*.010));                                    // the dark line where the water meets the skin
      float sun2=pow(max(dot(R,normalize(vec3(sun.x*1.1,.42,.95))),0.),90.); b=mix(b,rs,clamp(fr,0.,.92))+K*sun2*1.6; 
      float fo=w.w*smoothstep(.30,.75,textureLod(noiseT,q*vec2(2.1,3.)+time*.03,0.).r*.6+textureLod(noiseT,q*vec2(5.,7.),0.).g*.5+w.w*.35); b=mix(b,(amb*.8+K*.75),clamp(fo,0.,.80)); 
      b+=K*.55*exp(-pow((P1.y-yC-S*.006)/(S*.0035),2.))*smoothstep(.45,.75,textureLod(noiseT,vec2(P1.x/S*1.3+time*.1,.3),1.).r+.12)*cover;  // bright bead of the meniscus
      c=mix(c,b,smoothstep(-1.2,1.2,y-yC)); }
    if(y>yF-2.){ // through the glass
      float dy=(y-yF)/S; vec4 wf=wave(vec2(X1*(D-gr.z)/D,-gr.z)); vec2 cp=vec2(X1,dy); vec2 wob=vec2(textureLod(noiseT,cp*vec2(.55,.8)+time*vec2(.04,.06),1.).r-.5,textureLod(noiseT,cp*vec2(.7,.6)-time*vec2(.05,.03),1.).g-.5); wob*=.034*(1.+3.*exp(-dy*9.));
      vec2 mid=vec2(fO.x,yF-S*.10); vec2 pb=mid+(P1-mid)/1.17+wob*S; float bub=0.; vec3 ad=vec3(0);
      if(vx.y>.01){ // the core of the whirlpool: a twisted rope of air
        float sp=vx.z, x0=vx.x+S*(.045*sin(dy*8.-sp*.8)+.02*sin(dy*17.-sp*1.3))*smoothstep(0.,.3,dy), r=S*vx.y*(.040+.210*exp(-dy*5.5))*(1.+.10*sin(dy*41.-sp*2.6)), v=(P1.x-x0)/r; if(abs(v)<1.6){ float av=abs(v), inn=1.-smoothstep(.97,1.03,av), as=asin(clamp(v,-1.,1.)); vec3 n=vec3(clamp(v,-1.,1.),.25*cos(dy*46.+as*1.6-sp*3.),0.); n.z=sqrt(max(1.-n.x*n.x,.02)); vec3 Rv=reflect(vec3(0,0,-1),normalize(n)); ad+=mirror(Rv,1.2)*(.12+.75*pow(av,4.))*inn+K*.55*inn*smoothstep(.86,1.,sin(dy*62.+as*2.-sp*4.))*.6; pb+=vec2(-v*r*1.7*inn,0.); c=mix(c,c,0.); bub=inn*smoothstep(.72,1.,av)*.65; } }
      b=seen(pb); vec4 gb=texture(geo,toUv(pb)); float gc=smoothstep(.25,.95,gb.a); float zb=mix(gr.w*.8,-gb.z,gc), cs=web(vec2(pb.x-fO.x,(pb.y-yF)*.8+gb.x*S*.1)/S*.92)*wt.z*exp(-dy*1.1); b*=1.-.30*duckAt(pb+vec2(0,-.05*S),0.,4.).a*dw.z; b+=b*K*cs*2.8*mix(.25,1.,gc)*(.55+.45*clamp(-gb.y+.4,0.,1.)); 
      b=through(b,gr.z+zb*.75,dy);
      float ray=pow(textureLod(noiseT,vec2((P1.x-cm.x)/S*.16+dy*.055*sign(sun.x+.01)+time*.012,.27+time*.02),2.).r,3.); b+=(amb*.4+K*.5)*vec3(.35,.80,.75)*ray*exp(-dy*2.2)*.30*wt.z;    // beams under the waves
      if(dk.w>.5){ vec4 dd=duckAt(P1+wob*S*1.3,1.,0.); b=mix(b,through(lin(dd.rgb),.42,dy),dd.a); dd=duckAt(P1+wob*S*1.3,0.,0.); b=mix(b,through(lin(dd.rgb),.42,dy),dd.a); dryA=1.; }
      b=b*(1.-bub)+ad; 
      float fo=wf.w*exp(-dy*8.); b+=(amb*.5+K*.5)*vec3(.8,1.,1.)*clamp(fo*.8,0.,1.)*smoothstep(.40,.85,textureLod(noiseT,cp*vec2(1.5,.8)-vec2(0.,time*.35),0.).r)*.5; // air driven under
      // edge of the surface on the glass: a thick lens of water
      float hw=S*.0085, tt=(y-yF)/hw; if(tt<2.4){ float a=clamp(tt,-1.,1.); vec3 n=normalize(vec3(-wf.y*.8,-(1.-max(tt,0.)/2.4)*1.5,.75)); vec3 Rr=reflect(vec3(0,0,-1),n); vec3 e=mirror(Rr,1.8)*.55+seen(P1+vec2(-wf.y*.05,-.10)*S)*.35; b=mix(b,e,(1.-smoothstep(1.2,2.4,tt))*.80); b*=1.-.35*exp(-pow((tt-2.2)/.7,2.)); }
      c=mix(c,b,smoothstep(-1.2,1.2,y-yF)); }
  }
  // the duck above the water
  if(dk.w>.5){ vec4 dd=duckAt(P1,0.,0.); float a=dd.a; if(flood) a*=1.-dryA*smoothstep(-1.,1.,P1.y-yF); c=c*(1.-a)+lin(dd.rgb/max(dd.a,.01))*a; }
  // clear water of the hoses: the world bent behind it, a dark rim, lamps and sky on the ropes
  if(cov>0.){ vec3 R=reflect(vec3(0,0,-1),Nw); float nz=Nw.z, F=.03+.80*pow(1.-nz,3.2); vec3 m=mirror(R,1.1), m2=mirror(R,3.4); float under=flood?smoothstep(-3.,3.,P.y-yC)*film:0.;
    vec3 a=c*(1.-mix(.30,.12,film)*smoothstep(.75,.25,nz)); a*=exp(-vec3(3.2,1.7,1.5)*hgt/S*(1.-film)); a=mix(a,m*1.05+m2*.2,clamp(F,0.,.85)*mix(.9,.55,film)); a+=K*smoothstep(1.4,3.,lum(m)/max(lum(K),.01))*mix(.95,.6,film);
    float white=smoothstep(.62,.95,textureLod(noiseT,P/S*2.6,1.).r+.18*w0.r)*(1.-film)*.16; float froth=(1.-film)*(1.-smoothstep(.004,.030,hgt/S))*(.35+.65*smoothstep(.35,.75,textureLod(noiseT,P/S*vec2(4.6,2.2)+vec2(0.,-time*2.),0.).g)); a=mix(a,amb+K*.85,max(white,froth*.55)); a=mix(a,a*1.10+amb*.07+K*.045,film); 
    c=mix(c,a,cov*(1.-under)); }
  c=c/(1.+max(lum(c)-.80,0.)*.55); c=sqrt(max(c,0.)); o=vec4(wt.w<1.?mix(textureLod(face,uv,0.).rgb,c,wt.w):c,1.); } `

// ---------------------------------------------------------------- small drops, bubbles. a: place, radius, alpha; b: movement, kind (0 drop, 1 bubble, 2 mist), seed
const VS_DROP = LAMP + `layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 z; flat out vec4 v; flat out float sd;
void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; v=vec4(a.zw,b.z,0.); sd=b.w; lamp(); vec2 p=z*(a.z+1.5); float l=length(b.xy); if(l>.1&&b.z<.5){ vec2 e=b.xy/l; float s=dot(p,e); p+=e*s*min(l/a.z*.55,2.6); } p+=a.xy; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_DROP = LIT + `in vec2 z; flat in vec4 v; flat in float sd; uniform sampler2D face, room; uniform vec2 size; out vec4 o;
vec3 mirror(vec3 R,float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
void main(){ float r=v.x, d=length(z)*(r+1.5), cov=1.-smoothstep(r-1.,r+1.,d); vec2 u=gl_FragCoord.xy/size; if(v.z>1.5){ float m=max(1.-dot(z,z),0.); o=vec4(sqrt(amb*.7+key.rgb*.55),1.)*m*m*v.y; return; }
  if(cov<.01) discard; vec2 w=z*(r+1.5)/max(r,1.); float zz=sqrt(max(1.-dot(w,w),0.)); vec3 N=normalize(vec3(w,zz+.05)), R=reflect(vec3(0,0,-1),N); vec3 m=mirror(R,2.);
  if(v.z>.5){ float rim=pow(1.-zz,2.2); vec3 c=m*(.10+.9*rim)+key.rgb*(.75*exp(-dot(w-vec2(sun.x*.8,-.42),w-vec2(sun.x*.8,-.42))*26.)+.30*exp(-dot(w-vec2(-sun.x*.6,.50),w-vec2(-sun.x*.6,.50))*18.)); float a=.10+.55*rim; o=vec4(sqrt(max(c,0.)),1.)*cov*v.y*clamp(a+lum(c),0.,1.); return; }
  vec3 c=lin(texture(face,u+vec2(-N.x,N.y)*r*2.2/size).rgb)*(.75+.6*max(N.y,0.))*(.6+.4*zz)+amb*.10+m*(.06+.55*pow(1.-zz,3.))+key.rgb*smoothstep(1.4,2.6,lum(m)/max(lum(key.rgb),.01))*1.1; float a=clamp(.22+.5*pow(1.-zz,2.)+lum(c)*.6,0.,.95); o=vec4(sqrt(max(c,0.)),1.)*a*cov*v.y; } `

// ---------------------------------------------------------------- the duck, a static mesh from a distance field. 1 = its length; x to the beak, y up
function duckMesh() {
  const ell = (x, y, z, a, b, c) => { const k = Math.sqrt((x / a) ** 2 + (y / b) ** 2 + (z / c) ** 2), g = Math.sqrt((x / a / a) ** 2 + (y / b / b) ** 2 + (z / c / c) ** 2); return k * (k - 1) / (g + 1e-6) }
  const smin = (a, b, k) => { const h = Math.max(k - Math.abs(a - b), 0) / k; return Math.min(a, b) - h * h * k * .25 }, smax = (a, b, k) => -smin(-a, -b, k)
  const HX = .20, HY = .475, HR = .240
  function trunk(x, y, z) {
    z = Math.abs(z)
    let d = ell(x + .01, y + .005, z, .44, .265, .325); d = smin(d, ell(x - .17, y - .05, z, .24, .24, .27), .10)                             // body and chest
    const c = Math.cos(.75), s = Math.sin(.75), tx = x + .42, ty = y - .16; d = smin(d, ell(tx * c - ty * s, tx * s + ty * c, z, .175, .075, .125), .13) // tail
    d = smax(d, -y - .205, .10)
    const wc = Math.cos(.35), ws = Math.sin(.35), wx = x + .10, wy = y - .045; d = smin(d, ell(wx * wc - wy * ws, wx * ws + wy * wc, z - .285, .245, .120, .075), .035)     // wing
    return d }
  const skull = (x, y, z) => smin(Math.sqrt((x - HX) ** 2 + (y - HY) ** 2 + z * z) - HR, ell(x - .20, y - .25, z, .16, .12, .16), .09)
  const plump = (x, y, z) => smin(trunk(x, y, z), skull(x, y, z), .085)
  const bill = (x, y, z, up) => { const t = x - .45, bend = up ? .10 * smooth(0, .20, t) * smooth(0, .2, t) * 1.0 : -.02, w = up ? .135 : .110, l = up ? .185 : .150, yy = y - .425 - (up ? .030 : -.030) - bend * .5 + (up ? .25 : -.20) * z * z * 2; return smax(ell(t, yy, z, l, up ? .046 : .036, w), up ? .425 - y - .004 : y - .425 - .000, .012) }
  const vertices = [], index = []
  function net(f, x0, y0, z0, x1, y1, z1, C, kind, ao) { // surface nets
    const nx = Math.ceil((x1 - x0) / C) + 1, ny = Math.ceil((y1 - y0) / C) + 1, nz = Math.ceil((z1 - z0) / C) + 1, F = new Float32Array(nx * ny * nz), id = new Int32Array(nx * ny * nz).fill(-1), at = (i, j, l) => (l * ny + j) * nx + i
    for (let l = 0; l < nz; l++) for (let j = 0; j < ny; j++) for (let i = 0; i < nx; i++) F[at(i, j, l)] = f(x0 + i * C, y0 + j * C, z0 + l * C)
    for (let l = 0; l < nz - 1; l++) for (let j = 0; j < ny - 1; j++) for (let i = 0; i < nx - 1; i++) {
      let sx = 0, sy = 0, sz = 0, n = 0
      for (let a = 0; a < 8; a++) for (let axis = 0; axis < 3; axis++) { if (a >> axis & 1) continue; const b = a | 1 << axis, fa = F[at(i + (a & 1), j + (a >> 1 & 1), l + (a >> 2))], fb = F[at(i + (b & 1), j + (b >> 1 & 1), l + (b >> 2))]; if (fa < 0 === fb < 0) continue
        const u = fa / (fa - fb); sx += (a & 1) + (axis === 0 ? u : 0); sy += (a >> 1 & 1) + (axis === 1 ? u : 0); sz += (a >> 2) + (axis === 2 ? u : 0); n++ }
      if (!n) continue
      const x = x0 + (i + sx / n) * C, y = y0 + (j + sy / n) * C, z = z0 + (l + sz / n) * C, e = .006
      let gx = f(x + e, y, z) - f(x - e, y, z), gy = f(x, y + e, z) - f(x, y - e, z), gz = f(x, y, z + e) - f(x, y, z - e); const m = Math.hypot(gx, gy, gz) || 1; gx /= m; gy /= m; gz /= m
      let occ = 0, w = .85; for (let k = 1; k <= 4; k++) { const h = .03 * k * k * .5 + .01; occ += Math.max(h - ao(x + gx * h, y + gy * h, z + gz * h), 0) / h * w * .32; w *= .75 }
      vertices.push(x, y, z, gx, gy, gz, clamp(1 - occ, .1, 1), kind ? 1 : smooth(.16, .34, y) * smooth(-.18, .04, x), kind); id[at(i, j, l)] = vertices.length / 9 - 1 }
    const quad = (a, b, c, d) => { if (Math.min(a, b, c, d) >= 0) index.push(a, b, c, a, c, d) }
    for (let l = 1; l < nz - 1; l++) for (let j = 1; j < ny - 1; j++) for (let i = 1; i < nx - 1; i++) { const s = F[at(i, j, l)] < 0
      if (s !== F[at(i + 1, j, l)] < 0) quad(id[at(i, j - 1, l - 1)], id[at(i, j, l - 1)], id[at(i, j, l)], id[at(i, j - 1, l)])
      if (s !== F[at(i, j + 1, l)] < 0) quad(id[at(i - 1, j, l - 1)], id[at(i, j, l - 1)], id[at(i, j, l)], id[at(i - 1, j, l)])
      if (s !== F[at(i, j, l + 1)] < 0) quad(id[at(i - 1, j - 1, l)], id[at(i, j - 1, l)], id[at(i, j, l)], id[at(i - 1, j, l)]) } }
  const all = (x, y, z) => Math.min(plump(x, y, z), bill(x, y, z, true), bill(x, y, z, false))
  net(plump, -.70, -.32, -.44, .56, .78, .44, .027, 0, all)
  net((x, y, z) => bill(x, y, z, true), .24, .38, -.17, .68, .58, .17, .0135, 1, all); net((x, y, z) => bill(x, y, z, false), .28, .34, -.15, .64, .46, .15, .0135, 2, all)
  return {vertices, index}
}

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
export async function create(gl, W, H, quality = 1) {
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('cry: no renderable half-float textures')
  const mesh = (await (await fetch('/data/triangles.json')).json()).flat(2)
  for (const ring of [...EYES, INNER]) for (let i = 1; i < ring.length - 1; i++) mesh.push(ring[0], ring[i], ring[i + 1])
  orient(mesh)
  const N = OVAL.length, all = mesh.slice(), meshTri = new Uint16Array(mesh) // plus two outer rings
  for (let i = 0; i < N; i++) { const j = (i + 1) % N, a = OVAL[i], b = OVAL[j], c = POINTS + i, d = POINTS + j, e = c + N, f = d + N; all.push(a, b, c, b, d, c, c, d, e, d, f, e) }
  const BODY = POINTS + N * 2, COLS = 6, ROWS = 4, BODY_Y = [.28, .60, .95, 2.4], BODY_W = [.30, .42, .95, 1.2] // neck, shoulders, chest: S from the middle of the face
  for (let y = 0; y < ROWS - 1; y++) for (let x = 0; x < COLS - 1; x++) { const a = BODY + y * COLS + x; all.push(a, a + 1, a + COLS, a + 1, a + COLS + 1, a + COLS) }
  const pCopy = program(gl, VS_FULL, FS_COPY), pEnv = program(gl, VS_FULL, FS_ENV), pLight = program(gl, VS_FULL, FS_LIGHT), pRoom = program(gl, VS_ROOM, FS_ROOM), pGeo = program(gl, VS_GEO, FS_GEO)
  const pFace = program(gl, VS_FACE, FS_FACE), pBlob = program(gl, VS_BLOB, FS_BLOB), pDuck = program(gl, VS_DUCK, FS_DUCK), pComp = program(gl, VS_FACE, FS_COMP), pDrop = program(gl, VS_DROP, FS_DROP)
  const long = Math.max(W, H), env = target(gl, Math.round(256 * W / long), Math.round(256 * H / long), gl.RGBA8, true), lightT = target(gl, 4, 1, gl.RGBA16F), room = target(gl, 256, 256, gl.RGBA16F, true)
  const geo = target(gl, Math.round(W / 4), Math.round(H / 4), gl.RGBA16F, false, true), faceT = target(gl, W, H, gl.RGBA8), wet = target(gl, Math.round(W / 2), Math.round(H / 2), gl.RGBA16F), duckT = target(gl, TILE * 2, TILE, gl.RGBA8, true), noiseT = noiseTexture(gl)
  const ms = gl.createFramebuffer(), msC = gl.createRenderbuffer(), msD = gl.createRenderbuffer() // the same tile with four samples per pixel
  gl.bindFramebuffer(gl.FRAMEBUFFER, ms)
  gl.bindRenderbuffer(gl.RENDERBUFFER, msC); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, 4, gl.RGBA8, TILE * 2, TILE); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.RENDERBUFFER, msC)
  gl.bindRenderbuffer(gl.RENDERBUFFER, msD); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, 4, gl.DEPTH_COMPONENT24, TILE * 2, TILE); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, msD)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('cry: multisampled framebuffer')
  const simT = gl.createTexture(), grid = new Float32Array(NX * NZ * 4)
  gl.bindTexture(gl.TEXTURE_2D, simT); gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA16F, NX, NZ)
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, a, b)
  const geoV = stream(gl, BODY + COLS * ROWS, [3, 4], false, all), blobV = stream(gl, MAX_SEG, [4, 4, 2], true), dropV = stream(gl, MAX_DROPS + MAX_BUB, [4, 4], true), empty = gl.createVertexArray()
  const dm = duckMesh(), duckV = stream(gl, dm.vertices.length / 9, [3, 3, 3], false, dm.index); duckV.data.set(dm.vertices); duckV.n = dm.vertices.length / 9; upload(gl, duckV); gl.bindVertexArray(null)
  const smp = gl.createSampler()
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)
  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }
  const tri = () => gl.drawArrays(gl.TRIANGLES, 0, 3)

  // ---------------------------------------------------------------- state
  const raw = new Float32Array(478 * 3), nrm = new Float32Array(POINTS * 3)
  const f = {has: false, S: 1, ex: 1, ey: 0, ox: 0, oy: 0, oz: 0, flip: 0}
  const world = {xc: W / 2, yc: 0, S: 1, x: 0, target: 0, chin: 0, mouth: 0} // slow: the flood does not shake with the head
  const eyes = [0, 1].map(i => ({i, side: i ? 1 : -1, c: [0, 0], ax: [1, 0], w: .1, U: .03, L: .02, at: [0, 0], was: [0, 0], vel: [0, 0], z: 0}))
  const nodes = new Float32Array(2 * STRANDS * NODES * F_NODE), head = new Int32Array(2 * STRANDS), drops = new Float32Array(MAX_DROPS * F_DROP), bubs = new Float32Array(MAX_BUB * 8)
  const hgt = new Float32Array(NX * NZ), vel = new Float32Array(NX * NZ), foam = new Float32Array(NX * NZ), tot = new Float32Array(NX * NZ)
  const duck = {x: 0, z: -.42, y: 0, vy: 0, yaw: 0, look: 0, nod: 0, roll: 0, pitch: 0, beak: 0, lid: 0, gx: 0, gy: 0, sink: 0, turn: 0, r0: 0, a0: 0, scale: 1, on: false}
  let dropN = 0, bubN = 0, simTime = 0, started = false, lightOn = false, seed = 1, rnd = [], side = 1, level = 0, Xm = 2, counter = 1, flowed = 0
  const random = () => hash(counter++, seed * 7919 + 31)
  let lost = 0, grip = 1, thin = 1
  function restart(s = (Math.random() * 1e6) | 0) { seed = s | 0; counter = 1; started = false; simTime = 0; lightOn = false; f.has = false; lost = 0; grip = 1; dropN = bubN = 0; nodes.fill(0); head.fill(0); hgt.fill(0); vel.fill(0); foam.fill(0); duck.on = false; rnd = Array.from({length: 24}, random); side = 0; flowed = 0 }
  restart(1)

  // ---------------------------------------------------------------- the face
  const across = i => ((raw[i * 3] - f.ox) * f.ex + (raw[i * 3 + 1] - f.oy) * f.ey) / f.S, down = i => ((raw[i * 3 + 1] - f.oy) * f.ex - (raw[i * 3] - f.ox) * f.ey) / f.S
  const canvas = (x, y) => [f.ox + (f.ex * x - f.ey * y) * f.S, f.oy + (f.ey * x + f.ex * y) * f.S]
  function update(p) {
    raw.set(p.subarray ? p.subarray(0, 1434) : p); const r = raw
    const xx = r[454 * 3] - r[234 * 3], xy = r[454 * 3 + 1] - r[234 * 3 + 1], yx = r[152 * 3] - r[30], yy = r[152 * 3 + 1] - r[31], yz = r[152 * 3 + 2] - r[32], e = Math.sqrt(xx * xx + xy * xy) || 1
    f.S = Math.sqrt(yx * yx + yy * yy + yz * yz) || 1; f.ex = xx / e; f.ey = xy / e
    f.ox = (r[78 * 3] + r[308 * 3] + r[39] + r[42]) / 4; f.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[40] + r[43]) / 4; f.oz = (r[234 * 3 + 2] + r[454 * 3 + 2]) / 2; f.has = true
    f.wl = Math.max(-across(78), .02) * 1.03; f.wr = Math.max(across(308), .02) * 1.03; f.chin = down(152)
    f.up = down(13); f.low = down(14); f.cl = down(78); f.cr = down(308)
    for (const e of eyes) {
      const m = EYE[e.i], ax = across(m[0]), ay = down(m[0]), bx = across(m[1]), by = down(m[1]), l = Math.hypot(bx - ax, by - ay) || 1
      e.ax = [(bx - ax) / l, (by - ay) / l]; e.c = [(ax + bx) / 2, (ay + by) / 2]; e.w = Math.max(l / 2 * 1.12, .035)
      const v = i => (down(i) - e.c[1]) * e.ax[0] - (across(i) - e.c[0]) * e.ax[1]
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
  function drawGeo() {
    out(geo); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LESS); gl.useProgram(pGeo.p); gl.uniform2f(pGeo.u.size, W, H)
    const d = geoV.data, r = raw, S = f.S, cx = (r[234 * 3] + r[454 * 3]) / 2, cy = (r[31] + r[152 * 3 + 1]) / 2, sx0 = act.hd[0] * S, sy0 = act.hd[1] * S
    for (let i = 0; i < POINTS; i++) { const o = i * 7, dy = jawAt(across(i), down(i)) * S; d[o] = r[i * 3] + sx0 - f.ey * dy; d[o + 1] = r[i * 3 + 1] + sy0 + f.ex * dy; d[o + 2] = r[i * 3 + 2] - f.oz; d[o + 3] = nrm[i * 3]; d[o + 4] = nrm[i * 3 + 1]; d[o + 5] = nrm[i * 3 + 2]; d[o + 6] = 2 }
    for (let i = 0; i < N; i++) {
      const k = OVAL[i], px = d[k * 7], py = d[k * 7 + 1], dx = px - cx, dy = py - cy, l = Math.sqrt(dx * dx + dy * dy) || 1, up = -(dx * -f.ey + dy * f.ex) / l
      const w1 = S * mix(.03, .19, smooth(-1, -.6, up)), w2 = w1 + S * mix(.05, .26, smooth(-1, -.6, up))
      for (let m = 0; m < 2; m++) { const o = (POINTS + m * N + i) * 7, w = m ? w2 : w1; d[o] = px + dx / l * w; d[o + 1] = py + dy / l * w; d[o + 2] = (r[k * 3 + 2] - f.oz) + S * (m ? mix(1.2, .30, smooth(-.35, .1, up)) : .10); const nz = m ? .10 : .45; d[o + 3] = dx / l * (1 - nz * .4); d[o + 4] = dy / l * (1 - nz * .4); d[o + 5] = nz; d[o + 6] = m ? 0 : 1 }
    }
    for (let y = 0; y < ROWS; y++) for (let x = 0; x < COLS; x++) { // gravity is down the picture, so the body does not follow the tilt of the head
      const o = (BODY + y * COLS + x) * 7, s = x < 3 ? -1 : 1, k = [2, 1, 0][x < 3 ? x : 5 - x], half = BODY_W[y], bx = d[152 * 7] * .6 + cx * .4
      d[o] = bx + s * S * (k === 2 ? half + .42 : k === 1 ? half : half * .4); d[o + 1] = cy + S * BODY_Y[y]; d[o + 2] = S * (.18 - .04 * y + (k === 2 ? .55 : k === 1 ? .10 : 0)); d[o + 3] = s * (k ? .55 : .15); d[o + 4] = -.45; d[o + 5] = .7; d[o + 6] = k === 2 ? 0 : 1.2
    }
    geoV.n = BODY + COLS * ROWS; upload(gl, geoV); gl.uniform1f(pGeo.u.depth, 1 / S); gl.drawElements(gl.TRIANGLES, all.length, gl.UNSIGNED_SHORT, 0); gl.disable(gl.DEPTH_TEST)
  }

  // ---------------------------------------------------------------- acting: everything the face shader needs at this moment
  const act = {hd: [0, 0, 0, 0], mT: [1, 0, 0, 1], mU: [0, 0, 0, 0], bA: [0, 0, 0, 0], nS: [0, 0, 0, 0], cry: [0, 0, 0, 1], eS: new Float32Array(8), eD: new Float32Array(8), eC: new Float32Array(8), eB: new Float32Array(8)}
  const jawAt = (x, y) => { const a = Math.abs(x), d = y - f.low; return d <= 0 ? 0 : (act.mT[2] - f.low) * smooth(0, .20, d + .06) * (1 - smooth(.25, .58, a)) } // how far the skin of the jaw goes down
  function play(t) {
    const p = puppy(t), w = wail(t), sb = sob(t) * w, br = breath(t), sn = sniff(t), end = 1 - smooth(5.12, END - .02, t), hit = tail(t - T.burst, 24, 7) * (t > T.burst ? 1 : 0)
    act.hd = [.006 * Math.sin(t * 47) * w + .010 * Math.sin(t * 5.3 + rnd[1] * 6) * w, -.030 * br + (.034 * (sb - .4) + .050 * hit) * w - .034 * sn + .006 * Math.sin(t * 31) * p * .3, -.022 * br + .012 * hit - .010 * sn, .050 * br - .045 * hit + .030 * sb * w + .036 * sn]
    // mouth: own -> pressed and rolled out -> the wail
    const gap = Math.max(f.low - f.up, 0), mid = (f.up + f.low) / 2, po = clamp(Math.max(p, br) + sn * .3, 0, 1) * (1 - w), room = mix(1, .62, smooth(.03, .12, gap))
    let W1 = mix(1, .90, po), U = mix(f.up, mid - .014, po), L = mix(f.low, mid - .013, po), P = mix(1, .8, po), C = .030 * po - .012 * sn
    U = mix(U, f.up - .040 - .012 * sb, w); L = mix(L, f.low + (.135 + .040 * sb + .030 * hit) * room, w); W1 = mix(W1, 1.30 + .06 * sb, w); P = mix(P, .40, w); C = mix(C, .050, w)
    U -= .010 * sn
    act.mT = [W1, U, Math.max(L, U + .0005), P]; act.mU = [C, .50 * po + .30 * w, (.0022 * po * smooth(.2, .7, t) + .0042 * w + .0030 * bump(t, 4.6, 4.7, 5.0, 5.2)) * (1 - .6 * sn), smooth(.05, .5, w)]
    act.bA = [.056 * Math.max(p, w) + .012 * br, .020 * Math.max(p * .8, w), .95 * w + .45 * p, w * (1 - .15 * sb) + .8 * br + .55 * sn]
    act.nS = [across(4), down(4), 1.05 * sn + .30 * w * (.6 + .4 * sb), .85 * w + .75 * br]
    act.cry = [smooth(.25, 1.1, t) * end, Math.max(p * .9, w * .55), smooth(T.burst, T.burst + .5, t) * end, 1 - smooth(END - .10, END - .01, t)]
    const wide = p, shut = clamp(.90 * w * (1 - .10 * sb) + 1.0 * br * (1 - w) + .55 * sn, 0, .96), wide2 = 1 + .05 * Math.sin(t * 9)
    const blink = bump(t, 3.98, 4.02, 4.02, 4.08) * 0 + bump(t, 3.62, 3.65, 3.67, 3.72), cl = clamp(Math.max(shut, blink * .95), 0, 1)
    for (const e of eyes) {
      const i = e.i * 4, on = smooth(0, .15, Math.max(wide, cl))
      let w0 = e.w * (1 + .12 * wide), U = mix(e.U, Math.max(e.U * 1.18, .062), wide * wide2), L = mix(e.L, Math.max(e.L * 1.15, .038), wide)
      const Lc = Math.max(e.L, .018); U = mix(U, -Lc * .55, cl); L = mix(L, Lc * .62, cl)
      act.eC.set([e.c[0], e.c[1], e.ax[0], e.ax[1]], i); act.eS.set([e.w * (1 + .12 * cl), e.U, e.L, (.004 + .20 * (e.U + e.L)) * on], i)
      act.eD.set([mix(w0, e.w * 1.10, cl), U, L, mix(1, .72, wide * (1 - cl))], i)
      act.eB.set([.30 * wide * (1 - cl) - .10 * w, smooth(.45, .9, cl) * .95, clamp(smooth(.18, .74, t) * wide * .75 + .35 * bump(t, 4.5, 4.7, 5.0, 5.2), 0, 1) * (1 - cl), clamp(smooth(.05, .35, t), 0, 1) * smooth(.02, .4, wide) * (1 - cl)], i)
    }
  }
  const forward = (x, y) => canvas(x + act.hd[0] + x * act.hd[2] * .8, y + act.hd[1] + (y + .25) * act.hd[3] * .8 + jawAt(x, y))

  // ---------------------------------------------------------------- the flood: a small grid of waves
  const cellX = () => 2 * Xm / (NX - 1), cellZ = (NEAR + FAR) / (NZ - 1)
  function sample(a, X, z) { const u = clamp((X / Xm * .5 + .5) * NX - .5, 0, NX - 1.001), v = clamp((z + NEAR) / (NEAR + FAR) * NZ - .5, 0, NZ - 1.001), i = Math.floor(u), j = Math.floor(v), o = j * NX + i, p = u - i, q = v - j; return mix(mix(a[o], a[o + 1], p), mix(a[o + NX], a[o + NX + 1], p), q) }
  function push(X, z, k, r, fo) { // a blow on the water: speed down, foam
    const dx = cellX(), ci = (X / Xm * .5 + .5) * NX - .5, cj = (z + NEAR) / (NEAR + FAR) * NZ - .5, n = Math.ceil(r / Math.min(dx, cellZ)) + 1
    for (let j = Math.max(0, Math.floor(cj - n)); j <= Math.min(NZ - 1, cj + n); j++) for (let i = Math.max(0, Math.floor(ci - n)); i <= Math.min(NX - 1, ci + n); i++) { const a = (i - ci) * dx / r, b = (j - cj) * cellZ / r, g = Math.exp(-(a * a + b * b)); vel[j * NX + i] -= k * g; foam[j * NX + i] = Math.min(1, foam[j * NX + i] + fo * g) }
  }
  function ripple(h) {
    const dx = cellX(), a = WAVE * WAVE / (dx * dx), b = WAVE * WAVE / (cellZ * cellZ), damp = Math.exp(-h * 1.5), fade = Math.exp(-h * 2.2)
    for (let j = 0; j < NZ; j++) for (let i = 0; i < NX; i++) { const o = j * NX + i, c = hgt[o]; vel[o] = (vel[o] + ((hgt[i ? o - 1 : o] + hgt[i < NX - 1 ? o + 1 : o] - 2 * c) * a + (hgt[j ? o - NX : o] + hgt[j < NZ - 1 ? o + NX : o] - 2 * c) * b) * h) * damp }
    for (let o = 0; o < hgt.length; o++) { hgt[o] = clamp(hgt[o] + vel[o] * h, -.13, .13); foam[o] *= fade }
  }
  const vortex = t => smooth(T.plug, T.plug + .28, t) * (1 - smooth(T.out - .06, T.out + .02, t)), vortexAt = () => [world.x * (DIST - .4) / DIST - side * .06, -.40]
  function surface(t) { // waves, slow swell and the funnel together, with slopes
    const V = vortex(t), [vx, vz] = vortexAt(), dx = cellX(), live = smooth(T.water, T.water + .5, t), swell = live * (.011 + .010 * wail(t)), sp = t * 21
    for (let j = 0; j < NZ; j++) for (let i = 0; i < NX; i++) {
      const o = j * NX + i, X = (i / (NX - 1) * 2 - 1) * Xm, z = -NEAR + j * cellZ
      let h = hgt[o] + swell * (Math.sin(X * 4.1 + t * 7.3) + .7 * Math.sin(X * 6.7 - z * 5 - t * 9.1 + 1.3) + .5 * Math.sin(z * 9 + X * 2 + t * 8))
      if (V > 0) { const a = X - vx, b = z - vz, d = a * a + b * b, r = Math.sqrt(d); h -= V * (.40 / (1 + d / .021) + .06 / (1 + d / .12)); h += V * .020 * Math.sin(2 * Math.atan2(b, a + 1e-6) + 15 * Math.sqrt(r) - sp) * smooth(.04, .12, r) * (1 - smooth(.3, .7, r)) }
      tot[o] = h
    }
    for (let j = 0; j < NZ; j++) for (let i = 0; i < NX; i++) { const o = j * NX + i, g = o * 4, l = i ? o - 1 : o, r = i < NX - 1 ? o + 1 : o, a = j ? o - NX : o, b = j < NZ - 1 ? o + NX : o; grid[g] = tot[o]; grid[g + 1] = (tot[r] - tot[l]) / ((r - l) * dx); grid[g + 2] = (tot[b] - tot[a]) / ((b - a) / NX * cellZ); grid[g + 3] = foam[o] }
  }
  const waterY = (X, z) => level - sample(tot, X, z) * world.S                        // pixels under the camera, in the plane of the head
  const project = (x, y, z) => { const k = DIST / Math.max(DIST + z, .4); return [world.xc + x * k, world.yc + y * k, k] }

  // ---------------------------------------------------------------- hoses
  const VX = 3, VY = 4, VZ = 5, R = 6, BORN = 7, STATE = 8 // node: 0 unused, 1 flies, 2 has landed
  function drop(x, y, z, vx, vy, vz, r, kind) { if (dropN >= MAX_DROPS) return; const o = dropN++ * F_DROP, d = drops; d[o] = x; d[o + 1] = y; d[o + 2] = z; d[o + 3] = vx; d[o + 4] = vy; d[o + 5] = vz; d[o + 6] = r; d[o + 7] = kind; d[o + 8] = 0; d[o + 9] = random(); d[o + 10] = 0 }
  function emit(e, t, u) {
    const S = world.S, p = power(t) * smooth(.3, .9, grip), first = t < T.burst + .06; if (p < .02) return
    const X0 = mix(e.was[0], e.at[0], u) - world.xc, Y0 = mix(e.was[1], e.at[1], u) - world.yc, s = e.side, sb = sob(t)
    // where the hose lands: as far as the frame allows
    const screen = e.at[0], space = (s > 0 ? W - screen : screen) / S, wide = smooth(.30, .75, space), wave = Math.sin(t * 8.6 + e.i * 1.9 + rnd[2] * 6), wave2 = Math.sin(t * 13.7 + e.i * 2.6 + rnd[3] * 6)
    const reach = Math.min(mix(space * .98, Math.min(space * .74, .82), wide), .82) * (1 + .13 * wave) * mix(.72, 1.05, sb) * (first ? 1.2 : Math.min(p, 1.25)), top = e.at[1] / S
    const apex = clamp(Math.min(mix(.34, .30, wide), top * .78), .07, .34) * mix(.62, 1.10, sb) * (1 + .12 * wave2) * (first ? 1.3 : Math.min(p * p, 1.35)), fall = Math.max((Math.min(level, H - world.yc) - Y0) / S, .6), vy = -Math.sqrt(2 * GRAV * apex), time = -vy / GRAV + Math.sqrt(2 * (apex + fall) / GRAV)
    const vx = s * reach / time, vz = -mix(.62, .34, wide) / time
    for (let j = 0; j < STRANDS; j++) {
      const id = e.i * STRANDS + j, k = head[id] = (head[id] + 1) % NODES, o = (id * NODES + k) * F_NODE, a = STRANDS > 1 ? j / (STRANDS - 1) * 2 - 1 : 0, core = j > 3 && j < 9, n1 = wobble(t * 17, id * 3 + seed) - .5, n2 = wobble(t * 15, id * 3 + 1 + seed) - .5, n3 = wobble(t * 23, id * 3 + 2 + seed)
      const off = a * e.w * .42 * S, out0 = core ? .09 : .24
      nodes[o] = X0 + off * f.ex; nodes[o + 1] = Y0 + off * f.ey + (rnd[4] - .5) * .01 * S; nodes[o + 2] = e.z - .05
      nodes[o + VX] = (vx * (1 + n1 * out0 * 1.6 - .05 * a * s) - a * s * .10 * s) * S; nodes[o + VY] = (vy * (1 + n2 * out0)) * S; nodes[o + VZ] = vz * (1 + n1 * .5)
      nodes[o + R] = (core ? .0136 : .0094) * mix(.70, 1.30, n3) * smooth(0, .02, t - T.burst + .012 - .055 * hash(id, seed + 5)) * mix(.62, 1.12, clamp(p, 0, 1) * mix(.7, 1, sb)); nodes[o + BORN] = t; nodes[o + STATE] = 1
    }
    for (let k = 0; k < 3; k++) if (random() < .7 * p) { const q = .6 + .8 * random(); drop(X0, Y0, e.z - .08, (vx * q + (random() - .5) * 1.3) * S, (vy * (.7 + .7 * random())) * S, vz * (.5 + random()), .0016 + .0055 * random() ** 3, 0) }
  }
  function step(h, t, u) {
    const S = world.S
    if (t > T.burst - .01 && t < T.stop + .1) for (const e of eyes) emit(e, t, u)
    // points of the hoses
    for (let id = 0; id < 2 * STRANDS; id++) for (let k = 0; k < NODES; k++) {
      const o = (id * NODES + k) * F_NODE; if (nodes[o + STATE] !== 1) continue
      const e = eyes[id < STRANDS ? 0 : 1], ride = mix(.95, .45, smooth(0, .45, t - nodes[o + BORN])) * h; // the arcs follow the head, the far end less
      nodes[o + VY] += GRAV * S * h; nodes[o] += e.vel[0] * ride; nodes[o + 1] += e.vel[1] * ride * .6; nodes[o] += nodes[o + VX] * h; nodes[o + 1] += nodes[o + VY] * h; nodes[o + 2] += nodes[o + VZ] * h
      const X = nodes[o] / S, z = nodes[o + 2]
      if (t > T.stop && random() < 2.6 * h) drop(nodes[o], nodes[o + 1], z, nodes[o + VX] + (random() - .5) * .5 * S, nodes[o + VY] + (random() - .5) * .5 * S, nodes[o + VZ], .0025 + .0065 * random() ** 2, 0) // the cut hose falls apart into drops
      if (nodes[o + VY] > 0 && nodes[o + 1] > waterY(X, z)) {
        nodes[o + STATE] = 2; nodes[o + 1] = waterY(X, z); const r = nodes[o + R]
        push(X, z, r * 16, .045, r * 4.2)
        if (random() < .11) drop(nodes[o] + (random() - .5) * .05 * S, nodes[o + 1] - .01 * S, z, (random() - .5) * .5 * S, -(.25 + .55 * random()) * S, 0, .030 + .040 * random(), 2)
        if (random() < .20) { const a = random() * 6.28, s = .3 + 1.5 * random() ** 1.5; drop(nodes[o] + Math.cos(a) * .03 * S, nodes[o + 1] - 2, z + Math.sin(a) * .02, Math.cos(a) * s * S * .75 + nodes[o + VX] * .18, -(1.2 + 3.4 * random()) * S, Math.sin(a) * s * .35, .0020 + .0085 * random() ** 3, 0) }
      } else if (nodes[o + 1] > (H - world.yc) * 1.7) nodes[o + STATE] = 0
    }
    // drops
    for (let i = 0; i < dropN; i++) {
      const o = i * F_DROP; drops[o + 4] += GRAV * S * h * (drops[o + 7] === 2 ? .05 : .82); drops[o] += drops[o + 3] * h; drops[o + 1] += drops[o + 4] * h; drops[o + 2] += drops[o + 5] * h; drops[o + 8] += h
      const X = drops[o] / S, z = drops[o + 2]
      if (drops[o + 7] === 2) { if (drops[o + 8] > .55) drops[o + 10] = 1; continue }
      if (drops[o + 4] > 0 && drops[o + 1] > waterY(X, clamp(z, -NEAR, FAR)) && level < 9e4) { const big = drops[o + 7] === 3; push(X, z, big ? 1.5 : drops[o + 6] * 34, big ? .05 : .035, big ? 0 : .05); if (big) { for (let k = 0; k < 9; k++) { const a = k / 9 * 6.28, s = .55 + .3 * random(); drop(drops[o], drops[o + 1] - 2, z, Math.cos(a) * s * S, -(1.5 + .8 * random()) * S, Math.sin(a) * s * .5, .0045 + .003 * random(), 0) } } drops[o + 10] = 1 }
      if (drops[o + 1] > (H - world.yc) * 1.5 || drops[o + 8] > 2) drops[o + 10] = 1
    }
    let n = 0; for (let i = 0; i < dropN; i++) if (!drops[i * F_DROP + 10]) { if (n !== i) drops.copyWithin(n * F_DROP, i * F_DROP, (i + 1) * F_DROP); n++ } dropN = n
    ripple(h)
  }
  const crossed = (a, b, x) => a < x && b >= x
  function simulate(t, dt) {
    if (!started) { started = true; simTime = Math.max(0, t - dt); for (const e of eyes) { e.was = [...e.at]; e.vel = [0, 0] } }
    for (const e of eyes) e.vel = [clamp((e.at[0] - e.was[0]) / dt, -3 * f.S, 3 * f.S), clamp((e.at[1] - e.was[1]) / dt, -3 * f.S, 3 * f.S)]
    const span = Math.min(t - simTime, .12), n = Math.max(1, Math.round(span / STEP)), h = span / n, t0 = t - span
    for (let i = 0; i < n; i++) {
      const now = t0 + h * (i + 1)
      T.plips.forEach((at, k) => { if (crossed(now - h, now, at)) { const e = eyes[k ^ (seed & 1)]; drop(e.at[0] - world.xc + (rnd[6 + k] - .5) * 8, e.at[1] - world.yc + (e.L + .03) * f.S, -.36, e.side * .05 * f.S, .1 * f.S, -.12, .0190, 3) } })
      step(h, now, (i + 1) / n)
    }
    simTime = t; for (const e of eyes) e.was = [...e.at]
  }

  // ---------------------------------------------------------------- bubbles of the drowned wail, and round the whirlpool
  function bubbles(t, dt) {
    const S = world.S, m = forward(0, (act.mT[1] + act.mT[2]) / 2), my = (m[1] - world.yc), mx = m[0] - world.xc, z = -.52, k = DIST / (DIST - .3)
    const deep = (my / k - waterY(mx / S, -.3)) / S, rate = wail(t) * smooth(-.02, .05, deep) * mix(.5, 1.3, sob(t)) * 95, V = vortex(t)
    let n = rate * dt + random(); while (n >= 1 && bubN < MAX_BUB) { n--; const o = bubN++ * 8; bubs[o] = mx + (random() - .5) * .16 * S; bubs[o + 1] = my + (random() - .3) * .05 * S; bubs[o + 2] = (random() - .5) * .9 * S; bubs[o + 3] = .1 * S; bubs[o + 4] = .005 + .017 * random() ** 2.2; bubs[o + 5] = random(); bubs[o + 6] = 0; bubs[o + 7] = 0 }
    n = V * 60 * dt * (1 - smooth(4.8, 4.95, t)) + random(); const [vx, vz] = vortexAt(); while (n >= 1 && bubN < MAX_BUB) { n--; const o = bubN++ * 8; bubs[o] = vx * S; bubs[o + 1] = waterY(vx, vz) + random() * .6 * S; bubs[o + 2] = 0; bubs[o + 3] = 0; bubs[o + 4] = .003 + .008 * random() ** 2; bubs[o + 5] = random(); bubs[o + 6] = 0; bubs[o + 7] = 1 }
    let w = 0
    for (let i = 0; i < bubN; i++) {
      const o = i * 8; bubs[o + 6] += dt; const age = bubs[o + 6]
      if (bubs[o + 7]) { const a = age * 24 + bubs[o + 5] * 6.28; bubs[o] = (vx + Math.cos(a) * (.05 + .08 * bubs[o + 5])) * S; bubs[o + 1] += .9 * S * dt } else { bubs[o + 2] *= Math.exp(-dt * 3); bubs[o] += (bubs[o + 2] + Math.sin(age * 17 + bubs[o + 5] * 9) * .16 * S) * dt; bubs[o + 3] += (-(.75 + 14 * bubs[o + 4]) * S - bubs[o + 3]) * Math.min(1, dt * 7); bubs[o + 1] += bubs[o + 3] * dt }
      const X = bubs[o] / S, top = project(bubs[o], waterY(X, -.5), -.5)[1] - world.yc; let alive = age < 1.4 && bubs[o + 1] < H - world.yc + 40
      if (!bubs[o + 7] && bubs[o + 1] < top + bubs[o + 4] * S * .5) { push(X, -.5, bubs[o + 4] * 40, .035, .10); if (random() < .5) drop(bubs[o], waterY(X, -.5) - 1, -.5, (random() - .5) * .5 * S, -(.8 + random()) * S, 0, .002 + .003 * random(), 0); alive = false }
      if (alive) { if (w !== i) bubs.copyWithin(w * 8, o, o + 8); w++ }
    }
    bubN = w
  }

  // ---------------------------------------------------------------- the duck
  function swim(t, dt) {
    if (t < T.duck) { duck.on = false; return }
    const S = world.S, edge = ((side > 0 ? W - world.xc : world.xc) / S) * (DIST - .42) / DIST, start = side * (edge + .30), fx = world.x * (DIST - .42) / DIST, away = Math.max(.33, (side * (world.mouth - fx) + (side > 0 ? f.wr : f.wl) * 1.42) * (DIST - .42) / DIST + .37), park = fx + side * clamp(away, 0, Math.max(edge - side * fx - .17, .05))
    const k = smooth(0, 1, clamp((t - T.duck) / 1.25, 0, 1)), Q = 1 - (1 - clamp((t - T.duck) / 1.35, 0, 1)) ** 2
    if (!duck.on) { duck.on = true; duck.y = 0; duck.vy = 0; duck.roll = duck.pitch = 0; duck.yaw = side > 0 ? Math.PI : 0; duck.look = duck.yaw; duck.nod = 0; duck.turn = 0; duck.sink = 0; duck.vr = 0; duck.lv = 0; duck.scale = 1 }
    const V = smooth(T.plug, T.plug + .22, t), [vx, vz] = vortexAt()
    let X = mix(start, park, Q) + .012 * Math.sin(t * 3.1), z = -.42 + .03 * Math.sin(t * 2.3), yaw = side > 0 ? Math.PI : 0
    yaw += side * (.30 + .35 * smooth(2.9, 3.6, t)) * (side > 0 ? -1 : -1) * -1 * 0 // the heading is set below
    let head0 = mix(.10, .62, smooth(2.6, 3.5, t)); yaw = side > 0 ? Math.PI - head0 : head0 // turned a little to the viewer
    if (t >= T.plug) { // round and round, faster and closer
      if (!duck.turn) { duck.turn = 1; duck.r0 = Math.hypot(X - vx, z - vz) || .2; duck.a0 = Math.atan2(z - vz, X - vx); duck.y0 = yaw }
      const a = t - T.plug, r = duck.r0 * (1 - smooth(.10, .56, a)) + .012, an = duck.a0 + side * (3 * a + 25 * a * a); X = vx + Math.cos(an) * r; z = vz + Math.sin(an) * r * .8; yaw = duck.y0 - side * (2 * a + 26 * a * a)
      duck.sink = smooth(.42, .74, a) * .62; duck.scale = 1 - .34 * smooth(.45, .75, a)
    }
    duck.x = X; duck.z = clamp(z, -.56, .1)
    const wh = sample(tot, X, duck.z), e = .06, sx = (sample(tot, X + e, duck.z) - sample(tot, X - e, duck.z)) / (2 * e), sz = (sample(tot, X, duck.z + e) - sample(tot, X, duck.z - e)) / (2 * e)
    for (let i = 0, n = 4, h = dt / n; i < n; i++) { duck.vy += ((wh - duck.y) * 420 - duck.vy * 13) * h; duck.y += duck.vy * h; const tr = clamp(-sx * 1.2, -.7, .7) + .07 * Math.sin(t * 6.2), tp = clamp(sz * 1.2, -.6, .6); duck.vr += ((tr - duck.roll) * 260 - duck.vr * 12) * h; duck.roll += duck.vr * h; duck.pitch += (tp - duck.pitch) * Math.min(1, h * 14) }
    duck.sx = sx; duck.sz = sz
    if (random() < .5) push(X, duck.z, .10 + Math.abs(duck.vy) * .3, .06, 0)
    // where it looks: along its way, at the drowned singer, at the viewer
    const front = Math.PI / 2, me = side > 0 ? Math.PI + .12 : -.12, lookFace = smooth(2.45, 2.62, t) * (1 - smooth(3.42, 3.56, t)), lookYou = smooth(3.42, 3.56, t) * (1 - bump(t, 3.88, 3.95, 4.10, 4.20)), V2 = smooth(T.plug + .02, T.plug + .10, t)
    let goal = mix(yaw, me, lookFace); goal = mix(goal, front, lookYou); goal = mix(goal, me, bump(t, 3.88, 3.95, 4.10, 4.20)); if (V2) { let d = front - yaw; d = Math.atan2(Math.sin(d), Math.cos(d)); goal = yaw + clamp(d, -1.75, 1.75) }
    for (let i = 0, h = dt / 4; i < 4; i++) { let d = goal - duck.look; d = Math.atan2(Math.sin(d), Math.cos(d)); duck.lv += (d * 700 - duck.lv * 30) * h; duck.look += duck.lv * h }
    let rel = duck.look - yaw; rel = Math.atan2(Math.sin(rel), Math.cos(rel)); duck.rel = clamp(rel, -1.9, 1.9)
    duck.nod += ((.42 * lookFace + .42 * bump(t, 3.88, 3.95, 4.10, 4.20) + .30 * V2) - duck.nod) * Math.min(1, dt * 14)
    duck.yaw = yaw; duck.beak = bump(t, 2.72, 2.76, 2.82, 2.88) * .9 + bump(t, 2.92, 2.95, 3.00, 3.06) * .8 + V2 * (.75 + .25 * Math.sin(t * 40)); duck.lid = mix(.08, .40, smooth(3.50, 3.62, t)) * (1 - V2) + bump(t, 2.30, 2.34, 2.36, 2.41); duck.gx = .12 * lookFace; duck.gy = .10 * lookFace
  }
  const mul = (a, b) => { const m = new Float32Array(9); for (let c = 0; c < 3; c++) for (let r = 0; r < 3; r++) m[c * 3 + r] = a[r] * b[c * 3] + a[3 + r] * b[c * 3 + 1] + a[6 + r] * b[c * 3 + 2]; return m }
  const rotY = a => { const c = Math.cos(a), s = Math.sin(a); return [c, 0, -s, 0, 1, 0, s, 0, c] }, rotZ = a => { const c = Math.cos(a), s = Math.sin(a); return [c, s, 0, -s, c, 0, 0, 0, 1] }, rotX = a => { const c = Math.cos(a), s = Math.sin(a); return [1, 0, 0, 0, c, s, 0, -s, c] }
  const LEN = .375 // the duck in face heights
  const uDk = new Float32Array(4), uDw = new Float32Array(4)
  function drawDuck(t) {
    uDk.fill(0); uDw.set([9, 0, 0, 0]); if (!duck.on || t > T.out + .02) return
    const S = world.S, len = LEN * duck.scale, y = level - (duck.y - duck.sink) * S, p = project(duck.x * S, y, duck.z), L = len * S * p[2]
    const base = mul(rotZ(duck.roll), mul(rotX(duck.pitch), rotY(-duck.yaw))), hd = mul(rotY(-duck.rel), rotZ(duck.nod + .06 * Math.sin(t * 7))), pitch = Math.atan2(level / S, DIST + duck.z)
    const u = pDuck.u; gl.bindFramebuffer(gl.FRAMEBUFFER, ms); gl.viewport(0, 0, TILE * 2, TILE); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL)
    gl.useProgram(pDuck.p); bind(0, lightT.tex, u.lightT); bind(1, room.tex, u.room); bind(2, noiseT, u.noiseT); gl.uniformMatrix3fv(u.body, false, base); gl.uniformMatrix3fv(u.head, false, hd)
    const bob = clamp(duck.vy * .10, -.10, .10); gl.uniform4f(u.form, duck.beak * .55, 1 + bob, 0, pitch * .9); const wl = (sample(tot, duck.x, duck.z) - duck.y + duck.sink) / len; gl.uniform4f(u.plane, wl - .035, clamp(duck.sx, -.8, .8), clamp(-duck.sz, -.8, .8), 0); gl.uniform4f(u.gaze, duck.gx, duck.gy, duck.lid, t * .1)
    gl.bindVertexArray(duckV.va); for (let k = 0; k < 2; k++) { gl.enable(gl.SCISSOR_TEST); gl.scissor(k * TILE, 0, TILE, TILE); gl.uniform1f(u.wetHalf, k); gl.drawElements(gl.TRIANGLES, duckV.indices, gl.UNSIGNED_SHORT, 0) }
    gl.disable(gl.SCISSOR_TEST); gl.disable(gl.DEPTH_TEST); gl.bindFramebuffer(gl.READ_FRAMEBUFFER, ms); gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, duckT.fb); gl.blitFramebuffer(0, 0, TILE * 2, TILE, 0, 0, TILE * 2, TILE, gl.COLOR_BUFFER_BIT, gl.NEAREST); bind(0, duckT.tex); gl.generateMipmap(gl.TEXTURE_2D)
    uDk.set([p[0], p[1] - L * .17, L * .80, 1]); uDw.set([duck.z, project(duck.x * S, waterY(duck.x, duck.z), duck.z)[1], .8, 0])
  }

  // ---------------------------------------------------------------- hoses, streams on the cheeks and big drops into the blob buffer
  function seg(x0, y0, x1, y1, r0, r1, u0, u1, k, film) { r0 *= thin; r1 *= thin; if (blobV.n >= MAX_SEG || Math.max(r0, r1) < .35) return; const d = blobV.data, o = blobV.n++ * 10; d[o] = x0; d[o + 1] = y0; d[o + 2] = x1; d[o + 3] = y1; d[o + 4] = r0; d[o + 5] = r1; d[o + 6] = u0; d[o + 7] = u1; d[o + 8] = k; d[o + 9] = film }
  const curve = (a, b, c, d, u) => .5 * (2 * b + (c - a) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (3 * b - a - 3 * c + d) * u * u * u)
  const PTS = 34, path = new Float32Array(PTS * 2), skin = new Float32Array(PTS)
  function trace(list, x0, y0) { for (let i = 0; i < PTS; i++) { const s = i / (PTS - 1) * (list.length - 1), k = Math.min(Math.floor(s), list.length - 2), g = j => list[clamp(j, 0, list.length - 1)], a = g(k - 1), b = g(k), c = g(k + 1), d = g(k + 2), u = s - k, q = forward(curve(across(a), across(b), across(c), across(d), u), curve(down(a), down(b), down(c), down(d), u)); path[i * 2] = q[0]; path[i * 2 + 1] = q[1]; const m = list[Math.round(s)] * 3; skin[i] = Math.min(smooth(.34, .62, nrm[m + 2]), i ? skin[i - 1] : 1) } if (x0 !== undefined) { path[0] = x0; path[1] = y0 } for (let n = 0; n < 7; n++) for (let k = 0; k < 2; k++) { let last = path[k]; for (let i = 1; i < PTS - 1; i++) { const c = path[i * 2 + k]; path[i * 2 + k] = (last + 2 * c + path[i * 2 + 2 + k]) / 4; last = c } } }
  function build(t) {
    blobV.n = 0; dropV.n = 0; thin = 1; const S = world.S, p = power(t)
    for (let id = 0; id < 2 * STRANDS; id++) {
      const j0 = head[id], live = nodes[(id * NODES + j0) * F_NODE + BORN]
      for (let i = 0; i < NODES - 1; i++) {
        const a = (id * NODES + (j0 - i + NODES) % NODES) * F_NODE, b = (id * NODES + (j0 - i - 1 + 2 * NODES) % NODES) * F_NODE
        if (nodes[a + STATE] !== 1 || !nodes[b + STATE] || nodes[a + BORN] - nodes[b + BORN] > .02 || nodes[a + BORN] < nodes[b + BORN]) continue
        const A = project(nodes[a], nodes[a + 1], nodes[a + 2]), B = project(nodes[b], nodes[b + 1], nodes[b + 2])
        const rad = (o, k) => { const te = nodes[o + BORN], age = simTime - te, n = wobble(te * 34, id * 5 + seed), n2 = wobble(te * 61, id * 5 + 2 + seed), tear = (.80 * smooth(.20, .78, age) + 1.25 * smooth(-.02, .22, simTime - T.stop - .07 * hash(id, 9))) * ((id % STRANDS) < 9 && (id % STRANDS) > 3 ? .85 : 1.15); return nodes[o + R] * S * k * clamp((.45 + n * .8 + n2 * .35 - tear * .95) / .75, 0, 1.25) * mix(.8, 1, smooth(0, .03, age)) }
        const u = nodes[a + BORN] * 1.5 + id * .13, v = nodes[b + BORN] * 1.5 + id * .13; seg(A[0], A[1], B[0], B[1], rad(a, A[2]), rad(b, B[2]), u, v, 1, 0)
      }
    }
    thin = grip
    if (p > .03) for (const e of eyes) for (let k = 0; k < 7; k++) { // it wells up along the whole lid
      const q = k => { const a = (k / 7 * 2 - 1) * .58, sag = .010 * (1 - a * a * 3) + .007 * (wobble(t * 9 + k * 1.3, 77 + e.i * 5) - .5); return [e.at[0] + f.ex * a * e.w * f.S, e.at[1] + (f.ey * a * e.w - .004 + sag) * f.S, f.S * .0098 * Math.min(p, 1.2) * (.5 + .9 * wobble(t * 22 + k * 1.7, 50 + e.i * 9)) * (1 - .5 * a * a)] }, a = q(k), b = q(k + 1); seg(a[0], a[1], b[0], b[1], a[2], b[2], t * 2 + k * .1, t * 2 + k * .1 + .1, 1, .85) }
    for (let i = 0; i < dropN; i++) { const o = i * F_DROP, q = project(drops[o], drops[o + 1], drops[o + 2]), r = drops[o + 6] * S * q[2], b = 1 / 60, k = q[2]; if (drops[o + 7] === 2) { const d = dropV.data, w = dropV.n++ * 8, a = drops[o + 8] / .55; d[w] = q[0]; d[w + 1] = q[1]; d[w + 2] = r * (.7 + 1.1 * a); d[w + 3] = .20 * smooth(0, .15, a) * (1 - a); d[w + 4] = d[w + 5] = 0; d[w + 6] = 2; d[w + 7] = drops[o + 9] } else if (r > 3.6) { const l = Math.hypot(drops[o + 3], drops[o + 4]) || 1, ln = Math.min(l * b * .5, r * 1.6); seg(q[0] - drops[o + 3] / l * ln, q[1] - drops[o + 4] / l * ln, q[0], q[1], r * .55, r, -1, -1, 1.15, 0) } else { const d = dropV.data, w = dropV.n++ * 8; d[w] = q[0]; d[w + 1] = q[1]; d[w + 2] = Math.max(r, .9); d[w + 3] = Math.min(1, r / .9) * (1 - smooth(1.2, 2, drops[o + 8])); d[w + 4] = drops[o + 3] * b * k; d[w + 5] = drops[o + 4] * b * k; d[w + 6] = 0; d[w + 7] = drops[o + 9] } }
    // cheeks
    const run = clamp((t - T.burst - .02) * 2.6, 0, 1), dry = 1 - smooth(T.stop - .1, T.stop + .75, t)
    if (run > 0 && dry > 0) for (const e of eyes) for (let k = 0; k < 3; k++) { const a = [0, -.5, .5][k] * e.w * f.S; trace(PATHS[e.i][k], e.at[0] + f.ex * a, e.at[1] + f.ey * a - .003 * f.S); const main = [1.25, .62, .80][k]
      for (let i = 0; i < PTS - 1; i++) { const w = i => { const s = i / (PTS - 1); return f.S * .0165 * main * skin[i] * (.42 + .95 * wobble(s * 7 - t * 7.5, k * 7 + e.i * 31 + seed)) * smooth(run + .02, run - .08, s) * mix(1, .75, s) * Math.pow(dry, .7) * (1 + .5 * (1 - smooth(0, .14, s))) }; seg(path[i * 2], path[i * 2 + 1], path[i * 2 + 2], path[i * 2 + 3], w(i), w(i + 1), i * .03 - t * .5 + 40 + k, (i + 1) * .03 - t * .5 + 40 + k, .9, 1) } }
    // drops that gather on the lids after the storm, and the last tear
    T.plips.forEach((at, k) => { const e = eyes[k ^ (seed & 1)], g = bump(t, at - .26, at - .02, at, at + .015); if (g > 0) { const q = forward(e.c[0], e.c[1] + e.L * 1.3 + .02 + .018 * g); seg(q[0], q[1] - f.S * .010 * g, q[0], q[1], f.S * .0150 * g, f.S * .0195 * g, -1, -1, 1.1, .25) } })
    if (t > T.lastTear - .25 && t < 5.30) { const e = eyes[seed & 1 ^ 1], s = mix(0, .80, smooth(T.lastTear, 5.22, t) ** 1.25), g = smooth(T.lastTear - .25, T.lastTear, t) * (1 - smooth(5.16, 5.28, t)); trace(PATHS[e.i][0]); const at = s * (PTS - 1), i = Math.min(Math.floor(at), PTS - 2), x = mix(path[i * 2], path[i * 2 + 2], at - i), y = mix(path[i * 2 + 1], path[i * 2 + 3], at - i)
      seg(x, y - f.S * .010 * g, x, y, f.S * .0190 * g, f.S * .0225 * g, -1, -1, 1.1, .25); for (let j = Math.max(0, i - 9); j < i - 1; j++) { const r = f.S * .0065 * g * smooth(i - 10, i - 2, j) * (1 - .6 * smooth(i - 4, i - 1, j)); seg(path[j * 2], path[j * 2 + 1], path[j * 2 + 2], path[j * 2 + 3], r, r * 1.05, j * .03, (j + 1) * .03, .8, 1) } }
    for (let i = 0; i < bubN; i++) { const o = i * 8, d = dropV.data, w = dropV.n++ * 8, r = bubs[o + 4] * S; d[w] = world.xc + bubs[o]; d[w + 1] = world.yc + bubs[o + 1]; d[w + 2] = r; d[w + 3] = smooth(0, .05, bubs[o + 6]); d[w + 4] = 0; d[w + 5] = 0; d[w + 6] = 1; d[w + 7] = bubs[o + 5] }
  }

  // ---------------------------------------------------------------- one frame
  function flood(t, dt) { // slow frame of the world and the level of the water
    const eyeY = (raw[33 * 3 + 1] + raw[263 * 3 + 1]) / 2, tY = raw[164 * 3 + 1] + f.S * .015, a = started ? 1 - Math.exp(-dt * 2.2) : 1, cx = (raw[234 * 3] + raw[454 * 3]) * .25 + f.ox * .5
    world.S = mix(world.S, f.S, started ? 1 - Math.exp(-dt * 6) : 1); world.yc = mix(world.yc, eyeY - .13 * f.S, a); world.x = mix(world.x, (cx - world.xc) / f.S, a); world.target = mix(world.target, tY, a); world.mouth = mix(world.mouth, (f.ox - world.xc) / f.S, a)
    if (!side) { const l = cx / W; side = l < .42 ? 1 : l > .58 ? -1 : rnd[0] < .5 ? -1 : 1 }
    Xm = Math.max(W / world.S * .5 * (DIST + FAR) / DIST + .1, 1.35)
    const low = ((H - world.yc) * 1.0 + .05 * world.S) * (DIST - NEAR) / DIST, high = Math.min((world.target - world.yc) * (DIST - .30) / DIST, low), k = smooth(0, 1, clamp((t - T.water) / (3.30 - T.water), 0, 1)) * .55 + .45 * clamp((t - T.water) / (3.30 - T.water), 0, 1), d = drain(t)
    level = t < T.water || t > T.out + .03 ? 1e5 : mix(mix(low, high, k), low + .10 * world.S, Math.pow(d, 1.7)) + world.S * (.010 * sniff(t) + .075 * smooth(T.stop, T.stop + .45, t) * (1 - d))
  }
  function draw({camera, faces, time: t, dt, target: framebuffer = null}) {
    dt = clamp(dt, .001, .1)
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.disable(gl.SCISSOR_TEST); gl.disable(gl.CULL_FACE); gl.colorMask(true, true, true, true); gl.depthMask(true); for (let i = 0; i < 10; i++) gl.bindSampler(i, null)
    if (faces.length) { // the biggest face; after the start - the nearest to the old one
      let best = 0, score = -1e9
      for (let i = 0; i < faces.length; i++) { const p = faces[i], s = Math.hypot(p[152 * 3] - p[30], p[152 * 3 + 1] - p[31]), v = f.has ? -Math.hypot(p[12] - raw[12], p[13] - raw[13]) : s; if (v > score) { score = v; best = i } }
      update(faces[best])
    }
    lost = faces.length ? 0 : lost + dt; grip = clamp(grip + dt * (lost ? (lost > .13 ? -5 : 0) : 7), 0, 1) // no face for a while: what sits on it lets go, the water stays
    if (!f.has || t <= 0 || t >= END) { gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pCopy); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); tri(); gl.bindSampler(0, null); gl.bindVertexArray(null); return }
    play(t); flood(t, dt); surface(t)
    for (const e of eyes) e.at = forward(e.c[0] + e.side * .004, e.c[1] + e.L * .35)
    simulate(t, dt); surface(t); if (t > T.water) bubbles(t, dt); swim(t, dt)
    // light
    out(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); tri(); gl.bindSampler(0, null); bind(0, env.tex); gl.generateMipmap(gl.TEXTURE_2D)
    const cheek = i => [raw[i * 3] / W, 1 - raw[i * 3 + 1] / H]
    out(lightT); full(pLight); bind(0, env.tex, pLight.u.env); gl.uniform4f(pLight.u.cheeks, ...cheek(205), ...cheek(425)); gl.uniform1f(pLight.u.k, lightOn ? 1 - Math.exp(-dt * 4) : 1); lightOn = true
    gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); gl.colorMask(true, true, true, false); tri(); gl.colorMask(true, true, true, true); gl.disable(gl.BLEND)
    out(room); full(pRoom); bind(0, env.tex, pRoom.u.env); bind(1, lightT.tex, pRoom.u.lightT); gl.uniform2f(pRoom.u.at, (raw[234 * 3] + raw[454 * 3]) / 2 / W, 1 - (raw[31] + raw[152 * 3 + 1]) / 2 / H); tri(); bind(0, room.tex); gl.generateMipmap(gl.TEXTURE_2D)
    drawGeo()
    // the face
    out(faceT); full(pFace); let u = pFace.u; bind(0, camera, u.cam); gl.bindSampler(0, smp); bind(1, geo.tex, u.geo); bind(2, noiseT, u.noiseT); bind(3, room.tex, u.room); bind(4, lightT.tex, u.lightT)
    gl.uniform2f(u.size, W, H); gl.uniform1f(u.time, t); gl.uniform4f(u.fO, f.ox, f.oy, f.S, f.chin); gl.uniform4f(u.fA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.fL, f.up, f.low, f.cl, f.cr)
    const br = i => [(across(BROW[i][0][0]) + across(BROW[i][0][1])) / 2, (down(BROW[i][0][0]) + down(BROW[i][0][1])) / 2, (across(BROW[i][1][0]) + across(BROW[i][1][1])) / 2, (down(BROW[i][1][0]) + down(BROW[i][1][1])) / 2]
    gl.uniform4f(u.mT, ...act.mT); gl.uniform4f(u.mU, ...act.mU); gl.uniform4f(u.hd, ...act.hd); gl.uniform4f(u.bR, ...br(0)); gl.uniform4f(u.bL, ...br(1)); gl.uniform4f(u.bA, ...act.bA); gl.uniform4f(u.nS, ...act.nS); gl.uniform4f(u.cry, act.cry[0], act.cry[1], act.cry[2], act.cry[3] * smooth(0, 1, grip))
    gl.uniform4fv(u.eC, act.eC); gl.uniform4fv(u.eS, act.eS); gl.uniform4fv(u.eD, act.eD); gl.uniform4fv(u.eB, act.eB); tri(); gl.bindSampler(0, null)
    // water
    build(t); const hoses = blobV.n > 0
    if (hoses) { out(wet); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); gl.useProgram(pBlob.p); gl.uniform2f(pBlob.u.size, W, H); bind(0, noiseT, pBlob.u.noiseT); upload(gl, blobV); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, blobV.n); gl.disable(gl.BLEND) }
    const wetOn = t >= T.water && level < 9e4
    if (wetOn) { gl.bindTexture(gl.TEXTURE_2D, simT); gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, NX, NZ, gl.RGBA, gl.FLOAT, grid) }
    drawDuck(t)
    // the picture
    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pComp); u = pComp.u
    ;[[faceT.tex, u.face], [env.tex, u.env], [geo.tex, u.geo], [simT, u.sim], [wet.tex, u.wet], [duckT.tex, u.duck], [noiseT, u.noiseT], [room.tex, u.room], [lightT.tex, u.lightT]].forEach(([x, l], i) => bind(i, x, l))
    const [vx, vz] = vortexAt(), vp = project(vx * world.S, 0, vz)
    gl.uniform2f(u.size, W, H); gl.uniform1f(u.time, t); gl.uniform4f(u.cm, world.xc, world.yc, DIST, world.S); gl.uniform4f(u.wt, level, wetOn ? 1 : 0, smooth(T.water, T.water + .5, t), act.cry[3]); gl.uniform4f(u.gr, .5 / Xm, 1 / (NEAR + FAR), NEAR, FAR); gl.uniform4fv(u.dk, uDk); gl.uniform4fv(u.dw, uDw); gl.uniform4f(u.vx, vp[0], vortex(t), t * 21, vz); gl.uniform4f(u.fO, f.ox, f.oy, f.S, 0); gl.uniform4f(u.fA, f.ex, f.ey, 0, 0); gl.uniform2f(u.gate, hoses ? 1 : 0, mix(-NEAR, FAR, Math.sqrt(smooth(T.water + .02, T.water + .75, t)) * (1 - smooth(4.72, T.out, t)))); tri()
    if (dropV.n) { gl.useProgram(pDrop.p); u = pDrop.u; bind(0, faceT.tex, u.face); bind(1, room.tex, u.room); bind(2, lightT.tex, u.lightT); gl.uniform2f(u.size, W, H); upload(gl, dropV); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, dropV.n); gl.disable(gl.BLEND) }
    gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart, length: END}
}
