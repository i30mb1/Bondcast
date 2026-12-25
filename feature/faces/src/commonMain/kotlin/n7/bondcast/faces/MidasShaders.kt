package n7.bondcast.faces

/** Тексты шейдеров золотой маски; правила — в [SceneShaders]. Перенесены из lab/faces/shader/midas.js. */
internal object MidasShaders {

    /** `pow` от отрицательного и `smoothstep` с краями наоборот в GLSL не определены: у телефонов выходит разное. */
    const val HEADER = SceneShaders.HEADER + """float sq(float x){ return x*x; }
float fall(float a,float b,float x){ return 1.-smoothstep(a,b,x); }
"""

    /** Точка сетки на своём месте в плитке лица. */
    const val TILE_VERTEX = """layout(location=0) in vec2 t; layout(location=1) in vec3 p; layout(location=2) in vec2 c; out vec3 v; out vec2 cu;
void main(){ v=p; cu=c; gl_Position=vec4(t*2.-1.,0,1);}
"""

    /** Объём лица: место точки. */
    const val SHAPE = """in vec3 v; in vec2 cu; out vec4 o; void main(){ o=vec4(v,1); }
"""

    /** Яркость живого лица: из неё — рельеф бровей, век и морщин. */
    const val CAPTURE = """in vec3 v; in vec2 cu; uniform sampler2D cam; out vec4 o; void main(){ vec3 c=texture(cam,cu).rgb; o=vec4(dot(c,vec3(.3,.59,.11)), 0, 1, 1); }
"""

    /** Размытие с весом: пустые точки не в счёт, и форма у края не проваливается. */
    const val BLUR = """in vec2 uv; uniform sampler2D src; uniform vec2 d; out vec4 o;
void main(){ vec2 a=d*1.385, b=d*3.231; o=texture(src,uv)*.227+(texture(src,uv+a)+texture(src,uv-a))*.316+(texture(src,uv+b)+texture(src,uv-b))*.0703; }
"""

