// "Vomit" face effect. WebGL2 / GLSL ES 3.00, written to be ported verbatim to Android OpenGL ES 3.0.
// CPU: strands of ballistic nodes coupled through a coarse velocity grid, droplets, chin rivulets, verlet drool strings; fixed 1/60 s step.
// GPU: skin film (face UV) -> field splat -> liquid surface -> shading over the face and liquid boxes only.
// Every tuning constant is relative to the face height S (landmark 10 to 152), so small and large faces look the same.

// ---------------------------------------------------------------- constants
const FIELD = 0.5                       // fluid buffers scale relative to the canvas
const TILE = 192, SLOTS = 4             // skin film: one square tile per face
const TX = 0.72, TY0 = -0.16, TY1 = 0.56 // film tile in face units: x in [-TX/2, TX/2], y in [TY0, TY1]
const STEP = 1 / 60                     // fixed simulation step, the rest of the frame is extrapolated
const NODES = 48, STRANDS = 24, CORE = 9 // the first CORE strands are the heavy sheet, the others are fibres
const STRANDS_MANY = 15                 // strands per face when several faces are in the frame
const MAX_SEG = 5200, MAX_DROP = 700, MAX_FREE = 620
const GUSH = [.29, 1.41, 2.39]          // starts of the gushes, s
const LIPS = [[1.08, -.50, .36, .16, 1.1], [1.15, .22, .30, -.12, .7], [1.12, .70, .20, .05, .9], [2.02, -.12, .32, -.20, 1.0], [2.08, .55, .24, .10, .7], [2.0, -.70, .20, .06, .8], [2.94, -.42, .66, .22, .8], [3.0, .30, .92, -.10, 1.2], [2.98, .66, .44, .04, .7]] // threads between the lips: start, place, life, slant, thickness
const INNER = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const CORNERS = [78, 308, 61, 291, 62, 292, 76, 306, 185, 409, 191, 415, 183, 407, 184, 408, 80, 310, 81, 311, 82, 312, 13, 95, 324, 88, 318] // the skin film must not climb here
const UPPER = new Set([191, 80, 81, 82, 13, 312, 311, 310, 415, 185, 40, 39, 37, 0, 267, 269, 270, 409]), LOWER = new Set([95, 88, 178, 87, 14, 317, 402, 318, 324])
const LOWER_IN = [78, 95, 88, 178, 87, 14, 317, 402, 318, 324, 308]
const LOWER_OUT = [61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291]
const CHIN = [150, 149, 176, 148, 152, 377, 400, 378, 379]
const CHEEKS = [205, 425]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]

// ---------------------------------------------------------------- palettes, linear light
export const palettes = {
  // ramp: 6 stops; stripe: 0 - colour follows the flow noise, 1 - colour follows the position across the stream; absorb: filter of the thin clear areas
  natural: {stripe: 0, ramp: [[.125, .180, .018], [.185, .255, .026], [.275, .325, .036], [.43, .395, .045], [.54, .38, .050], [.70, .60, .26]], absorb: [1.9, .62, 4.2], tint: 0, chunk: [[.62, .20, .035], [.66, .50, .17], [.17, .15, .035]]},
  rainbow: {stripe: 1, ramp: [[.80, .020, .06], [.95, .25, .012], [.92, .72, .025], [.07, .60, .09], [.020, .30, .85], [.38, .05, .74]], absorb: [1, 1, 1], tint: 1, chunk: [[1, .85, .9], [1, .95, .6], [.7, .95, 1]]},
}

// ---------------------------------------------------------------- small math
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }
const noise = (x, y) => { const i = Math.floor(x), j = Math.floor(y); let u = x - i, v = y - j; u = u * u * (3 - 2 * u); v = v * v * (3 - 2 * v); return mix(mix(hash(i, j), hash(i + 1, j), u), mix(hash(i, j + 1), hash(i + 1, j + 1), u), v) }
const makeRandom = seed => () => { seed = (seed + 0x6D2B79F5) | 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))

// ---------------------------------------------------------------- timeline
const gush = t => Math.min(1.1, 1.05 * bump(t, .30, .40, .92, 1.36) + .98 * bump(t, 1.42, 1.52, 1.88, 2.3) + .88 * bump(t, 2.4, 2.5, 2.78, 3.2))
const flow = t => Math.max(gush(t), .20 * bump(t, .4, .5, 2.9, 3.25))
// the solid sheet leaves the mouth together with the first drops
const sheet = t => 1.05 * bump(t, .31, .40, .95, 1.34) + 1.0 * bump(t, 1.42, 1.51, 1.92, 2.26) + 1.0 * bump(t, 2.40, 2.49, 2.84, 3.15)
const puff = t => bump(t, .05, .22, .28, .37) + .75 * bump(t, 1.26, 1.37, 1.41, 1.50) + .65 * bump(t, 2.25, 2.35, 2.39, 2.48)
const jaw = t => bump(t, .255, .34, 3.0, 3.6) * (.72 + .28 * gush(t)) * (1 - .5 * bump(t, 1.24, 1.35, 1.40, 1.48) - .45 * bump(t, 2.23, 2.33, 2.38, 2.46)) + .1 * bump(t, 3.3, 3.6, 4.1, 4.6)
const queasy = t => bump(t, .02, .3, 3.6, 4.75)
const fade = t => 1 - smooth(4.35, 4.85, t)

