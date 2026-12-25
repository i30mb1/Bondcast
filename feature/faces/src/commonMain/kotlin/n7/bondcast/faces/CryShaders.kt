package n7.bondcast.faces

/** Тексты из lab/faces/shader/cry.js; правила — в [SceneShaders]. */
internal object CryShaders {

    fun header(isLight: Boolean): String = LiveShaders.HEADER + if (isLight) "#define LIGHT\n" else ""

    /** Комната, которую отражают слёзы: как [LiveShaders.MIRROR], но проще. */
    const val MIRROR = LiveShaders.COLOR + """in vec2 uv; flat in vec4 key; flat in vec3 mean; uniform sampler2D env; uniform vec2 at; out vec4 o;
vec3 frame(vec2 u,float l){ vec3 c=textureLod(env,clamp(u,.01,.99),l).rgb; return c*c; }
float box(vec2 p,vec2 c,vec2 h,float s){ vec2 q=abs(p-c)-h; float d=length(max(q,0.))+min(max(q.x,q.y),0.); return 1.-smoothstep(-s,s,d); }
void main(){
  vec2 p=uv*2.-1.; float r=min(dot(p,p),.999); vec3 n=vec3(p,sqrt(1.-r)), R=vec3(2.*n.z*p, 2.*n.z*n.z-1.);
  float el=asin(clamp(-R.y,-1.,1.)), az=atan(R.x,R.z+1e-4); vec3 W=vec3(.3,.59,.11);
  vec2 fu=vec2(.5)+vec2(R.x,-R.y)*vec2(.52,.5);
  float face=1.-smoothstep(.12,.36,length(vec2(fu.x-at.x, max(fu.y-at.y,0.))));
  vec3 c=mix(frame(fu,.6),mix(frame(vec2(.06,fu.y),3.),frame(vec2(.94,fu.y),3.),smoothstep(.25,.75,fu.x)),face*.85); float ml=dot(mean,W), l=dot(c,W);
  vec3 K=key.rgb; float unit=dot(K,W);
  c*=pow((l+.004)/(ml+.004),.8); c=mix(c,mean*l/(ml+.01),.2); c*=unit*.44/(ml*.9+unit*.25);
  float sky=smoothstep(-.02,.10,el), ground=1.-sky; vec3 skyC=mix(K,mean/max(ml,.01)*unit,.35);
  c=c*mix(.34,1.,sky)+skyC*sky*(.16+.60*exp(-sq((el-.24)/.15))+.42*smoothstep(.45,1.4,el));
  c+=K*vec3(1.,.74,.48)*ground*(.012+.11*smoothstep(-.45,-1.0,el)*smoothstep(-1.62,-1.15,el)+.10*smoothstep(.10,.0,abs(el+.36)));
  float me=exp(-az*az/.10-sq((el+.18)/.50)); c*=1.-.80*me;
  float roofs=.13+.07*sin(az*2.3+.8)+.05*sin(az*5.9+2.)+.035*smoothstep(-.2,.2,sin(az*13.)); c*=1.-.82*(1.-smoothstep(roofs-.02,roofs+.02,el))*smoothstep(-.10,-.02,el);
  float side=key.w, kaz=side*.95+(side>=0.?.12:-.12);
  float lamp=box(vec2(az,el),vec2(kaz,.78),vec2(.46,.27),.04), big=exp(-sq((az-kaz)/.95)-sq((el-.85)/.60));
  float strip=box(vec2(az,el),vec2(-sign(kaz)*1.50,-.05),vec2(.20,.95),.09), rim=box(vec2(az,el),vec2(sign(kaz)*2.05,-.05),vec2(.24,1.05),.10);
  c+=K*(lamp*4.4+big*.55+strip*2.2+rim*1.7);
  o=vec4(min(c,vec3(8.)),1); }
"""

    /** Свет своего лица и, для воды, — самого близкого: один на всю воду, иначе он менялся бы на границе двух лиц. */
    const val FACE_VERTEX = LiveShaders.LAMP + """uniform int slot, near; out vec2 uv; flat out vec4 key1, sun1; flat out vec3 amb1;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); lamp(near); key1=key; sun1=sun; amb1=amb; lamp(slot); }
"""

