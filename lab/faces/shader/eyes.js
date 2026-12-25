// "Eyes on springs" face effect. WebGL2 / GLSL ES 3.00, written to be ported to Android OpenGL ES 3.0.
// CPU: head pose, two eyeballs as real masses (spring towards the viewer, pendulum on the cheek, ratchet), gaze script, coil mesh.
// GPU: head mesh -> mouth mask -> small camera -> room for reflections -> colour of the iris -> shadow of the coils
//      -> eyes and springs with depth and 4x MSAA -> one full-screen pass: warps of the head, jaw and lids, sockets, shadows, objects with motion blur.
// World of the objects: x, y - canvas pixels (y down) in the plane of the eye sockets, z - pixels towards the viewer; time - seconds from the start.

// ---------------------------------------------------------------- constants
const BODY_Y = [.28, .60, .95, 2.4], BODY_W = [.36, .46, 1.02, 1.28] // in face heights from the middle of the face
const POINTS = 468
const LENGTH = 5.36                      // from here on the picture is the plain camera
const JAW = .108                         // how far the lower lip drops, in face heights
const EDGE_Y = .05
const CAMERA = 2.6                       // distance of the viewer in face heights: sets how fast things grow when they come closer
const RADIUS = .112                      // eyeball outside, in face heights
const TURNS = 8.5, RINGS = 200, AROUND = 10, COIL = .047, WIRE = .0135
const STEP = 1 / 240

const INNER = [78, 191, 80, 81, 82, 13, 312, 311, 310, 415, 308, 324, 318, 402, 317, 14, 87, 178, 88, 95]
const UPPER = [191, 80, 81, 82, 13, 312, 311, 310, 415, 185, 40, 39, 37, 0, 267, 269, 270, 409]
const LOWER = [95, 88, 178, 87, 14, 317, 402, 318, 324]
const OVAL = [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
const EYES = [[7, 33, 246, 161, 160, 159, 158, 157, 173, 133, 155, 154, 153, 145, 144, 163], [249, 263, 466, 388, 387, 386, 385, 384, 398, 362, 382, 381, 380, 374, 373, 390]]
// left end, right end, upper lid, lower lid, iris centre, iris sides
const EYE = [[33, 133, [160, 159, 158], [144, 145, 153], 468, 469, 471], [362, 263, [385, 386, 387], [380, 374, 373], 473, 474, 476]]

// ---------------------------------------------------------------- small math
const clamp = (x, a, b) => x < a ? a : x > b ? b : x
const mix = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }
const bump = (t, a, b, c, d) => smooth(a, b, t) * (1 - smooth(c, d, t))
const hash = (x, y) => { let h = (Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263)) | 0; h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296 }

// ---------------------------------------------------------------- timeline
const T_POP = .50, T_BUMP = 1.36, T_DROP = 2.42, T_WIND = 3.40, CLICKS = 5, CLICK = .135
const T_IN = [T_WIND + CLICKS * CLICK, T_WIND + CLICKS * CLICK + .15]   // the first eye goes in, the second
const T_SWAP = 4.64, T_FIX = 5.00 // both eyes sit crossed; at T_SWAP they try to straighten and overshoot apart; at T_FIX they snap right
const goggle = (t, enter) => smooth(.05, .16, t - enter) * (1 - smooth(T_FIX - .02, T_FIX + .06, t)) * (1 + .16 * tail(t - enter - .06, 38, 9) + .22 * tail(t - T_SWAP - .03, 38, 10)) // lids wide open round the wrong eyes
const tail = (a, w, d) => a < 0 ? 0 : Math.exp(-a * d) * Math.cos(a * w)
// vertical stretch of the head: squash before the jump, stretch with a wobble after it, small nods of the ratchet
function stretch(t) {
  let y = -.075 * smooth(.02, .34, t) * (1 - smooth(T_POP - .02, T_POP + .01, t)) + .006 * Math.sin(t * 95) * bump(t, .22, .36, .48, .5)
  const a = t - T_POP
  if (a > 0) y += .035 * (1 - smooth(2.0, 2.6, t)) * smooth(0, .03, a) + .13 * Math.exp(-a * 5.5) * Math.sin(Math.min(a * 34, 1.6) + Math.max(a - .047, 0) * 23)
  y -= .030 * tail(t - T_DROP - .23, 24, 9)
  for (let k = 0; k < CLICKS; k++) y -= .016 * tail(t - T_WIND - k * CLICK - .02, 40, 20)
  y -= .024 * tail(t - T_IN[0], 34, 13) + .024 * tail(t - T_IN[1], 34, 13)
  y += .030 * tail(t - T_FIX, 34, 13) + .020 * tail(t - T_SWAP - .04, 34, 13)
  return y * (1 - smooth(LENGTH - .2, LENGTH - .02, t))
}
const jaw = t => {
  const a = t - T_POP
  if (a <= 0) return 0
  let j = smooth(0, .07, a) * (1 + .22 * Math.exp(-a * 6) * Math.sin(a * 24)) * mix(1, .62, smooth(1.6, 2.3, t))
  j *= 1 + .10 * tail(t - T_DROP - .23, 20, 6)
  // the ratchet closes it too
  const c = clamp((t - T_WIND) / CLICK, 0, CLICKS), i = Math.floor(c)
  j *= 1 - (i + smooth(.1, .5, c - i)) / CLICKS * .8
  return j * (1 - smooth(T_IN[1] - .02, T_IN[1] + .10, t))
}

// ---------------------------------------------------------------- shaders
const HEAD = `#version 300 es
precision highp float; precision highp sampler2D;
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_COPY = `in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);} `
const FS_ENV = `in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){ vec3 s=vec3(0); for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb; o=vec4(s/16.,1); } `

// head: face mesh with filled eyes, two outer rings for the hair, a guess of the body; normal, height towards the viewer, cover: 2 face, 2..1 hair, 1..0 margin
const VS_GEO = `layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float depth; out vec4 v; out float z;
void main(){ v=b; z=-a.z*depth; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., clamp(a.z*depth*.4,-.98,.98), 1);} `
const FS_GEO = `in vec4 v; in float z; out vec4 o; void main(){ vec3 n=normalize(v.xyz+vec3(0,0,1e-4)); o=vec4(n.xy, z, v.w); } `
const VS_MASK = `layout(location=0) in vec2 a; layout(location=1) in vec2 b; uniform vec2 size; out vec2 v;
void main(){ v=b; gl_Position=vec4(a.x/size.x*2.-1., 1.-a.y/size.y*2., 0, 1);} `
const FS_MASK = `in vec2 v; out vec4 o; void main(){ o=vec4(v,0,1); } `

// one texel per eye: the person's own iris colour, linear. Glints and the pupil count little. Blended over the first frames, then kept
const FS_IRIS = `uniform sampler2D cam; uniform vec2 size; uniform vec4 at[2]; out vec4 o; // at: x y radius weight
void main(){ vec4 k=at[int(gl_FragCoord.x)]; vec4 s=vec4(0);
  for(int i=0;i<16;i++){ float a=(float(i)+.5)*.19635-.35, r=(i&1)==0?.62:.80; vec2 p=k.xy+vec2(cos(a*1.27),sin(a*1.27))*k.z*r; vec3 c=texture(cam,vec2(p.x/size.x,1.-p.y/size.y)).rgb; c*=c; float l=dot(c,vec3(.3,.59,.11)); s+=vec4(c,1.)/(l*l+.004); }
  o=vec4(s.rgb/s.a, k.w); } `

// shadow of the coils: the same mesh laid down on the head along the light
const VS_CAST = `layout(location=0) in vec3 a; layout(location=1) in vec4 b; uniform vec2 size; uniform float S, base; uniform sampler2D geo, lightT; out float k;
vec4 sunOf(float side){ return vec4(normalize(vec3(side*.42,-.62,.78)),0.); } // towards the lamp, y down
void main(){ vec4 sun=sunOf(texelFetch(lightT,ivec2(2,0),0).r*2.-1.); vec2 p=a.xy; float z=0.; for(int i=0;i<2;i++){ vec4 g=textureLod(geo,vec2(p.x/size.x,1.-p.y/size.y),0.); z=(g.z-base)*S*smoothstep(.2,1.2,g.a); p=a.xy-sun.xy/sun.z*max(a.z-z,0.); }
  float h=max(a.z-z,0.)/S; k=1./(1.+h*h*5.); gl_Position=vec4(p.x/size.x*2.-1., 1.-p.y/size.y*2., 0, 1); } `
const FS_CAST = `in float k; out vec4 o; void main(){ o=vec4(k,1,0,1); } `

const LOOK = `
uniform sampler2D room, irisT, env, noiseT; flat in vec4 key, sun; flat in vec3 amb, skin; uniform vec2 size; uniform vec3 at; uniform float S; // at: the point the camera looks at, its distance
flat in int id; in vec3 X, N;
vec3 mirror(vec3 R, float l){ vec3 h=normalize(R+vec3(0,0,1.02)); return textureLod(room,h.xy*.5+.5,l).rgb; }
float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec3 shoulder(vec3 c){ return mix(c, .62+.38*(1.-exp(-(c-.62)/.38)), step(.62,c)); }
`
const PROJECT = `uniform sampler2D lightT; flat out vec4 key, sun; flat out vec3 amb, skin;
vec4 sunOf(float side){ return vec4(normalize(vec3(side*.42,-.62,.78)),0.); } // towards the lamp, y down
void lamp(){ key=vec4(texelFetch(lightT,ivec2(0),0).rgb, texelFetch(lightT,ivec2(2,0),0).r*2.-1.); amb=texelFetch(lightT,ivec2(1,0),0).rgb; skin=texelFetch(lightT,ivec2(3,0),0).rgb; sun=sunOf(key.w); }
uniform vec2 size; uniform vec3 at; uniform float S;
vec4 project(vec3 p){ float w=max(at.z-p.z,.15*at.z)/at.z; vec2 q=at.xy+(p.xy-at.xy)/w; return vec4(vec2(q.x/size.x*2.-1.,1.-q.y/size.y*2.)*w, (-p.z/S*.30)*w, w); }
`
// eyeball: a ball that can be squashed along any axis
const VS_BALL = `layout(location=0) in vec3 a; ` + PROJECT + `uniform vec4 ball[2]; uniform mat3 turn[2], form[2], back[2]; uniform int which; flat out int id; out vec3 X, N, D;
void main(){ id=which; D=a; vec3 n=turn[which]*a; X=ball[which].xyz+form[which]*n*ball[which].w; N=back[which]*n; gl_Position=project(X); lamp(); } `
const FS_BALL = LOOK + `in vec3 D; uniform vec4 ball[2]; uniform mat3 turn[2]; uniform vec4 iris[2]; uniform vec2 deep; out vec4 o; // iris: sine of its half-angle, pupil, seed, blush
void main(){
  vec3 d=normalize(D), n=normalize(N), V=normalize(vec3(at.xy,at.z)-X), L=sun.xyz, K=key.rgb, vo=V*turn[id]; float si=iris[id].x, ci=sqrt(1.-si*si), rr=length(d.xy), q=rr/si; if(dot(n,V)<0.) n=normalize(n-V*dot(n,V)*1.02);
  float cor=(1.-smoothstep(.80,1.22,q))*step(0.,d.z); vec3 no=normalize(d+vec3(d.xy*.42*cor,0.)), nw=normalize(n+turn[id]*vec3(d.xy*.42*cor,0.));
  float ndl=dot(n,L), wrap=pow(clamp((ndl+.42)/1.42,0.,1.),1.25);
  vec3 other=ball[1-id].xyz-X; float od=length(other), occ=1.-.75*pow(clamp(ball[1-id].w/od,0.,1.),2.)*max(dot(n,other/od)+.25,0.)/1.25; // the neighbour takes a part of the sky
  vec3 light=K*wrap*1.55*occ + amb*(.75-.35*n.y)*occ + skin*max(dot(n,normalize(vec3(0.,.35,-.9)))+.15,0.)*.55;
  // white: warm at the front, pink with thin vessels behind
  float a=atan(d.y,d.x+1e-5)*.15915494, th=acos(clamp(d.z,-1.,1.))*.31830989; vec3 w=mix(vec3(.90,.875,.84),vec3(.86,.46,.38),smoothstep(.25,.80,th)*(.55+.4*iris[id].w));
  float v1=textureLod(noiseT,vec2(a*2.+iris[id].z,th*.55+.1*sin(a*31.4)),1.).r, v2=textureLod(noiseT,vec2(a*4.,th*.9+iris[id].z),.8).g; float ve=pow(1.-abs(v1*2.-1.),16.)+.55*pow(1.-abs(v2*2.-1.),18.);
  w=mix(w,vec3(.72,.12,.09),ve*smoothstep(.16,.42,th)*(.34+.5*iris[id].w)); vec3 c=w*light+vec3(.16,.025,.012)*lum(K)*exp(-ndl*ndl*14.)*occ;
  // iris under the cornea: a plane seen through the refracting dome
  if(q<1.5 && d.z>0.){ vec3 rf=refract(-vo,no,.746); vec3 p=d*(1.+.07*cor); float t=(ci-.05-p.z)/min(rf.z,-.12); vec2 h=(p+rf*t).xy/si; float ro=length(h), f=atan(h.y,h.x+1e-5)*.15915494, pu=iris[id].y;
    vec3 own=mix(texelFetch(irisT,ivec2(id,0),0).rgb,texelFetch(irisT,ivec2(1-id,0),0).rgb,.45); own.r=min(own.r,own.g*2.2); float ol=lum(own); own=mix(vec3(.20,.10,.045),own/max(ol,1e-4)*clamp(ol*2.2+.045,.06,.20),smoothstep(.0015,.012,ol)); own=max(mix(vec3(lum(own)),own,1.05),.004);
    float f1=textureLod(noiseT,vec2(f*5.,ro*.10+iris[id].z),0.).r, f2=textureLod(noiseT,vec2(f*14.,ro*.22+iris[id].z),0.).g, f3=textureLod(noiseT,vec2(f*3.,ro*.6),0.).b;
    vec3 ic=own*(.30+2.1*f1*f1+1.5*f2*f2)*(.8+.4*f3); ic+=own.rgb*vec3(1.5,1.15,.8)*exp(-pow((ro-pu-.13)/.10,2.))*(.5+f2); ic*=1.-.88*smoothstep(.70,.99,ro); 
    vec2 lo=(L*turn[id]).xy; float cau=max(dot(h,-lo),0.); vec3 il=K*(1.05+3.4*cau*cau+.9*cau)*occ+amb*1.1; ic*=il*smoothstep(pu-.035,pu+.035,ro); ic=ic*(1.-.45*(id==0?deep.x:deep.y))+vec3(.004);
    float m=(1.-smoothstep(.93,1.04,ro))*(1.-smoothstep(1.06,1.22,q)); c*=1.-.35*(1.-smoothstep(1.0,1.30,q)); c=mix(c,ic,m); }
  // metal cup that holds the spring
  float cup=smoothstep(.735,.745,th);
  if(cup>0.){ float g=smoothstep(.0,.016,abs(th-.80)); nw=normalize(n+turn[id]*vec3(d.xy*(1.-g)*1.2,0.)); c=mix(c,mirror(reflect(-V,nw),1.5)*vec3(.80,.82,.86)*mix(.35,1.,g),cup); }
  c*=1.-.5*exp(-pow((th-.735)/.018,2.));
  // wet film; inside the head the brow and the lids hide most of the room
  float inn=id==0?deep.x:deep.y; vec3 R=reflect(-V,nw), e=mirror(R,.4)*(1.-.62*inn); float nv=max(dot(nw,V),0.), F=.045+.75*pow(1.-nv,4.5), kl=lum(K); 
  c=c*(1.-F*.8)*1.0 + e*F*1.25*(1.-cup) + K*(smoothstep(1.9,3.6,lum(e)/kl/(1.-.62*inn))*.95*(1.-.25*inn) + smoothstep(1.3,2.6,lum(mirror(R,3.2))/kl)*.10*(1.-inn))*(1.-cup)*smoothstep(.05,.4,nv);
  o=vec4(sqrt(shoulder(max(c,0.))),1.); } `

const VS_COIL = `layout(location=0) in vec3 a; layout(location=1) in vec4 b; ` + PROJECT + `flat out int id; out vec3 X, N; out float cave;
void main(){ id=0; X=a; N=b.xyz; cave=b.w; gl_Position=project(a); lamp(); } `
const FS_COIL = LOOK + `in float cave; uniform vec4 ball[2]; out vec4 o;
void main(){ vec3 n=normalize(N), V=normalize(vec3(at.xy,at.z)-X); if(dot(n,V)<0.) n=normalize(n-V*dot(n,V)*1.02); vec3 R=reflect(-V,n), K=key.rgb, e=mirror(R,.8), e2=mirror(R,4.);
  float nv=max(dot(n,V),0.), kl=lum(K), oc=1.; for(int i=0;i<2;i++){ vec3 w=ball[i].xyz-X; float d=length(w); oc*=1.-.70*pow(clamp(ball[i].w/d,0.,1.),3.)*max(dot(n,w/d)+.35,0.)/1.35; }
  vec3 c=(e*.95+e2*.35)*mix(vec3(.74,.77,.82),vec3(1.),pow(1.-nv,4.))+vec3(.02)*amb; c*=mix(1.,.34,min(cave,1.))*(1.-.92*max(cave-1.,0.))*oc; // cave above 1: the dark of the socket
  
  c+=K*smoothstep(2.,3.8,lum(e)/kl)*.8*max(1.-cave,0.); 
  o=vec4(sqrt(shoulder(max(c,0.))),1.); } `

const VS_COMP = `uniform sampler2D lightT; out vec2 uv; flat out vec4 key, sun; flat out vec3 amb, skin;
vec4 sunOf(float side){ return vec4(normalize(vec3(side*.42,-.62,.78)),0.); } // towards the lamp, y down
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); key=vec4(texelFetch(lightT,ivec2(0),0).rgb, texelFetch(lightT,ivec2(2,0),0).r*2.-1.); amb=texelFetch(lightT,ivec2(1,0),0).rgb; skin=texelFetch(lightT,ivec2(3,0),0).rgb; sun=sunOf(key.w); } `
const FS_COMP = `in vec2 uv; out vec4 o;
uniform sampler2D cam, env, geo, mask, shade, layer, noiseT; uniform vec2 size;
uniform vec4 mO, mA, mJ, mK;     // mouth: O.xy S seam | ex.xy wLeft wRight | lower lip down, upper lip up, cornerLeft cornerRight | growthLeft growthRight - -
uniform vec4 head;               // middle of the head, stretch across, stretch down
uniform vec4 eC[2], eS[2], eD[2], eB[2]; // eyes: middle, axis | in the picture: half-width up down margin | shown: the same, power of the curve | bulge of the lid, seam, socket, objects are inside
flat in vec4 sun, key; flat in vec3 amb, skin; uniform vec4 ball[2]; uniform float base; // height of the plane of the eyes in the head map
uniform vec4 mv[4];              // blur: two segments, socket xy + speed at the socket, eyeball xy + speed
uniform vec4 box;                // objects on the screen
uniform float lipR, show;
vec3 lin(vec3 c){ return c*c; } float lum(vec3 c){ return dot(c,vec3(.3,.59,.11)); }
vec2 toUv(vec2 p){ return vec2(p.x/size.x, 1.-p.y/size.y); }
vec2 lipShift(float x, float y, float w, float k, float a, float b){
  float W=w+y*k, g=x/W, e=max(0.,1.-g*g), t=clamp((y-a)/(b-a),0.,1.);
  float p=e*e*(3.-2.*e), dp=6.*e*(1.-e)*2.*g*g*k/W, f=1.-t*t*(3.-2.*t), df=-6.*t*(1.-t)/(b-a);
  return vec2(p*f, dp*f+p*df); }
