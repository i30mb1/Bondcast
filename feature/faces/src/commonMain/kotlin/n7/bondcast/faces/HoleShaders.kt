package n7.bondcast.faces

/** Тексты шейдеров чёрной дыры: из lab/faces/shader/hole.js, менять сначала там. Правила — в [SceneShaders]. */
internal object HoleShaders {

    /** @param isLight вид попроще. */
    fun header(isLight: Boolean): String = SceneShaders.HEADER + if (isLight) "#define LIGHT\n" else ""

    /** Голова: сетка лица с закрытыми глазами и ртом, вокруг — волосы, ниже — плечи. b: нормаль и покров, см. [HoleHead]. */
    const val HEAD_VERTEX = """layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float depth; out vec4 v; out float z;
void main(){ v=b; z=-a.z*depth; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., clamp(a.z*depth*.4,-.98,.98), 1);}
"""

    /** Нормаль, высота к зрителю над ушами в высотах лица, покров. */
    const val HEAD = """in vec4 v; in float z; out vec4 o; void main(){ vec3 n=normalize(v.xyz+vec3(0,0,1e-4)); o=vec4(n.xy, z, v.w); }
"""

    /** Раскрытый рот: раскрытие и темнота горла. */
    const val MOUTH_VERTEX = """layout(location=0) in vec2 a; layout(location=1) in vec2 b; uniform vec2 size; out vec2 v;
void main(){ v=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0, 1);}
"""

    const val MOUTH = """in vec2 v; out vec4 o; void main(){ o=vec4(v,0,1); }
"""

    /** Маленькая камера и она же без голов: что, скорее всего, за ними. Альфа первой — квадрат яркости без голов: по нему видно, пёстрый ли фон. */
    const val STREET = """in vec2 uv; uniform sampler2D cam, geo; uniform vec2 px; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
void main(){
  vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; s/=16.;
  float k=1.-smoothstep(.02,.5,texture(geo,uv).a); float l=dot(s,vec3(.3,.59,.11)); A=vec4(s,l*l*k); B=vec4(s*k,k); }
"""

    /** Свет дыры на голове: r — с тенями от носа и бровей, g — скользящий по краю, b — сама голова. lamp: точка на экране и высота над ушами. */
    const val LAMP = """in vec2 uv; uniform sampler2D geo; uniform vec2 size; uniform vec3 lamp; uniform float S, dark; out vec4 o;
void main(){
  vec4 g=texture(geo,uv); float ok=smoothstep(-.56,-.16,g.z)*smoothstep(0.,.9,g.a); g.z=max(g.z,-.35); if(g.a<.01||ok<=0.){
    o=vec4(0); return; }
  vec2 P=vec2(uv.x,1.-uv.y)*size; vec3 n=vec3(g.xy, sqrt(max(0.,1.-dot(g.xy,g.xy))));
  vec3 d=vec3(lamp.xy-P, lamp.z-g.z*S); float l=length(d); d/=l;
  float dif=max(dot(n,d)+.10,0.)/1.10, open=1.;
  float step0=fract(52.9829189*fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715))));
#ifdef LIGHT
  const int N=6; const float D=.055;
#else
  const int N=10; const float D=.034;
#endif
  for(int i=0;i<10;i++){ if(i>=N) break; float s=(float(i)+.35+step0*.8)*D*S; vec3 q=vec3(P,g.z*S)+d*s;
      vec4 h=texture(geo, vec2(q.x/size.x,1.-q.y/size.y));
    float over=h.z*S-q.z-.012*S; open=min(open, 1.-smoothstep(0.,.035*S,over)*smoothstep(1.55,1.95,h.a)*smoothstep(1.3,1.8,g.a)*dark); }
  float fall=1./(1.+l*l/(S*S*.70)); float rim=pow(1.-n.z,2.)*max(dot(normalize(n.xy+1e-4),normalize(d.xy)),0.);
  o=vec4(vec2(dif*open,rim)*fall*ok, ok, 1); }
"""

