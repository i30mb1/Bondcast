package n7.bondcast.faces

/** Тексты из lab/faces/shader/tipsy.js; правила — в [SceneShaders]. */
internal object TipsyShaders {

    fun header(isLight: Boolean): String = LiveShaders.HEADER + if (isLight) "#define LIGHT\n" else ""

    /**
     * Свет по лицам, как [LiveShaders.LIGHT_ROWS], а за ним — настоящая кожа в пяти местах вокруг каждого глаза, см. [TipsyUniforms.SKIN].
     * Волосы на виске и лбу — не кожа: вместо них берём щёку. spots: место и уровень маленькой камеры.
     */
    const val ROWS = """uniform sampler2D env; uniform vec4 cheeks[4], share, lamp; uniform vec3 spots[40]; out vec4 o;
vec3 spot(int n){ vec3 c=textureLod(env,spots[n].xy,spots[n].z).rgb; return c*c; }
void main(){
  int f=int(gl_FragCoord.y), n=int(gl_FragCoord.x)-4; float k=f==0?share.x:f==1?share.y:f==2?share.z:share.w;
  if(n>=0){
    int j=n%5, e=f*10+n-j; vec3 c=spot(e+j);
    if(j>2){ vec3 w0=vec3(.3,.59,.11), near=j==3?spot(e+1):mix(spot(e+2),spot(e+1),.5); float la=dot(c,w0)+.002, lb=dot(near,w0)+.002; vec3 dc=c/la-near/lb; c=mix(near,c,(1.-smoothstep(.25,.60,length(dc)))*(1.-smoothstep(.7,1.5,abs(log(la/lb))))); }
    o=vec4(c,k); return; }
  vec4 q=cheeks[f]; vec3 a=textureLod(env,q.xy,2.5).rgb, b=textureLod(env,q.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6);
  int i=int(gl_FragCoord.x); vec3 r=i==0?c*clamp(m*m*lamp.x+dot(mean,w)*.35+lamp.y,lamp.z,lamp.w):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):max(a*a,b*b); o=vec4(r,k); }
"""

    /** Плитка пузырей трёх размеров, вплотную: наклон, высота, насколько мелко между ними. Рисуется один раз. */
    const val BUBBLES = """in vec2 uv; out vec4 o;
vec3 h3(vec2 p, float s){ vec3 q=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973)+s); q+=dot(q,q.yxz+33.33); return fract((q.xxy+q.yzz)*q.zyx); }
vec4 layer(vec2 p, float n, float have, float s, float clear){ vec2 q=p*n, c=floor(q); vec4 best=vec4(0,0,0,0);
  for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ vec2 id=c+vec2(x,y); vec3 r=h3(mod(id,n),s); if(r.z>have) continue; float R=.36+.32*fract(r.z*37.7); vec2 d=q-id-.5-(r.xy-.5)*.75; float z=R*R-dot(d,d); if(z>0.){ z=sqrt(z); if(z>best.z) { float t=length(d)/R; best=vec4(d/R,z,mix(1.,mix(.0,1.,smoothstep(.55,.92,t)),clear)); } } }
  return best; }
void main(){ vec4 a=layer(uv,9.,.20,.13,1.), b=layer(uv+.37,19.,.42,.47,.75), c=layer(uv+.71,37.,1.,.81,.22); float ha=a.z/9.*2.2, hb=b.z/19.*2.1, hc=c.z/37.*2.;
  vec4 r=vec4(c.xy,hc,c.w); if(hb>r.z) r=vec4(b.xy,hb,b.w); if(ha>r.z) r=vec4(a.xy,ha,a.w); o=vec4(r.xy*.5+.5, clamp(r.z*7.5,0.,1.), r.w); }
"""

    /** `around` — цвет и свет настоящей кожи рядом с точкой: между пятью местами вокруг глаза. eT — где мерили, в точках картинки. lightT и slot — снаружи. */
    private const val AROUND = """uniform vec2 eT[10];
vec3 around(int i, vec2 p, float S){ vec4 s=vec4(0); for(int j=0;j<5;j++){ vec2 d=(p-eT[i*5+j])/S; float w=1./(dot(d,d)+.0030); w*=w; s+=vec4(texelFetch(lightT,ivec2(4+i*5+j,slot),0).rgb,1.)*w; } return s.rgb/s.a; }
"""

