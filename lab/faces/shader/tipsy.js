// "Tipsy" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// Everything happens on the living face: a gulp, a foam moustache, warm cheeks, sleepy wandering eyes, two hiccups, a try to look sober, a burp.
// Passes: small camera -> light -> colour of the iris -> room for reflections -> mouth mask -> copy of the camera -> one grid per face -> flying foam.
// The skin is moved by soft brushes computed at the vertices of the grid; eyes, lids, lips and foam are analytic in the pixel.
// Lengths of the face are in face heights S (landmarks 10-152), y down; time - seconds from the start.

// ---------------------------------------------------------------- constants
const POINTS = 468, FACES = 4
const LENGTH = 5.32                      // from here on the picture is the plain camera
const JAW = .052                         // how far the lower lip drops
const EDGE_Y = .05
const STEP = 1 / 240
const BRUSHES = 14, CURVE = 17, BITS = 82
const INNER = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const UPPER = [191, 80, 81, 82, 13, 312, 311, 310, 415, 185, 40, 39, 37, 0, 267, 269, 270, 409]
const LOWER = [95, 88, 178, 87, 14, 317, 402, 318, 324]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const EYES = [[7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163], [249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390]]
// left end, right end, upper lid, lower lid, iris centre, iris sides
const EYE = [[33, 133, [160, 159, 158], [144, 145, 153], 468, 469, 471], [362, 263, [385, 386, 387], [380, 374, 373], 473, 474, 476]]
const LIP_TOP = [61, 185, 40, 39, 37, 0, 267, 269, 270, 409, 291]
// real skin around each eye: cheek inner, cheek outer, side of the nose, temple, forehead over the brow
const SKIN = [100, 117, 122, 143, 104, 329, 346, 351, 372, 333]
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
const T_IN = .10, T_FOAM = .16, T_SOBER = 3.22, T_PUFF = 4.10, T_BLOW = 4.36, T_LAND = 4.64, T_POP = 4.97, T_SHRINK = 5.04, T_OUT = 5.17
const blink = (t, at, down, hold, up) => smooth(at, at + down, t) * (1 - smooth(at + down + hold, at + down + hold + up, t))
const burst = (a, up, d) => a <= 0 ? 0 : a < up ? smooth(0, up, a) : Math.exp(-(a - up) * d)  // a quick rise and a slow fall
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
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks[4]; uniform vec3 spots[40]; uniform vec4 share; out vec4 o; // texels: key, mean, side, skin, then five places of real skin around each eye: cheek inner, cheek outer, nose, temple, forehead
vec3 spot(int n){ vec3 c=textureLod(env,spots[n].xy,spots[n].z).rgb; return c*c; }
void main(){ int f=int(gl_FragCoord.y), n=int(gl_FragCoord.x)-4; float k=f==0?share.x:f==1?share.y:f==2?share.z:share.w;
  if(n>=0){ int j=n%5, e=f*10+n-j; vec3 c=spot(e+j); if(j>2){ vec3 w0=vec3(.3,.59,.11), near=j==3?spot(e+1):mix(spot(e+2),spot(e+1),.5); float la=dot(c,w0)+.002, lb=dot(near,w0)+.002; vec3 dc=c/la-near/lb; // hair over the temple is not skin
      c=mix(near,c,(1.-smoothstep(.25,.60,length(dc)))*(1.-smoothstep(.7,1.5,abs(log(la/lb))))); } o=vec4(c,k); return; }
  vec4 q=cheeks[f]; vec3 a=textureLod(env,q.xy,2.5).rgb, b=textureLod(env,q.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6); // the cheek without the colour of the skin
  int i=int(gl_FragCoord.x); vec3 r=i==0?c*clamp(m*m*1.35+dot(mean,w)*.35+.20,.27,.72):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):max(a*a,b*b); o=vec4(r,k); } `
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
  float low=box(vec2(az,el),vec2(kaz*.6,-.80),vec2(.55,.16),.20);
  c+=K*(low*vec3(1.,.8,.55)*1.25+lamp*4.4+big*.45+strip*1.3+rim*.5);
  o=vec4(min(c,vec3(8.)),1); } `

const AROUND = `// colour and light of the real skin next to this place: between the five spots around the eye
uniform vec2 eT[10]; // where it was measured, px
vec3 around(int i, vec2 p, float S){ vec4 s=vec4(0); for(int j=0;j<5;j++){ vec2 d=(p-eT[i*5+j])/S; float w=1./(dot(d,d)+.0030); w*=w; s+=vec4(texelFetch(lightT,ivec2(4+i*5+j,slot),0).rgb,1.)*w; } return s.rgb/s.a; }
`
// the grid of one face: undoes the motion of the head and the brushes at the vertices, so the pixel gets a ready place in the picture of the camera
const VS_FACE = `uniform sampler2D lightT, env; uniform float cells; uniform vec4 quad, cheek, head, sway, mA; uniform vec4 bA[14], bB[14]; uniform vec4 flap, mO; uniform vec2 size; uniform int slot;
out vec2 P, W, V; out vec3 swell; flat out vec4 key, sun; flat out vec3 amb, skin; flat out vec2 side; // quad: x0 y0 x1 y1 | head: middle, px; stretch across, down | sway: shift x y (S), roll, how far below the middle the neck is
#ifdef LIGHT
${AROUND}uniform vec4 eC[2], fN, fC[2]; out vec3 tone; out vec4 warm; // the skin next to the eye | flush: cheeks, bridge of the nose, its tip, a wider spot there
#endif
void main(){ vec2 c=vec2(gl_VertexID&1,0)+vec2(gl_InstanceID,gl_VertexID>>1); c=vec2(c.y,c.x)/cells; P=mix(quad.xy,quad.zw,c); gl_Position=vec4(P.x/size.x*2.-1.,1.-P.y/size.y*2.,0,1);
  float mn=min(size.x,size.y), S=mO.z; vec2 bd=max(min(P,size-P),0.)/mn, be=1.-exp(-bd/.085); // nothing moves across the border of the frame, along it - freely
  vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), hd=(P-head.xy)/S; hd=vec2(dot(hd,ex),dot(hd,ey)); float hr=length(hd*vec2(.92,.80)), hg=1.-smoothstep(.30,1.05,hr);
  vec2 q=hd-sway.xy-vec2(0.,sway.w); float cs=cos(sway.z), sn=sin(sway.z); q=vec2(cs*q.x+sn*q.y,cs*q.y-sn*q.x)/(1.+head.zw)+vec2(0.,sway.w); q=(q-hd)*hg*S;
  vec2 P1=P+(ex*q.x+ey*q.y)*be, m=vec2(0), g=vec2(0);
  for(int i=0;i<14;i++){ vec4 a=bA[i], b=bB[i]; vec2 d=P1-a.xy-a.zw; d=vec2(dot(d,ex),dot(d,ey)); vec2 n=d*b.xy; float w=exp(-dot(n,n)); // a brush: middle and push, px | 1/radius, swelling across and down
    vec2 k=d*b.zw; m-=ex*(k.x*w)+ey*(k.y*w); m-=a.zw*w; g+=n*w*max(b.z+b.w,0.); }
  vec2 f=(P1-mO.xy)/S; f=vec2(dot(f,ex),dot(f,ey)); float y=f.y-mO.w, lip=exp(-f.x*f.x/.018-y*y/.0042);                      // lips that flap in the wind
  m-=ey*(S*flap.x*lip*(sin(f.x*flap.y-flap.z)*sign(y)*smoothstep(0.,.02,abs(y))+.5*sin(f.x*flap.y*.5+flap.z)))+ex*(S*flap.w*lip);
  V=P1; W=P1+m*be; swell=vec3(g,hr);
#ifdef LIGHT
  tone=around(dot(W-.5*(eC[0].xy+eC[1].xy),eC[1].xy-eC[0].xy)<0.?0:1,W,S);
  f=(W-mO.xy)/S; f=vec2(dot(f,ex),dot(f,ey)); vec2 dn=(f-fN.xy)/vec2(.058,.060), db=(f-fN.xy+vec2(0.,.075))/vec2(.13,.050), d0=(f-fC[0].xy)/fC[0].zw, d1=(f-fC[1].xy)/fC[1].zw; float nn=dot(dn,dn);
  warm=vec4(exp(-dot(d0,d0))+exp(-dot(d1,d1)),exp(-dot(db,db)),exp(-nn*nn),exp(-nn*1.6));
#endif
  key=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb, texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); amb=texelFetch(lightT,ivec2(1,slot),0).rgb; skin=texelFetch(lightT,ivec2(3,slot),0).rgb;
  sun=vec4(normalize(vec3(key.w*.42,-.62,.78)),0.);                                                                          // towards the lamp, y down
  vec3 w=vec3(.3,.59,.11), a=textureLod(env,cheek.xy,3.).rgb, b=textureLod(env,cheek.zw,3.).rgb; side=clamp(pow(vec2(dot(a*a,w),dot(b*b,w))/max(dot(skin,w),.004),vec2(.55)),.40,1.); } ` // how much of the light reaches the left and the right half of the face
