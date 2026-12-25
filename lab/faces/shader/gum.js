// "Bubble gum pop" face effect. WebGL2 / GLSL ES 3.00, written to be ported verbatim to Android OpenGL ES 3.0.
// CPU: face frame, forward warp of the landmarks, one damped pendulum and one jelly mode for the bubble, closed-form shreds, lip strings.
// GPU: small blurred camera (environment) -> face warp -> gum skin on the face mesh -> strings between the lips -> bubble mesh -> shreds.
// Lengths are in face heights S (landmark 10 to 152). CPU coordinates are canvas pixels, y down, z towards the viewer.

const FACES = 4, POINTS = 468
const T_START = .30          // the first gum shows between the lips
const T_POP = 2.5            // the bubble bursts
const POP_LONG = .30        // the wall tears and falls on the face
const T_SLURP = 4.22         // the gum starts to run back into the mouth
const T_END = 5.0            // nothing is drawn after this
const R_MAX = .355           // radius of the full bubble
const LENS = 3.1             // distance to the camera, face heights
const TX = .96, TY0 = -.56, TY1 = .34 // what the tile covers, face units, origin at the mouth
// hanging strands, 7 numbers each: landmark, the same on the mirrored face, length, start, radius, offset x, y (face heights)
const ROPE_N = 28, ROPES = [
  201, 421, .165, 2.72, .0060, 0, .004,
  430, 210, .085, 2.90, .0044, .010, .020,
  32, 262, .110, 2.82, .0050, -.018, .010,
  199, 199, .130, 2.95, .0052, .020, .012,
  212, 432, .100, 2.78, .0046, 0, .010,
  434, 214, .075, 3.05, .0042, 0, .004,
]
const WEB_N = 40, WEB_M = 14 // patch between the lips

const INNER_UP = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308]
const INNER_LOW = [78, 95, 88, 178, 87, 14, 317, 402, 318, 324, 308]
const OUTER_UP = [61, 185, 40, 39, 37, 0, 267, 269, 270, 409, 291]
const OUTER_LOW = [61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const CHEEKS = [205, 425]
const SIDE = new Uint8Array(POINTS) // 1 upper lip, 2 lower lip: near the closed line the sign of y is not reliable
for (const i of [191, 80, 81, 82, 13, 312, 311, 310, 415, 185, 40, 39, 37, 0, 267, 269, 270, 409]) SIDE[i] = 1
for (const i of [95, 88, 178, 87, 14, 317, 402, 318, 324]) SIDE[i] = 2

const LIPS = new Uint8Array(POINTS); for (const i of [13, 14, 78, 308]) LIPS[i] = 1

// ---------------------------------------------------------------- math
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }

// ---------------------------------------------------------------- timeline
const breath = (t, a, b) => { const x = clamp((t - a) / (b - a), 0, 1); return 1 - (1 - x) ** 2.4 * Math.cos(x * 1.2) } // a puff: quick, then tired
const size = t => .10 * smooth(T_START, .46, t) + .27 * breath(t, .46, .92) + .28 * breath(t, 1.04, 1.52) + .35 * breath(t, 1.62, 2.26) // radius / R_MAX
const puff = t => bump(t, .02, .26, .44, .86) + .62 * bump(t, .90, 1.03, 1.16, 1.50) + .72 * bump(t, 1.48, 1.61, 1.80, 2.20) + .35 * bump(t, 2.24, 2.34, 2.49, 2.54) - .35 * bump(t, 2.50, 2.55, 2.57, 2.70) - .55 * bump(t, 4.22, 4.38, 4.56, 4.76) + .30 * bump(t, 4.70, 4.80, 4.84, 4.97)
const purse = t => bump(t, .05, .30, 2.49, 2.56) + .9 * bump(t, 4.16, 4.36, 4.66, 4.94)
const suck = t => bump(t, 4.20, 4.40, 4.58, 4.84)
// wanted gap between the lips, face heights, and how strongly it replaces the real one
const gapOf = t => t < 2.48 ? mix(.010, .055, smooth(.30, .5, t)) : t < 4.1 ? mix(.055, .125, smooth(2.48, 2.60, t)) - .085 * smooth(2.78, 3.06, t) + .070 * smooth(3.10, 3.36, t) - .078 * smooth(3.48, 3.72, t) + .062 * smooth(3.76, 3.98, t) : mix(.094, .040, smooth(4.12, 4.36, t)) * (1 - smooth(4.62, 4.74, t))
const gapOn = t => bump(t, .03, .28, 4.78, 4.95)
const reveal = t => smooth(T_POP + .02, T_POP + .24, t)
const slurp = t => clamp((t - T_SLURP) / .58, 0, 1)
const still = t => 1 - smooth(2.36, 2.42, t) // the last breath before the pop: everything stops

// ---------------------------------------------------------------- shaders
const HEAD = '#version 300 es\nprecision highp float; precision highp sampler2D;\n', LIGHT = '#define LIGHT\n' // LIGHT: the same look with fewer reads, for weak phones
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `
// one texel per face: colour and side of the key light from the brighter cheek; blended into the old value, so it moves slowly
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks[4]; out vec4 o;
void main(){
  vec4 k=cheeks[int(gl_FragCoord.x)];
  vec3 a=textureLod(env,k.xy,2.).rgb, b=textureLod(env,k.zw,2.).rgb;
  float la=dot(a,vec3(.3,.6,.1)), lb=dot(b,vec3(.3,.6,.1)), m=max(la,lb), side=clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.);
  vec3 e=textureLod(env,vec2(.5,.6),7.).rgb; e*=e;
  vec3 c=mix(e,max(a*a,b*b),.35); c/=max(max(c.r,c.g),max(c.b,.02));
  o=vec4(c*clamp(m*m*3.5+.20,.17,1.35), side); } `

// relief of the plastered gum, baked once: r - distance to the torn edge (face units, + inside), g - height 0..1, b - thickness, a - small bubbles
const FS_BAKE = `in vec2 uv; uniform sampler2D noiseT; uniform vec4 seed; uniform vec2 form; out vec4 o; // seed: where in the noise this show lives; form: size, tilt
vec2 h2(vec2 p){ p=fract(p*vec2(.1031,.1030)); p+=dot(p,p.yx+33.33); return fract(vec2((p.x+p.y)*p.y,(p.x*2.+p.y)*p.x)); }
vec4 N(vec2 p){ return textureLod(noiseT,p+seed.xy,0.); }
float sq(float x){ return x*x; }
float ridge(float n,float w){ float a=abs(n-.5)*2.; return exp(-a*a/(w*w)); }
void main(){
  vec2 p0=vec2((uv.x-.5)*${TX}, mix(${TY0},${TY1},uv.y)), p=p0+(N(p0*.9+.13).rg-.5)*.075+(N(p0*3.1+.4).ba-.5)*.016;
  vec2 q=(p-vec2(form.y*.10,-.068))/vec2(1.16,1.0); q.y+=q.x*form.y; float r=length(q); vec2 e=q/max(r,1e-4);
  // outline: a few broad lobes, then torn tongues
  float lobe=N(e*.11+.31).r, tongue=N(e*.21+.67).g, fringe=N(e*.52+.11).b;
  float rho=form.x+.13*(lobe-.5)+.145*(tongue-.5)+.085*smoothstep(.60,.95,N(e*.33+.83).a)+.030*(fringe-.5)+.035*smoothstep(.2,.9,-e.y);
  float d=(rho-r)*.80;
  // rounded holes, gum pulls back from them
  float dh=9.;
  for(int l=0;l<2;l++){ float sc=l==0?6.5:14.; vec2 g=p*sc+float(l)*7.3, c=floor(g);
    for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ vec2 i=c+vec2(x,y), a=h2(i+3.7+seed.zw), b=h2(i+19.1+seed.zw); float rr=max(b.x-(l==0?.74:.90),0.)*(l==0?1.25:1.3);
      if(rr<=0.) continue; vec2 v=g-(i+.2+.6*a); v*=mat2(.95,.31,-.31,.95); v.x*=mix(1.,1.7,b.y); dh=min(dh,(length(v)-rr)/sc/1.25); } }
  d=min(d,dh); vec2 ey=(vec2(abs(p0.x),p0.y)-vec2(.215,-.43)+(N(p0*.8+.77).rg-.5)*vec2(.10,.09))/vec2(1.45,.85); float de=length(ey)-.120-.05*(N(p0*.55+.3).a-.5)-.040*(fringe-.5)-.030*(N(p0*3.4).r-.5), hh=max(.05-abs(d-de),0.)/.05; d=min(d,de)-hh*hh*.0125; // the eyes stay free
  // folds: long ones run from the mouth to the edge, short ones cross them, a tight pucker near the edges
    float f1=ridge(N(e*.27+r*vec2(.16,.11)+.05).g,.34)*smoothstep(.08,.22,r), f2=ridge(N(p*.62+.21).r,.22), f3=ridge(N(p*2.3+N(p*1.1).rg*.35+.7).b,.17), f4=ridge(N(e*.85+r*vec2(.3,.2)+.4).a,.24)*smoothstep(.09,.0,d)*smoothstep(.08,.16,r);
  float fold=max(max(f1*.8,f2*.75),f3*.16)+f4*.30;
  float taut=exp(-dot(p-vec2(0,-.235),p-vec2(0,-.235))/.0045); // stretched over the tip of the nose
  float thick=mix(.04,1.,smoothstep(.30,.80,N(p*.85+.5).g))*(1.-.65*taut);
  float rim=exp(-sq((d-.0085)/.0075));
  float body=1.-exp(-max(d,0.)/.010);
  float h=body*(.34+.20*thick)+rim*.30+fold*.42*body*(1.-.6*taut)+(N(p*3.1).r-.5)*.10*body;
  // trapped air
  float air=0.; vec2 g=p*52., c=floor(g); for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ vec2 i=c+vec2(x,y), a=h2(i+41.+seed.zw), b=h2(i+77.+seed.zw); if(b.x<.80) continue; float v=length(g-(i+.2+.6*a))/(.16+.34*b.y); air=max(air,1.-smoothstep(.55,1.,v)); }
  o=vec4(d,h+air*.10*body,clamp(.62*thick+rim*.75+fold*.62,0.,1.8)*body,air); } `

