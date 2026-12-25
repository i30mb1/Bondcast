package n7.bondcast.faces

/** Мокрый глаз, которого на лице нет: белок, радужка, веки, ресницы. Считает его [WetEye], числа кладёт [EyeUniforms]. Правила текстов — в [SceneShaders]. */
internal object EyeShaders {

    /** Точка на глаз: цвет радужки самого человека, линейный. Блики и зрачок почти не в счёт. at: место, радиус, доля. */
    const val IRIS = """uniform sampler2D cam; uniform vec2 size; uniform vec4 at[8]; out vec4 o;
void main(){
  vec4 k=at[int(gl_FragCoord.x)]; vec4 s=vec4(0);
  for(int i=0;i<16;i++){ float a=(float(i)+.5)*.19635-.35, r=(i&1)==0?.62:.80; vec2 p=k.xy+vec2(cos(a*1.27),sin(a*1.27))*k.z*r; vec3 c=texture(cam,vec2(p.x/size.x,1.-p.y/size.y)).rgb; c*=c; float l=dot(c,vec3(.3,.59,.11)); s+=vec4(c,1.)/(l*l+.004); }
  o=vec4(s.rgb/s.a, k.w); }
"""

    /**
     * После [LiveShaders.LIT] и [LiveShaders.JAW]. Место точки в осях глаза: l — вдоль уголков и вниз, в высотах лица; размеры там же.
     *
     * eC: середина и ось. eS: настоящий глаз — полуширина, вверх, вниз, до середины носа. eD: нарисованный — то же и рост 0..1.
     * eL: верхнее и нижнее веко (1 — закрыто), бровь, есть ли шар. eG: куда смотрит, синус радужки. eP: зрачок, случайное, сосуды, смаз взгляда.
     * eM: рывок головы в точках, дрожь плёнки.
     */
    private const val NUMBERS = """uniform sampler2D room, irisT, noiseT; uniform int slot; flat in vec2 side;
uniform vec4 eC[2], eS[2], eD[2], eL[2], eG[2], eP[2], eM[2];
float h1(float n){ return fract(sin(n*12.9898)*43758.547); }
vec3 mirror(vec3 R, float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
"""

    /** Шар: n — нормаль, vis — сколько света проходит между веками, dr — веки в отражении. */
    private const val BALL = """vec3 ball(int i, vec3 n, float vis, float dr){
  vec4 G=eG[i], B=eP[i]; vec3 K=key.rgb*(i==0?side.x:side.y), L=sun.xyz, g=G.xyz, tx=normalize(vec3(g.z,0.,-g.x)), ty=cross(g,tx); mat3 T=mat3(tx,ty,g); const vec3 V=vec3(0,0,1);
  vec3 d=n*T, vo=V*T; float si=G.w, ci=sqrt(1.-si*si), rr=length(d.xy), q=rr/si;
  float cor=(1.-smoothstep(.80,1.22,q))*step(0.,d.z); vec3 no=normalize(d+vec3(d.xy*.42*cor,0.)), nw=normalize(n+T*vec3(d.xy*.42*cor,0.));
  float ndl=dot(n,L), wrap=pow(clamp((ndl+.42)/1.42,0.,1.),1.25);
  vec3 light=(K*wrap*1.62 + amb*(.75-.35*n.y))*vis + skin*(max(n.y,0.)*.34+.05)*(.4+.6*vis);
  float a=atan(d.y,d.x+1e-5)*.15915494, th=acos(clamp(d.z,-1.,1.))*.31830989; vec3 w=mix(vec3(.96,.945,.92),vec3(.90,.70,.62),smoothstep(.20,.62,th)*.55);
  float ve=pow(1.-abs(textureLod(noiseT,vec2(a*2.+B.y,th*.55+.1*sin(a*31.4)),1.).r*2.-1.),18.), f3=.5;
#ifndef LIGHT
  ve+=.45*pow(1.-abs(textureLod(noiseT,vec2(a*4.,th*.9+B.y),.8).g*2.-1.),20.);
#endif
  w=mix(w,vec3(.70,.16,.12),ve*smoothstep(.20,.44,th)*B.z); light=mix(light,vec3(lum(light)),.30); vec3 c=w*light+vec3(.10,.022,.012)*lum(K)*exp(-ndl*ndl*14.)*vis;
  if(q<1.5 && d.z>0.){
    vec3 rf=refract(-vo,no,.746), p=d*(1.+.07*cor); float t=(ci-.05-p.z)/min(rf.z,-.12); vec2 h=(p+rf*t).xy/si; float ro=length(h), f=atan(h.y,h.x+1e-5)*.15915494, pu=B.x, so=.030+B.w*.10;
    int e=slot*2+i, e2=slot*2+1-i; vec3 own=mix(texelFetch(irisT,ivec2(e,0),0).rgb,texelFetch(irisT,ivec2(e2,0),0).rgb,.45); own.r=min(own.r,own.g*2.2); float ol=lum(own);
    own=mix(vec3(.20,.10,.045),own/max(ol,1e-4)*clamp(ol*2.4+.045,.060,.20),smoothstep(.0015,.012,ol)); own=max(mix(vec3(lum(own)),own,.98),.004);
    float lo=B.w*3., rn=(ro-pu)/max(1.-pu,.1);
    float f1=textureLod(noiseT,vec2(f*5.,rn*.10+B.y),lo).r, f2=textureLod(noiseT,vec2(f*14.,rn*.20+B.y),lo).g;
#ifndef LIGHT
    f3=textureLod(noiseT,vec2(f*3.,rn*.5),0.).b;
#endif
    vec3 ic=own*(.34+2.2*f1*f1+1.7*f2*f2)*(.8+.4*f3); ic+=own*vec3(1.6,1.2,.8)*exp(-sq((rn-.20)/.13))*(.4+f2); ic*=1.-.90*smoothstep(.72,1.,ro);
    vec2 lo2=(L*T).xy; float cau=max(dot(h,-lo2),0.); vec3 il=(K*(1.15+3.6*cau*cau+1.0*cau)+amb*1.1)*(.35+.65*vis); ic*=il*smoothstep(pu-so,pu+so,ro); ic+=vec3(.0035);
    float m=(1.-smoothstep(.93-so*.6,1.03+so*.6,ro))*(1.-smoothstep(1.06,1.22,q)); c*=1.-.42*(1.-smoothstep(.98,1.30,q)); c=mix(c,ic,m); }
  vec3 R=reflect(-V,nw), e=mirror(R,B.w*2.5); float nv=max(nw.z,0.), F=.045+.70*pow(max(1.-nv,0.),4.5), kl=lum(key.rgb);
  return c*(1.-F*.8) + e*F*1.2*dr*(.35+.65*lum(K)/kl) + key.rgb*(smoothstep(2.3,4.0,lum(e)/kl)*.92 + smoothstep(1.3,2.6,lum(mirror(R,2.2))/kl)*.07)*dr*smoothstep(.05,.4,nv); }
"""

