// "Crazy eyes" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// The eyes swell inside the face and live their own life. Everything is analytic: no meshes, no depth, no MSAA.
// Passes: small camera -> light (a row per face) -> colour of the iris -> room for reflections -> mouth mask -> copy of the camera -> one quad per face.
// Lengths of the face are in face heights S (landmarks 10-152); the frame of an eye: u along the corners, v down; time - seconds from the start.

// ---------------------------------------------------------------- constants
const POINTS = 468, FACES = 4
const LENGTH = 5.45                       // from here on the picture is the plain camera
const JAW = .052                         // how far the lower lip drops
const EDGE_Y = .05
const STEP = 1 / 240
const INNER = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const UPPER = [191, 80, 81, 82, 13, 312, 311, 310, 415, 185, 40, 39, 37, 0, 267, 269, 270, 409]
const LOWER = [95, 88, 178, 87, 14, 317, 402, 318, 324]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const EYES = [[7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163], [249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390]]
// left end, right end, upper lid, lower lid, iris centre, iris sides
const EYE = [[33, 133, [160, 159, 158], [144, 145, 153], 468, 469, 471], [362, 263, [385, 386, 387], [380, 374, 373], 473, 474, 476]]

// ---------------------------------------------------------------- small math
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }
const tail = (a, w, d) => a < 0 ? 0 : Math.exp(-a * d) * Math.cos(a * w)
const ring = (a, w, d) => a < 0 ? 0 : Math.exp(-a * d) * Math.sin(a * w)
const jump = (a, w, d) => a <= 0 ? 0 : 1 - tail(a, w, d) // a step with an elastic overshoot

// ---------------------------------------------------------------- timeline
const T_IN = .10, T_STEPS = [.12, .27, .42], WEIGHTS = [.40, .30, .30]
const T_ACT = .76, D_LOOK = .66, D_ROLL = .50, D_FLY = .72
const T_CROSS = T_ACT + D_LOOK + D_ROLL + D_FLY, T_SHOCK = T_CROSS + .64, T_PEEK = T_SHOCK + .32, T_FOCUS = T_PEEK + .32
const T_SLAP = T_FOCUS + .74, T_SHRINK = 5.05, T_OUT = 5.22 // T_OUT: the lids are closed, the real eyes come back behind them
const blink = (t, at, down, hold, up) => smooth(at, at + down, t) * (1 - smooth(at + down + hold, at + down + hold + up, t))
function grow(t, late) { // 0 - the real eye, 1 - huge
  let g = 0
  for (let i = 0; i < 3; i++) g += WEIGHTS[i] * jump(t - T_STEPS[i] - late, 40, 13)
  g += .11 * ring(t - T_SHOCK, 34, 9) - .10 * bump(t, T_SLAP, T_SLAP + .07, T_SLAP + .10, T_SLAP + .16) + .07 * ring(t - T_SLAP - .16, 36, 11)
  g += .07 * bump(t, T_SHRINK - .10, T_SHRINK - .01, T_SHRINK, T_SHRINK + .05)
  return g * (1 - smooth(T_SHRINK, T_OUT - .01, t))
}
// vertical stretch of the head: a wobble at every blow
function stretch(t) {
  let y = -.028 * bump(t, .02, .09, .10, .16)
  for (let i = 0; i < 3; i++) y += .024 * ring(t - T_STEPS[i], 30, 11)
  y += .050 * ring(t - T_SHOCK, 27, 8) - .040 * bump(t, T_SLAP, T_SLAP + .07, T_SLAP + .10, T_SLAP + .17) + .024 * ring(t - T_SLAP - .16, 30, 10)
  y -= .030 * ring(t - T_OUT + .04, 30, 12)
  return y * (1 - smooth(LENGTH - .10, LENGTH - .01, t))
}
function jaw(t) {
  let j = .45 * jump(t - T_STEPS[0], 26, 12) + .25 * jump(t - T_STEPS[1], 26, 12) + .30 * jump(t - T_STEPS[2], 26, 12)
  j += .10 * Math.sin(t * 5.2) * bump(t, .8, 1.2, 3.4, 3.7) - .25 * bump(t, T_CROSS + .02, T_CROSS + .30, T_SHOCK - .02, T_SHOCK + .02) + .75 * ring(t - T_SHOCK, 15, 4.5)
  j *= 1 - .45 * smooth(T_FOCUS, T_FOCUS + .2, t)
  return Math.max(j, 0) * (1 - .9 * bump(t, T_SLAP, T_SLAP + .06, T_SLAP + .12, T_SLAP + .24)) * (1 - smooth(T_SHRINK, T_OUT + .06, t))
}

// ---------------------------------------------------------------- shaders
const HEAD = `#version 300 es
precision highp float; precision highp int; precision highp sampler2D;
float sq(float x){ return x*x; }
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `
const VS_MASK = `layout(location=0) in vec2 a; layout(location=1) in vec2 b; uniform vec2 size; out vec2 v;
void main(){ v=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0, 1);} `
const FS_MASK = `in vec2 v; out vec4 o; void main(){ o=vec4(v,0,1); } `

// one texel per eye: the person's own iris colour, linear. Glints and the pupil count little. Blended over the first frames, then kept
const FS_IRIS = `uniform sampler2D cam; uniform vec2 size; uniform vec4 at[8]; out vec4 o; // at: x y radius weight
void main(){ vec4 k=at[int(gl_FragCoord.x)]; vec4 s=vec4(0);
  for(int i=0;i<16;i++){ float a=(float(i)+.5)*.19635-.35, r=(i&1)==0?.62:.80; vec2 p=k.xy+vec2(cos(a*1.27),sin(a*1.27))*k.z*r; vec3 c=texture(cam,vec2(p.x/size.x,1.-p.y/size.y)).rgb; c*=c; float l=dot(c,vec3(.3,.59,.11)); s+=vec4(c,1.)/(l*l+.004); }
  o=vec4(s.rgb/s.a, k.w); } `