const FS_FACE = `in vec2 P, W, V; in vec3 swell; out vec4 o; flat in vec4 key, sun; flat in vec3 amb, skin; flat in vec2 side;
uniform sampler2D cam, env, mask, room, irisT, noiseT, bub, lightT; uniform vec2 size; uniform int slot; uniform float show; uniform vec4 other[3]; // other faces: x y S, 1 if there is one

uniform vec4 mO, mA, mJ, mK;     // mouth: O.xy S seam | ex.xy wLeft wRight | lower lip down, upper lip up, cornerLeft cornerRight | growthLeft growthRight | foam: how much it ignores the brushes, how far it went down with the lip
uniform vec4 head;               // middle of the head
uniform vec4 eC[2], eS[2], eD[2], eL[2]; // eyes: middle, axis | in the picture: half-width, up, down, distance to the middle of the nose | shown: the same, growth | upper lid, lower lid (0 open 1 closed), brow, the ball is there
uniform vec4 eG[2], eP[2], eM[2];        // direction of the look, sine of the iris | pupil, seed, vessels, blur of a fast look | speed of the head in half a shutter px, wobble of the wet film
const float BU=.36, BL=.29, BX=.25;      // how far the skin moves: up, down, to the temple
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
  bool t=dir.y<0.; s.yz=mix(s.yz,max(s.yz,vec2(.42,.72)*s.x),.85*min(q.w,1.)); float g=q.w, Rt=1./length(dir/vec2(q.x,t?q.y:q.z)), Rs=1./length(dir/vec2(s.x,t?s.y:s.z)), Bd=1./length(dir/vec2(dir.x*inner>0.?s.w:BX,t?BU:BL)), Ro=Rt+.0140*g+.0015, up=smoothstep(.20,.85,-dir.y), sh=smoothstep(.0,.2,cl);
  Bd=max(Bd,Ro*1.10); Rs+=(.032*sh+.020*cl)*mix(.30,1.,min(g,1.))*up+(.005+.013*dir.y*dir.y)*g;                     // the closing lid pulls the skin out of the fold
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

#ifdef LIGHT
in vec3 tone; in vec4 warm; // counted at the vertices
#else
${AROUND}#endif
// ---------------------------------------------------------------- foam and warm skin
uniform vec2 fm[17];             // the moustache: lower edge and thickness, S, from the left end to the right one
uniform vec4 fx; uniform vec3 fk; // left end, 1/width, how wet the lip is, extra blur | how much has come, how much has gone, seed
uniform vec4 fN, fC[2], fW[2]; uniform vec3 fS;      // the nose x y, flush of the nose, of the cheeks | cheeks: x y, radii | shine, lips
vec2 curve(float u){ float k=clamp(u,0.,.9999)*16.; int i=int(k); float t=k-float(i); vec2 a=fm[max(i-1,0)], b=fm[i], c=fm[i+1], d=fm[min(i+2,16)]; return .5*(2.*b+(c-a)*t+(2.*a-5.*b+4.*c-d)*t*t+(3.*b-a-3.*c+d)*t*t*t); }
float foamBody(vec2 f, float fine){ // > 0 inside; grows to about 1 in the middle
  float u=(f.x-fx.x)*fx.y, s=u*2.-1.; vec2 k=curve(u); float v=(k.x-f.y)/max(k.y,.004)*2.-1., big=textureLod(noiseT,f*3.1+fk.z,0.).r, mid=.5;
#ifndef LIGHT
  mid=textureLod(noiseT,f*7.3+fk.z*3.,.5).g;
#endif
  float gone=fk.y*(.55+1.5*textureLod(noiseT,f*2.2+fk.z*7.,0.).b);
  return 1.-v*v-pow(abs(s),7.)*1.2+(big-.5)*.40+(mid-.5)*.13+fine-(1.-fk.x)*(1.3+1.6*abs(s))-gone; }
vec3 foam(vec3 c, vec2 f, vec2 lf){
  float u=(f.x-fx.x)*fx.y; if(fk.x<=.001||fk.y>=1.9||u<-.08||u>1.08) return c;
  vec2 k=curve(u); if(abs(f.y-k.x+k.y*.5)>k.y*.5+.045) return c;
  float lod=log2(max(512./(.15*mO.z),1.))+fx.w-.4; vec2 q1=f/.15+vec2(fk.z,0.), q2=f.yx/.105+vec2(.3,fk.z); vec4 b1=textureLod(bub,q1,lod), b2=vec4(.5,.5,.42,1.); // two layers of bubbles
#ifndef LIGHT
  b2=textureLod(bub,q2,lod+.5);
#endif
  float E0=foamBody(f,0.), fine=((b1.b-.42)*.13+(b2.b-.42)*.07)*(1.+1.2*exp(-E0*E0*9.)), E=E0+fine, e=.006, H=k.y*.62, A=smoothstep(-.02,.09,E);
  vec3 lit=skin/vec3(.50,.335,.26)*mix(side.x,side.y,smoothstep(-.12,.12,f.x)); float unit=lum(lit); lit=mix(vec3(unit)*vec3(1.04,1.,.92),lit,.16)*2.08; vec3 L=normalize(vec3(lf,.78)), hv=normalize(L+vec3(0,0,1));
  float sh=foamBody(f+lf*.016,0.); c*=mix(vec3(1.),vec3(.52,.36,.30),smoothstep(-.60,.30,sh)*(1.-A)*.75);                                      // shadow under the thick edge
  float film=smoothstep(-.55,-.02,E0)*(1.-A)*fx.z; c=mix(c,c*vec3(1.06,.94,.74),film*.7); float one=smoothstep(.62,.72,b1.b)*film;               // the skin next to it is wet, single bubbles stay on it
  c=mix(c,c*1.12+lit*(.05+.16*(1.-b1.a)),one); c+=lit*one*1.1*pow(max(dot(normalize(vec3((b1.rg*2.-1.)*.95,.6)),hv),0.),26.);
  if(A>.002){
    vec2 g=vec2(sqrt(max(foamBody(f+vec2(e,0.),0.),0.)+.10)-sqrt(max(E0,0.)+.10), sqrt(max(foamBody(f+vec2(0.,e),0.),0.)+.10)-sqrt(max(E0,0.)+.10))*H/e;
    vec2 mic=(b1.rg*2.-1.)*.26+(b2.rg*2.-1.)*.15; vec3 n0=normalize(vec3(-g*.95,1.)), n1=normalize(vec3(-g*.95+mic,1.)); float body=smoothstep(.0,.8,E);
    float d0=clamp((dot(n0,L)+.75)/1.75,0.,1.), d1=clamp((dot(n1,L)+.55)/1.55,0.,1.), d=mix(d0,d1,.50); d=mix(.30,1.,d*mix(1.,d,.45));                     // soft: the light goes deep into the foam
    float hole=(1.-b1.a)*.42+(1.-b2.a)*.16; vec3 col=mix(vec3(.96,.84,.64),vec3(1.,.985,.94),body)*lit*(d*.98+.12);
    col*=mix(vec3(1.),vec3(.82,.68,.48),hole);                                                                                                // through the big bubbles the beer is seen
    col+=lit*(.95*pow(max(dot(normalize(vec3((b1.rg*2.-1.)*.95-g*.3,.62)),hv),0.),30.)*smoothstep(.30,.60,b1.b)+.35*pow(max(dot(normalize(vec3((b2.rg*2.-1.)*.95-g*.3,.62)),hv),0.),30.)*b2.b);  // a glint in every bubble
    c=mix(c,shoulder(col),A*mix(.62,1.,smoothstep(.0,.40,E))); }
  return c; }
vec3 blush(vec3 c, vec2 f, vec2 lf){ // blood under the skin: takes green and blue away, keeps the light and the pores
  if(fN.w+fN.z<=.001 || dot(f,f)>.6) return c;
#ifdef LIGHT
  { int j=f.x<fN.x?0:1; float k=j==0?fS.y:fS.z, sd=j==0?-1.:1.; vec4 w=fW[j]; // each half of the face has its own
#else
  for(int j=0;j<2;j++){ float k=j==0?fS.y:fS.z, sd=j==0?-1.:1.; vec4 w=fW[j];
#endif
    float h=(f.y-w.y)/max(w.w-w.y,.02), x=(f.x-mix(w.x,w.z,h)-sd*.020*sin(clamp(h,0.,1.)*3.1416))*sd, in1=smoothstep(-.05,.30,h)*(1.-smoothstep(.75,1.25,h)); // the smile folds
    c*=mix(vec3(1.),vec3(.52,.36,.31),k*in1*.62*exp(-x*x/(x<0.?.00004:.00016))); c*=1.+k*in1*.20*exp(-sq((x-.030)/.020)); }
#ifdef LIGHT
  float a=warm.x, bridge=warm.y, no=warm.z, tip=warm.w;
#else
  float a=0.; for(int j=0;j<2;j++){ vec2 d=(f-fC[j].xy)/fC[j].zw; a+=exp(-dot(d,d)); } vec2 dn=(f-fN.xy)/vec2(.058,.060), db=(f-fN.xy+vec2(0.,.075))/vec2(.13,.050); float no=exp(-dot(dn,dn)*dot(dn,dn)), bridge=exp(-dot(db,db)), tip=exp(-dot(dn,dn)*1.6);
#endif
  float blot=.72+.56*textureLod(noiseT,f*2.6+fk.z,0.).r, v=clamp(max(a,.55*bridge)*fN.w*blot+no*fN.z*(1.-.5*a),0.,1.), l=lum(c)/max(lum(skin),.004);
  c*=mix(vec3(1.),vec3(1.10,.50,.44),v); c+=skin*vec3(.12,.010,.008)*v*min(l,.8);
  vec2 dt=(f-fN.xy-lf*vec2(.030,.020)+vec2(0.,.004))/vec2(.017,.012); c+=key.rgb*fS.x*min(l,1.)*(.24*exp(-dot(dt,dt))+.045*tip+.030*a);                                 // the happy shine
  return c; }
void main(){
  float S=mO.z, hr=swell.z; vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), P1=W; // the vertices have already undone the head and the brushes
  // which eye: each one owns its half of the face
  vec2 c0=eC[0].xy, c1=eC[1].xy; int i=dot(P1-.5*(c0+c1),c1-c0)<0.?0:1; float inner=i==0?1.:-1.;
  vec4 C=eC[i], s=eS[i], q=eD[i], lid=eL[i]; vec2 a=C.zw, b=vec2(-a.y,a.x), d=(P1-C.xy)/S, l=vec2(dot(d,a),dot(d,b)); float r=max(length(l),1e-4), g=q.w; vec2 dir=l/r;
  bool close=r<.50; float T=.0015; vec4 rg=vec4(0); // most of the face is far from the eyes, nothing of them is counted there
  if(close){ T+=(.0095+.0085*mix(.5,textureLod(noiseT,dir*.23+eP[i].y,1.).r,smoothstep(.02,.07,r)))*g; rg=border(dir,q,s,lid.x,inner); }
  float mb=dot(abs(vec2(dot(eM[i].xy,a),dot(eM[i].xy,b))*dir),vec2(1.));  // thickness of the lid; blur of the edge in a jerk of the head, px
  float qv=l.y<0.?q.y:q.z, sv=l.y<0.?s.y:s.z;
  float Rt=rg.x, Rs=rg.y, Bd=rg.z, Ro=Rt+T, up=smoothstep(.0,.6,-dir.y);
  vec2 cc=c1-c0; float mid=smoothstep(.0,.045,abs(dot(P1-.5*(c0+c1),cc))/(length(cc)*S));   // the halves of the face meet without a seam
  // opening between the lids
  float x=0., x1=0., w=1., ku=0., kl=0., vu=0., vl=0., eu=0., el=0., ee=0.;
  if(close){ x=l.x/q.x; x1=clamp(x,-1.,1.); w=sqrt(max(1.-x1*x1,0.)); float meet=q.z*mix(.88,.62,min(g,1.)); ku=mix(-q.y,meet+.004,lid.x); kl=mix(q.z,meet-.004,lid.y); vu=ku*w; vl=kl*w; float wi=max(w,.10), sl=x1/(q.x*wi), su=l.y<vu?x1/(q.x*max(w,.60)):sl;
  eu=(l.y-vu)/sqrt(1.+ku*ku*su*su); el=(vl-l.y)/sqrt(1.+kl*kl*sl*sl); ee=(length(l/vec2(q.x,qv))-1.); ee=-ee*length(l/vec2(q.x,qv))/max(length(l/vec2(q.x*q.x,qv*qv)),1e-3); if(r<.3*Rt) ee=.7*Rt;
  if(ku>0.&&l.y<0.) eu=min(eu,-length(vec2(max(abs(l.x)-q.x,0.),l.y))); }
  float e=min(min(eu,el),ee), inside=step(r,Rt), px=.75+mb;
  float top=smoothstep(-.03,.03,el-eu);                                // the nearest lid: 1 upper, 0 lower
  // where the skin comes from
  vec2 src=l; float patch0=0., fr=1.;
  if(!close){}
  else if(r>Rt){ float t=clamp((r-Ro)/(Bd-Ro),0.,1.), H=Bd-Ro, m0=mix(1.,.62,min(g,1.)), t2=t*t, t3=t2*t;
    float f=r>=Bd?r:(2.*t3-3.*t2+1.)*Rs+(t3-2.*t2+t)*H*m0+(-2.*t3+3.*t2)*Bd+(t3-t2)*H; src=dir*f;
    src.y+=lid.z*.040*(lid.z<0.?1.25*smoothstep(-.13,.10,l.x*inner)-.30*smoothstep(.0,.14,-l.x*inner):1.)*exp(-sq((l.y+q.y+.105)/(lid.z<0.?.075:.055))-sq(l.x/.17))*step(l.y,0.)*smoothstep(.02,.09,r-Rt)*mid; } // the brow acts
  else if(e<0. || lid.w<.5){ // the lid itself comes out of its fold and lies on the ball
    if(eu<0.){ float z=clamp((vu-l.y)/max(vu+q.y*w,.002),0.,1.); vec2 dc=normalize(vec2(q.x*x1,-q.y*w)+1e-5); src=mix(vec2(x1*s.x*.94,-(s.y+.014)*w),dc*border(dc,q,s,lid.x,inner).y,z); fr=1.-z; patch0=1.; }
    else if(el<0.){ float z=clamp((l.y-vl)/max(q.z*w-vl,.002),0.,1.); vec2 dc=normalize(vec2(q.x*x1,q.z*w)+1e-5); src=mix(vec2(x1*s.x*.94,(s.z+.010)*w),dc*(border(dc,q,s,lid.x,inner).y),z); patch0=1.; } }
  vec2 Q1=C.xy+(a*src.x+b*src.y)*S, Q=jawWarp(Q1);
#ifdef LIGHT
  vec3 c=lin(texture(cam,toUv(Q)).rgb);
#else
  float grad=clamp(length(fwidth(Q)),0.,8.);
  vec3 c=grad>2.6 ? lin((texture(cam,toUv(Q)).rgb*2.+texture(cam,toUv(Q+dFdx(Q)*.33)).rgb+texture(cam,toUv(Q-dFdx(Q)*.33)).rgb+texture(cam,toUv(Q+dFdy(Q)*.33)).rgb+texture(cam,toUv(Q-dFdy(Q)*.33)).rgb)/6.) : lin(texture(cam,toUv(Q)).rgb);
#endif
  vec3 K=key.rgb, ls=vec3(dot(sun.xy,a),dot(sun.xy,b),sun.z); float G1=min(g,1.);
  // the skin around the big eye keeps the colour and the light of the real skin next to it; the pores stay
  float out0=max(r-Rt,0.); vec3 tn=skin;
  bool drawn=g>.001 || lid.x>.001; // far from the eye nothing of it is seen, and it is not counted there
  if(drawn && (patch0>.5 || out0<.045 || length(src)<.27)){
#ifdef LIGHT
    tn=tone; float pores=1.;
#else
    tn=around(i,P1,S); float po=textureLod(noiseT,l*9.,0.).r*.6+textureLod(noiseT,l*21.,0.).g*.4, pores=1.+(po-.5)*.16;
#endif
    if(patch0>.5){ vec3 fold=lin(textureLod(env,toUv(C.xy+(a*x1*s.x*.75-b*(s.y*w+.030))*S),2.).rgb); // the closed real lid goes on from the skin above it
      c=mix(c,fold*pores,.90*smoothstep(.05,.45,lid.x)*smoothstep(.0,.55,fr)); c=mix(c,tn*pores,G1); }
    else { float lod=log2(max(S/size.x*float(textureSize(env,0).x)*.030,1.)); vec3 far=lin(textureLod(env,toUv(Q),lod).rgb); float lf0=lum(far)+.002, nearEye=1.-smoothstep(.03,.12,length(src)-Rs), lm=mix(.28,.09,nearEye), dt=exp(lm*tanh(clamp(log((lum(c)+.002)/lf0)/lm,-8.,8.)))*mix(1.,pores,nearEye), /* a late tracker must not show the real eye */ edge=smoothstep(.0,.045,out0);
      float ls0=length(src), W=(1.-smoothstep(.14,.27,ls0))*mix(1.,1.-smoothstep(.008,.055,ls0-Rs),up)*mid*(1.-smoothstep(.030,.110,ls0-Rs)*smoothstep(.20,.45,lf0/lum(tn))*smoothstep(.45,1.25,length(far/lf0-tn/(lum(tn)+.002)))); /* hair stays hair */ c=min(c,mix(vec3(9.),tn*1.9+.008,G1*(1.-edge)*up)); // a glint of the real eye must not slip through
      c=mix(c,tn*mix(pores,dt,edge),G1*mix(1.,.85,edge)*W); } }
  vec2 fq=(Q-mO.xy)/S, lf=vec2(dot(sun.xy,ex),dot(sun.xy,ey)); fq=vec2(dot(fq,ex),dot(fq,ey));
  c*=clamp(1.+dot(swell.xy,lf)*1.25,.55,1.6);                                // light on the swollen places
  c=blush(c,fq,lf);
  // throat of the opened mouth
  vec2 m=texture(mask,toUv(Q1)).xy;
  if(m.x>0.){ float deep=m.y/max(m.x,.05); vec3 en=lin(textureLod(env,toUv(Q1),5.).rgb), t=mix(en*vec3(.16,.035,.03)+K*vec3(.05,.009,.008),vec3(.006,.002,.002),smoothstep(.0,.62,deep));
    c=mix(c,t*clamp(lum(lin(textureLod(env,toUv(mO.xy),3.).rgb))/max(lum(skin),.01)*1.5,.25,1.),m.x); }
  vec2 fv=(V-mO.xy)/S; fv=vec2(dot(fv,ex),dot(fv,ey)-mK.w); c=foam(c,mix(fq,fv,mK.z),lf);
#ifdef LIGHT
  float fade=1.-smoothstep(.06,.10,out0); // the shadows near the eye end sooner
  if(drawn && out0<.10){
#else
  const float fade=1.;
  if(drawn && r<max(Bd,Rt+.22)){
#endif
    // light on the lids: they are drawn over a ball
    vec3 nb, loc=tn;
    if(patch0>.5) nb=normalize(vec3(l/(vec2(q.x,qv)*1.10),.55)); else nb=normalize(vec3(dir*1.5*exp(-pow(out0/.050,1.6))*(1.-smoothstep(.45,1.,(r-Ro)/(Bd-Ro)))*mid,1.));
    float lit=(max(dot(nb,ls),0.)+.22)/(ls.z+.22); if(patch0>.5) lit=mix(1.,pow(lit,1.35),mix(.6,1.,G1));
    c*=mix(1.,clamp(lit,mix(.62,.80,patch0),1.35),mix(.42,.70,patch0)*fade*max(G1,.55*patch0)*mix(1.,smoothstep(-.005,.045,ee),patch0)*mix(1.,smoothstep(.0,.03,out0),(1.-patch0)*smoothstep(.0,.25,lid.x)*smoothstep(.0,.3,abs(dir.y))));
#ifndef LIGHT
    vec2 l2=l+ls.xy*vec2(.10,.13); float e2=(length(l2/(vec2(q.x,l2.y<0.?q.y:q.z)+.030))-1.)*Rt; c*=mix(vec3(1.),vec3(.60,.47,.44),G1*(1.-smoothstep(-.05,.075,e2))*smoothstep(.0,.05,out0)*.16*(1.-patch0)*mid);   // shadow of the ball on the cheek
#endif
    { float hu=max(vu+q.y*w,0.), hl=max(q.z*w-vl,0.), dd=l.y<0.||eu<0.?(patch0>.5?max(l.y+q.y*w,0.):out0):(patch0>.5?max(q.z*w-l.y,0.):out0), hid=smoothstep(.015,.10,eu<0.?hu:hl);            // the one fold where the lid goes under the skin
      c*=mix(vec3(1.),vec3(.48,.35,.32),max(G1,.10*lid.x)*hid*(eu<0.?1.:.12)*(1.-.45*smoothstep(.75,1.,lid.x))*(.42*exp(-dd/.0065)+.16*exp(-dd/.030))*smoothstep(.10,.75,w));
      c+=K*tn*.22*G1*patch0*pow(max(dot(nb,normalize(ls+vec3(0,0,1))),0.),12.); }

    // the edge of the lid: a thin wet band with its own thickness
    float eb=-e/T, gapv=smoothstep(.0,.05,kl-ku);
    if(eb<1.8 && lid.w>.5){ vec2 od=normalize(mix(l/vec2(q.x*q.x,qv*qv),vec2(l.x*2.,-.1),top*step(.3,lid.x))+1e-5); vec3 nr=normalize(vec3(od*(clamp(eb,0.,1.2)*1.6-1.05),.70)); float rl=max(dot(nr,ls)+.25,0.)/1.25, wet=textureLod(noiseT,vec2(l.x*2.6,l.y*2.6+eP[i].y),1.).b;
      vec3 rim=mix(loc,vec3(lum(loc))*vec3(1.30,.90,.80),.15)*vec3(1.06,.92,.88)*(.20+1.0*rl); rim+=K*.34*min(lum(tn)/max(lum(skin),.004),1.)*pow(max(dot(nr,normalize(ls+vec3(0,0,1.))),0.),30.)*smoothstep(.35,.8,wet)*(1.-.7*top); rim*=mix(vec3(1.),vec3(.80,.74,.73),top); rim=mix(rim,rim*vec3(1.22,.86,.82),smoothstep(.55,.95,x*inner)*smoothstep(-.06,.0,l.y)*(1.-smoothstep(.02,.07,l.y)));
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
      c=mix(c,loc*vec3(.10,.075,.07)+vec3(.002),al*.85*smoothstep(.1,.5,w)*smoothstep(.10,.50,abs(kd))); }
#endif
  }
  vec3 plain=show<1.||!drawn?texture(cam,toUv(P)).rgb:vec3(0); float moved=length(Q-P);
  float own=length(P-head.xy)/S, a1=1.; for(int j=0;j<3;j++) if(other[j].w>0.) a1*=mix(1.,smoothstep(.0,.10,length(P-other[j].xy)/max(other[j].z,1.)-own),other[j].w); // every face keeps to its own surroundings
  o=vec4(mix(plain,sqrt(max(c,0.)),show),a1);
  if(g<=.001 && lid.x<=.001 && moved<.02 && m.x<=0.) o.rgb=plain;
  if(show<=0. || a1<=0. || (hr>1.05 && r>=Bd && moved<.02)) discard; } `


