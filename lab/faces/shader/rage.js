// "Rage" face effect: the streamer boils over like a kettle. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
import {readJaws} from './ready-jaws.js'
import {HINGE} from './jaws-bake.js'
import {readPicture} from './ready-picture.js'
import {readHorn} from './ready-horn.js'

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
precision highp int;
`
const COLOR = `float sq(float x){ return x*x; } vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
// ---------------------------------------------------------------- the smoke: a baked atlas of real little volumes
// 4 shapes x 16 ages. Every cell is a cloud of 3D density marched once with six lamps around it (left, right, top, bottom, front, back),
// so a sprite can later be lit from any side and shades itself like a volume. Baked by smoke-bake.js, smoke.mjs writes them for the phone too.
// one puff on the screen: two ages of the atlas mixed, lit by the lamp of the scene, the light from everywhere, the fire and the red face
const VS_SMOKE = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; layout(location=3) in vec4 d; // x y z(S) opacity | two half-axes, px | age shape shadow heat | albedo seed erosion -
uniform vec2 size; uniform sampler2D env, lightT; uniform vec4 fire, blush; uniform float S, rough; uniform int slot; // fire, blush: x y z(S) power | rough: pixels of the frame in one of this picture
out vec2 u0, u1, un, suv; out float z; flat out float mixA, al, heat, erode, lod; flat out vec3 alb, key, kdir, amb, back, hot, hdir, red, rdir;
vec3 turn(vec3 L,vec2 u,vec2 v){ return vec3(dot(L.xy,u),dot(L.xy,v),L.z); }
void main(){
  vec2 q=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1., p=a.xy+b.xy*q.x+b.zw*q.y; suv=vec2(p.x/size.x,1.-p.y/size.y); gl_Position=vec4(suv*2.-1.,0,1); z=a.z;
  float f=clamp(c.x,0.,1.)*14.999, i=floor(f), s=c.y*16.; mixA=f-i; vec2 e=q*.5+.5; float n0=s+i, n1=n0+1.; u0=(vec2(mod(n0,8.),floor(n0/8.))+e)*.125; u1=(vec2(mod(n1,8.),floor(n1/8.))+e)*.125;
  un=q*.17+vec2(d.y,d.y*.37); lod=log2(43.52*rough/max(min(length(b.xy),length(b.zw)),1.)); al=a.w; heat=c.w; erode=d.z; alb=vec3(d.x);
  vec2 u=normalize(b.xy), v=normalize(b.zw);
  vec4 lampK=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb,texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); key=mix(vec3(dot(lampK.rgb,vec3(.3,.59,.11))),lampK.rgb,.6)*c.z*1.45; kdir=turn(normalize(vec3(lampK.w*.75,-.62,.55)),u,v);
  vec2 cu=vec2(a.x/size.x,1.-a.y/size.y); vec3 m=textureLod(env,vec2(.5,.62),7.).rgb, n=textureLod(env,clamp(cu,.03,.97),4.5).rgb; amb=m*m*(.55+.45*c.z); back=n*n;
  vec3 F=vec3(fire.xy-a.xy,(fire.z-a.z)*S)/S; float l=length(F); hdir=turn(F/max(l,.01),u,v); hot=vec3(1.,.36,.08)*fire.w/(.06+l*l);
  vec3 R=vec3(blush.xy-a.xy,(blush.z-a.z)*S)/S; l=length(R); rdir=turn(R/max(l,.01),u,v); red=vec3(1.,.10,.05)*blush.w/(.12+l*l); } `
const FS_SMOKE = `in vec2 u0, u1, un, suv; in float z; flat in float mixA, al, heat, erode, lod; flat in vec3 alb, key, kdir, amb, back, hot, hdir, red, rdir; uniform sampler2D puffA, puffB, noiseT, geo; out vec4 o;
float six(vec4 A,vec4 B,vec3 L){ vec3 k=L*L; return k.x*(L.x>0.?A.x:A.y)+k.y*(L.y>0.?A.z:A.w)+k.z*(L.z>0.?B.x:B.y); }
vec3 blackbody(float t){ return vec3(1.,.20,.018)*t*t*1.15+vec3(1.,.50,.09)*pow(t,5.)*1.15+vec3(1.,.80,.40)*pow(t,12.)*.7; }
void main(){
  vec4 A0=texture(puffA,u0), A1=texture(puffA,u1), B0=texture(puffB,u0), B1=texture(puffB,u1), A=mix(A0,A1,mixA), B=mix(B0,B1,mixA); if(B.z<.004) discard;
  float n=textureLod(noiseT,un,max(lod,0.)).r*.6+textureLod(noiseT,un*2.7,max(lod+1.43,0.)).g*.4, k=smoothstep(0.,.55+.75*erode,B.z*(1.+erode)+ (n-1.)*erode*1.45+.02); k*=al;
  vec4 g=textureLod(geo,suv,0.); k*=mix(1.,smoothstep(-.11,.07,z-g.z),smoothstep(.3,1.3,g.a)); // hidden behind the head, soft where it touches it
  vec3 c=alb*(key*six(A,B,kdir)*1.25 + amb*(A.x+A.y+A.z*2.+A.w*.6+B.x*1.4)*.17 + back*B.y*.55 + hot*six(A,B,hdir) + red*six(A,B,rdir));
  if(heat>0.){ float t=clamp((B.w/max(B.z,.02)-.12+(n-.5)*.5)*heat,0.,1.3); c=c*(1.-.85*min(heat,1.))+blackbody(t)*B.z*1.35; }
  o=vec4(c,B.z)*k; } `
// its shadow and heat for the picture behind
const VS_SHADE = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; layout(location=3) in vec4 d; uniform vec2 size; uniform vec3 lamp; uniform float S; out vec2 q; flat out vec2 k;
void main(){ q=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; float h=clamp(a.z-.12,.03,.55); vec2 p=a.xy-lamp.xy/lamp.z*h*S*.8+(b.xy*q.x+b.zw*q.y)*1.15; k=vec2(a.w*.55*smoothstep(-.4,.1,a.z)/(1.+h*1.2),a.w); gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); } `
const FS_SHADE = `in vec2 q; flat in vec2 k; out vec4 o; void main(){ float r=dot(q,q), g=max(exp(-r*3.2)-.041,0.); o=vec4(g*k.y,0,0,g*k.x); } `

// the tired ring: a small torus of smoke, marched directly, it rolls through itself
const VS_RING = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform sampler2D lightT, env; out vec2 X; flat out vec4 form, lampK; flat out vec3 amb; flat out vec2 fade; // x y px, px in one S, slot | radius, thickness, tilt, roll | opacity, falling apart
void main(){ vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; form=b; fade=c.xy; X=z*(b.x+b.y*2.1); vec2 p=a.xy+X*a.z; int slot=int(a.w+.5); lampK=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb,texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); amb=textureLod(env,vec2(.5,.62),7.).rgb; amb*=amb; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); } `
const FS_RING = `in vec2 X; flat in vec4 form, lampK; flat in vec3 amb; flat in vec2 fade; uniform sampler2D noiseT; out vec4 o;
float dens(vec3 v,float c,float s){ vec3 p=vec3(v.x,v.y*c-v.z*s,v.y*s+v.z*c); float a=atan(p.y,p.x+1e-5), l=length(p.xy)-form.x*(1.+.05*sin(a*3.+form.w*.6)+.03*sin(a*5.-form.w)), r=length(vec2(l,p.z)); if(r>form.y*2.) return 0.;
  float b=atan(p.z,l+1e-5)-form.w, n=textureLod(noiseT,vec2(a*.4774648,b*.1591549+a*.1591549),0.).r*.62+textureLod(noiseT,vec2(a*1.1140846+.3,b*.3183099),0.).g*.38; // whole numbers of turns: no seam
  return smoothstep(0.,.45,1.-r/form.y+(n-.5)*(1.1+fade.y)-fade.y*.30); }
void main(){ float c=cos(form.z), s=sin(form.z); vec3 L=normalize(vec3(lampK.w*.75,-.62,.55)); float h=form.x*abs(s)+form.y*1.8, dz=2.*h/26., T=1., lit=0., up=0., k=30./(.05+form.y);
  for(int i=0;i<26;i++){ vec3 p=vec3(X,h-dz*(float(i)+.5)); float d=dens(p,c,s); if(d<.01) continue; float q=dz*k*.045, tr=exp(-d*q*2.2), od=0.; for(int j=1;j<4;j++) od+=dens(p+L*form.y*.42*float(j),c,s); float g=T*(1.-tr); lit+=g*(.70*exp(-od*.85)+.30*exp(-od*.18)); up+=g*(.6-.4*clamp(p.y/form.x,-1.,1.)); T*=tr; }
  o=vec4((lampK.rgb*lit*1.35+amb*up*.9)*.92,1.-T)*fade.x; } `

// two ready pictures: light from the left, right, top, bottom | from the front, the back, density, heat
async function smokePictures(gl) {
  const tex = []
  for (const name of ['light', 'body']) {
    const {width, height, pixels} = await readPicture(`/smoke/smoke-${name}.bin`), t = gl.createTexture()
    gl.bindTexture(gl.TEXTURE_2D, t); gl.texStorage2D(gl.TEXTURE_2D, 5, gl.RGBA8, width, height); gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, width, height, gl.RGBA, gl.UNSIGNED_BYTE, pixels); gl.generateMipmap(gl.TEXTURE_2D)
    for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, a, b)
    tex.push(t)
  }
  return {tex}
}
// ---------------------------------------------------------------- shaders of the face and of the final picture
const VS_GEO = `layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float depth; out vec4 v; out float z;
void main(){ v=b; z=-a.z*depth; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., clamp(a.z*depth*.4,-.98,.98), 1);} `
const FS_GEO = `in vec4 v; in float z; out vec4 o; void main(){ vec3 n=normalize(v.xyz+vec3(0,0,1e-4)); o=vec4(n.xy, z, v.w); } `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `
// a row per face, texels: key light, mean of the picture, side of the light, skin of the brighter cheeks; blended into the old value, so it moves slowly
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks[4], share, lamp; out vec4 o;
void main(){
  int f=int(gl_FragCoord.y), i=int(gl_FragCoord.x); vec4 q=cheeks[f];
  vec3 a=textureLod(env,q.xy,2.5).rgb, b=textureLod(env,q.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6);
  vec3 r=i==0?c*clamp(m*m*lamp.x+dot(mean,w)*.35+lamp.y,lamp.z,lamp.w):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):max(a*a,b*b);
  o=vec4(r, f==0?share.x:f==1?share.y:f==2?share.z:share.w); } `

const OTHERS = `uniform vec4 other[3];
float ownAt(vec2 p, float own){ float a=1.; for(int j=0;j<3;j++) if(other[j].w>0.) a*=mix(1.,smoothstep(.0,.10,length(p-other[j].xy)/max(other[j].z,1.)-own),other[j].w); return a; }
`
const WARP = `
uniform vec4 fO, fA, fL, mA, mB, fC, fN, fE, fH, fB[2], fV[4]; uniform vec4 mood, stir; uniform vec2 eyeW, drop; uniform vec4 eyeH;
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
  { vec2 e=q-fN.xy; float g=exp(-e.x*e.x/.0075-sq(e.y-.012)/.0022); q.x-=e.x*.36*fN.z*g; q.y+=(.010+e.y*.25)*fN.z*g; q.y+=.020*fN.w*exp(-e.x*e.x/.004-sq(e.y+.05)/.008); } // nostrils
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
// half-size buffers around the face. A: where to take the picture from (S), mouth, height of the opening here | B: slope of the relief, folds, vein. A pixel belongs to the nearest face, a fading one gives its place away
const FS_FACE = COLOR + WARP + OTHERS + `in vec2 uv; flat in vec2 bare; uniform vec2 size, middle; uniform sampler2D noiseT; uniform float vein, shown; uniform vec4 rootAt; uniform vec2 rootK; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
float seg(vec2 p,vec2 a,vec2 b){ vec2 d=b-a; return length(p-a-d*clamp(dot(p-a,d)/dot(d,d),0.,1.)); }
vec2 veinAt(vec2 q,int n){ // swollen branching vessel: height, core
  vec4 a=fV[n*2], b=fV[n*2+1]; float w=.0135*(1.+.35*vein); q+=(textureLod(noiseT,q*1.7+float(n)*.3,0.).rg-.5)*.034;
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
    float v=clamp((y+.165)/.215,0.,1.), d=(px*.115-max(mA.x-1.,0.)*.13*v-(.070+.085*pow(v,.62)))*.9, a=fN.w*sin(v*3.1416); float f=exp(-d*d/.00022)*a; h+=-.0095*f+.011*exp(-sq((d-.026)/.022))*a; fold+=f*.6; // from the nostril round the mouth
    vec2 e=vec2((px-1.80)*.115,y-.015); h+=(n==0?fC.x:fC.y)*.046*exp(-dot(e,e)/.0090);
    e=vec2((px-2.75)*.115,y-.085); h+=fC.z*.020*exp(-e.x*e.x/.0016-e.y*e.y/.0060); // jaw muscle
    float on=vein*bare[n]; if(on>0.){ vec2 vn=veinAt(q,n)*on; h+=vn.x; ves=max(ves,vn.y); } }
  for(int n=0;n<2;n++) if(rootK.x+rootK.y>0.){ vec2 e=q-(n==0?rootAt.xy:rootAt.zw); float d=length(e*vec2(1.,1.1)); h+=.040*rootK.x*exp(-d*d/.0042); d+=(textureLod(noiseT,q*2.6+float(n)*.4,0.).r-.5)*.07; float r=(d-.095)/.036; h+=.009*rootK.y*exp(-r*r); fold+=.55*exp(-d*d/.0060)*rootK.y+.30*rootK.x*exp(-d*d/.0022); }
  { float dy=q.y-(fL.y+mA.z)*.5-fO.w*.40, x=q.x-mB.w; float f=exp(-dy*dy/.00025-x*x/.006)*fC.w; h-=.008*f; fold+=f*.4; h+=.014*exp(-sq(q.y-fO.w*.78-mA.z)/.0030-x*x/.0050)*fC.w; } // the chin is pushed up
  return h; }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, b=min(P,size-P)/min(size.x,size.y), be=1.-exp(-b/.05), q=face(P); float r=length(P-middle)/fO.z, own=ownAt(P,r/max(shown,.001)); if(own<=0.) discard;
  float edge=be.x*be.y*(1.-smoothstep(.70,1.0,r))*own; A=B=vec4(0); if(edge<=0.) return;
  vec2 q0=q; q=mix(q,before(q),edge); vec2 d=mix(q0,warp(q),edge)-q0;
  float f,v,f1,v1,e=2./fO.z, h=relief(q,f,v); vec2 g=vec2(relief(q+vec2(e,0),f1,v1)-h,relief(q+vec2(0,e),f1,v1)-h)/e; g/=1.+length(g)*.45; g*=edge;
  vec4 l=lens(q); A=vec4(d*shown, holeAt(q)*edge*shown, min(q.y-l.x,l.y-q.y)); B=vec4(g,f*edge,v*edge)*shown; } `

