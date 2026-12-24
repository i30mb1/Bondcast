package n7.bondcast.faces

/**
 * Тексты шейдеров, GLSL ES 3.00. В самих текстах — только ASCII и без комментариев: чужие знаки ломают часть драйверов.
 *
 * Шум читаем с явным уровнем ([NOISE]). После раннего выхода и на стыке ±π у `atan` видеочип сам уровень выбирает как попало: на
 * настольных картах не видно, на телефоне по краю жидкости пошли бы искры.
 */
internal object VomitShaders {

    /** `#version` обязан стоять самым первым; числа — строкой, чтобы язык телефона не поставил запятую. */
    fun header(isLight: Boolean): String = "#version 300 es\nprecision highp float; precision highp sampler2D;\n" +
        if (isLight) "#define LIGHT\nconst float CELL=3.0;\n" else "const float CELL=2.0;\n"

    /** Производные места в шуме → уровень картинки: столько же точек шума на точку экрана. Шум 256×256, отсюда 8. */
    private const val NOISE = """uniform sampler2D noiseT;
float lodOf(vec2 dx, vec2 dy){ return .5*log2(max(max(dot(dx,dx),dot(dy,dy)),1e-12))+8.; }
float turnOf(vec2 q){ return dot(q,q)>1e-8?atan(q.y,q.x)*.159155:0.; }
"""

    /** Один треугольник больше экрана. */
    const val FULL_VERTEX = """out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);}
"""

    const val COPY = """in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);}
"""

    const val ROOM = """in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){
  vec3 s=vec3(0);
  for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb;
  o=vec4(s/16.,1); }
"""

    /** Точка на лицо: цвет главного света и сторона, с более яркой щеки. Ложится на прежнее значение — меняется медленно. */
    const val LIGHT = """uniform sampler2D env; uniform vec4 cheeks[4]; out vec4 o;
void main(){
  vec4 k=cheeks[int(gl_FragCoord.x)];
  vec3 a=textureLod(env,k.xy,2.).rgb, b=textureLod(env,k.zw,2.).rgb;
  float la=dot(a,vec3(.3,.6,.1)), lb=dot(b,vec3(.3,.6,.1)), m=max(la,lb);
  float side=clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.);
  vec3 room=textureLod(env,vec2(.5,.6),7.).rgb; room*=room;
  vec3 c=mix(room,max(a*a,b*b),.35); c/=max(max(c.r,c.g),max(c.b,.02));
  o=vec4(c*clamp(m*m*3.5+.20,.17,1.35), side); }
"""

    /** Плёнка: ползёт вниз, стягивается, сохнет. grav — направление, высыхание, сход в конце. */
    const val FILM = NOISE + """in vec2 uv; uniform sampler2D film; uniform vec4 grav[4]; uniform float dt; out vec4 o;
void main(){
  float tile=floor(uv.x*4.); vec4 k=grav[int(tile)]; vec2 g=k.xy; float dry=k.z;
  vec2 t=vec2(uv.x*4.-tile, uv.y);
  float ch=textureLod(noiseT, t*vec2(2.6,.5)+tile*.31, log2(256.*2.6/${VomitFilm.TILE}.)).r;
  float h0=texture(film, uv).r;
  vec2 v=g*(.004+.05*h0*h0)*(.2+1.6*ch) + g*.42*k.w*(.25+1.3*ch)*smoothstep(.05,.9,h0);
  vec2 q=clamp(t-v*dt, .004, .996);
  vec2 e=vec2(1./${VomitFilm.TILE * VomitScene.FACES}.,1./${VomitFilm.TILE}.);
  vec2 s=vec2((q.x+tile)/4., q.y);
  vec4 c=texture(film, s);
  vec4 b=(texture(film,s+vec2(e.x,0))+texture(film,s-vec2(e.x,0))+texture(film,s+vec2(0,e.y))+texture(film,s-vec2(0,e.y)))*.25;
  c=mix(c,b,1.-exp(-dt*18.*dry));
  float m=smoothstep(.0,.03,t.x)*(1.-smoothstep(.97,1.,t.x))*(1.-smoothstep(.97,1.,t.y));
  o=vec4(max(0.,c.r-dt*dry*(.35+c.r))*m, 0, c.b, 1); }
"""

