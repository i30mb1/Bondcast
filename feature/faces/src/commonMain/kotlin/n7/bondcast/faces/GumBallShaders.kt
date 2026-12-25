package n7.bondcast.faces

/** Пузырь: шар на сетке, лопнувшая стенка и клочья. Перенос lab/faces/shader/gum.js. */
internal object GumBallShaders {

    /** Точка пузыря по направлению из середины, z — вдоль оси. shape: радиус, кольцо у губ, провис, шейка. */
    const val SHAPE = """uniform vec3 M, axisX, axisY, axisZ; uniform vec4 shape, lag, jelly; uniform float S, time, tremble, lump;
vec3 at(vec3 d){
  d=normalize(d); float c=d.z, q=length(d.xy), R=shape.x, u=.5+.5*c;
  float w=.014*sin(d.x*3.1+time*2.3)*sin(d.y*2.7-time*1.9)+.010*sin(d.z*5.+time*3.1+d.x*4.);
  w+=tremble*(sin(d.x*9.+time*83.)*sin(d.y*8.-time*71.)+.6*sin(d.z*13.+time*97.));
  w+=lump*(.10*sin(d.x*3.6+1.)*sin(d.y*4.+d.z*3.+.6)+.035*sin(d.x*7.-d.y*5.+d.z*4.));
  w+=dot(d.xy,jelly.xy)*d.z*1.6+jelly.z*(d.x*d.x-d.y*d.y)+jelly.w*d.x*d.y*2.;
  vec3 p=vec3(0,0,R*.93+shape.w)+d*R*(1.+w);
  float nk=smoothstep(-.50,-1.0,c); p=mix(p, vec3(d.xy/max(q,.004)*vec2(1.25,.85)*shape.y, shape.w*.2*(1.+c)), nk*nk*(3.-2.*nk));
  vec3 g=axisX*p.x+axisY*p.y+axisZ*p.z;
  g.y+=shape.z*R*u*u; g.xy+=lag.xy*pow(u,1.3); g.z-=length(lag.xy)*.25*u*u;
  vec2 l=lag.xy/max(R,1.); float ll=dot(l,l); if(ll>1e-5){ vec2 e=l/sqrt(ll); vec2 m=g.xy-lag.xy; float al=dot(g.xy-lag.xy*u,e);
    g.xy+=e*al*min(sqrt(ll),.6)*.30*u; }
  g+=M; g.xy=M.xy+(g.xy-M.xy)/max(1.-g.z/(S*3.1),.3); return g; }
"""

    /** a: угол от макушки и угол вокруг оси. */
    const val BALL_VERTEX = """layout(location=0) in vec2 a; uniform vec2 size; uniform sampler2D lightT, env; uniform int slot;
""" + SHAPE + """out vec3 n, d; out vec4 s; flat out vec4 k; flat out vec3 amb;
void main(){
  float e=.012; vec2 b=vec2(min(a.x,3.05),a.y); float sx=sin(b.x), cx=cos(b.x), sy=sin(b.y), cy=cos(b.y); d=vec3(sx*cy,sx*sy,cx);
    vec3 p=at(d), q=at(d+vec3(cx*cy,cx*sy,-sx)*e), r=at(d+vec3(-sy,cy,0)*e);
  n=cross(q-p,r-p); n/=max(length(n),1e-6); s=vec4(p,b.x);
  k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb;
    gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);}
"""