    /**
     * Толщина золота. Выход: высота, расстояние от края, полоса у волос, насколько горячее.
     *
     * side −1 — карта зеркальная; pour — куда бьёт струя и её сила; lids — насколько открыты веки; shown — лицо в кадре.
     */
    const val FILM = """const vec4 EYE=vec4(${MidasMesh.EYE_X},${MidasMesh.EYE_Y},${MidasMesh.EYE_WIDTH},${MidasMesh.EYE_HEIGHT}); in vec2 uv; uniform sampler2D flow, noiseT;
  uniform float t, phase, solid, side, shown; uniform vec3 pour; uniform vec2 lids; out vec4 o;
vec4 cubic(vec2 u){
  vec2 x=u*${MidasFlow.SIDE}.-.5, i=floor(x), f=x-i, w0=(1.-f)*(1.-f)*(1.-f)/6., w1=(4.-6.*f*f+3.*f*f*f)/6., w3=f*f*f/6., w2=1.-w0-w1-w3, a=w0+w1, b=w2+w3;
  vec2 p=(i-.5+w1/a)/${MidasFlow.SIDE}., q=(i+1.5+w3/b)/${MidasFlow.SIDE}.;
  return mix(mix(texture(flow,q),texture(flow,vec2(p.x,q.y)),a.x), mix(texture(flow,vec2(q.x,p.y)),texture(flow,p),a.x), a.y); }
float dome(float d,float w){ float k=1.-clamp(d/w,0.,1.); return w*sqrt(1.-k*k); }
float smin(float a,float b,float k){ float h=clamp(.5+.5*(b-a)/k,0.,1.); return mix(b,a,h)-k*h*(1.-h); }
void main(){
  vec2 at=vec2(.5+(uv.x-.5)*side,uv.y); vec4 f=cubic(at); vec2 e=vec2(.012,0);
  vec2 ga=vec2(cubic(at+e.xy).x-cubic(at-e.xy).x, cubic(at+e.yx).x-cubic(at-e.yx).x)/(2.*e.x*${MidasMesh.TILE});
  vec2 p=(uv-.5)*${MidasMesh.TILE}; vec2 s=p;
  vec4 n1=texture(noiseT, vec2(s.x*1.25, s.y*.55-phase*.55)), n2=texture(noiseT, vec2(s.x*2.6+.3, s.y*1.2-phase*1.25+.1)), n3=texture(noiseT, s*1.9+.6);
  float d1=(t-f.x+(texture(noiseT,s*.62+.21).g-.5)*.12*smoothstep(-.02,.16,t-f.x))*min(1./max(length(ga),.5),1.6);
  float melt=f.z+(n3.b-.5)*.03, d2=(melt-t)*1.25;
  float bead=-1.; vec2 cell=vec2(s.x,s.y)*10.5;
  if(t>3.3) for(int i=0;i<9;i++){ vec2 id=floor(cell)+vec2(i%3,i/3)-1.; vec4 h=texelFetch(noiseT,ivec2(mod(id*vec2(37.,59.)+vec2(11.,7.),256.)),0);
    h=fract(h*17.3);
    float age=t-f.z, life=.10+.55*h.z*h.z, a=clamp(age/life,0.,1.); vec2 c=(id+.2+.6*h.xy+vec2(0,a*a*.9))/10.5, q=s-c; q.y*=q.y<0.?.55:1.;
    float rb=(.005+.021*h.w*h.w)*sqrt(1.-a)*step(.42,fract(h.x*7.7+h.y*3.1))+1e-4; bead=max(bead,(rb*rb-dot(q,q))/(2.*rb)); }
  d2=smin(-d2,-bead,.012)*-1.;
  float d=smin(smin(d1,f.y,.03),d2,.03)-(1.-shown)*.55;
  float open=p.x<0.?lids.x:lids.y; vec2 q=vec2(abs(p.x)-EYE.x,p.y-EYE.y); float lens=1.;
  if(open>.01){ float hh=max(EYE.w*open*(1.+.25*q.x/EYE.z),.002), r=(EYE.z*EYE.z+hh*hh)/(2.*hh); lens=length(vec2(q.x,abs(q.y)+r-hh))-r+.006*(1.-min(open,1.));
    }
  float molten=1.-solid;
  float front=exp(-sq((d1-.045)/.035))*step(-.2,d1)*(1.-smoothstep(.12,.5,t-f.x));
  float back=exp(-sq((d2-.05)/.045))*smoothstep(3.4,3.6,t);
  float h=dome(d,.042)*(.62+.38*molten)+(.022*front+.026*back)*smoothstep(0.,.03,d);
  h+=dome(lens,.022)-.022+.007*exp(-sq((lens-.024)/.012)); d=smin(d,lens,.010);
  float wave=(n1.r-.5)*.040+(n2.g-.5)*.007; h+=wave*molten*smoothstep(0.,.05,d);
  float dp=length(p-pour.xy); h+=pour.z*smoothstep(0.,.05,d)*(.040*exp(-dp*dp/.0030)+.0042*sin(dp*80.-t*44.)*exp(-dp*9.));
  h+=(texture(noiseT,s*1.15+.37).b-.5)*.007*solid*smoothstep(0.,.05,d);
  float hot=molten*(.35+.65*clamp(front+back+.6*(n1.r-.35),0.,1.));
  o=vec4(h, d, fall(.06,.30,f.y)*fall(-.36,-.23,p.y-1.9*max(abs(p.x)-.31,0.))*(1.-.9*f.w), hot); }
"""