    /**
     * Лицо с усиленными эмоциями: `warp` — откуда взять точку кадра, `place` — точка в осях лица вместе с качанием головы.
     * Одно на [FOLDS] и [PICTURE]. Числа — из [CryUniforms], длины в высотах лица от середины рта, y вниз.
     *
     * fO: место, высота лица, подбородок. fA: ось лица, до левого и правого уголка. fL: губы на кадре — верх, низ, уголки.
     * mT: рот — ширина, верх, низ, острота кривой. mU: уголки вниз, губа вывернута, дрожь, темнота внутри.
     * hd: голова — сдвиг и растяжение. ro: наклон, волна по губам.
     * bR, bL: бровь — внутренний и наружный конец. bA: внутренние вверх, наружные вниз, нахмурен, зажмурен.
     * nS: нос — место, сплющен, щёки вверх. gz: куда смотрят правый и левый глаз.
     * cry: покраснение, мятый подбородок, мокрая кожа, показ. fade: видимость лица.
     * eC: глаз — середина и ось. eS: на кадре — полуширина, верх, низ, запас. eD: показать — то же и острота кривой.
     * eB: рост, шов, лужица, блики.
     */
    const val FACE = LiveShaders.LIT + LiveShaders.OTHERS + """in vec2 uv; out vec4 o; uniform sampler2D noiseT; uniform vec2 size; uniform float time;
uniform vec4 fO, fA, fL;
uniform vec4 mT, mU;
uniform vec4 hd; uniform vec2 ro;
uniform vec4 bR, bL, bA;
uniform vec4 nS;
uniform vec4 eC[2], eS[2], eD[2], eB[2];
uniform vec4 gz;
uniform vec4 cry;
uniform float fade;
vec4 lens(vec2 q){
  float x=q.x, w=(x>0.?fA.w:fA.z)*mT.x, t=min(abs(x)/w,1.), i2=1.-t*t, c=(x>0.?fL.w:fL.z)+mU.x, m=pow(max(i2,0.),mT.w), tr=mU.z*(sin(x*41.+time*61.)+.7*sin(x*23.-time*47.))*i2, wv=ro.y*i2;
  return vec4(c+(mT.y-c)*pow(max(i2,0.),mix(1.,mT.w,.6))+tr*.4+wv*sin(x*15.+time*31.)*.55, c+(mT.z-c)*m+tr+wv*sin(x*17.-time*36.), t, m); }
vec2 headBack(vec2 q){ vec2 e=q-vec2(0,-.25); float g=1.-smoothstep(.42,1.12,length(e*vec2(.95,.82))); return q-(hd.xy+e*hd.zw+ro.x*vec2(.65-q.y,q.x))*g; }
vec2 lids(int i, vec2 q, out vec4 r){
  r=vec4(0.,-1.,0.,0.); vec2 a=eC[i].zw, b=vec2(-a.y,a.x), d=q-eC[i].xy; float u=dot(d,a), v=dot(d,b); if(u*u+v*v>.12) return q;
  vec4 s=eS[i], k=eD[i]; float x=u/k.x, f0=max(1.-x*x,0.), fd=pow(max(f0,1e-5),k.w), up=-k.y*fd, lo=k.z*fd;
  float us=u*mix(1.,s.x/k.x,exp(-(u*u+v*v)*36.)), xs=us/s.x, fs=max(1.-xs*xs,0.), mg=s.w*pow(fs,.35), su=-(s.y*fs+mg), sl=s.z*fs+mg, vs=v;
  float g=k.w*pow(max(f0,.03),k.w-1.)*2.*abs(x)/k.x, e=min((v-up)/sqrt(1.+g*g*k.y*k.y),(lo-v)/sqrt(1.+g*g*k.z*k.z)); if(f0<=0.) e=-length(vec2((abs(x)-1.)*k.x,v))-.001;
  float xw=x*.70, fw=max(1.-xw*xw,0.); fw=fw*fw*fw*1.25;
  if(v<up){ float B=-(max(s.y,k.y)+.125), t=clamp((v-up)/(B-up),0.,1.); vs=v+mix(su-up,(k.y-s.y)*min(fw,1.),smoothstep(.0,.30*(.12+.88*f0),t))*(1.-t)*(1.-t)*(1.+2.*t); }
  else if(v>lo){ float B=max(s.z,k.z)+.11, t=clamp((v-lo)/(B-lo),0.,1.); vs=v+mix(sl-lo,(s.z-k.z)*min(fw,1.),smoothstep(.0,.30*(.12+.88*f0),t))*(1.-t)*(1.-t)*(1.+2.*t); }
  else { float y=(v-up)/max(lo-up,1e-4), k1=f0*4.*y*(1.-y); vec2 z=i==0?gz.xy:gz.zw; vs=mix(su,sl,y)-z.y*k1; us-=z.x*k1; }
  float ins=smoothstep(-.9,.9,e*fO.z)*smoothstep(.004,.014,lo-up); r=vec4(ins,e,x,(v-.5*(up+lo))/max(.5*(lo-up),.002)); return eC[i].xy+a*us+b*vs; }
bool central(vec2 q){ vec2 e=q-vec2(0,-.20); return dot(e,e)<.3844; }
vec2 warp(vec2 q, out vec4 r0, out vec4 r1){
  r0=r1=vec4(0.,-1.,0.,0.); if(central(q)){
  for(int n=0;n<2;n++){ vec4 b=n==0?bR:bL; vec2 d=q-b.xy-vec2(0,-.55*bA.x); float g=exp(-d.x*d.x/.0068-d.y*d.y/(d.y<0.?.016:.0034)); q.y+=bA.x*g;
  q.x+=(n==0?-1.:1.)*bA.z*.020*g;
    d=q-b.zw; g=exp(-d.x*d.x/.0060-d.y*d.y/(d.y<0.?.014:.0040)); q.y-=bA.y*g; }
  for(int n=0;n<2;n++){ vec2 d=q-eC[n].xy; float w=dot(d,d), g=exp(-w*w/.00052); q-=d*eB[n].x*g; }
  q=lids(0,q,r0); q=lids(1,q,r1);
  { vec2 e=q-nS.xy-vec2(0,-.045*nS.z); float g=exp(-dot(e*vec2(1.,.85),e*vec2(1.,.85))/.0070); q.x-=e.x*.34*nS.z*g; q.y+=(e.y*.45+.042)*nS.z*g; }
  for(int n=0;n<2;n++){ float w=n==0?-fA.z:fA.w; vec2 e=q-vec2(w*2.05,-.10); float g=exp(-dot(e,e)/.0135); q-=e*.30*nS.w*g; q.y+=.018*nS.w*g; } }
  float s=q.x>0.?1.:-1., w=s>0.?fA.w:fA.z, wo=w*mT.x, a=abs(q.x), cs=s>0.?fL.w:fL.z; vec4 l=lens(q); float t2=l.z*l.z;
  float out1=max(max(l.x-q.y,q.y-l.y),0.), gy=1.-(q.y<l.x?smoothstep(.03,.22,out1):smoothstep(.03,.21,out1)), xs=a<wo?mix(a,a/mT.x,gy):a+(w-wo)*(1.-smoothstep(wo,wo+.24,a))*gy;
  float su=mix(fL.x,cs,t2), sl=mix(fL.y,cs,t2), hx=1.-smoothstep(wo,wo*2.2,a), y=q.y;
  if(q.y<l.x){ float d=l.x-q.y; y=q.y+(su-l.x)*(1.-smoothstep(.012,.150,d))*hx; }
  else if(q.y>l.y){ float d=q.y-l.y, fat=d*mU.y*exp(-d*d/.0030)*hx*(1.-t2), i2=max(1.-a*a/(wo*wo*1.7),0.), c0=cs+mU.x, ls=c0+(mT.z-c0)*i2*(2.-i2);
  float ss=cs+(fL.y-cs)*i2*(2.-i2), aw=smoothstep(.005,.10,d); ls=mix(l.y,ls,aw); d=max(q.y-ls,0.);
    float jaw=(fL.y-mT.z)*(1.-smoothstep(.25,.58,a)), lip=(mix(sl,ss,aw)-ls)*hx, sh=mix(lip,jaw,smoothstep(0.,.24,d)); y=q.y-fat+sh*(1.-smoothstep(fO.w*.80,fO.w+.30,d)); }
  else y=mix(su,sl,(q.y-l.x)/max(l.y-l.x,1e-4));
  return vec2(s*xs,y); }
vec2 local(vec2 P){ vec2 d=(P-fO.xy)/fO.z; return vec2(dot(d,fA.xy),dot(d,vec2(-fA.y,fA.x))); }
vec2 place(vec2 P, out float edge){
  vec2 q=local(P); float r=length(q-vec2(0,-.22)); edge=1.-smoothstep(.80,1.12,r); if(edge>0.) edge*=ownAt(P,r/max(fade,.001));
  return edge<.004?q:mix(q,headBack(q),edge); }
"""