    /**
     * Сетка одного лица. at — место в ней, 0..1. Вершина отменяет качание головы и кисти, и точке достаётся готовое место в кадре.
     *
     * quad: края. head: середина головы, насколько растянута поперёк и вниз. sway: сдвиг, наклон, насколько ниже середины шея.
     * bA, bB: кисти [TipsyBrushes]. flap: губы на ветру, [TipsyMime.flap].
     *
     * У LIGHT здесь же цвет кожи вокруг глаза и румянец: tone — [AROUND], warm — щёки, спинка носа, кончик и пятно вокруг него.
     *
     * P — место на экране, V — то же без качания, W — и без кистей; swell — куда вздута кожа и далеко ли от середины головы.
     */
    const val FACE_VERTEX = LiveShaders.LAMP + LiveShaders.SIDES + """layout(location=0) in vec2 at; uniform vec4 quad, head, sway, flap, mO, mA, bA[14], bB[14]; uniform vec2 size; uniform int slot;
out vec2 P, W, V; out vec3 swell;
#ifdef LIGHT
""" + AROUND + """uniform vec4 eC[2], fN, fC[2]; out vec3 tone; out vec4 warm;
#endif
void main(){
  P=mix(quad.xy,quad.zw,at); gl_Position=vec4(P.x/size.x*2.-1.,1.-P.y/size.y*2.,0,1);
  float mn=min(size.x,size.y), S=mO.z; vec2 bd=max(min(P,size-P),0.)/mn, be=1.-exp(-bd/.085);
  vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), hd=(P-head.xy)/S; hd=vec2(dot(hd,ex),dot(hd,ey)); float hr=length(hd*vec2(.92,.80)), hg=1.-smoothstep(.30,1.05,hr);
  vec2 q=hd-sway.xy-vec2(0.,sway.w); float cs=cos(sway.z), sn=sin(sway.z); q=vec2(cs*q.x+sn*q.y,cs*q.y-sn*q.x)/(1.+head.zw)+vec2(0.,sway.w); q=(q-hd)*hg*S;
  vec2 P1=P+(ex*q.x+ey*q.y)*be, m=vec2(0), g=vec2(0);
  for(int i=0;i<14;i++){ vec4 a=bA[i], b=bB[i]; vec2 d=P1-a.xy-a.zw; d=vec2(dot(d,ex),dot(d,ey)); vec2 n=d*b.xy; float w=exp(-dot(n,n));
    vec2 k=d*b.zw; m-=ex*(k.x*w)+ey*(k.y*w); m-=a.zw*w; g+=n*w*max(b.z+b.w,0.); }
  vec2 f=(P1-mO.xy)/S; f=vec2(dot(f,ex),dot(f,ey)); float y=f.y-mO.w, lip=exp(-f.x*f.x/.018-y*y/.0042);
  m-=ey*(S*flap.x*lip*(sin(f.x*flap.y-flap.z)*sign(y)*smoothstep(0.,.02,abs(y))+.5*sin(f.x*flap.y*.5+flap.z)))+ex*(S*flap.w*lip);
  V=P1; W=P1+m*be; swell=vec3(g,hr);
#ifdef LIGHT
  tone=around(dot(W-.5*(eC[0].xy+eC[1].xy),eC[1].xy-eC[0].xy)<0.?0:1,W,S);
  f=(W-mO.xy)/S; f=vec2(dot(f,ex),dot(f,ey)); vec2 dn=(f-fN.xy)/vec2(.058,.060), db=(f-fN.xy+vec2(0.,.075))/vec2(.13,.050), d0=(f-fC[0].xy)/fC[0].zw, d1=(f-fC[1].xy)/fC[1].zw; float nn=dot(dn,dn);
  warm=vec4(exp(-dot(d0,d0))+exp(-dot(d1,d1)),exp(-dot(db,db)),exp(-nn*nn),exp(-nn*1.6));
#endif
  lamp(slot); sides(); }
"""