// ---------------------------------------------------------------- shaders
const HEAD = `#version 300 es
precision highp float; precision highp sampler2D;
`
const VS_FULL = HEAD + `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = HEAD + `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `

const FS_ENV = HEAD + `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++){ s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; } o=vec4(s/16.,1);} `

// one texel per face: colour and side of the key light, from the brighter cheek; blended into the old value, so it moves slowly
const FS_LIGHT = HEAD + `uniform sampler2D env; uniform vec4 cheeks[4]; out vec4 o;
void main(){ vec4 k=cheeks[int(gl_FragCoord.x)]; vec3 a=textureLod(env,k.xy,2.).rgb, b=textureLod(env,k.zw,2.).rgb; float la=dot(a,vec3(.3,.6,.1)), lb=dot(b,vec3(.3,.6,.1));
  float side=clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.); vec3 all=textureLod(env,vec2(.5,.6),7.).rgb; all*=all; vec3 c=mix(all,max(a*a,b*b),.35); c/=max(max(c.r,c.g),max(c.b,.02));
  float m=max(la,lb); o=vec4(c*clamp(m*m*3.5+.20,.17,1.35), side); } `

// skin film: slow creep down along gravity, surface-tension smoothing, drying
const FS_FILM = HEAD + `in vec2 uv; uniform sampler2D film, noiseT; uniform vec4 grav[4]; uniform float dt; out vec4 o;
void main(){
  float tile=floor(uv.x*4.); vec2 g=grav[int(tile)].xy; float dry=grav[int(tile)].z;
  vec2 t=vec2(uv.x*4.-tile, uv.y);
  float ch=texture(noiseT, t*vec2(2.6,.5)+tile*.31).r; // dry: evaporation, stops after the last gush, so the stain keeps its outline
  float h0=texture(film, uv).r;
  vec2 v=g*(.004+.05*h0*h0)*(.2+1.6*ch);
  vec2 q=clamp(t-v*dt, .004, .996);
  vec2 e=vec2(1./${TILE * SLOTS}.,1./${TILE}.);
  vec2 s=vec2((q.x+tile)/4., q.y);
  vec4 c=texture(film, s);
  vec4 b=(texture(film,s+vec2(e.x,0))+texture(film,s-vec2(e.x,0))+texture(film,s+vec2(0,e.y))+texture(film,s-vec2(0,e.y)))*.25;
  c=mix(c,b,1.-exp(-dt*18.*dry));
  float m=smoothstep(.0,.03,t.x)*smoothstep(1.,.97,t.x)*smoothstep(1.,.97,t.y);
  o=vec4(max(0.,c.r-dt*dry*(.35+c.r))*m, 0, c.b, 1);
} `
const VS_DAB = HEAD + `layout(location=0) in vec4 a; layout(location=1) in vec4 b; out vec2 q; flat out vec4 v;
void main(){ vec2 c=vec2(gl_VertexID&1, gl_VertexID>>1)*2.-1.; q=c; v=b; vec2 t=a.xy+c*a.zw; gl_Position=vec4((b.x+clamp(t.x,0.,1.))/2.-1., t.y*2.-1., 0,1);} `
const FS_DAB = HEAD + `in vec2 q; flat in vec4 v; out vec4 o; void main(){ float d=dot(q,q); if(d>1.) discard; float k=1.-d; o=vec4(v.y*k*sqrt(k), v.y*k, v.z, 1);} `

const VS_MASK = HEAD + `layout(location=0) in vec2 a; layout(location=1) in vec4 b; uniform vec2 size; out vec4 v; void main(){ v=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);} `
const FS_MASK = HEAD + `in vec4 v; out vec4 o; void main(){ o=v; } `

// field: line-integrated gaussian segments (consecutive segments add up to a seamless cylinder) and blobs
const VS_SEG = HEAD + `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; layout(location=3) in vec4 d; uniform vec2 size;
out vec2 q; flat out vec4 vb, vc; flat out vec4 vd;
void main(){ vec2 k=vec2(gl_VertexID&1, gl_VertexID>>1); vec2 e=a.zw-a.xy; float L=length(e); vec2 x=L>.01?e/L:vec2(0,1); vec2 y=vec2(-x.y,x.x);
  float R=max(b.x,b.y)*2.0; q=vec2(mix(-R,L+R,k.x), mix(-R,R,k.y)); vb=b; vc=c; vd=vec4(L,d.xyz); vec2 p=a.xy+x*q.x+y*q.y;
  gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0,1);} `
// A: F, F*r, F*u, F*age (age, not time: half floats are too coarse for seconds); B: F*colour, F*S, height of the lumps, F of the flowing liquid
const FS_SEG = HEAD + `in vec2 q; flat in vec4 vb, vc; flat in vec4 vd; uniform sampler2D noiseT; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
void main(){ float L=vd.x, F, r, v;
  if(vd.y<.5){ float t=clamp(q.x/max(L,.01),0.,1.); r=mix(vb.x,vb.y,t); v=mix(vb.z,vb.w,t);
    F=exp(-q.y*q.y/(r*r))*(smoothstep(-1.2,1.2,q.x/r)-smoothstep(-1.2,1.2,(q.x-L)/r)); }
  else { r=vb.x; v=vb.z; if(vd.y>1.5){ float an=atan(q.y,q.x); float w=mix(1.,.55+.90*texture(noiseT, vec2(an*.159155+vd.z, vd.z*3.7)).g,smoothstep(.1,1.1,length(q)/r)); float dd=dot(q,q)/(r*r*w*w), k=exp(-dd)*vc.z; if(dd>4.) discard; F=k*.8; A=vec4(F, F*r*.5, 0, 0); B=vec4(F*vc.y, F*vc.w*.001, k*(1.-.55*dd)*smoothstep(4.,2.6,dd)*r/vc.w, 0); return; } // a dome with a valley around it; the flow pattern of the sheet runs over it
    F=exp(-dot(q,q)/(r*r)); }
  F*=vc.z; if(F<.004) discard;
  float w=F*vd.w; A=vec4(F, F*r, w*(vc.x-(vd.y<.5?clamp(q.y/r,-1.6,1.6)*.15:0.)), w*v); B=vec4(F*vc.y, F*vc.w*.001, 0., w);} `

const VS_SKIN = HEAD + `layout(location=0) in vec2 a; layout(location=1) in vec3 b; uniform vec2 size; out vec3 t; void main(){ t=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0,1);} `
const FS_SKIN = HEAD + `in vec3 t; uniform sampler2D film, noiseT; uniform float tile, S, amount, thin; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
void main(){ if(t.x<0.||t.x>1.||t.y<0.||t.y>1.) discard; vec4 f=texture(film, vec2((tile+clamp(t.x,.01,.99))/4., t.y)); float n=texture(noiseT,t.xy*vec2(1.5,.62)+tile*.37).r*.6+texture(noiseT,t.xy*vec2(4.1,1.9)+tile*.21).g*.4; float F=max(f.r-(n-.30)*1.05*(1.-smoothstep(.45,.95,f.r)),0.)*1.3*amount*smoothstep(.0,.6,t.z); if(F<.004) discard;
  float w=texture(noiseT,t.xy*vec2(3.3,1.9)+tile*.43).b*.5+texture(noiseT,t.xy*vec2(5.7,3.4)+tile*.13).a*.5; A=vec4(F, F*S*(.0055+.0075*f.r)*(.10+1.9*w)*thin, 0, 0); B=vec4(F*f.b, F*S*.001, 0, 0);} `

// surface: x - signed height in pixels (negative outside: gives a smooth sub-pixel edge), y - S, z - colour, w - 1 flowing liquid, 0 film and threads
const FS_SURF = HEAD + `in vec2 uv; uniform sampler2D A, B, mask, noiseT; vec2 flowAt(vec2 p){ return texture(A,p).zw/max(texture(B,p).w,1e-4); } uniform vec2 px; uniform float S0, stripe, time; out vec4 o;
void main(){ vec4 a=texture(A,uv); if(a.x<.02){ o=vec4(-.2,S0*.001,.5,0); return; }
  vec4 b=texture(B,uv); float occ=0.; for(int i=0;i<4;i++) occ+=texture(mask, uv+(vec2(i&1,i>>1)-.5)*px*2.6).r*.25;
  float F=a.x*(1.-occ), r=a.y/a.x, wb=smoothstep(.01,.10,b.w/a.x); vec2 fc=a.zw/max(b.w,1e-4); fc.y=time-fc.y; float S=max(b.y/a.x*1000.,1.), col=b.x/a.x;
  vec4 t1=texture(noiseT, vec2(fc.x*.24, fc.y*1.55)), t2=texture(noiseT, vec2(fc.x*.50+.3, fc.y*3.3)); // cells about .12 S and .06 S long
  vec2 h2=px*2., fw=(abs(flowAt(uv+vec2(h2.x,0))-flowAt(uv-vec2(h2.x,0)))+abs(flowAt(uv+vec2(0,h2.y))-flowAt(uv-vec2(0,h2.y))))*S/2600.; // every octave fades before its bumps get smaller than a drop, and where the flow coordinates are torn between layers
  float k1=wb*(1.-smoothstep(.05,.13,fw.x))*(1.-smoothstep(.006,.018,fw.y)), k2=wb*(1.-smoothstep(.03,.08,fw.x))*(1.-smoothstep(.0014,.0046,fw.y)), k3=wb*(1.-smoothstep(.022,.06,fw.x));
  float n1=mix(.5,t1.r,k1), n2=mix(.5,t2.g,k2); float age=time-fc.y, torn=smoothstep(.30,.72,age), tn=texture(noiseT, vec2(fc.x*.34+.7, fc.y*1.5)).b, tn2=texture(noiseT, vec2(fc.x*.8+.1, fc.y*2.9)).r;
  torn=max(torn,(1.-smoothstep(.55,1.7,F))*smoothstep(.10,.30,age)*.6)*mix(.3,1.,smoothstep(.25,.75,abs(fc.x))); F*=mix(1., clamp((tn*.65+tn2*.35-.24-.30*smoothstep(.36,.78,age))*3.2,.01,1.3), torn*max(k1,k3)*.92); // the falling sheet opens into rounded holes, the middle holds longer
  float a1=2.*n1-1., a2=2.*n2-1., fold=sqrt(a1*a1+.03), fold2=sqrt(a2*a2+.04); // rounded lumps with valleys between them
  float q=log(max(F,1e-4)/.30)+wb*(1.0*(fold-.34)+.5*(fold2-.34)), rr=min(r,S*.034), d=q*rr/2.2, Rs=min(r,S*.022);
  float H=d>0. ? Rs*(1.-exp(-2.2*d/Rs)) : 2.2*d;
  float body=smoothstep(.1,1.0,q)*smoothstep(.006,.020,r/S)*smoothstep(4.,9.,r)*wb; // no relief on strands thinner than a few field pixels
  float relief=S*body*(.074*(fold-.34)+.034*(fold2-.34)*k2) + S*.008*body*min(max(q,0.),2.6);
  float lump=b.z*wb*S*.40; H*=1.-.8*occ; if(d>0.) H=max(H+relief+lump*smoothstep(0.,.7,q), H*.5);
  float streak=smoothstep(.50,.72,texture(noiseT, vec2(fc.x*.17+.53, fc.y*.40)).a)*wb, foam=smoothstep(.60,.76,texture(noiseT, vec2(fc.x*.36+.2, fc.y*.9)).g)*smoothstep(.45,.62,t2.b)*k1; // mustard and ochre in broad streaks along the flow, a little cream foam
  float c0=clamp(.24+(fold-.34)*.45+(n2-.5)*.25+(col-.5)*.45,0.,.6), c1=clamp(mix(col,.5+.5*fc.x*.95,wb)+(n1-.5)*.16,0.,1.); c0=mix(c0,.66+(n1-.5)*.4,streak*.85); c0=mix(c0,.96,foam*.6);
  o=vec4(clamp(H,-4.,80.)*.05, S*.001, mix(c0,c1,stripe), wb);} `

const FS_BLUR = HEAD + `in vec2 uv; uniform sampler2D src; uniform vec2 d; out vec4 o;
void main(){ vec2 a=d*1.385, b=d*3.231; float s=max(texture(src,uv).x,0.)*.227; s+=(max(texture(src,uv+a).x,0.)+max(texture(src,uv-a).x,0.))*.316+(max(texture(src,uv+b).x,0.)+max(texture(src,uv-b).x,0.))*.0703; o=vec4(s);} `

const SHADE = `
uniform sampler2D cam, env, noiseT; uniform vec2 size; uniform vec3 ramp[6], absorbK; uniform float tintK;
vec3 lin(vec3 c){ return c*c; } vec3 envAt(vec2 u,float l){ return lin(textureLod(env, clamp(u,.01,.99), l).rgb); } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec3 rampAt(float c){ float x=clamp(c,0.,1.)*4.999; int i=int(x); return mix(ramp[i],ramp[i+1<6?i+1:5],fract(x)); }
// n: normal (y down, z to the viewer); T: thickness / face height; back: what is behind, already refracted; k: key light colour and side
vec3 liquid(vec2 u, vec3 n, float T, float col, float cav, vec3 back, vec4 k){
  vec3 L=normalize(vec3(k.w*.75,-.55,.58)), L2=normalize(vec3(-k.w*.7+.12,-.40,.62)), key=k.rgb, amb=envAt(vec2(.5,.6),7.); vec2 dir=vec2(n.x,-n.y);
  vec3 al=rampAt(col); vec3 filt=mix(absorbK, (1.05-al/max(max(al.r,al.g),al.b))*2.6, tintK);
  float dif=dot(n,L)*.68+.32; dif=.5*(dif+.24+sqrt((dif-.24)*(dif-.24)+.02)); // soft floor: the shadow side of a lump stays green
  vec3 ambient=mix(amb,envAt(u+dir*.12,4.),.45); ambient=mix(vec3(lum(ambient)),ambient,.28)*(.78-.36*n.y);
  vec3 light=(ambient*1.05+mix(vec3(lum(key)),key,.24)*dif*1.36)*cav*.95;
  vec3 tr=exp(-filt*T*170.); float mur=1.-exp(-pow(T/.0085,2.)); 
  vec3 body=al*light; body+=al*mix(vec3(lum(key)),key,.2)*.16*exp(-T*55.)*cav; // light passing through the thinner parts
  vec3 c=mix(back*tr+al*light*.40*(1.-tr), body, mur);
  float gate=smoothstep(.0004,.0036,T)*cav; vec3 R=reflect(vec3(0,0,-1),n), er=mix(envAt(u+vec2(R.x,-R.y)*vec2(.28,.42)+vec2(0,.08),2.5),envAt(u,4.5),.35);
  float fr=.03+.97*pow(1.-clamp(n.z,0.,1.),4.); c=mix(c, er*1.2, min(fr*.8,.55)*gate);
  float nh=max(dot(n,normalize(L+vec3(0,0,1))),0.), nh2=max(dot(n,normalize(L2+vec3(0,0,1))),0.);
  c+=(key*(pow(nh,190.)*2.6+pow(nh,34.)*.20)+mix(amb,key,.3)*pow(nh2,90.)*.55)*gate;
  return c; }
`
const WARP = `
uniform int faces; uniform vec4 fO[4], fA[4], fJ[4]; // O.xy S -, ex.xy w -, jaw puff queasy wet
vec2 warp(vec2 P){ for(int i=0;i<faces;i++){ vec2 O=fO[i].xy; float S=fO[i].z; vec2 ex=fA[i].xy, ey=vec2(-ex.y,ex.x), d=(P-O)/S; if(dot(d,d)>.6) continue;
    vec2 q=vec2(dot(d,ex),dot(d,ey)); float J=fJ[i].x, w=fA[i].z; vec2 s=q;
    for(int k=0;k<3;k++){ float y=s.y, m, g=abs(q.x);
      if(q.y>0.){ y=max(y,0.); g/=w+y*1.15; m=J*max(0.,1.-g*g)*(1.-smoothstep(.04,.42,y)); s.y=q.y-m; }
      else { y=max(-y,0.); g/=w+y*1.0; m=J*.28*max(0.,1.-g*g)*(1.-smoothstep(.02,.15,y)); s.y=q.y+m; } }
    if(q.y>0.) s.y=max(s.y,0.); else s.y=min(s.y,0.);
    float p=fJ[i].y; if(p>.001) for(int k=0;k<2;k++){ vec2 c=vec2(k==0?-.19:.19,.02), e=s-c; float g=exp(-dot(e,e)/.012); s=c+e*(1.-.30*p*g); }
    P=O+(ex*s.x+ey*s.y)*S; } return P; }