    /** Складки кожи: нормаль для мокрого блеска, свет на складках, покров. */
    const val FOLDS = FACE + """uniform sampler2D geo;
float relief(vec2 q){
  float h=0., squeeze=bA.w; vec4 l=lens(q);
  { vec2 e=q-vec2(0.,mix(mT.z,fO.w,.56)); float g=exp(-e.x*e.x/.0070-e.y*e.y/.0034); vec4 n=textureLod(noiseT,q*vec2(1.7,1.5)+vec2(0.,mU.z*.5*sin(time*50.)),2.6);
  h+=cry.y*g*.62*(.022-.019*exp(-sq((n.r-.5)*4.6))-.007*exp(-sq((n.g-.5)*4.6))); }
  { float d=q.y-l.y; h+=mU.y*.034*exp(-sq((d-.024)/.022))*l.w; h-=mU.y*.020*exp(-sq((d-.066)/.020))*l.w; }
  for(int n=0;n<2;n++){ float w=n==0?fA.z:fA.w, s=n==0?-1.:1.; vec2 p=vec2(q.x*s/w*.115,q.y), e;
    float v=clamp((p.y+.175)/.27,0.,1.), d=(p.x-max(mT.x-1.,0.)*.10*v-(.072+.105*pow(v,.62)))*.8;
    h+=min(nS.w*.8+cry.y*.25,1.1)*sin(v*3.1416)*(-.013*exp(-d*d/.00024)+.012*exp(-sq((d-.028)/.024)));
    e=vec2(p.x-.115*2.05,p.y+.11); h+=nS.w*.040*exp(-dot(e,e)/.0070);
    vec2 c=eC[n].xy, z=vec2(dot(q-c,eC[n].zw),dot(q-c,vec2(-eC[n].w,eC[n].z))); float wx=eD[n].x, o=z.x*s/wx;
    h+=squeeze*(.016*exp(-sq((z.y-.040)/.020))+.012*exp(-sq((z.y+.046)/.024)))*exp(-o*o*(o<0.?2.6:.8));
    float f=z.y/max(o*wx+.01,.02), far=smoothstep(.85,1.15,o)*(1.-smoothstep(1.15,1.6,o));
    h-=squeeze*.0045*far*(exp(-sq((f-.02)/.05))+exp(-sq((f-.34)/.06))+exp(-sq((f+.30)/.06)));
    vec4 b=n==0?bR:bL; e=q-b.xy-vec2(0,-bA.x-.045); h+=bA.x*.072*sin((e.y+e.x*e.x*2.)*175.)*exp(-e.x*e.x/.0060-sq((e.y+.03)/.045)); }
  { float m=(bR.x+bL.x)*.5; vec2 e=q-vec2(m,(bR.y+bL.y)*.5+.015-bA.x*.5); h-=bA.z*.010*(exp(-sq((abs(e.x)-.018)/.0070)))*exp(-e.y*e.y/.0012); }
  { vec2 e=q-nS.xy-vec2(0,-.06*nS.z); h+=max(nS.z,0.)*(.0030*sin(e.y*150.+e.x*e.x*900.)*exp(-(e.x*e.x/.0010+sq(e.y+.085)/.0010))+.026*exp(-dot(e,e)/.0040)); }
  return h; }
void main(){
  float edge; vec2 q=place(vec2(uv.x,1.-uv.y)*size,edge); if(edge<.004) discard;
  vec4 g4=textureLod(geo,uv,0.); float cover=smoothstep(1.45,1.95,g4.a), e=1.8/fO.z, h=0.; vec2 g=vec2(0), z=q-vec2(0,-.10); if(dot(z,z)<.5184){ h=relief(q);
  g=vec2(relief(q+vec2(e,0))-h,relief(q+vec2(0,e))-h)/e; g/=1.+length(g)*.5; }
  vec2 Lf=vec2(dot(sun.xy,fA.xy),dot(sun.xy,vec2(-fA.y,fA.x))); vec3 n=normalize(vec3(-g,1.));
  float d=(dot(n.xy,Lf)+n.z*sun.z)/sun.z, sh=mix(1.,clamp(d,.12,1.85),.85)*exp(min(h,0.)*22.);
  vec3 N=normalize(vec3(g4.xy*.85-g*.6,.35+sqrt(max(0.,1.-dot(g4.xy,g4.xy))))); o=vec4(N.xy,mix(1.,sh,edge),cover*edge); }
"""

