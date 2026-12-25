// "Slapped with a fish" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// CPU: face frame, time ramp (hit-stop, slow motion, normal speed), the pose of the fish (a bending centre line), ballistic water and scales, all closed-form.
// GPU: small blurred camera (environment) -> jelly field on a grid (forward warp, half the work is in the vertex shader) -> fish mesh (4x MSAA)
//      -> water as merged blobs, half size -> one full-size composite -> flying scales.
// Units: canvas pixels, y down. q - face units (1 = S, landmark 10 to 152), origin in the middle of the face, x points AWAY from the hit (mirrored), y down, z to the viewer.

const POINTS = 468
const T1 = .50, STOP1 = .084, SLOW = .125, RAMP0 = 1.96, RAMP1 = 2.42 // first slap: impact, hit-stop, speed of the slow motion, return to normal speed
const T2 = 3.10, STOP2 = .042, STICK = .98                                        // second slap
const SWITCH = 2.84                                                   // from here the second slap owns the face
const T_END = 5.0
const LENGTH = 1.02            // fish, face heights
const LENS = 3.0               // distance to the camera, face heights
const NODES = 33, X0 = -.24, X1 = .84 // centre line of the fish, tail fin to lips
const FISH = .75, FIELD = .25, WATER = .5 // buffers relative to the canvas
const GX = 72, GY = 88         // grid of the jelly field
const FINGERS = 58, BEADS = 2, SPIT = 9, FLAKES = 12, RIM = 26
const MAX_BLOBS = 460
const GRAV = 40                // face heights / s2

const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }

// ---------------------------------------------------------------- time
// physical seconds since the impact; negative before it
function since(t) {
  if (t >= SWITCH) { const d = t - T2; return d < 0 ? d : d < STOP2 ? d * .02 : d - STOP2 * .98 }
  const d = t - T1
  if (d < 0) return d
  if (d < STOP1) return d * .02
  const a = t - T1 - STOP1, x = clamp((t - RAMP0) / (RAMP1 - RAMP0), 0, 1), w = RAMP1 - RAMP0
  return STOP1 * .02 + a * SLOW + (1 - SLOW) * (w * (x * x * x - x * x * x * x / 2) + Math.max(0, t - RAMP1))
}

// ---------------------------------------------------------------- shaders
const HEAD = '#version 300 es\nprecision highp float; precision highp sampler2D;\n'
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `

const NOISE = `
vec2 h2(vec2 p){ p=fract(p*vec2(.1031,.1030)); p+=dot(p,p.yx+33.33); return fract(vec2((p.x+p.y)*p.y,(p.x*2.+p.y)*p.x)); }
float vn(vec2 p){ vec2 i=floor(p), f=p-i; f=f*f*(3.-2.*f); return mix(mix(h2(i).x,h2(i+vec2(1,0)).x,f.x),mix(h2(i+vec2(0,1)).x,h2(i+vec2(1,1)).x,f.x),f.y); }
`
// skin of the fish, baked once. x: 0..1 along the body, y: 0 back .. 1 belly
// A: colour, a - how silvery; B: slopes, hollow, wet film
const FS_SKIN = NOISE + `in vec2 uv; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
const float GILL=.700;
float gill(vec2 p){ return GILL-.030-.085*pow(abs(p.y-.52)*2.,2.2); }     // rear edge of the gill cover
vec4 scale(vec2 p){ // height, edge line, two random numbers
  vec2 cell=vec2(.0300,.0880); float best=-1.; vec4 r=vec4(0); float c0=floor(p.x/cell.x);
  for(int i=3;i>=-1;i--){ float c=c0+float(i), x=c*cell.x, sh=.5*mod(c,2.);
    for(int j=-1;j<=1;j++){ float k=floor(p.y/cell.y-sh+.5)+float(j), y=(k+sh)*cell.y; vec2 d=(p-vec2(x,y))/(cell*vec2(1.55,.66)); d.x=-d.x; // d.x>0: towards the tail
      float rr=length(vec2(d.x>0.?d.x:d.x*.6,d.y)); if(best<0. && rr<1. && d.x>-.75){ best=1.; vec2 q=h2(vec2(c,k)+7.); r=vec4(.55*d.x-.35*d.y*d.y+.4, smoothstep(.70,.98,rr), q); } } }
  return r; }
float H(vec2 p){ float g=gill(p), body=smoothstep(g+.006,g-.010,p.x), h=0.; vec4 s=scale(p);
  h+=body*smoothstep(.04,.14,p.y)*(s.x*.0075+(s.z-.5)*.004*0.);
  float d=p.x-g; h+=.012*smoothstep(-.012,.004,d)*(1.-smoothstep(.0,.09,d)*.5);                       // the cover stands over the shoulder
  float pre=.815-.05*pow(abs(p.y-.55)*2.,2.); h+=.005*smoothstep(-.006,.004,p.x-pre)*step(.28,p.y);     // cheek plate
  h+=.0030*vn(p*vec2(26.,9.))*(1.-body); return h; }
void main(){
  vec2 p=uv; vec2 e=vec2(.0010,.0030); float h=H(p); vec2 g=vec2(H(p+vec2(e.x,0))-H(p-vec2(e.x,0)), H(p+vec2(0,e.y))-H(p-vec2(0,e.y)))/(2.*e)*vec2(1.,.40);
  float gl=gill(p), body=smoothstep(gl+.004,gl-.008,p.x)*smoothstep(.03,.12,p.y); vec4 s=scale(p);
  g+=body*(s.zw-.5)*.34;                                                                                // every scale lies a little differently
  float n1=vn(p*vec2(16.,7.)), n2=vn(p*vec2(70.,24.)+9.);
  float back=1.-smoothstep(.16+.07*n1,.42+.08*n1,p.y), belly=smoothstep(.70,.92,p.y+.05*n1);
  vec3 c=mix(vec3(.50,.55,.56),vec3(.028,.075,.085),back); c=mix(c,vec3(.84,.80,.74),belly);
  c=mix(c,vec3(.46,.40,.28),(1.-belly)*(1.-back)*.35*smoothstep(gl,gl+.1,p.x));                          // olive head
  c*=1.-body*s.y*mix(.55,.30,belly); c*=mix(1.,.80+.4*s.z,body*.8);
  c*=1.-back*.55*smoothstep(.55,.75,n2);                                                                  // speckles
  float ll=.40+.07*smoothstep(.62,.35,p.x); c*=1.-.45*body*exp(-pow((p.y-ll)/.010,2.))*step(.4,fract(p.x/.030)); // lateral line
  float slit=exp(-pow((p.x-gl+.006)/.0065,2.))*smoothstep(.05,.2,p.y); c=mix(c,vec3(.22,.035,.03),slit*.85);
  float blush=exp(-pow((p.x-gl-.045)/.045,2.)-pow((p.y-.62)/.20,2.)); c=mix(c,vec3(.80,.36,.30),blush*.40);
  float lip=smoothstep(.955,.985,p.x); c=mix(c,vec3(.74,.42,.36),lip*.8);
  float nos=exp(-dot((p-vec2(.93,.20))/vec2(.008,.03),(p-vec2(.93,.20))/vec2(.008,.03))); c*=1.-.8*nos;
  float silver=(1.-back*.75)*mix(.75,1.,body)*(1.-lip)*(1.-belly*.45)*(1.-slit);
  A=vec4(sqrt(c),silver); B=vec4(g*.5+.5, clamp(1.-body*s.y*.6-slit*.8,0.,1.), 1.); } `

// light of the scene, taken from the camera frame: colour and side of the key from the brighter cheek
const SCENE = `
uniform sampler2D env; uniform vec4 cheeks;
vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec3 envAt(vec2 u,float l){ return lin(textureLod(env, clamp(u,.01,.99), l).rgb); }
void scene(out vec4 key, out vec3 amb){
  vec3 a=textureLod(env,cheeks.xy,2.).rgb, b=textureLod(env,cheeks.zw,2.).rgb; float la=dot(a,vec3(.3,.6,.1)), lb=dot(b,vec3(.3,.6,.1)), m=max(la,lb), side=clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.);
  amb=lin(textureLod(env,vec2(.5,.6),7.).rgb); vec3 c=mix(amb,max(a*a,b*b)/vec3(1.,.78,.66),.5); c/=max(max(c.r,c.g),max(c.b,.02));
  key=vec4(mix(vec3(1),c,.75)*clamp(m*m*2.2+.22,.24,.92), side); }
