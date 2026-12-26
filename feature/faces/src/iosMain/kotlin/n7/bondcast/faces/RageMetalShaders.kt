package n7.bondcast.faces

/**
 * [RageShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.
 */
internal object RageMetalShaders {

    /** Программы по именам, те же имена, что на Android. */
    fun programs(isLight: Boolean): Map<String, MetalProgram> = if (isLight) light else full

    private const val FULL_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct fullVertex_out
{
    float2 uv [[user(locn0)]];
    float4 gl_Position [[position]];
};

vertex fullVertex_out fullVertex(uint gl_VertexID [[vertex_id]])
{
    fullVertex_out out = {};
    float2 p = float2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    out.uv = p;
    out.gl_Position = float4((p * 2.0) - float2(1.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val fullVertex = MetalStage(
        text = FULL_VERTEX,
        entry = "fullVertex",
    )

    private const val COPY_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct copyFragment_out
{
    float4 o [[color(0)]];
};

struct copyFragment_in
{
    float2 uv [[user(locn0)]];
};

fragment copyFragment_out copyFragment(copyFragment_in in [[stage_in]], texture2d<float> cam [[texture(0)]], sampler camSmplr [[sampler(0)]])
{
    copyFragment_out out = {};
    out.o = float4(cam.sample(camSmplr, in.uv).xyz, 1.0);
    return out;
}
"""

    private val copyFragment = MetalStage(
        text = COPY_FRAGMENT,
        entry = "copyFragment",
        textures = mapOf("cam" to 0),
        samplers = mapOf("cam" to 0),
    )

    private const val ROOM_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 px;
};

struct roomFragment_out
{
    float4 o [[color(0)]];
};

struct roomFragment_in
{
    float2 uv [[user(locn0)]];
};

fragment roomFragment_out roomFragment(roomFragment_in in [[stage_in]], constant Numbers& _52 [[buffer(0)]], texture2d<float> cam [[texture(0)]], sampler camSmplr [[sampler(0)]])
{
    roomFragment_out out = {};
    float3 s = float3(0.0);
    for (int y = 0; y < 4; y++)
    {
        for (int x = 0; x < 4; x++)
        {
            s += cam.sample(camSmplr, (in.uv + (((float2(float(x), float(y)) - float2(1.5)) * _52.px) * 0.25))).xyz;
        }
    }
    out.o = float4(s / float3(16.0), 1.0);
    return out;
}
"""

    private val roomFragment = MetalStage(
        text = ROOM_FRAGMENT,
        entry = "roomFragment",
        size = 16,
        numbers = mapOf(
            "px" to MetalNumbers(0, 2),
        ),
        textures = mapOf("cam" to 0),
        samplers = mapOf("cam" to 0),
    )

    private const val LIGHT_ROWS_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 cheeks[4];
    float4 share;
    float4 lamp;
};

struct lightRowsFragment_out
{
    float4 o [[color(0)]];
};

fragment lightRowsFragment_out lightRowsFragment(constant Numbers& _30 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]], float4 gl_FragCoord [[position]])
{
    lightRowsFragment_out out = {};
    int f = int(gl_FragCoord.y);
    int i = int(gl_FragCoord.x);
    float4 q = _30.cheeks[f];
    float3 a = env.sample(envSmplr, q.xy, level(2.5)).xyz;
    float3 b = env.sample(envSmplr, q.zw, level(2.5)).xyz;
    float3 w = float3(0.300000011920928955078125, 0.60000002384185791015625, 0.100000001490116119384765625);
    float la = dot(a, w);
    float lb = dot(b, w);
    float m = fast::max(la, lb);
    float3 mean = env.sample(envSmplr, float2(0.5), level(7.0)).xyz;
    mean *= mean;
    float3 top = env.sample(envSmplr, float2(0.5, 0.85000002384185791015625), level(5.0)).xyz;
    top *= top;
    float3 c = mix(mix(mean, top, float3(0.4000000059604644775390625)), fast::max(a * a, b * b) / float3(1.0, 0.7200000286102294921875, 0.579999983310699462890625), float3(0.449999988079071044921875));
    c /= float3(fast::max(fast::max(c.x, c.y), fast::max(c.z, 0.0199999995529651641845703125)));
    c = mix(float3(1.0), c, float3(0.60000002384185791015625));
    float3 _137;
    if (i == 0)
    {
        _137 = c * fast::clamp((((m * m) * _30.lamp.x) + (dot(mean, w) * 0.3499999940395355224609375)) + _30.lamp.y, _30.lamp.z, _30.lamp.w);
    }
    else
    {
        float3 _169;
        if (i == 1)
        {
            _169 = mean;
        }
        else
        {
            float3 _176;
            if (i == 2)
            {
                _176 = float3((fast::clamp(((lb - la) / ((la + lb) + 0.0500000007450580596923828125)) * 2.5, -1.0, 1.0) * 0.5) + 0.5);
            }
            else
            {
                _176 = fast::max(a * a, b * b);
            }
            _169 = _176;
        }
        _137 = _169;
    }
    float3 r = _137;
    float _210;
    if (f == 0)
    {
        _210 = _30.share.x;
    }
    else
    {
        float _218;
        if (f == 1)
        {
            _218 = _30.share.y;
        }
        else
        {
            float _226;
            if (f == 2)
            {
                _226 = _30.share.z;
            }
            else
            {
                _226 = _30.share.w;
            }
            _218 = _226;
        }
        _210 = _218;
    }
    out.o = float4(r, _210);
    return out;
}
"""

    private val lightRowsFragment = MetalStage(
        text = LIGHT_ROWS_FRAGMENT,
        entry = "lightRowsFragment",
        size = 96,
        numbers = mapOf(
            "cheeks" to MetalNumbers(0, 4, count = 4, stride = 16),
            "share" to MetalNumbers(64, 4),
            "lamp" to MetalNumbers(80, 4),
        ),
        textures = mapOf("env" to 0),
        samplers = mapOf("env" to 0),
    )

    private const val HEAD_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float depth;
};

struct headVertex_out
{
    float4 v [[user(locn0)]];
    float z [[user(locn1)]];
    float4 gl_Position [[position]];
};

struct headVertex_in
{
    float3 a [[attribute(0)]];
    float4 b [[attribute(1)]];
};

vertex headVertex_out headVertex(headVertex_in in [[stage_in]], constant Numbers& _27 [[buffer(0)]])
{
    headVertex_out out = {};
    out.v = in.b;
    out.z = (-in.a.z) * _27.depth;
    out.gl_Position = float4(((in.a.x / _27.size.x) * 2.0) - 1.0, 1.0 - ((in.a.y / _27.size.y) * 2.0), fast::clamp((in.a.z * _27.depth) * 0.4000000059604644775390625, -0.980000019073486328125, 0.980000019073486328125), 1.0);
    out.gl_Position.z = (out.gl_Position.z + out.gl_Position.w) * 0.5;       // Adjust clip-space for Metal
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val headVertex = MetalStage(
        text = HEAD_VERTEX,
        entry = "headVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "depth" to MetalNumbers(8, 1),
        ),
        attributes = listOf(MetalAttribute("a", 0, 3), MetalAttribute("b", 1, 4)),
    )

    private const val HEAD_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct headFragment_out
{
    float4 o [[color(0)]];
};

struct headFragment_in
{
    float4 v [[user(locn0)]];
    float z [[user(locn1)]];
};

fragment headFragment_out headFragment(headFragment_in in [[stage_in]])
{
    headFragment_out out = {};
    float3 n = fast::normalize(in.v.xyz + float3(0.0, 0.0, 9.9999997473787516355514526367188e-05));
    out.o = float4(n.xy, in.z, in.v.w);
    return out;
}
"""

    private val headFragment = MetalStage(
        text = HEAD_FRAGMENT,
        entry = "headFragment",
    )

    private const val FACE_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 fO;
    float4 fA;
    float4 fV[4];
    float2 size;
    float2 brow;
};

struct faceVertex_out
{
    float2 uv [[user(locn0)]];
    float2 bare [[user(locn1)]];
    float4 gl_Position [[position]];
};

static inline __attribute__((always_inline))
float3 at(thread const float2& q, constant Numbers& _21, texture2d<float> env, sampler envSmplr)
{
    float2 p = _21.fO.xy + (((_21.fA.xy * q.x) + (float2(-_21.fA.y, _21.fA.x) * q.y)) * _21.fO.z);
    return env.sample(envSmplr, float2(p.x / _21.size.x, 1.0 - (p.y / _21.size.y)), level(0.800000011920928955078125)).xyz;
}

vertex faceVertex_out faceVertex(constant Numbers& _21 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]], uint gl_VertexID [[vertex_id]])
{
    faceVertex_out out = {};
    float2 p = float2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    out.uv = p;
    out.gl_Position = float4((p * 2.0) - float2(1.0), 0.0, 1.0);
    float2 param = _21.brow;
    float3 k = at(param, _21, env, envSmplr) + float3(0.02999999932944774627685546875);
    float lk = dot(k, float3(1.0));
    float2 _154;
    for (int n = 0; n < 2; n++)
    {
        float worst = 0.0;
        for (int i = 0; i < 4; i++)
        {
            float4 a = _21.fV[(n * 2) + (i >> 1)];
            if ((i & 1) == 0)
            {
                _154 = a.xy;
            }
            else
            {
                _154 = a.zw;
            }
            float2 param_1 = _154;
            float3 c = at(param_1, _21, env, envSmplr) + float3(0.02999999932944774627685546875);
            float l = dot(c, float3(1.0));
            worst += ((abs(log(l / lk)) * 0.800000011920928955078125) + (length((c / float3(l)) - (k / float3(lk))) * 5.0));
        }
        out.bare[n] = 1.0 - smoothstep(0.300000011920928955078125, 0.60000002384185791015625, worst * 0.25);
    }
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val faceVertex = MetalStage(
        text = FACE_VERTEX,
        entry = "faceVertex",
        size = 112,
        numbers = mapOf(
            "fO" to MetalNumbers(0, 4),
            "fA" to MetalNumbers(16, 4),
            "fV" to MetalNumbers(32, 4, count = 4, stride = 16),
            "size" to MetalNumbers(96, 2),
            "brow" to MetalNumbers(104, 2),
        ),
        textures = mapOf("env" to 0),
        samplers = mapOf("env" to 0),
    )

    private const val FACE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 fO;
    float4 fA;
    float4 fL;
    float4 mA;
    float4 mB;
    float4 fC;
    float4 fN;
    float4 fE;
    float4 fH;
    float4 fB[2];
    float4 fV[4];
    float4 mood;
    float4 stir;
    float2 eyeW;
    float2 drop;
    float4 eyeH;
    float4 other[3];
    float2 size;
    float2 middle;
    float vein;
    float shown;
    float4 rootAt;
    float2 rootK;
};

struct faceFragment_out
{
    float4 A [[color(0)]];
    float4 B [[color(1)]];
};

struct faceFragment_in
{
    float2 uv [[user(locn0)]];
    float2 bare [[user(locn1), flat]];
};

static inline __attribute__((always_inline))
float2 face(thread const float2& P, constant Numbers& _73)
{
    float2 d = (P - _73.fO.xy) / float2(_73.fO.z);
    return float2(dot(d, _73.fA.xy), dot(d, float2(-_73.fA.y, _73.fA.x)));
}

static inline __attribute__((always_inline))
float ownAt(thread const float2& p, thread const float& own, constant Numbers& _73)
{
    float a = 1.0;
    for (int j = 0; j < 3; j++)
    {
        if (_73.other[j].w > 0.0)
        {
            a *= mix(1.0, smoothstep(0.0, 0.100000001490116119384765625, (length(p - _73.other[j].xy) / fast::max(_73.other[j].z, 1.0)) - own), _73.other[j].w);
        }
    }
    return a;
}

