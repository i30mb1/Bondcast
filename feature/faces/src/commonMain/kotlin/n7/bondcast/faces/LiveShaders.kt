package n7.bondcast.faces

/**
 * Куски шейдеров для видов, где лицо остаётся живым: свет по лицам, комната для отражений, раскрытый рот. Правила текстов — в [SceneShaders].
 * Цвета в расчёте линейные; y на экране — вниз.
 */
internal object LiveShaders {

    /** Номер лица читают и вершины, и точки, а точность целых у них сама по себе разная: без второй строки программа не соберётся. */
    const val HEADER = SceneShaders.HEADER + "precision highp int;\n"

    /** `lin` — линейный цвет, `lum` — яркость, `shoulder` — мягкий потолок яркости. Квадрат — только `sq`: `pow` от отрицательного на телефоне — NaN. */
    const val COLOR = """float sq(float x){ return x*x; } vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec3 shoulder(vec3 c){ return mix(c, .62+.38*(1.-exp(-(c-.62)/.38)), step(.62,c)); }
"""

    /**
     * Свет по лицам: на лицо строка, в ней четыре точки — цвет главного света, средний цвет кадра, сторона света, кожа. Ложится на прежнее
     * значение с долей лица — меняется медленно. Рисует [drawLightRows], читают `lamp` и [LIT].
     *
     * lamp: во сколько раз свет ярче щеки, добавка, от и до.
     */
    const val LIGHT_ROWS = """uniform sampler2D env; uniform vec4 cheeks[4], share, lamp; out vec4 o;
void main(){
  int f=int(gl_FragCoord.y), i=int(gl_FragCoord.x); vec4 q=cheeks[f];
  vec3 a=textureLod(env,q.xy,2.5).rgb, b=textureLod(env,q.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6);
  vec3 r=i==0?c*clamp(m*m*lamp.x+dot(mean,w)*.35+lamp.y,lamp.z,lamp.w):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):max(a*a,b*b);
  o=vec4(r, f==0?share.x:f==1?share.y:f==2?share.z:share.w); }
"""

    /** Для вершин: свет лица номер s из [LIGHT_ROWS]. sun — куда светит лампа, z к зрителю. */
    const val LAMP = """uniform sampler2D lightT; flat out vec4 key, sun; flat out vec3 amb, skin;
void lamp(int s){
  float side=texelFetch(lightT,ivec2(2,s),0).r*2.-1.; key=vec4(texelFetch(lightT,ivec2(0,s),0).rgb,side);
  amb=texelFetch(lightT,ivec2(1,s),0).rgb; skin=texelFetch(lightT,ivec2(3,s),0).rgb; sun=vec4(normalize(vec3(side*.42,-.62,.78)),0.); }
"""

    /** После [LAMP]: какая доля света достаётся левой и правой половине лица. */
    const val SIDES = """uniform sampler2D env; uniform vec4 cheek; flat out vec2 side;
void sides(){
  vec3 w=vec3(.3,.59,.11), a=textureLod(env,cheek.xy,3.).rgb, b=textureLod(env,cheek.zw,3.).rgb;
  side=clamp(pow(vec2(dot(a*a,w),dot(b*b,w))/max(dot(skin,w),.004),vec2(.55)),.40,1.); }
"""

    /** Для точек: то, что дала [LAMP], и цвета из [COLOR]. */
    const val LIT = "flat in vec4 key, sun; flat in vec3 amb, skin;\n" + COLOR

    const val MIRROR_VERTEX = """uniform sampler2D lightT; uniform int slot; out vec2 uv; flat out vec4 key; flat out vec3 mean;
void main(){
  vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);
  key=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb, texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); mean=texelFetch(lightT,ivec2(1,slot),0).rgb; }
"""

    /** Комната, которую отражают мокрые глаза и пузыри: из кадра, но с яркостью настоящих ламп. Место в ней — половинный вектор, как у шара спереди. */
    const val MIRROR = COLOR + """in vec2 uv; flat in vec4 key; flat in vec3 mean; uniform sampler2D env; uniform vec2 at; uniform float drift; out vec4 o;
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
  c+=K*vec3(1.,.74,.48)*ground*(.012+.11*smoothstep(-.45,-1.0,el)*smoothstep(-1.62,-1.15,el)+.10*smoothstep(.10,.0,abs(el+.36)));
  float me=exp(-az*az/.10-sq((el+.18)/.50)); c*=1.-.80*me;
  float roofs=.13+.07*sin(az*2.3+.8)+.05*sin(az*5.9+2.)+.035*smoothstep(-.2,.2,sin(az*13.)); c*=1.-.82*(1.-smoothstep(roofs-.02,roofs+.02,el))*smoothstep(-.10,-.02,el);
  c+=K*vec3(1.,.76,.5)*ground*.17*smoothstep(-.1,1.,sin(el*7.5+1.3*sin(az*2.3+1.)+.4*sin(az*5.1)))*smoothstep(-1.5,-1.0,el)*(.45+.55*smoothstep(.1,.7,abs(az)));
  c*=min(1.,1.25*unit/max(dot(c,W),1e-4));
  float side=key.w, kaz=side*.95+(side>=0.?.12:-.12);
  float lamp=box(vec2(az,el),vec2(kaz,.78),vec2(.46,.27),.04); lamp*=.55+.45*smoothstep(.5,1.05,el); float big=exp(-sq((az-kaz)/.95)-sq((el-.85)/.60));
  float strip=box(vec2(az,el),vec2(-sign(kaz)*1.50,-.05),vec2(.20,.95),.09);
  float rim=box(vec2(az,el),vec2(sign(kaz)*2.05,-.05),vec2(.24,1.05),.10);
  float low=box(vec2(az,el),vec2(kaz*.6,-.80),vec2(.55,.16),.20);
  c+=K*(low*vec3(1.,.8,.55)*1.25+lamp*4.4+big*.45+strip*1.3+rim*.5);
  o=vec4(min(c,vec3(8.)),1); }
"""