// colour and side of the key light from the brighter cheek, the average of the picture, the skin; blended into the old value, so it moves slowly. A row per face
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks[4], share; out vec4 o; // texels: key, mean, side, skin
void main(){ int f=int(gl_FragCoord.y); vec4 q=cheeks[f]; vec3 a=textureLod(env,q.xy,2.5).rgb, b=textureLod(env,q.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6); // the cheek without the colour of the skin
  int i=int(gl_FragCoord.x); vec3 r=i==0?c*clamp(m*m*1.35+dot(mean,w)*.35+.20,.27,.72):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):max(a*a,b*b); o=vec4(r, f==0?share.x:f==1?share.y:f==2?share.z:share.w); } `
// the room that the metal and the wet eyes reflects, indexed by the half vector (a ball seen from the front); made from the camera frame, with real lamp-like contrast
const VS_ROOM = `uniform sampler2D lightT; uniform int slot; out vec2 uv; flat out vec4 key; flat out vec3 mean;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); key=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb, texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); mean=texelFetch(lightT,ivec2(1,slot),0).rgb; } `
const FS_ROOM = `in vec2 uv; flat in vec4 key; flat in vec3 mean; uniform sampler2D env; uniform vec2 at; uniform float drift; out vec4 o;
vec3 frame(vec2 u,float l){ vec3 c=textureLod(env,clamp(u,.01,.99),l).rgb; return c*c; }
float box(vec2 p,vec2 c,vec2 h,float s){ vec2 q=abs(p-c)-h; float d=length(max(q,0.))+min(max(q.x,q.y),0.); return 1.-smoothstep(-s,s,d); }
void main(){
  vec2 p=uv*2.-1.; float r=min(dot(p,p),.999); vec3 n=vec3(p,sqrt(1.-r)), R=vec3(2.*n.z*p, 2.*n.z*n.z-1.);
  float el=asin(clamp(-R.y,-1.,1.))+drift*.3, az=atan(R.x,R.z+1e-4)+drift; vec3 W=vec3(.3,.59,.11);
  vec2 fu=vec2(.5)+vec2(R.x,-R.y)*vec2(.52,.5); // the street behind the camera looks like the one in front of it
  float face=1.-smoothstep(.12,.36,length(vec2(fu.x-at.x, max(fu.y-at.y,0.)))); // the person does not reflect in the own face
  vec3 c=mix(frame(fu,.6),mix(frame(vec2(.06,fu.y),3.),frame(vec2(.94,fu.y),3.),smoothstep(.25,.75,fu.x)),face*.85); float ml=dot(mean,W), l=dot(c,W);
  vec3 K=key.rgb; float unit=dot(K,W);
  c*=pow((l+.004)/(ml+.004),.8); c=mix(c,mean*l/(ml+.01),.2); c*=unit*.44/(ml*.9+unit*.25); // the same scene with the range of a real one
  float sky=smoothstep(-.02,.10,el), ground=1.-sky; vec3 skyC=mix(K,mean/max(ml,.01)*unit,.35);
  c=c*mix(.34,1.,sky)+skyC*sky*(.16+.60*exp(-sq((el-.24)/.15))+.42*smoothstep(.45,1.4,el));
  c+=K*vec3(1.,.74,.48)*ground*(.012+.11*smoothstep(-.45,-1.0,el)*smoothstep(-1.62,-1.15,el)+.10*smoothstep(.10,.0,abs(el+.36)));         // light coming back from the chest and the ground
  float me=exp(-az*az/.10-sq((el+.18)/.50)); c*=1.-.80*me;       // the phone and the person holding it: the dark heart of the metal
  float roofs=.13+.07*sin(az*2.3+.8)+.05*sin(az*5.9+2.)+.035*smoothstep(-.2,.2,sin(az*13.)); c*=1.-.82*(1.-smoothstep(roofs-.02,roofs+.02,el))*smoothstep(-.10,-.02,el); // dark skyline against the sky
  c+=K*vec3(1.,.76,.5)*ground*.17*smoothstep(-.1,1.,sin(el*7.5+1.3*sin(az*2.3+1.)+.4*sin(az*5.1)))*smoothstep(-1.5,-1.0,el)*(.45+.55*smoothstep(.1,.7,abs(az))); // broken light on the ground
  c*=min(1.,1.25*unit/max(dot(c,W),1e-4)); // only the lamp may be a hard glint
  float side=key.w, kaz=side*.95+(side>=0.?.12:-.12);
  float lamp=box(vec2(az,el),vec2(kaz,.78),vec2(.46,.27),.04); lamp*=.55+.45*smoothstep(.5,1.05,el); float big=exp(-sq((az-kaz)/.95)-sq((el-.85)/.60));
  float strip=box(vec2(az,el),vec2(-sign(kaz)*1.50,-.05),vec2(.20,.95),.09);
  float rim=box(vec2(az,el),vec2(sign(kaz)*2.05,-.05),vec2(.24,1.05),.10);
  float wall=box(vec2(az,el),vec2(-sign(kaz)*.90,-.12),vec2(.17,.62),.15);
  float low=box(vec2(az,el),vec2(kaz*.6,-.80),vec2(.55,.16),.20);
  c+=K*(low*vec3(1.,.8,.55)*1.25+lamp*4.4+big*.45+strip*1.3+rim*.5);
  o=vec4(min(c,vec3(8.)),1); } `

// the quad of one face
const VS_FACE = `uniform sampler2D lightT; uniform vec4 quad; uniform vec2 size; uniform int slot; out vec2 P; flat out vec4 key, sun; flat out vec3 amb, skin; flat out vec2 side; uniform sampler2D env; uniform vec4 cheek; // quad: x0 y0 x1 y1
void main(){ vec2 c=vec2(gl_VertexID&1,gl_VertexID>>1); P=mix(quad.xy,quad.zw,c); gl_Position=vec4(P.x/size.x*2.-1.,1.-P.y/size.y*2.,0,1);
  key=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb, texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); amb=texelFetch(lightT,ivec2(1,slot),0).rgb; skin=texelFetch(lightT,ivec2(3,slot),0).rgb;
  sun=vec4(normalize(vec3(key.w*.42,-.62,.78)),0.);
  vec3 w=vec3(.3,.59,.11), a=textureLod(env,cheek.xy,3.).rgb, b=textureLod(env,cheek.zw,3.).rgb; side=clamp(pow(vec2(dot(a*a,w),dot(b*b,w))/max(dot(skin,w),.004),vec2(.55)),.40,1.); } ` // how much of the light reaches the left and the right half of the face;  // towards the lamp, y down
const FS_FACE = `in vec2 P; out vec4 o; flat in vec4 key, sun; flat in vec3 amb, skin; flat in vec2 side;
uniform sampler2D cam, env, mask, room, irisT, noiseT; uniform vec2 size; uniform int slot; uniform float show; uniform vec4 other[3]; // other faces: x y S, 1 if there is one

uniform vec4 mO, mA, mJ, mK;     // mouth: O.xy S seam | ex.xy wLeft wRight | lower lip down, upper lip up, cornerLeft cornerRight | growthLeft growthRight - -
uniform vec4 head;               // middle of the head, stretch across, stretch down
uniform vec4 eC[2], eS[2], eD[2], eL[2]; // eyes: middle, axis | in the picture: half-width, up, down, distance to the middle of the nose | shown: the same, growth | upper lid, lower lid (0 open 1 closed), brow, the ball is there
uniform vec4 eG[2], eP[2], eM[2];        // direction of the look, sine of the iris | pupil, seed, vessels, blur of a fast look | speed of the head in half a shutter px, wobble of the wet film
const float BU=.42, BL=.34, BX=.33;      // how far the skin moves: up, down, to the temple
vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec2 toUv(vec2 p){ return vec2(p.x/size.x, 1.-p.y/size.y); }
float h1(float n){ return fract(sin(n*12.9898)*43758.547); }
vec3 mirror(vec3 R, float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
vec3 shoulder(vec3 c){ return mix(c, .62+.38*(1.-exp(-(c-.62)/.38)), step(.62,c)); }
vec2 lipShift(float x, float y, float w, float k, float a, float b){
  float W=w+y*k, g=x/W, e=max(0.,1.-g*g), t=clamp((y-a)/(b-a),0.,1.);
  float p=e*e*(3.-2.*e), dp=6.*e*(1.-e)*2.*g*g*k/W, f=1.-t*t*(3.-2.*t), df=-6.*t*(1.-t)/(b-a);
  return vec2(p*f, dp*f+p*df); }
vec2 jawWarp(vec2 p){
  vec2 O=mO.xy; float S=mO.z; vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), d=(p-O)/S;
  if(dot(d,d)<.45 && abs(mJ.x)+abs(mJ.y)>.0005){
    vec2 q=vec2(dot(d,ex),dot(d,ey)); bool right=q.x>=0.; float x=abs(q.x), w=right?mA.w:mA.z, corner=right?mJ.w:mJ.z, k=right?mK.y:mK.x, t=min(x/w,1.);
    float seam=mix(mO.w,corner,t*t), y0=q.y-seam; bool low=y0>0.; y0=abs(y0);
    vec4 z=low?vec4(k,.04,.42,1.):vec4(1.,.02,.15,1.); float y=y0;
    for(int n=0;n<3;n++){ vec2 m=lipShift(x,y,w,z.x,z.y,z.z)*(low?mJ.x:mJ.y)*z.w; y=max(y-(y+m.x-y0)/(1.+m.y),0.); }
    q.y=low?seam+y:seam-y; p=O+(ex*q.x+ey*q.y)*S; }
  return p; }

// along one direction from the middle of the eye: edge of the shown opening, the skin that lies there, the end of the moving skin
vec4 border(vec2 dir, vec4 q, vec4 s, float cl, float inner){
  bool t=dir.y<0.; float g=q.w, Rt=1./length(dir/vec2(q.x,t?q.y:q.z)), Rs=1./length(dir/vec2(s.x,t?s.y:s.z)), Bd=1./length(dir/vec2(dir.x*inner>0.?s.w:BX,t?BU:BL)), Ro=Rt+.0140*g+.0015, up=smoothstep(.20,.85,-dir.y), sh=smoothstep(.0,.2,cl);
  Bd=max(Bd,Ro*1.10); Rs+=(.032*sh+.020*cl)*mix(.30,1.,min(g,1.))*up+(.005+.013*abs(dir.y))*g;                     // the closing lid pulls the skin out of the fold
  float lim=Bd-2.2*(Bd-Ro), h=clamp(.5+.5*(lim-Rs)/.015,0.,1.); return vec4(Rt,mix(mix(Rs,lim,h)+.015*h*(1.-h)*g,Rs,step(Ro,Rs)),Bd,0.); }
