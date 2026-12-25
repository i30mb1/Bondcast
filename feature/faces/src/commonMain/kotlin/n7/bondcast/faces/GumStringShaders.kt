package n7.bondcast.faces

/** Плёнка с дырами между губ и нитки, которые с неё свисают. Перенос lab/faces/shader/gum.js. */
internal object GumStringShaders {

    /** a: экран, вдоль губ в пикселях, сверху вниз 0..1; b: край у губ, высота в пикселях. */
    const val WEB_VERTEX = """
layout(location=0) in vec4 a; layout(location=1) in vec2 b; uniform vec2 size; uniform sampler2D lightT, env; uniform int slot; out vec4 t;
  out vec2 z; flat out vec4 k; flat out vec3 amb;
void main(){ t=a; z=b; k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb;
  gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);}
"""

    /** Дыры открываются по очереди и растут, между ними остаются нити. wear — насколько изношена. */
    const val WEB = GumShaders.COMMON + """in vec4 t; in vec2 z; flat in vec4 k; flat in vec3 amb; uniform float S, on, seed, wear, born; out vec4 o;
""" + GumShaders.HASH + """void main(){
  if(z.y<.5) discard; float l0=lodOf(1./S), px=t.z/S, y=t.w, e=abs(y*2.-1.);
  vec2 g=vec2(px*21.+(textureLod(noiseT,vec2(px*.9+seed,y*.10),l0).r-.5)*1.9+(y-.5)*.9+seed*17., y*1.35+
    (textureLod(noiseT,vec2(px*1.1+seed*.7,.4),l0).g-.5)*1.3+seed*5.),
    m=vec2(S/21., z.y/1.35), c=floor(g);
  float best=9., sum=0.; vec2 n=vec2(0);
  for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++){ vec2 q=c+vec2(i,j), h=h2(q+7.1), w=h2(q+31.7), v=g-(q+.15+.70*h); float at=w.x*.50,
    l=length(v), rr=smoothstep(at,at+.12,wear)*(.30+.20*w.y)+max(wear-at,0.)*.42; rr*=1.-.55*pow(e,3.);
    if(rr<=0.) continue; float d=l-rr, k=exp(-d*14.); sum+=k; n+=v/max(l,1e-3)*k; best=min(best,d); }
  float d=sum>0.?-log(sum)/14.:9.; vec2 ns=n/max(sum,1e-6)/m; float gl=max(length(ns),1e-5), q=d/gl; ns/=gl; if(sum<=0.) ns=vec2(0);
  float cov=smoothstep(-.7,.7,q)*born; if(cov<.01) discard;
  float w=S*(.0052+.006*e*e), v=clamp(q/w,0.,1.), rim=(1.-v)*(1.-v); float l1=lodOf(3.4/S), b0=textureLod(noiseT,g*.16,l1).r;
    vec2 b=vec2(b0-textureLod(noiseT,g*.16+vec2(.01,0),l1).r,b0-textureLod(noiseT,g*.16+vec2(0,.01),l1).r)*5.;
  vec3 N=normalize(vec3(-ns.x*(1.-v)*1.5+b.x, -(-ns.y*(1.-v)*1.5+b.y)*-1.-(y-.5)*.5,1.));
  float T=.32+1.0*exp(-sq((v-.45)/.40))+.9*e*e*e; vec2 u=gl_FragCoord.xy/size;
    vec3 col=flesh(u,N,T,envAt(u,5.)*vec3(.07,.02,.02),k,amb,mix(.70,1.,e)); float nh=max(dot(N,normalize(keyDir(k)+vec3(0,0,1))),0.);
  col+=k.rgb*(pow(nh,90.)*.6+pow(nh,20.)*.10)+mirror(u,reflect(vec3(0,0,-1),N),3.)*(.03+.3*pow(max(1.-N.z,0.),3.))*.7;
  o=vec4(sqrt(max(col,0.)),1.)*cov*on*z.x*smoothstep(.5,2.5,z.y); }
"""

    /** a: место и поперёк; b: −1..1, радиус, вдоль 0..1; root: откуда растёт — без жвачки там нитки нет. */
    const val ROPE_VERTEX = """
layout(location=0) in vec4 a; layout(location=1) in vec3 b; layout(location=2) in vec2 root; uniform vec2 size; uniform float flip;
  uniform sampler2D lightT, env, gumT; uniform int slot; out vec3 q; flat out vec4 k; out vec2 ax; flat out vec3 amb;
void main(){ q=b; q.y*=smoothstep(.002,.016,textureLod(gumT,vec2(root.x*flip/0.96+.5,(root.y+0.56)/0.90),1.).r); if(q.y<.3) q.y=0.; ax=a.zw;
  k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; vec2 p=a.xy+a.zw*b.x*(q.y>0.?q.y+1.:0.);
  gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);}
"""

    const val ROPE = GumShaders.COMMON + """in vec3 q; flat in vec4 k; in vec2 ax; flat in vec3 amb; uniform float S, seen; out vec4 o;
void main(){
  float r=q.y, d=abs(q.x)*(r+1.), cov=(1.-smoothstep(r-.8,r+.8,d))*min(r,1.)*smoothstep(.0,.09,q.z); if(cov<.01) discard;
    float v=clamp(q.x*(r+1.)/max(r,.5),-1.,1.);
  vec3 N=normalize(vec3(ax*v*.95,sqrt(1.-v*v)+.2)); float T=clamp(r/S*110.,.25,2.)*(.4+.6*sqrt(1.-v*v)); vec2 u=gl_FragCoord.xy/size;
    vec3 back=lin(texture(cam,u-vec2(N.x,-N.y)*r*.8/size).rgb), c=flesh(u,N,T,back,k,amb,1.);
    float nh=max(dot(N,normalize(keyDir(k)+vec3(0,0,1))),0.);
  c+=k.rgb*(pow(nh,110.)*.8+pow(nh,20.)*.13)+mirror(u,reflect(vec3(0,0,-1),N),2.8)*(.04+.45*pow(max(1.-N.z,0.),3.));
  o=vec4(sqrt(max(c,0.)),1.)*cov*seen; }
"""
}