vec3 keyDir(float side){ return normalize(vec3(side*.75,-.66,.60)); }
`
// ---------- the fish. a: rest place (along, to the back, to the viewer's flank), n: normal, b: how it moves with the morph number i.x
const VS_FISH = SCENE + `layout(location=0) in vec3 a; layout(location=1) in vec3 n; layout(location=2) in vec3 b; layout(location=3) in vec2 t; layout(location=4) in vec2 i;
uniform vec3 C[${NODES}], U[${NODES}], N[${NODES}]; uniform vec4 morph, face, place, squash; uniform vec2 ax; // morph: -, mouth, fins, eye; face: O S mirror; place: size.xy - flutter; squash: height, width, ripple phase, ripple
out vec3 vn, vt, vb, vp, vl; out vec2 uv; flat out float kind; flat out vec4 key; flat out vec3 amb;
vec3 turn(vec3 v){ v.x*=face.w; return vec3(ax*v.x+vec2(-ax.y,ax.x)*v.y, v.z); }
void main(){
  vec3 p=a+b*morph[int(i.x)]; float s=clamp((p.x-(${X0}))/(${X1 - X0})*${NODES - 1}.,0.,${NODES - 1.001}); int k=int(s); float f=s-float(k);
  vec3 c=mix(C[k],C[k+1],f), u=normalize(mix(U[k],U[k+1],f)), w=normalize(mix(N[k],N[k+1],f)), d=cross(u,w);
  c+=(C[k+1]-C[k])*(s-floor(s)-f);
  float jig=1.+squash.w*sin(p.x*30.-squash.z)*smoothstep(.72,.60,p.x), fl=place.w*sin(p.x*22.+place.z)*smoothstep(.12,-.2,p.x)*.03;
  vec3 q=c+${LENGTH}*(u*p.y*squash.x*jig+w*(p.z*squash.y*(2.-jig)+fl));
  vn=turn(normalize(d*n.x*0.+d*n.x+u*n.y/squash.x+w*n.z/squash.y)); vt=turn(d); vb=cross(vn,vt); vl=n; uv=t; kind=i.y; vp=vec3(0,0,0);
  float z=${LENS.toFixed(1)}/(${LENS.toFixed(1)}-q.z); vec3 g=turn(q); vec2 P=face.xy+g.xy*face.z*z; vp=vec3(g.xy*z,q.z);
  scene(key,amb); gl_Position=vec4(P.x/place.x*2.-1.,1.-P.y/place.y*2.,-q.z*.25,1); } `
const FS_FISH = SCENE + `in vec3 vn, vt, vb, vp, vl; in vec2 uv; flat in float kind; flat in vec4 key; flat in vec3 amb; uniform sampler2D skinA, skinB; uniform vec4 gaze; uniform vec4 face, place; uniform vec2 toFace; out vec4 o; // gaze: along, up, pupil, dim
vec3 mirror(vec3 R,float l){ vec3 e=envAt(vec2(.5)+vec2(R.x,-R.y)*vec2(.46,.44),l); float m=lum(e); return e*(1.+3.*m); }
void main(){
  vec3 K=keyDir(key.w), n=normalize(vn), V=vec3(0,0,1); vec3 alb, F0; float a=1., gloss=1., cav=1., thin=0.;
  float slat=sin(uv.y*90.);
  if(kind<.5){ vec4 A=texture(skinA,uv), B=texture(skinB,uv); alb=lin(A.rgb); vec2 g=(B.xy-.5)*2.; n=normalize(n-normalize(vt)*g.x*.95+normalize(vb)*g.y*.95*-1.); cav=B.z; F0=mix(vec3(.045),vec3(.62,.66,.68),A.a*.80); }
  else if(kind<1.5){ alb=vec3(.30,.05,.045)*mix(.12,1.,uv.y); F0=vec3(.03); cav=uv.y; }
  else if(kind<2.5){ // eye
    vec2 d=vl.xy-gaze.xy*max(vl.z,0.); float r=length(d), w=fwidth(r)+.02; float pu=gaze.z; alb=vec3(.86,.84,.78);
    alb=mix(alb,mix(vec3(.75,.42,.05),vec3(.30,.13,.02),smoothstep(pu,pu*1.75,r)),smoothstep(pu*1.9+w,pu*1.9-w,r)); alb=mix(alb,vec3(.004),smoothstep(pu+w,pu-w,r)); alb*=mix(.10,1.,smoothstep(.12,.42,vl.z)); F0=vec3(.05); }
  else { // fin: rays and a thin skin between them
    vec3 q=cross(dFdx(vp),dFdy(vp)); n=normalize(q); if(n.z<0.) n=-n; float ray=.5+.5*sin(uv.x*6.2832), x=uv.y; n=normalize(n+vec3(.0,.0,.0)+normalize(vt)*cos(uv.x*6.2832)*.35);
    alb=mix(vec3(.62,.115,.05),vec3(.40,.16,.10),x)*mix(.62,1.1,ray)*mix(vec3(.45,.5,.5),vec3(1),smoothstep(.0,.35,x)); float rag=.93-.10*(1.-ray)-.05*fract(sin(floor(uv.x)*12.9)*43758.5);
    a=smoothstep(rag+.02,rag-.03,x)*mix(.94,mix(.58,.90,ray),smoothstep(.1,.7,x)); F0=vec3(.05); thin=1.-.5*ray; }
  float nl=dot(n,K), nv=max(n.z,0.), dif=max((nl+.22)/1.22,0.); vec3 R=reflect(-V,n);
  vec3 A0=envAt(vec2(.5)+vec2(n.x,-n.y)*.40,5.5); A0=mix(A0,amb,.4)*(1.05-.35*n.y);
  float shade=1.; vec2 tf=vp.xy-toFace; shade=mix(1.,.45,smoothstep(.45,-.35,dot(vec3(n.xy,n.z),normalize(vec3(-toFace*1.2,.55)))));  // the side that lies on the face gets no light
  vec3 c=alb*(A0*1.25+key.rgb*dif*1.05)*cav*shade;
  c+=alb*thin*(envAt(gl_FragCoord.xy/place.xy/${FISH},4.)*.85+key.rgb*.25*max(-nl,0.));                  // light through the fins
  vec3 F=F0+(1.-F0)*pow(1.-nv,5.)*.75; float s=max(dot(R,K),0.);
  vec3 sp=mirror(R,2.6)*.75+mirror(R,4.6)*.45;
  sp+=key.rgb*(1.9*smoothstep(.935,.985,s)+.55*pow(s,7.)); { vec3 K2=normalize(vec3(-sign(face.w)*.62,-.62,.50)); float s2=max(dot(R,K2),0.); sp+=mix(key.rgb,vec3(lum(key.rgb)),.4)*(1.15*smoothstep(.86,.99,s2)+.35*pow(s2,6.))*(kind>1.5?.2:1.); } // the sky along the wet back
                                                 // a lamp with an edge and its glow: a wet body
  if(kind>.5&&kind<1.5) sp*=.35*uv.y; if(kind>2.5) sp*=.6; if(kind>1.5&&kind<2.5){ F=max(F,vec3(.06))*.6; }
  if(kind<.5){ float ir=n.x*2.5+n.y*3.; F*=1.+.16*vec3(sin(ir),sin(ir+2.1),sin(ir+4.2)); sp+=key.rgb*5.*pow(s,90.)*.35; }
  c+=sp*F*mix(cav,1.,.4)*mix(shade,1.,.35);
  float ws=pow(max(dot(normalize(vn),normalize(K+V)),0.),220.); c+=key.rgb*ws*.55*step(kind,.5);          // film of water over the scales
  c*=1.-.50*smoothstep(.12,.5,lum(amb)); { float day=smoothstep(.06,.34,lum(amb)); float L=lum(c); c*=mix(1.,clamp(.38+1.55*L,.38,1.12),day*.75); c*=1.-day*.45*pow(1.-nv,2.5)*step(kind,2.5); } c=c/(1.+max(lum(c)-.45,0.)*.75); o=vec4(min(c,vec3(1))*a,a); } `
const FS_PRINT = `in vec3 vn, vt, vb, vp, vl; in vec2 uv; flat in float kind; flat in vec4 key; flat in vec3 amb; uniform sampler2D skinB; out vec4 o;
void main(){ float v=1.; if(kind<.5) v=.55+.45*smoothstep(.55,.95,texture(skinB,uv).z); else if(kind<1.5) v=.2; else if(kind<2.5) v=length(vl.xy)<.5?1.:.0; else v=.62+.38*sin(uv.x*6.2832); o=vec4(v,0,0,1); } `

// ---------- jelly. A forward warp: every grid point knows where it goes and carries the place it came from.
const JELLY = `
uniform vec4 face, stage; uniform vec2 ax, size; uniform vec2 pt[8]; uniform vec4 fishA; uniform float drag; // stage: time since the hit, its last shutter, contact, strength; pt: near cheek, far cheek, mouth, nose, chin, near eye, far eye, brow; fishA: contact segment
float G(vec2 d,vec2 r){ d/=r; return exp(-dot(d,d)); }
float osc(float s,float w,float k){ return s>0.?exp(-k*s)*sin(w*s):0.; }
vec3 jelly(vec2 q,float T){
  vec3 D=vec3(0); if(T<=0.) return D; float amp=stage.w;
  vec2 h=(q-vec2(0,-.10))/vec2(.60,.78); float head=1.-smoothstep(.80,1.75,length(h)), low=1.-smoothstep(.42,.95,q.y); head*=mix(.35,1.,low);
  // the skull goes first and is heavy
  float kn=osc(T,15.,6.)*.150, ro=osc(T-.006,14.,6.)*.17; vec2 pv=q-vec2(0,.80); D.xy+=head*(vec2(kn,0)+ro*vec2(-pv.y,pv.x)*.55);
  // soft parts follow, each with its own weight and lateness
  float lag=max(q.x-pt[0].x,0.)/13.+.006*smoothstep(.0,.2,q.y-pt[2].y);
  float lips=G(q-pt[2],vec2(.215,.125)), cn=G(q-pt[0]-vec2(.02,.03),vec2(.17,.20)), cf=G(q-pt[1]-vec2(-.02,.06),vec2(.17,.21)), nose=G(q-pt[3],vec2(.085,.10)), chin=G(q-pt[4]+vec2(0,.03),vec2(.24,.10)), brow=G(q-pt[7],vec2(.34,.12));
  float s=T-lag, skin=1.-smoothstep(.62,1.15,length((q-vec2(0,.02))/vec2(.56,.62)));
  float a=.040*skin+.185*lips+.050*cn+.100*cf+.085*nose+.070*chin+.015*brow;
  D.x+=a*osc(s,mix(24.,19.,lips),4.6)*1.25;
  D.y+=(.055*cf+.050*lips*sign(q.y-pt[2].y)*0.+.045*chin)*osc(s-.02,27.,5.)-.035*lips*osc(s,17.,5.);
  // short waves that run through the skin
  float r=length((q-pt[0])*vec2(1.,.75)), s2=T-r/4.6, env=smoothstep(0.,.03,s2)*exp(-max(s2,0.)*17.)*exp(-T*3.5)*skin; float ph=s2*150.;
  env*=smoothstep(-.44,-.16,q.y); D.z+=.034*env*sin(ph); D.x+=.0125*env*cos(ph);
  // the body of the fish pushes the cheek in, the skin piles up in front of it
  vec2 ab=fishA.zw-fishA.xy, ap=q-fishA.xy; float k=clamp(dot(ap,ab)/dot(ab,ab),0.,1.); vec2 dd=ap-ab*k; float dl=length(dd), pr=stage.z*skin*smoothstep(-.60,-.20,q.y);
  D.x+=pr*.086*exp(-dl*dl/.055); D.z+=pr*(-.04*exp(-dl*dl/.020)+.046*exp(-pow((dl-.23)/.11,2.))*smoothstep(-.02,.14,dd.x)*smoothstep(-.34,-.10,q.y));
  D.y+=drag*skin*.075*exp(-dl*dl/.050);                                                                    // the wet body pulls the skin down with it
  return D*vec3(amp); }