// the wet ball: n - its normal, vis - light that comes between the lids, dr - lids in the reflection
vec3 ball(int i, vec3 n, float vis, float dr){
  vec4 G=eG[i], B=eP[i]; vec3 K=key.rgb*(i==0?side.x:side.y), L=sun.xyz, g=G.xyz, tx=normalize(vec3(g.z,0.,-g.x)), ty=cross(g,tx); mat3 T=mat3(tx,ty,g); const vec3 V=vec3(0,0,1);
  vec3 d=n*T, vo=V*T; float si=G.w, ci=sqrt(1.-si*si), rr=length(d.xy), q=rr/si;
  float cor=(1.-smoothstep(.80,1.22,q))*step(0.,d.z); vec3 no=normalize(d+vec3(d.xy*.42*cor,0.)), nw=normalize(n+T*vec3(d.xy*.42*cor,0.));
  float ndl=dot(n,L), wrap=pow(clamp((ndl+.42)/1.42,0.,1.),1.25);
  vec3 light=(K*wrap*1.62 + amb*(.75-.35*n.y))*vis + skin*(max(n.y,0.)*.34+.05)*(.4+.6*vis);
  float a=atan(d.y,d.x+1e-5)*.15915494, th=acos(clamp(d.z,-1.,1.))*.31830989; vec3 w=mix(vec3(.96,.945,.92),vec3(.90,.70,.62),smoothstep(.20,.62,th)*.55); // white, warmer behind
  float ve=pow(1.-abs(textureLod(noiseT,vec2(a*2.+B.y,th*.55+.1*sin(a*31.4)),1.).r*2.-1.),18.), f3=.5;
#ifndef LIGHT
  ve+=.45*pow(1.-abs(textureLod(noiseT,vec2(a*4.,th*.9+B.y),.8).g*2.-1.),20.);
#endif
  w=mix(w,vec3(.70,.16,.12),ve*smoothstep(.20,.44,th)*B.z); light=mix(light,vec3(lum(light)),.30); vec3 c=w*light+vec3(.10,.022,.012)*lum(K)*exp(-ndl*ndl*14.)*vis;
  if(q<1.5 && d.z>0.){ vec3 rf=refract(-vo,no,.746); vec3 p=d*(1.+.07*cor); float t=(ci-.05-p.z)/min(rf.z,-.12); vec2 h=(p+rf*t).xy/si; float ro=length(h), f=atan(h.y,h.x+1e-5)*.15915494, pu=B.x, so=.030+B.w*.10;
    int e=slot*2+i, e2=slot*2+1-i; vec3 own=mix(texelFetch(irisT,ivec2(e,0),0).rgb,texelFetch(irisT,ivec2(e2,0),0).rgb,.45); own.r=min(own.r,own.g*2.2); float ol=lum(own);
    own=mix(vec3(.20,.10,.045),own/max(ol,1e-4)*clamp(ol*2.4+.045,.060,.20),smoothstep(.0015,.012,ol)); own=max(mix(vec3(lum(own)),own,.98),.004);
    float lo=B.w*3., rn=(ro-pu)/max(1.-pu,.1); // the fibres run from the pupil to the rim and stretch with it
    float f1=textureLod(noiseT,vec2(f*5.,rn*.10+B.y),lo).r, f2=textureLod(noiseT,vec2(f*14.,rn*.20+B.y),lo).g;
#ifndef LIGHT
    f3=textureLod(noiseT,vec2(f*3.,rn*.5),0.).b;
#endif
    vec3 ic=own*(.34+2.2*f1*f1+1.7*f2*f2)*(.8+.4*f3); ic+=own*vec3(1.6,1.2,.8)*exp(-sq((rn-.20)/.13))*(.4+f2); ic*=1.-.90*smoothstep(.72,1.,ro);
    vec2 lo2=(L*T).xy; float cau=max(dot(h,-lo2),0.); vec3 il=(K*(1.15+3.6*cau*cau+1.0*cau)+amb*1.1)*(.35+.65*vis); ic*=il*smoothstep(pu-so,pu+so,ro); ic+=vec3(.0035);
    float m=(1.-smoothstep(.93-so*.6,1.03+so*.6,ro))*(1.-smoothstep(1.06,1.22,q)); c*=1.-.42*(1.-smoothstep(.98,1.30,q)); c=mix(c,ic,m); }
  vec3 R=reflect(-V,nw), e=mirror(R,B.w*2.5); float nv=max(nw.z,0.), F=.045+.70*pow(max(1.-nv,0.),4.5), kl=lum(key.rgb);
  return c*(1.-F*.8) + e*F*1.2*dr*(.35+.65*lum(K)/kl) + key.rgb*(smoothstep(2.3,4.0,lum(e)/kl)*.92 + smoothstep(1.3,2.6,lum(mirror(R,2.2))/kl)*.07)*dr*smoothstep(.05,.4,nv); }

void main(){
  float mn=min(size.x,size.y), S=mO.z; vec2 bd=max(min(P,size-P),0.)/mn, be=1.-exp(-bd/.055);
  vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), hd=(P-head.xy)/S; hd=vec2(dot(hd,ex),dot(hd,ey)); float hr=length(hd*vec2(.92,.80)), hg=(1.-smoothstep(.30,1.05,hr))*be.x*be.y;
  vec2 P1=P-(ex*hd.x*head.z+ey*hd.y*head.w)*hg*S;                     // the head without its stretch: everything below lives here
  // which eye: each one owns its half of the face
  vec2 c0=eC[0].xy, c1=eC[1].xy; int i=dot(P1-.5*(c0+c1),c1-c0)<0.?0:1; float inner=i==0?1.:-1.;
  vec4 C=eC[i], s=eS[i], q=eD[i], lid=eL[i]; vec2 a=C.zw, b=vec2(-a.y,a.x), d=(P1-C.xy)/S, l=vec2(dot(d,a),dot(d,b)); float r=max(length(l),1e-4), g=q.w; vec2 dir=l/r;
  bool close=r<.50, drawn=g>.001 || lid.x>.001; float T=.0015; vec4 rg=vec4(0); // most of the face is far from the eyes, nothing of them is counted there
  if(close){ T+=(.0095+.0085*textureLod(noiseT,dir*.23+eP[i].y,1.).r)*g; rg=border(dir,q,s,lid.x,inner); }
  float mb=dot(abs(vec2(dot(eM[i].xy,a),dot(eM[i].xy,b))*dir),vec2(1.));  // thickness of the lid; blur of the edge in a jerk of the head, px
  float qv=l.y<0.?q.y:q.z, sv=l.y<0.?s.y:s.z;
  float Rt=rg.x, Rs=rg.y, Bd=rg.z, Ro=Rt+T, up=smoothstep(.0,.6,-dir.y);
  vec2 cc=c1-c0; float mid=smoothstep(.0,.045,abs(dot(P1-.5*(c0+c1),cc))/(length(cc)*S));   // the halves of the face meet without a seam
  // opening between the lids
  float x=0., x1=0., w=1., ku=0., kl=0., vu=0., vl=0., eu=0., el=0., ee=0.;
  if(close){ x=l.x/q.x; x1=clamp(x,-1.,1.); w=sqrt(max(1.-x1*x1,0.)); float meet=q.z*mix(.88,.62,min(g,1.)); ku=mix(-q.y,meet+.004,lid.x); kl=mix(q.z,meet-.004,lid.y); vu=ku*w; vl=kl*w; float wi=max(w,.10), sl=x1/(q.x*wi);
  eu=(l.y-vu)/sqrt(1.+ku*ku*sl*sl); el=(vl-l.y)/sqrt(1.+kl*kl*sl*sl); ee=(length(l/vec2(q.x,qv))-1.); ee=-ee*length(l/vec2(q.x,qv))/max(length(l/vec2(q.x*q.x,qv*qv)),1e-3); if(r<.3*Rt) ee=.7*Rt;
  if(ku>0.&&l.y<0.) eu=min(eu,-length(vec2(max(abs(l.x)-q.x,0.),l.y))); }
  float e=min(min(eu,el),ee), inside=step(r,Rt), px=.75+mb;
  float top=smoothstep(-.03,.03,el-eu);                                // the nearest lid: 1 upper, 0 lower
  // where the skin comes from
  vec2 src=l; float patch0=0.;
  if(!close){}
  else if(r>Rt){ float t=clamp((r-Ro)/(Bd-Ro),0.,1.), H=Bd-Ro, m0=mix(1.,.62,min(g,1.)), t2=t*t, t3=t2*t;
    float f=r>=Bd?r:(2.*t3-3.*t2+1.)*Rs+(t3-2.*t2+t)*H*m0+(-2.*t3+3.*t2)*Bd+(t3-t2)*H; src=dir*f;
    src.y+=lid.z*.040*exp(-sq((l.y+q.y+.105)/.055)-sq(l.x/.15))*step(l.y,0.)*smoothstep(.02,.09,r-Rt)*mid; } // the brow acts
  else if(e<0. || lid.w<.5){ // the lid itself comes out of its fold and lies on the ball
    if(eu<0.){ float z=clamp((vu-l.y)/max(vu+q.y*w,.002),0.,1.); vec2 dc=normalize(vec2(q.x*x1,-q.y*w)+1e-5); src=mix(vec2(x1*s.x*.94,-(s.y+.014)*w),dc*border(dc,q,s,lid.x,inner).y,z); patch0=1.; }
    else if(el<0.){ float z=clamp((l.y-vl)/max(q.z*w-vl,.002),0.,1.); vec2 dc=normalize(vec2(q.x*x1,q.z*w)+1e-5); src=mix(vec2(x1*s.x*.94,(s.z+.010)*w),dc*(border(dc,q,s,lid.x,inner).y),z); patch0=1.; } }
  vec2 Q1=C.xy+(a*src.x+b*src.y)*S, Q=jawWarp(Q1);