const COMMON = `
uniform sampler2D cam, env, noiseT; uniform vec2 size, envK;
float sq(float x){ return x*x; }
float lodOf(float f){ return max(log2(f)+8.,0.); } // f: turns of the noise per screen pixel; the level is always chosen by hand: after a discard the chip has no derivatives
vec3 lin(vec3 c){ return c*c; }
vec3 envAt(vec2 u,float l){ return lin(textureLod(env, clamp(u,.01,.99), l).rgb); }
float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
const vec3 GUM=vec3(.94,.295,.435);
vec3 keyDir(vec4 k){ return normalize(vec3(k.w*.75,-.58,.62)); }
// what a glossy pink surface mirrors: the scene itself, its bright parts stretched like a real sky
vec3 mirror(vec2 u, vec3 R, float l){ vec3 e=envAt(vec2(.5)+(vec2(R.x,-R.y)*vec2(.42,.40)+vec2(0,.06)),l);
#ifndef LIGHT
  e=e*.75+envAt(u+vec2(R.x,-R.y)*.25*envK,l+.8)*.25;
#endif
  float m=lum(e); return e*(1.+5.*m*m); }
// pink light inside the gum: red travels far, so the shadow side stays warm; T - optical thickness, back - what is behind it
vec3 flesh(vec2 u, vec3 n, float T, vec3 back, vec4 k, vec3 amb, float cav){
  vec3 L=keyDir(k), key=mix(vec3(lum(k.rgb)),k.rgb,.32); float nl=dot(n,L); vec3 w=vec3(.75,.38,.46), d=max((nl+w)/(1.+w),0.); d*=d;
  vec3 a=mix(vec3(lum(amb)),amb,.32)*(.95-.40*n.y), light=(a*1.15+key*d*1.10)*cav;
  vec3 deep=pow(GUM,vec3(1.+.20*min(T,2.2))), behind=envAt(u,4.5);
  float s=1.-exp(-T*1.55); vec3 tr=exp(-T*vec3(.22,1.25,.80));
  vec3 glow=GUM*(behind*.55+key*.16)*exp(-T*.9)*(1.-s*.4); // light that came through from the other side
  return back*tr*(1.-s*.80)+(deep*light+glow*.8)*s; }
`
const WARP = `
uniform int faces; uniform vec4 fO[4], fA[4], fJ[4], fK[4]; // O.xy S seamY | ex.xy wLeft wRight | gap change, -, cornerYLeft cornerYRight | purse puff suck -
vec2 warp(vec2 P, out float hole){
  vec2 b=min(P,size-P)/min(size.x,size.y); float edge=smoothstep(0.,.07,min(b.x,b.y)); hole=0.; vec2 P0=P;
  for(int i=0;i<4;i++){ if(i>=faces) break;
    vec2 O=fO[i].xy; float S=fO[i].z; vec2 ex=fA[i].xy, ey=vec2(-ex.y,ex.x), d=(P-O)/S; if(dot(d,d)>.55) continue;
    vec2 q=vec2(dot(d,ex),dot(d,ey)); vec4 K=fK[i]; float out0=1.-smoothstep(.35,.55,dot(d,d));
    float wl=fA[i].z, wr=fA[i].w, w=q.x>=0.?wr:wl, c=q.x>=0.?fJ[i].w:fJ[i].z;
    // cheeks: two soft balls beside the mouth
    for(int n=0;n<2;n++){ vec2 e=q-vec2(n==0?-wl*2.25:wr*2.25,.0); float g=exp(-dot(e,e)/.0135); q-=e*clamp(.40*K.y*g,-.3,.45); }
    q*=1.+.16*K.z*exp(-dot(q,q)/.055)*out0; // everything is pulled towards the mouth
    float py=q.y-fO[i].w, g=exp(-q.x*q.x/(w*w*2.9)-py*py/.0062); q.x*=1.+.80*K.x*g*min(.72+2.*abs(py),.90); float tp=min(abs(q.x)/w,1.); q.y=fO[i].w+py*(1.-.26*K.x*g+1.1*K.x*g*tp*tp);
    float x=abs(q.x), t=min(x/w,1.), raise=(c-fO[i].w)*K.w*t*t*(1.-smoothstep(w,w*2.4,x)), seam=mix(fO[i].w,c,t*t)-raise, y=q.y-seam, a=abs(y), J=fJ[i].x, m=max(1.-(x/w)*(x/w),0.), p=J<0.?m*(2.-m):m*(1.55-.55*m);
    float up=.28*J*p*(1.-smoothstep(.02,.16,a)), dn=.72*J*p*(1.-smoothstep(.05,.30,a)), v=a-(y<0.?up:dn);
    hole=max(hole, J>0.?smoothstep(1.2,-1.2,v*S)*smoothstep(.0,.03,J)*smoothstep(0.,.15,m):0.);
    q.y=seam+sign(y)*max(v,0.)+raise*(1.-smoothstep(.02,.20,a));
    P=O+(ex*q.x+ey*q.y)*S; }
  return mix(P0,P,edge); }
`
const VS_COMP = `uniform sampler2D lightT, env; uniform int slot[4]; out vec2 uv; flat out vec4 lit[4]; flat out vec3 amb;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; for(int i=0;i<4;i++) lit[i]=texelFetch(lightT,ivec2(slot[i],0),0);
  amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(p*2.-1.,0,1);} `
// warped face, throat, soft shadow of the bubble (pink, because light leaks through the wall)
const FS_COMP = COMMON + WARP + `in vec2 uv; flat in vec4 lit[4]; flat in vec3 amb; uniform vec4 ball[4], oval[4]; out vec4 o; // ball: centre, radius, amount; oval of the face: centre, half-sizes
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; float hole; vec2 Q=warp(P,hole); vec3 c=lin(texture(cam,vec2(Q.x/size.x,1.-Q.y/size.y)).rgb);
  c=mix(c, envAt(uv,5.)*vec3(.060,.013,.012)+vec3(.0012,.0004,.0004), hole);
  for(int i=0;i<4;i++){ if(i>=faces) break; vec4 B=ball[i]; if(B.w<=0.) continue;
    vec2 v=P-B.xy-vec2(-lit[i].w*.30,.26)*B.z; float s=B.w*(1.-smoothstep(.45,1.42,length(v)/B.z)), a=B.w*(1.-smoothstep(.55,1.18,length(P-B.xy)/B.z));
    vec2 fv=vec2(dot(P-oval[i].xy,fA[i].xy),dot(P-oval[i].xy,vec2(-fA[i].y,fA[i].x)))/oval[i].zw; float on=1.-smoothstep(.80,1.12,length(fv)); s*=on; a*=on; // falls on the face only, not on the sky behind it
    c*=1.-s*.60*vec3(.72,1.,.94); c*=1.-a*.22*vec3(.6,1.,.9); }
  o=vec4(sqrt(max(c,0.)),1);} `

// gum skin on the face mesh
const VS_SKIN = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec3 c; uniform vec2 size; uniform vec4 cheek; uniform sampler2D lightT, env; uniform int slot;
out vec4 t; out vec3 n; flat out vec4 k; flat out vec3 amb, skinL, skinR; out vec2 u;
void main(){ skinL=textureLod(env,cheek.xy,3.).rgb; skinR=textureLod(env,cheek.zw,3.).rgb; skinL*=skinL; skinR*=skinR; t=b; n=c; k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; u=vec2(a.z/size.x,1.-a.w/size.y); gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);} `
const FS_SKIN = COMMON + `in vec4 t; in vec3 n; flat in vec4 k; flat in vec3 amb, skinL, skinR; in vec2 u; uniform sampler2D gumT; uniform float S, show, sl, time, flip, seen; out vec4 o; // t: canonical place, weight
vec2 place(vec2 p, out float s){ // face units -> tile; at the end the gum runs into the mouth, thin tongues last
  p.x*=flip; float r=length(p); vec2 e=p/max(r,1e-4); float lag=textureLod(noiseT,e*.21+.67,0.).g, s2=1.-smoothstep(.10+.34*lag,.62+.38*lag,sl); s=max(s2,.02);
  p/=s; p.y-=.018*smoothstep(2.7,4.2,time)*(.3+1.4*lag); // sags
  return vec2(p.x/${TX}+.5,(p.y+${-TY0})/${(TY1 - TY0).toFixed(2)}); }
// how much this pixel is hair and not skin: thin strands, or a colour the cheeks do not have
float hairAt(vec3 here, vec3 around, vec3 skin){
  float a=lum(here), b=lum(around)+.003, streak=smoothstep(.20,.55,abs(a-b)/b), dark=1.-smoothstep(.10,.30,b/(lum(skin)+.003));
  vec3 p=around/(around.r+around.g+around.b+.003), q=skin/(skin.r+skin.g+skin.b+.003);
  return max(streak,max(dark,smoothstep(.10,.20,length(p-q)))); }