// a tile of packed bubbles, made once: slope, height, how deep between the bubbles
const FS_BUBBLES = `in vec2 uv; out vec4 o;
vec3 h3(vec2 p, float s){ vec3 q=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973)+s); q+=dot(q,q.yxz+33.33); return fract((q.xxy+q.yzz)*q.zyx); }
vec4 layer(vec2 p, float n, float have, float s, float clear){ vec2 q=p*n, c=floor(q); vec4 best=vec4(0,0,0,0); // slope, height, clearness
  for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ vec2 id=c+vec2(x,y); vec3 r=h3(mod(id,n),s); if(r.z>have) continue; float R=.36+.32*fract(r.z*37.7); vec2 d=q-id-.5-(r.xy-.5)*.75; float z=R*R-dot(d,d); if(z>0.){ z=sqrt(z); if(z>best.z) { float t=length(d)/R; best=vec4(d/R,z,mix(1.,mix(.0,1.,smoothstep(.55,.92,t)),clear)); } } }
  return best; }
void main(){ vec4 a=layer(uv,9.,.20,.13,1.), b=layer(uv+.37,19.,.42,.47,.75), c=layer(uv+.71,37.,1.,.81,.22); float ha=a.z/9.*2.2, hb=b.z/19.*2.1, hc=c.z/37.*2.;
  vec4 r=vec4(c.xy,hc,c.w); if(hb>r.z) r=vec4(b.xy,hb,b.w); if(ha>r.z) r=vec4(a.xy,ha,a.w); o=vec4(r.xy*.5+.5, clamp(r.z*7.5,0.,1.), r.w); } `