    /** Как в [CrazyShaders], но глаз садится глубже и кожа вокруг короче. */
    private const val BORDER = """const float BU=.36, BL=.29, BX=.25;
vec3 border(vec2 dir, vec4 q, vec4 s, float cl, float inner){
  bool t=dir.y<0.; s.yz=mix(s.yz,max(s.yz,vec2(.42,.72)*s.x),.85*min(q.w,1.)); float g=q.w, Rt=1./length(dir/vec2(q.x,t?q.y:q.z)), Rs=1./length(dir/vec2(s.x,t?s.y:s.z)), Bd=1./length(dir/vec2(dir.x*inner>0.?s.w:BX,t?BU:BL)), Ro=Rt+.0140*g+.0015, up=smoothstep(.20,.85,-dir.y), sh=smoothstep(.0,.2,cl);
  Bd=max(Bd,Ro*1.10); Rs+=(.032*sh+.020*cl)*mix(.30,1.,min(g,1.))*up+(.005+.013*dir.y*dir.y)*g;
  float lim=Bd-2.2*(Bd-Ro), h=clamp(.5+.5*(lim-Rs)/.015,0.,1.); return vec3(Rt,mix(mix(Rs,lim,h)+.015*h*(1.-h)*g,Rs,step(Ro,Rs)),Bd); }
"""

    /**
     * `foam` — пенные усы поверх c. f — место на лице от середины рта, lf — куда светит лампа.
     *
     * fm: [TipsyFoam.line]. fx: левый конец, единица на ширину, насколько мокрая губа, смаз. fk: сколько пены пришло и ушло, случайное.
     */
    private const val FOAM = """uniform sampler2D bub; uniform vec2 fm[17]; uniform vec4 fx; uniform vec3 fk;
vec2 curve(float u){ float k=clamp(u,0.,.9999)*16.; int i=int(k); float t=k-float(i); vec2 a=fm[max(i-1,0)], b=fm[i], c=fm[i+1], d=fm[min(i+2,16)]; return .5*(2.*b+(c-a)*t+(2.*a-5.*b+4.*c-d)*t*t+(3.*b-a-3.*c+d)*t*t*t); }
float foamBody(vec2 f, float fine){
  float u=(f.x-fx.x)*fx.y, s=u*2.-1.; vec2 k=curve(u); float v=(k.x-f.y)/max(k.y,.004)*2.-1., big=textureLod(noiseT,f*3.1+fk.z,0.).r, mid=.5;
#ifndef LIGHT
  mid=textureLod(noiseT,f*7.3+fk.z*3.,.5).g;
#endif
  float gone=fk.y*(.55+1.5*textureLod(noiseT,f*2.2+fk.z*7.,0.).b);
  return 1.-v*v-pow(abs(s),7.)*1.2+(big-.5)*.40+(mid-.5)*.13+fine-(1.-fk.x)*(1.3+1.6*abs(s))-gone; }
vec3 foam(vec3 c, vec2 f, vec2 lf){
  float u=(f.x-fx.x)*fx.y; if(fk.x<=.001||fk.y>=1.9||u<-.08||u>1.08) return c;
  vec2 k=curve(u); if(abs(f.y-k.x+k.y*.5)>k.y*.5+.045) return c;
  float lod=log2(max(512./(.15*mO.z),1.))+fx.w-.4; vec2 q1=f/.15+vec2(fk.z,0.), q2=f.yx/.105+vec2(.3,fk.z); vec4 b1=textureLod(bub,q1,lod), b2=vec4(.5,.5,.42,1.);
#ifndef LIGHT
  b2=textureLod(bub,q2,lod+.5);
#endif
  float E0=foamBody(f,0.), fine=((b1.b-.42)*.13+(b2.b-.42)*.07)*(1.+1.2*exp(-E0*E0*9.)), E=E0+fine, e=.006, H=k.y*.62, A=smoothstep(-.02,.09,E);
  vec3 lit=skin/vec3(.50,.335,.26)*mix(side.x,side.y,smoothstep(-.12,.12,f.x)); float unit=lum(lit); lit=mix(vec3(unit)*vec3(1.04,1.,.92),lit,.16)*2.08; vec3 L=normalize(vec3(lf,.78)), hv=normalize(L+vec3(0,0,1));
  float sh=foamBody(f+lf*.016,0.); c*=mix(vec3(1.),vec3(.52,.36,.30),smoothstep(-.60,.30,sh)*(1.-A)*.75);
  float film=smoothstep(-.55,-.02,E0)*(1.-A)*fx.z; c=mix(c,c*vec3(1.06,.94,.74),film*.7); float one=smoothstep(.62,.72,b1.b)*film;
  c=mix(c,c*1.12+lit*(.05+.16*(1.-b1.a)),one); c+=lit*one*1.1*pow(max(dot(normalize(vec3((b1.rg*2.-1.)*.95,.6)),hv),0.),26.);
  if(A>.002){
    vec2 g=vec2(sqrt(max(foamBody(f+vec2(e,0.),0.),0.)+.10)-sqrt(max(E0,0.)+.10), sqrt(max(foamBody(f+vec2(0.,e),0.),0.)+.10)-sqrt(max(E0,0.)+.10))*H/e;
    vec2 mic=(b1.rg*2.-1.)*.26+(b2.rg*2.-1.)*.15; vec3 n0=normalize(vec3(-g*.95,1.)), n1=normalize(vec3(-g*.95+mic,1.)); float body=smoothstep(.0,.8,E);
    float d0=clamp((dot(n0,L)+.75)/1.75,0.,1.), d1=clamp((dot(n1,L)+.55)/1.55,0.,1.), d=mix(d0,d1,.50); d=mix(.30,1.,d*mix(1.,d,.45));
    float hole=(1.-b1.a)*.42+(1.-b2.a)*.16; vec3 col=mix(vec3(.96,.84,.64),vec3(1.,.985,.94),body)*lit*(d*.98+.12);
    col*=mix(vec3(1.),vec3(.82,.68,.48),hole);
    col+=lit*(.95*pow(max(dot(normalize(vec3((b1.rg*2.-1.)*.95-g*.3,.62)),hv),0.),30.)*smoothstep(.30,.60,b1.b)+.35*pow(max(dot(normalize(vec3((b2.rg*2.-1.)*.95-g*.3,.62)),hv),0.),30.)*b2.b);
    c=mix(c,shoulder(col),A*mix(.62,1.,smoothstep(.0,.40,E))); }
  return c; }
"""