`
const VS_COMP = HEAD + `uniform sampler2D lightT; out vec2 uv; flat out vec4 lit[4]; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; for(int i=0;i<4;i++) lit[i]=texelFetch(lightT,ivec2(i,0),0); gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COMP = HEAD + SHADE + WARP + `in vec2 uv; flat in vec4 lit[4]; uniform sampler2D surf, mask, blurT; uniform vec2 px; uniform float amount; uniform int slot[4]; out vec4 o;
void main(){ vec2 P=vec2(uv.x,1.-uv.y)*size; vec2 Q=warp(P); vec2 cu=vec2(Q.x/size.x,1.-Q.y/size.y);
  vec4 m=vec4(0); for(int i=0;i<4;i++) m+=texture(mask, uv+(vec2(i&1,i>>1)-.5)*px*1.3)*.25;
  // light and scale of the nearest face
  vec4 k=vec4(0); float ws=0., near=0., SS=0.; for(int i=0;i<faces;i++){ float d=length(P-fO[i].xy)/fO[i].z, w=1./(.02+d*d*d*d); k+=lit[slot[i]]*w; ws+=w; SS+=fO[i].z*w; near=max(near,1.-smoothstep(.40,.95,d)); } k/=max(ws,1e-4); SS/=max(ws,1e-4);
  vec3 c=lin(texture(cam,cu).rgb);
  // sick pale skin: keeps the light and texture, takes the blood out
  float l=lum(c); c=mix(c, mix(vec3(l),c,.60)*vec3(.97,1.04,.90), m.b*.55);
  vec3 amb=envAt(uv,5.); float depth=m.a/max(m.g,.05);
  vec3 throat=amb*mix(vec3(.045,.011,.008),vec3(.006,.003,.002),smoothstep(.05,.65,depth)); c=mix(c,throat,clamp(m.g,0.,1.));
  // contact shadow, away from the key light
  float b0=texture(blurT,uv).x, b1=texture(blurT, uv+vec2(k.w*.016,.034)*SS/size.y).x; float hs=20./SS; float sh=(1.-exp(-b1*hs*22.))*amount; vec3 dark=1.-.62*near*sh*vec3(.92,1.,1.05); c*=dark;
  vec4 s=texture(surf,uv);
  if(s.x>-.12){
    vec2 e=px*1.5; float S=max(s.y*1000.,1.), x0=texture(surf,uv-vec2(e.x,0)).x, x1=texture(surf,uv+vec2(e.x,0)).x, y0=texture(surf,uv+vec2(0,e.y)).x, y1=texture(surf,uv-vec2(0,e.y)).x;
    float Hp=s.x*20.; float cov=smoothstep(-1.7,2.1,Hp)*amount;
    if(cov>0.){ float T=max((s.x*2.+x0+x1+y0+y1)/6.*20.,0.)/S;
      vec2 g=vec2(x1-x0,y1-y0)*20./(2.*e.x*size.x); vec2 be=vec2(1./240.,1./135.); vec2 mg=vec2(texture(blurT,uv+vec2(be.x,0)).x-texture(blurT,uv-vec2(be.x,0)).x, texture(blurT,uv-vec2(0,be.y)).x-texture(blurT,uv+vec2(0,be.y)).x)*20./16.;
      g=g*.95+mg*1.8; g/=1.+length(g)*.16; vec3 n=normalize(vec3(-g,1.));
      float cav=clamp(1.04-(b0-s.x)*hs*17.,.5,1.12); cav=max(cav*(1.-.40*clamp((b1-b0)*hs*26.,0.,1.)),.74); cav*=mix(1.,.07,smoothstep(.10,.80,depth)*clamp(m.g*1.3,0.,1.)*mix(.45,1.,s.w)); // only valleys and the throat are dark
      vec2 ru=cu+vec2(n.x,-n.y)*vec2(1.,size.x/size.y)*min(T*1.3,.022); vec3 back=lin(texture(cam,ru).rgb)*dark; back=mix(back,throat,clamp(m.g,0.,1.)*.9);
      c=mix(c,liquid(uv,n,T,s.z,cav,back,k),cov); } }
  o=vec4(sqrt(max(c,0.)),1);} `

// small free droplets: analytic, full resolution, stretched along the velocity
const VS_DROP = HEAD + `layout(location=0) in vec4 a; layout(location=1) in vec4 b; layout(location=2) in vec4 c; uniform vec2 size; uniform sampler2D lightT; out vec2 q; flat out vec4 vb, vc, k; out vec2 u; flat out vec2 ax;
void main(){ vec2 z=vec2(gl_VertexID&1, gl_VertexID>>1)*2.-1.; float L=length(a.zw); q=z*(1.12+1.2/b.x); vec2 x=L>.01?a.zw/L:vec2(0,1), y=vec2(-x.y,x.x); ax=x; vb=vec4(b.xyz,L); vc=c; k=texelFetch(lightT,ivec2(int(c.z),0),0);
  vec2 p=a.xy+x*q.x*(b.x+L)+y*q.y*b.x; u=vec2(p.x/size.x,1.-p.y/size.y); gl_Position=vec4(u*2.-1.,0,1);} `
const FS_DROP = HEAD + SHADE + `in vec2 q, u; flat in vec4 vb, vc, k; flat in vec2 ax; uniform sampler2D surf; uniform vec3 chunkC[3]; out vec4 o;
void main(){ float r=vb.x, S=vb.y; vec2 y=vec2(-ax.y,ax.x);
  if(vc.w>.5){ // a piece of food: crisp faceted edge, own light, dark contact line, partly under the slime
    float an=atan(q.y,q.x)*.159155, w=.78+.60*(texture(noiseT,vec2(an*.5+vc.x,vc.x*3.)).g-.5)+.20*(texture(noiseT,vec2(an*1.3+vc.x*2.,vc.x*5.)).b-.5), d=length(q*vec2(1.,1.28))/w, e=.9/r;
    float cov=(1.-smoothstep(1.-e,1.+e,d))*vc.y; if(cov<=0.) discard; vec2 nu=q*.10+vc.x*7.; float st=.012; vec2 bump=vec2(texture(noiseT,nu+vec2(st,0)).r-texture(noiseT,nu-vec2(st,0)).r,texture(noiseT,nu+vec2(0,st)).r-texture(noiseT,nu-vec2(0,st)).r);
    vec2 g=q*(.35+.9*smoothstep(.45,1.,d))-bump*2.2; vec3 n=normalize(vec3(ax*g.x+y*g.y,.85)); vec3 L=normalize(vec3(k.w*.75,-.55,.58)), key=k.rgb, amb=envAt(vec2(.5,.6),7.); float gl=lum(key);
    float slime=smoothstep(.50,.56,texture(noiseT,q*.055+vc.x*3.+.4).b+q.y*.10); vec3 al=chunkC[int(vc.w+.5)-1]*(.80+.45*texture(noiseT,nu*2.3).g);
    vec3 c=al*(mix(vec3(lum(amb)),amb,.4)*1.1+mix(vec3(gl),key,.25)*clamp(dot(n,L)*.85+.15,0.,1.)*1.5); c*=1.-.62*smoothstep(1.-3.2*e,1.-e*.6,d); // contact line
    c+=key*(pow(max(dot(n,normalize(L+vec3(0,0,1))),0.),60.)*.9); o=vec4(sqrt(max(c,0.)),cov*(1.-slime)); return; }
  float a=vc.y*(1.-smoothstep(-.02,.10,texture(surf,u).x)); if(a<.01) discard;
  float w=mix(1.,.72+.5*texture(noiseT,vec2(atan(q.y,q.x)*.159155+vc.x,vc.x*3.)).g,.8), d=length(q)/sqrt(w)*(1.+.22*q.x*smoothstep(0.,2.,vb.w/r)); // tail behind, blunt head
  float e=.9/r+.22*min(vb.w/r*.3,1.); float cov=1.-smoothstep(1.-e,1.+e*.6,d); if(cov<=0.) discard; d=min(d,1.); float z=sqrt(max(0.,1.-d*d)); vec3 n=normalize(vec3(ax*q.x+y*q.y, z+.2));
  float T=r*z*1.1/S; vec2 ru=u-vec2(n.x,-n.y)*r*1.2/size; vec3 back=lin(texture(cam,ru).rgb); vec3 c=liquid(u,n,T+.005,vb.z,1.,back,k); o=vec4(sqrt(c),cov*a); } `

// ---------------------------------------------------------------- GL helpers
function program(gl, v, f) { const p = gl.createProgram(); for (const [t, s] of [[gl.VERTEX_SHADER, v], [gl.FRAGMENT_SHADER, f]]) { const h = gl.createShader(t); gl.shaderSource(h, s); gl.compileShader(h); if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + s.slice(0, 200)); gl.attachShader(p, h) }
  gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p)); const u = {}, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); for (let i = 0; i < n; i++) { const a = gl.getActiveUniform(p, i).name; u[a.replace('[0]', '')] = gl.getUniformLocation(p, a) } return {p, u} }
function target(gl, w, h, formats, mip) { const tex = formats.map(f => { const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t); gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, f, w, h)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE); return t })
  const fb = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, fb); tex.forEach((t, i) => gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, t, 0)); gl.drawBuffers(tex.map((_, i) => gl.COLOR_ATTACHMENT0 + i))
  const s = gl.checkFramebufferStatus(gl.FRAMEBUFFER); if (s !== gl.FRAMEBUFFER_COMPLETE) throw new Error('fbo ' + s); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); return {fb, tex, w, h} }
// interleaved float buffer; sizes = components per attribute
function stream(gl, floats, sizes, instanced) { const va = gl.createVertexArray(), bo = gl.createBuffer(), data = new Float32Array(floats), stride = sizes.reduce((a, b) => a + b, 0); gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, bo); gl.bufferData(gl.ARRAY_BUFFER, data.byteLength, gl.DYNAMIC_DRAW)
  let o = 0; sizes.forEach((s, i) => { gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, s, gl.FLOAT, false, stride * 4, o * 4); if (instanced) gl.vertexAttribDivisor(i, 1); o += s }); gl.bindVertexArray(null); return {va, bo, data, stride, n: 0} }
function upload(gl, s) { gl.bindVertexArray(s.va); gl.bindBuffer(gl.ARRAY_BUFFER, s.bo); gl.bufferSubData(gl.ARRAY_BUFFER, 0, s.data, 0, s.n * s.stride) }

// tileable smooth noise, 4 independent channels; 16F because it is stretched a lot along the flow (8 bits show steps)
function noiseTexture(gl) { const N = 256, d = new Float32Array(N * N * 4), fields = []
  for (let c = 0; c < 4; c++) { const f = new Float32Array(N * N); let amp = 1; for (const cells of [8, 16, 32]) { for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) { const u = x / N * cells, v = y / N * cells, i = Math.floor(u), j = Math.floor(v); let a = u - i, b = v - j; a = a * a * a * (a * (a * 6 - 15) + 10); b = b * b * b * (b * (b * 6 - 15) + 10); const H = (p, q) => hash((p % cells) + c * 101 + cells * 7, (q % cells) + c * 57); f[y * N + x] += amp * mix(mix(H(i, j), H(i + 1, j), a), mix(H(i, j + 1), H(i + 1, j + 1), a), b) } amp *= .45 }
    let lo = 9, hi = -9; for (const v of f) { lo = Math.min(lo, v); hi = Math.max(hi, v) } for (let i = 0; i < f.length; i++) f[i] = (f[i] - lo) / (hi - lo); fields.push(f) }
  for (let i = 0; i < N * N; i++) for (let c = 0; c < 4; c++) d[i * 4 + c] = fields[c][i]
  const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t); gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, N, N, 0, gl.RGBA, gl.FLOAT, d); gl.generateMipmap(gl.TEXTURE_2D)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR); return t }

