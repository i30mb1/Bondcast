package n7.bondcast.faces

/**
 * Тексты шейдеров жвачки: материал, искажение лица, кадр и плёнка на лице. Остальные — в [GumBallShaders] и [GumStringShaders]. Перенос
 * lab/faces/shader/gum.js: менять сначала там. Общие правила — в [SceneShaders].
 */
internal object GumShaders {

    fun header(isLight: Boolean): String = SceneShaders.HEADER + if (isLight) "#define LIGHT\n" else ""

    const val HASH = """vec2 h2(vec2 p){ p=fract(p*vec2(.1031,.1030)); p+=dot(p,p.yx+33.33); return fract(vec2((p.x+p.y)*p.y,(p.x*2.+p.y)*p.x)); }
"""

    /**
     * Материал: свет внутри жвачки, отражения. `lodOf` — уровень шума по его частоте на пиксель: сам видеочип после `discard` выбирает
     * его как попало. LIGHT — вид для слабых телефонов: меньше чтений.
     */
    const val COMMON = """uniform sampler2D cam, env, noiseT; uniform vec2 size, envK;
float sq(float x){ return x*x; }
float lodOf(float f){ return max(log2(f)+8.,0.); }
vec3 lin(vec3 c){ return c*c; }
vec3 envAt(vec2 u,float l){ return lin(textureLod(env, clamp(u,.01,.99), l).rgb); }
float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
const vec3 GUM=vec3(.94,.295,.435);
vec3 keyDir(vec4 k){ return normalize(vec3(k.w*.75,-.58,.62)); }
vec3 mirror(vec2 u, vec3 R, float l){ vec3 e=envAt(vec2(.5)+(vec2(R.x,-R.y)*vec2(.42,.40)+vec2(0,.06)),l);
#ifndef LIGHT
  e=e*.75+envAt(u+vec2(R.x,-R.y)*.25*envK,l+.8)*.25;
#endif
  float m=lum(e); return e*(1.+5.*m*m); }
vec3 flesh(vec2 u, vec3 n, float T, vec3 back, vec4 k, vec3 amb, float cav){
  vec3 L=keyDir(k), key=mix(vec3(lum(k.rgb)),k.rgb,.32); float nl=dot(n,L); vec3 w=vec3(.75,.38,.46), d=max((nl+w)/(1.+w),0.); d*=d;
  vec3 a=mix(vec3(lum(amb)),amb,.32)*(.95-.40*n.y), light=(a*1.15+key*d*1.10)*cav;
  vec3 deep=pow(GUM,vec3(1.+.20*min(T,2.2))), behind=envAt(u,4.5);
  float s=1.-exp(-T*1.55); vec3 tr=exp(-T*vec3(.22,1.25,.80));
  vec3 glow=GUM*(behind*.55+key*.16)*exp(-T*.9)*(1.-s*.4);
  return back*tr*(1.-s*.80)+(deep*light+glow*.8)*s; }
"""

    /**
     * Надутые щёки, губы трубочкой, раскрытый рот; для точек лица то же считает [GumWarp].
     *
     * fO: середина рта, высота лица, линия рта; fA: ось поперёк, до уголков; fJ: раскрытие, 0, высота уголков; fK: трубочка, щёки, втянуть, уголки.
     */
    const val WARP = """uniform int faces; uniform vec4 fO[4], fA[4], fJ[4], fK[4];
vec2 warp(vec2 P, out float hole){
  vec2 b=min(P,size-P)/min(size.x,size.y); float edge=smoothstep(0.,.07,min(b.x,b.y)); hole=0.; vec2 P0=P;
  for(int i=0;i<4;i++){ if(i>=faces) break;
    vec2 O=fO[i].xy; float S=fO[i].z; vec2 ex=fA[i].xy, ey=vec2(-ex.y,ex.x), d=(P-O)/S; if(dot(d,d)>.55) continue;
    vec2 q=vec2(dot(d,ex),dot(d,ey)); vec4 K=fK[i]; float out0=1.-smoothstep(.35,.55,dot(d,d));
    float wl=fA[i].z, wr=fA[i].w, w=q.x>=0.?wr:wl, c=q.x>=0.?fJ[i].w:fJ[i].z;
    for(int n=0;n<2;n++){ vec2 e=q-vec2(n==0?-wl*2.25:wr*2.25,.0); float g=exp(-dot(e,e)/.0135); q-=e*clamp(.40*K.y*g,-.3,.45); }
    q*=1.+.16*K.z*exp(-dot(q,q)/.055)*out0;
    float py=q.y-fO[i].w, g=exp(-q.x*q.x/(w*w*2.9)-py*py/.0062); q.x*=1.+.80*K.x*g*min(.72+2.*abs(py),.90); float tp=min(abs(q.x)/w,1.);
      q.y=fO[i].w+py*(1.-.26*K.x*g+1.1*K.x*g*tp*tp);
    float x=abs(q.x), t=min(x/w,1.), raise=(c-fO[i].w)*K.w*t*t*(1.-smoothstep(w,w*2.4,x)), seam=mix(fO[i].w,c,t*t)-raise, y=q.y-seam,
      a=abs(y), J=fJ[i].x, m=max(1.-(x/w)*(x/w),0.), p=J<0.?m*(2.-m):m*(1.55-.55*m);
    float up=.28*J*p*(1.-smoothstep(.02,.16,a)), dn=.72*J*p*(1.-smoothstep(.05,.30,a)), v=a-(y<0.?up:dn);
    hole=max(hole, J>0.?smoothstep(1.2,-1.2,v*S)*smoothstep(.0,.03,J)*smoothstep(0.,.15,m):0.);
    q.y=seam+sign(y)*max(v,0.)+raise*(1.-smoothstep(.02,.20,a));
    P=O+(ex*q.x+ey*q.y)*S; }
  return mix(P0,P,edge); }
"""

