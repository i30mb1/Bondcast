// "Head as a beer mug" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// CPU: face frame, the story (closed form), one spring for the surface of the beer, blobs of foam and beer.
// GPU: small blurred camera (environment) -> key light -> warped picture "scene" -> copy -> handle, mug, foam, the other mug (from a tile), beer splash, drops.
// Lengths are in face heights S (landmark 10 to 152), origin between the lips, y down. "Mug space" = face units after the sway and the squash of the mug.

const FACES = 4, DROPS = 220, TILE = 1024
const END = 5.30
// story, seconds
const T = {
  glass: .02, handle: .16, rise: .20, full: 1.14, cap: .98, smile: 1.30, sway: 1.36,
  enter: 2.16, pull: 2.46, hit: 2.64, leave: 2.98, gone: 3.28,   // the other mug
  gulp: 3.10, every: .31, empty: 4.02, off: 4.06, plain: 4.28,   // three gulps, the glass is gone
  hic: 4.56, pop: 5.00, slide: 4.74,                             // hiccup, the bubble bursts, the foam slides off
}
const STOP = .09                                                 // hit-stop

const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const step01 = (a, b, x) => clamp((x - a) / (b - a), 0, 1)
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const back = (x, k = 1.9) => 1 + (k + 1) * (x - 1) ** 3 + k * (x - 1) ** 2                  // ease out with overshoot
const ring = (t, at, rate, freq) => t < at ? 0 : Math.exp(-(t - at) * rate) * Math.cos((t - at) * freq)
const ringS = (t, at, rate, freq) => t < at ? 0 : Math.exp(-(t - at) * rate) * Math.sin((t - at) * freq)
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }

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
  o=vec4(c*clamp(m*m*3.0+.20,.20,1.15), side); } `

// ---------- baked once: foam (slope x y, openness, height) and dew (normal x y, cover, age)
const HASH = `float h1(vec2 p){ uvec2 q=uvec2(ivec2(p)); uint h=q.x*374761393u+q.y*668265263u; h=(h^(h>>13))*1274126177u; return float((h^(h>>16))&0xffffffu)/16777216.; } `
const FS_FOAM = HASH + `in vec2 uv; out vec4 o;
float layer(vec2 p, float n, float seed, float share, float lo, float hi, out float rim){ vec2 g=p*n, c=floor(g); float best=0., rr=1.; rim=0.;
  for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ vec2 k=c+vec2(x,y), w=mod(k,n)+seed; if(h1(w+31.)>share) continue; vec2 e=k+.2+.6*vec2(h1(w),h1(w+77.))-g; float r=mix(lo,hi,pow(h1(w+143.),2.)), v=r*r-dot(e,e); if(v>best){ best=v; rr=r; } }
  rim=best/(rr*rr); return sqrt(best)/n; }
float height(vec2 p, out float open){ float a,b,c,d, f=layer(p,72.,0.,1.,.50,.85,a), m=layer(p,34.,200.,.30,.26,.60,b), l=layer(p,15.,400.,.16,.18,.46,c);
  float h=f*.8+.002; open=mix(.70,1.,smoothstep(.0,.40,a)); if(m*.9>h){ h=m*.9; open=mix(.62,1.,smoothstep(.0,.3,b)); } if(l*.8>h){ h=l*.8; open=mix(.60,1.02,smoothstep(.0,.22,c))-.16*smoothstep(.35,1.,c); } return h; }
void main(){ float a,b,c, e=1./512., h=height(uv,a); vec2 s=vec2(height(uv+vec2(e,0),b)-h,height(uv+vec2(0,e),c)-h)/e; s=clamp(s*.5,-1.,1.); o=vec4(s*.5+.5,a,h*18.); } `
const FS_DEW = HASH + `in vec2 uv; out vec4 o;
void main(){ vec4 r=vec4(.5,.5,0,1); float top=0.;
  for(int l=0;l<3;l++){ float n=l==0?9.:l==1?21.:44.; vec2 g=uv*n, c=floor(g);
    for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ vec2 k=c+vec2(x,y), w=mod(k,n)+float(l)*100.; float age=h1(w+55.); if(h1(w+31.)>(l==0?.62:.8)) continue; vec2 e=g-(k+.25+.5*vec2(h1(w),h1(w+77.))); float q=mix(.10,l==0?.40:.36,pow(h1(w+143.),1.8)), an=atan(e.y,e.x+1e-5); q*=1.+.10*sin(an*2.+age*9.)+.06*sin(an*3.+age*31.); e.y*=.88;
      float d=length(e)/q, cov=1.-smoothstep(1.-1.2*n/512./q,1.,d), hh=q/n; if(d<1.&&hh>top){ top=hh; r=vec4(e/q*.5+.5,cov,l==0?.35+.6*age:.05+.75*age); } } }
  o=r; } `

const COMMON = `
uniform sampler2D cam, scene, env, noiseT, foamT, dewT; uniform vec2 size, envK; uniform float tm;
const vec3 AMBER=vec3(1.,.50,.045), HONEY=vec3(1.,.72,.20), CREAM=vec3(1.,.955,.850);
vec3 lin(vec3 c){ return c*c; } vec3 envAt(vec2 u,float l){ return lin(textureLod(env, clamp(u,.01,.99), l).rgb); } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec3 keyDir(vec4 k){ return normalize(vec3(k.w*.75,-.62,.62)); }
vec3 mirror(vec2 u, vec3 R, float l){ vec3 e=envAt(vec2(.5)+(vec2(R.x,-R.y)*vec2(.42,.40)+vec2(0,.06)),l)*.75+envAt(u+vec2(R.x,-R.y)*.25*envK,l+.8)*.25; float m=lum(e); return e*(1.+4.*m*m); }
vec3 behind(vec2 P){ return lin(texture(scene,clamp(vec2(P.x/size.x,1.-P.y/size.y),.002,.998)).rgb); }
vec3 foamLit(vec3 N, vec3 L, vec3 key, vec3 amb, float ao, float pore){ float kl=lum(key); key=mix(vec3(kl),key,.20)*1.26+.06; amb=mix(vec3(lum(amb)),amb,.35)*1.25; // foam is white: it takes only a part of the colour of the light
  float d=dot(N,L), w=max((d+.62)/1.62,0.), up=.5-.5*N.y; vec3 c=CREAM*(key*(w*w*.42+w*.58)+amb*(.40+.70*up)+key*vec3(1.,.93,.80)*.20);
  float s=clamp(ao*pore,0.,1.); return c*pow(vec3(max(s,.01)),vec3(.55,.78,1.10)); } // light wanders inside: the hollows are warm
`
const VS_COMP = `uniform sampler2D lightT, env; uniform int slot; out vec2 uv; flat out vec4 lit; flat out vec3 amb;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; lit=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(p*2.-1.,0,1);} `
// a rectangle of the picture in canvas pixels
const VS_BOX = `uniform vec2 size; uniform vec4 box, fO, fA; uniform float tileK; uniform sampler2D lightT, env; uniform int slot; uniform vec4 eyeUV; flat out vec2 eyeL; out vec2 P; flat out vec4 lit; flat out vec3 amb; // tileK > 0: the square of that many units around the origin goes into a tile
void main(){ vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1); lit=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; { vec3 a=textureLod(env,eyeUV.xy,1.6).rgb, b=textureLod(env,eyeUV.zw,1.6).rgb; eyeL=vec2(dot(a*a,vec3(.3,.59,.11)),dot(b*b,vec3(.3,.59,.11)))+.0015; } // how bright each eye is
  if(tileK>0.){ vec2 d=z*2.-1., e=d*tileK*fO.z; P=fO.xy+fA.xy*e.x+vec2(-fA.y,fA.x)*e.y; gl_Position=vec4(d.x,-d.y,0,1); }
  else { P=mix(box.xy,box.zw,z); gl_Position=vec4(P.x/size.x*2.-1.,1.-P.y/size.y*2.,0,1); } } `
// object frame: canvas pixels -> units of the object -> the swaying, squashed mug
const FRAME = `
uniform vec4 fO, fA, tA, tB; // fO origin px, unit px, chin | fA axis | tA cos sin of the sway, shift | tB pivot, stretch x y
vec2 face(vec2 P){ vec2 d=(P-fO.xy)/fO.z; return vec2(dot(d,fA.xy),dot(d,vec2(-fA.y,fA.x))); }
vec2 toMug(vec2 q){ q-=tA.zw+tB.xy; q=vec2(q.x*tA.x+q.y*tA.y,q.y*tA.x-q.x*tA.y); return q/tB.zw+tB.xy; }
vec2 pxOf(vec2 v){ return (fA.xy*v.x+vec2(-fA.y,fA.x)*v.y)*fO.z; } // a direction in units -> pixels
`
// output place -> camera place. The mouth: output lens (up, low lip) and the lips of the picture; between them is the hole
const WARP = `
uniform vec4 fL, mA, mB, fC, fN, fE, eyeK;
// fL up low cornerL cornerR of the picture | mA width up low round | mB rollUp rollLow raise shift | fC puffL puffR jowl blush | fN nose x y, swell, - | fE eye right, eye left | eyeK grow and squint of each
vec4 lens(vec2 q){ float x=q.x-mB.w, w=(x>0.?fA.w:fA.z)*mA.x, t=min(abs(x)/w,1.), c=(x>0.?fL.w:fL.z)+mB.z, m=pow(max(1.-t*t,0.),mA.w);
  return vec4(c+(mA.y-c)*m, c+(mA.z-c)*m, t, m); }
float holeAt(vec2 q){ vec4 l=lens(q); float v=min(q.y-l.x,l.y-q.y); return smoothstep(-1.,1.,v*fO.z)*smoothstep(.0,.006,l.y-l.x); }
vec2 warp(vec2 q){
  { vec2 e=q-fN.xy; float g=exp(-dot(e*vec2(1.,.9),e*vec2(1.,.9))/.0052); q-=e*clamp(.40*fN.z*g,-.3,.5); }
  for(int n=0;n<2;n++){ vec2 c=n==0?fE.xy:fE.zw, k=n==0?eyeK.xy:eyeK.zw, e=q-c; float g=exp(-dot(e*vec2(.8,1.),e*vec2(.8,1.))/.0075); q-=e*vec2(k.x,k.x-k.y)*g; }
  for(int n=0;n<2;n++){ float w=n==0?-fA.z:fA.w, k=n==0?fC.x:fC.y; vec2 e=q-vec2(w*1.75,-.015); float g=exp(-dot(e,e)/.0170); q-=e*clamp(.36*k*g,-.3,.55); q.y+=.030*max(k,0.)*g; }
  float x=q.x-mB.w*exp(-q.y*q.y/.03), s=x>0.?1.:-1., w=s>0.?fA.w:fA.z, wo=w*mA.x, a=abs(x); vec4 l=lens(vec2(x+mB.w,q.y)); float t2=l.z*l.z, cs=s>0.?fL.w:fL.z;
  float out1=max(max(l.x-q.y,q.y-l.y),0.), gy=1.-(q.y<l.x?smoothstep(.02,.125,out1):smoothstep(.03,.21,out1)), xs=a<wo?mix(a,a/mA.x,gy):a+(w-wo)*(1.-smoothstep(wo,wo+.24,a))*gy;
  float su=mix(fL.x,cs,t2), sl=mix(fL.y,cs,t2), hx=1.-smoothstep(wo,wo*2.2,a), y=q.y;
  if(q.y<l.x){ float d=l.x-q.y; y=q.y+(su-mB.x*l.w-l.x)*(1.-smoothstep(.012,.150,d))*hx; }
  else if(q.y>l.y){ float d=q.y-l.y, jaw=(fL.y+mB.y-mA.z)*(1.-smoothstep(.25,.58,a)), lip=(sl+mB.y*l.w-l.y)*hx, sh=mix(lip,jaw,smoothstep(0.,.24,d)); y=q.y+sh*(1.-smoothstep(fO.w*.80,fO.w+.30,d)); }
  else y=mix(su,sl,(q.y-l.x)/max(l.y-l.x,1e-4));
  return vec2(s*xs,y); }