    /**
     * Кадр: вода преломляет, лицо считается уже в преломлённой точке, потом свет на воде.
     *
     * gate: есть вода, мокрая кожа блестит, рисуем поверх кадра с другим лицом.
     */
    const val PICTURE = FACE + """uniform sampler2D cam, folds, wet, room; uniform vec3 gate; uniform float nearS; flat in vec4 key1, sun1; flat in vec3 amb1;
vec3 mirror(vec3 R,float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
vec3 shot(vec2 P){ float m=clamp(distance(P,vec2(uv.x,1.-uv.y)*size)-.5,0.,4.); vec2 low=step(P,vec2(m)), high=step(size-m,P);
P=mix(mix(P,2.*m-P,low),2.*(size-m)-P,high); return lin(textureLod(cam,vec2(P.x/size.x,1.-P.y/size.y),0.).rgb); }
vec3 inside(vec2 q, vec4 l, vec3 K){
  float H=max(mT.z-mT.y,.001), v=(q.y-mT.y)/H, x=q.x/((q.x>0.?fA.w:fA.z)*mT.x), op=smoothstep(.04,.13,H), dU=q.y-l.x, dL=l.y-q.y; vec3 hv=normalize(sun.xyz+vec3(0,0,1.));
  vec3 A=amb*.8+K*.20; float r=length(vec2(x*1.02,(v-.42)*1.65));
  vec3 c=(A*vec3(.34,.050,.045)+K*vec3(.13,.014,.012))*smoothstep(.18,1.0,r)*(.25+.9*smoothstep(.15,.9,v))*(.55+.9*textureLod(noiseT,vec2(x*.35,q.y*3.),1.).g);
  float sw=.045*sin(time*39.6)*mU.w, hang=.37+.03*sin(time*38.), y0=max(v-hang+.07,0.), ux=(x-sw*smoothstep(.10,.4,v))/mix(.085,.115,smoothstep(.2,.36,v));
  { float k=max(1.-ux*ux-y0*y0/.0056,0.)*step(.05,v), z=sqrt(k); vec3 n=normalize(vec3(ux,y0*8.,z+.2));
  vec3 u=vec3(.50,.10,.09)*(A*.55+K*max(dot(n,sun.xyz)*.7+.3,0.)*.40)*smoothstep(.02,.34,v+.02); u+=K*.30*pow(max(dot(n,hv),0.),44.); c=mix(c,u,smoothstep(0.,.25,k)*op); }
  { float wob=.03*sin(time*43.+x*5.)*op, tw=1.-pow(abs(x)/.76,2.6), top=mix(1.,.61-.05*cos(x*4.)+wob,sqrt(max(tw,0.))), d=(v-top)*H; if(tw>0.){
  float g=smoothstep(-.001,.004,d), y=clamp(d/.060,0.,1.); vec4 tx=textureLod(noiseT,q*vec2(9.,7.),1.);
  vec3 n=normalize(vec3(x*.8-x/(abs(x)+.07)*.6*exp(-abs(x)*9.)+(tx.g-.5)*.7,-(1.-y)*1.2+.25*y+(tx.b-.5)*.6,.75));
      vec3 t=vec3(.47,.125,.115)*(A*.80+K*max(dot(n,sun.xyz)*.75+.25,0.)*.95)*(.72+.55*tx.r)*mix(.16,1.,smoothstep(-.02,.085,d+.012));
      t+=K*(.34*pow(max(dot(n,hv),0.),30.)*(.30+.7*tx.r))*smoothstep(0.,.04,d); c=mix(c,t,g*op); } }
  { float a=abs(x), z=a*5.6, f=fract(z)-.5, ed=.019*(1.-.7*x*x)*op, lo=dL-ed+.0035*f*f*4.; float k=(1.-smoothstep(-.0022,.0014,lo))*smoothstep(.74,.60,a);
  vec3 t=vec3(.70,.60,.48)*(A*.65+K*.34)*(1.-.60*exp(-(abs(f)-.5)*(abs(f)-.5)/.004))*mix(.55,1.,smoothstep(0.,.010,dL))*(1.-.5*x*x);
  c=mix(c*(1.-.45*smoothstep(.030,.012,dL)*smoothstep(.8,.5,a)*op),t,k); }
  { float a=abs(x), z=a*3.85*(1.+.28*a), id=floor(z), f=fract(z)-.5, ed=.034*(1.-.42*x*x)*(id==1.?.90:id==2.?1.03:1.), lo=dU-ed+.0075*pow(abs(f)*2.,3.5);
  float k=(1.-smoothstep(-.0022,.0014,lo))*smoothstep(.985,.86,a); vec3 n=normalize(vec3(f*1.3*sign(x)+x*.8,(dU/ed-.45)*.6,1.)); float gap=abs(f)-.5;
    vec3 t=mix(vec3(.80,.72,.60),vec3(.86,.83,.78),smoothstep(.2,.9,dU/ed))*(A*.70+K*max(dot(n,sun.xyz)*.75+.25,0.)*.72)*(1.-.55*exp(-gap*gap/.0022))*mix(.42,1.,smoothstep(0.,ed*.75,dU))*(1.-.55*x*x);
    t+=K*.42*pow(max(dot(n,hv),0.),50.); c=mix(c,t,k*op); }
  return c*mix(.36,1.,smoothstep(0.,.018,dU))*mix(.50,1.,smoothstep(0.,.010,dL)); }
vec3 person(vec2 P){
  float edge; vec2 q=place(P,edge); if(edge<.004) return shot(P);
  float S=fO.z; vec2 ex=fA.xy, ey=vec2(-ex.y,ex.x); vec4 r0, r1; vec2 s=mix(q,warp(q,r0,r1),edge); vec3 c=shot(fO.xy+(ex*s.x+ey*s.y)*S), K=key.rgb;
  vec4 sk=textureLod(folds,vec2(P.x/size.x,1.-P.y/size.y),0.), l=lens(q);
  float in1=min(q.y-l.x,l.y-q.y), hole=smoothstep(-1.,1.,in1*S)*smoothstep(.0,.006,l.y-l.x)*mU.w*edge, ins=max(r0.x,r1.x), bare=(1.-ins)*(1.-hole);
  c*=mix(vec3(1),pow(vec3(max(sk.z,.02)),vec3(.80,1.06,1.12)),bare);
  if(central(q)){ float red=0.; vec2 z=q-nS.xy; red+=exp(-dot(z,z)/.0050); for(int n=0;n<2;n++){ z=q-eC[n].xy-vec2(0,.015); red+=.75*exp(-dot(z,z)/.0120);
  z=q-vec2(n==0?-fA.z:fA.w,0.)*2.1-vec2(0,-.10); red+=.60*exp(-dot(z,z)/.0110); }
    red=min(red,1.)*cry.x*edge*bare; float L=lum(c); c=mix(c,vec3(L)*vec3(1.75,.70,.68)+c*vec3(.18,0.,0.),red*.50); }
  for(int i=0;i<2;i++){ vec4 r=i==0?r0:r1; if(r.x<=0.) continue; vec4 B=eB[i]; float wy=r.w, tr=sin(time*52.+float(i)*2.)*.5+sin(time*71.+1.)*.5;
    float sA=smoothstep(0.,.012,r.y); c*=mix(1.,(.55+.45*sA)*1.12,B.w*r.x);
    vec2 p=vec2(r.z*eD[i].x,wy*(eD[i].y+eD[i].z)*.5)/.078; vec4 nz=textureLod(noiseT,p*.11+vec2(time*.07,-time*.05),1.);
    vec3 N=normalize(vec3(p*.80+(nz.rg-.5)*.22+vec2(tr,-tr)*.030,1.)); N=vec3(N.xy,sqrt(max(1.-dot(N.xy,N.xy),0.))); vec3 R=reflect(vec3(0,0,-1),N), m=mirror(R,3.4);
    c+=m*.055*B.w*r.x*smoothstep(.002,.012,r.y); float hx=sign(sun.x+.01);
    vec2 z=(p-vec2(hx*.19,-.13)-vec2(tr,-tr)*.022-(nz.rg-.5)*.05-(i==0?gz.xy:gz.zw)*3.4)/vec2(.150,.165)/(1.+.08*tr); z.x+=z.y*.18*hx;
    float bent=pow(abs(z.x*z.x*z.x)+abs(z.y*z.y*z.y),.333); c+=(K*1.35+.08)*(1.-smoothstep(.45,1.2,bent))*(.80+.20*z.y*-1.)*B.w*r.x*smoothstep(.0,.008,r.y);
    z=(p-vec2(-sign(sun.x+.01)*.26,.34-tr*.03))/vec2(.17,.085); c+=(K*.9+.05)*exp(-dot(z,z)*1.4)*.55*B.w*r.x;
    float top=1.-B.z*.56+.10*(nz.b-.5)*B.z+.04*sin(r.z*7.+time*19.)*B.z, pool=smoothstep(top-.06,top+.06,wy)*step(.01,B.z), bead=exp(-(wy-top)*(wy-top)/.0040)*smoothstep(.95,.35,abs(r.z))*smoothstep(.30,.75,nz.g+.25*sign(sun.x)*r.z);
    c=mix(c,c*1.30+K*(.045+.75*bead)+amb*.03,pool*r.x*min(B.z*4.,1.)); }
  if(central(q)) for(int i=0;i<2;i++){ vec4 r=i==0?r0:r1; vec2 z=q-eC[i].xy; float v=dot(z,vec2(-eC[i].w,eC[i].z));
  c*=1.-eB[i].y*edge*.80*exp(-sq((v-eD[i].z*max(1.-r.z*r.z,0.))/.0075))*smoothstep(1.05,.85,abs(r.z))*step(-.4,r.y); }
  if(hole>0.) c=mix(c,inside(q,l,K),hole);
#ifndef LIGHT
  if(gate.y>.01){ vec4 nz=textureLod(noiseT,q*vec2(3.1,1.3)+vec2(0.,-time*.06),1.); vec3 N=vec3(sk.xy,sqrt(max(1.-dot(sk.xy,sk.xy),0.)));
  N=normalize(N+vec3(nz.rg-.5,0.)*.35); vec3 m=mirror(reflect(vec3(0,0,-1),N),2.6);
    float w=gate.y*sk.a*bare, f=1.-max(N.z,0.); f*=f; c=c*(1.-.14*w)+m*(.030+.4*f*f)*w*(.45+.35*smoothstep(.2,.8,nz.b))*clamp(lum(c)*9.,.06,1.); }
#endif
  return fade<1.?mix(shot(P),c,fade):c; }
float waterHeight(vec4 w){ float s=min(w.r,1.), m=1.7*sqrt(max(1.-sqrt(s),0.)), kr=w.g*100., R=kr/max(w.r,.02), fo=min(w.b/max(w.r,.02),1.);
return mix(R*((m<1.?sqrt(1.-m*m):0.)+.55*log(max(w.r,1.))),kr*.62/(1.+kr/nearS*10.),fo); }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, P1=P; vec4 w0=vec4(0); float cov=0., film=0., hgt=0., S=nearS, shade=0.; vec3 N=vec3(0,0,1), K=key1.rgb;
  if(gate.z>.5&&ownAt(P,length(local(P)-vec2(0,-.22))/max(fade,.001))<=0.) discard;
  if(gate.x>.5){ w0=textureLod(wet,uv,0.);
    if(w0.r>.02){ film=min(w0.b/max(w0.r,.02),1.); hgt=waterHeight(w0); vec2 e=1.6/vec2(textureSize(wet,0));
    vec2 g=vec2(waterHeight(textureLod(wet,uv+vec2(e.x,0),0.))-waterHeight(textureLod(wet,uv-vec2(e.x,0),0.)),waterHeight(textureLod(wet,uv-vec2(0,e.y),0.))-waterHeight(textureLod(wet,uv+vec2(0,e.y),0.)))/(2.*e*size);
      cov=mix(smoothstep(.17,.34,w0.r),smoothstep(.02,.30,w0.r),film); g*=1.3*mix(1.,smoothstep(.03,.60,w0.r),film);
#ifndef LIGHT
      if(film>.05){ vec4 nz=textureLod(noiseT,local(P)*vec2(4.6,1.25)-vec2(0.,time*1.25),.5); g+=(nz.rg-.5)*vec2(1.7,.80)*film*cov*smoothstep(.05,.5,w0.r); }
#endif
      N=normalize(vec3(-g,1.)); P1=P-N.xy*mix(hgt*1.9+S*.040,hgt*1.3+S*.010,film)*cov; }
    vec4 ws=textureLod(wet,uv+vec2(sun1.x*.016,-sun1.y*.020)*S/size,0.); shade=smoothstep(.10,.75,ws.r)*(1.-cov)*textureLod(folds,uv,0.).a; }
  if(cov<.004&&cry.w>=1.){ float ed; place(P,ed); if(ed<.004){ o=vec4(textureLod(cam,uv,0.).rgb,1.); return; } }
  vec3 c=person(P1); c*=1.-.42*shade;
  if(cov>0.){
    float f=dot(N.xy,sun1.xy)/max(length(sun1.xy),.01), nz=N.z, F=.03+.80*pow(max(1.-nz,0.),3.2); vec3 R=reflect(vec3(0,0,-1),N), m=mirror(R,mix(1.6,2.2,film));
    float Lm=lum(m)/max(lum(K),.01);
    vec3 b=c*(1.+mix(.55,.95,film)*max(-f,0.)-mix(.35,.22,film)*max(f,0.)), a=b*(1.-mix(.42,.0,film)*smoothstep(.80,.25,nz))*mix(1.,.90,film);
    a=mix(a,m*1.10,min(F,.85)*mix(.80,.22,film)); float sp=max(dot(N,normalize(sun1.xyz+vec3(0,0,1.))),0.); sp*=sp; sp*=sp; sp*=sp; sp*=sp; sp*=sp;
    a+=K*(smoothstep(1.3,2.9,Lm)*.95*(1.-film)+film*(1.10*sp*sp*sp+.10*sp+.012));
#ifndef LIGHT
    if(film<.99){ float froth=(1.-smoothstep(.004,.030,hgt/S))*(.35+.65*smoothstep(.35,.75,textureLod(noiseT,P/S*vec2(4.6,2.2)+vec2(0.,-time*2.),0.).g));
    a=mix(a,amb1+K*.85,froth*.50*(1.-film)); }
#endif
    a/=1.+max(lum(a)-.80,0.)*.55; c=mix(c,a,cov); }
  c=sqrt(max(c,0.)); o=vec4(cry.w<1.?mix(textureLod(cam,uv,0.).rgb,c,cry.w):c,1.); }
"""