static inline __attribute__((always_inline))
float2 before(thread float2& q, constant Numbers& _73)
{
    float2 e = q - _73.fH.xy;
    float g = exp(-powr(dot(e, e) / 0.4000000059604644775390625, 1.60000002384185791015625));
    q -= (_73.stir.xy * g);
    q += ((float2(-e.y, e.x) * _73.stir.z) * g);
    q -= ((e * _73.fH.zw) * g);
    return q;
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float4 lens(thread const float2& q, constant Numbers& _73)
{
    float x = q.x - _73.mB.w;
    float _116;
    if (x > 0.0)
    {
        _116 = _73.fA.w;
    }
    else
    {
        _116 = _73.fA.z;
    }
    float w = _116 * _73.mA.x;
    float t = fast::min(abs(x) / w, 1.0);
    float _139;
    if (x > 0.0)
    {
        _139 = _73.fL.w;
    }
    else
    {
        _139 = _73.fL.z;
    }
    float c = _139 + _73.mB.z;
    float m = powr(fast::max(1.0 - (t * t), 0.0), _73.mA.w);
    return float4(c + ((_73.mA.y - c) * m), c + ((_73.mA.z - c) * m), t, m);
}

static inline __attribute__((always_inline))
float2 warp(thread float2& q, constant Numbers& _73)
{
    float2 _440;
    float2 _514;
    for (int n = 0; n < 2; n++)
    {
        float s = (n == 0) ? (-1.0) : 1.0;
        float k = _73.eyeW[n] / 0.104999996721744537353515625;
        float4 b = _73.fB[n];
        float2 di = (float2(((-s) * 0.026000000536441802978515625) * k, _73.drop[n]) * _73.mood.x) + (float2(s * 0.0040000001899898052215576171875, -0.061999998986721038818359375) * _73.mood.y);
        float2 dm = (float2(((-s) * 0.01200000010430812835693359375) * k, _73.drop[n] * 0.550000011920928955078125) * _73.mood.x) + (float2(0.0, -0.05200000107288360595703125) * _73.mood.y);
        float2 dx = (float2(0.0, -0.0199999995529651641845703125) * _73.mood.x) + (float2(0.0, -0.0199999995529651641845703125) * _73.mood.y);
        float2 mid = mix(b.xy, b.zw, float2(0.449999988079071044921875));
        float2 r = float2(fast::max(k, 0.550000011920928955078125), 1.0);
        float2 a = ((q - b.xy) - di) / r;
        float wd = fast::max(_73.drop[n] / 0.07500000298023223876953125, 1.0);
        wd = mix(1.0, wd, fast::min(_73.mood.x, 1.0));
        float g = exp((-dot(a, a)) / (0.006000000052154064178466796875 * wd));
        q -= (di * g);
        a = ((q - mid) - dm) / r;
        g = exp((-dot(a, a)) / (0.004800000227987766265869140625 * wd)) * 0.800000011920928955078125;
        q -= (dm * g);
        a = ((q - b.zw) - dx) / r;
        q -= (dx * exp((-dot(a, a)) / 0.0054999999701976776123046875));
        if (n == 0)
        {
            _440 = _73.fE.xy;
        }
        else
        {
            _440 = _73.fE.zw;
        }
        float2 c = _440;
        float2 e = q - c;
        g = exp((((-e.x) * e.x) / (((0.00850000046193599700927734375 * k) * k) + 0.001000000047497451305389404296875)) - ((e.y * e.y) / 0.0052000000141561031341552734375));
        q.y += ((e.y * fast::min(_73.mood.z, 2.0)) * g);
        q.x += (((e.x * 0.100000001490116119384765625) * fast::min(_73.mood.z, 1.0)) * g);
        if (_73.mood.w > 0.001000000047497451305389404296875)
        {
            if (n == 0)
            {
                _514 = _73.eyeH.xy;
            }
            else
            {
                _514 = _73.eyeH.zw;
            }
            float2 h = _514;
            e = q - c;
            float t = e.x / (_73.eyeW[n] * 1.2200000286102294921875);
            float v = sqrt(fast::max(1.0 - (t * t), 0.0));
            float yc = mix(-h.x, h.y * 1.0499999523162841796875, _73.mood.w) * v;
            float sh = (yc + (h.x * v)) + (((0.010999999940395355224609375 * smoothstep(0.0, 0.25, _73.mood.w)) * step(0.00200000009499490261077880859375, h.x)) * fast::min(v * 3.0, 1.0));
            if (e.y < yc)
            {
                q.y -= (sh * (1.0 - smoothstep(0.0, fast::max(0.125, (h.x + h.y) * 1.75), yc - e.y)));
            }
        }
    }
    float2 e_1 = q - _73.fN.xy;
    float param = e_1.y - 0.01200000010430812835693359375;
    float g_1 = exp((((-e_1.x) * e_1.x) / 0.0074999998323619365692138671875) - (sq(param) / 0.002199999988079071044921875));
    q.x -= (((e_1.x * 0.36000001430511474609375) * _73.fN.z) * g_1);
    q.y += (((0.00999999977648258209228515625 + (e_1.y * 0.25)) * _73.fN.z) * g_1);
    float param_1 = e_1.y + 0.0500000007450580596923828125;
    q.y += ((0.0199999995529651641845703125 * _73.fN.w) * exp((((-e_1.x) * e_1.x) / 0.0040000001899898052215576171875) - (sq(param_1) / 0.008000000379979610443115234375)));
    float _700;
    float _713;
    for (int n_1 = 0; n_1 < 2; n_1++)
    {
        if (n_1 == 0)
        {
            _700 = -_73.fA.z;
        }
        else
        {
            _700 = _73.fA.w;
        }
        float w = _700;
        if (n_1 == 0)
        {
            _713 = _73.fC.x;
        }
        else
        {
            _713 = _73.fC.y;
        }
        float k_1 = _713;
        float2 e_2 = q - float2(w * mix(1.7999999523162841796875, 2.0499999523162841796875, fast::clamp(k_1 - 1.0, 0.0, 1.0)), 0.014999999664723873138427734375);
        float g_2 = exp((-dot(e_2, e_2)) / (0.0164999999105930328369140625 + (0.0130000002682209014892578125 * fast::clamp(k_1 - 1.0, 0.0, 1.0))));
        q -= (e_2 * fast::clamp((0.36000001430511474609375 * k_1) * g_2, -0.300000011920928955078125, 0.519999980926513671875));
    }
    float x = q.x - (_73.mB.w * exp(((-q.y) * q.y) / 0.02999999932944774627685546875));
    float s_1 = (x > 0.0) ? 1.0 : (-1.0);
    float _786;
    if (s_1 > 0.0)
    {
        _786 = _73.fA.w;
    }
    else
    {
        _786 = _73.fA.z;
    }
    float w_1 = _786;
    float wo = w_1 * _73.mA.x;
    float a_1 = abs(x);
    float2 param_2 = float2(x + _73.mB.w, q.y);
    float4 l = lens(param_2, _73);
    float t2 = l.z * l.z;
    float _822;
    if (s_1 > 0.0)
    {
        _822 = _73.fL.w;
    }
    else
    {
        _822 = _73.fL.z;
    }
    float cs = _822;
    float out1 = fast::max(fast::max(l.x - q.y, q.y - l.y), 0.0);
    float _850;
    if (q.y < l.x)
    {
        _850 = smoothstep(0.0199999995529651641845703125, 0.125, out1);
    }
    else
    {
        _850 = smoothstep(0.02999999932944774627685546875, 0.20999999344348907470703125, out1);
    }
    float gy = 1.0 - _850;
    float _865;
    if (a_1 < wo)
    {
        _865 = mix(a_1, a_1 / _73.mA.x, gy);
    }
    else
    {
        _865 = a_1 + (((w_1 - wo) * (1.0 - smoothstep(wo, wo + 0.23999999463558197021484375, a_1))) * gy);
    }
    float xs = _865;
    float su = mix(_73.fL.x, cs, t2);
    float sl = mix(_73.fL.y, cs, t2);
    float hx = 1.0 - smoothstep(wo, wo * 2.2000000476837158203125, a_1);
    float y = q.y;
    if (q.y < l.x)
    {
        float d = l.x - q.y;
        y = q.y + ((((su - (_73.mB.x * l.w)) - l.x) * (1.0 - smoothstep(0.01200000010430812835693359375, 0.1500000059604644775390625, d))) * hx);
    }
    else
    {
        if (q.y > l.y)
        {
            float d_1 = q.y - l.y;
            float jaw = ((_73.fL.y + _73.mB.y) - _73.mA.z) * (1.0 - smoothstep(0.2199999988079071044921875, 0.560000002384185791015625, a_1));
            float lip = ((sl + (_73.mB.y * l.w)) - l.y) * hx;
            float sh_1 = mix(lip, jaw, smoothstep(0.0, mix(0.23999999463558197021484375, 0.07999999821186065673828125, fast::clamp(_73.mB.y * 20.0, 0.0, 1.0)), d_1));
            y = q.y + (sh_1 * (1.0 - smoothstep(_73.fO.w * 0.800000011920928955078125, _73.fO.w + 0.3400000035762786865234375, d_1)));
        }
        else
        {
            y = mix(su, sl, (q.y - l.x) / fast::max(l.y - l.x, 9.9999997473787516355514526367188e-05));
        }
    }
    return float2(s_1 * xs, y);
}

static inline __attribute__((always_inline))
float seg(thread const float2& p, thread const float2& a, thread const float2& b)
{
    float2 d = b - a;
    return length((p - a) - (d * fast::clamp(dot(p - a, d) / dot(d, d), 0.0, 1.0)));
}

static inline __attribute__((always_inline))
float2 veinAt(thread float2& q, thread const int& n, constant Numbers& _73, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float4 a = _73.fV[n * 2];
    float4 b = _73.fV[(n * 2) + 1];
    float w = 0.013500000350177288055419921875 * (1.0 + (0.3499999940395355224609375 * _73.vein));
    q += ((noiseT.sample(noiseTSmplr, ((q * 1.7000000476837158203125) + float2(float(n) * 0.300000011920928955078125)), level(0.0)).xy - float2(0.5)) * 0.034000001847743988037109375);
    float2 m = mix(a.xy, a.zw, float2(0.5));
    float2 e = a.zw - a.xy;
    float2 p = float2(-e.y, e.x);
    float2 param = q;
    float2 param_1 = a.xy;
    float2 param_2 = m + (p * 0.1599999964237213134765625);
    float2 param_3 = q;
    float2 param_4 = m + (p * 0.1599999964237213134765625);
    float2 param_5 = a.zw;
    float d = fast::min(seg(param, param_1, param_2), seg(param_3, param_4, param_5));
    float2 param_6 = q;
    float2 param_7 = m + (p * 0.1599999964237213134765625);
    float2 param_8 = b.xy;
    float2 param_9 = q;
    float2 param_10 = mix(m + (p * 0.1599999964237213134765625), b.xy, float2(0.60000002384185791015625));
    float2 param_11 = b.zw;
    float d2 = fast::min(seg(param_6, param_7, param_8), seg(param_9, param_10, param_11));
    d = fast::min(d, d2 + 0.0030000000260770320892333984375);
    float r = d / w;
    return float2((exp((-r) * r) * w) * 1.25, exp(((-r) * r) * 0.550000011920928955078125));
}

static inline __attribute__((always_inline))
float relief(thread const float2& q, thread float& fold, thread float& ves, constant Numbers& _73, texture2d<float> noiseT, sampler noiseTSmplr, thread float2& bare)
{
    float h = 0.0;
    fold = 0.0;
    ves = 0.0;
    float2 g0 = mix(_73.fB[0].xy, _73.fB[1].xy, float2(0.5));
    float gap = fast::max(abs(_73.fB[1].x - _73.fB[0].x), 0.0500000007450580596923828125);
    float2 e = (q - g0) - float2(0.0, 0.02999999932944774627685546875);
    float a = _73.mood.x * 0.949999988079071044921875;
    float l = exp(((-e.y) * e.y) / 0.0030000000260770320892333984375);
    for (int n = 0; n < 2; n++)
    {
        float s = (n == 0) ? (-1.0) : 1.0;
        float d = (e.x - (s * ((gap * 0.2700000107288360595703125) + ((e.y * 0.1599999964237213134765625) * (-1.0))))) - 0.0030000000260770320892333984375;
        float f = (exp(((-d) * d) / 7.0000001869630068540573120117188e-05) * l) * a;
        h -= (0.012500000186264514923095703125 * f);
        fold += f;
    }
    h += (((0.00999999977648258209228515625 * exp(((-e.x) * e.x) / (((gap * gap) * 0.0199999995529651641845703125) + 0.00019999999494757503271102905273438))) * l) * a);
    float2 _1371;
    for (int n_1 = 0; n_1 < 2; n_1++)
    {
        if (n_1 == 0)
        {
            _1371 = _73.fB[0].xy;
        }
        else
        {
            _1371 = _73.fB[1].xy;
        }
        float2 c = (_1371 + (float2(0.0, 0.054999999701976776123046875) * _73.mood.x)) - q;
        h += ((0.01200000010430812835693359375 * a) * exp((-dot(c, c)) / 0.00260000000707805156707763671875));
    }
    float2 b = q - float2(mix(g0.x, _73.fN.x, 0.3499999940395355224609375), mix(g0.y, _73.fN.y, 0.4199999868869781494140625));
    float f_1 = exp((((-b.x) * b.x) / 0.0010999999940395355224609375) - ((b.y * b.y) / 0.00069999997504055500030517578125)) * fast::max(_73.fN.w, 0.0);
    h += ((0.00449999980628490447998046875 * sin((b.y * 230.0) + ((b.x * b.x) * 1500.0))) * f_1);
    float2 e_1 = (q - g0) + float2(0.0, 0.104999996721744537353515625);
    float yy = (e_1.y + ((0.550000011920928955078125 * e_1.x) * e_1.x)) + (0.01200000010430812835693359375 * sin(e_1.x * 23.0));
    float f_2 = exp((((-e_1.x) * e_1.x) / 0.0130000002682209014892578125) - ((yy * yy) / 0.001300000003539025783538818359375)) * _73.mood.y;
    h += ((0.0040000001899898052215576171875 * cos(yy * 175.0)) * f_2);
    float _1525;
    float _1628;
    for (int n_2 = 0; n_2 < 2; n_2++)
    {
        float s_1 = (n_2 == 0) ? (-1.0) : 1.0;
        if (n_2 == 0)
        {
            _1525 = _73.fA.z;
        }
        else
        {
            _1525 = _73.fA.w;
        }
        float ww = _1525;
        float k = ww / 0.115000002086162567138671875;
        float px = ((q.x - _73.mB.w) * s_1) / ww;
        float y = q.y;
        float v = fast::clamp((y + 0.16500000655651092529296875) / 0.2150000035762786865234375, 0.0, 1.0);
        float d_1 = (((px * 0.115000002086162567138671875) - ((fast::max(_73.mA.x - 1.0, 0.0) * 0.12999999523162841796875) * v)) - (0.070000000298023223876953125 + (0.085000000894069671630859375 * powr(v, 0.62000000476837158203125)))) * 0.89999997615814208984375;
        float a_1 = _73.fN.w * sin(v * 3.1415998935699462890625);
        float f_3 = exp(((-d_1) * d_1) / 0.00022000000171829015016555786132812) * a_1;
        float param = (d_1 - 0.026000000536441802978515625) / 0.02199999988079071044921875;
        h += (((-0.009499999694526195526123046875) * f_3) + ((0.010999999940395355224609375 * exp(-sq(param))) * a_1));
        fold += (f_3 * 0.60000002384185791015625);
        float2 e_2 = float2((px - 1.7999999523162841796875) * 0.115000002086162567138671875, y - 0.014999999664723873138427734375);
        if (n_2 == 0)
        {
            _1628 = _73.fC.x;
        }
        else
        {
            _1628 = _73.fC.y;
        }
        h += ((_1628 * 0.0460000000894069671630859375) * exp((-dot(e_2, e_2)) / 0.0089999996125698089599609375));
        e_2 = float2((px - 2.75) * 0.115000002086162567138671875, y - 0.085000000894069671630859375);
        h += ((_73.fC.z * 0.0199999995529651641845703125) * exp((((-e_2.x) * e_2.x) / 0.001599999959580600261688232421875) - ((e_2.y * e_2.y) / 0.006000000052154064178466796875)));
        float on = _73.vein * bare[n_2];
        if (on > 0.0)
        {
            float2 param_1 = q;
            int param_2 = n_2;
            float2 _1697 = veinAt(param_1, param_2, _73, noiseT, noiseTSmplr);
            float2 vn = _1697 * on;
            h += vn.x;
            ves = fast::max(ves, vn.y);
        }
    }
    float2 _1731;
    for (int n_3 = 0; n_3 < 2; n_3++)
    {
        if ((_73.rootK.x + _73.rootK.y) > 0.0)
        {
            if (n_3 == 0)
            {
                _1731 = _73.rootAt.xy;
            }
            else
            {
                _1731 = _73.rootAt.zw;
            }
            float2 e_3 = q - _1731;
            float d_2 = length(e_3 * float2(1.0, 1.10000002384185791015625));
            h += ((0.039999999105930328369140625 * _73.rootK.x) * exp(((-d_2) * d_2) / 0.0041999998502433300018310546875));
            d_2 += ((noiseT.sample(noiseTSmplr, ((q * 2.599999904632568359375) + float2(float(n_3) * 0.4000000059604644775390625)), level(0.0)).x - 0.5) * 0.070000000298023223876953125);
            float r = (d_2 - 0.0949999988079071044921875) / 0.03599999845027923583984375;
            h += ((0.0089999996125698089599609375 * _73.rootK.y) * exp((-r) * r));
            fold += (((0.550000011920928955078125 * exp(((-d_2) * d_2) / 0.006000000052154064178466796875)) * _73.rootK.y) + ((0.300000011920928955078125 * _73.rootK.x) * exp(((-d_2) * d_2) / 0.002199999988079071044921875)));
        }
    }
    float dy = (q.y - ((_73.fL.y + _73.mA.z) * 0.5)) - (_73.fO.w * 0.4000000059604644775390625);
    float x = q.x - _73.mB.w;
    float f_4 = exp((((-dy) * dy) / 0.00025000001187436282634735107421875) - ((x * x) / 0.006000000052154064178466796875)) * _73.fC.w;
    h -= (0.008000000379979610443115234375 * f_4);
    fold += (f_4 * 0.4000000059604644775390625);
    float param_3 = (q.y - (_73.fO.w * 0.7799999713897705078125)) - _73.mA.z;
    h += ((0.01400000043213367462158203125 * exp(((-sq(param_3)) / 0.0030000000260770320892333984375) - ((x * x) / 0.004999999888241291046142578125))) * _73.fC.w);
    return h;
}

static inline __attribute__((always_inline))
float holeAt(thread const float2& q, constant Numbers& _73)
{
    float2 param = q;
    float4 l = lens(param, _73);
    float v = fast::min(q.y - l.x, l.y - q.y);
    return smoothstep(-1.2000000476837158203125, 1.2000000476837158203125, v * _73.fO.z) * smoothstep(0.0, 0.006000000052154064178466796875, l.y - l.x);
}

fragment faceFragment_out faceFragment(faceFragment_in in [[stage_in]], constant Numbers& _73 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], sampler noiseTSmplr [[sampler(0)]])
{
    faceFragment_out out = {};
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _73.size;
    float2 b = fast::min(P, _73.size - P) / float2(fast::min(_73.size.x, _73.size.y));
    float2 be = float2(1.0) - exp((-b) / float2(0.0500000007450580596923828125));
    float2 param = P;
    float2 q = face(param, _73);
    float r = length(P - _73.middle) / _73.fO.z;
    float2 param_1 = P;
    float param_2 = r / fast::max(_73.shown, 0.001000000047497451305389404296875);
    float own = ownAt(param_1, param_2, _73);
    if (own <= 0.0)
    {
        discard_fragment();
    }
    float edge = ((be.x * be.y) * (1.0 - smoothstep(0.699999988079071044921875, 1.0, r))) * own;
    out.B = float4(0.0);
    out.A = float4(0.0);
    if (edge <= 0.0)
    {
        return out;
    }
    float2 q0 = q;
    float2 param_3 = q;
    float2 _1988 = before(param_3, _73);
    q = mix(q, _1988, float2(edge));
    float2 param_4 = q;
    float2 _1996 = warp(param_4, _73);
    float2 d = mix(q0, _1996, float2(edge)) - q0;
    float e = 2.0 / _73.fO.z;
    float2 param_5 = q;
    float param_6;
    float param_7;
    float _2013 = relief(param_5, param_6, param_7, _73, noiseT, noiseTSmplr, in.bare);
    float f = param_6;
    float v = param_7;
    float h = _2013;
    float2 param_8 = q + float2(e, 0.0);
    float param_9;
    float param_10;
    float _2026 = relief(param_8, param_9, param_10, _73, noiseT, noiseTSmplr, in.bare);
    float f1 = param_9;
    float v1 = param_10;
    float2 param_11 = q + float2(0.0, e);
    float param_12;
    float param_13;
    float _2038 = relief(param_11, param_12, param_13, _73, noiseT, noiseTSmplr, in.bare);
    f1 = param_12;
    v1 = param_13;
    float2 g = float2(_2026 - h, _2038 - h) / float2(e);
    g /= float2(1.0 + (length(g) * 0.449999988079071044921875));
    g *= edge;
    float2 param_14 = q;
    float4 l = lens(param_14, _73);
    float2 param_15 = q;
    out.A = float4(d * _73.shown, (holeAt(param_15, _73) * edge) * _73.shown, fast::min(q.y - l.x, l.y - q.y));
    out.B = float4(g, f * edge, v * edge) * _73.shown;
    return out;
}
"""

    private val faceFragment = MetalStage(
        text = FACE_FRAGMENT,
        entry = "faceFragment",
        size = 416,
        numbers = mapOf(
            "fO" to MetalNumbers(0, 4),
            "fA" to MetalNumbers(16, 4),
            "fL" to MetalNumbers(32, 4),
            "mA" to MetalNumbers(48, 4),
            "mB" to MetalNumbers(64, 4),
            "fC" to MetalNumbers(80, 4),
            "fN" to MetalNumbers(96, 4),
            "fE" to MetalNumbers(112, 4),
            "fH" to MetalNumbers(128, 4),
            "fB" to MetalNumbers(144, 4, count = 2, stride = 16),
            "fV" to MetalNumbers(176, 4, count = 4, stride = 16),
            "mood" to MetalNumbers(240, 4),
            "stir" to MetalNumbers(256, 4),
            "eyeW" to MetalNumbers(272, 2),
            "drop" to MetalNumbers(280, 2),
            "eyeH" to MetalNumbers(288, 4),
            "other" to MetalNumbers(304, 4, count = 3, stride = 16),
            "size" to MetalNumbers(352, 2),
            "middle" to MetalNumbers(360, 2),
            "vein" to MetalNumbers(368, 1),
            "shown" to MetalNumbers(372, 1),
            "rootAt" to MetalNumbers(384, 4),
            "rootK" to MetalNumbers(400, 2),
        ),
        textures = mapOf("noiseT" to 0),
        samplers = mapOf("noiseT" to 0),
        outputs = 2,
    )

    private const val TEETH_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 jaw;
    float3 turn[3];
    packed_float3 cell;
    int slot;
};

struct teethVertex_out
{
    float3 n [[user(locn0)]];
    float3 m [[user(locn1)]];
    float4 info [[user(locn2)]];
    float4 key [[user(locn3)]];
    float3 amb [[user(locn4)]];
    float3 sun [[user(locn5)]];
    float4 gl_Position [[position]];
};

struct teethVertex_in
{
    float3 a [[attribute(0)]];
    float3 b [[attribute(1)]];
    float4 c [[attribute(2)]];
};

vertex teethVertex_out teethVertex(teethVertex_in in [[stage_in]], constant Numbers& _17 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], sampler lightTSmplr [[sampler(0)]])
{
    teethVertex_out out = {};
    float co = cos(_17.jaw.x);
    float si = sin(_17.jaw.x);
    float3 p = in.a;
    float3 v = in.b;
    p.z -= _17.jaw.y;
    float _45 = p.y;
    float _49 = p.z;
    float _54 = p.z;
    float _58 = p.y;
    float2 _62 = float2((_45 * co) + (_49 * si), (_54 * co) - (_58 * si));
    p.y = _62.x;
    p.z = _62.y;
    float _68 = v.y;
    float _72 = v.z;
    float _77 = v.z;
    float _81 = v.y;
    float2 _85 = float2((_68 * co) + (_72 * si), (_77 * co) - (_81 * si));
    v.y = _85.x;
    v.z = _85.y;
    p.z += (_17.jaw.y - 0.1599999964237213134765625);
    p = ((_17.turn[0] * p.x) + (_17.turn[1] * p.y)) + (_17.turn[2] * p.z);
    v = ((_17.turn[0] * v.x) + (_17.turn[1] * v.y)) + (_17.turn[2] * v.z);
    out.n = float3(v.x, -v.y, v.z);
    out.m = in.a;
    out.info = in.c;
    out.key = float4(lightT.read(uint2(int2(0, _17.slot)), 0).xyz, (lightT.read(uint2(int2(2, _17.slot)), 0).x * 2.0) - 1.0);
    out.amb = lightT.read(uint2(int2(1, _17.slot)), 0).xyz;
    out.sun = fast::normalize(float3(out.key.w * 0.550000011920928955078125, -0.62000000476837158203125, 0.7200000286102294921875));
    out.gl_Position = float4(float2(_17.cell[0], _17.cell[1]) + ((((p.xy * 4.19999980926513671875) / float2(4.19999980926513671875 - p.z)) / float2(0.920000016689300537109375)) * _17.cell[2u]), (-p.z) * 0.60000002384185791015625, 1.0);
    out.gl_Position.z = (out.gl_Position.z + out.gl_Position.w) * 0.5;       // Adjust clip-space for Metal
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val teethVertex = MetalStage(
        text = TEETH_VERTEX,
        entry = "teethVertex",
        size = 80,
        numbers = mapOf(
            "jaw" to MetalNumbers(0, 2),
            "turn" to MetalNumbers(16, 3, count = 3, stride = 16),
            "cell" to MetalNumbers(64, 3),
            "slot" to MetalNumbers(76, 1),
        ),
        textures = mapOf("lightT" to 0),
        samplers = mapOf("lightT" to 0),
        attributes = listOf(MetalAttribute("a", 0, 3), MetalAttribute("b", 1, 3), MetalAttribute("c", 2, 4)),
    )

    private const val TEETH_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct teethFragment_out
{
    float4 o [[color(0)]];
};

struct teethFragment_in
{
    float3 n [[user(locn0)]];
    float3 m [[user(locn1)]];
    float4 info [[user(locn2)]];
    float4 key [[user(locn3), flat]];
    float3 amb [[user(locn4), flat]];
    float3 sun [[user(locn5), flat]];
};

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

fragment teethFragment_out teethFragment(teethFragment_in in [[stage_in]], texture2d<float> noiseT [[texture(0)]], sampler noiseTSmplr [[sampler(0)]])
{
    teethFragment_out out = {};
    bool tooth = in.info.y > 0.5;
    float2 _44;
    if (tooth)
    {
        _44 = float2(((in.info.y * 0.37000000476837158203125) + (in.m.x * 0.550000011920928955078125)) + (in.m.z * 0.4000000059604644775390625), in.m.y * 0.5);
    }
    else
    {
        _44 = float2((in.m.x * 1.2999999523162841796875) + (in.m.z * 0.89999997615814208984375), (in.m.y * 1.60000002384185791015625) + (in.m.z * 0.5));
    }
    float4 nz = noiseT.sample(noiseTSmplr, _44);
    float3 N = fast::normalize(fast::normalize(in.n) + (float3(nz.xy - float2(0.5), 0.0) * (tooth ? 0.070000000298023223876953125 : 0.14000000059604644775390625)));
    N.z = fast::max(N.z, 0.0199999995529651641845703125);
    N = fast::normalize(N);
    float3 param = in.key.xyz;
    float3 K = mix(float3(lum(param)), in.key.xyz, float3(0.4000000059604644775390625));
    float3 param_1 = in.amb;
    float3 am = (mix(float3(lum(param_1)), in.amb, float3(0.4000000059604644775390625)) * 1.10000002384185791015625) + (K * 0.14000000059604644775390625);
    float nl = dot(N, in.sun);
    float occ = in.info.x * mix(1.0, 0.3499999940395355224609375, in.info.w);
    float3 c;
    if (tooth)
    {
        float v = in.info.z;
        float3 base = mix(float3(0.89999997615814208984375, 0.7400000095367431640625, 0.519999980926513671875), float3(1.0, 0.949999988079071044921875, 0.85000002384185791015625), float3(smoothstep(0.0, 0.4199999868869781494140625, v)));
        float3 w = float3(0.5, 0.4199999868869781494140625, 0.3400000035762786865234375);
        float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
        c = (base * (((K * d) * 0.949999988079071044921875) + am)) * powr(float3(occ), float3(0.75, 1.019999980926513671875, 1.12000000476837158203125));
    }
    else
    {
        float3 w_1 = float3(0.62000000476837158203125, 0.23999999463558197021484375, 0.2599999904632568359375);
        float3 d_1 = fast::max((float3(nl) + w_1) / (float3(1.0) + w_1), float3(0.0));
        c = (mix(float3(0.550000011920928955078125, 0.119999997317790985107421875, 0.119999997317790985107421875), float3(0.800000011920928955078125, 0.2800000011920928955078125, 0.2700000107288360595703125), float3(nz.z)) * (((K * d_1) * 0.89999997615814208984375) + (am * 0.800000011920928955078125))) * powr(float3(occ), float3(0.800000011920928955078125, 1.10000002384185791015625, 1.059999942779541015625));
    }
    float3 H = fast::normalize(in.sun + float3(0.0, 0.0, 1.0));
    float nh = fast::max(dot(N, H), 0.0);
    c += ((K * ((powr(nh, 160.0) * 0.89999997615814208984375) + (powr(nh, 24.0) * 0.100000001490116119384765625))) * smoothstep(0.1500000059604644775390625, 0.75, occ));
    if (!tooth)
    {
        c *= mix(0.02500000037252902984619140625, 1.0, smoothstep(-0.02999999932944774627685546875, 0.20000000298023223876953125, in.m.z));
    }
    out.o = float4(sqrt(c), 1.0);
    return out;
}
"""

    private val teethFragment = MetalStage(
        text = TEETH_FRAGMENT,
        entry = "teethFragment",
        textures = mapOf("noiseT" to 0),
        samplers = mapOf("noiseT" to 0),
    )

    private const val SHADE_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    char _m1_pad[8];
    packed_float3 lamp;
    float S;
};

