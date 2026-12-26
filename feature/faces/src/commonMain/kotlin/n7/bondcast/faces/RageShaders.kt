package n7.bondcast.faces

/** Тексты из lab/faces/shader/rage.js; правила — в [SceneShaders]. Дым, огонь и искры — в [RageSmokeShaders]. */
internal object RageShaders {

    const val HEADER = LiveShaders.HEADER

    /**
     * `face` — точка кадра в осях лица, `warp` — откуда взять кожу: гримаса, щёки, рот. `lens` — просвет рта: верхняя и нижняя губа в этом
     * столбце, доля полуширины, высота просвета. Числа кладёт [RageUniforms.face].
     *
     * fO: середина рта, высота лица, от губы до подбородка. fA: ось лица, полуширины рта. fL: губы на картинке — верхняя, нижняя, уголки.
     * mA: ширина рта, верх, низ, округлость. mB: губы внутрь, уголки вниз. fC: щёки, желваки, подбородок вверх. fN: нос, ноздри, морщины.
     * fE: глаза. fH: середина головы, насколько она растёт. fB: брови, внутренний и внешний конец. fV: вены на лбу.
     * mood: злость бровей, невинность, прищур, моргание. stir: сдвиг и поворот головы.
     */
    const val WARP = """uniform vec4 fO, fA, fL, mA, mB, fC, fN, fE, fH, fB[2], fV[4]; uniform vec4 mood, stir; uniform vec2 eyeW, drop; uniform vec4 eyeH;
vec2 face(vec2 P){ vec2 d=(P-fO.xy)/fO.z; return vec2(dot(d,fA.xy),dot(d,vec2(-fA.y,fA.x))); }
vec4 lens(vec2 q){
  float x=q.x-mB.w, w=(x>0.?fA.w:fA.z)*mA.x, t=min(abs(x)/w,1.), c=(x>0.?fL.w:fL.z)+mB.z, m=pow(max(1.-t*t,0.),mA.w);
  return vec4(c+(mA.y-c)*m, c+(mA.z-c)*m, t, m); }
float holeAt(vec2 q){ vec4 l=lens(q); float v=min(q.y-l.x,l.y-q.y); return smoothstep(-1.2,1.2,v*fO.z)*smoothstep(.0,.006,l.y-l.x); }
vec2 before(vec2 q){
  vec2 e=q-fH.xy; float g=exp(-pow(dot(e,e)/.40,1.6)); q-=stir.xy*g; q+=vec2(-e.y,e.x)*stir.z*g; q-=e*fH.zw*g; return q; }
vec2 warp(vec2 q){
  for(int n=0;n<2;n++){ float s=n==0?-1.:1., k=eyeW[n]/.105; vec4 b=fB[n];
    vec2 di=vec2(-s*.026*k,drop[n])*mood.x+vec2(s*.004,-.062)*mood.y, dm=vec2(-s*.012*k,drop[n]*.55)*mood.x+vec2(0.,-.052)*mood.y, dx=vec2(0,-.020)*mood.x+vec2(0,-.020)*mood.y, mid=mix(b.xy,b.zw,.45);
    vec2 r=vec2(max(k,.55),1.); vec2 a=(q-b.xy-di)/r; float wd=max(drop[n]/.075,1.); wd=mix(1.,wd,min(mood.x,1.)); float g=exp(-dot(a,a)/(.0060*wd)); q-=di*g; a=(q-mid-dm)/r; g=exp(-dot(a,a)/(.0048*wd))*.8; q-=dm*g; a=(q-b.zw-dx)/r; q-=dx*exp(-dot(a,a)/.0055);
    vec2 c=n==0?fE.xy:fE.zw, e=q-c; g=exp(-e.x*e.x/(.0085*k*k+.001)-e.y*e.y/.0052); q.y+=e.y*min(mood.z,2.)*g; q.x+=e.x*.10*min(mood.z,1.)*g;
    if(mood.w>.001){ vec2 h=n==0?eyeH.xy:eyeH.zw; e=q-c; float t=e.x/(eyeW[n]*1.22), v=sqrt(max(1.-t*t,0.)), yc=mix(-h.x,h.y*1.05,mood.w)*v, sh=yc+h.x*v+.011*smoothstep(0.,.25,mood.w)*step(.002,h.x)*min(v*3.,1.); if(e.y<yc) q.y-=sh*(1.-smoothstep(0.,max(.125,(h.x+h.y)*1.75),yc-e.y)); } }
  { vec2 e=q-fN.xy; float g=exp(-e.x*e.x/.0075-sq(e.y-.012)/.0022); q.x-=e.x*.36*fN.z*g; q.y+=(.010+e.y*.25)*fN.z*g; q.y+=.020*fN.w*exp(-e.x*e.x/.004-sq(e.y+.05)/.008); }
  for(int n=0;n<2;n++){ float w=n==0?-fA.z:fA.w, k=n==0?fC.x:fC.y; vec2 e=q-vec2(w*mix(1.80,2.05,clamp(k-1.,0.,1.)),.015); float g=exp(-dot(e,e)/(.0165+.013*clamp(k-1.,0.,1.))); q-=e*clamp(.36*k*g,-.3,.52); }
  float x=q.x-mB.w*exp(-q.y*q.y/.03), s=x>0.?1.:-1., w=s>0.?fA.w:fA.z, wo=w*mA.x, a=abs(x); vec4 l=lens(vec2(x+mB.w,q.y)); float t2=l.z*l.z, cs=s>0.?fL.w:fL.z;
  float out1=max(max(l.x-q.y,q.y-l.y),0.), gy=1.-(q.y<l.x?smoothstep(.02,.125,out1):smoothstep(.03,.21,out1)), xs=a<wo?mix(a,a/mA.x,gy):a+(w-wo)*(1.-smoothstep(wo,wo+.24,a))*gy;
  float su=mix(fL.x,cs,t2), sl=mix(fL.y,cs,t2), hx=1.-smoothstep(wo,wo*2.2,a), y=q.y;
  if(q.y<l.x){ float d=l.x-q.y; y=q.y+(su-mB.x*l.w-l.x)*(1.-smoothstep(.012,.150,d))*hx; }
  else if(q.y>l.y){ float d=q.y-l.y, jaw=(fL.y+mB.y-mA.z)*(1.-smoothstep(.22,.56,a)), lip=(sl+mB.y*l.w-l.y)*hx, sh=mix(lip,jaw,smoothstep(0.,mix(.24,.08,clamp(mB.y*20.,0.,1.)),d)); y=q.y+sh*(1.-smoothstep(fO.w*.80,fO.w+.34,d)); }
  else y=mix(su,sl,(q.y-l.x)/max(l.y-l.x,1e-4));
  return vec2(s*xs,y); }
"""

