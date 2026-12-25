// "Black hole for lunch" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// CPU: smoothed head frame, path of the hole, vertex normals of the face mesh, sparks. The picture is a function of time and landmarks:
// only the smoothed head position and the sparks keep state between frames.
// GPU: head mesh -> mouth mask -> small camera + background plate -> light of the hole on the head -> the hole itself -> one full-screen pass -> sparks.
// The hole is a real Schwarzschild picture: a table of light paths (impact parameter, angle) -> distance is computed once.
// Screen coordinates on the CPU and in FS_COMP are canvas pixels, y down; time is in seconds from the start of the effect.

// ---------------------------------------------------------------- constants
const BODY_Y = [.28, .60, .95, 2.4], BODY_W = [.36, .46, 1.02, 1.28] // in face heights from the middle of the face
const POINTS = 468, FACES = 4
const LENGTH = 4.96                      // from here on the picture is the plain camera
const JAW = .094                         // how far the lower lip drops, in face heights
const EDGE_Y = .05
const SPAN = 16                          // half-size of the hole picture in units of the mass M; the shadow radius is 5.2 M
const DISK_OUT = 13.5
const LUT_B = 256, LUT_A = 192           // table of light paths
const MAX_SPARK = 220, SPARK = 12

const INNER = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const UPPER = [191, 80, 81, 82, 13, 312, 311, 310, 415, 185, 40, 39, 37, 0, 267, 269, 270, 409]
const LOWER = [95, 88, 178, 87, 14, 317, 402, 318, 324]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const EYES = [[7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163], [249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390]]
const CHEEK = [[205, 207, 187], [425, 427, 411]]                 // where the cheeks are blown up
const IRIS = [[468, 469, 471, 159, 145], [473, 474, 476, 386, 374]] // centre, sides, lids

// ---------------------------------------------------------------- small math
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }
const noise1 = x => { const i = Math.floor(x); let u = x - i; u = u * u * (3 - 2 * u); return mix(hash(i, 7), hash(i + 1, 7), u) }

// ---------------------------------------------------------------- timeline
const T_BITE = 3.02, T_SHUT = 3.60, T_BURP = 4.22
const birth = t => smooth(.04, .72, t)                                      // mass: the background bends first
const ignite = t => smooth(.0, .16, t)                                     // then the ring catches fire
const near = t => { const x = clamp((t - .75) / 2.05, 0, 1); return x * x * x * (x * (x * 6 - 15) + 10) } // 0 far, 1 beside the head
const swallow = t => { const x = clamp((t - T_BITE) / (T_SHUT - .06 - T_BITE), 0, 1); return x * x * (1.6 - .6 * x) }
const jaw = t => bump(t, 2.78, 3.06, 3.50, 3.62) * (1 + .06 * Math.sin(t * 31)) + burpJaw(t)
const burpJaw = t => t < T_BURP - .03 ? 0 : .62 * bump(t, T_BURP - .03, T_BURP + .05, T_BURP + .30, T_BURP + .58) * (1 + .16 * Math.sin((t - T_BURP) * 82) * (1 - smooth(T_BURP + .15, T_BURP + .5, t)))
const puffed = t => { // cheeks: pop with an overshoot, tremble, a small dip before the burp
  const a = t - T_SHUT + .05
  if (a <= 0 || t > T_BURP + .16) return 0
  return (1 - Math.exp(-a * 17) * Math.cos(a * 25)) * (1 - smooth(T_BURP - .01, T_BURP + .11, t)) * (1 + .20 * bump(t, T_BURP - .16, T_BURP - .05, T_BURP - .02, T_BURP + .02))
}

// ---------------------------------------------------------------- shaders
const HEAD = `#version 300 es
precision highp float; precision highp sampler2D;
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `

// head: face mesh with filled eyes and two outer rings for the hair; normal, height towards the viewer, cover: 2 face, 2..1 hair, 1..0 soft margin
const VS_GEO = `layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float depth; out vec4 v; out float z;
void main(){ v=b; z=-a.z*depth; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., clamp(a.z*depth*.4,-.98,.98), 1);} `
const FS_GEO = `in vec4 v; in float z; out vec4 o; void main(){ vec3 n=normalize(v.xyz+vec3(0,0,1e-4)); o=vec4(n.xy, z, v.w); } `

const VS_MASK = `layout(location=0) in vec2 a; layout(location=1) in vec2 b; uniform vec2 size; out vec2 v;
void main(){ v=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0, 1);} `
const FS_MASK = `in vec2 v; out vec4 o; void main(){ o=vec4(v,0,1); } `

// small camera, and the same without heads (premultiplied): what is probably behind them. Alpha of the first: squared brightness without heads, to know how motley the background is
const FS_ENV = `in vec2 uv; uniform sampler2D cam, geo; uniform vec2 px; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
void main(){
  vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; s/=16.;
  float k=1.-smoothstep(.02,.5,texture(geo,uv).a); float l=dot(s,vec3(.3,.59,.11)); A=vec4(s,l*l*k); B=vec4(s*k,k); } `

// light of the hole on the head: r - light with the shadow of the nose and brows, g - grazing light on the rim
const FS_LIGHT = `in vec2 uv; uniform sampler2D geo; uniform vec2 size; uniform vec3 lamp; uniform float S, dark; out vec4 o; // lamp: pixels y down, height above the ears
void main(){
  vec4 g=texture(geo,uv); float ok=smoothstep(-.56,-.16,g.z)*smoothstep(0.,.9,g.a); g.z=max(g.z,-.35); if(g.a<.01||ok<=0.){ // only the head: the guess about the body is too rough for light
    o=vec4(0); return; }
  vec2 P=vec2(uv.x,1.-uv.y)*size; vec3 n=vec3(g.xy, sqrt(max(0.,1.-dot(g.xy,g.xy)))); // y down
  vec3 d=vec3(lamp.xy-P, lamp.z-g.z*S); float l=length(d); d/=l;
  float dif=max(dot(n,d)+.10,0.)/1.10, open=1.;
  float step0=fract(52.9829189*fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715))));
#ifdef LIGHT
  const int N=6; const float D=.055;
#else
  const int N=10; const float D=.034;
#endif
  for(int i=0;i<10;i++){ if(i>=N) break; float s=(float(i)+.35+step0*.8)*D*S; vec3 q=vec3(P,g.z*S)+d*s; vec4 h=texture(geo, vec2(q.x/size.x,1.-q.y/size.y));
    float over=h.z*S-q.z-.012*S; open=min(open, 1.-smoothstep(0.,.035*S,over)*smoothstep(1.55,1.95,h.a)*smoothstep(1.3,1.8,g.a)*dark); }
  float fall=1./(1.+l*l/(S*S*.70)); float rim=pow(1.-n.z,2.)*max(dot(normalize(n.xy+1e-4),normalize(d.xy)),0.);
  o=vec4(vec2(dif*open,rim)*fall*ok, ok, 1); } `