#ifdef LIGHT
  vec3 c=lin(texture(cam,toUv(Q)).rgb);
#else
  float grad=clamp(length(fwidth(Q)),0.,8.);
  vec3 c=grad>2.6 ? lin((texture(cam,toUv(Q)).rgb*2.+texture(cam,toUv(Q+dFdx(Q)*.33)).rgb+texture(cam,toUv(Q-dFdx(Q)*.33)).rgb+texture(cam,toUv(Q+dFdy(Q)*.33)).rgb+texture(cam,toUv(Q-dFdy(Q)*.33)).rgb)/6.) : lin(texture(cam,toUv(Q)).rgb);
#endif
  vec3 K=key.rgb, ls=vec3(dot(sun.xy,a),dot(sun.xy,b),sun.z); float G1=min(g,1.);
  // throat of the opened mouth
  vec2 m=texture(mask,toUv(Q1)).xy;
  if(m.x>0.){ float deep=m.y/max(m.x,.05); vec3 en=lin(textureLod(env,toUv(Q1),5.).rgb), t=mix(en*vec3(.16,.035,.03)+K*vec3(.05,.009,.008),vec3(.006,.002,.002),smoothstep(.0,.62,deep));
    c=mix(c,t*clamp(lum(lin(textureLod(env,toUv(mO.xy),3.).rgb))/max(lum(skin),.01)*1.5,.25,1.),m.x); }
