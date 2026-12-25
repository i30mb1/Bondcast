// "King Midas" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// The gold lives in face UV space (a cylinder unwrap of the average face, the same for everybody), one set of small tiles per face:
//   posT   smooth 3D shape of the face, the holes at the eyes and the mouth are closed, a skirt goes round the hairline and the jaw
//   capT   brightness of the live face, frozen when the gold sets: brows, lids and wrinkles become fine relief
//   flow   one for all faces, made once on the CPU: when the pouring gold reaches a point (Dijkstra over an uneven slope), organic outline
//   filmT  thickness of the gold now; bumpT its slopes together with the relief
// Then in screen space: gold buffer (normals, half size) + analytic drips and drops in the same buffer, a room to reflect that is built from
// the camera frame, a 1/8 size picture of the shining gold for bounce light and bloom, and one full-size composite inside the face box.
// The joke: the statue opens its eyes, and through the holes in the gold the live ones look around in alarm; a knock on the forehead, and it melts.
// Units: canvas pixels, y down, z TOWARDS the viewer (landmark z is negated on input). S - face height, landmark 10 to 152.

// ---------------------------------------------------------------- constants
const FACES = 4
const POINTS = 468
const TU = 1.6                 // size of the face tile, face heights
const POS = 128, FLOW = 96, ENV = 256
// quality 1 and 0: relief and its slopes, thickness of the gold, the room to reflect, the gold buffer relative to the canvas
const CAPS = [256, 384], FILMS = [192, 256], ROOMS = [128, 256], FIELDS = [1 / 3, 1 / 2]
const MINI = 8                 // canvas pixels per texel of the bounce picture
const MAX_CAPS = 48            // drips and drops per face
const CAPTURE = 1.42           // the expression is caught here
const G = 13                   // gravity of the drops, face heights / s2
const END = 4.98
const EYE = [.222, -.158, .104, .066] // hole for an eye in the mask, tile units: place (the other one is mirrored), half of the width and of the height

const EYE_R = [33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246]
const EYE_L = [263, 249, 390, 373, 374, 380, 381, 382, 362, 398, 384, 385, 386, 387, 388, 466]
const MOUTH = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const JAW = [172, 136, 150, 149, 176, 148, 152, 377, 400, 378, 379, 365, 397]
// points that do not move with the expression: the pose of the solid mask is fitted to them
const STABLE = [10, 151, 9, 8, 168, 6, 197, 195, 5, 4, 33, 133, 263, 362, 127, 356, 234, 454, 109, 338, 54, 284, 93, 323]
// obstacles for the flow, polylines of landmarks: brows, bridge of the nose, nose wings, lips
const RIDGES = [[46, 53, 52, 65, 55], [276, 283, 282, 295, 285], [168, 6, 197, 195, 5, 4, 1], [48, 64, 98], [278, 294, 327], [61, 40, 37, 0, 267, 270, 291], [146, 181, 17, 405, 375]]
const RIDGE_SLOW = [.72, .72, .80, .6, .6, .55, .5]
const RIDGE_WIDE = [.034, .034, .036, .025, .025, .022, .022]
const BROWS = [[70, 63, 105, 66, 107], [46, 53, 52, 65, 55], [300, 293, 334, 296, 336], [276, 283, 282, 295, 285]] // upper and lower edges
// drips on the jaw, 5 numbers each: place along JAW 0..1, birth, length, radius of the tip, order at the melting
const DRIPS = [
  .47, 1.00, .135, .0200, .02,
  .36, 1.08, .070, .0140, .16,
  .60, 1.04, .095, .0165, .10,
  .25, 1.16, .040, .0110, .30,
  .73, 1.12, .048, .0120, .26,
]
const POUR = [.15, .66, .88, 1.05] // the stream from above: hits the forehead, its tail starts to fall, is gone, the surface is calm
const FALLS = 4                // drops that fall from every drip while it melts
const VERTS = POINTS + 3 + OVAL.length * 2

// ---------------------------------------------------------------- small math
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const hash = (x, y) => { // integer lattice -> [0, 1)
  let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0
  h = Math.imul(h ^ (h >>> 13), 1274126177)
  return ((h ^ (h >>> 16)) >>> 0) / 4294967296
}
const noise = (x, y) => {
  const i = Math.floor(x), j = Math.floor(y)
  let u = x - i, v = y - j
  u = u * u * (3 - 2 * u); v = v * v * (3 - 2 * v)
  return mix(mix(hash(i, j), hash(i + 1, j), u), mix(hash(i, j + 1), hash(i + 1, j + 1), u), v)
}

// ---------------------------------------------------------------- timeline
const release = t => smooth(3.42, 3.75, t)                // the solid mask turns back into the live face
const settle = t => smooth(1.28, 1.80, t)
const flowPhase = t => {                                  // way of the ripples along the face: fast, then it sets; again at the melting
  const a = Math.min(t, 1.6)
  const b = Math.max(0, t - 3.4)
  return .85 * (a - a * a / 3.2) + .75 * b * b
}

// the joke: the statue opens its eyes, and behind the gold they are alive and scared; two blinks of the golden lids, a knock on the forehead, and it melts
const DING = 3.06              // the knock
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const lid = (t, start) => {   // how open the hole is: a crack, a jump wider than needed, blinks, squeezed by the knock
  const open = .10 * smooth(start - .09, start - .04, t) + .90 * smooth(start, start + .09, t) + .16 * bump(t, start + .04, start + .09, start + .12, start + .24)
  return open * (1 - bump(t, 2.68, 2.72, 2.74, 2.79)) * (1 - bump(t, 2.84, 2.88, 2.90, 2.95)) * (1 - .93 * bump(t, DING - .01, DING + .03, DING + .16, DING + .24)) * (1 + .12 * smooth(DING + .2, DING + .3, t))
}
const LEFT = 1.98, RIGHT = 2.14 // the eyes open one after the other
const gazeX = t => -bump(t, 2.10, 2.15, 2.29, 2.35) + bump(t, 2.29, 2.35, 2.58, 2.66)
const gazeY = t => -bump(t, DING + .20, DING + .28, 3.60, 3.75) // up, where it starts to drip from
const alarm = t => bump(t, 1.95, 2.10, 3.45, 3.75)             // the eyes are bigger than they are
const shake = t => t < DING ? 0 : Math.sin((t - DING) * 95) * Math.exp((DING - t) * 13)

// ---------------------------------------------------------------- shaders
const HEAD = `#version 300 es
precision highp float; precision highp sampler2D;
float sq(float x){ return x*x; }
float fall(float a,float b,float x){ return 1.-smoothstep(a,b,x); }
` // pow() of a negative number and smoothstep() with swapped edges are undefined: phones differ
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `

// face shape and captured brightness, drawn in the tile
const VS_TILE = `layout(location=0) in vec2 t; layout(location=1) in vec3 p; layout(location=2) in vec2 c; out vec3 v; out vec2 cu;
void main(){ v=p; cu=c; gl_Position=vec4(t*2.-1.,0,1);} `
const FS_POS = `in vec3 v; in vec2 cu; out vec4 o; void main(){ o=vec4(v,1); } `
const FS_CAP = `in vec3 v; in vec2 cu; uniform sampler2D cam; out vec4 o; void main(){ vec3 c=texture(cam,cu).rgb; o=vec4(dot(c,vec3(.3,.59,.11)), 0, 1, 1); } `
// weighted blur: empty texels do not count, so the shape does not sink at the outline
const FS_BLUR = `in vec2 uv; uniform sampler2D src; uniform vec2 d; out vec4 o;
void main(){ vec2 a=d*1.385, b=d*3.231; o=texture(src,uv)*.227+(texture(src,uv+a)+texture(src,uv-a))*.316+(texture(src,uv+b)+texture(src,uv-b))*.0703; } `

// thickness of the gold; out: height, signed distance from the edge of the gold, hairline zone, how hot it is
const FS_FILM = `const vec4 EYE=vec4(${EYE.map(x => x.toFixed(3)).join()}); in vec2 uv; uniform sampler2D flow, noiseT; uniform float t, phase, solid, side, shown; uniform vec3 pour; uniform vec2 lids; out vec4 o; // side: -1 - the map of the flow is mirrored; pour: place of the falling stream, its strength; lids: how open the holes are
vec4 cubic(vec2 u){ // B-spline from 4 linear reads: the edge has no corners
  vec2 x=u*${FLOW}.-.5, i=floor(x), f=x-i, w0=(1.-f)*(1.-f)*(1.-f)/6., w1=(4.-6.*f*f+3.*f*f*f)/6., w3=f*f*f/6., w2=1.-w0-w1-w3, a=w0+w1, b=w2+w3;
  vec2 p=(i-.5+w1/a)/${FLOW}., q=(i+1.5+w3/b)/${FLOW}.;
  return mix(mix(texture(flow,q),texture(flow,vec2(p.x,q.y)),a.x), mix(texture(flow,vec2(q.x,p.y)),texture(flow,p),a.x), a.y); }