// the hole: gravitationally bent disc, up to two crossings per ray; rgb - emission, a - how much of the background is hidden
const FS_HOLE = `in vec2 uv; uniform sampler2D rays, noiseT; uniform float time, fire, bmax; uniform vec4 pose; out vec4 o; // pose: cos sin of the roll, cos sin of the height above the disc
const float BC=5.196;
float ray(float b, float a){ float d=b-BC, x=.5+.5*sign(d)*sqrt(abs(d)/(d>0.?bmax-BC:BC)); return textureLod(rays, vec2(a/9.42478, x), 0.).r; }
vec3 heat(float t){ t=max(t,0.); return vec3(1., .13+.62*smoothstep(.35,1.45,t), .015+.62*smoothstep(.8,1.9,t)); }
void main(){
  vec2 p=(uv*2.-1.)*${SPAN.toFixed(1)}; p=vec2(p.x*pose.x+p.y*pose.y, p.y*pose.x-p.x*pose.y); // roll
  float b=length(p)+1e-4; vec2 e=p/b; float ce=pose.z, se=pose.w, T=1.; vec3 c=vec3(0);
  float a1=atan(se, -e.y*ce); // first crossing of the disc plane, 0..pi from the direction to the viewer
  for(int k=0;k<2;k++){ // the third crossing is thinner than a pixel, the ring below stands for it
    float a=a1+float(k)*3.14159265, u=ray(b,a), r=1./max(u,.01);
    float body=smoothstep(3.1,5.4,r)*(1.-smoothstep(${(DISK_OUT * .62).toFixed(1)},${DISK_OUT.toFixed(1)},r));
    if(u>.02 && body>0.){
      vec3 X=vec3(e*sin(a), cos(a)); float az=atan(dot(X,vec3(0,se,-ce)), X.x)*.15915494;
      float w=7.2*pow(r,-1.5)*2.2; // turns per second, faster than life
      float f1=fract(time*.55), f2=fract(time*.55+.5), m=abs(f1*2.-1.), dens=0., fine=0.;
      // two sheared copies, one fades while the other is wound back
      for(int j=0;j<2;j++){ float f=j==0?f1:f2, s=az-w*(f-.5)/.55*.42-time*.16+float(j)*.37, q=(j==0?1.-m:m);
        vec4 n1=textureLod(noiseT, vec2(s, r*.085+float(j)*.41), 0.), n2=textureLod(noiseT, vec2(s*3., r*.30+.3), 0.);
        dens+=q*(n1.r*.62+n2.g*.38); fine+=q*n2.b; }
      float g=sqrt(max(1.-3./r,.05))/(1.-dot(vec2(1.,0.),vec2(cross(vec3(0,ce,se),X).z,0.))*.92*pow(r,-.5)); // Doppler and gravity
      float streak=smoothstep(.22,.86,dens), al=body*clamp(.45+.9*streak,0.,1.)*(k==0?.96:.9);
      float hot=g*pow(7./r,.8)*(.75+.55*fine);
      vec3 em=heat(hot)*pow(g,3.1)*pow(7./r,1.9)*(.22+2.4*streak*streak+.9*fine*streak)*3.6;
      if(k==1) al*=smoothstep(.04,.30,abs(b-BC)); c+=T*em*al; T*=1.-al; } }
  T*=smoothstep(BC-.06,BC+.10,b);
  float ring=exp(-abs(b-BC-.05)*(b>BC?8.:20.)); c+=vec3(1.,.62,.30)*ring*.55*(1.-.45*e.x*-1.)*(T+.15); // light that went round the hole several times
  float edge=1.-smoothstep(${(SPAN - 2.6).toFixed(1)},${(SPAN - .3).toFixed(1)},length(uv*2.-1.)*${SPAN.toFixed(1)});
  o=vec4(c*fire*edge, (1.-mix(step(BC,b),T,fire))*edge); } `