// ---------------------------------------------------------------- one face
const NF = 15 // node: x y z vx vy vz r0 L0 tEmit age col link seed lump food
class Face {
  constructor(id) { this.id = id; const rnd = this.random = makeRandom(7919 * (id + 1)); this.pts = new Float32Array(468 * 2); this.canon = null; this.has = false; this.lost = 0
    this.nodes = new Float32Array(STRANDS * NODES * NF); this.head = new Int32Array(STRANDS); this.len = new Int32Array(STRANDS); this.run = new Int32Array(STRANDS)
    // sheet strands lie side by side; fibres are spread by the golden ratio, so any first N of them cover the width evenly
    this.strand = Array.from({length: STRANDS}, (_, i) => { const core = i < CORE, j = i - CORE, s = core ? [-.36, .38, .01, -.92, .92, -.64, .66, -.18, .20][i] : ((j * .61803 + .3 + .1 * rnd()) % 1) * 2 - 1
      return {core, s: clamp(s, -1, 1), layer: core ? .35 + .3 * rnd() : rnd(), seed: rnd() * 100, size: core ? .85 + .35 * rnd() : .34 * (1 - rnd() * .93) ** -.42, sp: 0, sd: 0, dn: 0, delay: core ? [0, .035, .01, .05, .02, .045, .0, .03, .02][i] + .01 * rnd() : .05 + .07 * rnd(), wild: rnd(), late: [.04, .08, .0, .20, .24, .18, .14, .02, .05][i % 9], taper: 4 + rnd() * 7} })
    this.runners = null; this.ropes = null; this.gw = 28; this.gh = 40; this.row = new Float32Array(40); this.grid = new Float32Array(28 * 40 * 3); this.mv = [0, 0]; this.nextLump = this.nextFood = 0 }
  // landmarks -> stable frame: O mouth centre, ex/ey axes on screen, S face height, f face normal
  update(p, dt) {
    const P = i => [p[i * 3], p[i * 3 + 1], p[i * 3 + 2]], sub = (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]], dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2], len = a => Math.hypot(...a), norm = a => { const l = len(a) || 1; return [a[0] / l, a[1] / l, a[2] / l] }
    const X = norm(sub(P(454), P(234))); let Y = sub(P(152), P(10)); const S = len(Y); const k = dot(Y, X); Y = norm([Y[0] - X[0] * k, Y[1] - X[1] * k, Y[2] - X[2] * k])
    const Z = [X[1] * Y[2] - X[2] * Y[1], X[2] * Y[0] - X[0] * Y[2], X[0] * Y[1] - X[1] * Y[0]] // away from the viewer
    const c0 = P(78), c1 = P(308), u = P(13), l = P(14), O = [(c0[0] + c1[0] + u[0] + l[0]) / 4, (c0[1] + c1[1] + u[1] + l[1]) / 4, 0]
    const e = Math.hypot(X[0], X[1]); this.ex = [X[0] / e, X[1] / e]
    this.dx = this.has ? O[0] - this.O[0] : 0; this.dy = this.has ? O[1] - this.O[1] : 0; this.mv = [this.dx / dt, this.dy / dt]
    this.prevO = this.has ? this.O : O; this.O = O; this.S = S; this.f = [-Z[0], -Z[1], -Z[2]]; this.raw = p
    this.w = Math.hypot(c1[0] - c0[0], c1[1] - c0[1]) / 2 / S * 1.02
    if (!this.canon) { this.canon = new Float32Array(468 * 2); for (let i = 0; i < 468; i++) { const d = [p[i * 3] - O[0], p[i * 3 + 1] - O[1], p[i * 3 + 2] - (c0[2] + c1[2] + u[2] + l[2]) / 4]; this.canon[i * 2] = dot(d, X) / S; this.canon[i * 2 + 1] = dot(d, Y) / S } }
    this.has = true }
  // way from the inner lower lip over the chin; l: -1..1 across, k: 0 inner lip, .14 lip edge, 1 jaw line; from: canon (film) or pts (screen)
  path(l, k, from) { const at = (ids, x) => { const n = ids.length - 1, i = clamp(Math.floor(x * n), 0, n - 1), t = clamp(x * n - i, 0, 1), a = ids[i] * 2, b = ids[i + 1] * 2; return [mix(from[a], from[b], t), mix(from[a + 1], from[b + 1], t)] }
    const a = at(LOWER_IN, .5 + l * .41), b = at(LOWER_OUT, .5 + l * .41), c = at(CHIN, .5 + l * .34), L = (p, q, t) => [mix(p[0], q[0], t), mix(p[1], q[1], t)]; return k < .14 ? L(a, b, k / .14) : L(b, c, (k - .14) / .86) }
  // forward version of the shader jaw warp
  place(J) { const p = this.raw, O = this.O, S = this.S, ex = this.ex, w = this.w
    for (let i = 0; i < 468; i++) { const dx = (p[i * 3] - O[0]) / S, dy = (p[i * 3 + 1] - O[1]) / S, qx = dx * ex[0] + dy * ex[1]; let qy = -dx * ex[1] + dy * ex[0]; if (UPPER.has(i)) qy = Math.min(qy, -.0005); else if (LOWER.has(i)) qy = Math.max(qy, .0005) // on a closed mouth the lips may cross the middle line by a pixel
      if (qy > 0) { const g = Math.abs(qx) / (w + qy * 1.15); qy += J * Math.max(0, 1 - g * g) * (1 - smooth(.04, .42, qy)) } else { const g = Math.abs(qx) / (w - qy); qy -= J * .28 * Math.max(0, 1 - g * g) * (1 - smooth(.02, .15, -qy)) }
      this.pts[i * 2] = O[0] + (qx * ex[0] - qy * ex[1]) * S; this.pts[i * 2 + 1] = O[1] + (qx * ex[1] + qy * ex[0]) * S } }
}

