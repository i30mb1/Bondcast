package n7.bondcast.faces

/** Дым, огонь, кольцо и искры злости; тексты — из lab/faces/shader/rage.js. */
internal object RageSmokeShaders {

    /**
     * Клуб из [RagePuffs.stream]: два возраста одного облачка из готовых картинок, свет лампы, огня и красного лица.
     *
     * a: место, высота к зрителю, непрозрачность. b: две полуоси. c: возраст, облачко, тень от соседей, жар. d: белизна, случайное, рваность.
     * fire и blush: место, высота, сила. rough: во сколько раз картинка мельче кадра.
     */
    const val SMOKE_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; layout(location=3) in vec4 d;
uniform vec2 size; uniform sampler2D env, lightT; uniform vec4 fire, blush; uniform float S, rough; uniform int slot;
out vec2 u0, u1, un, suv; out float z; flat out float mixA, al, heat, erode, lod; flat out vec3 alb, key, kdir, amb, back, hot, hdir, red, rdir;
vec3 turn(vec3 L,vec2 u,vec2 v){ return vec3(dot(L.xy,u),dot(L.xy,v),L.z); }
void main(){
  vec2 q=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1., p=a.xy+b.xy*q.x+b.zw*q.y; suv=vec2(p.x/size.x,1.-p.y/size.y); gl_Position=vec4(suv*2.-1.,0,1); z=a.z;
  float f=clamp(c.x,0.,1.)*14.999, i=floor(f), s=c.y*16.; mixA=f-i; vec2 e=q*.5+.5; float n0=s+i, n1=n0+1.; u0=(vec2(mod(n0,8.),floor(n0/8.))+e)*.125; u1=(vec2(mod(n1,8.),floor(n1/8.))+e)*.125;
  un=q*.17+vec2(d.y,d.y*.37); lod=log2(43.52*rough/max(min(length(b.xy),length(b.zw)),1.)); al=a.w; heat=c.w; erode=d.z; alb=vec3(d.x);
  vec2 u=normalize(b.xy), v=normalize(b.zw);
  vec4 lampK=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb,texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); key=mix(vec3(dot(lampK.rgb,vec3(.3,.59,.11))),lampK.rgb,.6)*c.z*1.45; kdir=turn(normalize(vec3(lampK.w*.75,-.62,.55)),u,v);
  vec2 cu=vec2(a.x/size.x,1.-a.y/size.y); vec3 m=textureLod(env,vec2(.5,.62),7.).rgb, n=textureLod(env,clamp(cu,.03,.97),4.5).rgb; amb=m*m*(.55+.45*c.z); back=n*n;
  vec3 F=vec3(fire.xy-a.xy,(fire.z-a.z)*S)/S; float l=length(F); hdir=turn(F/max(l,.01),u,v); hot=vec3(1.,.36,.08)*fire.w/(.06+l*l);
  vec3 R=vec3(blush.xy-a.xy,(blush.z-a.z)*S)/S; l=length(R); rdir=turn(R/max(l,.01),u,v); red=vec3(1.,.10,.05)*blush.w/(.12+l*l); }
"""

    const val SMOKE = """in vec2 u0, u1, un, suv; in float z; flat in float mixA, al, heat, erode, lod; flat in vec3 alb, key, kdir, amb, back, hot, hdir, red, rdir; uniform sampler2D puffA, puffB, noiseT, geo; out vec4 o;
float six(vec4 A,vec4 B,vec3 L){ vec3 k=L*L; return k.x*(L.x>0.?A.x:A.y)+k.y*(L.y>0.?A.z:A.w)+k.z*(L.z>0.?B.x:B.y); }
vec3 blackbody(float t){ return vec3(1.,.20,.018)*t*t*1.15+vec3(1.,.50,.09)*pow(t,5.)*1.15+vec3(1.,.80,.40)*pow(t,12.)*.7; }
void main(){
  vec4 A0=texture(puffA,u0), A1=texture(puffA,u1), B0=texture(puffB,u0), B1=texture(puffB,u1), A=mix(A0,A1,mixA), B=mix(B0,B1,mixA); if(B.z<.004) discard;
  float n=textureLod(noiseT,un,max(lod,0.)).r*.6+textureLod(noiseT,un*2.7,max(lod+1.43,0.)).g*.4, k=smoothstep(0.,.55+.75*erode,B.z*(1.+erode)+ (n-1.)*erode*1.45+.02); k*=al;
  vec4 g=textureLod(geo,suv,0.); k*=mix(1.,smoothstep(-.11,.07,z-g.z),smoothstep(.3,1.3,g.a));
  vec3 c=alb*(key*six(A,B,kdir)*1.25 + amb*(A.x+A.y+A.z*2.+A.w*.6+B.x*1.4)*.17 + back*B.y*.55 + hot*six(A,B,hdir) + red*six(A,B,rdir));
  if(heat>0.){ float t=clamp((B.w/max(B.z,.02)-.12+(n-.5)*.5)*heat,0.,1.3); c=c*(1.-.85*min(heat,1.))+blackbody(t)*B.z*1.35; }
  o=vec4(c,B.z)*k; }