const VS_COMP = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COMP = `in vec2 uv; out vec4 o;
#ifdef LIGHT
const float SMALL=.737;
#else
const float SMALL=0.; // the picture of the hole has as many levels less
#endif
uniform sampler2D cam, env, plate, geo, light, mask, hole, noiseT; uniform vec2 size;
uniform vec4 mO, mA, mJ, mK;     // mouth: O.xy S seam | ex.xy wLeft wRight | lower lip down, upper lip up, cornerLeft cornerRight | half-width of the face left and right, chin, half of the gap between the lips before the effect
uniform vec4 bl[2]; uniform vec4 puff; // cheeks: x y radius strength; puff: glow, eye growth, glow at the lips, time
uniform vec4 eye[2];             // x y radius open
uniform vec4 hC;                 // hole: x y, pixels per M, Einstein radius in pixels
uniform vec4 hS;                 // swirl angle, light power, front 0..1, dimming
uniform vec4 tA, tB;             // swallow: axis.xy length bend | place of the hole on the axis, stretch, on, narrow
uniform vec4 wave;               // x y radius strength(px)
uniform vec4 lip, ball;          // middle of the open mouth, its half-width; ball rolling behind the cheeks: x y radius/S
uniform vec2 O2;                 // middle of the head, side of the hole
uniform vec4 look;               // burp glow, throat light, darkness after the swallow, is the hole still here
uniform float amount;            // 0 - the plain camera: the face is lost
vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec2 toUv(vec2 p){ return vec2(p.x/size.x, 1.-p.y/size.y); }
vec2 mir(vec2 u){ u=abs(u); return clamp(1.-abs(1.-u),.001,.999); } // rays that leave the frame come back mirrored, not as a stretched border
vec2 lipShift(float x, float y, float w, float k, float a, float b){
  float W=w+y*k, g=x/W, e=max(0.,1.-g*g), t=clamp((y-a)/(b-a),0.,1.);
  float p=e*e*(3.-2.*e), dp=6.*e*(1.-e)*2.*g*g*k/W, f=1.-t*t*(3.-2.*t), df=-6.*t*(1.-t)/(b-a);
  return vec2(p*f, dp*f+p*df); }
// the whole jaw goes down: the zone quickly widens from the mouth to the outline of the face and ends far below the chin, so the outline stays one smooth line
vec2 jawShift(float x, float y, float w, float R, float chin){
  float h=y+.11, W=w+(R-w)*y/h, dW=(R-w)*.11/(h*h), g=x/W, e=max(0.,1.-g*g), t=clamp((y-chin)/.36,0.,1.);
  float p=e*e*1.12/(e+.12), dp=1.12*e*(e+.24)/((e+.12)*(e+.12))*2.*g*g*dW/W, f=1.-t*t*(3.-2.*t), df=-6.*t*(1.-t)/.36;
  return vec2(p*f, dp*f+p*df); }
vec2 warp(vec2 P){
  vec2 O=mO.xy; float S=mO.z; vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), d=(P-O)/S;
  if(dot(d,d)<1. && abs(mJ.x)+abs(mJ.y)>.0005){
    vec2 q=vec2(dot(d,ex),dot(d,ey)); bool right=q.x>=0.; float x=abs(q.x), w=right?mA.w:mA.z, corner=right?mJ.w:mJ.z, R=right?mK.y:mK.x, t=min(x/w,1.);
    float seam=mix(mO.w,corner,t*t), y0=q.y-seam; bool low=y0>0.; y0=abs(y0);
    float y=y0, a=0., b=y0+max(-min(mJ.x,mJ.y),0.); // Newton inside a bracket: the zone starts sharply beside the corners of the mouth
    for(int n=0;n<7;n++){ vec2 m=low?jawShift(x,y,w,R,mK.z)*mJ.x:lipShift(x,y,w,1.,.02,.15)*mJ.y; float e=y+m.x-y0; if(e>0.) b=y; else a=y; y-=e/max(1.+m.y,.2); if(y<a||y>b) y=.5*(a+b); }
    q.y=low?seam+y:seam-y; P=O+(ex*q.x+ey*q.y)*S; }
  for(int n=0;n<2;n++){ if(abs(bl[n].w)>.001){ vec2 e=P-bl[n].xy; float g=exp(-dot(e,e)/(bl[n].z*bl[n].z)); P=bl[n].xy+e*(1.-bl[n].w*g); }
    if(puff.y>.001){ vec2 e=P-eye[n].xy; float r=eye[n].z*3.4, g=exp(-dot(e,e)/(r*r)); P=eye[n].xy+e*(1.-puff.y*g); } }
  return P; }
vec3 behindHead(vec2 u){ vec4 p1=textureLod(plate,u,2.), p2=textureLod(plate,u,4.), p3=textureLod(plate,u,6.2); return p1.rgb+(1.-p1.a)*(p2.rgb+(1.-p2.a)*p3.rgb/max(p3.a,.02)); }
// a row of teeth: x along the jaw, from its middle; gives the brightness of a tooth and how much its edge is lifted
vec2 teeth(float x, float first, float next){ float s=abs(x), k=s<first?s/first:1.+(s-first)/next, f=fract(k)*2.-1.; if(k<1.) f=k*2.-1.;
  float a=abs(f); return vec2((1.-.42*smoothstep(.72,1.,a))*(1.-.20*a*a), a*a*a*a); }
vec3 inside(vec2 P, float deep, vec3 night, float lamp){
  float S=mO.z; vec2 ex=mA.xy, d=(P-mO.xy)/S; float x=dot(d,ex), y=dot(d,vec2(-ex.y,ex.x)); bool right=x>=0.; float w=right?mA.w:mA.z;
  float t=min(abs(x)/w,1.), arch=1.-t*t; y-=mix(mO.w,right?mJ.w:mJ.z,t*t); // from the line where the lips met
  float top=-(mJ.y*arch+mK.w*arch), low=mJ.x*arch+mK.w*arch, open=max(low-top,.004), up=low-y; // up: height above the lower lip
  float s=.15*asin(min(abs(x)*clamp(.14/w,1.,1.35)/.15,.98)); s=right?s:-s; vec3 fire=vec3(1.,.36,.09); // the same teeth when the head is turned
  vec3 E=lin(textureLod(env,toUv(lip.xy),4.5).rgb)*night*2.2; float room=smoothstep(.0,.05,open);
  // throat
  vec3 c=E*vec3(.055,.012,.009)*mix(1.,.10,smoothstep(.05,.65,deep));
  vec2 te=vec2(x/w,(y-mix(top,low,.62))/max(open*.62,.02)); float ti=exp(-dot(te,te)*2.1)*(.45+1.1*textureLod(noiseT,te*.16+puff.w*.09,2.).r);
  c+=look.y*(1.-.45*smoothstep(.1,.7,deep))*vec3(.40*ti,.085*ti*ti,.018*ti*ti*ti);
  // tongue
  float high=min(.060,open*.55)*(1.-t*t*1.35), h=up/max(high,.004), px=1.5/S, on=smoothstep(-px*2.,px*2.,high-up);
  if(on>0.){ float n=textureLod(noiseT,vec2(s,up)*7.,1.).r, groove=exp(-s*s/(.007*.007))*(1.-h*.4), side=1.-.75*smoothstep(.45,.95,t);
    float lit=(.20+.80*pow(1.-clamp(h,0.,1.),.8))*side*(1.-.45*groove)*(.82+.36*n)*smoothstep(-.004,.016,up);
    vec2 g=vec2(s+.030,up-high*.42)/vec2(.026,.0075); vec2 g2=vec2(s-.026,up-high*.36)/vec2(.018,.006);
    vec3 k=E*vec3(.38,.080,.060)*lit+E*.16*smoothstep(.07,.13,open)*(exp(-dot(g,g))+.6*exp(-dot(g2,g2)))*(.5+n);
    k+=fire*vec3(.8,.5,.5)*(look.y*.34*(.25+.75*clamp(h,0.,1.))+lamp*.30*side)*(.7+.6*n); c=mix(c,k,on); }
  vec3 bone=vec3(.80,.70,.55);
  // lower teeth: only the tips behind the lip
  vec2 b=teeth(s,.0265,.0275); float line=(.011-b.y*.003)*(1.-t*t*1.1)*smoothstep(.075,.13,open)*smoothstep(.08,.12,(mA.z+mA.w)*.5); on=smoothstep(-px,px,line-up);
  c=mix(c, bone*b.x*(E*.17*(1.-.7*t*t)*smoothstep(-.004,.012,up)+fire*(look.y*.10+lamp*.28)), on*step(.002,line));
  // upper teeth, in the shadow of the lip
  b=teeth(s,.0440,.0365); line=min(.014,top+open*.36)-.030*t*t-b.y*.0035-(abs(s)>.044&&abs(s)<.0805?.003:0.); on=smoothstep(-px,px,line-y);
  float under=y-top; vec3 k=bone*b.x*(E*(.07+.33*smoothstep(.0,.030,under))*(1.-.88*t*t)+fire*(look.y*.12+lamp*.55));
  float gum=smoothstep(.042,.050,line-y); k=mix(k,E*vec3(.30,.10,.09)*.35,gum); return mix(c,k,on*smoothstep(.0,.02,open)); }
// thin-lens law, so the far side of the street comes back as a ring; a slow whirl on top
vec2 bend(vec2 q, float E){ float r2=dot(q,q)+1., an=hS.x*exp(-sqrt(r2)/(E*1.15)), ca=cos(an), sa=sin(an);
  return vec2(q.x*ca-q.y*sa, q.x*sa+q.y*ca)*(1.-E*E/(r2+E*E*.02)*exp(-r2/(E*E*6.))); }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; float mn=min(size.x,size.y);
  // everything fades out at the borders of the frame
  vec2 bd=min(P,size-P)/mn; vec2 be=1.-exp(-bd/.055); float edge=be.x*be.y;
  // shock wave of the burp: a thick glass ring
  vec2 sh=vec2(0); float crest=0., slope=0.;
  if(wave.w>.01){ vec2 d=P-wave.xy; float r=length(d)+.01, wd=mn*.085*(.45+.55*smoothstep(0.,mn*.6,wave.z)), x=(r-wave.z)/wd; crest=exp(-x*x); slope=-2.*x*crest; sh=d/r*slope*wave.w*edge; }
  vec2 P1=P-sh, u1=toUv(P1);
  vec4 g=texture(geo,u1); vec4 L=texture(light,u1); vec2 m=texture(mask,u1).xy;
#ifndef LIGHT
  if(g.a>.01){ vec2 lp=vec2(1.3)/vec2(textureSize(light,0)); L=.25*(texture(light,u1+lp*vec2(.5,1.))+texture(light,u1+lp*vec2(-1.,.5))+texture(light,u1+lp*vec2(-.5,-1.))+texture(light,u1+lp*vec2(1.,-.5))); }
#endif
  float face=smoothstep(1.45,1.9,g.a), hair=smoothstep(.0,.6,g.a), S=mO.z;
  vec2 Q=warp(P1), q=P1-hC.xy; float r2=dot(q,q)+1., E=hC.w;
  // around the face only what differs from the expected background is hair. On a motley street nothing can be told apart: there the guess fades out softly
  bool rim0=hair>0. && face<1.; float lit=1., keep=0.; vec3 c0=vec3(0);
  if(rim0){ c0=texture(cam,toUv(Q)).rgb; vec3 f=behindHead(u1); vec4 b1=textureLod(plate,u1,4.)+textureLod(plate,u1,6.)*.3; float w1=max(b1.a,.004), m1=lum(b1.rgb)/w1, v1=(textureLod(env,u1,4.).a+textureLod(env,u1,6.).a*.3)/w1-m1*m1;
    float T=.04+.28*max(lum(c0),lum(f)), d=length(c0-f), in0=smoothstep(1.,1.6,g.a), motley=smoothstep(.004,.014,v1);
    lit=mix(max(in0,smoothstep(.5*T,1.3*T,d)),smoothstep(.2,1.5,g.a),motley); keep=hair*max(in0,smoothstep(.25*T,.8*T,d))*(1.-motley); hair=mix(keep,hair*smoothstep(.2,1.2,g.a),motley); lit=mix(lit,in0,smoothstep(.9,1.3,length(P1-mO.xy)/S)); }
  // the lens leaves alone the face, everything behind its other side and the shoulders; towards them it fades without a tear
  vec2 bp=vec2(abs(P1.x-O2.x),P1.y-mO.y)/S;
  float free=(1.-smoothstep(.05,1.25,g.a))*edge*smoothstep(-.15,.40,(P1.x-O2.x)*O2.y/S)*(1.-smoothstep(-.16,.26,bp.y)*(1.-smoothstep(1.4,2.2,bp.x)));
  vec2 disp=(hC.xy+bend(q,E)-Q)*free, cu=mir(toUv(Q+disp));
  vec3 c;
  if(wave.w>.01 && crest>.02){ vec2 k=sh*.10; c=vec3(texture(cam,toUv(Q+disp-k)).r, texture(cam,cu).g, texture(cam,toUv(Q+disp+k)).b); } else c=texture(cam,cu).rgb;
  // the lens must not show a second face: behind the head there is the blurred background
  float moved=smoothstep(.004,.03,length(disp)/mn);
  if(moved>0.){ float there=texture(geo,cu).a, hs=smoothstep(.15,.8,there)*smoothstep(.05,.5,there-g.a)*moved; if(hs>.0){ vec3 f=behindHead(cu); c=mix(c,f,hs*smoothstep(.04,.14,length(c-f))); } }
  if(keep>0.) c=mix(c,c0,keep*(1.-smoothstep(.3,.9,crest)*step(.01,wave.w)));
  c=lin(c);
  // light of the hole. The colour of the thing under the light is taken from the camera, freed from its own brightness
  vec3 ev=lin(textureLod(env,u1,3.5).rgb); vec3 alb=c/(lum(ev)*.75+lum(c)*.35+.038); alb=min(alb,vec3(1.6))*.40; alb=mix(vec3(lum(alb)),alb,.78);
  vec3 warm=vec3(1.,.47,.17); float dH=length(P1-hC.xy)/S;
  float quiet=look.z*(wave.w>.01||look.x<1.?smoothstep(-.02,.10,(length(P-wave.xy)-wave.z)/mn):1.);
  float dk=1.-(1.-hS.w*(.60+.40*exp(-r2/(hC.z*hC.z*520.)))*mix(1.,.50,face))*(1.-quiet); vec3 night=vec3(1.-dk)*mix(vec3(1),vec3(1.08,.92,1.10),dk);
  vec3 dimmed=c*night; dimmed=max(mix(vec3(lum(dimmed)),dimmed,1.+.30*dk),0.);
  float power=hS.y, back=power*.55/(1.+dH*dH*7.)*(1.-L.b*.9);
  c=dimmed+alb*warm*(power*(L.r*3.0+L.g*1.3)*lit*mix(.40,1.,face)+back)*(1.-m.x);
  // glints of the ring in the eyes
  for(int n=0;n<2;n++){ if(eye[n].w>.01 && power>.01 && look.w>0.){ vec2 e=P1-eye[n].xy, dr=normalize(hC.xy-eye[n].xy); float R=eye[n].z; vec2 k=(e-dr*R*.40)/(R*.42);
    if(dot(k,k)<1.){ vec4 h=textureLod(hole, vec2(k.x,-k.y)*.5+.5, 2.5); c+=h.rgb*.55*eye[n].w*(1.-dot(k,k))*min(power,1.); } } }
  // cheeks: the lunch rolls inside and shines through the flesh. Light that comes out has gone through blood: the thinner the place, the more orange, and the deep red edge fades far away
  if(puff.x>.001||abs(bl[0].w)+abs(bl[1].w)>.001){ vec2 nb=vec2(0), ex=mA.xy, ey=vec2(-ex.y,ex.x); float thin=0., halo=0.;
    for(int n=0;n<2;n++){ vec2 e=P1-bl[n].xy; float R=bl[n].z*1.10, k=dot(e,e)/(R*R), h=exp(-k); nb+=e/R*h*bl[n].w*3.4;
      vec2 a=vec2(dot(e,ex),dot(e,ey))/S; float z=dot(a*vec2(6.4,7.4),a*vec2(6.4,7.4)); thin+=exp(-z)*.42; halo+=exp(-z*.30); }
    float cover=smoothstep(1.3,1.85,g.a); vec3 nn=normalize(vec3(nb,1.)), ld=normalize(vec3(-.35,-.75,.6));
    c*=mix(1.,clamp(dot(nn,ld)/ld.z,.40,1.6),cover*.85);
    if(puff.x>.001){ vec2 e=(P1-ball.xy)/S, a=(P1-mO.xy)/S; float near=exp(-dot(e,e)*30.), lips=exp(-dot((P1-lip.xy)/S,(P1-lip.xy)/S)*60.);
      vec4 n0=textureLod(noiseT,a*.55,log2(140.8/S));
      float light=thin+near*.72+lips*.26+halo*.10*(1.+near); // how much light reaches the skin from inside
      float depth=1.30-light*.86+(n0.b-.5)*.20+(n0.g-.5)*.10; // the way through the flesh
      float pores=clamp(lum(alb)*3.,.55,1.5);
      vec3 thru=exp(-vec3(.55,4.3,9.)*max(depth,.27))*smoothstep(.04,1.,light)*mix(1.,pores,.6);
      c+=(vec3(lum(alb))*1.6+alb*1.6+.16)*thru*puff.x*cover*(1.-m.x); } }
  // inside the mouth: throat, tongue, lower and upper teeth. They stay with the skull and the jaw, the lips slide over them
  if(m.x>.002) c=mix(c,inside(P1,m.y/m.x,night,power*L.r),m.x);
  // the hole itself. While it is being swallowed, it is stretched into a thread that ends in the mouth
  vec2 qh=q; float vis=mix(1.-(rim0?min(hair,lit):hair),1.-face*(1.-hS.z),hS.z)*look.w, on=tB.z;
  if(on>.001){ vec2 a=tA.xy, b=vec2(-a.y,a.x), d=P1-lip.xy; float t=dot(d,a)/tA.z, tc=clamp(t,0.,1.), arc=tA.w*tA.z*6.75*tc*(1.-tc)*(1.-tc), w=dot(d,b)-arc, x=t-tB.x;
    float s=1.+x*mix(tB.y,1.,smoothstep(-.40,.40,x)), nar=mix(tB.w,1.,smoothstep(-.05,1.02,t)), sc=clamp(s,0.,1.);
    qh=mix(q, a*(s-1.)*tA.z+b*(w/nar), on); float in0=smoothstep(-.02,.15,t);
    float r=length(qh)/hC.z, pic=(1.-smoothstep(6.5,12.5,r))*on*in0; vis=mix(vis,in0,on)*look.w;
    if(pic>0.){ vec2 su=toUv(hC.xy+bend(qh,hC.z*12.)); vec3 pc=texture(cam,mir(su)).rgb; pc=mix(pc,behindHead(su),smoothstep(.05,.7,texture(geo,su).a));
      float rim=smoothstep(7.,10.,r)*(1.-smoothstep(10.,12.5,r)); c=mix(c,lin(pc)*night*(1.+rim*.5)+vec3(1.,.5,.2)*rim*.05*(1.-smoothstep(.2,1.2,t)),pic*.92); } }
  vec2 hq=qh/hC.z, hu=vec2(hq.x,-hq.y)/32.+.5;
  vec2 hx=dFdx(hu), hy=dFdy(hu); vec3 em=vec3(0); float dark=0.; if(max(abs(hu.x-.5),abs(hu.y-.5))<.5){ vec4 h=textureGrad(hole,hu,hx,hy); c*=1.-h.a*vis; em=h.rgb*vis; dark=h.a; }
  vec2 bu=clamp(hu,.0,1.); float bo=1.-smoothstep(9.,19.,length(hq)); 
  if(bo>0.){ vec3 far=vec3(0); for(int i=0;i<4;i++) far+=textureLod(hole,bu+(vec2(i&1,i>>1)-.5)*.05,5.4-SMALL).rgb*.065; em+=(textureLod(hole,bu,3.6-SMALL).rgb*.14+far)*bo*vis*(1.-.7*dark); } // four reads, or the squares of the small copy are visible
  if(wave.w>.01){ em+=vec3(1.,.55,.25)*crest*look.x*.10; float lit=slope*dot(normalize(P-wave.xy+.01),vec2(-.45,-.89)); c*=1.+lit*.55*min(wave.w/(mn*.02),1.)*edge; }
  c=max(c,0.); c+=(1.-min(c,1.))*(1.-exp(-em)); // light is added like on film: never clips to a flat colour
  o=vec4(mix(texture(cam,uv).rgb,sqrt(c),amount),1); } `