`
// ---------- pass 1: the head takes the shape of the mug, the feelings are pushed up
const FS_SCENE = COMMON + FRAME + WARP + `in vec2 uv; flat in vec4 lit; flat in vec3 amb; out vec4 o;
uniform vec4 M, K, reach, jaw, glow; uniform vec4 cut; // the face is cut by the frame: left, right, top; stretch of the forehead // M mug: centre x, half width, brim, bottom | K what it holds: centre x, half width, top, bottom | reach left right top bottom | jaw share, from, to, cave | glow shadow, amber light, shape 0..1, -
vec2 content(vec2 b){ float v=(b.y-M.z)/(M.w-M.z), y=mix(K.z,K.w,v-cut.w*v*(1.-v)), n=1.-jaw.x*smoothstep(jaw.y,jaw.z,y); float u=(b.x-M.x)/M.y; return vec2(K.x+K.y*(u*n+glow.w*(1.-u*u)),y); }
float relief(vec2 q){ float h=0.;
  for(int n=0;n<2;n++){ float s=n==0?-1.:1., ww=n==0?fA.z:fA.w, k=n==0?fC.x:fC.y; vec2 p=vec2(q.x*s/ww,q.y), e=vec2((p.x-1.85)*.115,p.y+.030); h+=max(k,0.)*.046*exp(-dot(e*vec2(1.,1.25),e*vec2(1.,1.25))/.0070);
    float v=clamp((p.y+.155)/.235,0.,1.), d=(p.x*.115-max(mA.x-1.,0.)*.13*v-(.074+.092*pow(v,.62)))*.8; h+=min(max(mB.z*-9.,0.),.6)*sin(v*3.1416)*(-.012*exp(-d*d/.00022)+.009*exp(-pow((d-.026)/.022,2.))); }
  { vec2 e=q-fN.xy; h+=max(fN.z,0.)*.022*exp(-dot(e,e)/.0022); }
  return h; }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, bb=min(P,size-P)/min(size.x,size.y), q=face(P); float edge=smoothstep(0.,.05,min(bb.x,bb.y));
  vec2 m=toMug(q), lo=vec2(M.x-M.y,M.z), hi=vec2(M.x+M.y,M.w), b=clamp(m,lo,hi), dl=m-b, rr=vec2(dl.x<0.?reach.x:reach.y,dl.y<0.?reach.z:reach.w); float t=clamp(1.-length(dl/rr),0.,1.), f=t*mix(1.,t*(3.-2.*t),.35);
  vec2 a=q+f*((m-q)*edge+(content(b)-b)*glow.z);
  float held=0.; { float tb=clamp(1.-abs(dl.y)/rr.y,0.,1.), fb=tb*mix(1.,tb*(3.-2.*tb),.35), e=b.x-(1.-fb*edge)*(m.x-q.x)+fb*(content(b).x-b.x)*glow.z, x=dl.x>0.?max(a.x,e):dl.x<0.?min(a.x,e):a.x; held=max(smoothstep(.0,.016,abs(x-a.x)),(dl.x>0.?cut.y:cut.x)*smoothstep(.0,.02,abs(dl.x))*tb)*clamp(glow.z,0.,1.); if(dl.y<0.) held=max(held,cut.z*smoothstep(.0,.12,-dl.y)*smoothstep(0.,.35,t)*smoothstep(.20,.0,abs(dl.x))*clamp(glow.z,0.,1.)); a.x=x; } // the face never shows a second time beside the mug
  float far=1.-smoothstep(.62,.85,length(a-vec2(0,-.05))), e1=edge*far; vec2 s=mix(a,warp(a),e1), Q=fO.xy+(fA.xy*s.x+vec2(-fA.y,fA.x)*s.y)*fO.z; vec2 uq=vec2(Q.x/size.x,1.-Q.y/size.y); uq=mix(uq,clamp(uq,.010,.990),clamp(glow.z*4.,0.,1.)); uq=clamp(uq,.001,.999); vec3 c=lin(texture(cam,uq).rgb);
  { vec2 D=abs(content(b)-b)*glow.z/rr, o2=abs(dl); float k=smoothstep(.30,.62,max(D.x*smoothstep(0.,.10,o2.x),D.y*smoothstep(0.,.10,o2.y)*.6))*smoothstep(0.,.05,t)*smoothstep(1.,.9,t); k=max(k*clamp(glow.z,0.,1.),held); // stretched picture goes out of focus instead of smearing
    if(k>.01){ vec2 r=vec2(.022)*envK; vec3 z=envAt(uq,2.)*.28+(envAt(uq+r,2.)+envAt(uq-r,2.)+envAt(uq+vec2(r.x,-r.y),2.)+envAt(uq+vec2(-r.x,r.y),2.))*.18; z=mix(z,(envAt(uq,4.6)+envAt(uq,6.))*.45,held); c=mix(c,z,k); } }
  float e=1.6/fO.z, h=relief(a); vec2 g=vec2(relief(a+vec2(e,0))-h,relief(a+vec2(0,e))-h)/e; g/=1.+length(g)*.55; vec3 L=keyDir(lit); vec2 Lf=vec2(dot(L.xy,fA.xy),dot(L.xy,vec2(-fA.y,fA.x)));
  vec3 n=normalize(vec3(-g,1.)); float d=(dot(n.xy,Lf)+n.z*L.z)/L.z, sh=mix(1.,clamp(d,.15,1.8),.8); c*=mix(vec3(1),pow(vec3(max(sh,.02)),vec3(.85,1.05,1.1)),e1);
  // blood in the nose and the cheeks
  { float r=0.; vec2 u=a-fN.xy; r+=exp(-dot(u,u)/.0030)*1.1; for(int k=0;k<2;k++){ float w=k==0?-fA.z:fA.w; u=a-vec2(w*1.8,-.05); r+=exp(-dot(u,u)/.0075)*.75; } float l=lum(c); c=mix(c,(c*.5+l*.5)*vec3(1.55,.50,.42)+vec3(.02,0,0)*l,clamp(r*fC.w*e1,0.,.85)); }
  // open mouth: teeth, tongue, dark
  float hole=holeAt(a)*jaw.w*e1, live=0.; for(int n=0;n<2;n++){ vec2 u=(s-(n==0?fE.xy:fE.zw))/vec2(.074,.037); live=max(live,1.-smoothstep(.62,1.12,length(u))); } live=max(live*e1,hole); if(hole>.004){ vec4 l=lens(a); float in1=min(a.y-l.x,l.y-a.y), dep=smoothstep(0.,.045,in1), x=a.x-mB.w; vec3 dark=mix(lit.rgb*vec3(.10,.022,.018)+amb*vec3(.05,.012,.010),lit.rgb*vec3(.012,.002,.002),dep);
    float gap=mA.z-mA.y, tw=.034, tx=abs(fract(x/tw+.5)-.5)*2., th=.036-.004*x*x*90.-.004*pow(tx,6.), tt=smoothstep(.0,.0030,l.x+th-a.y)*smoothstep(.02,.05,gap)*smoothstep(.080,.100,(fA.z+fA.w)*.5*mA.x)*smoothstep(.66,.80,mA.w); vec3 tooth=(lit.rgb*.62+amb*.5)*vec3(1.,.93,.80)*(1.-.45*pow(tx,8.))*smoothstep(-.012,.030,a.y-l.x)*(1.-.5*smoothstep(.6,1.,l.z)); dark=mix(dark,tooth,tt);
    vec2 u=vec2(x/.075,(a.y-(l.y+.012))/.060); float tg=1.-dot(u*u,vec2(1.)); if(tg>0.){ vec3 N=normalize(vec3(u.x,u.y,sqrt(tg))); vec3 tc=vec3(.80,.24,.21)*(lit.rgb*max(dot(N,L),0.)*.7+amb*.4)*(1.-.35*exp(-x*x/.00005)); tc+=lit.rgb*pow(max(dot(N,normalize(L+vec3(0,0,1))),0.),40.)*.35; dark=mix(dark,tc,smoothstep(0.,.12,tg)*(1.-tt)); }
    c=mix(c,dark,hole); }
  // the heavy mug stands on the neck: shadow and the golden light that falls through the beer
  vec2 z=vec2(m.x-M.x,m.y-M.w+.055*pow((m.x-M.x)/M.y,2.)); float ws=M.y*.95, sx=smoothstep(ws+.16,ws-.10,abs(z.x)), below=smoothstep(-.03,.0,z.y);
  c*=1.-glow.x*.62*sx*below*exp(-max(z.y,0.)/.085); float sd=length(max(abs(m-(lo+hi)*.5)-(hi-lo)*.5,0.)); c*=1.-glow.x*.30*exp(-sd*sd/.006)*smoothstep(M.w+.03,M.w-.05,m.y);
  { vec2 u=z-vec2(-lit.w*.10,.13); float ca=exp(-dot(u*vec2(1.,1.5),u*vec2(1.,1.5))/.030), nz=texture(noiseT,m*vec2(1.3,.9)+tm*.05).r; c+=(c*1.6+.02*lit.rgb)*HONEY*glow.y*ca*(.45+1.1*nz*nz)*below; }
  o=vec4(sqrt(max(c,0.)),1.-live); } ` // alpha: where the eyes and the mouth are, the beer is clearer there

// ---------- the mug: glass, beer, foam behind the glass, dew
const FS_MUG = COMMON + FRAME + `in vec2 P; flat in vec2 eyeL; flat in vec4 lit; flat in vec3 amb; out vec4 o;
uniform vec4 M, LQ, LF, GL, SW, run[4]; uniform float thick, dents, capOn; // LQ level, slope, wave, phase | LF foam, dip, its x, its width | GL alpha, frost, dew, lace | SW swirl x y, amount, light | run x, head y, radius, tail | thick floor of glass
float level(float x){ float u=x/M.y, e=(x-LF.z)/LF.w; return LQ.x+LQ.y*x+LQ.z*(.6*sin(u*2.7+LQ.w)+.4*sin(u*5.3-LQ.w*1.6)+.18*sin(u*11.+LQ.w*2.3))+LF.y*exp(-e*e); }
// fizz: columns of rising bubbles; normal and cover
vec4 fizz(vec2 p, float cw, float r0, float sp, float seed, float top){ float ci=floor(p.x/cw), h=fract(sin((ci+seed)*12.9898)*43758.5453), h2=fract(h*91.7), h3=fract(h*317.3); if(h>.62) return vec4(0,0,0,0);
  float cr=mix(.030,.085,h2), v=sp*(.6+.8*h3), yy=p.y+v*tm, cj=floor(yy/cr), k=fract(sin((cj+ci*17.+seed)*78.233)*43758.5453), k2=fract(k*57.31); vec2 c=vec2((ci+.5+(h2-.5)*.5)*cw+.0030*sin(yy*70.+h*40.)+(k-.5)*.004,(cj+.3+.4*k)*cr);
  float up=clamp((p.y-top)/.7,0.,1.), r=r0*(.45+.75*k2*k2)*mix(1.25,.65,up); vec2 e=vec2(p.x,yy)-c; float d=length(e)/r; return vec4(e/r,1.-smoothstep(1.-1.6/(r*fO.z),1.,d),1.); }