    /**
     * `blush` — румянец: кровь под кожей забирает зелёный и синий, а поры и свет остаются. Ещё носогубные складки и блик на носу.
     *
     * fN: нос, румянец щёк и носа. fC: щёки, место и радиусы. fW: складки, от крыла носа до уголка рта. fS: блеск, складка слева и справа.
     */
    private const val BLUSH = """uniform vec4 fN, fC[2], fW[2]; uniform vec3 fS;
vec3 blush(vec3 c, vec2 f, vec2 lf){
  if(fN.w+fN.z<=.001 || dot(f,f)>.6) return c;
#ifdef LIGHT
  { int j=f.x<fN.x?0:1; float k=j==0?fS.y:fS.z, sd=j==0?-1.:1.; vec4 w=fW[j];
#else
  for(int j=0;j<2;j++){ float k=j==0?fS.y:fS.z, sd=j==0?-1.:1.; vec4 w=fW[j];
#endif
    float h=(f.y-w.y)/max(w.w-w.y,.02), x=(f.x-mix(w.x,w.z,h)-sd*.020*sin(clamp(h,0.,1.)*3.1416))*sd, in1=smoothstep(-.05,.30,h)*(1.-smoothstep(.75,1.25,h));
    c*=mix(vec3(1.),vec3(.52,.36,.31),k*in1*.62*exp(-x*x/(x<0.?.00004:.00016))); c*=1.+k*in1*.20*exp(-sq((x-.030)/.020)); }
#ifdef LIGHT
  float a=warm.x, bridge=warm.y, no=warm.z, tip=warm.w;
#else
  float a=0.; for(int j=0;j<2;j++){ vec2 d=(f-fC[j].xy)/fC[j].zw; a+=exp(-dot(d,d)); } vec2 dn=(f-fN.xy)/vec2(.058,.060), db=(f-fN.xy+vec2(0.,.075))/vec2(.13,.050); float no=exp(-dot(dn,dn)*dot(dn,dn)), bridge=exp(-dot(db,db)), tip=exp(-dot(dn,dn)*1.6);
#endif
  float blot=.72+.56*textureLod(noiseT,f*2.6+fk.z,0.).r, v=clamp(max(a,.55*bridge)*fN.w*blot+no*fN.z*(1.-.5*a),0.,1.), l=lum(c)/max(lum(skin),.004);
  c*=mix(vec3(1.),vec3(1.10,.50,.44),v); c+=skin*vec3(.12,.010,.008)*v*min(l,.8);
  vec2 dt=(f-fN.xy-lf*vec2(.030,.020)+vec2(0.,.004))/vec2(.017,.012); c+=key.rgb*fS.x*min(l,1.)*(.24*exp(-dot(dt,dt))+.045*tip+.030*a);
  return c; }
"""