// sparks: soft streaks along their speed
const VS_SPARK = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 q; flat out vec3 col; // position, half-axis | radius, brightness, heat, -
void main(){ vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; q=z; float l=length(a.zw)+.001; vec2 x=a.zw/l, y=vec2(-x.y,x.x); vec2 p=a.xy+x*z.x*(l+b.x)+y*z.y*b.x;
  col=vec3(1.,.25+.5*b.z,.04+.5*b.z*b.z)*b.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_SPARK = `in vec2 q; flat in vec3 col; out vec4 o; void main(){ float k=max(0.,1.-dot(q,q)); o=vec4(col*k*k,0); } `

// ---------------------------------------------------------------- GL helpers
function program(gl, vertex, fragment, header) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type)
    gl.shaderSource(h, header + body); gl.compileShader(h)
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
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('hole effect: framebuffer')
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

// light paths around a mass of 1: rows - impact parameter (denser near the critical one), columns - angle 0..3 pi from the viewer, value - 1 / distance
const BMAX = SPAN * 1.42, BCRIT = Math.sqrt(27)
function rayTable(gl) {
  const d = new Float32Array(LUT_A * LUT_B), SUB = 6, h = 3 * Math.PI / (LUT_A - 1) / SUB
  for (let j = 0; j < LUT_B; j++) {
    const x = (j + .5) / LUT_B * 2 - 1, b = Math.max(BCRIT + Math.sign(x) * x * x * (x > 0 ? BMAX - BCRIT : BCRIT), .02)
    let u = 0, v = 1 / b, dead = 0
    const acc = y => 3 * y * y - y
    for (let i = 0; i < LUT_A; i++) {
      d[j * LUT_A + i] = dead > 0 ? .7 : dead < 0 ? -.2 : clamp(u, -.2, .7)
      for (let s = 0; s < SUB && !dead; s++) { // midpoint-corrected step
        const v1 = v + acc(u) * h / 2, u1 = u + v * h / 2, v2 = v + acc(u1) * h / 2, u2 = u + v1 * h / 2, v3 = v + acc(u2) * h, u3 = u + v2 * h
        const du = (v + 2 * v1 + 2 * v2 + v3) / 6, dv = (acc(u) + 2 * acc(u1) + 2 * acc(u2) + acc(u3)) / 6
        u += du * h; v += dv * h
        if (u > .7) dead = 1
        if (u < -.2) dead = -1
      }
    }
  }
  const t = gl.createTexture()
  gl.bindTexture(gl.TEXTURE_2D, t)
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.R16F, LUT_A, LUT_B, 0, gl.RED, gl.FLOAT, d)
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.texParameteri(gl.TEXTURE_2D, a, b)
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