    /**
     * Просвет между веками. x, x1 — место поперёк глаза, без предела и до ±1; w — высота эллипса там; vu, vl — края век; gap — просвет.
     * eu, el, ee — далеко ли до верхнего века, нижнего и края глаза, внутри больше нуля; e — ближайшее; top — 1, если ближе верхнее.
     *
     * soft: насколько мягко считать край верхнего века у самых уголков.
     */
    private const val LIDS = """struct Lids { float x, x1, w, vu, vl, gap, eu, el, ee, e, top; };
Lids lidsAt(int i, vec2 l, float Rt, float soft){
  vec4 q=eD[i], lid=eL[i]; float qv=l.y<0.?q.y:q.z, x=l.x/q.x, x1=clamp(x,-1.,1.), w=sqrt(max(1.-x1*x1,0.)), meet=q.z*mix(.88,.62,min(q.w,1.));
  float ku=mix(-q.y,meet+.004,lid.x), kl=mix(q.z,meet-.004,lid.y), vu=ku*w, vl=kl*w, sl=x1/(q.x*max(w,.10)), su=l.y<vu?x1/(q.x*max(w,soft)):sl;
  float eu=(l.y-vu)/sqrt(1.+ku*ku*su*su), el=(vl-l.y)/sqrt(1.+kl*kl*sl*sl), far=length(l/vec2(q.x,qv)), ee=(1.-far)*far/max(length(l/vec2(q.x*q.x,qv*qv)),1e-3); if(length(l)<.3*Rt) ee=.7*Rt;
  if(ku>0.&&l.y<0.) eu=min(eu,-length(vec2(max(abs(l.x)-q.x,0.),l.y)));
  return Lids(x,x1,w,vu,vl,kl-ku,eu,el,ee,min(min(eu,el),ee),smoothstep(-.03,.03,el-eu)); }
"""