void main(){
  vec2 gx=dFdx(t.xy), gy=dFdy(t.xy), tx, dx, dy; float s, s3; tx=place(t.xy,s); dx=place(t.xy+gx,s3)-tx; dy=place(t.xy+gy,s3)-tx; float melt=1.+7.*smoothstep(.12,.75,sl); // stretched gum loses its folds
  float off=mix(.17,0.,show)-.012*exp(-(time-2.76)*9.)*step(2.76,time)+.006*smoothstep(2.7,4.2,time)+.05*smoothstep(.35,1.,sl);
  vec4 g=textureGrad(gumT,tx,dx*melt,dy*melt); float d=(g.r-off)*S*s, cov=smoothstep(-.8,.8,d);
  vec2 lo=(-dx*k.w*.75-dy*.8)*S*.010; // towards the light, screen y up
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
  slope=vec2(textureGrad(gumT,tx+dx*e,dx*melt,dy*melt).g-textureGrad(gumT,tx-dx*e,dx*melt,dy*melt).g,textureGrad(gumT,tx-dy*e,dx*melt,dy*melt).g-textureGrad(gumT,tx+dy*e,dx*melt,dy*melt).g);
#endif
  float A=S*.0180*(1.+.3*smoothstep(0.,.6,sl)); vec2 grad=slope*A/(2.*e); grad/=1.+length(grad)*.35;
  vec3 nf=normalize(n); vec3 N=normalize(vec3(nf.xy/max(nf.z,.25)-grad,1.));
  // a film: between the folds the skin is seen through it, folds and the rolled edge are thick
  float cav=clamp(.62+g.g*.62,.45,1.12), T=(.15+.95*g.b*g.b)*(1.+1.8*smoothstep(.1,.7,sl));
  vec3 back=lin(texture(cam,u+vec2(N.x-nf.x,-(N.y-nf.y))*.014*S/size).rgb)*(1.-.10*cav);
  float near=clamp(lum(envAt(u,3.6))/(lum(max(skinL,skinR))+.004),.12,1.25), shade=mix(1.,near,.75); // the shadow of the face lies on the gum too
  vec3 c=flesh(gl_FragCoord.xy/size,N,T,back,vec4(k.rgb*shade,k.w),amb*shade,cav);
  c=mix(c,c*vec3(1.10,1.16,1.14),g.a*.6);
  vec3 L=keyDir(k), H=normalize(L+vec3(0,0,1)), L2=normalize(vec3(-k.w*.7+.15,-.45,.6)), H2=normalize(L2+vec3(0,0,1)); float nh=max(dot(N,H),0.), nh2=max(dot(N,H2),0.), f=.045+.62*pow(1.-clamp(N.z,0.,1.),3.5);
  float wet=mix(.6,1.,textureLod(noiseT,tx*2.7,lodOf(2.8/S)).g);
  c+=mirror(gl_FragCoord.xy/size,reflect(vec3(0,0,-1),N),2.4)*mix(GUM,vec3(1),.30)*f*cav*mix(1.,shade,.85);
  c+=(k.rgb*(pow(nh,30.)*.12+pow(nh,190.)*1.5*wet)+mix(amb,k.rgb,.35)*pow(nh2,110.)*.5*wet)*cav*mix(1.,shade,.6);
  // hair hangs over the gum; a beard is glued into it: clumps stay, single hairs stick out
  float beard=smoothstep(-.15,-.07,t.y)*(1.-smoothstep(.22,.34,abs(t.x))), clump=smoothstep(.40,.62,textureLod(noiseT,t.xy*1.7+.2,lodOf(1.7/S)).b);
  cov*=1.-hair*mix(.92,mix(.88,.42,clump),beard)*(1.-.6*smoothstep(.55,1.1,g.b)); sh*=1.-hair;
  o=vec4(sqrt(max(c,0.))*cov, cov+(1.-cov)*sh)*edge*seen; } `

// strings and torn webs between the lips
const VS_WEB = `layout(location=0) in vec4 a; layout(location=1) in vec2 b; uniform vec2 size; uniform sampler2D lightT, env; uniform int slot; out vec4 t; out vec2 z; flat out vec4 k; flat out vec3 amb;
void main(){ t=a; z=b; k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);} `
const FS_WEB = COMMON + `in vec4 t; in vec2 z; flat in vec4 k; flat in vec3 amb; uniform float S, on, seed, wear, born; out vec4 o; // t: screen, along the lip px, down 0..1; z: fade at the lips, local height px
// a film between the lips; round holes open in it one after another and grow, what is left between them are strings
vec2 h2(vec2 p){ p=fract(p*vec2(.1031,.1030)); p+=dot(p,p.yx+33.33); return fract(vec2((p.x+p.y)*p.y,(p.x*2.+p.y)*p.x)); }
void main(){
  if(z.y<.5) discard; float l0=lodOf(1./S), px=t.z/S, y=t.w, e=abs(y*2.-1.);
  vec2 g=vec2(px*21.+(textureLod(noiseT,vec2(px*.9+seed,y*.10),l0).r-.5)*1.9+(y-.5)*.9+seed*17., y*1.35+(textureLod(noiseT,vec2(px*1.1+seed*.7,.4),l0).g-.5)*1.3+seed*5.), m=vec2(S/21., z.y/1.35), c=floor(g);
  float best=9., sum=0.; vec2 n=vec2(0);
  for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++){ vec2 q=c+vec2(i,j), h=h2(q+7.1), w=h2(q+31.7), v=g-(q+.15+.70*h); float at=w.x*.50, l=length(v), rr=smoothstep(at,at+.12,wear)*(.30+.20*w.y)+max(wear-at,0.)*.42; rr*=1.-.55*pow(e,3.);
    if(rr<=0.) continue; float d=l-rr, k=exp(-d*14.); sum+=k; n+=v/max(l,1e-3)*k; best=min(best,d); }
  float d=sum>0.?-log(sum)/14.:9.; vec2 ns=n/max(sum,1e-6)/m; float gl=max(length(ns),1e-5), q=d/gl; ns/=gl; if(sum<=0.) ns=vec2(0); // q - pixels to the edge of the nearest hole
  float cov=smoothstep(-.7,.7,q)*born; if(cov<.01) discard;
  float w=S*(.0052+.006*e*e), v=clamp(q/w,0.,1.), rim=(1.-v)*(1.-v); float l1=lodOf(3.4/S), b0=textureLod(noiseT,g*.16,l1).r; vec2 b=vec2(b0-textureLod(noiseT,g*.16+vec2(.01,0),l1).r,b0-textureLod(noiseT,g*.16+vec2(0,.01),l1).r)*5.;
  vec3 N=normalize(vec3(-ns.x*(1.-v)*1.5+b.x, -(-ns.y*(1.-v)*1.5+b.y)*-1.-(y-.5)*.5,1.)); // y down, as everywhere in the light
  float T=.32+1.0*exp(-sq((v-.45)/.40))+.9*e*e*e; vec2 u=gl_FragCoord.xy/size; vec3 col=flesh(u,N,T,envAt(u,5.)*vec3(.07,.02,.02),k,amb,mix(.70,1.,e)); float nh=max(dot(N,normalize(keyDir(k)+vec3(0,0,1))),0.);
  col+=k.rgb*(pow(nh,90.)*.6+pow(nh,20.)*.10)+mirror(u,reflect(vec3(0,0,-1),N),3.)*(.03+.3*pow(max(1.-N.z,0.),3.))*.7;
  o=vec4(sqrt(max(col,0.)),1.)*cov*on*z.x*smoothstep(.5,2.5,z.y); } `

// strands that hang from the gum and swing: a ribbon along a curve
const VS_ROPE = `layout(location=0) in vec4 a; layout(location=1) in vec3 b; layout(location=2) in vec2 root; uniform vec2 size; uniform float flip; uniform sampler2D lightT, env, gumT; uniform int slot; out vec3 q; flat out vec4 k; out vec2 ax; flat out vec3 amb; // a: place, across the strand; b: -1..1, radius, along 0..1; root: where on the face it starts
void main(){ q=b; q.y*=smoothstep(.002,.016,textureLod(gumT,vec2(root.x*flip/${TX}+.5,(root.y+${-TY0})/${(TY1 - TY0).toFixed(2)}),1.).r); if(q.y<.3) q.y=0.; ax=a.zw; k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; vec2 p=a.xy+a.zw*b.x*(q.y>0.?q.y+1.:0.); gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);} `
const FS_ROPE = COMMON + `in vec3 q; flat in vec4 k; in vec2 ax; flat in vec3 amb; uniform float S, seen; out vec4 o;
void main(){
  float r=q.y, d=abs(q.x)*(r+1.), cov=(1.-smoothstep(r-.8,r+.8,d))*min(r,1.)*smoothstep(.0,.09,q.z); if(cov<.01) discard; float v=clamp(q.x*(r+1.)/max(r,.5),-1.,1.);
  vec3 N=normalize(vec3(ax*v*.95,sqrt(1.-v*v)+.2)); float T=clamp(r/S*110.,.25,2.)*(.4+.6*sqrt(1.-v*v)); vec2 u=gl_FragCoord.xy/size; vec3 back=lin(texture(cam,u-vec2(N.x,-N.y)*r*.8/size).rgb), c=flesh(u,N,T,back,k,amb,1.); float nh=max(dot(N,normalize(keyDir(k)+vec3(0,0,1))),0.);
  c+=k.rgb*(pow(nh,110.)*.8+pow(nh,20.)*.13)+mirror(u,reflect(vec3(0,0,-1),N),2.8)*(.04+.45*pow(max(1.-N.z,0.),3.));
  o=vec4(sqrt(max(c,0.)),1.)*cov*seen; } `

// a point of the bubble; d: direction from its centre, z along the axis; shape: radius, ring radius, sag, neck
const SHAPE = `uniform vec3 M, axisX, axisY, axisZ; uniform vec4 shape, lag, jelly; uniform float S, time, tremble, lump;
vec3 at(vec3 d){
  d=normalize(d); float c=d.z, q=length(d.xy), R=shape.x, u=.5+.5*c;
  float w=.014*sin(d.x*3.1+time*2.3)*sin(d.y*2.7-time*1.9)+.010*sin(d.z*5.+time*3.1+d.x*4.); // a hand-made ball is never round
  w+=tremble*(sin(d.x*9.+time*83.)*sin(d.y*8.-time*71.)+.6*sin(d.z*13.+time*97.));
  w+=lump*(.10*sin(d.x*3.6+1.)*sin(d.y*4.+d.z*3.+.6)+.035*sin(d.x*7.-d.y*5.+d.z*4.));
  w+=dot(d.xy,jelly.xy)*d.z*1.6+jelly.z*(d.x*d.x-d.y*d.y)+jelly.w*d.x*d.y*2.;
  vec3 p=vec3(0,0,R*.93+shape.w)+d*R*(1.+w); // face axes, +z along the axis
  float nk=smoothstep(-.50,-1.0,c); p=mix(p, vec3(d.xy/max(q,.004)*vec2(1.25,.85)*shape.y, shape.w*.2*(1.+c)), nk*nk*(3.-2.*nk));
  vec3 g=axisX*p.x+axisY*p.y+axisZ*p.z;
  g.y+=shape.z*R*u*u; g.xy+=lag.xy*pow(u,1.3); g.z-=length(lag.xy)*.25*u*u;
  vec2 l=lag.xy/max(R,1.); float ll=dot(l,l); if(ll>1e-5){ vec2 e=l/sqrt(ll); vec2 m=g.xy-lag.xy; float al=dot(g.xy-lag.xy*u,e); g.xy+=e*al*min(sqrt(ll),.6)*.30*u; }
  g+=M; g.xy=M.xy+(g.xy-M.xy)/max(1.-g.z/(S*${LENS}),.3); return g; }