    /**
     * Лицо: кожа вокруг глаз, веки, глаза, румянец, раскрытый рот, пена. mK.zw: [TipsyFoam.keep] и [TipsyFoam.drop], show — эффект виден.
     *
     * Глаза и их тени дальше .22 от века не видны, а веки и складки — дальше .50 от середины глаза: там их не считаем, а это почти вся сетка.
     * У LIGHT тени вокруг глаза короче, ресниц и пор нет, пузырьки пены одного слоя.
     */
    const val FACE = LiveShaders.LIT + LiveShaders.JAW + LiveShaders.THROAT + LiveShaders.OTHERS + EyeShaders.EYES + BORDER + """in vec2 P, W, V; in vec3 swell; out vec4 o;
#ifdef LIGHT
in vec3 tone; in vec4 warm;
#else
uniform sampler2D lightT;
""" + AROUND + """#endif
""" + FOAM + BLUSH + """uniform sampler2D cam, mask; uniform float show; uniform vec4 head;
vec3 env2(vec2 p, float l){ return lin(textureLod(env,toUv(p),l).rgb); }
vec3 camera(vec2 q){ return texture(cam,toUv(q)).rgb; }
void main(){
  float S=mO.z; vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), P1=W;
  vec2 c0=eC[0].xy, c1=eC[1].xy, cc=c1-c0; int i=dot(P1-.5*(c0+c1),cc)<0.?0:1; float inner=i==0?1.:-1.;
  vec4 C=eC[i], s=eS[i], q=eD[i], lid=eL[i]; vec2 a=C.zw, b=vec2(-a.y,a.x), d=(P1-C.xy)/S, l=vec2(dot(d,a),dot(d,b)); float r=max(length(l),1e-4), g=q.w, G1=min(g,1.); vec2 dir=l/r;
  bool close=r<.50; float T=.0015; vec3 rg=vec3(0); Lids k=Lids(0.,0.,1.,0.,0.,0.,0.,0.,0.,0.,0.);
  if(close){ T+=(.0095+.0085*mix(.5,textureLod(noiseT,dir*.23+eP[i].y,1.).r,smoothstep(.02,.07,r)))*g; rg=border(dir,q,s,lid.x,inner); k=lidsAt(i,l,rg.x,.60); }
  float px=.75+dot(abs(vec2(dot(eM[i].xy,a),dot(eM[i].xy,b))*dir),vec2(1.));
  float Rt=rg.x, Rs=rg.y, Bd=rg.z, Ro=Rt+T, up=smoothstep(.0,.6,-dir.y), out0=max(r-Rt,0.);
  float mid=smoothstep(.0,.045,abs(dot(P1-.5*(c0+c1),cc))/(length(cc)*S));
  float w=k.w;
  vec2 src=l; float patch0=0., fr=1.;
  if(!close){}
  else if(r>Rt){
    float t=clamp((r-Ro)/(Bd-Ro),0.,1.), H=Bd-Ro, m0=mix(1.,.62,G1), t2=t*t, t3=t2*t;
    src=dir*(r>=Bd?r:(2.*t3-3.*t2+1.)*Rs+(t3-2.*t2+t)*H*m0+(-2.*t3+3.*t2)*Bd+(t3-t2)*H);
    src.y+=lid.z*.040*(lid.z<0.?1.25*smoothstep(-.13,.10,l.x*inner)-.30*smoothstep(.0,.14,-l.x*inner):1.)*exp(-sq((l.y+q.y+.105)/(lid.z<0.?.075:.055))-sq(l.x/.17))*step(l.y,0.)*smoothstep(.02,.09,r-Rt)*mid; }
  else if(k.e<0. || lid.w<.5){
    if(k.eu<0.){ float z=clamp((k.vu-l.y)/max(k.vu+q.y*w,.002),0.,1.); vec2 dc=normalize(vec2(q.x*k.x1,-q.y*w)+1e-5); src=mix(vec2(k.x1*s.x*.94,-(s.y+.014)*w),dc*border(dc,q,s,lid.x,inner).y,z); fr=1.-z; patch0=1.; }
    else if(k.el<0.){ float z=clamp((l.y-k.vl)/max(q.z*w-k.vl,.002),0.,1.); vec2 dc=normalize(vec2(q.x*k.x1,q.z*w)+1e-5); src=mix(vec2(k.x1*s.x*.94,(s.z+.010)*w),dc*border(dc,q,s,lid.x,inner).y,z); patch0=1.; } }
  vec2 Q1=C.xy+(a*src.x+b*src.y)*S, Q=jawWarp(Q1);
#ifdef LIGHT
  vec3 c=lin(camera(Q));
#else
  vec3 c=clamp(length(fwidth(Q)),0.,8.)>2.6 ? lin((camera(Q)*2.+camera(Q+dFdx(Q)*.33)+camera(Q-dFdx(Q)*.33)+camera(Q+dFdy(Q)*.33)+camera(Q-dFdy(Q)*.33))/6.) : lin(camera(Q));
#endif
  vec3 K=key.rgb, ls=vec3(dot(sun.xy,a),dot(sun.xy,b),sun.z), tn=skin;
  bool drawn=g>.001 || lid.x>.001; float ls0=length(src);
  if(drawn && (patch0>.5 || out0<.045 || ls0<.27)){
#ifdef LIGHT
    tn=tone; const float pores=1.;
#else
    tn=around(i,P1,S); float pores=1.+(textureLod(noiseT,l*9.,0.).r*.6+textureLod(noiseT,l*21.,0.).g*.4-.5)*.16;
#endif
    if(patch0>.5){
      vec3 fold=env2(C.xy+(a*k.x1*s.x*.75-b*(s.y*w+.030))*S,2.);
      c=mix(c,fold*pores,.90*smoothstep(.05,.45,lid.x)*smoothstep(.0,.55,fr)); c=mix(c,tn*pores,G1); }
    else {
      vec3 far=env2(Q,log2(max(S/size.x*float(textureSize(env,0).x)*.030,1.))); float lf0=lum(far)+.002, nearEye=1.-smoothstep(.03,.12,ls0-Rs), lm=mix(.28,.09,nearEye), edge=smoothstep(.0,.045,out0);
      float dt=exp(lm*tanh(clamp(log((lum(c)+.002)/lf0)/lm,-8.,8.)))*mix(1.,pores,nearEye);
      float hair=smoothstep(.030,.110,ls0-Rs)*smoothstep(.20,.45,lf0/lum(tn))*smoothstep(.45,1.25,length(far/lf0-tn/(lum(tn)+.002)));
      float even=(1.-smoothstep(.14,.27,ls0))*mix(1.,1.-smoothstep(.008,.055,ls0-Rs),up)*mid*(1.-hair);
      c=min(c,mix(vec3(9.),tn*1.9+.008,G1*(1.-edge)*up)); c=mix(c,tn*mix(pores,dt,edge),G1*mix(1.,.85,edge)*even); } }
  vec2 fq=(Q-mO.xy)/S, fv=(V-mO.xy)/S, lf=vec2(dot(sun.xy,ex),dot(sun.xy,ey)); fq=vec2(dot(fq,ex),dot(fq,ey)); fv=vec2(dot(fv,ex),dot(fv,ey)-mK.w);
  c*=clamp(1.+dot(swell.xy,lf)*1.25,.55,1.6);
  c=blush(c,fq,lf);
  vec2 m=texture(mask,toUv(Q1)).xy; if(m.x>0.) c=mix(c,throatAt(Q1,m),m.x);
  c=foam(c,mix(fq,fv,mK.z),lf);
#ifdef LIGHT
  float fade=1.-smoothstep(.06,.10,out0);
  if(drawn && out0<.10){
#else
  const float fade=1.;
  if(drawn && r<max(Bd,Rt+.22)){
#endif
    vec3 nb=patch0>.5?normalize(vec3(l/(vec2(q.x,l.y<0.?q.y:q.z)*1.10),.55)):normalize(vec3(dir*1.5*exp(-pow(out0/.050,1.6))*(1.-smoothstep(.45,1.,(r-Ro)/(Bd-Ro)))*mid,1.));
    float lit=(max(dot(nb,ls),0.)+.22)/(ls.z+.22); if(patch0>.5) lit=mix(1.,pow(lit,1.35),mix(.6,1.,G1));
    c*=mix(1.,clamp(lit,mix(.62,.80,patch0),1.35),mix(.42,.70,patch0)*fade*max(G1,.55*patch0)*mix(1.,smoothstep(-.005,.045,k.ee),patch0)*mix(1.,smoothstep(.0,.03,out0),(1.-patch0)*smoothstep(.0,.25,lid.x)*smoothstep(.0,.3,abs(dir.y))));
#ifndef LIGHT
    vec2 l2=l+ls.xy*vec2(.10,.13); float e2=(length(l2/(vec2(q.x,l2.y<0.?q.y:q.z)+.030))-1.)*Rt; c*=mix(vec3(1.),vec3(.60,.47,.44),G1*(1.-smoothstep(-.05,.075,e2))*smoothstep(.0,.05,out0)*.16*(1.-patch0)*mid);
#endif
    float hu=max(k.vu+q.y*w,0.), hl=max(q.z*w-k.vl,0.), dd=patch0<=.5?out0:l.y<0.||k.eu<0.?max(l.y+q.y*w,0.):max(q.z*w-l.y,0.), hid=smoothstep(.015,.10,k.eu<0.?hu:hl);
    c*=mix(vec3(1.),vec3(.48,.35,.32),max(G1,.10*lid.x)*hid*(k.eu<0.?1.:.12)*(1.-.45*smoothstep(.75,1.,lid.x))*(.42*exp(-dd/.0065)+.16*exp(-dd/.030))*smoothstep(.10,.75,w));
    c+=K*tn*.22*G1*patch0*pow(max(dot(nb,normalize(ls+vec3(0,0,1))),0.),12.);
    vec3 rim=mix(tn,vec3(lum(tn))*vec3(1.30,.90,.80),.15)*vec3(1.06,.92,.88);
    c=lidEdge(c,k,i,l,T,rim,K*.34*min(lum(tn)/max(lum(skin),.004),1.),ls,inner);
    c=wetBall(c,k,i,l,px);
#ifndef LIGHT
    c=mix(c,tn*vec3(.10,.075,.07)+vec3(.002),lashes(k,i,T,px)*smoothstep(.10,.50,abs(1.-2.1*lid.x)));
#endif
  }
  vec3 plain=show<1.||!drawn?camera(P):vec3(0); float moved=length(Q-P), a1=ownAt(P,length(P-head.xy)/S);
  o=vec4(mix(plain,sqrt(max(c,0.)),show),a1);
  if(!drawn && moved<.02 && m.x<=0.) o.rgb=plain;
  if(show<=0. || a1<=0. || (swell.z>1.05 && r>=Bd && moved<.02)) discard; }
"""