    /**
     * Рельеф прилипшей жвачки, один на показ. r — до рваного края в высотах лица, g — высота, b — толщина, a — пузырьки.
     * seed — откуда в шуме взят этот показ, form — размер и наклон.
     */
    const val RELIEF = """in vec2 uv; uniform sampler2D noiseT; uniform vec4 seed; uniform vec2 form; out vec4 o;
""" + HASH + """vec4 N(vec2 p){ return textureLod(noiseT,p+seed.xy,0.); }
float sq(float x){ return x*x; }
float ridge(float n,float w){ float a=abs(n-.5)*2.; return exp(-a*a/(w*w)); }
void main(){
  vec2 p0=vec2((uv.x-.5)*0.96, mix(-0.56,0.34,uv.y)), p=p0+(N(p0*.9+.13).rg-.5)*.075+(N(p0*3.1+.4).ba-.5)*.016;
  vec2 q=(p-vec2(form.y*.10,-.068))/vec2(1.16,1.0); q.y+=q.x*form.y; float r=length(q); vec2 e=q/max(r,1e-4);
  float lobe=N(e*.11+.31).r, tongue=N(e*.21+.67).g, fringe=N(e*.52+.11).b;
  float rho=form.x+.13*(lobe-.5)+.145*(tongue-.5)+.085*smoothstep(.60,.95,N(e*.33+.83).a)+.030*(fringe-.5)+.035*smoothstep(.2,.9,-e.y);
  float d=(rho-r)*.80;
  float dh=9.;
  for(int l=0;l<2;l++){ float sc=l==0?6.5:14.; vec2 g=p*sc+float(l)*7.3, c=floor(g);
    for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ vec2 i=c+vec2(x,y), a=h2(i+3.7+seed.zw), b=h2(i+19.1+seed.zw);
      float rr=max(b.x-(l==0?.74:.90),0.)*(l==0?1.25:1.3);
      if(rr<=0.) continue; vec2 v=g-(i+.2+.6*a); v*=mat2(.95,.31,-.31,.95); v.x*=mix(1.,1.7,b.y); dh=min(dh,(length(v)-rr)/sc/1.25); } }
  d=min(d,dh); vec2 ey=(vec2(abs(p0.x),p0.y)-vec2(.215,-.43)+(N(p0*.8+.77).rg-.5)*vec2(.10,.09))/vec2(1.45,.85);
    float de=length(ey)-.120-.05*(N(p0*.55+.3).a-.5)-.040*(fringe-.5)-.030*(N(p0*3.4).r-.5), hh=max(.05-abs(d-de),0.)/.05;
    d=min(d,de)-hh*hh*.0125;
    float f1=ridge(N(e*.27+r*vec2(.16,.11)+.05).g,.34)*smoothstep(.08,.22,r), f2=ridge(N(p*.62+.21).r,.22),
      f3=ridge(N(p*2.3+N(p*1.1).rg*.35+.7).b,.17), f4=ridge(N(e*.85+r*vec2(.3,.2)+.4).a,.24)*smoothstep(.09,.0,d)*smoothstep(.08,.16,r);
  float fold=max(max(f1*.8,f2*.75),f3*.16)+f4*.30;
  float taut=exp(-dot(p-vec2(0,-.235),p-vec2(0,-.235))/.0045);
  float thick=mix(.04,1.,smoothstep(.30,.80,N(p*.85+.5).g))*(1.-.65*taut);
  float rim=exp(-sq((d-.0085)/.0075));
  float body=1.-exp(-max(d,0.)/.010);
  float h=body*(.34+.20*thick)+rim*.30+fold*.42*body*(1.-.6*taut)+(N(p*3.1).r-.5)*.10*body;
  float air=0.; vec2 g=p*52., c=floor(g); for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ vec2 i=c+vec2(x,y), a=h2(i+41.+seed.zw),
    b=h2(i+77.+seed.zw); if(b.x<.80) continue; float v=length(g-(i+.2+.6*a))/(.16+.34*b.y); air=max(air,1.-smoothstep(.55,1.,v)); }
  o=vec4(d,h+air*.10*body,clamp(.62*thick+rim*.75+fold*.62,0.,1.8)*body,air); }
"""

