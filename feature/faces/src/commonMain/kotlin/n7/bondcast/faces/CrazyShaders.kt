package n7.bondcast.faces

/** Тексты из lab/faces/shader/crazy.js; правила — в [SceneShaders]. */
internal object CrazyShaders {

    fun header(isLight: Boolean): String = LiveShaders.HEADER + if (isLight) "#define LIGHT\n" else ""

    /** Вырез вокруг одного лица; P — точка картинки, y вниз. */
    const val FACE_VERTEX = LiveShaders.LAMP + LiveShaders.SIDES + """uniform vec2 size; uniform int slot; out vec2 P;
void main(){
  vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); gl_Position=vec4(p*2.-1.,0,1); P=vec2(p.x,1.-p.y)*size; lamp(slot); sides(); }
"""

    /**
     * Насколько едет кожа вокруг глаза: вверх, вниз, к виску. `border` — вдоль луча из середины глаза: край просвета, какая кожа там лежит,
     * где кожа уже стоит. cl — верхнее веко, inner — в какую сторону нос.
     */
    private const val BORDER = """const float BU=.42, BL=.34, BX=.33;
vec3 border(vec2 dir, vec4 q, vec4 s, float cl, float inner){
  bool t=dir.y<0.; float g=q.w, Rt=1./length(dir/vec2(q.x,t?q.y:q.z)), Rs=1./length(dir/vec2(s.x,t?s.y:s.z)), Bd=1./length(dir/vec2(dir.x*inner>0.?s.w:BX,t?BU:BL)), Ro=Rt+.0140*g+.0015, up=smoothstep(.20,.85,-dir.y), sh=smoothstep(.0,.2,cl);
  Bd=max(Bd,Ro*1.10); Rs+=(.032*sh+.020*cl)*mix(.30,1.,min(g,1.))*up+(.005+.013*abs(dir.y))*g;
  float lim=Bd-2.2*(Bd-Ro), h=clamp(.5+.5*(lim-Rs)/.015,0.,1.); return vec3(Rt,mix(mix(Rs,lim,h)+.015*h*(1.-h)*g,Rs,step(Ro,Rs)),Bd); }
"""