    const val DAB_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; out vec2 q; flat out vec4 v;
void main(){ vec2 c=vec2(gl_VertexID&1, gl_VertexID>>1)*2.-1.; q=c; v=b; vec2 t=a.xy+c*a.zw; gl_Position=vec4((b.x+clamp(t.x,0.,1.))/2.-1., t.y*2.-1., 0,1);}
"""
    const val DAB = """in vec2 q; flat in vec4 v; out vec4 o;
void main(){ float d=dot(q,q); if(d>1.) discard; float k=1.-d; o=vec4(v.y*k*sqrt(k), v.y*k, v.z, 1);}
"""

    const val MASK_VERTEX = """layout(location=0) in vec2 a; layout(location=1) in vec4 b; uniform vec2 size; out vec4 v;
void main(){ v=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);}
"""
    const val MASK = """in vec4 v; out vec4 o; void main(){ o=v; }
"""

    /** Поле жидкости: отрезки с гауссовым краем складываются в сплошной цилиндр. */
    const val SEGMENT_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; layout(location=3) in vec4 d; uniform vec2 size;
out vec2 q; flat out vec4 vb, vc, vd;
void main(){
  vec2 k=vec2(gl_VertexID&1, gl_VertexID>>1), e=a.zw-a.xy; float L=length(e);
  vec2 x=L>.01?e/L:vec2(0,1), y=vec2(-x.y,x.x);
  float R=max(b.x,b.y)*2.0; q=vec2(mix(-R,L+R,k.x), mix(-R,R,k.y));
  vb=b; vc=c; vd=vec4(L,d.xyz); vec2 p=a.xy+x*q.x+y*q.y;
  gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);}
"""

    /**
     * A: F, F·радиус, F·место поперёк, F·возраст (не время: на секундах половинной точности уже мало). B: F·цвет, F·S/1000, высота комков,
     * F текущей струи.
     */
    const val SEGMENT = NOISE + """in vec2 q; flat in vec4 vb, vc, vd; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
void main(){
  float L=vd.x, F, r, v;
  if(vd.y<.5){
    float t=clamp(q.x/max(L,.01),0.,1.); r=mix(vb.x,vb.y,t); v=mix(vb.z,vb.w,t);
    F=exp(-q.y*q.y/(r*r))*(smoothstep(-1.2,1.2,q.x/r)-smoothstep(-1.2,1.2,(q.x-L)/r)); }
  else {
    r=vb.x; v=vb.z;
    if(vd.y>1.5){
      float far=length(q), n=textureLod(noiseT, vec2(turnOf(q)+vd.z, vd.z*3.7), log2(40.744*CELL/max(far,CELL))).g;
      float w=mix(1.,.55+.90*n,smoothstep(.1,1.1,far/r)), dd=dot(q,q)/(r*r*w*w); if(dd>4.) discard;
      float k=exp(-dd)*vc.z; F=k*.8;
      A=vec4(F, F*r*.5, 0, 0); B=vec4(F*vc.y, F*vc.w*.001, k*(1.-.55*dd)*(1.-smoothstep(2.6,4.,dd))*r/vc.w, 0); return; }
    F=exp(-dot(q,q)/(r*r)); }
  F*=vc.z; if(F<.004) discard;
  float w=F*vd.w;
  A=vec4(F, F*r, w*(vc.x-(vd.y<.5?clamp(q.y/r,-1.6,1.6)*.15:0.)), w*v); B=vec4(F*vc.y, F*vc.w*.001, 0., w);}
"""

    const val SKIN_VERTEX = """layout(location=0) in vec2 a; layout(location=1) in vec3 b; uniform vec2 size; out vec3 t;
void main(){ t=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);}
"""

    /** Плёнка ложится в то же поле. Сходит сначала у губы, потом у подбородка; толстые потёки держатся дольше. shown — см. [VomitFace.shown]. */
    const val SKIN = NOISE + """in vec3 t; uniform sampler2D film; uniform float tile, S, drain, shown; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
vec2 gx, gy;
vec4 noiseAt(vec2 k, float shift){ return textureLod(noiseT, t.xy*k+tile*shift, lodOf(gx*k,gy*k)); }
void main(){
  gx=dFdx(t.xy); gy=dFdy(t.xy);
  if(t.x<0.||t.x>1.||t.y<0.||t.y>1.) discard;
  vec4 f=texture(film, vec2((tile+clamp(t.x,.01,.99))/4., t.y));
  float n=noiseAt(vec2(1.5,.62),.37).r*.6+noiseAt(vec2(4.1,1.9),.21).g*.4;
  float low=clamp((t.y-.22)/.32,0.,1.), h=max(f.r-max(drain*2.35-low*.80,0.)*(.62+.62*n),0.);
  float F=max(h-(n-.30)*1.05*(1.-smoothstep(.45,.95,h)),0.)*1.3*smoothstep(.0,.6,t.z)*shown; if(F<.004) discard;
  float w=noiseAt(vec2(3.3,1.9),.43).b*.5+noiseAt(vec2(5.7,3.4),.13).a*.5;
  A=vec4(F, F*S*(.0055+.0075*h)*(.10+1.9*w)*(1.-.35*drain), 0, 0); B=vec4(F*f.b, F*S*.001, 0, 0);}
"""

    /**
     * Поверхность: высота в пикселях/20 (снаружи отрицательная — отсюда ровный край), S/1000, цвет, 1 — струя или 0 — плёнка и нитки.
     *
     * У пены место в шуме сдвигает другой шум; его производную не посчитать, поэтому прямая увеличена втрое — примерно столько он и добавляет.
     */
    const val SURFACE = NOISE + """in vec2 uv; uniform sampler2D A, B, mask; uniform vec2 px; uniform float S0, stripe, time; out vec4 o;
vec2 gx, gy;
vec4 noiseAt(vec2 p, vec2 k){ return textureLod(noiseT, p, lodOf(gx*k,gy*k)); }
vec2 flowAt(vec2 p){ return texture(A,p).zw/max(texture(B,p).w,1e-4); }
void main(){
  vec4 a=texture(A,uv), b=texture(B,uv); vec2 fl=a.zw/max(b.w,1e-4); gx=dFdx(fl); gy=dFdy(fl);
  if(a.x<.02){ o=vec4(-.2,S0*.001,.5,0); return; }
#ifdef LIGHT
  vec2 fw=(abs(gx)+abs(gy))*4.; float occ=texture(mask,uv).r;
#else
  vec2 h2=px*2., fw=abs(flowAt(uv+vec2(h2.x,0))-flowAt(uv-vec2(h2.x,0)))+abs(flowAt(uv+vec2(0,h2.y))-flowAt(uv-vec2(0,h2.y)));
  float occ=0.; for(int i=0;i<4;i++) occ+=texture(mask, uv+(vec2(i&1,i>>1)-.5)*px*2.6).r*.25;
#endif
  float F=a.x*(1.-occ), r=a.y/a.x, wb=smoothstep(.01,.10,b.w/a.x), S=max(b.y/a.x*1000.,1.), col=b.x/a.x, age=fl.y;
  fw*=2./CELL*S/2600.; vec2 fc=vec2(fl.x, time-fl.y);
  float k1=wb*(1.-smoothstep(.05,.13,fw.x))*(1.-smoothstep(.006,.018,fw.y)), k3=wb*(1.-smoothstep(.022,.06,fw.x));
  vec4 t1=noiseAt(vec2(fc.x*.24, fc.y*1.55), vec2(.24,1.55)); float n1=mix(.5,t1.r,k1), a1=2.*n1-1., fold=sqrt(a1*a1+.03);
#ifdef LIGHT
  float n2=.5, k2=0., fold2=.34, tear=noiseAt(vec2(fc.x*.34+.7, fc.y*1.5), vec2(.34,1.5)).b;
#else
  vec4 t2=noiseAt(vec2(fc.x*.50+.3, fc.y*3.3), vec2(.50,3.3));
  float k2=wb*(1.-smoothstep(.03,.08,fw.x))*(1.-smoothstep(.0014,.0046,fw.y)), n2=mix(.5,t2.g,k2), a2=2.*n2-1., fold2=sqrt(a2*a2+.04);
  float tear=noiseAt(vec2(fc.x*.34+.7, fc.y*1.5), vec2(.34,1.5)).b*.65+noiseAt(vec2(fc.x*.8+.1, fc.y*2.9), vec2(.8,2.9)).r*.35;
#endif
  float torn=max(smoothstep(.30,.72,age),(1.-smoothstep(.55,1.7,F))*smoothstep(.10,.30,age)*.6)*mix(.3,1.,smoothstep(.25,.75,abs(fc.x)));
  F*=mix(1., clamp((tear-.24-.30*smoothstep(.36,.78,age))*3.2,.01,1.3), torn*max(k1,k3)*.92);
  float q=log(max(F,1e-4)/.30)+wb*(1.0*(fold-.34)+.5*(fold2-.34)), rr=min(r,S*.034), d=q*rr/2.2, Rs=min(r,S*.022);
  float H=d>0. ? Rs*(1.-exp(-2.2*d/Rs)) : 2.2*d;
  float body=smoothstep(.1,1.0,q)*smoothstep(.006,.020,r/S)*smoothstep(2.*CELL,4.5*CELL,r)*wb;
  float relief=S*body*(.074*(fold-.34)+.034*(fold2-.34)*k2) + S*.008*body*min(max(q,0.),2.6), lump=b.z*wb*S*.40;
  H*=1.-.8*occ; if(d>0.) H=max(H+relief+lump*smoothstep(0.,.7,q), H*.5);
  float streak=smoothstep(.50,.72,noiseAt(vec2(fc.x*.17+.53, fc.y*.40), vec2(.17,.40)).a)*wb;
  float c0=clamp(.24+(fold-.34)*.45+(n2-.5)*.25+(col-.5)*.45,0.,.6), c1=clamp(mix(col,.5+.5*fc.x*.95,wb)+(n1-.5)*.16,0.,1.);
  c0=mix(c0,.66+(n1-.5)*.4,streak*.85);
#ifndef LIGHT
  c0=mix(c0,.96,smoothstep(.62,.90,noiseAt(vec2(fc.x*.36+.2+(t2.a-.5)*.10, fc.y*.9+(t2.r-.5)*.16), vec2(1.1,2.7)).g+(t2.b-.5)*.55)*k1*.6);
#endif
  o=vec4(clamp(H,-4.,80.)*.05, S*.001, mix(c0,c1,stripe), wb);}
"""

    /** Верхняя граница не меняет картинку (высота не больше 4), а сломанную точку не даёт размазать в чёрный квадрат. */
    const val BLUR = """in vec2 uv; uniform sampler2D src; uniform vec2 d; out vec4 o;
float at(vec2 p){ return clamp(texture(src,p).x,0.,8.); }
void main(){ vec2 a=d*1.385, b=d*3.231; o=vec4(at(uv)*.227+(at(uv+a)+at(uv-a))*.316+(at(uv+b)+at(uv-b))*.0703);}
"""

    /**
     * Свет и цвет жидкости. envK — короткая сторона кадра к его размерам: отражение и преломление одной длины при любой форме кадра.
     * n — нормаль (y вниз, z к зрителю), T — толщина к высоте лица, back — что позади, k — цвет и сторона света.
     */
    private const val SHADE = """
uniform sampler2D cam, env; uniform vec2 size, envK; uniform vec3 ramp[6], absorbK; uniform float tintK; flat in vec3 amb;
vec3 lin(vec3 c){ return c*c; } vec3 envAt(vec2 u,float l){ return lin(textureLod(env, clamp(u,.01,.99), l).rgb); } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec3 rampAt(float c){ float x=clamp(c,0.,1.)*4.999; int i=int(x); return mix(ramp[i],ramp[i+1<6?i+1:5],fract(x)); }
vec3 liquid(vec2 u, vec3 n, float T, float col, float cav, vec3 back, vec4 k, float gloss){
  vec3 L=normalize(vec3(k.w*.75,-.55,.58)), L2=normalize(vec3(-k.w*.7+.12,-.40,.62)), key=k.rgb; vec2 dir=vec2(n.x,-n.y);
  vec3 al=rampAt(col), filt=mix(absorbK, (1.05-al/max(max(al.r,al.g),al.b))*2.6, tintK);
  float dif=dot(n,L)*.68+.32; dif=.5*(dif+.24+sqrt((dif-.24)*(dif-.24)+.02));
  vec3 ambient=mix(amb,envAt(u+dir*vec2(.21333,.12)*envK,4.),.45); ambient=mix(vec3(lum(ambient)),ambient,.28)*(.78-.36*n.y);
  vec3 light=(ambient*1.05+mix(vec3(lum(key)),key,.24)*dif*1.36)*cav*.95;
  vec3 tr=exp(-filt*T*170.); float mur=1.-exp(-(T/.0085)*(T/.0085));
  vec3 body=al*light+al*mix(vec3(lum(key)),key,.2)*.16*exp(-T*55.)*cav;
  vec3 c=mix(back*tr+al*light*.40*(1.-tr), body, mur);
  float gate=smoothstep(.0004,.0036,T)*cav*gloss; vec3 R=reflect(vec3(0,0,-1),n);
  vec3 er=envAt(u+(vec2(R.x,-R.y)*vec2(.49778,.42)+vec2(0,.08))*envK,2.5);
#ifndef LIGHT
  er=mix(er,envAt(u,4.5),.35);
#endif
  float fr=.03+.97*pow(1.-clamp(n.z,0.,1.),4.); c=mix(c, er*1.2, min(fr*.8,.55)*gate);
  float nh=max(dot(n,normalize(L+vec3(0,0,1))),0.), nh2=max(dot(n,normalize(L2+vec3(0,0,1))),0.);
  c+=(key*(pow(nh,190.)*2.6+pow(nh,34.)*.20)+mix(amb,key,.3)*pow(nh2,90.)*.55)*gate;
  return c; }
"""

    /**
     * Опущенная челюсть и надутые щёки; прямая версия для точек — [VomitFace.place], профиль обязан совпадать.
     * fO: середина рта, S, линия рта. fA: ось поперёк, рот влево, вправо. fJ: челюсть, щёки, уголки слева и справа.
     * fK: расширение под уголками слева и справа, низ губы.
     *
     * Длина цикла по лицам — число, а не uniform: иначе Adreno 825 местами считает мусор, и по кадру мелькают квадратики 8×8.
     */
    private const val WARP = """
uniform int faces; uniform vec4 fO[4], fA[4], fJ[4], fK[4];
vec2 lipShift(float x, float y, float w, float k, float a, float b){
  float W=w+y*k, g=x/W, e=max(0.,1.-g*g), t=clamp((y-a)/(b-a),0.,1.);
  float p=e*e*(3.-2.*e), dp=6.*e*(1.-e)*2.*g*g*k/W, f=1.-t*t*(3.-2.*t), df=-6.*t*(1.-t)/(b-a);
  return vec2(p*f, dp*f+p*df); }
vec2 warp(vec2 P){
  for(int i=0;i<4;i++){ if(i>=faces) break;
    vec2 O=fO[i].xy; float S=fO[i].z; vec2 ex=fA[i].xy, ey=vec2(-ex.y,ex.x), d=(P-O)/S; if(dot(d,d)>.6) continue;
    vec2 q=vec2(dot(d,ex),dot(d,ey)); bool right=q.x>=0.; float x=abs(q.x), J=fJ[i].x;
    float w=right?fA[i].w:fA[i].z, corner=right?fJ[i].w:fJ[i].z, k=right?fK[i].y:fK[i].x, t=min(x/w,1.);
    float seam=mix(fO[i].w,corner,t*t), y0=q.y-seam; bool low=y0>0.; y0=abs(y0);
    vec4 z=low?vec4(k,.04,.42,1.):vec4(1.,.02,.15,.28); float y=y0;
    for(int n=0;n<3;n++){ vec2 m=lipShift(x,y,w,z.x,z.y,z.z)*J*z.w; y=max(y-(y+m.x-y0)/(1.+m.y),0.); }
    vec2 s=vec2(q.x, low?seam+y:seam-y);
    float p=fJ[i].y; if(p>.001) for(int n=0;n<2;n++){ vec2 c=vec2(n==0?-.19:.19,.02), e=s-c; float g=exp(-dot(e,e)/.012); s=c+e*(1.-.30*p*g); }
    P=O+(ex*s.x+ey*s.y)*S; }
  return P; }
"""

    const val PICTURE_VERTEX = """uniform sampler2D lightT, env; uniform int slot[4]; out vec2 uv; flat out vec4 lit[4]; flat out vec3 amb;
void main(){
  vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p;
  for(int i=0;i<4;i++) lit[i]=texelFetch(lightT,ivec2(slot[i],0),0);
  amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(p*2.-1.,0,1);}
"""

    /** Кадр с лицом: искажение, бледность, горло, тень от жидкости, сама жидкость. */
    const val PICTURE = SHADE + WARP + """in vec2 uv; flat in vec4 lit[4]; uniform sampler2D surf, mask, blurT; uniform vec2 px, mini; uniform float amount, depths, wet; out vec4 o;
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size, Q=warp(P), cu=vec2(Q.x/size.x,1.-Q.y/size.y);
#ifdef LIGHT
  vec4 m=texture(mask,uv);
#else
  vec4 m=vec4(0); for(int i=0;i<4;i++) m+=texture(mask, uv+(vec2(i&1,i>>1)-.5)*px*1.3)*.25;
#endif
  vec4 k=vec4(0); float ws=0., near=0., SS=0., inside=0.;
  for(int i=0;i<4;i++){ if(i>=faces) break;
    vec2 v=P-fO[i].xy; float S=fO[i].z, d=length(v)/S, w=1./(.02+d*d*d*d);
    k+=lit[i]*w; ws+=w; SS+=S*w; near=max(near,1.-smoothstep(.40,.95,d));
    inside+=w*(1.-smoothstep(-.07,.03,dot(v,vec2(-fA[i].y,fA[i].x))/S-fK[i].z)); }
  ws=max(ws,1e-4); k/=ws; SS/=ws; inside/=ws;
  vec3 c=lin(texture(cam,cu).rgb);
  float l=lum(c); c=mix(c, mix(vec3(l),c,.60)*vec3(.97,1.04,.90), m.b*.55);
  float depth=m.a/max(m.g,.05), hole=clamp(m.g,0.,1.);
  vec3 throat=envAt(uv,5.)*mix(vec3(.045,.011,.008),vec3(.006,.003,.002),smoothstep(.05,.65,depth)); c=mix(c,throat,hole);
  float b0=texture(blurT,uv).x, b1=texture(blurT, uv+vec2(k.w*.028444,.034)*envK*SS/min(size.x,size.y)).x, hs=20./SS;
  vec3 dark=1.-.62*near*(1.-exp(-b1*hs*22.))*amount*vec3(.92,1.,1.05); c*=dark;
  vec4 s=texture(surf,uv); float Hp=s.x*20., edge=.5*CELL;
  if(Hp>-1.7*edge){
    vec2 e=px*1.5; float S=max(s.y*1000.,1.), x0=texture(surf,uv-vec2(e.x,0)).x, x1=texture(surf,uv+vec2(e.x,0)).x, y0=texture(surf,uv+vec2(0,e.y)).x, y1=texture(surf,uv-vec2(0,e.y)).x;
    float cov=smoothstep(-1.7*edge,2.1*edge,Hp)*amount, T=max((s.x*2.+x0+x1+y0+y1)/6.*20.,0.)/S;
#ifdef LIGHT
    vec2 mg=vec2(texture(blurT,uv+vec2(mini.x,0)).x-b0, texture(blurT,uv-vec2(0,mini.y)).x-b0)*2.*20./(2.*${VomitSizes.BLUR}.);
#else
    vec2 mg=vec2(texture(blurT,uv+vec2(mini.x,0)).x-texture(blurT,uv-vec2(mini.x,0)).x, texture(blurT,uv-vec2(0,mini.y)).x-texture(blurT,uv+vec2(0,mini.y)).x)*20./(2.*${VomitSizes.BLUR}.);
#endif
    vec2 g=vec2(x1-x0,y1-y0)*20./(2.*e.x*size.x)*.95+mg*1.8; g/=1.+length(g)*.16; vec3 n=normalize(vec3(-g,1.));
    float cav=clamp(1.04-(b0-s.x)*hs*17.,.5,1.12); cav=max(cav*(1.-.40*clamp((b1-b0)*hs*26.,0.,1.)),.74);
    cav*=mix(1.,.07,smoothstep(.10,.80,depth)*clamp(m.g*1.3,0.,1.)*mix(.45,1.,s.w)); cav*=1.-depths*(.45+.42*inside);
    vec2 ru=cu+vec2(n.x,-n.y)*envK*1.77778*min(T*1.3,.022); vec3 back=lin(texture(cam,ru).rgb)*dark; back=mix(back,throat,hole*.9);
    c=mix(c,liquid(uv,n,T,s.z,cav,back,k,mix(wet,1.,s.w)),cov); }
  o=vec4(sqrt(max(c,0.)),1);}
"""

    const val DROP_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform sampler2D lightT, env;