float dome(float d,float w){ float k=1.-clamp(d/w,0.,1.); return w*sqrt(1.-k*k); }
float smin(float a,float b,float k){ float h=clamp(.5+.5*(b-a)/k,0.,1.); return mix(b,a,h)-k*h*(1.-h); }
void main(){
  vec2 at=vec2(.5+(uv.x-.5)*side,uv.y); vec4 f=cubic(at); vec2 e=vec2(.012,0); // f: arrival, outline, melting, brows
  vec2 ga=vec2(cubic(at+e.xy).x-cubic(at-e.xy).x, cubic(at+e.yx).x-cubic(at-e.yx).x)/(2.*e.x*${TU});
  vec2 p=(uv-.5)*${TU}; vec2 s=p;
  vec4 n1=texture(noiseT, vec2(s.x*1.25, s.y*.55-phase*.55)), n2=texture(noiseT, vec2(s.x*2.6+.3, s.y*1.2-phase*1.25+.1)), n3=texture(noiseT, s*1.9+.6);
  float d1=(t-f.x+(texture(noiseT,s*.62+.21).g-.5)*.12*smoothstep(-.02,.16,t-f.x))*min(1./max(length(ga),.5),1.6);
  // melting: the upper edge runs down, tongues and beads stay behind
  float melt=f.z+(n3.b-.5)*.03, d2=(melt-t)*1.25;
  float bead=-1.; vec2 cell=vec2(s.x,s.y)*10.5; // round beads stay on the skin behind the running edge, then slide and shrink
  if(t>3.3) for(int i=0;i<9;i++){ vec2 id=floor(cell)+vec2(i%3,i/3)-1.; vec4 h=texelFetch(noiseT,ivec2(mod(id*vec2(37.,59.)+vec2(11.,7.),256.)),0); h=fract(h*17.3);
    float age=t-f.z, life=.10+.55*h.z*h.z, a=clamp(age/life,0.,1.); vec2 c=(id+.2+.6*h.xy+vec2(0,a*a*.9))/10.5, q=s-c; q.y*=q.y<0.?.55:1.;
    float rb=(.005+.021*h.w*h.w)*sqrt(1.-a)*step(.42,fract(h.x*7.7+h.y*3.1))+1e-4; bead=max(bead,(rb*rb-dot(q,q))/(2.*rb)); } // a round top, the slope of a distance at the rim
  d2=smin(-d2,-bead,.012)*-1.;
  float d=smin(smin(d1,f.y,.03),d2,.03)-(1.-shown)*.55; // the face is lost: the gold shrinks away
  // holes for the eyes: a lens of two arcs; closed lids leave a seam
  float open=p.x<0.?lids.x:lids.y; vec2 q=vec2(abs(p.x)-EYE.x,p.y-EYE.y); float lens=1.;
  if(open>.01){ float hh=max(EYE.w*open*(1.+.25*q.x/EYE.z),.002), r=(EYE.z*EYE.z+hh*hh)/(2.*hh); lens=length(vec2(q.x,abs(q.y)+r-hh))-r+.006*(1.-min(open,1.)); }
  float molten=1.-solid;
  float front=exp(-sq((d1-.045)/.035))*step(-.2,d1)*(1.-smoothstep(.12,.5,t-f.x)); // heavy rim of the running gold
  float back=exp(-sq((d2-.05)/.045))*smoothstep(3.4,3.6,t);
  float h=dome(d,.042)*(.62+.38*molten)+(.022*front+.026*back)*smoothstep(0.,.03,d);
  h+=dome(lens,.022)-.022+.007*exp(-sq((lens-.024)/.012)); d=smin(d,lens,.010); // a rim of thick metal
  float wave=(n1.r-.5)*.040+(n2.g-.5)*.007; h+=wave*molten*smoothstep(0.,.05,d);
  float dp=length(p-pour.xy); h+=pour.z*smoothstep(0.,.05,d)*(.040*exp(-dp*dp/.0030)+.0042*sin(dp*80.-t*44.)*exp(-dp*9.)); // mound and rings under the stream
  h+=(texture(noiseT,s*1.15+.37).b-.5)*.007*solid*smoothstep(0.,.05,d); // a cast surface is never perfectly even
  float hot=molten*(.35+.65*clamp(front+back+.6*(n1.r-.35),0.,1.));
  o=vec4(h, d, fall(.06,.30,f.y)*fall(-.36,-.23,p.y-1.9*max(abs(p.x)-.31,0.))*(1.-.9*f.w), hot); } `

// slopes of the film and of the relief; out: slope along u and v, distance from the edge, cavity
const FS_BUMP = `in vec2 uv; uniform sampler2D film, cap, pos; uniform float relief; uniform vec2 px; out vec4 o;
float R(vec2 u){ vec2 a=textureLod(cap,u,.8).rb, b=textureLod(cap,u,2.6).rb, c=textureLod(cap,u,5.2).rb; float x=(a.x/max(a.y,.01)*.65+b.x/max(b.y,.01)*.35-c.x/max(c.y,.01))/(c.x/max(c.y,.01)+.06); x*=smoothstep(.01,.09,abs(x)); return x/(1.+1.4*abs(x)); }
void main(){
  vec2 e=vec2(px.x,0), g=vec2(px.y*1.25,0); vec4 f=texture(film,uv);
  vec2 s=vec2(texture(film,uv+e.xy).x-texture(film,uv-e.xy).x, texture(film,uv+e.yx).x-texture(film,uv-e.yx).x)/(2.*e.x*${TU});
  s/=1.+length(s)*.30;
  vec2 r=vec2(R(uv+g.xy)-R(uv-g.xy), R(uv+g.yx)-R(uv-g.yx))/(2.*g.x*${TU})*.030*relief*mix(1.,.25,f.z)*mix(1.,.30,fall(-.32,-.20,(uv.y-.5)*${TU})); r/=1.+length(r)*.50;
  vec4 p=textureLod(pos,uv,1.), q=textureLod(pos,uv,3.6), m=textureLod(pos,uv,4.6); // hollow: the mean of the neighbourhood is nearer to the viewer
  float c=(q.z/max(q.w,.05)-p.z/max(p.w,.05))*14.+(m.z/max(m.w,.05)-p.z/max(p.w,.05))*4.; c=clamp(c,0.,1.)*smoothstep(.02,.12,f.y);
  float dark=clamp(-R(uv)*1.6*relief-.10,0.,.85);
  o=vec4(s+r, f.y, clamp(c*.8+dark*.7,0.,1.)); } `

// gold buffer. A: normal.xy, cavity (below zero - the hairline zone), weight; B: light of the live face, heat, place down the face, weight (all but the weights are multiplied by the weight)
const VS_GOLD = `layout(location=0) in vec2 t; layout(location=1) in vec3 p; uniform vec2 size; uniform vec3 C; out vec2 u;
void main(){ u=t; vec2 q=C.xy+p.xy*C.z; gl_Position=vec4(q.x/size.x*2.-1., 1.-q.y/size.y*2., -p.z*.3, 1);} `
const FS_GOLD = `in vec2 u; uniform sampler2D pos, bump, film, cap; uniform float tone; uniform vec4 ding; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
vec3 P(vec2 q){ vec4 a=textureLod(pos,q,0.), b=textureLod(pos,q,3.2); return a.xyz/max(a.w,.02)*1.6-b.xyz/max(b.w,.02)*.60; } // the points of the mesh are soft: bring the features out
float tn(vec2 q,float l){ vec2 a=textureLod(cap,q,l).rb; a.x/=max(a.y,.02); return a.x*a.x; }
void main(){
  vec4 b=texture(bump,u); if(b.z<-.02) discard;
  vec4 f=texture(film,u); vec2 e=vec2(1.5/${POS}.,0); float k=1./(2.*e.x*${TU});
  vec3 U=(P(u+e.xy)-P(u-e.xy))*k, V=(P(u+e.yx)-P(u-e.yx))*k, n=cross(U,V); n/=max(length(n),1e-5);
  n=normalize(n-U*(b.x/max(dot(U,U),.2))-V*(b.y/max(dot(V,V),.2)));
  float w=clamp(.35+b.z*20.,0.,1.)*mix(smoothstep(-.02,.22,n.z),1.,smoothstep(.03,.09,b.z));
  float brow=fall(-.25,-.10,(u.y-.5)*${TU}); n.y-=.24*brow; n.z=max(n.z,.03); n=normalize(n); // the forehead looks up at the sky, not at the dark figure behind the phone
  float lt=mix(1.,clamp(tn(u,1.5)/(tn(u,6.)*.75+tn(u,8.)*.25+.004),mix(.12,.75,brow),2.2),tone);
  float way=length((u-ding.xy)*${TU})-ding.z; lt+=4.*ding.w*(exp(-sq(way/.022))+.35*exp(-sq(way/.075))); // ring of light from the knock
  A=vec4(n.xy,f.z>.0?b.w*(1.-smoothstep(0.,.25,f.z))-f.z:b.w,1)*w; B=vec4(lt,f.w,(u.y-.5)*${TU},1)*w; } `

// a drip or a drop: a thread from a to b with a heavy round end; all sizes in pixels
// s: radius at the root, of the neck, of the end, share of the root hidden in the mask; k: light, heat, waves of a falling stream, place down the face
const VS_CAP = `layout(location=0) in vec4 a; layout(location=1) in vec4 s; layout(location=2) in vec4 k; uniform vec2 size; out vec2 q; flat out vec4 vs, vk; flat out vec3 ax;
void main(){ vec2 e=a.zw-a.xy; float L=max(length(e),.01); vec2 x=e/L, y=vec2(-x.y,x.x), c=vec2(gl_VertexID&1,gl_VertexID>>1); float R=max(s.x,s.z)*1.6+3.;
  q=vec2(mix(-R,L+R,c.x), mix(-R,R,c.y)); vs=s; vk=k; ax=vec3(x,L); vec2 p=a.xy+x*q.x+y*q.y; gl_Position=vec4(p.x/size.x*2.-1.,1.-p.y/size.y*2.,0,1);} `
const FS_CAP2 = `in vec2 q; flat in vec4 vs, vk; flat in vec3 ax; layout(location=0) out vec4 A; layout(location=1) out vec4 B;
float sd(vec2 p){ float L=ax.z, h=clamp(p.x/L,0.,1.), r=mix(vs.x,vs.y,1.-(1.-h)*(1.-h)*(1.-h)); r=max(r,.01); if(vk.z!=0.) r*=1.+(.13*sin(p.x/vs.y*.42-vk.z)+.09*sin(p.x/vs.y*.97-vk.z*1.7+1.))*smoothstep(1.,5.,(L-p.x)/vs.y);
  float a=length(vec2(p.x-clamp(p.x,0.,L),p.y))-r, b=length(p-vec2(L-vs.z*.6,0.))-vs.z, k=vs.z*.9, m=clamp(.5+.5*(b-a)/k,0.,1.); return mix(b,a,m)-k*m*(1.-m); }