    const val PICTURE_VERTEX = """uniform sampler2D lightT, env; uniform int slot[4]; out vec2 uv; flat out vec4 lit[4]; flat out vec3 amb;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; for(int i=0;i<4;i++) lit[i]=texelFetch(lightT,ivec2(slot[i],0),0);
  amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(p*2.-1.,0,1);}
"""

    /** Лицо с искажением, горло и мягкая тень пузыря. ball: середина, радиус, сила; oval: середина лица и полуоси. */
    const val PICTURE = COMMON + WARP + """in vec2 uv; flat in vec4 lit[4]; flat in vec3 amb; uniform vec4 ball[4], oval[4]; out vec4 o;
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; float hole; vec2 Q=warp(P,hole); vec3 c=lin(texture(cam,vec2(Q.x/size.x,1.-Q.y/size.y)).rgb);
  c=mix(c, envAt(uv,5.)*vec3(.060,.013,.012)+vec3(.0012,.0004,.0004), hole);
  for(int i=0;i<4;i++){ if(i>=faces) break; vec4 B=ball[i]; if(B.w<=0.) continue;
    vec2 v=P-B.xy-vec2(-lit[i].w*.30,.26)*B.z; float s=B.w*(1.-smoothstep(.45,1.42,length(v)/B.z)),
      a=B.w*(1.-smoothstep(.55,1.18,length(P-B.xy)/B.z));
    vec2 fv=vec2(dot(P-oval[i].xy,fA[i].xy),dot(P-oval[i].xy,vec2(-fA[i].y,fA[i].x)))/oval[i].zw; float on=1.-smoothstep(.80,1.12,length(fv));
      s*=on; a*=on;
    c*=1.-s*.60*vec3(.72,1.,.94); c*=1.-a*.22*vec3(.6,1.,.9); }
  o=vec4(sqrt(max(c,0.)),1);}
"""

    /** a: место на экране и в камере; b: место на лице, доля; c: нормаль. */
    const val SKIN_VERTEX = """
layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec3 c; uniform vec2 size; uniform vec4 cheek;
  uniform sampler2D lightT, env; uniform int slot;
out vec4 t; out vec3 n; flat out vec4 k; flat out vec3 amb, skinL, skinR; out vec2 u;
void main(){ skinL=textureLod(env,cheek.xy,3.).rgb; skinR=textureLod(env,cheek.zw,3.).rgb; skinL*=skinL; skinR*=skinR; t=b; n=c;
  k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; u=vec2(a.z/size.x,1.-a.w/size.y);
  gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);}
"""