struct shadeVertex_out
{
    float2 q [[user(locn0)]];
    float2 k [[user(locn1)]];
    float4 gl_Position [[position]];
};

struct shadeVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
};

vertex shadeVertex_out shadeVertex(shadeVertex_in in [[stage_in]], constant Numbers& _48 [[buffer(0)]], uint gl_VertexID [[vertex_id]])
{
    shadeVertex_out out = {};
    out.q = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    float h = fast::clamp(in.a.z - 0.119999997317790985107421875, 0.02999999932944774627685546875, 0.550000011920928955078125);
    float2 p = (in.a.xy - ((((float2(_48.lamp[0], _48.lamp[1]) / float2(_48.lamp[2u])) * h) * _48.S) * 0.800000011920928955078125)) + (((in.b.xy * out.q.x) + (in.b.zw * out.q.y)) * 1.14999997615814208984375);
    out.k = float2(((in.a.w * 0.550000011920928955078125) * smoothstep(-0.4000000059604644775390625, 0.100000001490116119384765625, in.a.z)) / (1.0 + (h * 1.2000000476837158203125)), in.a.w);
    out.gl_Position = float4(((p.x / _48.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _48.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val shadeVertex = MetalStage(
        text = SHADE_VERTEX,
        entry = "shadeVertex",
        size = 32,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "lamp" to MetalNumbers(16, 3),
            "S" to MetalNumbers(28, 1),
        ),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 4), MetalAttribute("d", 3, 4)),
    )

    private const val SHADE_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct shadeFragment_out
{
    float4 o [[color(0)]];
};

struct shadeFragment_in
{
    float2 q [[user(locn0)]];
    float2 k [[user(locn1), flat]];
};

fragment shadeFragment_out shadeFragment(shadeFragment_in in [[stage_in]])
{
    shadeFragment_out out = {};
    float r = dot(in.q, in.q);
    float g = fast::max(exp((-r) * 3.2000000476837158203125) - 0.041000001132488250732421875, 0.0);
    out.o = float4(g * in.k.y, 0.0, 0.0, g * in.k.x);
    return out;
}
"""

    private val shadeFragment = MetalStage(
        text = SHADE_FRAGMENT,
        entry = "shadeFragment",
    )

    private const val SMOKE_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

// Implementation of the GLSL mod() function, which is slightly different than Metal fmod()
template<typename Tx, typename Ty>
inline Tx mod(Tx x, Ty y)
{
    return x - y * floor(x / y);
}

struct Numbers
{
    float2 size;
    float4 fire;
    float4 blush;
    float S;
    float rough;
    int slot;
};

struct smokeVertex_out
{
    float2 u0 [[user(locn0)]];
    float2 u1 [[user(locn1)]];
    float2 un [[user(locn2)]];
    float2 suv [[user(locn3)]];
    float z [[user(locn4)]];
    float mixA [[user(locn5)]];
    float al [[user(locn6)]];
    float heat [[user(locn7)]];
    float erode [[user(locn8)]];
    float lod [[user(locn9)]];
    float3 alb [[user(locn10)]];
    float3 key [[user(locn11)]];
    float3 kdir [[user(locn12)]];
    float3 amb [[user(locn13)]];
    float3 back [[user(locn14)]];
    float3 hot [[user(locn15)]];
    float3 hdir [[user(locn16)]];
    float3 red [[user(locn17)]];
    float3 rdir [[user(locn18)]];
    float4 gl_Position [[position]];
};

struct smokeVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
    float4 c [[attribute(2)]];
    float4 d [[attribute(3)]];
};

static inline __attribute__((always_inline))
float3 turn(thread const float3& L, thread const float2& u, thread const float2& v)
{
    return float3(dot(L.xy, u), dot(L.xy, v), L.z);
}

vertex smokeVertex_out smokeVertex(smokeVertex_in in [[stage_in]], constant Numbers& _77 [[buffer(0)]], texture2d<float> env [[texture(0)]], texture2d<float> lightT [[texture(1)]], sampler envSmplr [[sampler(0)]], sampler lightTSmplr [[sampler(1)]], uint gl_VertexID [[vertex_id]])
{
    smokeVertex_out out = {};
    float2 q = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    float2 p = (in.a.xy + (in.b.xy * q.x)) + (in.b.zw * q.y);
    out.suv = float2(p.x / _77.size.x, 1.0 - (p.y / _77.size.y));
    out.gl_Position = float4((out.suv * 2.0) - float2(1.0), 0.0, 1.0);
    out.z = in.a.z;
    float f = fast::clamp(in.c.x, 0.0, 1.0) * 14.99899959564208984375;
    float i = floor(f);
    float s = in.c.y * 16.0;
    out.mixA = f - i;
    float2 e = (q * 0.5) + float2(0.5);
    float n0 = s + i;
    float n1 = n0 + 1.0;
    out.u0 = (float2(mod(n0, 8.0), floor(n0 / 8.0)) + e) * 0.125;
    out.u1 = (float2(mod(n1, 8.0), floor(n1 / 8.0)) + e) * 0.125;
    out.un = (q * 0.17000000178813934326171875) + float2(in.d.y, in.d.y * 0.37000000476837158203125);
    out.lod = log2((43.520000457763671875 * _77.rough) / fast::max(fast::min(length(in.b.xy), length(in.b.zw)), 1.0));
    out.al = in.a.w;
    out.heat = in.c.w;
    out.erode = in.d.z;
    out.alb = float3(in.d.x);
    float2 u = fast::normalize(in.b.xy);
    float2 v = fast::normalize(in.b.zw);
    float4 lampK = float4(lightT.read(uint2(int2(0, _77.slot)), 0).xyz, (lightT.read(uint2(int2(2, _77.slot)), 0).x * 2.0) - 1.0);
    out.key = (mix(float3(dot(lampK.xyz, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375))), lampK.xyz, float3(0.60000002384185791015625)) * in.c.z) * 1.4500000476837158203125;
    float3 param = fast::normalize(float3(lampK.w * 0.75, -0.62000000476837158203125, 0.550000011920928955078125));
    float2 param_1 = u;
    float2 param_2 = v;
    out.kdir = turn(param, param_1, param_2);
    float2 cu = float2(in.a.x / _77.size.x, 1.0 - (in.a.y / _77.size.y));
    float3 m = env.sample(envSmplr, float2(0.5, 0.62000000476837158203125), level(7.0)).xyz;
    float3 n = env.sample(envSmplr, fast::clamp(cu, float2(0.02999999932944774627685546875), float2(0.9700000286102294921875)), level(4.5)).xyz;
    out.amb = (m * m) * (0.550000011920928955078125 + (0.449999988079071044921875 * in.c.z));
    out.back = n * n;
    float3 F = float3(_77.fire.xy - in.a.xy, (_77.fire.z - in.a.z) * _77.S) / float3(_77.S);
    float l = length(F);
    float3 param_3 = F / float3(fast::max(l, 0.00999999977648258209228515625));
    float2 param_4 = u;
    float2 param_5 = v;
    out.hdir = turn(param_3, param_4, param_5);
    out.hot = (float3(1.0, 0.36000001430511474609375, 0.07999999821186065673828125) * _77.fire.w) / float3(0.0599999986588954925537109375 + (l * l));
    float3 R = float3(_77.blush.xy - in.a.xy, (_77.blush.z - in.a.z) * _77.S) / float3(_77.S);
    l = length(R);
    float3 param_6 = R / float3(fast::max(l, 0.00999999977648258209228515625));
    float2 param_7 = u;
    float2 param_8 = v;
    out.rdir = turn(param_6, param_7, param_8);
    out.red = (float3(1.0, 0.100000001490116119384765625, 0.0500000007450580596923828125) * _77.blush.w) / float3(0.119999997317790985107421875 + (l * l));
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val smokeVertex = MetalStage(
        text = SMOKE_VERTEX,
        entry = "smokeVertex",
        size = 64,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "fire" to MetalNumbers(16, 4),
            "blush" to MetalNumbers(32, 4),
            "S" to MetalNumbers(48, 1),
            "rough" to MetalNumbers(52, 1),
            "slot" to MetalNumbers(56, 1),
        ),
        textures = mapOf("env" to 0, "lightT" to 1),
        samplers = mapOf("env" to 0, "lightT" to 1),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 4), MetalAttribute("d", 3, 4)),
    )

    private const val SMOKE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct smokeFragment_out
{
    float4 o [[color(0)]];
};

struct smokeFragment_in
{
    float2 u0 [[user(locn0)]];
    float2 u1 [[user(locn1)]];
    float2 un [[user(locn2)]];
    float2 suv [[user(locn3)]];
    float z [[user(locn4)]];
    float mixA [[user(locn5), flat]];
    float al [[user(locn6), flat]];
    float heat [[user(locn7), flat]];
    float erode [[user(locn8), flat]];
    float lod [[user(locn9), flat]];
    float3 alb [[user(locn10), flat]];
    float3 key [[user(locn11), flat]];
    float3 kdir [[user(locn12), flat]];
    float3 amb [[user(locn13), flat]];
    float3 back [[user(locn14), flat]];
    float3 hot [[user(locn15), flat]];
    float3 hdir [[user(locn16), flat]];
    float3 red [[user(locn17), flat]];
    float3 rdir [[user(locn18), flat]];
};

static inline __attribute__((always_inline))
float six(thread const float4& A, thread const float4& B, thread const float3& L)
{
    float3 k = L * L;
    float _35;
    if (L.x > 0.0)
    {
        _35 = A.x;
    }
    else
    {
        _35 = A.y;
    }
    float _51;
    if (L.y > 0.0)
    {
        _51 = A.z;
    }
    else
    {
        _51 = A.w;
    }
    float _69;
    if (L.z > 0.0)
    {
        _69 = B.x;
    }
    else
    {
        _69 = B.y;
    }
    return ((k.x * _35) + (k.y * _51)) + (k.z * _69);
}

static inline __attribute__((always_inline))
float3 blackbody(thread const float& t)
{
    return ((((float3(1.0, 0.20000000298023223876953125, 0.017999999225139617919921875) * t) * t) * 1.14999997615814208984375) + ((float3(1.0, 0.5, 0.0900000035762786865234375) * powr(t, 5.0)) * 1.14999997615814208984375)) + ((float3(1.0, 0.800000011920928955078125, 0.4000000059604644775390625) * powr(t, 12.0)) * 0.699999988079071044921875);
}

fragment smokeFragment_out smokeFragment(smokeFragment_in in [[stage_in]], texture2d<float> puffA [[texture(0)]], texture2d<float> puffB [[texture(1)]], texture2d<float> noiseT [[texture(2)]], texture2d<float> geo [[texture(3)]], sampler puffASmplr [[sampler(0)]], sampler puffBSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], sampler geoSmplr [[sampler(3)]])
{
    smokeFragment_out out = {};
    float4 A0 = puffA.sample(puffASmplr, in.u0);
    float4 A1 = puffA.sample(puffASmplr, in.u1);
    float4 B0 = puffB.sample(puffBSmplr, in.u0);
    float4 B1 = puffB.sample(puffBSmplr, in.u1);
    float4 A = mix(A0, A1, float4(in.mixA));
    float4 B = mix(B0, B1, float4(in.mixA));
    if (B.z < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float n = (noiseT.sample(noiseTSmplr, in.un, level(fast::max(in.lod, 0.0))).x * 0.60000002384185791015625) + (noiseT.sample(noiseTSmplr, (in.un * 2.7000000476837158203125), level(fast::max(in.lod + 1.42999994754791259765625, 0.0))).y * 0.4000000059604644775390625);
    float k = smoothstep(0.0, 0.550000011920928955078125 + (0.75 * in.erode), ((B.z * (1.0 + in.erode)) + (((n - 1.0) * in.erode) * 1.4500000476837158203125)) + 0.0199999995529651641845703125);
    k *= in.al;
    float4 g = geo.sample(geoSmplr, in.suv, level(0.0));
    k *= mix(1.0, smoothstep(-0.10999999940395355224609375, 0.070000000298023223876953125, in.z - g.z), smoothstep(0.300000011920928955078125, 1.2999999523162841796875, g.w));
    float4 param = A;
    float4 param_1 = B;
    float3 param_2 = in.kdir;
    float4 param_3 = A;
    float4 param_4 = B;
    float3 param_5 = in.hdir;
    float4 param_6 = A;
    float4 param_7 = B;
    float3 param_8 = in.rdir;
    float3 c = in.alb * ((((((in.key * six(param, param_1, param_2)) * 1.25) + ((in.amb * ((((A.x + A.y) + (A.z * 2.0)) + (A.w * 0.60000002384185791015625)) + (B.x * 1.39999997615814208984375))) * 0.17000000178813934326171875)) + ((in.back * B.y) * 0.550000011920928955078125)) + (in.hot * six(param_3, param_4, param_5))) + (in.red * six(param_6, param_7, param_8)));
    if (in.heat > 0.0)
    {
        float t = fast::clamp((((B.w / fast::max(B.z, 0.0199999995529651641845703125)) - 0.119999997317790985107421875) + ((n - 0.5) * 0.5)) * in.heat, 0.0, 1.2999999523162841796875);
        float param_9 = t;
        c = (c * (1.0 - (0.85000002384185791015625 * fast::min(in.heat, 1.0)))) + ((blackbody(param_9) * B.z) * 1.35000002384185791015625);
    }
    out.o = float4(c, B.z) * k;
    return out;
}
"""

    private val smokeFragment = MetalStage(
        text = SMOKE_FRAGMENT,
        entry = "smokeFragment",
        textures = mapOf("puffA" to 0, "puffB" to 1, "noiseT" to 2, "geo" to 3),
        samplers = mapOf("puffA" to 0, "puffB" to 1, "noiseT" to 2, "geo" to 3),
    )

    private const val RING_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct ringVertex_out
{
    float2 X [[user(locn0)]];
    float4 form [[user(locn1)]];
    float4 lampK [[user(locn2)]];
    float3 amb [[user(locn3)]];
    float2 fade [[user(locn4)]];
    float4 gl_Position [[position]];
};

struct ringVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
    float4 c [[attribute(2)]];
};