// what flies away: flecks of foam and bubbles
const VS_BIT = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform sampler2D lightT; out vec2 q; flat out vec4 k, m; flat out vec3 key, amb, skin; flat out vec2 dir; flat out float sd;
void main(){ // a: x y, half of the blur, px | b: radius px, kind, seed, opacity | c: softness, light, S, slot
  vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; float l=length(a.zw); vec2 e=l>.01?a.zw/l:vec2(1,0), n=vec2(-e.y,e.x); float st=l/b.x, R=1.45+c.x; q=z*vec2(R+st,R); vec2 p=a.xy+(e*q.x+n*q.y)*b.x;
  gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); k=b; m=vec4(c.xyz,st); dir=e; int s=int(c.w); vec4 t=texelFetch(lightT,ivec2(2,s),0); sd=t.r*2.-1.; key=texelFetch(lightT,ivec2(0,s),0).rgb; amb=texelFetch(lightT,ivec2(1,s),0).rgb; skin=texelFetch(lightT,ivec2(3,s),0).rgb; } `
const FS_BIT = `in vec2 q; flat in vec4 k, m; flat in vec3 key, amb, skin; flat in vec2 dir; flat in float sd; out vec4 o; uniform sampler2D noiseT, bub, room; float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
void main(){ vec2 p=vec2(sign(q.x)*max(abs(q.x)-m.w,0.),q.y), w=dir*q.x+vec2(-dir.y,dir.x)*q.y; p=dir*p.x+vec2(-dir.y,dir.x)*p.y; float r2=dot(p,p); vec3 L=normalize(vec3(sd*.42,-.62,.78)); vec3 col; float al;
  if(k.y<.5){ float rs=k.x/m.z; vec4 b=textureLod(bub,w*rs/.17+k.z*7.,clamp(log2(512.*rs/.17/k.x)+m.w*1.5+m.x*7.,0.,7.)); float an=k.z*40., ca=cos(an), sa=sin(an); vec2 el=vec2(ca*p.x+sa*p.y,ca*p.y-sa*p.x)*vec2(.88,1.22); float E=1.-dot(el,el)+(textureLod(noiseT,w*.17+k.z,0.).r-.5)*1.25+(textureLod(noiseT,w*.40+k.z*3.,0.).g-.5)*.30+(b.b-.42)*.22*(1.-m.x*1.8);
    al=smoothstep(-.05-m.x*.9,.16+m.x*.9,E); al*=1.-smoothstep(.25,1.25,abs(q.x)/(1.+m.w))*min(m.w*1.4,1.); if(al<.004) discard; vec3 n=normalize(vec3(p*.95+(b.rg*2.-1.)*.20,sqrt(max(E,.05))+.15)); float d=clamp((dot(n,L)+.45)/1.45,0.,1.); vec3 lit=skin/vec3(.50,.335,.26); lit=mix(vec3(lum(lit))*vec3(1.04,1.,.92),lit,.16)*2.2*m.y; lit*=mix(1.,1.25,min(m.x*2.,1.));
    col=mix(vec3(.95,.84,.66),vec3(1.,.98,.93),clamp(E+.3,0.,1.))*lit*mix(d*.52+d*d*.36+.20,.80,min(m.x*1.6,1.))*mix(vec3(.80,.69,.54),vec3(1.),mix(b.a,1.,.25)); col+=lit*.35*pow(max(dot(n,normalize(L+vec3(0,0,1))),0.),50.); }
  else if(k.y>2.5){ al=1.-smoothstep(.5,1.,sqrt(r2)); col=skin*.8+key*(.25+.9*smoothstep(.5,.1,length(p+vec2(.2,.3)))); }
  else if(k.y<1.5){ float r=sqrt(r2), aa=1.6/k.x+m.x*.3; al=1.-smoothstep(1.-aa,1.+aa*.3,r); if(al<.004) discard; vec3 n=vec3(p,sqrt(max(1.-r2,.0))); float f=pow(max(1.-n.z,0.),1.7);
    vec3 h=normalize(n+vec3(0.,0.,.02)); vec3 e=textureLod(room,h.xy*vec2(1.,1.)*.5+.5,.6+m.x*3.).rgb, e2=textureLod(room,-h.xy*.35+.5,2.).rgb; float sw=textureLod(noiseT,p*.13+k.z+vec2(0.,m.y*.05),0.).r;
    vec3 film=.55+.45*cos(6.2832*(vec3(1.,1.22,1.5)*(f*1.1+sw*.9+p.y*.25)+vec3(0.,.33,.62))); float lp=smoothstep(.030,.012,length((p-vec2(sd*.30,-.52))*mat2(.95,.3,-.3,.95)*vec2(.55,1.))-.06), lq=smoothstep(.10,.0,abs(length(p+vec2(sd*.05,-.10))-.72))*smoothstep(.15,.9,dot(normalize(p+1e-4),normalize(vec2(-sd*.4,.8))));
    float fr=.06+.94*f; col=(e*film*1.5+e2*.25*vec3(1.,.8,.5))*fr+key*(lp*1.8+lq*.45); col+=key*.55*smoothstep(.86,.96,r); float a1=clamp(.07+.75*f+lp*.95+lq*.30,0.,1.); col/=max(a1,.05); al*=a1; }
  else { float r=sqrt(r2); al=exp(-sq((r-1.)/.07))*.7*smoothstep(.2,.7,textureLod(noiseT,vec2(atan(p.y,p.x+1e-4)*.4775,k.z),0.).r); col=key*.9+.1*amb; }
  o=vec4(sqrt(max(min(col,vec3(1.)),0.)),al*k.w/(1.+m.w*.75)); } `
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
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('tipsy effect: framebuffer')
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
    this.bits = []; this.eyes = [0, 1].map(i => ({i, side: i ? 1 : -1, c: [0, 0], ax: [1, 0], w: .1, U: .04, L: .03, iris: .045, isx: 0, isy: 0, R: .15, g: 0, cu: 0, cl: 0, brow: 0}))
    this.a = new Float32Array(BRUSHES * 4); this.b = new Float32Array(BRUSHES * 4); this.fm = new Float32Array(CURVE * 2); this.head = {x: 0, y: 0, roll: 0, sx: 0, sy: 0}
    this.reset(1)
  }
  reset(seed) {
    this.seed = seed | 0; this.has = false; this.lost = 0; this.started = false; this.lightOn = false; this.irisOn = 0; this.time = 0; this.bits.length = 0; this.dice = this.seed * 131 + 7
    const random = () => hash(this.seed++, 31)
    const r = this.rnd = Array.from({length: 16}, random)
    this.lead = r[0] < .5 ? 0 : 1; this.flip = r[1] < .5 ? -1 : 1 // steady eye; first way of the sway
    this.h1 = 1.52 + .14 * r[4]; this.h2 = 2.68 + .12 * r[6]
    for (const e of this.eyes) Object.assign(e, {gx: 0, gy: 0, vx: 0, vy: 0, pu: .3, pv: 0, jx: 0, jy: 0, jvx: 0, jvy: 0, wob: 0, wv: 0, bx: 0, by: 0, hx: 0, hy: 0, seed: r[8 + e.i]})
    this.jel = [0, 1].map(() => ({x: 0, y: 0, vx: 0, vy: 0})); this.pvx = this.pvy = 0; this.plx = this.ply = 0; this.free = 1
  }
  random() { return hash(this.dice++, 77) }
  update(p) {
    const r = this.raw
    r.set(p)
    const xx = r[454 * 3] - r[234 * 3], xy = r[454 * 3 + 1] - r[234 * 3 + 1]
    const yx = r[152 * 3] - r[10 * 3], yy = r[152 * 3 + 1] - r[10 * 3 + 1], yz = r[152 * 3 + 2] - r[10 * 3 + 2], e = Math.sqrt(xx * xx + xy * xy) || 1
    this.S = Math.sqrt(yx * yx + yy * yy + yz * yz) || 1
    this.ex = xx / e; this.ey = xy / e
    this.ox = (r[78 * 3] + r[308 * 3] + r[13 * 3] + r[14 * 3]) / 4
    this.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[13 * 3 + 1] + r[14 * 3 + 1]) / 4
    if (!this.has) { const l = this.across(205) - this.across(234), q = this.across(454) - this.across(425); this.smile = l > q * 1.6 ? 0 : q > l * 1.6 ? 1 : this.rnd[3] < .5 ? 0 : 1 } // a turned head smiles with the cheek that is seen
    this.has = true; this.lost = 0
  }
  across(i) { return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S }
  down(i) { return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S }
  px(x, y) { return [this.ox + (x * this.ex - y * this.ey) * this.S, this.oy + (x * this.ey + y * this.ex) * this.S] }  // from the face to the picture
  shown(x, y) { // where this point is after the motion of the head
    const h = this.head, m = 2 * 3, n = .45, q = this.px(x, y), dx = (q[0] - this.raw[m]) / this.S, dy = (q[1] - this.raw[m + 1]) / this.S, X = (dx * this.ex + dy * this.ey) * (1 + h.sx), Y = (-dx * this.ey + dy * this.ex - n) * (1 + h.sy), c = Math.cos(h.roll), s = Math.sin(h.roll)
    const u = c * X - s * Y + h.x, v = s * X + c * Y + n + h.y; return [this.raw[m] + (u * this.ex - v * this.ey) * this.S, this.raw[m + 1] + (u * this.ey + v * this.ex) * this.S]
  }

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
      const p = this.px(qx, seam + y); this.pts[i * 2] = p[0]; this.pts[i * 2 + 1] = p[1]
    }
  }
  // the moustache follows the edge of the upper lip: even steps across, lower edge and thickness
  measureFoam() {
    const xs = LIP_TOP.map(i => this.across(i)), ys = LIP_TOP.map(i => this.down(i)), n = xs.length, m = this.fm
    for (let i = 1; i < n; i++) xs[i] = Math.max(xs[i], xs[i - 1] + .002)
    const nose = this.down(2), mid = this.down(0), T = clamp((mid + .018 - nose) * .92, .042, .092), out = [clamp((xs[0] - this.across(234)) * .30, .014, .040), clamp((this.across(454) - xs[n - 1]) * .30, .014, .040)]
    const x0 = xs[0] - out[0], x1 = xs[n - 1] + out[1]; this.fx0 = x0; this.fxw = 1 / (x1 - x0)
    const c = this.across(0)
    for (let i = 0; i < CURVE; i++) {
      const x = mix(x0, x1, i / (CURVE - 1)); let y
      if (x <= xs[0]) y = ys[0] + (x - xs[0]) * .35; else if (x >= xs[n - 1]) y = ys[n - 1] - (x - xs[n - 1]) * .35
      else { let j = 1; while (xs[j] < x) j++; const u = (x - xs[j - 1]) / (xs[j] - xs[j - 1]); y = mix(ys[j - 1], ys[j], u) }
      const s = clamp(x < c ? (x - c) / (x0 - c) : (x - c) / (x1 - c), 0, 1)
      m[i * 2] = y + mix(.019, -.012, s * s); m[i * 2 + 1] = T * (1 + .22 * Math.sin(Math.PI * Math.min(s * 1.25, 1)) - .46 * s * s)
    }
    for (let k = 0; k < 2; k++) for (let i = 1, p = m[0]; i < CURVE - 1; i++) { const v = m[i * 2]; m[i * 2] = (p + 2 * v + m[i * 2 + 2]) / 4; p = v }                 // the corners of the landmarks are not seen
  }
  // full cheeks press the skin of the lip together, but the foam keeps its own shape: then it is drawn in the face without the brushes and only goes down with the lip
  fitFoam() {
    this.keep = smooth(.02, .45, this.puffed); this.drop = 0; if (this.keep <= 0) return
    const x = this.across(0), y = this.down(13); for (let i = 0; i < 4; i++) this.drop += (y - this.pressed(x, y + this.drop)[1]) * .8
    this.drop = clamp(this.drop, -.05, .05)
  }
  pressed(x, y) { // the same brushes as in the vertex shader: which skin is shown at this place of the face
    const q = this.px(x, y), S = this.S, a = this.a, b = this.b; let mx = 0, my = 0
    for (let o = 0; o < BRUSHES * 4; o += 4) {
      const X = q[0] - a[o] - a[o + 2], Y = q[1] - a[o + 1] - a[o + 3], u = X * this.ex + Y * this.ey, v = Y * this.ex - X * this.ey, w = Math.exp(-((u * b[o]) ** 2) - (v * b[o + 1]) ** 2)
      mx -= (u * b[o + 2] + a[o + 2] * this.ex + a[o + 3] * this.ey) * w; my -= (v * b[o + 3] + a[o + 3] * this.ex - a[o + 2] * this.ey) * w
    }
    return [x + mx / S, y + my / S]
  }

  measureEyes() {
    const r = this.raw, S = this.S
    for (const e of this.eyes) {
      const m = EYE[e.i], p = m[0] * 3, q = m[1] * 3, dx = r[q] - r[p], dy = r[q + 1] - r[p + 1], len = Math.sqrt(dx * dx + dy * dy) || 1
      e.ax = [dx / len, dy / len]; e.c = [(r[p] + r[q]) / 2, (r[p + 1] + r[q + 1]) / 2]; e.w = Math.max(len / 2 / S * 1.13, .035)
      const down = i => ((r[i * 3 + 1] - e.c[1]) * e.ax[0] - (r[i * 3] - e.c[0]) * e.ax[1]) / S
      e.U = Math.max(-(down(m[2][0]) + down(m[2][1]) + down(m[2][2])) / 3 * 1.18 + .002, .012); e.L = Math.max((down(m[3][0]) + down(m[3][1]) + down(m[3][2])) / 3 * 1.18 + .003, .010)
      e.iris = clamp(Math.hypot(r[m[5] * 3] - r[m[6] * 3], r[m[5] * 3 + 1] - r[m[6] * 3 + 1]) / 2 / S, .028, .058)
      const ix = r[m[4] * 3] - e.c[0], iy = r[m[4] * 3 + 1] - e.c[1]; e.isx = (ix * e.ax[0] + iy * e.ax[1]) / S; e.isy = (-ix * e.ax[1] + iy * e.ax[0]) / S
    }
    const [a, b] = this.eyes, gap = Math.hypot(a.c[0] - b.c[0], a.c[1] - b.c[1]) / S; this.gap = gap; this.half = gap / 2
  }

  // ---------------------------------------------------------------- acting
  since(t) { return t >= this.h2 ? t - this.h2 : t - this.h1 }                                                     // time from the last hiccup, below 0 before the first one
  tipsy(t) { return smooth(.75, 1.25, t) * (1 - smooth(T_SOBER, T_SOBER + .14, t)) }
  motion(t) {
    const h = this.head, k = this.tipsy(t) * this.free, v = this.flip, w = 3.6, a = t - .95, f = this.rnd; let x = k * .046 * Math.sin(w * a) * v, y = k * .012 * (1 - Math.cos(w * 2 * a)), roll = k * .088 * Math.sin(w * a - .55) * v, sx = 0, sy = 0
    const up = bump(t, .02, .16, .30, .52); y -= .020 * up; sy += .022 * up; roll -= .02 * v * up                    // the head goes back for the gulp
    for (const [at, p, s] of [[this.h1, 1, v], [this.h2, 1.25, -v]]) { const b = t - at, pre = bump(t, at - .15, at - .05, at - .02, at + .01); y += p * (.016 * pre - .098 * ring(b, 23, 8)); sy += p * (-.016 * pre + .052 * ring(b, 25, 8)); sx -= p * .018 * ring(b, 25, 8); roll += p * s * .055 * ring(b, 17, 6) }
    const s = t - T_SOBER - .04; y -= .030 * ring(s, 15, 7); sy += .020 * ring(s, 15, 6); x += .0016 * Math.sin(t * 58) * bump(t, 3.55, 3.7, T_PUFF - .06, T_PUFF)     // straight as a soldier, trembles a little
    const puff = bump(t, T_PUFF, T_BLOW - .06, T_BLOW - .01, T_BLOW + .03), b = t - T_BLOW; sx -= .020 * puff; sy -= .038 * puff; y += .018 * puff
    const go = burst(b, .06, 5.2); sx += .085 * go; sy += .105 * go; y += .040 * go; roll += .040 * Math.sin(b * 50) * go * smooth(0, .05, b)
    y -= .030 * ring(t - T_POP, 24, 11); sy += .020 * ring(t - T_POP, 24, 11)
    const end = 1 - smooth(T_OUT - .02, LENGTH - .03, t); h.x = x * end; h.y = y * end; h.roll = roll * end; h.sx = sx * end; h.sy = sy * end; return h
  }
  // sines of the look along u and v; how fast. The steady eye tries to look at the viewer, the other one has its own evening
  intent(e, t0) {
    const s = e.side, L = e.i === this.lead, v = this.flip, h1 = this.h1, h2 = this.h2, hold = .24
    const nose = [-s * .60, .40]
    if (t0 < .551) return [0, .10, 60]
    if (t0 < T_SOBER + (L ? 0 : .16)) {
      if (t0 >= h1 && t0 < h1 + hold || t0 >= h2 && t0 < h2 + hold) return [0, 0, 90]
      if (L) return [.10 * Math.sin(t0 * 1.9 + this.rnd[7] * 6), .12 + .05 * Math.sin(t0 * 2.7), 15]
      if (t0 < h1) { const k = smooth(.95, 1.35, t0); return [s * .52 * k, -.26 * v * k + .1, 13] }                   // wanders off
      if (t0 < h2 - .30) { const b = t0 - h1 - .24, k = smooth(0, .22, b), z = smooth(.24, .62, b); return [s * mix(.56, -.34, z) * k, (.30 * v * mix(1, .2, z) + .16 * Math.sin(3.14 * z)) * k, 12] } // the other way, then slowly over to the nose
      if (t0 < h2) return [-s * .06, .10, 11]                                                                      // remembers and comes back late
      const an = (t0 - h2 - hold) * 11; return [s * .40 * Math.sin(an), .10 - .34 * v * Math.sin(an * .5 + .4), 26]  // and rolls
    }
    if (t0 < T_PUFF + .002) { if (!L && t0 > 3.802 && t0 < 3.962) return [s * .46, .16, 24]; return [0, 0, L ? 80 : 60] }      // almost
    if (t0 < T_BLOW) return [v * .44, .16, 70]                                                                      // what is it now
    if (t0 < T_LAND - .02) return [0, -.10, 70]
    if (t0 < T_POP) return [nose[0], nose[1], 44]                                                                    // both at the bubble on the nose
    if (t0 < T_POP + .05) return [0, 0, 110]
    return [clamp(e.isx / .11, -.5, .5), clamp(e.isy / .11, -.5, .5), 60]
  }
  pupil(e, t) {
    const a = this.since(t); let p = mix(.20, .56, smooth(.45, 1.0, t)) + .035 * Math.sin(t * 5 + e.i * 2); if (a > 0) p = mix(p, .20, 1 - smooth(.18, .42, a))
    p = mix(p, .38, bump(t, T_SOBER, T_SOBER + .15, T_PUFF, T_PUFF + .1)); p = mix(p, .24, smooth(T_BLOW, T_BLOW + .05, t)); return mix(p, .46, bump(t, T_LAND, T_LAND + .2, T_POP - .01, T_POP + .02))
  }
  size(e, t) { // of the eyeball in the distances between the eyes
    const L = e.i === this.lead; let z = .312 + (L ? .010 : -.010)
    for (const at of [this.h1, this.h2]) { const a = t - at - (L ? 0 : .015); z += .100 * burst(a, .05, 4.2) * (a < .9 ? 1 : 0) + .030 * ring(a - .03, 34, 9) }
    z -= .024 * bump(t, T_SOBER, T_SOBER + .1, T_PUFF, T_PUFF + .1); z += .045 * bump(t, T_PUFF + .02, T_BLOW - .04, T_BLOW, T_BLOW + .04)
    z += .080 * smooth(T_BLOW + .12, T_BLOW + .20, t) + .030 * ring(t - T_BLOW - .14, 32, 8) + .035 * ring(t - T_POP, 40, 10); return z
  }
  simulate(t, dt, W, H, hit) {
    const S = this.S, m = 2 * 3, x0 = this.raw[234 * 3], x1 = this.raw[454 * 3], free = mix(.40, 1, smooth(-.02, .16, Math.min(x0, x1, W - x0, W - x1) / S)); this.W = W
    this.free = this.started ? mix(this.free, free, 1 - Math.exp(-dt * 5)) : free                                  // a face at the border of the frame sways less, the border cannot follow
    for (const e of this.eyes) e.R = Math.max(clamp(this.gap * this.size(e, t), .05, .19), e.w * .98)
    if (!this.started) { this.started = true; this.time = Math.max(0, t - dt); this.plx = this.raw[m]; this.ply = this.raw[m + 1]; this.pvx = this.pvy = 0; const h = this.motion(this.time); this.phx = h.x - h.roll * .25; this.phy = h.y; this.wx = this.wy = undefined; for (const e of this.eyes) { e.bx = e.c[0]; e.by = e.c[1]; e.hx = e.hy = 0 } }
    for (const e of this.eyes) { // the jerk of the head pushes the wet content
      const hx = (e.c[0] - e.bx) / dt / S, hy = (e.c[1] - e.by) / dt / S, soft = x => Math.abs(x) < .25 ? 0 : clamp(x - Math.sign(x) * .25, -4, 4), ax = soft(hx - e.hx), ay = soft(hy - e.hy)
      e.bx = e.c[0]; e.by = e.c[1]; e.hx = hx; e.hy = hy; e.jvx -= ax * .9; e.jvy -= ay * .9; e.wv += (Math.abs(ax) + Math.abs(ay)) * .35
    }
    const span = Math.min(t - this.time, .12), n = Math.max(1, Math.ceil(span / STEP - .01)), h = span / n, t0 = t - span
    if (t - this.time > span) hit(this.time, t0) // the movement does not catch up with a pause of the camera, but the foam blown off in it is still in the air
    // the speed of the real head changes once a frame, the push is spread over the steps
    const lx = (this.raw[m] - this.plx) / dt / S, ly = (this.raw[m + 1] - this.ply) / dt / S, vx = lx * this.ex + ly * this.ey, vy = ly * this.ex - lx * this.ey, dvx = clamp(vx - this.pvx, -3, 3) / n, dvy = clamp(vy - this.pvy, -3, 3) / n; this.plx = this.raw[m]; this.ply = this.raw[m + 1]; this.pvx = vx; this.pvy = vy
    for (let i = 0; i < n; i++) {
      const now = t0 + h * (i + 1), old = now - h
      for (const e of this.eyes) {
        const go = this.intent(e, now), w = go[2]
        const px = e.R * S * 1.05, lo = clamp((S * .055 - e.c[0]) / px, -.62, .2), hi = clamp((W - S * .055 - e.c[0]) / px, -.2, .62), gx = clamp(go[0], lo, hi) // the look stays inside of the frame when the eye is close to its border
        e.vx += ((gx - e.gx) * w * w - 1.25 * w * e.vx) * h; e.vy += ((go[1] - e.gy) * w * w - 1.25 * w * e.vy) * h; e.gx += e.vx * h; e.gy += e.vy * h
        e.pv += ((this.pupil(e, now) - e.pu) * 1500 - 34 * e.pv) * h; e.pu = clamp(e.pu + e.pv * h, .10, .74)
        for (const k of [this.h1, this.h2, T_BLOW + .12, T_POP]) if (old < k && now >= k) e.wv += 3
        e.wv += (-e.wob * 1500 - e.wv * 13) * h; e.wob = clamp(e.wob + e.wv * h, -.10, .10)
        e.jvx += (-e.jx * 1300 - e.jvx * 11) * h; e.jvy += (-e.jy * 1300 - e.jvy * 11) * h; e.jx = clamp(e.jx + e.jvx * h, -.09, .09); e.jy = clamp(e.jy + e.jvy * h, -.09, .09)
      }
      if (h <= 0) continue                                                                                           // the very first frame: no time has passed
      const p = this.motion(now), qx = p.x - p.roll * .25, qy = p.y, wx = (qx - this.phx) / h, wy = (qy - this.phy) / h; this.phx = qx; this.phy = qy                // jelly of the cheeks and of the jaw: hangs on springs behind the head
      const ax = dvx + wx - (this.wx ?? wx), ay = dvy + wy - (this.wy ?? wy); this.wx = wx; this.wy = wy
      for (let j = 0; j < 2; j++) { const s = this.jel[j], w = j ? 17 : 23; s.vx -= ax * .62; s.vy -= ay * .62; s.vx += (-s.x * w * w - s.vx * 2 * .17 * w) * h; s.vy += (-s.y * w * w - s.vy * 2 * .17 * w) * h; s.x += s.vx * h; s.y += s.vy * h; const l = Math.hypot(s.x, s.y); if (l > .055) { s.x *= .055 / l; s.y *= .055 / l } }
      hit(old, now)
    }
    this.time = t
  }
  lids(t) {
    const a = this.since(t), k = this.tipsy(t), sober = bump(t, T_SOBER, T_SOBER + .10, T_PUFF - .02, T_PUFF + .05)
    for (const e of this.eyes) {
      const L = e.i === this.lead, late = L ? 0 : .05
      e.g = smooth(T_IN + .02, T_IN + .22, t) * (1 - smooth(T_SHRINK, T_OUT - .01, t)); e.on = t >= T_IN && t < T_OUT ? 1 : 0
      // heavy lids: each one at its own speed; the lazy one nearly falls asleep and catches itself
      const nod = L ? 0 : bump(t, this.h2 - .62, this.h2 - .16, this.h2 - .10, this.h2 - .03) * .34 + bump(t, 1.02, 1.36, 1.40, 1.48) * .22
      const sleepy = Math.max(k, smooth(.35, .7, t) * (1 - smooth(.8, 1.2, t)) * .9); let u = mix(.10, L ? .50 + .05 * Math.sin(t * 2.6) : .66 + .06 * Math.sin(t * 2.1 + 1) + nod, sleepy), l = mix(.05, .30, sleepy)
      if (a > 0) { const open = 1 - smooth(L ? .22 : .17, L ? .60 : .42, a); u *= 1 - open; l *= 1 - open }           // popped open, sag back one after another
      const wake = 1 - smooth(.40 + late, .95 + late * 3, t); u = Math.max(u, wake * mix(1, .62, smooth(.40, .75, t)))   // slowly out of the bliss
      if (t > T_SOBER) { const lag = smooth(T_SOBER + late, T_SOBER + .08 + late, t); u = mix(u, .33, lag); l = mix(l, .32, sober * lag) }
      if (!L) u = Math.max(u, .46 * bump(t, 3.80, 3.94, 3.96, 4.00))                                                // the lid betrays him for a moment
      const puff = bump(t, T_PUFF + .02, T_PUFF + .08, T_BLOW - .03, T_BLOW); u *= 1 - puff
      const push = blink(t, T_BLOW - .02, .045, .07, .05), shock = smooth(T_BLOW + .12, T_BLOW + .18, t); u *= 1 - shock; l *= 1 - shock
      const c = Math.max(blink(t, 0, .09, 5, .1) * (1 - smooth(.4, .5, t)), push, blink(t, T_POP + .035, .055, .13, .10), blink(t, T_SOBER - .06 + late, .06, .02, .07) ); u = Math.max(u, c); l = Math.max(l, smooth(.55, 1, u)); e.cu = clamp(u, 0, 1); e.cl = clamp(l, 0, 1)
      const pop = a > 0 ? 1 - smooth(.22, .55, a) : 0
      e.brow = ((L ? .75 : -.15) + .35 * Math.sin(t * 2.2 + e.i * 2)) * k * (1 - pop) + 1.35 * pop * Math.min(k * 2, 1) + .5 * bump(t, .05, .2, .5, .9) - 1.7 * sober + (L ? .9 : .5) * puff - .9 * push + 1.4 * shock * (1 - smooth(T_POP + .04, T_OUT, t))
    }
  }
  // the skin moves: brushes in the picture; the middle x y of the face, push x y, radius, swelling across and down
  brush(i, x, y, dx, dy, rx, ry, kx, ky) {
    const o = i * 4, p = this.px(x, y), S = this.S, near = smooth(.2, 1.8, Math.min(p[0], this.W - p[0], p[1]) / (Math.min(rx, .12) * S)); dx *= near; dy *= near; kx *= near; ky *= near // a brush at the border of the frame would bend the outline
    this.a[o] = p[0]; this.a[o + 1] = p[1]; this.a[o + 2] = (dx * this.ex - dy * this.ey) * S; this.a[o + 3] = (dx * this.ey + dy * this.ex) * S
    this.b[o] = 1 / (rx * S); this.b[o + 1] = 1 / (ry * S); this.b[o + 2] = kx; this.b[o + 3] = ky
  }
  mime(t) {
    const X = i => this.across(i), Y = i => this.down(i), k = this.tipsy(t), S = this.S, end = 1 - smooth(T_POP, T_OUT + .05, t), [c, j] = this.jel, jx = c.x * end, jy = c.y * end, hx = j.x * end, hy = j.y * end
    const gape = smooth(.025, .085, Y(14) - Y(13)), sober = bump(t, T_SOBER + .02, T_SOBER + .12, T_PUFF - .02, T_PUFF + .05), a1 = t - this.h1, a2 = t - this.h2
    const gulp = bump(t, .03, .13, .24, .40), pre = bump(t, this.h1 - .14, this.h1 - .04, this.h1 - .01, this.h1 + .02) + 1.2 * bump(t, this.h2 - .15, this.h2 - .04, this.h2 - .01, this.h2 + .02), hic = burst(a1, .04, 9) + 1.2 * burst(a2, .04, 9)
    const side = i => { const first = (i === this.smile) ? 0 : .07, r = smooth(T_PUFF + first, T_BLOW - .06, t) * (1 - smooth(T_BLOW, T_BLOW + .05, t)); return r * (1 + .10 * Math.sin((t - T_PUFF) * 42 + i)) }
    const blow = burst(t - T_BLOW, .04, 6), cx = X(13), cy = (Y(13) + Y(14)) / 2, sm = smooth(.62, 1.12, t) * (1 - smooth(T_SOBER - .02, T_SOBER + .10, t)) * (1 - .55 * (hic > 1 ? 1 : hic)) * (1 + .10 * Math.sin(t * 3.1))
    this.puffed = Math.max(side(0), side(1)); this.blow = blow
    const wideL = X(205) - X(234), wideR = X(454) - X(425), cheek = [[205, clamp(wideL * 1.2, .11, .20)], [425, clamp(wideR * 1.2, .11, .20)]]
    for (let i = 0; i < 2; i++) { // cheeks: swell and shake
      const [id, r] = cheek[i], s = i ? 1 : -1, big = (.46 * gulp + .16 * pre + .82 * side(i)) * Math.max(r / .20, .86), kk = big + .10 * k, mid = .5 * (X(id) + X(i ? 291 : 61)) + s * .02, my = .5 * (Y(id) + Y(i ? 291 : 61)) - .01
      this.brush(i, mid, my, jx * .9 + s * .050 * big, jy * .9 + .012 * k, r, .15, kk, kk * .85)
      const q = i ? 397 : 172; this.brush(2 + i, mix(X(q), cx, .22), mix(Y(q), Y(152), .15), hx * .8, hy * .8 + .012 * k, r * .9, .13, .06 * k, .06 * k)                                       // jowls
    }
    const shut = gape * (.9 * gulp + .75 * sm + 1.6 * sober + 1.5 * this.puffed); this.gape = gape
    this.brush(4, cx, cy + .022 * (sober + this.puffed) * gape, hx * .35, hy * .25 - .006 * sober, .150, .100, -.62 * gulp + .42 * this.puffed + .10 * sober, -(shut + .10 * gulp))                                                  // lips: pursed, pressed
    for (let i = 0; i < 2; i++) { // corners of the mouth: one goes up to the ear
      const s = i ? 1 : -1, id = i ? 291 : 61, big = i === this.smile, far = clamp(cheek[i][1] / .19, .5, 1); this.brush(5 + i, X(id), Y(id), s * sm * (big ? .060 : .036) * far + s * .020 * sober + jx * .4, sm * (big ? -.108 : -.060) - .020 * sober + jy * .4, .125, .120, 0, 0)
      const ap = i ? 280 : 50; this.brush(7 + i, mix(X(ap), X(id), .30), mix(Y(ap), Y(id), .22), s * .010 * sm, big ? -.022 * sm : -.006 * sm, .105 * far, .085, sm * (big ? .30 : .12), sm * (big ? .30 : .12))                                 // the apple of the cheek under it
    }
    const no = back01((t - .50) / .55) * (1 - smooth(T_SHRINK, T_OUT + .04, t)); this.brush(9, X(4) + (X(2) - X(4)) * .4, Y(4) + .010, hx * .30, hy * .2, .082, .078, .36 * no + .10 * ring(t - T_LAND, 30, 9), .32 * no - .10 * ring(t - T_LAND, 30, 9))
    this.brush(10, X(152), Y(152) - .035, hx * .95, hy * .95 + .010 * k + .014 * hic, .20, .13, 0, .06 * k)                                                                                     // the jaw
    const sw = smooth(.18, .52, t), nk = bump(t, .16, .24, .46, .56); this.brush(11, X(152) * .8, Y(152) + mix(.03, .36, sw), 0, .02 * nk, .105, .070, .46 * nk, .22 * nk)                             // the gulp goes down the neck
    this.brush(12, cx, mix(Y(0), Y(2), .35), hx * .3, -.010 * this.puffed - .008 * gulp, .10, .05, .10 * this.puffed + .22 * gulp, .30 * this.puffed + .25 * gulp)                                          // the upper lip with air under it
    this.brush(13, cx, Y(17) + .015, 0, .008 * this.puffed + .006 * gulp, .10, .05, .10 * this.puffed + .18 * gulp, .35 * this.puffed + .25 * gulp)
    // jaw: how open
    let J = .45 * bump(t, .42, .52, .60, .82) + (.10 + .05 * Math.sin(t * 2.9)) * k + 1.05 * Math.min(hic, 1.2) + 1.35 * burst(t - T_BLOW, .05, 5) + .42 * bump(t, T_LAND, T_LAND + .08, T_POP, T_OUT)
    J *= (1 - sober) * (1 - Math.min(this.puffed * 1.5, 1)); this.open = Math.max(J, 0) * (1 - smooth(T_SHRINK, T_OUT + .06, t))
    const fl = burst(t - T_BLOW - .01, .05, 3.4) * (1 - smooth(T_LAND + .06, T_LAND + .2, t)); this.flap = [.040 * fl, 30, (t - T_BLOW) * 62, .014 * fl * Math.sin((t - T_BLOW) * 47)]
    // foam and blood
    this.come = smooth(T_FOAM, .52, t); this.gone = .10 * smooth(this.h1, this.h1 + .05, t) + .13 * smooth(this.h2, this.h2 + .05, t) + 1.75 * smooth(T_BLOW + .01, T_BLOW + .13, t)
    this.fold = sm; this.red = back01((t - .42) / .75) * (1 - smooth(T_SHRINK - .02, LENGTH - .06, t))
  }
}
const back01 = x => { x = clamp(x, 0, 1) - 1; return 1 + 2.4 * x * x * x + 1.4 * x * x }

// ---------------------------------------------------------------- effect
/** quality 0 - for weak phones, see LIGHT in the shaders. */
export async function create(gl, W, H, quality = 1) {
  const light = quality < 1, cells = light ? 60 : 88, make = (vertex, fragment) => program(gl, vertex, fragment, light)
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('tipsy effect: no renderable half-float textures')
  const pCopy = make(VS_FULL, FS_COPY), pMask = make(VS_MASK, FS_MASK), pEnv = make(VS_FULL, FS_ENV), pLight = make(VS_FULL, FS_LIGHT), pBub = make(VS_FULL, FS_BUBBLES)
  const pRoom = make(VS_ROOM, FS_ROOM), pIris = make(VS_FULL, FS_IRIS), pFace = make(VS_FACE, FS_FACE), pBit = make(VS_BIT, FS_BIT)
  const f16 = gl.RGBA16F, long = Math.max(W, H)
  const mask = target(gl, Math.round(W / 2), Math.round(H / 2), gl.RGBA8), env = target(gl, Math.round(256 * W / long), Math.round(256 * H / long), gl.RGBA8, true), bub = target(gl, 512, 512, gl.RGBA8, true)
  const lightT = target(gl, 14, FACES, f16), room = target(gl, light ? 64 : 128, light ? 64 : 128, f16, true), irisT = target(gl, FACES * 2, 1, f16), noiseT = noiseTexture(gl), empty = gl.createVertexArray()
  const maskMax = FACES * INNER.length * 3 * 9, maskData = new Float32Array(maskMax * 4), maskVa = gl.createVertexArray(), maskBo = gl.createBuffer(); let maskN = 0
  gl.bindVertexArray(maskVa); gl.bindBuffer(gl.ARRAY_BUFFER, maskBo); gl.bufferData(gl.ARRAY_BUFFER, maskData.byteLength, gl.DYNAMIC_DRAW)
  for (let i = 0; i < 2; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, 2, gl.FLOAT, false, 16, i * 8) }
  const bitMax = BITS * FACES, bitData = new Float32Array(bitMax * 12), bitVa = gl.createVertexArray(), bitBo = gl.createBuffer(); let bitN = 0
  gl.bindVertexArray(bitVa); gl.bindBuffer(gl.ARRAY_BUFFER, bitBo); gl.bufferData(gl.ARRAY_BUFFER, bitData.byteLength, gl.DYNAMIC_DRAW)
  for (let i = 0; i < 3; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, 4, gl.FLOAT, false, 48, i * 16); gl.vertexAttribDivisor(i, 1) }
  gl.bindVertexArray(null)
  const smp = gl.createSampler()
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)
  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }
  const tri = () => gl.drawArrays(gl.TRIANGLES, 0, 3)
  gl.disable(gl.BLEND); out(bub); full(pBub); tri(); bind(0, bub.tex); gl.generateMipmap(gl.TEXTURE_2D); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.REPEAT); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.REPEAT)

  const slots = Array.from({length: FACES}, (_, i) => new Face(i))
  // seed picks how the face plays; without it every show takes its own from where the first face stands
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
    for (const f of slots) if (f.has && f.lost > .45) { f.has = false; f.started = false; f.lightOn = false; f.irisOn = 0; f.bits.length = 0 }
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

  // ---------------------------------------------------------------- flying foam; the path is a formula of the age, nothing is stored between frames
  function spawn(f, t, n, kind, power, big) {
    const random = () => f.random()
    for (let i = 0; i < n; i++) {
      const w = random(), e = kind === 0 && n < 20 ? .22 : .5, u = w < .5 ? w * 2 * e : 1 - (1 - w) * 2 * e, s = u * 2 - 1, // a hiccup throws foam from the ends of the moustache: under the nostrils it would look like a cold
        k = Math.min(CURVE - 1, Math.floor(u * CURVE)), x = f.fx0 + u / f.fxw, y = f.fm[k * 2] - f.fm[k * 2 + 1] * (.1 + .8 * random()), p = f.shown(x, y), a = random(), b = random(), c = random()
      const r = kind === 1 ? mix(.012, .034, a * a) : big > 0 && i < big ? mix(.016, .030, a) : mix(.004, .013, a * a)
      f.bits.push({kind, t0: t + (kind === 1 ? .05 * c : .03 * c), x: p[0], y: p[1], cx: f.raw[6], cy: f.raw[7], S: f.S, vx: (s * 1.0 + (b - .5) * (n < 20 && kind === 0 ? .3 : .9)) * power * .8, vy: (-.55 - .9 * random()) * power * (kind === 1 ? .9 : .75), vz: (.55 + 1.5 * b) * power * .8, r, seed: random(), life: kind === 1 ? .30 + .40 * c : 2, k: kind === 1 ? 4.5 : 2.4, g: kind === 1 ? -.5 : 2.9, light: .85 + .3 * c})
    }
  }
  function events(f, a, b) {
    const hit = x => a < x && b >= x
    if (hit(f.h1 + .025)) spawn(f, f.h1 + .025, 9, 0, .75, 1)
    if (hit(f.h2 + .025)) spawn(f, f.h2 + .025, 12, 0, .9, 2)
    if (hit(T_BLOW + .02)) { spawn(f, T_BLOW + .02, 34, 0, 2.7, 6); spawn(f, T_BLOW + .03, 14, 1, 1.5, 0) }
    if (hit(T_POP)) { const n = f.shown(f.across(4), f.down(4)); for (let i = 0; i < 12; i++) { const an = i / 12 * 6.283 + f.random(), v = .5 + .5 * f.random(); f.bits.push({kind: 3, t0: T_POP, x: n[0] + Math.cos(an) * .05 * f.S, y: n[1] + Math.sin(an) * .05 * f.S, cx: n[0], cy: n[1], S: f.S, vx: Math.cos(an) * v, vy: Math.sin(an) * v - .2, vz: .2, r: .0035 + .003 * f.random(), seed: f.random(), life: .20, k: 5, g: 2, light: 1.2}) } }
  }
  function put(x, y, bx, by, r, kind, seed, al, soft, light, f) { if (bitN >= bitMax || al <= 0) return; bitData.set([x, y, bx, by, Math.max(r, .8), kind, seed, al, soft, light, f.S, f.slot], bitN++ * 12) }
  function flying(t) {
    bitN = 0; const end = 1 - smooth(LENGTH - .12, LENGTH - .02, t)
    const at = (b, a) => { const d = (1 - Math.exp(-b.k * a)) / b.k, z = Math.min(b.vz * d, .80), q = 1 / (1 - z), X = b.x + b.vx * d * b.S, Y = b.y + (b.vy * d + .5 * b.g * a * a) * b.S; return [b.cx + (X - b.cx) * q, b.cy + (Y - b.cy) * q, q, z] }
    for (const f of slots) if (f.has) { const fade = end * (1 - smooth(.15, .42, f.lost)); for (const b of f.bits) {
      const a = t - b.t0; if (a <= 0 || a > b.life) continue
      const p = at(b, a), o = at(b, Math.max(a - .012, 0)); if (p[0] < -200 || p[0] > W + 200 || p[1] > H + 200) continue
      put(p[0], p[1], (p[0] - o[0]) * (b.kind ? .06 : .42), (p[1] - o[1]) * (b.kind ? .06 : .42), b.r * b.S * p[2], b.kind, b.seed, fade * (b.kind ? 1 - smooth(b.life * .7, b.life, a) : 1), clamp((p[3] - .35) * 1.1, 0, .5), b.light, f)
    }
    if (t > T_BLOW + .06 && t < T_POP + .09) { // the last bubble sits down on the nose
      const n = f.shown(f.across(4), f.down(4) - .012), m = f.shown(f.across(13), (f.down(13) + f.down(14)) / 2), h = clamp((t - T_BLOW - .06) / (T_LAND - T_BLOW - .06), 0, 1), e = h * h * (3 - 2 * h), w = t - T_LAND, sit = .038 * ring(w, 28, 7), R = .080 * f.S * smooth(-.15, .75, h) * (1 + .3 * smooth(T_POP - .10, T_POP, t))
      const x = mix(m[0], n[0], e) + Math.sin(h * 3.14) * .16 * f.S * f.flip, y = mix(m[1], n[1] - R * .30, e) - Math.sin(h * 3.14) * .10 * f.S
      if (t < T_POP) put(x, y, 0, 0, R * (1 + sit), 1, .37, fade, 0, 1 + t, f); else put(x, y, 0, 0, R * (1 + 7 * (t - T_POP)), 2, .3, fade * (1 - (t - T_POP) / .09), 0, 1, f)
    } }
  }

  // ---------------------------------------------------------------- one frame
  const cheeksNow = new Float32Array(16), spotsNow = new Float32Array(120), eT = new Float32Array(20), u4 = () => new Float32Array(8), eC = u4(), eS = u4(), eD = u4(), eL = u4(), eG = u4(), eP = u4(), eM = u4()
  function draw({camera, faces: list, time: t, dt, target: framebuffer = null}) {
    dt = clamp(dt, .001, .1)
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.disable(gl.SCISSOR_TEST); gl.disable(gl.CULL_FACE); gl.colorMask(true, true, true, true); gl.depthMask(true)
    for (let i = 0; i < 7; i++) gl.bindSampler(i, null)
    if (t >= 0 && t < LENGTH) track(list, dt)
    const live = t >= 0 && t < LENGTH ? slots.filter(f => f.has) : []
    if (live.length) {
      maskN = 0
      for (const f of live) {
        f.measureEyes(); f.measureMouth(); f.measureFoam(); f.simulate(t, dt, W, H, (a, b) => events(f, a, b)); f.motion(t); f.lids(t); f.mime(t); f.fitFoam()
        f.J = JAW * f.open * mix(1, .45, f.gape); f.U = f.J * .22
        f.place(f.J, f.U); mouth(f, clamp(f.open * 2.6, 0, 1) * (1 - smooth(.030, .065, f.down(14) - f.down(13))))      // a mouth that is already open keeps its own teeth and tongue
      }
      flying(t)
      // small camera, light, colour of the eyes
      out(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); tri(); gl.bindSampler(0, null); bind(0, env.tex); gl.generateMipmap(gl.TEXTURE_2D)
      const cheeks = cheeksNow, spots = spotsNow, zoom = env.w / W, k = new Float32Array(4), at = new Float32Array(32); let iris = false
      for (const f of live) {
        const r = f.raw, o = f.slot * 4; cheeks.set([r[205 * 3] / W, 1 - r[205 * 3 + 1] / H, r[425 * 3] / W, 1 - r[425 * 3 + 1] / H], o); k[f.slot] = f.lightOn ? 1 - Math.exp(-dt * 4) : 1; f.lightOn = true
        for (let j = 0; j < 10; j++) { const m = SKIN[j] * 3; spots.set([r[m] / W, 1 - r[m + 1] / H, Math.log2(Math.max(f.S * zoom * .055, 1))], (f.slot * 10 + j) * 3) }
        if (f.irisOn === 0 || t < .05) { iris = true; f.irisOn++; for (const e of f.eyes) { const m = EYE[e.i][4]; at.set([r[m * 3], r[m * 3 + 1], e.iris * f.S, f.irisOn === 1 ? 1 : smooth(.02, .05, e.U + e.L) / f.irisOn], (f.slot * 2 + e.i) * 4) } }
      }
      gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA)
      out(lightT); full(pLight); bind(0, env.tex, pLight.u.env); gl.uniform4fv(pLight.u.cheeks, cheeks); gl.uniform3fv(pLight.u.spots, spots); gl.uniform4fv(pLight.u.share, k); tri()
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
    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H)
    full(pCopy); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); tri()
    if (live.length) {
      full(pFace); const u = pFace.u, others = new Float32Array(12); gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); gl.colorMask(true, true, true, false)
      bind(0, camera, u.cam); bind(1, env.tex, u.env); bind(2, mask.tex, u.mask); bind(3, room.tex, u.room); bind(4, irisT.tex, u.irisT); bind(5, noiseT, u.noiseT); bind(6, lightT.tex, u.lightT); bind(7, bub.tex, u.bub); gl.uniform2f(u.size, W, H)
      for (const f of live.sort((a, b) => a.S - b.S)) { // near faces last
        const S = f.S, r = f.raw, show = (1 - smooth(LENGTH - .06, LENGTH - .005, t)) * (1 - smooth(.15, .42, f.lost)), shine = smooth(.5, 1, t)
        for (const e of f.eyes) {
          const o = e.i * 4, g = Math.max(e.g, 0), q = 1 + e.wob * .9, x = mix(e.w, e.R * (1 - e.wob * .5), g), up = mix(e.U, e.R * .90 * q, g), dn = mix(e.L, e.R * .82 * q, g)
          eC.set([e.c[0], e.c[1], e.ax[0], e.ax[1]], o); eS.set([e.w, e.U, e.L, f.half], o); eD.set([x, up, dn, g], o); eL.set([e.cu, e.cl, e.brow, e.on], o)
          const gx = clamp(e.gx + e.jx * 1.6, -.70, .70), gy = clamp(e.gy + e.jy * 1.6, -.66, .66), wx = gx * e.ax[0] - gy * e.ax[1], wy = gx * e.ax[1] + gy * e.ax[0], z = Math.sqrt(Math.max(1 - wx * wx - wy * wy, .05)), l = Math.sqrt(wx * wx + wy * wy + z * z)
          eG.set([wx / l, wy / l, z / l, mix(clamp(e.iris / e.w, .3, .6), .48, Math.min(g, 1))], o); eP.set([e.pu, e.seed, .34, clamp(Math.hypot(e.vx, e.vy) / 60 + Math.max(Math.hypot(e.hx, e.hy) - .4, 0) * .16, 0, 1)], o)
          eM.set([e.hx * S / 96, e.hy * S / 96, e.jx * 3 + e.wob * .8 + .10 * Math.sin(t * 6) * shine, e.jy * 3 + e.wob * .8], o)
        }
        const x0 = r[2 * 3], y0 = r[2 * 3 + 1], x = 1.2 * S, y = 1.35 * S, h = f.head, A = i => f.across(i), D = i => f.down(i), rx = i => clamp((i ? A(454) - A(425) : A(205) - A(234)) * .62, .06, .135)
        others.fill(0); let n = 0; for (const b of live) if (b !== f) others.set([b.raw[2 * 3], b.raw[2 * 3 + 1], b.S, 1], n++ * 4); gl.uniform4fv(u.other, others)
        gl.uniform4f(u.quad, Math.max(x0 - x, 0), Math.max(y0 - y, 0), Math.min(x0 + x, W), Math.min(y0 + y, H)); gl.uniform1i(u.slot, f.slot); gl.uniform4fv(u.cheek, cheeksNow.subarray(f.slot * 4, f.slot * 4 + 4)); gl.uniform1f(u.show, show)
        gl.uniform4f(u.mO, f.ox, f.oy, S, f.seam); gl.uniform4f(u.mA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.mJ, f.J, f.U, f.yl, f.yr); gl.uniform4f(u.mK, f.kl, f.kr, f.keep, f.drop); gl.uniform4f(u.head, x0, y0, h.sx, h.sy); gl.uniform4f(u.sway, h.x, h.y, h.roll, .45)
        gl.uniform4fv(u.bA, f.a); gl.uniform4fv(u.bB, f.b); gl.uniform4f(u.flap, ...f.flap)
        gl.uniform2fv(u.fm, f.fm); gl.uniform4f(u.fx, f.fx0, f.fxw, smooth(.15, .4, t) * (1 - smooth(T_SHRINK, T_OUT, t)), clamp(Math.log2(1 + Math.hypot(f.pvx, f.pvy) * S / 96 / 2), 0, 3)); gl.uniform3f(u.fk, f.come, f.gone, f.rnd[12])
        gl.uniform4f(u.fN, mix(A(4), A(2), .25), D(4) + .006, .92 * f.red, .72 * f.red); gl.uniform4fv(u.fC, [mix(A(205), A(50), .45), mix(D(205), D(50), .55), rx(0), .095, mix(A(425), A(280), .45), mix(D(425), D(280), .55), rx(1), .095]); gl.uniform3f(u.fS, f.red, f.fold * (f.smile ? .45 : 1), f.fold * (f.smile ? 1 : .45)); gl.uniform4fv(u.fW, [A(129) - .012, D(129), A(61) - .030, D(61) + .004, A(358) + .012, D(358), A(291) + .030, D(291) + .004])
        for (let j = 0; j < 10; j++) { eT[j * 2] = r[SKIN[j] * 3]; eT[j * 2 + 1] = r[SKIN[j] * 3 + 1] } gl.uniform2fv(u.eT, eT)
        gl.uniform4fv(u.eC, eC); gl.uniform4fv(u.eS, eS); gl.uniform4fv(u.eD, eD); gl.uniform4fv(u.eL, eL); gl.uniform4fv(u.eG, eG); gl.uniform4fv(u.eP, eP); gl.uniform4fv(u.eM, eM)
        gl.uniform1f(u.cells, cells); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, (cells + 1) * 2, cells)
      }
      if (bitN) {
        gl.useProgram(pBit.p); const v = pBit.u; gl.bindVertexArray(bitVa); gl.bindBuffer(gl.ARRAY_BUFFER, bitBo); gl.bufferData(gl.ARRAY_BUFFER, bitData.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, bitData, 0, bitN * 12)
        gl.uniform2f(v.size, W, H); gl.bindSampler(0, null); bind(3, room.tex, v.room); bind(5, noiseT, v.noiseT); bind(6, lightT.tex, v.lightT); bind(7, bub.tex, v.bub); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, bitN)
      }
      gl.disable(gl.BLEND); gl.colorMask(true, true, true, true)
    }
    gl.bindSampler(0, null); gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart, length: LENGTH}
}