    /** free — насколько комок может высунуться из губ: 0 — виден только между ними. spot и mouth: где рот и края губ. */
    const val BALL = GumShaders.COMMON + GumShaders.WARP + """
in vec3 n, d; in vec4 s; flat in vec4 k; flat in vec3 amb; uniform vec4 shape; uniform float S, thin, on, free, corner; uniform vec4 spot,
  mouth; uniform vec2 C; out vec4 o;
void main(){
  vec3 N=normalize(n); float R=shape.x, z=N.z, cov=smoothstep(0.,1.5,z*z*.5*R)*step(0.,z);
  vec2 u=gl_FragCoord.xy/size; float ex=.5+.5*d.z; vec2 pl=d.xy/(1.05+d.z+.35*(1.-ex)), rd=d.xy/max(length(d.xy),1e-3);
  float turn=R*max(length(d.xy),.02); vec4 n1=textureLod(noiseT,pl*.21+.37,lodOf(.21/R)),
    n2=textureLod(noiseT,pl*.52+n1.rg*.16+.11,lodOf(.55/R)); float fall=smoothstep(.95,.35,ex),
    st=textureLod(noiseT,rd*.30+pl*.03+.6,lodOf(.30/turn)).b, st2=textureLod(noiseT,rd*.75+pl*.05,lodOf(.75/turn)).r;
  float un=.40+1.35*smoothstep(.25,.85,n1.b)+.70*(n2.r-.5)+(st-.5)*1.7*fall+(st2-.5)*1.0*fall;
    un*=mix(1.,.72+.75*smoothstep(-.7,.8,d.y),thin); un=max(un,.18);
  vec2 hs=vec2(dFdx(un),-dFdy(un))*R*mix(.055,.020,thin); if(cov<=0.) discard;
  float base=mix(2.6,.150,sqrt(thin)), neck=smoothstep(.42,.06,ex);
  float T=base*un+neck*.8;
  vec2 kn=(vec2(gl_FragCoord.x,size.y-gl_FragCoord.y)-C)/(shape.y*vec2(1.7,1.15)); float kr=length(kn),
    knot=exp(-kr*kr*.9)*(.75+.5*textureLod(noiseT,kn/max(kr,.01)*.5+.2,1.).r)*smoothstep(.15,.5,thin); T+=knot*1.5;
  vec3 N0=N; hs/=1.+length(hs)*2.; N=normalize(vec3(N.xy-hs,max(N.z,.02)));
  float zz=clamp(N.z,.10,1.), path=min(T/zz,T*4.5)*mix(1.,2.,thin);
  float bend=pow(1.-zz,2.2); vec2 P=vec2(u.x,1.-u.y)*size+N.xy*R*(-.30*bend-.035)+hs*R*.10; float hole; vec2 Q=warp(P,hole),
    cu=vec2(Q.x/size.x,1.-Q.y/size.y);
  vec3 sharp=lin(texture(cam,cu).rgb), soft=envAt(cu,2.6);
    vec3 back=mix(sharp,soft,clamp(.06+.34*path+bend*.6,0.,1.))*(1.-hole*.9)*vec3(.92,.80,.84);
  float fr=1.-zz; vec3 c=flesh(u,N,path,back,k,amb,1.);
  c*=mix(vec3(1.),vec3(.80,.52,.60),smoothstep(.45,1.,fr)*thin);
#ifndef LIGHT
  vec2 g=pl*mix(9.,22.,thin), ci=floor(g); float air=0.; for(int y=0;y<2;y++) for(int x=0;x<2;x++){ vec2 i=ci+vec2(x,y);
    vec2 a=fract(sin(vec2(dot(i,vec2(127.1,311.7)),dot(i,vec2(269.5,183.3))))*43.758); if(a.x<.72) continue;
    float v=length(g-i-(a-.5)*.4)/(.07+.13*a.y); air=max(air,(1.-smoothstep(.7,1.,v))*(.45+.55*smoothstep(.2,.9,v))); }
  c=mix(c,c*1.12+GUM*lum(k.rgb)*.05,air*.55*smoothstep(.15,.45,ex));
#endif
  vec3 Rr=reflect(vec3(0,0,-1),N), Rb=vec3(-Rr.xy*.8,Rr.z); float f=.045+.62*pow(fr,3.6), gl=mix(.75,1.,thin);
  c+=mirror(u,Rr,mix(2.6,1.3,thin))*f*gl*1.25;
#ifndef LIGHT
  c+=mirror(u,Rb,2.6)*(.030+.10*fr*fr)*exp(-path*.6)*thin;
#endif
  vec3 L=keyDir(k), H=normalize(L+vec3(0,0,1)); vec3 hx=normalize(cross(vec3(0,1,0),H)), hy=cross(H,hx), Nh=normalize(mix(N,N0,.85));
    vec2 w=vec2(dot(Nh,hx),dot(Nh,hy)); w.x+=w.y*w.y*1.2; vec2 b=abs(w)-vec2(.075,.115); float box=length(max(b,0.))+min(max(b.x,b.y),0.);
  float win=1.-smoothstep(-.012,.045,box), nh=max(dot(Nh,H),0.);
  vec3 Lb=normalize(vec3(-L.xy*.95,L.z)), Hb=normalize(Lb+vec3(0,0,1)); float nb=max(dot(Nh,Hb),0.);
  c+=k.rgb*(win*mix(.45,.95,thin)*(.75+.25*n2.g)+pow(nh,22.)*.17+pow(nh,240.)*.8)+k.rgb*vec3(1.,.72,.80)*(pow(nb,70.)*.24+
    pow(nb,500.)*.7)*thin*exp(-path*.5);
  if(free<.5){ vec2 A=(vec2(u.x,1.-u.y)*size-spot.xy)/S; A=vec2(dot(A,spot.zw),dot(A,vec2(-spot.w,spot.z)));
    float side=A.x<0.?-A.x/mouth.z:A.x/mouth.w, t=side*side, up=mix(mouth.x,corner,t), low=mix(mouth.y,corner,t), gap=min(A.y-up,low-A.y);
    cov*=smoothstep(-.7,.7,(gap+free)*S); c*=mix(.42+.58*smoothstep(0.,.55,(A.y-up)/max(low-up,.002)),1.,smoothstep(.0,.12,free)); }
  o=vec4(sqrt(max(c,0.)),1.)*cov*on; }
"""