    /**
     * Полоска на каждый летящий хлопок. a: место и половина смаза. b: радиус в точках, что это ([TipsyFlecks]), случайное, непрозрачность.
     * c: мягкость, свет, высота лица, место лица.
     */
    const val FLECK_VERTEX = LiveShaders.LAMP + """layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; out vec2 q; flat out vec4 k, m; flat out vec2 dir;
void main(){
  vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; float l=length(a.zw); vec2 e=l>.01?a.zw/l:vec2(1,0), n=vec2(-e.y,e.x); float st=l/b.x, R=1.45+c.x; q=z*vec2(R+st,R); vec2 p=a.xy+(e*q.x+n*q.y)*b.x;
  gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); k=b; m=vec4(c.xyz,st); dir=e; lamp(int(c.w)); }
"""

    /** По порядку: хлопок пены, брызга, пузырь, ободок лопнувшего. */
    const val FLECK = LiveShaders.LIT + """in vec2 q; flat in vec4 k, m; flat in vec2 dir; out vec4 o; uniform sampler2D noiseT, bub, room;
void main(){
  vec2 p=vec2(sign(q.x)*max(abs(q.x)-m.w,0.),q.y), w=dir*q.x+vec2(-dir.y,dir.x)*q.y; p=dir*p.x+vec2(-dir.y,dir.x)*p.y; float r2=dot(p,p); vec3 L=sun.xyz; vec3 col; float al;
  if(k.y<.5){ float rs=k.x/m.z; vec4 b=textureLod(bub,w*rs/.17+k.z*7.,clamp(log2(512.*rs/.17/k.x)+m.w*1.5+m.x*7.,0.,7.)); float an=k.z*40., ca=cos(an), sa=sin(an); vec2 el=vec2(ca*p.x+sa*p.y,ca*p.y-sa*p.x)*vec2(.88,1.22); float E=1.-dot(el,el)+(textureLod(noiseT,w*.17+k.z,0.).r-.5)*1.25+(textureLod(noiseT,w*.40+k.z*3.,0.).g-.5)*.30+(b.b-.42)*.22*(1.-m.x*1.8);
    al=smoothstep(-.05-m.x*.9,.16+m.x*.9,E); al*=1.-smoothstep(.25,1.25,abs(q.x)/(1.+m.w))*min(m.w*1.4,1.); if(al<.004) discard; vec3 n=normalize(vec3(p*.95+(b.rg*2.-1.)*.20,sqrt(max(E,.05))+.15)); float d=clamp((dot(n,L)+.45)/1.45,0.,1.); vec3 lit=skin/vec3(.50,.335,.26); lit=mix(vec3(lum(lit))*vec3(1.04,1.,.92),lit,.16)*2.2*m.y; lit*=mix(1.,1.25,min(m.x*2.,1.));
    col=mix(vec3(.95,.84,.66),vec3(1.,.98,.93),clamp(E+.3,0.,1.))*lit*mix(d*.52+d*d*.36+.20,.80,min(m.x*1.6,1.))*mix(vec3(.80,.69,.54),vec3(1.),mix(b.a,1.,.25)); col+=lit*.35*pow(max(dot(n,normalize(L+vec3(0,0,1))),0.),50.); }
  else if(k.y>2.5){ al=1.-smoothstep(.5,1.,sqrt(r2)); col=skin*.8+key.rgb*(.25+.9*smoothstep(.5,.1,length(p+vec2(.2,.3)))); }
  else if(k.y<1.5){ float r=sqrt(r2), aa=1.6/k.x+m.x*.3; al=1.-smoothstep(1.-aa,1.+aa*.3,r); if(al<.004) discard; vec3 n=vec3(p,sqrt(max(1.-r2,.0))); float f=pow(max(1.-n.z,0.),1.7);
    vec3 h=normalize(n+vec3(0.,0.,.02)); vec3 e=textureLod(room,h.xy*vec2(1.,1.)*.5+.5,.6+m.x*3.).rgb, e2=textureLod(room,-h.xy*.35+.5,2.).rgb; float sw=textureLod(noiseT,p*.13+k.z+vec2(0.,m.y*.05),0.).r;
    vec3 film=.55+.45*cos(6.2832*(vec3(1.,1.22,1.5)*(f*1.1+sw*.9+p.y*.25)+vec3(0.,.33,.62))); float lp=smoothstep(.030,.012,length((p-vec2(key.w*.30,-.52))*mat2(.95,.3,-.3,.95)*vec2(.55,1.))-.06), lq=smoothstep(.10,.0,abs(length(p+vec2(key.w*.05,-.10))-.72))*smoothstep(.15,.9,dot(normalize(p+1e-4),normalize(vec2(-key.w*.4,.8))));
    float fr=.06+.94*f; col=(e*film*1.5+e2*.25*vec3(1.,.8,.5))*fr+key.rgb*(lp*1.8+lq*.45); col+=key.rgb*.55*smoothstep(.86,.96,r); float a1=clamp(.07+.75*f+lp*.95+lq*.30,0.,1.); col/=max(a1,.05); al*=a1; }
  else { float r=sqrt(r2); al=exp(-sq((r-1.)/.07))*.7*smoothstep(.2,.7,textureLod(noiseT,vec2(atan(p.y,p.x+1e-4)*.4775,k.z),0.).r); col=key.rgb*.9+.1*amb; }
  o=vec4(sqrt(max(min(col,vec3(1.)),0.)),al*k.w/(1.+m.w*.75)); }
"""
}