    /** Видна ли кожа там, где вена: под волосами её не рисуем. */
    const val FACE_VERTEX = """uniform sampler2D env; uniform vec4 fO, fA, fV[4]; uniform vec2 size, brow; out vec2 uv; flat out vec2 bare;
vec3 at(vec2 q){ vec2 p=fO.xy+(fA.xy*q.x+vec2(-fA.y,fA.x)*q.y)*fO.z; return textureLod(env,vec2(p.x/size.x,1.-p.y/size.y),.8).rgb; }
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); vec3 k=at(brow)+.03; float lk=dot(k,vec3(1));
  for(int n=0;n<2;n++){ float worst=0.; for(int i=0;i<4;i++){ vec4 a=fV[n*2+(i>>1)]; vec3 c=at((i&1)==0?a.xy:a.zw)+.03; float l=dot(c,vec3(1)); worst+=abs(log(l/lk))*.8+length(c/l-k/lk)*5.; } bare[n]=1.-smoothstep(.30,.60,worst*.25); } }
"""

    /**
     * Вырез вокруг одного лица, вполовину мельче кадра. A: откуда взять точку (в высотах лица), рот, далеко ли до губ. B: наклон рельефа,
     * складки, вена. rootAt, rootK: где из лба лезут рога, как он вздут и сколько там складок. Точка достаётся ближайшему лицу, а гаснущее уступает своё место.
     */
    const val FACE = LiveShaders.COLOR + WARP + LiveShaders.OTHERS + """in vec2 uv; flat in vec2 bare; uniform vec2 size, middle; uniform sampler2D noiseT; uniform float vein, shown; uniform vec4 rootAt; uniform vec2 rootK; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
float seg(vec2 p,vec2 a,vec2 b){ vec2 d=b-a; return length(p-a-d*clamp(dot(p-a,d)/dot(d,d),0.,1.)); }
vec2 veinAt(vec2 q,int n){
  vec4 a=fV[n*2], b=fV[n*2+1]; float w=.0135*(1.+.35*vein); q+=(textureLod(noiseT,q*1.7+float(n)*.3,0.).rg-.5)*.034;
  vec2 m=mix(a.xy,a.zw,.5), e=a.zw-a.xy, p=vec2(-e.y,e.x); float d=min(seg(q,a.xy,m+p*.16),seg(q,m+p*.16,a.zw)), d2=min(seg(q,m+p*.16,b.xy),seg(q,mix(m+p*.16,b.xy,.6),b.zw)); d=min(d,d2+.0030);
  float r=d/w; return vec2(exp(-r*r)*w*1.25, exp(-r*r*.55)); }
float relief(vec2 q,out float fold,out float ves){
  float h=0.; fold=0.; ves=0.; vec2 g0=mix(fB[0].xy,fB[1].xy,.5); float gap=max(abs(fB[1].x-fB[0].x),.05);
  { vec2 e=q-g0-vec2(0,.030); float a=mood.x*.95, l=exp(-e.y*e.y/.0030);
    for(int n=0;n<2;n++){ float s=n==0?-1.:1., d=e.x-s*(gap*.27+e.y*.16*-1.)-.003; float f=exp(-d*d/.00007)*l*a; h-=.0125*f; fold+=f; }
    h+=.010*exp(-e.x*e.x/(gap*gap*.02+.0002))*l*a; for(int n=0;n<2;n++){ vec2 c=(n==0?fB[0].xy:fB[1].xy)+vec2(0.,.055)*mood.x-q; h+=.012*a*exp(-dot(c,c)/.0026); }
    vec2 b=q-vec2(mix(g0.x,fN.x,.35),mix(g0.y,fN.y,.42)); float f=exp(-b.x*b.x/.0011-b.y*b.y/.0007)*max(fN.w,0.); h+=.0045*sin(b.y*230.+b.x*b.x*1500.)*f; }
  { vec2 e=q-g0+vec2(0,.105); float yy=e.y+.55*e.x*e.x+.012*sin(e.x*23.); float f=exp(-e.x*e.x/.013-yy*yy/.0013)*mood.y; h+=.0040*cos(yy*175.)*f; }
  for(int n=0;n<2;n++){ float s=n==0?-1.:1., ww=n==0?fA.z:fA.w, k=ww/.115; float px=(q.x-mB.w)*s/ww, y=q.y;
    float v=clamp((y+.165)/.215,0.,1.), d=(px*.115-max(mA.x-1.,0.)*.13*v-(.070+.085*pow(v,.62)))*.9, a=fN.w*sin(v*3.1416); float f=exp(-d*d/.00022)*a; h+=-.0095*f+.011*exp(-sq((d-.026)/.022))*a; fold+=f*.6;
    vec2 e=vec2((px-1.80)*.115,y-.015); h+=(n==0?fC.x:fC.y)*.046*exp(-dot(e,e)/.0090);
    e=vec2((px-2.75)*.115,y-.085); h+=fC.z*.020*exp(-e.x*e.x/.0016-e.y*e.y/.0060);
    float on=vein*bare[n]; if(on>0.){ vec2 vn=veinAt(q,n)*on; h+=vn.x; ves=max(ves,vn.y); } }
  for(int n=0;n<2;n++) if(rootK.x+rootK.y>0.){ vec2 e=q-(n==0?rootAt.xy:rootAt.zw); float d=length(e*vec2(1.,1.1)); h+=.040*rootK.x*exp(-d*d/.0042); d+=(textureLod(noiseT,q*2.6+float(n)*.4,0.).r-.5)*.07; float r=(d-.095)/.036; h+=.009*rootK.y*exp(-r*r); fold+=.55*exp(-d*d/.0060)*rootK.y+.30*rootK.x*exp(-d*d/.0022); }
  { float dy=q.y-(fL.y+mA.z)*.5-fO.w*.40, x=q.x-mB.w; float f=exp(-dy*dy/.00025-x*x/.006)*fC.w; h-=.008*f; fold+=f*.4; h+=.014*exp(-sq(q.y-fO.w*.78-mA.z)/.0030-x*x/.0050)*fC.w; }
  return h; }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, b=min(P,size-P)/min(size.x,size.y), be=1.-exp(-b/.05), q=face(P); float r=length(P-middle)/fO.z, own=ownAt(P,r/max(shown,.001)); if(own<=0.) discard;
  float edge=be.x*be.y*(1.-smoothstep(.70,1.0,r))*own; A=B=vec4(0); if(edge<=0.) return;
  vec2 q0=q; q=mix(q,before(q),edge); vec2 d=mix(q0,warp(q),edge)-q0;
  float f,v,f1,v1,e=2./fO.z, h=relief(q,f,v); vec2 g=vec2(relief(q+vec2(e,0),f1,v1)-h,relief(q+vec2(0,e),f1,v1)-h)/e; g/=1.+length(g)*.45; g*=edge;
  vec4 l=lens(q); A=vec4(d*shown, holeAt(q)*edge*shown, min(q.y-l.x,l.y-q.y)); B=vec4(g,f*edge,v*edge)*shown; }
"""