    /** Стенка после хлопка бежит от дыры и ложится на лицо. fall: легла ли; угол вокруг оси. */
    const val TEAR_VERTEX = """
layout(location=0) in vec2 a; uniform vec2 size; uniform sampler2D lightT, env; uniform int slot; uniform float burst; uniform vec3 hole0;
""" + SHAPE + """out vec3 n, d; out vec2 fall; flat out vec4 k; flat out vec3 amb;
vec3 torn(vec3 d, out float c){
  d=normalize(d); vec3 g=at(d); float far=acos(clamp(dot(d,hole0),-1.,1.)), th=acos(clamp(d.z,-1.,1.));
  float late=.5+.28*sin(d.x*5.+hole0.x*9.)*sin(d.y*4.+hole0.y*7.)+.22*sin(d.x*11.-d.y*9.+hole0.x*20.);
    c=smoothstep(.04+.30*late,.50+.42*late,burst);
  vec2 e=d.xy/max(length(d.xy),1e-3); float r=.31*pow(clamp((3.1416-th)/2.4,0.,1.2),.75); vec2 q=e*r*vec2(1.08,1.)+vec2(0,-.05);
  float h=.10*exp(-dot(q-vec2(0,-.20),q-vec2(0,-.20))/.006)-.55*q.x*q.x+(.022*sin(th*9.+d.x*6.+hole0.x*20.)+
    .016*sin(atan(d.y,d.x+1e-4)*9.+th*5.))*(1.-burst)+.02;
  vec3 land=M+(axisX*q.x+axisY*q.y+axisZ*h)*S;
  vec3 off=d-hole0*dot(d,hole0); off/=max(length(off),.05);
    vec3 push=(axisX*off.x+axisY*off.y+axisZ*off.z)*exp(-far*1.1)*shape.x*.55*sin(min(burst*2.6,1.57));
  float air=burst*(1.-c);
    push+=(axisX*d.x+axisY*d.y+axisZ*d.z)*shape.x*air*(.24*sin(d.x*7.+d.y*4.+burst*9.)*sin(d.y*6.-d.z*5.)+.10*sin(d.x*13.-d.y*10.+burst*14.));
  return mix(g+push,land,c); }
void main(){
  float e=.03, c, c2; vec2 b=vec2(min(a.x,3.05),a.y); float sx=sin(b.x), cx=cos(b.x), sy=sin(b.y), cy=cos(b.y); d=vec3(sx*cy,sx*sy,cx);
    vec3 p=torn(d,c), q=torn(d+vec3(cx*cy,cx*sy,-sx)*e,c2), r=torn(d+vec3(-sy,cy,0)*e,c2);
  n=cross(q-p,r-p); n/=max(length(n),1e-6); fall=vec2(c,b.y);
  k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb;
    gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);}
"""