`
const VS_FIELD = JELLY + `layout(location=0) in vec2 g; out vec4 va; out vec2 vm;
vec2 canvas(vec2 q){ return face.xy+(ax*q.x*face.w+vec2(-ax.y,ax.x)*q.y)*face.z; }
vec2 hold(vec2 P,vec2 d){ // nothing moves over the border of the frame or away from it
  float w=.10*min(size.x,size.y); vec2 lo=max(P,0.), hi=max(size-P,0.);
  vec2 f=vec2(d.x>0.?hi.x:lo.x, d.y>0.?hi.y:lo.y), b=vec2(d.x>0.?lo.x:hi.x, d.y>0.?lo.y:hi.y);
  d*=(1.-exp(-b/w)); d/=1.+abs(d)/max(f,1.); vec2 e=(1.-exp(-lo/w))*(1.-exp(-hi/w)); return vec2(d.x*e.y,d.y*e.x); }
void main(){
  vec2 q=(g*2.-1.)*vec2(1.14,1.48), P=canvas(q); float e=.018; vec3 D=jelly(q,stage.x), X=jelly(q+vec2(e,0),stage.x), Y=jelly(q+vec2(0,e),stage.x), Z=jelly(q,stage.y);
  vec2 dx=(X.xy-D.xy)/e, dy=(Y.xy-D.xy)/e; float J=(1.+dx.x)*(1.+dy.y)-dx.y*dy.x; D.z+=.060*clamp(1.-J,-.8,1.); // squeezed skin swells to the viewer: the volume stays
  D.xy+=vec2(0,1)*(q.y-pt[2].y)*clamp(1.-J,-.5,.8)*.12*exp(-dot(q-pt[2],q-pt[2])/.12);
  vec2 M=(ax*D.x*face.w+vec2(-ax.y,ax.x)*D.y)*face.z, M2=(ax*Z.x*face.w+vec2(-ax.y,ax.x)*Z.y)*face.z; M=hold(P,M); M2=hold(P,M2);
  vec2 R=P+M; va=vec4(-M/face.z,D.z,1.-smoothstep(.80,1.35,length((q-vec2(0,-.06))/vec2(.56,.72)))); vm=(M-M2)/face.z; gl_Position=vec4(R.x/size.x*2.-1.,1.-R.y/size.y*2.,0,1); } `
const FS_FIELD = `in vec4 va; in vec2 vm; layout(location=0) out vec4 A; layout(location=1) out vec4 B; void main(){ A=va; B=vec4(vm,0,1); } `

const FS_SOFT = `in vec2 uv; uniform sampler2D src; uniform vec2 d; out vec4 o; void main(){ vec4 s=vec4(0); float w=0.; for(int i=-4;i<=4;i++){ float k=exp(-float(i*i)/8.); s+=k*texture(src,uv+d*float(i)); w+=k; } o=s/w; } `

// ---------- water: merged blobs. a: two ends, b: radii, share, brightness
const VS_BLOB = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 q; flat out vec4 vb; flat out float L;
void main(){ vec2 e=a.zw-a.xy; L=max(length(e),.01); vec2 x=e/L, y=vec2(-x.y,x.x), c=vec2(gl_VertexID&1,gl_VertexID>>1); float R=max(b.x,b.y)*1.7+1.5; q=vec2(mix(-R,L+R,c.x),mix(-R,R,c.y)); vb=b;
  vec2 p=a.xy+x*q.x+y*q.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_BLOB = `in vec2 q; flat in vec4 vb; flat in float L; out vec4 o; void main(){ float h=clamp(q.x/L,0.,1.), r=mix(vb.x,vb.y,h)*1.7+.01; vec2 d=vec2(q.x-h*L,q.y)/r; float k=max(1.-dot(d,d),0.); k*=k*vb.z; o=vec4(k,k*r*.01,0,k); } `

// ---------- one scale, a curved chip of mother-of-pearl
const VS_FLAKE = SCENE + `layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 q; flat out vec3 N; flat out vec4 key; flat out vec3 amb; flat out float al;
void main(){ q=(vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.)*1.05; float ca=cos(b.x), sa=sin(b.x), cb=cos(b.y); cb=(cb<0.?-1.:1.)*max(abs(cb),.66); vec2 p=vec2(q.x*cb,q.y)*a.z; p=vec2(p.x*ca-p.y*sa,p.x*sa+p.y*ca); p+=normalize(b.zw+1e-4)*dot(p,normalize(b.zw+1e-4))/a.z*min(length(b.zw)*.6,a.z*.8); N=normalize(vec3(ca*sin(b.y),sa*sin(b.y),abs(cb)+.05)); al=a.w; scene(key,amb);
  p+=a.xy; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const CHIP = `
vec4 chip(vec2 q,vec3 N,vec4 key,vec3 amb){ float r=max(length(q*vec2(1.,.90)),(-q.x*.92+abs(q.y)*.42)*1.18), w=fwidth(r)+.01, a=smoothstep(1.,1.-w*1.5,r); vec3 n=normalize(N+vec3(q*.35,0.)), K=keyDir(key.w), R=reflect(vec3(0,0,-1),n); float s=max(dot(R,K),0.), ring=.5+.5*sin(length(q-vec2(-.6,0.))*26.);
  vec3 c=mix(vec3(.46,.52,.55),vec3(.70,.66,.62),ring*.5)*(amb*1.1+key.rgb*max(dot(n,K)*.7+.3,0.)*.8); c+=(envAt(vec2(.5)+vec2(R.x,-R.y)*.45,3.)*.7+key.rgb*(1.7*smoothstep(.93,.99,s)+.45*pow(s,5.)))*(.55+.12*vec3(sin(n.x*7.),sin(n.x*7.+2.),sin(n.x*7.+4.))); c*=mix(.55,1.,smoothstep(1.,.72,r)); return vec4(c,a); }
`
const FS_FLAKE = SCENE + CHIP + `in vec2 q; flat in vec3 N; flat in vec4 key; flat in vec3 amb; flat in float al; out vec4 o; void main(){ vec4 c=chip(q,N,key,amb); o=vec4(sqrt(min(c.rgb,1.)),1)*c.a*al; } `

const VS_COMP = SCENE + `out vec2 uv; flat out vec4 key; flat out vec3 amb; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; scene(key,amb); gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COMP = SCENE + CHIP + `in vec2 uv; flat in vec4 key; flat in vec3 amb; out vec4 o;
uniform sampler2D cam, fieldA, fieldB, relief, fish, water, print; uniform vec2 size, ax;
uniform vec4 face;            // O.xy S mirror
uniform vec4 mO, mJ;          // mouth in face units: x y wLeft wRight | lower lip down, upper lip up, swelling, seam bend
uniform vec4 eye[2]; uniform vec2 shut_; // x y squint, teeth; how tall the open eyes are
uniform vec4 blurA, blurB;    // A.xy axis | dA dB : smear of the fish, pixels
uniform vec4 look;            // fish on, water on, slow motion, wet skin
uniform vec4 prA[2], prB[2];  // print: centre.xy, strength, mirror | inverse 2x2
uniform vec4 flake, flakeB;   // scale on the nose: x y radius alpha | angles
uniform vec4 shade;           // shadow of the fish: direction, softness, strength
vec2 toUv(vec2 p){ return vec2(p.x/size.x,1.-p.y/size.y); }
vec2 rest(vec2 q, out float hole, out vec2 in0){ // face units, not mirrored: from the thrown face back to the camera picture
  hole=0.; in0=vec2(0); vec2 m=q-mO.xy; float g=exp(-dot(m/vec2(.17,.10),m/vec2(.17,.10))); m*=1.-mJ.z*g; 
  float w=m.x<0.?mO.z:mO.w, t=abs(m.x)/w, p=max(1.-t*t,0.); p=p*(1.6-.6*p); float y=m.y-mJ.w*t*t, a=abs(y);
  float d=y>0.?mJ.x*p*(1.-smoothstep(.04,.26,a)):mJ.y*p*(1.-smoothstep(.02,.13,a)), v=a-d; hole=smoothstep(1.2,-1.2,v*face.z)*smoothstep(0.,.012,d); in0=vec2(m.x/w,y/max(d,.001)); m.y=mJ.w*t*t+(y>0.?1.:-1.)*max(v,0.);
  q=mO.xy+m;
  for(int i=0;i<2;i++){ vec2 e=q-eye[i].xy; float s=i==0?shut_.x:shut_.y, z=eye[i].z, k=exp(-e.x*e.x/.0135)*(1.-smoothstep(.06,.30,abs(e.y)))/(1.+e.y*e.y/(z>0.?s:s*5.)); q.y+=e.y*z*k; }
  return q; }
float wat(vec2 u){ return texture(water,u).r; }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; float S=face.z; vec4 A=texture(fieldA,uv); vec2 mv=texture(fieldB,uv).xy;
  vec2 ey=vec2(-ax.y,ax.x), Q0=P+A.xy*S; float hole=0.; vec2 mi=vec2(0), q=vec2(dot(Q0-face.xy,ax),dot(Q0-face.xy,ey))/S, r=q; 
  if(dot(q,q)<.7) { r=rest(q,hole,mi); vec2 b=min(P,size-P)/min(size.x,size.y); vec2 k=1.-exp(-b/.05); k*=k; r=mix(q,r,k.x*k.y); hole*=smoothstep(.0,.06,min(b.x,b.y)); }
  vec2 Q=Q0+(ax*(r.x-q.x)+ey*(r.y-q.y))*S; vec3 c=lin(texture(cam,toUv(Q)).rgb);
  vec2 sm=mv*S; if(dot(sm,sm)>4.){ float j=fract(52.9829189*fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715)))); for(int i=0;i<6;i++) c+=lin(texture(cam,toUv(Q-sm*((float(i)+j)/6.))).rgb); c/=7.; }
  // relief of the wave
  vec2 tx=1.5/vec2(textureSize(relief,0)); vec2 gr=vec2(texture(relief,uv+vec2(tx.x,0)).z-texture(relief,uv-vec2(tx.x,0)).z, texture(relief,uv-vec2(0,tx.y)).z-texture(relief,uv+vec2(0,tx.y)).z)*S/(2.*tx*size);
  vec3 K=keyDir(key.w), n=normalize(vec3(-gr*1.5,1.)); float sk=A.w, rel=dot(n,K)/K.z; rel=rel>1.?1.+.55*(1.-exp(-(rel-1.)/.55)):rel; c*=mix(1.,max(rel,.52),sk*.85);
  vec3 R=reflect(vec3(0,0,-1),n); c+=sk*look.w*key.rgb*(.07*smoothstep(.35,1.,dot(R,K))+.05*pow(max(dot(R,K),0.),4.))*smoothstep(.02,.30,length(gr));
  // the open mouth
  if(hole>0.){ vec3 l=amb*.8+key.rgb*.35; float up=mi.y+1., e=1.-mi.x*mi.x; vec3 th=l*mix(vec3(.030,.006,.005),vec3(.11,.022,.018),smoothstep(-.1,1.,mi.y));
    float tg=1.-smoothstep(.55,.80,length((mi-vec2(.05,.95))/vec2(.80,.95))); th=mix(th,l*vec3(.42,.11,.10)*(.45+.55*smoothstep(-.1,.6,mi.y)),tg*eye[0].w);
    float tw=abs(fract(mi.x*3.2+.5)-.5)*2., te=(1.-smoothstep(.40,.50,up+.10*tw*tw+.25*mi.x*mi.x))*e*eye[0].w; th=mix(th,l*vec3(.78,.70,.58)*(.35+.65*smoothstep(0.,.35,up))*(1.-.45*smoothstep(.86,.99,tw)),te); c=mix(c,mix(c*.75,th,eye[0].w),hole); }
  // red prints
  for(int i=0;i<2;i++){ if(prA[i].z>.002){ vec2 d=r-prA[i].xy; vec2 f=vec2(dot(d,prB[i].xy),dot(d,prB[i].zw))+.5; vec2 in0=smoothstep(vec2(0),vec2(.03),f)*smoothstep(vec2(0),vec2(.03),1.-f);
      float m=(textureLod(print,f,1.6).r*.55+textureLod(print,f,3.2).r*.45)*in0.x*in0.y, l=lum(c); float glow=textureLod(print,f,5.).r*in0.x*in0.y;
      float blot=.80+.20*sin(f.x*31.+sin(f.y*23.)*1.7)*sin(f.y*19.+f.x*9.); vec2 pe=vec2(.012,.02); float ed=textureLod(print,f+pe,2.4).r-textureLod(print,f-pe,2.4).r; c*=1.+ed*.30*prA[i].z*A.w; vec3 red=c*vec3(1.20,.53,.51)+vec3(.040,.006,.006)*l; c=mix(c,red,clamp(m*blot*1.10+glow*.26,0.,1.)*prA[i].z*A.w); } }
  if(flake.w>.01){ vec2 d=(r-flake.xy)/flake.z; vec2 sd=(r-flake.xy-vec2(.004,.010))/flake.z; c*=1.-.45*flake.w*smoothstep(1.35,.5,length(sd)); d=vec2(d.x*cos(flakeB.x)+d.y*sin(flakeB.x),-d.x*sin(flakeB.x)+d.y*cos(flakeB.x)); d.x/=max(cos(flakeB.y),.15); vec4 k=chip(d,normalize(vec3(flakeB.z,flakeB.w,1.)),key,amb); c=mix(c,k.rgb,k.a*flake.w); }
  // slow motion: the background steps back
  vec2 vg=(P-face.xy)/S; c*=1.-look.z*.20*smoothstep(.45,1.5,length(vg*vec2(1.,.85)));
  if(look.x>.5){
    // shadow of the fish: dark at the contact, wide farther away
    float s1=textureLod(fish,toUv(P-shade.xy*S*.034),3.6).a, s2=textureLod(fish,toUv(P-shade.xy*S*.100),5.4).a; c*=1.-shade.w*(.36*s1+.26*s2)*mix(.10,1.,sk);
    vec2 d=P-blurA.xy; float k=clamp(dot(d,blurA.zw)/dot(blurA.zw,blurA.zw),-.2,1.2); vec2 v=mix(blurB.xy,blurB.zw,k); float len=length(v); vec4 f;
    if(len>2.){ f=vec4(0); float l=log2(max(len*${FISH}/11.,1.)), j=fract(52.9829189*fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715)))); for(int i=0;i<11;i++) f+=textureLod(fish,toUv(P+v*((float(i)+j)/11.-.5)),l); f/=11.; } else f=textureLod(fish,uv,0.);
    c=c*(1.-f.a)+f.rgb; }
  if(look.y>.5){ float w=texture(water,uv).r; if(w>.02){ vec4 W=texture(water,uv); vec2 e=1.5/vec2(textureSize(water,0)); vec2 g=vec2(wat(uv+vec2(e.x,0))-wat(uv-vec2(e.x,0)), wat(uv-vec2(0,e.y))-wat(uv+vec2(0,e.y)))/(2.*e*size); float rad=W.g/max(W.r,.01)*100.;
      float cov=smoothstep(.20,.38,w); vec2 m=-g/max(length(g),1e-5)*min(sqrt(max(1.-sqrt(min(w,1.)),0.))/.70,.97); vec3 N=vec3(m,sqrt(1.-dot(m,m))), RR=reflect(vec3(0,0,-1),N); float s=max(dot(RR,K),0.), fr=pow(1.-N.z,3.); // for one drop this law gives a true ball
      vec2 u=toUv(P-N.xy*rad*1.1); vec3 b=lin(textureLod(cam,u,0.).rgb); if(look.x>.5){ vec4 f=textureLod(fish,u,1.); b=b*(1.-f.a)+f.rgb; }
      b=mix(mix(b,c,max(.45,hole)),envAt(vec2(.5)-vec2(N.x,-N.y)*.42,2.5),.16)*vec3(1.02,1.07,1.10);                        // the world upside down
      vec3 wc=b*(1.-.42*smoothstep(.62,1.,length(m)))+envAt(vec2(.5)+vec2(RR.x,-RR.y)*.46,3.)*(.04+.8*fr)+key.rgb*(3.*smoothstep(.93,.985,s)+.16*pow(s,5.)); wc+=(.5*b+.10*key.rgb)*smoothstep(.35,.9,dot(m,-normalize(K.xy)));
      c=mix(c,wc,cov); } }
  o=vec4(sqrt(max(c,0.)),1); } `

// ---------------------------------------------------------------- GL helpers
function program(gl, vertex, fragment) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type)
    gl.shaderSource(h, HEAD + body); gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + body.slice(0, 300))
    gl.attachShader(p, h); gl.deleteShader(h)
  }
  gl.linkProgram(p)
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p) + vertex.slice(0, 100))
  const u = {}, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS)
  for (let i = 0; i < n; i++) { const name = gl.getActiveUniform(p, i).name; u[name.replace('[0]', '')] = gl.getUniformLocation(p, name) }
  return {p, u}
}
function texture(gl, w, h, format, mip) {
  const t = gl.createTexture()
  gl.bindTexture(gl.TEXTURE_2D, t)
  gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, format, w, h)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
  return t
}
function target(gl, w, h, formats, mip) {
  const fb = gl.createFramebuffer()
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb)
  const tex = formats.map((f, i) => { const t = texture(gl, w, h, f, mip); gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, t, 0); return t })
  gl.drawBuffers(tex.map((_, i) => gl.COLOR_ATTACHMENT0 + i))
  const s = gl.checkFramebufferStatus(gl.FRAMEBUFFER)
  if (s !== gl.FRAMEBUFFER_COMPLETE) throw new Error('fish: framebuffer ' + s)
  return {fb, tex, w, h}
}
function multisampled(gl, w, h) {
  const fb = gl.createFramebuffer(), c = gl.createRenderbuffer(), d = gl.createRenderbuffer()
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb)
  gl.bindRenderbuffer(gl.RENDERBUFFER, c); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, 4, gl.SRGB8_ALPHA8, w, h); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.RENDERBUFFER, c)
  gl.bindRenderbuffer(gl.RENDERBUFFER, d); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, 4, gl.DEPTH_COMPONENT24, w, h); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, d)
  const s = gl.checkFramebufferStatus(gl.FRAMEBUFFER)
  if (s !== gl.FRAMEBUFFER_COMPLETE) throw new Error('fish: multisampled framebuffer ' + s)
  return {fb, w, h}
}
function stream(gl, count, sizes, divisor, indices) {
  const stride = sizes.reduce((a, b) => a + b, 0), va = gl.createVertexArray(), bo = gl.createBuffer(), data = new Float32Array(count * stride)
  gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, bo); gl.bufferData(gl.ARRAY_BUFFER, data.byteLength, gl.DYNAMIC_DRAW)
  let offset = 0
  for (let i = 0; i < sizes.length; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, sizes[i], gl.FLOAT, false, stride * 4, offset * 4); if (divisor) gl.vertexAttribDivisor(i, 1); offset += sizes[i] }
  let n = 0
  if (indices) { const ib = gl.createBuffer(); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(indices), gl.STATIC_DRAW); n = indices.length }
  gl.bindVertexArray(null)
  return {va, bo, data, stride, n: 0, indices: n}
}
function upload(gl, s) { gl.bindVertexArray(s.va); gl.bindBuffer(gl.ARRAY_BUFFER, s.bo); gl.bufferData(gl.ARRAY_BUFFER, s.data.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, s.data, 0, s.n * s.stride) }

// ---------------------------------------------------------------- the fish, a static mesh
// along the body: x, up to the back, down to the belly, half-width; all in fish lengths
const BODY = [
  [.000, .034, .032, .013], [.050, .034, .033, .016], [.120, .047, .044, .024], [.220, .078, .074, .040], [.330, .108, .108, .055], [.440, .126, .130, .066],
  [.540, .129, .138, .072], [.620, .121, .130, .073], [.690, .102, .112, .067], [.745, .078, .091, .056], [.785, .053, .068, .043], [.808, .040, .054, .034],
]
function profile(x) { // Catmull-Rom through the table
  let i = 0
  while (i < BODY.length - 2 && BODY[i + 1][0] < x) i++
  const a = BODY[Math.max(i - 1, 0)], b = BODY[i], c = BODY[i + 1], d = BODY[Math.min(i + 2, BODY.length - 1)], t = clamp((x - b[0]) / (c[0] - b[0]), 0, 1), out = [0, 0, 0]
  for (let k = 1; k < 4; k++) { const m0 = (c[k] - a[k]) / (c[0] - a[0]) * (c[0] - b[0]), m1 = (d[k] - b[k]) / (d[0] - b[0]) * (c[0] - b[0]), t2 = t * t, t3 = t2 * t; out[k - 1] = (2 * t3 - 3 * t2 + 1) * b[k] + (t3 - 2 * t2 + t) * m0 + (-2 * t3 + 3 * t2) * c[k] + (t3 - t2) * m1 }
  return out
}
function fishMesh() {
  const v = [], ix = [], SEG = 32
  const put = (a, n, b, t, m, k) => { v.push(...a, ...n, ...b, ...t, m, k); return v.length / 13 - 1 }
  const grid = (rows, cols, at, wrap) => { // at(i, j) -> vertex; quads between
    const first = v.length / 13
    for (let i = 0; i < rows; i++) for (let j = 0; j < cols; j++) at(i, j)
    for (let i = 0; i < rows - 1; i++) for (let j = 0; j < cols - 1; j++) { const a = first + i * cols + j; ix.push(a, a + cols, a + 1, a + 1, a + cols, a + cols + 1) }
  }
  // skin: rings; the last ones turn over the lips into the mouth
  const rings = []
  for (let i = 0; i <= 44; i++) rings.push([.808 * i / 44, 1, 0, 0])
  for (const r of [[.816, 1.10, 0], [.827, 1.26, 0], [.839, 1.32, 0], [.849, 1.22, 0], [.852, 1.04, 0], [.846, .88, 1], [.828, .78, 1], [.780, .66, 1], [.70, .30, 1]]) rings.push([r[0], r[1], 1, r[2]])
  const place = (r, j) => {
    const [x, k, lip] = r, p = profile(Math.min(x, .808)), a = j / SEG * Math.PI * 2, c = Math.cos(a), s = Math.sin(a), e = lip ? 1 : .88
    const h = (c > 0 ? p[0] : p[1]) * k, f = z => Math.sign(z) * Math.abs(z) ** e
    return [x - .085 * s * s * smooth(.755, .83, x) + (c < 0 ? .012 * -c * smooth(.77, .83, x) : 0), f(c) * h, f(s) * p[2] * k] // the corners of the mouth lie far back
  }
  const gape = r => smooth(.70, .81, r[0]) // the jaws
  const seam = rings.findIndex(r => r[3])
  const ring = (from, to, inside) => grid(to - from, SEG + 1, (i, j) => {
    const r = rings[from + i], q = place(r, j), a = place(rings[Math.max(from + i - 1, 0)], j), b = place(rings[Math.min(from + i + 1, rings.length - 1)], j), c = place(r, j - 1), d = place(r, j + 1)
    const u = [b[0] - a[0], b[1] - a[1], b[2] - a[2]], w = [d[0] - c[0], d[1] - c[1], d[2] - c[2]]
    let n = [u[1] * w[2] - u[2] * w[1], u[2] * w[0] - u[0] * w[2], u[0] * w[1] - u[1] * w[0]]
    const l = Math.hypot(...n) || 1; n = n.map(z => z / l)
    if (!inside && n[1] * q[1] + n[2] * q[2] < 0 && !r[2]) n = n.map(z => -z)
    const g = gape(r), ang = j / SEG * 2, y = ang <= 1 ? ang : 2 - ang
    // closed at rest: the morph opens the mouth, the lower jaw goes down more
    const shut = 1 - .80 * g
    put([q[0], q[1] * shut - .012 * g, q[2]], n, [-.010 * g * (q[1] < 0 ? 1 : .2), q[1] * (1.25 - shut) - .010 * g, q[2] * .10 * g], inside ? [0, clamp((r[0] - .74) / .10, 0, 1)] : [clamp(r[0] / .84, 0, 1), y], 1, inside ? 1 : 0)
  })
  ring(0, seam + 1, false); ring(seam, rings.length, true)
  const body = ix.length
  // eyes, both sides
  for (const side of [1, -1]) {
    const x = .700, y = .034, z = profile(x)[2] * .90, R = .0335
    grid(11, 21, (i, j) => { const a = i / 10 * Math.PI * .62, b = j / 20 * Math.PI * 2, d = [Math.sin(a) * Math.cos(b), Math.sin(a) * Math.sin(b), Math.cos(a)]
      put([x + d[0] * R, y + d[1] * R, side * (z - .010 + d[2] * R)], [d[0], d[1], d[2] * side], [d[0] * R * .55, d[1] * R * .55, side * (d[2] * R * .5 + .008)], [0, 0], 3, 2) })
  }
  const solid = ix.length
  // fins: (across 0..1, out 0..1) -> place, and how it opens
  const fin = (cols, rows, rays, f) => grid(rows, cols, (i, j) => { const u = j / (cols - 1), w = i / (rows - 1), [p, m] = f(u, w); put(p, [0, 0, 1], m, [u * rays, w], 2, 3) })
  fin(25, 9, 15, (u, w) => { const c = u * 2 - 1, l = .105 + .125 * Math.abs(c) ** 1.35, y = c * mix(.031, .155 - .02 * w, w ** .8); return [[.012 - l * w, y, 0], [0, y * .22 * w, 0]] })            // tail
  fin(19, 6, 12, (u, w) => { const x = mix(.60, .27, u), h = .088 * Math.sin(Math.PI * (.12 + .80 * (1 - u) ** .8)) ** .7; return [[x - w * .035 - w * w * .02, profile(x)[0] * .96 + h * w * .55, 0], [w * .02, h * w * .75, 0]] })  // back
  fin(11, 6, 7, (u, w) => { const x = mix(.25, .13, u), h = .075 * (1 - u * .65); return [[x - w * .045, -profile(x)[1] * .95 - h * w * .6, 0], [0, -h * w * .5, 0]] })                       // anal
  fin(13, 7, 9, (u, w) => { const x = .565, y0 = mix(.004, -.040, u), a = mix(.10, -.75, u), l = .150 * (.72 + .28 * Math.sin(Math.PI * (u * .8 + .1))), b = mix(1.35, -.95, u) // the one on the viewer's side opens like a hand
    return [[x - Math.cos(a) * l * w, y0 + Math.sin(a) * l * w * .55, profile(x)[2] * .985 + .012 * w], [(Math.cos(a) - Math.cos(b) * .85) * l * w, (Math.sin(b) - Math.sin(a) * .55) * l * w, .055 * w]] })
  return {v: new Float32Array(v), ix, solid}
}

const slip = T => .30 * smooth(.40, .46, T) + .30 * smooth(.62, .68, T) + .40 * smooth(.84, STICK, T) // it creeps down the cheek in jerks
// ---------------------------------------------------------------- the pose of the fish: T - physical seconds since the impact
const damp = (T, w, k) => T > 0 ? Math.exp(-k * T) * Math.sin(w * T) : 0
function pose(out, T, second, at, seed) {
  const lean = (seed - .5) * .20, th0 = (second ? 1.22 : 1.20) + lean, psi = .50
  let x = at[0], y = at[1], z = .17, th = th0, wrap, curl
  if (T < 0) { x += T * 7.2; y += -T * (second ? -1.4 : 1.0) + T * T * 6; z += -T * 2.2; th += -T * 5.5; wrap = -.75; curl = .30 } else {
    const free = second ? STICK : .118, f = Math.max(0, T - free), hug = second ? smooth(.05, .22, T) * (1 - smooth(STICK - .02, STICK + .10, T)) : 0, slide = second ? slip(T) : 0
    wrap = Math.exp(-7.5 * T) * (2.0 * Math.sin(33 * T) - .75 * Math.cos(33 * T)) + .15 * Math.exp(-9 * T) + hug * (.62 + .10 * Math.sin(T * 9))
    curl = Math.exp(-7 * T) * (.30 * Math.cos(30 * T) - .85 * Math.sin(30 * T)) + hug * (.10 + .16 * Math.sin(T * 11) * smooth(.30, .5, T))
    x += .085 * damp(T, 24, 6) - f * (second ? .75 : 1.15); y += .30 * smooth(.05, .30, T) * (second ? .12 : .4) + slide * .17 + .5 * GRAV * f * f; z += .25 * f + .05 * Math.max(0, T - .05)
    th += .16 * damp(T, 21, 5) + f * (second ? 2.2 : 1.3) + slide * .10
  }
  const a = [Math.cos(psi), 0, Math.sin(psi)], n = [-Math.sin(psi), 0, Math.cos(psi)], sc = .47, ds = (X1 - X0) / (NODES - 1)
  const dir = (s, k) => { // k: 0 along, 1 to the back, 2 flank
    const d = s - sc, al = th + curl * d * 1.4 * (1 + d * d), be = wrap * d * 1.7 * (1 + .6 * d * d), ca = Math.cos(al), sa = Math.sin(al), cb = Math.cos(be), sb = Math.sin(be)
    if (k === 0) return [cb * ca * a[0] - sb * n[0], -cb * sa, cb * ca * a[2] - sb * n[2]]
    if (k === 1) return [-sa * a[0], -ca, -sa * a[2]]
    return [cb * n[0] + sb * ca * a[0], -sb * sa, cb * n[2] + sb * ca * a[2]]
  }
  const mid = Math.round((sc - X0) / ds)
  for (let i = 0; i < NODES; i++) { const s = X0 + i * ds, u = dir(s, 1), w = dir(s, 2); for (let k = 0; k < 3; k++) { out.U[i * 3 + k] = u[k]; out.N[i * 3 + k] = w[k] } }
  out.C[mid * 3] = x; out.C[mid * 3 + 1] = y; out.C[mid * 3 + 2] = z
  for (const step of [1, -1]) for (let i = mid + step; i >= 0 && i < NODES; i += step) { const d = dir(X0 + (i - step * .5) * ds, 0); for (let k = 0; k < 3; k++) out.C[i * 3 + k] = out.C[(i - step) * 3 + k] + d[k] * ds * LENGTH * step }
  return out
}
const newPose = () => ({C: new Float32Array(NODES * 3), U: new Float32Array(NODES * 3), N: new Float32Array(NODES * 3)})

// ---------------------------------------------------------------- effect
export async function create(gl, W, H, options = {}) {
  const pCopy = program(gl, VS_FULL, FS_COPY), pEnv = program(gl, VS_FULL, FS_ENV), pSkin = program(gl, VS_FULL, FS_SKIN), pFish = program(gl, VS_FISH, FS_FISH), pPrint = program(gl, VS_FISH, FS_PRINT)
  const pField = program(gl, VS_FIELD, FS_FIELD), pBlob = program(gl, VS_BLOB, FS_BLOB), pFlake = program(gl, VS_FLAKE, FS_FLAKE), pComp = program(gl, VS_COMP, FS_COMP), pSoft = program(gl, VS_FULL, FS_SOFT)
  const empty = gl.createVertexArray(), smp = gl.createSampler()
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)
  const long = Math.max(W, H), env = target(gl, Math.round(W / long * 256), Math.round(H / long * 256), [gl.RGBA8], true)
  const skin = target(gl, 2048, 1024, [gl.RGBA8, gl.RGBA8], true), print = target(gl, 512, 256, [gl.RGBA8], true)
  const fishMS = multisampled(gl, Math.round(W * FISH), Math.round(H * FISH)), fishT = target(gl, fishMS.w, fishMS.h, [gl.SRGB8_ALPHA8], true)
  const field = target(gl, Math.round(W * FIELD), Math.round(H * FIELD), [gl.RGBA16F, gl.RGBA16F]), water = target(gl, Math.round(W * WATER), Math.round(H * WATER), [gl.RGBA16F]), relief = [0, 1].map(() => target(gl, Math.round(W * FIELD / 2), Math.round(H * FIELD / 2), [gl.RGBA16F]))
  const mesh = fishMesh(), fishV = stream(gl, mesh.v.length / 13, [3, 3, 3, 2, 2], false, mesh.ix)
  fishV.data.set(mesh.v); fishV.n = mesh.v.length / 13; upload(gl, fishV)
  const gi = []
  for (let y = 0; y < GY - 1; y++) for (let x = 0; x < GX - 1; x++) { const a = y * GX + x; gi.push(a, a + GX, a + 1, a + 1, a + GX, a + GX + 1) }
  const gridV = stream(gl, GX * GY, [2], false, gi)
  for (let i = 0; i < GX * GY; i++) { gridV.data[i * 2] = (i % GX) / (GX - 1); gridV.data[i * 2 + 1] = Math.floor(i / GX) / (GY - 1) }
  gridV.n = GX * GY; upload(gl, gridV)
  const blobV = stream(gl, MAX_BLOBS, [4, 4], true), flakeV = stream(gl, FLAKES, [4, 4], true)

  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc) gl.uniform1i(loc, unit) }
  const out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const tri = p => { gl.bindVertexArray(empty); gl.drawArrays(gl.TRIANGLES, 0, 3) }
  const clear = () => { gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT) }

  // once: skin and the red print, the same mesh laid flat
  gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST)
  out(skin); gl.useProgram(pSkin.p); tri(); for (const x of skin.tex) { bind(0, x); gl.generateMipmap(gl.TEXTURE_2D) }
  {
    const f = newPose()
    for (let i = 0; i < NODES; i++) { f.C[i * 3] = (X0 + i * (X1 - X0) / (NODES - 1) - (X0 + X1) / 2) * LENGTH; f.U[i * 3 + 1] = -1; f.N[i * 3 + 2] = 1 }
    out(print); clear(); gl.useProgram(pPrint.p); const u = pPrint.u
    gl.uniform3fv(u.C, f.C); gl.uniform3fv(u.U, f.U); gl.uniform3fv(u.N, f.N); gl.uniform4f(u.morph, 0, .6, .6, .5); gl.uniform4f(u.face, 256, 128, 440, 1); gl.uniform4f(u.place, 512, 256, 0, 0); gl.uniform4f(u.squash, 1, 1, 0, 0); gl.uniform2f(u.ax, 1, 0); bind(0, skin.tex[1], u.skinB)
    gl.bindVertexArray(fishV.va); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ZERO); gl.drawElements(gl.TRIANGLES, fishV.indices, gl.UNSIGNED_SHORT, 0); gl.disable(gl.BLEND)
    bind(0, print.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)
  }

  // ---------- state
  let seed = options.seed ?? 1, play = 0, side = 0, has = false
  const F = {ox: 0, oy: 0, S: 1, ex: 1, ey: 0, p: new Float32Array(1434)}
  const rnd = (i, k) => hash(i * 31 + k * 7 + 5, seed * 101 + play * 13)
  function restart(newSeed) { play++; if (newSeed !== undefined) seed = newSeed; side = 0; has = false }

  function track(p) {
    F.p.set(p.subarray ? p.subarray(0, 1434) : p)
    const dx = p[263 * 3] - p[33 * 3], dy = p[263 * 3 + 1] - p[33 * 3 + 1], l = Math.hypot(dx, dy) || 1
    F.ex = dx / l; F.ey = dy / l
    F.S = Math.hypot(p[30] - p[456], p[31] - p[457], p[32] - p[458]) || 1
    F.ox = (p[30] + p[456]) / 2; F.oy = (p[31] + p[457]) / 2
    if (!side) side = F.ox < W * .40 ? -1 : F.ox > W * .60 ? 1 : seed & 1 ? 1 : -1 // from the side with more room: +1 - from the left
    if (!has) { // on a face turned away the wide cheek wins unless there is no room at all
      const a = Math.min(...[234, 127, 454, 356].map(i => p[i * 3])), b = Math.max(...[234, 127, 454, 356].map(i => p[i * 3])), wl = p[3] - a, wr = b - p[3]
      if (a > .05 * W && wl > wr * 1.35) side = 1
      if (b < .95 * W && wr > wl * 1.35) side = -1
    }
    has = true
  }
  const toQ = (i, m) => { const x = F.p[i * 3] - F.ox, y = F.p[i * 3 + 1] - F.oy; return [(x * F.ex + y * F.ey) / F.S * m, (-x * F.ey + y * F.ex) / F.S] }
  const mean = (m, ...ids) => { let x = 0, y = 0; for (const i of ids) { const q = toQ(i, m); x += q[0]; y += q[1] } return [x / ids.length, y / ids.length] }
  const canvas = (q, m) => { const k = LENS / (LENS - (q[2] ?? 0)); const x = q[0] * m * k, y = q[1] * k; return [F.ox + (F.ex * x - F.ey * y) * F.S, F.oy + (F.ey * x + F.ex * y) * F.S] }

  const now = newPose(), was = newPose(), pts = new Float32Array(16)
  // water thrown out from under the fish, and out of the mouth
  function splash(T, m, at, mouth, second) {
    let n = 0
    const S = F.S, d = blobV.data
    const blob = (a, b, r0, r1, k) => { if (n >= MAX_BLOBS || r0 < .0008) return; const o = n++ * 8, p = canvas(a, m), q = canvas(b, m); d[o] = p[0]; d[o + 1] = p[1]; d[o + 2] = q[0]; d[o + 3] = q[1]; d[o + 4] = r0 * S; d[o + 5] = r1 * S; d[o + 6] = k; d[o + 7] = 0 }
    if (T > 0) {
      const th = 1.2, ca = Math.cos(th), sa = -Math.sin(th), fade = 1 - smooth(.55, .8, T)
      for (let i = 0; i < FINGERS + SPIT; i++) {
        const spit = i >= FINGERS, t0 = spit ? .028 + .040 * rnd(i, 2) : .014 * rnd(i, 2) ** 2, TT = T - t0
        if (TT <= 0) continue
        const D = (1 - Math.exp(-TT * 3.2)) / 3.2, a = (i + 1.4 * (rnd(i, 1) - .5) + 3.2 * (rnd(i >> 2, 12) - .5)) / FINGERS * Math.PI * 2, c = Math.cos(a), s = Math.sin(a)
        // squeezed out from under the fish: along its outline, more and faster over the face
        const fore = .5 + .5 * s, bx = spit ? mouth[0] + .04 : at[0] + .05 + c * .36 * ca - s * .10 * sa, by = spit ? mouth[1] + .03 * (rnd(i, 3) - .5) : at[1] + c * .36 * sa + s * .10 * ca
        let ex = spit ? 1 : c * .50 * ca - s * sa, ey = spit ? (rnd(i, 4) - .60) * .7 : c * .50 * sa + s * ca; const l = Math.hypot(ex, ey), w = (rnd(i, 30) - .5) * .35; ex /= l; ey /= l
        const power = spit ? 2 + 3.6 * rnd(i, 5) : (.9 + 5.4 * rnd(i, 5) ** 2.1) * mix(.7, 1.15, fore) * (second ? 1.15 : 1), vz = 1.7 * (rnd(i, 6) - .15), big = rnd(i, 7), R = spit ? .0042 + .0065 * big ** 2 : .0042 + .0175 * big ** 3, torn = .012 + .034 * rnd(i, 8)
        const point = f => [bx + (ex - ey * w * f * 2) * power * f * D, by + (ey + ex * w * f * 2) * power * f * D - .25 * f * TT + .5 * GRAV * TT * TT * (spit ? .5 : .62), .24 + vz * f * D]
        const grow = smooth(0, .010, TT) * fade, tie = 1 - TT / torn, f0 = spit ? .72 : .42 + .30 * rnd(i, 9), tip = point(1), rt = R * 1.2 * grow
        const back = point(1 - clamp(.014 / (power * D + 1e-4), 0, .3) * (1 - smooth(.05, .3, TT))) // a flying drop is a little long, then round
        blob(back, tip, rt * .8, rt, 1.15)
        if (tie > 0) { const m1 = point(mix(f0, 1, .55)), m0 = point(f0), h = Math.sqrt(tie), k = Math.min(1, tie * 3); blob(m1, tip, rt * .82 * h, rt * .92 * h, k); blob(m0, m1, rt * (1.05 + .5 * smooth(.5, 1, tie)) * h, rt * .82 * h, k) } // the thread behind it gets thin and tears
        for (let j = 0; j < BEADS; j++) { const f = mix(f0, .93, (j + .8 * rnd(i, 40 + j)) / BEADS), p = point(f), r = R * (.25 + .60 * rnd(i, 44 + j)) * grow * smooth(.75, .1, tie); blob(p, p, r, r, 1.15) }
      }
    }
    if (T > 0 && T < .075) { // the sheet squeezed out from under the body: a wavy rim that runs outwards and falls apart
      const th = 1.2, ca = Math.cos(th), sa = -Math.sin(th), live = smooth(0, .006, T) * (1 - smooth(.022, .072, T)), run = .115 * (1 - Math.exp(-T * 26)), P = i => { const a = i / RIM * Math.PI * 2, c = Math.cos(a), s = Math.sin(a), k = 1 + run * (1.5 + .9 * Math.sin(a * 5 + seed) * Math.sin(a * 3 + 1.7 * seed)) ; return [at[0] + .05 + (c * .37 * ca - s * .125 * sa) * k, at[1] + (c * .37 * sa + s * .125 * ca) * k + .5 * GRAV * T * T * .5, .24] }
      for (let i = 0; i < RIM; i++) { const g = i => Math.max(0, .1 + 1.9 * rnd(i % RIM, 71) - 1.1 * smooth(.012, .05, T)), w = .0115 * live * g(i), w1 = .0115 * live * g(i + 1); if (w > .0014 && w1 > .0014) blob(P(i), P(i + 1), w, w1, 1) }
    }
    blobV.n = n
  }
  function flakes(T, m, at, dt) {
    let n = 0
    if (T > 0) for (let i = 0; i < FLAKES; i++) {
      const a = -1.9 + 3.2 * rnd(i, 50) + (rnd(i, 51) < .3 ? 2.4 : 0), p = 1.0 + 5.2 * rnd(i, 52), D = (1 - Math.exp(-T * 4.2)) / 4.2, o = n * 8, d = flakeV.data
      const f = t => { const D = (1 - Math.exp(-t * 4.2)) / 4.2; return canvas([at[0] + .10 * Math.cos(a) + Math.cos(a) * p * D + .02 * Math.sin(t * 22 + i), at[1] + .28 * (rnd(i, 53) - .5) + Math.sin(a) * p * D + 7.5 * t * t, .3 + 1.2 * rnd(i, 54) * D], m) }
      const q = f(T), w = f(Math.max(0, T - dt))
      d[o] = q[0]; d[o + 1] = q[1]; d[o + 2] = F.S * (.0085 + .0095 * rnd(i, 55)) * smooth(0, .01, T); d[o + 3] = 1 - smooth(.5, .75, T)
      d[o + 4] = rnd(i, 56) * 6 + T * 9 * (rnd(i, 57) - .5); d[o + 5] = rnd(i, 58) * 6 + T * (14 + 16 * rnd(i, 59)); d[o + 6] = (q[0] - w[0]) * .5; d[o + 7] = (q[1] - w[1]) * .5
      n++
    }
    flakeV.n = n
  }

  function draw({camera, faces, time: t, dt, target: framebuffer = null}) {
    dt = clamp(dt, .001, .1)
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.disable(gl.SCISSOR_TEST); gl.disable(gl.CULL_FACE); gl.colorMask(true, true, true, true); gl.depthMask(true)
    for (let i = 0; i < 9; i++) gl.bindSampler(i, null)
    let best = null, size = 0
    for (const f of faces) { const s = Math.hypot(f[30] - f[456], f[31] - f[457]); if (s > size) { size = s; best = f } }
    if (best) track(best)
    if (!has || t <= .02 || t >= T_END) { gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); gl.useProgram(pCopy.p); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); tri(); gl.bindSampler(0, null); gl.bindVertexArray(null); return }

    const second = t >= SWITCH, m = second ? -side : side, S = F.S, T = since(t), Tw = since(Math.max(t - dt * .5, second ? SWITCH : 0)), slow = bump(t, T1, T1 + .15, 1.9, 2.4)
    const left = m > 0 // hit from the left of the picture
    const cn = mean(m, ...(left ? [50, 205, 187] : [280, 425, 411])), cf = mean(m, ...(left ? [280, 425, 411] : [50, 205, 187])), mouth = mean(m, 13, 14), nose = toQ(4, m), chin = toQ(152, m), en = mean(m, ...(left ? [33, 133] : [263, 362])), ef = mean(m, ...(left ? [263, 362] : [33, 133])), brow = toQ(9, m)
    ;[cn, cf, mouth, nose, chin, en, ef, brow].forEach((q, i) => { pts[i * 2] = q[0]; pts[i * 2 + 1] = q[1] })
    const at = [cn[0] - .075, cn[1] - .02], cx = canvas(at, m)[0], keep = Math.min((second ? .27 : .23) * W, .26 * S), miss = left ? keep - cx : cx - (W - keep)
    if (miss > 0) at[0] += miss / S
    pose(now, T, second, at, rnd(second ? 1 : 0, 90)); pose(was, Tw, second, at, rnd(second ? 1 : 0, 90))

    // cheeks for the light: canvas places in uv
    const cu = [50, 280].map(i => [clamp(F.p[i * 3] / W, .02, .98), clamp(1 - F.p[i * 3 + 1] / H, .02, .98)]).flat()
    const common = u => { bind(0, env.tex[0], u.env); if (u.cheeks) gl.uniform4f(u.cheeks, ...cu); if (u.face) gl.uniform4f(u.face, F.ox, F.oy, S, m); if (u.ax) gl.uniform2f(u.ax, F.ex, F.ey); if (u.size) gl.uniform2f(u.size, W, H) }

    out(env); gl.useProgram(pEnv.p); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); tri(); gl.bindSampler(0, null); bind(0, env.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)

    // ---------- jelly
    const free = second ? STICK : .118, contact = T > 0 ? (1 - smooth(free - .02, free + .07, T)) * (second ? 1 - .25 * smooth(.1, .4, T) : 1) : 0, drag = second && T > 0 ? contact * (smooth(.18, .40, T) - .6 * bump(T, .40, .46, .47, .62) - .6 * bump(T, .62, .68, .69, .84)) + .5 * damp(T - STICK, 30, 7) : 0
    out(field); clear(); gl.useProgram(pField.p); common(pField.u)
    const calm = second ? 1 - smooth(4.5, 4.9, t) : 1 - smooth(2.52, SWITCH, t)
    gl.uniform4f(pField.u.stage, Math.max(T, 0) + (T >= 0 ? .004 : 0), Math.max(Tw, 0), contact, (second ? .80 : 1.0) * calm); gl.uniform2fv(pField.u.pt, pts); gl.uniform1f(pField.u.drag, drag)
    const node = s => { const i = Math.round((s - X0) / (X1 - X0) * (NODES - 1)) * 3; return [now.C[i], now.C[i + 1]] }
    const a0 = node(.18), a1 = node(.70); gl.uniform4f(pField.u.fishA, a0[0], a0[1], a1[0], a1[1])
    gl.bindVertexArray(gridV.va); gl.drawElements(gl.TRIANGLES, gridV.indices, gl.UNSIGNED_SHORT, 0)

    gl.useProgram(pSoft.p); out(relief[0]); bind(0, field.tex[0], pSoft.u.src); gl.uniform2f(pSoft.u.d, S * .011 / W, 0); tri(); out(relief[1]); bind(0, relief[0].tex[0]); gl.uniform2f(pSoft.u.d, 0, S * .011 / H); tri()

    // ---------- fish
    const start = second ? T2 - .24 : T1 - .26, fishOn = t > start && T < (second ? STICK + .45 : .62)
    if (fishOn) {
      const shock = T > 0 ? smooth(0, .018, T) : 0, hang = second && T > 0, gulp = hang ? bump(T, .30, .36, .40, .48) + bump(T, .66, .72, .74, .82) : 0, u = pFish.u
      gl.bindFramebuffer(gl.FRAMEBUFFER, fishMS.fb); gl.viewport(0, 0, fishMS.w, fishMS.h); clear(); gl.useProgram(pFish.p); common(u)
      gl.uniform3fv(u.C, now.C); gl.uniform3fv(u.U, now.U); gl.uniform3fv(u.N, now.N)
      gl.uniform4f(u.morph, 0, .06 + .94 * shock * (1 + .10 * damp(T, 60, 8)) * (1 - .92 * gulp), mix(.05, 1 + .25 * damp(T - .02, 40, 6), shock) * (1 - .45 * gulp), shock * (1 + .35 * damp(T, 55, 10)))
      gl.uniform4f(u.place, W, H, T * 60, 1); const sq = damp(T, 45, 12)
      gl.uniform4f(u.squash, 1 + .20 * sq, 1 - .30 * sq, T * 150, T > 0 ? .060 * Math.exp(-T * 9) : 0)
      // the eye: straight ahead, then slowly turns to the viewer
      const look = hang ? smooth(.16, .24, T) : smooth(.045, .11, T), q = mix(.25, -.20, look)
      gl.uniform4f(u.gaze, T < 0 ? .3 : q, T < 0 ? 0 : mix(.10, .02, look) - (hang ? .40 * bump(T, .50, .53, .60, .64) : 0), mix(.46, .27, shock) * (hang ? .82 : 1), 0); gl.uniform2f(u.toFace, .6 * m, 0)
      bind(1, skin.tex[0], u.skinA); bind(2, skin.tex[1], u.skinB); gl.bindVertexArray(fishV.va)
      gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL); gl.drawElements(gl.TRIANGLES, mesh.solid, gl.UNSIGNED_SHORT, 0)
      gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.depthMask(false); gl.drawElements(gl.TRIANGLES, fishV.indices - mesh.solid, gl.UNSIGNED_SHORT, mesh.solid * 2); gl.depthMask(true); gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST)
      gl.bindFramebuffer(gl.READ_FRAMEBUFFER, fishMS.fb); gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, fishT.fb); gl.blitFramebuffer(0, 0, fishMS.w, fishMS.h, 0, 0, fishMS.w, fishMS.h, gl.COLOR_BUFFER_BIT, gl.NEAREST)
      bind(0, fishT.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)
    }

    // ---------- water
    splash(T, m, at, mouth, second); const wet = blobV.n > 0
    if (wet) { out(water); clear(); gl.useProgram(pBlob.p); gl.uniform2f(pBlob.u.size, W, H); upload(gl, blobV); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, blobV.n); gl.disable(gl.BLEND) }

    // ---------- the picture
    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); gl.useProgram(pComp.p); const u = pComp.u; common(u)
    bind(1, camera, u.cam); gl.bindSampler(1, smp); bind(2, field.tex[0], u.fieldA); bind(3, field.tex[1], u.fieldB); bind(4, fishT.tex[0], u.fish); bind(5, water.tex[0], u.water); bind(6, print.tex[0], u.print); bind(7, relief[1].tex[0], u.relief)
    // mouth, not mirrored
    const c = mean(1, 13, 14), ml = toQ(78, 1), mr = toQ(308, 1), g0 = Math.hypot(F.p[39] - F.p[42], F.p[40] - F.p[43]) / S, s = T - .03
    const fly = (T > 0 ? (.75 * Math.abs(damp(s, 19, 4.2)) + .35 * Math.exp(-6 * Math.max(s, 0)) * smooth(0, .03, s)) : 0) * calm, room = mix(1, .35, smooth(.02, .10, g0)), flap = 1 + .22 * Math.sin(T * 88) * Math.exp(-T * 5)
    gl.uniform4f(u.mO, c[0], c[1], Math.max(c[0] - ml[0], .035) * 1.05, Math.max(mr[0] - c[0], .035) * 1.05)
    gl.uniform4f(u.mJ, .088 * fly * flap * room, .040 * fly * (2 - flap) * room, .30 * fly, ((ml[1] + mr[1]) / 2 - c[1]))
    const sq = T > -.03 ? bump(T, -.02, .01, .15, .40) : 0, pop = second ? -.26 * bump(T, .34, .42, 1.05, 1.5) : -.24 * bump(t, 2.36, 2.48, 2.72, SWITCH), er = mean(1, 33, 133), el = mean(1, 263, 362), k1 = left ? 4.2 : 3.2, k2 = left ? 3.2 : 4.2
    gl.uniform4fv(u.eye, [er[0], er[1], sq * k1 + pop, 1 - smooth(.03, .07, g0), el[0], el[1], sq * k2 + pop, 0])
    const tall = (a, b) => Math.max(.0010, (Math.hypot(F.p[a * 3] - F.p[b * 3], F.p[a * 3 + 1] - F.p[b * 3 + 1]) / S * .55) ** 2); gl.uniform2f(u.shut_, tall(159, 145), tall(386, 374))
    // smear of the fish: how its tail and its head moved while the shutter was open
    const ends = [now, was].map(f => [0, NODES - 1].map(i => canvas([f.C[i * 3], f.C[i * 3 + 1], f.C[i * 3 + 2]], m)))
    gl.uniform4f(u.blurA, ends[0][0][0], ends[0][0][1], ends[0][1][0] - ends[0][0][0], ends[0][1][1] - ends[0][0][1]); gl.uniform4f(u.blurB, ends[0][0][0] - ends[1][0][0], ends[0][0][1] - ends[1][0][1], ends[0][1][0] - ends[1][1][0], ends[0][1][1] - ends[1][1][1])
    gl.uniform4f(u.look, fishOn ? 1 : 0, wet ? 1 : 0, slow, T > 0 || second ? calm : 0)
    // prints: an affine patch on the cheek made from landmarks, so it turns with the head
    const prA = new Float32Array(8), prB = new Float32Array(8)
    for (let i = 0; i < 2; i++) {
      const mm = i ? -side : side, l = mm > 0, out0 = toQ(l ? 123 : 352, 1), in0 = toQ(l ? 36 : 266, 1), up = toQ(l ? 119 : 348, 1), dn = toQ(l ? 214 : 434, 1), k = i ? smooth(T2 + STICK, T2 + STICK + .06, t) * (1 - smooth(4.62, 4.94, t)) : smooth(1.7, 2.1, t) * (1 - smooth(4.4, 4.9, t))
      const wx = Math.abs(in0[0] - out0[0]) * 1.10, hy = Math.abs(dn[1] - up[1]) * 1.25, th = i ? .75 : .95 // the fish lies at this angle; the narrow side of a turned face squeezes it
      const X = [Math.cos(th) * mm * wx * 1.5, -Math.sin(th) * hy * 1.5], Y = [-Math.sin(th) * mm * wx * .75, -Math.cos(th) * hy * .75], det = X[0] * Y[1] - X[1] * Y[0] || 1e-4, wide = smooth(.42, .66, wx / hy) // too narrow - no print: it would look like a streak
      prA.set([(out0[0] + in0[0]) / 2, (up[1] + dn[1]) / 2, k * wide, 0], i * 4); prB.set([Y[1] / det, -Y[0] / det, -X[1] / det, X[0] / det], i * 4)
    }
    gl.uniform4fv(u.prA, prA); gl.uniform4fv(u.prB, prB)
    // the last scale: sits on the nose, then slides and drops
    const nq = toQ(4, 1), slip = Math.max(0, t - 4.42), drop = Math.max(0, t - 4.56)
    gl.uniform4f(u.flake, nq[0] + .012 + .05 * drop, nq[1] - .012 + .03 * smooth(0, .14, slip) + 7 * drop * drop, .031, smooth(2.42, 2.46, t) * (1 - smooth(4.86, 4.95, t))); gl.uniform4f(u.flakeB, .5 + drop * 9, Math.sin(drop * 17) * 1.3, -.25 + .5 * Math.sin(t * 2.1), -.35 + .3 * Math.sin(t * 2.9))
    gl.uniform4f(u.shade, .8 * m, .6, 0, fishOn ? (1 - smooth(free, free + .16, T) * .6) * .72 : 0)
    tri(); gl.bindSampler(1, null)
    flakes(T, m, at, dt * .5)
    if (flakeV.n) { gl.useProgram(pFlake.p); common(pFlake.u); upload(gl, flakeV); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, flakeV.n); gl.disable(gl.BLEND) }
    gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart, duration: T_END}
}