    /** Отрезок воды: a — два конца, b — толщина на концах и место в шуме, c — доля и плёнка на коже (меньше нуля — гладкая струя). */
    const val BLOB_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec2 c; uniform vec2 size; out vec2 q; flat out vec4 vb; flat out vec2 vc;
flat out float L;
void main(){ vec2 e=a.zw-a.xy; L=max(length(e),.01); vec2 x=e/L, y=vec2(-x.y,x.x), k=vec2(gl_VertexID&1,gl_VertexID>>1); float R=max(b.x,b.y)*1.7+1.5;
q=vec2(mix(-R,L+R,k.x),mix(-R,R,k.y)); vb=b; vc=c;
  vec2 p=a.xy+x*q.x+y*q.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);}
"""

    /** Капля, протянутая вдоль отрезка: соседние сходятся без бусин под любым углом. Толщина, она же с радиусом, доля плёнки. */
    const val BLOB = """in vec2 q; flat in vec4 vb; flat in vec2 vc; flat in float L; uniform sampler2D noiseT; out vec4 o;
void main(){ float h=clamp(q.x/L,0.,1.), r=mix(vb.x,vb.y,h)*1.7+.01; vec2 d=vec2(q.x-h*L,q.y)/r; bool chain=vb.z>-.5; float k=max(1.-dot(d,d),0.); k*=k*vc.x; if(chain){
float c=max(1.-q.y*q.y/(r*r),0.), s=sqrt(c), x0=clamp(-q.x/r,-s,s), x1=clamp((L-q.x)/r,-s,s);
k=.9375*vc.x*((c*c*x1-.6667*c*x1*x1*x1+.2*x1*x1*x1*x1*x1)-(c*c*x0-.6667*c*x0*x0*x0+.2*x0*x0*x0*x0*x0)); }
  float u=mix(vb.z,vb.w,h), n=textureLod(noiseT,vec2(u,q.y/r*.13+u*.37),0.).r+.7*textureLod(noiseT,vec2(u*2.3+.4,q.y/r*.30),0.).g;
  k*=mix(1.,.05+1.15*n,chain?vc.y>0.?.45:1.+vc.y:0.);
  o=vec4(k,k*r*.01,k*max(vc.y,0.),0.); }