    /** Наклоны плёнки и рельефа. Выход: наклон вдоль и поперёк, расстояние от края, впадина. px — точка плёнки и точка яркости. */
    const val BUMP = """in vec2 uv; uniform sampler2D film, cap, pos; uniform float relief; uniform vec2 px; out vec4 o;
float R(vec2 u){ vec2 a=textureLod(cap,u,.8).rb, b=textureLod(cap,u,2.6).rb, c=textureLod(cap,u,5.2).rb;
  float x=(a.x/max(a.y,.01)*.65+b.x/max(b.y,.01)*.35-c.x/max(c.y,.01))/(c.x/max(c.y,.01)+.06); x*=smoothstep(.01,.09,abs(x)); return x/(1.+1.4*abs(x)); }
void main(){
  vec2 e=vec2(px.x,0), g=vec2(px.y*1.25,0); vec4 f=texture(film,uv);
  vec2 s=vec2(texture(film,uv+e.xy).x-texture(film,uv-e.xy).x, texture(film,uv+e.yx).x-texture(film,uv-e.yx).x)/(2.*e.x*${MidasMesh.TILE});
  s/=1.+length(s)*.30;
  vec2 r=vec2(R(uv+g.xy)-R(uv-g.xy),
    R(uv+g.yx)-R(uv-g.yx))/(2.*g.x*${MidasMesh.TILE})*.030*relief*mix(1.,.25,f.z)*mix(1.,.30,fall(-.32,-.20,(uv.y-.5)*${MidasMesh.TILE})); r/=1.+length(r)*.50;
  vec4 p=textureLod(pos,uv,1.), q=textureLod(pos,uv,3.6), m=textureLod(pos,uv,4.6);
  float c=(q.z/max(q.w,.05)-p.z/max(p.w,.05))*14.+(m.z/max(m.w,.05)-p.z/max(p.w,.05))*4.; c=clamp(c,0.,1.)*smoothstep(.02,.12,f.y);
  float dark=clamp(-R(uv)*1.6*relief-.10,0.,.85);
  o=vec4(s+r, f.y, clamp(c*.8+dark*.7,0.,1.)); }
"""

    /** Золото на экране. A: нормаль, впадина (меньше нуля — полоса у волос), вес. B: свет лица, жар, место по высоте лица, вес. */
    const val METAL_VERTEX = """layout(location=0) in vec2 t; layout(location=1) in vec3 p; uniform vec2 size; uniform vec3 C; out vec2 u;
void main(){ u=t; vec2 q=C.xy+p.xy*C.z; gl_Position=vec4(q.x/size.x*2.-1., 1.-q.y/size.y*2., -p.z*.3, 1);}
"""
    const val METAL = """in vec2 u; uniform sampler2D pos, bump, film, cap; uniform float tone; uniform vec4 ding; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
vec3 P(vec2 q){ vec4 a=textureLod(pos,q,0.), b=textureLod(pos,q,3.2); return a.xyz/max(a.w,.02)*1.6-b.xyz/max(b.w,.02)*.60; }
float tn(vec2 q,float l){ vec2 a=textureLod(cap,q,l).rb; a.x/=max(a.y,.02); return a.x*a.x; }
void main(){
  vec4 b=texture(bump,u); if(b.z<-.02) discard;
  vec4 f=texture(film,u); vec2 e=vec2(1.5/${MidasSizes.SHAPE}.,0); float k=1./(2.*e.x*${MidasMesh.TILE});
  vec3 U=(P(u+e.xy)-P(u-e.xy))*k, V=(P(u+e.yx)-P(u-e.yx))*k, n=cross(U,V); n/=max(length(n),1e-5);
  n=normalize(n-U*(b.x/max(dot(U,U),.2))-V*(b.y/max(dot(V,V),.2)));
  float w=clamp(.35+b.z*20.,0.,1.)*mix(smoothstep(-.02,.22,n.z),1.,smoothstep(.03,.09,b.z));
  float brow=fall(-.25,-.10,(u.y-.5)*${MidasMesh.TILE}); n.y-=.24*brow; n.z=max(n.z,.03); n=normalize(n);
  float lt=mix(1.,clamp(tn(u,1.5)/(tn(u,6.)*.75+tn(u,8.)*.25+.004),mix(.12,.75,brow),2.2),tone);
  float way=length((u-ding.xy)*${MidasMesh.TILE})-ding.z; lt+=4.*ding.w*(exp(-sq(way/.022))+.35*exp(-sq(way/.075)));
  A=vec4(n.xy,f.z>.0?b.w*(1.-smoothstep(0.,.25,f.z))-f.z:b.w,1)*w; B=vec4(lt,f.w,(u.y-.5)*${MidasMesh.TILE},1)*w; }
"""