    /**
     * Кадр целиком: дрожь, горячий воздух, кожа, рот с зубами, копоть, отсвет огня, сверху дым.
     *
     * По местам лиц — fO: середина рта, высота, сколько эффекта. fA: ось, полуширины глаз. wave: волна рыка — место, радиус, сила.
     * fire: место, высота к зрителю, сила. teeth: место и размер зубов, есть ли. mouth: темнота, раскрытие, нижняя губа, ширина. look: глаза.
     * Одно на всех — shake: сдвиг, увеличение, жар воздуха. flush: высота красного столбика, сила, удар сердца, жар в глотке.
     * sootK: сила копоти, до какой высоты осыпалась, время, жар дыма. whole: показ, размер завихрений воздуха, доля картинки зубов, её сторона.
     * hornK: есть ли рога, накал, какая уменьшенная копия годится в тень.
     */
    const val PICTURE = LiveShaders.COLOR + """in vec2 uv; out vec4 o;
uniform sampler2D cam, env, warpA, warpB, geo, noiseT, smoke, shade, tile, lightT, horn; uniform vec3 hornK; uniform vec2 size;
uniform vec4 fO[4], fA[4];
uniform vec4 shake;
uniform vec4 wave[4];
uniform vec4 flush;
uniform vec4 sootK;
uniform vec4 fire[4];
uniform vec4 teeth[4];
uniform vec4 mouth[4];
uniform vec4 look[4];
uniform vec4 whole;
vec2 toUv(vec2 p){ return vec2(p.x/size.x,1.-p.y/size.y); }
vec4 soft(sampler2D t,vec2 u){
  vec2 ts=vec2(textureSize(t,0)), p=u*ts-.5, i=floor(p), f=p-i, f2=f*f, f3=f2*f; vec2 w0=(1.-3.*f+3.*f2-f3)/6., w1=(4.-6.*f2+3.*f3)/6., w3=f3/6., w2=1.-w0-w1-w3, g0=w0+w1, g1=w2+w3, h0=(i-.5+w1/g0)/ts, h1=(i+1.5+w3/g1)/ts;
  return (textureLod(t,h0,0.)*g0.x+textureLod(t,vec2(h1.x,h0.y),0.)*g1.x)*g0.y+(textureLod(t,vec2(h0.x,h1.y),0.)*g0.x+textureLod(t,h1,0.)*g1.x)*g1.y; }
vec3 tone(vec3 c){ return mix(c,.60+.40*(1.-exp(-(c-.60)/.40)),step(.60,c)); }
void main(){
  float mn=min(size.x,size.y); vec2 P=vec2(uv.x,1.-uv.y)*size, mid=size*.5; P=mid+(P-mid)/shake.z+shake.xy; vec2 us=toUv(P);
  vec2 b=min(P,size-P)/mn, be=1.-exp(-b/.05); float edge=be.x*be.y;
  vec4 sh=textureLod(shade,us,0.); vec2 hz=vec2(0); float air=sh.r*.030+shake.w;
  if(air>0.){ vec2 h=P/whole.y; vec2 n1=textureLod(noiseT,h*vec2(1.5,.9)+vec2(0,sootK.z*1.5),0.).rg-.5, n2=textureLod(noiseT,h*vec2(3.4,2.2)+vec2(.3,sootK.z*2.6),0.).ba-.5; hz=(n1*.6+n2*.4)*air*whole.y*edge; }
  for(int i=0;i<4;i++) if(wave[i].w>0.){ vec2 d=P-wave[i].xy; float l=length(d)+1., k=(l-wave[i].z)/(fO[i].z*.13); hz+=d/l*wave[i].w*exp(-k*k)*k*edge; }
  P+=hz; vec2 u=toUv(P);
  int n=0; float r=1e9, r2=1e9; for(int i=0;i<4;i++) if(fO[i].w>0.){ float d=length(P-fO[i].xy+vec2(-fA[i].y,fA[i].x)*fO[i].z*.12)/(fO[i].z*max(fO[i].w,.001)); if(d<r){ r2=r; r=d; n=i; } else r2=min(r2,d); }
  vec4 O=fO[n], A=vec4(0), B=vec4(0); float S=O.z, on=smoothstep(.0,.10,r2-r)*O.w; vec2 ex=fA[n].xy, ey=vec2(-ex.y,ex.x), q=(P-O.xy)/S, Q=P; q=vec2(dot(q,ex),dot(q,ey)); bool isNear=r*O.w<1.6;
  if(isNear){ A=textureLod(warpA,u,0.); B=textureLod(warpB,u,0.); Q+=(ex*A.x+ey*A.y)*S; }
  vec4 G=textureLod(geo,toUv(Q),0.); vec3 raw=textureLod(cam,toUv(Q),0.).rgb, c=lin(raw); float cover=smoothstep(.2,1.2,G.a);
  vec3 N0=vec3(G.xy,sqrt(max(0.,1.-dot(G.xy,G.xy)))), N=normalize(vec3(-(ex*B.x+ey*B.y),1.)), sun=vec3(0,0,1), key=vec3(0);
  if(isNear){
  vec2 s=q+A.xy; key=texelFetch(lightT,ivec2(0,n),0).rgb; sun=normalize(vec3((texelFetch(lightT,ivec2(2,n),0).r*2.-1.)*.55,-.62,.72)); vec3 skin2=texelFetch(lightT,ivec2(3,n),0).rgb, skin=sqrt(skin2); float lodS=8.-log2(S);
  float lc=dot(raw,vec3(1)), ls=dot(skin,vec3(1)); vec3 dq=raw/(lc+.05)-skin/(ls+.05);
  float faceIn=smoothstep(1.25,1.9,G.a), neck=smoothstep(.10,.30,q.y)*(1.-smoothstep(.30,.62,abs(q.x)))*(1.-smoothstep(.75,1.25,q.y));
  float eyes=1.-smoothstep(.7,1.15,min(length((s-look[n].xy)/vec2(fA[n].z*1.18,.034)),length((s-look[n].zw)/vec2(fA[n].w*1.18,.034))));
  float like=(1.-smoothstep(.26,.62,length(dq)*3.4*smoothstep(.10,.5,lc)))*smoothstep(.08,.30,lc/ls), sk=max(like*max(faceIn,neck),faceIn*.80*smoothstep(.02,.16,lc/ls)); sk*=(1.-eyes*.85)*on;
  float big=max(textureLod(noiseT,s*1.3+.2,max(lodS+.38,0.)).r*.55+textureLod(noiseT,s*3.1,max(lodS+1.63,0.)).g*.45,0.);
  float df=dot(N,sun)/sun.z; vec3 dark=pow(vec3(clamp(df,.10,1.9)),vec3(.80,1.05,1.10)); c*=mix(vec3(1),dark,.92*mix(.45,1.,like)*step(.001,cover)); c*=1.-vec3(.30,.45,.45)*clamp(B.z,0.,1.);
  float yy=q.y+(big-.5)*.16+.018*sin(q.x*21.+sootK.z*5.), col=1.-smoothstep(-.05,.10,flush.x-yy), front=exp(-sq((flush.x+.03-yy)/.075));
  float blood=clamp(col*(.80+.45*(big-.4)),0.,1.)*flush.y*sk; float lv=lum(c);
  vec3 redc=vec3(1.18,.30,.235)*mix(vec3(lv),c,.35)*1.10; c=mix(c,redc,blood*.90);
  float heat=flush.y*sk*(front*.9+col*(.30+.40*flush.z)); c+=vec3(.34,.030,.012)*heat*(.18+.82*lv/(lv+.12))*(.35+lum(key));
  { vec3 H=normalize(sun+vec3(0,0,1)); vec3 Nn=normalize(vec3(N0.xy*.9+N.xy*.8,N0.z)); c+=key*(pow(max(dot(Nn,H),0.),38.)*.16)*blood*(.5+big)*smoothstep(.25,.8,lc/ls); }
  c=mix(c,c*vec3(.86,.62,.74),clamp(B.w,0.,1.)*.55*sk);
  if(sootK.x>0.&&faceIn>0.){ float d=textureLod(noiseT,s*2.3+.4,max(lodS+1.2,0.)).b*.5+textureLod(noiseT,vec2(.8*s.x-.6*s.y,.6*s.x+.8*s.y)*5.3,max(lodS+2.41,0.)).a*.3+textureLod(noiseT,vec2(.6*s.x-.8*s.y,.8*s.x+.6*s.y)*9.7,max(lodS+3.28,0.)).r*.2, rm=length((s-vec2(0,-.03))*vec2(1.,.85));
    vec2 e0=(s-look[n].xy)/vec2(.125,.070), e1=(s-look[n].zw)/vec2(.125,.070); float shut=max(exp(-pow(dot(e0,e0),1.5)),exp(-pow(dot(e1,e1),1.5)));
    vec2 v=s-vec2(0,-.02); float a=atan(v.y,v.x+1e-5)*.1591549, ray=textureLod(noiseT,vec2(a*3.,rm*.35+.17),1.).r*.6+textureLod(noiseT,vec2(a*7.,rm*.55+.6),1.).g*.4, big2=textureLod(noiseT,s*.9+.63,1.).r;
    float core=smoothstep(.30,.72,1.02-rm*2.15+(ray-.5)*1.5+(d-.5)*.35), spot=smoothstep(.60,.76,big2*.62+d*.42)*(1.-smoothstep(.62,.85,rm))*(1.-smoothstep(.20,.29,abs(s.x)))*.75;
    float m=max(core,spot)*(1.-shut)*(.72+.56*(d-.3)), fall=smoothstep(-.02,.05,s.y-sootK.y+(d-.5)*.35); m*=sootK.x*max(like,faceIn*.55)*faceIn*(1.-eyes)*fall*on;
    vec3 sc=vec3(.030,.027,.025)*(.35+lum(c)/max(lum(skin2),.02))+.004*key; c=mix(c,mix(c*.30,sc,.55),clamp(m,0.,.86)); }
  }
  if(sootK.w>0.){ vec3 nn=normalize(vec3(N0.xy+N.xy*.6,N0.z)), way=(c/(lum(c)*.55+.06)*.10+.05)*vec3(1.,.42,.13)*mix(.25,1.,cover); for(int i=0;i<4;i++) if(fire[i].w>0.){ vec3 F=vec3((fire[i].xy-P)/fO[i].z,fire[i].z-max(G.z,-.3)*cover); float l2=dot(F,F), nl=mix(.5,max(dot(nn,F/sqrt(l2))*.85+.15,0.),cover); c+=way*fire[i].w*nl/(.10+l2); } }
  c*=1.-vec3(.62,.58,.55)*min(sh.a*1.1,1.)*edge;
  float hole=isNear?A.z*mouth[n].x:0.; if(hole>.002){
    float in1=A.w, deep=smoothstep(0.,.07,in1), open=mouth[n].y, tw=mouth[n].w, g=flush.w; vec3 e=lin(textureLod(env,u,5.).rgb), K=key*.6; vec2 l=q-vec2(0.,mouth[n].z);
    vec3 t=mix(vec3(.06,.011,.010)*(K*.8+e),vec3(.012,.003,.003),deep);
    float tx=l.x/(tw*.62), ty=(l.y+.030)/.085, tn=1.-tx*tx*tx*tx-ty*ty; if(tn>0.){ float gr=textureLod(noiseT,q*13.,1.5).r, bk=smoothstep(-1.02,-.1,ty); vec3 nt=normalize(vec3(tx*.8-sign(tx)*.5*exp(-abs(tx)*9.),ty*1.1-.25,.65)); vec3 tg=vec3(.34,.070,.065)*(K*max(dot(nt,sun)+.25,0.)+e)*mix(.10,1.,bk*bk)*(.8+.4*gr)+K*.28*pow(max(dot(nt,normalize(sun+vec3(0,0,1))),0.),26.)*(.4+1.2*gr*gr)*bk; t=mix(t,tg,smoothstep(0.,.3,tn)*smoothstep(.075,.14,open)); t+=vec3(1.,.25,.04)*g*.5*(1.-bk)*smoothstep(0.,.3,tn); }
    vec2 gc=(l+vec2(0.,open*.52))/vec2(tw*.75,open*.36+.01); float gd=dot(gc,gc), fl=textureLod(noiseT,q*5.+vec2(0,sootK.z*2.5),0.).r; t+=(vec3(1.,.20,.02)*exp(-gd*1.1)*1.3+vec3(1.,.62,.18)*exp(-gd*3.)*1.6)*g*(.5+fl);
    vec2 tq=(P-teeth[n].xy)/(teeth[n].z*.92); tq.y=-tq.y; if(teeth[n].w>0.&&max(abs(tq.x),abs(tq.y))<1.){ vec2 cell=whole.z<1.?vec2(n&1,n>>1)*.5+.25:vec2(.5); vec4 T=textureLod(tile,cell+tq*.5*whole.z,max(log2(whole.w*whole.z/(teeth[n].z*1.84)),0.)); vec3 tc=lin(T.rgb/max(T.a,.01)); tc*=mix(vec3(.16,.10,.09),vec3(1.),smoothstep(-.002,.030,in1)); tc+=tc*vec3(1.,.35,.08)*g*1.5; t=mix(t,tc,T.a); }
    c=mix(c,t,hole); }
  if(hornK.x>0.){ vec4 h=textureLod(horn,u,0.); float cv=isNear?cover:0.; vec2 so=vec2(-sun.x*.05,.07)*(isNear?S:0.)/size; float sd=textureLod(horn,u+so*.55,hornK.z).a*.6+textureLod(horn,u+so*1.4,hornK.z+1.2).a*.55; c*=1.-vec3(.66,.72,.74)*min(sd,1.)*mix(.12,1.,cv);
    if(hornK.y>0.){ vec4 g1=textureLod(horn,u,hornK.z+.6), g2=textureLod(horn,u,hornK.z+2.4); vec3 a=max(g1.rgb-g1.a*.27,0.), b2=max(g2.rgb-g2.a*.27,0.); c+=(a*a*2.2*vec3(1.,.55,.4)+b2*b2*5.*vec3(1.,.42,.25))*hornK.y*(.35+c*2.2*cv+.25*(1.-cv)); }
    vec3 hc=h.rgb/max(h.a,.004); hc=hc*hc*4.; hc=tone(hc); c=mix(c,hc,h.a); }
  vec2 us2=toUv(P-hz*.6); vec4 m=soft(smoke,us2); vec3 mc=tone(m.rgb/max(m.a,.002))*min(m.a,1.); c=c*(1.-min(m.a,1.))+mc;
  if(sootK.w>0.){ vec3 g=textureLod(smoke,us2,3.).rgb*.55+textureLod(smoke,us2,4.6).rgb*.6; c+=max(g-g.b*1.4,0.)*.16*sootK.w; }
  if(whole.x<1.) c=mix(lin(texture(cam,uv).rgb),c,whole.x); o=vec4(sqrt(max(c,0.)),1.); }
"""