    /**
     * Плёнка на лице: между складками просвечивает кожа. Волосы лежат поверх неё, в бороде остаются комки (`hairAt`). В конце стекает в
     * рот (`place`).
     */
    const val SKIN = COMMON + """
in vec4 t; in vec3 n; flat in vec4 k; flat in vec3 amb, skinL, skinR; in vec2 u; uniform sampler2D gumT; uniform float S, show, sl, time,
  flip, seen; out vec4 o;
vec2 place(vec2 p, out float s){
  p.x*=flip; float r=length(p); vec2 e=p/max(r,1e-4); float lag=textureLod(noiseT,e*.21+.67,0.).g,
    s2=1.-smoothstep(.10+.34*lag,.62+.38*lag,sl); s=max(s2,.02);
  p/=s; p.y-=.018*smoothstep(2.7,4.2,time)*(.3+1.4*lag);
  return vec2(p.x/0.96+.5,(p.y+0.56)/0.90); }
float hairAt(vec3 here, vec3 around, vec3 skin){
  float a=lum(here), b=lum(around)+.003, streak=smoothstep(.20,.55,abs(a-b)/b), dark=1.-smoothstep(.10,.30,b/(lum(skin)+.003));
  vec3 p=around/(around.r+around.g+around.b+.003), q=skin/(skin.r+skin.g+skin.b+.003);
  return max(streak,max(dark,smoothstep(.10,.20,length(p-q)))); }
void main(){
  vec2 gx=dFdx(t.xy), gy=dFdy(t.xy), tx, dx, dy; float s, s3; tx=place(t.xy,s); dx=place(t.xy+gx,s3)-tx; dy=place(t.xy+gy,s3)-tx;
    float melt=1.+7.*smoothstep(.12,.75,sl);
  float off=mix(.17,0.,show)-.012*exp(-(time-2.76)*9.)*step(2.76,time)+.006*smoothstep(2.7,4.2,time)+.05*smoothstep(.35,1.,sl);
  vec4 g=textureGrad(gumT,tx,dx*melt,dy*melt); float d=(g.r-off)*S*s, cov=smoothstep(-.8,.8,d);
  vec2 lo=(-dx*k.w*.75-dy*.8)*S*.010;
  float sh=(smoothstep(-.012,.010,textureGrad(gumT,tx-lo*vec2(1,1),dx,dy).r-off)*.13+smoothstep(-.010,.002,g.r-off)*.10)*(1.-smoothstep(.25,.6,sl));
  float edge=smoothstep(.04,.28,normalize(n).z)*t.z;
  if((cov+sh)*edge<.004) discard;
  vec2 st=vec2(S/420.)/size; vec3 here=lin(texture(cam,u+st).rgb)+lin(texture(cam,u-st).rgb);
#ifdef LIGHT
  here*=.5;
#else
  here=(here+lin(texture(cam,u+vec2(st.x,-st.y)).rgb)+lin(texture(cam,u-vec2(st.x,-st.y)).rgb))*.25;
#endif
  vec3 around=envAt(u,1.6), skin=mix(skinL,skinR,smoothstep(-.15,.15,t.x));
  float hair=hairAt(here,around,skin);
  float e=1.6*sqrt(melt); vec2 slope;
#ifdef LIGHT
  slope=vec2(textureGrad(gumT,tx+dx*e,dx*melt,dy*melt).g-g.g,textureGrad(gumT,tx-dy*e,dx*melt,dy*melt).g-g.g)*2.;
#else
  slope=vec2(textureGrad(gumT,tx+dx*e,dx*melt,dy*melt).g-textureGrad(gumT,tx-dx*e,dx*melt,dy*melt).g,
    textureGrad(gumT,tx-dy*e,dx*melt,dy*melt).g-textureGrad(gumT,tx+dy*e,dx*melt,dy*melt).g);
#endif
  float A=S*.0180*(1.+.3*smoothstep(0.,.6,sl)); vec2 grad=slope*A/(2.*e); grad/=1.+length(grad)*.35;
  vec3 nf=normalize(n); vec3 N=normalize(vec3(nf.xy/max(nf.z,.25)-grad,1.));
  float cav=clamp(.62+g.g*.62,.45,1.12), T=(.15+.95*g.b*g.b)*(1.+1.8*smoothstep(.1,.7,sl));
  vec3 back=lin(texture(cam,u+vec2(N.x-nf.x,-(N.y-nf.y))*.014*S/size).rgb)*(1.-.10*cav);
  float near=clamp(lum(envAt(u,3.6))/(lum(max(skinL,skinR))+.004),.12,1.25), shade=mix(1.,near,.75);
  vec3 c=flesh(gl_FragCoord.xy/size,N,T,back,vec4(k.rgb*shade,k.w),amb*shade,cav);
  c=mix(c,c*vec3(1.10,1.16,1.14),g.a*.6);
  vec3 L=keyDir(k), H=normalize(L+vec3(0,0,1)), L2=normalize(vec3(-k.w*.7+.15,-.45,.6)), H2=normalize(L2+vec3(0,0,1));
    float nh=max(dot(N,H),0.), nh2=max(dot(N,H2),0.), f=.045+.62*pow(1.-clamp(N.z,0.,1.),3.5);
  float wet=mix(.6,1.,textureLod(noiseT,tx*2.7,lodOf(2.8/S)).g);
  c+=mirror(gl_FragCoord.xy/size,reflect(vec3(0,0,-1),N),2.4)*mix(GUM,vec3(1),.30)*f*cav*mix(1.,shade,.85);
  c+=(k.rgb*(pow(nh,30.)*.12+pow(nh,190.)*1.5*wet)+mix(amb,k.rgb,.35)*pow(nh2,110.)*.5*wet)*cav*mix(1.,shade,.6);
  float beard=smoothstep(-.15,-.07,t.y)*(1.-smoothstep(.22,.34,abs(t.x))),
    clump=smoothstep(.40,.62,textureLod(noiseT,t.xy*1.7+.2,lodOf(1.7/S)).b);
  cov*=1.-hair*mix(.92,mix(.88,.42,clump),beard)*(1.-.6*smoothstep(.55,1.1,g.b)); sh*=1.-hair;
  o=vec4(sqrt(max(c,0.))*cov, cov+(1.-cov)*sh)*edge*seen; }
"""
}