    /**
     * Капля или потёк: нить от a до b с тяжёлым круглым концом, в пикселях.
     *
     * s — радиусы корня, шейки и конца, доля корня внутри маски; k — свет, жар, волны падающей струи, место по высоте лица.
     */
    const val DROP_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 s; layout(location=2) in vec4 k; uniform vec2 size; out vec2 q; flat out vec4 vs, vk; flat out vec3 ax;
void main(){ vec2 e=a.zw-a.xy; float L=max(length(e),.01); vec2 x=e/L, y=vec2(-x.y,x.x), c=vec2(gl_VertexID&1,gl_VertexID>>1); float R=max(s.x,s.z)*1.6+3.;
  q=vec2(mix(-R,L+R,c.x), mix(-R,R,c.y)); vs=s; vk=k; ax=vec3(x,L); vec2 p=a.xy+x*q.x+y*q.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);}
"""
    const val DROP = """in vec2 q; flat in vec4 vs, vk; flat in vec3 ax; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
float sd(vec2 p){ float L=ax.z, h=clamp(p.x/L,0.,1.), r=mix(vs.x,vs.y,1.-(1.-h)*(1.-h)*(1.-h)); r=max(r,.01);
  if(vk.z!=0.) r*=1.+(.13*sin(p.x/vs.y*.42-vk.z)+.09*sin(p.x/vs.y*.97-vk.z*1.7+1.))*smoothstep(1.,5.,(L-p.x)/vs.y);
  float a=length(vec2(p.x-clamp(p.x,0.,L),p.y))-r, b=length(p-vec2(L-vs.z*.6,0.))-vs.z, k=vs.z*.9, m=clamp(.5+.5*(b-a)/k,0.,1.); return mix(b,a,m)-k*m*(1.-m); }
void main(){
  float d=sd(q), R=mix(max(vs.x,vs.y),vs.z,smoothstep(.3,.8,q.x/ax.z)); if(d>R*.6+1.) discard;
  vec2 e=vec2(.75,0), g=vec2(sd(q+e.xy)-sd(q-e.xy), sd(q+e.yx)-sd(q-e.yx)); g/=max(length(g),1e-3);
  float m=clamp(1.+d/max(R,1.),0.,1.); vec2 n=g*pow(m,1.15)*.985, x=ax.xy, y=vec2(-x.y,x.x); n=x*n.x+y*n.y;
  float w=clamp(.35-d/max(R*.55,1.6),0.,1.2); w*=mix(1.,smoothstep(0.,1.,q.x/(ax.z*vs.w+.01)),step(.001,vs.w));
    if(vs.w<0.) w*=smoothstep(0.,1.,(ax.z-q.x)/-vs.w);
  A=vec4(n,0.,1)*w; B=vec4(vk.xyw,1)*w; }
"""

    /** Комната, которая отражается в золоте: по кадру камеры, с настоящим размахом света. */
    const val MIRROR_VERTEX = """uniform sampler2D env; uniform vec4 cheeks; out vec2 uv; flat out vec4 key; flat out vec3 mean;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);
  vec3 a=textureLod(env,cheeks.xy,2.5).rgb, b=textureLod(env,cheeks.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6);
  key=vec4(c*clamp(m*m*1.35+dot(mean,w)*.35+.20,.27,.72), clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)); }
