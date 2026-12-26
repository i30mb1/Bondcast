package n7.bondcast.faces

/** Рога злости, тексты из lab/faces/shader/rage.js; правила — в [SceneShaders]. */
internal object RageHornShaders {

    /**
     * Сетка из [readHorn]: место, нормаль, точка на картинке и доля длины от корня.
     *
     * ax: оси головы — вправо, вверх, к зрителю. root: корень на экране и высота к зрителю. S: высота лица. form: длина и сторона, −1 или 1;
     * меньше единицы — когда сбоку мало места.
     */
    const val HORN_VERTEX = """layout(location=0) in vec3 a; layout(location=1) in vec3 b; layout(location=2) in vec3 c; uniform vec3 ax[3], root; uniform vec2 form; uniform vec2 size; uniform float S; uniform sampler2D lightT; uniform int slot;
out vec3 n, w, l; out vec3 t; out vec4 suv; flat out vec3 key, sun, amb;
void main(){ vec3 p=a*form.x; p.x*=form.y; vec3 m=b; m.x*=form.y; vec3 d=ax[0]*p.x+ax[1]*p.y+ax[2]*p.z; l=a; n=ax[0]*m.x+ax[1]*m.y+ax[2]*m.z; t=c; w=vec3(root.xy/S,root.z)+d; float k=1./max(1.-d.z/2.6,.4); vec2 q=root.xy+d.xy*S*k; w.xy=q/S;
  suv=vec4(q.x/size.x,1.-q.y/size.y,0,0); key=texelFetch(lightT,ivec2(0,slot),0).rgb; amb=texelFetch(lightT,ivec2(1,slot),0).rgb; sun=normalize(vec3((texelFetch(lightT,ivec2(2,slot),0).r*2.-1.)*.75,-.62,.60)); gl_Position=vec4(suv.xy*2.-1.,clamp(-w.z*.4,-.98,.98),1); }
"""

    /**
     * Цвет наружу — корень из четверти яркости: в байтах помещается и накал. Умножен на прозрачность.
     *
     * fire: место, высота, сила. heat: докуда от корня поднялся жар, его сила, время, отсвет красной кожи. life: сколько лица видно, случайность.
     */
    const val HORN = LiveShaders.COLOR + """in vec3 n, w, t, l; in vec4 suv; flat in vec3 key, sun, amb; uniform sampler2D colorT, reliefT, noiseT, geo, env, cam; uniform vec2 size; uniform vec4 fire, heat; uniform vec2 life; out vec4 o;
vec3 hot(float t){ return vec3(1.,.085,.008)*smoothstep(.05,.55,t)*t*1.5+vec3(1.,.42,.06)*pow(max(t-.38,0.),1.6)*2.6+vec3(1.,.85,.5)*pow(max(t-.85,0.),2.)*3.; }
void main(){
  vec4 C=texture(colorT,t.xy), R=texture(reliefT,t.xy); vec3 N=normalize(n), dx=dFdx(w), dy=dFdy(w); vec2 ux=dFdx(t.xy), uy=dFdy(t.xy);
  vec3 q1=cross(dy,N), q0=cross(N,dx), T=q1*ux.x+q0*uy.x, B=q1*ux.y+q0*uy.y; float iv=inversesqrt(max(max(dot(T,T),dot(B,B)),1e-20)); vec2 b=(R.xy*2.-1.)*1.25; N=normalize(T*iv*b.x+B*iv*b.y+N*sqrt(max(1.-dot(b,b),.04))); if(N.z<.02){ N.z=.02; N=normalize(N); }
  float ao=mix(1.,C.a,.9), u=t.z, rough=clamp(R.z*.85,.16,1.); vec3 base=lin(C.rgb)*vec3(1.55,1.38,1.25)+vec3(.012,.009,.007), K=key*1.25;
  base=mix(base*vec3(1.5,1.05,.85),base,smoothstep(.0,.35,u));
  vec3 sky=textureLod(env,vec2(.5,.8),5.).rgb, low=textureLod(env,vec2(.5,.2),5.).rgb; sky*=sky; low*=low;
  float nl=max(dot(N,sun),0.); vec3 V=vec3(0,0,1), H=normalize(sun+V), r=reflect(-V,N); float nv=N.z, F=.045+.955*pow(1.-nv,5.);
  vec3 c=base*(K*nl+(mix(low,sky,.5-.5*N.y)*1.1+amb*.35)*ao);
  float g=rough*rough, nh=max(dot(N,H),0.), dd=nh*nh*(g*g-1.)+1.; c+=K*nl*min(g*g/(dd*dd)*.25,6.)*(.045+.2*pow(1.-max(dot(H,V),0.),5.))*ao*1.6;
  vec3 e=textureLod(env,clamp(suv.xy+r.xy*vec2(.30,-.30),.02,.98),2.+rough*4.).rgb; c+=e*e*(F+.03)*(1.35-rough)*1.5*ao;
  if(fire.w>0.){ vec3 L=vec3(fire.xy-w.xy,fire.z-w.z); float l2=dot(L,L); c+=(base*1.6+.03)*vec3(1.,.42,.13)*fire.w*(max(dot(N,L/sqrt(l2)),0.)*1.2+.12)/(.12+l2)*2.2*ao; }
  c+=base*vec3(1.,.10,.05)*heat.w*exp(-u*5.)*1.2;
  float nz=textureLod(noiseT,l.xy*1.5+l.zx*.8+vec2(life.y,heat.z*.05),1.).r, crack=smoothstep(.85,.28,C.a), front=1.-smoothstep(-.16,.10,u-heat.x+(nz-.5)*.22);
  float vein=1.-abs(textureLod(noiseT,vec2(l.x+l.z*1.1,l.y-l.z*.7)*2.1+life.y,1.).b*2.-1.); vein=smoothstep(.76,.98,vein); crack=max(crack,vein*.85*smoothstep(.75,.35,rough+.2*nz)); float slope=1.-clamp(length(b)*1.3,0.,1.);
  float tip=smoothstep(.52,1.02,u), pulse=.92+.08*sin(heat.z*19.-u*11.), body=(.15+.24*nz)*mix(.7,1.,slope), h=heat.y*front*pulse*(body+.95*crack*(.55+.6*nz)+.95*tip*tip+.10*smoothstep(.3,.0,u)); if(h>0.) c=c*mix(1.,.55,min(heat.y*front,1.))+hot(h);
  float fog=1.; vec4 G=textureLod(geo,suv.xy,0.); float rag=(textureLod(noiseT,w.xy*2.2,1.).g-.5)*.07; fog=mix(1.,smoothstep(-.035,.020,w.z-G.z+rag),smoothstep(.3,1.2,G.a));
  vec3 w3=vec3(.3,.59,.11); vec2 px=1./size; float l1=dot(textureLod(cam,suv.xy,0.).rgb,w3), l0=0.; for(int i=-3;i<=3;i++) l0+=dot(textureLod(cam,suv.xy+vec2(float(i)*px.x*4.,0.),0.).rgb,w3); l0/=7.; float strand=clamp((l1-l0)/(l0+.04)*5.+(textureLod(noiseT,w.xy*vec2(7.,.9),0.).r-.5)*1.4,-1.,1.);
  fog*=smoothstep(-.02,.10,u-.055-strand*.075+rag*.4)*life.x; c*=mix(.22,1.,smoothstep(.02,.24,u+rag*.7)); o=vec4(sqrt(clamp(c*.25,0.,1.)),1.)*fog; }
"""
}