    /** Рваная стенка: одна большая дыра и две поменьше, между ними нити. */
    const val TEAR = GumShaders.COMMON + """
in vec3 n, d; in vec2 fall; flat in vec4 k; flat in vec3 amb; uniform float S, burst, on; uniform vec3 hole0; out vec4 o;
void main(){
  vec3 dd=normalize(d), N=normalize(n); if(N.z<0.) N=-N; vec2 pl=d.xy/(1.4+d.z), u=gl_FragCoord.xy/size;
  vec3 h1=normalize(hole0.zxy*vec3(1.,-1.,.6)+vec3(.35,.10,.55)), h2=normalize(vec3(-hole0.y,hole0.x,.2)-vec3(.35,-.25,-.30));
  float j=(textureLod(noiseT,pl*.34+hole0.xy,1.).g-.5)*1.0+(textureLod(noiseT,pl*.95+hole0.yx,0.).r-.5)*.42, open=1.-pow(1.-burst,1.9);
  float w=min(acos(clamp(dot(dd,hole0),-1.,1.))-open*1.75, min(acos(clamp(dot(dd,h1),-1.,1.))-open*1.05+.16,
    acos(clamp(dot(dd,h2),-1.,1.))-open*.95+.22))+j*.8*min(burst*4.,1.);
  float fw=max(fwidth(w),1e-4), torn=smoothstep(-fw*.6,fw*.6,w);
  float rim=exp(-w*w/.014), nz=textureLod(noiseT,pl*.8+.3,1.).b, fold=textureLod(noiseT,vec2(fall.y*.32,d.z*.10)+hole0.yz,0.).r;
  vec2 hs=vec2(dFdx(fold+rim*.35),-dFdy(fold+rim*.35))*S*.035*(.4+burst); if(torn<=0.) discard;
  hs/=1.+length(hs)*.8; N=normalize(vec3(N.xy-hs,max(N.z,.15)));
  float T=.16+.30*burst+.45*nz*burst+rim*1.1+.35*smoothstep(.55,.9,fold)*burst, zz=clamp(N.z,.2,1.), path=min(T/zz,T*3.);
  vec3 c=flesh(u,N,path,envAt(u,3.)*vec3(.95,.72,.78),k,amb,mix(1.,.86,fold*burst)); float a=mix(.62,1.,1.-exp(-path*2.2));
  vec3 H=normalize(keyDir(k)+vec3(0,0,1)); float nh=max(dot(N,H),0.); vec3 R=reflect(vec3(0,0,-1),N);
  vec3 sheen=mirror(u,R,2.2)*(.05+.6*pow(1.-zz,3.2))+k.rgb*(pow(nh,24.)*.16+pow(nh,150.)*1.1);
  a*=1.-smoothstep(.80,1.,fall.x)*smoothstep(.62,1.,burst);
  o=vec4(sqrt(max(c+sheen,0.)),1.)*torn*on*a; }
"""