    /**
     * Сама дыра: диск, изогнутый её тяжестью, до двух пересечений на луч. rgb — свечение, a — насколько закрыт фон.
     * pose: косинус и синус крена, потом высоты над диском. Шум крутится двумя копиями: одна гаснет, пока другую отматывают назад.
     */
    const val HOLE = """in vec2 uv; uniform sampler2D rays, noiseT; uniform float time, fire, bmax; uniform vec4 pose; out vec4 o;
const float BC=5.196;
float ray(float b, float a){ float d=b-BC, x=.5+.5*sign(d)*sqrt(abs(d)/(d>0.?bmax-BC:BC)); return textureLod(rays, vec2(a/9.42478, x), 0.).r; }
vec3 heat(float t){ t=max(t,0.); return vec3(1., .13+.62*smoothstep(.35,1.45,t), .015+.62*smoothstep(.8,1.9,t)); }
void main(){
  vec2 p=(uv*2.-1.)*16.0; p=vec2(p.x*pose.x+p.y*pose.y, p.y*pose.x-p.x*pose.y);
  float b=length(p)+1e-4; vec2 e=p/b; float ce=pose.z, se=pose.w, T=1.; vec3 c=vec3(0);
  float a1=atan(se, -e.y*ce);
  for(int k=0;k<2;k++){
    float a=a1+float(k)*3.14159265, u=ray(b,a), r=1./max(u,.01);
    float body=smoothstep(3.1,5.4,r)*(1.-smoothstep(8.4,13.5,r));
    if(u>.02 && body>0.){
      vec3 X=vec3(e*sin(a), cos(a)); float az=atan(dot(X,vec3(0,se,-ce)), X.x)*.15915494;
      float w=7.2*pow(r,-1.5)*2.2;
      float f1=fract(time*.55), f2=fract(time*.55+.5), m=abs(f1*2.-1.), dens=0., fine=0.;
      for(int j=0;j<2;j++){ float f=j==0?f1:f2, s=az-w*(f-.5)/.55*.42-time*.16+float(j)*.37, q=(j==0?1.-m:m);
        vec4 n1=textureLod(noiseT, vec2(s, r*.085+float(j)*.41), 0.), n2=textureLod(noiseT, vec2(s*3., r*.30+.3), 0.);
        dens+=q*(n1.r*.62+n2.g*.38); fine+=q*n2.b; }
      float g=sqrt(max(1.-3./r,.05))/(1.-dot(vec2(1.,0.),vec2(cross(vec3(0,ce,se),X).z,0.))*.92*pow(r,-.5));
      float streak=smoothstep(.22,.86,dens), al=body*clamp(.45+.9*streak,0.,1.)*(k==0?.96:.9);
      float hot=g*pow(7./r,.8)*(.75+.55*fine);
      vec3 em=heat(hot)*pow(g,3.1)*pow(7./r,1.9)*(.22+2.4*streak*streak+.9*fine*streak)*3.6;
      if(k==1) al*=smoothstep(.04,.30,abs(b-BC)); c+=T*em*al; T*=1.-al; } }
  T*=smoothstep(BC-.06,BC+.10,b);
  float ring=exp(-abs(b-BC-.05)*(b>BC?8.:20.)); c+=vec3(1.,.62,.30)*ring*.55*(1.-.45*e.x*-1.)*(T+.15);
  float edge=1.-smoothstep(13.4,15.7,length(uv*2.-1.)*16.0);
  o=vec4(c*fire*edge, (1.-mix(step(BC,b),T,fire))*edge); }
"""