out vec2 q, u; flat out vec4 vb, vc, k; flat out vec2 ax; flat out vec3 amb;
void main(){
  vec2 z=vec2(gl_VertexID&1, gl_VertexID>>1)*2.-1.; float L=length(a.zw); q=z*(1.12+1.2/b.x);
  vec2 x=L>.01?a.zw/L:vec2(0,1), y=vec2(-x.y,x.x); ax=x; vb=vec4(b.xyz,L); vc=c; k=texelFetch(lightT,ivec2(int(c.z),0),0);
  amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb;
  vec2 p=a.xy+x*q.x*(b.x+L)+y*q.y*b.x; u=vec2(p.x/size.x,1.-p.y/size.y); gl_Position=vec4(u*2.-1.,0,1);}
"""

    /** Капли и еда в полном разрешении. */
    const val DROP = NOISE + SHADE + """in vec2 q, u; flat in vec4 vb, vc, k; flat in vec2 ax; uniform sampler2D surf; uniform vec3 chunkC[3]; out vec4 o;
vec4 rim(float turn, float shift, float layer){ return textureLod(noiseT, vec2(turnOf(q)*turn+shift, vc.x*layer), log2(40.744*turn/max(length(q)*vb.x,1.))); }
vec4 grain(vec2 p, float k){ return textureLod(noiseT, p, log2(256.*k/vb.x)); }
void main(){
  float r=vb.x, S=vb.y; vec2 y=vec2(-ax.y,ax.x);
  if(vc.w>.5){
    float w=.78+.60*(rim(.5,vc.x,3.).g-.5)+.20*(rim(1.3,vc.x*2.,5.).b-.5), d=length(q*vec2(1.,1.28))/w, e=.9/r;
    float cov=(1.-smoothstep(1.-e,1.+e,d))*vc.y; if(cov<=0.) discard;
    vec2 nu=q*.10+vc.x*7.; float st=.012;
    vec2 bump=vec2(grain(nu+vec2(st,0),.10).r-grain(nu-vec2(st,0),.10).r,grain(nu+vec2(0,st),.10).r-grain(nu-vec2(0,st),.10).r);
    vec2 g=q*(.35+.9*smoothstep(.45,1.,d))-bump*2.2; vec3 n=normalize(vec3(ax*g.x+y*g.y,.85)), L=normalize(vec3(k.w*.75,-.55,.58)), key=k.rgb;
    float slime=smoothstep(.50,.56,grain(q*.055+vc.x*3.+.4,.055).b+q.y*.10); vec3 al=chunkC[int(vc.w+.5)-1]*(.80+.45*grain(nu*2.3,.23).g);
    vec3 c=al*(mix(vec3(lum(amb)),amb,.4)*1.1+mix(vec3(lum(key)),key,.25)*clamp(dot(n,L)*.85+.15,0.,1.)*1.5); c*=1.-.62*smoothstep(1.-3.2*e,1.-e*.6,d);
    c+=key*(pow(max(dot(n,normalize(L+vec3(0,0,1))),0.),60.)*.9); o=vec4(sqrt(max(c,0.)),cov*(1.-slime)); return; }
  float a=vc.y*(1.-smoothstep(-.02,.10,texture(surf,u).x)); if(a<.01) discard;
  float w=mix(1.,.72+.5*rim(1.,vc.x,3.).g,.8), d=length(q)/sqrt(w)*(1.+.22*q.x*smoothstep(0.,2.,vb.w/r));
  float e=.9/r+.22*min(vb.w/r*.3,1.), cov=1.-smoothstep(1.-e,1.+e*.6,d); if(cov<=0.) discard;
  d=min(d,1.); float z=sqrt(max(0.,1.-d*d)); vec3 n=normalize(vec3(ax*q.x+y*q.y, z+.2));
  float T=r*z*1.1/S; vec2 ru=u-vec2(n.x,-n.y)*r*1.2/size; vec3 back=lin(texture(cam,ru).rgb), c=liquid(u,n,T+.005,vb.z,1.,back,k,1.);
  o=vec4(sqrt(max(c,0.)),cov*a); }
"""
}