void main(){
  float d=sd(q), R=mix(max(vs.x,vs.y),vs.z,smoothstep(.3,.8,q.x/ax.z)); if(d>R*.6+1.) discard;
  vec2 e=vec2(.75,0), g=vec2(sd(q+e.xy)-sd(q-e.xy), sd(q+e.yx)-sd(q-e.yx)); g/=max(length(g),1e-3);
  float m=clamp(1.+d/max(R,1.),0.,1.); vec2 n=g*pow(m,1.15)*.985, x=ax.xy, y=vec2(-x.y,x.x); n=x*n.x+y*n.y;
  float w=clamp(.35-d/max(R*.55,1.6),0.,1.2); w*=mix(1.,smoothstep(0.,1.,q.x/(ax.z*vs.w+.01)),step(.001,vs.w)); if(vs.w<0.) w*=smoothstep(0.,1.,(ax.z-q.x)/-vs.w);
  A=vec4(n,0.,1)*w; B=vec4(vk.xyw,1)*w; } `

// the room that the gold reflects, indexed by the half vector (a ball seen from the front); made from the camera frame, with real lamp-like contrast
const VS_ROOM = `uniform sampler2D env; uniform vec4 cheeks; out vec2 uv; flat out vec4 key; flat out vec3 mean;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);
  vec3 a=textureLod(env,cheeks.xy,2.5).rgb, b=textureLod(env,cheeks.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6); // the cheek without the colour of the skin
  key=vec4(c*clamp(m*m*1.35+dot(mean,w)*.35+.20,.27,.72), clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)); } `
const FS_ROOM = `in vec2 uv; flat in vec4 key; flat in vec3 mean; uniform sampler2D env; uniform vec2 at; uniform float drift; out vec4 o;
vec3 frame(vec2 u,float l){ vec3 c=textureLod(env,clamp(u,.01,.99),l).rgb; return c*c; }
float box(vec2 p,vec2 c,vec2 h,float s){ vec2 q=abs(p-c)-h; float d=length(max(q,0.))+min(max(q.x,q.y),0.); return 1.-smoothstep(-s,s,d); }
void main(){
  vec2 p=uv*2.-1.; float r=min(dot(p,p),.999); vec3 n=vec3(p,sqrt(1.-r)), R=vec3(2.*n.z*p, 2.*n.z*n.z-1.);
  float el=asin(clamp(-R.y,-1.,1.))+drift*.3, az=atan(R.x,R.z+1e-4)+drift; vec3 W=vec3(.3,.59,.11);
  vec2 fu=vec2(.5)+vec2(R.x,-R.y)*vec2(.52,.5); // the street behind the camera looks like the one in front of it
  float face=1.-smoothstep(.12,.36,length(vec2(fu.x-at.x, max(fu.y-at.y,0.)))); // the person does not reflect in the own face
  vec3 c=mix(frame(fu,.6),mix(frame(vec2(.06,fu.y),3.),frame(vec2(.94,fu.y),3.),smoothstep(.25,.75,fu.x)),face*.85); float ml=dot(mean,W), l=dot(c,W);
  vec3 K=key.rgb; float unit=dot(K,W);
  c*=pow((l+.004)/(ml+.004),.8); c=mix(c,mean*l/(ml+.01),.2); c*=unit*.44/(ml*.9+unit*.25); // the same scene with the range of a real one
  float sky=smoothstep(-.02,.10,el), ground=1.-sky; vec3 skyC=mix(K,mean/max(ml,.01)*unit,.35);
  c=c*mix(.34,1.,sky)+skyC*sky*(.16+.60*exp(-sq((el-.24)/.15))+.42*smoothstep(.45,1.4,el));
  c+=K*vec3(1.,.74,.48)*ground*(.012+.11*fall(-1.0,-.45,el)*smoothstep(-1.62,-1.15,el)+.10*fall(.0,.10,abs(el+.36)));         // light coming back from the chest and the ground
  float me=exp(-az*az/.10-sq((el+.18)/.50)); c*=1.-.80*me;       // the phone and the person holding it: the dark heart of the metal
  float roofs=.13+.07*sin(az*2.3+.8)+.05*sin(az*5.9+2.)+.035*smoothstep(-.2,.2,sin(az*13.)); c*=1.-.70*(1.-smoothstep(roofs-.05,roofs+.05,el))*smoothstep(-.10,-.02,el); // dark skyline against the sky
  c+=K*vec3(1.,.76,.5)*ground*.17*smoothstep(-.1,1.,sin(el*7.5+1.3*sin(az*2.3+1.)+.4*sin(az*5.1)))*smoothstep(-1.5,-1.0,el)*(.45+.55*smoothstep(.1,.7,abs(az))); // broken light on the ground
  float side=key.w, kaz=side*.95+(side>=0.?.12:-.12);
  float lamp=box(vec2(az,el),vec2(kaz,.78),vec2(.46,.27),.04); lamp*=.55+.45*smoothstep(.5,1.05,el); float big=exp(-sq((az-kaz)/.95)-sq((el-.85)/.60));
  float strip=box(vec2(az,el),vec2(-sign(kaz)*1.50,-.05),vec2(.20,.95),.09);
  float rim=box(vec2(az,el),vec2(sign(kaz)*2.05,-.05),vec2(.24,1.05),.10);
  float wall=box(vec2(az,el),vec2(-sign(kaz)*.90,-.12),vec2(.17,.62),.15);
  float low=box(vec2(az,el),vec2(kaz*.6,-.80),vec2(.55,.16),.20);
  c+=K*(low*vec3(1.,.8,.55)*1.25+lamp*4.4+big*.55+strip*2.2+rim*1.7+wall*1.15);
  o=vec4(min(c,vec3(8.)),1); } `

const GOLD = `
uniform sampler2D A, B, room; uniform vec2 size; uniform vec4 fO[${FACES}]; uniform int faces; uniform float sweep, sweepOn;
vec3 lin(vec3 c){ return c*c; }
// P: pixel, y down; a, b: gold buffer; lod: blur of the reflections
vec3 gold(vec2 P, vec4 a, vec4 b, float lod){
  float iw=1./max(a.w,1e-3); vec2 m=a.xy*iw; float cav=clamp(a.z*iw,0.,1.); vec3 k=b.xyz*iw;
  float l2=dot(m,m); if(l2>.98){ m*=sqrt(.98/l2); l2=.98; } vec3 n=vec3(m,sqrt(1.-l2));
  vec2 c=fO[0].xy; float S=fO[0].z, best=1e9; for(int i=0;i<${FACES};i++){ if(i>=faces) break; float d=length(P-fO[i].xy)/fO[i].z; if(d<best){ best=d; c=fO[i].xy; S=fO[i].z; } }
  vec3 V=normalize(vec3((c-P)/S*.42,1.)); // the camera is near: flat places reflect different things
  vec3 R=reflect(-V,n), h=normalize(R+vec3(0,0,1.02)); vec3 e=textureLod(room,h.xy*.5+.5,lod+k.y*.6).rgb*mix(1.,min(k.x,2.2),.35), e2=textureLod(room,h.xy*.49+.5,4.6).rgb*(.35+.75*min(k.x,2.2)); e=e*.80+e2*.34; // polish over a softer base
  float nv=max(dot(n,V),0.), fr=pow(clamp(1.-nv,0.,1.),5.); vec3 F0=vec3(1.,.70,.27), F=mix(F0,vec3(1.,.86,.58),fr*.75);
  float occ=1.-cav; vec3 o=e*F*mix(F0*F0*vec3(.42,.30,.2),vec3(1),occ); // light that bounced twice between the walls of a hollow is deeper and redder
  o+=F0*F0*vec3(.030,.022,.016);
  // the highlight of the setting metal: a lamp that goes down in front of the face
  float y=k.z+n.y*.045+n.x*.03; o+=F*sweepOn*(exp(-sq((y-sweep)/.042))*.8+exp(-sq((y-sweep)/.13))*.20)*occ; o+=F*max(k.x-2.2,0.);
  // molten: it glows by itself
  o+=vec3(1.,.30,.035)*k.y*(.045+.30*(1.-nv)*(1.-nv)+.14*cav);
  return o; }