const FS_COMP = COLOR + `in vec2 uv; out vec4 o;
uniform sampler2D cam, env, warpA, warpB, geo, noiseT, smoke, shade, tile, lightT, horn; uniform vec3 hornK; // are there any, glow, how small a copy is a pixel of the shadow
 uniform vec2 size;
uniform vec4 fO[4], fA[4]; // middle of the mouth, size, how much of the effect is there | across the face, half widths of the eyes
uniform vec4 shake;   // shift px, zoom, heat of the air
uniform vec4 wave[4]; // blast: x y radius px, strength px
uniform vec4 flush;   // height of the column (face units, y), strength, beat, glow in the mouth
uniform vec4 sootK;   // strength, height from which it has fallen off, time, smoke is hot 0..1
uniform vec4 fire[4]; // x y z(S) power
uniform vec4 teeth[4];// centre px, size px, on
uniform vec4 mouth[4];// cave, how far it is open, low lip, width
uniform vec4 look[4]; // eyes right, left (face units)
uniform vec4 whole;   // show, size of the swirls of hot air, share of the denture picture for a face, its size
vec2 toUv(vec2 p){ return vec2(p.x/size.x,1.-p.y/size.y); }
vec4 soft(sampler2D t,vec2 u){ // smooth enlargement of the small smoke picture: four reads
  vec2 ts=vec2(textureSize(t,0)), p=u*ts-.5, i=floor(p), f=p-i, f2=f*f, f3=f2*f; vec2 w0=(1.-3.*f+3.*f2-f3)/6., w1=(4.-6.*f2+3.*f3)/6., w3=f3/6., w2=1.-w0-w1-w3, g0=w0+w1, g1=w2+w3, h0=(i-.5+w1/g0)/ts, h1=(i+1.5+w3/g1)/ts;
  return (textureLod(t,h0,0.)*g0.x+textureLod(t,vec2(h1.x,h0.y),0.)*g1.x)*g0.y+(textureLod(t,vec2(h0.x,h1.y),0.)*g0.x+textureLod(t,h1,0.)*g1.x)*g1.y; }
vec3 tone(vec3 c){ return mix(c,.60+.40*(1.-exp(-(c-.60)/.40)),step(.60,c)); }
void main(){
  float mn=min(size.x,size.y); vec2 P=vec2(uv.x,1.-uv.y)*size, mid=size*.5; P=mid+(P-mid)/shake.z+shake.xy; vec2 us=toUv(P);
  vec2 b=min(P,size-P)/mn, be=1.-exp(-b/.05); float edge=be.x*be.y;
  // hot air bends what is behind it
  vec4 sh=textureLod(shade,us,0.); vec2 hz=vec2(0); float air=sh.r*.030+shake.w;
  if(air>0.){ vec2 h=P/whole.y; vec2 n1=textureLod(noiseT,h*vec2(1.5,.9)+vec2(0,sootK.z*1.5),0.).rg-.5, n2=textureLod(noiseT,h*vec2(3.4,2.2)+vec2(.3,sootK.z*2.6),0.).ba-.5; hz=(n1*.6+n2*.4)*air*whole.y*edge; }
  for(int i=0;i<4;i++) if(wave[i].w>0.){ vec2 d=P-wave[i].xy; float l=length(d)+1., k=(l-wave[i].z)/(fO[i].z*.13); hz+=d/l*wave[i].w*exp(-k*k)*k*edge; }
  P+=hz; vec2 u=toUv(P);
  // whose place it is
  int n=0; float r=1e9, r2=1e9; for(int i=0;i<4;i++) if(fO[i].w>0.){ float d=length(P-fO[i].xy+vec2(-fA[i].y,fA[i].x)*fO[i].z*.12)/(fO[i].z*max(fO[i].w,.001)); if(d<r){ r2=r; r=d; n=i; } else r2=min(r2,d); }
  vec4 O=fO[n], A=vec4(0), B=vec4(0); float S=O.z, on=smoothstep(.0,.10,r2-r)*O.w; vec2 ex=fA[n].xy, ey=vec2(-ex.y,ex.x), q=(P-O.xy)/S, Q=P; q=vec2(dot(q,ex),dot(q,ey)); bool isNear=r*O.w<1.6;
  if(isNear){ A=textureLod(warpA,u,0.); B=textureLod(warpB,u,0.); Q+=(ex*A.x+ey*A.y)*S; }
  vec4 G=textureLod(geo,toUv(Q),0.); vec3 raw=textureLod(cam,toUv(Q),0.).rgb, c=lin(raw); float cover=smoothstep(.2,1.2,G.a);
  vec3 N0=vec3(G.xy,sqrt(max(0.,1.-dot(G.xy,G.xy)))), N=normalize(vec3(-(ex*B.x+ey*B.y),1.)), sun=vec3(0,0,1), key=vec3(0);
  if(isNear){
  vec2 s=q+A.xy; key=texelFetch(lightT,ivec2(0,n),0).rgb; sun=normalize(vec3((texelFetch(lightT,ivec2(2,n),0).r*2.-1.)*.55,-.62,.72)); vec3 skin2=texelFetch(lightT,ivec2(3,n),0).rgb, skin=sqrt(skin2); float lodS=8.-log2(S);
  // what is skin: the colour of the cheek, on the face or below it
  float lc=dot(raw,vec3(1)), ls=dot(skin,vec3(1)); vec3 dq=raw/(lc+.05)-skin/(ls+.05);
  float faceIn=smoothstep(1.25,1.9,G.a), neck=smoothstep(.10,.30,q.y)*(1.-smoothstep(.30,.62,abs(q.x)))*(1.-smoothstep(.75,1.25,q.y)); // the neck too
  float eyes=1.-smoothstep(.7,1.15,min(length((s-look[n].xy)/vec2(fA[n].z*1.18,.034)),length((s-look[n].zw)/vec2(fA[n].w*1.18,.034))));
  float like=(1.-smoothstep(.26,.62,length(dq)*3.4*smoothstep(.10,.5,lc)))*smoothstep(.08,.30,lc/ls), sk=max(like*max(faceIn,neck),faceIn*.80*smoothstep(.02,.16,lc/ls)); sk*=(1.-eyes*.85)*on;
  float big=max(textureLod(noiseT,s*1.3+.2,max(lodS+.38,0.)).r*.55+textureLod(noiseT,s*3.1,max(lodS+1.63,0.)).g*.45,0.);
  // relief of the folds and the swelling, lit by the lamp of the scene
  float df=dot(N,sun)/sun.z; vec3 dark=pow(vec3(clamp(df,.10,1.9)),vec3(.80,1.05,1.10)); c*=mix(vec3(1),dark,.92*mix(.45,1.,like)*step(.001,cover)); c*=1.-vec3(.30,.45,.45)*clamp(B.z,0.,1.);
  // blood: a hot column that rises like in a thermometer
  float yy=q.y+(big-.5)*.16+.018*sin(q.x*21.+sootK.z*5.), col=1.-smoothstep(-.05,.10,flush.x-yy), front=exp(-sq((flush.x+.03-yy)/.075));
  float blood=clamp(col*(.80+.45*(big-.4)),0.,1.)*flush.y*sk; float lv=lum(c);
  vec3 redc=vec3(1.18,.30,.235)*mix(vec3(lv),c,.35)*1.10; c=mix(c,redc,blood*.90);
  float heat=flush.y*sk*(front*.9+col*(.30+.40*flush.z)); c+=vec3(.34,.030,.012)*heat*(.18+.82*lv/(lv+.12))*(.35+lum(key));  // glows from inside
  { vec3 H=normalize(sun+vec3(0,0,1)); vec3 Nn=normalize(vec3(N0.xy*.9+N.xy*.8,N0.z)); c+=key*(pow(max(dot(Nn,H),0.),38.)*.16)*blood*(.5+big)*smoothstep(.25,.8,lc/ls); } // hot skin sweats
  c=mix(c,c*vec3(.86,.62,.74),clamp(B.w,0.,1.)*.55*sk);
  // soot: black dust, thick round the mouth, clean where the eyes were shut
  if(sootK.x>0.&&faceIn>0.){ float d=textureLod(noiseT,s*2.3+.4,max(lodS+1.2,0.)).b*.5+textureLod(noiseT,vec2(.8*s.x-.6*s.y,.6*s.x+.8*s.y)*5.3,max(lodS+2.41,0.)).a*.3+textureLod(noiseT,vec2(.6*s.x-.8*s.y,.8*s.x+.6*s.y)*9.7,max(lodS+3.28,0.)).r*.2, rm=length((s-vec2(0,-.03))*vec2(1.,.85));
    vec2 e0=(s-look[n].xy)/vec2(.125,.070), e1=(s-look[n].zw)/vec2(.125,.070); float shut=max(exp(-pow(dot(e0,e0),1.5)),exp(-pow(dot(e1,e1),1.5)));
    // director: a blast mark, not a mask - soot rays from the mouth and a few smudges, most of the skin stays clean
    vec2 v=s-vec2(0,-.02); float a=atan(v.y,v.x+1e-5)*.1591549, ray=textureLod(noiseT,vec2(a*3.,rm*.35+.17),1.).r*.6+textureLod(noiseT,vec2(a*7.,rm*.55+.6),1.).g*.4, big2=textureLod(noiseT,s*.9+.63,1.).r;
    float core=smoothstep(.30,.72,1.02-rm*2.15+(ray-.5)*1.5+(d-.5)*.35), spot=smoothstep(.60,.76,big2*.62+d*.42)*(1.-smoothstep(.62,.85,rm))*(1.-smoothstep(.20,.29,abs(s.x)))*.75;
    float m=max(core,spot)*(1.-shut)*(.72+.56*(d-.3)), fall=smoothstep(-.02,.05,s.y-sootK.y+(d-.5)*.35); m*=sootK.x*max(like,faceIn*.55)*faceIn*(1.-eyes)*fall*on;
    vec3 sc=vec3(.030,.027,.025)*(.35+lum(c)/max(lum(skin2),.02))+.004*key; c=mix(c,mix(c*.30,sc,.55),clamp(m,0.,.86)); }
  }
  // light of the fire on the head, the neck and what is near
  if(sootK.w>0.){ vec3 nn=normalize(vec3(N0.xy+N.xy*.6,N0.z)), way=(c/(lum(c)*.55+.06)*.10+.05)*vec3(1.,.42,.13)*mix(.25,1.,cover); for(int i=0;i<4;i++) if(fire[i].w>0.){ vec3 F=vec3((fire[i].xy-P)/fO[i].z,fire[i].z-max(G.z,-.3)*cover); float l2=dot(F,F), nl=mix(.5,max(dot(nn,F/sqrt(l2))*.85+.15,0.),cover); c+=way*fire[i].w*nl/(.10+l2); } }
  // shadow of the smoke
  c*=1.-vec3(.62,.58,.55)*min(sh.a*1.1,1.)*edge;
  // mouth
  float hole=isNear?A.z*mouth[n].x:0.; if(hole>.002){
    float in1=A.w, deep=smoothstep(0.,.07,in1), open=mouth[n].y, tw=mouth[n].w, g=flush.w; vec3 e=lin(textureLod(env,u,5.).rgb), K=key*.6; vec2 l=q-vec2(0.,mouth[n].z);
    vec3 t=mix(vec3(.06,.011,.010)*(K*.8+e),vec3(.012,.003,.003),deep);
    float tx=l.x/(tw*.62), ty=(l.y+.030)/.085, tn=1.-tx*tx*tx*tx-ty*ty; if(tn>0.){ float gr=textureLod(noiseT,q*13.,1.5).r, bk=smoothstep(-1.02,-.1,ty); vec3 nt=normalize(vec3(tx*.8-sign(tx)*.5*exp(-abs(tx)*9.),ty*1.1-.25,.65)); vec3 tg=vec3(.34,.070,.065)*(K*max(dot(nt,sun)+.25,0.)+e)*mix(.10,1.,bk*bk)*(.8+.4*gr)+K*.28*pow(max(dot(nt,normalize(sun+vec3(0,0,1))),0.),26.)*(.4+1.2*gr*gr)*bk; t=mix(t,tg,smoothstep(0.,.3,tn)*smoothstep(.075,.14,open)); t+=vec3(1.,.25,.04)*g*.5*(1.-bk)*smoothstep(0.,.3,tn); }
    vec2 gc=(l+vec2(0.,open*.52))/vec2(tw*.75,open*.36+.01); float gd=dot(gc,gc), fl=textureLod(noiseT,q*5.+vec2(0,sootK.z*2.5),0.).r; t+=(vec3(1.,.20,.02)*exp(-gd*1.1)*1.3+vec3(1.,.62,.18)*exp(-gd*3.)*1.6)*g*(.5+fl); // fire coming up the throat
    vec2 tq=(P-teeth[n].xy)/(teeth[n].z*.92); tq.y=-tq.y; if(teeth[n].w>0.&&max(abs(tq.x),abs(tq.y))<1.){ vec2 cell=whole.z<1.?vec2(n&1,n>>1)*.5+.25:vec2(.5); vec4 T=textureLod(tile,cell+tq*.5*whole.z,max(log2(whole.w*whole.z/(teeth[n].z*1.84)),0.)); vec3 tc=lin(T.rgb/max(T.a,.01)); tc*=mix(vec3(.16,.10,.09),vec3(1.),smoothstep(-.002,.030,in1)); tc+=tc*vec3(1.,.35,.08)*g*1.5; t=mix(t,tc,T.a); }
    c=mix(c,t,hole); }
  // horns: their shadow on the head, their light around, themselves
  if(hornK.x>0.){ vec4 h=textureLod(horn,u,0.); float cv=isNear?cover:0.; vec2 so=vec2(-sun.x*.05,.07)*(isNear?S:0.)/size; float sd=textureLod(horn,u+so*.55,hornK.z).a*.6+textureLod(horn,u+so*1.4,hornK.z+1.2).a*.55; c*=1.-vec3(.66,.72,.74)*min(sd,1.)*mix(.12,1.,cv);
    if(hornK.y>0.){ vec4 g1=textureLod(horn,u,hornK.z+.6), g2=textureLod(horn,u,hornK.z+2.4); vec3 a=max(g1.rgb-g1.a*.27,0.), b2=max(g2.rgb-g2.a*.27,0.); c+=(a*a*2.2*vec3(1.,.55,.4)+b2*b2*5.*vec3(1.,.42,.25))*hornK.y*(.35+c*2.2*cv+.25*(1.-cv)); }
    vec3 hc=h.rgb/max(h.a,.004); hc=hc*hc*4.; hc=tone(hc); c=mix(c,hc,h.a); }
  // smoke and fire over everything
  vec2 us2=toUv(P-hz*.6); vec4 m=soft(smoke,us2); vec3 mc=tone(m.rgb/max(m.a,.002))*min(m.a,1.); c=c*(1.-min(m.a,1.))+mc;
  if(sootK.w>0.){ vec3 g=textureLod(smoke,us2,3.).rgb*.55+textureLod(smoke,us2,4.6).rgb*.6; c+=max(g-g.b*1.4,0.)*.16*sootK.w; } // glow of the flame in the lens
  if(whole.x<1.) c=mix(lin(texture(cam,uv).rgb),c,whole.x); o=vec4(sqrt(max(c,0.)),1.); } `