    /**
     * Мокрый край века толщиной T, шов закрытых век и корни ресниц. rim — кожа края, shine — блик на ней, ls — лампа в осях глаза,
     * inner — в какую сторону нос.
     */
    private const val LID_EDGE = """vec3 lidEdge(vec3 c, Lids s, int i, vec2 l, float T, vec3 rim, vec3 shine, vec3 ls, float inner){
  vec4 q=eD[i], lid=eL[i]; float eb=-s.e/T, open=smoothstep(.0,.05,s.gap), qv=l.y<0.?q.y:q.z, G1=min(q.w,1.);
  if(eb<1.8 && lid.w>.5){
    vec2 od=normalize(mix(l/vec2(q.x*q.x,qv*qv),vec2(l.x*2.,-.1),s.top*step(.3,lid.x))+1e-5); vec3 nr=normalize(vec3(od*(clamp(eb,0.,1.2)*1.6-1.05),.70));
    float wet=textureLod(noiseT,vec2(l.x*2.6,l.y*2.6+eP[i].y),1.).b; rim*=.20+max(dot(nr,ls)+.25,0.)/1.25;
    rim+=shine*pow(max(dot(nr,normalize(ls+vec3(0,0,1.))),0.),30.)*smoothstep(.35,.8,wet)*(1.-.7*s.top); rim*=mix(vec3(1.),vec3(.80,.74,.73),s.top);
    rim=mix(rim,rim*vec3(1.22,.86,.82),smoothstep(.55,.95,s.x*inner)*smoothstep(-.06,.0,l.y)*(1.-smoothstep(.02,.07,l.y)));
    c=mix(c,rim,(1.-smoothstep(.55,1.75,eb))*G1*mix(.35,1.,open)); }
  c*=1.-.72*(1.-open)*max(G1,.8*lid.x)*exp(-sq((l.y-.5*(s.vu+s.vl))/.0038))*smoothstep(.0,.2,s.w);
  return c*(1.-mix(.10,.55,s.top*smoothstep(.1,.6,s.w))*exp(-sq((eb-1.5)/.8))*smoothstep(-.2,.6,eb)*max(G1,lid.x)); }
"""

    /** Шар в просвете поверх c. px — мягкость края в точках. */
    private const val WET_BALL = """vec3 wetBall(vec3 c, Lids s, int i, vec2 l, float px){
  vec4 q=eD[i]; vec2 a=eC[i].zw, b=vec2(-a.y,a.x); float A=eL[i].w*smoothstep(-px,px,s.e*mO.z)*smoothstep(.0,.02*q.x+1e-4,s.vl-s.vu);
  if(A<=.002) return c;
  vec2 p=l/(q.x*1.055); p*=min(1.,.985/sqrt(max(dot(p,p),1e-4))); vec3 n=vec3(p,sqrt(max(1.-dot(p,p),.02))); n=vec3(a*n.x+b*n.y,n.z);
  n=normalize(n+vec3(eM[i].zw*(textureLod(noiseT,l*2.2+eP[i].y,2.).rg-.5),0.));
  float vis=(1.-.70*exp(-max(s.eu,0.)/.020)-.26*exp(-max(s.eu,0.)/.075))*(1.-.45*exp(-max(s.el,0.)/.012))*(1.-.30*exp(-max(s.ee,0.)/.020)), dr=smoothstep(.0,.028,s.eu)*smoothstep(-.002,.010,s.el)*.85;
  vec3 w=ball(i,n,max(vis,.03),dr)*mix(.62,1.,smoothstep(.10,.72,n.z)); w*=mix(.55,1.,smoothstep(.0,.010,s.e));
  float tear=exp(-sq((s.el-.0035)/.0024))*smoothstep(.95,.55,abs(s.x1));
  w+=(mirror(normalize(vec3(-.2*s.x1,.35,.9)),1.5)*.20+key.rgb*.30*smoothstep(.35,.75,textureLod(noiseT,vec2(l.x*3.+eM[i].z*.4,eP[i].y),1.).b))*tear;
  return mix(c,shoulder(max(w,0.)),A); }
"""

    /** Ресницы верхнего века: открытого — стоят над кожей, закрытого — висят. loc — цвет кожи рядом. 0..1 — сколько их в точке, уже без самых уголков. */
    private const val LASHES = """float lashes(Lids s, int i, float T, float px){
  vec4 q=eD[i]; float G1=min(q.w,1.), kd=1.-2.1*eL[i].x, hh=-(s.eu+T*.9*step(0.,kd))/(sign(kd)*max(abs(kd),.12)), LL=.047*G1*(.12+.88*s.w), al=0.;
  if(G1<=.05 || hh<=0. || hh>=LL || abs(s.x)>=1.) return 0.;
  float sa=asin(s.x1), n0=floor(sa*13.+.5), h=hh/LL;
  for(int j=-1;j<=1;j++){
    float id=n0+float(j), rn=h1(id+eP[i].y*31.), th=h/(.45+.55*h1(id*1.7+3.));
    if(th<1.){ float cx=(id+(rn-.5)*.9)/13.+(sa*.10+(rn-.5)*.12)*th*th, dx=abs(sa-cx)*q.x*max(s.w,.35), hw=.0021*(1.-th*.9), aa=.0008+px*.7/mO.z; al=max(al,(1.-smoothstep(hw-aa,hw+aa,dx))*(1.-smoothstep(.75,1.,th))); } }
  return al*.85*smoothstep(.1,.5,s.w); }
"""

    /** `lidsAt`, `lidEdge`, `wetBall`, `lashes`. */
    const val EYES = NUMBERS + BALL + LIDS + LID_EDGE + WET_BALL + LASHES
}