    /**
     * Кожа вокруг глаза, веки, глаз, раскрытый рот. head — середина головы и на сколько она растянута поперёк и вниз, show — эффект виден.
     *
     * Сама кожа — точка кадра, откуда её туда привезли глаз, голова и рот. Глаз с веками дальше .50 от его середины
     * не видно, а его свет и тени — дальше .22 от края, и там их не считаем. У LIGHT тени короче, а ресниц и пор нет.
     */
    const val FACE = LiveShaders.LIT + LiveShaders.JAW + LiveShaders.THROAT + LiveShaders.OTHERS + EyeShaders.EYES + BORDER + """in vec2 P; out vec4 o;
uniform sampler2D cam, mask; uniform float show; uniform vec4 head;
vec3 env2(vec2 p, float l){ return lin(textureLod(env,toUv(p),l).rgb); }
vec3 camera(vec2 q){ return texture(cam,toUv(q)).rgb; }
void main(){
  float mn=min(size.x,size.y), S=mO.z; vec2 bd=max(min(P,size-P),0.)/mn, be=1.-exp(-bd/.055);
  vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), hd=(P-head.xy)/S; hd=vec2(dot(hd,ex),dot(hd,ey)); float hr=length(hd*vec2(.92,.80)), hg=(1.-smoothstep(.30,1.05,hr))*be.x*be.y;
  vec2 P1=P-(ex*hd.x*head.z+ey*hd.y*head.w)*hg*S;
  vec2 c0=eC[0].xy, c1=eC[1].xy, cc=c1-c0; int i=dot(P1-.5*(c0+c1),cc)<0.?0:1; float inner=i==0?1.:-1.;
  vec4 C=eC[i], s=eS[i], q=eD[i], lid=eL[i]; vec2 a=C.zw, b=vec2(-a.y,a.x), d=(P1-C.xy)/S, l=vec2(dot(d,a),dot(d,b)); float r=max(length(l),1e-4), g=q.w; vec2 dir=l/r;
  bool close=r<.50, drawn=g>.001 || lid.x>.001; float T=.0015; vec3 rg=vec3(0); Lids k=Lids(0.,0.,1.,0.,0.,0.,0.,0.,0.,0.,0.);
  if(close){ T+=(.0095+.0085*textureLod(noiseT,dir*.23+eP[i].y,1.).r)*g; rg=border(dir,q,s,lid.x,inner); k=lidsAt(i,l,rg.x,.10); }
  float px=.75+dot(abs(vec2(dot(eM[i].xy,a),dot(eM[i].xy,b))*dir),vec2(1.));
  float Rt=rg.x, Rs=rg.y, Bd=rg.z, Ro=Rt+T;
  float mid=smoothstep(.0,.045,abs(dot(P1-.5*(c0+c1),cc))/(length(cc)*S));
  float w=k.w;
  vec2 src=l; float patch0=0.;
  if(!close){}
  else if(r>Rt){
    float t=clamp((r-Ro)/(Bd-Ro),0.,1.), H=Bd-Ro, m0=mix(1.,.62,min(g,1.)), t2=t*t, t3=t2*t;
    src=dir*(r>=Bd?r:(2.*t3-3.*t2+1.)*Rs+(t3-2.*t2+t)*H*m0+(-2.*t3+3.*t2)*Bd+(t3-t2)*H);
    src.y+=lid.z*.040*exp(-sq((l.y+q.y+.105)/.055)-sq(l.x/.15))*step(l.y,0.)*smoothstep(.02,.09,r-Rt)*mid; }
  else if(k.e<0. || lid.w<.5){
    if(k.eu<0.){ float z=clamp((k.vu-l.y)/max(k.vu+q.y*w,.002),0.,1.); vec2 dc=normalize(vec2(q.x*k.x1,-q.y*w)+1e-5); src=mix(vec2(k.x1*s.x*.94,-(s.y+.014)*w),dc*border(dc,q,s,lid.x,inner).y,z); patch0=1.; }
    else if(k.el<0.){ float z=clamp((l.y-k.vl)/max(q.z*w-k.vl,.002),0.,1.); vec2 dc=normalize(vec2(q.x*k.x1,q.z*w)+1e-5); src=mix(vec2(k.x1*s.x*.94,(s.z+.010)*w),dc*border(dc,q,s,lid.x,inner).y,z); patch0=1.; } }
  vec2 Q1=C.xy+(a*src.x+b*src.y)*S, Q=jawWarp(Q1);
#ifdef LIGHT
  vec3 c=lin(camera(Q));
#else
  vec3 c=clamp(length(fwidth(Q)),0.,8.)>2.6 ? lin((camera(Q)*2.+camera(Q+dFdx(Q)*.33)+camera(Q-dFdx(Q)*.33)+camera(Q+dFdy(Q)*.33)+camera(Q-dFdy(Q)*.33))/6.) : lin(camera(Q));
#endif
  vec2 m=texture(mask,toUv(Q1)).xy; if(m.x>0.) c=mix(c,throatAt(Q1,m),m.x);
#ifdef LIGHT
  float fade=1.-smoothstep(.09,.14,max(r-Rt,0.));
  if(drawn && r<Rt+.14){
#else
  const float fade=1.;
  if(drawn && r<max(Bd,Rt+.22)){
#endif
    vec3 K=key.rgb, ls=vec3(dot(sun.xy,a),dot(sun.xy,b),sun.z); float G1=min(g,1.), qv=l.y<0.?q.y:q.z, up=smoothstep(.0,.6,-dir.y);
    float out0=max(r-Rt,0.), here=i==0?side.x:side.y;
    vec3 nb=patch0>.5?normalize(vec3(l/(vec2(q.x,qv)*1.10),.55)):normalize(vec3(dir*1.5*exp(-pow(out0/.050,1.6))*(1.-smoothstep(.45,1.,(r-Ro)/(Bd-Ro)))*mid,1.));
    float sp=clamp(length(eM[i].xy)/S*2.,0.,.06), lit=(max(dot(nb,ls),0.)+.22)/(ls.z+.22);
    vec3 near=env2(C.xy-b*(s.y+mix(.020,.042,G1))*S,1.2); c=mix(c,min(c,near*2.+.008),max(G1,patch0)*(1.-smoothstep(.03+sp,.08+sp,out0))*smoothstep(.35,.8,-dir.y)*mid);
    vec3 under=env2(C.xy+b*(s.z+.055)*S,2.2), tone=mix(max(near,under*.62),mix(under,skin*here*.80,.5),mix(.55,.70,G1));
#ifdef LIGHT
    vec3 loc=mix(under,near,smoothstep(-.3,.3,-dir.y));
#else
    vec3 loc=env2(C.xy+(a*dir.x*s.x*1.25+b*dir.y*(l.y<0.?s.y+.030:s.z+.030))*S,2.2);
#endif
    float fr=k.eu<0.?clamp((l.y+q.y*w)/max(k.vu+q.y*w,.002),0.,1.):1.;
    vec3 fold=G1<1.?env2(C.xy+(a*k.x1*s.x*.75-b*(s.y*w+.034))*S,2.):tone, real=mix(fold,tone*1.02,patch0*smoothstep(.12,.95,fr)*.85*smoothstep(.1,.8,w));
    c=mix(c,mix(real,tone,G1),patch0>.5?mix(.88*smoothstep(.05,.45,lid.x)*smoothstep(.0,.45,w),.70,G1):max(.62*G1*exp(-out0/.036),.80*(1.-G1)*smoothstep(.3,1.,lid.x)*exp(-sq(out0/.016))*smoothstep(.0,.35,-dir.y))*mid);
    if(patch0>.5) lit=mix(1.,pow(lit,1.35),mix(.6,1.,G1)); c*=mix(1.,clamp(lit,.36,1.40),.85*fade*max(G1,.55*patch0));
    c*=mix(vec3(1.),vec3(.66,.54,.52),G1*.50*exp(-sq((out0-.058)/.024))*(.25+.75*up)*(1.-patch0)*mid);
    vec2 l2=l+ls.xy*vec2(.10,.13); float e2=(length(l2/(vec2(q.x,l2.y<0.?q.y:q.z)+.030))-1.)*Rt; c*=mix(vec3(1.),vec3(.60,.47,.44),G1*(1.-smoothstep(-.05,.075,e2))*smoothstep(.0,.05,out0)*.38*fade*(1.-patch0)*mid);
    if(G1>.01||lid.x>.01){
      float hu=max(k.vu+q.y*w,0.), hl=max(q.z*w-k.vl,0.), dd=patch0<=.5?out0:l.y<0.||k.eu<0.?max(l.y+q.y*w,0.):max(q.z*w-l.y,0.), hid=smoothstep(.015,.10,k.eu<0.?hu:hl);
      c*=mix(vec3(1.),vec3(.34,.25,.24),max(G1,.10*lid.x)*hid*(k.eu<0.?1.:.45)*(.40*exp(-dd/.0085)+.26*exp(-dd/.036))*smoothstep(.0,.45,w));
#ifdef LIGHT
      c*=1.-.10*G1*patch0*exp(-dd/.035);
#else
      if(patch0>.5){ float po=textureLod(noiseT,l*17.,0.).r, wr=textureLod(noiseT,vec2(l.x*1.1,dd*9.+l.x*l.x*2.),1.).g; c*=mix(1.,(.95+.10*po)*(1.-.30*exp(-dd/.035)*smoothstep(.45,.75,wr)),G1); }
#endif
      c+=K*skin*.30*G1*patch0*pow(max(dot(nb,normalize(ls+vec3(0,0,1))),0.),12.); }
    vec3 rim=mix(loc,skin,.45); rim=mix(rim,vec3(lum(rim))*vec3(1.30,.90,.80),.35);
    c=lidEdge(c,k,i,l,T,rim,K*.34,ls,inner);
    c=wetBall(c,k,i,l,px);
#ifndef LIGHT
    c=mix(c,loc*vec3(.10,.075,.07)+vec3(.002),lashes(k,i,T,px));
#endif
  }
  vec3 plain=show<1.||!drawn?camera(P):vec3(0); float moved=length(Q-P), a1=ownAt(P,length(P-head.xy)/S);
  o=vec4(mix(plain,sqrt(max(c,0.)),show),a1);
  if(!drawn && moved<.02 && m.x<=0.) o.rgb=plain;
  if(show<=0. || a1<=0. || (hr>1.05 && r>=Bd && moved<.02)) discard; }
"""
}