vec2 jawWarp(vec2 P){
  vec2 O=mO.xy; float S=mO.z; vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), d=(P-O)/S;
  if(dot(d,d)<.45 && abs(mJ.x)+abs(mJ.y)>.0005){
    vec2 q=vec2(dot(d,ex),dot(d,ey)); bool right=q.x>=0.; float x=abs(q.x), w=right?mA.w:mA.z, corner=right?mJ.w:mJ.z, k=right?mK.y:mK.x, t=min(x/w,1.);
    float seam=mix(mO.w,corner,t*t), y0=q.y-seam; bool low=y0>0.; y0=abs(y0);
    vec4 z=low?vec4(k,.04,.42,1.):vec4(1.,.02,.15,1.); float y=y0;
    for(int n=0;n<3;n++){ vec2 m=lipShift(x,y,w,z.x,z.y,z.z)*(low?mJ.x:mJ.y)*z.w; y=max(y-(y+m.x-y0)/(1.+m.y),0.); }
    q.y=low?seam+y:seam-y; P=O+(ex*q.x+ey*q.y)*S; }
  return P; }
// the lids slide and stretch like skin; r: inside the opening, distance to its edge in face heights, place inside
vec2 lidWarp(int i, vec2 P, out vec4 r){
  r=vec4(0.,-1.,0.,0.); float S=mO.z; vec2 a=eC[i].zw, b=vec2(-a.y,a.x), d=(P-eC[i].xy)/S; float u=dot(d,a), v=dot(d,b); if(u*u+v*v>.12) return P;
  vec4 s=eS[i], q=eD[i]; float x=u/q.x, f0=max(1.-x*x,0.), fd=pow(max(f0,1e-5),q.w), up=-q.y*fd, lo=q.z*fd;
  float us=u*mix(1.,s.x/q.x,exp(-(u*u+v*v)*36.)), xs=us/s.x, fs=max(1.-xs*xs,0.), mg=s.w*pow(fs,.35), su=-(s.y*fs+mg), sl=s.z*fs+mg, vs=v;
  float g=q.w*pow(max(f0,.03),q.w-1.)*2.*abs(x)/q.x, e=min((v-up)/sqrt(1.+g*g*q.y*q.y),(lo-v)/sqrt(1.+g*g*q.z*q.z)); if(f0<=0.) e=-length(vec2((abs(x)-1.)*q.x,v))-.001;
  float xw=x*.70, fw=max(1.-xw*xw,0.); fw=fw*fw*fw*1.25; // away from the edge the shift is a wide smooth hill, so the skin has no folds at the corners
  if(v<up){ float B=-(max(s.y,q.y)+.125), t=clamp((v-up)/(B-up),0.,1.); vs=v+mix(su-up,(q.y-s.y)*min(fw,1.),smoothstep(.0,.30*(.12+.88*f0),t))*(1.-t)*(1.-t)*(1.+2.*t); }
  else if(v>lo){ float B=max(s.z,q.z)+.11, t=clamp((v-lo)/(B-lo),0.,1.); vs=v+mix(sl-lo,(s.z-q.z)*min(fw,1.),smoothstep(.0,.30*(.12+.88*f0),t))*(1.-t)*(1.-t)*(1.+2.*t); }
  float w=eB[i].x*exp(-(u*u*60.+v*v*110.)); us*=1.-w*.35; if(v<up) vs=su+(vs-su)*(1.-w*.35); else if(v>lo) vs=sl+(vs-sl)*(1.-w*.35);
  float ins=smoothstep(-.9,.9,e*S), hh=max(v<0.?q.y:q.z,.004), kk=length(vec2(x,v/hh)); if(e<0.) e=min(e,-(kk-1.)*kk/length(vec2(x/q.x,v/(hh*hh)))); // outside - the distance to an ellipse, even on all sides
  r=vec4(ins, e, x, (v-.5*(up+lo))/max(.5*(lo-up),.002)); return eC[i].xy+(a*us+b*vs)*S; }