"""

    /** Тень клуба на том, что за ним, и его жар. */
    const val SHADE_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; layout(location=3) in vec4 d; uniform vec2 size; uniform vec3 lamp; uniform float S; out vec2 q; flat out vec2 k;
void main(){ q=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; float h=clamp(a.z-.12,.03,.55); vec2 p=a.xy-lamp.xy/lamp.z*h*S*.8+(b.xy*q.x+b.zw*q.y)*1.15; k=vec2(a.w*.55*smoothstep(-.4,.1,a.z)/(1.+h*1.2),a.w); gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); }
"""

    const val SHADE = """in vec2 q; flat in vec2 k; out vec4 o; void main(){ float r=dot(q,q), g=max(exp(-r*3.2)-.041,0.); o=vec4(g*k.y,0,0,g*k.x); }
"""

    /** Усталое кольцо: a — место, точек в высоте лица, номер лица; b — радиус, толщина, наклон, качение; c — непрозрачность, распад. */
    const val RING_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform sampler2D lightT, env; out vec2 X; flat out vec4 form, lampK; flat out vec3 amb; flat out vec2 fade;
void main(){ vec2 z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; form=b; fade=c.xy; X=z*(b.x+b.y*2.1); vec2 p=a.xy+X*a.z; int slot=int(a.w+.5); lampK=vec4(texelFetch(lightT,ivec2(0,slot),0).rgb,texelFetch(lightT,ivec2(2,slot),0).r*2.-1.); amb=textureLod(env,vec2(.5,.62),7.).rgb; amb*=amb; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); }
"""

    /** Бублик из дыма, луч идёт сквозь него шагами. */
    const val RING = """in vec2 X; flat in vec4 form, lampK; flat in vec3 amb; flat in vec2 fade; uniform sampler2D noiseT; out vec4 o;
float dens(vec3 v,float c,float s){ vec3 p=vec3(v.x,v.y*c-v.z*s,v.y*s+v.z*c); float a=atan(p.y,p.x+1e-5), l=length(p.xy)-form.x*(1.+.05*sin(a*3.+form.w*.6)+.03*sin(a*5.-form.w)), r=length(vec2(l,p.z)); if(r>form.y*2.) return 0.;
  float b=atan(p.z,l+1e-5)-form.w, n=textureLod(noiseT,vec2(a*.4774648,b*.1591549+a*.1591549),0.).r*.62+textureLod(noiseT,vec2(a*1.1140846+.3,b*.3183099),0.).g*.38;
  return smoothstep(0.,.45,1.-r/form.y+(n-.5)*(1.1+fade.y)-fade.y*.30); }
void main(){ float c=cos(form.z), s=sin(form.z); vec3 L=normalize(vec3(lampK.w*.75,-.62,.55)); float h=form.x*abs(s)+form.y*1.8, dz=2.*h/26., T=1., lit=0., up=0., k=30./(.05+form.y);
  for(int i=0;i<26;i++){ vec3 p=vec3(X,h-dz*(float(i)+.5)); float d=dens(p,c,s); if(d<.01) continue; float q=dz*k*.045, tr=exp(-d*q*2.2), od=0.; for(int j=1;j<4;j++) od+=dens(p+L*form.y*.42*float(j),c,s); float g=T*(1.-tr); lit+=g*(.70*exp(-od*.85)+.30*exp(-od*.18)); up+=g*(.6-.4*clamp(p.y/form.x,-1.,1.)); T*=tr; }
  o=vec4((lampK.rgb*lit*1.35+amb*up*.9)*.92,1.-T)*fade.x; }
"""

    /** Искра или хлопье копоти: a — место и след, b — радиус, свет, темнота, жар. */
    const val BIT_VERTEX = """layout(location=0) in vec4 a; layout(location=1) in vec4 b; uniform vec2 size; out vec2 z; flat out vec4 k; void main(){ z=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.; k=b; float l=length(a.zw); vec2 e=l>.01?a.zw/l:vec2(1,0), n=vec2(-e.y,e.x); vec2 p=a.xy+e*z.x*(l*.5+b.x)+n*z.y*b.x; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1); }
"""

    const val BIT = """in vec2 z; flat in vec4 k; out vec4 o; void main(){ float d=max(1.-dot(z,z),0.); vec3 c=(vec3(1.,.42,.09)*k.w+vec3(1.,.85,.5)*k.w*k.w*pow(d,3.))*k.y*d; o=vec4(c,min(k.z*d*2.,1.)); }
"""
}