void main(){
  vec2 m=toMug(face(P)); float px=fO.z, half_=(M.w-M.z)*.5, mid=(M.z+M.w)*.5, vy=clamp((m.y-M.z)/(M.w-M.z),0.,1.), hw=M.y*(1.-.030*vy+.022*smoothstep(.80,1.,vy)), x=m.x-M.x, u=x/hw, uu=min(u*u,1.), bow=.125*M.y, arc=bow*(1.-uu), yy=m.y-arc;
  float rc=yy>mid?.115:.02; vec2 dd=abs(vec2(x,yy-mid))-vec2(hw,half_)+rc; float sd=length(max(dd,0.))+min(max(dd.x,dd.y),0.)-rc, body=smoothstep(.7,-.7,sd*px);
  float ev=(m.y-M.z)/bow, el=sqrt(u*u+ev*ev), elg=length(vec2(u/hw,ev/bow))/max(el,.01), ed=(el-1.)/elg, oval=smoothstep(.7,-.7,ed*px), cover=max(body,oval); if(cover<.004) discard;
  float side=sign(lit.w+.001), cz=sqrt(1.-uu*.97), as=asin(clamp(u,-.999,.999))*hw; vec3 L=keyDir(lit), key=lit.rgb; vec2 U=vec2(P.x/size.x,1.-P.y/size.y);
  bool inside=yy<M.z; // through the open mouth of the mug the back wall is seen
  float wall=.055*M.y+.006, fl=M.w-thick, ns=smoothstep(M.w-.13,M.w,yy); vec3 N=normalize(vec3(u,ns*ns*1.1,cz+.05));
  // dew
  vec2 dv=vec2(as,yy)*1.9; vec4 dw=texture(dewT,dv); float dew=0.; vec2 dn=vec2(0); float hot=1.-exp(-pow(max(abs(x)/hw,0.)/.55,4.)); float clear=1.;
  float want=GL.z*(.15+.80*hot+.40*vy*vy); if(!inside){ dew=dw.z*step(dw.w,want); dn=(dw.xy*2.-1.)*dew; }
  if(!inside) for(int i=0;i<4;i++){ vec4 r=run[i]; if(r.z<=0.) continue; vec2 e=vec2(x-r.x-.004*sin(m.y*60.+float(i)*2.),m.y-r.y); float tr=smoothstep(r.z*.75,r.z*.45,abs(e.x))*step(e.y,0.)*step(-r.w,e.y); clear*=1.-tr; dew*=1.-tr; dn*=1.-tr; clear=mix(clear,1.,.45*tr); e.y*=e.y<0.?.62:1.; float d=length(e)/r.z; if(d<1.){ dn=e/r.z; dew=1.-smoothstep(.93,1.,d); } dn+=vec2(e.x/r.z*1.2,0)*tr*(1.-dew); }
  // what is behind this point: glass only, beer, floor
  float lv=level(x), surf=lv+arc*.96, xi=(abs(x)-(hw-wall)), rb=.10; vec2 fd=vec2(abs(x)-(hw-wall)+rb,yy-fl+rb); float isd=length(max(fd,0.))+min(max(fd.x,fd.y),0.)-rb; // < 0 in the hollow
  float hollow=smoothstep(.8,-.8,isd*px), wet=inside?0.:hollow*smoothstep(-.8,.8,(m.y-surf)*px)*step(LQ.x,fl+.02);
  float foamH=LF.x*(1.+.25*sin(u*3.+4.)*.6+.12*sin(u*9.+1.)), fr=hollow*(inside?0.:1.)*smoothstep(.8,-.8,(m.y-surf)*px)*smoothstep(-.8,.8,(m.y-surf+foamH)*px);
  vec2 off=vec2(0); vec2 w1=texture(noiseT,vec2(as*.9+.1*tm,m.y*.7+tm*.16)).rg-.5;
  vec2 dq=vec2(0); float dent=0.; if(dents>0.){ vec2 g=vec2(as/(hw*.52),(yy-M.z-.16)/.20), c=floor(g+.5); g-=c; if(c.y>-.5&&c.y<2.5&&!inside){ float rd=length(max(abs(g)-vec2(.22,.20),0.))/.24; dent=smoothstep(1.05,.9,rd); dq=max(abs(g)-vec2(.10),0.)*sign(g)*3.*dent*smoothstep(1.,.6,rd); N=normalize(N+vec3(dq*.45,0.)); } }
  off.x+=mix(0.,(u*(.86+.14*uu)-u)*hw,wet); off+=w1*.020*wet*(1.+2.5*SW.z); off.x-=.20*hw*pow(abs(u),9.)*sign(u)*hollow; off+=dq*.03; off-=dn*.050*dew;
  if(!inside&&isd>0.) off=vec2(-sign(x)*(.05+.10*smoothstep(0.,wall,isd))*step(0.,xi),-(.05+.16*smoothstep(fl-.02,M.w,yy))*smoothstep(fl-.08,fl,yy))-dn*.04*dew;
  vec3 bg=behind(P+pxOf(off)); vec3 c=bg;
  float glowK=SW.w, deep=1.-.35*smoothstep(-.2,1.,1.-vy); // the lamp behind the beer
  vec3 beerGlow=(key*.85+amb*.55)*AMBER;
  // empty glass is a little cooler and darker at the sides
  c*=mix(vec3(1),vec3(.80,.86,.86),.55*pow(abs(u),3.));
  if(wet>.0){
    float edgeD=pow(abs(x)/(hw-wall),3.6), path=mix(.0,1.25,edgeD)+.22*vy, l0=lum(bg);
    vec2 Q=P+pxOf(off); vec2 qu=clamp(vec2(Q.x/size.x,1.-Q.y/size.y),.01,.99); float wide=lum(textureLod(env,qu,4.4).rgb), ref=pow(wide*wide+.002,.74)*pow(lum(key)*.32+lum(amb)*.35+.002,.26)+.004, v=clamp(l0/ref*.52,0.,1.6); v=v/(1.+.22*v); // the face in the beer: its own light and shade against the light around it
    vec3 T=exp(-vec3(.14,.62,1.9)*path);
    vec3 b=(mix(mix(vec3(.060,.012,.001),vec3(.78,.32,.022),smoothstep(0.,.42,v)),vec3(1.34,.88,.20),smoothstep(.28,1.05,v))*(lum(key)*.72+lum(amb)*.4+.05)+bg*vec3(.30,.16,.03))*T;                                     // the face, seen through amber
    { float E=1.-texture(scene,qu).a; if(E>.004){ float w=clamp(mix(l0/(m.x<SW.x?eyeL.x:eyeL.y)*.42,l0/ref*.72,smoothstep(.16,.10,abs(m.y-SW.y))),0.,1.5); vec3 ch=min(bg/max(l0,.004),vec3(2.2)); // eyes, teeth and tongue: whites stay white, pupils dark, only a tint of amber
      vec3 e=mix(vec3(.022,.009,.003),vec3(1.22,1.,.66),smoothstep(.06,.95,w))*mix(vec3(1),ch,.28)*(lum(key)*.80+lum(amb)*.45+.06)*exp(-vec3(.05,.22,.62)*path); b=mix(b,e,E*.86); } }
    float lamp=exp(-pow((x/hw+side*.18)/.62,2.))*mix(.55,1.,smoothstep(0.,1.,vy)); b+=beerGlow*vec3(1.,.92,1.)*(.02+.13*lamp)*glowK*(1.-.75*edgeD);
    b+=beerGlow*HONEY*.40*glowK*exp(-max(m.y-surf,0.)/.055)*(1.-.6*edgeD);         // light under the foam
    b*=1.-.45*smoothstep(.80,1.,abs(x)/(hw-wall)); b+=beerGlow*.50*glowK*smoothstep(.022,.0,abs(abs(x)-(hw-wall-.020)))*(.3+.7*smoothstep(-1.,1.,-side*u));
    float cs=texture(noiseT,vec2(as*1.4+w1.x*.3,m.y*.55-tm*.10)).b; b*=.94+.14*cs;
    for(int i=0;i<3;i++){ vec4 z=i==0?fizz(vec2(as,m.y),.030,.0062,.34,3.,surf):i==1?fizz(vec2(as*1.08,m.y),.021,.0040,.26,41.,surf):fizz(vec2(as*1.2,m.y),.015,.0025,.19,97.,surf); if(z.z<=0.) continue; float k=z.z*(i==0?1.:i==1?.85:.6)*(.35+.65*smoothstep(.25,.75,abs(u)+.25*float(i==0))); vec2 n=z.xy; float r2=dot(n,n);
      vec3 bub=b*mix(1.25,.42,smoothstep(.35,.95,r2)*smoothstep(.6,-.7,n.y+.2))+beerGlow*vec3(1.,1.15,1.6)*(.65*smoothstep(.45,.95,r2)*smoothstep(-.1,.8,n.y))*glowK+key*vec3(1.,.95,.8)*smoothstep(.30,.10,length(n-vec2(side*.38,-.42)))*1.0; b=mix(b,bub,k); }
    c=mix(c,b,wet); }
  // glass walls and the heavy floor
  if(!inside&&isd>-.004){ float full=smoothstep(.02,.12,fl-LQ.x)*glowK, ed1=clamp(isd/wall,0.,1.); vec3 g=bg*mix(vec3(.80,.85,.84),vec3(.42,.46,.46),smoothstep(.55,1.,ed1)*step(0.,xi));
    float fy=smoothstep(fl,M.w,yy), rip=texture(noiseT,vec2(as*.55,fy*.30+.2)).g, fac=.5+.5*cos(as/hw*17.); vec3 gw=g+beerGlow*full*.55*smoothstep(wall,0.,isd)*smoothstep(surf-.02,surf+.02,m.y); { float up=exp(-fy*3.); g=bg*(.42+.35*fac)+beerGlow*full*(up*.95+.42*smoothstep(.55,.75,rip+.12*fac)*(1.-fy*.5))+(key*.45+amb*.5)*(smoothstep(.62,.70,rip)*smoothstep(.9,.5,fy)*.35+.55*smoothstep(.10,.0,abs(fy-.80-.03*fac))*(.4+.6*fac)); g*=1.-.55*smoothstep(.10,.0,abs(fy-.03)); g*=1.-.45*pow(abs(u),4.); }
    g=mix(gw,g,smoothstep(fl-.075,fl+.005,yy));
    c=mix(c,g,smoothstep(-.8,.8,isd*px)); }
  // foam behind the glass, its flat top, scraps left on the wall
  float tl=surf-foamH, diskY=(m.y-(lv-foamH))/(bow*.96), disk=hollow; float hb=clamp(fl-LQ.x+LF.x,0.,.10), nar=.10-sqrt(max(.01-(.10-hb)*(.10-hb),0.)); disk=smoothstep(1.02,.99,sqrt(u*u/pow(1.-(wall+nar)/hw,2.)+diskY*diskY))*step(m.y,tl+.004)*step(.001,LF.x);
  if(disk>0.){ vec4 t=texture(foamT,vec2(x,m.y*4.5)*2.4), n2=texture(noiseT,vec2(x,m.y*4.)*1.1); vec3 n=normalize(vec3((t.xy-.5)*.7+(n2.rg-.5)*1.4,.55)+vec3(0,-.75,0)); float ao=.55+.45*smoothstep(-1.,.5,diskY); c=mix(c,foamLit(n,L,key,amb,ao,mix(1.,t.z,.7)),disk); }
  float lace=0.; if(GL.w>0.&&!inside){ vec4 a=texture(noiseT,vec2(as*.75,m.y*.9)+.37), t=texture(foamT,vec2(as,m.y)*3.); float v=a.r*.55+a.g*.45+(t.w-.35)*.34-(1.-.20*GL.w)+.26; lace=smoothstep(.0,.05,v)*(.35+.65*smoothstep(.0,.16,v))*hollow*smoothstep(0.,-.05,m.y-tl)*GL.w*.9; }
  float ff=max(fr,lace); if(ff>0.){ float up=clamp((surf-m.y)/max(foamH,.001),0.,1.); vec2 fv=vec2(as,m.y-lv*.9); vec4 t=texture(foamT,fv*2.7), t2=texture(foamT,fv*1.25+.3), n2=texture(noiseT,fv*1.3); float low=(1.-smoothstep(.0,.30,up))*step(lace,fr);
    vec2 s=(t.xy-.5)*mix(.55,.9,low)+(t2.xy-.5)*low*1.2+(n2.rg-.5)*.45; vec3 n=normalize(vec3(u*.85+s.x,s.y,cz)); float ao=(.72+.28*smoothstep(1.,.75,up))*(1.-.35*smoothstep(.75,1.,abs(u)))*(.80+.20*smoothstep(0.,.3,up)); vec3 f=foamLit(n,L,key,amb,ao,mix(1.,t.z*mix(1.,t2.z,low),.60+.4*low));
    f=mix(f,f*HONEY*1.1+beerGlow*.22*glowK,low*.62); c=mix(c,f,ff*(1.-.25*step(fr,lace))); c+=key*pow(max(dot(n,normalize(L+vec3(0,0,1))),0.),60.)*.10*ff*t.w; }
  // frost and dew on the outside
  if(!inside){ float fog=texture(noiseT,vec2(as,yy)*1.7+.2).g, fz=GL.y*clear*(1.-dew)*clamp(hot*.75+.45*vy*vy+.10,0.,1.)*(.55+.7*fog); vec3 mist=(key*(.30+.30*max(dot(N,L),0.))+amb*.75)*vec3(.95,.98,1.); c=mix(c,mist,clamp(fz*.62,0.,.85));
    if(dew>.0){ float r2=dot(dn,dn); vec3 n=normalize(vec3(dn,sqrt(max(1.-r2,.02)))); c=mix(c,c*mix(1.18,.50,smoothstep(.45,1.,r2)*smoothstep(.5,-.6,dn.y))+(beerGlow*.35*wet+key*.05)*smoothstep(.2,.9,dn.y),dew); float sp=smoothstep(.34,.18,length(dn-vec2(side*.36,-.40))); c+=(key*1.15+amb*.3)*sp*dew; }
    c*=1.-.22*(1.-dew)*texture(dewT,dv-vec2(side*.004,.008)).z*step(texture(dewT,dv-vec2(side*.004,.008)).w,want)*clear; }
  // reflections of the room: fresnel, a tall soft window, a thin line on the other side
  if(!inside){ float fz=.035+.75*pow(1.-clamp(N.z,0.,1.),3.5); c+=mirror(U,reflect(vec3(0,0,-1),N),1.8)*fz*.85*(1.-.5*ff);
    float ys=smoothstep(M.z+.045,M.z+.075,yy)*smoothstep(M.w-.115,M.w-.165,yy), w=u*side, wob=.012*(w1.x), s1=smoothstep(.052,.040,abs(w-.700+wob))*ys, s2=smoothstep(.013,.006,abs(w-.600+wob))*ys, s3=smoothstep(.020,.008,abs(w+.835))*ys; s1*=1.-.75*smoothstep(.006,.0,abs(yy-mix(M.z,M.w,.40)));
    vec3 lamp=key*.95+amb*.45; c+=lamp*(s1*mix(.50,.22,vy)+s2*.30+s3*.34)*mix(1.,.55,dew)*(1.-.35*GL.y)*(1.-.6*dents); if(dents>0.) c+=lamp*(pow(max(dot(N,normalize(L+vec3(0,0,1))),0.),46.)*.9*dent+.08*smoothstep(.6,1.4,length(dq)*2.)*dent); }
  // the rim: a round glass bead
  { float rr=.0135, t=abs(ed+.004)/rr; if(t<1.){ float z=sqrt(1.-t*t); vec2 g=vec2(u/hw,ev/bow); g/=length(g)+1e-4; vec3 n=normalize(vec3(g*(ed+.004)/rr,z)); vec3 b=behind(P-pxOf(n.xy*.03))*mix(vec3(.88,.92,.9),vec3(.32,.35,.35),t*t*t); b+=mirror(U,reflect(vec3(0,0,-1),n),1.5)*(.06+.6*pow(1.-n.z,3.)); float hl=pow(max(dot(n,normalize(L+vec3(0,0,1))),0.),24.); b+=key*hl*(.35+.9*exp(-pow((u-side*.5)/.22,2.))); float cv=smoothstep(1.,.75,t); c=mix(c,b,cv*(.55+.45*step(0.,ev))); } }
  if(!inside) c*=1.-capOn*.42*exp(-max(yy-M.z-.10*M.y*2.,0.)/.035); // shadow of the cap
  c=c/(1.+.10*max(lum(c)-.6,0.)); o=vec4(sqrt(max(c,0.)),1.)*cover*GL.x; } `

// ---------- glass handle: a tube along a rounded box
const FS_HANDLE = COMMON + FRAME + `in vec2 P; flat in vec4 lit; flat in vec3 amb; out vec4 o; uniform vec4 hA, hB; // centre, half size | tube, corner, amber, alpha
void main(){ vec2 m=toMug(face(P)), p=m-hA.xy; vec2 d=abs(p)-hA.zw+hB.y; float sd=length(max(d,0.))+min(max(d.x,d.y),0.)-hB.y; vec2 g=max(d.x,d.y)>0.?normalize(max(d,0.)+1e-5)*sign(p):(d.x>d.y?vec2(sign(p.x),0.):vec2(0.,sign(p.y)));
  float r=hB.x*(1.+.10*sin(atan(p.y,p.x+1e-5)*2.)), v=sd/r, cov=smoothstep(.7,-.7,(abs(sd)-r)*fO.z); if(cov<.004) discard;
  float z=sqrt(max(1.-v*v,0.)), side=sign(lit.w+.001); vec3 N=normalize(vec3(g*v,z+.03)), L=keyDir(lit); vec2 U=vec2(P.x/size.x,1.-P.y/size.y); float a=abs(v);
  vec3 bg=behind(P-pxOf(N.xy*r*2.6*(.4+a))), c=bg*mix(vec3(.93,.96,.95),vec3(.26,.29,.29),smoothstep(.55,.97,a)); c*=1.-.30*smoothstep(.10,.0,abs(a-.46));
  c+=(lit.rgb*.8+amb*.5)*AMBER*hB.z*(.14+.42*smoothstep(.30,.05,abs(v))*(.6+.4*dot(g,-normalize(L.xy+1e-4))));
  c+=mirror(U,reflect(vec3(0,0,-1),N),1.6)*(.05+.75*pow(1.-clamp(N.z,0.,1.),3.)); float l2=dot(g,normalize(L.xy+1e-4));
  c+=(lit.rgb*1.1+amb*.4)*(smoothstep(.10,.05,abs(v-.52))*smoothstep(.05,.8,l2)+smoothstep(.10,.05,abs(v+.52))*smoothstep(.05,.8,-l2))*.85+(lit.rgb+amb*.4)*(smoothstep(.055,.02,abs(v+.68))*smoothstep(.2,.95,l2)+smoothstep(.055,.02,abs(v-.68))*smoothstep(.2,.95,-l2))*.40;
  o=vec4(sqrt(max(c,0.)),1.)*cov*hB.w; } `

// ---------- foam (kind 0) or beer (kind 1): paraboloids melted together
const BLOBS = 32
const FS_BLOB = COMMON + FRAME + `in vec2 P; flat in vec4 lit; flat in vec3 amb; out vec4 o; uniform vec4 B[${BLOBS}]; uniform int count; uniform float kind, melt, fluff; uniform vec2 grain; uniform vec4 rim; // rim: centre x, half width, brim, how much of the foam below it is hidden in the glass
void main(){ vec2 m=toMug(face(P)); float sum=0., top=0.; vec2 g=vec2(0);
  for(int i=0;i<${BLOBS};i++){ if(i>=count) break; vec4 b=B[i]; vec2 e=m-b.xy; float ir=1./b.w, h=b.z+b.w-dot(e,e)*ir, w=exp(clamp(h*melt,-40.,40.)); sum+=w; top=max(top,w); g-=2.*e*ir*w; }
  float h=log(sum+1e-30)/melt; g/=sum+1e-30; if(h<-.03) discard; float join=top/sum;
  vec3 L=keyDir(lit), key=lit.rgb; vec2 U=vec2(P.x/size.x,1.-P.y/size.y); float side=sign(lit.w+.001);
  if(kind<.5){
    vec2 v=m-grain; vec4 t=texture(foamT,v*4.6), t2=texture(foamT,v*2.1+.4), a=texture(noiseT,v*1.5), b=texture(noiseT,v*3.6+.3);
    h+=((a.r-.5)*.040+(b.g-.5)*.007)*fluff+(t.w-.35)*.004; float steep=length(g), cov=smoothstep(-.6,.8,h/max(steep,.5)*fO.z); { float u=(m.x-rim.x)/rim.y; cov*=1.-rim.w*smoothstep(-.8,.8,(m.y-.125*rim.y*(1.-u*u)-rim.z)*fO.z); } if(cov<.004) discard;
    float e=.012; vec2 ga=vec2(texture(noiseT,(v+vec2(e,0))*1.5).r-a.r,texture(noiseT,(v+vec2(0,e))*1.5).r-a.r)/e*.040, gb=vec2(texture(noiseT,(v+vec2(e,0))*3.6+.3).g-b.g,texture(noiseT,(v+vec2(0,e))*3.6+.3).g-b.g)/e*.007;
    float crease=smoothstep(.34,.80,join); vec2 s=g*mix(.52,.70,crease)+(ga*.45+gb*.22)*fluff; vec3 N=normalize(vec3(-s-(t.xy-.5)*.55-(t2.xy-.5)*.42,1.));
    float ao=mix(fluff>1.1?.90:.86,1.,crease)*mix(.70,1.,smoothstep(.0,.045,h))*(.90+.20*a.r); vec3 c=foamLit(N,L,key,amb,ao,mix(1.,t.z,.66)*mix(1.,t2.z,.34));
    c+=key*pow(max(dot(N,normalize(L+vec3(0,0,1))),0.),70.)*.16*t.w;
    c+=CREAM*(amb*.5+key*.16)*pow(1.-N.z,3.)*.5; // thin edges let the light through
    o=vec4(sqrt(max(c,0.)),1.)*cov;
  } else {
    float w=(texture(noiseT,m*1.6-vec2(0,tm*.9)).r-.5); h+=w*.012; float steep=length(g), cov=smoothstep(-.5,.7,h/max(steep,.5)*fO.z); if(cov<.004) discard; float k=1./(1.+steep*.55); vec3 N=normalize(vec3(-g*k+vec2(w,-w)*.25,.62)); float d=clamp(h/.09,0.,1.6);
    vec3 c=behind(P-pxOf(N.xy*(.035+.05*d))); c=(c*.6+lum(c)*.5)*exp(-vec3(.06,.32,1.7)*(.20+.8*d))*1.7+(key*.9+amb*.6+.03)*HONEY*(.30+.95*smoothstep(-.3,.9,dot(N,normalize(vec3(-L.xy,.35))))); c*=1.-.22*smoothstep(.55,.2,N.z);
    c+=mirror(U,reflect(vec3(0,0,-1),N),1.6)*(.05+.7*pow(1.-clamp(N.z,0.,1.),3.)); float nh=max(dot(N,normalize(L+vec3(0,0,1))),0.); c+=key*(smoothstep(.955,.975,nh)*1.3+pow(nh,16.)*.25); c+=key*HONEY*smoothstep(.93,.97,dot(N,normalize(vec3(-L.x,.5,.8))))*.35;
    o=vec4(sqrt(max(c,0.)),1.)*cov; } } `

// ---------- the other mug comes from a tile: smear of the motion, shadow
const TCOVER = .62
const FS_TILE = COMMON + `in vec2 P; flat in vec4 lit; flat in vec3 amb; uniform sampler2D tile; uniform vec4 at, ax, move; out vec4 o; // at centre px, unit px, shadow | ax axis | move smear px
vec4 take(vec2 p){ vec2 d=(p-at.xy)/(at.z*${TCOVER.toFixed(3)}), q=vec2(dot(d,ax.xy),-dot(d,vec2(-ax.y,ax.x))); vec2 b=step(abs(q),vec2(1)); return texture(tile,q*.5+.5)*b.x*b.y; }
void main(){ vec4 c=vec4(0); if(dot(move.xy,move.xy)<9.) c=take(P); else { for(int i=0;i<12;i++) c+=take(P+move.xy*((float(i)+.5)/12.-.5)); c/=12.; }
  vec2 d=(P-vec2(-lit.w*.05,.07)*at.z-at.xy)/(at.z*${TCOVER.toFixed(3)}), q=vec2(dot(d,ax.xy),-dot(d,vec2(-ax.y,ax.x))), b=1.-smoothstep(.85,1.1,abs(q)); float sh=textureLod(tile,q*.5+.5,5.).a*b.x*b.y*at.w; o=vec4(c.rgb+(1.-c.a)*sh*vec3(.30,.15,.05),c.a+(1.-c.a)*sh); } `

// ---------- drops of beer (kind 0), flakes of foam (1), the bubble (2), a flash (3)
const VS_DROP = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; uniform sampler2D lightT, env; out vec2 z; flat out vec4 k; flat out vec3 amb; flat out float al, r, kd; // place, radius, alpha | motion, slot, kind
void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; r=a.z; al=a.w; kd=b.w; k=texelFetch(lightT,ivec2(int(b.z),0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; vec2 p=z*(a.z+1.5); float l=length(b.xy); if(l>.1){ vec2 e=b.xy/l; float s=dot(p,e); p+=e*s*min(l/a.z*1.1,2.4); } p+=a.xy; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_DROP = COMMON + `in vec2 z; flat in vec4 k; flat in vec3 amb; flat in float al, r, kd; out vec4 o;
void main(){ float d=length(z)*(r+1.5); vec2 v=z*(r+1.5)/max(r,1.), P=vec2(gl_FragCoord.x,size.y-gl_FragCoord.y), u=gl_FragCoord.xy/size; vec3 L=keyDir(k); float cov=1.-smoothstep(r-1.,r+1.,d), zz=sqrt(max(1.-dot(v,v),0.)), side=sign(k.w+.001);
  if(kd>2.5){ float f=max(1.-length(z),0.); vec2 a=abs(z); float s=exp(-dot(z,z)*150.)*1.5+exp(-dot(z,z)*14.)*.35+(exp(-a.y*70.)*exp(-a.x*3.5)+exp(-a.x*70.)*exp(-a.y*3.5)); vec2 e=abs(vec2(z.x+z.y,z.x-z.y))*.7071; s+=(exp(-e.y*60.)*exp(-e.x*6.)+exp(-e.x*60.)*exp(-e.y*6.))*.6; o=vec4(vec3(1.,.93,.74)*s*f*f*al,0.); return; }
  if(cov<.01) discard;
  if(kd>1.5){ vec3 N=normalize(vec3(v,zz+.02)); float r2=dot(v,v), film=texture(noiseT,v*.16+vec2(tm*.10,.3)).r; vec3 thin=.5+.5*cos(6.2832*(film*1.6+r2*1.1+vec3(.0,.33,.67))); vec3 c=behind(P-N.xy*r*.10); float f=.05+.80*pow(1.-clamp(N.z,0.,1.),2.2);
    vec3 e=mirror(u,reflect(vec3(0,0,-1),N),1.5)+mirror(u,reflect(vec3(0,0,-1),N*vec3(-.8,-.8,1.)),2.)*.6; c=mix(c,c*.72,smoothstep(.72,.96,r2)); c+=(e*.8+(k.rgb*.35+amb*.3))*mix(vec3(1),thin*1.5,.55)*f; vec2 w=v-vec2(side*.42,-.46); w=vec2(w.x*.8+w.y*side*.6,w.y*.8-w.x*side*.6); float win=smoothstep(.17,.12,abs(w.x))*smoothstep(.10,.06,abs(w.y)); win*=1.-.6*smoothstep(.02,.0,abs(w.x)); c+=k.rgb*win*1.2+k.rgb*smoothstep(.14,.05,length(v+vec2(side*.45,-.50)))*.55; o=vec4(sqrt(max(c,0.)),1.)*cov*al; return; }
  if(kd>.5){ vec4 t=texture(foamT,z*r/size.y*2.2+fract(r*.37)); vec2 n0=z+(texture(noiseT,z*.12+fract(r*.71)).rg-.5)*1.1; float q=length(n0); cov=1.-smoothstep(1.-2.5/max(r,3.),1.,q*1.12); if(cov<.01) discard; vec3 N=normalize(vec3(n0+(t.xy-.5)*.8,sqrt(max(1.-q*q,.05)))); o=vec4(sqrt(foamLit(N,L,k.rgb,amb,.70+.3*N.z,mix(1.,t.z,.6))),1.)*cov*al; return; }
  vec3 N=normalize(vec3(v,zz+.05)); vec3 c=behind(P-N.xy*r*1.6); c=(c*.6+lum(c)*.5)*vec3(1.5,.95,.20)*(.8+.7*max(N.y,0.))+(k.rgb*.8+amb*.5+.02)*HONEY*(.34+.95*smoothstep(-.3,.9,dot(N,normalize(vec3(-L.xy,.35))))); c*=mix(.66,1.,smoothstep(.0,.55,zz)); if(kd>.1){ c=behind(P-N.xy*r)*1.05+(k.rgb*.5+amb*.3)*pow(1.-N.z,2.); cov*=.55; } float nh=max(dot(N,normalize(L+vec3(0,0,1))),0.); c+=k.rgb*pow(nh,70.)*1.3+mirror(u,reflect(vec3(0,0,-1),N),2.)*(.05+.6*pow(1.-N.z,3.));
  o=vec4(sqrt(max(c,0.)),1.)*cov*al; } `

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
function target(gl, w, h, format, mip, wrap) {
  const fb = gl.createFramebuffer(), tex = gl.createTexture(); gl.bindFramebuffer(gl.FRAMEBUFFER, fb); gl.bindTexture(gl.TEXTURE_2D, tex)
  gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, format, w, h)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, wrap ? gl.REPEAT : gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, wrap ? gl.REPEAT : gl.CLAMP_TO_EDGE)
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('beer: framebuffer')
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

// ---------------------------------------------------------------- one face, its mug and its friend's mug
const HANDLE = .205                                              // how far the handle stands out, face heights
class Face {
  constructor(id, seed) { const chance = k => hash(hash(seed * 7919 + id * 104729, k * 15485863) * 1e6, k * 31 + 7); this.id = id; this.has = false; this.lost = 0; this.raw = new Float32Array(478 * 3); this.S = 1; this.ox = this.oy = 0; this.ex = 1; this.ey = 0; this.vx = this.vy = 0; this.ax = 0; this.seed = seed * 7 + id; this.coin = chance(1) < .5 ? -1 : 1; this.dir = this.coin
    this.drip = mix(.80, .90, chance(2)); this.tipsy = mix(1.02, 1.2, chance(3)); this.phase = chance(4) * 6; this.pick = k => chance(k + 40); this.fitted = null; this.tilt = 0; this.tiltV = 0; this.wave = 0; this.last2 = null; this.B = new Float32Array(BLOBS * 4); this.n = 0; this.run = new Float32Array(16); this.hitAt = null }
  across(i) { return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S }
  down(i) { return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S }
  toScreen(x, y) { return [this.ox + (x * this.ex - y * this.ey) * this.S, this.oy + (x * this.ey + y * this.ex) * this.S] }
  // mug space -> canvas
  mugToScreen(x, y) { const s = this.sway; x = (x - s.px) * s.sx; y = (y - s.py) * s.sy; return this.toScreen(x * s.c - y * s.s + s.px + s.x, x * s.s + y * s.c + s.py + s.y) }
  update(p, dt, W, H) {
    const r = this.raw; for (let i = 0; i < r.length; i++) r[i] = p[i]; const px = this.ox, py = this.oy
    const v = (a, b, k) => r[b * 3 + k] - r[a * 3 + k]; let xx = v(234, 454, 0), xy = v(234, 454, 1), xz = v(234, 454, 2)
    const yx = v(10, 152, 0), yy = v(10, 152, 1), yz = v(10, 152, 2); this.S = Math.sqrt(yx * yx + yy * yy + yz * yz) || 1
    this.ox = (r[78 * 3] + r[308 * 3] + r[13 * 3] + r[14 * 3]) / 4; this.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[13 * 3 + 1] + r[14 * 3 + 1]) / 4; const e = Math.hypot(xx, xy) || 1; this.ex = xx / e; this.ey = xy / e
    const vx = this.has ? (this.ox - px) / dt : 0; this.ax = this.has ? clamp((vx - this.vx) / dt / this.S, -25, 25) : 0; this.vx = vx; this.vy = this.has ? (this.oy - py) / dt : 0
    this.wl = Math.max(-this.across(78), .035) * 1.04; this.wr = Math.max(this.across(308), .035) * 1.04; this.yl = this.down(78); this.yr = this.down(308); this.up = this.down(13); this.low = this.down(14); if (this.low < this.up) this.low = this.up = (this.low + this.up) / 2
    this.chin = this.down(152); this.nose = [this.across(1), this.down(1) + .01]; const eye = (a, b) => [(this.across(a) + this.across(b)) / 2, (this.down(a) + this.down(b)) / 2]; this.eyes = [...eye(159, 145), ...eye(386, 374)]
    this.fit(dt, W, H); this.has = true; this.lost = 0 }
  // the mug: natural size of the head, but the handle and the foam must be in the frame
  fit(dt, W, H) {
    const S = this.S, l = this.across(234), r = this.across(454), brow = (this.down(105) + this.down(334)) / 2, fl = -this.ox / S, fr = (W - this.ox) / S, ft = -this.oy / S, fb = (H - this.oy) / S
    let cx = (l + r) / 2, w = (r - l) / 2 * 1.02, top = mix(brow, this.down(10), .95), low = this.chin + .012; const c0 = cx, w0 = w
    if (!this.has) { const a = c0 - w0 - fl, b = fr - c0 - w0; this.dir = Math.abs(a - b) > .12 ? (b > a ? 1 : -1) : this.coin }
    const kl = Math.max(cx - w, fl + .01), kr = Math.min(cx + w, fr - .01), kt = Math.max(top, ft + .02), kb = Math.min(low, fb - .02), kc = (kl + kr) / 2, kw = Math.max((kr - kl) / 2, .1)
    const grip = Math.min(HANDLE, (fr - fl) * .25); this.grip = grip; const base = .080; let yb = Math.min(low + base, fb - .015), yt = Math.max(kt, ft + .25); const room = fr - fl - grip - .05
    let hw = Math.min(w0 * 1.03, room / 2, (yb - yt) * .60); hw = Math.max(hw, .17); const kx = Math.max(kw / hw, 1); yt = Math.max(yt, yb - base - (kb - kt) / Math.sqrt(kx))
    let mx = clamp(c0, fl + .03 + hw, fr - .03 - hw); if (this.dir > 0) mx = Math.min(mx, fr - .015 - grip - hw); else mx = Math.max(mx, fl + .015 + grip + hw)
    const f = [mx, hw, yt, yb, kc, kw, kt, kb + base * (kb - kt) / (yb - base - yt), cx, clamp((((this.eyes[0] + this.eyes[2]) / 2 + this.nose[0]) / 2 - kc) / kw * .75, -.30, .30), .72 * clamp((.36 - ((this.eyes[1] + this.eyes[3]) / 2 - kt) / (kb - kt)) / .26, 0, 1)], k = this.fitted ? 1 - Math.exp(-dt * 9) : 1; this.fitted = this.fitted ? this.fitted.map((v, i) => mix(v, f[i], k)) : f; this.frame = [fl, fr, ft, fb]; this.cut = [smooth(-.02, .05, fl + .02 - (c0 - w0)), smooth(-.02, .05, c0 + w0 - fr + .02), smooth(-.02, .10, ft + .02 - top)]; this.base = base }

  story(t, dt, W, H) {
    const {dir} = this, sd = -dir, [mx, hw, yt, yb, kc, kw, kt, kb] = this.fitted, [fl, fr, ft, fb] = this.frame
    // ---------- the glass
    const on = step01(T.glass, T.glass + .24, t), g0 = back(on, 2.2), off = step01(T.off, T.plain, t); this.g = t < T.off ? g0 : (1 - back(off, 2.4)); this.alpha = smooth(T.glass, T.glass + .16, t) * (1 - smooth(T.off + .02, T.off + .15, t)); const g = clamp(this.g, 0, 1)
    this.M = [mix(kc, mx, this.g), mix(kw, hw, this.g), mix(kt, yt, this.g), mix(kb, yb, this.g)]; this.K = [kc, kw, kt, kb]
    const M = this.M, R = (e, d) => Math.min(d, Math.max(e, .02)); this.reach = [R(M[0] - M[1] - fl, .55), R(fr - M[0] - M[1], .55), R(M[2] - ft, .50), R(fb - M[3], .40)]
    // ---------- the sway of the whole head
    const tip = bump(t, T.sway, T.sway + .30, T.enter + .10, T.pull + .06), w = (t - T.sway) * 6.2832 * this.tipsy; let a = tip * .085 * Math.sin(w) * dir, x = tip * .045 * Math.sin(w - .5) * dir, y = tip * .010 * (1 - Math.cos(w * 2)), sx = 1, sy = 1
    const lean = bump(t, T.pull - .06, T.pull + .08, T.hit - .07, T.hit), slam = bump(t, T.hit - .07, T.hit, T.hit + STOP, T.hit + STOP + .10), th = t - T.hit - STOP; a += -sd * .10 * lean + sd * .075 * slam; x += -sd * .055 * lean + sd * .040 * slam
    if (th > 0) { a += -sd * .13 * Math.exp(-th * 5.5) * Math.sin(th * 17); x += -sd * .055 * Math.exp(-th * 6) * Math.sin(th * 20); y -= .018 * Math.exp(-th * 7) * Math.sin(th * 24); sx += .035 * Math.exp(-th * 8) * Math.sin(th * 40) }
    if (t > T.hit && t < T.hit + STOP) { const q = (Math.floor((t - T.hit) * 60) & 1 ? 1 : -1) * .006; x += q; y -= q * .6; sx *= .975; sy *= 1.012 } // the frozen blow trembles
    { const u = 1 - on; sy *= 1 + .10 * ringS(t, T.glass + .12, 9, 30); sx *= 1 - .07 * ringS(t, T.glass + .12, 9, 30); const h = ringS(t, T.handle + .12, 10, 32); x -= dir * .012 * h; const z = ringS(t, T.off + .06, 9, 34); sx *= 1 + .05 * z; sy *= 1 - .06 * z }
    // ---------- gulps
    let open = 0, full = 0, side = 0, drunk = 0; for (let i = 0; i < 3; i++) { const s = t - T.gulp - i * T.every; open = Math.max(open, bump(s, -.05, .05, .13, .19)); full = Math.max(full, bump(s, .10, .18, .25, .33)); side += bump(s, .10, .18, .25, .33) * (i & 1 ? 1 : -1); drunk += smooth(.02, .24, s) / 3; const e = bump(s, .02, .12, .18, .30); y -= .020 * e; sy *= 1 + .030 * e; a -= dir * .012 * e; sy *= 1 - .030 * ringS(t, T.gulp + i * T.every + .24, 12, 34) }
    // ---------- hiccup
    const sq = bump(t, T.hic - .13, T.hic - .03, T.hic - .005, T.hic + .02), hop = t < T.hic ? 0 : t < T.hic + .30 ? Math.sin(step01(T.hic, T.hic + .30, t) ** .75 * Math.PI) : -.22 * ringS(t, T.hic + .30, 13, 30); y += .022 * sq - .085 * hop; sy *= 1 - .045 * sq + .060 * Math.max(hop, 0) * (t < T.hic + .14 ? 1 : .2) + .04 * Math.min(hop, 0); sx *= 1 + .030 * sq - .030 * Math.max(hop, 0); this.hop = hop
    { const flinch = t < T.pop ? 0 : ringS(t, T.pop, 16, 26); y += .010 * flinch }
    const px = M[0], py = M[3] + .06; this.sway = {a, c: Math.cos(a), s: Math.sin(a), x, y, px, py, sx, sy}
    // ---------- beer
    const fl2 = M[3] - this.base * mix(.4, 1, g), eyeY = (this.toMugSpace(this.eyes[0], this.eyes[1])[1] + this.toMugSpace(this.eyes[2], this.eyes[3])[1]) / 2, lift = this.lift = clamp(M[2] + .30 * M[1] + .13 - eyeY, 0, .56 * M[1]), top = M[2] + .078 - .5 * lift, rise = t < T.full ? .5 * smooth(T.rise, T.full, t) + .5 * step01(T.rise, T.full, t) ** .8 : 1, part = rise * (1 - drunk); this.part = part; this.drunk = drunk
    const lv = mix(fl2 + .05, top, part) + .012 * ringS(t, T.full, 6, 20), roll = clamp(Math.atan2(this.ey, this.ex) + a, -.4, .4)
    { let k = -this.ax * .010 * (g > 0 ? 1 : 0); const n = Math.max(1, Math.ceil(dt / .01)), h = dt / n; for (let i = 0; i < n; i++) { this.tiltV += ((-roll - this.tilt) * 170 - this.tiltV * 6.5 + k * 170) * h; this.tilt += this.tiltV * h } if (t >= T.hit && !this.knocked) { this.knocked = true; this.tiltV += -sd * 6.5; this.wave = 1 } this.tilt = clamp(this.tilt, -.5, .5) }
    const churn = .010 * bump(t, T.rise, T.rise + .1, T.full, T.full + .4) + .020 * (t < T.hit ? 0 : Math.exp(-(t - T.hit) * 3.5)) + .010 * tip
    const mouth = this.toMugSpace(0, (this.up + this.low) / 2), near = lv + .01 < mouth[1] ? 1 : -1.0
    this.LQ = [lv, this.tilt, churn * (drunk > .97 ? 0 : 1), t * 7.5 + this.phase]
    const foam = t < T.rise + .02 ? 0 : (.008 + .020 * smooth(T.rise, T.rise + .35, t) + .085 * smooth(T.rise + .3, T.full + .05, t)) * (1 - .55 * drunk) * smooth(T.rise, T.rise + .12, t); this.LF = [foam * (1 - smooth(.985, 1, drunk)), .055 * open * (near > 0 ? 1 : -.6) * (part > .02 ? 1 : 0), mouth[0], .09]
    this.GL = [this.alpha, .55 * smooth(.35, 1.5, t) * (1 - .3 * drunk), .62 * smooth(.45, 1.7, t), smooth(.05, .3, drunk)]; this.SW = [mouth[0], mouth[1], open, clamp(part * 3, 0, 1)]
    // runs of dew: stick and slip
    const run = [[.78, .55, .9], [-.70, .30, 1.5], [.30, .62, 1.9], [-.36, .72, 2.3]]; for (let i = 0; i < 4; i++) { const r = run[i], s = Math.max(t - r[2], 0), slip = s * .10 + .055 * Math.max(0, Math.sin(s * 5 + i * 2)) + .02 * s * s, y1 = M[2] + (M[3] - M[2]) * (r[1] * .5 + .10) + slip; this.run[i * 4] = r[0] * M[1] * (this.pick(i) * .3 + .8); this.run[i * 4 + 1] = Math.min(y1, M[3] - .03); this.run[i * 4 + 2] = t > r[2] ? .0105 * smooth(0, .2, s) : 0; this.run[i * 4 + 3] = slip }
    this.face(t, open, full, side, sq, hop); this.blobs(t); this.friend(t, W, H) }

  // face units (camera picture) -> mug space, without the sway
  toMugSpace(x, y) { const [mx, hw, yt, yb] = this.M, [kc, kw, kt, kb] = this.K, g = this.g, p = this.fitted[10], z = (y - kt) / (kb - kt); let v = z; if (z > 0 && z < 1) for (let i = 0; i < 4; i++) v -= (v - p * v * (1 - v) - z) / (1 - p + 2 * p * v); const q = this.fitted[9], n = 1 - this.jawShare() * smooth(-.15, this.chin + .05, y), w = (x - kc) / kw; let u = w; for (let i = 0; i < 4; i++) u -= (u * n + q * (1 - u * u) - w) / (n - 2 * q * u); return [mix(x, mx + u * hw, g), mix(y, yt + v * (yb - yt), g)] }
  jawShare() { return .06 }

  face(t, open, full, side, sq, hop) {
    const wide = (this.wl + this.wr) / 2, gap = this.low - this.up, live = bump(t, .1, .4, 4.9, END - .06), seam = mix(this.up, this.low, .35)
    let k = 1 + .06 * live, up = this.up - gap * .14 * live, low = this.low + gap * .30 * live, round = 1, rollU = 0, rollL = 0, raise = 0, puffL = 0, puffR = 0, cave = 0, nose = 0, eyeA = 0, eyeB = 0, sqA = 0, sqB = 0, blush = 0
    // surprised at first, then a happy smile
    const wow = bump(t, .20, .36, .85, 1.15), under = bump(t, .6, 1.2, 3.9, 4.1); eyeA += .34 * wow + .42 * under; eyeB += .34 * wow + .42 * under
    const smile = back(step01(T.smile, T.smile + .24, t), 1.8) * (1 - smooth(T.gulp - .12, T.gulp - .02, t)), laugh = smile * (1 - bump(t, T.hit - .1, T.hit, T.hit + .16, T.hit + .3)), ah = bump(t, T.empty + .02, T.empty + .18, T.hic - .16, T.hic - .07)
    { const s = Math.max(smile, 0), ks = Math.max(.150 / wide, 1.32); k = mix(k, ks, s); raise -= .050 * s; puffL += .75 * s; puffR += .75 * s; sqA += .30 * laugh; sqB += .14 * laugh; const m = seam + .012, o = .015 * s; up = mix(up, m - o - gap * .3, s); low = mix(low, m + o * 3.2 + gap * .5, s); cave = Math.max(cave, smooth(.3, .8, s)); round = mix(round, .85, clamp(s, 0, 1)) }
    { const h = bump(t, T.hit - .02, T.hit + .02, T.hit + .14, T.hit + .30); eyeA += .34 * h; eyeB += .34 * h; low += .035 * h; const wob = ringS(t, T.hit + STOP, 6, 38); puffL += .55 * wob; puffR -= .55 * wob }
    // gulps: a round mouth, then full cheeks
    if (open > 0) { k = mix(k, Math.min(.080 / wide, 1), open); up = mix(up, seam - .030, open); low = mix(low, seam + .050, open); cave = Math.max(cave, smooth(.05, .4, open)); round = mix(round, .6, open); rollU -= .010 * open; rollL -= .010 * open }
    if (full > 0) { k = mix(k, .84, full); up = mix(up, seam, full); low = mix(low, seam + .004, full); puffL += full * (1.35 + .45 * side); puffR += full * (1.35 - .45 * side); eyeA += .10 * full; sqA += .25 * full; sqB += .25 * full; cave *= 1 - full }
    // satisfied "aah"
    if (ah > 0) { k = mix(k, Math.max(.125 / wide, 1.1), ah); up = mix(up, seam - .030, ah); low = mix(low, seam + .080, ah); raise -= .030 * ah; puffL += .5 * ah; puffR += .5 * ah; sqA += .55 * ah; sqB += .50 * ah; cave = Math.max(cave, smooth(.1, .5, ah)); round = mix(round, .8, ah) }
    // hiccup: pressed lips, then "ic!"
    if (sq > 0) { k = mix(k, .74, sq); up = mix(up, seam, sq); low = mix(low, seam + .003, sq); puffL += 1.6 * sq; puffR += 1.6 * sq; sqA += .6 * sq; sqB += .6 * sq; cave *= 1 - sq }
    const ic = bump(t, T.hic - .005, T.hic + .04, T.pop - .10, T.pop + .12); if (ic > 0) { k = mix(k, Math.min(.062 / wide, 1), ic); up = mix(up, seam - .026, ic); low = mix(low, seam + .034, ic); round = mix(round, .6, ic); cave = Math.max(cave, ic); eyeA += .42 * ic; eyeB += .42 * ic; rollU -= .010 * ic; rollL -= .010 * ic }
    const blink = bump(t, T.pop - .01, T.pop + .03, T.pop + .07, T.pop + .16); sqA += .8 * blink; sqB += .8 * blink; eyeA -= .1 * blink
    const end = 1 - smooth(END - .20, END - .02, t); blush = .85 * bump(t, T.smile, 2.2, 4.8, END - .04); nose = .55 * bump(t, 3.2, 4.2, 4.8, END - .04) + .5 * Math.max(0, ringS(t, T.hic, 9, 26))
    const w = clamp(end, 0, 1), real = v => v; cave *= w; k = mix(1, k, w); up = mix(this.up, up, w); low = mix(this.low, low, w)
    const keep = smooth(T.off, T.plain, t); if (gap > .03 && keep > 0) cave = mix(cave, cave * smooth(.0, .012, (low - up) - gap * .9) * (1 - smooth(.05, .09, gap)), keep) // an open mouth keeps its own inside
    this.m = {k, up, low, round, rollU: rollU * w, rollL: rollL * w, raise: raise * w, shift: .012 * (side) * w, puffL: puffL * w, puffR: puffR * w, blush, cave, nose, eyeA: eyeA * w, eyeB: eyeB * w, sqA: sqA * w, sqB: sqB * w} }

  // ---------- foam: a cap over the brim, later a moustache and a beard. x y z radius in mug space
  put(x, y, z, r) { if (this.n >= BLOBS || r <= .002) return; const o = this.n++ * 4; this.B[o] = x; this.B[o + 1] = y; this.B[o + 2] = z; this.B[o + 3] = r }
  blobs(t) {
    this.n = 0; const M = this.M, w = M[1], cy = M[2] - this.lift * (1 - .6 * smooth(0, .15, this.drunk)), {sway} = this, fall = this.drunk, side = -this.dir, jig = k => .10 * ringS(t, T.hit + STOP, 5, 26 + k) + .05 * ringS(t, T.full, 5, 20)
    const grow = (d, h = .34) => { const s = step01(T.cap + d, T.cap + d + h, t); return s <= 0 ? 0 : back(s, 1.5) }, slack = clamp(this.tilt + sway.a, -.4, .4), breathe = 1 + .02 * Math.sin(t * 5)
    this.melt = 27 / w * .36; this.fade = 1; this.cap = fall < .22; this.beard = false
    this.capOn = smooth(T.cap, T.cap + .4, t) * (1 - smooth(0, .15, fall)); const sink = smooth(.0, .22, fall), slim = 1 - .30 * smooth(0, .08, fall), down = fall > 0 ? Math.max(0, this.LQ[0] - M[2] - .078 + .5 * this.lift + .06 * sink) / w : 0, room = clamp((cy - this.frame[2]) / w, .35, .95) / .95
    if (t > T.cap && this.cap) {
      const dome = [[-.02, -.36, .02, .47, .0], [-.52, -.20, .03, .38, .0], [.50, -.23, .02, .40, .02], [-.84, -.03, .02, .25, .09], [.84, -.05, .02, .25, .08], [.18, -.62, 0, .30, .16], [-.27, -.55, 0, .26, .22]]
      dome.forEach((b, i) => { const q = grow(b[4]) * breathe, h = this.pick(i) * .12 - .06; this.put(M[0] + w * ((b[0] + h * .6) * side * slim + slack * b[1] * 1.0), cy + w * (b[1] * room * q + .02 + .52 * (1 - Math.min(q, 1)) + down + jig(i * 3) * (.3 - b[1])), w * b[2], w * b[3] * mix(.8, 1, room) * q) })
      const roll = [[-.80, .05, .22], [-.46, .10, .25], [-.10, .09, .24], [.24, .115, .26], [.58, .08, .23], [.86, .035, .19]]
      roll.forEach((b, i) => { const q = grow(.02 + this.pick(i + 9) * .10); this.put(M[0] + w * b[0] * side * slim, cy + w * (b[1] + (1 - b[0] * b[0]) * .085 - .02 + jig(i * 2 + 5) * .4 + down), w * .10 * q, w * b[2] * q) })
      // the blob that runs down over the edge
      const s = step01(T.cap + .30, T.gulp - .05, t), len = (.95 * (1 - (1 - s) ** 1.7)) * w * 1.05, x = M[0] + side * w * this.drip * .98, n = 6; if (s > 0) for (let i = 0; i < n; i++) { const u = i / (n - 1), r = (i === n - 1 ? .155 : mix(.150, .105, Math.sin(u * 2.6) ** 2)) * mix(.6, 1, smooth(0, .15, s)); this.put(x + w * .035 * Math.sin(u * 4 + this.phase), cy + w * .10 + len * u, w * .02, w * r * (1 - sink * .55)) }
    } else if (fall > .74 || t > T.empty) { this.moustache(t) }
  }
  moustache(t) {
    this.beard = true; this.melt = 38; const m = this.m, g = clamp(this.g, 0, 1), grown = smooth(.74, .97, this.drunk) * (1 + .10 * ring(t, T.empty, 8, 30)), born = clamp(grown, 0, 1), wide = (this.wl + this.wr) / 2 / .085
    const lip = (x, w) => { const c = (x > 0 ? this.yr : this.yl) + m.raise, u = Math.min(Math.abs(x) / (w * m.k), 1), k = Math.max(1 - u * u, 0) ** m.round; return [c + (m.up - c) * k, c + (m.low - c) * k] }, ws = clamp(wide * 1.12, .95, 1.3), hw = (this.wl + this.wr) / 2, jol = .010 * ringS(t, T.hic, 7, 30)
    const slide = (i, y) => { const s = Math.max(t - T.slide - .018 * clamp((c0 - y) / .2, 0, 1) - .012 * this.pick(i + 60), 0); return [s * s * 5.6 + s * .16, 1 - smooth(.26, .48, s)] }, c0 = this.chin
    const one = (i, x, y, z, r) => { const [d, k] = slide(i, y), p = this.toMugSpace(x * (.75 + .25 * born), y + d + jol * (1 + y * 6)); p[1] = mix(Math.min(this.LQ[0] - .05, p[1]), p[1], born); this.put(p[0], p[1], z + (i < 10 ? .034 : 0), r * (.45 + .55 * grown) * k * mix(1, .92, g)) }
    // moustache: two full wings with curled ends
    const wing = [[.24, -.022, .047], [.74, -.018, .064], [1.26, .012, .054], [1.72, .016, .040], [2.08, -.020, .028]]
    for (const s of [-1, 1]) wing.forEach((b, i) => { const x = s * b[0] * .105 * ws, ly = lip(x, s > 0 ? this.wr : this.wl)[0]; one(i + (s > 0 ? 5 : 0), x, mix(ly, this.yl + m.raise, .10) + b[1] - .018, .010, b[2] * ws) })
    // beard: from the corners round the chin
    const c = this.chin, low = lip(0, hw)[1], n = 9; for (let i = 0; i < n; i++) { const u = i / (n - 1) * 2 - 1, x = (u * .165 + .014 * (this.pick(i + 26) - .5)) * ws, y = mix(c + .014, (this.yl + this.yr) / 2 + .055, Math.abs(u) ** 1.9) + .034 * (this.pick(i + 20) - .5); one(20 + i, x, y, .012, (.074 - .022 * Math.abs(u)) * ws * mix(.92, 1.10, this.pick(i + 30))) }
    for (let i = -1; i <= 1; i++) one(40 + i, i * .080 * ws, Math.max(low + .062, mix(low, c, .6)), .010, .052 * ws); { const [d, k] = slide(50, .05); if (t > T.slide) for (const [x, y] of [[-.062, .005], [.062, .005], [0, .045]]) { const p = this.toMugSpace(m.shift + x * ws, (m.up + m.low) / 2 + d + y); this.put(p[0], p[1], .01, .070 * ws * smooth(.004, .05, d) * k) } } // closes the hole when it lets go
    one(44, 0, c + .074, .004, .066 * ws); one(45, .026 * this.dir, c + .138, 0, .040 * ws); this.scraps(t) }

  // scraps stay on the lip for a moment
  scraps(t) { if (t < T.slide + .02 || !this.beard) return; const m = this.m, k = 1 - smooth(T.slide + .16, END - .06, t); for (const [i, x, y, r] of [[0, -.055, -.018, .015], [1, .040, -.022, .012], [2, .075, .010, .010], [3, -.020, .060, .013]]) { const p = this.toMugSpace(x, (y < .03 ? m.up : m.low) + y + .05 * (1 - k) ** 2); this.put(p[0], p[1], 0, r * k) } }

  // ---------- the friend's mug
  friend(t, W, H) {
    this.pal = null; if (t < T.enter || t > T.gone) return; const M = this.M, sd = -this.dir, S = this.S, short = Math.min(W, H)
    const size = clamp(S * (M[3] - M[2]) / .70 * 1.02, short * .30, short * .95), tilt = sd * -.20, hit = this.mugToScreen(M[0] + sd * M[1], mix(M[2], M[3], .20))
    const need = Math.min(W * .36, size * .50); let hx = sd > 0 ? Math.min(hit[0], W - need) : Math.max(hit[0], need), hy = hit[1]; if (!this.hitAt && t >= T.hit - .1) this.hitAt = [hx, hy]
    const come = step01(T.enter, T.pull - .06, t), d = t < T.pull - .06 ? mix(1.75, .30, 1 - (1 - come) ** 2.6) : t < T.hit ? mix(.30, .46, smooth(T.pull - .06, T.pull + .06, t)) * (1 - step01(T.pull + .06, T.hit, t) ** 2.2) : t < T.hit + STOP ? 0 : .13 * Math.exp(-(t - T.hit - STOP) * 7) * Math.sin((t - T.hit - STOP) * 18) + .05 * smooth(T.hit + STOP, T.leave, t) + 1.9 * step01(T.leave, T.gone, t) ** 2
    const a = tilt * (1 - .8 * smooth(0, .5, d)) - sd * .16 * bump(t, T.pull - .06, T.pull + .06, T.pull + .06, T.hit) + sd * .10 * (t < T.hit + STOP ? 0 : Math.exp(-(t - T.hit - STOP) * 5) * Math.sin((t - T.hit - STOP) * 19)), c = Math.cos(a), s = Math.sin(a)
    // its upper corner touches the point of the blow
    const cx = -sd * .30, cy = -.17, px = hx - (cx * c - cy * s) * size + sd * d * size * .92, py = hy - (cx * s + cy * c) * size + Math.abs(d) * size * .34
    let mxp = 0, myp = 0; if (this.last2 && t > this.last2[2] && t - this.last2[2] < .12) { mxp = (px - this.last2[0]) * .5; myp = (py - this.last2[1]) * .5; const l = Math.hypot(mxp, myp), q = Math.min(1, size * .22 / Math.max(l, 1)); mxp *= q; myp *= q } this.last2 = [px, py, t]; if (t > T.hit && t < T.hit + STOP) mxp = myp = 0
    this.pal = {x: px, y: py, size, a, c, s, mx: mxp, my: myp, slosh: clamp(-a - sd * .10 * bump(t, T.pull, T.pull + .1, T.hit - .05, T.hit) + sd * .30 * ringS(t, T.hit + STOP * .6, 4, 20), -.4, .4)} }
}

// ---------------------------------------------------------------- effect
export async function create(gl, W, H, options = {}) {
  if (!gl.getExtension('EXT_color_buffer_float') && !gl.getExtension('EXT_color_buffer_half_float')) throw new Error('beer: no renderable half-float textures')
  const pCopy = program(gl, VS_FULL, FS_COPY), pEnv = program(gl, VS_FULL, FS_ENV), pLight = program(gl, VS_FULL, FS_LIGHT), pScene = program(gl, VS_COMP, FS_SCENE), pMug = program(gl, VS_BOX, FS_MUG), pHandle = program(gl, VS_BOX, FS_HANDLE), pBlob = program(gl, VS_BOX, FS_BLOB), pTile = program(gl, VS_BOX, FS_TILE), pDrop = program(gl, VS_DROP, FS_DROP)
  const noiseT = noiseTexture(gl), k = 256 / Math.max(W, H), env = target(gl, Math.round(W * k), Math.round(H * k), gl.RGBA8, true), lightT = target(gl, FACES, 1, gl.RGBA16F, false), scene = target(gl, W, H, gl.RGBA8, false), short = Math.min(W, H); let tile = null
  const empty = gl.createVertexArray(), baked = [FS_FOAM, FS_DEW].map(fs => { const p = program(gl, VS_FULL, fs), t = target(gl, 512, 512, gl.RGBA8, true, true); gl.viewport(0, 0, 512, 512); for (const s of [gl.BLEND, gl.DEPTH_TEST, gl.SCISSOR_TEST, gl.CULL_FACE]) gl.disable(s); gl.useProgram(p.p); gl.bindVertexArray(empty); gl.drawArrays(gl.TRIANGLES, 0, 3); gl.generateMipmap(gl.TEXTURE_2D); gl.deleteProgram(p.p); return t.tex })
  const dropV = gl.createVertexArray(), dropB = gl.createBuffer(), dropD = new Float32Array(DROPS * 8); let dropN = 0; gl.bindVertexArray(dropV); gl.bindBuffer(gl.ARRAY_BUFFER, dropB); gl.bufferData(gl.ARRAY_BUFFER, dropD.byteLength, gl.DYNAMIC_DRAW); for (let i = 0; i < 2; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, 4, gl.FLOAT, false, 32, i * 16); gl.vertexAttribDivisor(i, 1) } gl.bindVertexArray(null)
  const soft = gl.createSampler(); for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(soft, a, b)
  let seed = options.seed ?? 1, slots = [], lightOn = false; const restart = s => { seed = s ?? seed + 1; slots = Array.from({length: FACES}, (_, i) => new Face(i, seed)); lightOn = false }; restart(seed)

  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const output = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }, full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }, triangle = () => gl.drawArrays(gl.TRIANGLES, 0, 3), v4 = (l, a) => { if (l) gl.uniform4f(l, a[0], a[1], a[2], a[3]) }
  const common = (p, f, camera, t) => { const u = p.u; gl.useProgram(p.p); gl.bindVertexArray(empty); if (u.cam) { bind(0, camera, u.cam); gl.bindSampler(0, soft) } if (u.env) bind(1, env.tex, u.env); if (u.noiseT) bind(2, noiseT, u.noiseT); if (u.lightT) bind(3, lightT.tex, u.lightT); if (u.scene) bind(4, scene.tex, u.scene); if (u.foamT) bind(5, baked[0], u.foamT); if (u.dewT) bind(6, baked[1], u.dewT); if (u.tile) bind(7, tile.tex, u.tile); if (u.size) gl.uniform2f(u.size, W, H); if (u.envK) gl.uniform2f(u.envK, short / W, short / H); if (u.tm) gl.uniform1f(u.tm, t); if (u.slot) gl.uniform1i(u.slot, f.id); if (u.tileK) gl.uniform1f(u.tileK, 0) }
  const REST = {c: 1, s: 0, x: 0, y: 0, px: 0, py: 0, sx: 1, sy: 1}
  const frame = (u, x, y, unit, chin, ex, ey, wl, wr, s) => { v4(u.fO, [x, y, unit, chin]); v4(u.fA, [ex, ey, wl, wr]); v4(u.tA, [s.c, s.s, s.x, s.y]); v4(u.tB, [s.px, s.py, s.sx, s.sy]) }
  const own = (p, f) => frame(p.u, f.ox, f.oy, f.S, f.chin, f.ex, f.ey, f.wl, f.wr, f.sway), pals = (p, f) => { frame(p.u, f.pal.x, f.pal.y, f.pal.size, 0, f.pal.c, f.pal.s, 0, 0, REST); gl.uniform1f(p.u.tileK, TCOVER) }
  const over = () => { gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA) }, quad = () => gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4)
  const box = (u, f, x0, y0, x1, y1) => { let a = 1e9, b = 1e9, c = -1e9, d = -1e9; for (const [x, y] of [f.mugToScreen(x0, y0), f.mugToScreen(x1, y0), f.mugToScreen(x0, y1), f.mugToScreen(x1, y1)]) { a = Math.min(a, x); b = Math.min(b, y); c = Math.max(c, x); d = Math.max(d, y) } v4(u.box, [clamp(a - 2, 0, W), clamp(b - 2, 0, H), clamp(c + 2, 0, W), clamp(d + 2, 0, H)]) }

  function track(faces, dt) {
    const used = [0, 0, 0, 0]
    for (const p of faces) { const x = (p[39] + p[42]) / 2, y = (p[40] + p[43]) / 2; let best = -1, far = 1e9
      for (let i = 0; i < FACES; i++) { if (used[i] || !slots[i].has) continue; const d = Math.hypot(x - slots[i].ox, y - slots[i].oy) / slots[i].S; if (d < far) { far = d; best = i } }
      if (best < 0 || far > 1.2) best = slots.findIndex((s, i) => !s.has && !used[i]); if (best < 0) continue; used[best] = 1; slots[best].update(p, dt, W, H) }
    for (let i = 0; i < FACES; i++) if (slots[i].has && !used[i]) slots[i].lost += dt }

  function sceneUniforms(p, f, t) { const u = p.u, m = f.m; own(p, f)
    v4(u.fL, [f.up, f.low, f.yl, f.yr]); v4(u.mA, [m.k, m.up, m.low, m.round]); v4(u.mB, [m.rollU, m.rollL, m.raise, m.shift]); v4(u.fC, [m.puffL, m.puffR, 0, m.blush]); v4(u.fN, [f.nose[0], f.nose[1], m.nose, 0]); v4(u.fE, f.eyes); v4(u.eyeK, [m.eyeA, m.sqA, m.eyeB, m.sqB])
    v4(u.M, f.M); v4(u.K, f.K); v4(u.reach, f.reach); v4(u.jaw, [f.jawShare(), -.15, f.chin + .05, m.cave]); v4(u.cut, [f.cut[0], f.cut[1], f.cut[2], f.g * f.fitted[10]]); v4(u.glow, [f.alpha, f.alpha * clamp(f.part * 1.5, 0, 1), f.g, f.fitted[9]]) }

  function handle(p, f, t, x, y, w, h, dir, tube, amber, alpha) { const u = p.u, s = step01(T.handle, T.handle + .22, t), pop = f.palNow ? 1 : back(s, 2.6) * (t < T.off ? 1 : 1 - smooth(T.off, T.off + .12, t)); if (pop < .03) return false
    const wob = f.palNow ? 0 : .22 * ringS(t, T.handle + .16, 9, 34), ww = w * pop * (1 + wob), hh = h * clamp(1.35 - .35 * pop - wob * .5, .5, 1.6); v4(u.hA, [x + dir * (ww * .5 - .02), y, ww * .5 + .02, hh]); v4(u.hB, [tube * clamp(.6 + .4 * pop, .4, 1.2), Math.min(ww * .5 + .015, hh) * .92, amber, alpha]); return [ww, hh] }

  function mug(f, t, camera) { // the head
    if (f.alpha <= .002) return; const M = f.M; let u; over()
    common(pHandle, f, camera, t); own(pHandle, f); { const x = M[0] + f.dir * M[1] * .985, y = mix(M[2], M[3], .47), w = f.grip * .80 * clamp(M[1] / .36, .75, 1.1), r = handle(pHandle, f, t, x, y, w, (M[3] - M[2]) * .30, f.dir, .034, clamp(f.part * 1.5, 0, 1) * .7, f.alpha); if (r) { const z = r[0] + .06; box(pHandle.u, f, Math.min(x, x + f.dir * z), y - r[1] - .06, Math.max(x, x + f.dir * z), y + r[1] + .06); quad() } }
    common(pMug, f, camera, t); own(pMug, f); u = pMug.u; v4(u.M, M); v4(u.LQ, f.LQ); v4(u.LF, f.LF); v4(u.GL, f.GL); v4(u.SW, f.SW); gl.uniform4fv(u.run, f.run); gl.uniform1f(u.thick, f.base * mix(.4, 1, clamp(f.g, 0, 1))); gl.uniform1f(u.dents, 0); { const e = f.eyes, a = f.toScreen(e[0], e[1]), b = f.toScreen(e[2], e[3]); v4(u.eyeUV, [clamp(a[0] / W, .01, .99), clamp(1 - a[1] / H, .01, .99), clamp(b[0] / W, .01, .99), clamp(1 - b[1] / H, .01, .99)]) } gl.uniform1f(u.capOn, clamp(f.capOn, 0, 1)); box(u, f, M[0] - M[1] * 1.03, M[2] - M[1] * .14, M[0] + M[1] * 1.03, M[3] + M[1] * .14); quad(); gl.disable(gl.BLEND) }

  function foam(f, t, camera) { if (!f.n) return; const u = pBlob.u; common(pBlob, f, camera, t); own(pBlob, f); gl.uniform4fv(u.B, f.B); gl.uniform1i(u.count, f.n); gl.uniform1f(u.kind, 0); gl.uniform1f(u.melt, f.melt); gl.uniform1f(u.fluff, f.beard ? 1.35 : 1); v4(u.rim, [f.M[0], f.M[1], f.M[2], f.beard ? 0 : Math.max(smooth(0, .05, f.drunk), 1 - smooth(T.cap + .20, T.cap + .26, t))]); gl.uniform2f(u.grain, f.M[0], f.beard ? 0 : f.M[2])
    let a = 9, b = 9, c = -9, d = -9; for (let i = 0; i < f.n; i++) { const [x, y, z, r] = f.B.subarray(i * 4), e = Math.sqrt(r * Math.max(r + z + .05, .001)) + .01; a = Math.min(a, x - e); b = Math.min(b, y - e); c = Math.max(c, x + e); d = Math.max(d, y + e) } box(u, f, a, b, c, d); over(); quad(); gl.disable(gl.BLEND) }

  function friend(f, t, camera, out) { const p = f.pal; if (!p) return; tile ??= target(gl, TILE, TILE, gl.RGBA8, true); const sd = -f.dir, M = [0, .30, -.30, .40]; let u
    gl.bindFramebuffer(gl.FRAMEBUFFER, tile.fb); gl.viewport(0, 0, TILE, TILE); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); over(); f.palNow = true; const b7 = () => { gl.activeTexture(gl.TEXTURE7); gl.bindTexture(gl.TEXTURE_2D, null) }; b7()
    common(pHandle, f, camera, t); pals(pHandle, f); handle(pHandle, f, t, sd * .295, .05, .19, .20, sd, .036, .7, 1); quad(); f.palNow = false
    common(pMug, f, camera, t); pals(pMug, f); u = pMug.u; v4(u.M, M); v4(u.LQ, [-.20, p.slosh, .012 + (t > T.hit ? .03 * Math.exp(-(t - T.hit) * 4) : 0), t * 8]); v4(u.LF, [.10, 0, 0, .1]); v4(u.GL, [1, .85, .75, 0]); v4(u.SW, [0, 0, 0, 1]); f.zero ??= new Float32Array(16); gl.uniform4fv(u.run, f.zero); gl.uniform1f(u.thick, .085); gl.uniform1f(u.dents, 1); gl.uniform1f(u.capOn, 1); quad()
    common(pBlob, f, camera, t); pals(pBlob, f); u = pBlob.u; const j = t < T.hit ? 0 : .03 * ringS(t, T.hit + STOP, 5, 28), B = new Float32Array(BLOBS * 4), list = [[-.17, -.36, .13], [.05, -.40, .15], [.20, -.35, .12], [-.27, -.31, .075], [.28, -.31, .07], [-.20, -.275, .075], [-.05, -.262, .080], [.11, -.265, .078], [.24, -.285, .065], [-.22, -.20, .050], [-.225, -.13, .040], [-.22, -.08, .050]]; list.forEach((b, i) => B.set([b[0] * -sd + p.slosh * (b[1] + .3) * .6, b[1] - j * (i < 5 ? 1 : .3), .01, b[2]], i * 4))
    gl.uniform4fv(u.B, B); gl.uniform1i(u.count, list.length); gl.uniform1f(u.kind, 0); gl.uniform1f(u.melt, 42); v4(u.rim, [0, 1, 0, 0]); gl.uniform1f(u.fluff, 1); gl.uniform2f(u.grain, .3, .1); quad(); gl.disable(gl.BLEND); gl.activeTexture(gl.TEXTURE7); gl.bindTexture(gl.TEXTURE_2D, tile.tex); gl.generateMipmap(gl.TEXTURE_2D)
    gl.bindFramebuffer(gl.FRAMEBUFFER, out); gl.viewport(0, 0, W, H); common(pTile, f, camera, t); u = pTile.u; v4(u.at, [p.x, p.y, p.size, .45]); v4(u.ax, [p.c, p.s, 0, 0]); v4(u.move, [p.mx, p.my, 0, 0]); const r = p.size * TCOVER * 1.42; v4(u.box, [clamp(p.x - r - Math.abs(p.mx), 0, W), clamp(p.y - r - Math.abs(p.my), 0, H), clamp(p.x + r + Math.abs(p.mx), 0, W), clamp(p.y + r + Math.abs(p.my) + p.size * .1, 0, H)]); over(); quad(); gl.disable(gl.BLEND) }

  const after = t => { const s = t - T.hit; return s < 0 ? -1 : s < STOP ? s * .30 : s - STOP * .70 } // time of the splash: it hangs in the hit-stop
  const splashB = new Float32Array(BLOBS * 4)
  function splash(f, t, camera) { const s = after(t); if (s < 0 || s > .85 || !f.hitAt) return; const S = f.S, u = pBlob.u; let n = 0, a = 1e9, b = 1e9, c = -1e9, d = -1e9
    for (let i = 0; i < 5; i++) { const an = -Math.PI * mix(.10, .90, (i + .2 + .6 * f.pick(i + 80)) / 5), v = 2.5 * mix(.75, 1.25, f.pick(i + 90)); for (let j = 0; j < 5; j++) { const q = .40 + .085 * j + .10 * f.pick(i * 5 + j + 140), x = Math.cos(an + .05 * j) * v * q * s * .8, y = Math.sin(an) * v * q * s + 3.0 * s * s, r = (j === 4 ? .020 : .036 - .0062 * j) * (.65 + .6 * f.pick(i * 5 + j + 100)) * smooth(-.02, .05, s) * (1 - smooth(.05, .30, s)); if (r < .004) continue; const e = r * 1.5; splashB.set([x, y, 0, r], n++ * 4); a = Math.min(a, x - e); b = Math.min(b, y - e); c = Math.max(c, x + e); d = Math.max(d, y + e) } }
    if (!n) return; common(pBlob, f, camera, t); frame(u, f.hitAt[0], f.hitAt[1], S, 0, 1, 0, 0, 0, REST); gl.uniform4fv(u.B, splashB); gl.uniform1i(u.count, n); gl.uniform1f(u.kind, 1); gl.uniform1f(u.melt, 130); gl.uniform1f(u.fluff, 1); gl.uniform2f(u.grain, 0, 0); v4(u.box, [clamp(f.hitAt[0] + a * S, 0, W), clamp(f.hitAt[1] + b * S, 0, H), clamp(f.hitAt[0] + c * S, 0, W), clamp(f.hitAt[1] + d * S, 0, H)]); over(); quad(); gl.disable(gl.BLEND) }

  const put = (x, y, r, al, mx, my, id, kind) => { if (dropN >= DROPS || al <= 0) return; const n = dropN++ * 8; dropD[n] = x; dropD[n + 1] = y; dropD[n + 2] = Math.max(r, 1.2); dropD[n + 3] = al; dropD[n + 4] = mx; dropD[n + 5] = my; dropD[n + 6] = id; dropD[n + 7] = kind }
  function burst(f, o, s, life, count, speed, up, r0, kind, salt) { // closed form: any frame without the previous one
    if (s < 0 || s > life) return; const S = f.S, d = 1.6, q = (1 - Math.exp(-d * s)) / d; for (let i = 0; i < count; i++) { const h = j => hash(i * 13 + j + salt * 97, f.seed * 31 + 5), an = h(0) * 6.2832, v = speed * (.25 + .95 * h(1)) * S, vx = Math.cos(an) * v, vy = Math.sin(an) * v * .7 - up * S * (.4 + .8 * h(3)), g = 4.6 * S; put(o[0] + vx * q, o[1] + vy * q + g * s * s / 2, S * r0 * (.24 + 1.5 * h(2) ** 4), smooth(0, .02, s) * (1 - smooth(life * .75, life, s)), vx * Math.exp(-d * s) * .007, (vy * Math.exp(-d * s) + g * s) * .007, f.id, kind) } }
  function drops(f, t) {
    if (f.hitAt) { const s = after(t); burst(f, f.hitAt, s, .62, 110, 2.3, 1.2, .0078, 0, 1); burst(f, f.hitAt, s, .62, 26, 1.5, 1.0, .0125, 1, 2); const z = t - T.hit; if (z >= 0 && z < .17) put(f.hitAt[0], f.hitAt[1], f.S * .34 * (.7 + .3 * smooth(0, .05, z)), 1 - smooth(.05, .17, z), 0, 0, f.id, 3) }
    // the bubble out of the mouth
    const b = t - T.hic - .02; if (b > 0) { const [x0, y0] = f.toMugSpace(f.m.shift, (f.m.up + f.m.low) / 2 + .004), S = f.S; if (t < T.pop) { const r = .105 * back(step01(0, .24, b), 1.6) * S, out = smooth(.12, .44, b), o = f.mugToScreen(x0 + f.dir * (.05 * out + .012 * Math.sin(b * 16)), y0 - .02 - .20 * out - .10 * out * out); f.popAt = o; f.popR = r; put(o[0], o[1], r, 1, 5 * Math.sin(b * 24) * (1 - out), 9 * Math.cos(b * 24), f.id, 2) } else if (f.popAt) { const s = t - T.pop; burst(f, f.popAt, s, .26, 26, 1.7, .1, .0036, .25, 5) } } }

  function draw({camera, faces, time: t, dt, target: out = null}) {
    dt = clamp(dt, .001, .1); track(faces, dt)
    for (const s of [gl.DEPTH_TEST, gl.STENCIL_TEST, gl.CULL_FACE, gl.BLEND, gl.SCISSOR_TEST]) gl.disable(s); gl.colorMask(true, true, true, true); gl.blendEquation(gl.FUNC_ADD); for (let i = 0; i < 8; i++) gl.bindSampler(i, null)
    const on = t < END ? slots.filter(f => f.has && f.lost < .6) : []; let source = camera
    if (on.length) {
      output(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, soft); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); triangle(); gl.bindSampler(0, null); gl.bindTexture(gl.TEXTURE_2D, env.tex); gl.generateMipmap(gl.TEXTURE_2D)
      const c = new Float32Array(16).fill(.5); for (const f of on) [205, 425].forEach((q, j) => { c[f.id * 4 + j * 2] = f.raw[q * 3] / W; c[f.id * 4 + j * 2 + 1] = 1 - f.raw[q * 3 + 1] / H })
      output(lightT); full(pLight); bind(0, env.tex, pLight.u.env); gl.uniform4fv(pLight.u.cheeks, c); gl.enable(gl.BLEND); gl.blendColor(0, 0, 0, lightOn ? 1 - Math.exp(-dt * 4) : 1); gl.blendFunc(gl.CONSTANT_ALPHA, gl.ONE_MINUS_CONSTANT_ALPHA); triangle(); gl.disable(gl.BLEND); lightOn = true
      for (const f of on) f.story(t, dt, W, H)
      gl.activeTexture(gl.TEXTURE4); gl.bindTexture(gl.TEXTURE_2D, null); output(scene)
      if (on.length > 1) { full(pCopy); bind(0, camera, pCopy.u.cam); gl.bindSampler(0, soft); triangle(); gl.enable(gl.SCISSOR_TEST) }
      const xs = on.map(f => f.ox); for (const f of on) { // several faces: every one owns a vertical strip
        if (on.length > 1) { const lo = Math.max(0, ...xs.filter(x => x < f.ox).map(x => (x + f.ox) / 2)), hi = Math.min(W, ...xs.filter(x => x > f.ox).map(x => (x + f.ox) / 2)); gl.scissor(Math.floor(lo), 0, Math.ceil(hi) - Math.floor(lo), H) }
        common(pScene, f, camera, t); sceneUniforms(pScene, f, t); triangle() } gl.disable(gl.SCISSOR_TEST); source = scene.tex }
    gl.bindFramebuffer(gl.FRAMEBUFFER, out); gl.viewport(0, 0, W, H); full(pCopy); bind(0, source, pCopy.u.cam); gl.bindSampler(0, soft); triangle(); dropN = 0
    for (const f of on) { mug(f, t, camera); foam(f, t, camera) }
    for (const f of on) { friend(f, t, camera, out); splash(f, t, camera); drops(f, t) }
    if (dropN) { common(pDrop, on[0], camera, t); gl.bindVertexArray(dropV); gl.bindBuffer(gl.ARRAY_BUFFER, dropB); gl.bufferData(gl.ARRAY_BUFFER, dropD.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, dropD, 0, dropN * 8); over(); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, dropN); gl.disable(gl.BLEND) }
    gl.bindSampler(0, null); gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart}
}