vertex ringVertex_out ringVertex(ringVertex_in in [[stage_in]], constant Numbers& _116 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], uint gl_VertexID [[vertex_id]])
{
    ringVertex_out out = {};
    float2 z = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    out.form = in.b;
    out.fade = in.c.xy;
    out.X = z * (in.b.x + (in.b.y * 2.099999904632568359375));
    float2 p = in.a.xy + (out.X * in.a.z);
    int slot = int(in.a.w + 0.5);
    out.lampK = float4(lightT.read(uint2(int2(0, slot)), 0).xyz, (lightT.read(uint2(int2(2, slot)), 0).x * 2.0) - 1.0);
    out.amb = env.sample(envSmplr, float2(0.5, 0.62000000476837158203125), level(7.0)).xyz;
    out.amb *= out.amb;
    out.gl_Position = float4(((p.x / _116.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _116.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val ringVertex = MetalStage(
        text = RING_VERTEX,
        entry = "ringVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 4)),
    )

    private const val RING_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct ringFragment_out
{
    float4 o [[color(0)]];
};

struct ringFragment_in
{
    float2 X [[user(locn0)]];
    float4 form [[user(locn1), flat]];
    float4 lampK [[user(locn2), flat]];
    float3 amb [[user(locn3), flat]];
    float2 fade [[user(locn4), flat]];
};

static inline __attribute__((always_inline))
float dens(thread const float3& v, thread const float& c, thread const float& s, thread float4& form, texture2d<float> noiseT, sampler noiseTSmplr, thread float2& fade)
{
    float3 p = float3(v.x, (v.y * c) - (v.z * s), (v.y * s) + (v.z * c));
    float a = precise::atan2(p.y, p.x + 9.9999997473787516355514526367188e-06);
    float l = length(p.xy) - (form.x * ((1.0 + (0.0500000007450580596923828125 * sin((a * 3.0) + (form.w * 0.60000002384185791015625)))) + (0.02999999932944774627685546875 * sin((a * 5.0) - form.w))));
    float r = length(float2(l, p.z));
    if (r > (form.y * 2.0))
    {
        return 0.0;
    }
    float b = precise::atan2(p.z, l + 9.9999997473787516355514526367188e-06) - form.w;
    float n = (noiseT.sample(noiseTSmplr, float2(a * 0.47746479511260986328125, (b * 0.15915490686893463134765625) + (a * 0.15915490686893463134765625)), level(0.0)).x * 0.62000000476837158203125) + (noiseT.sample(noiseTSmplr, float2((a * 1.11408460140228271484375) + 0.300000011920928955078125, b * 0.31830990314483642578125), level(0.0)).y * 0.37999999523162841796875);
    return smoothstep(0.0, 0.449999988079071044921875, ((1.0 - (r / form.y)) + ((n - 0.5) * (1.10000002384185791015625 + fade.y))) - (fade.y * 0.300000011920928955078125));
}

fragment ringFragment_out ringFragment(ringFragment_in in [[stage_in]], texture2d<float> noiseT [[texture(0)]], sampler noiseTSmplr [[sampler(0)]])
{
    ringFragment_out out = {};
    float c = cos(in.form.z);
    float s = sin(in.form.z);
    float3 L = fast::normalize(float3(in.lampK.w * 0.75, -0.62000000476837158203125, 0.550000011920928955078125));
    float h = (in.form.x * abs(s)) + (in.form.y * 1.7999999523162841796875);
    float dz = (2.0 * h) / 26.0;
    float T = 1.0;
    float lit = 0.0;
    float up = 0.0;
    float k = 30.0 / (0.0500000007450580596923828125 + in.form.y);
    for (int i = 0; i < 26; i++)
    {
        float3 p = float3(in.X, h - (dz * (float(i) + 0.5)));
        float3 param = p;
        float param_1 = c;
        float param_2 = s;
        float d = dens(param, param_1, param_2, in.form, noiseT, noiseTSmplr, in.fade);
        if (d < 0.00999999977648258209228515625)
        {
            continue;
        }
        float q = (dz * k) * 0.04500000178813934326171875;
        float tr = exp(((-d) * q) * 2.2000000476837158203125);
        float od = 0.0;
        for (int j = 1; j < 4; j++)
        {
            float3 param_3 = p + (((L * in.form.y) * 0.4199999868869781494140625) * float(j));
            float param_4 = c;
            float param_5 = s;
            od += dens(param_3, param_4, param_5, in.form, noiseT, noiseTSmplr, in.fade);
        }
        float g = T * (1.0 - tr);
        lit += (g * ((0.699999988079071044921875 * exp((-od) * 0.85000002384185791015625)) + (0.300000011920928955078125 * exp((-od) * 0.180000007152557373046875))));
        up += (g * (0.60000002384185791015625 - (0.4000000059604644775390625 * fast::clamp(p.y / in.form.x, -1.0, 1.0))));
        T *= tr;
    }
    out.o = float4((((in.lampK.xyz * lit) * 1.35000002384185791015625) + ((in.amb * up) * 0.89999997615814208984375)) * 0.920000016689300537109375, 1.0 - T) * in.fade.x;
    return out;
}
"""

    private val ringFragment = MetalStage(
        text = RING_FRAGMENT,
        entry = "ringFragment",
        textures = mapOf("noiseT" to 0),
        samplers = mapOf("noiseT" to 0),
    )

    private const val HORN_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float3 ax[3];
    float3 root;
    float2 form;
    float2 size;
    float S;
    int slot;
};

struct hornVertex_out
{
    float3 n [[user(locn0)]];
    float3 w [[user(locn1)]];
    float3 l [[user(locn2)]];
    float3 t [[user(locn3)]];
    float4 suv [[user(locn4)]];
    float3 key [[user(locn5)]];
    float3 sun [[user(locn6)]];
    float3 amb [[user(locn7)]];
    float4 gl_Position [[position]];
};

struct hornVertex_in
{
    float3 a [[attribute(0)]];
    float3 b [[attribute(1)]];
    float3 c [[attribute(2)]];
};

vertex hornVertex_out hornVertex(hornVertex_in in [[stage_in]], constant Numbers& _20 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], sampler lightTSmplr [[sampler(0)]])
{
    hornVertex_out out = {};
    float3 p = in.a * _20.form.x;
    p.x *= _20.form.y;
    float3 m = in.b;
    m.x *= _20.form.y;
    float3 d = ((_20.ax[0] * p.x) + (_20.ax[1] * p.y)) + (_20.ax[2] * p.z);
    out.l = in.a;
    out.n = ((_20.ax[0] * m.x) + (_20.ax[1] * m.y)) + (_20.ax[2] * m.z);
    out.t = in.c;
    out.w = float3(_20.root.xy / float2(_20.S), _20.root.z) + d;
    float k = 1.0 / fast::max(1.0 - (d.z / 2.599999904632568359375), 0.4000000059604644775390625);
    float2 q = _20.root.xy + ((d.xy * _20.S) * k);
    float2 _133 = q / float2(_20.S);
    out.w.x = _133.x;
    out.w.y = _133.y;
    out.suv = float4(q.x / _20.size.x, 1.0 - (q.y / _20.size.y), 0.0, 0.0);
    out.key = lightT.read(uint2(int2(0, _20.slot)), 0).xyz;
    out.amb = lightT.read(uint2(int2(1, _20.slot)), 0).xyz;
    out.sun = fast::normalize(float3(((lightT.read(uint2(int2(2, _20.slot)), 0).x * 2.0) - 1.0) * 0.75, -0.62000000476837158203125, 0.60000002384185791015625));
    out.gl_Position = float4((out.suv.xy * 2.0) - float2(1.0), fast::clamp((-out.w.z) * 0.4000000059604644775390625, -0.980000019073486328125, 0.980000019073486328125), 1.0);
    out.gl_Position.z = (out.gl_Position.z + out.gl_Position.w) * 0.5;       // Adjust clip-space for Metal
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val hornVertex = MetalStage(
        text = HORN_VERTEX,
        entry = "hornVertex",
        size = 96,
        numbers = mapOf(
            "ax" to MetalNumbers(0, 3, count = 3, stride = 16),
            "root" to MetalNumbers(48, 3),
            "form" to MetalNumbers(64, 2),
            "size" to MetalNumbers(72, 2),
            "S" to MetalNumbers(80, 1),
            "slot" to MetalNumbers(84, 1),
        ),
        textures = mapOf("lightT" to 0),
        samplers = mapOf("lightT" to 0),
        attributes = listOf(MetalAttribute("a", 0, 3), MetalAttribute("b", 1, 3), MetalAttribute("c", 2, 3)),
    )

    private const val HORN_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float4 fire;
    float4 heat;
    float2 life;
};

struct hornFragment_out
{
    float4 o [[color(0)]];
};

struct hornFragment_in
{
    float3 n [[user(locn0)]];
    float3 w [[user(locn1)]];
    float3 l [[user(locn2)]];
    float3 t [[user(locn3)]];
    float4 suv [[user(locn4)]];
    float3 key [[user(locn5), flat]];
    float3 sun [[user(locn6), flat]];
    float3 amb [[user(locn7), flat]];
};

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float3 hot(thread const float& t)
{
    return ((((float3(1.0, 0.085000000894069671630859375, 0.008000000379979610443115234375) * smoothstep(0.0500000007450580596923828125, 0.550000011920928955078125, t)) * t) * 1.5) + ((float3(1.0, 0.4199999868869781494140625, 0.0599999986588954925537109375) * powr(fast::max(t - 0.37999999523162841796875, 0.0), 1.60000002384185791015625)) * 2.599999904632568359375)) + ((float3(1.0, 0.85000002384185791015625, 0.5) * powr(fast::max(t - 0.85000002384185791015625, 0.0), 2.0)) * 3.0);
}

fragment hornFragment_out hornFragment(hornFragment_in in [[stage_in]], constant Numbers& _418 [[buffer(0)]], texture2d<float> colorT [[texture(0)]], texture2d<float> reliefT [[texture(1)]], texture2d<float> noiseT [[texture(2)]], texture2d<float> geo [[texture(3)]], texture2d<float> env [[texture(4)]], texture2d<float> cam [[texture(5)]], sampler colorTSmplr [[sampler(0)]], sampler reliefTSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], sampler geoSmplr [[sampler(3)]], sampler envSmplr [[sampler(4)]], sampler camSmplr [[sampler(5)]])
{
    hornFragment_out out = {};
    float4 C = colorT.sample(colorTSmplr, in.t.xy);
    float4 R = reliefT.sample(reliefTSmplr, in.t.xy);
    float3 N = fast::normalize(in.n);
    float3 dx = dfdx(in.w);
    float3 dy = dfdy(in.w);
    float2 ux = dfdx(in.t.xy);
    float2 uy = dfdy(in.t.xy);
    float3 q1 = cross(dy, N);
    float3 q0 = cross(N, dx);
    float3 T = (q1 * ux.x) + (q0 * uy.x);
    float3 B = (q1 * ux.y) + (q0 * uy.y);
    float iv = rsqrt(fast::max(fast::max(dot(T, T), dot(B, B)), 9.9999996826552253889678874634872e-21));
    float2 b = ((R.xy * 2.0) - float2(1.0)) * 1.25;
    N = fast::normalize((((T * iv) * b.x) + ((B * iv) * b.y)) + (N * sqrt(fast::max(1.0 - dot(b, b), 0.039999999105930328369140625))));
    if (N.z < 0.0199999995529651641845703125)
    {
        N.z = 0.0199999995529651641845703125;
        N = fast::normalize(N);
    }
    float ao = mix(1.0, C.w, 0.89999997615814208984375);
    float u = in.t.z;
    float rough = fast::clamp(R.z * 0.85000002384185791015625, 0.1599999964237213134765625, 1.0);
    float3 param = C.xyz;
    float3 base = (lin(param) * float3(1.5499999523162841796875, 1.37999999523162841796875, 1.25)) + float3(0.01200000010430812835693359375, 0.0089999996125698089599609375, 0.007000000216066837310791015625);
    float3 K = in.key * 1.25;
    base = mix(base * float3(1.5, 1.0499999523162841796875, 0.85000002384185791015625), base, float3(smoothstep(0.0, 0.3499999940395355224609375, u)));
    float3 sky = env.sample(envSmplr, float2(0.5, 0.800000011920928955078125), level(5.0)).xyz;
    float3 low = env.sample(envSmplr, float2(0.5, 0.20000000298023223876953125), level(5.0)).xyz;
    sky *= sky;
    low *= low;
    float nl = fast::max(dot(N, in.sun), 0.0);
    float3 V = float3(0.0, 0.0, 1.0);
    float3 H = fast::normalize(in.sun + V);
    float3 r = reflect(-V, N);
    float nv = N.z;
    float F = 0.04500000178813934326171875 + (0.954999983310699462890625 * powr(1.0 - nv, 5.0));
    float3 c = base * ((K * nl) + (((mix(low, sky, float3(0.5 - (0.5 * N.y))) * 1.10000002384185791015625) + (in.amb * 0.3499999940395355224609375)) * ao));
    float g = rough * rough;
    float nh = fast::max(dot(N, H), 0.0);
    float dd = ((nh * nh) * ((g * g) - 1.0)) + 1.0;
    c += (((((K * nl) * fast::min(((g * g) / (dd * dd)) * 0.25, 6.0)) * (0.04500000178813934326171875 + (0.20000000298023223876953125 * powr(1.0 - fast::max(dot(H, V), 0.0), 5.0)))) * ao) * 1.60000002384185791015625);
    float3 e = env.sample(envSmplr, fast::clamp(in.suv.xy + (r.xy * float2(0.300000011920928955078125, -0.300000011920928955078125)), float2(0.0199999995529651641845703125), float2(0.980000019073486328125)), level(2.0 + (rough * 4.0))).xyz;
    c += (((((e * e) * (F + 0.02999999932944774627685546875)) * (1.35000002384185791015625 - rough)) * 1.5) * ao);
    if (_418.fire.w > 0.0)
    {
        float3 L = float3(_418.fire.xy - in.w.xy, _418.fire.z - in.w.z);
        float l2 = dot(L, L);
        c += ((((((((base * 1.60000002384185791015625) + float3(0.02999999932944774627685546875)) * float3(1.0, 0.4199999868869781494140625, 0.12999999523162841796875)) * _418.fire.w) * ((fast::max(dot(N, L / float3(sqrt(l2))), 0.0) * 1.2000000476837158203125) + 0.119999997317790985107421875)) / float3(0.119999997317790985107421875 + l2)) * 2.2000000476837158203125) * ao);
    }
    c += ((((base * float3(1.0, 0.100000001490116119384765625, 0.0500000007450580596923828125)) * _418.heat.w) * exp((-u) * 5.0)) * 1.2000000476837158203125);
    float nz = noiseT.sample(noiseTSmplr, (((in.l.xy * 1.5) + (in.l.zx * 0.800000011920928955078125)) + float2(_418.life.y, _418.heat.z * 0.0500000007450580596923828125)), level(1.0)).x;
    float param_1 = 0.85000002384185791015625;
    float param_2 = 0.2800000011920928955078125;
    float param_3 = C.w;
    float crack = stepDown(param_1, param_2, param_3);
    float front = 1.0 - smoothstep(-0.1599999964237213134765625, 0.100000001490116119384765625, (u - _418.heat.x) + ((nz - 0.5) * 0.2199999988079071044921875));
    float vein = 1.0 - abs((noiseT.sample(noiseTSmplr, ((float2(in.l.x + (in.l.z * 1.10000002384185791015625), in.l.y - (in.l.z * 0.699999988079071044921875)) * 2.099999904632568359375) + float2(_418.life.y)), level(1.0)).z * 2.0) - 1.0);
    vein = smoothstep(0.7599999904632568359375, 0.980000019073486328125, vein);
    float param_4 = 0.75;
    float param_5 = 0.3499999940395355224609375;
    float param_6 = rough + (0.20000000298023223876953125 * nz);
    crack = fast::max(crack, (vein * 0.85000002384185791015625) * stepDown(param_4, param_5, param_6));
    float slope = 1.0 - fast::clamp(length(b) * 1.2999999523162841796875, 0.0, 1.0);
    float tip = smoothstep(0.519999980926513671875, 1.019999980926513671875, u);
    float pulse = 0.920000016689300537109375 + (0.07999999821186065673828125 * sin((_418.heat.z * 19.0) - (u * 11.0)));
    float body = (0.1500000059604644775390625 + (0.23999999463558197021484375 * nz)) * mix(0.699999988079071044921875, 1.0, slope);
    float param_7 = 0.300000011920928955078125;
    float param_8 = 0.0;
    float param_9 = u;
    float h = ((_418.heat.y * front) * pulse) * (((body + ((0.949999988079071044921875 * crack) * (0.550000011920928955078125 + (0.60000002384185791015625 * nz)))) + ((0.949999988079071044921875 * tip) * tip)) + (0.100000001490116119384765625 * stepDown(param_7, param_8, param_9)));
    if (h > 0.0)
    {
        float param_10 = h;
        c = (c * mix(1.0, 0.550000011920928955078125, fast::min(_418.heat.y * front, 1.0))) + hot(param_10);
    }
    float fog = 1.0;
    float4 G = geo.sample(geoSmplr, in.suv.xy, level(0.0));
    float rag = (noiseT.sample(noiseTSmplr, (in.w.xy * 2.2000000476837158203125), level(1.0)).y - 0.5) * 0.070000000298023223876953125;
    fog = mix(1.0, smoothstep(-0.0350000001490116119384765625, 0.0199999995529651641845703125, (in.w.z - G.z) + rag), smoothstep(0.300000011920928955078125, 1.2000000476837158203125, G.w));
    float3 w3 = float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375);
    float2 px = float2(1.0) / _418.size;
    float l1 = dot(cam.sample(camSmplr, in.suv.xy, level(0.0)).xyz, w3);
    float l0 = 0.0;
    for (int i = -3; i <= 3; i++)
    {
        l0 += dot(cam.sample(camSmplr, (in.suv.xy + float2((float(i) * px.x) * 4.0, 0.0)), level(0.0)).xyz, w3);
    }
    l0 /= 7.0;
    float strand = fast::clamp((((l1 - l0) / (l0 + 0.039999999105930328369140625)) * 5.0) + ((noiseT.sample(noiseTSmplr, (in.w.xy * float2(7.0, 0.89999997615814208984375)), level(0.0)).x - 0.5) * 1.39999997615814208984375), -1.0, 1.0);
    fog *= (smoothstep(-0.0199999995529651641845703125, 0.100000001490116119384765625, ((u - 0.054999999701976776123046875) - (strand * 0.07500000298023223876953125)) + (rag * 0.4000000059604644775390625)) * _418.life.x);
    c *= mix(0.2199999988079071044921875, 1.0, smoothstep(0.0199999995529651641845703125, 0.23999999463558197021484375, u + (rag * 0.699999988079071044921875)));
    out.o = float4(sqrt(fast::clamp(c * 0.25, float3(0.0), float3(1.0))), 1.0) * fog;
    return out;
}
"""

    private val hornFragment = MetalStage(
        text = HORN_FRAGMENT,
        entry = "hornFragment",
        size = 64,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "fire" to MetalNumbers(16, 4),
            "heat" to MetalNumbers(32, 4),
            "life" to MetalNumbers(48, 2),
        ),
        textures = mapOf("colorT" to 0, "reliefT" to 1, "noiseT" to 2, "geo" to 3, "env" to 4, "cam" to 5),
        samplers = mapOf("colorT" to 0, "reliefT" to 1, "noiseT" to 2, "geo" to 3, "env" to 4, "cam" to 5),
    )

    private const val PICTURE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float3 hornK;
    float2 size;
    float4 fO[4];
    float4 fA[4];
    float4 shake;
    float4 wave[4];
    float4 flush;
    float4 sootK;
    float4 fire[4];
    float4 teeth[4];
    float4 mouth[4];
    float4 look[4];
    float4 whole;
};

struct pictureFragment_out
{
    float4 o [[color(0)]];
};

struct pictureFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float2 toUv(thread const float2& p, constant Numbers& _72)
{
    return float2(p.x / _72.size.x, 1.0 - (p.y / _72.size.y));
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 tone(thread const float3& c)
{
    return mix(c, float3(0.60000002384185791015625) + ((float3(1.0) - exp((-(c - float3(0.60000002384185791015625))) / float3(0.4000000059604644775390625))) * 0.4000000059604644775390625), step(float3(0.60000002384185791015625), c));
}

static inline __attribute__((always_inline))
float4 soft(texture2d<float> t, sampler tSmplr, thread const float2& u)
{
    float2 ts = float2(int2(t.get_width(), t.get_height()));
    float2 p = (u * ts) - float2(0.5);
    float2 i = floor(p);
    float2 f = p - i;
    float2 f2 = f * f;
    float2 f3 = f2 * f;
    float2 w0 = (((float2(1.0) - (f * 3.0)) + (f2 * 3.0)) - f3) / float2(6.0);
    float2 w1 = ((float2(4.0) - (f2 * 6.0)) + (f3 * 3.0)) / float2(6.0);
    float2 w3 = f3 / float2(6.0);
    float2 w2 = ((float2(1.0) - w0) - w1) - w3;
    float2 g0 = w0 + w1;
    float2 g1 = w2 + w3;
    float2 h0 = ((i - float2(0.5)) + (w1 / g0)) / ts;
    float2 h1 = ((i + float2(1.5)) + (w3 / g1)) / ts;
    return (((t.sample(tSmplr, h0, level(0.0)) * g0.x) + (t.sample(tSmplr, float2(h1.x, h0.y), level(0.0)) * g1.x)) * g0.y) + (((t.sample(tSmplr, float2(h0.x, h1.y), level(0.0)) * g0.x) + (t.sample(tSmplr, h1, level(0.0)) * g1.x)) * g1.y);
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _72 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> warpA [[texture(2)]], texture2d<float> warpB [[texture(3)]], texture2d<float> geo [[texture(4)]], texture2d<float> noiseT [[texture(5)]], texture2d<float> smoke [[texture(6)]], texture2d<float> shade [[texture(7)]], texture2d<float> tile [[texture(8)]], texture2d<float> lightT [[texture(9)]], texture2d<float> horn [[texture(10)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler warpASmplr [[sampler(2)]], sampler warpBSmplr [[sampler(3)]], sampler geoSmplr [[sampler(4)]], sampler noiseTSmplr [[sampler(5)]], sampler smokeSmplr [[sampler(6)]], sampler shadeSmplr [[sampler(7)]], sampler tileSmplr [[sampler(8)]], sampler lightTSmplr [[sampler(9)]], sampler hornSmplr [[sampler(10)]])
{
    pictureFragment_out out = {};
    float mn = fast::min(_72.size.x, _72.size.y);
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _72.size;
    float2 mid = _72.size * 0.5;
    P = (mid + ((P - mid) / float2(_72.shake.z))) + _72.shake.xy;
    float2 param = P;
    float2 us = toUv(param, _72);
    float2 b = fast::min(P, _72.size - P) / float2(mn);
    float2 be = float2(1.0) - exp((-b) / float2(0.0500000007450580596923828125));
    float edge = be.x * be.y;
    float4 sh = shade.sample(shadeSmplr, us, level(0.0));
    float2 hz = float2(0.0);
    float air = (sh.x * 0.02999999932944774627685546875) + _72.shake.w;
    if (air > 0.0)
    {
        float2 h = P / float2(_72.whole.y);
        float2 n1 = noiseT.sample(noiseTSmplr, ((h * float2(1.5, 0.89999997615814208984375)) + float2(0.0, _72.sootK.z * 1.5)), level(0.0)).xy - float2(0.5);
        float2 n2 = noiseT.sample(noiseTSmplr, ((h * float2(3.400000095367431640625, 2.2000000476837158203125)) + float2(0.300000011920928955078125, _72.sootK.z * 2.599999904632568359375)), level(0.0)).zw - float2(0.5);
        hz = ((((n1 * 0.60000002384185791015625) + (n2 * 0.4000000059604644775390625)) * air) * _72.whole.y) * edge;
    }
    for (int i = 0; i < 4; i++)
    {
        if (_72.wave[i].w > 0.0)
        {
            float2 d = P - _72.wave[i].xy;
            float l = length(d) + 1.0;
            float k = (l - _72.wave[i].z) / (_72.fO[i].z * 0.12999999523162841796875);
            hz += (((((d / float2(l)) * _72.wave[i].w) * exp((-k) * k)) * k) * edge);
        }
    }
    P += hz;
    float2 param_1 = P;
    float2 u = toUv(param_1, _72);
    int n = 0;
    float r = 1000000000.0;
    float r2 = 1000000000.0;
    for (int i_1 = 0; i_1 < 4; i_1++)
    {
        if (_72.fO[i_1].w > 0.0)
        {
            float d_1 = length((P - _72.fO[i_1].xy) + ((float2(-_72.fA[i_1].y, _72.fA[i_1].x) * _72.fO[i_1].z) * 0.119999997317790985107421875)) / (_72.fO[i_1].z * fast::max(_72.fO[i_1].w, 0.001000000047497451305389404296875));
            if (d_1 < r)
            {
                r2 = r;
                r = d_1;
                n = i_1;
            }
            else
            {
                r2 = fast::min(r2, d_1);
            }
        }
    }
    float4 O = _72.fO[n];
    float4 A = float4(0.0);
    float4 B = float4(0.0);
    float S = O.z;
    float on = smoothstep(0.0, 0.100000001490116119384765625, r2 - r) * O.w;
    float2 ex = _72.fA[n].xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 q = (P - O.xy) / float2(S);
    float2 Q = P;
    q = float2(dot(q, ex), dot(q, ey));
    bool isNear = (r * O.w) < 1.60000002384185791015625;
    if (isNear)
    {
        A = warpA.sample(warpASmplr, u, level(0.0));
        B = warpB.sample(warpBSmplr, u, level(0.0));
        Q += (((ex * A.x) + (ey * A.y)) * S);
    }
    float2 param_2 = Q;
    float4 G = geo.sample(geoSmplr, toUv(param_2, _72), level(0.0));
    float2 param_3 = Q;
    float3 raw = cam.sample(camSmplr, toUv(param_3, _72), level(0.0)).xyz;
    float3 param_4 = raw;
    float3 c = lin(param_4);
    float cover = smoothstep(0.20000000298023223876953125, 1.2000000476837158203125, G.w);
    float3 N0 = float3(G.xy, sqrt(fast::max(0.0, 1.0 - dot(G.xy, G.xy))));
    float3 N = fast::normalize(float3(-((ex * B.x) + (ey * B.y)), 1.0));
    float3 sun = float3(0.0, 0.0, 1.0);
    float3 key = float3(0.0);
    if (isNear)
    {
        float2 s = q + A.xy;
        key = lightT.read(uint2(int2(0, n)), 0).xyz;
        sun = fast::normalize(float3(((lightT.read(uint2(int2(2, n)), 0).x * 2.0) - 1.0) * 0.550000011920928955078125, -0.62000000476837158203125, 0.7200000286102294921875));
        float3 skin2 = lightT.read(uint2(int2(3, n)), 0).xyz;
        float3 skin = sqrt(skin2);
        float lodS = 8.0 - log2(S);
        float lc = dot(raw, float3(1.0));
        float ls = dot(skin, float3(1.0));
        float3 dq = (raw / float3(lc + 0.0500000007450580596923828125)) - (skin / float3(ls + 0.0500000007450580596923828125));
        float faceIn = smoothstep(1.25, 1.89999997615814208984375, G.w);
        float neck = (smoothstep(0.100000001490116119384765625, 0.300000011920928955078125, q.y) * (1.0 - smoothstep(0.300000011920928955078125, 0.62000000476837158203125, abs(q.x)))) * (1.0 - smoothstep(0.75, 1.25, q.y));
        float eyes = 1.0 - smoothstep(0.699999988079071044921875, 1.14999997615814208984375, fast::min(length((s - _72.look[n].xy) / float2(_72.fA[n].z * 1.17999994754791259765625, 0.034000001847743988037109375)), length((s - _72.look[n].zw) / float2(_72.fA[n].w * 1.17999994754791259765625, 0.034000001847743988037109375))));
        float like = (1.0 - smoothstep(0.2599999904632568359375, 0.62000000476837158203125, (length(dq) * 3.400000095367431640625) * smoothstep(0.100000001490116119384765625, 0.5, lc))) * smoothstep(0.07999999821186065673828125, 0.300000011920928955078125, lc / ls);
        float sk = fast::max(like * fast::max(faceIn, neck), (faceIn * 0.800000011920928955078125) * smoothstep(0.0199999995529651641845703125, 0.1599999964237213134765625, lc / ls));
        sk *= ((1.0 - (eyes * 0.85000002384185791015625)) * on);
        float big = fast::max((noiseT.sample(noiseTSmplr, ((s * 1.2999999523162841796875) + float2(0.20000000298023223876953125)), level(fast::max(lodS + 0.37999999523162841796875, 0.0))).x * 0.550000011920928955078125) + (noiseT.sample(noiseTSmplr, (s * 3.099999904632568359375), level(fast::max(lodS + 1.62999999523162841796875, 0.0))).y * 0.449999988079071044921875), 0.0);
        float df = dot(N, sun) / sun.z;
        float3 dark = powr(float3(fast::clamp(df, 0.100000001490116119384765625, 1.89999997615814208984375)), float3(0.800000011920928955078125, 1.0499999523162841796875, 1.10000002384185791015625));
        c *= mix(float3(1.0), dark, float3((0.920000016689300537109375 * mix(0.449999988079071044921875, 1.0, like)) * step(0.001000000047497451305389404296875, cover)));
        c *= (float3(1.0) - (float3(0.300000011920928955078125, 0.449999988079071044921875, 0.449999988079071044921875) * fast::clamp(B.z, 0.0, 1.0)));
        float yy = (q.y + ((big - 0.5) * 0.1599999964237213134765625)) + (0.017999999225139617919921875 * sin((q.x * 21.0) + (_72.sootK.z * 5.0)));
        float col = 1.0 - smoothstep(-0.0500000007450580596923828125, 0.100000001490116119384765625, _72.flush.x - yy);
        float param_5 = ((_72.flush.x + 0.02999999932944774627685546875) - yy) / 0.07500000298023223876953125;
        float front = exp(-sq(param_5));
        float blood = (fast::clamp(col * (0.800000011920928955078125 + (0.449999988079071044921875 * (big - 0.4000000059604644775390625))), 0.0, 1.0) * _72.flush.y) * sk;
        float3 param_6 = c;
        float lv = lum(param_6);
        float3 redc = (float3(1.17999994754791259765625, 0.300000011920928955078125, 0.23499999940395355224609375) * mix(float3(lv), c, float3(0.3499999940395355224609375))) * 1.10000002384185791015625;
        c = mix(c, redc, float3(blood * 0.89999997615814208984375));
        float heat = (_72.flush.y * sk) * ((front * 0.89999997615814208984375) + (col * (0.300000011920928955078125 + (0.4000000059604644775390625 * _72.flush.z))));
        float3 param_7 = key;
        c += (((float3(0.3400000035762786865234375, 0.02999999932944774627685546875, 0.01200000010430812835693359375) * heat) * (0.180000007152557373046875 + ((0.819999992847442626953125 * lv) / (lv + 0.119999997317790985107421875)))) * (0.3499999940395355224609375 + lum(param_7)));
        float3 H = fast::normalize(sun + float3(0.0, 0.0, 1.0));
        float3 Nn = fast::normalize(float3((N0.xy * 0.89999997615814208984375) + (N.xy * 0.800000011920928955078125), N0.z));
        c += ((((key * (powr(fast::max(dot(Nn, H), 0.0), 38.0) * 0.1599999964237213134765625)) * blood) * (0.5 + big)) * smoothstep(0.25, 0.800000011920928955078125, lc / ls));
        c = mix(c, c * float3(0.86000001430511474609375, 0.62000000476837158203125, 0.7400000095367431640625), float3((fast::clamp(B.w, 0.0, 1.0) * 0.550000011920928955078125) * sk));
        if ((_72.sootK.x > 0.0) && (faceIn > 0.0))
        {
            float d_2 = ((noiseT.sample(noiseTSmplr, ((s * 2.2999999523162841796875) + float2(0.4000000059604644775390625)), level(fast::max(lodS + 1.2000000476837158203125, 0.0))).z * 0.5) + (noiseT.sample(noiseTSmplr, (float2((0.800000011920928955078125 * s.x) - (0.60000002384185791015625 * s.y), (0.60000002384185791015625 * s.x) + (0.800000011920928955078125 * s.y)) * 5.30000019073486328125), level(fast::max(lodS + 2.4100000858306884765625, 0.0))).w * 0.300000011920928955078125)) + (noiseT.sample(noiseTSmplr, (float2((0.60000002384185791015625 * s.x) - (0.800000011920928955078125 * s.y), (0.800000011920928955078125 * s.x) + (0.60000002384185791015625 * s.y)) * 9.69999980926513671875), level(fast::max(lodS + 3.2799999713897705078125, 0.0))).x * 0.20000000298023223876953125);
            float rm = length((s - float2(0.0, -0.02999999932944774627685546875)) * float2(1.0, 0.85000002384185791015625));
            float2 e0 = (s - _72.look[n].xy) / float2(0.125, 0.070000000298023223876953125);
            float2 e1 = (s - _72.look[n].zw) / float2(0.125, 0.070000000298023223876953125);
            float shut = fast::max(exp(-powr(dot(e0, e0), 1.5)), exp(-powr(dot(e1, e1), 1.5)));
            float2 v = s - float2(0.0, -0.0199999995529651641845703125);
            float a = precise::atan2(v.y, v.x + 9.9999997473787516355514526367188e-06) * 0.15915490686893463134765625;
            float ray = (noiseT.sample(noiseTSmplr, float2(a * 3.0, (rm * 0.3499999940395355224609375) + 0.17000000178813934326171875), level(1.0)).x * 0.60000002384185791015625) + (noiseT.sample(noiseTSmplr, float2(a * 7.0, (rm * 0.550000011920928955078125) + 0.60000002384185791015625), level(1.0)).y * 0.4000000059604644775390625);
            float big2 = noiseT.sample(noiseTSmplr, ((s * 0.89999997615814208984375) + float2(0.62999999523162841796875)), level(1.0)).x;
            float core = smoothstep(0.300000011920928955078125, 0.7200000286102294921875, ((1.019999980926513671875 - (rm * 2.150000095367431640625)) + ((ray - 0.5) * 1.5)) + ((d_2 - 0.5) * 0.3499999940395355224609375));
            float spot = ((smoothstep(0.60000002384185791015625, 0.7599999904632568359375, (big2 * 0.62000000476837158203125) + (d_2 * 0.4199999868869781494140625)) * (1.0 - smoothstep(0.62000000476837158203125, 0.85000002384185791015625, rm))) * (1.0 - smoothstep(0.20000000298023223876953125, 0.2899999916553497314453125, abs(s.x)))) * 0.75;
            float m = (fast::max(core, spot) * (1.0 - shut)) * (0.7200000286102294921875 + (0.560000002384185791015625 * (d_2 - 0.300000011920928955078125)));
            float fall = smoothstep(-0.0199999995529651641845703125, 0.0500000007450580596923828125, (s.y - _72.sootK.y) + ((d_2 - 0.5) * 0.3499999940395355224609375));
            m *= (((((_72.sootK.x * fast::max(like, faceIn * 0.550000011920928955078125)) * faceIn) * (1.0 - eyes)) * fall) * on);
            float3 param_8 = c;
            float3 param_9 = skin2;
            float3 sc = (float3(0.02999999932944774627685546875, 0.02700000070035457611083984375, 0.02500000037252902984619140625) * (0.3499999940395355224609375 + (lum(param_8) / fast::max(lum(param_9), 0.0199999995529651641845703125)))) + (key * 0.0040000001899898052215576171875);
            c = mix(c, mix(c * 0.300000011920928955078125, sc, float3(0.550000011920928955078125)), float3(fast::clamp(m, 0.0, 0.86000001430511474609375)));
        }
    }
    if (_72.sootK.w > 0.0)
    {
        float3 nn = fast::normalize(float3(N0.xy + (N.xy * 0.60000002384185791015625), N0.z));
        float3 param_10 = c;
        float3 way = ((((c / float3((lum(param_10) * 0.550000011920928955078125) + 0.0599999986588954925537109375)) * 0.100000001490116119384765625) + float3(0.0500000007450580596923828125)) * float3(1.0, 0.4199999868869781494140625, 0.12999999523162841796875)) * mix(0.25, 1.0, cover);
        for (int i_2 = 0; i_2 < 4; i_2++)
        {
            if (_72.fire[i_2].w > 0.0)
            {
                float3 F = float3((_72.fire[i_2].xy - P) / float2(_72.fO[i_2].z), _72.fire[i_2].z - (fast::max(G.z, -0.300000011920928955078125) * cover));
                float l2 = dot(F, F);
                float nl = mix(0.5, fast::max((dot(nn, F / float3(sqrt(l2))) * 0.85000002384185791015625) + 0.1500000059604644775390625, 0.0), cover);
                c += (((way * _72.fire[i_2].w) * nl) / float3(0.100000001490116119384765625 + l2));
            }
        }
    }
    c *= (float3(1.0) - ((float3(0.62000000476837158203125, 0.579999983310699462890625, 0.550000011920928955078125) * fast::min(sh.w * 1.10000002384185791015625, 1.0)) * edge));
    float _1451;
    if (isNear)
    {
        _1451 = A.z * _72.mouth[n].x;
    }
    else
    {
        _1451 = 0.0;
    }
    float hole = _1451;
    if (hole > 0.00200000009499490261077880859375)
    {
        float in1 = A.w;
        float deep = smoothstep(0.0, 0.070000000298023223876953125, in1);
        float open = _72.mouth[n].y;
        float tw = _72.mouth[n].w;
        float g = _72.flush.w;
        float3 param_11 = env.sample(envSmplr, u, level(5.0)).xyz;
        float3 e = lin(param_11);
        float3 K = key * 0.60000002384185791015625;
        float2 l_1 = q - float2(0.0, _72.mouth[n].z);
        float3 t = mix(float3(0.0599999986588954925537109375, 0.010999999940395355224609375, 0.00999999977648258209228515625) * ((K * 0.800000011920928955078125) + e), float3(0.01200000010430812835693359375, 0.0030000000260770320892333984375, 0.0030000000260770320892333984375), float3(deep));
        float tx = l_1.x / (tw * 0.62000000476837158203125);
        float ty = (l_1.y + 0.02999999932944774627685546875) / 0.085000000894069671630859375;
        float tn = (1.0 - (((tx * tx) * tx) * tx)) - (ty * ty);
        if (tn > 0.0)
        {
            float gr = noiseT.sample(noiseTSmplr, (q * 13.0), level(1.5)).x;
            float bk = smoothstep(-1.019999980926513671875, -0.100000001490116119384765625, ty);
            float3 nt = fast::normalize(float3((tx * 0.800000011920928955078125) - ((sign(tx) * 0.5) * exp((-abs(tx)) * 9.0)), (ty * 1.10000002384185791015625) - 0.25, 0.64999997615814208984375));
            float3 tg = (((float3(0.3400000035762786865234375, 0.070000000298023223876953125, 0.064999997615814208984375) * ((K * fast::max(dot(nt, sun) + 0.25, 0.0)) + e)) * mix(0.100000001490116119384765625, 1.0, bk * bk)) * (0.800000011920928955078125 + (0.4000000059604644775390625 * gr))) + ((((K * 0.2800000011920928955078125) * powr(fast::max(dot(nt, fast::normalize(sun + float3(0.0, 0.0, 1.0))), 0.0), 26.0)) * (0.4000000059604644775390625 + ((1.2000000476837158203125 * gr) * gr))) * bk);
            t = mix(t, tg, float3(smoothstep(0.0, 0.300000011920928955078125, tn) * smoothstep(0.07500000298023223876953125, 0.14000000059604644775390625, open)));
            t += ((((float3(1.0, 0.25, 0.039999999105930328369140625) * g) * 0.5) * (1.0 - bk)) * smoothstep(0.0, 0.300000011920928955078125, tn));
        }
        float2 gc = (l_1 + float2(0.0, open * 0.519999980926513671875)) / float2(tw * 0.75, (open * 0.36000001430511474609375) + 0.00999999977648258209228515625);
        float gd = dot(gc, gc);
        float fl = noiseT.sample(noiseTSmplr, ((q * 5.0) + float2(0.0, _72.sootK.z * 2.5)), level(0.0)).x;
        t += (((((float3(1.0, 0.20000000298023223876953125, 0.0199999995529651641845703125) * exp((-gd) * 1.10000002384185791015625)) * 1.2999999523162841796875) + ((float3(1.0, 0.62000000476837158203125, 0.180000007152557373046875) * exp((-gd) * 3.0)) * 1.60000002384185791015625)) * g) * (0.5 + fl));
        float2 tq = (P - _72.teeth[n].xy) / float2(_72.teeth[n].z * 0.920000016689300537109375);
        tq.y = -tq.y;
        bool _1718 = _72.teeth[n].w > 0.0;
        bool _1729;
        if (_1718)
        {
            _1729 = fast::max(abs(tq.x), abs(tq.y)) < 1.0;
        }
        else
        {
            _1729 = _1718;
        }
        if (_1729)
        {
            float2 _1736;
            if (_72.whole.z < 1.0)
            {
                _1736 = (float2(float(n & 1), float(n >> 1)) * 0.5) + float2(0.25);
            }
            else
            {
                _1736 = float2(0.5);
            }
            float2 cell = _1736;
            float4 T = tile.sample(tileSmplr, (cell + ((tq * 0.5) * _72.whole.z)), level(fast::max(log2((_72.whole.w * _72.whole.z) / (_72.teeth[n].z * 1.84000003337860107421875)), 0.0)));
            float3 param_12 = T.xyz / float3(fast::max(T.w, 0.00999999977648258209228515625));
            float3 tc = lin(param_12);
            tc *= mix(float3(0.1599999964237213134765625, 0.100000001490116119384765625, 0.0900000035762786865234375), float3(1.0), float3(smoothstep(-0.00200000009499490261077880859375, 0.02999999932944774627685546875, in1)));
            tc += (((tc * float3(1.0, 0.3499999940395355224609375, 0.07999999821186065673828125)) * g) * 1.5);
            t = mix(t, tc, float3(T.w));
        }
        c = mix(c, t, float3(hole));
    }
    if (_72.hornK.x > 0.0)
    {
        float4 h_1 = horn.sample(hornSmplr, u, level(0.0));
        float cv = isNear ? cover : 0.0;
        float2 so = (float2((-sun.x) * 0.0500000007450580596923828125, 0.070000000298023223876953125) * (isNear ? S : 0.0)) / _72.size;
        float sd = (horn.sample(hornSmplr, (u + (so * 0.550000011920928955078125)), level(_72.hornK.z)).w * 0.60000002384185791015625) + (horn.sample(hornSmplr, (u + (so * 1.39999997615814208984375)), level(_72.hornK.z + 1.2000000476837158203125)).w * 0.550000011920928955078125);
        c *= (float3(1.0) - ((float3(0.660000026226043701171875, 0.7200000286102294921875, 0.7400000095367431640625) * fast::min(sd, 1.0)) * mix(0.119999997317790985107421875, 1.0, cv)));
        if (_72.hornK.y > 0.0)
        {
            float4 g1 = horn.sample(hornSmplr, u, level(_72.hornK.z + 0.60000002384185791015625));
            float4 g2 = horn.sample(hornSmplr, u, level(_72.hornK.z + 2.400000095367431640625));
            float3 a_1 = fast::max(g1.xyz - float3(g1.w * 0.2700000107288360595703125), float3(0.0));
            float3 b2 = fast::max(g2.xyz - float3(g2.w * 0.2700000107288360595703125), float3(0.0));
            c += ((((((a_1 * a_1) * 2.2000000476837158203125) * float3(1.0, 0.550000011920928955078125, 0.4000000059604644775390625)) + (((b2 * b2) * 5.0) * float3(1.0, 0.4199999868869781494140625, 0.25))) * _72.hornK.y) * ((float3(0.3499999940395355224609375) + ((c * 2.2000000476837158203125) * cv)) + float3(0.25 * (1.0 - cv))));
        }
        float3 hc = h_1.xyz / float3(fast::max(h_1.w, 0.0040000001899898052215576171875));
        hc = (hc * hc) * 4.0;
        float3 param_13 = hc;
        hc = tone(param_13);
        c = mix(c, hc, float3(h_1.w));
    }
    float2 param_14 = P - (hz * 0.60000002384185791015625);
    float2 us2 = toUv(param_14, _72);
    float2 param_15 = us2;
    float4 m_1 = soft(smoke, smokeSmplr, param_15);
    float3 param_16 = m_1.xyz / float3(fast::max(m_1.w, 0.00200000009499490261077880859375));
    float3 mc = tone(param_16) * fast::min(m_1.w, 1.0);
    c = (c * (1.0 - fast::min(m_1.w, 1.0))) + mc;
    if (_72.sootK.w > 0.0)
    {
        float3 g_1 = (smoke.sample(smokeSmplr, us2, level(3.0)).xyz * 0.550000011920928955078125) + (smoke.sample(smokeSmplr, us2, level(4.599999904632568359375)).xyz * 0.60000002384185791015625);
        c += ((fast::max(g_1 - float3(g_1.z * 1.39999997615814208984375), float3(0.0)) * 0.1599999964237213134765625) * _72.sootK.w);
    }
    if (_72.whole.x < 1.0)
    {
        float3 param_17 = cam.sample(camSmplr, in.uv).xyz;
        c = mix(lin(param_17), c, float3(_72.whole.x));
    }
    out.o = float4(sqrt(fast::max(c, float3(0.0))), 1.0);
    return out;
}
"""

    private val pictureFragment = MetalStage(
        text = PICTURE_FRAGMENT,
        entry = "pictureFragment",
        size = 544,
        numbers = mapOf(
            "hornK" to MetalNumbers(0, 3),
            "size" to MetalNumbers(16, 2),
            "fO" to MetalNumbers(32, 4, count = 4, stride = 16),
            "fA" to MetalNumbers(96, 4, count = 4, stride = 16),
            "shake" to MetalNumbers(160, 4),
            "wave" to MetalNumbers(176, 4, count = 4, stride = 16),
            "flush" to MetalNumbers(240, 4),
            "sootK" to MetalNumbers(256, 4),
            "fire" to MetalNumbers(272, 4, count = 4, stride = 16),
            "teeth" to MetalNumbers(336, 4, count = 4, stride = 16),
            "mouth" to MetalNumbers(400, 4, count = 4, stride = 16),
            "look" to MetalNumbers(464, 4, count = 4, stride = 16),
            "whole" to MetalNumbers(528, 4),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "warpA" to 2, "warpB" to 3, "geo" to 4, "noiseT" to 5, "smoke" to 6, "shade" to 7, "tile" to 8, "lightT" to 9, "horn" to 10),
        samplers = mapOf("cam" to 0, "env" to 1, "warpA" to 2, "warpB" to 3, "geo" to 4, "noiseT" to 5, "smoke" to 6, "shade" to 7, "tile" to 8, "lightT" to 9, "horn" to 10),
    )

    private const val BIT_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct bitVertex_out
{
    float2 z [[user(locn0)]];
    float4 k [[user(locn1)]];
    float4 gl_Position [[position]];
};

struct bitVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
};

vertex bitVertex_out bitVertex(bitVertex_in in [[stage_in]], constant Numbers& _99 [[buffer(0)]], uint gl_VertexID [[vertex_id]])
{
    bitVertex_out out = {};
    out.z = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    out.k = in.b;
    float l = length(in.a.zw);
    float2 _44;
    if (l > 0.00999999977648258209228515625)
    {
        _44 = in.a.zw / float2(l);
    }
    else
    {
        _44 = float2(1.0, 0.0);
    }
    float2 e = _44;
    float2 n = float2(-e.y, e.x);
    float2 p = (in.a.xy + ((e * out.z.x) * ((l * 0.5) + in.b.x))) + ((n * out.z.y) * in.b.x);
    out.gl_Position = float4(((p.x / _99.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _99.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val bitVertex = MetalStage(
        text = BIT_VERTEX,
        entry = "bitVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4)),
    )

    private const val BIT_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct bitFragment_out
{
    float4 o [[color(0)]];
};

struct bitFragment_in
{
    float2 z [[user(locn0)]];
    float4 k [[user(locn1), flat]];
};

fragment bitFragment_out bitFragment(bitFragment_in in [[stage_in]])
{
    bitFragment_out out = {};
    float d = fast::max(1.0 - dot(in.z, in.z), 0.0);
    float3 c = (((float3(1.0, 0.4199999868869781494140625, 0.0900000035762786865234375) * in.k.w) + (((float3(1.0, 0.85000002384185791015625, 0.5) * in.k.w) * in.k.w) * powr(d, 3.0))) * in.k.y) * d;
    out.o = float4(c, fast::min((in.k.z * d) * 2.0, 1.0));
    return out;
}
"""

    private val bitFragment = MetalStage(
        text = BIT_FRAGMENT,
        entry = "bitFragment",
    )

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xb4a75ada531e142buL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x86a418dce982bbfauL),
        "rows" to MetalProgram(fullVertex, lightRowsFragment, 0xa834ec23f51719d2uL),
        "head" to MetalProgram(headVertex, headFragment, 0x1790f8686f397bebuL),
        "face" to MetalProgram(faceVertex, faceFragment, 0x1766f2bae7b4c32euL),
        "teeth" to MetalProgram(teethVertex, teethFragment, 0x296043e0f7c50dcauL),
        "shade" to MetalProgram(shadeVertex, shadeFragment, 0x0d90ed9c03af74f2uL),
        "smoke" to MetalProgram(smokeVertex, smokeFragment, 0x9846caae10d495bbuL),
        "ring" to MetalProgram(ringVertex, ringFragment, 0x3d92d8ce8387b92buL),
        "horn" to MetalProgram(hornVertex, hornFragment, 0x62a8b8dd52570eb2uL),
        "picture" to MetalProgram(fullVertex, pictureFragment, 0xc31f50375f08d862uL),
        "bit" to MetalProgram(bitVertex, bitFragment, 0xcd07e3057e6ffa96uL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xb4a75ada531e142buL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x86a418dce982bbfauL),
        "rows" to MetalProgram(fullVertex, lightRowsFragment, 0xa834ec23f51719d2uL),
        "head" to MetalProgram(headVertex, headFragment, 0x1790f8686f397bebuL),
        "face" to MetalProgram(faceVertex, faceFragment, 0x1766f2bae7b4c32euL),
        "teeth" to MetalProgram(teethVertex, teethFragment, 0x296043e0f7c50dcauL),
        "shade" to MetalProgram(shadeVertex, shadeFragment, 0x0d90ed9c03af74f2uL),
        "smoke" to MetalProgram(smokeVertex, smokeFragment, 0x9846caae10d495bbuL),
        "ring" to MetalProgram(ringVertex, ringFragment, 0x3d92d8ce8387b92buL),
        "horn" to MetalProgram(hornVertex, hornFragment, 0x62a8b8dd52570eb2uL),
        "picture" to MetalProgram(fullVertex, pictureFragment, 0xc31f50375f08d862uL),
        "bit" to MetalProgram(bitVertex, bitFragment, 0xcd07e3057e6ffa96uL),
    )
}