"""
    const val MIRROR = """in vec2 uv; flat in vec4 key; flat in vec3 mean; uniform sampler2D env; uniform vec2 at; uniform float drift; out vec4 o;
vec3 frame(vec2 u,float l){ vec3 c=textureLod(env,clamp(u,.01,.99),l).rgb; return c*c; }
float box(vec2 p,vec2 c,vec2 h,float s){ vec2 q=abs(p-c)-h; float d=length(max(q,0.))+min(max(q.x,q.y),0.); return 1.-smoothstep(-s,s,d); }
void main(){
  vec2 p=uv*2.-1.; float r=min(dot(p,p),.999); vec3 n=vec3(p,sqrt(1.-r)), R=vec3(2.*n.z*p, 2.*n.z*n.z-1.);
  float el=asin(clamp(-R.y,-1.,1.))+drift*.3, az=atan(R.x,R.z+1e-4)+drift; vec3 W=vec3(.3,.59,.11);
  vec2 fu=vec2(.5)+vec2(R.x,-R.y)*vec2(.52,.5);
  float face=1.-smoothstep(.12,.36,length(vec2(fu.x-at.x, max(fu.y-at.y,0.))));
  vec3 c=mix(frame(fu,.6),mix(frame(vec2(.06,fu.y),3.),frame(vec2(.94,fu.y),3.),smoothstep(.25,.75,fu.x)),face*.85); float ml=dot(mean,W), l=dot(c,W);
  vec3 K=key.rgb; float unit=dot(K,W);
  c*=pow((l+.004)/(ml+.004),.8); c=mix(c,mean*l/(ml+.01),.2); c*=unit*.44/(ml*.9+unit*.25);
  float sky=smoothstep(-.02,.10,el), ground=1.-sky; vec3 skyC=mix(K,mean/max(ml,.01)*unit,.35);
  c=c*mix(.34,1.,sky)+skyC*sky*(.16+.60*exp(-sq((el-.24)/.15))+.42*smoothstep(.45,1.4,el));
  c+=K*vec3(1.,.74,.48)*ground*(.012+.11*fall(-1.0,-.45,el)*smoothstep(-1.62,-1.15,el)+.10*fall(.0,.10,abs(el+.36)));
  float me=exp(-az*az/.10-sq((el+.18)/.50)); c*=1.-.80*me;
  float roofs=.13+.07*sin(az*2.3+.8)+.05*sin(az*5.9+2.)+.035*smoothstep(-.2,.2,sin(az*13.));
    c*=1.-.70*(1.-smoothstep(roofs-.05,roofs+.05,el))*smoothstep(-.10,-.02,el);
  c+=K*vec3(1.,.76,.5)*ground*.17*smoothstep(-.1,1.,sin(el*7.5+1.3*sin(az*2.3+1.)+.4*sin(az*5.1)))*smoothstep(-1.5,-1.0,el)*(.45+.55*smoothstep(.1,.7,abs(az)));
  float side=key.w, kaz=side*.95+(side>=0.?.12:-.12);
  float lamp=box(vec2(az,el),vec2(kaz,.78),vec2(.46,.27),.04); lamp*=.55+.45*smoothstep(.5,1.05,el); float big=exp(-sq((az-kaz)/.95)-sq((el-.85)/.60));
  float strip=box(vec2(az,el),vec2(-sign(kaz)*1.50,-.05),vec2(.20,.95),.09);
  float rim=box(vec2(az,el),vec2(sign(kaz)*2.05,-.05),vec2(.24,1.05),.10);
  float wall=box(vec2(az,el),vec2(-sign(kaz)*.90,-.12),vec2(.17,.62),.15);
  float low=box(vec2(az,el),vec2(kaz*.6,-.80),vec2(.55,.16),.20);
  c+=K*(low*vec3(1.,.8,.55)*1.25+lamp*4.4+big*.55+strip*2.2+rim*1.7+wall*1.15);
  o=vec4(min(c,vec3(8.)),1); }