void main(){
  vec2 P=vec2(uv.x,1.-uv.y)*size; float mn=min(size.x,size.y), S=mO.z;
  vec2 bd=min(P,size-P)/mn, be=1.-exp(-bd/.055); float edge=be.x*be.y; // everything fades out at the borders of the frame
  // stretch of the whole head
  vec2 ex=mA.xy, ey=vec2(-ex.y,ex.x), hd=(P-head.xy)/S; hd=vec2(dot(hd,ex),dot(hd,ey)); float hr=length(hd*vec2(.92,.80)), hg=(1.-smoothstep(.30,1.05,hr))*edge;
  vec2 P1=P-(ex*hd.x*head.z+ey*hd.y*head.w)*hg*S, u1=toUv(P1);
  vec4 g=texture(geo,u1); vec2 m=texture(mask,u1).xy; vec4 r0, r1; vec2 Q=jawWarp(P1); Q=lidWarp(0,Q,r0); Q=lidWarp(1,Q,r1);
  vec3 c=lin(texture(cam,toUv(Q)).rgb), n=vec3(g.xy,sqrt(max(0.,1.-dot(g.xy,g.xy)))), K=key.rgb; float cover=smoothstep(.2,1.2,g.a), ins=0.;
  // lids: swelling before the jump, folds, and the soft pit behind them
  for(int i=0;i<2;i++){ vec4 r=i==0?r0:r1, b=eB[i]; vec2 d=(P1-eC[i].xy)/S; float d2=dot(d,d); if(d2>.12) continue; vec2 a=eC[i].zw; vec2 l=vec2(dot(d,a),dot(d,vec2(-a.y,a.x)));
    if(b.x>.001){ float w=exp(-(l.x*l.x*75.+l.y*l.y*130.)); vec3 nb=normalize(vec3(l*vec2(75.,130.)*.115*w*b.x,1.)); c*=mix(1.,clamp(dot(nb,sun.xyz)/sun.z,.35,1.8),.85); }
    float out0=max(-r.y,0.); c*=1.-(1.-r.x)*b.z*.62*exp(-out0/.011)*step(-.9,-out0/.5); c*=1.+(1.-r.x)*b.z*.55*exp(-pow((out0-.024)/.013,2.))*smoothstep(-.02,.05,l.y);
    c*=1.-b.y*.85*exp(-pow((l.y-eD[i].z*max(1.-r.z*r.z,0.))/.0065,2.))*smoothstep(1.02,.9,abs(r.z));
    if(b.z>.001 && r.x>0.){ vec2 q=r.zw*.98; float k=min(dot(q,q),1.); vec3 w=normalize(vec3(-q*1.1,sqrt(1.-k)+.12)); float df=max(dot(w,sun.xyz),0.), sh=pow(1.-w.z,2.), f=textureLod(noiseT,l*7.,1.).r*.6+textureLod(noiseT,l*21.,2.).g*.4;
      vec3 v=(vec3(.055,.012,.026)*(.10+1.3*df)+vec3(.34,.085,.13)*sh*(.12+df))*K*(.55+.9*f)*mix(.22,1.,k*k); v+=lin(textureLod(env,u1,4.).rgb)*vec3(.10,.03,.035)*k*k; v=mix(v,lin(textureLod(env,toUv(eC[i].xy),2.5).rgb)*vec3(.42,.30,.28),b.w*smoothstep(.70,.98,eD[i].w)); c=mix(c,v,r.x*b.z); }
    ins=max(ins,r.x*b.z); }
  // throat
  if(m.x>0.){ float deep=m.y/max(m.x,.05); vec3 e=lin(textureLod(env,u1,5.).rgb); vec3 t=mix(e*vec3(.16,.035,.03)+K*vec3(.05,.009,.008),vec3(.006,.002,.002),smoothstep(.0,.62,deep));
    vec2 l=(P1-mO.xy)/S; l=vec2(dot(l,ex),dot(l,ey)); float wt=.44*(mA.z+mA.w)+.012, ty=(l.y-(mO.w+mJ.x*1.02))/.066, tx=l.x/wt, tn=1.-tx*tx*tx*tx-ty*ty; // tongue: rises from the floor of the mouth into the dark
    if(tn>0.){ float hh=sqrt(tn), back=smoothstep(-1.02,-.1,ty), gr=textureLod(noiseT,l*16.,1.5).r; vec3 nt=normalize(vec3(tx*.8*(1.-.0*hh)-sign(tx)*.5*exp(-abs(tx)*9.),ty*1.1-.25,.65)); float lt=max(dot(nt,sun.xyz)+.25,0.)/1.25;
      vec3 tg=vec3(.30,.075,.07)*(K*lt*1.1+e*1.2)*mix(.10,1.,back*back)*(.80+.4*gr); tg+=K*.30*pow(max(dot(nt,normalize(sun.xyz+vec3(0,0,1.))),0.),26.)*(.4+1.2*gr*gr)*back; t=mix(t,tg,smoothstep(0.,.35,tn)*smoothstep(.02,.07,mJ.x)); }
    c=mix(c,t*clamp(lum(lin(textureLod(env,toUv(mO.xy),3.).rgb))/max(lum(skin),.01)*1.5,.25,1.),m.x); }
  // shadows of the eyes and the coils
  { vec3 X=vec3(P,(g.z-base)*S); float sh=0., ao=1.; for(int i=0;i<2;i++){ vec3 w=ball[i].xyz-X; float t=dot(w,sun.xyz), pe=length(w-t*sun.xyz), R=ball[i].w, s=.24*max(t,0.)+.014*S, l=length(w)+1.; float on=1.-eB[i].w;
      sh=max(sh,(1.-smoothstep(R-s,R+s,pe))*smoothstep(-R*.5,R*.5,t)*on/(1.+max(t-R,0.)/S*1.3)); ao*=1.-.62*pow(clamp(R/l,0.,1.),2.)*max(dot(n,w/l)+.1,0.)*on; }
    vec2 s1=textureLod(shade,uv,1.8).rg, s2=textureLod(shade,uv,3.6).rg; float far=1.-clamp(s2.r/max(s2.g,.02),0.,1.); sh=max(sh,mix(min(s1.r*1.15,1.)*.85,s2.r*.95,smoothstep(.04,.26,far))); vec3 dark=vec3(.30,.235,.24); c*=mix(vec3(1.),dark,sh*.78*cover*show)*mix(1.,ao,cover*show); }
  // objects with the blur of a half-open shutter
  vec2 in0=step(box.xy,P)*step(P,box.zw);
  if(in0.x*in0.y>0.){ vec2 v=vec2(0); float best=1e9;
    for(int i=0;i<2;i++){ vec4 A=mv[i*2], B=mv[i*2+1]; vec2 ab=B.xy-A.xy; float t=clamp(dot(P-A.xy,ab)/(dot(ab,ab)+1.),0.,1.), d=length(P-A.xy-ab*t)-mix(.05*S,.2*S,t); if(d<best){ best=d; v=mix(A.zw,B.zw,t); } }
    float sp=length(v); vec4 l=vec4(0);
    if(sp<1.2) l=texture(layer,uv); else { float j=fract(52.9829189*fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715)))); vec2 k=vec2(v.x/size.x,-v.y/size.y); for(int i=0;i<10;i++) l+=texture(layer,uv+k*((float(i)+j)/10.-.5)); l*=.1; }
    for(int i=0;i<2;i++){ vec4 r=i==0?r0:r1; vec2 d=(P1-eC[i].xy)/S; float near=1.-smoothstep(.13,.16,length(d)), cl=eB[i].w*near; l*=mix(1.,r.x,cl); if(cl>0.){ float dim=lum(lin(textureLod(env,toUv(eC[i].xy+vec2(0,.05*S)),2.5).rgb))/max(lum(skin),.01); l.rgb*=mix(1.,(.28+.72*smoothstep(.0,.030,r.y))*pow(clamp(dim*1.2,.08,1.),.40),cl); } } // behind the lids: their shadow and the light of this place
    o=vec4(sqrt(max(c,0.))*(1.-l.a)+l.rgb,1.); }
  else o=vec4(sqrt(max(c,0.)),1.);
  if(show<1.) o.rgb=mix(texture(cam,uv).rgb,o.rgb,show); } `
// colour and side of the key light from the brighter cheek, the average of the picture, the skin; blended into the old value, so it moves slowly
const FS_LIGHT = `uniform sampler2D env; uniform vec4 cheeks; uniform float k; out vec4 o; // texels: key, mean, side, skin
void main(){ vec3 a=textureLod(env,cheeks.xy,2.5).rgb, b=textureLod(env,cheeks.zw,2.5).rgb, w=vec3(.3,.6,.1); float la=dot(a,w), lb=dot(b,w), m=max(la,lb);
  vec3 mean=textureLod(env,vec2(.5),7.).rgb; mean*=mean; vec3 top=textureLod(env,vec2(.5,.85),5.).rgb; top*=top;
  vec3 c=mix(mix(mean,top,.4),max(a*a,b*b)/vec3(1.,.72,.58),.45); c/=max(max(c.r,c.g),max(c.b,.02)); c=mix(vec3(1),c,.6); // the cheek without the colour of the skin
  int i=int(gl_FragCoord.x); vec3 r=i==0?c*clamp(m*m*1.35+dot(mean,w)*.35+.20,.27,.72):i==1?mean:i==2?vec3(clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.)*.5+.5):max(a*a,b*b); o=vec4(r,k); } `
// the room that the metal and the wet eyes reflects, indexed by the half vector (a ball seen from the front); made from the camera frame, with real lamp-like contrast
const VS_ROOM = `uniform sampler2D lightT; out vec2 uv; flat out vec4 key; flat out vec3 mean;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1); key=vec4(texelFetch(lightT,ivec2(0),0).rgb, texelFetch(lightT,ivec2(2,0),0).r*2.-1.); mean=texelFetch(lightT,ivec2(1,0),0).rgb; } `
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
  c=c*mix(.34,1.,sky)+skyC*sky*(.16+.60*exp(-pow((el-.24)/.15,2.))+.42*smoothstep(.45,1.4,el));
  c+=K*vec3(1.,.74,.48)*ground*(.012+.11*smoothstep(-.45,-1.0,el)*smoothstep(-1.62,-1.15,el)+.10*smoothstep(.10,.0,abs(el+.36)));         // light coming back from the chest and the ground
  float me=exp(-az*az/.10-pow((el+.18)/.50,2.)); c*=1.-.80*me;       // the phone and the person holding it: the dark heart of the metal
  float roofs=.13+.07*sin(az*2.3+.8)+.05*sin(az*5.9+2.)+.035*smoothstep(-.2,.2,sin(az*13.)); c*=1.-.82*(1.-smoothstep(roofs-.02,roofs+.02,el))*smoothstep(-.10,-.02,el); // dark skyline against the sky
  c+=K*vec3(1.,.76,.5)*ground*.17*smoothstep(-.1,1.,sin(el*7.5+1.3*sin(az*2.3+1.)+.4*sin(az*5.1)))*smoothstep(-1.5,-1.0,el)*(.45+.55*smoothstep(.1,.7,abs(az))); // broken light on the ground
  float side=key.w, kaz=side*.95+(side>=0.?.12:-.12);
  float lamp=box(vec2(az,el),vec2(kaz,.78),vec2(.46,.27),.04); lamp*=.55+.45*smoothstep(.5,1.05,el); float big=exp(-pow((az-kaz)/.95,2.)-pow((el-.85)/.60,2.));
  float strip=box(vec2(az,el),vec2(-sign(kaz)*1.50,-.05),vec2(.20,.95),.09);
  float rim=box(vec2(az,el),vec2(sign(kaz)*2.05,-.05),vec2(.24,1.05),.10);
  float wall=box(vec2(az,el),vec2(-sign(kaz)*.90,-.12),vec2(.17,.62),.15);
  float low=box(vec2(az,el),vec2(kaz*.6,-.80),vec2(.55,.16),.20);
  c+=K*(low*vec3(1.,.8,.55)*1.25+lamp*4.4+big*.55+strip*2.2+rim*1.7+wall*1.15);
  o=vec4(min(c,vec3(8.)),1); } `

// ---------------------------------------------------------------- GL helpers
function program(gl, vertex, fragment) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type)
    gl.shaderSource(h, HEAD + body); gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h) + '\n' + body.slice(0, 160))
    gl.attachShader(p, h); gl.deleteShader(h)
  }
  gl.linkProgram(p)
  if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p))
  const u = {}
  for (let i = 0, n = gl.getProgramParameter(p, gl.ACTIVE_UNIFORMS); i < n; i++) { const name = gl.getActiveUniform(p, i).name; u[name.replace('[0]', '')] = gl.getUniformLocation(p, name) }
  return {p, u}
}

function target(gl, w, h, formats, mip, depth) {
  const fb = gl.createFramebuffer(), tex = [], buffers = []
  gl.bindFramebuffer(gl.FRAMEBUFFER, fb)
  for (let i = 0; i < formats.length; i++) {
    const t = gl.createTexture()
    gl.bindTexture(gl.TEXTURE_2D, t)
    gl.texStorage2D(gl.TEXTURE_2D, mip ? 1 + Math.floor(Math.log2(Math.max(w, h))) : 1, formats[i], w, h)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mip ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, t, 0)
    tex.push(t); buffers.push(gl.COLOR_ATTACHMENT0 + i)
  }
  if (depth) { const d = gl.createRenderbuffer(); gl.bindRenderbuffer(gl.RENDERBUFFER, d); gl.renderbufferStorage(gl.RENDERBUFFER, gl.DEPTH_COMPONENT16, w, h); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, d) }
  gl.drawBuffers(buffers)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('eyes effect: framebuffer')
  return {fb, tex, w, h}
}

function stream(gl, count, sizes, instanced, indices) {
  let stride = 0
  for (const s of sizes) stride += s
  const va = gl.createVertexArray(), bo = gl.createBuffer(), data = new Float32Array(count * stride)
  gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER, bo); gl.bufferData(gl.ARRAY_BUFFER, data.byteLength, gl.DYNAMIC_DRAW)
  let offset = 0
  for (let i = 0; i < sizes.length; i++) {
    gl.enableVertexAttribArray(i); gl.vertexAttribPointer(i, sizes[i], gl.FLOAT, false, stride * 4, offset * 4)
    if (instanced) gl.vertexAttribDivisor(i, 1)
    offset += sizes[i]
  }
  if (indices) gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, indices)
  gl.bindVertexArray(null)
  return {va, bo, data, stride, max: count, n: 0}
}