// sparks and falling soot, full size
const VS_BIT = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 z; flat out vec4 k; void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; k=b; float l=length(a.zw); vec2 e=l>.01?a.zw/l:vec2(1,0), n=vec2(-e.y,e.x); vec2 p=a.xy+e*z.x*(l*.5+b.x)+n*z.y*b.x; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); } ` // place, streak | radius, light, darkness, heat
const FS_BIT = `in vec2 z; flat in vec4 k; out vec4 o; void main(){ float d=max(1.-dot(z,z),0.); vec3 c=(vec3(1.,.42,.09)*k.w+vec3(1.,.85,.5)*k.w*k.w*pow(d,3.))*k.y*d; o=vec4(c,min(k.z*d*2.,1.)); } `

// the denture tile
const VS_TEETH = `layout(location=0) in vec3 a; layout(location=1) in vec3 b; layout(location=2) in vec4 c; uniform sampler2D lightT; uniform vec2 jaw; uniform vec3 turn[3], cell; uniform int slot;
out vec3 n, m; out vec4 info; flat out vec4 key; flat out vec3 amb, sun; // jaw: angle, depth of the hinge | cell: where to in the picture, how large
void main(){ float co=cos(jaw.x), si=sin(jaw.x); vec3 p=a, v=b; p.z-=jaw.y; p.yz=vec2(p.y*co+p.z*si,p.z*co-p.y*si); v.yz=vec2(v.y*co+v.z*si,v.z*co-v.y*si); p.z+=jaw.y-.16;
  p=turn[0]*p.x+turn[1]*p.y+turn[2]*p.z; v=turn[0]*v.x+turn[1]*v.y+turn[2]*v.z; n=vec3(v.x,-v.y,v.z); m=a; info=c; key=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb,texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); amb=texelFetch(lightT,ivec2(1,slot),0).rgb; sun=normalize(vec3(key.w*.55,-.62,.72)); gl_Position=vec4(cell.xy+p.xy*4.2/(4.2-p.z)/.92*cell.z,-p.z*.6,1); } `
const FS_TEETH = COLOR + `in vec3 n, m; in vec4 info; flat in vec4 key; flat in vec3 amb, sun; uniform sampler2D noiseT; out vec4 o;
void main(){ bool tooth=info.y>.5; vec4 nz=texture(noiseT,(tooth?vec2(info.y*.37+m.x*.55+m.z*.4,m.y*.5):vec2(m.x*1.3+m.z*.9,m.y*1.6+m.z*.5))); vec3 N=normalize(normalize(n)+vec3(nz.xy-.5,0.)*(tooth?.07:.14)); N.z=max(N.z,.02); N=normalize(N);
  vec3 K=mix(vec3(lum(key.rgb)),key.rgb,.4), am=mix(vec3(lum(amb)),amb,.4)*1.1+K*.14; float nl=dot(N,sun), occ=info.x*mix(1.,.35,info.w); vec3 c;
  if(tooth){ float v=info.z; vec3 base=mix(vec3(.90,.74,.52),vec3(1.,.95,.85),smoothstep(.0,.42,v)), w=vec3(.50,.42,.34), d=max((nl+w)/(1.+w),0.); c=base*(K*d*.95+am)*pow(vec3(occ),vec3(.75,1.02,1.12)); }
  else { vec3 w=vec3(.62,.24,.26), d=max((nl+w)/(1.+w),0.); c=mix(vec3(.55,.12,.12),vec3(.80,.28,.27),nz.z)*(K*d*.9+am*.8)*pow(vec3(occ),vec3(.80,1.10,1.06)); }
  vec3 H=normalize(sun+vec3(0,0,1)); float nh=max(dot(N,H),0.); c+=K*(pow(nh,160.)*.9+pow(nh,24.)*.10)*smoothstep(.15,.75,occ); if(!tooth) c*=mix(.025,1.,smoothstep(-.03,.20,m.z)); o=vec4(sqrt(c),1.); } `
// ---------------------------------------------------------------- the horns, baked by horn/bake.py from a model made by Tripo
const VS_HORN = `layout(location=0) in vec3 a; layout(location=1) in vec3 b; layout(location=2) in vec3 c; uniform vec3 ax[3], root; uniform vec2 form; uniform vec2 size; uniform float S; uniform sampler2D lightT; uniform int slot; // axes: x right, y down, z to the viewer | root px px z(S) | length, side: -1 or 1, less when there is no room
out vec3 n, w, l; out vec3 t; out vec4 suv; flat out vec3 key, sun, amb;
void main(){ vec3 p=a*form.x; p.x*=form.y; vec3 m=b; m.x*=form.y; vec3 d=ax[0]*p.x+ax[1]*p.y+ax[2]*p.z; l=a; n=ax[0]*m.x+ax[1]*m.y+ax[2]*m.z; t=c; w=vec3(root.xy/S,root.z)+d; float k=1./max(1.-d.z/2.6,.4); vec2 q=root.xy+d.xy*S*k; w.xy=q/S;
  suv=vec4(q.x/size.x,1.-q.y/size.y,0,0); key=texelFetch(lightT,ivec2(0,slot),0).rgb; amb=texelFetch(lightT,ivec2(1,slot),0).rgb; sun=normalize(vec3((texelFetch(lightT,ivec2(2,slot),0).r*2.-1.)*.75,-.62,.60)); gl_Position=vec4(suv.xy*2.-1.,clamp(-w.z*.4,-.98,.98),1); } `
const FS_HORN = COLOR + `in vec3 n, w, t, l; in vec4 suv; flat in vec3 key, sun, amb; uniform sampler2D colorT, reliefT, noiseT, geo, env, cam; uniform vec2 size; uniform vec4 fire, heat; uniform vec2 life; out vec4 o; // fire: x y(S) z power | heat: front from root to tip, strength, time, glow of the blood | life: shown, seed
vec3 hot(float t){ return vec3(1.,.085,.008)*smoothstep(.05,.55,t)*t*1.5+vec3(1.,.42,.06)*pow(max(t-.38,0.),1.6)*2.6+vec3(1.,.85,.5)*pow(max(t-.85,0.),2.)*3.; }
void main(){
  vec4 C=texture(colorT,t.xy), R=texture(reliefT,t.xy); vec3 N=normalize(n), dx=dFdx(w), dy=dFdy(w); vec2 ux=dFdx(t.xy), uy=dFdy(t.xy);
  vec3 q1=cross(dy,N), q0=cross(N,dx), T=q1*ux.x+q0*uy.x, B=q1*ux.y+q0*uy.y; float iv=inversesqrt(max(max(dot(T,T),dot(B,B)),1e-20)); vec2 b=(R.xy*2.-1.)*1.25; N=normalize(T*iv*b.x+B*iv*b.y+N*sqrt(max(1.-dot(b,b),.04))); if(N.z<.02){ N.z=.02; N=normalize(N); }
  float ao=mix(1.,C.a,.9), u=t.z, rough=clamp(R.z*.85,.16,1.); vec3 base=lin(C.rgb)*vec3(1.55,1.38,1.25)+vec3(.012,.009,.007), K=key*1.25;
  base=mix(base*vec3(1.5,1.05,.85),base,smoothstep(.0,.35,u)); // the root is warmer
  vec3 sky=textureLod(env,vec2(.5,.8),5.).rgb, low=textureLod(env,vec2(.5,.2),5.).rgb; sky*=sky; low*=low;
  float nl=max(dot(N,sun),0.); vec3 V=vec3(0,0,1), H=normalize(sun+V), r=reflect(-V,N); float nv=N.z, F=.045+.955*pow(1.-nv,5.);
  vec3 c=base*(K*nl+(mix(low,sky,.5-.5*N.y)*1.1+amb*.35)*ao);
  float g=rough*rough, nh=max(dot(N,H),0.), dd=nh*nh*(g*g-1.)+1.; c+=K*nl*min(g*g/(dd*dd)*.25,6.)*(.045+.2*pow(1.-max(dot(H,V),0.),5.))*ao*1.6;
  vec3 e=textureLod(env,clamp(suv.xy+r.xy*vec2(.30,-.30),.02,.98),2.+rough*4.).rgb; c+=e*e*(F+.03)*(1.35-rough)*1.5*ao;
  if(fire.w>0.){ vec3 L=vec3(fire.xy-w.xy,fire.z-w.z); float l2=dot(L,L); c+=(base*1.6+.03)*vec3(1.,.42,.13)*fire.w*(max(dot(N,L/sqrt(l2)),0.)*1.2+.12)/(.12+l2)*2.2*ao; }
  c+=base*vec3(1.,.10,.05)*heat.w*exp(-u*5.)*1.2;
  // heat: rises from the root, deep cracks glow the most
  float nz=textureLod(noiseT,l.xy*1.5+l.zx*.8+vec2(life.y,heat.z*.05),1.).r, crack=smoothstep(.85,.28,C.a), front=1.-smoothstep(-.16,.10,u-heat.x+(nz-.5)*.22);
  float vein=1.-abs(textureLod(noiseT,vec2(l.x+l.z*1.1,l.y-l.z*.7)*2.1+life.y,1.).b*2.-1.); vein=smoothstep(.76,.98,vein); crack=max(crack,vein*.85*smoothstep(.75,.35,rough+.2*nz)); float slope=1.-clamp(length(b)*1.3,0.,1.); // the crust stays dark, cracks and hollows glow
  float tip=smoothstep(.52,1.02,u), pulse=.92+.08*sin(heat.z*19.-u*11.), body=(.15+.24*nz)*mix(.7,1.,slope), h=heat.y*front*pulse*(body+.95*crack*(.55+.6*nz)+.95*tip*tip+.10*smoothstep(.3,.0,u)); if(h>0.) c=c*mix(1.,.55,min(heat.y*front,1.))+hot(h);
  float fog=1.; vec4 G=textureLod(geo,suv.xy,0.); float rag=(textureLod(noiseT,w.xy*2.2,1.).g-.5)*.07; fog=mix(1.,smoothstep(-.035,.020,w.z-G.z+rag),smoothstep(.3,1.2,G.a)); // grows out of the head
  vec3 w3=vec3(.3,.59,.11); vec2 px=1./size; float l1=dot(textureLod(cam,suv.xy,0.).rgb,w3), l0=0.; for(int i=-3;i<=3;i++) l0+=dot(textureLod(cam,suv.xy+vec2(float(i)*px.x*4.,0.),0.).rgb,w3); l0/=7.; float strand=clamp((l1-l0)/(l0+.04)*5.+(textureLod(noiseT,w.xy*vec2(7.,.9),0.).r-.5)*1.4,-1.,1.); // locks of hair lie over the root
  fog*=smoothstep(-.02,.10,u-.055-strand*.075+rag*.4)*life.x; c*=mix(.22,1.,smoothstep(.02,.24,u+rag*.7)); o=vec4(sqrt(clamp(c*.25,0.,1.)),1.)*fog; } `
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
// The streamer chooses what comes with the red face: steam from the ears, fire from the mouth, horns. Steam and fire if nobody chose
export const PARTS = ['steam', 'fire']
const T = {
  full: 1.10, jets: [1.20, 1.58, 1.72, 2.08, 2.20, 2.62], // the column is at the top; three blows of steam: from, to
  hold: 2.62, roar: 2.80, fire: 2.99, shut: 3.70, calm: 3.84,          // cheeks full; mouth torn open; closed; silence
  blink: 3.98, ring: 4.26, fall: 4.62, clean: 5.06, end: 5.45 }
const HORN = .68 // length in face heights
const hornSize = t => { let k = .30 * back(step01(T.jets[0], T.jets[0] + .20, t), 3.2) + .24 * back(step01(T.jets[2], T.jets[2] + .20, t), 3.4) + .24 * back(step01(T.jets[4], T.jets[4] + .20, t), 3.4) + .22 * back(step01(T.roar, T.roar + .22, t), 3.4); const a = step01(T.fall + .06, T.clean - .02, t); return k * (1 + .10 * bump(a, 0, .22, .30, .5)) * (1 - Math.pow(clamp((a - .28) / .72, 0, 1), 2.2)) }
const hornBulge = t => smooth(.42, 1.12, t) * (1 - smooth(T.jets[0], T.jets[0] + .12, t)) * (1 + .22 * Math.sin(t * 34)) + .55 * bump(t, T.clean - .10, T.clean - .02, T.clean + .02, T.clean + .20)
const hornHeat = (t, hasFire) => [mix(-.2, 1.3, smooth(T.hold - .55, T.roar + .10, t)), bump(t, T.hold - .5, T.roar + .05, T.shut - .05, T.ring + .35) * (.86 + .14 * (hasFire ? firePower(t) : 0)) ]
const hornRing = t => smooth(T.jets[0], T.jets[0] + .1, t) * (1 - smooth(T.clean - .12, T.clean + .02, t))
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const FILL = [[7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163], [249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390], [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]]
const POINTS = 468, FACES = 4, PUFFS = 340, BITS = 200, CAMERA = 2.6
// several faces: fewer puffs on each, or the phone would drown in them
const THIN = [1, 1, .75, .6, .5]
const jetPower = t => { let p = 0; for (let i = 0; i < 6; i += 2) p = Math.max(p, bump(t, T.jets[i], T.jets[i] + .04, T.jets[i + 1] - .10, T.jets[i + 1]) * (.72 + .14 * i)); return Math.min(p, 1.25) }
const roarOpen = t => t < T.roar ? 0 : back(step01(T.roar, T.roar + .13, t), 2.0) * (1 - smooth(T.shut - .16, T.shut + .04, t))
const firePower = t => bump(t, T.fire, T.fire + .07, T.fire + .36, T.fire + .56)

// ---------------------------------------------------------------- the face
const F = 19
class Face {
  constructor(slot, parts) {
    this.slot = slot; this.hasFire = parts.includes('fire'); this.hasHorns = parts.includes('horns'); this.raw = new Float32Array(478 * 3); this.nrm = new Float32Array(POINTS * 3); this.flip = 0
    // puff: x y z (px, z to the viewer from the ears) | vx vy vz | radius growth | age life | angle spin | shape, kind, seed, heat, opacity, mirror, floor
    this.puffs = new Float32Array(PUFFS * F); this.bits = new Float32Array(BITS * 10); this.order = new Int32Array(PUFFS); this.shade = new Float32Array(PUFFS); this.owed = new Float64Array(7); this.reset(0) }
  reset(seed) { this.seed = seed + this.slot * 31; this.state = Math.imul(this.seed, 7919) + 13 | 0; this.side = this.random() < .5 ? -1 : 1; this.forget() }
  // the debt starts a hair above zero: 66 a second in steps of 1/72 adds up to whole numbers, and the last digit of the clock would decide the frame of birth
  forget() { this.has = this.lightOn = false; this.lost = 0; this.shown = 1; this.clearAir() }
  clearAir() { this.ringDone = false; this.puffN = this.bitN = 0; this.owed.fill(.001); this.ringFrom = null } // the smoke of a face that has left does not hang in the air
  random() { const s = this.state = (this.state + 0x6D2B79F5) | 0; let x = Math.imul(s ^ (s >>> 15), 1 | s); x = (x + Math.imul(x ^ (x >>> 7), 61 | x)) ^ x; return ((x ^ (x >>> 14)) >>> 0) / 4294967296 }
  spread(a) { return (this.random() - .5) * 2 * a }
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
    const isSame = this.has && !this.lost; this.vx = isSame ? (this.ox - px) / dt : 0; this.vy = isSame ? (this.oy - py) / dt : 0 // back in another place is not a jerk of the head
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

  // ---------- horns: two roots on the top of the forehead and the axes of the head: x right, y up, z to the viewer
  horns(W, H) {
    const r = this.raw, v = (a, b) => [r[b * 3] - r[a * 3], r[b * 3 + 1] - r[a * 3 + 1], -(r[b * 3 + 2] - r[a * 3 + 2])], unit = q => { const l = Math.hypot(...q) || 1; return q.map(x => x / l) }, X = unit(v(234, 454)); let Y = v(152, 10); const d = Y[0] * X[0] + Y[1] * X[1] + Y[2] * X[2]; Y = unit(Y.map((y, i) => y - d * X[i]))
    let Z = [X[1] * Y[2] - X[2] * Y[1], X[2] * Y[0] - X[0] * Y[2], X[0] * Y[1] - X[1] * Y[0]]; if (Z[2] < 0) Z = Z.map(z => -z)
    let wide = 1, long = 1
    const at = [103, 332].map((i, n) => { const s = n ? 1 : -1, p = [mix(this.across(10), this.across(i), .80), mix(this.down(10), this.down(i), .80) - .020], z = -(mix(r[10 * 3 + 2], r[i * 3 + 2], .8) - this.oz) / this.S, q = this.moved(...p)
      // no room at the edge of the picture: the pair stands closer and shorter
      wide = Math.min(wide, clamp((s * X[0] > 0 ? W - q[0] : q[0]) / (this.S * HORN * .44 * Math.max(Math.abs(X[0]), .2)), .5, 1)); long = Math.min(long, clamp(q[1] / (this.S * HORN * .90 * Math.max(-Y[1], .2)), .62, 1)); return {p, q, z, s} })
    return {X, Y, Z, at, wide, long} }

  // ---------- acting: everything the face does at this moment
  act(t) {
    const seam = mix(this.up, this.low, .4), wide = (this.wl + this.wr) / 2, end = 1 - smooth(T.clean, T.end - .06, t), live = this.low - this.up
    const grow = smooth(.05, T.full, t), jet = jetPower(t), fire = this.hasFire ? firePower(t) : 0, hold = bump(t, T.hold - .02, T.roar - .10, T.roar - .02, T.roar + .03), roar = roarOpen(t), calm = smooth(T.calm - .10, T.calm + .02, t)
    const angry = grow * (1 - smooth(T.shut - .05, T.calm, t)), tremble = (.0022 * smooth(.25, T.full, t) + .0035 * jet + .0045 * hold) * (1 - smooth(T.roar, T.roar + .05, t)) + .006 * fire
    let k = 1, up = this.up, low = this.low, round = 1, rollU = 0, rollL = 0, raise = 0, puffL = 0, puffR = 0, jawM = 0, chinUp = 0, cave = 0
    // 1. lips pressed together, corners down
    const press = smooth(.06, .40, t); up = mix(up, seam, press); low = mix(low, seam + .002, press); k = mix(k, .90, press); const corner = (this.yl + this.yr) / 2, fall = d => seam + d - corner; raise = fall(.017) * press; rollU = .008 * press; rollL = .010 * press; chinUp = press; jawM = press * (.7 + .3 * Math.sin(t * 21)); puffL = puffR = .35 * smooth(.6, 1.15, t)
    // 2. bared clenched teeth while the steam is out, cheeks full of pressure
    const grit = smooth(T.jets[0] - .05, T.jets[0] + .06, t) * (1 - smooth(T.hold - .04, T.hold + .06, t)); if (grit > 0) { const g = grit * (.86 + .14 * Math.min(jet, 1)); cave = Math.max(cave, smooth(0, .25, grit)); up = mix(up, seam - .046, g); low = mix(low, seam + .056, g); k = mix(k, Math.max(1.32, .150 / wide), g); round = mix(round, .40, g); raise = mix(raise, fall(.010), g); rollU *= 1 - g; rollL *= 1 - g; puffL += .55 * jet; puffR += .55 * jet; chinUp *= 1 - g * .6 }
    // 3. mouth shut again, cheeks like balloons
    if (hold > 0) { puffL += hold * 2.0; puffR += hold * 2.0; k = mix(k, .74, hold); up = mix(up, seam, hold); low = mix(low, seam + .004, hold); raise = mix(raise, fall(.012), hold); chinUp = Math.max(chinUp, hold) }
    // 4. the roar
    if (roar > 0) { const o = Math.min(roar, 1.2), w = .010 * Math.sin(t * 61) * fire; cave = Math.max(cave, smooth(0, .15, roar)); up = mix(up, seam - .088, o); low = mix(low, seam + .225 + w, o); k = mix(k, Math.max(1.22, .140 / wide), o); round = mix(1, .50, clamp(o, 0, 1)); raise = mix(raise, fall(.030), o); chinUp *= 1 - clamp(o, 0, 1); rollU = rollL = 0; jawM = 0 }
    // 5. silence, a small round mouth lets the ring go
    if (t > T.shut) { const s = smooth(T.shut - .02, T.calm, t); chinUp *= 1 - s; jawM *= 1 - s; puffL *= 1 - s; puffR *= 1 - s; if (roar <= 0) { up = seam; low = seam + .003 } 
      raise = mix(raise, fall(.002), s) * (1 - smooth(T.ring + .40, T.end - .1, t)); const o = bump(t, T.ring - .14, T.ring - .02, T.ring + .22, T.ring + .40), pf = bump(t, T.ring - .24, T.ring - .13, T.ring - .07, T.ring); puffL += .9 * pf; puffR += .9 * pf; k = mix(mix(k, .92, s), Math.min(.050 / wide, .55), o); up = mix(up, seam - .020, o); low = mix(low, seam + .030, o); round = mix(1, .62, o); cave = Math.max(cave, smooth(.02, .3, o)); rollL += .004 * o
      if (t > T.ring + .40) { const b = smooth(T.clean - .1, T.end - .08, t); up = mix(seam, this.up, b); low = mix(seam + .003, this.low, b); k = mix(k, 1, b); rollU *= 1 - b; rollL *= 1 - b; cave = 0 } }
    const ph = this.seed * 1.7, sx = tremble * (Math.sin(t * 151 + ph) + .6 * Math.sin(t * 97)), sy = tremble * (Math.sin(t * 133 + 2 + ph) + .5 * Math.sin(t * 83)) + .020 * hold - .030 * ringS(t, T.roar, 8, 26) - .018 * ringS(t, T.jets[0], 9, 26) - .016 * ringS(t, T.jets[2], 9, 26) - .020 * ringS(t, T.jets[4], 9, 26) - .012 * ringS(t, T.calm, 8, 22)
    const beat = Math.pow(Math.max(0, Math.sin(t * 9.5)), 3)
    return this.m = {k, up, low, round, rollU, rollL, raise, puffL, puffR, jawM, chinUp, cave, seam, jet, hold, roar, beat, live,
      brow: angry * (.80 + .20 * beat) * 1 + .35 * hold + .25 * Math.min(roar, 1), innocent: back(step01(T.blink + .14, T.blink + .34, t), 2.4) * end, squint: (clamp(((this.eyeH[0] + this.eyeH[1]) / this.eyeW[0] + (this.eyeH[2] + this.eyeH[3]) / this.eyeW[1]) * 1.25, .4, 1.5) * grow + .20 * jet + .70 * hold) * (1 - smooth(T.calm - .1, T.calm + .06, t)) - .22 * back(step01(T.blink + .14, T.blink + .34, t)) * end,
      blink: bump(t, T.blink - .06, T.blink, T.blink + .03, T.blink + .10) + bump(t, T.blink + .76, T.blink + .82, T.blink + .85, T.blink + .93), flare: angry * (.45 + .75 * jet), wrinkles: angry * (.7 + .3 * jet) + .3 * Math.min(roar, 1),
      sx, sy, turn: tremble * 1.2 * Math.sin(t * 71 + ph), gx: .05 * smooth(.5, 1.15, t) * (1 - smooth(T.roar, T.calm, t)) + .045 * hold + .05 * jet - .05 * ring(t, T.roar + .03, 8, 24) * smooth(T.roar, T.roar + .03, t), gy: .02 * grow * (1 - smooth(T.roar, T.calm, t)) - .055 * hold + .04 * jet + .07 * Math.min(roar, 1.2) + .04 * ringS(t, T.calm, 8, 24),
      column: mix(.95, -.86, smooth(.0, 1, step01(.02, T.full, t)) * .55 + .45 * step01(.02, T.full, t)), blood: (1 - .75 * smooth(T.roar + .2, T.calm, t)) * (1 - smooth(T.fall, T.clean, t)), vein: smooth(.55, 1.0, t) * (1 - smooth(T.shut, T.calm + .1, t)) * (.75 + .35 * beat) }
  }
}

// ---------------------------------------------------------------- effect
/** quality 0 - for weak phones: smaller pictures, a third fewer puffs, coarser jaws. parts: 'steam', 'fire', 'horns', any of them or none. */
export async function create(gl, W, H, quality = 1, parts = PARTS) {
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('rage: no renderable half-float textures')
  const hasSteam = parts.includes('steam'), hasFire = parts.includes('fire'), hasHorns = parts.includes('horns')
  const isLight = quality < 1, empty = gl.createVertexArray(), full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }, triangle = () => gl.drawArrays(gl.TRIANGLES, 0, 3)
  const mesh = (await (await fetch('/data/triangles.json')).json()).flat(2); for (const r of FILL) for (let i = 1; i < r.length - 1; i++) mesh.push(r[0], r[i], r[i + 1]); orient(mesh)
  const N = OVAL.length, all = mesh.slice(); for (let i = 0; i < N; i++) { const j = (i + 1) % N, a = OVAL[i], b = OVAL[j], c = POINTS + i, d = POINTS + j, e = c + N, f = d + N; all.push(a, b, c, b, d, c, c, d, e, d, f, e) } // plus two outer rings
  const BODY = POINTS + N * 2, COLS = 6, ROWS = 4, BODY_Y = [.28, .60, .95, 2.4], BODY_W = [.36, .46, 1.02, 1.28]; for (let y = 0; y < ROWS - 1; y++) for (let x = 0; x < COLS - 1; x++) { const a = BODY + y * COLS + x; all.push(a, a + 1, a + COLS, a + 1, a + COLS + 1, a + COLS) }
  const index = list => { const b = gl.createBuffer(); gl.bindVertexArray(null); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, b); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(list), gl.STATIC_DRAW); return b }, meshTri = new Uint16Array(mesh)
  const pCopy = program(gl, VS_FULL, FS_COPY), pGeo = program(gl, VS_GEO, FS_GEO), pEnv = program(gl, VS_FULL, FS_ENV), pLight = program(gl, VS_FULL, FS_LIGHT), pFace = program(gl, VS_FACE, FS_FACE), pComp = program(gl, VS_FULL, FS_COMP), pSmoke = program(gl, VS_SMOKE, FS_SMOKE), pShade = program(gl, VS_SHADE, FS_SHADE), pBit = program(gl, VS_BIT, FS_BIT), pTeeth = program(gl, VS_TEETH, FS_TEETH), pRing = program(gl, VS_RING, FS_RING), pHorn = hasHorns && program(gl, VS_HORN, FS_HORN)
  const f16 = gl.RGBA16F, long = Math.max(W, H), short = Math.min(W, H), part = k => [Math.max(1, Math.round(W / k)), Math.max(1, Math.round(H / k))], ROUGH = isLight ? 4 : 3, TILE = isLight ? 384 : 768
  const env = target(gl, ...part(long / 256), [gl.RGBA8], true), lightT = target(gl, 4, FACES, [f16]), geo = target(gl, ...part(isLight ? 6 : 4), [f16], false, true), faceT = target(gl, ...part(isLight ? 3 : 2), [f16, f16]), smokeT = target(gl, ...part(ROUGH), [f16], true), shadeT = target(gl, ...part(8), [gl.RGBA8]), tile = target(gl, TILE, TILE, [gl.RGBA8], true, true), noiseT = noiseTexture(gl), puff = await smokePictures(gl)
  const geoV = stream(gl, BODY + COLS * ROWS, [3, 4], false, index(all)), puffV = Array.from({length: FACES}, () => stream(gl, PUFFS + 8, [4, 4, 4, 4], true)), bitV = stream(gl, BITS * FACES, [4, 4], true), ringV = stream(gl, FACES, [4, 4, 4], true)
  const jaws = (await readJaws('/smoke/jaws.bin')).map(({vertices, triangles}) => { const va = gl.createVertexArray(), vb = gl.createBuffer(), ib = index(triangles); gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, vb); gl.bufferData(gl.ARRAY_BUFFER, vertices, gl.STATIC_DRAW); [3, 3, 4].reduce((o, n, i) => { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, n, gl.FLOAT, false, 40, o * 4); return o + n }, 0); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib); gl.bindVertexArray(null); return {va, count: triangles.length} })
  const HORN_PART = isLight ? 2 : 1, horn = hasHorns && await (async () => {
    const {vertices, triangles} = await readHorn('/smoke/horn.bin'), va = gl.createVertexArray(), vb = gl.createBuffer(), ib = index(triangles); gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, vb); gl.bufferData(gl.ARRAY_BUFFER, vertices, gl.STATIC_DRAW); for (let i = 0; i < 3; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, 3, gl.FLOAT, false, 36, i * 12) } gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib); gl.bindVertexArray(null)
    const tex = []; for (const k of ['color', 'relief']) { const {width, height, pixels} = await readPicture(`/smoke/horn-${k}.bin`), t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t); gl.texStorage2D(gl.TEXTURE_2D, 7, gl.RGBA8, width, height); gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, width, height, gl.RGBA, gl.UNSIGNED_BYTE, pixels); gl.generateMipmap(gl.TEXTURE_2D); for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, a, b); tex.push(t) }
    // smooth edges: four samples a pixel, put together at the end of the pass
    const picture = target(gl, ...part(HORN_PART), [gl.RGBA8], true), ms = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, ms); for (const [a, k] of [[gl.COLOR_ATTACHMENT0, gl.RGBA8], [gl.DEPTH_ATTACHMENT, gl.DEPTH_COMPONENT24]]) { const b = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, b); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, 4, k, picture.w, picture.h); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, a, gl.RENDERBUFFER, b) }
    return {va, count: triangles.length, tex, ms, picture} })()
  const smp = gl.createSampler(); for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)
  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }, out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }

  // ---------- faces: a slot each, in the order of the list; a lost one fades away and comes back
  const slots = Array.from({length: FACES}, (_, i) => new Face(i, parts)); let fixed, started = false
  const reset = s => { for (const f of slots) f.reset(s) }, grain = x => Math.floor(x * 64 + .5)
  // without a seed every show takes its own from where the first face stands
  function restart(seed) { fixed = seed; started = false; reset(0) } restart()
  function track(list, t, dt) {
    const used = [false, false, false, false]
    if (!started && list.length) { started = true; reset(fixed ?? 1 + Math.floor(hash(grain(list[0][13 * 3]), grain(list[0][13 * 3 + 1])) * 256)) }
    for (const p of list) {
      const s = Math.hypot(p[152 * 3] - p[10 * 3], p[152 * 3 + 1] - p[10 * 3 + 1]); let best = -1, score = 1.3 * s
      for (const f of slots) if (f.has && !used[f.slot]) { const d = Math.hypot(p[3] - f.raw[3], p[4] - f.raw[4]); if (d < score) { score = d; best = f.slot } }
      if (best < 0) for (const f of slots) if (!f.has && !used[f.slot]) { best = f.slot; f.shown = t > .1 ? 0 : 1; break }
      if (best < 0) continue
      const f = slots[best]; used[best] = true; f.update(p, dt); f.lost = 0; f.shown = Math.min(1, f.shown + dt / .15)
    }
    for (const f of slots) if (f.has && !used[f.slot]) { f.lost += dt; f.vx = f.vy = 0; f.shown = Math.max(0, f.shown - dt / .3); if (f.lost > 1.6) f.forget(); else if (!f.shown) f.clearAir() }
  }

  function puffAt(f, x, y, z, vx, vy, vz, radius, growth, life, kind, heat, opacity, age, floor = -1e9) { if (f.puffN >= PUFFS) return
    const p = f.puffs, o = f.puffN++ * F; p[o] = x + vx * age; p[o + 1] = y + vy * age; p[o + 2] = z + vz * age; p[o + 3] = vx; p[o + 4] = vy; p[o + 5] = vz; p[o + 6] = radius; p[o + 7] = growth; p[o + 8] = age; p[o + 9] = life; p[o + 10] = f.random() * 6.2832; p[o + 11] = f.spread(2.2); p[o + 12] = Math.floor(f.random() * 4); p[o + 13] = kind; p[o + 14] = f.random(); p[o + 15] = heat; p[o + 16] = opacity; p[o + 17] = f.random() < .5 ? -1 : 1; p[o + 18] = floor }
  function bitAt(f, x, y, vx, vy, radius, life, dark, heat, g) { if (f.bitN >= BITS) return; const b = f.bits, o = f.bitN++ * 10; b[o] = x; b[o + 1] = y; b[o + 2] = vx; b[o + 3] = vy; b[o + 4] = radius; b[o + 5] = 0; b[o + 6] = life; b[o + 7] = heat; b[o + 8] = dark; b[o + 9] = g }
  const wind = (x, y, z, t, o) => { // divergence-free swirl from a few turning sines; arguments in face heights
    let a = 0, b = 0, c = 0; for (let i = 0, k = 4.2, w = 1; i < 3; i++, k *= 2.1, w *= .62) { const p = t * (1.6 + i * 1.4) + i * 2.1; a += w * (Math.sin(k * y + p) + Math.cos(k * z * 1.1 - p * .7)); b += w * (Math.sin(k * z + p * .8 + 1.3) + Math.cos(k * x * 1.05 + p)); c += w * (Math.sin(k * x - p * .9 + .4) + Math.cos(k * y * .95 + p * 1.1)) } o[0] = a; o[1] = b; o[2] = c }
  const air = [0, 0, 0]

  // ---------- where the steam comes from: place, direction, power, 1 - from behind the head
  const place = (f, x, y, z) => { const w = Math.max(1 - z / f.S / CAMERA, .3); return [W / 2 + (x - W / 2) * w, H / 2 + (y - H / 2) * w] }
  function ear(f, n) { const s = n ? 1 : -1, i = n ? 454 : 234, S = f.S, q = f.moved(f.across(i) + s * .035, f.down(i) - .015), m = short * .035
    const x = clamp(q[0], m, W - m), cut = Math.abs(x - q[0]) / S, far = smooth(.12, .40, (f.raw[i * 3 + 2] - f.raw[(n ? 234 : 454) * 3 + 2]) / S), room = (s * f.ex > 0 ? W - x : x) / S, z = -(f.raw[i * 3 + 2] - f.oz) - (.02 + .24 * far) * S
    if (cut > .01) return [...place(f, x, q[1] + .10 * S, .14 * S), .14 * S, -s * f.ex * .34, -.74, .10, .48, 1] // an ear outside the frame: the steam still comes in from the side
    const lift = mix(1.75, .42, smooth(.12, .75, room)), lean = mix(.55, 1, smooth(.05, .4, room)), dx = s * f.ex * lean, dy = -lift + s * f.ey * lean, l = Math.hypot(dx, dy, .1); return [...place(f, x, q[1], z), z, dx / l, dy / l, .10 / l, 1, 1 - far] }
  function nostril(f, n) { const s = n ? 1 : -1, w = f.nostril[n], q = f.moved(w[0], w[1] - .008), z = -(f.raw[2 * 3 + 2] - f.oz) + .06 * f.S, k = 1.02 * s, dx = f.fwd[0] * .75 + f.ex * k - f.ey * .8, dy = f.fwd[1] * .4 + f.ey * k + f.ex * .85, dz = .55, l = Math.hypot(dx, dy, dz); return [...place(f, q[0], q[1], z), z, dx / l, dy / l, dz / l, 1, 1] }

  // the middle of the horn, right one: from the root to the tip in its lengths
  const AXIS = [[.006, .018, .014], [.150, .162, .093], [.296, .370, .087], [.347, .615, .047], [.281, .832, .097]]
  function hornPoint(f, h, u, size) { const {X, Y, Z, wide, long} = f.horn, i = Math.min(Math.floor(u * 4), 3), e = u * 4 - i, a = AXIS[i], b = AXIS[i + 1], k = HORN * long * size, w = [mix(a[0], b[0], e) * h.s * wide * k, mix(a[1], b[1], e) * k, mix(a[2], b[2], e) * k], d = [0, 1, 2].map(i => X[i] * w[0] + Y[i] * w[1] + Z[i] * w[2]), z = 1 / Math.max(1 - d[2] / CAMERA, .4); return [h.q[0] + d[0] * f.S * z, h.q[1] + d[1] * f.S * z, (h.z + d[2]) * f.S] }
  // sparks from under the roots at every blow, haze over the cooling tips, a small cloud when they are gone
  function hornBits(f, t, dt, many) { const S = f.S, random = () => f.random(), spread = a => f.spread(a), {at} = f.horn
    for (const from of [T.jets[0], T.jets[2], T.jets[4], T.roar]) if (t >= from && t < from + .06) for (const h of at) { let n = many(5, 260); while (n--) { const v = S * (1.2 + 2.6 * random()), a = spread(1.3) + h.s * .5; bitAt(f, h.q[0], h.q[1], Math.sin(a) * v, -Math.cos(a) * v, S * (.0012 + .0022 * random() ** 2), .25 + .35 * random(), 0, .8 + .6 * random(), -3.2) } }
    const cool = bump(t, T.shut + .05, T.calm + .10, T.fall - .05, T.fall + .25); if (cool > .05) for (const h of at) { let n = many(6, 84 * cool); while (n--) { const w = .35 + .65 * random() ** .6, q = hornPoint(f, h, w, hornSize(t)); puffAt(f, q[0] + spread(.012) * S, q[1], q[2], spread(.12) * S, (-.7 - .4 * random()) * S, .05 * S, .024 * S, .15, .6 + .5 * random(), 0, 0, .42 * w, dt * random()) } }
    if (t >= T.clean - .06 && t < T.clean) for (const h of at) { let n = many(6, 110); while (n--) { const a = random() * 6.283; puffAt(f, h.q[0], h.q[1], (h.z + .06) * S, Math.cos(a) * .9 * S, Math.sin(a) * .7 * S - .3 * S, .3 * S, .022 * S, .16, .30 + .2 * random(), 0, 0, .7, 0) } } }

  function step(f, t, dt, thin) {
    const S = f.S, m = f.m, r = f.raw, random = () => f.random(), spread = a => f.spread(a)
    // births; every puff is born at its own moment inside the step
    const many = (i, rate) => { f.owed[i] += rate * thin * dt; const n = Math.floor(f.owed[i]); f.owed[i] -= n; return n }
    if (f.lost === 0) {
    const jet = m.jet
    if (hasSteam && jet > .05) {
      for (let e = 0; e < 2; e++) { const q = f.jets[e], hiss = 1 + .22 * Math.sin(t * 47 + e * 2); let n = many(e, 66); while (n--) { const v = S * 6.4 * q[6] * Math.sqrt(jet) * hiss * (.75 + .45 * random()), a = dt * (n + random()) / (n + 1), w = .15; puffAt(f, q[0], q[1], q[2], q[3] * v + spread(w) * v, q[4] * v + spread(w) * v, q[5] * v + spread(w) * v, .020 * S, .215, (1.05 + .75 * random()) * (q[6] < 1 ? .74 : 1), 0, 0, 1, a, q[7] > .5 ? q[2] - .05 * S : -1e9) } }
      for (let e = 0; e < 2; e++) { const q = f.jets[2 + e]; let n = many(2 + e, 58); while (n--) { const v = S * 3.9 * Math.sqrt(jet) * (.75 + .5 * random()), a = dt * (n + random()) / (n + 1), w = .13; puffAt(f, q[0], q[1], q[2], q[3] * v + spread(w) * v, q[4] * v + spread(w) * v, q[5] * v + spread(w) * v, .011 * S, .165, .55 + .45 * random(), 0, 0, .85, a, q[2]) } } }
    const fire = hasFire ? firePower(t) : 0; if (fire > .02) {
      const z = -(r[14 * 3 + 2] - f.oz) - .02 * S, q = place(f, ...f.toScreen(0, mix(m.up, m.low, .55)), z), d = f.fwd; let n = many(4, 112)
      while (n--) { const v = S * 4.6 * fire * (.55 + .7 * random()), a = dt * (n + random()) / (n + 1), w = .30; puffAt(f, q[0] + spread(.05) * S, q[1] + spread(.05) * S, z, (d[0] * .9 + spread(w)) * v, (d[1] * .35 + .42 + spread(w * .8)) * v, (.95 + spread(.2)) * v, .050 * S, .20, .40 + .40 * random(), 1, 1.02 + .45 * random(), 1, a, z) }
      n = many(5, 120); while (n--) { const v = S * 5 * (.4 + random()); bitAt(f, q[0], q[1], (d[0] * .5 + spread(.9)) * v, (d[1] * .5 + spread(.8)) * v - .5 * S, S * (.0016 + .003 * random() ** 2), .35 + .6 * random(), 0, 1 + random() * .6, 1.6) } }
    if (hasHorns) hornBits(f, t, dt, many)
    const tail = hasFire ? bump(t, T.fire + .40, T.fire + .50, T.shut, T.calm) : 0; if (tail > .05) { const q = f.toScreen(0, mix(m.up, m.low, .4)), z = -(r[14 * 3 + 2] - f.oz) + .01 * S; let n = many(6, 34 * tail); while (n--) puffAt(f, q[0] + spread(.05) * S, q[1], z, spread(.25) * S, (-1.1 + spread(.3)) * S, (.4 + .3 * random()) * S, .032 * S, .13, .45 + .3 * random(), 1, .10, .6, dt * random()) }
    // the tired ring; a face that came too late has none
    if ((hasSteam || hasFire) && !f.ringDone && t >= T.ring && t < T.ring + .3) { f.ringDone = true; const q = f.toScreen(0, mix(m.up, m.low, .5)); f.ringFrom = q; for (let i = 0; i < 7; i++) puffAt(f, q[0], q[1], -(r[13 * 3 + 2] - f.oz) + .04 * S, (f.fwd[0] * .5 + spread(.35)) * S, (.1 + spread(.25)) * S, .7 * S, .016 * S, .12, .3 + .2 * random(), 0, 0, .55, 0) }
    if (hasFire && t > T.fall && t < T.clean) { const y = mix(-.62, .42, step01(T.fall, T.clean - .06, t)), k = many(5, 420); for (let i = 0; i < k; i++) { const x = spread(.36) * Math.sqrt(Math.max(1 - ((y + .15) / .62) ** 2, .1)), q = f.toScreen(x + f.head[0], y + spread(.04)); bitAt(f, q[0], q[1], spread(.25) * S, (.2 + .5 * random()) * S, S * (.0009 + .0022 * random() ** 3), .30 + .35 * random(), .8, 0, 4.5) } }
    }
    // motion
    const p = f.puffs, b = f.bits; let n = 0
    for (let i = 0; i < f.puffN; i++) { const o = i * F; p[o + 8] += dt; const age = p[o + 8] / p[o + 9]; if (age >= 1) continue
      const isSteam = p[o + 13] === 0, rad = p[o + 6], sp = Math.hypot(p[o + 3], p[o + 4], p[o + 5]); wind(p[o] / S, p[o + 1] / S, p[o + 2] / S, t, air)
      const drag = Math.exp(-dt * (isSteam ? 4.3 : 3.6)), curl = Math.min(rad / (.09 * S), 1) * S * (isSteam ? 2.3 : 2.1) * dt, rise = -(isSteam ? .85 : .45) * S * dt * Math.min(rad / (.06 * S), 1) * 2.2
      p[o + 3] = p[o + 3] * drag + air[0] * curl; p[o + 4] = p[o + 4] * drag + air[1] * curl + rise; p[o + 5] = p[o + 5] * drag + air[2] * curl * .6
      const near = (1 - age) ** 4 * .9; p[o] += (p[o + 3] + f.vx * near) * dt; p[o + 1] += (p[o + 4] + f.vy * near) * dt; p[o + 2] = Math.min(p[o + 2] + p[o + 5] * dt, S * 1.45); p[o + 6] = Math.min(rad + (sp * p[o + 7] + .07 * S) * dt, S * .34); p[o + 10] += p[o + 11] * dt * (1 + sp / S * .6); p[o + 2] = Math.max(p[o + 2], p[o + 18] + p[o + 6] * .7)
      if (n !== i) p.copyWithin(n * F, o, o + F); n++ } f.puffN = n
    n = 0; for (let i = 0; i < f.bitN; i++) { const o = i * 10; b[o + 5] += dt; if (b[o + 5] >= b[o + 6]) continue; const isHot = b[o + 7] > 0, d = Math.exp(-dt * (isHot ? 2.6 : 1.4)); wind(b[o] / S, b[o + 1] / S, 0, t, air); b[o + 2] = b[o + 2] * d + air[0] * S * 2.4 * dt; b[o + 3] = b[o + 3] * d + (b[o + 9] * (isHot ? -.4 : 1) + air[1] * 2.4) * S * dt; b[o] += b[o + 2] * dt; b[o + 1] += b[o + 3] * dt; if (n !== i) b.copyWithin(n * 10, o, o + 10); n++ } f.bitN = n
  }

  const SUN = (l => [.22 / l, -.62 / l, .72 / l])(Math.hypot(.22, .62, .72)) // a rough side of the lamp for the shadows between puffs and on the ground; the shaders light the puffs with the measured one
  function fillPuffs(f, t) { // sort from the back, shadows of one on another, corners on the screen; then four warm spots over the head, for the hot air only
    const S = f.S, p = f.puffs, shade = f.shade, d = puffV[f.slot].data, cx = W / 2, cy = H / 2; let n = 0
    for (let i = 0; i < f.puffN; i++) f.order[i] = i
    const list = f.order.subarray(0, f.puffN); list.sort((a, b) => p[a * F + 2] - p[b * F + 2])
    for (let i = 0; i < f.puffN; i++) { const o = i * F; let od = 0; for (let j = 0; j < f.puffN; j++) { if (j === i) continue; const q = j * F, x = p[q] - p[o], y = p[q + 1] - p[o + 1], z = p[q + 2] - p[o + 2], l = x * SUN[0] + y * SUN[1] + z * SUN[2]; if (l < 0) continue; const R = p[q + 6], e = x * x + y * y + z * z - l * l; if (e < R * R) od += (1 - e / (R * R)) * p[q + 16] * Math.min(l / R, 1) * (1 - p[q + 8] / p[q + 9]) } shade[i] = .16 + .84 * Math.exp(-od * .42) }
    const eyes = f.toScreen((f.eyes[0] + f.eyes[2]) / 2, (f.eyes[1] + f.eyes[3]) / 2 - .03)
    for (const i of list) { const o = i * F, isSteam = p[o + 13] === 0, age = p[o + 8], u = age / p[o + 9], z = p[o + 2] / S, w = Math.max(1 - z / CAMERA, .3), rad = Math.min(p[o + 6] * 1.68 / w, short * .52), x = cx + (p[o] - cx) / w, y = cy + (p[o + 1] - cy) / w
      if (x + rad < 0 || x - rad > W || y + rad < 0 || y - rad > H) continue
      const a = p[o + 10], c = Math.cos(a) * rad, s = Math.sin(a) * rad, mir = p[o + 17]; let ax = c * mir, ay = s * mir, bx = s, by = -c
      const vx = p[o + 3], vy = p[o + 4], v = Math.hypot(vx, vy) || 1, k = Math.min(v * .022 / rad, 1.9), e = vx / v, g = vy / v, la = ax * e + ay * g, lb = bx * e + by * g; ax += e * la * k; ay += g * la * k; bx += e * lb * k; by += g * lb * k // stretched along the way
      const near = clamp(p[o + 6] / (.05 * S), 0, 1), heat = isSteam ? 0 : p[o + 15] * (1 - smooth(.26, .80, u)) * (1 + .15 * Math.sin(age * 40 + p[o + 14] * 9))
      let al = p[o + 16] * (isSteam ? mix(1, .60, near) * Math.pow(1 - u, 1.15) : smooth(0, .05, u) * (1 - smooth(.35, 1, u)) * .90) * (1 - .75 * smooth(.95, 1.45, z)) * f.shown
      if (z > .05) { const ex = (x - eyes[0]) / S, ey = (y - eyes[1]) / S, big = rad / S; al *= 1 - (isSteam ? .72 : .85) * Math.exp(-(ex * ex / (.09 + big * big * .5) + ey * ey / (.022 + big * big * .35))) } // the furious eyes stay in sight
      const h = n++ * 16; d[h] = x; d[h + 1] = y; d[h + 2] = z; d[h + 3] = al; d[h + 4] = ax; d[h + 5] = ay; d[h + 6] = bx; d[h + 7] = by; d[h + 8] = clamp(u * 1.1, 0, 1); d[h + 9] = p[o + 12]; d[h + 10] = shade[i]; d[h + 11] = heat; d[h + 12] = isSteam ? .96 : .13 + .10 * u; d[h + 13] = p[o + 14]; d[h + 14] = mix(.15, 1.1, u); d[h + 15] = 0 }
    if (hasSteam && f.m.jet > .05) for (let e = 0; e < 4; e++) { // the root of every jet: always there, however fast the puffs fly away
      const q = f.jets[e], L = (e < 2 ? .085 : .060) * S * (.8 + .4 * hash(Math.floor(t * 97), e)), R = (e < 2 ? .040 : .026) * S, l = Math.hypot(q[3], q[4]) || 1, x = q[3] / l, y = q[4] / l, k = n++ * 16, w = Math.max(1 - q[2] / S / CAMERA, .3); d[k] = cx + (q[0] + x * L * .55 - cx) / w; d[k + 1] = cy + (q[1] + y * L * .55 - cy) / w; d[k + 2] = q[2] / S + .02; d[k + 3] = smooth(.35, .85, f.m.jet) * .95 * f.shown; d[k + 4] = x * L; d[k + 5] = y * L; d[k + 6] = -y * R; d[k + 7] = x * R; d[k + 8] = .1; d[k + 9] = (Math.floor(t * 24 + .5) + e) % 4; d[k + 10] = .9; d[k + 11] = 0; d[k + 12] = .96; d[k + 13] = hash(Math.floor(t * 53), e); d[k + 14] = .2; d[k + 15] = 0 }
    f.puffs2 = n; const h = smooth(.35, 1.1, t) * (1 - smooth(T.roar + .5, T.calm, t)) * f.shown, top = f.toScreen(f.head[0], -.80)
    if (h > 0) for (let i = 0; i < 4; i++) { const o = n++ * 16; d.fill(0, o, o + 16); d[o] = top[0] + (i % 2 ? .2 : -.2) * S; d[o + 1] = top[1] - (i >> 1) * .28 * S; d[o + 2] = -3; d[o + 3] = .55 * h; d[o + 4] = S * .42; d[o + 7] = S * .42 }
    puffV[f.slot].n = n }
  const ringAt = (f, s) => { const q = f.toScreen(0, f.m.seam), d = 1 - Math.exp(-s * 2.2), S = f.S, from = f.ringFrom; return [mix(q[0], from[0], .5) + (f.fwd[0] * .25 + .03 * f.side) * S * d, mix(q[1], from[1], .5) + (.02 - .16 * d) * S, -(f.raw[13 * 3 + 2] - f.oz) + (.05 + .5 * d) * S] }

  function drawGeo(live) {
    out(geo); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LESS); gl.useProgram(pGeo.p); gl.uniform2f(pGeo.u.size, W, H)
    for (const f of live) {
    const d = geoV.data, r = f.raw, cx = (r[234 * 3] + r[454 * 3]) / 2, cy = (r[10 * 3 + 1] + r[152 * 3 + 1]) / 2
    for (let i = 0; i < POINTS; i++) { d[i * 7] = r[i * 3]; d[i * 7 + 1] = r[i * 3 + 1]; d[i * 7 + 2] = r[i * 3 + 2] - f.oz; d[i * 7 + 3] = f.nrm[i * 3]; d[i * 7 + 4] = f.nrm[i * 3 + 1]; d[i * 7 + 5] = f.nrm[i * 3 + 2]; d[i * 7 + 6] = 2 }
    for (let i = 0; i < N; i++) { const k = OVAL[i], px = r[k * 3], py = r[k * 3 + 1], dx = px - cx, dy = py - cy, l = Math.sqrt(dx * dx + dy * dy) || 1, up = -(dx * -f.ey + dy * f.ex) / l, w1 = f.S * mix(.03, .19, smooth(-1, -.6, up)), w2 = w1 + f.S * mix(.05, .26, smooth(-1, -.6, up))
      for (let m = 0; m < 2; m++) { const o = (POINTS + m * N + i) * 7, w = m ? w2 : w1, nz = m ? .10 : .45; d[o] = px + dx / l * w; d[o + 1] = py + dy / l * w; d[o + 2] = (r[k * 3 + 2] - f.oz) + f.S * (m ? mix(2, .42, smooth(-.35, .1, up)) : .10); d[o + 3] = dx / l * (1 - nz * .4); d[o + 4] = dy / l * (1 - nz * .4); d[o + 5] = nz; d[o + 6] = m ? 0 : 1 } }
    for (let y = 0; y < ROWS; y++) for (let x = 0; x < COLS; x++) { const o = (BODY + y * COLS + x) * 7, sx = x < 3 ? -1 : 1, k = [2, 1, 0][x < 3 ? x : 5 - x], half = BODY_W[y], bx = r[152 * 3] * .6 + cx * .4; d[o] = bx + sx * f.S * (k === 2 ? half + .22 : k === 1 ? half : half * .4); d[o + 1] = cy + f.S * BODY_Y[y]; d[o + 2] = f.S * .6; d[o + 3] = sx * (k ? .55 : .15); d[o + 4] = -.45; d[o + 5] = .7; d[o + 6] = k === 2 ? 0 : 1 }
    geoV.n = BODY + COLS * ROWS; upload(gl, geoV); gl.uniform1f(pGeo.u.depth, 1 / f.S); gl.drawElements(gl.TRIANGLES, all.length, gl.UNSIGNED_SHORT, 0) }
    gl.disable(gl.DEPTH_TEST) }

  /** @return is there anything to see. */
  function drawHorns(live, t, fires, camera) {
    const size = hasHorns ? hornSize(t) : 0; if (size <= .02) return false
    const {w, h, fb, tex} = horn.picture, u = pHorn.u, [front, power] = hornHeat(t, hasFire)
    gl.bindFramebuffer(gl.FRAMEBUFFER, horn.ms); gl.viewport(0, 0, w, h); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.useProgram(pHorn.p)
    bind(0, horn.tex[0], u.colorT); bind(1, horn.tex[1], u.reliefT); bind(2, noiseT, u.noiseT); bind(3, geo.tex[0], u.geo); bind(4, env.tex[0], u.env); bind(5, lightT.tex[0], u.lightT); bind(6, camera, u.cam); gl.bindSampler(6, smp); gl.uniform2f(u.size, W, H); gl.bindVertexArray(horn.va)
    for (const f of live) { const S = f.S, {X, Y, Z, at, wide, long} = f.horn, i = f.slot * 4; gl.uniform3fv(u.ax, new Float32Array([...X, ...Y, ...Z])); gl.uniform1f(u.S, S); gl.uniform1i(u.slot, f.slot); gl.uniform4f(u.fire, fires[i] / S, fires[i + 1] / S, fires[i + 2], fires[i + 3]); gl.uniform4f(u.heat, front, power, t, f.m.blood * smooth(.6, 1.1, t))
      for (const q of at) { gl.uniform2f(u.life, f.shown, f.seed * .37 + q.s * .2); gl.uniform3f(u.root, q.q[0], q.q[1], q.z - .035); gl.uniform2f(u.form, HORN * long * size, q.s * wide); gl.drawElements(gl.TRIANGLES, horn.count, gl.UNSIGNED_SHORT, 0) } }
    gl.bindSampler(6, null); gl.disable(gl.DEPTH_TEST); gl.bindVertexArray(null); gl.bindFramebuffer(gl.READ_FRAMEBUFFER, horn.ms); gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, fb); gl.blitFramebuffer(0, 0, w, h, 0, 0, w, h, gl.COLOR_BUFFER_BIT, gl.NEAREST); bind(0, tex[0]); gl.generateMipmap(gl.TEXTURE_2D); return true }

  function drawTeeth(f, split) { // result: centre and size on the screen
    const m = f.m, S = f.S, w = (f.wl + f.wr) * m.k * 1.04, open = Math.max(m.low - m.up, 0), size = w * S, half = open / 2 / w, a = clamp((half - .17) / .52, 0, .8), q = f.toScreen((f.wr - f.wl) * m.k / 2, (m.up + m.low) / 2 + .004 + m.sy)
    const yaw = f.yaw * .8, pitch = f.pitch * .4, roll = -Math.atan2(f.ey, f.ex), cy = Math.cos(yaw), sy = Math.sin(yaw), cx = Math.cos(pitch), sx = Math.sin(pitch), cz = Math.cos(roll), sz = Math.sin(roll), M = [cy, sx * sy, -cx * sy, 0, cx, sx, sy, -sx * cy, cx * cy], R = new Float32Array(9); for (let i = 0; i < 3; i++) { const x = M[i * 3], y = M[i * 3 + 1]; R[i * 3] = cz * x - sz * y; R[i * 3 + 1] = sz * x + cz * y; R[i * 3 + 2] = M[i * 3 + 2] }
    gl.uniform1i(pTeeth.u.slot, f.slot); gl.uniform3fv(pTeeth.u.turn, R); gl.uniform3f(pTeeth.u.cell, split < 1 ? (f.slot & 1) - .5 : 0, split < 1 ? (f.slot >> 1) - .5 : 0, split)
    const from = isLight || split < 1 ? 2 : 0 // the fine jaws are for one face near the camera
    jaws.slice(from, from + 2).forEach((j, i) => { gl.uniform2f(pTeeth.u.jaw, i ? a * .75 : -a * 1.25, HINGE); gl.bindVertexArray(j.va); gl.drawElements(gl.TRIANGLES, j.count, gl.UNSIGNED_SHORT, 0) })
    return [q[0], q[1], size, 1] }

  function draw({camera, faces, time: t, dt, target: framebuffer = null}) {
    for (const s of [gl.DEPTH_TEST, gl.STENCIL_TEST, gl.CULL_FACE, gl.BLEND, gl.SCISSOR_TEST]) gl.disable(s); gl.colorMask(true, true, true, true); gl.depthMask(true); gl.blendEquation(gl.FUNC_ADD); for (let i = 0; i < 12; i++) gl.bindSampler(i, null)
    dt = Math.max(dt, .001); track(faces, t, dt); dt = Math.min(dt, .1)
    const live = slots.filter(f => f.has && f.shown > 0)
    if (!live.length || t <= 0 || t >= T.end) { gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pCopy); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); triangle(); gl.bindSampler(0, null); gl.bindVertexArray(null); return }
    const fire = hasFire ? firePower(t) : 0, flick = fire * (.85 + .15 * Math.sin(t * 57) + .10 * Math.sin(t * 91)), thin = THIN[live.length] * (isLight ? .66 : 1), split = live.length > 1 ? .5 : 1, amount = Math.max(...live.map(f => f.shown)), big = Math.max(...live.map(f => f.S))
    for (const f of live) { f.act(t); f.normals(meshTri); f.horn = hasHorns && f.horns(W, H); f.jets = [ear(f, 0), ear(f, 1), nostril(f, 0), nostril(f, 1)]; const n = Math.max(1, Math.ceil(dt * 50 - .001)); for (let i = 1; i <= n; i++) step(f, t - dt + dt * i / n, dt / n, thin); fillPuffs(f, t) }
    live.sort((a, b) => a.S - b.S) // near faces last
    // small camera, light, head map
    out(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); triangle(); gl.bindSampler(0, null); bind(0, env.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)
    const cheeks = new Float32Array(16).fill(.5), share = new Float32Array(4); for (const f of slots) if (f.has) { [205, 425].forEach((i, k) => { cheeks[f.slot * 4 + k * 2] = f.raw[i * 3] / W; cheeks[f.slot * 4 + k * 2 + 1] = 1 - f.raw[i * 3 + 1] / H }); if (f.lost === 0) { share[f.slot] = f.lightOn ? 1 - Math.exp(-dt * 4) : 1; f.lightOn = true } }
    out(lightT); full(pLight); bind(0, env.tex[0], pLight.u.env); gl.uniform4fv(pLight.u.cheeks, cheeks); gl.uniform4fv(pLight.u.share, share); gl.uniform4f(pLight.u.lamp, 1.9, .24, .32, .95); gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); gl.colorMask(true, true, true, false); triangle(); gl.colorMask(true, true, true, true); gl.disable(gl.BLEND); drawGeo(live)
    // the faces
    out(faceT); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); full(pFace); bind(0, noiseT, pFace.u.noiseT); bind(1, env.tex[0], pFace.u.env); gl.enable(gl.SCISSOR_TEST)
    const middle = f => f.toScreen(0, -.12)
    for (const f of live) { const u = pFace.u, m = f.m, [x, y] = middle(f), kx = faceT.w / W, ky = faceT.h / H, left = clamp(Math.floor((x - f.S) * kx), 0, faceT.w), low = clamp(Math.floor((H - y - f.S) * ky), 0, faceT.h), right = clamp(Math.ceil((x + f.S) * kx), 0, faceT.w), top = clamp(Math.ceil((H - y + f.S) * ky), 0, faceT.h); if (right <= left || top <= low) continue
      gl.scissor(left, low, right - left, top - low); const others = new Float32Array(12); let n = 0; for (const o of live) if (o !== f) others.set([...middle(o), o.S * o.shown, 1], n++ * 4)
      gl.uniform2f(u.size, W, H); gl.uniform2f(u.middle, x, y); gl.uniform4fv(u.other, others); gl.uniform1f(u.shown, f.shown); gl.uniform1f(u.vein, m.vein); if (hasHorns) gl.uniform4f(u.rootAt, ...f.horn.at[0].p, ...f.horn.at[1].p); else gl.uniform4f(u.rootAt, 0, 0, 0, 0); gl.uniform2f(u.rootK, hasHorns ? hornBulge(t) : 0, hasHorns ? hornRing(t) : 0); gl.uniform2f(u.brow, f.across(8), f.down(8))
      gl.uniform4f(u.fO, f.ox, f.oy, f.S, f.chin - f.low); gl.uniform4f(u.fA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.fL, f.up, f.low, f.yl, f.yr); gl.uniform4f(u.mA, m.k, m.up, m.low, m.round); gl.uniform4f(u.mB, m.rollU, m.rollL, m.raise, 0); gl.uniform4f(u.fC, m.puffL, m.puffR, m.jawM, m.chinUp); gl.uniform4f(u.fN, f.nose[0], f.nose[1], m.flare, m.wrinkles); gl.uniform4fv(u.fE, f.eyes); gl.uniform2fv(u.eyeW, f.eyeW); gl.uniform4fv(u.eyeH, f.eyeH); gl.uniform2fv(u.drop, f.drop); gl.uniform4f(u.fH, f.head[0], f.head[1], m.gx, m.gy); gl.uniform4fv(u.fB, f.brows); gl.uniform4fv(u.fV, f.veins); gl.uniform4f(u.mood, m.brow, m.innocent, m.squint, m.blink); gl.uniform4f(u.stir, m.sx, m.sy, m.turn, 0); triangle() }
    gl.disable(gl.SCISSOR_TEST)
    // dentures: one face takes the whole picture, several - a quarter each
    const tooth = new Float32Array(16); if (live[0].m.cave > .01 && t < T.calm) { out(tile); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.useProgram(pTeeth.p); bind(0, noiseT, pTeeth.u.noiseT); bind(1, lightT.tex[0], pTeeth.u.lightT); for (const f of live) tooth.set(drawTeeth(f, split), f.slot * 4); gl.disable(gl.DEPTH_TEST); bind(0, tile.tex[0]); gl.generateMipmap(gl.TEXTURE_2D) }
    // smoke
    out(shadeT); gl.clear(gl.COLOR_BUFFER_BIT); gl.useProgram(pShade.p); gl.uniform2f(pShade.u.size, W, H); gl.uniform3f(pShade.u.lamp, ...SUN); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); for (const f of live) if (puffV[f.slot].n) { upload(gl, puffV[f.slot]); gl.uniform1f(pShade.u.S, f.S); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, puffV[f.slot].n) }
    out(smokeT); gl.clear(gl.COLOR_BUFFER_BIT); gl.useProgram(pSmoke.p); { const u = pSmoke.u; bind(0, puff.tex[0], u.puffA); bind(1, puff.tex[1], u.puffB); bind(2, noiseT, u.noiseT); bind(3, geo.tex[0], u.geo); bind(4, env.tex[0], u.env); bind(5, lightT.tex[0], u.lightT); gl.uniform2f(u.size, W, H); gl.uniform1f(u.rough, ROUGH) }
    const fires = new Float32Array(16), waves = new Float32Array(16), w = t - T.roar
    for (const f of live) { const m = f.m, S = f.S, o = f.slot * 4, hot = f.toScreen(0, mix(m.up, m.low, .6)), mz = -(f.raw[14 * 3 + 2] - f.oz) / S, d = f.fwd
      fires.set([hot[0] + d[0] * .25 * S, hot[1] + .06 * S, mz + .22, flick * .40 * f.shown], o); waves.set([...hot, w > 0 ? w * S * 4.2 : 0, w > 0 && w < 1.4 ? .055 * S * Math.exp(-w * 5.5) * f.shown : 0], o)
      if (f.puffs2) { const u = pSmoke.u, nose = f.toScreen(f.nose[0], f.nose[1] - .05); gl.bindVertexArray(puffV[f.slot].va); gl.uniform1f(u.S, S); gl.uniform1i(u.slot, f.slot); gl.uniform4f(u.fire, hot[0] + d[0] * .3 * S, hot[1] + .05 * S, mz + .30, flick * .75); gl.uniform4f(u.blush, nose[0], nose[1], 0, .030 * m.blood * smooth(.6, 1.1, t)); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, f.puffs2) } }
    const rs = t - T.ring; if (rs > 0 && rs < 1.12) { ringV.n = 0
      for (const f of live) if (f.ringFrom) { const c = ringAt(f, rs), e = 1 - Math.exp(-rs * 3.4), z = c[2] / f.S, k = Math.max(1 - (z + (f.raw[13 * 3 + 2] - f.oz) / f.S) / CAMERA, .4); ringV.data.set([c[0], c[1], f.S / k, f.slot, .022 + .118 * e + .03 * rs, .016 + .024 * e + .012 * rs, .45 + .25 * Math.sin(rs * 3 + f.seed), rs * 7 + f.seed, smooth(0, .05, rs) * (1 - smooth(.62, 1.1, rs)) * f.shown, smooth(.35, 1.1, rs) * 1.3, 0, 0], ringV.n++ * 12) }
      if (ringV.n) { const u = pRing.u; upload(gl, ringV); gl.useProgram(pRing.p); bind(0, noiseT, u.noiseT); bind(1, lightT.tex[0], u.lightT); bind(2, env.tex[0], u.env); gl.uniform2f(u.size, W, H); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, ringV.n) } }
    gl.disable(gl.BLEND); const isHorned = drawHorns(live, t, fires, camera); if (fire > 0) { bind(0, smokeT.tex[0]); gl.generateMipmap(gl.TEXTURE_2D) }
    // the picture
    const {jet, column, blood, beat} = live[0].m, amp = (.0022 * jet + .0060 * fire + .0045 * Math.max(0, ring(t, T.roar, 6, 40))) * short * amount, zoom = 1 + amp * 3.2 / short + (.012 * jet + .035 * smooth(T.roar - .22, T.roar, t) * (1 - smooth(T.roar + .1, T.calm, t))) * amount
    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pComp); const u = pComp.u
    bind(0, camera, u.cam); gl.bindSampler(0, smp); bind(1, env.tex[0], u.env); bind(2, faceT.tex[0], u.warpA); bind(3, faceT.tex[1], u.warpB); bind(4, geo.tex[0], u.geo); bind(5, noiseT, u.noiseT); bind(6, smokeT.tex[0], u.smoke); bind(7, shadeT.tex[0], u.shade); bind(8, tile.tex[0], u.tile); bind(9, lightT.tex[0], u.lightT); bind(10, isHorned ? horn.picture.tex[0] : noiseT, u.horn); gl.uniform3f(u.hornK, isHorned ? 1 : 0, isHorned ? hornHeat(t, hasFire)[1] : 0, Math.log2(big * .035 / HORN_PART))
    const O = new Float32Array(16), A = new Float32Array(16), mouths = new Float32Array(16), looks = new Float32Array(16)
    for (const f of live) { const m = f.m, o = f.slot * 4; O.set([f.ox, f.oy, f.S, f.shown], o); A.set([f.ex, f.ey, ...f.eyeW], o); mouths.set([m.cave, m.low - m.up, m.low, .558 * (f.wl + f.wr)], o); looks.set(f.eyes, o) }
    gl.uniform2f(u.size, W, H); gl.uniform4fv(u.fO, O); gl.uniform4fv(u.fA, A); gl.uniform4fv(u.mouth, mouths); gl.uniform4fv(u.look, looks); gl.uniform4fv(u.fire, fires); gl.uniform4fv(u.wave, waves); gl.uniform4fv(u.teeth, tooth); gl.uniform4f(u.shake, amp * Math.sin(t * 113), amp * Math.sin(t * 89 + 1), zoom, .006 * fire * amount)
    gl.uniform4f(u.flush, column, blood, beat, (.35 * bump(t, T.roar + .04, T.fire, T.fire + .02, T.fire + .1) + bump(t, T.fire - .06, T.fire + .05, T.shut - .15, T.shut)) * (.6 + .5 * flick) * (hasFire ? 1 : 0)); gl.uniform4f(u.sootK, (hasFire ? 1 : 0) * smooth(T.fire + .10, T.fire + .5, t) * (1 - smooth(T.clean, T.clean + .1, t)), t < T.fall ? -9 : mix(-.95, .75, step01(T.fall, T.clean, t)), t, fire)
    gl.uniform4f(u.whole, smooth(0, .05, t) * (1 - smooth(T.end - .06, T.end - .005, t)), big, split, TILE); triangle(); gl.bindSampler(0, null)
    let bits = 0; for (const f of live) for (let i = 0; i < f.bitN; i++) { const e = bitV.data, b = f.bits, o = i * 10, k = bits++ * 8, a = b[o + 5] / b[o + 6], isHot = b[o + 7] > 0, l = isHot ? .030 : .012; e[k] = b[o]; e[k + 1] = b[o + 1]; e[k + 2] = b[o + 2] * l; e[k + 3] = b[o + 3] * l; e[k + 4] = Math.max(b[o + 4], .9); e[k + 5] = isHot ? 1.6 * (1 - a) * f.shown : 0; e[k + 6] = b[o + 8] * (1 - a * a) * (1 - smooth(T.end - .2, T.end - .04, t)) * f.shown; e[k + 7] = b[o + 7] * (1 - a) }
    if (bits) { bitV.n = bits; upload(gl, bitV); gl.useProgram(pBit.p); gl.bindVertexArray(bitV.va); gl.uniform2f(pBit.u.size, W, H); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.colorMask(true, true, true, false); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, bits); gl.colorMask(true, true, true, true); gl.disable(gl.BLEND) }
    gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart, length: T.end}
}