    /** Челюсть из [RageJaws]. jaw: угол и глубина оси. cell: место на картинке и доля её стороны. */
    const val TEETH_VERTEX = """layout(location=0) in vec3 a; layout(location=1) in vec3 b; layout(location=2) in vec4 c; uniform sampler2D lightT; uniform vec2 jaw; uniform vec3 turn[3], cell; uniform int slot;
out vec3 n, m; out vec4 info; flat out vec4 key; flat out vec3 amb, sun;
void main(){ float co=cos(jaw.x), si=sin(jaw.x); vec3 p=a, v=b; p.z-=jaw.y; p.yz=vec2(p.y*co+p.z*si,p.z*co-p.y*si); v.yz=vec2(v.y*co+v.z*si,v.z*co-v.y*si); p.z+=jaw.y-.16;
  p=turn[0]*p.x+turn[1]*p.y+turn[2]*p.z; v=turn[0]*v.x+turn[1]*v.y+turn[2]*v.z; n=vec3(v.x,-v.y,v.z); m=a; info=c; key=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb,texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); amb=texelFetch(lightT,ivec2(1,slot),0).rgb; sun=normalize(vec3(key.w*.55,-.62,.72)); gl_Position=vec4(cell.xy+p.xy*4.2/(4.2-p.z)/.92*cell.z,-p.z*.6,1); }
"""