// ---------------------------------------------------------------- one head
const SIDE = new Uint8Array(POINTS)
for (const i of UPPER) SIDE[i] = 1
for (const i of LOWER) SIDE[i] = 2
function lipShift(x, y, w, k, a, b) { const g = x / (w + y * k), e = Math.max(0, 1 - g * g); return e * e * (3 - 2 * e) * (1 - smooth(a, b, y)) }

function jawShift(x, y, w, R, chin) { const g = x / (w + (R - w) * y / (y + .11)), e = Math.max(0, 1 - g * g); return e * e * 1.12 / (e + .12) * (1 - smooth(chin, chin + .36, y)) }

class Face {
  constructor() { this.raw = new Float32Array(478 * 3); this.pts = new Float32Array(POINTS * 2); this.nrm = new Float32Array(POINTS * 3); this.has = false; this.flip = 0 }

  update(p) {
    const r = this.raw
    r.set(p)
    let xx = r[454 * 3] - r[234 * 3], xy = r[454 * 3 + 1] - r[234 * 3 + 1]
    const yx = r[152 * 3] - r[10 * 3], yy = r[152 * 3 + 1] - r[10 * 3 + 1], yz = r[152 * 3 + 2] - r[10 * 3 + 2], e = Math.sqrt(xx * xx + xy * xy) || 1
    this.S = Math.sqrt(yx * yx + yy * yy + yz * yz) || 1
    this.ex = xx / e; this.ey = xy / e
    this.ox = (r[78 * 3] + r[308 * 3] + r[13 * 3] + r[14 * 3]) / 4
    this.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[13 * 3 + 1] + r[14 * 3 + 1]) / 4
    this.oz = (r[234 * 3 + 2] + r[454 * 3 + 2]) / 2 // the ears: zero height of the head
    this.has = true
  }
  across(i) { return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S }
  down(i) { return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S }

  // mouth corners, the half-width of the face at the mouth and the place of the chin
  measure() {
    this.wl = Math.max(-this.across(78), .02) * 1.03; this.wr = Math.max(this.across(308), .02) * 1.03
    this.yl = this.down(78); this.yr = this.down(308); this.seam = (this.down(13) + this.down(14)) / 2
    let left = .42, right = .42
    for (let i = 0; i < OVAL.length; i++) {
      const a = OVAL[i], b = OVAL[(i + 1) % OVAL.length], ya = this.down(a) - EDGE_Y, yb = this.down(b) - EDGE_Y
      if (ya * yb > 0 || ya === yb) continue
      const x = mix(this.across(a), this.across(b), ya / (ya - yb))
      if (x < 0) left = -x; else right = x
    }
    this.kl = clamp(left * 1.6, this.wl + .02, .75); this.kr = clamp(right * 1.6, this.wr + .02, .75); this.chin = Math.max(this.down(152), .12)
  }

  place(J, U) { // lower lip down, upper lip up
    this.measure()
    for (let i = 0; i < POINTS; i++) {
      const qx = this.across(i), x = Math.abs(qx), right = qx >= 0, w = right ? this.wr : this.wl, t = Math.min(x / w, 1), seam = mix(this.seam, right ? this.yr : this.yl, t * t)
      let y = this.down(i) - seam
      if (SIDE[i] === 1) y = Math.min(y, -.0005)
      if (SIDE[i] === 2) y = Math.max(y, .0005)
      if (y > 0) y += J * jawShift(x, y, w, right ? this.kr : this.kl, this.chin); else y -= U * lipShift(x, -y, w, 1, .02, .15)
      const qy = seam + y
      this.pts[i * 2] = this.ox + (qx * this.ex - qy * this.ey) * this.S; this.pts[i * 2 + 1] = this.oy + (qx * this.ey + qy * this.ex) * this.S
    }
  }

  normals(tri) {
    const n = this.nrm, r = this.raw
    n.fill(0)
    for (let i = 0; i < tri.length; i += 3) {
      const a = tri[i] * 3, b = tri[i + 1] * 3, c = tri[i + 2] * 3
      const ux = r[b] - r[a], uy = r[b + 1] - r[a + 1], uz = r[b + 2] - r[a + 2], vx = r[c] - r[a], vy = r[c + 1] - r[a + 1], vz = r[c + 2] - r[a + 2]
      const x = uy * vz - uz * vy, y = uz * vx - ux * vz, z = ux * vy - uy * vx
      for (const k of [a, b, c]) { n[k] += x; n[k + 1] += y; n[k + 2] += z }
    }
    // the bridge of the nose and the forehead look at the viewer
    if (!this.flip) this.flip = n[6 * 3 + 2] + n[151 * 3 + 2] + n[1 * 3 + 2] + n[4 * 3 + 2] < 0 ? 1 : -1 // z grows away from the viewer, so stored z is turned over
    for (let i = 0; i < POINTS; i++) {
      const x = n[i * 3] * this.flip, y = n[i * 3 + 1] * this.flip, z = n[i * 3 + 2] * this.flip, l = Math.sqrt(x * x + y * y + z * z) || 1
      n[i * 3] = x / l; n[i * 3 + 1] = y / l; n[i * 3 + 2] = -z / l // now z looks at the viewer
    }
  }
}