"""

    /** Цвет золота по нормали. P — пиксель, y вниз; lod — размытость отражений. */
    const val GOLD = """uniform sampler2D A, B, room; uniform vec2 size; uniform vec4 fO[${MidasScene.FACES}]; uniform int faces; uniform float sweep, sweepOn;
vec3 lin(vec3 c){ return c*c; }
vec3 gold(vec2 P, vec4 a, vec4 b, float lod){
  float iw=1./max(a.w,1e-3); vec2 m=a.xy*iw; float cav=clamp(a.z*iw,0.,1.); vec3 k=b.xyz*iw;
  float l2=dot(m,m); if(l2>.98){ m*=sqrt(.98/l2); l2=.98; } vec3 n=vec3(m,sqrt(1.-l2));
  vec2 c=fO[0].xy; float S=fO[0].z, best=1e9; for(int i=0;i<${MidasScene.FACES};i++){ if(i>=faces) break; float d=length(P-fO[i].xy)/fO[i].z;
    if(d<best){ best=d; c=fO[i].xy; S=fO[i].z; } }
  vec3 V=normalize(vec3((c-P)/S*.42,1.));
  vec3 R=reflect(-V,n), h=normalize(R+vec3(0,0,1.02)); vec3 e=textureLod(room,h.xy*.5+.5,lod+k.y*.6).rgb*mix(1.,min(k.x,2.2),.35),
    e2=textureLod(room,h.xy*.49+.5,4.6).rgb*(.35+.75*min(k.x,2.2)); e=e*.80+e2*.34;
  float nv=max(dot(n,V),0.), fr=pow(clamp(1.-nv,0.,1.),5.); vec3 F0=vec3(1.,.70,.27), F=mix(F0,vec3(1.,.86,.58),fr*.75);
  float occ=1.-cav; vec3 o=e*F*mix(F0*F0*vec3(.42,.30,.2),vec3(1),occ);
  o+=F0*F0*vec3(.030,.022,.016);
  float y=k.z+n.y*.045+n.x*.03; o+=F*sweepOn*(exp(-sq((y-sweep)/.042))*.8+exp(-sq((y-sweep)/.13))*.20)*occ; o+=F*max(k.x-2.2,0.);
  o+=vec3(1.,.30,.035)*k.y*(.045+.30*(1.-nv)*(1.-nv)+.14*cav);
  return o; }
"""

    /** Восьмая доля кадра: чем золото светит вокруг. */
    const val GLOW = GOLD + """in vec2 uv; uniform vec2 px; out vec4 o;
void main(){ vec4 a=vec4(0), b=vec4(0); for(int i=0;i<4;i++){ vec2 u=uv+(vec2(i&1,i>>1)-.5)*px*.5; a+=texture(A,u)*.25; b+=texture(B,u)*.25; }
  float c=smoothstep(.15,.5,a.w); if(c<=0.){ o=vec4(0); return; } o=vec4(min(gold(vec2(uv.x,1.-uv.y)*size,a,b,2.),vec3(4.)),1)*c; }
"""

    /** Кадр: камера, живые глаза в прорезях, золото, его тень и свет на коже. */
    const val PICTURE_VERTEX = """uniform sampler2D env; uniform vec4 cheeks[${MidasScene.FACES}]; uniform vec2 brow[${MidasScene.FACES}]; out vec2 uv; flat out vec3 skin[${MidasScene.FACES}];
  flat out float shade[${MidasScene.FACES}];
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);
  for(int i=0;i<${MidasScene.FACES};i++){ vec3 a=textureLod(env,cheeks[i].xy,2.5).rgb, b=textureLod(env,cheeks[i].zw,2.5).rgb;
    skin[i]=dot(a,vec3(1))>dot(b,vec3(1))?a:b; shade[i]=min(dot(skin[i],vec3(1)), 1.3*dot(textureLod(env,brow[i],1.5).rgb,vec3(1))); } }
