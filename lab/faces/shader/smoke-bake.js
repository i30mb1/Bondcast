// Дым для rage.js: 4 облака по 16 возрастов, каждое — настоящий объём, пройденный лучом один раз со светом с шести сторон (слева, справа,
// сверху, снизу, спереди, сзади). На телефоне это считать нельзя, поэтому туда едет готовая картинка: её пишет smoke.mjs.
export const GRID = 8
const NOISE3 = 64
const HEAD = `#version 300 es
precision highp float; precision highp sampler2D;
`
const VS_FULL = `out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);} `
const FS_NOISE3 = `in vec2 uv; uniform float layer; out vec4 o;
float h1(ivec3 p){ uint n=uint(p.x)*1597334677u^uint(p.y)*3812015801u^uint(p.z)*2798796415u; n=(n^(n>>15u))*2246822519u; n=(n^(n>>13u))*3266489917u; return float(n^(n>>16u))/4294967295.; }
vec3 h3(ivec3 p,int s){ return vec3(h1(p+ivec3(s,0,0)*101),h1(p+ivec3(0,s+3,0)*103),h1(p+ivec3(0,0,s+7)*107)); }
float worley(vec3 p,int n,int s){ p*=float(n); ivec3 i=ivec3(floor(p)); vec3 f=fract(p); float d=9.; for(int z=-1;z<=1;z++) for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++){ ivec3 c=ivec3(x,y,z), k=(i+c+n)%n; vec3 r=vec3(c)+h3(k,s)-f; d=min(d,dot(r,r)); } return 1.-min(sqrt(d),1.); }
float value(vec3 p,int n,int s){ p*=float(n); ivec3 i=ivec3(floor(p)); vec3 f=fract(p); f=f*f*f*(f*(f*6.-15.)+10.); float r=0.; for(int k=0;k<8;k++){ ivec3 c=ivec3(k&1,(k>>1)&1,k>>2); vec3 w=mix(1.-f,f,vec3(c)); r+=w.x*w.y*w.z*h1((i+c)%n+ivec3(s*31,s*17,s*7)); } return r; }
void main(){ vec3 p=vec3(uv,(layer+.5)/${NOISE3}.);
  float a=worley(p,4,1), b=worley(p,8,2), c=worley(p,16,3);
  o=vec4(a*.62+b*.27+c*.11, value(p,4,5)*.55+value(p,8,6)*.3+value(p,16,7)*.15, value(p,4,8)*.55+value(p,8,9)*.3+value(p,16,10)*.15, b*.6+c*.4); } `
const puff = cell => `layout(location=0) out vec4 A; layout(location=1) out vec4 B; uniform highp sampler3D noise3;
float age; vec3 off; vec4 blobs[5];
float smax(float a,float b,float k){ float h=max(k-abs(a-b),0.)/k; return max(a,b)+h*h*k*.25; }
float field(vec3 p){ // above zero inside
  vec3 w=texture(noise3,p*.16+off).gbg-.5; w.z=texture(noise3,p*.16+off.zxy+.37).g-.5; vec3 q=p+w*(.45+.70*age);
  float d=-9.; for(int i=0;i<5;i++) d=smax(d,blobs[i].w*(1.+.10*age)-length(q-blobs[i].xyz*(1.+.12*age)),.10);
  float b=texture(noise3,q*.40+off.yzx-vec3(0,age*.10,0)).r, f=texture(noise3,q*.95+off.zyx+vec3(0,age*.16,0)).r;
  d+=(b-.50)*mix(.62,.86,age)+(f-.50)*mix(.24,.40,age); 
  return d-age*age*.10; }
float dens(vec3 p){ float r=length(p); if(r>.97) return 0.; float d=field(p); return smoothstep(0.,mix(.10,.42,age),d)*(1.-smoothstep(.80,.97,r)); }
void main(){
  vec2 g=gl_FragCoord.xy/${cell}.; ivec2 c=ivec2(g); vec2 q=(fract(g)*2.-1.)*1.03; int n=c.y*${GRID}+c.x, v=n/16; age=float(n%16)/15.; float s=float(v);
  off=vec3(.13,.47,.71)*(s+1.)*1.37;
  for(int i=0;i<5;i++){ float a=float(i)*2.4+s*1.9, k=i==0?0.:.26+.14*fract(sin(float(i)*7.1+s*3.3)*43.7); blobs[i]=vec4(cos(a)*k,sin(a)*k*.9,(fract(sin(float(i)*3.7+s*9.1)*91.3)-.5)*.34,i==0?.50:.27+.13*fract(sin(float(i)*5.3+s*2.1)*57.1)); }
  float T=1., heat=0.; vec3 la=vec3(0), lb=vec3(0); const float dz=.0475; float SG=mix(15.,6.,age);
  vec3 dirs[6]; dirs[0]=vec3(1,0,0); dirs[1]=vec3(-1,0,0); dirs[2]=vec3(0,1,0); dirs[3]=vec3(0,-1,0); dirs[4]=vec3(0,0,1); dirs[5]=vec3(0,0,-1);
  if(dot(q,q)<.96) for(int i=0;i<40;i++){
    vec3 p=vec3(q,.95-dz*float(i)); float d=dens(p); if(d<.004) continue;
    float st=d*SG*dz, tr=exp(-st); float l[6];
    for(int k=0;k<6;k++){ float od=0., at=.03, w=.055; for(int j=0;j<5;j++){ od+=dens(p+dirs[k]*(at+w*.5))*w; at+=w; w*=1.6; } od*=SG; l[k]=.62*exp(-od)+.25*exp(-od*.30)+.13*exp(-od*.08); }
    float gain=T*(1.-tr); la+=vec3(l[0],l[1],l[2])*gain; lb+=vec3(l[3],l[4],l[5])*gain;
    float b=texture(noise3,p*.33+off.zxy+vec3(0,age*.2,0)).r, dd=field(p); heat+=gain*clamp(smoothstep(.0,.42,dd)*.75+(.60-b)*1.6+.25,0.,1.);
    T*=tr; if(T<.01) break; }
  A=vec4(la,lb.x); B=vec4(lb.yz,1.-T,heat); } `