    /**
     * Весь кадр. Все места — в пикселях, y вниз.
     *
     * mO: середина рта, высота лица, линия рта. mA: ось поперёк, рот влево и вправо. mJ: нижняя губа вниз, верхняя вверх, уголки слева и справа.
     * mK: полширины лица слева и справа, подбородок, половина щели между губами до эффекта. bl: щёки — место, радиус, сила.
     * puff: свет изнутри, глаза навыкате, 0, время. eye: зрачок, радиус, открыт ли. hC: дыра, пикселей в её массе, радиус кольца Эйнштейна.
     * hS: закрутка, сила света, дыра перед головой, затемнение. tA: от рта к дыре, длина, изгиб. tB: где дыра на этом пути, сжатие, доля, узость.
     * wave: место, радиус, сила. lip: середина рта, его полширины. ball: место, радиус. O2: середина головы, сторона дыры.
     * look: вспышка отрыжки, свет в горле, темнота после глотка, есть ли ещё дыра. amount: 0 — кадр как есть.
     *
     * warp — раскрытый рот, щёки и глаза; то же для точек лица — [HoleJaw]. inside — горло, язык и зубы: они стоят на месте, по ним скользят губы.
     * keep — волосы, отличимые от фона; на пёстром фоне их не отличить, и там линза просто плавно сходит на нет. Иначе по волосам шёл бы шов.
     */
    const val PICTURE = """in vec2 uv; out vec4 o;
#ifdef LIGHT
const float SMALL=.737;
#else
const float SMALL=0.;
#endif
uniform sampler2D cam, env, plate, geo, light, mask, hole, noiseT; uniform vec2 size;
uniform vec4 mO, mA, mJ, mK;
uniform vec4 bl[2]; uniform vec4 puff;
uniform vec4 eye[2];
uniform vec4 hC;
uniform vec4 hS;
uniform vec4 tA, tB;
uniform vec4 wave;
uniform vec4 lip, ball;
uniform vec2 O2;
uniform vec4 look;
uniform float amount;
vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec2 toUv(vec2 p){ return vec2(p.x/size.x, 1.-p.y/size.y); }
vec2 mir(vec2 u){ u=abs(u); return clamp(1.-abs(1.-u),.001,.999); }
""" + SceneShaders.LIP_SHIFT + """vec2 jawShift(float x, float y, float w, float R, float chin){
  float h=y+.11, W=w+(R-w)*y/h, dW=(R-w)*.11/(h*h), g=x/W, e=max(0.,1.-g*g), t=clamp((y-chin)/.36,0.,1.);
  float p=e*e*1.12/(e+.12), dp=1.12*e*(e+.24)/((e+.12)*(e+.12))*2.*g*g*dW/W, f=1.-t*t*(3.-2.*t), df=-6.*t*(1.-t)/.36;
  return vec2(p*f, dp*f+p*df); }
vec2 warp(vec2 P){
  vec2 O=mO.xy; float S=mO.z; vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), d=(P-O)/S;
  if(dot(d,d)<1. && abs(mJ.x)+abs(mJ.y)>.0005){
    vec2 q=vec2(dot(d,ex),dot(d,ey)); bool right=q.x>=0.; float x=abs(q.x), w=right?mA.w:mA.z, corner=right?mJ.w:mJ.z, R=right?mK.y:mK.x,
        t=min(x/w,1.);
    float seam=mix(mO.w,corner,t*t), y0=q.y-seam; bool low=y0>0.; y0=abs(y0);
    float y=y0, a=0., b=y0+max(-min(mJ.x,mJ.y),0.);
    for(int n=0;n<7;n++){ vec2 m=low?jawShift(x,y,w,R,mK.z)*mJ.x:lipShift(x,y,w,1.,.02,.15)*mJ.y; float e=y+m.x-y0; if(e>0.) b=y; else a=y;
        y-=e/max(1.+m.y,.2); if(y<a||y>b) y=.5*(a+b); }
    q.y=low?seam+y:seam-y; P=O+(ex*q.x+ey*q.y)*S; }
  for(int n=0;n<2;n++){ if(abs(bl[n].w)>.001){ vec2 e=P-bl[n].xy; float g=exp(-dot(e,e)/(bl[n].z*bl[n].z)); P=bl[n].xy+e*(1.-bl[n].w*g); }
    if(puff.y>.001){ vec2 e=P-eye[n].xy; float r=eye[n].z*3.4, g=exp(-dot(e,e)/(r*r)); P=eye[n].xy+e*(1.-puff.y*g); } }
  return P; }
vec3 behindHead(vec2 u){ vec4 p1=textureLod(plate,u,2.), p2=textureLod(plate,u,4.), p3=textureLod(plate,u,6.2);
    return p1.rgb+(1.-p1.a)*(p2.rgb+(1.-p2.a)*p3.rgb/max(p3.a,.02)); }
vec2 teeth(float x, float first, float next){ float s=abs(x), k=s<first?s/first:1.+(s-first)/next, f=fract(k)*2.-1.; if(k<1.) f=k*2.-1.;
  float a=abs(f); return vec2((1.-.42*smoothstep(.72,1.,a))*(1.-.20*a*a), a*a*a*a); }
vec3 inside(vec2 P, float deep, vec3 night, float lamp){
  float S=mO.z; vec2 ex=mA.xy, d=(P-mO.xy)/S; float x=dot(d,ex), y=dot(d,vec2(-ex.y,ex.x)); bool right=x>=0.; float w=right?mA.w:mA.z;
  float t=min(abs(x)/w,1.), arch=1.-t*t; y-=mix(mO.w,right?mJ.w:mJ.z,t*t);
  float top=-(mJ.y*arch+mK.w*arch), low=mJ.x*arch+mK.w*arch, open=max(low-top,.004), up=low-y;
  float s=.15*asin(min(abs(x)*clamp(.14/w,1.,1.35)/.15,.98)); s=right?s:-s; vec3 fire=vec3(1.,.36,.09);
  vec3 E=lin(textureLod(env,toUv(lip.xy),4.5).rgb)*night*2.2; float room=smoothstep(.0,.05,open);
  vec3 c=E*vec3(.055,.012,.009)*mix(1.,.10,smoothstep(.05,.65,deep));
  vec2 te=vec2(x/w,(y-mix(top,low,.62))/max(open*.62,.02)); float ti=exp(-dot(te,te)*2.1)*(.45+1.1*textureLod(noiseT,te*.16+puff.w*.09,2.).r);
  c+=look.y*(1.-.45*smoothstep(.1,.7,deep))*vec3(.40*ti,.085*ti*ti,.018*ti*ti*ti);
  float high=min(.060,open*.55)*(1.-t*t*1.35), h=up/max(high,.004), px=1.5/S, on=smoothstep(-px*2.,px*2.,high-up);
  if(on>0.){ float n=textureLod(noiseT,vec2(s,up)*7.,1.).r, groove=exp(-s*s/(.007*.007))*(1.-h*.4), side=1.-.75*smoothstep(.45,.95,t);
    float lit=(.20+.80*pow(1.-clamp(h,0.,1.),.8))*side*(1.-.45*groove)*(.82+.36*n)*smoothstep(-.004,.016,up);
    vec2 g=vec2(s+.030,up-high*.42)/vec2(.026,.0075); vec2 g2=vec2(s-.026,up-high*.36)/vec2(.018,.006);
    vec3 k=E*vec3(.38,.080,.060)*lit+E*.16*smoothstep(.07,.13,open)*(exp(-dot(g,g))+.6*exp(-dot(g2,g2)))*(.5+n);
    k+=fire*vec3(.8,.5,.5)*(look.y*.34*(.25+.75*clamp(h,0.,1.))+lamp*.30*side)*(.7+.6*n); c=mix(c,k,on); }
  vec3 bone=vec3(.80,.70,.55);
  vec2 b=teeth(s,.0265,.0275); float line=(.011-b.y*.003)*(1.-t*t*1.1)*smoothstep(.075,.13,open)*smoothstep(.08,.12,(mA.z+mA.w)*.5);
      on=smoothstep(-px,px,line-up);
  c=mix(c, bone*b.x*(E*.17*(1.-.7*t*t)*smoothstep(-.004,.012,up)+fire*(look.y*.10+lamp*.28)), on*step(.002,line));
  b=teeth(s,.0440,.0365); line=min(.014,top+open*.36)-.030*t*t-b.y*.0035-(abs(s)>.044&&abs(s)<.0805?.003:0.); on=smoothstep(-px,px,line-y);
  float under=y-top; vec3 k=bone*b.x*(E*(.07+.33*smoothstep(.0,.030,under))*(1.-.88*t*t)+fire*(look.y*.12+lamp*.55));
  float gum=smoothstep(.042,.050,line-y); k=mix(k,E*vec3(.30,.10,.09)*.35,gum); return mix(c,k,on*smoothstep(.0,.02,open)); }
vec2 bend(vec2 q, float E){ float r2=dot(q,q)+1., an=hS.x*exp(-sqrt(r2)/(E*1.15)), ca=cos(an), sa=sin(an);
  return vec2(q.x*ca-q.y*sa, q.x*sa+q.y*ca)*(1.-E*E/(r2+E*E*.02)*exp(-r2/(E*E*6.))); }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; float mn=min(size.x,size.y);
  vec2 bd=min(P,size-P)/mn; vec2 be=1.-exp(-bd/.055); float edge=be.x*be.y;
  vec2 sh=vec2(0); float crest=0., slope=0.;
  if(wave.w>.01){ vec2 d=P-wave.xy; float r=length(d)+.01, wd=mn*.085*(.45+.55*smoothstep(0.,mn*.6,wave.z)), x=(r-wave.z)/wd; crest=exp(-x*x);
      slope=-2.*x*crest; sh=d/r*slope*wave.w*edge; }
  vec2 P1=P-sh, u1=toUv(P1);
  vec4 g=texture(geo,u1); vec4 L=texture(light,u1); vec2 m=texture(mask,u1).xy;
#ifndef LIGHT
  if(g.a>.01){ vec2 lp=vec2(1.3)/vec2(textureSize(light,0)); L=.25*(texture(light,u1+lp*vec2(.5,1.))+texture(light,u1+lp*vec2(-1.,.5))+texture(light,u1+lp*vec2(-.5,-1.))+texture(light,u1+lp*vec2(1.,-.5))); }
#endif
  float face=smoothstep(1.45,1.9,g.a), hair=smoothstep(.0,.6,g.a), S=mO.z;
  vec2 Q=warp(P1), q=P1-hC.xy; float r2=dot(q,q)+1., E=hC.w;
  bool rim0=hair>0. && face<1.; float lit=1., keep=0.; vec3 c0=vec3(0);
  if(rim0){ c0=texture(cam,toUv(Q)).rgb; vec3 f=behindHead(u1); vec4 b1=textureLod(plate,u1,4.)+textureLod(plate,u1,6.)*.3;
      float w1=max(b1.a,.004), m1=lum(b1.rgb)/w1, v1=(textureLod(env,u1,4.).a+textureLod(env,u1,6.).a*.3)/w1-m1*m1;
    float T=.04+.28*max(lum(c0),lum(f)), d=length(c0-f), in0=smoothstep(1.,1.6,g.a), motley=smoothstep(.004,.014,v1);
    lit=mix(max(in0,smoothstep(.5*T,1.3*T,d)),smoothstep(.2,1.5,g.a),motley); keep=hair*max(in0,smoothstep(.25*T,.8*T,d))*(1.-motley);
        hair=mix(keep,hair*smoothstep(.2,1.2,g.a),motley); lit=mix(lit,in0,smoothstep(.9,1.3,length(P1-mO.xy)/S)); }
  vec2 bp=vec2(abs(P1.x-O2.x),P1.y-mO.y)/S;
  float free=(1.-smoothstep(.05,1.25,g.a))*edge*smoothstep(-.15,.40,(P1.x-O2.x)*O2.y/S)*(1.-smoothstep(-.16,.26,bp.y)*(1.-smoothstep(1.4,2.2,bp.x)));
  vec2 disp=(hC.xy+bend(q,E)-Q)*free, cu=mir(toUv(Q+disp));
  vec3 c;
  if(wave.w>.01 && crest>.02){ vec2 k=sh*.10; c=vec3(texture(cam,toUv(Q+disp-k)).r, texture(cam,cu).g, texture(cam,toUv(Q+disp+k)).b); }
      else c=texture(cam,cu).rgb;
  float moved=smoothstep(.004,.03,length(disp)/mn);
  if(moved>0.){ float there=texture(geo,cu).a, hs=smoothstep(.15,.8,there)*smoothstep(.05,.5,there-g.a)*moved; if(hs>.0){ vec3 f=behindHead(cu);
      c=mix(c,f,hs*smoothstep(.04,.14,length(c-f))); } }
  if(keep>0.) c=mix(c,c0,keep*(1.-smoothstep(.3,.9,crest)*step(.01,wave.w)));
  c=lin(c);
  vec3 ev=lin(textureLod(env,u1,3.5).rgb); vec3 alb=c/(lum(ev)*.75+lum(c)*.35+.038); alb=min(alb,vec3(1.6))*.40; alb=mix(vec3(lum(alb)),alb,.78);
  vec3 warm=vec3(1.,.47,.17); float dH=length(P1-hC.xy)/S;
  float quiet=look.z*(wave.w>.01||look.x<1.?smoothstep(-.02,.10,(length(P-wave.xy)-wave.z)/mn):1.);
  float dk=1.-(1.-hS.w*(.60+.40*exp(-r2/(hC.z*hC.z*520.)))*mix(1.,.50,face))*(1.-quiet); vec3 night=vec3(1.-dk)*mix(vec3(1),vec3(1.08,.92,1.10),dk);
  vec3 dimmed=c*night; dimmed=max(mix(vec3(lum(dimmed)),dimmed,1.+.30*dk),0.);
  float power=hS.y, back=power*.55/(1.+dH*dH*7.)*(1.-L.b*.9);
  c=dimmed+alb*warm*(power*(L.r*3.0+L.g*1.3)*lit*mix(.40,1.,face)+back)*(1.-m.x);
  for(int n=0;n<2;n++){ if(eye[n].w>.01 && power>.01 && look.w>0.){ vec2 e=P1-eye[n].xy, dr=normalize(hC.xy-eye[n].xy); float R=eye[n].z;
      vec2 k=(e-dr*R*.40)/(R*.42);
    if(dot(k,k)<1.){ vec4 h=textureLod(hole, vec2(k.x,-k.y)*.5+.5, 2.5); c+=h.rgb*.55*eye[n].w*(1.-dot(k,k))*min(power,1.); } } }
  if(puff.x>.001||abs(bl[0].w)+abs(bl[1].w)>.001){ vec2 nb=vec2(0), ex=mA.xy, ey=vec2(-ex.y,ex.x); float thin=0., halo=0.;
    for(int n=0;n<2;n++){ vec2 e=P1-bl[n].xy; float R=bl[n].z*1.10, k=dot(e,e)/(R*R), h=exp(-k); nb+=e/R*h*bl[n].w*3.4;
      vec2 a=vec2(dot(e,ex),dot(e,ey))/S; float z=dot(a*vec2(6.4,7.4),a*vec2(6.4,7.4)); thin+=exp(-z)*.42; halo+=exp(-z*.30); }
    float cover=smoothstep(1.3,1.85,g.a); vec3 nn=normalize(vec3(nb,1.)), ld=normalize(vec3(-.35,-.75,.6));
    c*=mix(1.,clamp(dot(nn,ld)/ld.z,.40,1.6),cover*.85);
    if(puff.x>.001){ vec2 e=(P1-ball.xy)/S, a=(P1-mO.xy)/S; float near=exp(-dot(e,e)*30.), lips=exp(-dot((P1-lip.xy)/S,(P1-lip.xy)/S)*60.);
      vec4 n0=textureLod(noiseT,a*.55,log2(140.8/S));
      float light=thin+near*.72+lips*.26+halo*.10*(1.+near);
      float depth=1.30-light*.86+(n0.b-.5)*.20+(n0.g-.5)*.10;
      float pores=clamp(lum(alb)*3.,.55,1.5);
      vec3 thru=exp(-vec3(.55,4.3,9.)*max(depth,.27))*smoothstep(.04,1.,light)*mix(1.,pores,.6);
      c+=(vec3(lum(alb))*1.6+alb*1.6+.16)*thru*puff.x*cover*(1.-m.x); } }
  if(m.x>.002) c=mix(c,inside(P1,m.y/m.x,night,power*L.r),m.x);
  vec2 qh=q; float vis=mix(1.-(rim0?min(hair,lit):hair),1.-face*(1.-hS.z),hS.z)*look.w, on=tB.z;
  if(on>.001){ vec2 a=tA.xy, b=vec2(-a.y,a.x), d=P1-lip.xy; float t=dot(d,a)/tA.z, tc=clamp(t,0.,1.), arc=tA.w*tA.z*6.75*tc*(1.-tc)*(1.-tc), w=dot(d,b)-arc,
      x=t-tB.x;
    float s=1.+x*mix(tB.y,1.,smoothstep(-.40,.40,x)), nar=mix(tB.w,1.,smoothstep(-.05,1.02,t)), sc=clamp(s,0.,1.);
    qh=mix(q, a*(s-1.)*tA.z+b*(w/nar), on); float in0=smoothstep(-.02,.15,t);
    float r=length(qh)/hC.z, pic=(1.-smoothstep(6.5,12.5,r))*on*in0; vis=mix(vis,in0,on)*look.w;
    if(pic>0.){ vec2 su=toUv(hC.xy+bend(qh,hC.z*12.)); vec3 pc=texture(cam,mir(su)).rgb;
        pc=mix(pc,behindHead(su),smoothstep(.05,.7,texture(geo,su).a));
      float rim=smoothstep(7.,10.,r)*(1.-smoothstep(10.,12.5,r));
          c=mix(c,lin(pc)*night*(1.+rim*.5)+vec3(1.,.5,.2)*rim*.05*(1.-smoothstep(.2,1.2,t)),pic*.92); } }
  vec2 hq=qh/hC.z, hu=vec2(hq.x,-hq.y)/32.+.5;
  vec2 hx=dFdx(hu), hy=dFdy(hu); vec3 em=vec3(0); float dark=0.; if(max(abs(hu.x-.5),abs(hu.y-.5))<.5){ vec4 h=textureGrad(hole,hu,hx,hy);
      c*=1.-h.a*vis; em=h.rgb*vis; dark=h.a; }
  vec2 bu=clamp(hu,.0,1.); float bo=1.-smoothstep(9.,19.,length(hq));
  if(bo>0.){ vec3 far=vec3(0); for(int i=0;i<4;i++) far+=textureLod(hole,bu+(vec2(i&1,i>>1)-.5)*.05,5.4-SMALL).rgb*.065;
      em+=(textureLod(hole,bu,3.6-SMALL).rgb*.14+far)*bo*vis*(1.-.7*dark); }
  if(wave.w>.01){ em+=vec3(1.,.55,.25)*crest*look.x*.10; float lit=slope*dot(normalize(P-wave.xy+.01),vec2(-.45,-.89));
      c*=1.+lit*.55*min(wave.w/(mn*.02),1.)*edge; }
  c=max(c,0.); c+=(1.-min(c,1.))*(1.-exp(-em));
  o=vec4(mix(texture(cam,uv).rgb,sqrt(c),amount),1); }
"""

    /** Искры: мягкие штрихи вдоль скорости. */
    const val SPARK_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 q; flat out vec3 col;
void main(){ vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; q=z; float l=length(a.zw)+.001; vec2 x=a.zw/l, y=vec2(-x.y,x.x);
    vec2 p=a.xy+x*z.x*(l+b.x)+y*z.y*b.x;
  col=vec3(1.,.25+.5*b.z,.04+.5*b.z*b.z)*b.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);}
"""

    const val SPARK = """in vec2 q; flat in vec3 col; out vec4 o; void main(){ float k=max(0.,1.-dot(q,q)); o=vec4(col*k*k,0); }
"""
}