    /** Голова: сетка лица с закрытыми глазами и ртом, вокруг — волосы, ниже — плечи. b: нормаль и покров, см. [HeadShape]. */
    const val HEAD_VERTEX = """layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float depth; out vec4 v; out float z;
void main(){ v=b; z=-a.z*depth; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., clamp(a.z*depth*.4,-.98,.98), 1);}
"""

    /** Нормаль, высота к зрителю над ушами в высотах лица, покров. */
    const val HEAD = """in vec4 v; in float z; out vec4 o; void main(){ vec3 n=normalize(v.xyz+vec3(0,0,1e-4)); o=vec4(n.xy, z, v.w); }
"""

    /** Просвет рта из [LipRing.throat]: раскрытие и темнота. Рисует [drawMouth]. */
    const val MOUTH_VERTEX = """layout(location=0) in vec2 a; layout(location=1) in vec2 b; uniform vec2 size; out vec2 v;
void main(){ v=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0, 1);}
"""

    const val MOUTH = """in vec2 v; out vec4 o; void main(){ o=vec4(v,0,1); }
"""

    /**
     * `jawWarp` — откуда взять точку кадра, когда рот раскрыт на mJ. Числа — из [JawWarp], кладёт их [setJaw].
     *
     * mO: середина рта, высота лица, линия губ. mA: ось лица, до левого и правого уголка. mJ: нижняя губа вниз, верхняя вверх, высота уголков.
     * mK: насколько зона шире книзу, слева и справа; остальное — на усмотрение вида.
     */
    const val JAW = SceneShaders.LIP_SHIFT + """uniform vec4 mO, mA, mJ, mK; uniform vec2 size;
vec2 toUv(vec2 p){ return vec2(p.x/size.x, 1.-p.y/size.y); }
vec2 jawWarp(vec2 p){
  vec2 O=mO.xy; float S=mO.z; vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), d=(p-O)/S;
  if(dot(d,d)<.45 && abs(mJ.x)+abs(mJ.y)>.0005){
    vec2 q=vec2(dot(d,ex),dot(d,ey)); bool right=q.x>=0.; float x=abs(q.x), w=right?mA.w:mA.z, corner=right?mJ.w:mJ.z, k=right?mK.y:mK.x, t=min(x/w,1.);
    float seam=mix(mO.w,corner,t*t), y0=q.y-seam; bool low=y0>0.; y0=abs(y0);
    vec3 z=low?vec3(k,.04,.42):vec3(1.,.02,.15); float y=y0;
    for(int n=0;n<3;n++){ vec2 m=lipShift(x,y,w,z.x,z.y,z.z)*(low?mJ.x:mJ.y); y=max(y-(y+m.x-y0)/(1.+m.y),0.); }
    q.y=low?seam+y:seam-y; p=O+(ex*q.x+ey*q.y)*S; }
  return p; }
"""

    /** `throatAt` — цвет горла в точке, мешать его с долей m.x. p — точка до [JAW], m — просвет из [MOUTH]. */
    const val THROAT = """uniform sampler2D env;
vec3 throatAt(vec2 p, vec2 m){
  float deep=m.y/max(m.x,.05); vec3 en=lin(textureLod(env,toUv(p),5.).rgb);
  vec3 t=mix(en*vec3(.16,.035,.03)+key.rgb*vec3(.05,.009,.008),vec3(.006,.002,.002),smoothstep(.0,.62,deep));
  return t*clamp(lum(lin(textureLod(env,toUv(mO.xy),3.).rgb))/max(lum(skin),.01)*1.5,.25,1.); }
"""

    /** Чужие лица: у каждого лица свои окрестности. other — место, высота, 1 — лицо есть; own — далеко ли точка от своего, в его высотах. */
    const val OTHERS = """uniform vec4 other[3];
float ownAt(vec2 p, float own){ float a=1.; for(int j=0;j<3;j++) if(other[j].w>0.) a*=mix(1.,smoothstep(.0,.10,length(p-other[j].xy)/max(other[j].z,1.)-own),other[j].w); return a; }
"""
}