#ifdef LIGHT
  float fade=1.-smoothstep(.09,.14,max(r-Rt,0.)); // the shadows near the eye end sooner
  if(drawn && r<Rt+.14){
#else
  const float fade=1.;
  if(drawn && r<max(Bd,Rt+.22)){
#endif
    // farther away nothing of this is left, and most of the quad is there
    // light on the lids: they are drawn over a ball
    float out0=max(r-Rt,0.), here=i==0?side.x:side.y; vec3 nb;
    if(patch0>.5) nb=normalize(vec3(l/(vec2(q.x,qv)*1.10),.55)); else nb=normalize(vec3(dir*1.5*exp(-pow(out0/.050,1.6))*(1.-smoothstep(.45,1.,(r-Ro)/(Bd-Ro)))*mid,1.));
    vec3 loc=vec3(0);
#ifndef LIGHT
    loc=lin(textureLod(env,toUv(C.xy+(a*dir.x*s.x*1.25+b*dir.y*(l.y<0.?s.y+.030:s.z+.030))*S),2.2).rgb); // skin of this place
#endif
    float sp=clamp(length(eM[i].xy)/S*2.,0.,.06), lit=(max(dot(nb,ls),0.)+.22)/(ls.z+.22); { vec3 near=lin(textureLod(env,toUv(C.xy-b*(s.y+mix(.020,.042,G1))*S),1.2).rgb); c=mix(c,min(c,near*2.+.008),max(G1,patch0)*(1.-smoothstep(.03+sp,.08+sp,out0))*smoothstep(.35,.8,-dir.y)*mid); // a glint of the real eye must not slip through
            vec3 under=lin(textureLod(env,toUv(C.xy+b*(s.z+.055)*S),2.2).rgb), tone=mix(max(near,under*.62),mix(under,skin*here*.80,.5),mix(.55,.70,G1));
#ifdef LIGHT
      loc=mix(under,near,smoothstep(-.3,.3,-dir.y));
#endif
      float fr=eu<0.?clamp((l.y+q.y*w)/max(vu+q.y*w,.002),0.,1.):1.; vec3 fold=G1<1.?lin(textureLod(env,toUv(C.xy+(a*x1*s.x*.75-b*(s.y*w+.034))*S),2.).rgb):tone, real=mix(fold,tone*1.02,patch0*smoothstep(.12,.95,fr)*.85*smoothstep(.1,.8,w)); // the closed real lid: from the colour above it to its own
      c=mix(c,mix(real,tone,G1),patch0>.5?mix(.88*smoothstep(.05,.45,lid.x)*smoothstep(.0,.45,w),.70,G1):max(.62*G1*exp(-out0/.036),.80*(1.-G1)*smoothstep(.3,1.,lid.x)*exp(-sq(out0/.016))*smoothstep(.0,.35,-dir.y))*mid); } if(patch0>.5) lit=mix(1.,pow(lit,1.35),mix(.6,1.,G1)); c*=mix(1.,clamp(lit,.36,1.40),.85*fade*max(G1,.55*patch0));
    c*=mix(vec3(1.),vec3(.66,.54,.52),G1*.50*exp(-sq((out0-.058)/.024))*(.25+.75*up)*(1.-patch0)*mid);                                  // the fold above the ball
    vec2 l2=l+ls.xy*vec2(.10,.13); float e2=(length(l2/(vec2(q.x,l2.y<0.?q.y:q.z)+.030))-1.)*Rt; c*=mix(vec3(1.),vec3(.60,.47,.44),G1*(1.-smoothstep(-.05,.075,e2))*smoothstep(.0,.05,out0)*.38*fade*(1.-patch0)*mid);   // shadow of the ball on the cheek
    if(G1>.01||lid.x>.01){ float hu=max(vu+q.y*w,0.), hl=max(q.z*w-vl,0.), dd=l.y<0.||eu<0.?(patch0>.5?max(l.y+q.y*w,0.):out0):(patch0>.5?max(q.z*w-l.y,0.):out0), hid=smoothstep(.015,.10,eu<0.?hu:hl);            // the fold where the lid goes under the skin
      c*=mix(vec3(1.),vec3(.34,.25,.24),max(G1,.10*lid.x)*hid*(eu<0.?1.:.45)*(.40*exp(-dd/.0085)+.26*exp(-dd/.036))*smoothstep(.0,.45,w));
#ifdef LIGHT
      c*=1.-.10*G1*patch0*exp(-dd/.035);
#else
      if(patch0>.5){ float po=textureLod(noiseT,l*17.,0.).r, wr=textureLod(noiseT,vec2(l.x*1.1,dd*9.+l.x*l.x*2.),1.).g; c*=mix(1.,(.95+.10*po)*(1.-.30*exp(-dd/.035)*smoothstep(.45,.75,wr)),G1); }
#endif
      c+=K*skin*.30*G1*patch0*pow(max(dot(nb,normalize(ls+vec3(0,0,1))),0.),12.); }

    // the edge of the lid: a thin wet band with its own thickness
    float eb=-e/T, gapv=smoothstep(.0,.05,kl-ku);
    if(eb<1.8 && lid.w>.5){ vec2 od=normalize(mix(l/vec2(q.x*q.x,qv*qv),vec2(l.x*2.,-.1),top*step(.3,lid.x))+1e-5); vec3 nr=normalize(vec3(od*(clamp(eb,0.,1.2)*1.6-1.05),.70)); float rl=max(dot(nr,ls)+.25,0.)/1.25, wet=textureLod(noiseT,vec2(l.x*2.6,l.y*2.6+eP[i].y),1.).b;
      vec3 rim=mix(loc,skin,.45); rim=mix(rim,vec3(lum(rim))*vec3(1.30,.90,.80),.35)*(.20+1.0*rl); rim+=K*.34*pow(max(dot(nr,normalize(ls+vec3(0,0,1.))),0.),30.)*smoothstep(.35,.8,wet)*(1.-.7*top); rim*=mix(vec3(1.),vec3(.80,.74,.73),top); rim=mix(rim,rim*vec3(1.22,.86,.82),smoothstep(.55,.95,x*inner)*smoothstep(-.06,.0,l.y)*(1.-smoothstep(.02,.07,l.y)));
      c=mix(c,rim,(1.-smoothstep(.55,1.75,eb))*G1*mix(.35,1.,gapv)); }
    c*=1.-.72*(1.-gapv)*max(G1,.8*lid.x)*exp(-sq((l.y-.5*(vu+vl))/.0038))*smoothstep(.0,.2,w);                                                                  // the closed seam
    c*=1.-mix(.10,.55,top*smoothstep(.1,.6,w))*exp(-sq((eb-1.5)/.8))*smoothstep(-.2,.6,eb)*max(G1,lid.x);                                                        // roots of the lashes
    // the ball
    float A=lid.w*smoothstep(-px,px,e*S)*smoothstep(.0,.02*q.x+1e-4,(vl-vu));
    if(A>.002){ float Rb=q.x*1.055; vec2 p=l/Rb; float pr=dot(p,p); p*=min(1.,.985/sqrt(max(pr,1e-4))); vec3 n=vec3(p,sqrt(max(1.-dot(p,p),.02))); n=vec3(a*n.x+b*n.y,n.z);
      n=normalize(n+vec3(eM[i].zw*(textureLod(noiseT,l*2.2+eP[i].y,2.).rg-.5),0.));                                                               // the film trembles
      float vis=(1.-.70*exp(-max(eu,0.)/.020)-.26*exp(-max(eu,0.)/.075))*(1.-.45*exp(-max(el,0.)/.012))*(1.-.30*exp(-max(ee,0.)/.020)); float dr=smoothstep(.0,.028,eu)*smoothstep(-.002,.010,el)*.85;
      vec3 bc=ball(i,n,max(vis,.03),dr)*mix(.62,1.,smoothstep(.10,.72,n.z)); bc*=mix(.55,1.,smoothstep(.0,.010,e));
      float men=exp(-sq((el-.0035)/.0024))*smoothstep(.95,.55,abs(x1)); bc+=(mirror(normalize(vec3(-.2*x1,.35,.9)),1.5)*.20+K*.30*smoothstep(.35,.75,textureLod(noiseT,vec2(l.x*3.+eM[i].z*.4,eP[i].y),1.).b))*men;    // the tear line
      c=mix(c,shoulder(max(bc,0.)),A); }
#ifndef LIGHT
    // lashes of the upper lid: open they stand over the skin, closed they hang down
    float kd=1.-2.1*lid.x, hh=-(eu+T*.9*step(0.,kd))/(sign(kd)*max(abs(kd),.12)), LL=.047*G1*(.12+.88*w);
    if(G1>.05 && hh>0. && hh<LL && abs(x)<1.){ float sa=asin(x1), n0=floor(sa*13.+.5), al=0., h=hh/LL;
      for(int j=-1;j<=1;j++){ float id=n0+float(j), rn=h1(id+eP[i].y*31.), th=h/(.45+.55*h1(id*1.7+3.)); if(th<1.){ float cx=(id+(rn-.5)*.9)/13.+(sa*.10+(rn-.5)*.12)*th*th; float dx=abs(sa-cx)*q.x*max(w,.35), hw=.0021*(1.-th*.9), aa=.0008+px*.7/S; al=max(al,(1.-smoothstep(hw-aa,hw+aa,dx))*(1.-smoothstep(.75,1.,th))); } }
      c=mix(c,loc*vec3(.10,.075,.07)+vec3(.002),al*.85*smoothstep(.1,.5,w)); }
#endif
  }
  vec3 plain=show<1.||!drawn?texture(cam,toUv(P)).rgb:vec3(0); float moved=length(Q-P);
  float own=length(P-head.xy)/S, a1=1.; for(int j=0;j<3;j++) if(other[j].w>0.) a1*=mix(1.,smoothstep(.0,.10,length(P-other[j].xy)/max(other[j].z,1.)-own),other[j].w); // every face keeps to its own surroundings
  o=vec4(mix(plain,sqrt(max(c,0.)),show),a1);
  if(g<=.001 && lid.x<=.001 && moved<.02 && m.x<=0.) o.rgb=plain;
  if(show<=0. || a1<=0. || (hr>1.05 && r>=Bd && moved<.02)) discard; } `

// ---------------------------------------------------------------- GL helpers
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
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p))
  const u = {}
  for (let i = 0, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i < n; i++) { const name = gl.getActiveUniform(p, i).name; u[name.replace('[0]', '')] = gl.getUniformLocation(p, name) }
  return {p, u}
}

function target(gl, w, h, format, mip) {
  const fb = gl.createFramebuffer(), t = gl.createTexture()
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb); gl.bindTexture(gl.TEXTURE_2D, t)
  gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, format, w, h)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('crazy eyes effect: framebuffer')
  return {fb, tex: t, w, h}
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

// ---------------------------------------------------------------- one head
const SIDE = new Uint8Array(POINTS)
for (const i of UPPER) SIDE[i] = 1
for (const i of LOWER) SIDE[i] = 2
function lipShift(x, y, w, k, a, b) { const g = x / (w + y * k), e = Math.max(0, 1 - g * g); return e * e * (3 - 2 * e) * (1 - smooth(a, b, y)) }

class Face {
  constructor(slot) {
    this.slot = slot; this.raw = new Float32Array(478 * 3); this.pts = new Float32Array(478 * 2)
    this.eyes = [0, 1].map(i => ({i, side: i ? 1 : -1, c: [0, 0], ax: [1, 0], w: .1, U: .04, L: .03, iris: .045, isx: 0, isy: 0, R: .15, g: 0, cu: 0, cl: 0, brow: 0}))
    this.reset(1)
  }
  reset(seed) {
    this.seed = seed | 0; this.has = false; this.lost = 0; this.started = false; this.lightOn = false; this.irisOn = 0; this.time = 0
    const random = () => hash(this.seed++, 31)
    this.rnd = Array.from({length: 16}, random)
    this.lead = this.rnd[0] < .5 ? 0 : 1; this.flip = this.rnd[1] < .5 ? -1 : 1
    const order = [[0, 1, 2], [0, 2, 1], [2, 0, 1], [2, 1, 0], [0, 1, 2], [1, 0, 2]][Math.floor(this.rnd[2] * 6) % 6] // 0 different ways, 1 roll, 2 the fly
    this.beats = []; let t = T_ACT; for (const k of order) { const d = [D_LOOK, D_ROLL, D_FLY][k]; this.beats.push([k, t, t + d]); t += d }
    for (const e of this.eyes) Object.assign(e, {gx: 0, gy: 0, vx: 0, vy: 0, pu: .3, pv: 0, jx: 0, jy: 0, jvx: 0, jvy: 0, wob: 0, wv: 0, bx: 0, by: 0, hx: 0, hy: 0, seed: this.rnd[8 + e.i]})
  }

  update(p) {
    const r = this.raw
    r.set(p)
    const xx = r[454 * 3] - r[234 * 3], xy = r[454 * 3 + 1] - r[234 * 3 + 1]
    const yx = r[152 * 3] - r[10 * 3], yy = r[152 * 3 + 1] - r[10 * 3 + 1], yz = r[152 * 3 + 2] - r[10 * 3 + 2], e = Math.sqrt(xx * xx + xy * xy) || 1
    this.S = Math.sqrt(yx * yx + yy * yy + yz * yz) || 1
    this.ex = xx / e; this.ey = xy / e
    this.ox = (r[78 * 3] + r[308 * 3] + r[13 * 3] + r[14 * 3]) / 4
    this.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[13 * 3 + 1] + r[14 * 3 + 1]) / 4
    this.has = true; this.lost = 0
  }
  across(i) { return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S }
  down(i) { return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S }

  // mouth corners and how fast the moving zone may widen below them without touching the outline of the face
  measureMouth() {
    this.wl = Math.max(-this.across(78), .02) * 1.03; this.wr = Math.max(this.across(308), .02) * 1.03
    this.yl = this.down(78); this.yr = this.down(308); this.seam = (this.down(13) + this.down(14)) / 2
    let left = .3, right = .3
    for (let i = 0; i < OVAL.length; i++) {
      const a = OVAL[i], b = OVAL[(i + 1) % OVAL.length], ya = this.down(a) - EDGE_Y, yb = this.down(b) - EDGE_Y
      if (ya * yb > 0 || ya === yb) continue
      const x = mix(this.across(a), this.across(b), ya / (ya - yb))
      if (x < 0) left = -x; else right = x
    }
    this.kl = clamp((left * .82 - this.wl) / EDGE_Y, .05, 1.15); this.kr = clamp((right * .82 - this.wr) / EDGE_Y, .05, 1.15)
  }
  place(J, U) { // the inner contour of the lips after the warp; lower lip down, upper lip up
    for (const i of INNER) {
      const qx = this.across(i), x = Math.abs(qx), right = qx >= 0, w = right ? this.wr : this.wl, t = Math.min(x / w, 1), seam = mix(this.seam, right ? this.yr : this.yl, t * t)
      let y = this.down(i) - seam
      if (SIDE[i] === 1) y = Math.min(y, -.0005)
      if (SIDE[i] === 2) y = Math.max(y, .0005)
      if (y > 0) y += J * lipShift(x, y, w, right ? this.kr : this.kl, .04, .42); else y -= U * lipShift(x, -y, w, 1, .02, .15)
      const qy = seam + y
      this.pts[i * 2] = this.ox + (qx * this.ex - qy * this.ey) * this.S; this.pts[i * 2 + 1] = this.oy + (qx * this.ey + qy * this.ex) * this.S
    }
  }

  measureEyes(W, H) {
    const r = this.raw, S = this.S
    for (const e of this.eyes) {
      const m = EYE[e.i], p = m[0] * 3, q = m[1] * 3, dx = r[q] - r[p], dy = r[q + 1] - r[p + 1], len = Math.sqrt(dx * dx + dy * dy) || 1
      e.ax = [dx / len, dy / len]; e.c = [(r[p] + r[q]) / 2, (r[p + 1] + r[q + 1]) / 2]; e.w = Math.max(len / 2 / S * 1.13, .035)
      const down = i => ((r[i * 3 + 1] - e.c[1]) * e.ax[0] - (r[i * 3] - e.c[0]) * e.ax[1]) / S
      e.U = Math.max(-(down(m[2][0]) + down(m[2][1]) + down(m[2][2])) / 3 * 1.18 + .002, .012); e.L = Math.max((down(m[3][0]) + down(m[3][1]) + down(m[3][2])) / 3 * 1.18 + .003, .010)
      e.iris = clamp(Math.hypot(r[m[5] * 3] - r[m[6] * 3], r[m[5] * 3 + 1] - r[m[6] * 3 + 1]) / 2 / S, .028, .058)
      const ix = r[m[4] * 3] - e.c[0], iy = r[m[4] * 3 + 1] - e.c[1]; e.isx = (ix * e.ax[0] + iy * e.ax[1]) / S; e.isy = (-ix * e.ax[1] + iy * e.ax[0]) / S
    }
    const [a, b] = this.eyes, gap = Math.hypot(a.c[0] - b.c[0], a.c[1] - b.c[1]) / S
    for (const e of this.eyes) e.R = clamp(gap * .415, .080, .19) * (e.i === this.lead ? 1.035 : .945)
    this.half = gap / 2
  }

  // ---------------------------------------------------------------- acting: where the eye wants to look, in sines along u and v; and how fast
  intent(e, t0) {
    const s = e.side, L = e.i === this.lead, v = this.flip, t = L ? t0 : t0 - .06, r = this.rnd
    if (t < T_ACT) return [0, 0, 62]
    for (const [k, from, to] of this.beats) {
      if (t >= to || t < from) continue
      const a = t - from
      if (k === 0) { const up = (L ? -v : v) * (a < .36 ? 1 : -1); return [s * (a < .36 ? .46 : -.30), up * .52, 62] } // one up, the other down; then the other way round
      if (k === 1) { const an = a / D_ROLL * 6.2832 * (L ? 1 : -1) * v + (L ? 0 : 1.2); return [Math.sin(an) * .54, -Math.cos(an) * .52, 70] }
      if (!L) return [0, 0, 62]                                                                                    // stares at the viewer while the other one hunts the fly
      const w = r[5] < .5 ? -1 : 1, buzz = Math.sin(a * 55) * .025                                                  // it flies over, sits down, makes a loop and sits down again
      if (a < .20) { const h = smooth(0, .18, a); return [mix(-.50, .50, h) * w, -.46 * Math.sin(h * 2.6) + buzz, 62] }
      if (a < .36) return [.50 * w, -.26 + buzz, 62]
      const h = smooth(.36, .58, a), an = h * 7.4; return [w * (.50 * Math.cos(an) - .1 * h), -.26 + .46 * Math.sin(an) + .28 * h, 70]
    }
    if (t < T_SHOCK) { const a = t - T_CROSS; return [-s * (.62 * smooth(0, .30, a) + .02 * Math.sin(t * 60) * smooth(.25, .3, a)), .16 * smooth(0, .3, a), 50] }
    if (t < T_PEEK) return [s * .60, L ? -.34 : -.10, 80]
    if (t < T_FOCUS) return [-s * .56, L ? .02 : .10, 70]                                                            // a wary look back at each other
    if (t0 < T_SLAP + .10) {
      const a = t0 - T_FOCUS
      if (L) return a > .42 && a < .64 ? [-s * .58, .06, 66] : [0, 0, 66]                                             // got there; looks at the lazy one with reproach
      if (a < .10) return [s * .42, -v * .50, 62]
      if (a < .30) { const k = smooth(.10, .26, a); return [s * .42 * (1 - k) + .03 * Math.sin(a * 90), -v * .50 * (1 - k), 60] }
      if (a < .55) { const k = smooth(.32, .42, a); return [s * .58 * k, .36 * k, 62] }                             // drifts away
      if (a < .63) return [s * .02, .02, 85]                                                                       // is pulled back
      const k = smooth(.63, .74, a); return [s * .56 * k, -.40 * k, 55]
    }
    if (t0 < T_SHRINK + .02) return [0, 0, 70]
    return [clamp(e.isx / .088, -.5, .5), clamp(e.isy / .088, -.5, .5), 60]
  }
  pupil(e, t) {
    const L = e.i === this.lead, fly = this.beats.find(b => b[0] === 2)
    if (t < .5) return .17
    let p = mix(.17, .36, smooth(.52, .76, t)) + .03 * Math.sin(t * 7 + e.i * 2)
    const f = bump(t, fly[1], fly[1] + .25, fly[2] - .05, fly[2] + .1); p = mix(p, L ? .20 : .66, f)
    p = mix(p, .62, bump(t, T_CROSS + .22, T_CROSS + .40, T_SHOCK - .01, T_SHOCK + .01)); p = mix(p, .13, bump(t, T_SHOCK, T_SHOCK + .02, T_SHOCK + .30, T_SHOCK + .6))
    p += .13 * Math.sin((t - T_FOCUS) * 21 + e.i * 2.5) * bump(t, T_FOCUS, T_FOCUS + .1, T_SLAP - .05, T_SLAP)     // hunting for the focus
    return mix(p, .56, bump(t, T_SLAP + .1, T_SLAP + .24, T_SHRINK, T_SHRINK + .12))
  }
  simulate(t, dt, W, H) {
    const S = this.S
    if (!this.started) { this.started = true; this.time = Math.max(0, t - dt); for (const e of this.eyes) { e.bx = e.c[0]; e.by = e.c[1]; e.hx = e.hy = 0 } }
    for (const e of this.eyes) { // the jerk of the head pushes the wet content
      const hx = (e.c[0] - e.bx) / dt / S, hy = (e.c[1] - e.by) / dt / S, soft = x => Math.abs(x) < .25 ? 0 : clamp(x - Math.sign(x) * .25, -4, 4), ax = soft(hx - e.hx), ay = soft(hy - e.hy)
      e.bx = e.c[0]; e.by = e.c[1]; e.hx = hx; e.hy = hy; e.jvx -= ax * .9; e.jvy -= ay * .9; e.wv += (Math.abs(ax) + Math.abs(ay)) * .35
    }
    const span = Math.min(t - this.time, .12), n = Math.max(1, Math.ceil(span / STEP - .01)), h = span / n, t0 = t - span
    for (let i = 0; i < n; i++) {
      const now = t0 + h * (i + 1), old = now - h, hit = x => old < x && now >= x
      for (const e of this.eyes) {
        const go = this.intent(e, now), w = go[2]
        // the look stays inside of the frame when the eye is close to its border
        const room = (this.R1 ?? 0), px = e.R * S * 1.05, lo = clamp((S * .055 - e.c[0]) / px, -.62, .2), hi = clamp((W - S * .055 - e.c[0]) / px, -.2, .62), gx = clamp(go[0], lo, hi)
        e.vx += ((gx - e.gx) * w * w - 1.05 * w * e.vx) * h; e.vy += ((go[1] - e.gy) * w * w - 1.05 * w * e.vy) * h; e.gx += e.vx * h; e.gy += e.vy * h
        e.pv += ((this.pupil(e, now) - e.pu) * 1500 - 34 * e.pv) * h; e.pu = clamp(e.pu + e.pv * h, .10, .74)
        for (const k of T_STEPS) if (hit(k + .028)) e.wv += 2.2
        if (hit(T_SHOCK)) { e.wv += 5 } if (hit(T_SLAP + .16)) e.wv -= 4
        e.wv += (-e.wob * 1500 - e.wv * 13) * h; e.wob = clamp(e.wob + e.wv * h, -.10, .10)
        e.jvx += (-e.jx * 1300 - e.jvx * 11) * h; e.jvy += (-e.jy * 1300 - e.jvy * 11) * h; e.jx = clamp(e.jx + e.jvx * h, -.09, .09); e.jy = clamp(e.jy + e.jvy * h, -.09, .09)
      }
    }
    this.time = t
  }
  lids(t) {
    const L0 = this.lead
    for (const e of this.eyes) {
      const L = e.i === L0, late = L ? 0 : .025, r = this.rnd
      e.g = grow(t, late); e.on = t >= T_IN && t < T_OUT ? 1 : 0
      const live = smooth(.5, .75, t) * (1 - smooth(T_SLAP - .05, T_SLAP, t)), shock = bump(t, T_SHOCK - .02, T_SHOCK + .03, T_SHOCK + .30, T_SHOCK + .5)
      let u = ((L ? .03 : .15) + .26 * Math.max(e.gy, 0) - .10 * Math.max(-e.gy, 0)) * live * (1 - shock) + .06 * (1 - live) * smooth(.5, .7, t), l = (.04 + .16 * Math.max(-e.gy, 0) * live) * (1 - shock)
      const one = (at, k = 1) => { const b = k * blink(t, at, .065, .025, .10); u = Math.max(u, b) }
      const roll = this.beats.find(b => b[0] === 1), fly = this.beats.find(b => b[0] === 2)
      if (L) { one(roll[2] - .05); one(T_FOCUS - .05) } else { one(fly[1] + .26); one(T_FOCUS + .04) }                 // one after another
      const wary = bump(t, T_PEEK + .04, T_PEEK + .12, T_FOCUS - .04, T_FOCUS + .04); u = Math.max(u, wary * (L ? .30 : .24)); l = Math.max(l, wary * .30)
      const strain = bump(t, T_FOCUS + .05, T_FOCUS + .2, T_SLAP - .08, T_SLAP); u = Math.max(u, strain * (L ? .16 : .27 + .05 * Math.sin(t * 50))); l = Math.max(l, strain * .26) // screwed up with effort
      const start = blink(t, 0, .085, .035, .10), slap = blink(t, T_SLAP + (L ? 0 : .012), .055, .065, .08), end = blink(t, T_SHRINK + .06, .09, .05, .12)
      const c = Math.max(start, slap, end); u = Math.max(u, c); l = Math.max(l, smooth(.55, 1, u)); e.cu = clamp(u, 0, 1); e.cl = clamp(l, 0, 1); e.slap = slap
      const quizzical = (L ? .55 : -.10) + .5 * Math.max(-e.gy, 0) - .5 * Math.max(e.gy, 0)
      e.brow = (quizzical * live + shock * .9 - wary * .7 - strain * (L ? .5 : .9) - slap * 1.1) * Math.min(e.g, 1)
    }
  }
}

// ---------------------------------------------------------------- effect
/** quality 0 - for weak phones, see LIGHT in the shaders. */
export async function create(gl, W, H, quality = 1) {
  const light = quality < 1, make = (vertex, fragment) => program(gl, vertex, fragment, light)
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('crazy eyes effect: no renderable half-float textures')
  const pCopy = make(VS_FULL, FS_COPY), pMask = make(VS_MASK, FS_MASK), pEnv = make(VS_FULL, FS_ENV), pLight = make(VS_FULL, FS_LIGHT)
  const pRoom = make(VS_ROOM, FS_ROOM), pIris = make(VS_FULL, FS_IRIS), pFace = make(VS_FACE, FS_FACE)
  const f16 = gl.RGBA16F, long = Math.max(W, H)
  const mask = target(gl, Math.round(W / 2), Math.round(H / 2), gl.RGBA8), env = target(gl, Math.round(256 * W / long), Math.round(256 * H / long), gl.RGBA8, true)
  const lightT = target(gl, 4, FACES, f16), room = target(gl, light ? 64 : 128, light ? 64 : 128, f16, true), irisT = target(gl, FACES * 2, 1, f16), noiseT = noiseTexture(gl), empty = gl.createVertexArray()
  const maskMax = FACES * INNER.length * 3 * 9, maskData = new Float32Array(maskMax * 4), maskVa = gl.createVertexArray(), maskBo = gl.createBuffer(); let maskN = 0
  gl.bindVertexArray(maskVa); gl.bindBuffer(gl.ARRAY_BUFFER, maskBo); gl.bufferData(gl.ARRAY_BUFFER, maskData.byteLength, gl.DYNAMIC_DRAW)
  for (let i = 0; i < 2; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, 2, gl.FLOAT, false, 16, i * 8) }
  gl.bindVertexArray(null)
  const smp = gl.createSampler()
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)
  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }
  const tri = () => gl.drawArrays(gl.TRIANGLES, 0, 3)

  const slots = Array.from({length: FACES}, (_, i) => new Face(i))
  // seed picks how the eyes play; without it every show takes its own from where the first face stands
  let fixed, started = false
  const reset = s => { for (const f of slots) f.reset(s * 97 + f.slot * 7919) }, grain = x => Math.floor(x * 64 + .5)
  function restart(seed) { fixed = seed; started = false; reset(0) }
  restart()

  // every face goes to its nearest slot
  function track(list, dt) {
    const used = [false, false, false, false]
    if (!started && list.length) { started = true; reset(fixed ?? Math.floor(hash(grain(list[0][13 * 3]), grain(list[0][13 * 3 + 1])) * 65536)) }
    for (const f of slots) f.lost += dt
    const all = list.map(p => ({p, x: p[4 * 3], y: p[4 * 3 + 1], s: Math.hypot(p[152 * 3] - p[10 * 3], p[152 * 3 + 1] - p[10 * 3 + 1])}))
    for (const o of all) {
      let best = -1, score = 1.2 * o.s
      for (const f of slots) if (f.has && !used[f.slot]) { const d = Math.hypot(o.x - f.raw[4 * 3], o.y - f.raw[4 * 3 + 1]); if (d < score) { score = d; best = f.slot } }
      if (best < 0) for (const f of slots) if (!f.has && !used[f.slot]) { best = f.slot; break }
      if (best < 0) continue
      used[best] = true; slots[best].update(o.p)
    }
    for (const f of slots) if (f.has && f.lost > .45) { f.has = false; f.started = false; f.lightOn = false; f.irisOn = 0 }
  }

  // ---------------------------------------------------------------- mouth
  const RING = INNER.length * 3, ringP = new Float32Array(RING * 2), deep = new Float32Array(RING)
  const curve = (a, b, c, d, u) => .5 * (2 * b + (c - a) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (3 * b - a - 3 * c + d) * u * u * u)
  function vertex(x, y, a, b) { if (maskN >= maskMax) return; const o = maskN++ * 4; maskData[o] = x; maskData[o + 1] = y; maskData[o + 2] = a; maskData[o + 3] = b }
  function mouth(f, open) {
    if (open < .02) return
    const n = INNER.length, p = f.pts, soft = 2.5
    for (let i = 0; i < n; i++) {
      const a = INNER[(i + n - 1) % n] * 2, b = INNER[i] * 2, c = INNER[(i + 1) % n] * 2, d = INNER[(i + 2) % n] * 2
      for (let k = 0; k < 3; k++) { const u = k / 3, o = i * 3 + k; ringP[o * 2] = curve(p[a], p[b], p[c], p[d], u); ringP[o * 2 + 1] = curve(p[a + 1], p[b + 1], p[c + 1], p[d + 1], u); deep[o] = i + u <= 10 ? open * Math.sin(Math.PI * (i + u) / 10) : 0 }
    }
    const cx = (p[13 * 2] + p[14 * 2]) / 2, cy = (p[13 * 2 + 1] + p[14 * 2 + 1]) / 2
    for (let i = 0; i < RING; i++) {
      const j = (i + 1) % RING, h = (i + RING - 1) % RING, l = (i + 2) % RING, ax = ringP[i * 2], ay = ringP[i * 2 + 1], bx = ringP[j * 2], by = ringP[j * 2 + 1]
      vertex(cx, cy, open, open * .5); vertex(ax, ay, open, deep[i]); vertex(bx, by, open, deep[j])
      let tx = bx - ringP[h * 2], ty = by - ringP[h * 2 + 1], tl = Math.sqrt(tx * tx + ty * ty) || 1
      const ux = ax + ty / tl * soft, uy = ay - tx / tl * soft
      tx = ringP[l * 2] - ax; ty = ringP[l * 2 + 1] - ay; tl = Math.sqrt(tx * tx + ty * ty) || 1
      const vx = bx + ty / tl * soft, vy = by - tx / tl * soft
      vertex(ax, ay, open, deep[i]); vertex(bx, by, open, deep[j]); vertex(ux, uy, 0, 0); vertex(ux, uy, 0, 0); vertex(bx, by, open, deep[j]); vertex(vx, vy, 0, 0)
    }
  }

  // ---------------------------------------------------------------- one frame
  const cheeksNow = new Float32Array(16), u4 = () => new Float32Array(8), eC = u4(), eS = u4(), eD = u4(), eL = u4(), eG = u4(), eP = u4(), eM = u4()
  function draw({camera, faces: list, time: t, dt, target: framebuffer = null}) {
    dt = clamp(dt, .001, .1)
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.disable(gl.SCISSOR_TEST); gl.disable(gl.CULL_FACE); gl.colorMask(true, true, true, true); gl.depthMask(true)
    for (let i = 0; i < 6; i++) gl.bindSampler(i, null)
    if (t >= 0 && t < LENGTH) track(list, dt)
    const live = t >= 0 && t < LENGTH ? slots.filter(f => f.has) : []
    if (live.length) {
      maskN = 0
      for (const f of live) {
        const S = f.S, gap = Math.hypot(f.raw[13 * 3] - f.raw[14 * 3], f.raw[13 * 3 + 1] - f.raw[14 * 3 + 1]) / S
        f.measureEyes(W, H); f.simulate(t, dt, W, H); f.lids(t); f.measureMouth()
        f.J = JAW * jaw(t) * mix(1, .55, smooth(.02, .10, gap)); f.U = f.J * .22; f.sy = stretch(t)
        f.place(f.J, f.U); mouth(f, clamp(jaw(t) * 2.2, 0, 1) * (1 - smooth(.030, .065, gap)))                      // a mouth that is already open keeps its own teeth and tongue
      }
      // small camera, light, colour of the eyes
      out(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); tri(); gl.bindSampler(0, null); bind(0, env.tex); gl.generateMipmap(gl.TEXTURE_2D)
      const cheeks = cheeksNow, k = new Float32Array(4), at = new Float32Array(32); let iris = false
      for (const f of live) {
        const r = f.raw, o = f.slot * 4; cheeks.set([r[205 * 3] / W, 1 - r[205 * 3 + 1] / H, r[425 * 3] / W, 1 - r[425 * 3 + 1] / H], o); k[f.slot] = f.lightOn ? 1 - Math.exp(-dt * 4) : 1; f.lightOn = true
        if (f.irisOn === 0 || t < .05) { iris = true; f.irisOn++; for (const e of f.eyes) { const m = EYE[e.i][4]; at.set([r[m * 3], r[m * 3 + 1], e.iris * f.S, f.irisOn === 1 ? 1 : smooth(.02, .05, e.U + e.L) / f.irisOn], (f.slot * 2 + e.i) * 4) } }
      }
      gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA)
      out(lightT); full(pLight); bind(0, env.tex, pLight.u.env); gl.uniform4fv(pLight.u.cheeks, cheeks); gl.uniform4fv(pLight.u.share, k); tri()
      if (iris) { out(irisT); full(pIris); bind(0, camera, pIris.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pIris.u.size, W, H); gl.uniform4fv(pIris.u.at, at); tri(); gl.bindSampler(0, null) }
      gl.disable(gl.BLEND)
      const m = live.reduce((a, b) => b.S > a.S ? b : a)
      out(room); full(pRoom); bind(0, env.tex, pRoom.u.env); bind(1, lightT.tex, pRoom.u.lightT); gl.uniform1i(pRoom.u.slot, m.slot); gl.uniform1f(pRoom.u.drift, .06 * Math.sin(t * 1.25 + .4)); gl.uniform2f(pRoom.u.at, (m.raw[234 * 3] + m.raw[454 * 3]) / 2 / W, 1 - (m.raw[10 * 3 + 1] + m.raw[152 * 3 + 1]) / 2 / H); tri()
      bind(0, room.tex); gl.generateMipmap(gl.TEXTURE_2D)
      out(mask); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT)
      if (maskN) {
        gl.enable(gl.BLEND); gl.blendEquation(gl.MAX); gl.blendFunc(gl.ONE, gl.ONE); gl.useProgram(pMask.p); gl.uniform2f(pMask.u.size, W, H); gl.bindVertexArray(maskVa); gl.bindBuffer(gl.ARRAY_BUFFER, maskBo)
        gl.bufferData(gl.ARRAY_BUFFER, maskData.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, maskData, 0, maskN * 4); gl.drawArrays(gl.TRIANGLES, 0, maskN); gl.blendEquation(gl.FUNC_ADD); gl.disable(gl.BLEND)
      }
    }
    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pCopy); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); tri()
    if (live.length) {
      full(pFace); const u = pFace.u, others = new Float32Array(12); gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); gl.colorMask(true, true, true, false)
      bind(0, camera, u.cam); bind(1, env.tex, u.env); bind(2, mask.tex, u.mask); bind(3, room.tex, u.room); bind(4, irisT.tex, u.irisT); bind(5, noiseT, u.noiseT); bind(6, lightT.tex, u.lightT); gl.uniform2f(u.size, W, H)
      for (const f of live.sort((a, b) => a.S - b.S)) { // near faces last
        const S = f.S, r = f.raw, show = (1 - smooth(LENGTH - .06, LENGTH - .005, t)) * (1 - smooth(.15, .42, f.lost))
        for (const e of f.eyes) {
          const o = e.i * 4, g = Math.max(e.g, 0), q = 1 + e.wob * .9, x = mix(e.w, e.R * (1 - e.wob * .5), g), up = mix(e.U, e.R * .93 * q, g), dn = mix(e.L, e.R * .87 * q, g)
          eC.set([e.c[0], e.c[1], e.ax[0], e.ax[1]], o); eS.set([e.w, e.U, e.L, f.half], o); eD.set([x, up, dn, g], o); eL.set([e.cu, e.cl, e.brow, e.on], o)
          const gx = clamp(e.gx + e.jx * 1.6, -.70, .70), gy = clamp(e.gy + e.jy * 1.6, -.66, .66), wx = gx * e.ax[0] - gy * e.ax[1], wy = gx * e.ax[1] + gy * e.ax[0], z = Math.sqrt(Math.max(1 - wx * wx - wy * wy, .05)), l = Math.sqrt(wx * wx + wy * wy + z * z)
          eG.set([wx / l, wy / l, z / l, mix(clamp(e.iris / e.w, .3, .6), .40, Math.min(g, 1))], o); eP.set([e.pu, e.seed, .24, clamp(Math.hypot(e.vx, e.vy) / 60 + Math.max(Math.hypot(e.hx, e.hy) - .4, 0) * .16, 0, 1)], o)
          eM.set([e.hx * S / 96, e.hy * S / 96, e.jx * 3 + e.wob * .8, e.jy * 3 + e.wob * .8], o)
        }
        const x0 = r[2 * 3], y0 = r[2 * 3 + 1], x = 1.2 * S, y = 1.35 * S
        others.fill(0); let n = 0; for (const b of live) if (b !== f) others.set([b.raw[2 * 3], b.raw[2 * 3 + 1], b.S, 1], n++ * 4); gl.uniform4fv(u.other, others)
        gl.uniform4f(u.quad, Math.max(x0 - x, 0), Math.max(y0 - y, 0), Math.min(x0 + x, W), Math.min(y0 + y, H)); gl.uniform1i(u.slot, f.slot); gl.uniform4fv(u.cheek, cheeksNow.subarray(f.slot * 4, f.slot * 4 + 4)); gl.uniform1f(u.show, show)
        gl.uniform4f(u.mO, f.ox, f.oy, S, f.seam); gl.uniform4f(u.mA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.mJ, f.J, f.U, f.yl, f.yr); gl.uniform4f(u.mK, f.kl, f.kr, 0, 0); gl.uniform4f(u.head, x0, y0, -f.sy * .55, f.sy)
        gl.uniform4fv(u.eC, eC); gl.uniform4fv(u.eS, eS); gl.uniform4fv(u.eD, eD); gl.uniform4fv(u.eL, eL); gl.uniform4fv(u.eG, eG); gl.uniform4fv(u.eP, eP); gl.uniform4fv(u.eM, eM)
        gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4)
      }
      gl.disable(gl.BLEND); gl.colorMask(true, true, true, true)
    }
    gl.bindSampler(0, null); gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart, length: LENGTH}
}