function upload(gl, s) {
  gl.bindVertexArray(s.va); gl.bindBuffer(gl.ARRAY_BUFFER, s.bo)
  gl.bufferData(gl.ARRAY_BUFFER, s.data.byteLength, gl.DYNAMIC_DRAW); gl.bufferSubData(gl.ARRAY_BUFFER, 0, s.data, 0, s.n * s.stride)
}

// tileable smooth noise, the same as in the liquid effect
function noiseTexture(gl) {
  const N = 256, d = new Float32Array(N * N * 4)
  for (let c = 0; c < 4; c++) {
    let lo = 9, hi = -9
    for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) {
      let sum = 0, amp = 1
      for (let cells = 8; cells <= 32; cells *= 2) {
        const u = x / N * cells, v = y / N * cells, i = Math.floor(u), j = Math.floor(v)
        let a = u - i, b = v - j
        a = a * a * a * (a * (a * 6 - 15) + 10); b = b * b * b * (b * (b * 6 - 15) + 10)
        const x0 = i + c * 101 + cells * 7, x1 = (i + 1) % cells + c * 101 + cells * 7, y0 = j + c * 57, y1 = (j + 1) % cells + c * 57
        sum += amp * mix(mix(hash(x0, y0), hash(x1, y0), a), mix(hash(x0, y1), hash(x1, y1), a), b)
        amp *= .45
      }
      d[(y * N + x) * 4 + c] = sum; lo = Math.min(lo, sum); hi = Math.max(hi, sum)
    }
    for (let i = c; i < d.length; i += 4) d[i] = (d[i] - lo) / (hi - lo)
  }
  const t = gl.createTexture()
  gl.bindTexture(gl.TEXTURE_2D, t)
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA16F, N, N, 0, gl.RGBA, gl.FLOAT, d); gl.generateMipmap(gl.TEXTURE_2D)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.REPEAT); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.REPEAT)
  return t
}

// all triangles of the mesh turned the same way, so that normals can be summed
function orient(tri) {
  const n = tri.length / 3, edges = new Map(), done = new Uint8Array(n), queue = [0]
  const key = (a, b) => a < b ? a * 1000 + b : b * 1000 + a
  for (let i = 0; i < n; i++) for (let k = 0; k < 3; k++) { const e = key(tri[i * 3 + k], tri[i * 3 + (k + 1) % 3]); if (!edges.has(e)) edges.set(e, []); edges.get(e).push(i) }
  done[0] = 1
  while (queue.length) {
    const i = queue.pop()
    for (let k = 0; k < 3; k++) {
      const a = tri[i * 3 + k], b = tri[i * 3 + (k + 1) % 3]
      for (const j of edges.get(key(a, b))) {
        if (done[j]) continue
        done[j] = 1; queue.push(j)
        for (let m = 0; m < 3; m++) if (tri[j * 3 + m] === a && tri[j * 3 + (m + 1) % 3] === b) { const s = tri[j * 3]; tri[j * 3] = tri[j * 3 + 1]; tri[j * 3 + 1] = s; break }
      }
    }
  }
  return tri
}

// ---------------------------------------------------------------- one head
const SIDE = new Uint8Array(POINTS)
for (const i of UPPER) SIDE[i] = 1
for (const i of LOWER) SIDE[i] = 2
function lipShift(x, y, w, k, a, b) { const g = x / (w + y * k), e = Math.max(0, 1 - g * g); return e * e * (3 - 2 * e) * (1 - smooth(a, b, y)) }

class Face {
  constructor() { this.raw = new Float32Array(478 * 3); this.pts = new Float32Array(POINTS * 2); this.nrm = new Float32Array(POINTS * 3); this.has = false; this.flip = 0 }

  update(p) {
    const r = this.raw
    r.set(p)
    let xx = r[454 * 3] - r[234 * 3], xy = r[454 * 3 + 1] - r[234 * 3 + 1]
    const yx = r[152 * 3] - r[10 * 3], yy = r[152 * 3 + 1] - r[10 * 3 + 1], yz = r[152 * 3 + 2] - r[10 * 3 + 2], e = Math.sqrt(xx * xx + xy * xy) || 1
    this.S = Math.sqrt(yx * yx + yy * yy + yz * yz) || 1
    this.ex = xx / e; this.ey = xy / e
    this.ox = (r[78 * 3] + r[308 * 3] + r[13 * 3] + r[14 * 3]) / 4
    this.oy = (r[78 * 3 + 1] + r[308 * 3 + 1] + r[13 * 3 + 1] + r[14 * 3 + 1]) / 4
    this.oz = (r[234 * 3 + 2] + r[454 * 3 + 2]) / 2 // the ears: zero height of the head
    this.has = true
  }
  across(i) { return ((this.raw[i * 3] - this.ox) * this.ex + (this.raw[i * 3 + 1] - this.oy) * this.ey) / this.S }
  down(i) { return ((this.raw[i * 3 + 1] - this.oy) * this.ex - (this.raw[i * 3] - this.ox) * this.ey) / this.S }

  // mouth corners and how fast the moving zone may widen below them without touching the outline of the face
  measure() {
    this.wl = Math.max(-this.across(78), .02) * 1.03; this.wr = Math.max(this.across(308), .02) * 1.03
    this.yl = this.down(78); this.yr = this.down(308); this.seam = (this.down(13) + this.down(14)) / 2
    let left = .3, right = .3
    for (let i = 0; i < OVAL.length; i++) {
      const a = OVAL[i], b = OVAL[(i + 1) % OVAL.length], ya = this.down(a) - EDGE_Y, yb = this.down(b) - EDGE_Y
      if (ya * yb > 0 || ya === yb) continue
      const x = mix(this.across(a), this.across(b), ya / (ya - yb))
      if (x < 0) left = -x; else right = x
    }
    this.kl = clamp((left * .82 - this.wl) / EDGE_Y, .05, 1.15); this.kr = clamp((right * .82 - this.wr) / EDGE_Y, .05, 1.15)
  }

  place(J, U) { // lower lip down, upper lip up
    this.measure()
    for (let i = 0; i < POINTS; i++) {
      const qx = this.across(i), x = Math.abs(qx), right = qx >= 0, w = right ? this.wr : this.wl, t = Math.min(x / w, 1), seam = mix(this.seam, right ? this.yr : this.yl, t * t)
      let y = this.down(i) - seam
      if (SIDE[i] === 1) y = Math.min(y, -.0005)
      if (SIDE[i] === 2) y = Math.max(y, .0005)
      if (y > 0) y += J * lipShift(x, y, w, right ? this.kr : this.kl, .04, .42); else y -= U * lipShift(x, -y, w, 1, .02, .15)
      const qy = seam + y
      this.pts[i * 2] = this.ox + (qx * this.ex - qy * this.ey) * this.S; this.pts[i * 2 + 1] = this.oy + (qx * this.ey + qy * this.ex) * this.S
    }
  }

  normals(tri) {
    const n = this.nrm, r = this.raw
    n.fill(0)
    for (let i = 0; i < tri.length; i += 3) {
      const a = tri[i] * 3, b = tri[i + 1] * 3, c = tri[i + 2] * 3
      const ux = r[b] - r[a], uy = r[b + 1] - r[a + 1], uz = r[b + 2] - r[a + 2], vx = r[c] - r[a], vy = r[c + 1] - r[a + 1], vz = r[c + 2] - r[a + 2]
      const x = uy * vz - uz * vy, y = uz * vx - ux * vz, z = ux * vy - uy * vx
      for (const k of [a, b, c]) { n[k] += x; n[k + 1] += y; n[k + 2] += z }
    }
    // the bridge of the nose and the forehead look at the viewer
    if (!this.flip) this.flip = n[6 * 3 + 2] + n[151 * 3 + 2] + n[1 * 3 + 2] + n[4 * 3 + 2] < 0 ? 1 : -1 // z grows away from the viewer, so stored z is turned over
    for (let i = 0; i < POINTS; i++) {
      const x = n[i * 3] * this.flip, y = n[i * 3 + 1] * this.flip, z = n[i * 3 + 2] * this.flip, l = Math.sqrt(x * x + y * y + z * z) || 1
      n[i * 3] = x / l; n[i * 3 + 1] = y / l; n[i * 3 + 2] = -z / l // now z looks at the viewer
    }
  }
}