    /** a: место, радиус, размытие; b: повороты, зерно; c: след за кадр, видимость, место лица. */
    const val SHRED_VERTEX = """
layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform sampler2D lightT, env;
  out vec2 q; flat out vec4 vb, vc, k; flat out vec3 amb; flat out vec3 ax, ay, az;
mat3 rot(vec3 r){ vec3 s=sin(r), c=cos(r);
  return mat3(c.z,s.z,0,-s.z,c.z,0,0,0,1)*mat3(1,0,0,0,c.x,s.x,0,-s.x,c.x)*mat3(c.y,0,-s.y,0,1,0,s.y,0,c.y); }
void main(){
  vec2 z=vec2(gl_VertexID&1, gl_VertexID>>1)*2.-1.; mat3 m=rot(vec3(1.15*sin(b.x),1.05*sin(b.y),b.z)); if(m[2].z<0.){ m[2]=-m[2]; } ax=m[0];
    ay=m[1]; az=m[2]; float g=1.25+a.w/a.z; q=z*g; vb=vec4(a.zw,b.w,c.z); vc=c; k=texelFetch(lightT,ivec2(int(c.w),0),0);
    amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb;
  float L=length(c.xy); vec2 e=L>.1?c.xy/L:vec2(0,1); vec2 p=(m[0].xy*q.x+m[1].xy*q.y*.8)*a.z; p+=e*dot(p,e)*min(L/a.z,2.)*.5; p+=a.xy;
    gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);}
"""

    const val SHRED = GumShaders.COMMON + """in vec2 q; flat in vec4 vb, vc, k; flat in vec3 amb, ax, ay, az; out vec4 o;
float D(vec2 p, float s, float l){ vec2 w=(textureLod(noiseT,p*.050+s*.37,l).rg-.5)*1.1+(textureLod(noiseT,p*.17+s*.71,l+1.7).ba-.5)*.38;
  vec2 v=p+w; v.x+=v.y*v.y*(fract(s*7.3)-.5)*1.3; v.x*=1.+2.2*fract(s*3.7); return .60-length(v); }
void main(){
  float s=vb.z, r=vb.x, soft=(1.2+vb.y)/r, l=max(log2(.050*256./r),0.), d=D(q,s,l); float aa=max(soft*.5,fwidth(d)*.8),
    cov=smoothstep(-aa,aa,d)*vb.w; if(cov<.004) discard;
  float e=.05; vec2 g=vec2(D(q+vec2(e,0),s,l)-d,D(q+vec2(0,e),s,l)-d)/e; float rim=exp(-sq((d-.07)/.06)), l1=lodOf(.13/r),
    nz=textureLod(noiseT,q*.13+s,l1).r;
    vec2 h=vec2(textureLod(noiseT,q*.13+s+vec2(.012,0),l1).r-nz,textureLod(noiseT,q*.13+s+vec2(0,.012),l1).r-nz)*7.;
  vec2 cu=q*vec2(.55,-.25)*(fract(s*5.1)*2.-.6)-g*(.07-d)*step(d,.14)*6.-h; vec3 N=normalize(ax*cu.x+ay*cu.y+az*.9); if(N.z<0.) N.z=-N.z;
    N=normalize(N+vec3(0,0,.12));
  float T=.42+rim*.9+nz*.7; vec2 u=gl_FragCoord.xy/size; vec3 back=lin(texture(cam,u+vec2(N.x,-N.y)*r*.15/size).rgb),
    c=flesh(u,N,T/max(N.z,.35),back,k,amb,1.); vec3 H=normalize(keyDir(k)+vec3(0,0,1)); float nh=max(dot(N,H),0.);
  c+=k.rgb*(pow(nh,60.)*.7+pow(nh,14.)*.16)+mirror(u,reflect(vec3(0,0,-1),N),2.8)*(.05+.5*pow(max(1.-N.z,0.),3.));
  o=vec4(sqrt(max(c,0.)),1.)*cov; }
"""
}
