package n7.bondcast.faces

/**
 * Куски шейдеров, общие для нескольких эффектов, GLSL ES 3.00. Во всех текстах — только ASCII и без комментариев: чужие знаки ломают
 * часть драйверов. Длина цикла — всегда число, а не uniform: иначе Adreno 825 местами считает мусор, и по кадру мелькают квадратики 8×8.
 */
internal object SceneShaders {

    /** `#version` обязан стоять самым первым. */
    const val HEADER = "#version 300 es\nprecision highp float; precision highp sampler2D;\n"

    /**
     * Шум и чтение его с явным уровнем: после раннего выхода и на стыке ±π у `atan` видеочип сам уровень выбирает как попало. На
     * настольных картах не видно, на телефоне по краям пошли бы искры.
     *
     * Производные места в шуме → уровень картинки: столько же точек шума на точку экрана. Шум 256×256, отсюда 8.
     */
    const val NOISE = """uniform sampler2D noiseT;
float lodOf(vec2 dx, vec2 dy){ return .5*log2(max(max(dot(dx,dx),dot(dy,dy)),1e-12))+8.; }
float turnOf(vec2 q){ return dot(q,q)>1e-8?atan(q.y,q.x)*.159155:0.; }
"""

    /** Один треугольник больше экрана. */
    const val FULL_VERTEX = """out vec2 uv; void main(){ vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2); uv=p; gl_Position=vec4(p*2.-1.,0,1);}
"""

    const val COPY = """in vec2 uv; uniform sampler2D cam; out vec4 o; void main(){ o=vec4(texture(cam,uv).rgb,1.);}
"""

    const val ROOM = """in vec2 uv; uniform sampler2D cam; uniform vec2 px; out vec4 o;
void main(){
  vec3 s=vec3(0);
  for(int y=0;y<4;y++) for(int x=0;x<4;x++) s+=texture(cam, uv+(vec2(x,y)-1.5)*px*.25).rgb;
  o=vec4(s/16.,1); }
"""

    /** Точка на лицо: цвет главного света и сторона, с более яркой щеки. Ложится на прежнее значение — меняется медленно. */
    const val LIGHT = """uniform sampler2D env; uniform vec4 cheeks[4]; out vec4 o;
void main(){
  vec4 k=cheeks[int(gl_FragCoord.x)];
  vec3 a=textureLod(env,k.xy,2.).rgb, b=textureLod(env,k.zw,2.).rgb;
  float la=dot(a,vec3(.3,.6,.1)), lb=dot(b,vec3(.3,.6,.1)), m=max(la,lb);
  float side=clamp((lb-la)/(la+lb+.05)*2.5,-1.,1.);
  vec3 room=textureLod(env,vec2(.5,.6),7.).rgb; room*=room;
  vec3 c=mix(room,max(a*a,b*b),.35); c/=max(max(c.r,c.g),max(c.b,.02));
  o=vec4(c*clamp(m*m*3.5+.20,.17,1.35), side); }
"""

    /** Насколько раскрытие рта сдвигает точку и производная сдвига. Для точек лица то же считает [JawWarp]. */
    const val LIP_SHIFT = """vec2 lipShift(float x, float y, float w, float k, float a, float b){
  float W=w+y*k, g=x/W, e=max(0.,1.-g*g), t=clamp((y-a)/(b-a),0.,1.);
  float p=e*e*(3.-2.*e), dp=6.*e*(1.-e)*2.*g*g*k/W, f=1.-t*t*(3.-2.*t), df=-6.*t*(1.-t)/(b-a);
  return vec2(p*f, dp*f+p*df); }
"""
}