// ---------------------------------------------------------------- effect
export async function create(gl, W, H, quality = 1) {
  if (!gl.getExtension('EXT_color_buffer_half_float') && !gl.getExtension('EXT_color_buffer_float')) throw new Error('eyes effect: no renderable half-float textures')
  const mesh = (await (await fetch('/data/triangles.json')).json()).flat(2)
  for (const ring of [...EYES, INNER]) for (let i = 1; i < ring.length - 1; i++) mesh.push(ring[0], ring[i], ring[i + 1])
  orient(mesh)
  const N = OVAL.length, all = mesh.slice() // plus two outer rings
  for (let i = 0; i < N; i++) { const j = (i + 1) % N, a = OVAL[i], b = OVAL[j], c = POINTS + i, d = POINTS + j, e = c + N, f = d + N; all.push(a, b, c, b, d, c, c, d, e, d, f, e) }
  const BODY = POINTS + N * 2, COLS = 6, ROWS = 4 // neck, shoulders, chest
  for (let y = 0; y < ROWS - 1; y++) for (let x = 0; x < COLS - 1; x++) { const a = BODY + y * COLS + x; all.push(a, a + 1, a + COLS, a + 1, a + COLS + 1, a + COLS) }
  const index = list => { const b = gl.createBuffer(); gl.bindVertexArray(null); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, b); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, new Uint16Array(list), gl.STATIC_DRAW); return b }
  const meshTri = new Uint16Array(mesh)

  const pCopy = program(gl, VS_FULL, FS_COPY), pGeo = program(gl, VS_GEO, FS_GEO), pMask = program(gl, VS_MASK, FS_MASK), pEnv = program(gl, VS_FULL, FS_ENV), pLight = program(gl, VS_FULL, FS_LIGHT)
  const pRoom = program(gl, VS_ROOM, FS_ROOM), pIris = program(gl, VS_FULL, FS_IRIS), pCast = program(gl, VS_CAST, FS_CAST), pBall = program(gl, VS_BALL, FS_BALL), pCoil = program(gl, VS_COIL, FS_COIL), pComp = program(gl, VS_COMP, FS_COMP)
  const f16 = gl.RGBA16F, q4 = [Math.round(W / 4), Math.round(H / 4)], long = Math.max(W, H)
  const geo = target(gl, ...q4, [f16], false, true), mask = target(gl, Math.round(W / 2), Math.round(H / 2), [gl.RGBA8]), cast = target(gl, ...q4, [gl.RGBA8], true)
  const env = target(gl, Math.round(256 * W / long), Math.round(256 * H / long), [gl.RGBA8], true), lightT = target(gl, 4, 1, [f16]), room = target(gl, 256, 256, [f16], true), irisT = target(gl, 2, 1, [f16])
  const layer = target(gl, W, H, [gl.RGBA8]), noiseT = noiseTexture(gl)
  // the same layer with four samples per pixel
  const SAMPLES = quality < 1 ? 2 : 4, ms = gl.createFramebuffer(), msC = gl.createRenderbuffer(), msD = gl.createRenderbuffer()
  gl.bindFramebuffer(gl.FRAMEBUFFER, ms)
  gl.bindRenderbuffer(gl.RENDERBUFFER, msC); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, SAMPLES, gl.RGBA8, W, H); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.RENDERBUFFER, msC)
  gl.bindRenderbuffer(gl.RENDERBUFFER, msD); gl.renderbufferStorageMultisample(gl.RENDERBUFFER, SAMPLES, gl.DEPTH_COMPONENT24, W, H); gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, msD)
  if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) throw new Error('eyes effect: multisampled framebuffer')

  const geoV = stream(gl, BODY + COLS * ROWS, [3, 4], false, index(all)), maskV = stream(gl, 800, [2, 2]), empty = gl.createVertexArray()
  // ball: latitudes and longitudes, the poles are the pupil and the cup
  const LAT = 40, LON = 56, ballTri = [], coilTri = []
  for (let i = 0; i < LAT; i++) for (let j = 0; j < LON; j++) { const a = i * (LON + 1) + j, b = a + LON + 1; ballTri.push(a, b, a + 1, a + 1, b, b + 1) }
  for (let k = 0; k < 2; k++) for (let i = 0; i < RINGS; i++) for (let j = 0; j < AROUND; j++) { const o = k * (RINGS + 1) * AROUND, a = o + i * AROUND + j, b = o + i * AROUND + (j + 1) % AROUND; coilTri.push(a, b, a + AROUND, b, b + AROUND, a + AROUND) }
  const ballV = stream(gl, (LAT + 1) * (LON + 1), [3], false, index(ballTri)), coilV = stream(gl, 2 * (RINGS + 1) * AROUND, [3, 4], false, index(coilTri))
  for (let i = 0; i <= LAT; i++) for (let j = 0; j <= LON; j++) { const a = Math.PI * i / LAT, b = 2 * Math.PI * j / LON, o = (i * (LON + 1) + j) * 3; ballV.data[o] = Math.sin(a) * Math.cos(b); ballV.data[o + 1] = Math.sin(a) * Math.sin(b); ballV.data[o + 2] = Math.cos(a) }
  ballV.n = (LAT + 1) * (LON + 1); upload(gl, ballV); gl.bindVertexArray(null)
  const smp = gl.createSampler()
  for (const [a, b] of [[gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR], [gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE]]) gl.samplerParameteri(smp, a, b)

  const bind = (unit, tex, loc) => { gl.activeTexture(gl.TEXTURE0 + unit); gl.bindTexture(gl.TEXTURE_2D, tex); if (loc !== undefined) gl.uniform1i(loc, unit) }
  const out = t => { gl.bindFramebuffer(gl.FRAMEBUFFER, t.fb); gl.viewport(0, 0, t.w, t.h) }
  const full = p => { gl.useProgram(p.p); gl.bindVertexArray(empty) }
  const tri = () => gl.drawArrays(gl.TRIANGLES, 0, 3)

  // ---------------------------------------------------------------- state
  const f = new Face(), eyes = [0, 1].map(i => ({
    i, side: i ? 1 : -1, pos: new Float64Array(3), vel: new Float64Array(3), gaze: new Float64Array(3), gv: new Float64Array(3), whip: new Float64Array(3), wv: new Float64Array(3),
    was: new Float64Array(3), base: new Float64Array(3), up: new Float64Array(3), goal: new Float64Array(3), ground: new Float64Array(4), dent: 0, dv: 0, axis: new Float64Array([0, 0, 1]), r: 1,
    c: [0, 0], ax: [1, 0], w: .1, U: .04, L: .03, iris: .045, isx: 0, isy: 0, wide: .1, at: [0, 0], turn: new Float32Array(9), form: new Float32Array(9), back: new Float32Array(9), scr: [0, 0, 1]}))
  const face = {S: 1, n: [0, 0, 1], look: [0, 0], side: 1, tight: 0, lean: 0}
  let seed = 1, started = false, simTime = 0, lightOn = false, irisOn = 0, hitAt = -9, lead = 0, tilt = 1
  const random = () => hash(seed++, 31)
  let rnd = []
  function restart(s = (Math.random() * 1e6) | 0) { seed = s | 0; started = false; simTime = 0; lightOn = false; irisOn = 0; hitAt = -9; f.has = false; rnd = Array.from({length: 24}, random); lead = rnd[0] < .5 ? 0 : 1; tilt = rnd[1] < .5 ? -1 : 1 }
  restart(1)

  // ---------------------------------------------------------------- warp of the head, the same as in FS_COMP; forward by iteration
  const mn = Math.min(W, H), warpH = {x: 0, y: 0, sx: 0, sy: 0}
  function forward(x, y) {
    let px = x, py = y
    for (let k = 0; k < 4; k++) {
      const be = (1 - Math.exp(-Math.max(Math.min(px, W - px), 0) / mn / .055)) * (1 - Math.exp(-Math.max(Math.min(py, H - py), 0) / mn / .055))
      const dx = (px - warpH.x) / f.S, dy = (py - warpH.y) / f.S, a = dx * f.ex + dy * f.ey, b = -dx * f.ey + dy * f.ex, r = Math.sqrt(a * a * .8464 + b * b * .64), g = (1 - smooth(.30, 1.05, r)) * be * f.S
      px = x + (f.ex * a * warpH.sx - f.ey * b * warpH.sy) * g; py = y + (f.ey * a * warpH.sx + f.ex * b * warpH.sy) * g
    }
    return [px, py]
  }

  // ---------------------------------------------------------------- where the eyes are on the face
  function measure(t) {
    const r = f.raw, S = f.S, P = i => [r[i * 3], r[i * 3 + 1], r[i * 3 + 2]]
    const a = P(454).map((v, k) => v - P(234)[k]), b = P(152).map((v, k) => v - P(10)[k])
    let n = [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]; const l = Math.hypot(...n) || 1; n = n.map(v => v / l); if (n[2] < 0) n = n.map(v => -v)
    face.n = [-n[0], -n[1], n[2]] // stored z grows away from the viewer
    if (face.n[2] < 0) face.n = face.n.map(v => -v)
    face.n[0] = n[0]; face.n[1] = n[1]; face.n[2] = Math.abs(n[2])
    // direction out of the face in the world with z towards the viewer: the tip of the nose shows the sign
    const nose = P(1), ear = [(r[234 * 3] + r[454 * 3]) / 2, (r[234 * 3 + 1] + r[454 * 3 + 1]) / 2]
    if ((nose[0] - ear[0]) * face.n[0] < 0) face.n[0] = -face.n[0]
    face.n[1] = clamp((nose[1] - ear[1]) / S, -.5, .5) * .5
    let zEye = 0
    for (const e of eyes) {
      const m = EYE[e.i], p = P(m[0]), q = P(m[1]), dx = q[0] - p[0], dy = q[1] - p[1], len = Math.hypot(dx, dy) || 1
      e.ax = [dx / len, dy / len]; e.c = [(p[0] + q[0]) / 2, (p[1] + q[1]) / 2]; e.w = Math.max(len / 2 / S * 1.15, .035)
      const down = i => ((r[i * 3 + 1] - e.c[1]) * e.ax[0] - (r[i * 3] - e.c[0]) * e.ax[1]) / S
      e.U = Math.max(-(down(m[2][0]) + down(m[2][1]) + down(m[2][2])) / 3 * 1.08, .008); e.L = Math.max((down(m[3][0]) + down(m[3][1]) + down(m[3][2])) / 3 * 1.08, .006)
      e.iris = clamp(Math.hypot(r[m[5] * 3] - r[m[6] * 3], r[m[5] * 3 + 1] - r[m[6] * 3 + 1]) / 2 / S, .028, .058)
      const ix = r[m[4] * 3] - e.c[0], iy = r[m[4] * 3 + 1] - e.c[1]; e.isx = ix / S; e.isy = iy / S
      e.z = (p[2] + q[2]) / 2; zEye += e.z / 2
    }
    face.z = zEye; face.S = S
    face.look = [(eyes[0].c[0] + eyes[1].c[0]) / 2, (eyes[0].c[1] + eyes[1].c[1]) / 2]
    const room = Math.min(face.look[0], W - face.look[0]) / S
    const tight = 1 - smooth(.40, .72, room), lean = clamp((W / 2 - face.look[0]) / S * .22, -.15, .15)
    if (!started) { face.tight = tight; face.lean = lean } else { face.tight += (tight - face.tight) * .1; face.lean += (lean - face.lean) * .1 }
    // stretch of the head around the point between the nose and the mouth
    const sy = stretch(t); warpH.x = r[2 * 3]; warpH.y = r[2 * 3 + 1]; warpH.sy = sy; warpH.sx = -sy * .55
    for (const e of eyes) { const p = forward(...e.c); e.base[0] = p[0]; e.base[1] = p[1]; e.base[2] = zEye - e.z }
    const p = forward(...face.look); face.look = p
  }
  // skin under the eyeball: height and slope, from the nearest points of the mesh
  function ground(e) {
    const r = f.raw, S = f.S, s2 = S * S * .0016; let w = 0, x = 0, y = 0, z = 0, xx = s2 * .5, yy = xx, xy = 0, xz = 0, yz = 0
    const weight = new Float64Array(POINTS)
    for (let i = 0; i < POINTS; i++) { const dx = r[i * 3] - e.pos[0], dy = r[i * 3 + 1] - e.pos[1], d = dx * dx + dy * dy, k = Math.exp(-d / (S * S * .010)) + 1e-9; weight[i] = k; w += k; x += dx * k; y += dy * k; z += (face.z - r[i * 3 + 2]) * k }
    x /= w; y /= w; z /= w
    for (let i = 0; i < POINTS; i++) { const k = weight[i] / w, dx = r[i * 3] - e.pos[0] - x, dy = r[i * 3 + 1] - e.pos[1] - y, dz = face.z - r[i * 3 + 2] - z; xx += k * dx * dx; yy += k * dy * dy; xy += k * dx * dy; xz += k * dx * dz; yz += k * dy * dz }
    const det = xx * yy - xy * xy || 1, gx = clamp((xz * yy - yz * xy) / det, -.8, .8), gy = clamp((yz * xx - xz * xy) / det, -.8, .8)
    e.ground[0] = z - gx * x - gy * y; e.ground[1] = gx; e.ground[2] = gy; e.ground[3] = smooth(.002, .02, w / 30)
  }

  // ---------------------------------------------------------------- acting
  const VIEWER = 0, MATE = 1, FREE = 2
  const inT = e => e.i === lead ? T_IN[0] : T_IN[1]
  function intent(e, t) { // where the eye wants to look
    const s = e.side, L = e.i === lead, k = rnd[2 + e.i] * .3
    if (t < .98 + (L ? 0 : .09)) return [VIEWER]
    if (t < 1.22 + (L ? 0 : .06)) return L ? [FREE, s * .75, -.55 - k, .8] : [FREE, s * .9, .5 + k, .8]
    if (t < T_BUMP + .06) return L ? [FREE, -s * .7, .55, .8] : [FREE, -s * .2, -.8, .8]
    if (t < 1.56 + (L ? 0 : .08)) return [FREE, Math.sin(t * 31 + s) * .55, Math.cos(t * 31 + s) * .55, 1] // dizzy
    if (L ? t < 2.05 : t > 1.80 && t < 2.09) return [MATE]
    if (t < T_DROP + .02) return [VIEWER]
    if (t < T_DROP + .34) return [FREE, s * .25, .75, .8]
    if (t < 3.12 + (L ? 0 : .10)) return [VIEWER]
    if (t < T_WIND + .02) return L ? [FREE, 0, -.62, .8] : [FREE, -s * .6, -.35, .8]
    if (t < inT(e)) return [FREE, Math.sin(t * 47 + s) * .15, -.55, .8]
    if (t < T_FIX) { const x = clamp(.66 * e.w / .0896, .40, .74), a = t - T_SWAP - (L ? .05 : 0), out = a > 0 // crossed, then one goes out and up, the other out and down, like a chameleon
      return out ? [FREE, s * x * .74, L ? -.36 : .34, Math.sqrt(1 - x * x)] : [FREE, -s * (x * .92 + .03 * Math.sin(t * 40)), .12, Math.sqrt(1 - x * x)] }
    return [FREE, e.isx / .088 * 1.02, e.isy / .088 * 1.02, .88]
  }
  function pupil(e, t) {
    const a = t - T_POP; let p = mix(.24, .46, smooth(.25, 1.0, a))
    p = mix(p, .24, bump(t, 1.84, 1.90, 2.0, 2.2)); p = mix(p, .66, bump(t, 2.20, 2.42, 3.1, 3.4)); return mix(p, .42, smooth(3.4, 3.7, t))
  }
  const kick = (e, x, y, z, k) => { const l = Math.sqrt(x * x + y * y + z * z) || 1; e.axis[0] = x / l; e.axis[1] = y / l; e.axis[2] = z / l; e.dv -= k }

  function goals(t, h) {
    const S = f.S, ti = face.tight
    for (const e of eyes) {
      const s = e.side, sway = smooth(.9, 1.2, t), a = t * 5.2 + e.i * 2.4 + rnd[5] * 6
      let ox = s * mix(.17, .06, ti) + face.lean + Math.sin(a) * .030 * sway, oy = -.03 + Math.cos(a * 1.3) * .040 * sway + s * tilt * mix(.035, .20, ti) - .06 * ti, oz = .78 + .06 * Math.sin(a * .8) * sway
      const c = bump(t, T_BUMP - .20, T_BUMP - .06, T_BUMP + .0, T_BUMP + .03) // the bump
      ox = mix(ox, face.lean - s * .16, c); oy = mix(oy, -.02, c)
      const m = bump(t, 1.70, 1.90, 2.0, 2.2); ox -= s * .02 * m; if (e.i !== lead) { oy += .03 * m; oz -= .05 * bump(t, 1.82, 1.88, 1.95, 2.1) }
      ox += face.n[0] * .22; oy += face.n[1] * .2
      const g = e.goal
      g[0] = e.base[0] + S * (f.ex * ox - f.ey * oy); g[1] = e.base[1] + S * (f.ey * ox + f.ex * oy); g[2] = e.base[2] + S * oz
      // stay in the frame: at least two thirds of the ball
      const k = 1 / Math.max(1 - g[2] / (CAMERA * S), .2), R = e.r * k, qx = face.look[0] + (g[0] - face.look[0]) * k, qy = face.look[1] + (g[1] - face.look[1]) * k
      g[0] = face.look[0] + (clamp(qx, R * .80, W - R * .80) - face.look[0]) / k; g[1] = face.look[1] + (clamp(qy, R * .9, H - R * 1.1) - face.look[1]) / k
    }
  }
  function step(h, t) {
    const S = f.S
    goals(t, h)
    for (const e of eyes) {
      const p = e.pos, v = e.vel, enter = inT(e), wind = clamp((t - T_WIND - (e.i === lead ? 0 : .045)) / CLICK, 0, CLICKS), wi = Math.floor(wind), out = t >= T_POP
      // size: swollen at the jump, small enough for the socket at the end
      const grow = 1 + .16 * Math.exp(-Math.max(t - T_POP, 0) * 7) ; e.r = S * RADIUS * grow * (mix(1, .80, smooth(T_WIND + .25, enter, t)) + .17 * goggle(t, enter))
      if (!out) { for (let k = 0; k < 3; k++) { p[k] = e.base[k] - (k === 2 ? e.r * .5 : 0); v[k] = 0; e.gaze[k] = k === 2 ? 1 : 0; e.gv[k] = 0 } continue }
      const drop = smooth(T_DROP, T_DROP + .12, t), inside = t >= enter
      const bx = e.up[0], by = e.up[1], bz = e.up[2] // the socket now, moved smoothly between the frames
      if (inside) {
        const w = mix(62, 140, smooth(.05, .22, t - enter)), z = .30
        const g = [bx, by, bz - e.r * mix(.62, .42, goggle(t, enter))]
        for (let k = 0; k < 3; k++) v[k] += ((g[k] - p[k]) * w * w - 2 * z * w * (v[k] - e.bv[k])) * h
      } else {
        // spring towards the viewer
        const w = 6.283 * 2.75, z = .085 + .10 * smooth(1.55, 1.75, t), g = e.goal, k1 = 1 - drop
        for (let k = 0; k < 3; k++) v[k] += ((g[k] - p[k]) * w * w - 2 * z * w * (v[k] - e.bv[k] * .35)) * h * k1
        if (drop > 0) { // pendulum on a tired spring, over the lower lid
          const px = bx - f.ey * e.L * S, py = by + (f.ex * e.L + .03) * S, len = S * mix(mix(.40, .30, face.tight * (e.side * tilt > 0 ? 1 : .2)), .02, (wi + smooth(0, .42, wind - wi)) / CLICKS)
          let dx = p[0] - px, dy = p[1] - py, dz = (p[2] - bz) * .5; const d = Math.sqrt(dx * dx + dy * dy + dz * dz) || 1, wr = mix(25, 46, smooth(0, .1, t - T_WIND)), zr = mix(.13, .28, smooth(0, .1, t - T_WIND)); dx /= d; dy /= d; dz /= d
          const rv = v[0] * dx + v[1] * dy + v[2] * dz, a = -(d - len) * wr * wr - 2 * zr * wr * rv
          v[0] += a * dx * h * drop; v[1] += (a * dy + S * 25) * h * drop; v[2] += a * dz * h * drop
          const off = p[0] - px, ex0 = Math.abs(off) - .45 * len; if (ex0 > 0) v[0] -= Math.sign(off) * ex0 * 420 * h * drop // never hangs sideways on the border of the frame
          const push = mix(1, -.6, face.tight) * e.side * (1 + .25 * (rnd[8] - .5)) * bump(t, T_DROP + .02, T_DROP + .06, T_DROP + .12, T_DROP + .18) * S * 13 // the fall is not straight: they swing apart, then meet
          v[0] += push * h
          for (let k = 0; k < 3; k++) v[k] -= (v[k] - e.bv[k]) * mix(.9, 3.5, smooth(T_WIND, T_WIND + .1, t)) * h * drop
          // lies on the cheek
          const q = e.ground, top = q[0] + e.r * .93, on = q[3], pen = top - p[2]
          v[2] += (pen * (pen > 0 ? 3000 : 260) - v[2] * (pen > 0 ? 60 : 9)) * h * drop * on
        }
      }
      // the eyes stay in the frame, like on an invisible glass at its borders
      const pk = 1 / Math.max(1 - p[2] / (CAMERA * S), .2), m0 = e.r * pk * .72, m1 = e.r * pk * .85, qx = face.look[0] + (p[0] - face.look[0]) * pk, qy = face.look[1] + (p[1] - face.look[1]) * pk
      const ex = qx < m0 ? m0 - qx : qx > W - m0 ? W - m0 - qx : 0, ey = qy < m1 ? m1 - qy : qy > H - m1 ? H - m1 - qy : 0
      if (!inside && ex) v[0] += (ex / pk * 5200 - v[0] * 50) * h
      if (!inside && ey) v[1] += (ey / pk * 5200 - v[1] * 50) * h
      for (let k = 0; k < 3; k++) p[k] += v[k] * h
      const far = CAMERA * S * .62; if (p[2] > far) { p[2] = far; v[2] *= -.4; kick(e, 0, 0, 1, 7) } // flat against the glass of the lens
      // jelly
      e.dv += (-e.dent * 1900 - e.dv * 15) * h; e.dent = clamp(e.dent + e.dv * h, -.42, .42)
      // gaze: quick, with a small overshoot
      const go = intent(e, t); let gx, gy, gz
      if (go[0] === VIEWER) { gx = face.look[0] - p[0]; gy = face.look[1] - p[1]; gz = CAMERA * S - p[2] } else if (go[0] === MATE) { const o = eyes[1 - e.i].pos; gx = o[0] - p[0]; gy = o[1] - p[1]; const l = Math.sqrt(gx * gx + gy * gy); gz = o[2] - p[2] + l * .62 } else { gx = f.ex * go[1] - f.ey * go[2]; gy = f.ey * go[1] + f.ex * go[2]; gz = go[3] }
      const gl0 = Math.sqrt(gx * gx + gy * gy + gz * gz) || 1, wg = inside ? 46 : 30, zg = inside ? .42 : .46
      const gg = [gx / gl0, gy / gl0, gz / gl0]
      for (let k = 0; k < 3; k++) { e.gv[k] += ((gg[k] - e.gaze[k]) * wg * wg - 2 * zg * wg * e.gv[k]) * h; e.gaze[k] += e.gv[k] * h }
      const l = Math.sqrt(e.gaze[0] ** 2 + e.gaze[1] ** 2 + e.gaze[2] ** 2) || 1; for (let k = 0; k < 3; k++) e.gaze[k] /= l
      // middle of the coil is late
      for (let k = 0; k < 3; k++) { const m = (p[k] + e.up[k]) / 2; e.wv[k] += ((m - e.whip[k]) * 1500 - 9 * (e.wv[k] - (v[k] + e.bv[k]) * .5)) * h; e.whip[k] += e.wv[k] * h }
    }
    // two balls
    const [a, b] = eyes
    if (t > T_POP && t < T_IN[0]) {
      let dx = b.pos[0] - a.pos[0], dy = b.pos[1] - a.pos[1], dz = b.pos[2] - a.pos[2]; const d = Math.sqrt(dx * dx + dy * dy + dz * dz) || 1, m = (a.r + b.r) * .96
      if (d < m) {
        dx /= d; dy /= d; dz /= d; const o = (m - d) / 2; for (const [e, s] of [[a, -1], [b, 1]]) { e.pos[0] += dx * o * s; e.pos[1] += dy * o * s; e.pos[2] += dz * o * s }
        const vn = (b.vel[0] - a.vel[0]) * dx + (b.vel[1] - a.vel[1]) * dy + (b.vel[2] - a.vel[2]) * dz
        if (vn < 0) { const j = -vn * .93; for (const [e, s] of [[a, -1], [b, 1]]) { e.vel[0] += dx * j * s; e.vel[1] += dy * j * s; e.vel[2] += dz * j * s; if (-vn > S * .5) { kick(e, dx, dy, dz, Math.min(-vn / S * 2.6, 13)); e.gv[0] += s * dx * 14; e.gv[1] += (rnd[9 + e.i] - .5) * 26 } } if (-vn > S * .5) hitAt = t }
      }
    }
  }
  const crossed = (t0, t1, x) => t0 < x && t1 >= x
  function simulate(t, dt) {
    if (!started) { started = true; simTime = Math.max(0, t - dt); for (const e of eyes) { e.was.set(e.base); e.up.set(e.base); e.bv = [0, 0, 0]; e.dent = e.dv = 0; e.inside = 0; e.wv.fill(0); for (let k = 0; k < 3; k++) e.whip[k] = e.base[k] } }
    for (const e of eyes) { ground(e); for (let k = 0; k < 3; k++) { const b = (e.base[k] - e.was[k]) / dt; if (e.inside) e.vel[k] += b - e.bv[k]; e.bv[k] = b } } // inside the head the ball is carried by it
    const span = Math.min(t - simTime, .12), n = Math.max(1, Math.ceil(span / STEP)), h = span / n, t0 = t - span
    for (let i = 0; i < n; i++) {
      const u = (i + 1) / n, now = t0 + h * (i + 1), old = now - h
      for (const e of eyes) for (let k = 0; k < 3; k++) e.up[k] = mix(e.was[k], e.base[k], u)
      if (crossed(old, now, T_POP)) for (const e of eyes) { e.vel[0] = f.S * (e.side * 1.5 * (1 - face.tight) + rnd[11 + e.i] - .5); e.vel[1] = -f.S * (1.2 + rnd[13 + e.i]); e.vel[2] = f.S * 13.5; e.pos[2] += e.r * .8; for (let k = 0; k < 3; k++) e.whip[k] = e.base[k] }
      for (let c = 0; c < CLICKS; c++) for (const e of eyes) if (crossed(old, now, T_WIND + c * CLICK + (e.i === lead ? 0 : .045) + .02)) { kick(e, 0, 1, 0, 5); e.gv[0] += (rnd[14 + c] - .5) * 22; e.gv[1] -= 8; e.vel[0] += (rnd[15 + c] - .5) * f.S * 2.2 }
      if (crossed(old, now, T_DROP + .22)) for (const e of eyes) kick(e, 0, 1, 0, -7)
      for (const e of eyes) if (crossed(old, now, inT(e))) { kick(e, 0, 0, 1, 9); e.gv[0] = -e.side * 20 }
      if (crossed(old, now, T_FIX)) for (const e of eyes) kick(e, 0, 0, 1, -7)
      step(h, now)
    }
    simTime = t
    for (const e of eyes) e.was.set(e.base)
  }

  // ---------------------------------------------------------------- lids
  const eC = new Float32Array(8), eS = new Float32Array(8), eD = new Float32Array(8), eB = new Float32Array(8)
  function lids(t) {
    for (const e of eyes) {
      const i = e.i * 4, enter = inT(e), back = t - enter, swap = T_FIX + .13
      let close = 0, gape = 0, swell = 0, seam = 0
      if (t < T_POP) { close = .86 * smooth(.03, .17, t) + .14 * smooth(.17, .30, t); seam = close; swell = smooth(.24, .46, t) * (.72 + .28 * Math.sin(t * 74 + e.i * 2)) }
      else {
        const a = t - T_POP; gape = 1 + .30 * tail(a - .02, 32, 8) * (a > .02 ? 1 : 0)
        gape *= 1 + .05 * Math.sin(t * 9 + e.i)
        gape += .22 * bump(t, enter - .10, enter - .03, enter, enter + .05); gape *= 1 - smooth(.03, .13, back); gape += 1.0 * goggle(t, enter)
        gape += .30 * tail(back - .1, 40, 16) * (back > .1 ? 1 : 0)
        const b = (at, w) => smooth(at, at + w * .4, t) * (1 - smooth(at + w * .55, at + w, t))
        close = b(T_FIX + .06, .15) // the blink that hides the exchange
      }
      e.virtual = t >= T_POP && t < swap ? 1 : 0; e.inside = t >= enter ? 1 : 0
      const wide = clamp(gape, -.3, 1.6), o = Math.min(wide, 1), hw = Math.max(e.w * 1.06, .066) * mix(1, .92 + .08 * wide, 1), hu = .080 * wide + .004, hl = .068 * wide + .004
      let U = mix(e.U, Math.max(e.U, .064), e.virtual * .9), L = mix(e.L, Math.max(e.L, .036), e.virtual * .9) // squinting people get the eyes a little wider for the joke
      U = mix(U, hu, clamp(o, 0, 1)); L = mix(L, hl, clamp(o, 0, 1)); if (gape < 0) { U *= 1 + gape; L *= 1 + gape }
      const act = smooth(0, .12, Math.max(close, Math.abs(gape), e.virtual))
      eC.set([e.c[0], e.c[1], e.ax[0], e.ax[1]], i); const ws = e.w * (1 + .13 * close * (1 - e.virtual)) // a closed lid reaches a little further than the corners
      eS.set([ws, e.U, e.L, (.006 + .24 * (e.U + e.L)) * act], i) // the skin starts a little behind the edge, or the white of the eye would be stretched over the lid
      eD.set([mix(ws, hw, clamp(o, 0, 1)), mix(U, -e.L * .62, close), mix(L, e.L * .62, close), mix(1, .52, clamp(o, 0, 1))], i)
      eB.set([swell, seam * .9 + (t > T_POP ? close * .6 : 0), e.virtual, e.inside], i)
    }
  }

  // ---------------------------------------------------------------- shape and turn of the balls, screen places
  const uBall = new Float32Array(8), uTurn = new Float32Array(18), uForm = new Float32Array(18), uBack = new Float32Array(18), uIris = new Float32Array(8), uMv = new Float32Array(16)
  const project = (x, y, z) => { const k = 1 / Math.max(1 - z / (CAMERA * f.S), .15); return [face.look[0] + (x - face.look[0]) * k, face.look[1] + (y - face.look[1]) * k, k] }
  function shape(t) {
    const S = f.S
    for (const e of eyes) {
      const g = e.gaze, o = e.i * 9
      let xx = g[2], xz = -g[0]; const l = Math.hypot(xx, xz) || 1; xx /= l; xz /= l // axis across: level
      const yx = g[1] * xz, yy = g[2] * xx - g[0] * xz, yz = -g[1] * xx // z cross x
      uTurn.set([xx, 0, xz, yx, yy, yz, g[0], g[1], g[2]], o)
      // stretch along the speed, dent along the last blow
      const v = e.vel, sp = Math.hypot(v[0] - e.bv[0] * .5, v[1] - e.bv[1] * .5, v[2]), q = Math.min(sp / S * .022, .24), a = e.axis, d = clamp(e.dent, -.42, .42), vx = v[0] / (sp || 1), vy = v[1] / (sp || 1), vz = v[2] / (sp || 1)
      const build = (s1, s2) => { const p1 = 1 / Math.sqrt(s1), p2 = 1 / Math.sqrt(s2), A = sym(vx, vy, vz, s1, p1), B = sym(a[0], a[1], a[2], s2, p2), M = new Float32Array(9); for (let c = 0; c < 3; c++) for (let r = 0; r < 3; r++) M[c * 3 + r] = A[r] * B[c * 3] + A[3 + r] * B[c * 3 + 1] + A[6 + r] * B[c * 3 + 2]; return M }
      const sym = (x, y, z, s, p) => { const k = s - p; return [p + k * x * x, k * x * y, k * x * z, k * x * y, p + k * y * y, k * y * z, k * x * z, k * y * z, p + k * z * z] }
      const s1 = 1 + q, s2 = 1 + d, M = build(s1, s2)
      const A = sym(vx, vy, vz, 1 / s1, Math.sqrt(s1)), B = sym(a[0], a[1], a[2], 1 / s2, Math.sqrt(s2)), I = new Float32Array(9) // inverse transposed of A*B for the normals
      for (let c = 0; c < 3; c++) for (let r = 0; r < 3; r++) I[c * 3 + r] = A[r] * B[c * 3] + A[3 + r] * B[c * 3 + 1] + A[6 + r] * B[c * 3 + 2]
      uForm.set(M, o); uBack.set(I, o); e.M = M
      uBall.set([e.pos[0], e.pos[1], e.pos[2], e.r], e.i * 4)
      uIris.set([Math.min(mix(e.iris * 1.12, e.iris, e.inside) * (1 + .20 * goggle(t, inT(e))) / (e.r / S), .62), pupil(e, t), rnd[17 + e.i], bump(t, T_DROP, 2.7, 3.4, 3.8) * .5 + .25], e.i * 4)
      const s = project(...e.pos), b = 1 / 48, w = project(e.pos[0] - v[0] * b, e.pos[1] - v[1] * b, e.pos[2] - v[2] * b), u = project(...e.base)
      let mx = s[0] - w[0], my = s[1] - w[1]; const ml = Math.hypot(mx, my), cut = Math.min(1, S * .22 / (ml + 1)) * (e.inside ? .1 : 1); mx *= cut; my *= cut
      e.scr = s; uMv.set([u[0], u[1], e.bv[0] * b, e.bv[1] * b, s[0], s[1], mx, my], e.i * 8)
    }
  }
  // coil: a wire wound around a curve from the depth of the socket to the cup of the eyeball
  const spine = new Float64Array((RINGS + 1) * 3)
  function coils(t) {
    const S = f.S, d = coilV.data
    let box = [1e9, 1e9, -1e9, -1e9]
    for (const e of eyes) {
      const R = e.r, g = e.gaze, M = e.M, mg = [M[0] * g[0] + M[3] * g[1] + M[6] * g[2], M[1] * g[0] + M[4] * g[1] + M[7] * g[2], M[2] * g[0] + M[5] * g[1] + M[8] * g[2]]
      const p0 = [e.base[0], e.base[1], e.base[2] - S * .13], p3 = [0, 1, 2].map(k => e.pos[k] - mg[k] * R * .93)
      const len = Math.hypot(p3[0] - p0[0], p3[1] - p0[1], p3[2] - p0[2]), hang = smooth(T_DROP, T_DROP + .2, t), short = smooth(.10, .40, len / S)
      const p1 = [p0[0] + face.n[0] * len * .2, p0[1] + face.n[1] * len * .2, p0[2] + S * mix(.12, .24, hang) * short + len * .22], p2 = [0, 1, 2].map(k => p3[k] - g[k] * (len * .26 + S * .03 * short))
      const mid = [0, 1, 2].map(k => clamp(e.whip[k] - (e.pos[k] + e.base[k]) / 2, -.22 * S * short, .22 * S * short))
      const turns = TURNS * smooth(.02, .42, len / S), pulse = clamp(Math.hypot(...e.vel) / S * .010, 0, .035)
      for (let i = 0; i <= RINGS; i++) {
        let u = i / RINGS; u += pulse * Math.sin(u * 9.42 - t * 47 + e.i) * Math.sin(Math.PI * u)
        const v = 1 - u, a = v * v * v, b = 3 * v * v * u, c = 3 * v * u * u, q = u * u * u, w = Math.sin(Math.PI * u)
        for (let k = 0; k < 3; k++) spine[i * 3 + k] = a * p0[k] + b * p1[k] + c * p2[k] + q * p3[k] + mid[k] * w * 1.1
      }
      // frame carried along the curve without twist
      let ux = 1, uy = 0, uz = 0, k = e.i * (RINGS + 1) * AROUND * 7, ox = 0, oy = 0, oz = 0
      const base = k, C = new Float64Array((RINGS + 1) * 3), Q = new Float64Array((RINGS + 1) * 3)
      for (let i = 0; i <= RINGS; i++) {
        const a = Math.max(i - 1, 0) * 3, b = Math.min(i + 1, RINGS) * 3; let tx = spine[b] - spine[a], ty = spine[b + 1] - spine[a + 1], tz = spine[b + 2] - spine[a + 2]; const l = Math.sqrt(tx * tx + ty * ty + tz * tz) || 1; tx /= l; ty /= l; tz /= l
        const o = ux * tx + uy * ty + uz * tz; ux -= tx * o; uy -= ty * o; uz -= tz * o; const m = Math.sqrt(ux * ux + uy * uy + uz * uz) || 1; ux /= m; uy /= m; uz /= m
        const vx = ty * uz - tz * uy, vy = tz * ux - tx * uz, vz = tx * uy - ty * ux, u = i / RINGS, an = (u - 1) * turns * 6.28318 * e.side, r = S * COIL * (R / S / RADIUS) * mix(1.10, .92, u) * (1 - .35 * smooth(.965, 1, u)), cs = Math.cos(an), sn = Math.sin(an)
        Q[i * 3] = ux * cs + vx * sn; Q[i * 3 + 1] = uy * cs + vy * sn; Q[i * 3 + 2] = uz * cs + vz * sn
        for (let j = 0; j < 3; j++) C[i * 3 + j] = spine[i * 3 + j] + Q[i * 3 + j] * r
      }
      for (let i = 0; i <= RINGS; i++) {
        const a = Math.max(i - 1, 0) * 3, b = Math.min(i + 1, RINGS) * 3; let tx = C[b] - C[a], ty = C[b + 1] - C[a + 1], tz = C[b + 2] - C[a + 2]; const l = Math.sqrt(tx * tx + ty * ty + tz * tz) || 1; tx /= l; ty /= l; tz /= l
        ox = Q[i * 3]; oy = Q[i * 3 + 1]; oz = Q[i * 3 + 2]; const m = ox * tx + oy * ty + oz * tz; ox -= tx * m; oy -= ty * m; oz -= tz * m; const n = Math.sqrt(ox * ox + oy * oy + oz * oz) || 1; ox /= n; oy /= n; oz /= n
        const dark = (1 - smooth(-.10, .02, (C[i * 3 + 2] - e.base[2]) / S)) * (1 - smooth(.12, .30, i / RINGS)) * .6 + (1 - smooth(.0, .09, i / RINGS)) * .4, vx = ty * oz - tz * oy, vy = tz * ox - tx * oz, vz = tx * oy - ty * ox, w = S * WIRE * (R / S / RADIUS)
        for (let j = 0; j < AROUND; j++) {
          const an = j / AROUND * 6.28318, cs = Math.cos(an), sn = Math.sin(an), nx = ox * cs + vx * sn, ny = oy * cs + vy * sn, nz = oz * cs + vz * sn
          d[k++] = C[i * 3] + nx * w; d[k++] = C[i * 3 + 1] + ny * w; d[k++] = C[i * 3 + 2] + nz * w; d[k++] = nx; d[k++] = ny; d[k++] = nz; d[k++] = clamp(.5 - cs * .62, 0, 1) + dark
        }
        const s = project(C[i * 3], C[i * 3 + 1], C[i * 3 + 2]), pad = w * s[2] * 1.5; box = [Math.min(box[0], s[0] - pad), Math.min(box[1], s[1] - pad), Math.max(box[2], s[0] + pad), Math.max(box[3], s[1] + pad)]
      }
      const s = e.scr, r = R * s[2] * 1.45, bx = Math.abs(uMv[e.i * 8 + 6]) / 2, by = Math.abs(uMv[e.i * 8 + 7]) / 2
      box = [Math.min(box[0], s[0] - r) - bx, Math.min(box[1], s[1] - r) - by, Math.max(box[2], s[0] + r) + bx, Math.max(box[3], s[1] + r) + by]
    }
    coilV.n = 2 * (RINGS + 1) * AROUND; upload(gl, coilV)
    return [Math.max(0, Math.floor(box[0])), Math.max(0, Math.floor(box[1])), Math.min(W, Math.ceil(box[2])), Math.min(H, Math.ceil(box[3]))]
  }

  // ---------------------------------------------------------------- head map and the mouth
  function drawGeo() {
    out(geo); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LESS)
    gl.useProgram(pGeo.p); gl.uniform2f(pGeo.u.size, W, H)
    const d = geoV.data, r = f.raw, cx = (r[234 * 3] + r[454 * 3]) / 2, cy = (r[10 * 3 + 1] + r[152 * 3 + 1]) / 2
    for (let i = 0; i < POINTS; i++) { d[i * 7] = f.pts[i * 2]; d[i * 7 + 1] = f.pts[i * 2 + 1]; d[i * 7 + 2] = r[i * 3 + 2] - f.oz; d[i * 7 + 3] = f.nrm[i * 3]; d[i * 7 + 4] = f.nrm[i * 3 + 1]; d[i * 7 + 5] = f.nrm[i * 3 + 2]; d[i * 7 + 6] = 2 }
    for (let i = 0; i < N; i++) {
      const k = OVAL[i], px = f.pts[k * 2], py = f.pts[k * 2 + 1], dx = px - cx, dy = py - cy, l = Math.sqrt(dx * dx + dy * dy) || 1
      const up = -(dx * -f.ey + dy * f.ex) / l // 1 at the top of the head, -1 at the chin
      const w1 = f.S * mix(.03, .19, smooth(-1, -.6, up)), w2 = w1 + f.S * mix(.05, .26, smooth(-1, -.6, up))
      for (let m = 0; m < 2; m++) {
        const o = (POINTS + m * N + i) * 7, w = m ? w2 : w1
        d[o] = px + dx / l * w; d[o + 1] = py + dy / l * w; d[o + 2] = (r[k * 3 + 2] - f.oz) + f.S * (m ? mix(2, .42, smooth(-.35, .1, up)) : .10)
        const nz = m ? .10 : .45; d[o + 3] = dx / l * (1 - nz * .4); d[o + 4] = dy / l * (1 - nz * .4); d[o + 5] = nz; d[o + 6] = m ? 0 : 1
      }
    }
    for (let y = 0; y < ROWS; y++) for (let x = 0; x < COLS; x++) { // gravity is down the picture, so the body does not follow the tilt of the head
      const o = (BODY + y * COLS + x) * 7, sx = x < 3 ? -1 : 1, k = [2, 1, 0][x < 3 ? x : 5 - x], half = BODY_W[y], bx = f.pts[152 * 2] * .6 + cx * .4
      d[o] = bx + sx * f.S * (k === 2 ? half + .22 : k === 1 ? half : half * .4); d[o + 1] = cy + f.S * BODY_Y[y]; d[o + 2] = f.S * .6
      d[o + 3] = sx * (k ? .55 : .15); d[o + 4] = -.45; d[o + 5] = .7; d[o + 6] = k === 2 ? 0 : 1
    }
    geoV.n = BODY + COLS * ROWS; upload(gl, geoV); gl.uniform1f(pGeo.u.depth, 1 / f.S)
    gl.drawElements(gl.TRIANGLES, all.length, gl.UNSIGNED_SHORT, 0); gl.disable(gl.DEPTH_TEST)
  }
  const RING = INNER.length * 3, ring = new Float32Array(RING * 2), deep = new Float32Array(RING)
  const curve = (a, b, c, d, u) => .5 * (2 * b + (c - a) * u + (2 * a - 5 * b + 4 * c - d) * u * u + (3 * b - a - 3 * c + d) * u * u * u)
  function vertex(x, y, a, b) { const d = maskV.data, o = maskV.n++ * 4; d[o] = x; d[o + 1] = y; d[o + 2] = a; d[o + 3] = b }
  function drawMask(J) {
    out(mask); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT)
    const open = clamp(J * 2.6, 0, 1); maskV.n = 0
    if (open < .02) return
    const n = INNER.length, p = f.pts, soft = 2.5
    for (let i = 0; i < n; i++) {
      const a = INNER[(i + n - 1) % n] * 2, b = INNER[i] * 2, c = INNER[(i + 1) % n] * 2, d = INNER[(i + 2) % n] * 2
      for (let k = 0; k < 3; k++) { const u = k / 3, o = i * 3 + k; ring[o * 2] = curve(p[a], p[b], p[c], p[d], u); ring[o * 2 + 1] = curve(p[a + 1], p[b + 1], p[c + 1], p[d + 1], u); deep[o] = i + u <= 10 ? open * Math.sin(Math.PI * (i + u) / 10) : 0 }
    }
    const cx = (p[13 * 2] + p[14 * 2]) / 2, cy = (p[13 * 2 + 1] + p[14 * 2 + 1]) / 2
    for (let i = 0; i < RING; i++) {
      const j = (i + 1) % RING, h = (i + RING - 1) % RING, l = (i + 2) % RING, ax = ring[i * 2], ay = ring[i * 2 + 1], bx = ring[j * 2], by = ring[j * 2 + 1]
      vertex(cx, cy, open, open * .5); vertex(ax, ay, open, deep[i]); vertex(bx, by, open, deep[j])
      let tx = bx - ring[h * 2], ty = by - ring[h * 2 + 1], tl = Math.sqrt(tx * tx + ty * ty) || 1
      const ux = ax + ty / tl * soft, uy = ay - tx / tl * soft
      tx = ring[l * 2] - ax; ty = ring[l * 2 + 1] - ay; tl = Math.sqrt(tx * tx + ty * ty) || 1
      const vx = bx + ty / tl * soft, vy = by - tx / tl * soft
      vertex(ax, ay, open, deep[i]); vertex(bx, by, open, deep[j]); vertex(ux, uy, 0, 0); vertex(ux, uy, 0, 0); vertex(bx, by, open, deep[j]); vertex(vx, vy, 0, 0)
    }
    gl.enable(gl.BLEND); gl.blendEquation(gl.MAX); gl.blendFunc(gl.ONE, gl.ONE)
    gl.useProgram(pMask.p); gl.uniform2f(pMask.u.size, W, H); upload(gl, maskV); gl.drawArrays(gl.TRIANGLES, 0, maskV.n)
    gl.blendEquation(gl.FUNC_ADD); gl.disable(gl.BLEND)
  }

  // ---------------------------------------------------------------- one frame
  const look = (p, t) => {
    bind(0, room.tex[0], p.u.room); bind(1, irisT.tex[0], p.u.irisT); bind(2, env.tex[0], p.u.env); bind(3, noiseT, p.u.noiseT); bind(4, lightT.tex[0], p.u.lightT)
    gl.uniform2f(p.u.size, W, H); gl.uniform3f(p.u.at, face.look[0], face.look[1], CAMERA * f.S); gl.uniform1f(p.u.S, f.S); gl.uniform4fv(p.u.ball, uBall)
  }
  function draw({camera, faces: list, time: t, dt, target: framebuffer = null}) {
    dt = clamp(dt, .001, .1)
    gl.disable(gl.BLEND); gl.disable(gl.DEPTH_TEST); gl.disable(gl.SCISSOR_TEST); gl.disable(gl.CULL_FACE); gl.colorMask(true, true, true, true); gl.depthMask(true)
    for (let i = 0; i < 9; i++) gl.bindSampler(i, null)
    if (list.length) { // the biggest face; after the start - the nearest to the old one
      let best = 0, score = -1e9
      for (let i = 0; i < list.length; i++) { const p = list[i], s = Math.hypot(p[152 * 3] - p[10 * 3], p[152 * 3 + 1] - p[10 * 3 + 1]), v = f.has ? -Math.hypot(p[4 * 3] - f.raw[4 * 3], p[4 * 3 + 1] - f.raw[4 * 3 + 1]) : s; if (v > score) { score = v; best = i } }
      f.update(list[best])
    }
    if (!f.has || t <= 0 || t >= LENGTH) { gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pCopy); gl.bindSampler(0, smp); bind(0, camera, pCopy.u.cam); tri(); gl.bindSampler(0, null); gl.bindVertexArray(null); return }
    const S = f.S, gap = Math.hypot(f.raw[13 * 3] - f.raw[14 * 3], f.raw[13 * 3 + 1] - f.raw[14 * 3 + 1]) / S
    measure(t); simulate(t, dt); lids(t); shape(t)
    const press = .010 * bump(t, .12, .3, T_POP - .02, T_POP) // lips pressed before the jump
    const J = JAW * jaw(t) * mix(1, .42, smooth(.015, .10, gap)) - Math.min(gap / 2 * .9, .05) * bump(t, .06, .3, T_POP - .03, T_POP), U = J * .20
    f.place(J, U); f.normals(meshTri)
    drawGeo(); drawMask(Math.max(jaw(t), 0) * (1 - .9 * smooth(.035, .075, gap))) // a mouth that is already open keeps its own teeth and tongue

    out(env); full(pEnv); bind(0, camera, pEnv.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pEnv.u.px, 1 / env.w, 1 / env.h); tri(); gl.bindSampler(0, null); bind(0, env.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)
    const cheek = i => [f.raw[i * 3] / W, 1 - f.raw[i * 3 + 1] / H]
    out(lightT); full(pLight); bind(0, env.tex[0], pLight.u.env); gl.uniform4f(pLight.u.cheeks, ...cheek(205), ...cheek(425)); gl.uniform1f(pLight.u.k, lightOn ? 1 - Math.exp(-dt * 4) : 1); lightOn = true
    gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); gl.colorMask(true, true, true, false); tri(); gl.colorMask(true, true, true, true); gl.disable(gl.BLEND)
    if (t < .16) { // iris of the person while the eyes are still open
      out(irisT); full(pIris); bind(0, camera, pIris.u.cam); gl.bindSampler(0, smp); gl.uniform2f(pIris.u.size, W, H); irisOn++
      gl.uniform4fv(pIris.u.at, [0, 1].flatMap(i => { const e = eyes[i], m = EYE[i][4]; return [f.raw[m * 3], f.raw[m * 3 + 1], e.iris * S, irisOn === 1 ? 1 : smooth(.02, .05, e.U + e.L) / irisOn] }))
      gl.enable(gl.BLEND); gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA); tri(); gl.disable(gl.BLEND); gl.bindSampler(0, null)
    }
    const objects = t >= T_POP && eyes.some(e => e.virtual); let box = [0, 0, 0, 0]
    out(cast); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT)
    if (objects) {
      out(room); full(pRoom); bind(0, env.tex[0], pRoom.u.env); bind(1, lightT.tex[0], pRoom.u.lightT); gl.uniform1f(pRoom.u.drift, .10 * Math.sin(t * 1.25 + .4)); gl.uniform2f(pRoom.u.at, (f.raw[234 * 3] + f.raw[454 * 3]) / 2 / W, 1 - (f.raw[10 * 3 + 1] + f.raw[152 * 3 + 1]) / 2 / H); tri()
      bind(0, room.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)
      box = coils(t)
      const coilCount = RINGS * AROUND * 6, some = i => eyes[i].virtual && !(eyes[i].inside && t > inT(eyes[i]) + .06)
      out(cast); gl.useProgram(pCast.p); gl.bindVertexArray(coilV.va); bind(0, geo.tex[0], pCast.u.geo); bind(1, lightT.tex[0], pCast.u.lightT); gl.uniform2f(pCast.u.size, W, H); gl.uniform1f(pCast.u.S, S); gl.uniform1f(pCast.u.base, (f.oz - face.z) / S)
      gl.enable(gl.BLEND); gl.blendEquation(gl.MAX); gl.blendFunc(gl.ONE, gl.ONE); for (let i = 0; i < 2; i++) if (some(i)) gl.drawElements(gl.TRIANGLES, coilCount, gl.UNSIGNED_SHORT, i * coilCount * 2); gl.blendEquation(gl.FUNC_ADD); gl.disable(gl.BLEND)

      gl.bindFramebuffer(gl.FRAMEBUFFER, ms); gl.viewport(0, 0, W, H); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL)
      gl.useProgram(pBall.p); look(pBall, t); gl.uniformMatrix3fv(pBall.u.turn, false, uTurn); gl.uniformMatrix3fv(pBall.u.form, false, uForm); gl.uniformMatrix3fv(pBall.u.back, false, uBack); gl.uniform4fv(pBall.u.iris, uIris); gl.uniform2f(pBall.u.deep, eyes[0].inside, eyes[1].inside); gl.bindVertexArray(ballV.va)
      for (let i = 0; i < 2; i++) if (eyes[i].virtual) { gl.uniform1i(pBall.u.which, i); gl.drawElements(gl.TRIANGLES, ballTri.length, gl.UNSIGNED_SHORT, 0) }
      gl.useProgram(pCoil.p); look(pCoil, t); gl.bindVertexArray(coilV.va); for (let i = 0; i < 2; i++) if (some(i)) gl.drawElements(gl.TRIANGLES, coilCount, gl.UNSIGNED_SHORT, i * coilCount * 2)
      gl.disable(gl.DEPTH_TEST)
      gl.bindFramebuffer(gl.READ_FRAMEBUFFER, ms); gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, layer.fb); gl.blitFramebuffer(0, 0, W, H, 0, 0, W, H, gl.COLOR_BUFFER_BIT, gl.NEAREST)
    }
    bind(0, cast.tex[0]); gl.generateMipmap(gl.TEXTURE_2D)

    gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer); gl.viewport(0, 0, W, H); full(pComp); const u = pComp.u
    bind(0, camera, u.cam); gl.bindSampler(0, smp); bind(1, env.tex[0], u.env); bind(2, geo.tex[0], u.geo); bind(3, mask.tex[0], u.mask); bind(4, cast.tex[0], u.shade); bind(5, layer.tex[0], u.layer); bind(6, noiseT, u.noiseT); bind(7, lightT.tex[0], u.lightT)
    gl.uniform2f(u.size, W, H); gl.uniform4f(u.mO, f.ox, f.oy, S, f.seam); gl.uniform4f(u.mA, f.ex, f.ey, f.wl, f.wr); gl.uniform4f(u.mJ, J, U, f.yl, f.yr); gl.uniform4f(u.mK, f.kl, f.kr, 0, 0)
    gl.uniform4f(u.head, warpH.x, warpH.y, warpH.sx, warpH.sy); gl.uniform4fv(u.eC, eC); gl.uniform4fv(u.eS, eS); gl.uniform4fv(u.eD, eD); gl.uniform4fv(u.eB, eB)
    if (!objects) for (let i = 0; i < 2; i++) uBall[i * 4 + 2] = -1e5
    gl.uniform4fv(u.ball, uBall); gl.uniform4fv(u.mv, uMv); gl.uniform4f(u.box, ...box); gl.uniform1f(u.base, (f.oz - face.z) / S); gl.uniform1f(u.show, 1 - smooth(LENGTH - .10, LENGTH - .01, t)); tri()
    gl.bindSampler(0, null); gl.bindVertexArray(null)
  }
  return {draw, restart, length: LENGTH, get hit() { return hitAt }}
}