    const val TEETH = LiveShaders.COLOR + """in vec3 n, m; in vec4 info; flat in vec4 key; flat in vec3 amb, sun; uniform sampler2D noiseT; out vec4 o;
void main(){ bool tooth=info.y>.5; vec4 nz=texture(noiseT,(tooth?vec2(info.y*.37+m.x*.55+m.z*.4,m.y*.5):vec2(m.x*1.3+m.z*.9,m.y*1.6+m.z*.5))); vec3 N=normalize(normalize(n)+vec3(nz.xy-.5,0.)*(tooth?.07:.14)); N.z=max(N.z,.02); N=normalize(N);
  vec3 K=mix(vec3(lum(key.rgb)),key.rgb,.4), am=mix(vec3(lum(amb)),amb,.4)*1.1+K*.14; float nl=dot(N,sun), occ=info.x*mix(1.,.35,info.w); vec3 c;
  if(tooth){ float v=info.z; vec3 base=mix(vec3(.90,.74,.52),vec3(1.,.95,.85),smoothstep(.0,.42,v)), w=vec3(.50,.42,.34), d=max((nl+w)/(1.+w),0.); c=base*(K*d*.95+am)*pow(vec3(occ),vec3(.75,1.02,1.12)); }
  else { vec3 w=vec3(.62,.24,.26), d=max((nl+w)/(1.+w),0.); c=mix(vec3(.55,.12,.12),vec3(.80,.28,.27),nz.z)*(K*d*.9+am*.8)*pow(vec3(occ),vec3(.80,1.10,1.06)); }
  vec3 H=normalize(sun+vec3(0,0,1)); float nh=max(dot(N,H),0.); c+=K*(pow(nh,160.)*.9+pow(nh,24.)*.10)*smoothstep(.15,.75,occ); if(!tooth) c*=mix(.025,1.,smoothstep(-.03,.20,m.z)); o=vec4(sqrt(c),1.); }
"""
}