`
// the bubble: a sphere blown from a ring between the lips; a: angle from the tip, angle around
const VS_BALL = `layout(location=0) in vec2 a; uniform vec2 size; uniform sampler2D lightT, env; uniform int slot; ` + SHAPE + `
out vec3 n, d; out vec4 s; flat out vec4 k; flat out vec3 amb;
void main(){
  float e=.012; vec2 b=vec2(min(a.x,3.05),a.y); float sx=sin(b.x), cx=cos(b.x), sy=sin(b.y), cy=cos(b.y); d=vec3(sx*cy,sx*sy,cx); vec3 p=at(d), q=at(d+vec3(cx*cy,cx*sy,-sx)*e), r=at(d+vec3(-sy,cy,0)*e);
  n=cross(q-p,r-p); n/=max(length(n),1e-6); s=vec4(p,b.x);
  k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);} `
const FS_BALL = COMMON + WARP + `in vec3 n, d; in vec4 s; flat in vec4 k; flat in vec3 amb; uniform vec4 shape; uniform float S, thin, on, free, corner; uniform vec4 spot, mouth; uniform vec2 C; out vec4 o; // thin: 0 a thick lump, 1 the full bubble
void main(){
  vec3 N=normalize(n); float R=shape.x, z=N.z, cov=smoothstep(0.,1.5,z*z*.5*R)*step(0.,z);
  vec2 u=gl_FragCoord.xy/size; float ex=.5+.5*d.z; vec2 pl=d.xy/(1.05+d.z+.35*(1.-ex)), rd=d.xy/max(length(d.xy),1e-3);
  // uneven wall: clouds, long drawn streaks from the neck, a thin window on top
  float turn=R*max(length(d.xy),.02); vec4 n1=textureLod(noiseT,pl*.21+.37,lodOf(.21/R)), n2=textureLod(noiseT,pl*.52+n1.rg*.16+.11,lodOf(.55/R)); float fall=smoothstep(.95,.35,ex), st=textureLod(noiseT,rd*.30+pl*.03+.6,lodOf(.30/turn)).b, st2=textureLod(noiseT,rd*.75+pl*.05,lodOf(.75/turn)).r;
  float un=.40+1.35*smoothstep(.25,.85,n1.b)+.70*(n2.r-.5)+(st-.5)*1.7*fall+(st2-.5)*1.0*fall; un*=mix(1.,.72+.75*smoothstep(-.7,.8,d.y),thin); un=max(un,.18);
  vec2 hs=vec2(dFdx(un),-dFdy(un))*R*mix(.055,.020,thin); if(cov<=0.) discard;
  float base=mix(2.6,.150,sqrt(thin)), neck=smoothstep(.42,.06,ex);
  float T=base*un+neck*.8;
  vec2 kn=(vec2(gl_FragCoord.x,size.y-gl_FragCoord.y)-C)/(shape.y*vec2(1.7,1.15)); float kr=length(kn), knot=exp(-kr*kr*.9)*(.75+.5*textureLod(noiseT,kn/max(kr,.01)*.5+.2,1.).r)*smoothstep(.15,.5,thin); T+=knot*1.5; // the gathered gum at the lips, seen through the ball
  // slopes of the uneven wall
  vec3 N0=N; hs/=1.+length(hs)*2.; N=normalize(vec3(N.xy-hs,max(N.z,.02)));
  float zz=clamp(N.z,.10,1.), path=min(T/zz,T*4.5)*mix(1.,2.,thin); // both walls
  // the picture behind: squeezed near the rim, shifted by the uneven wall, softened by the milky gum
  float bend=pow(1.-zz,2.2); vec2 P=vec2(u.x,1.-u.y)*size+N.xy*R*(-.30*bend-.035)+hs*R*.10; float hole; vec2 Q=warp(P,hole), cu=vec2(Q.x/size.x,1.-Q.y/size.y);
  vec3 sharp=lin(texture(cam,cu).rgb), soft=envAt(cu,2.6); vec3 back=mix(sharp,soft,clamp(.06+.34*path+bend*.6,0.,1.))*(1.-hole*.9)*vec3(.92,.80,.84);
  float fr=1.-zz; vec3 c=flesh(u,N,path,back,k,amb,1.);
  c*=mix(vec3(1.),vec3(.80,.52,.60),smoothstep(.45,1.,fr)*thin); // the rim is seen through a long way of gum
  // trapped air in the wall
#ifndef LIGHT
  vec2 g=pl*mix(9.,22.,thin), ci=floor(g); float air=0.; for(int y=0;y<2;y++) for(int x=0;x<2;x++){ vec2 i=ci+vec2(x,y); vec2 a=fract(sin(vec2(dot(i,vec2(127.1,311.7)),dot(i,vec2(269.5,183.3))))*43.758); if(a.x<.72) continue; float v=length(g-i-(a-.5)*.4)/(.07+.13*a.y); air=max(air,(1.-smoothstep(.7,1.,v))*(.45+.55*smoothstep(.2,.9,v))); }
  c=mix(c,c*1.12+GUM*lum(k.rgb)*.05,air*.55*smoothstep(.15,.45,ex));
#endif
  // front wall mirrors the scene upright, the far wall mirrors it upside down and dimmer
  vec3 Rr=reflect(vec3(0,0,-1),N), Rb=vec3(-Rr.xy*.8,Rr.z); float f=.045+.62*pow(fr,3.6), gl=mix(.75,1.,thin);
  c+=mirror(u,Rr,mix(2.6,1.3,thin))*f*gl*1.25;
#ifndef LIGHT
  c+=mirror(u,Rb,2.6)*(.030+.10*fr*fr)*exp(-path*.6)*thin;
#endif
  // key light: a soft window with a crisp heart, and its small twin through the wall
  vec3 L=keyDir(k), H=normalize(L+vec3(0,0,1)); vec3 hx=normalize(cross(vec3(0,1,0),H)), hy=cross(H,hx), Nh=normalize(mix(N,N0,.85)); vec2 w=vec2(dot(Nh,hx),dot(Nh,hy)); w.x+=w.y*w.y*1.2; vec2 b=abs(w)-vec2(.075,.115); float box=length(max(b,0.))+min(max(b.x,b.y),0.);
  float win=1.-smoothstep(-.012,.045,box), nh=max(dot(Nh,H),0.);
  vec3 Lb=normalize(vec3(-L.xy*.95,L.z)), Hb=normalize(Lb+vec3(0,0,1)); float nb=max(dot(Nh,Hb),0.);
  c+=k.rgb*(win*mix(.45,.95,thin)*(.75+.25*n2.g)+pow(nh,22.)*.17+pow(nh,240.)*.8)+k.rgb*vec3(1.,.72,.80)*(pow(nb,70.)*.24+pow(nb,500.)*.7)*thin*exp(-path*.5);
  // before it is blown and after it is sucked back the lump sits between the lips; free: how far it may stick out, face heights
  // spot: centre of the mouth and the axis across; mouth: edge of the upper and the lower lip, distance to the corners
  if(free<.5){ vec2 A=(vec2(u.x,1.-u.y)*size-spot.xy)/S; A=vec2(dot(A,spot.zw),dot(A,vec2(-spot.w,spot.z))); float side=A.x<0.?-A.x/mouth.z:A.x/mouth.w, t=side*side, up=mix(mouth.x,corner,t), low=mix(mouth.y,corner,t), gap=min(A.y-up,low-A.y);
    cov*=smoothstep(-.7,.7,(gap+free)*S); c*=mix(.42+.58*smoothstep(0.,.55,(A.y-up)/max(low-up,.002)),1.,smoothstep(.0,.12,free)); }
  o=vec4(sqrt(max(c,0.)),1.)*cov*on; } `

// the wall after the pop: a hole opens, what is left runs away from it, wrinkles and slaps on the face around the mouth
const VS_TEAR = `layout(location=0) in vec2 a; uniform vec2 size; uniform sampler2D lightT, env; uniform int slot; uniform float burst; uniform vec3 hole0; ` + SHAPE + `
out vec3 n, d; out vec2 fall; flat out vec4 k; flat out vec3 amb; // fall: 0 in the air, 1 on the face; across the wrinkles
vec3 torn(vec3 d, out float c){
  d=normalize(d); vec3 g=at(d); float far=acos(clamp(dot(d,hole0),-1.,1.)), th=acos(clamp(d.z,-1.,1.));
  float late=.5+.28*sin(d.x*5.+hole0.x*9.)*sin(d.y*4.+hole0.y*7.)+.22*sin(d.x*11.-d.y*9.+hole0.x*20.); c=smoothstep(.04+.30*late,.50+.42*late,burst); // the flaps do not fall together
  // where it lands: the neck at the mouth, the tip at the edge; the face is a little round and has a nose
  vec2 e=d.xy/max(length(d.xy),1e-3); float r=.31*pow(clamp((3.1416-th)/2.4,0.,1.2),.75); vec2 q=e*r*vec2(1.08,1.)+vec2(0,-.05);
  float h=.10*exp(-dot(q-vec2(0,-.20),q-vec2(0,-.20))/.006)-.55*q.x*q.x+(.022*sin(th*9.+d.x*6.+hole0.x*20.)+.016*sin(atan(d.y,d.x+1e-4)*9.+th*5.))*(1.-burst)+.02;
  vec3 land=M+(axisX*q.x+axisY*q.y+axisZ*h)*S;
  // on the way the slack wall flutters and is thrown out from the hole
  vec3 off=d-hole0*dot(d,hole0); off/=max(length(off),.05); vec3 push=(axisX*off.x+axisY*off.y+axisZ*off.z)*exp(-far*1.1)*shape.x*.55*sin(min(burst*2.6,1.57));
  float air=burst*(1.-c); push+=(axisX*d.x+axisY*d.y+axisZ*d.z)*shape.x*air*(.24*sin(d.x*7.+d.y*4.+burst*9.)*sin(d.y*6.-d.z*5.)+.10*sin(d.x*13.-d.y*10.+burst*14.));
  return mix(g+push,land,c); }