// ---------------------------------------------------------------- effect
export async function create(gl, W, H, palette = palettes.natural) { // palette: 'natural', 'rainbow' or an object of the same shape
  if (typeof palette === 'string') palette = palettes[palette] ?? palettes.natural
  // blending into 16-bit float targets is required; on ES 3.0 it comes with one of these extensions
  if (!gl.getExtension('EXT_color_buffer_half_float') & !gl.getExtension('EXT_color_buffer_float')) throw new Error('vomit effect: no renderable half-float textures')
  const triangles = (await (await fetch('/data/triangles.json')).json()).flat()
  const R16 = gl.RGBA16F, R8 = gl.RGBA8, fw = Math.round(W * FIELD), fh = Math.round(H * FIELD)
  const pCopy = program(gl, VS_FULL, FS_COPY), pEnv = program(gl, VS_FULL, FS_ENV), pLight = program(gl, VS_FULL, FS_LIGHT), pFilm = program(gl, VS_FULL, FS_FILM), pDab = program(gl, VS_DAB, FS_DAB), pMask = program(gl, VS_MASK, FS_MASK), pSeg = program(gl, VS_SEG, FS_SEG), pSkin = program(gl, VS_SKIN, FS_SKIN), pSurf = program(gl, VS_FULL, FS_SURF), pBlur = program(gl, VS_FULL, FS_BLUR), pComp = program(gl, VS_COMP, FS_COMP), pDrop = program(gl, VS_DROP, FS_DROP)
  const env = target(gl, 256, 144, [R8], true), lightT = target(gl, 4, 1, [R16]), film = [target(gl, TILE * SLOTS, TILE, [R16]), target(gl, TILE * SLOTS, TILE, [R16])], mask = target(gl, fw, fh, [R8]), field = target(gl, fw, fh, [R16, R16]), surf = target(gl, fw, fh, [R16]), blur = [target(gl, 240, 135, [R16]), target(gl, 240, 135, [R16])]
  const noiseT = noiseTexture(gl), empty = gl.createVertexArray()
  const segs = stream(gl, MAX_SEG * 16, [4, 4, 4, 4], true), dabs = stream(gl, 900 * 8, [4, 4], true), drops = stream(gl, MAX_DROP * 12, [4, 4, 4], true), maskV = stream(gl, 4 * 400 * 6, [2, 4], false), toneV = stream(gl, 468 * 6, [2, 4], false), skinV = stream(gl, 468 * 5, [2, 3], false)
  const triBuf = gl.createBuffer(), triIdx = new Uint16Array(triangles)
  gl.bindVertexArray(skinV.va); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, triBuf); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, triIdx, gl.STATIC_DRAW); gl.bindVertexArray(toneV.va); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, triBuf); gl.bindVertexArray(null)
  const ovalSet = new Set(OVAL), innerSet = new Set(INNER), cornerSet = new Set(CORNERS), stripe = palette.stripe
  const slots = [0, 1, 2, 3].map(i => new Face(i)), free = [] // free droplets of all faces
  let simTime = 0, rest = 0, filmI = 0, lightOn = false, many = false

  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); gl.uniform1i(loc, unit) }
  const full = (prog, t) => { gl.bindFramebuffer(gl.FRAMEBUFFER, t ? t.fb : null); gl.viewport(0, 0, t ? t.w : W, t ? t.h : H); gl.useProgram(prog.p); gl.bindVertexArray(empty) }

  // ---------- tracking: detector order is not stable, match by distance
  function track(faces, dt) { const used = new Set()
    for (const p of faces) { const x = p[3], y = p[4]; let best = null, bd = 1e9; for (const s of slots) { if (used.has(s)) continue; const d = s.has ? Math.hypot(x - s.raw[3], y - s.raw[4]) / s.S : 1.2; if (d < bd) { bd = d; best = s } } if (best) { used.add(best); if (bd > 1.3 && best.has) continue; best.update(p, dt); best.lost = 0 } }
    for (const s of slots) if (s.has && !used.has(s)) { s.lost += dt; s.dx = s.dy = 0; s.mv = [0, 0]; s.prevO = s.O }
    many = slots.filter(s => s.has).length > 1 }

  // ---------- emission and motion
  const drop = (face, x, y, z, vx, vy, vz, r, col, kind = 0) => { if (free.length < MAX_FREE) free.push({face, x, y, z, vx, vy, vz, r, col, kind, age: 0, seed: face.random()}) }
  const power = (rnd, lo, hi, a) => { const u = rnd(), k = (lo / hi) ** a; return lo * (1 - u * (1 - k)) ** (-1 / a) } // Pareto sizes: a lot of mist, few big drops
  // a torn piece of liquid breaks into a group flying almost together
  function cluster(f, x, y, z, vx, vy, vz, n, big, col, spread = 1) { const S = f.S, rnd = f.random; for (let i = 0; i < n; i++) { const e = (rnd() - .5) * .035, a = (rnd() + rnd() - 1) * S * .75 * spread, b = (rnd() + rnd() - 1) * S * .70 * spread, m = .55 + .75 * rnd(); drop(f, x + vx * e, y + vy * e, z, vx * m + a, vy * m + b, vz * m, power(rnd, S * .0025, S * big, .85), clamp(col + (stripe ? 0 : .35 * (rnd() - .5)), 0, stripe ? 1 : .75)) } }
  const tintOf = (f, s, t, c) => stripe ? .5 + .47 * s : clamp(.50 + 1.0 * (noise(t * 1.7, c * 7.7) - .5) + .5 * (noise(t * 1.1, 5) - .5), .05, .75)

  function burst(f, t, ox, oy, ex, ey) { const S = f.S, rnd = f.random
    for (let g = 0; g < 3; g++) { const e = t - GUSH[g]; if (e < 0 || e > .16) continue; const amount = [1, .62, .52][g] * (many ? .7 : 1)
      for (let q = 0; q < 2; q++) if (rnd() < .52 * amount * (1 - e * 3.5)) { const a = (rnd() + rnd() - 1) * 1.15 + .55 * (hash(g * 7 + 3, f.id * 5 + Math.floor(e * 24)) - .5), s = clamp(a * .8, -1, 1), sp = S * (1.3 + 4.2 * rnd() ** 1.6) * (1 - e * 2.2), q = s * f.w * .7 * S, side = sp * Math.sin(a) * .62, dn = sp * (-.02 + .50 * rnd())
        cluster(f, ox + ex[0] * q, oy + ex[1] * q + S * .012, -S * .05, ex[0] * side + f.f[0] * sp * .60, ex[1] * side + dn, -f.f[2] * sp * .75, 2 + Math.floor(rnd() * 4), .021, tintOf(f, s, t, g + s * 3)) } } }

  function emit(f, t, k) {
    const S = f.S, g = gush(t), rnd = f.random, ox = mix(f.prevO[0], f.O[0], k), oy = mix(f.prevO[1], f.O[1], k), ex = f.ex, ey = [-ex[1], ex[0]], lip = id => ((f.pts[id * 2] - f.O[0]) * ey[0] + (f.pts[id * 2 + 1] - f.O[1]) * ey[1]) / S, top = lip(13) * .8, low = lip(14) - .004
    burst(f, t, ox, oy, ex, ey)
    const total = many ? STRANDS_MANY : STRANDS, pulse = noise(t * 6.1, f.id * 13 + 2), sway = noise(t * 1.9, f.id * 9 + 3) - .5; let push = 0; for (const a of GUSH) push = Math.max(push, bump(t, a - .02, a + .01, a + .12, a + .34)); const gs = Math.max(g, push * .95) // the first liquid is the fastest: nothing overtakes it and curls
    for (let i = 0; i < total; i++) { const st = f.strand[i], td = t - st.delay
      let amount; if (st.core) { const p = sheet(td), late = sheet(td + .03) < p ? st.late : 0; amount = p * smooth(late - .02, late + .45, p) * (.78 + .42 * noise(t * 9.5, st.s * 1.3 + f.id * 9)) * (Math.abs(st.s) < .4 ? 1 : smooth(.10, .32, noise(t * 3.1, st.s * 1.6 + 7) + g * .45)) }
      else amount = flow(td) * smooth(.30, .56, noise(t * 3.3, st.seed) + g * .33 + push * .15 - Math.abs(st.s) * .10) * (.45 + .9 * noise(t * 7.3, st.seed * 1.7))
      if (amount < .07) { f.run[i] = 0; continue }
      const s = clamp(st.s + (st.core ? .16 : .34) * (noise(t * 2.3, st.seed) - .5), -1.05, 1.05), a = s * f.w * .74, b = mix(top, low, mix(.50 + .40 * st.layer, .95, 1 - smooth(.15, .55, g))) * (1 - .45 * s * s)
      const cn = noise(t * 2.4, st.seed * .13 + f.id), sp0 = (1 + .75 * push) * (.62 + 1.25 * gs) * (st.core ? .72 + .50 * pulse + .32 * noise(t * 5.7, st.s * .9 + 31) : .55 + .42 * cn + .42 * pulse + .44 * noise(t * 5.7, st.seed * 1.9))
      const fan = st.core ? .20 + .42 * gs : .16 + (.42 + .40 * st.wild) * gs, sd0 = s * fan + (noise(t * 5.1 + 9, st.core ? st.s * .8 + 60 : st.seed * 2.3) - .5) * (st.core ? .20 : .62) * (.6 + .4 * gs) + sway * .55, dn0 = (1 + 1.5 * push) * (st.core ? .80 + .45 * noise(st.s * 2.2 + 5, t * 1.3 + f.id * 3) : 1) * (.12 + .26 * gs + .26 * st.layer + .26 * (pulse - .5))
      const run = ++f.run[i], old = (i * NODES + f.head[i]) * NF, h = f.head[i] = (f.head[i] + 1) % NODES, o = (i * NODES + h) * NF, n = f.nodes; f.len[i] = Math.min(NODES, f.len[i] + 1)
      // neighbours of one run leave almost in the same direction, and never faster than the liquid in front of them
      const low1 = run > 1 ? 1 - Math.exp(-STEP / (run < 9 ? .09 : .04)) : 1; st.sp += (sp0 - st.sp) * low1; st.sd += (sd0 - st.sd) * low1; st.dn += (dn0 - st.dn) * low1; if (run > 1 && run < 16) st.dn = Math.min(st.dn, n[old + 4] / S - ex[1] * st.sd)
      const sp = S * st.sp, side = S * st.sd, down = S * st.dn
      n[o] = ox + (ex[0] * a + ey[0] * b) * S; n[o + 1] = oy + (ex[1] * a + ey[1] * b) * S; n[o + 2] = -S * .05
      n[o + 3] = ex[0] * side + f.f[0] * sp * .75; n[o + 4] = ex[1] * side + down; n[o + 5] = -f.f[2] * sp * 1.1
      n[o + 6] = S * (st.core ? .0345 : .0195) * st.size * Math.min(amount, 1.2) ** (st.core ? .95 : .5) * (.72 + .55 * noise(t * 8, st.seed * 3)) * (st.core ? mix(.6, 1, smooth(0, 4, run)) : mix(.16, 1, smooth(0, st.taper, run))) // thin leading end of the fibres
      n[o + 7] = Math.hypot(n[o + 3], n[o + 4], n[o + 5]) * STEP; n[o + 8] = t; n[o + 9] = 0; n[o + 10] = tintOf(f, s, t, st.core ? i % 3 : i); n[o + 11] = run > 1 ? 1 : 0; n[o + 12] = rnd(); n[o + 13] = n[o + 14] = 0
      if (st.core && g > .45 && t > f.nextLump && rnd() < .3) { f.nextLump = t + .045 + .05 * rnd(); n[o + 13] = S * (.034 + .034 * rnd()) }
      else if (st.core && g > .35 && Math.abs(s) < .85 && t > f.nextFood && rnd() < .3) { f.nextFood = t + .022 + .035 * rnd(); n[o + 14] = 1 + rnd() * 2.999 }
      if (!st.core && rnd() < .020 * g) cluster(f, n[o], n[o + 1], n[o + 2], n[o + 3] * 1.1 + s * S * .25, n[o + 4], n[o + 5] * 1.1, 2 + Math.floor(rnd() * 3), .011, n[o + 10]) }
  }
  const project = (f, x, y, z, out) => { const p = 1 / (1 - clamp(z / (3.4 * f.S), -.2, .5)); out[0] = f.O[0] + (x - f.O[0]) * p; out[1] = f.O[1] + (y - f.O[1]) * p; out[2] = p }

  function stepFace(f, dt) { const S = f.S, G = f.grid, gw = f.gw, gh = f.gh, cell = S * .075, gx = f.O[0] - gw * cell / 2, gy = f.O[1] - cell * 3, n = f.nodes, g = S * 5.2, hx = f.mv[0] * dt, hy = f.mv[1] * dt
    // particle -> grid: mass and momentum; the coarse grid is what makes neighbouring strands move as one liquid
    G.fill(0); const each = fn => { for (let i = 0; i < STRANDS; i++) for (let j = 0; j < f.len[i]; j++) fn((i * NODES + (f.head[i] - j + NODES) % NODES) * NF, i) }
    each(o => { const u = (n[o] - gx) / cell - .5, v = (n[o + 1] - gy) / cell - .5, i = Math.floor(u), j = Math.floor(v); if (i < 0 || j < 0 || i >= gw - 1 || j >= gh - 1) return; const a = u - i, b = v - j
      for (let k = 0; k < 4; k++) { const w = ((k & 1) ? a : 1 - a) * ((k >> 1) ? b : 1 - b), c = ((j + (k >> 1)) * gw + i + (k & 1)) * 3; G[c] += w; G[c + 1] += w * n[o + 3]; G[c + 2] += w * n[o + 4] } })
    const row = f.row; for (let j = 0; j < gh; j++) { let m = 0, x = 0; for (let i = 0; i < gw; i++) { const w = G[(j * gw + i) * 3]; m += w; x += w * i } row[j] = m > .5 ? gx + (x / m + .5) * cell : NaN }
    for (let c = 0; c < gw * gh * 3; c += 3) if (G[c] > 1e-4) { G[c + 1] /= G[c]; G[c + 2] /= G[c] }
    each((o, i) => { const u = (n[o] - gx) / cell - .5, v = (n[o + 1] - gy) / cell - .5, a = Math.floor(u), b = Math.floor(v), age = n[o + 9]
      if (a > 0 && b > 0 && a < gw - 2 && b < gh - 2) { const c = (b * gw + a) * 3, m = G[c] + G[c + 3] + G[c + gw * 3] + G[c + gw * 3 + 3]
        if (m > .01) { const mx = (G[c] * G[c + 1] + G[c + 3] * G[c + 4] + G[c + gw * 3] * G[c + gw * 3 + 1] + G[c + gw * 3 + 3] * G[c + gw * 3 + 4]) / m, my = (G[c] * G[c + 2] + G[c + 3] * G[c + 5] + G[c + gw * 3] * G[c + gw * 3 + 2] + G[c + gw * 3 + 3] * G[c + gw * 3 + 5]) / m
          const k = 1 - Math.exp(-dt * 2.4); n[o + 3] += (mx - n[o + 3]) * (f.strand[i].core ? 1 - Math.exp(-dt * 6) : k); n[o + 4] += (my - n[o + 4]) * k
          const px = (G[c + 3] + G[c + gw * 3 + 3] - G[c] - G[c + gw * 3]) / m; n[o + 3] += px * S * (f.strand[i].core ? .12 : .40) * dt * (age > .1 ? 1 : 0) }
        const mid = row[b]; if (mid === mid && f.strand[i].core) n[o + 3] += (mid - n[o]) * (1.5 + 7 * smooth(.12, .45, age)) * dt } // cohesion pulls to the denser side
      const wob = smooth(.05, .5, age) * S * (f.strand[i].core ? 9 : 15) * dt, sx = n[o] / S * 5.5, sy = n[o + 1] / S * 3.6 - simTime * 3.0
      n[o + 3] += (noise(sx, sy + 40) - noise(sx + 9.3, sy + 11)) * wob; n[o + 4] += (noise(sx + 5, sy) - .5) * wob * .6; n[o + 4] += g * dt
      const fol = mix(1, .5, smooth(.0, .35, age)); n[o] += n[o + 3] * dt + hx * fol; n[o + 1] += n[o + 4] * dt + hy * fol; n[o + 2] += n[o + 5] * dt; n[o + 9] += dt })
    // surface tension along the strand: straightens kinks
    for (let i = 0; i < STRANDS; i++) for (let j = 1; j < f.len[i] - 1; j++) { const at = d => (i * NODES + (f.head[i] - j + d + NODES) % NODES) * NF, a = at(1), o = at(0), b = at(-1); if (!n[a + 11] || !n[o + 11]) continue
      for (let c = 0; c < 2; c++) n[o + c] += ((n[a + c] + n[b + c]) * .5 - n[o + c]) * (c ? .08 : .25); n[o + 3] += ((n[a + 3] + n[b + 3]) * .5 - n[o + 3]) * .18 }
    // strands thin out and tear, every tear throws a group of droplets
    for (let i = 0; i < STRANDS; i++) { const st = f.strand[i]; while (f.len[i] > 0) { const o = (i * NODES + (f.head[i] - f.len[i] + 1 + NODES) % NODES) * NF; if (n[o + 9] > .79 || n[o + 1] > H + S * .3) f.len[i]--; else break }
      for (let j = 0; j < f.len[i] - 1; j++) { const o = (i * NODES + (f.head[i] - j + NODES) % NODES) * NF, p = (i * NODES + (f.head[i] - j - 1 + NODES) % NODES) * NF; if (!n[o + 11]) continue
        const L = Math.hypot(n[o] - n[p], n[o + 1] - n[p + 1], n[o + 2] - n[p + 2]), r = n[o + 6] * Math.sqrt(n[o + 7] / Math.max(L, .1)), age = n[o + 9], limit = S * .0034 * (.6 + 1.2 * n[o + 12]) + S * .011 * smooth(.25, .7, age) * n[o + 12] * (st.core && Math.abs(st.s) < .4 ? .3 : 1)
        const dx = n[p] - n[o], dy = n[p + 1] - n[o + 1], dl = Math.hypot(dx, dy), u = j > 0 ? (i * NODES + (f.head[i] - j + 1 + NODES) % NODES) * NF : -1, ux = u < 0 ? 0 : n[o] - n[u], uy = u < 0 ? 0 : n[o + 1] - n[u + 1], ul = Math.hypot(ux, uy)
        const curl = dl > S * .003 && ((dx * (n[o + 3] + n[p + 3]) + dy * (n[o + 4] + n[p + 4]) < 0) || (u >= 0 && n[u + 11] && ul > S * .003 && dx * ux + dy * uy < .64 * dl * ul))
        const neck = !st.core && Math.sin(n[o + 8] * 46 + i * 2.1 + 3 * noise(n[o + 8] * 5, i)) < -.8 && age > .16 + .40 * st.layer
        if ((r < limit && age > .06) || curl || neck || (age > .06 && Math.abs(n[o] - n[p]) > S * .030 && Math.abs(n[o] - n[p]) > 1.3 * Math.abs(n[o + 1] - n[p + 1]))) { n[o + 11] = 0; if (f.random() < .09 + .13 * gush(simTime)) cluster(f, n[o], n[o + 1], n[o + 2], n[o + 3], n[o + 4], n[o + 5], 1 + Math.floor(f.random() * 4), .011, n[o + 10], .8) } } }
  }

  // ---------- dirty chin: rivulets in face coordinates (drawn into the skin film) and verlet drool strings on the screen
  function stepChin(f, t, dt) { const S = f.S, rnd = f.random, fed = t < 3.2
    if (!f.runners) f.runners = [-.78, -.46, -.14, .20, .52, .82].map((l, i) => ({l: l + (rnd() - .5) * .12, k: .05, wait: GUSH[0] + .10 + .16 * ((i * 5) % 6) + rnd() * .08, v: .50 + .75 * rnd(), r: [.0145, .0062, .0125, .0054, .0092, .0070][i], end: [.72, 1, .55, 1, .64, .85][i], seed: rnd() * 90, col: stripe ? .5 + .47 * l : .12 + .30 * rnd(), again: 0}))
    for (const r of f.runners) { if (t < r.wait) continue; const slip = smooth(.30, .70, noise(t * 3.1, r.seed)); r.k += r.v * (.08 + 1.05 * slip) * dt * (fed ? 1 : .4)
      if (r.k > r.end) { r.k = r.end; if (fed && t > r.again) { const p = f.path(r.l, r.end, f.pts); if (r.end > .9) drop(f, p[0], p[1], -S * .02, 0, S * .05, 0, S * (.0055 + .004 * rnd()), r.col); r.again = t + .5 + rnd() * .6; r.k = .05; r.end = clamp(r.end + (rnd() - .35) * .35, .5, 1) } } }
    if (!f.ropes) { const spec = [[.10, .46, .98, .62, .0100], [-.55, .24, 1.10, .50, .0074], [.45, .30, 2.02, .52, .0084], [-.12, .50, 2.98, 1.36, .0118], [.32, .32, 3.02, .80, .0084], [-.74, .19, 3.08, 1.40, .0072], [.72, .25, 3.18, .62, .0076], [.04, .24, 3.50, .80, .0080]]
      f.ropes = spec.map(([l, len, at, life, r]) => ({l: l + (rnd() - .5) * .08, len: len * (.88 + .24 * rnd()), at, life, r, n: 13, x: null, cut: 0, cutAt: 0, col: stripe ? .5 + .47 * l : .14 + .28 * rnd(), seed: rnd() * 50})) }
    for (const r of f.ropes) { const e = t - r.at; if (e < 0 || r.dead) continue; const an = f.path(r.l, .10, f.pts), ax = an[0], ay = an[1]; if (!r.x) { r.x = []; for (let j = 0; j < r.n; j++) r.x.push([ax, ay, ax, ay]) }
      if (!r.cut && e > r.life) { r.cut = 2 + Math.floor(rnd() * 3); r.cutAt = t; const p = r.x[r.n - 1]; drop(f, p[0], p[1], -S * .02, f.mv[0] * 0, S * .15, 0, S * r.r * 1.6, r.col, 3) }
      const after = r.cut ? t - r.cutAt : 0, segL = r.len * S * smooth(-.05, r.life * .95, e) / (r.n - 1); if (after > .6) { r.dead = true; continue }
      const mx = f.mv[0] * dt, my = f.mv[1] * dt, wind = (noise(t * 1.3, f.id * 5 + 1) - .5) * S * 1.6 + (noise(t * 2.1, r.seed) - .5) * S * .7
      for (let j = 0; j < r.n; j++) { const p = r.x[j], loose = j / (r.n - 1), vx = (p[0] - p[2]) * .915, vy = (p[1] - p[3]) * .975, fol = 1 - .07 * loose; p[2] = p[0] + mx * fol; p[3] = p[1] + my * fol; p[0] = p[2] + vx + wind * loose * dt * dt; p[1] = p[3] + vy + S * 6.5 * dt * dt }
      for (let it = 0; it < 6; it++) for (let j = 0; j < r.n; j++) { const b = r.x[j]; if (j === 0) { b[0] = ax; b[1] = ay; continue } if (r.cut === j) continue
        const a = r.x[j - 1], dx = b[0] - a[0], dy = b[1] - a[1], L = Math.hypot(dx, dy) || 1, want = segL * (r.cut ? (j < r.cut ? mix(1, .3, smooth(0, .3, after)) : mix(1, .22, smooth(0, .22, after))) : 1); if (L > want) { const c = (L - want) / L, m = j === 1 ? 1 : .5; b[0] -= dx * c * m; b[1] -= dy * c * m; if (m < 1) { a[0] += dx * c * .5; a[1] += dy * c * .5 } } } }
  }

  function step(t, dt, k) { // k: part of the video frame already passed
    for (const f of slots) { if (!f.has) continue; if (f.lost < .6 && t < 3.3) emit(f, t, k); stepFace(f, dt); stepChin(f, t, dt) }
    for (let i = free.length - 1; i >= 0; i--) { const p = free[i], f = p.face, S = f.S; p.age += dt; p.vy += S * 5.2 * dt; const fol = mix(1, .5, smooth(0, .35, p.age)); p.x += p.vx * dt + f.mv[0] * dt * fol; p.y += p.vy * dt + f.mv[1] * dt * fol; p.z += p.vz * dt; p.vx *= .995; if (p.age > 1.2 || p.y > H + S * .2) free.splice(i, 1) }
  }

  // ---------- geometry for the GPU
  const pa = [0, 0, 0], pb = [0, 0, 0], lead = new Uint8Array(NODES), trail = new Uint8Array(NODES); let box = null, now = 0
  // radius at the ends of a piece, by the number of nodes to the end: the heavy sheet is rounded, a fibre runs out to a point with a drop on it
  const LEAD_CORE = [1, 1.30, 1.36, 1.26, 1.12, 1], TRAIL_CORE = [.78, 1, 1.06, 1.04, 1, 1], LEAD = [.45, .62, .78, .90, .97, 1]
  function seg(x0, y0, x1, y1, r0, r1, v0, v1, u, col, amp, S, kind, seed, w = 1) { if (segs.n >= MAX_SEG) return; const d = segs.data; let o = segs.n++ * 16; const m = 1.4 / FIELD; if (r0 < m) { if (kind < .5 || r1 < m) amp *= Math.max(r0, r1) / m; r0 = m } if (r1 < m) r1 = m
    const R = Math.max(r0, r1) * 2; box[0] = Math.min(box[0], x0 - R, x1 - R); box[1] = Math.min(box[1], y0 - R, y1 - R); box[2] = Math.max(box[2], x0 + R, x1 + R); box[3] = Math.max(box[3], y0 + R, y1 + R)
    d[o] = x0; d[o + 1] = y0; d[o + 2] = x1; d[o + 3] = y1; d[o + 4] = r0; d[o + 5] = r1; d[o + 6] = now - v0; d[o + 7] = now - v1; d[o + 8] = u; d[o + 9] = col; d[o + 10] = amp; d[o + 11] = S; d[o + 12] = kind; d[o + 13] = seed; d[o + 14] = w }
  function build(t) { now = t; segs.n = 0; drops.n = 0; const out = fade(t)
    const put = (f, x, y, dx, dy, r, S, col, seed, a, food = 0) => { if (drops.n >= MAX_DROP) return; const d = drops.data, o = drops.n++ * 12; d[o] = x; d[o + 1] = y; d[o + 2] = dx; d[o + 3] = dy; d[o + 4] = r; d[o + 5] = S; d[o + 6] = col; d[o + 7] = 0; d[o + 8] = seed; d[o + 9] = a; d[o + 10] = f.id; d[o + 11] = food }
    for (const f of slots) { f.box = null; if (!f.has) continue; const S = f.S, n = f.nodes; box = f.box = [1e9, 1e9, -1e9, -1e9]
      const ahead = o => { const fol = mix(1, .5, smooth(0, .35, n[o + 9])) * rest; return [n[o] + n[o + 3] * rest + f.mv[0] * fol, n[o + 1] + n[o + 4] * rest + f.mv[1] * fol, n[o + 2] + n[o + 5] * rest] }
      for (let i = 0; i < STRANDS; i++) { const st = f.strand[i], len = f.len[i], idx = j => (i * NODES + (f.head[i] - j + NODES) % NODES) * NF
        for (let j = len - 1; j >= 0; j--) lead[j] = j < len - 1 && n[idx(j) + 11] ? Math.min(lead[j + 1] + 1, 200) : 0
        for (let j = 0; j < len; j++) trail[j] = j === 0 ? (f.run[i] > 0 ? 99 : 0) : n[idx(j - 1) + 11] ? Math.min(trail[j - 1] + 1, 200) : 0
        const fat = st.core ? .85 + .70 * hash(i * 7 + f.id, 31) : 1, L1 = st.core ? LEAD_CORE : LEAD, T1 = st.core ? TRAIL_CORE : LEAD
        for (let j = 0; j < len - 1; j++) { const o = (i * NODES + (f.head[i] - j + NODES) % NODES) * NF, p = (i * NODES + (f.head[i] - j - 1 + NODES) % NODES) * NF; if (!n[o + 11]) continue
        const A = ahead(o), B = ahead(p); project(f, A[0], A[1], A[2], pa); project(f, B[0], B[1], B[2], pb); const L = Math.hypot(A[0] - B[0], A[1] - B[1], A[2] - B[2]), th = st.core ? clamp(Math.sqrt(n[o + 7] / Math.max(L, .1)), .82, 1.25) * (1 + (Math.abs(st.s) < .5 ? 1.7 : 1.3) * n[o + 9] * smooth(.010, .024, n[o + 6] / S)) : clamp(Math.sqrt(n[o + 7] / Math.max(L, .1)), .3, 1.4)
        // radius: necks along the strand, thinning with age, thinner at torn ends
        const bead = k => st.core ? 1 : 1 + .55 * smooth(.08, .45, n[k + 9]) * Math.sin(n[k + 8] * 46 + i * 2.1 + 3 * noise(n[k + 8] * 5, i))
        const birth = k => st.core ? 1 : mix(.35, 1, smooth(0, .07, n[k + 9])), end = 1 - smooth(.55, .79, n[o + 9]) * .75, r0 = n[o + 6] * th * pa[2] * bead(o) * birth(o) * end * mix(fat, 1, Math.min(lead[j], 6) / 6) * L1[Math.min(lead[j], 5)] * T1[Math.min(trail[j], 5)], r1 = n[p + 6] * th * pb[2] * bead(p) * birth(p) * end * mix(fat, 1, Math.min(lead[j + 1], 6) / 6) * L1[Math.min(lead[j + 1], 5)] * T1[Math.min(trail[j + 1], 5)]
        seg(pa[0], pa[1], pb[0], pb[1], r0, r1, n[o + 8], n[p + 8], st.s, n[o + 10], st.core ? mix(1, .30 + .95 * smooth(.25, .75, noise(n[o + 8] * 13, st.s * 2.6 + 20)), smooth(.12, .55, n[o + 9])) : 1, S, 0, 0, st.core ? 1 : .12)
        if (lead[j + 1] === 0 && trail[j + 1] > 3) { const R = st.core ? n[p + 6] * pb[2] * 1.15 * fat * end : Math.min(n[p + 6] * th * pb[2] * 1.1, S * .0135) * end; if (R > S * .003) seg(pb[0], pb[1], pb[0], pb[1], R, 0, n[p + 8], 0, st.s, n[p + 10], 1, S, 1, 0, st.core ? .5 : .06) } } // drop on the tip
        for (let j = 0; j < len; j++) if (st.core && trail[j] === 0 && lead[j] > 4 && n[idx(j) + 9] < .6) { const o = idx(j), A = ahead(o); project(f, A[0], A[1], A[2], pa); seg(pa[0], pa[1], pa[0], pa[1], n[o + 6] * pa[2] * (.65 + .5 * n[o + 12]), 0, n[o + 8], 0, st.s, n[o + 10], 1, S, 1, 0, .5) } // the torn upper edge is drawn back into beads
        for (let j = 0; j < len; j++) { const o = idx(j); if (!n[o + 13] && !n[o + 14]) continue; const age = n[o + 9], A = ahead(o); project(f, A[0], A[1], A[2], pa)
          if (n[o + 13]) { const r = n[o + 13] * pa[2] * smooth(-.04, .16, age) * (1 - smooth(.6, .79, age)); if (r > 1) seg(pa[0], pa[1], pa[0], pa[1], r, 0, n[o + 8], 0, st.s, n[o + 10], 1, S, 2, n[o + 12]) }
          else if (age > .03) put(f, pa[0], pa[1], n[o + 3] * .001, n[o + 4] * .001, S * (.0125 + .0095 * n[o + 12]) * pa[2] * smooth(.02, .10, age), S, 0, n[o + 12], 1 - smooth(.70, .78, age), Math.floor(n[o + 14])) } }
      // liquid rising from the throat: lanes from the middle of the opening down to the lip; their age is negative, so the flow pattern runs on into the sheet
      const g = gush(t), q = sheet(t), hgt = id => ((f.pts[id * 2] - f.O[0]) * -f.ex[1] + (f.pts[id * 2 + 1] - f.O[1]) * f.ex[0]) / S, top = hgt(13), low = hgt(14), at = (a, b, out) => { out[0] = f.O[0] + (f.ex[0] * a - f.ex[1] * b) * S; out[1] = f.O[1] + (f.ex[1] * a + f.ex[0] * b) * S }
      const fill = smooth(.12, .7, q); if (fill > .02) for (let i = 0; i < 6; i++) { const n1 = noise(t * 3.4, i * 7 + f.id), n2 = noise(t * 4.6 + 9, i * 5), s = (i - 2.5) / 2.75 + .22 * (n2 - .5), a = s * f.w, up = 1 - fill * (.80 + .14 * (n1 - .5)) * (1 - .25 * s * s), R = S * .0285 * (1 + .6 * (n2 - .5)) * Math.sqrt(fill)
        at(a * .78, mix(top * (1 - .8 * s * s), low, up), pa); at(a * .82, low - .004 - .012 * (1 - s * s), pb); seg(pa[0], pa[1], pb[0], pb[1], R * .85, R, t + .11, t, s, tintOf(f, s, t, 1), 1.0, S, 0, 0, 1) }
      // wet threads between the lips when a gush dies
      for (let k = 0; k < 9; k++) { const e = t - LIPS[k][0] - .02 * f.id, life = LIPS[k][2]; if (e < 0 || e > life) continue; const s = LIPS[k][1], a = s * f.w * .8, y0 = mix(top, 0, s * s * .8) - .006, y1 = mix(low, 0, s * s * .8) + .004, open = smooth(.55, 1, e / life), w = S * .0072 * LIPS[k][4] * (1 - .45 * e / life), tilt = LIPS[k][3] * f.w, bow = .016 * Math.sin(t * 6 + k * 2) + s * .02
        for (let j = 0; j < 6; j++) { const u0 = j / 6, u1 = (j + 1) / 6, th = u => w * (.42 + .9 * (2 * u - 1) ** 2) * (1 - smooth(0, .25, open * .75 - Math.abs(u - .55))) , ra = th(u0), rb = th(u1); if (Math.max(ra, rb) < S * .0008) continue; at(a + tilt * u0 + bow * Math.sin(Math.PI * u0), mix(y0, y1, u0), pa); at(a + tilt * u1 + bow * Math.sin(Math.PI * u1), mix(y0, y1, u1), pb); seg(pa[0], pa[1], pb[0], pb[1], ra, rb, 0, 0, s, stripe ? .5 + .47 * s : .4, 1, S, 0, 0, .004) } }
      for (const r of f.ropes ?? []) if (r.x && !r.dead) { const last = r.n - 1, R = S * r.r, w = j => { const h = j / last, grow = smooth(0, .25, t - r.at); let k = mix(.92, .46, smooth(0, .5, h)); if (r.cut && j >= r.cut) k *= 1 - smooth(0, .2, t - r.cutAt); k += .16 * Math.sin(j * 2.3 + r.seed) * smooth(.2, .5, h); return R * k * grow }
        const at = j => { const p = r.x[j], e = rest / STEP; return [p[0] + (p[0] - p[2]) * e, p[1] + (p[1] - p[3]) * e] }
        for (let j = 1; j <= last; j++) { if (r.cut === j || (r.cut && j > r.cut && t - r.cutAt > .2)) continue; const a = at(j - 1), b = at(j); seg(a[0], a[1], b[0], b[1], w(j - 1), w(j), 0, 0, r.l, r.col, 1, S, 0, 0, .004) }
        const b = at(last), c = at(last - 1), g = smooth(.05, .5, t - r.at); if (!r.cut) seg(c[0] * .4 + b[0] * .6, c[1] * .4 + b[1] * .6, b[0], b[1] + R * .5, R * .8 * g, R * 1.75 * g, 0, 0, r.l, r.col, 1.1, S, 0, 0, .004); if (r.cut) { const p = at(r.cut - 1); seg(p[0], p[1], p[0], p[1], R * .8, 0, 0, 0, r.l, r.col, 1, S, 1, 0, .004) } } }
    for (const p of free) { const f = p.face, S = f.S; if (!f.box) continue; box = f.box; project(f, p.x + p.vx * rest, p.y + p.vy * rest, p.z + p.vz * rest, pa); const r = p.r * pa[2]; if (p.kind === 3) { put(f, pa[0], pa[1], p.vx * .004, p.vy * .004, r, S, p.col, p.seed, 1 - smooth(4.8, 4.95, t)); continue } // the last drop
      const el = .0075 * clamp(S * .0065 / r, .45, 1.3), vx = p.vx * el, vy = p.vy * el
      if (r > S * .0115) seg(pa[0] - vx * 1.2, pa[1] - vy * 1.2, pa[0], pa[1], r * .5, r * .92, 0, 0, p.col * 2 - 1, p.col, 1, S, 0, 0, .004)
      else put(f, pa[0], pa[1], vx, vy, Math.max(r, 1.0), S, p.col, p.seed, smooth(.02, .07, p.age) * clamp(r / 1.5, .3, 1) * mix(1, .65, clamp(Math.hypot(vx, vy) / r / 7, 0, 1)) * out) } }

  function buildMask(t) { maskV.n = 0; const d = maskV.data; const v = (x, y, a, b, c, e) => { const o = maskV.n++ * 6; d[o] = x; d[o + 1] = y; d[o + 2] = a; d[o + 3] = b; d[o + 4] = c; d[o + 5] = e }
    for (const f of slots) { if (!f.has) continue; const S = f.S, p = f.pts, open = clamp(jaw(t) * 1.4, 0, 1)
      if (open < .02) continue
      // smoothed inner lip contour
      const ring = [], N = INNER.length; for (let i = 0; i < N; i++) for (let k = 0; k < 3; k++) { const u = k / 3, P = j => INNER[(i + j + N) % N] * 2, c = a => { const A = p[P(-1) + a], B = p[P(0) + a], C = p[P(1) + a], D = p[P(2) + a]; return .5 * (2 * B + (C - A) * u + (2 * A - 5 * B + 4 * C - D) * u * u + (3 * B - A - 3 * C + D) * u * u * u) }; ring.push([c(0), c(1), i + u]) }
      const M = ring.length, top = i => { const k = ring[i][2]; return k <= 10 ? Math.sin(Math.PI * k / 10) : 0 }, cx = f.O[0] - f.ex[1] * S * .02, cy = f.O[1] + f.ex[0] * S * .02
      for (let i = 0; i < M; i++) { const a = ring[i], b = ring[(i + 1) % M]; v(cx, cy, 0, open, 0, open * .34); v(a[0], a[1], 0, open, 0, open * top(i)); v(b[0], b[1], 0, open, 0, open * top((i + 1) % M)) }
      const ux = f.ex[1] * S * .22, uy = -f.ex[0] * S * .22; for (let i = 0; i < 30; i++) { const a = ring[i], b = ring[i + 1], q = [a, b, [a[0] + ux, a[1] + uy], [a[0] + ux, a[1] + uy], b, [b[0] + ux, b[1] + uy]]; for (const c of q) v(c[0], c[1], 1, 0, 0, 0) } } }

  // boxes that need the full shader: a face with its liquid; overlapping ones are joined
  function boxes() { const list = []
    for (const f of slots) { if (!f.has) continue; const S = f.S, b = [1e9, 1e9, -1e9, -1e9]; for (const i of OVAL) { const x = f.pts[i * 2], y = f.pts[i * 2 + 1]; b[0] = Math.min(b[0], x); b[1] = Math.min(b[1], y); b[2] = Math.max(b[2], x); b[3] = Math.max(b[3], y) }
      b[3] = Math.max(b[3], f.O[1] + S * .46); const m = S * .06; if (f.box && f.box[2] > f.box[0]) { b[0] = Math.min(b[0], f.box[0]); b[1] = Math.min(b[1], f.box[1]); b[2] = Math.max(b[2], f.box[2]); b[3] = Math.max(b[3], f.box[3]) }
      list.push([b[0] - m, b[1] - m, b[2] + m, b[3] + m]) }
    for (let i = 0; i < list.length; i++) for (let j = i + 1; j < list.length; j++) { const a = list[i], b = list[j]; if (a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3]) { list[i] = [Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[2], b[2]), Math.max(a[3], b[3])]; list.splice(j, 1); i = -1; break } }
    return list.map(b => [clamp(b[0], 0, W), clamp(b[1], 0, H), clamp(b[2], 0, W), clamp(b[3], 0, H)]).filter(b => b[2] - b[0] > 1 && b[3] - b[1] > 1) }
  const eachBox = (list, k, fn) => { gl.enable(gl.SCISSOR_TEST); for (const b of list) { const x = Math.floor(b[0] * k), y = Math.floor((H - b[3]) * k); gl.scissor(x, y, Math.ceil(b[2] * k) - x, Math.ceil((H - b[1]) * k) - y); fn() } gl.disable(gl.SCISSOR_TEST) }
  const look = p => { gl.uniform3fv(p.u.ramp, palette.ramp.flat()); gl.uniform3fv(p.u.absorbK, palette.absorb); gl.uniform1f(p.u.tintK, palette.tint) }

  return { draw({camera, faces, time, dt}) {
    track(faces, dt); const J = .078 * jaw(time), active = slots.filter(f => f.has); for (const f of active) f.place(J)
    const from0 = time - dt; let guard = 0; while (simTime + STEP <= time + 1e-6 && guard++ < 12) { simTime += STEP; step(simTime, STEP, clamp((simTime - from0) / dt, 0, 1)) } if (guard >= 12) simTime = time; rest = clamp(time - simTime, 0, STEP)
    build(time); buildMask(time); const list = boxes()
    gl.disable(gl.DEPTH_TEST); gl.disable(gl.CULL_FACE); gl.disable(gl.BLEND)

    // 1 blurred camera, 2 light of every face
    full(pEnv, env); bind(0, camera, pEnv.u.cam); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); gl.drawArrays(gl.TRIANGLES, 0, 3); gl.bindTexture(gl.TEXTURE_2D, env.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)
    full(pLight, lightT); bind(0, env.tex[0], pLight.u.env); const ck = new Float32Array(16).fill(.5); for (const f of active) CHEEKS.forEach((id, i) => { ck[f.id * 4 + i * 2] = f.raw[id * 3] / W; ck[f.id * 4 + i * 2 + 1] = 1 - f.raw[id * 3 + 1] / H }); gl.uniform4fv(pLight.u.cheeks, ck)
    gl.enable(gl.BLEND); gl.blendColor(0, 0, 0, lightOn ? 1 - Math.exp(-dt * 4) : 1); gl.blendFunc(gl.CONSTANT_ALPHA, gl.ONE_MINUS_CONSTANT_ALPHA); gl.drawArrays(gl.TRIANGLES, 0, 3); gl.disable(gl.BLEND); lightOn = active.length > 0

    // 3 skin film grid
    const from = film[filmI], to = film[filmI ^= 1]; full(pFilm, to); bind(0, from.tex[0], pFilm.u.film); bind(1, noiseT, pFilm.u.noiseT); gl.uniform1f(pFilm.u.dt, dt)
    const gr = new Float32Array(16); for (const f of active) { gr[f.id * 4] = f.ex[1] / TX; gr[f.id * 4 + 1] = f.ex[0] / (TY1 - TY0); gr[f.id * 4 + 2] = mix(.10, .012, smooth(3.0, 3.35, time)) } gl.uniform4fv(pFilm.u.grav, gr); gl.drawArrays(gl.TRIANGLES, 0, 3)
    dabs.n = 0; const dab = (f, p, r, h, c) => { if (dabs.n >= 900) return; const o = dabs.n++ * 8, d = dabs.data; d[o] = p[0] / TX + .5; d[o + 1] = (p[1] - TY0) / (TY1 - TY0); d[o + 2] = r / TX; d[o + 3] = r / (TY1 - TY0); d[o + 4] = f.id; d[o + 5] = h; d[o + 6] = c }
    if (time > .33 && time < 3.3) for (const f of active) { const spread = smooth(.36, 1.0, time), c = f.canon, tint = l => stripe ? .5 + .47 * l : .10 + .28 * noise(l * 3, f.id + 2)
      for (let i = 0; i < 15; i++) { const l = (i / 14 * 2 - 1) * .80, deep = .12 + (.12 + .80 * noise(i * 1.1, f.id * 11 + 3) ** 1.6) * spread * (1 - .45 * l * l); for (let j = 0; j < 5; j++) { const k = .02 + (deep - .02) * j / 4, nn = noise(i * 1.7 + 4, j * 1.3 + f.id * 5); dab(f, f.path(l + .06 * (nn - .5), k, c), .036 - .010 * j / 4, (.52 + .34 * nn) * (1 - .55 * l ** 4) * smooth(.33, .5, time) * (1 - .42 * j / 4), tint(l)) } } }
    if (time < 4.2) for (const f of active) for (const r of f.runners ?? []) if (time > r.wait) { const l = r.l + .05 * Math.sin(r.k * 5 + r.seed) * r.k; const wide = .45 + .85 * noise(r.k * 7, r.seed); dab(f, f.path(l, r.k, f.canon), r.r * 1.1 * wide * smooth(0, .12, r.k), 1.25, r.col); r.far = Math.max(r.far ?? 0, r.k); for (let j = 0; j < 4; j++) { r.fill = ((r.fill ?? .1) + .381966) % 1; const k = mix(.04, r.far, r.fill), x = r.l + .05 * Math.sin(k * 5 + r.seed) * k; dab(f, f.path(x, k, f.canon), r.r * (.42 + .75 * noise(k * 7, r.seed)), 1.05, r.col) } } // the trail is fed at scattered points, so it never breaks
    if (dabs.n) { gl.useProgram(pDab.p); upload(gl, dabs); gl.enable(gl.BLEND); gl.blendEquation(gl.MAX); gl.blendFunc(gl.ONE, gl.ONE); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, dabs.n); gl.blendEquation(gl.FUNC_ADD); gl.disable(gl.BLEND) }

    // 4 masks
    gl.bindFramebuffer(gl.FRAMEBUFFER, mask.fb); gl.viewport(0, 0, fw, fh); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT)
    gl.useProgram(pMask.p); gl.uniform2f(pMask.u.size, W, H); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE); gl.blendEquation(gl.MAX); const tone = queasy(time)
    if (tone > .01) for (const f of active) { const d = toneV.data; for (let i = 0; i < 468; i++) { d[i * 6] = f.pts[i * 2]; d[i * 6 + 1] = f.pts[i * 2 + 1]; d[i * 6 + 4] = ovalSet.has(i) ? 0 : tone } toneV.n = 468; upload(gl, toneV); gl.drawElements(gl.TRIANGLES, triIdx.length, gl.UNSIGNED_SHORT, 0) }
    if (maskV.n) { upload(gl, maskV); gl.drawArrays(gl.TRIANGLES, 0, maskV.n) } gl.blendEquation(gl.FUNC_ADD); gl.disable(gl.BLEND)

    // 5 field
    gl.bindFramebuffer(gl.FRAMEBUFFER, field.fb); gl.clear(gl.COLOR_BUFFER_BIT); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE)
    if (time > .33 && fade(time) > 0) { gl.useProgram(pSkin.p); gl.uniform2f(pSkin.u.size, W, H); bind(0, to.tex[0], pSkin.u.film); bind(1, noiseT, pSkin.u.noiseT)
      for (const f of active) { const d = skinV.data; for (let i = 0; i < 468; i++) { d[i * 5] = f.pts[i * 2]; d[i * 5 + 1] = f.pts[i * 2 + 1]; d[i * 5 + 2] = f.canon[i * 2] / TX + .5; d[i * 5 + 3] = (f.canon[i * 2 + 1] - TY0) / (TY1 - TY0); d[i * 5 + 4] = ovalSet.has(i) || cornerSet.has(i) ? 0 : innerSet.has(i) ? .22 : i === 146 || i === 375 || i === 77 || i === 307 || i === 96 || i === 325 || i === 89 || i === 319 ? .4 : 1 } skinV.n = 468; upload(gl, skinV); gl.uniform1f(pSkin.u.tile, f.id); gl.uniform1f(pSkin.u.S, f.S); gl.uniform1f(pSkin.u.amount, 1); gl.uniform1f(pSkin.u.thin, mix(1, .60, smooth(3.3, 4.3, time))); gl.drawElements(gl.TRIANGLES, triIdx.length, gl.UNSIGNED_SHORT, 0) } }
    if (segs.n) { gl.useProgram(pSeg.p); gl.uniform2f(pSeg.u.size, W, H); bind(0, noiseT, pSeg.u.noiseT); upload(gl, segs); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, segs.n) } gl.disable(gl.BLEND)

    // 6 surface in the boxes, 7 blurred thickness
    const S0 = active.reduce((a, f) => Math.max(a, f.S), 1)
    gl.bindFramebuffer(gl.FRAMEBUFFER, surf.fb); gl.clearColor(-.2, S0 * .001, .5, 0); gl.clear(gl.COLOR_BUFFER_BIT); gl.clearColor(0, 0, 0, 0)
    full(pSurf, surf); bind(0, field.tex[0], pSurf.u.A); bind(1, field.tex[1], pSurf.u.B); bind(2, mask.tex[0], pSurf.u.mask); bind(3, noiseT, pSurf.u.noiseT); gl.uniform2f(pSurf.u.px, 1 / fw, 1 / fh); gl.uniform1f(pSurf.u.S0, S0); gl.uniform1f(pSurf.u.stripe, stripe); gl.uniform1f(pSurf.u.time, time); eachBox(list, FIELD, () => gl.drawArrays(gl.TRIANGLES, 0, 3))
    const br = clamp(S0 / 650, .5, 1.7) * 1.3
    full(pBlur, blur[0]); bind(0, surf.tex[0], pBlur.u.src); gl.uniform2f(pBlur.u.d, br / 240, 0); gl.drawArrays(gl.TRIANGLES, 0, 3); full(pBlur, blur[1]); bind(0, blur[0].tex[0], pBlur.u.src); gl.uniform2f(pBlur.u.d, 0, br / 135); gl.drawArrays(gl.TRIANGLES, 0, 3)

    // 8 plain camera, then warp and liquid in the boxes
    full(pCopy, null); bind(0, camera, pCopy.u.cam); gl.drawArrays(gl.TRIANGLES, 0, 3)
    if (list.length) { full(pComp, null); bind(0, camera, pComp.u.cam); bind(1, env.tex[0], pComp.u.env); bind(2, surf.tex[0], pComp.u.surf); bind(3, mask.tex[0], pComp.u.mask); bind(4, blur[1].tex[0], pComp.u.blurT); bind(5, noiseT, pComp.u.noiseT); bind(6, lightT.tex[0], pComp.u.lightT); look(pComp)
      gl.uniform1f(pComp.u.amount, fade(time)); gl.uniform2f(pComp.u.size, W, H); gl.uniform2f(pComp.u.px, 1 / fw, 1 / fh)
      const fo = new Float32Array(16), fa = new Float32Array(16), fj = new Float32Array(16), sl = new Int32Array(4); active.forEach((f, n) => { fo.set([f.O[0], f.O[1], f.S, 0], n * 4); fa.set([f.ex[0], f.ex[1], f.w, 0], n * 4); fj.set([J, puff(time), 0, 0], n * 4); sl[n] = f.id })
      gl.uniform1i(pComp.u.faces, active.length); gl.uniform4fv(pComp.u.fO, fo); gl.uniform4fv(pComp.u.fA, fa); gl.uniform4fv(pComp.u.fJ, fj); gl.uniform1iv(pComp.u.slot, sl); eachBox(list, 1, () => gl.drawArrays(gl.TRIANGLES, 0, 3)) }

    // 9 droplets
    if (drops.n) { gl.useProgram(pDrop.p); upload(gl, drops); bind(0, camera, pDrop.u.cam); bind(1, env.tex[0], pDrop.u.env); bind(2, noiseT, pDrop.u.noiseT); bind(3, surf.tex[0], pDrop.u.surf); bind(6, lightT.tex[0], pDrop.u.lightT); look(pDrop); gl.uniform3fv(pDrop.u.chunkC, palette.chunk.flat()); gl.uniform2f(pDrop.u.size, W, H); gl.enable(gl.BLEND); gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ZERO, gl.ONE); gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, drops.n); gl.disable(gl.BLEND) }
    gl.bindVertexArray(null) } }
}