`
const FS_MINI = GOLD + `in vec2 uv; uniform vec2 px; out vec4 o;
void main(){ vec4 a=vec4(0), b=vec4(0); for(int i=0;i<4;i++){ vec2 u=uv+(vec2(i&1,i>>1)-.5)*px*.5; a+=texture(A,u)*.25; b+=texture(B,u)*.25; }
  float c=smoothstep(.15,.5,a.w); if(c<=0.){ o=vec4(0); return; } o=vec4(min(gold(vec2(uv.x,1.-uv.y)*size,a,b,2.),vec3(4.)),1)*c; } `
const VS_COMP = `uniform sampler2D env; uniform vec4 cheeks[${FACES}]; uniform vec2 brow[${FACES}]; out vec2 uv; flat out vec3 skin[${FACES}]; flat out float shade[${FACES}];
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);
  for(int i=0;i<${FACES};i++){ vec3 a=textureLod(env,cheeks[i].xy,2.5).rgb, b=textureLod(env,cheeks[i].zw,2.5).rgb; skin[i]=dot(a,vec3(1))>dot(b,vec3(1))?a:b; shade[i]=min(dot(skin[i],vec3(1)), 1.3*dot(textureLod(env,brow[i],1.5).rgb,vec3(1))); } } `
const FS_COMP = GOLD + `in vec2 uv; flat in vec3 skin[${FACES}]; flat in float shade[${FACES}]; uniform sampler2D cam, mini, wide; uniform vec4 box, eyes[${FACES*2}], gaze[${FACES}]; uniform float key; uniform vec2 shutter; out vec4 o;
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; vec4 a=texture(A,uv), b=texture(B,uv);
  float grain=fract(52.9829189*fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715))));
  if(shutter.x*shutter.x+shutter.y*shutter.y>0.) for(int i=1;i<4;i++){ vec2 k=shutter*(float(i)-grain)/3.; a+=texture(A,uv+k)+texture(A,uv-k); b+=texture(B,uv+k)+texture(B,uv-k); if(i==3){ a/=7.; b/=7.; } } // the smear of a fast head
  float fw=fwidth(a.w), quick=length(shutter*size)/fO[0].z;
  vec2 E=P; float glow=0.; // behind the holes the eyes are bigger and look where we want
  for(int i=0;i<${FACES*2};i++){ if(i>=faces*2) break; vec4 e=eyes[i], g=gaze[i>>1]; if(e.w<=0.) continue; vec2 q=P-e.xy-g.xy; float k=max(0.,1.-dot(q,q)/(e.z*e.z)); k*=k; E-=(g.xy+q*g.z)*k; glow+=k*g.w; }
  vec3 raw=texture(cam,vec2(E.x/size.x,1.-E.y/size.y)).rgb, c=lin(raw); c*=1.+glow*exp(-3.*dot(c,vec3(.3,.6,.1))); float S=fO[0].z;
  vec2 bd=min(P-box.xy,box.zw-P)/S; float edge=smoothstep(0.,.18,min(bd.x,bd.y));
  float aa=clamp(fw*.9,.05,.34), cov=smoothstep(.35-aa,.35+aa,a.w); cov=mix(cov,smoothstep(.02,.50,a.w),smoothstep(.0,.012,quick));
  float zone=clamp(-a.z/max(a.w,.01),0.,1.); if(zone>0.){ // at the hairline the strands stay over the gold
    vec3 sk=skin[0]; float best=1e9, sd=shade[0]; for(int i=0;i<${FACES};i++){ if(i>=faces) break; float d=length(P-fO[i].xy)/fO[i].z; if(d<best){ best=d; sk=skin[i]; sd=shade[i]; S=fO[i].z; } }
    float ls=dot(sk,vec3(1)), lc=dot(raw,vec3(1)); vec3 q=raw/(lc+.03)-sk/(ls+.03);
    cov*=1.-smoothstep(.12,.42,zone)*smoothstep(.28,.56,length(q)*3.4*smoothstep(.34,.70,lc)+max(0.,.72-lc/sd)*1.3*smoothstep(.10,.34,sd)); }
  vec4 g=texture(mini,uv), gw=texture(wide,uv); float sh=texture(mini,uv+vec2(0,.028*S/size.y)).a, shw=texture(wide,uv+vec2(0,.05*S/size.y)).a;
  c*=1.-edge*(.50*sh+.30*shw)/(1.+.6*glow);                         // weight: the gold shades the skin under it
  float lit=dot(c,vec3(.3,.59,.11)); vec3 al=c/(key+lit*.6);
  c+=edge*al*gw.rgb*vec3(1.,.86,.55)*.60;                          // warm bounce on the neck and the hair
  if(cov>0.){ vec3 m=gold(P,a,b,.9+min(quick*40.,2.)), x=max(m-.72,0.); c=mix(c,min(m,.72)+.28*(1.-exp(-x/.42)),cov); } // soft shoulder for the metal only: the camera picture stays as it is
  c+=edge*(g.rgb*.02+gw.rgb*.03)*smoothstep(.1,.7,gw.r)*(1.-.7*cov);         // lens glow of the brightest metal
  o=vec4(sqrt(max(c,0.)),1);} `

// ---------------------------------------------------------------- GL helpers
function program(gl, vertex, fragment) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type)
    gl.shaderSource(h, HEAD + body)
    gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + body.slice(0, 200))
    gl.attachShader(p, h)
    gl.deleteShader(h)
  }
  gl.linkProgram(p)
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p))
  const u = {}
  const n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS)
  for (let i = 0; i < n; i++) {
    const name = gl.getActiveUniform(p, i).name
    u[name.replace('[0]', '')] = gl.getUniformLocation(p, name)
  }
  return {p, u}
}

function texture(gl, w, h, format, mip, wrap) {
  const t = gl.createTexture()
  gl.bindTexture(gl.TEXTURE_2D, t)
  gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, format, w, h)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, wrap ?? gl.CLAMP_TO_EDGE)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, wrap ?? gl.CLAMP_TO_EDGE)
  return t
}

function target(gl, w, h, formats, mip, depth) {
  const fb = gl.createFramebuffer()
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb)
  const tex = formats.map((f, i) => {
    const t = texture(gl, w, h, f, mip)
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, t, 0)
    return t
  })
  if (depth) {
    const r = gl.createRenderbuffer()
    gl.bindRenderbuffer(gl.RENDERBUFFER, r)
    gl.renderbufferStorage(gl.RENDERBUFFER, gl.DEPTH_COMPONENT24, w, h)
    gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, r)
  }
  gl.drawBuffers(tex.map((_, i) => gl.COLOR_ATTACHMENT0 + i))
  const status = gl.checkFramebufferStatus(gl.FRAMEBUFFER)
  if (status !== gl.FRAMEBUFFER_COMPLETE) throw new Error('midas: framebuffer ' + status)
  gl.clearColor(0, 0, 0, 0)
  gl.clear(gl.COLOR_BUFFER_BIT)
  return {fb, tex, w, h}
}

function stream(gl, count, sizes, instanced, indices) {
  const stride = sizes.reduce((a, b) => a + b, 0)
  const va = gl.createVertexArray()
  const bo = gl.createBuffer()
  const data = new Float32Array(count * stride)
  gl.bindVertexArray(va)
  gl.bindBuffer(gl.ARRAY_BUFFER, bo)
  gl.bufferData(gl.ARRAY_BUFFER, data.byteLength, gl.DYNAMIC_DRAW)
  let offset = 0
  for (let i = 0; i < sizes.length; i++) {
    gl.enableVertexAttribArray(i)
    gl.vertexAttribPointer(i, sizes[i], gl.FLOAT, false, stride * 4, offset * 4)
    if (instanced) gl.vertexAttribDivisor(i, 1)
    offset += sizes[i]
  }
  if (indices) gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, indices)
  gl.bindVertexArray(null)
  return {va, bo, data, stride, n: 0}
}

function upload(gl, s) {
  gl.bindVertexArray(s.va)
  gl.bindBuffer(gl.ARRAY_BUFFER, s.bo)
  gl.bufferData(gl.ARRAY_BUFFER, s.data.byteLength, gl.DYNAMIC_DRAW)
  gl.bufferSubData(gl.ARRAY_BUFFER, 0, s.data, 0, s.n * s.stride)
}

// tileable smooth noise, the same as in the liquid effect
function noiseTexture(gl) {
  const N = 256
  const d = new Float32Array(N * N * 4)
  for (let c = 0; c < 4; c++) {
    let lo = 9, hi = -9
    for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) {
      let sum = 0, amp = 1
      for (let cells = 8; cells <= 32; cells *= 2) {
        const u = x / N * cells, v = y / N * cells, i = Math.floor(u), j = Math.floor(v)
        let a = u - i, b = v - j
        a = a * a * a * (a * (a * 6 - 15) + 10)
        b = b * b * b * (b * (b * 6 - 15) + 10)
        const x0 = i + c * 101 + cells * 7, x1 = (i + 1) % cells + c * 101 + cells * 7, y0 = j + c * 57, y1 = (j + 1) % cells + c * 57
        sum += amp * mix(mix(hash(x0, y0), hash(x1, y0), a), mix(hash(x0, y1), hash(x1, y1), a), b)
        amp *= .45
      }
      d[(y * N + x) * 4 + c] = sum
      lo = Math.min(lo, sum)
      hi = Math.max(hi, sum)
    }
    for (let i = c; i < d.length; i += 4) d[i] = (d[i] - lo) / (hi - lo)
  }
  const t = texture(gl, N, N, gl.RGBA16F, true, gl.REPEAT)
  gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, N, N, gl.RGBA, gl.FLOAT, d)
  gl.generateMipmap(gl.TEXTURE_2D)
  return t
}

// ---------------------------------------------------------------- one face
class Face {
  constructor(id) {
    this.id = id
    this.has = false
    this.lost = 0                              // seconds since the face disappeared
    this.shown = 1                             // 0 - no gold: it shrinks when the face is lost and spreads again when it is back
    this.live = new Float32Array(POINTS * 3)   // landmarks of this frame, z towards the viewer
    this.pts = new Float32Array(VERTS * 3)     // the surface that is drawn: live or solid, with closed holes and the skirt
    this.caught = new Float32Array(POINTS * 3) // the expression at the moment when the gold sets
    this.isCaught = false
    this.C = new Float32Array(3)
    this.X = new Float32Array(3); this.Y = new Float32Array(3); this.F = new Float32Array(3)
    this.S = 1
    this.vx = this.vy = 0
    this.stream = 0                            // strength of the stream from above
    this.eyes = new Float32Array(4)            // centres of the irises
    this.drops = []                            // free drops: x y vx vy radius born
    this.fallen = new Uint8Array(DRIPS.length / 5)
    this.noseGone = false
    this.solidDir = new Float32Array(2)        // where down was when the drips set, in the axes of the face
    this.rot = new Float32Array([1, 0, 0, 0, 1, 0, 0, 0, 1])
  }

  update(p, dt, t) {
    const L = this.live
    for (let i = 0; i < POINTS; i++) { L[i * 3] = p[i * 3]; L[i * 3 + 1] = p[i * 3 + 1]; L[i * 3 + 2] = -p[i * 3 + 2] }
    const cx = (L[30] + L[456]) / 2, cy = (L[31] + L[457]) / 2
    if (!this.has) this.shown = t > .1 ? 0 : 1
    this.shown = Math.min(1, this.shown + dt / .15)
    const same = this.has && !this.lost
    this.lost = 0
    this.vx = same ? mix(this.vx, (cx - this.C[0]) / dt, .6) : 0
    this.vy = same ? mix(this.vy, (cy - this.C[1]) / dt, .6) : 0
    this.axes(L)
    for (let k = 0; k < 2; k++) { this.eyes[k * 2] = p[IRIS[k] * 3]; this.eyes[k * 2 + 1] = p[IRIS[k] * 3 + 1] }
    this.has = true
  }

  hold(dt) {
    this.lost += dt
    this.shown = Math.max(0, this.shown - dt / .3)
    this.vx = this.vy = 0
    if (this.lost > 1.6) this.forget()
  }

  forget() {
    Object.assign(this, {has: false, isCaught: false, captured: false, noseGone: false, drops: [], lost: 0})
    this.fallen.fill(0)
  }

  axes(L) {
    const {X, Y, F, C} = this
    for (let k = 0; k < 3; k++) { X[k] = L[454 * 3 + k] - L[234 * 3 + k]; Y[k] = L[152 * 3 + k] - L[10 * 3 + k]; C[k] = (L[152 * 3 + k] + L[10 * 3 + k]) / 2 }
    this.S = Math.hypot(Y[0], Y[1], Y[2]) || 1
    norm(X)
    const d = X[0] * Y[0] + X[1] * Y[1] + X[2] * Y[2]
    for (let k = 0; k < 3; k++) Y[k] -= X[k] * d
    norm(Y)
    F[0] = X[1] * Y[2] - X[2] * Y[1]; F[1] = X[2] * Y[0] - X[0] * Y[2]; F[2] = X[0] * Y[1] - X[1] * Y[0]
  }

  // surface of this frame
  pose(t, hold) {
    const {live: L, pts: P, S, X, F} = this
    if (!this.isCaught && t >= CAPTURE) { // drawn before the gold hides everything, so nothing jumps here
      this.caught.set(L)
      this.isCaught = true
      this.solidDir[0] = X[1] // gravity (0, 1) along the axes across and down the face, both on the screen
      this.solidDir[1] = X[0]
    }
    P.set(L)
    const k = this.isCaught ? 1 - release(t) : 0
    if (k > 0) {
      const m = fit(this.caught, L, this.rot), hit = shake(t) * .011 * S // the knock shakes the metal, not the person inside
      m[3] += X[0] * hit; m[4] += X[1] * hit
      const R = this.rot, c = this.caught
      for (let i = 0; i < POINTS; i++) {
        const w = k * hold[i]
        const x = c[i * 3] - m[0], y = c[i * 3 + 1] - m[1], z = c[i * 3 + 2] - m[2]
        for (let a = 0; a < 3; a++) P[i * 3 + a] = mix(L[i * 3 + a], m[3 + a] + m[6] * (R[a * 3] * x + R[a * 3 + 1] * y + R[a * 3 + 2] * z), w)
      }
    }
    // lids: a dome; mouth: a shallow hollow
    this.close(EYE_R, 0, .018)
    this.close(EYE_L, 1, .018)
    const open = Math.hypot(P[13 * 3] - P[14 * 3], P[13 * 3 + 1] - P[14 * 3 + 1]) / S
    this.close(MOUTH, 2, .004 - open * 1.1)
    // skirt: over the skull at the top, round the jaw at the bottom
    const {Y, C} = this
    OVAL.forEach((i, n) => {
      const x = P[i * 3] - C[0], y = P[i * 3 + 1] - C[1], z = P[i * 3 + 2] - C[2]
      let a = x * X[0] + y * X[1] + z * X[2], b = x * Y[0] + y * Y[1] + z * Y[2]
      const l = Math.hypot(a, b) || 1
      a /= l; b /= l
      const top = smooth(-.55, -.97, b), low = smooth(.3, .95, b)
      for (let r = 0; r < 2; r++) {
        const e = SKIRT[r] * S, out = e * mix(mix(.42, .80, top), .34, low) * (r ? .86 : 1), back = e * mix(mix(.90, .50, top), .85, low) * (r ? 1.15 : .8)
        const o = (POINTS + 3 + r * OVAL.length + n) * 3
        for (let q = 0; q < 3; q++) P[o + q] = P[i * 3 + q] + (X[q] * a + Y[q] * b) * out - F[q] * back
      }
    })
  }

  close(ring, slot, up) {
    const {pts: P, F, S} = this
    let x = 0, y = 0, z = 0
    for (const i of ring) { x += P[i * 3]; y += P[i * 3 + 1]; z += P[i * 3 + 2] }
    const o = (POINTS + slot) * 3, n = ring.length
    P[o] = x / n + F[0] * up * S; P[o + 1] = y / n + F[1] * up * S; P[o + 2] = z / n + F[2] * up * S
  }
}
const SKIRT = [.10, .27]
const IRIS = [468, 473]

// cylinder unwrap of the average face: the same place in the tile for everybody, so the map of the flow is made before the show
function unwrap(canon, neighbours) {
  const uv = new Float32Array(VERTS * 2), hold = new Float32Array(POINTS) // hold: 1 - follows the solid mask, 0 - stays on the live outline
  const cy = (canon[31] + canon[457]) / 2, cz = (canon[32] + canon[458]) / 2
  for (let i = 0; i < POINTS; i++) {
    uv[i * 2] = Math.atan2(canon[i * 3], cz - canon[i * 3 + 2] + .46) * .47 / TU + .5
    uv[i * 2 + 1] = (canon[i * 3 + 1] - cy) / TU + .5
  }
  ;[EYE_R, EYE_L, MOUTH].forEach((ring, k) => {
    let u = 0, v = 0
    for (const i of ring) { u += uv[i * 2]; v += uv[i * 2 + 1] }
    uv[(POINTS + k) * 2] = u / ring.length
    uv[(POINTS + k) * 2 + 1] = v / ring.length
  })
  OVAL.forEach((i, k) => {
    const u = uv[i * 2] - .5, v = uv[i * 2 + 1] - .5, l = Math.hypot(u, v)
    for (let r = 0; r < 2; r++) {
      const o = (POINTS + 3 + r * OVAL.length + k) * 2, e = SKIRT[r] / TU / l
      uv[o] = u * (1 + e) + .5
      uv[o + 1] = v * (1 + e) + .5
    }
  })
  // rings of the mesh, counted from the outline
  const ring = new Int8Array(POINTS).fill(9)
  for (const i of OVAL) ring[i] = 0
  for (let pass = 0; pass < 3; pass++) for (let i = 0; i < POINTS; i++) for (const j of neighbours[i]) ring[i] = Math.min(ring[i], ring[j] + 1)
  for (let i = 0; i < POINTS; i++) hold[i] = [0, .45, .85][ring[i]] ?? 1
  return {uv, hold}
}

function norm(a) { const l = Math.hypot(a[0], a[1], a[2]) || 1; a[0] /= l; a[1] /= l; a[2] /= l }

// rotation, scale and shift that lay the points a on b (Horn, power iteration); out: mean a, mean b, scale; the rotation goes to R
function fit(a, b, R) {
  const m = new Float64Array(7)
  for (const i of STABLE) for (let k = 0; k < 3; k++) { m[k] += a[i * 3 + k] / STABLE.length; m[3 + k] += b[i * 3 + k] / STABLE.length }
  const M = new Float64Array(9)
  let sa = 0, sb = 0
  for (const i of STABLE) for (let p = 0; p < 3; p++) {
    const u = a[i * 3 + p] - m[p], w = b[i * 3 + p] - m[3 + p]
    sa += u * u; sb += w * w
    for (let q = 0; q < 3; q++) M[p * 3 + q] += u * (b[i * 3 + q] - m[3 + q])
  }
  m[6] = Math.sqrt(sb / Math.max(sa, 1e-6))
  const [xx, xy, xz, yx, yy, yz, zx, zy, zz] = M
  const N = [xx + yy + zz, yz - zy, zx - xz, xy - yx, yz - zy, xx - yy - zz, xy + yx, zx + xz, zx - xz, xy + yx, yy - xx - zz, yz + zy, xy - yx, zx + xz, yz + zy, zz - xx - yy]
  const shift = Math.sqrt(sa * sb)
  let q = [1, .01, .01, .01]
  for (let n = 0; n < 40; n++) {
    const r = [0, 1, 2, 3].map(i => N[i * 4] * q[0] + N[i * 4 + 1] * q[1] + N[i * 4 + 2] * q[2] + N[i * 4 + 3] * q[3] + shift * q[i])
    const l = Math.hypot(r[0], r[1], r[2], r[3]) || 1
    q = r.map(x => x / l)
  }
  const [w, x, y, z] = q
  R.set([1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y), 2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x), 2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y)])
  return m
}

// arrival of the pouring gold: Dijkstra over a grid, fast down, slow sideways, slower on the ridges, so it goes round them and closes behind
// channels: arrival, distance inside the outline, melting, brows
function flowMap(uv) {
  const N = FLOW, out = new Float32Array(N * N * 4)
  const speed = new Float32Array(N * N), T = new Float32Array(N * N).fill(9)
  const at = i => [(uv[i * 2] - .5) * TU, (uv[i * 2 + 1] - .5) * TU]
  const line = (x, y, a, b) => { const ex = b[0] - a[0], ey = b[1] - a[1], k = clamp(((x - a[0]) * ex + (y - a[1]) * ey) / (ex * ex + ey * ey + 1e-9), 0, 1); return Math.hypot(x - a[0] - ex * k, y - a[1] - ey * k) }
  const ridges = RIDGES.map(r => r.map(at)), oval = OVAL.map(at), brows = BROWS.map(r => r.map(at)), pour = [0, 0], nose = at(1), wings = [at(129), at(358)], lip = at(14)
  for (let j = 0; j < N; j++) for (let i = 0; i < N; i++) {
    const x = ((i + .5) / N - .5) * TU, y = ((j + .5) / N - .5) * TU, o = j * N + i
    let slow = 1
    ridges.forEach((r, k) => { let d = 9; for (let n = 1; n < r.length; n++) d = Math.min(d, line(x, y, r[n - 1], r[n])); slow *= 1 - RIDGE_SLOW[k] * Math.exp(-((d / RIDGE_WIDE[k]) ** 2)) })
    speed[o] = slow * (.34 + 1.45 * noise(x * 8.5 + 30, y * 1.6 + 9)) * (.75 + .5 * noise(x * 17, y * 6 + 50))
    // outline: signed distance to the oval, moved by noise
    let d = 9, inside = false
    for (let n = 0; n < oval.length; n++) {
      const a = oval[n], b = oval[(n + 1) % oval.length]
      d = Math.min(d, line(x, y, a, b))
      if ((a[1] > y) !== (b[1] > y) && x < (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]) + a[0]) inside = !inside
    }
    const top = smooth(.1, -.4, y), low = smooth(.36, .50, y)
    const rag = (noise(x * 11 + 3, y * 5 + 7) - .5) * mix(.10, .17, top) * (1 - low * .7) + (noise(x * 26, y * 12 + 3) - .5) * .05 * (1 - low * .6)
    out[o * 4 + 1] = (inside ? d : -d) + mix(mix(.015, .13, top * smooth(.40, .02, Math.abs(x))), .125, low * smooth(.34, .16, Math.abs(x))) + rag * (1 - .6 * smooth(.1, .3, y))
    // melting: from the top down in tongues, longer beside the nose, in the sockets and on the tip of the nose
    const socket = Math.exp(-(((Math.abs(x) - .17) / .07) ** 2) - ((y + .13) / .05) ** 2) + Math.exp(-((x - wings[0][0]) ** 2 + (y - wings[0][1]) ** 2) / .0022) + Math.exp(-((x - wings[1][0]) ** 2 + (y - wings[1][1]) ** 2) / .0022) + .8 * Math.exp(-((x - lip[0]) ** 2 / .006 + (y - lip[1] - .05) ** 2 / .0008))
    const tip = Math.exp(-((x - nose[0]) ** 2 / .0016 + (y - nose[1] - .01) ** 2 / .0022))
    const tongue = noise(x * 13 + 70, y * 1.1 + 2)
    out[o * 4 + 2] = 3.50 + .74 * clamp((y + .58) / 1.1, 0, 1.1) + (tongue - .5) * .42 + .14 * Math.min(socket, 1) + .10 * tip - .34 * smooth(.34, .58, Math.abs(x)) + (noise(x * 24, y * 4) - .5) * .05
    let brow = 9
    for (const r of brows) for (let n = 1; n < r.length; n++) brow = Math.min(brow, line(x, y, r[n - 1], r[n]))
    out[o * 4 + 3] = smooth(.050, .025, brow) * smooth(.40, .31, Math.abs(x))
  }
  // sources: the place under the stream, then the hairline
  const heap = []
  const push = (t, o) => { heap.push([t, o]); let i = heap.length - 1; while (i) { const p = (i - 1) >> 1; if (heap[p][0] <= heap[i][0]) break; [heap[p], heap[i]] = [heap[i], heap[p]]; i = p } }
  const pop = () => { const r = heap[0], l = heap.pop(); if (heap.length) { heap[0] = l; let i = 0; for (;;) { let c = 2 * i + 1; if (c >= heap.length) break; if (c + 1 < heap.length && heap[c + 1][0] < heap[c][0]) c++; if (heap[i][0] <= heap[c][0]) break; [heap[i], heap[c]] = [heap[c], heap[i]]; i = c } } return r }
  for (let i = 0; i < N; i++) {
    const x = ((i + .5) / N - .5) * TU
    let y = 9 // hairline above this column
    for (let n = 0; n < oval.length; n++) { const a = oval[n], b = oval[(n + 1) % oval.length]; if ((a[0] > x) !== (b[0] > x)) y = Math.min(y, a[1] + (b[1] - a[1]) * (x - a[0]) / (b[0] - a[0])) }
    if (y > .0) continue
    const j = clamp(Math.floor(((y - .18) / TU + .5) * N), 0, N - 1), o = j * N + i
    const t = .34 + .55 * noise(x * 6.5 + 11, 3) + .7 * Math.max(0, Math.abs(x) - .12)
    if (t < T[o]) { T[o] = t; push(t, o) }
  }
  {
    const a = at(10), b = at(151), x = mix(a[0], b[0], .45), y = mix(a[1], b[1], .45), o = clamp(Math.floor((y / TU + .5) * N), 0, N - 1) * N + clamp(Math.floor((x / TU + .5) * N), 0, N - 1)
    pour[0] = x; pour[1] = y
    T[o] = POUR[0] - .015; push(T[o], o)
  }
  const gcd = (a, b) => b ? gcd(b, a % b) : a
  const steps = []
  for (let a = -4; a <= 4; a++) for (let b = -4; b <= 4; b++) if (gcd(Math.abs(a), Math.abs(b)) === 1) {
    const l = Math.hypot(a, b), c = b / l, v = 1 / Math.hypot(c / (c > 0 ? 1.36 : .42), a / l / .70) // an oval front
    steps.push([a, b, l * TU / N / v])
  }
  while (heap.length) {
    const [t, o] = pop()
    if (t > T[o]) continue
    const i = o % N, j = (o / N) | 0
    for (const [a, b, c] of steps) {
      const x = i + a, y = j + b
      if (x < 0 || y < 0 || x >= N || y >= N) continue
      const q = y * N + x, n = t + c * 2 / (speed[o] + speed[q])
      if (n < T[q] - 1e-5) { T[q] = n; push(n, q) }
    }
  }
  // nothing may stay open when the gold sets; then soften the creases of the grid
  for (let o = 0; o < N * N; o++) T[o] = T[o] < .9 ? T[o] : .9 + .40 * (1 - Math.exp(-(T[o] - .9) / .40))
  for (let j = 0; j < N; j++) for (let i = 0; i < N; i++) { // the first splash is round
    const l = Math.hypot(((i + .5) / N - .5) * TU - pour[0], (((j + .5) / N - .5) * TU - pour[1]) * .85) * (1 + .5 * (noise(i * .16 + 5, j * .16) - .5))
    T[j * N + i] = mix(POUR[0] - .02 + l * 1.15, T[j * N + i], smooth(.04, .17, l))
  }
  let A = T, B = new Float32Array(N * N)
  for (let pass = 0; pass < 4; pass++) {
    for (let j = 0; j < N; j++) for (let i = 0; i < N; i++) {
      let s = 0, w = 0
      for (let b = -1; b <= 1; b++) for (let a = -1; a <= 1; a++) { const x = i + a, y = j + b; if (x < 0 || y < 0 || x >= N || y >= N) continue; const k = (2 - Math.abs(a)) * (2 - Math.abs(b)); s += A[y * N + x] * k; w += k }
      B[j * N + i] = s / w
    }
    [A, B] = [B, A]
  }
  for (let o = 0; o < N * N; o++) out[o * 4] = A[o]
  return {out, pour}
}

// ---------------------------------------------------------------- effect
// quality 0 - for weak phones
export async function create(gl, W, H, quality = 1, options = {}) {
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('midas: no renderable half-float textures')
  gl.getExtension('EXT_color_buffer_float')
  const base = (await (await fetch('/data/triangles.json')).json()).flat(), {canon} = await (await fetch('/effect/face.json')).json()
  const index = [...base]
  const neighbours = Array.from({length: POINTS}, () => new Set())
  for (let i = 0; i < base.length; i += 3) for (let a = 0; a < 3; a++) for (let b = 0; b < 3; b++) if (a !== b) neighbours[base[i + a]].add(base[i + b])
  ;[EYE_R, EYE_L, MOUTH].forEach((ring, k) => ring.forEach((a, i) => index.push(a, ring[(i + 1) % ring.length], POINTS + k)))
  const n0 = OVAL.length
  for (let i = 0; i < n0; i++) {
    const j = (i + 1) % n0, a = POINTS + 3 + i, b = POINTS + 3 + j
    index.push(OVAL[i], OVAL[j], a, OVAL[j], b, a, a, b, a + n0, b, b + n0, a + n0)
  }
  const indexCount = index.length
  gl.bindVertexArray(null)
  const ib = gl.createBuffer()
  gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, ib)
  gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(index), gl.STATIC_DRAW)

  const pCopy = program(gl, VS_FULL, FS_COPY), pEnv = program(gl, VS_FULL, FS_ENV), pPos = program(gl, VS_TILE, FS_POS), pCap = program(gl, VS_TILE, FS_CAP)
  const pBlur = program(gl, VS_FULL, FS_BLUR), pFilm = program(gl, VS_FULL, FS_FILM), pBump = program(gl, VS_FULL, FS_BUMP), pGold = program(gl, VS_GOLD, FS_GOLD)
  const pCap2 = program(gl, VS_CAP, FS_CAP2), pRoom = program(gl, VS_ROOM, FS_ROOM), pMini = program(gl, VS_FULL, FS_MINI), pComp = program(gl, VS_COMP, FS_COMP)

  const CAP = CAPS[quality], BUMP = CAP, FILM = FILMS[quality], ROOM = ROOMS[quality], FIELD = FIELDS[quality]
  const half = gl.RGBA16F, long = Math.max(W, H), short = Math.min(W, H)
  const fw = Math.round(W * FIELD), fh = Math.round(H * FIELD), bw = Math.round(W / MINI), bh = Math.round(H / MINI)
  const env = target(gl, Math.round(ENV * W / long), Math.round(ENV * H / long), [gl.RGBA8], true)
  const room = target(gl, ROOM, ROOM, [half], true)
  const goldT = target(gl, fw, fh, [half, half], false, true)
  const mini = target(gl, bw, bh, [half]), miniB = target(gl, bw, bh, [half])
  const qw = Math.round(bw / 2), qh = Math.round(bh / 2)
  const wide = target(gl, qw, qh, [half]), wideB = target(gl, qw, qh, [half])
  const posB = target(gl, POS, POS, [half])
  const noiseT = noiseTexture(gl)
  const slots = []
  for (let i = 0; i < FACES; i++) {
    const f = new Face(i)
    f.pos = target(gl, POS, POS, [half], true)
    f.cap = target(gl, CAP, CAP, [half], true)
    f.film = target(gl, FILM, FILM, [half])
    f.bump = target(gl, BUMP, BUMP, [half])
    slots.push(f)
  }
  const {uv, hold} = unwrap(canon, neighbours), {out: map, pour} = flowMap(uv)
  const flow = texture(gl, FLOW, FLOW, half, false)
  gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, FLOW, FLOW, gl.RGBA, gl.FLOAT, map)
  const smoothClamp = gl.createSampler()
  gl.samplerParameteri(smoothClamp, gl.TEXTURE_MIN_FILTER, gl.LINEAR)
  gl.samplerParameteri(smoothClamp, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.samplerParameteri(smoothClamp, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE)
  gl.samplerParameteri(smoothClamp, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
  const empty = gl.createVertexArray()
  const meshV = stream(gl, VERTS, [2, 3, 2], false, ib)
  const capsV = stream(gl, MAX_CAPS * FACES, [4, 4, 4], true, null)
  const used = new Uint8Array(FACES), uO = new Float32Array(FACES * 4), uE = new Float32Array(FACES * 8), uG = new Float32Array(FACES * 4)

  // the detector order is not stable: match by distance
  function track(faces, t, dt) {
    used.fill(0)
    for (const p of faces) {
      let best = -1, near = 1e9
      for (let j = 0; j < FACES; j++) {
        if (used[j]) continue
        const f = slots[j], d = f.has ? Math.hypot(p[3] - f.live[3], p[4] - f.live[4]) / f.S : 1.2
        if (d < near) { near = d; best = j }
      }
      if (best < 0 || (near > 1.3 && slots[best].has)) continue
      used[best] = 1
      slots[best].update(p, dt, t)
    }
    for (const f of slots) if (f.has && !used[f.id]) f.hold(dt)
  }

  // ---------- drips and drops
  let scale = 1
  function cap(ax, ay, bx, by, r0, r1, r2, hide, light, heat, place, wave = 0) {
    r0 *= scale; r1 *= scale; r2 *= scale
    if (capsV.n >= MAX_CAPS * FACES || Math.max(r0, r2) < .4) return
    capsV.data.set([ax, ay, bx, by, r0, r1, r2, hide, light, heat, wave, place], capsV.n++ * 12)
  }

  function drip(f, t, dt) {
    const {pts: P, S, X, solidDir: D} = f, solid = settle(t) * (1 - smooth(3.35, 3.6, t))
    // down for the solid drips turns with the head, for the liquid ones it is the real down
    let dx = 0, dy = 1
    if (f.isCaught) {
      const e = Math.hypot(X[0], X[1]) || 1, sx = X[0] / e, sy = X[1] / e
      const gx = sx * D[0] / e - sy * D[1] / e, gy = sy * D[0] / e + sx * D[1] / e, k = 1 - smooth(3.4, 3.7, t)
      dx = mix(0, gx, k); dy = mix(1, gy, k)
      const l = Math.hypot(dx, dy) || 1
      dx /= l; dy /= l
    }
    f.stream = 0
    scale = f.shown
    if (t < POUR[3] && f.shown) { // the stream from above; first its heavy head comes down, at the end its tail runs out
      const tx = mix(P[30], P[151 * 3], .45), ty = mix(P[31], P[151 * 3 + 1], .45), top = Math.min(-S * .08, ty - S * .5), way = ty - top
      const y1 = top + way * clamp((t + .02) / POUR[0], 0, 1) ** 1.7, y0 = top - S * .1 + (way + S * .1) * clamp((t - POUR[1]) / (POUR[2] - POUR[1]), 0, 1) ** 1.8
      const thin = 1 - .55 * smooth(POUR[1] - .15, POUR[2], t), hit = smooth(POUR[0] - .03, POUR[0] + .06, t), merge = smooth(POUR[0] + .08, POUR[0] + .20, t), R = S * .034 * thin, lean = Math.sin(t * 5.2 + 1) * S * .012
      if (y1 - y0 > S * .01) {
        cap(tx + lean, y0, tx, y1 + S * .012 * hit, R * .95, R, R * mix(1.35, 1, merge), -merge * S * .07, 1, .45, -.4, 1 + t * 58)
        const bx = Math.sin(t * 7.5) * R * 1.5
        cap(tx + lean + Math.sin(t * 6 + 2) * R * 1.2, y0 - S * .03, tx + bx, y1 - S * .03 * (1 - hit), R * .42, R * .5, R * .55, -merge * S * .06, 1, .45, -.4, 9 + t * 64)
      }
      f.stream = hit * (1 - smooth(POUR[2] - .06, POUR[3], t))
    }
    for (let i = 0; i < DRIPS.length / 5; i++) {
      const [place, birth, length, R, order] = DRIPS.slice(i * 5, i * 5 + 5)
      const a = place * (JAW.length - 1), n = Math.min(Math.floor(a), JAW.length - 2), u = a - n, p = JAW[n] * 3, q = JAW[n + 1] * 3
      const x = mix(P[p], P[q], u), y = mix(P[p + 1], P[q + 1], u)
      const grow = 1 - Math.exp(-Math.max(0, Math.min(t, 1.7) - birth) * 4.2)
      if (t < birth || !f.shown) continue
      let L = length * grow, r2 = R * smooth(0, .22, t - birth), r1 = R * .52, r0 = R * mix(1.4, 3.0, grow), heat = (1 - solid) * .7
      if (t > 3.4) { // melting: it swells, stretches, drops, and again
        const start = 3.52 + order * .5, step = .235 + .05 * hash(i, 5), e = (t - start) / step, c = Math.floor(e)
        const amount = 1 - smooth(4.30, 4.62, t)
        if (e >= 0) {
          const h = e - c, big = 1.05 + .75 * hash(i, 9 + c)
          if (c + 1 > f.fallen[i] && c < FALLS && amount > .1) { // the drop of the finished cycle comes off
            if (c >= 1 || order < .5) {
              const s = R * (1.35 + .55 * hash(i, 9 + c)) * S
              f.drops.push([x + dx * L * S * 1.15, y + dy * L * S * 1.15, f.vx * .55, f.vy * .4 + S * .5, s, t])
            }
            f.fallen[i] = c + 1
          }
          L = mix(length * .35, length * (1.1 + .5 * hash(i, 3 + c)), h * h) * amount
          r2 = R * mix(.75, 1.25 * big, smooth(.1, 1, h)) * amount
          r1 = R * mix(.75, .34, h) * amount
          r0 *= amount
        } else {
          const g = smooth(3.4, start, t)
          L *= 1 + .5 * g; r2 *= 1 + .45 * g; r1 *= 1 - .25 * g
        }
      }
      if (r2 < .001) continue
      const back = .022 * S // the root starts inside the mask
      cap(x - dx * back, y - dy * back, x + dx * L * S, y + dy * L * S, r0 * S, r1 * S, r2 * S, back * 1.6 / (L * S + back), 1, heat, .5)
    }
    // the last drop: gathers on the tip of the nose, hangs, falls
    const nx = P[1 * 3] * .45 + P[2 * 3] * .55, ny = P[1 * 3 + 1] * .35 + P[2 * 3 + 1] * .65
    if (t > 4.05 && !f.noseGone && f.shown === 1) {
      const g = smooth(4.05, 4.5, t), e = smooth(4.42, 4.60, t), r = S * .0215 * g
      const L = r * .7 + S * .055 * e * e
      if (t >= 4.60) { f.noseGone = true; f.drops.push([nx, ny + L, f.vx * .6, f.vy * .5 + S * .25, r, t]) }
      else cap(nx, ny - r * .3, nx, ny + L + r * .4, r * mix(.9, .35, e), r * mix(.8, .22, e), r, 0, 1, .25, .1)
    }
    if (f.noseGone && t < 4.72 && f.shown) { // the thread springs back
      const k = 1 - smooth(4.60, 4.72, t)
      cap(nx, ny - S * .004, nx, ny + S * .03 * k, S * .008 * k, S * .004 * k, S * .006 * k, 0, 1, .2, .1)
    }
    scale = 1
    f.drops = f.drops.filter(d => d[1] < H + S && t - d[5] < 1.2)
    for (const d of f.drops) {
      const a = t - d[5], x = d[0] + d[2] * a, y = d[1] + d[3] * a + .5 * G * S * a * a, v = d[3] + G * S * a
      const tail = d[4] * mix(3.4, 1.1, smooth(0, .16, a)) + Math.min(v * .006, S * .07), r = d[4] * (1 + .10 * Math.sin(a * 46) * Math.exp(-a * 7)) * (1 - smooth(4.90, 4.98, t))
      const speed = Math.hypot(d[2], v) || 1
      cap(x - d[2] / speed * tail, y - v / speed * tail, x, y, r * mix(.18, .55, smooth(.02, .2, a)), r * .62, r, 0, 1, .3, .5)
    }
  }

  // ---------- drawing
  function resetState() {
    for (const s of [gl.DEPTH_TEST, gl.STENCIL_TEST, gl.CULL_FACE, gl.BLEND, gl.SCISSOR_TEST, gl.RASTERIZER_DISCARD]) gl.disable(s)
    gl.colorMask(true, true, true, true)
    gl.depthMask(true)
    gl.blendEquation(gl.FUNC_ADD)
    gl.clearColor(0, 0, 0, 0)
    for (let i = 0; i < 7; i++) gl.bindSampler(i, null)
  }
  const bind = (unit, tex, location) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); gl.uniform1i(location, unit) }
  const output = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }
  const triangle = () => gl.drawArrays(gl.TRIANGLES, 0, 3)
  const mips = t => { gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, t); gl.generateMipmap(gl.TEXTURE_2D) }

  function blur(from, temp, to, radius) {
    full(pBlur)
    output(temp); bind(0, from.tex[0], pBlur.u.src); gl.uniform2f(pBlur.u.d, radius / from.w, 0); triangle()
    output(to); bind(0, temp.tex[0], pBlur.u.src); gl.uniform2f(pBlur.u.d, 0, radius / temp.h); triangle()
  }

  function tiles(f, t, camera) {
    const d = meshV.data, P = f.pts
    for (let i = 0; i < VERTS; i++) {
      const o = i * 7
      d[o] = uv[i * 2]; d[o + 1] = uv[i * 2 + 1]
      d[o + 2] = (P[i * 3] - f.C[0]) / f.S; d[o + 3] = (P[i * 3 + 1] - f.C[1]) / f.S; d[o + 4] = (P[i * 3 + 2] - f.C[2]) / f.S
      d[o + 5] = P[i * 3] / W; d[o + 6] = 1 - P[i * 3 + 1] / H
    }
    meshV.n = VERTS
    upload(gl, meshV)
    output(f.pos)
    gl.clear(gl.COLOR_BUFFER_BIT)
    gl.useProgram(pPos.p)
    gl.drawElements(gl.TRIANGLES, indexCount, gl.UNSIGNED_SHORT, 0)
    if (t < CAPTURE + .001 || !f.captured) {
      output(f.cap)
      gl.useProgram(pCap.p)
      bind(0, camera, pCap.u.cam)
      gl.bindSampler(0, smoothClamp)
      gl.blendColor(0, 0, 0, f.captured ? .30 : 1) // a mean of several frames: less noise and motion blur
      gl.enable(gl.BLEND)
      gl.blendFunc(gl.CONSTANT_ALPHA, gl.ONE_MINUS_CONSTANT_ALPHA)
      gl.drawElements(gl.TRIANGLES, indexCount, gl.UNSIGNED_SHORT, 0)
      gl.disable(gl.BLEND)
      gl.bindSampler(0, null)
      f.captured = true
      mips(f.cap.tex[0])
    }
    blur(f.pos, posB, f.pos, .60)
    mips(f.pos.tex[0])
    const solid = settle(t) * (1 - smooth(3.36, 3.62, t))
    output(f.film)
    full(pFilm)
    bind(0, flow, pFilm.u.flow); bind(1, noiseT, pFilm.u.noiseT)
    gl.uniform1f(pFilm.u.t, t); gl.uniform1f(pFilm.u.phase, flowPhase(t)); gl.uniform1f(pFilm.u.solid, solid)
    gl.uniform3f(pFilm.u.pour, pour[0], pour[1], f.stream)
    gl.uniform1f(pFilm.u.side, f.id % 2 ? -1 : 1)
    gl.uniform1f(pFilm.u.shown, f.shown)
    gl.uniform2f(pFilm.u.lids, lid(t, LEFT), lid(t, RIGHT))
    triangle()
    output(f.bump)
    full(pBump)
    bind(0, f.film.tex[0], pBump.u.film); bind(1, f.cap.tex[0], pBump.u.cap); bind(2, f.pos.tex[0], pBump.u.pos)
    gl.uniform2f(pBump.u.px, 1 / FILM, 1 / CAP)
    gl.uniform1f(pBump.u.relief, mix(.30, 1, solid))
    triangle()
  }

  function draw({camera, faces, time: t, dt, target: framebuffer = null}) {
    dt = clamp(dt, .001, .1)
    resetState()
    track(faces, t, dt)
    const on = t < END ? slots.filter(f => f.has) : []
    capsV.n = 0
    for (const f of on) { f.pose(t, hold); drip(f, t, dt) }

    if (on.length) {
      output(env)
      full(pEnv)
      bind(0, camera, pEnv.u.cam)
      gl.bindSampler(0, smoothClamp)
      gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h)
      triangle()
      gl.bindSampler(0, null)
      mips(env.tex[0])
      const m = on[0]
      output(room)
      full(pRoom)
      bind(0, env.tex[0], pRoom.u.env)
      const cheek = i => [m.live[i * 3] / W, 1 - m.live[i * 3 + 1] / H]
      gl.uniform4f(pRoom.u.cheeks, ...cheek(205), ...cheek(425))
      gl.uniform1f(pRoom.u.drift, .20 * Math.sin(t * 1.25 + .4))
      gl.uniform2f(pRoom.u.at, m.C[0] / W, 1 - m.C[1] / H)
      triangle()
      mips(room.tex[0])
      for (const f of on) if (f.shown > 0) tiles(f, t, camera)

      output(goldT)
      gl.clearDepth(1)
      gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT)
      gl.enable(gl.DEPTH_TEST)
      gl.depthFunc(gl.LESS)
      gl.useProgram(pGold.p)
      gl.uniform2f(pGold.u.size, W, H)
      gl.uniform1f(pGold.u.tone, settle(t) * (1 - smooth(3.36, 3.62, t)) * .85 + .15)
      const knock = clamp((t - DING) / .34, 0, 1)
      gl.uniform4f(pGold.u.ding, pour[0] / TU + .5, pour[1] / TU + .5, .02 + 1.05 * knock, t < DING ? 0 : (1 - knock) ** 1.3)
      for (const f of on) {
        if (!f.shown) continue
        const d = meshV.data
        for (let i = 0; i < VERTS; i++) {
          const o = i * 7
          d[o] = uv[i * 2]; d[o + 1] = uv[i * 2 + 1]
          d[o + 2] = (f.pts[i * 3] - f.C[0]) / f.S; d[o + 3] = (f.pts[i * 3 + 1] - f.C[1]) / f.S; d[o + 4] = (f.pts[i * 3 + 2] - f.C[2]) / f.S
        }
        upload(gl, meshV)
        bind(0, f.pos.tex[0], pGold.u.pos); bind(1, f.bump.tex[0], pGold.u.bump); bind(2, f.film.tex[0], pGold.u.film); bind(3, f.cap.tex[0], pGold.u.cap)
        gl.uniform3f(pGold.u.C, f.C[0], f.C[1], f.S)
        gl.drawElements(gl.TRIANGLES, indexCount, gl.UNSIGNED_SHORT, 0)
      }
      gl.disable(gl.DEPTH_TEST)
      if (capsV.n) {
        gl.useProgram(pCap2.p)
        gl.uniform2f(pCap2.u.size, W, H)
        upload(gl, capsV)
        gl.enable(gl.BLEND)
        gl.blendFunc(gl.ONE, gl.ONE)
        gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, capsV.n)
        gl.disable(gl.BLEND)
      }
      on.forEach((f, i) => uO.set([f.C[0], f.C[1], f.S, 0], i * 4))
    }

    const shade = p => {
      bind(0, goldT.tex[0], p.u.A); bind(1, goldT.tex[1], p.u.B); bind(2, room.tex[0], p.u.room)
      gl.uniform2f(p.u.size, W, H)
      gl.uniform4fv(p.u.fO, uO)
      gl.uniform1i(p.u.faces, on.length)
      gl.uniform1f(p.u.sweep, mix(-.75, .85, clamp((t - 1.28) / .55, 0, 1)))
      gl.uniform1f(p.u.sweepOn, smooth(1.26, 1.36, t) * (1 - smooth(1.74, 1.84, t)))
    }
    if (on.length) {
      output(mini)
      full(pMini)
      shade(pMini)
      gl.uniform2f(pMini.u.px, 1 / bw, 1 / bh)
      triangle()
      const k = on[0].S / 650
      blur(mini, miniB, mini, 1.1 * k)
      output(wide); full(pBlur); bind(0, mini.tex[0], pBlur.u.src); gl.uniform2f(pBlur.u.d, 0, 0); triangle()
      blur(wide, wideB, wide, 1.6 * k)
      blur(wide, wideB, wide, 2.6 * k)
    }

    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer)
    gl.viewport(0, 0, W, H)
    full(pCopy)
    bind(0, camera, pCopy.u.cam)
    gl.bindSampler(0, smoothClamp)
    triangle()
    gl.bindSampler(0, null)
    if (!on.length) return
    let x0 = W, y0 = H, x1 = 0, y1 = 0
    for (const f of on) {
      x0 = Math.min(x0, f.C[0] - f.S * 1.0); x1 = Math.max(x1, f.C[0] + f.S * 1.0); y0 = Math.min(y0, f.C[1] - f.S * .95)
      if (t < POUR[3] && f.shown) y0 = Math.min(y0, -f.S * .2) // the stream comes from above the frame
      y1 = Math.max(y1, f.C[1] + f.S * 1.15)
      for (const d of f.drops) y1 = H + f.S * .2
    }
    const bx = clamp(Math.floor(x0), 0, W), by = clamp(Math.floor(H - y1), 0, H), bx1 = clamp(Math.ceil(x1), 0, W), by1 = clamp(Math.ceil(H - y0), 0, H)
    full(pComp)
    shade(pComp)
    bind(3, camera, pComp.u.cam); gl.bindSampler(3, smoothClamp)
    { const c = new Float32Array(FACES * 4); on.forEach((f, i) => c.set([f.live[205 * 3] / W, 1 - f.live[205 * 3 + 1] / H, f.live[425 * 3] / W, 1 - f.live[425 * 3 + 1] / H], i * 4)); gl.uniform4fv(pComp.u.cheeks, c) }
    { const c = new Float32Array(FACES * 2); on.forEach((f, i) => c.set([f.live[8 * 3] / W, 1 - f.live[8 * 3 + 1] / H], i * 2)); gl.uniform2fv(pComp.u.brow, c) } // skin between the brows: hair is darker than it, a forehead in the shade is not
    bind(6, env.tex[0], pComp.u.env)
    bind(4, mini.tex[0], pComp.u.mini); bind(5, wide.tex[0], pComp.u.wide)
    gl.uniform4f(pComp.u.box, x0, y0, x1, y1)
    gl.uniform1f(pComp.u.key, .16)
    on.forEach((f, i) => {
      const a = alarm(t) * f.shown
      uE.set([f.eyes[0], f.eyes[1], f.S * .12, a, f.eyes[2], f.eyes[3], f.S * .12, a], i * 8)
      const x = gazeX(t) * .044 * f.S, y = gazeY(t) * .024 * f.S
      uG.set([f.X[0] * x + f.Y[0] * y, f.X[1] * x + f.Y[1] * y, .12 * a, 1.6 * a], i * 4)
    })
    gl.uniform4fv(pComp.u.eyes, uE)
    gl.uniform4fv(pComp.u.gaze, uG)
    { // half of the frame's way; a slow head is not smeared
      const f = on[0], way = Math.hypot(f.vx, f.vy) * .02, k = !quality ? 0 : smooth(.012, .03, way / f.S) * Math.min(1, .012 * f.S / Math.max(way, 1)) * .02
      gl.uniform2f(pComp.u.shutter, f.vx * k / W, -f.vy * k / H)
    }
    gl.enable(gl.SCISSOR_TEST)
    gl.scissor(bx, by, Math.max(0, bx1 - bx), Math.max(0, by1 - by))
    triangle()
    gl.disable(gl.SCISSOR_TEST)
    gl.bindSampler(3, null)
    if (options.debug) {
      full(pCopy)
      const pick = [null, room.tex[0], slots[0].film.tex[0], slots[0].bump.tex[0], goldT.tex[0], wide.tex[0], slots[0].cap.tex[0], slots[0].pos.tex[0]][options.debug]
      bind(0, pick, pCopy.u.cam)
      gl.viewport(0, 0, short, short)
      triangle()
    }
  }
  // the same objects play the effect again
  function reset() {
    for (const f of slots) f.forget()
  }
  return {draw, reset}
}