void main(){
  float e=.03, c, c2; vec2 b=vec2(min(a.x,3.05),a.y); float sx=sin(b.x), cx=cos(b.x), sy=sin(b.y), cy=cos(b.y); d=vec3(sx*cy,sx*sy,cx); vec3 p=torn(d,c), q=torn(d+vec3(cx*cy,cx*sy,-sx)*e,c2), r=torn(d+vec3(-sy,cy,0)*e,c2);
  n=cross(q-p,r-p); n/=max(length(n),1e-6); fall=vec2(c,b.y);
  k=texelFetch(lightT,ivec2(slot,0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb; gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);} `
const FS_TEAR = COMMON + `in vec3 n, d; in vec2 fall; flat in vec4 k; flat in vec3 amb; uniform float S, burst, on; uniform vec3 hole0; out vec4 o;
void main(){
  vec3 dd=normalize(d), N=normalize(n); if(N.z<0.) N=-N; vec2 pl=d.xy/(1.4+d.z), u=gl_FragCoord.xy/size;
  // the edge of the hole is ragged: broad tongues, then a fringe; two smaller holes leave strings between them
  vec3 h1=normalize(hole0.zxy*vec3(1.,-1.,.6)+vec3(.35,.10,.55)), h2=normalize(vec3(-hole0.y,hole0.x,.2)-vec3(.35,-.25,-.30));
  float j=(textureLod(noiseT,pl*.34+hole0.xy,1.).g-.5)*1.0+(textureLod(noiseT,pl*.95+hole0.yx,0.).r-.5)*.42, open=1.-pow(1.-burst,1.9);
  float w=min(acos(clamp(dot(dd,hole0),-1.,1.))-open*1.75, min(acos(clamp(dot(dd,h1),-1.,1.))-open*1.05+.16, acos(clamp(dot(dd,h2),-1.,1.))-open*.95+.22))+j*.8*min(burst*4.,1.);
  float fw=max(fwidth(w),1e-4), torn=smoothstep(-fw*.6,fw*.6,w);
  float rim=exp(-w*w/.014), nz=textureLod(noiseT,pl*.8+.3,1.).b, fold=textureLod(noiseT,vec2(fall.y*.32,d.z*.10)+hole0.yz,0.).r;
  vec2 hs=vec2(dFdx(fold+rim*.35),-dFdy(fold+rim*.35))*S*.035*(.4+burst); if(torn<=0.) discard;
  hs/=1.+length(hs)*.8; N=normalize(vec3(N.xy-hs,max(N.z,.15)));
  float T=.16+.30*burst+.45*nz*burst+rim*1.1+.35*smoothstep(.55,.9,fold)*burst, zz=clamp(N.z,.2,1.), path=min(T/zz,T*3.);
  // half of what is behind comes from the picture itself: the wall lies over the face and over the gum that already landed
  vec3 c=flesh(u,N,path,envAt(u,3.)*vec3(.95,.72,.78),k,amb,mix(1.,.86,fold*burst)); float a=mix(.62,1.,1.-exp(-path*2.2));
  vec3 H=normalize(keyDir(k)+vec3(0,0,1)); float nh=max(dot(N,H),0.); vec3 R=reflect(vec3(0,0,-1),N);
  vec3 sheen=mirror(u,R,2.2)*(.05+.6*pow(1.-zz,3.2))+k.rgb*(pow(nh,24.)*.16+pow(nh,150.)*1.1);
  a*=1.-smoothstep(.80,1.,fall.x)*smoothstep(.62,1.,burst); // where it has landed the skin of gum takes over
  o=vec4(sqrt(max(c+sheen,0.)),1.)*torn*on*a; } `

// shreds of the burst wall: thin curled scraps tumbling in the air
const VS_SHRED = `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform sampler2D lightT, env; out vec2 q; flat out vec4 vb, vc, k; flat out vec3 amb; flat out vec3 ax, ay, az; // a: place, radius, blur px; b: angles, seed, aspect; c: motion px, alpha, slot
mat3 rot(vec3 r){ vec3 s=sin(r), c=cos(r); return mat3(c.z,s.z,0,-s.z,c.z,0,0,0,1)*mat3(1,0,0,0,c.x,s.x,0,-s.x,c.x)*mat3(c.y,0,-s.y,0,1,0,s.y,0,c.y); }
void main(){
  vec2 z=vec2(gl_VertexID&1, gl_VertexID>>1)*2.-1.; mat3 m=rot(vec3(1.15*sin(b.x),1.05*sin(b.y),b.z)); if(m[2].z<0.){ m[2]=-m[2]; } ax=m[0]; ay=m[1]; az=m[2]; float g=1.25+a.w/a.z; q=z*g; vb=vec4(a.zw,b.w,c.z); vc=c; k=texelFetch(lightT,ivec2(int(c.w),0),0); amb=textureLod(env,vec2(.5,.6),7.).rgb; amb*=amb;
  float L=length(c.xy); vec2 e=L>.1?c.xy/L:vec2(0,1); vec2 p=(m[0].xy*q.x+m[1].xy*q.y*.8)*a.z; p+=e*dot(p,e)*min(L/a.z,2.)*.5; p+=a.xy; gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);} `
const FS_SHRED = COMMON + `in vec2 q; flat in vec4 vb, vc, k; flat in vec3 amb, ax, ay, az; out vec4 o;
float D(vec2 p, float s, float l){ vec2 w=(textureLod(noiseT,p*.050+s*.37,l).rg-.5)*1.1+(textureLod(noiseT,p*.17+s*.71,l+1.7).ba-.5)*.38; vec2 v=p+w; v.x+=v.y*v.y*(fract(s*7.3)-.5)*1.3; v.x*=1.+2.2*fract(s*3.7); return .60-length(v); }
void main(){
  float s=vb.z, r=vb.x, soft=(1.2+vb.y)/r, l=max(log2(.050*256./r),0.), d=D(q,s,l); float aa=max(soft*.5,fwidth(d)*.8), cov=smoothstep(-aa,aa,d)*vb.w; if(cov<.004) discard;
  float e=.05; vec2 g=vec2(D(q+vec2(e,0),s,l)-d,D(q+vec2(0,e),s,l)-d)/e; float rim=exp(-sq((d-.07)/.06)), l1=lodOf(.13/r), nz=textureLod(noiseT,q*.13+s,l1).r; vec2 h=vec2(textureLod(noiseT,q*.13+s+vec2(.012,0),l1).r-nz,textureLod(noiseT,q*.13+s+vec2(0,.012),l1).r-nz)*7.;
  vec2 cu=q*vec2(.55,-.25)*(fract(s*5.1)*2.-.6)-g*(.07-d)*step(d,.14)*6.-h; vec3 N=normalize(ax*cu.x+ay*cu.y+az*.9); if(N.z<0.) N.z=-N.z; N=normalize(N+vec3(0,0,.12));
  float T=.42+rim*.9+nz*.7; vec2 u=gl_FragCoord.xy/size; vec3 back=lin(texture(cam,u+vec2(N.x,-N.y)*r*.15/size).rgb), c=flesh(u,N,T/max(N.z,.35),back,k,amb,1.); vec3 H=normalize(keyDir(k)+vec3(0,0,1)); float nh=max(dot(N,H),0.);
  c+=k.rgb*(pow(nh,60.)*.7+pow(nh,14.)*.16)+mirror(u,reflect(vec3(0,0,-1),N),2.8)*(.05+.5*pow(max(1.-N.z,0.),3.));
  o=vec4(sqrt(max(c,0.)),1.)*cov; } `

// ---------------------------------------------------------------- GL helpers
function program(gl, head, vertex, fragment) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type); gl.shaderSource(h, head + body); gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + body.slice(0, 160))
    gl.attachShader(p, h); gl.deleteShader(h)
  }
  gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p))
  const u = {}, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS)
  for (let i = 0; i < n; i++) { const name = gl.getActiveUniform(p, i).name; u[name.replace('[0]', '')] = gl.getUniformLocation(p, name) }
  return {p, u}
}
function target(gl, w, h, format, mip) {
  const fb = gl.createFramebuffer(), t = gl.createTexture(); gl.bindFramebuffer(gl.FRAMEBUFFER, fb); gl.bindTexture(gl.TEXTURE_2D, t)
  gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, format, w, h)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
  gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('gum: framebuffer')
  gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); return {fb, tex: t, w, h}
}
function stream(gl, count, sizes, instanced, indices, fixed) {
  let stride = 0; for (const s of sizes) stride += s
  const va = gl.createVertexArray(), bo = gl.createBuffer(), data = fixed ?? new Float32Array(count * stride)
  gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, bo)
  if (fixed) gl.bufferData(gl.ARRAY_BUFFER, data, gl.STATIC_DRAW); else gl.bufferData(gl.ARRAY_BUFFER, data.byteLength, gl.DYNAMIC_DRAW)
  let offset = 0
  for (let i = 0; i < sizes.length; i++) { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, sizes[i], gl.FLOAT, false, stride * 4, offset * 4); if (instanced) gl.vertexAttribDivisor(i, 1); offset += sizes[i] }
  if (indices) { gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, gl.createBuffer()); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, indices, gl.STATIC_DRAW) }
  gl.bindVertexArray(null); return {va, bo, data, stride, n: 0, count: indices ? indices.length : 0}
}
function upload(gl, s) { gl.bindVertexArray(s.va); gl.bindBuffer(gl.ARRAY_BUFFER, s.bo); gl.bufferData(gl.ARRAY_BUFFER, s.data.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, s.data, 0, s.n * s.stride) }
// tileable smooth noise, 4 independent channels, 3 octaves (the same as in the liquid effect)
function noiseTexture(gl) {
  const N = 256, d = new Float32Array(N * N * 4)
  for (let c = 0; c < 4; c++) {
    let lo = 9, hi = -9
    for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) {
      let sum = 0, amp = 1
      for (let cells = 8; cells <= 32; cells *= 2) {
        const u = x / N * cells, v = y / N * cells, i = Math.floor(u), j = Math.floor(v); let a = u - i, b = v - j
        a = a * a * a * (a * (a * 6 - 15) + 10); b = b * b * b * (b * (b * 6 - 15) + 10)
        const x0 = i + c * 101 + cells * 7, x1 = (i + 1) % cells + c * 101 + cells * 7, y0 = j + c * 57, y1 = (j + 1) % cells + c * 57
        sum += amp * mix(mix(hash(x0, y0), hash(x1, y0), a), mix(hash(x0, y1), hash(x1, y1), a), b); amp *= .45
      }
      d[(y * N + x) * 4 + c] = sum; lo = Math.min(lo, sum); hi = Math.max(hi, sum)
    }
    for (let i = c; i < d.length; i += 4) d[i] = (d[i] - lo) / (hi - lo)
  }
  const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, N, N, 0, gl.RGBA, gl.FLOAT, d); gl.generateMipmap(gl.TEXTURE_2D)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR); return t // wrap is REPEAT by default
}

// ---------------------------------------------------------------- one face
class Face {
  constructor(id) { this.id = id; this.forget() }
  forget() {
    this.has = false; this.lost = 0
    this.raw = new Float32Array(478 * 3); this.pts = new Float32Array(POINTS * 2); this.normals = new Float32Array(POINTS * 3)
    this.ox = this.oy = this.vx = this.vy = 0; this.S = 1; this.ex = 1; this.ey = 0; this.f = [0, 0, 1]
    this.wl = this.wr = .1; this.yl = this.yr = this.seam = this.gap = 0
    this.lag = [0, 0]; this.lagV = [0, 0]; this.jelly = [0, 0]; this.jellyV = [0, 0]; this.popAt = null
    this.K = [0, 0, 0, 0]; this.J = 0
  }
  across(i) { return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S }
  down(i) { return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S }

  update(p, dt, t) {
    const raw = this.raw; for (let i = 0; i < raw.length; i++) raw[i] = p[i]
    let xx = raw[454 * 3] - raw[234 * 3], xy = raw[454 * 3 + 1] - raw[234 * 3 + 1], xz = raw[454 * 3 + 2] - raw[234 * 3 + 2]; const xl = Math.hypot(xx, xy, xz) || 1; xx /= xl; xy /= xl; xz /= xl
    let yx = raw[152 * 3] - raw[10 * 3], yy = raw[152 * 3 + 1] - raw[10 * 3 + 1], yz = raw[152 * 3 + 2] - raw[10 * 3 + 2]; const S = Math.hypot(yx, yy, yz) || 1, k = yx * xx + yy * xy + yz * xz
    yx -= xx * k; yy -= xy * k; yz -= xz * k; const yl = Math.hypot(yx, yy, yz) || 1; yx /= yl; yy /= yl; yz /= yl
    let fx = xz * yy - xy * yz, fy = xx * yz - xz * yx, fz = xy * yx - xx * yy // towards the viewer, landmark z is negative there
    this.f = [fx, fy, Math.max(-fz, .15)]
    const ox = (raw[78 * 3] + raw[308 * 3] + raw[13 * 3] + raw[14 * 3]) / 4, oy = (raw[78 * 3 + 1] + raw[308 * 3 + 1] + raw[13 * 3 + 1] + raw[14 * 3 + 1]) / 4, e = Math.hypot(xx, xy) || 1
    this.ex = xx / e; this.ey = xy / e
    const vx = this.has ? (ox - this.ox) / dt : 0, vy = this.has ? (oy - this.oy) / dt : 0
    this.ox = ox; this.oy = oy; this.S = S
    this.wl = Math.max(-this.across(78), .03) * 1.04; this.wr = Math.max(this.across(308), .03) * 1.04; this.yl = this.down(78); this.yr = this.down(308)
    const a = this.down(13), b = this.down(14); this.gap = Math.max(b - a, 0); this.seam = mix(a, b, .28)
    this.swing(dt, vx, vy, t); this.vx = vx; this.vy = vy; this.has = true; this.lost = 0
  }

  // the bubble lags behind the head: a soft pendulum for the whole ball and a faster jelly mode for its wall
  swing(dt, vx, vy, t) {
    const n = Math.ceil(dt * 240), h = dt / n, ax = clamp((vx - this.vx) / dt / this.S, -60, 60), ay = clamp((vy - this.vy) / dt / this.S, -60, 60)
    const big = clamp(size(t), .05, 1), w = mix(30, 13.5, big), w2 = mix(46, 25, big), stop = still(t)
    for (let i = 0; i < n; i++) for (let c = 0; c < 2; c++) {
      const a = c ? ay : ax
      this.lagV[c] += (-w * w * this.lag[c] - 2 * .20 * w * this.lagV[c] - a * .55 - (c ? vy : vx) / this.S * 1.6) * h; this.lag[c] = clamp(this.lag[c] + this.lagV[c] * h, -.16, .16)
      this.jellyV[c] += (-w2 * w2 * this.jelly[c] - 2 * .10 * w2 * this.jellyV[c] - a * 1.1 - this.lagV[c] * 6) * h; this.jelly[c] = clamp(this.jelly[c] + this.jellyV[c] * h, -.09, .09)
    }
    if (stop < 1) for (let c = 0; c < 2; c++) { this.jelly[c] *= .6 + .4 * stop; this.jellyV[c] *= .6 + .4 * stop }
  }

  // a lost face is let go within 0.3 s
  get shown() { return Math.max(0, 1 - this.lost / .3) }

  // the same after the warp
  lipAcross(i) { return ((this.pts[i * 2] - this.ox) * this.ex + (this.pts[i * 2 + 1] - this.oy) * this.ey) / this.S }
  lipDown(i) { return ((this.pts[i * 2 + 1] - this.oy) * this.ex - (this.pts[i * 2] - this.ox) * this.ey) / this.S }

  // the shader warp, picture -> camera, in face units; side: 1 above the lips, 2 below, 0 by the sign
  warp(x, y, side, W, H, out) {
    const [purse, puffs, sucks] = this.K, px = this.ox + (x * this.ex - y * this.ey) * this.S, py = this.oy + (x * this.ey + y * this.ex) * this.S, r2 = x * x + y * y
    const edge = smooth(0, .07, Math.min(px, W - px, py, H - py) / Math.min(W, H)); let qx = x, qy = y
    if (r2 <= .55) {
      const right = x >= 0, w = right ? this.wr : this.wl, c = right ? this.yr : this.yl, far = 1 - smooth(.35, .55, r2)
      for (let n = 0; n < 2; n++) { const ex = qx - (n ? this.wr * 2.25 : -this.wl * 2.25), ey = qy, g = clamp(.40 * puffs * Math.exp(-(ex * ex + ey * ey) / .0135), -.3, .45); qx -= ex * g; qy -= ey * g }
      const s = 1 + .16 * sucks * Math.exp(-(qx * qx + qy * qy) / .055) * far; qx *= s; qy *= s
      const v = qy - this.seam, g = Math.exp(-qx * qx / (w * w * 2.9) - v * v / .0062); qx *= 1 + .80 * purse * g * Math.min(.72 + 2 * Math.abs(v), .90); { const tp = Math.min(Math.abs(qx) / w, 1); qy = this.seam + v * (1 - .26 * purse * g + 1.1 * purse * g * tp * tp) }
      const ax = Math.abs(qx), t = Math.min(ax / w, 1), raise = (c - this.seam) * this.K[3] * t * t * (1 - smooth(w, w * 2.4, ax)), seam = mix(this.seam, c, t * t) - raise, d = qy - seam, up = side ? side === 1 : d < 0, a = Math.max(up ? -d : d, 0), m0 = Math.max(1 - (ax / w) ** 2, 0), p = this.J < 0 ? m0 * (2 - m0) : m0 * (1.55 - .55 * m0)
      const m = up ? .28 * this.J * p * (1 - smooth(.02, .16, a)) : .72 * this.J * p * (1 - smooth(.05, .30, a)); qy = seam + (up ? -1 : 1) * (a - m) + raise * (1 - smooth(.02, .20, a))
    }
    out[0] = mix(x, qx, edge); out[1] = mix(y, qy, edge)
  }

  place(t, W, H) {
    const flat = mix(.42, 1, smooth(.45, .85, Math.min(this.wl, this.wr) / Math.max(this.wl, this.wr))) // on a turned head the far jaw must not be pulled in
    const shown = this.shown; this.K = [purse(t) * flat * shown, puff(t) * shown, suck(t) * shown, 0]; this.J = clamp((gapOf(t) - this.gap) * gapOn(t), -.14, .14) * shown; this.K[3] = Math.max(.85 * purse(t) * flat * shown, .85 * clamp(-this.J / .03, 0, 1))
    const o = [0, 0]
    for (let i = 0; i < POINTS; i++) {
      if (t < T_POP && !LIPS[i]) continue // before the pop only the lips matter
      const sx = this.across(i), sy = this.down(i); let x = sx, y = sy
      if (sx * sx + sy * sy < .6) for (let n = 0; n < 12; n++) { this.warp(x, y, SIDE[i], W, H, o); const dx = sx - o[0], dy = sy - o[1]; x += dx * .62; y += dy * .62; if (Math.abs(dx) + Math.abs(dy) < 2e-5) break }
      this.pts[i * 2] = this.ox + (x * this.ex - y * this.ey) * this.S; this.pts[i * 2 + 1] = this.oy + (x * this.ey + y * this.ex) * this.S
    }
  }

  measureNormals(tri) {
    const n = this.normals, r = this.raw; n.fill(0)
    for (let i = 0; i < tri.length; i += 3) {
      const a = tri[i] * 3, b = tri[i + 1] * 3, c = tri[i + 2] * 3, ux = r[b] - r[a], uy = r[b + 1] - r[a + 1], uz = r[a + 2] - r[b + 2], vx = r[c] - r[a], vy = r[c + 1] - r[a + 1], vz = r[a + 2] - r[c + 2]
      const x = uy * vz - uz * vy, y = uz * vx - ux * vz, z = ux * vy - uy * vx
      for (const k of [a, b, c]) { n[k] += x; n[k + 1] += y; n[k + 2] += z }
    }
    for (let i = 0; i < n.length; i += 3) { const l = Math.hypot(n[i], n[i + 1], n[i + 2]) || 1; n[i] /= l; n[i + 1] /= l; n[i + 2] /= l }
  }
}

// ---------------------------------------------------------------- effect
// seed picks the shape of the gum; without it every show takes its own from where the first face stands
export async function create(gl, W, H, quality = 1, seed = null) {
  if (!gl.getExtension('EXT_color_buffer_float') && !gl.getExtension('EXT_color_buffer_half_float')) throw new Error('gum: no renderable half-float textures')
  const mesh = await (await fetch('/effect/face.json')).json(), triangles = new Uint16Array(mesh.triangles), canon = new Float32Array(mesh.flat), short = Math.min(W, H)
  const light = quality < 1, head = light ? HEAD + LIGHT : HEAD, GUM_TILE = light ? 512 : 1024, RINGS = light ? 30 : 44, SECTORS = light ? 48 : 72, SHREDS = light ? 34 : 54 // GUM_TILE: baked relief of the plastered gum
  const pCopy = program(gl, head, VS_FULL, FS_COPY), pEnv = program(gl, head, VS_FULL, FS_ENV), pLight = program(gl, head, VS_FULL, FS_LIGHT), pBake = program(gl, head, VS_FULL, FS_BAKE), pComp = program(gl, head, VS_COMP, FS_COMP), pSkin = program(gl, head, VS_SKIN, FS_SKIN), pWeb = program(gl, head, VS_WEB, FS_WEB), pRope = program(gl, head, VS_ROPE, FS_ROPE), pBall = program(gl, head, VS_BALL, FS_BALL), pTear = program(gl, head, VS_TEAR, FS_TEAR), pShred = program(gl, head, VS_SHRED, FS_SHRED)
  const noiseT = noiseTexture(gl), k = 256 / Math.max(W, H), env = target(gl, Math.round(W * k), Math.round(H * k), gl.RGBA8, true), lightT = target(gl, FACES, 1, gl.RGBA16F, false), gum = target(gl, GUM_TILE, GUM_TILE, gl.RGBA16F, true)
  const empty = gl.createVertexArray(), slots = Array.from({length: FACES}, (_, i) => new Face(i)); let show = null, lightOn = false
  const smoothClamp = gl.createSampler(); for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smoothClamp, a, b)

  // meshes
  const skin = stream(gl, POINTS, [4, 4, 3], false, triangles), web = stream(gl, (WEB_N + 1) * (WEB_M + 1), [4, 2], false, grid(WEB_N, WEB_M)), ropes = stream(gl, (ROPE_N + 1) * 2 * ROPES.length / 7, [4, 3, 2], false), shreds = stream(gl, SHREDS * FACES, [4, 4, 4], true)
  const ballData = new Float32Array((RINGS + 1) * (SECTORS + 1) * 2)
  for (let j = 0; j <= RINGS; j++) for (let i = 0; i <= SECTORS; i++) { const o = (j * (SECTORS + 1) + i) * 2; ballData[o] = Math.PI * (1 - j / RINGS); ballData[o + 1] = i / SECTORS * Math.PI * 2 } // from the neck to the tip: the nearer part is drawn later
  const ball = stream(gl, 0, [2], false, grid(SECTORS, RINGS), ballData)
  function grid(n, m) { const d = new Uint16Array(n * m * 6); let o = 0; for (let j = 0; j < m; j++) for (let i = 0; i < n; i++) { const a = j * (n + 1) + i, b = a + 1, c = a + n + 1, e = c + 1; d[o++] = a; d[o++] = b; d[o++] = c; d[o++] = b; d[o++] = e; d[o++] = c } return d }

  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const output = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }, triangle = () => gl.drawArrays(gl.TRIANGLES, 0, 3)
  // a new show: its own seed, and the relief of the plastered gum baked for it
  function begin(p) {
    show = seed ?? Math.floor(hash(Math.round(p[13 * 3] * 64), Math.round(p[13 * 3 + 1] * 64)) * 65536); const u = pBake.u, h = i => hash(show, 40 + i)
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.disable(gl.SCISSOR_TEST); output(gum); full(pBake); bind(0, noiseT, u.noiseT)
    gl.uniform4f(u.seed, h(0), h(1), Math.floor(h(2) * 90), Math.floor(h(3) * 90)); gl.uniform2f(u.form, .245 + .030 * h(4), (h(5) - .5) * .30); triangle()
    gl.bindTexture(gl.TEXTURE_2D, gum.tex); gl.generateMipmap(gl.TEXTURE_2D)
  }
  function restart() { show = null; lightOn = false; for (const f of slots) f.forget() }

  const uO = new Float32Array(16), uA = new Float32Array(16), uJ = new Float32Array(16), uK = new Float32Array(16), uB = new Float32Array(16), uV = new Float32Array(16), uSlot = new Int32Array(4), uCheeks = new Float32Array(16)

  function track(faces, dt, t) {
    const used = [0, 0, 0, 0]
    for (const p of faces) {
      const x = (p[13 * 3] + p[14 * 3]) / 2, y = (p[13 * 3 + 1] + p[14 * 3 + 1]) / 2; let best = -1, far = 1e9
      for (let i = 0; i < FACES; i++) { if (used[i] || !slots[i].has) continue; const d = Math.hypot(x - slots[i].ox, y - slots[i].oy) / slots[i].S; if (d < far) { far = d; best = i } }
      if (best < 0 || far > 1.2) best = slots.findIndex((s, i) => !s.has && !used[i])
      if (best < 0) continue; used[best] = 1; slots[best].update(p, dt, t)
    }
    for (let i = 0; i < FACES; i++) if (slots[i].has && !used[i]) slots[i].lost += dt
  }

  // axis of the bubble: the face normal, a little lower because it hangs
  function ballFrame(f, t) {
    const last = t > 4 ? .130 * bump(t, 4.36, 4.50, 4.64, 4.78) : 0, g = t > 4 ? last : size(t), R = f.S * R_MAX * g
    let z = [f.f[0] * .92, f.f[1] * .92 + .05 + .08 * g, f.f[2]]; let l = Math.hypot(...z); z = z.map(v => v / l)
    let x = [f.ex, f.ey, 0]; const k = x[0] * z[0] + x[1] * z[1]; x = [x[0] - z[0] * k, x[1] - z[1] * k, -z[2] * k]; l = Math.hypot(...x); x = x.map(v => v / l)
    const y = [z[1] * x[2] - z[2] * x[1], z[2] * x[0] - z[0] * x[2], z[0] * x[1] - z[1] * x[0]]
    const mx = f.ox - f.ey * f.seam * f.S, my = f.oy + f.ex * f.seam * f.S, ring = Math.min(f.S * mix(.030, .052, smooth(0, .5, g)), R * .72), neck = f.S * .012, sag = .02 + .07 * g
    const lx = f.lag[0] * f.S * g, ly = f.lag[1] * f.S * g, cz = z[2] * R, p = 1 / Math.max(1 - cz / (f.S * LENS), .3)
    return {g, R, x, y, z, mx, my, ring, neck, sag, lx, ly, cx: mx + (z[0] * R + lx * .5) * p, cy: my + (z[1] * R + ly * .5 + sag * R * .4) * p, r: R * p}
  }

  function common(p) { const u = p.u; bind(1, env.tex, u.env); bind(2, noiseT, u.noiseT); bind(3, lightT.tex, u.lightT); gl.uniform2f(u.size, W, H); if (u.envK) gl.uniform2f(u.envK, short / W, short / H) }
  function warpUniforms(u, n) { gl.uniform1i(u.faces, n); gl.uniform4fv(u.fO, uO); gl.uniform4fv(u.fA, uA); gl.uniform4fv(u.fJ, uJ); gl.uniform4fv(u.fK, uK) }

  function drawSkin(f, t) {
    f.measureNormals(triangles); const d = skin.data
    for (let i = 0; i < POINTS; i++) {
      const o = i * 11, cx = canon[i * 2], cy = canon[i * 2 + 1]
      d[o] = f.pts[i * 2]; d[o + 1] = f.pts[i * 2 + 1]; d[o + 2] = f.raw[i * 3]; d[o + 3] = f.raw[i * 3 + 1]; d[o + 4] = cx; d[o + 5] = cy; d[o + 6] = 1 - smooth(.30, .42, Math.abs(cx)); d[o + 7] = 0
      d[o + 8] = f.normals[i * 3]; d[o + 9] = f.normals[i * 3 + 1]; d[o + 10] = f.normals[i * 3 + 2]
    }
    skin.n = POINTS; const u = pSkin.u; gl.useProgram(pSkin.p); common(pSkin); bind(4, gum.tex, u.gumT)
    gl.uniform1f(u.S, f.S); gl.uniform1f(u.show, reveal(t)); gl.uniform1f(u.sl, slurp(t)); gl.uniform1f(u.seen, f.shown); gl.uniform1f(u.time, t); gl.uniform1f(u.flip, f.id & 1 ? -1 : 1); gl.uniform4fv(u.cheek, uCheeks.subarray(f.id * 4, f.id * 4 + 4)); gl.uniform1i(u.slot, f.id)
    upload(gl, skin); gl.enable(gl.CULL_FACE); gl.frontFace(gl.CW); gl.drawElements(gl.TRIANGLES, triangles.length, gl.UNSIGNED_SHORT, 0); gl.disable(gl.CULL_FACE)
  }

  const curve = (ids, x, from, out) => { const n = ids.length - 1, i = clamp(Math.floor(x * n), 0, n - 1), t = x * n - i, a = ids[Math.max(i - 1, 0)] * 2, b = ids[i] * 2, c = ids[i + 1] * 2, d = ids[Math.min(i + 2, n)] * 2
    for (let k = 0; k < 2; k++) { const p = from[a + k], q = from[b + k], r = from[c + k], s = from[d + k]; out[k] = .5 * (2 * q + (r - p) * t + (2 * p - 5 * q + 4 * r - s) * t * t + (3 * q - p - 3 * r + s) * t * t * t) } }
  const c0 = [0, 0], c1 = [0, 0], c2 = [0, 0], c3 = [0, 0]
  function drawWeb(f, t) {
    const d = web.data, wide = (f.wl + f.wr) * f.S
    for (let i = 0; i <= WEB_N; i++) {
      const x = .012 + .976 * i / WEB_N; curve(INNER_UP, x, f.pts, c0); curve(INNER_LOW, x, f.pts, c1); curve(OUTER_UP, x, f.pts, c2); curve(OUTER_LOW, x, f.pts, c3)
      const ax = mix(c0[0], c2[0], .22), ay = mix(c0[1], c2[1], .22), bx = mix(c1[0], c3[0], .22), by = mix(c1[1], c3[1], .22), h = Math.hypot(bx - ax, by - ay)
      for (let j = 0; j <= WEB_M; j++) { const y = j / WEB_M, o = (j * (WEB_N + 1) + i) * 6; d[o] = mix(ax, bx, y); d[o + 1] = mix(ay, by, y); d[o + 2] = (x - .5) * wide; d[o + 3] = y; d[o + 4] = smooth(0, .15, y) * smooth(0, .15, 1 - y); d[o + 5] = h }
    }
    web.n = (WEB_N + 1) * (WEB_M + 1)
    // the net wears out while the lips move; closing the mouth welds a new one
    const again = t > 3.06, wear = again ? .17 + .55 * clamp((t - 3.10) / 1.0, 0, 1) : .06 + .80 * clamp((t - 2.56) / .5, 0, 1) ** .8
    const u = pWeb.u; gl.useProgram(pWeb.p); common(pWeb); bind(0, camNow, u.cam); gl.uniform1f(u.S, f.S); gl.uniform1f(u.seed, (again ? .37 : .12) + f.id * .21 + hash(show, 5)); gl.uniform1f(u.wear, wear); gl.uniform1f(u.born, smooth(2.545, 2.59, t)); gl.uniform1f(u.on, (1 - smooth(4.42, 4.56, t)) * f.shown); gl.uniform1i(u.slot, f.id)
    upload(gl, web); gl.drawElements(gl.TRIANGLES, web.count, gl.UNSIGNED_SHORT, 0)
  }

  // strands of different length; the tip lags behind the head, the strand stretches, then it is pulled back
  function drawRopes(f, t) {
    const d = ropes.data, side0 = f.id & 1 ? -1 : 1; ropes.n = 0; const S = f.S
    for (let i = 0; i < ROPES.length; i += 7) {
      const id = ROPES[i + (f.id & 1)], side = f.id & 1 ? -1 : 1, at = ROPES[i + 3], len = ROPES[i + 2] * (.65 + .7 * hash(show, 60 + i)) * S * (.25 + .75 * smooth(at, at + 1.1, t)) * smooth(at, at + .12, t) * (1 - smooth(4.20, 4.44, t)), rad = ROPES[i + 4] * S * (1 - smooth(4.34, 4.46, t)) * smooth(.004, .040, len / S) * smooth(.30, .55, f.normals[id * 3 + 2]); if (len < 2 || rad < .3) { for (let j = 0; j <= ROPE_N; j++) for (let e = -1; e <= 1; e += 2) ropes.n++; d.fill(0, (ropes.n - (ROPE_N + 1) * 2) * 9, ropes.n * 9); continue }
      const ax = f.pts[id * 2] + ROPES[i + 5] * side * S, ay = f.pts[id * 2 + 1] + ROPES[i + 6] * S, k = .9 + .5 * hash(i, 3), sx = (f.lag[0] * 1.5 * k + .012 * Math.sin(t * 7.3 * k + i)) * S * Math.min(len / S / .14, 1.4), sy = -Math.abs(sx) * .18 + f.lag[1] * .5 * S
      for (let j = 0; j <= ROPE_N; j++) {
        const u = j / ROPE_N, x = ax + sx * u * u, y = ay + (len + sy) * u, tx = 2 * sx * u, ty = len + sy, l = Math.hypot(tx, ty) || 1
        const r = rad * (1.0 * (1 - smooth(.02, .22, u)) + .48 + .16 * Math.sin(u * 11 + i) * smooth(.1, .3, u) + 1.25 * smooth(.72, .93, u)) * Math.sqrt(Math.max(1 - smooth(.93, 1.0, u) ** 2, 0)) * Math.sqrt(smooth(-.01, .07, u))
        for (let e = -1; e <= 1; e += 2) { const o = ropes.n++ * 9; d[o] = x; d[o + 1] = y; d[o + 2] = ty / l; d[o + 3] = -tx / l; d[o + 4] = e; d[o + 5] = r; d[o + 6] = u; d[o + 7] = canon[id * 2] + ROPES[i + 5] * side; d[o + 8] = canon[id * 2 + 1] + ROPES[i + 6] }
      }
    }
    const u = pRope.u; gl.useProgram(pRope.p); common(pRope); bind(0, camNow, u.cam); bind(4, gum.tex, u.gumT); gl.uniform1f(u.flip, side0); gl.uniform1f(u.seen, f.shown); gl.uniform1f(u.S, S); gl.uniform1i(u.slot, f.id); upload(gl, ropes)
    for (let i = 0; i < ROPES.length / 7; i++) gl.drawArrays(gl.TRIANGLE_STRIP, i * (ROPE_N + 1) * 2, (ROPE_N + 1) * 2)
  }

  function setShape(u, f, b, t) {
    gl.uniform1i(u.slot, f.id); gl.uniform3f(u.M, b.mx, b.my, 0); gl.uniform3fv(u.axisX, b.x); gl.uniform3fv(u.axisY, b.y); gl.uniform3fv(u.axisZ, b.z)
    gl.uniform4f(u.shape, b.R, b.ring, b.sag, b.neck); gl.uniform4f(u.lag, b.lx, b.ly, 0, 0); gl.uniform4f(u.jelly, f.jelly[0], f.jelly[1], f.jelly[0] * .7, f.jelly[1] * .5)
    gl.uniform1f(u.S, f.S); gl.uniform1f(u.time, Math.min(t, 2.42)); gl.uniform1f(u.tremble, .011 * bump(t, 2.16, 2.30, 2.36, 2.42)); gl.uniform1f(u.lump, (t > 4 ? 1.5 : 1) * (1 - smooth(.09, .24, b.g)))
  }
  function drawBall(f, b, t, n) {
    const u = pBall.u; gl.useProgram(pBall.p); bind(0, camNow, u.cam); common(pBall); warpUniforms(u, n); setShape(u, f, b, t)
    gl.uniform1f(u.thin, smooth(.08, .80, b.g)); gl.uniform1f(u.on, (t > 4 ? smooth(4.36, 4.42, t) * (1 - smooth(4.72, 4.78, t)) : smooth(T_START, T_START + .05, t)) * f.shown); gl.uniform1f(u.free, t > 4 ? 0 : .5 * smooth(.05, .22, b.g))
    gl.uniform4f(u.spot, f.ox, f.oy, f.ex, f.ey); gl.uniform4f(u.mouth, f.lipDown(13), f.lipDown(14), -f.lipAcross(78), f.lipAcross(308)); gl.uniform1f(u.corner, (f.lipDown(78) + f.lipDown(308)) / 2); gl.uniform2f(u.C, b.mx, b.my)
    gl.bindVertexArray(ball.va); gl.enable(gl.CULL_FACE); gl.frontFace(gl.CW); gl.drawElements(gl.TRIANGLES, ball.count, gl.UNSIGNED_SHORT, 0); gl.disable(gl.CULL_FACE)
  }
  function drawTear(f, b, t) {
    const u = pTear.u, k = clamp((t - T_POP) / POP_LONG, 0, 1), a = hash(show, 11 + f.id) * 6.2832, r = .25 + .45 * hash(show, 21 + f.id), z = Math.sqrt(1 - r * r); gl.useProgram(pTear.p); common(pTear); setShape(u, f, b, t)
    gl.uniform1f(u.burst, k); gl.uniform3f(u.hole0, Math.cos(a) * r, Math.sin(a) * r, z); gl.uniform1f(u.on, (1 - smooth(.88, 1, k)) * f.shown)
    gl.bindVertexArray(ball.va); gl.drawElements(gl.TRIANGLES, ball.count, gl.UNSIGNED_SHORT, 0)
  }

  // closed-form flight: drag and gravity, so any frame can be computed without the previous one
  function buildShreds(t) {
    shreds.n = 0; const s = t - T_POP; if (s < 0 || s > 1.3) return
    for (const f of slots) {
      if (!f.has || !f.popAt) continue; const b = f.popAt, S = b.S
      for (let i = 0; i < SHREDS; i++) {
        const h = j => hash(i * 17 + j, 101 + f.id * 13 + show * 31), lens = i < 12, th = h(0) * 6.2832, u = lens ? h(1) * .34 : .25 + h(1) * .75, dx = Math.cos(th) * u, dy = Math.sin(th) * u, dz = Math.sqrt(Math.max(1 - u * u, 0))
        const born = h(2) * .045, a = s - born; if (a <= 0) continue
        const drag = lens ? 1.2 : 5.5 + 3 * h(3), sp = S * (lens ? .9 + 1.1 * h(4) : 3.2 + 5.2 * h(4)), run = (1 - Math.exp(-drag * a)) / drag, fall = S * 13 * (a / drag - run / drag) * (lens ? .12 : 1)
        const x = b.cx + dx * b.r + dx * sp * run, y = b.cy + dy * b.r + (dy * sp - S * .35) * run + fall, z = b.R * (1 + dz) + (lens ? S * (4.2 + 4 * h(5)) : dz * sp * .35) * run
        const p = 1 / (1 - z / (S * LENS)); if (p < 0 || p > 9) continue
        const X = b.mx + (x - b.mx) * p, Y = b.my + (y - b.my) * p, vx = dx * sp * Math.exp(-drag * a) * p + (x - b.mx) * p * p * (lens ? 1.6 : 0), vy = (dy * sp * Math.exp(-drag * a) + S * (lens ? 1.5 : 13) * run) * p + (y - b.my) * p * p * (lens ? 1.6 : 0)
        const r = S * (lens ? .040 + .040 * h(6) : .012 + .046 * h(6) * h(6)) * p, o = shreds.n * 12, d = shreds.data
        const alpha = (1 - smooth(6.8, 9, p)) * (lens ? 1 : 1 - smooth(.75, 1.2, a)); if (alpha <= 0 || X < -r * 3 || X > W + r * 3 || Y > H + r * 3 || Y < -r * 3) continue
        d[o] = X; d[o + 1] = Y; d[o + 2] = r; d[o + 3] = clamp((p - 1.6) * S * .012, 0, S * .08)
        d[o + 4] = h(7) * 6 + a * (h(8) - .5) * 26; d[o + 5] = h(9) * 6 + a * (h(10) - .5) * 26; d[o + 6] = h(11) * 6 + a * (h(12) - .5) * 14; d[o + 7] = h(13) * 9 + i
        d[o + 8] = vx * .010; d[o + 9] = vy * .010; d[o + 10] = alpha; d[o + 11] = f.id; shreds.n++
      }
    }
  }

  let camNow = null
  function draw(opts) {
    const t = opts.time, dt = clamp(opts.dt, .001, .1), out = opts.target ?? null; camNow = opts.camera; track(opts.faces, dt, t); if (show === null && opts.faces.length) begin(opts.faces[0])
    gl.disable(gl.DEPTH_TEST); gl.disable(gl.STENCIL_TEST); gl.disable(gl.CULL_FACE); gl.disable(gl.BLEND); gl.disable(gl.SCISSOR_TEST); gl.colorMask(true, true, true, true); gl.blendEquation(gl.FUNC_ADD); for (let i = 0; i < 5; i++) gl.bindSampler(i, null)
    const live = t < T_END
    if (live) {
      output(env); full(pEnv); bind(0, camNow, pEnv.u.cam); gl.bindSampler(0, smoothClamp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); triangle(); gl.bindSampler(0, null); gl.bindTexture(gl.TEXTURE_2D, env.tex); gl.generateMipmap(gl.TEXTURE_2D)
      uCheeks.fill(.5); for (const f of slots) if (f.has) for (let j = 0; j < 2; j++) { uCheeks[f.id * 4 + j * 2] = f.raw[CHEEKS[j] * 3] / W; uCheeks[f.id * 4 + j * 2 + 1] = 1 - f.raw[CHEEKS[j] * 3 + 1] / H }
      output(lightT); full(pLight); bind(0, env.tex, pLight.u.env); gl.uniform4fv(pLight.u.cheeks, uCheeks); gl.enable(gl.BLEND); gl.blendColor(0, 0, 0, lightOn ? 1 - Math.exp(-dt * 4) : 1); gl.blendFunc(gl.CONSTANT_ALPHA, gl.ONE_MINUS_CONSTANT_ALPHA); triangle(); gl.disable(gl.BLEND); lightOn = slots.some(f => f.has)
    }
    gl.bindFramebuffer(gl.FRAMEBUFFER, out); gl.viewport(0, 0, W, H); full(pCopy); bind(0, camNow, pCopy.u.cam); gl.bindSampler(0, smoothClamp); triangle()
    if (live) {
      let n = 0; const balls = []; uB.fill(0)
      for (const f of slots) {
        if (!f.has) continue
        if (f.shown <= 0) { if (t < T_POP) f.popAt = null; continue } // nobody here to burst
        f.place(t, W, H); const o = n * 4, b = ballFrame(f, t); balls.push([f, b]); if (t < T_POP) f.popAt = {...b, S: f.S}
        uO.set([f.ox, f.oy, f.S, f.seam], o); uA.set([f.ex, f.ey, f.wl, f.wr], o); uJ.set([f.J, 0, f.yl, f.yr], o); uK.set(f.K, o); uB.set([b.cx, b.cy, b.r, f.shown * smooth(.05, .5, b.g) * (1 - (t < 4 ? smooth(T_POP + .02, T_POP + .20, t) : 0))], o); let ax = 9, bx = -9, ay = 9, by = -9; for (const i of OVAL) { const x = f.across(i), y = f.down(i); ax = Math.min(ax, x); bx = Math.max(bx, x); ay = Math.min(ay, y); by = Math.max(by, y) }
        const mx = (ax + bx) / 2, my = (ay + by) / 2; uV.set([f.ox + (mx * f.ex - my * f.ey) * f.S, f.oy + (mx * f.ey + my * f.ex) * f.S, (bx - ax) / 2 * f.S, (by - ay) / 2 * f.S], o); uSlot[n++] = f.id
      }
      if (n) {
        // the warped faces, only around them
        full(pComp); common(pComp); bind(0, camNow, pComp.u.cam); warpUniforms(pComp.u, n); gl.uniform4fv(pComp.u.ball, uB); gl.uniform4fv(pComp.u.oval, uV); gl.uniform1iv(pComp.u.slot, uSlot); let x0 = W, y0 = H, x1 = 0, y1 = 0
        for (const [f, b] of balls) { const m = Math.max(f.S * .76, b.r * 1.9); x0 = Math.min(x0, f.ox - m); y0 = Math.min(y0, f.oy - m); x1 = Math.max(x1, f.ox + m); y1 = Math.max(y1, f.oy + m) }
        x0 = Math.floor(clamp(x0, 0, W)); x1 = Math.ceil(clamp(x1, 0, W)); y0 = Math.floor(clamp(y0, 0, H)); y1 = Math.ceil(clamp(y1, 0, H)); gl.enable(gl.SCISSOR_TEST); gl.scissor(x0, H - y1, x1 - x0, y1 - y0); triangle(); gl.disable(gl.SCISSOR_TEST)
        gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA)
        for (const [f, b] of balls) {
          if (t > T_POP && t < 4.9) { bind(0, camNow); gl.useProgram(pSkin.p); gl.uniform1i(pSkin.u.cam, 0); drawWeb(f, t); drawSkin(f, t); drawRopes(f, t) }
          if ((t > T_START && t <= T_POP) || (t > 4.36 && t < 4.78)) drawBall(f, b, t, n); else if (t > T_POP && t < T_POP + POP_LONG) drawTear(f, b, t)
        }
        buildShreds(t)
        if (shreds.n) { gl.useProgram(pShred.p); common(pShred); bind(0, camNow, pShred.u.cam); upload(gl, shreds); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, shreds.n) }
        gl.disable(gl.BLEND)
      }
    }
    gl.bindSampler(0, null); gl.bindVertexArray(null); gl.activeTexture(gl.TEXTURE0)
  }
  return {draw, restart}
}