"""
    const val PICTURE = GOLD + """in vec2 uv; flat in vec3 skin[${MidasScene.FACES}]; flat in float shade[${MidasScene.FACES}]; uniform sampler2D cam, mini, wide;
  uniform vec4 box, eyes[${MidasScene.FACES * 2}], gaze[${MidasScene.FACES}]; uniform float key; uniform vec2 shutter; out vec4 o;
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; vec4 a=texture(A,uv), b=texture(B,uv);
  float grain=fract(52.9829189*fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715))));
  if(shutter.x*shutter.x+shutter.y*shutter.y>0.) for(int i=1;i<4;i++){ vec2 k=shutter*(float(i)-grain)/3.; a+=texture(A,uv+k)+texture(A,uv-k);
    b+=texture(B,uv+k)+texture(B,uv-k); if(i==3){ a/=7.; b/=7.; } }
  float fw=fwidth(a.w), quick=length(shutter*size)/fO[0].z;
  vec2 E=P; float glow=0.;
  for(int i=0;i<${MidasScene.FACES * 2};i++){ if(i>=faces*2) break; vec4 e=eyes[i], g=gaze[i>>1]; if(e.w<=0.) continue; vec2 q=P-e.xy-g.xy;
    float k=max(0.,1.-dot(q,q)/(e.z*e.z)); k*=k; E-=(g.xy+q*g.z)*k; glow+=k*g.w; }
  vec3 raw=texture(cam,vec2(E.x/size.x,1.-E.y/size.y)).rgb, c=lin(raw); c*=1.+glow*exp(-3.*dot(c,vec3(.3,.6,.1))); float S=fO[0].z;
  vec2 bd=min(P-box.xy,box.zw-P)/S; float edge=smoothstep(0.,.18,min(bd.x,bd.y));
  float aa=clamp(fw*.9,.05,.34), cov=smoothstep(.35-aa,.35+aa,a.w); cov=mix(cov,smoothstep(.02,.50,a.w),smoothstep(.0,.012,quick));
  float zone=clamp(-a.z/max(a.w,.01),0.,1.); if(zone>0.){
    vec3 sk=skin[0]; float best=1e9, sd=shade[0]; for(int i=0;i<${MidasScene.FACES};i++){ if(i>=faces) break; float d=length(P-fO[i].xy)/fO[i].z;
    if(d<best){ best=d; sk=skin[i]; sd=shade[i]; S=fO[i].z; } }
    float ls=dot(sk,vec3(1)), lc=dot(raw,vec3(1)); vec3 q=raw/(lc+.03)-sk/(ls+.03);
    cov*=1.-smoothstep(.12,.42,zone)*smoothstep(.28,.56,length(q)*3.4*smoothstep(.34,.70,lc)+max(0.,.72-lc/sd)*1.3*smoothstep(.10,.34,sd)); }
  vec4 g=texture(mini,uv), gw=texture(wide,uv); float sh=texture(mini,uv+vec2(0,.028*S/size.y)).a, shw=texture(wide,uv+vec2(0,.05*S/size.y)).a;
  c*=1.-edge*(.50*sh+.30*shw)/(1.+.6*glow);
  float lit=dot(c,vec3(.3,.59,.11)); vec3 al=c/(key+lit*.6);
  c+=edge*al*gw.rgb*vec3(1.,.86,.55)*.60;
  if(cov>0.){ vec3 m=gold(P,a,b,.9+min(quick*40.,2.)), x=max(m-.72,0.); c=mix(c,min(m,.72)+.28*(1.-exp(-x/.42)),cov); }
  c+=edge*(g.rgb*.02+gw.rgb*.03)*smoothstep(.1,.7,gw.r)*(1.-.7*cov);
  o=vec4(sqrt(max(c,0.)),1);}
"""
}