function program(gl, fragment) {
  const p = gl.createProgram()
  for (const [type, body] of [[gl.VERTEX_SHADER, VS_FULL], [gl.FRAGMENT_SHADER, fragment]]) {
    const h = gl.createShader(type)
    gl.shaderSource(h, HEAD + body)
    gl.compileShader(h)
    if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(h))
    gl.attachShader(p, h)
  }
  gl.linkProgram(p)
  return p
}

/** @return две картинки RGBA со стороной cell·GRID, строки снизу вверх: слева справа сверху снизу | спереди сзади плотность жар */
export function bake(gl, cell) {
  const n3 = gl.createTexture()
  gl.bindTexture(gl.TEXTURE_3D, n3)
  gl.texStorage3D(gl.TEXTURE_3D, 1, gl.RGBA8, NOISE3, NOISE3, NOISE3)
  gl.texParameteri(gl.TEXTURE_3D, gl.TEXTURE_MIN_FILTER, gl.LINEAR)
  gl.texParameteri(gl.TEXTURE_3D, gl.TEXTURE_MAG_FILTER, gl.LINEAR)
  gl.bindVertexArray(gl.createVertexArray())
  gl.bindFramebuffer(gl.FRAMEBUFFER, gl.createFramebuffer())
  gl.viewport(0, 0, NOISE3, NOISE3)
  const noise = program(gl, FS_NOISE3)
  gl.useProgram(noise)
  for (let i = 0; i < NOISE3; i++) {
    gl.framebufferTextureLayer(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, n3, 0, i)
    gl.uniform1f(gl.getUniformLocation(noise, 'layer'), i)
    gl.drawArrays(gl.TRIANGLES, 0, 3)
  }
  const side = cell * GRID
  gl.bindFramebuffer(gl.FRAMEBUFFER, gl.createFramebuffer())
  for (let i = 0; i < 2; i++) {
    gl.bindTexture(gl.TEXTURE_2D, gl.createTexture())
    gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA8, side, side)
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0 + i, gl.TEXTURE_2D, gl.getParameter(gl.TEXTURE_BINDING_2D), 0)
  }
  gl.drawBuffers([gl.COLOR_ATTACHMENT0, gl.COLOR_ATTACHMENT1])
  gl.viewport(0, 0, side, side)
  const clouds = program(gl, puff(cell))
  gl.useProgram(clouds)
  gl.enable(gl.SCISSOR_TEST)
  for (let i = 0; i < GRID * GRID; i++) { // по облаку: без долгих остановок
    gl.scissor(i % GRID * cell, Math.floor(i / GRID) * cell, cell, cell)
    gl.drawArrays(gl.TRIANGLES, 0, 3)
  }
  return [0, 1].map(i => {
    const pixels = new Uint8Array(side * side * 4)
    gl.readBuffer(gl.COLOR_ATTACHMENT0 + i)
    gl.readPixels(0, 0, side, side, gl.RGBA, gl.UNSIGNED_BYTE, pixels)
    return pixels
  })
}