// ---------------------------------------------------------------- effect
export async function create(gl, W, H, quality = 1) {
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('hole effect: no renderable half-float textures')
  const mesh = (await (await fetch('/data/triangles.json')).json()).flat(2)
  for (const ring of [...EYES, INNER]) for (let i = 1; i < ring.length - 1; i++) mesh.push(ring[0], ring[i], ring[i + 1])
  orient(mesh)
  const faceTri = mesh.length, N = OVAL.length
  const all = mesh.slice() // plus two outer rings
  for (let i = 0; i < N; i++) { const j = (i + 1) % N, a = OVAL[i], b = OVAL[j], c = POINTS + i, d = POINTS + j, e = c + N, f = d + N; all.push(a, b, c, b, d, c, c, d, e, d, f, e) }
  const BODY = POINTS + N * 2, COLS = 6, ROWS = 4 // neck, shoulders, chest: a soft guess, the hair matte finds the real edge inside it
  for (let y = 0; y < ROWS - 1; y++) for (let x = 0; x < COLS - 1; x++) { const a = BODY + y * COLS + x; all.push(a, a + 1, a + COLS, a + 1, a + COLS + 1, a + COLS) }
  const meshTri = new Uint16Array(mesh), ibo = gl.createBuffer()
  gl.bindVertexArray(null); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ibo); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(all), gl.STATIC_DRAW)

  const header = quality < 1 ? HEAD + '#define LIGHT\n' : HEAD
  const pCopy = program(gl, VS_FULL, FS_COPY, header), pGeo = program(gl, VS_GEO, FS_GEO, header), pMask = program(gl, VS_MASK, FS_MASK, header), pEnv = program(gl, VS_FULL, FS_ENV, header)
  const pLight = program(gl, VS_FULL, FS_LIGHT, header), pHole = program(gl, VS_FULL, FS_HOLE, header), pComp = program(gl, VS_COMP, FS_COMP, header), pSpark = program(gl, VS_SPARK, FS_SPARK, header)
  const f16 = gl.RGBA16F, div = quality < 1 ? 6 : 4, q4 = [Math.round(W / div), Math.round(H / div)], long = Math.max(W, H)
  const geo = target(gl, ...q4, [f16], false, true), lightT = target(gl, ...q4, [f16]), mask = target(gl, Math.round(W / 2), Math.round(H / 2), [gl.RGBA8])
  const env = target(gl, Math.round(256 * W / long), Math.round(256 * H / long), [gl.RGBA8, gl.RGBA8], true), HR = quality < 1 ? 384 : 640, holeT = target(gl, HR, HR, [f16], true)
  const noiseT = noiseTexture(gl), rays = rayTable(gl)
  const geoV = stream(gl, BODY + COLS * ROWS, [3, 4], false, ibo), maskV = stream(gl, 800, [2, 2]), sparkV = stream(gl, MAX_SPARK, [4, 4], true), empty = gl.createVertexArray()
  const smp = gl.createSampler()
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)

  const faces = Array.from({length: FACES}, () => new Face())
  // state
  const head = {x: 0, y: 0, S: 0, side: 0, l: 0, r: 0, has: false}
  const spark = new Float32Array(MAX_SPARK * SPARK) // x y vx vy age life radius heat kind
  let sparkN = 0, emitRest = 0, seed = 1
  let main = null, noseX = 0, noseY = 0
  const off = f => Math.abs(f.raw[3] - noseX) + Math.abs(f.raw[4] - noseY)
  const random = () => hash(seed++, 31)
  let blown = 0

  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }
  const tri = () => gl.drawArrays(gl.TRIANGLES, 0, 3)

  function drawGeo(list) {
    out(geo); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LESS)
    gl.useProgram(pGeo.p); gl.uniform2f(pGeo.u.size, W, H)
    for (const f of list) {
      const d = geoV.data, r = f.raw, cx = (r[234 * 3] + r[454 * 3]) / 2, cy = (r[10 * 3 + 1] + r[152 * 3 + 1]) / 2
      for (let i = 0; i < POINTS; i++) { d[i * 7] = f.pts[i * 2]; d[i * 7 + 1] = f.pts[i * 2 + 1]; d[i * 7 + 2] = r[i * 3 + 2] - f.oz; d[i * 7 + 3] = f.nrm[i * 3]; d[i * 7 + 4] = f.nrm[i * 3 + 1]; d[i * 7 + 5] = f.nrm[i * 3 + 2]; d[i * 7 + 6] = 2 }
      for (let i = 0; i < N; i++) {
        const k = OVAL[i], px = f.pts[k * 2], py = f.pts[k * 2 + 1], dx = px - cx, dy = py - cy, l = Math.sqrt(dx * dx + dy * dy) || 1
        const up = -(dx * -f.ey + dy * f.ex) / l // 1 at the top of the head, -1 at the chin
        const w1 = f.S * mix(.03, .19, smooth(-1, -.6, up)), w2 = w1 + f.S * mix(.05, .26, smooth(-1, -.6, up))
        for (let m = 0; m < 2; m++) {
          const o = (POINTS + m * N + i) * 7, w = m ? w2 : w1
          d[o] = px + dx / l * w; d[o + 1] = py + dy / l * w; d[o + 2] = (r[k * 3 + 2] - f.oz) + f.S * (m ? mix(2, .42, smooth(-.35, .1, up)) : .10)
          const nz = m ? .10 : .45; d[o + 3] = dx / l * (1 - nz * .4); d[o + 4] = dy / l * (1 - nz * .4); d[o + 5] = nz; d[o + 6] = m ? 0 : 1
        }
      }
      for (let y = 0; y < ROWS; y++) for (let x = 0; x < COLS; x++) { // gravity is down the picture, so the body does not follow the tilt of the head
        const o = (BODY + y * COLS + x) * 7, sx = x < 3 ? -1 : 1, k = [2, 1, 0][x < 3 ? x : 5 - x], half = BODY_W[y], bx = f.pts[152 * 2] * .6 + cx * .4
        d[o] = bx + sx * f.S * (k === 2 ? half + .22 : k === 1 ? half : half * .4); d[o + 1] = cy + f.S * BODY_Y[y]; d[o + 2] = f.S * .6
        d[o + 3] = sx * (k ? .55 : .15); d[o + 4] = -.45; d[o + 5] = .7; d[o + 6] = k === 2 ? 0 : 1
      }
      geoV.n = BODY + COLS * ROWS; upload(gl, geoV); gl.uniform1f(pGeo.u.depth, 1 / f.S)
      gl.drawElements(gl.TRIANGLES, all.length, gl.UNSIGNED_SHORT, 0)
    }
    gl.disable(gl.DEPTH_TEST)
  }

  const RING = INNER.length * 3, ring = new Float32Array(RING * 2), deep = new Float32Array(RING)
  const curve = (a, b, c, d, u) => .5 * (2 * b + (c - a) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (3 * b - a - 3 * c + d) * u * u * u)
  function vertex(x, y, a, b) { const d = maskV.data, o = maskV.n++ * 4; d[o] = x; d[o + 1] = y; d[o + 2] = a; d[o + 3] = b }
  function drawMask(f, J) {
    out(mask); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT)
    const open = clamp(J * 2.6, 0, 1); maskV.n = 0
    if (open < .02) return
    const n = INNER.length, p = f.pts, soft = 2.5
    for (let i = 0; i < n; i++) {
      const a = INNER[(i + n - 1) % n] * 2, b = INNER[i] * 2, c = INNER[(i + 1) % n] * 2, d = INNER[(i + 2) % n] * 2
      for (let k = 0; k < 3; k++) { const u = k / 3, o = i * 3 + k; ring[o * 2] = curve(p[a], p[b], p[c], p[d], u); ring[o * 2 + 1] = curve(p[a + 1], p[b + 1], p[c + 1], p[d + 1], u); deep[o] = i + u <= 10 ? open * Math.sin(Math.PI * (i + u) / 10) : 0 }
    }
    const cx = (p[13 * 2] + p[14 * 2]) / 2, cy = (p[13 * 2 + 1] + p[14 * 2 + 1]) / 2
    for (let i = 0; i < RING; i++) {
      const j = (i + 1) % RING, h = (i + RING - 1) % RING, l = (i + 2) % RING, ax = ring[i * 2], ay = ring[i * 2 + 1], bx = ring[j * 2], by = ring[j * 2 + 1]
      vertex(cx, cy, open, open * .5); vertex(ax, ay, open, deep[i]); vertex(bx, by, open, deep[j])
      let tx = bx - ring[h * 2], ty = by - ring[h * 2 + 1], tl = Math.sqrt(tx * tx + ty * ty) || 1
      const ux = ax + ty / tl * soft, uy = ay - tx / tl * soft
      tx = ring[l * 2] - ax; ty = ring[l * 2 + 1] - ay; tl = Math.sqrt(tx * tx + ty * ty) || 1
      const vx = bx + ty / tl * soft, vy = by - tx / tl * soft
      vertex(ax, ay, open, deep[i]); vertex(bx, by, open, deep[j]); vertex(ux, uy, 0, 0); vertex(ux, uy, 0, 0); vertex(bx, by, open, deep[j]); vertex(vx, vy, 0, 0)
    }
    gl.enable(gl.BLEND); gl.blendEquation(gl.MAX); gl.blendFunc(gl.ONE, gl.ONE)
    gl.useProgram(pMask.p); gl.uniform2f(pMask.u.size, W, H); upload(gl, maskV); gl.drawArrays(gl.TRIANGLES, 0, maskV.n)
    gl.blendEquation(gl.FUNC_ADD); gl.disable(gl.BLEND)
  }

  // where the hole is, pixels
  const hole = {x: 0, y: 0, M: 1}
  function follow(f, t, dt) {
    const r = f.raw
    let l = 1e9, rr = -1e9
    for (const i of OVAL) { l = Math.min(l, r[i * 3]); rr = Math.max(rr, r[i * 3]) }
    const cy = (r[10 * 3 + 1] + r[152 * 3 + 1]) / 2
    if (!head.has) { head.has = true; head.x = f.ox; head.y = cy; head.S = f.S; head.l = l; head.r = rr; head.side = W - rr > l ? 1 : -1 } // the side with more room
    const k = 1 - Math.exp(-dt * 5)
    head.x += (f.ox - head.x) * k; head.y += (cy - head.y) * k; head.S += (f.S - head.S) * k; head.l += (l - head.l) * k; head.r += (rr - head.r) * k
    const S = head.S, side = head.side, mn = Math.min(W, H), edge = side > 0 ? head.r : head.l, wall = side > 0 ? W : 0, room = Math.abs(wall - edge)
    // size: the shadow is about a third of the face when near, less when there is little room
    const tight = 1 - smooth(.35, .75, room / S); hole.tight = tight
    const M1 = clamp(Math.min(S * .040, (room + .10 * S) / 25), mn * mix(.0125, .0200, tight), mn * .025), M0 = M1 * .48
    const R = 13 * M1
    let nx = edge + side * (.10 * S + R), ny = head.y + S * mix(.02, -.13, tight)
    const keep = R * mix(.62, .92, smooth(1.2, 2, room / R)) // in a tight frame a part of the disc is cut off
    nx = side > 0 ? Math.min(nx, W - keep) : Math.max(nx, keep)
    ny = clamp(ny, R * 1.1, H - R * 1.4)
    let fx = edge + side * Math.max(.34 * S, room * .62), fy = head.y - S * mix(.62, .56, tight)
    fx = side > 0 ? Math.min(fx, W - mn * .17) : Math.max(fx, mn * .17); fy = clamp(fy, mn * .20, H * .7)
    const e = near(t), z = 1 / mix(1 / M0, 1 / M1, e) // perspective: grows faster when it is close
    const m = (z - M0) / (M1 - M0), arc = Math.sin(Math.PI * m)
    hole.M = z
    hole.x = mix(fx, nx, m) + side * arc * S * .07 + Math.sin(t * 2.1) * S * .006
    hole.y = mix(fy, ny, m) - arc * S * .05 + Math.sin(t * 2.9 + 1) * S * .008
    hole.space = Math.min(Math.abs(hole.x - edge), Math.abs(wall - hole.x)) // a wider lens would show the head on the other side of the hole
    // it feels the mouth: pulls back, then loses
    const tug = bump(t, 2.80, 2.96, 3.0, 3.14)
    const dx = hole.x - f.ox, dy = hole.y - f.oy, d = Math.sqrt(dx * dx + dy * dy) || 1
    hole.x += dx / d * S * .055 * tug + tug * Math.sin(t * 60) * S * .004; hole.y += dy / d * S * .055 * tug
  }

  // ---------- sparks: around the disc, into the mouth, out with the burp
  function addSpark(x, y, vx, vy, life, radius, heat, kind) {
    if (sparkN >= MAX_SPARK) return
    const o = sparkN++ * SPARK
    spark[o] = x; spark[o + 1] = y; spark[o + 2] = vx; spark[o + 3] = vy; spark[o + 4] = 0; spark[o + 5] = life; spark[o + 6] = radius; spark[o + 7] = heat; spark[o + 8] = kind
  }
  function stepSparks(t, dt, f, mx, my) {
    const S = f.S
    // the burp throws embers for a tenth of a second, from inside the mouth
    const want = 190 * smooth(T_BURP - .01, T_BURP + .16, t)
    while (blown < want) {
      blown++
      const a = random() * 6.283, d = .35 + .65 * random(), sp = S * (2.2 + 8 * random() * random()), lx = Math.cos(a) * d, ly = Math.sin(a) * d * .7 + .10
      addSpark(mx + lx * S * .045, my + ly * S * .035, lx * sp, ly * sp - S * .1, .16 + .55 * random() * random(), S * (.0018 + .0058 * random() * random()), .25 + .75 * random(), 2)
    }
    const rate = 70 * bump(t, .9, 1.6, 3.0, 3.35); emitRest += rate * dt
    while (emitRest > 1) {
      emitRest -= 1
      const a = random() * 6.283, r = hole.M * (13 + 9 * random()), x = Math.cos(a), y = Math.sin(a) * .55, v = hole.M * 34
      addSpark(hole.x + x * r, hole.y + y * r, y * v * 1.4, -x * v, .5 + .5 * random(), Math.max(1.1, S * (.0012 + .0018 * random())), .2 + .7 * random(), 1)
    }
    const E = swallow(t)
    for (let i = 0; i < sparkN; i++) {
      const o = i * SPARK
      let ax = 0, ay = 0
      if (spark[o + 8] === 1) {
        const e = E > .02, gx = e ? mx : hole.x, gy = e ? my : hole.y, dx = gx - spark[o], dy = gy - spark[o + 1], d2 = dx * dx + dy * dy, d = Math.sqrt(d2) + 1, g = e ? S * 26 : hole.M * hole.M * 2600 / d * 5 / hole.M
        ax = dx / d * g; ay = dy / d * g
        if (d < (e ? S * .035 : hole.M * 5)) spark[o + 4] = 9
        if (e) { spark[o + 2] *= Math.exp(-dt * 5); spark[o + 3] *= Math.exp(-dt * 5) }
      } else { ay = S * 1.1; const k = Math.exp(-dt * 4.2); spark[o + 2] *= k; spark[o + 3] *= k }
      spark[o + 2] += ax * dt; spark[o + 3] += ay * dt; spark[o] += spark[o + 2] * dt; spark[o + 1] += spark[o + 3] * dt; spark[o + 4] += dt
    }
    let n = 0
    for (let i = 0; i < sparkN; i++) if (spark[i * SPARK + 4] < spark[i * SPARK + 5]) { if (n !== i) spark.copyWithin(n * SPARK, i * SPARK, (i + 1) * SPARK); n++ }
    sparkN = n
  }

  const eyeU = new Float32Array(8), cheekU = new Float32Array(8)
  function draw({camera, faces: list, time: t, dt, target: framebuffer = null}) {
    dt = clamp(dt, .001, .1)
    const plain = () => { gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pCopy); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); tri(); gl.bindSampler(0, null); gl.bindVertexArray(null) }
    const live = []
    for (let i = 0; i < Math.min(list.length, FACES); i++) { faces[i].update(list[i]); live.push(faces[i]) }
    if (!live.length && main) live.push(main) // lost: the head stays where it was
    if (!live.length || t >= LENGTH) return plain()
    // the hole stays with the face it has chosen: the biggest one at the start
    const f = live.reduce((a, b) => (main ? off(b) < off(a) : b.S > a.S) ? b : a)
    main = f; noseX = f.raw[3]; noseY = f.raw[4]
    const S = f.S, gap = Math.hypot(f.raw[13 * 3] - f.raw[14 * 3], f.raw[13 * 3 + 1] - f.raw[14 * 3 + 1]) / S
    const J = JAW * jaw(t) * mix(1, .30, smooth(.015, .10, gap)) // an open mouth needs less help
    const shut = gap / 2 * .96 * bump(t, T_SHUT - .10, T_SHUT + .02, T_BURP - .04, T_BURP + .02) // and has to be closed for the pause
    const U = J * .28 - shut, JL = J - shut
    for (const g of live) { g.place(g === f ? JL : 0, g === f ? U : 0); g.normals(meshTri) }
    follow(f, t, dt)
    const mx = (f.pts[13 * 2] + f.pts[14 * 2]) / 2, my = (f.pts[13 * 2 + 1] + f.pts[14 * 2 + 1]) / 2
    stepSparks(t, dt, f, mx, my)

    const E = swallow(t), M = hole.M, born = birth(t), alive = t < T_SHUT ? 1 : 0, flick = .84 + .32 * noise1(t * 9) * noise1(t * 23 + 40)
    const on = smooth(T_BITE - .04, T_BITE + .16, t) * alive
    let ax = hole.x - mx, ay = hole.y - my; const len = Math.sqrt(ax * ax + ay * ay) || 1; ax /= len; ay /= len
    const rho = 14 * M / len, stretch = mix(1, clamp(rho * .62, .09, .30), smooth(0, .40, E)), tc = mix(1, -rho, smooth(.12, 1.02, E) ** 1.45)
    // where the middle of the hole is seen now: the lamp goes there too
    const mid = clamp(tc, 0, 1), lampX = mix(hole.x, mx + ax * len * mid, on), lampY = mix(hole.y, my + ay * len * mid, on)
    const fire = ignite(t), power = fire * flick * (.10 + .90 * near(t)) * smooth(0, .35, M / (S * .04)) * alive * (1 - .55 * smooth(.6, 1, E))

    const flash = bump(t, T_BURP - .02, T_BURP + .04, T_BURP + .07, T_BURP + .42) * (.85 + .3 * noise1(t * 31))
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.disable(gl.SCISSOR_TEST); gl.disable(gl.CULL_FACE); gl.colorMask(true, true, true, true); gl.depthMask(true)
    for (let i = 0; i < 9; i++) gl.bindSampler(i, null)
    drawGeo(live)
    drawMask(f, jaw(t))

    out(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); bind(1, geo.tex[0], pEnv.u.geo); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); tri(); gl.bindSampler(0, null)
    for (const x of env.tex) { bind(0, x); gl.generateMipmap(gl.TEXTURE_2D) }

    out(lightT); full(pLight); bind(0, geo.tex[0], pLight.u.geo); gl.uniform2f(pLight.u.size, W, H); gl.uniform1f(pLight.u.S, S); gl.uniform1f(pLight.u.dark, 1 - .75 * on)
    if (alive) gl.uniform3f(pLight.u.lamp, lampX, lampY, S * mix(-.2, .46, smooth(1.0, 2.7, t)) + S * .25 * on); else gl.uniform3f(pLight.u.lamp, mx, my + S * .02, S * .72); tri()

    if (alive) {
      const roll = -.36 * head.side + .10 * Math.sin(t * 1.3), rise = .27 + .05 * Math.sin(t * 1.7)
      out(holeT); full(pHole); bind(0, rays, pHole.u.rays); bind(1, noiseT, pHole.u.noiseT)
      gl.uniform1f(pHole.u.time, t); gl.uniform1f(pHole.u.fire, fire); gl.uniform1f(pHole.u.bmax, BMAX); gl.uniform4f(pHole.u.pose, Math.cos(roll), Math.sin(roll), Math.cos(rise), Math.sin(rise)); tri()
      bind(0, holeT.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)
    }

    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H)
    full(pComp); const u = pComp.u
    bind(0, camera, u.cam); gl.bindSampler(0, smp); bind(1, env.tex[0], u.env); bind(2, env.tex[1], u.plate); bind(3, geo.tex[0], u.geo); bind(4, lightT.tex[0], u.light); bind(5, mask.tex[0], u.mask); bind(6, holeT.tex[0], u.hole); bind(7, noiseT, u.noiseT)
    gl.uniform2f(u.size, W, H)
    gl.uniform4f(u.mO, f.ox, f.oy, S, f.seam); gl.uniform4f(u.mA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.mJ, JL, U, f.yl, f.yr); gl.uniform4f(u.mK, f.kl, f.kr, f.chin, gap / 2)
    const p = puffed(t), roll2 = Math.sin((t - T_SHUT) * 13 + 1.2) * .38 * bump(t, T_SHUT + .08, T_SHUT + .2, T_BURP - .2, T_BURP - .08) // the lunch rolls from cheek to cheek
    for (let i = 0; i < 2; i++) {
      let x = 0, y = 0
      for (const k of CHEEK[i]) { x += f.raw[k * 3] / 3; y += f.raw[k * 3 + 1] / 3 }
      cheekU[i * 4] = x; cheekU[i * 4 + 1] = y; cheekU[i * 4 + 2] = S * .155; cheekU[i * 4 + 3] = .50 * p * (1 + (i ? 1 : -1) * roll2)
      const e = IRIS[i], ir = Math.abs(f.raw[e[1] * 3] - f.raw[e[2] * 3]) / 2 + 1, gap = Math.abs(f.raw[e[3] * 3 + 1] - f.raw[e[4] * 3 + 1])
      eyeU[i * 4] = f.raw[e[0] * 3]; eyeU[i * 4 + 1] = f.raw[e[0] * 3 + 1]; eyeU[i * 4 + 2] = ir; eyeU[i * 4 + 3] = smooth(.45, 1.0, gap / ir)
    }
    gl.uniform4fv(u.bl, cheekU); gl.uniform4fv(u.eye, eyeU)
    gl.uniform4f(u.puff, clamp(p, 0, 1.2) * (.72 + .28 * Math.sin(t * 19)), .13 * bump(t, T_SHUT, T_SHUT + .1, T_BURP + .05, T_BURP + .3), 0, t)
    gl.uniform4f(u.hC, alive ? hole.x : mx, alive ? hole.y : my, Math.max(M * mix(.05, 1, born), .5), Math.max(Math.min(12.5 * M * (1 + .45 * (1 - near(t))), Math.max(6.5 * M, .9 * hole.space)) * born * (1 - smooth(.0, .75, E)) * alive, .01))
    gl.uniform4f(u.hS, 1.5 * smooth(.5, 2.8, t) * (1 - smooth(.5, 1, E)) * alive * head.side, alive ? power : .8 * flash, Math.max(hole.tight, smooth(1.35, 1.75, t)), .84 * smooth(.1, 1.3, t) * (1 - smooth(.75, 1, E)) * alive)
    gl.uniform4f(u.tA, ax, ay, len, .10 * head.side * (ax * head.side > 0 ? 1 : -1)); gl.uniform4f(u.tB, tc, stretch, on, Math.max(f.wl + f.wr, .05) * .34 * S / (12 * M))
    const b = clamp((t - T_BURP) / .68, 0, 1), far = Math.max(Math.hypot(mx, my), Math.hypot(W - mx, my), Math.hypot(mx, H - my), Math.hypot(W - mx, H - my))
    gl.uniform4f(u.wave, mx, my, t < T_BURP ? -999 :  far * 1.12 * (1 - (1 - b) ** 1.7), t < T_BURP || b >= 1 ? 0 : Math.min(W, H) * .040 * smooth(.02, .22, b) * (1 - smooth(.55, 1, b)))
    gl.uniform4f(u.look, t < T_BURP ? 1 : 1 - smooth(0, .35, b), 1.15 * smooth(.15, .6, E) * alive + .6 * bump(t, T_BURP - .03, T_BURP + .04, T_BURP + .08, T_BURP + .34), .55 * smooth(.7, 1, E) * (1 - smooth(.45, .9, b)), alive)
    gl.uniform1f(u.amount, 1); gl.uniform2f(u.O2, (f.raw[234 * 3] + f.raw[454 * 3]) / 2, head.side)
    gl.uniform4f(u.lip, mx, my, Math.max((f.wl + f.wr) / 2, .04) * S, 0)
    const ro = .5 + .5 * Math.sin((t - T_SHUT) * 13 + 1.2)
    gl.uniform4f(u.ball, mix(cheekU[0], cheekU[4], ro), mix(cheekU[1], cheekU[5], ro) + Math.sin(Math.PI * ro) * S * .03, .17, 0)
    tri()

    if (sparkN) {
      const d = sparkV.data
      for (let i = 0; i < sparkN; i++) {
        const o = i * SPARK, q = i * 8, a = spark[o + 4], l = spark[o + 5], v = 1 / 24 * .30
        d[q] = spark[o] - spark[o + 2] * v; d[q + 1] = spark[o + 1] - spark[o + 3] * v; d[q + 2] = spark[o + 2] * v; d[q + 3] = spark[o + 3] * v
        d[q + 4] = spark[o + 6]; d[q + 5] = smooth(0, .08, a) * (1 - smooth(l * .5, l, a)) * (.5 + .6 * hash(i, Math.floor(t * 24 + 1e-4))); d[q + 6] = spark[o + 7] * (1 - a / l * .6); d[q + 7] = 0
      }
      sparkV.n = sparkN; gl.useProgram(pSpark.p); gl.uniform2f(pSpark.u.size, W, H); upload(gl, sparkV)
      gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_COLOR); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, sparkN); gl.disable(gl.BLEND)
    }
    gl.bindSampler(0, null); gl.bindVertexArray(null)
  }
  // the same show again, from the start
  function restart() { head.has = false; main = null; sparkN = blown = emitRest = 0; seed = 1 }
  return {draw, restart}
}