"""

    /** a — место, радиус, видимость; b — движение, вид ([CryWater]), случайное. */
    const val DROP_VERTEX = LiveShaders.LAMP + """uniform int slot; layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 z; flat out vec4 v; flat out vec4 mid;
void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; v=vec4(a.zw,b.z,b.w); mid=vec4(a.x/size.x,1.-a.y/size.y,b.xy); lamp(slot); vec2 p=z*(a.z*(b.z>.5?1.25:1.)+1.5);
  if(b.z<.5){ float l=length(b.xy); if(l>.1){ vec2 e=b.xy/l; float s=dot(p,e); p+=e*s*min(l/a.z*.55,2.6); } } else if(b.z<1.5||b.z>2.5){ p.y=z.y<0.?p.y*(1.+b.x):p.y; }
  p+=a.xy; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);}
"""

    /** Мелочь поверх кадра: капля в полёте, капля на стекле камеры, слеза на коже, пузырь. */
    const val DROP = LiveShaders.LIT + """in vec2 z; flat in vec4 v; flat in vec4 mid; uniform sampler2D cam, env, room, noiseT; uniform vec2 size; out vec4 o;
vec3 mirror(vec3 R,float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
void main(){ float r=v.x; vec3 K=key.rgb;
  if(v.z<.5){ float d=length(z)*(r+1.5), cov=1.-smoothstep(r-1.,r+1.,d); if(cov<.01) discard; vec2 u=gl_FragCoord.xy/size, w=z*(r+1.5)/max(r,1.);
  float zz=sqrt(max(1.-dot(w,w),0.)); vec3 N=normalize(vec3(w,zz+.05)), R=reflect(vec3(0,0,-1),N), m=mirror(R,2.);
    vec3 c=lin(textureLod(cam,u+vec2(-N.x,N.y)*r*2.2/size,0.).rgb)*(.75+.6*max(N.y,0.))*(.6+.4*zz)+amb*.10+m*(.06+.55*pow(max(1.-zz,0.),3.))+K*smoothstep(1.4,2.6,lum(m)/max(lum(K),.01))*1.1;
    float l=length(mid.zw), ln=min(l/r*.55,2.6), al=l>.1?dot(w,mid.zw)/l:0., ac=l>.1?(w.x*mid.w-w.y*mid.z)/l:w.x; ac=(ac-.25)/.24;
    c+=K*.55*exp(-ac*ac)*(1.-al*al)*min(ln,1.); float a=clamp(.16+.22*sq(1.-zz)+lum(c)*.7,0.,.95)*mix(1.,(1.-al*al)*1.25/(1.+.30*ln),min(ln*1.2,1.));
    o=vec4(sqrt(max(c,0.)),1.)*a*cov*v.y; return; }
  vec2 w=z*(r*1.25+1.5)/r;
  if(v.z<1.5){
    float up=max(-w.y,0.); w.x/=mix(1.,.62,smoothstep(.1,1.1,up)*min(mid.z,1.));
    float an=atan(w.y,w.x+1e-4), d=length(w)*(1.+.055*sin(an*2.+v.w*40.)+.045*sin(an*3.+v.w*70.)), cov=1.-smoothstep(.70,1.05,d); if(cov<.01) discard;
    float b=d*d; vec2 g=w*(.55+.45*b); vec3 c=lin(textureLod(env,clamp(mid.xy+vec2(-g.x,g.y)*vec2(.34,.40),.02,.98),1.2).rgb);
    c=mix(c,lin(textureLod(env,mid.xy+vec2(w.x,-w.y)*r*.5/size,1.).rgb),.30); float f=dot(w,sun.xy)/max(length(sun.xy),.01);
    c*=(1.10+.60*smoothstep(-.2,-.9,f)*b)*(1.-.50*smoothstep(.55,1.,d)*(.45+.55*smoothstep(-.6,.5,f))); vec2 s=(w-sun.xy*.62)/vec2(.24,.15);
    c+=K*.48*exp(-dot(s,s)*1.1)+K*.18*exp(-dot(w+sun.xy*.6,w+sun.xy*.6)*9.);
    o=vec4(sqrt(max(c,0.)),1.)*cov*v.y; return; }
  if(v.z>2.5){
    w.x/=mix(1.,.45,smoothstep(.0,1.15,-w.y)); float d=length(w), aa=1.6/r, cov=1.-smoothstep(1.-aa*2.,1.+aa,d); if(cov<.01) discard;
    float zz=sqrt(max(1.-d*d,0.)), f=dot(w,sun.xy)/max(length(sun.xy),.01); vec3 N=normalize(vec3(w,zz+.25)), m=mirror(reflect(vec3(0,0,-1),N),2.);
    vec3 c=lin(textureLod(cam,gl_FragCoord.xy/size+vec2(-w.x,w.y)*r*.7/size,0.).rgb)*(.88+.90*smoothstep(.1,-.95,f)*(.4+.6*d))*(1.-.45*smoothstep(.55,1.,d)*smoothstep(-.3,.6,f))+K*.030;
    c+=m*(.03+.45*pow(max(1.-zz,0.),3.)); vec2 s=(w-sun.xy*vec2(.55,.42))/vec2(.16,.13); c+=K*1.05*exp(-dot(s,s));
    o=vec4(sqrt(max(c,0.)),1.)*cov*v.y*mix(1.,.80,smoothstep(.6,1.,d)); return; }
  float d=length(w), aa=1.5/r, cov=1.-smoothstep(1.-aa,1.+aa,d); if(cov<.01) discard; float zz=sqrt(max(1.-d*d,0.)), rim=1.-zz;
  vec3 N=vec3(w,zz), B=vec3(-w*.92,sqrt(max(1.-d*d*.85,0.))); vec4 nz=textureLod(noiseT,w*.10+v.w+vec2(0.,mid.w*.12),0.);
  float hole=mid.z>0.?smoothstep(mid.z-.12,mid.z+.02,nz.r*.8+.2*nz.g):1.; vec3 m=mirror(reflect(vec3(0,0,-1),N),1.1), m2=mirror(reflect(vec3(0,0,-1),B),1.6);
  float F=.045+.55*rim*rim*rim, ph=9.*rim+nz.g*7.+w.y*2.;
  vec3 tint=.62+.38*cos(ph+vec3(0.,2.1,4.2)), c=(m*F*1.9+m2*F*.9)*mix(vec3(1),tint*1.35,.75)+K*(smoothstep(1.6,3.2,lum(m)/max(lum(K),.01))*.85+smoothstep(1.8,3.2,lum(m2)/max(lum(K),.01))*.28)+(amb*.5+K*.35)*tint*.85*pow(rim,1.8)+K*.45*smoothstep(1.-aa*3.5,1.-aa,d);
  float a=clamp(.05+.30*pow(rim,2.5)+lum(c)*.55,0.,.95); o=vec4(sqrt(max(c,0.)),1.)*a*cov*hole*v.y; }
"""
}
