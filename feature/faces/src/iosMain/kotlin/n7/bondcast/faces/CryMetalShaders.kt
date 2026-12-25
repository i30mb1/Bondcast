package n7.bondcast.faces

/**
 * [CryShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.
 */
internal object CryMetalShaders {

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

    private const val MIRROR_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    int slot;
};

struct mirrorVertex_out
{
    float2 uv [[user(locn0)]];
    float4 key [[user(locn1)]];
    float3 mean [[user(locn2)]];
    float4 gl_Position [[position]];
};

vertex mirrorVertex_out mirrorVertex(constant Numbers& _51 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], sampler lightTSmplr [[sampler(0)]], uint gl_VertexID [[vertex_id]])
{
    mirrorVertex_out out = {};
    float2 p = float2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    out.uv = p;
    out.gl_Position = float4((p * 2.0) - float2(1.0), 0.0, 1.0);
    out.key = float4(lightT.read(uint2(int2(0, _51.slot)), 0).xyz, (lightT.read(uint2(int2(2, _51.slot)), 0).x * 2.0) - 1.0);
    out.mean = lightT.read(uint2(int2(1, _51.slot)), 0).xyz;
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val mirrorVertex = MetalStage(
        text = MIRROR_VERTEX,
        entry = "mirrorVertex",
        size = 16,
        numbers = mapOf(
            "slot" to MetalNumbers(0, 1),
        ),
        textures = mapOf("lightT" to 0),
        samplers = mapOf("lightT" to 0),
    )

    private const val MIRROR_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 at;
};

struct mirrorFragment_out
{
    float4 o [[color(0)]];
};

struct mirrorFragment_in
{
    float2 uv [[user(locn0)]];
    float4 key [[user(locn1), flat]];
    float3 mean [[user(locn2), flat]];
};

static inline __attribute__((always_inline))
float3 frame(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 c = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return c * c;
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float box(thread const float2& p, thread const float2& c, thread const float2& h, thread const float& s)
{
    float2 q = abs(p - c) - h;
    float d = length(fast::max(q, float2(0.0))) + fast::min(fast::max(q.x, q.y), 0.0);
    return 1.0 - smoothstep(-s, s, d);
}

fragment mirrorFragment_out mirrorFragment(mirrorFragment_in in [[stage_in]], constant Numbers& _190 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]])
{
    mirrorFragment_out out = {};
    float2 p = (in.uv * 2.0) - float2(1.0);
    float r = fast::min(dot(p, p), 0.999000012874603271484375);
    float3 n = float3(p, sqrt(1.0 - r));
    float3 R = float3(p * (2.0 * n.z), ((2.0 * n.z) * n.z) - 1.0);
    float el = asin(fast::clamp(-R.y, -1.0, 1.0));
    float az = precise::atan2(R.x, R.z + 9.9999997473787516355514526367188e-05);
    float3 W = float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375);
    float2 fu = float2(0.5) + (float2(R.x, -R.y) * float2(0.519999980926513671875, 0.5));
    float face = 1.0 - smoothstep(0.119999997317790985107421875, 0.36000001430511474609375, length(float2(fu.x - _190.at.x, fast::max(fu.y - _190.at.y, 0.0))));
    float2 param = fu;
    float param_1 = 0.60000002384185791015625;
    float2 param_2 = float2(0.0599999986588954925537109375, fu.y);
    float param_3 = 3.0;
    float2 param_4 = float2(0.939999997615814208984375, fu.y);
    float param_5 = 3.0;
    float3 c = mix(frame(param, param_1, env, envSmplr), mix(frame(param_2, param_3, env, envSmplr), frame(param_4, param_5, env, envSmplr), float3(smoothstep(0.25, 0.75, fu.x))), float3(face * 0.85000002384185791015625));
    float ml = dot(in.mean, W);
    float l = dot(c, W);
    float3 K = in.key.xyz;
    float unit = dot(K, W);
    c *= powr((l + 0.0040000001899898052215576171875) / (ml + 0.0040000001899898052215576171875), 0.800000011920928955078125);
    c = mix(c, (in.mean * l) / float3(ml + 0.00999999977648258209228515625), float3(0.20000000298023223876953125));
    c *= ((unit * 0.439999997615814208984375) / ((ml * 0.89999997615814208984375) + (unit * 0.25)));
    float sky = smoothstep(-0.0199999995529651641845703125, 0.100000001490116119384765625, el);
    float ground = 1.0 - sky;
    float3 skyC = mix(K, (in.mean / float3(fast::max(ml, 0.00999999977648258209228515625))) * unit, float3(0.3499999940395355224609375));
    float param_6 = (el - 0.23999999463558197021484375) / 0.1500000059604644775390625;
    c = (c * mix(0.3400000035762786865234375, 1.0, sky)) + ((skyC * sky) * ((0.1599999964237213134765625 + (0.60000002384185791015625 * exp(-sq(param_6)))) + (0.4199999868869781494140625 * smoothstep(0.449999988079071044921875, 1.39999997615814208984375, el))));
    float param_7 = -0.449999988079071044921875;
    float param_8 = -1.0;
    float param_9 = el;
    float param_10 = 0.100000001490116119384765625;
    float param_11 = 0.0;
    float param_12 = abs(el + 0.36000001430511474609375);
    c += (((K * float3(1.0, 0.7400000095367431640625, 0.4799999892711639404296875)) * ground) * ((0.01200000010430812835693359375 + ((0.10999999940395355224609375 * stepDown(param_7, param_8, param_9)) * smoothstep(-1.62000000476837158203125, -1.14999997615814208984375, el))) + (0.100000001490116119384765625 * stepDown(param_10, param_11, param_12))));
    float param_13 = (el + 0.180000007152557373046875) / 0.5;
    float me = exp((((-az) * az) / 0.100000001490116119384765625) - sq(param_13));
    c *= (1.0 - (0.800000011920928955078125 * me));
    float roofs = ((0.12999999523162841796875 + (0.070000000298023223876953125 * sin((az * 2.2999999523162841796875) + 0.800000011920928955078125))) + (0.0500000007450580596923828125 * sin((az * 5.900000095367431640625) + 2.0))) + (0.0350000001490116119384765625 * smoothstep(-0.20000000298023223876953125, 0.20000000298023223876953125, sin(az * 13.0)));
    c *= (1.0 - ((0.819999992847442626953125 * (1.0 - smoothstep(roofs - 0.0199999995529651641845703125, roofs + 0.0199999995529651641845703125, el))) * smoothstep(-0.100000001490116119384765625, -0.0199999995529651641845703125, el)));
    float side = in.key.w;
    float kaz = (side * 0.949999988079071044921875) + ((side >= 0.0) ? 0.119999997317790985107421875 : (-0.119999997317790985107421875));
    float2 param_14 = float2(az, el);
    float2 param_15 = float2(kaz, 0.7799999713897705078125);
    float2 param_16 = float2(0.4600000083446502685546875, 0.2700000107288360595703125);
    float param_17 = 0.039999999105930328369140625;
    float lamp = box(param_14, param_15, param_16, param_17);
    float param_18 = (az - kaz) / 0.949999988079071044921875;
    float param_19 = (el - 0.85000002384185791015625) / 0.60000002384185791015625;
    float big = exp((-sq(param_18)) - sq(param_19));
    float2 param_20 = float2(az, el);
    float2 param_21 = float2((-sign(kaz)) * 1.5, -0.0500000007450580596923828125);
    float2 param_22 = float2(0.20000000298023223876953125, 0.949999988079071044921875);
    float param_23 = 0.0900000035762786865234375;
    float strip = box(param_20, param_21, param_22, param_23);
    float2 param_24 = float2(az, el);
    float2 param_25 = float2(sign(kaz) * 2.0499999523162841796875, -0.0500000007450580596923828125);
    float2 param_26 = float2(0.23999999463558197021484375, 1.0499999523162841796875);
    float param_27 = 0.100000001490116119384765625;
    float rim = box(param_24, param_25, param_26, param_27);
    c += (K * ((((lamp * 4.400000095367431640625) + (big * 0.550000011920928955078125)) + (strip * 2.2000000476837158203125)) + (rim * 1.7000000476837158203125)));
    out.o = float4(fast::min(c, float3(8.0)), 1.0);
    return out;
}
"""

    private val mirrorFragment = MetalStage(
        text = MIRROR_FRAGMENT,
        entry = "mirrorFragment",
        size = 16,
        numbers = mapOf(
            "at" to MetalNumbers(0, 2),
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
    int slot;
    int near;
};

struct faceVertex_out
{
    float4 key [[user(locn0)]];
    float4 sun [[user(locn1)]];
    float3 amb [[user(locn2)]];
    float3 skin [[user(locn3)]];
    float2 uv [[user(locn4)]];
    float4 key1 [[user(locn5)]];
    float4 sun1 [[user(locn6)]];
    float3 amb1 [[user(locn7)]];
    float4 gl_Position [[position]];
};

static inline __attribute__((always_inline))
void lamp(thread const int& s, texture2d<float> lightT, sampler lightTSmplr, thread float4& key, thread float3& amb, thread float3& skin, thread float4& sun)
{
    float side = (lightT.read(uint2(int2(2, s)), 0).x * 2.0) - 1.0;
    key = float4(lightT.read(uint2(int2(0, s)), 0).xyz, side);
    amb = lightT.read(uint2(int2(1, s)), 0).xyz;
    skin = lightT.read(uint2(int2(3, s)), 0).xyz;
    sun = float4(fast::normalize(float3(side * 0.4199999868869781494140625, -0.62000000476837158203125, 0.7799999713897705078125)), 0.0);
}

vertex faceVertex_out faceVertex(constant Numbers& _108 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], sampler lightTSmplr [[sampler(0)]], uint gl_VertexID [[vertex_id]])
{
    faceVertex_out out = {};
    float2 p = float2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    out.uv = p;
    out.gl_Position = float4((p * 2.0) - float2(1.0), 0.0, 1.0);
    int param = _108.near;
    lamp(param, lightT, lightTSmplr, out.key, out.amb, out.skin, out.sun);
    out.key1 = out.key;
    out.sun1 = out.sun;
    out.amb1 = out.amb;
    int param_1 = _108.slot;
    lamp(param_1, lightT, lightTSmplr, out.key, out.amb, out.skin, out.sun);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val faceVertex = MetalStage(
        text = FACE_VERTEX,
        entry = "faceVertex",
        size = 16,
        numbers = mapOf(
            "slot" to MetalNumbers(0, 1),
            "near" to MetalNumbers(4, 1),
        ),
        textures = mapOf("lightT" to 0),
        samplers = mapOf("lightT" to 0),
    )

    private const val FOLDS_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 other[3];
    float2 size;
    float time;
    float4 fO;
    float4 fA;
    float4 fL;
    float4 mT;
    float4 mU;
    float4 hd;
    float2 ro;
    float4 bR;
    float4 bL;
    float4 bA;
    float4 nS;
    float4 eC[2];
    float4 eS[2];
    float4 eD[2];
    float4 eB[2];
    float4 gz;
    float4 cry;
    float fade;
};

struct foldsFragment_out
{
    float4 o [[color(0)]];
};

struct foldsFragment_in
{
    float4 sun [[user(locn1), flat]];
    float2 uv [[user(locn4)]];
};

static inline __attribute__((always_inline))
float2 local(thread const float2& P, constant Numbers& _70)
{
    float2 d = (P - _70.fO.xy) / float2(_70.fO.z);
    return float2(dot(d, _70.fA.xy), dot(d, float2(-_70.fA.y, _70.fA.x)));
}

static inline __attribute__((always_inline))
float ownAt(thread const float2& p, thread const float& own, constant Numbers& _70)
{
    float a = 1.0;
    for (int j = 0; j < 3; j++)
    {
        if (_70.other[j].w > 0.0)
        {
            a *= mix(1.0, smoothstep(0.0, 0.100000001490116119384765625, (length(p - _70.other[j].xy) / fast::max(_70.other[j].z, 1.0)) - own), _70.other[j].w);
        }
    }
    return a;
}

static inline __attribute__((always_inline))
float2 headBack(thread const float2& q, constant Numbers& _70)
{
    float2 e = q - float2(0.0, -0.25);
    float g = 1.0 - smoothstep(0.4199999868869781494140625, 1.12000000476837158203125, length(e * float2(0.949999988079071044921875, 0.819999992847442626953125)));
    return q - (((_70.hd.xy + (e * _70.hd.zw)) + (float2(0.64999997615814208984375 - q.y, q.x) * _70.ro.x)) * g);
}

static inline __attribute__((always_inline))
float2 place(thread const float2& P, thread float& edge, constant Numbers& _70)
{
    float2 param = P;
    float2 q = local(param, _70);
    float r = length(q - float2(0.0, -0.2199999988079071044921875));
    edge = 1.0 - smoothstep(0.800000011920928955078125, 1.12000000476837158203125, r);
    if (edge > 0.0)
    {
        float2 param_1 = P;
        float param_2 = r / fast::max(_70.fade, 0.001000000047497451305389404296875);
        edge *= ownAt(param_1, param_2, _70);
    }
    float2 _360;
    if (edge < 0.0040000001899898052215576171875)
    {
        _360 = q;
    }
    else
    {
        float2 param_3 = q;
        _360 = mix(q, headBack(param_3, _70), float2(edge));
    }
    return _360;
}

static inline __attribute__((always_inline))
float4 lens(thread const float2& q, constant Numbers& _70)
{
    float x = q.x;
    float _115;
    if (x > 0.0)
    {
        _115 = _70.fA.w;
    }
    else
    {
        _115 = _70.fA.z;
    }
    float w = _115 * _70.mT.x;
    float t = fast::min(abs(x) / w, 1.0);
    float i2 = 1.0 - (t * t);
    float _143;
    if (x > 0.0)
    {
        _143 = _70.fL.w;
    }
    else
    {
        _143 = _70.fL.z;
    }
    float c = _143 + _70.mU.x;
    float m = powr(fast::max(i2, 0.0), _70.mT.w);
    float tr = (_70.mU.z * (sin((x * 41.0) + (_70.time * 61.0)) + (0.699999988079071044921875 * sin((x * 23.0) - (_70.time * 47.0))))) * i2;
    float wv = _70.ro.y * i2;
    return float4(((c + ((_70.mT.y - c) * powr(fast::max(i2, 0.0), mix(1.0, _70.mT.w, 0.60000002384185791015625)))) + (tr * 0.4000000059604644775390625)) + ((wv * sin((x * 15.0) + (_70.time * 31.0))) * 0.550000011920928955078125), ((c + ((_70.mT.z - c) * m)) + tr) + (wv * sin((x * 17.0) - (_70.time * 36.0))), t, m);
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float relief(thread const float2& q, constant Numbers& _70, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float h = 0.0;
    float squeeze = _70.bA.w;
    float2 param = q;
    float4 l = lens(param, _70);
    float2 e = q - float2(0.0, mix(_70.mT.z, _70.fO.w, 0.560000002384185791015625));
    float g = exp((((-e.x) * e.x) / 0.007000000216066837310791015625) - ((e.y * e.y) / 0.00340000004507601261138916015625));
    float4 n = noiseT.sample(noiseTSmplr, ((q * float2(1.7000000476837158203125, 1.5)) + float2(0.0, (_70.mU.z * 0.5) * sin(_70.time * 50.0))), level(2.599999904632568359375));
    float param_1 = (n.x - 0.5) * 4.599999904632568359375;
    float param_2 = (n.y - 0.5) * 4.599999904632568359375;
    h += (((_70.cry.y * g) * 0.62000000476837158203125) * ((0.02199999988079071044921875 - (0.01899999938905239105224609375 * exp(-sq(param_1)))) - (0.007000000216066837310791015625 * exp(-sq(param_2)))));
    float d = q.y - l.y;
    float param_3 = (d - 0.0240000002086162567138671875) / 0.02199999988079071044921875;
    h += (((_70.mU.y * 0.034000001847743988037109375) * exp(-sq(param_3))) * l.w);
    float param_4 = (d - 0.06599999964237213134765625) / 0.0199999995529651641845703125;
    h -= (((_70.mU.y * 0.0199999995529651641845703125) * exp(-sq(param_4))) * l.w);
    float _524;
    float4 _772;
    for (int n_1 = 0; n_1 < 2; n_1++)
    {
        if (n_1 == 0)
        {
            _524 = _70.fA.z;
        }
        else
        {
            _524 = _70.fA.w;
        }
        float w = _524;
        float s = (n_1 == 0) ? (-1.0) : 1.0;
        float2 p = float2(((q.x * s) / w) * 0.115000002086162567138671875, q.y);
        float v = fast::clamp((p.y + 0.17499999701976776123046875) / 0.2700000107288360595703125, 0.0, 1.0);
        float d_1 = ((p.x - ((fast::max(_70.mT.x - 1.0, 0.0) * 0.100000001490116119384765625) * v)) - (0.0719999969005584716796875 + (0.104999996721744537353515625 * powr(v, 0.62000000476837158203125)))) * 0.800000011920928955078125;
        float param_5 = (d_1 - 0.0280000008642673492431640625) / 0.0240000002086162567138671875;
        h += ((fast::min((_70.nS.w * 0.800000011920928955078125) + (_70.cry.y * 0.25), 1.10000002384185791015625) * sin(v * 3.1415998935699462890625)) * (((-0.0130000002682209014892578125) * exp(((-d_1) * d_1) / 0.00023999999393709003925323486328125)) + (0.01200000010430812835693359375 * exp(-sq(param_5)))));
        float2 e_1 = float2(p.x - 0.23575000464916229248046875, p.y + 0.10999999940395355224609375);
        h += ((_70.nS.w * 0.039999999105930328369140625) * exp((-dot(e_1, e_1)) / 0.007000000216066837310791015625));
        float2 c = _70.eC[n_1].xy;
        float2 z = float2(dot(q - c, _70.eC[n_1].zw), dot(q - c, float2(-_70.eC[n_1].w, _70.eC[n_1].z)));
        float wx = _70.eD[n_1].x;
        float o = (z.x * s) / wx;
        float param_6 = (z.y - 0.039999999105930328369140625) / 0.0199999995529651641845703125;
        float param_7 = (z.y + 0.0460000000894069671630859375) / 0.0240000002086162567138671875;
        h += ((squeeze * ((0.01600000075995922088623046875 * exp(-sq(param_6))) + (0.01200000010430812835693359375 * exp(-sq(param_7))))) * exp(((-o) * o) * ((o < 0.0) ? 2.599999904632568359375 : 0.800000011920928955078125)));
        float f = z.y / fast::max((o * wx) + 0.00999999977648258209228515625, 0.0199999995529651641845703125);
        float far = smoothstep(0.85000002384185791015625, 1.14999997615814208984375, o) * (1.0 - smoothstep(1.14999997615814208984375, 1.60000002384185791015625, o));
        float param_8 = (f - 0.0199999995529651641845703125) / 0.0500000007450580596923828125;
        float param_9 = (f - 0.3400000035762786865234375) / 0.0599999986588954925537109375;
        float param_10 = (f + 0.300000011920928955078125) / 0.0599999986588954925537109375;
        h -= (((squeeze * 0.00449999980628490447998046875) * far) * ((exp(-sq(param_8)) + exp(-sq(param_9))) + exp(-sq(param_10))));
        if (n_1 == 0)
        {
            _772 = _70.bR;
        }
        else
        {
            _772 = _70.bL;
        }
        float4 b = _772;
        e_1 = (q - b.xy) - float2(0.0, (-_70.bA.x) - 0.04500000178813934326171875);
        float param_11 = (e_1.y + 0.02999999932944774627685546875) / 0.04500000178813934326171875;
        h += (((_70.bA.x * 0.0719999969005584716796875) * sin((e_1.y + ((e_1.x * e_1.x) * 2.0)) * 175.0)) * exp((((-e_1.x) * e_1.x) / 0.006000000052154064178466796875) - sq(param_11)));
    }
    float m = (_70.bR.x + _70.bL.x) * 0.5;
    float2 e_2 = q - float2(m, (((_70.bR.y + _70.bL.y) * 0.5) + 0.014999999664723873138427734375) - (_70.bA.x * 0.5));
    float param_12 = (abs(e_2.x) - 0.017999999225139617919921875) / 0.007000000216066837310791015625;
    h -= (((_70.bA.z * 0.00999999977648258209228515625) * exp(-sq(param_12))) * exp(((-e_2.y) * e_2.y) / 0.00120000005699694156646728515625));
    float2 e_3 = (q - _70.nS.xy) - float2(0.0, (-0.0599999986588954925537109375) * _70.nS.z);
    float param_13 = e_3.y + 0.085000000894069671630859375;
    h += (fast::max(_70.nS.z, 0.0) * (((0.0030000000260770320892333984375 * sin((e_3.y * 150.0) + ((e_3.x * e_3.x) * 900.0))) * exp(-(((e_3.x * e_3.x) / 0.001000000047497451305389404296875) + (sq(param_13) / 0.001000000047497451305389404296875)))) + (0.026000000536441802978515625 * exp((-dot(e_3, e_3)) / 0.0040000001899898052215576171875))));
    return h;
}

fragment foldsFragment_out foldsFragment(foldsFragment_in in [[stage_in]], constant Numbers& _70 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> geo [[texture(1)]], sampler noiseTSmplr [[sampler(0)]], sampler geoSmplr [[sampler(1)]])
{
    foldsFragment_out out = {};
    float2 param = float2(in.uv.x, 1.0 - in.uv.y) * _70.size;
    float param_1;
    float2 _962 = place(param, param_1, _70);
    float edge = param_1;
    float2 q = _962;
    if (edge < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float4 g4 = geo.sample(geoSmplr, in.uv, level(0.0));
    float cover = smoothstep(1.4500000476837158203125, 1.9500000476837158203125, g4.w);
    float e = 1.7999999523162841796875 / _70.fO.z;
    float h = 0.0;
    float2 g = float2(0.0);
    float2 z = q - float2(0.0, -0.100000001490116119384765625);
    if (dot(z, z) < 0.518400013446807861328125)
    {
        float2 param_2 = q;
        h = relief(param_2, _70, noiseT, noiseTSmplr);
        float2 param_3 = q + float2(e, 0.0);
        float2 param_4 = q + float2(0.0, e);
        g = float2(relief(param_3, _70, noiseT, noiseTSmplr) - h, relief(param_4, _70, noiseT, noiseTSmplr) - h) / float2(e);
        g /= float2(1.0 + (length(g) * 0.5));
    }
    float2 Lf = float2(dot(in.sun.xy, _70.fA.xy), dot(in.sun.xy, float2(-_70.fA.y, _70.fA.x)));
    float3 n = fast::normalize(float3(-g, 1.0));
    float d = (dot(n.xy, Lf) + (n.z * in.sun.z)) / in.sun.z;
    float sh = mix(1.0, fast::clamp(d, 0.119999997317790985107421875, 1.85000002384185791015625), 0.85000002384185791015625) * exp(fast::min(h, 0.0) * 22.0);
    float3 N = fast::normalize(float3((g4.xy * 0.85000002384185791015625) - (g * 0.60000002384185791015625), 0.3499999940395355224609375 + sqrt(fast::max(0.0, 1.0 - dot(g4.xy, g4.xy)))));
    out.o = float4(N.xy, mix(1.0, sh, edge), cover * edge);
    return out;
}
"""

    private val foldsFragment = MetalStage(
        text = FOLDS_FRAGMENT,
        entry = "foldsFragment",
        size = 416,
        numbers = mapOf(
            "other" to MetalNumbers(0, 4, count = 3, stride = 16),
            "size" to MetalNumbers(48, 2),
            "time" to MetalNumbers(56, 1),
            "fO" to MetalNumbers(64, 4),
            "fA" to MetalNumbers(80, 4),
            "fL" to MetalNumbers(96, 4),
            "mT" to MetalNumbers(112, 4),
            "mU" to MetalNumbers(128, 4),
            "hd" to MetalNumbers(144, 4),
            "ro" to MetalNumbers(160, 2),
            "bR" to MetalNumbers(176, 4),
            "bL" to MetalNumbers(192, 4),
            "bA" to MetalNumbers(208, 4),
            "nS" to MetalNumbers(224, 4),
            "eC" to MetalNumbers(240, 4, count = 2, stride = 16),
            "eS" to MetalNumbers(272, 4, count = 2, stride = 16),
            "eD" to MetalNumbers(304, 4, count = 2, stride = 16),
            "eB" to MetalNumbers(336, 4, count = 2, stride = 16),
            "gz" to MetalNumbers(368, 4),
            "cry" to MetalNumbers(384, 4),
            "fade" to MetalNumbers(400, 1),
        ),
        textures = mapOf("noiseT" to 0, "geo" to 1),
        samplers = mapOf("noiseT" to 0, "geo" to 1),
    )

    private const val BLOB_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct blobVertex_out
{
    float2 q [[user(locn0)]];
    float4 vb [[user(locn1)]];
    float2 vc [[user(locn2)]];
    float L [[user(locn3)]];
    float4 gl_Position [[position]];
};

struct blobVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
    float2 c [[attribute(2)]];
};

vertex blobVertex_out blobVertex(blobVertex_in in [[stage_in]], constant Numbers& _109 [[buffer(0)]], uint gl_VertexID [[vertex_id]])
{
    blobVertex_out out = {};
    float2 e = in.a.zw - in.a.xy;
    out.L = fast::max(length(e), 0.00999999977648258209228515625);
    float2 x = e / float2(out.L);
    float2 y = float2(-x.y, x.x);
    float2 k = float2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    float R = (fast::max(in.b.x, in.b.y) * 1.7000000476837158203125) + 1.5;
    out.q = float2(mix(-R, out.L + R, k.x), mix(-R, R, k.y));
    out.vb = in.b;
    out.vc = in.c;
    float2 p = (in.a.xy + (x * out.q.x)) + (y * out.q.y);
    out.gl_Position = float4(((p.x / _109.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _109.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val blobVertex = MetalStage(
        text = BLOB_VERTEX,
        entry = "blobVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 2)),
    )

    private const val BLOB_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct blobFragment_out
{
    float4 o [[color(0)]];
};

struct blobFragment_in
{
    float2 q [[user(locn0)]];
    float4 vb [[user(locn1), flat]];
    float2 vc [[user(locn2), flat]];
    float L [[user(locn3), flat]];
};

fragment blobFragment_out blobFragment(blobFragment_in in [[stage_in]], texture2d<float> noiseT [[texture(0)]], sampler noiseTSmplr [[sampler(0)]])
{
    blobFragment_out out = {};
    float h = fast::clamp(in.q.x / in.L, 0.0, 1.0);
    float r = (mix(in.vb.x, in.vb.y, h) * 1.7000000476837158203125) + 0.00999999977648258209228515625;
    float2 d = float2(in.q.x - (h * in.L), in.q.y) / float2(r);
    bool chain = in.vb.z > (-0.5);
    float k = fast::max(1.0 - dot(d, d), 0.0);
    k *= (k * in.vc.x);
    if (chain)
    {
        float c = fast::max(1.0 - ((in.q.y * in.q.y) / (r * r)), 0.0);
        float s = sqrt(c);
        float x0 = fast::clamp((-in.q.x) / r, -s, s);
        float x1 = fast::clamp((in.L - in.q.x) / r, -s, s);
        k = (0.9375 * in.vc.x) * (((((c * c) * x1) - ((((0.66670000553131103515625 * c) * x1) * x1) * x1)) + (((((0.20000000298023223876953125 * x1) * x1) * x1) * x1) * x1)) - ((((c * c) * x0) - ((((0.66670000553131103515625 * c) * x0) * x0) * x0)) + (((((0.20000000298023223876953125 * x0) * x0) * x0) * x0) * x0)));
    }
    float u = mix(in.vb.z, in.vb.w, h);
    float n = noiseT.sample(noiseTSmplr, float2(u, ((in.q.y / r) * 0.12999999523162841796875) + (u * 0.37000000476837158203125)), level(0.0)).x + (0.699999988079071044921875 * noiseT.sample(noiseTSmplr, float2((u * 2.2999999523162841796875) + 0.4000000059604644775390625, (in.q.y / r) * 0.300000011920928955078125), level(0.0)).y);
    float _222;
    if (chain)
    {
        float _228;
        if (in.vc.y > 0.0)
        {
            _228 = 0.449999988079071044921875;
        }
        else
        {
            _228 = 1.0 + in.vc.y;
        }
        _222 = _228;
    }
    else
    {
        _222 = 0.0;
    }
    k *= mix(1.0, 0.0500000007450580596923828125 + (1.14999997615814208984375 * n), _222);
    out.o = float4(k, (k * r) * 0.00999999977648258209228515625, k * fast::max(in.vc.y, 0.0), 0.0);
    return out;
}
"""

    private val blobFragment = MetalStage(
        text = BLOB_FRAGMENT,
        entry = "blobFragment",
        textures = mapOf("noiseT" to 0),
        samplers = mapOf("noiseT" to 0),
    )

    private const val PICTURE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 other[3];
    float2 size;
    float time;
    float4 fO;
    float4 fA;
    float4 fL;
    float4 mT;
    float4 mU;
    float4 hd;
    float2 ro;
    float4 bR;
    float4 bL;
    float4 bA;
    float4 nS;
    float4 eC[2];
    float4 eS[2];
    float4 eD[2];
    float4 eB[2];
    float4 gz;
    float4 cry;
    float fade;
    char _m21_pad[12];
    packed_float3 gate;
    float nearS;
};

struct pictureFragment_out
{
    float4 o [[color(0)]];
};

struct pictureFragment_in
{
    float4 key [[user(locn0), flat]];
    float4 sun [[user(locn1), flat]];
    float3 amb [[user(locn2), flat]];
    float2 uv [[user(locn4)]];
    float4 key1 [[user(locn5), flat]];
    float4 sun1 [[user(locn6), flat]];
    float3 amb1 [[user(locn7), flat]];
};

static inline __attribute__((always_inline))
float2 local(thread const float2& P, constant Numbers& _155)
{
    float2 d = (P - _155.fO.xy) / float2(_155.fO.z);
    return float2(dot(d, _155.fA.xy), dot(d, float2(-_155.fA.y, _155.fA.x)));
}

static inline __attribute__((always_inline))
float ownAt(thread const float2& p, thread const float& own, constant Numbers& _155)
{
    float a = 1.0;
    for (int j = 0; j < 3; j++)
    {
        if (_155.other[j].w > 0.0)
        {
            a *= mix(1.0, smoothstep(0.0, 0.100000001490116119384765625, (length(p - _155.other[j].xy) / fast::max(_155.other[j].z, 1.0)) - own), _155.other[j].w);
        }
    }
    return a;
}

static inline __attribute__((always_inline))
float waterHeight(thread const float4& w, constant Numbers& _155)
{
    float s = fast::min(w.x, 1.0);
    float m = 1.7000000476837158203125 * sqrt(fast::max(1.0 - sqrt(s), 0.0));
    float kr = w.y * 100.0;
    float R = kr / fast::max(w.x, 0.0199999995529651641845703125);
    float fo = fast::min(w.z / fast::max(w.x, 0.0199999995529651641845703125), 1.0);
    float _3088;
    if (m < 1.0)
    {
        _3088 = sqrt(1.0 - (m * m));
    }
    else
    {
        _3088 = 0.0;
    }
    return mix(R * (_3088 + (0.550000011920928955078125 * log(fast::max(w.x, 1.0)))), (kr * 0.62000000476837158203125) / (1.0 + ((kr / _155.nearS) * 10.0)), fo);
}

static inline __attribute__((always_inline))
float2 headBack(thread const float2& q, constant Numbers& _155)
{
    float2 e = q - float2(0.0, -0.25);
    float g = 1.0 - smoothstep(0.4199999868869781494140625, 1.12000000476837158203125, length(e * float2(0.949999988079071044921875, 0.819999992847442626953125)));
    return q - (((_155.hd.xy + (e * _155.hd.zw)) + (float2(0.64999997615814208984375 - q.y, q.x) * _155.ro.x)) * g);
}

static inline __attribute__((always_inline))
float2 place(thread const float2& P, thread float& edge, constant Numbers& _155)
{
    float2 param = P;
    float2 q = local(param, _155);
    float r = length(q - float2(0.0, -0.2199999988079071044921875));
    edge = 1.0 - smoothstep(0.800000011920928955078125, 1.12000000476837158203125, r);
    if (edge > 0.0)
    {
        float2 param_1 = P;
        float param_2 = r / fast::max(_155.fade, 0.001000000047497451305389404296875);
        edge *= ownAt(param_1, param_2, _155);
    }
    float2 _1469;
    if (edge < 0.0040000001899898052215576171875)
    {
        _1469 = q;
    }
    else
    {
        float2 param_3 = q;
        _1469 = mix(q, headBack(param_3, _155), float2(edge));
    }
    return _1469;
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 shot(thread float2& P, constant Numbers& _155, thread float2& uv, texture2d<float> cam, sampler camSmplr)
{
    float m = fast::clamp(distance(P, float2(uv.x, 1.0 - uv.y) * _155.size) - 0.5, 0.0, 4.0);
    float2 low = step(P, float2(m));
    float2 high = step(_155.size - float2(m), P);
    P = mix(mix(P, float2(2.0 * m) - P, low), ((_155.size - float2(m)) * 2.0) - P, high);
    float3 param = cam.sample(camSmplr, float2(P.x / _155.size.x, 1.0 - (P.y / _155.size.y)), level(0.0)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
bool central(thread const float2& q)
{
    float2 e = q - float2(0.0, -0.20000000298023223876953125);
    return dot(e, e) < 0.38440001010894775390625;
}

static inline __attribute__((always_inline))
float2 lids(thread const int& i, thread const float2& q, thread float4& r, constant Numbers& _155)
{
    r = float4(0.0, -1.0, 0.0, 0.0);
    float2 a = _155.eC[i].zw;
    float2 b = float2(-a.y, a.x);
    float2 d = q - _155.eC[i].xy;
    float u = dot(d, a);
    float v = dot(d, b);
    if (((u * u) + (v * v)) > 0.119999997317790985107421875)
    {
        return q;
    }
    float4 s = _155.eS[i];
    float4 k = _155.eD[i];
    float x = u / k.x;
    float f0 = fast::max(1.0 - (x * x), 0.0);
    float fd = powr(fast::max(f0, 9.9999997473787516355514526367188e-06), k.w);
    float up = (-k.y) * fd;
    float lo = k.z * fd;
    float us = u * mix(1.0, s.x / k.x, exp((-((u * u) + (v * v))) * 36.0));
    float xs = us / s.x;
    float fs = fast::max(1.0 - (xs * xs), 0.0);
    float mg = s.w * powr(fs, 0.3499999940395355224609375);
    float su = -((s.y * fs) + mg);
    float sl = (s.z * fs) + mg;
    float vs = v;
    float g = (((k.w * powr(fast::max(f0, 0.02999999932944774627685546875), k.w - 1.0)) * 2.0) * abs(x)) / k.x;
    float e = fast::min((v - up) / sqrt(1.0 + (((g * g) * k.y) * k.y)), (lo - v) / sqrt(1.0 + (((g * g) * k.z) * k.z)));
    if (f0 <= 0.0)
    {
        e = (-length(float2((abs(x) - 1.0) * k.x, v))) - 0.001000000047497451305389404296875;
    }
    float xw = x * 0.699999988079071044921875;
    float fw = fast::max(1.0 - (xw * xw), 0.0);
    fw = ((fw * fw) * fw) * 1.25;
    if (v < up)
    {
        float B = -(fast::max(s.y, k.y) + 0.125);
        float t = fast::clamp((v - up) / (B - up), 0.0, 1.0);
        vs = v + (((mix(su - up, (k.y - s.y) * fast::min(fw, 1.0), smoothstep(0.0, 0.300000011920928955078125 * (0.119999997317790985107421875 + (0.87999999523162841796875 * f0)), t)) * (1.0 - t)) * (1.0 - t)) * (1.0 + (2.0 * t)));
    }
    else
    {
        if (v > lo)
        {
            float B_1 = fast::max(s.z, k.z) + 0.10999999940395355224609375;
            float t_1 = fast::clamp((v - lo) / (B_1 - lo), 0.0, 1.0);
            vs = v + (((mix(sl - lo, (s.z - k.z) * fast::min(fw, 1.0), smoothstep(0.0, 0.300000011920928955078125 * (0.119999997317790985107421875 + (0.87999999523162841796875 * f0)), t_1)) * (1.0 - t_1)) * (1.0 - t_1)) * (1.0 + (2.0 * t_1)));
        }
        else
        {
            float y = (v - up) / fast::max(lo - up, 9.9999997473787516355514526367188e-05);
            float k1 = ((f0 * 4.0) * y) * (1.0 - y);
            float2 _731;
            if (i == 0)
            {
                _731 = _155.gz.xy;
            }
            else
            {
                _731 = _155.gz.zw;
            }
            float2 z = _731;
            vs = mix(su, sl, y) - (z.y * k1);
            us -= (z.x * k1);
        }
    }
    float ins = smoothstep(-0.89999997615814208984375, 0.89999997615814208984375, e * _155.fO.z) * smoothstep(0.0040000001899898052215576171875, 0.01400000043213367462158203125, lo - up);
    r = float4(ins, e, x, (v - (0.5 * (up + lo))) / fast::max(0.5 * (lo - up), 0.00200000009499490261077880859375));
    return (_155.eC[i].xy + (a * us)) + (b * vs);
}

static inline __attribute__((always_inline))
float4 lens(thread const float2& q, constant Numbers& _155)
{
    float x = q.x;
    float _199;
    if (x > 0.0)
    {
        _199 = _155.fA.w;
    }
    else
    {
        _199 = _155.fA.z;
    }
    float w = _199 * _155.mT.x;
    float t = fast::min(abs(x) / w, 1.0);
    float i2 = 1.0 - (t * t);
    float _227;
    if (x > 0.0)
    {
        _227 = _155.fL.w;
    }
    else
    {
        _227 = _155.fL.z;
    }
    float c = _227 + _155.mU.x;
    float m = powr(fast::max(i2, 0.0), _155.mT.w);
    float tr = (_155.mU.z * (sin((x * 41.0) + (_155.time * 61.0)) + (0.699999988079071044921875 * sin((x * 23.0) - (_155.time * 47.0))))) * i2;
    float wv = _155.ro.y * i2;
    return float4(((c + ((_155.mT.y - c) * powr(fast::max(i2, 0.0), mix(1.0, _155.mT.w, 0.60000002384185791015625)))) + (tr * 0.4000000059604644775390625)) + ((wv * sin((x * 15.0) + (_155.time * 31.0))) * 0.550000011920928955078125), ((c + ((_155.mT.z - c) * m)) + tr) + (wv * sin((x * 17.0) - (_155.time * 36.0))), t, m);
}

static inline __attribute__((always_inline))
float2 warp(thread float2& q, thread float4& r0, thread float4& r1, constant Numbers& _155)
{
    r1 = float4(0.0, -1.0, 0.0, 0.0);
    r0 = float4(0.0, -1.0, 0.0, 0.0);
    float2 param = q;
    if (central(param))
    {
        float4 _833;
        for (int n = 0; n < 2; n++)
        {
            if (n == 0)
            {
                _833 = _155.bR;
            }
            else
            {
                _833 = _155.bL;
            }
            float4 b = _833;
            float2 d = (q - b.xy) - float2(0.0, (-0.550000011920928955078125) * _155.bA.x);
            float g = exp((((-d.x) * d.x) / 0.0068000000901520252227783203125) - ((d.y * d.y) / ((d.y < 0.0) ? 0.01600000075995922088623046875 : 0.00340000004507601261138916015625)));
            q.y += (_155.bA.x * g);
            q.x += (((((n == 0) ? (-1.0) : 1.0) * _155.bA.z) * 0.0199999995529651641845703125) * g);
            d = q - b.zw;
            g = exp((((-d.x) * d.x) / 0.006000000052154064178466796875) - ((d.y * d.y) / ((d.y < 0.0) ? 0.01400000043213367462158203125 : 0.0040000001899898052215576171875)));
            q.y -= (_155.bA.y * g);
        }
        for (int n_1 = 0; n_1 < 2; n_1++)
        {
            float2 d_1 = q - _155.eC[n_1].xy;
            float w = dot(d_1, d_1);
            float g_1 = exp(((-w) * w) / 0.00052000000141561031341552734375);
            q -= ((d_1 * _155.eB[n_1].x) * g_1);
        }
        int param_1 = 0;
        float2 param_2 = q;
        float4 param_3;
        float2 _978 = lids(param_1, param_2, param_3, _155);
        r0 = param_3;
        q = _978;
        int param_4 = 1;
        float2 param_5 = q;
        float4 param_6;
        float2 _984 = lids(param_4, param_5, param_6, _155);
        r1 = param_6;
        q = _984;
        float2 e = (q - _155.nS.xy) - float2(0.0, (-0.04500000178813934326171875) * _155.nS.z);
        float g_2 = exp((-dot(e * float2(1.0, 0.85000002384185791015625), e * float2(1.0, 0.85000002384185791015625))) / 0.007000000216066837310791015625);
        q.x -= (((e.x * 0.3400000035762786865234375) * _155.nS.z) * g_2);
        q.y += ((((e.y * 0.449999988079071044921875) + 0.0419999994337558746337890625) * _155.nS.z) * g_2);
        float _1050;
        for (int n_2 = 0; n_2 < 2; n_2++)
        {
            if (n_2 == 0)
            {
                _1050 = -_155.fA.z;
            }
            else
            {
                _1050 = _155.fA.w;
            }
            float w_1 = _1050;
            float2 e_1 = q - float2(w_1 * 2.0499999523162841796875, -0.100000001490116119384765625);
            float g_3 = exp((-dot(e_1, e_1)) / 0.013500000350177288055419921875);
            q -= (((e_1 * 0.300000011920928955078125) * _155.nS.w) * g_3);
            q.y += ((0.017999999225139617919921875 * _155.nS.w) * g_3);
        }
    }
    float s = (q.x > 0.0) ? 1.0 : (-1.0);
    float _1105;
    if (s > 0.0)
    {
        _1105 = _155.fA.w;
    }
    else
    {
        _1105 = _155.fA.z;
    }
    float w_2 = _1105;
    float wo = w_2 * _155.mT.x;
    float a = abs(q.x);
    float _1126;
    if (s > 0.0)
    {
        _1126 = _155.fL.w;
    }
    else
    {
        _1126 = _155.fL.z;
    }
    float cs = _1126;
    float2 param_7 = q;
    float4 l = lens(param_7, _155);
    float t2 = l.z * l.z;
    float out1 = fast::max(fast::max(l.x - q.y, q.y - l.y), 0.0);
    float _1164;
    if (q.y < l.x)
    {
        _1164 = smoothstep(0.02999999932944774627685546875, 0.2199999988079071044921875, out1);
    }
    else
    {
        _1164 = smoothstep(0.02999999932944774627685546875, 0.20999999344348907470703125, out1);
    }
    float gy = 1.0 - _1164;
    float _1180;
    if (a < wo)
    {
        _1180 = mix(a, a / _155.mT.x, gy);
    }
    else
    {
        _1180 = a + (((w_2 - wo) * (1.0 - smoothstep(wo, wo + 0.23999999463558197021484375, a))) * gy);
    }
    float xs = _1180;
    float su = mix(_155.fL.x, cs, t2);
    float sl = mix(_155.fL.y, cs, t2);
    float hx = 1.0 - smoothstep(wo, wo * 2.2000000476837158203125, a);
    float y = q.y;
    if (q.y < l.x)
    {
        float d_2 = l.x - q.y;
        y = q.y + (((su - l.x) * (1.0 - smoothstep(0.01200000010430812835693359375, 0.1500000059604644775390625, d_2))) * hx);
    }
    else
    {
        if (q.y > l.y)
        {
            float d_3 = q.y - l.y;
            float fat = (((d_3 * _155.mU.y) * exp(((-d_3) * d_3) / 0.0030000000260770320892333984375)) * hx) * (1.0 - t2);
            float i2 = fast::max(1.0 - ((a * a) / ((wo * wo) * 1.7000000476837158203125)), 0.0);
            float c0 = cs + _155.mU.x;
            float ls = c0 + (((_155.mT.z - c0) * i2) * (2.0 - i2));
            float ss = cs + (((_155.fL.y - cs) * i2) * (2.0 - i2));
            float aw = smoothstep(0.004999999888241291046142578125, 0.100000001490116119384765625, d_3);
            ls = mix(l.y, ls, aw);
            d_3 = fast::max(q.y - ls, 0.0);
            float jaw = (_155.fL.y - _155.mT.z) * (1.0 - smoothstep(0.25, 0.579999983310699462890625, a));
            float lip = (mix(sl, ss, aw) - ls) * hx;
            float sh = mix(lip, jaw, smoothstep(0.0, 0.23999999463558197021484375, d_3));
            y = (q.y - fat) + (sh * (1.0 - smoothstep(_155.fO.w * 0.800000011920928955078125, _155.fO.w + 0.300000011920928955078125, d_3)));
        }
        else
        {
            y = mix(su, sl, (q.y - l.x) / fast::max(l.y - l.x, 9.9999997473787516355514526367188e-05));
        }
    }
    return float2(s * xs, y);
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 mirror(thread const float3& R, thread const float& l, texture2d<float> room, sampler roomSmplr)
{
    float3 h = fast::normalize(R + float3(0.0, 0.0, 1.019999980926513671875));
    return room.sample(roomSmplr, ((h.xy * 0.5) + float2(0.5)), level(l)).xyz;
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float3 inside(thread const float2& q, thread const float4& l, thread const float3& K, constant Numbers& _155, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float H = fast::max(_155.mT.z - _155.mT.y, 0.001000000047497451305389404296875);
    float v = (q.y - _155.mT.y) / H;
    float _1595;
    if (q.x > 0.0)
    {
        _1595 = _155.fA.w;
    }
    else
    {
        _1595 = _155.fA.z;
    }
    float x = q.x / (_1595 * _155.mT.x);
    float op = smoothstep(0.039999999105930328369140625, 0.12999999523162841796875, H);
    float dU = q.y - l.x;
    float dL = l.y - q.y;
    float3 hv = fast::normalize(sun.xyz + float3(0.0, 0.0, 1.0));
    float3 A = (amb * 0.800000011920928955078125) + (K * 0.20000000298023223876953125);
    float r = length(float2(x * 1.019999980926513671875, (v - 0.4199999868869781494140625) * 1.64999997615814208984375));
    float3 c = ((((A * float3(0.3400000035762786865234375, 0.0500000007450580596923828125, 0.04500000178813934326171875)) + (K * float3(0.12999999523162841796875, 0.01400000043213367462158203125, 0.01200000010430812835693359375))) * smoothstep(0.180000007152557373046875, 1.0, r)) * (0.25 + (0.89999997615814208984375 * smoothstep(0.1500000059604644775390625, 0.89999997615814208984375, v)))) * (0.550000011920928955078125 + (0.89999997615814208984375 * noiseT.sample(noiseTSmplr, float2(x * 0.3499999940395355224609375, q.y * 3.0), level(1.0)).y));
    float sw = (0.04500000178813934326171875 * sin(_155.time * 39.59999847412109375)) * _155.mU.w;
    float hang = 0.37000000476837158203125 + (0.02999999932944774627685546875 * sin(_155.time * 38.0));
    float y0 = fast::max((v - hang) + 0.070000000298023223876953125, 0.0);
    float ux = (x - (sw * smoothstep(0.100000001490116119384765625, 0.4000000059604644775390625, v))) / mix(0.085000000894069671630859375, 0.115000002086162567138671875, smoothstep(0.20000000298023223876953125, 0.36000001430511474609375, v));
    float k = fast::max((1.0 - (ux * ux)) - ((y0 * y0) / 0.00559999980032444000244140625), 0.0) * step(0.0500000007450580596923828125, v);
    float z = sqrt(k);
    float3 n = fast::normalize(float3(ux, y0 * 8.0, z + 0.20000000298023223876953125));
    float3 u = (float3(0.5, 0.100000001490116119384765625, 0.0900000035762786865234375) * ((A * 0.550000011920928955078125) + ((K * fast::max((dot(n, sun.xyz) * 0.699999988079071044921875) + 0.300000011920928955078125, 0.0)) * 0.4000000059604644775390625))) * smoothstep(0.0199999995529651641845703125, 0.3400000035762786865234375, v + 0.0199999995529651641845703125);
    u += ((K * 0.300000011920928955078125) * powr(fast::max(dot(n, hv), 0.0), 44.0));
    c = mix(c, u, float3(smoothstep(0.0, 0.25, k) * op));
    float wob = (0.02999999932944774627685546875 * sin((_155.time * 43.0) + (x * 5.0))) * op;
    float tw = 1.0 - powr(abs(x) / 0.7599999904632568359375, 2.599999904632568359375);
    float top = mix(1.0, (0.61000001430511474609375 - (0.0500000007450580596923828125 * cos(x * 4.0))) + wob, sqrt(fast::max(tw, 0.0)));
    float d = (v - top) * H;
    if (tw > 0.0)
    {
        float g = smoothstep(-0.001000000047497451305389404296875, 0.0040000001899898052215576171875, d);
        float y = fast::clamp(d / 0.0599999986588954925537109375, 0.0, 1.0);
        float4 tx = noiseT.sample(noiseTSmplr, (q * float2(9.0, 7.0)), level(1.0));
        float3 n_1 = fast::normalize(float3(((x * 0.800000011920928955078125) - (((x / (abs(x) + 0.070000000298023223876953125)) * 0.60000002384185791015625) * exp((-abs(x)) * 9.0))) + ((tx.y - 0.5) * 0.699999988079071044921875), (((-(1.0 - y)) * 1.2000000476837158203125) + (0.25 * y)) + ((tx.z - 0.5) * 0.60000002384185791015625), 0.75));
        float3 t = ((float3(0.4699999988079071044921875, 0.125, 0.115000002086162567138671875) * ((A * 0.800000011920928955078125) + ((K * fast::max((dot(n_1, sun.xyz) * 0.75) + 0.25, 0.0)) * 0.949999988079071044921875))) * (0.7200000286102294921875 + (0.550000011920928955078125 * tx.x))) * mix(0.1599999964237213134765625, 1.0, smoothstep(-0.0199999995529651641845703125, 0.085000000894069671630859375, d + 0.01200000010430812835693359375));
        t += ((K * ((0.3400000035762786865234375 * powr(fast::max(dot(n_1, hv), 0.0), 30.0)) * (0.300000011920928955078125 + (0.699999988079071044921875 * tx.x)))) * smoothstep(0.0, 0.039999999105930328369140625, d));
        c = mix(c, t, float3(g * op));
    }
    float a = abs(x);
    float z_1 = a * 5.599999904632568359375;
    float f = fract(z_1) - 0.5;
    float ed = (0.01899999938905239105224609375 * (1.0 - ((0.699999988079071044921875 * x) * x))) * op;
    float lo = (dL - ed) + (((0.0035000001080334186553955078125 * f) * f) * 4.0);
    float param = 0.7400000095367431640625;
    float param_1 = 0.60000002384185791015625;
    float param_2 = a;
    float k_1 = (1.0 - smoothstep(-0.002199999988079071044921875, 0.0013999999500811100006103515625, lo)) * stepDown(param, param_1, param_2);
    float3 t_1 = (((float3(0.699999988079071044921875, 0.60000002384185791015625, 0.4799999892711639404296875) * ((A * 0.64999997615814208984375) + (K * 0.3400000035762786865234375))) * (1.0 - (0.60000002384185791015625 * exp(((-(abs(f) - 0.5)) * (abs(f) - 0.5)) / 0.0040000001899898052215576171875)))) * mix(0.550000011920928955078125, 1.0, smoothstep(0.0, 0.00999999977648258209228515625, dL))) * (1.0 - ((0.5 * x) * x));
    float param_3 = 0.02999999932944774627685546875;
    float param_4 = 0.01200000010430812835693359375;
    float param_5 = dL;
    float param_6 = 0.800000011920928955078125;
    float param_7 = 0.5;
    float param_8 = a;
    c = mix(c * (1.0 - (((0.449999988079071044921875 * stepDown(param_3, param_4, param_5)) * stepDown(param_6, param_7, param_8)) * op)), t_1, float3(k_1));
    float a_1 = abs(x);
    float z_2 = (a_1 * 3.849999904632568359375) * (1.0 + (0.2800000011920928955078125 * a_1));
    float id = floor(z_2);
    float f_1 = fract(z_2) - 0.5;
    float _2072;
    if (id == 1.0)
    {
        _2072 = 0.89999997615814208984375;
    }
    else
    {
        _2072 = (id == 2.0) ? 1.0299999713897705078125 : 1.0;
    }
    float ed_1 = (0.034000001847743988037109375 * (1.0 - ((0.4199999868869781494140625 * x) * x))) * _2072;
    float lo_1 = (dU - ed_1) + (0.0074999998323619365692138671875 * powr(abs(f_1) * 2.0, 3.5));
    float param_9 = 0.98500001430511474609375;
    float param_10 = 0.86000001430511474609375;
    float param_11 = a_1;
    float k_2 = (1.0 - smoothstep(-0.002199999988079071044921875, 0.0013999999500811100006103515625, lo_1)) * stepDown(param_9, param_10, param_11);
    float3 n_2 = fast::normalize(float3(((f_1 * 1.2999999523162841796875) * sign(x)) + (x * 0.800000011920928955078125), ((dU / ed_1) - 0.449999988079071044921875) * 0.60000002384185791015625, 1.0));
    float gap = abs(f_1) - 0.5;
    float3 t_2 = (((mix(float3(0.800000011920928955078125, 0.7200000286102294921875, 0.60000002384185791015625), float3(0.86000001430511474609375, 0.829999983310699462890625, 0.7799999713897705078125), float3(smoothstep(0.20000000298023223876953125, 0.89999997615814208984375, dU / ed_1))) * ((A * 0.699999988079071044921875) + ((K * fast::max((dot(n_2, sun.xyz) * 0.75) + 0.25, 0.0)) * 0.7200000286102294921875))) * (1.0 - (0.550000011920928955078125 * exp(((-gap) * gap) / 0.002199999988079071044921875)))) * mix(0.4199999868869781494140625, 1.0, smoothstep(0.0, ed_1 * 0.75, dU))) * (1.0 - ((0.550000011920928955078125 * x) * x));
    t_2 += ((K * 0.4199999868869781494140625) * powr(fast::max(dot(n_2, hv), 0.0), 50.0));
    c = mix(c, t_2, float3(k_2 * op));
    return (c * mix(0.36000001430511474609375, 1.0, smoothstep(0.0, 0.017999999225139617919921875, dU))) * mix(0.5, 1.0, smoothstep(0.0, 0.00999999977648258209228515625, dL));
}

static inline __attribute__((always_inline))
float3 person(thread const float2& P, constant Numbers& _155, texture2d<float> room, sampler roomSmplr, thread float2& uv, texture2d<float> cam, sampler camSmplr, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, thread float4& key, texture2d<float> folds, sampler foldsSmplr)
{
    float2 param = P;
    float param_1;
    float2 _2208 = place(param, param_1, _155);
    float edge = param_1;
    float2 q = _2208;
    if (edge < 0.0040000001899898052215576171875)
    {
        float2 param_2 = P;
        float3 _2216 = shot(param_2, _155, uv, cam, camSmplr);
        return _2216;
    }
    float S = _155.fO.z;
    float2 ex = _155.fA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 param_3 = q;
    float4 param_4;
    float4 param_5;
    float2 _2240 = warp(param_3, param_4, param_5, _155);
    float4 r0 = param_4;
    float4 r1 = param_5;
    float2 s = mix(q, _2240, float2(edge));
    float2 param_6 = _155.fO.xy + (((ex * s.x) + (ey * s.y)) * S);
    float3 _2263 = shot(param_6, _155, uv, cam, camSmplr);
    float3 c = _2263;
    float3 K = key.xyz;
    float4 sk = folds.sample(foldsSmplr, float2(P.x / _155.size.x, 1.0 - (P.y / _155.size.y)), level(0.0));
    float2 param_7 = q;
    float4 l = lens(param_7, _155);
    float in1 = fast::min(q.y - l.x, l.y - q.y);
    float hole = ((smoothstep(-1.0, 1.0, in1 * S) * smoothstep(0.0, 0.006000000052154064178466796875, l.y - l.x)) * _155.mU.w) * edge;
    float ins = fast::max(r0.x, r1.x);
    float bare = (1.0 - ins) * (1.0 - hole);
    c *= mix(float3(1.0), powr(float3(fast::max(sk.z, 0.0199999995529651641845703125)), float3(0.800000011920928955078125, 1.059999942779541015625, 1.12000000476837158203125)), float3(bare));
    float2 param_8 = q;
    if (central(param_8))
    {
        float red = 0.0;
        float2 z = q - _155.nS.xy;
        red += exp((-dot(z, z)) / 0.004999999888241291046142578125);
        float _2391;
        for (int n = 0; n < 2; n++)
        {
            z = (q - _155.eC[n].xy) - float2(0.0, 0.014999999664723873138427734375);
            red += (0.75 * exp((-dot(z, z)) / 0.01200000010430812835693359375));
            if (n == 0)
            {
                _2391 = -_155.fA.z;
            }
            else
            {
                _2391 = _155.fA.w;
            }
            z = (q - (float2(_2391, 0.0) * 2.099999904632568359375)) - float2(0.0, -0.100000001490116119384765625);
            red += (0.60000002384185791015625 * exp((-dot(z, z)) / 0.010999999940395355224609375));
        }
        red = ((fast::min(red, 1.0) * _155.cry.x) * edge) * bare;
        float3 param_9 = c;
        float L = lum(param_9);
        c = mix(c, (float3(L) * float3(1.75, 0.699999988079071044921875, 0.680000007152557373046875)) + (c * float3(0.180000007152557373046875, 0.0, 0.0)), float3(red * 0.5));
    }
    float2 _2632;
    for (int i = 0; i < 2; i++)
    {
        float4 r = select(r1, r0, bool4(i == 0));
        if (r.x <= 0.0)
        {
            continue;
        }
        float4 B = _155.eB[i];
        float wy = r.w;
        float tr = (sin((_155.time * 52.0) + (float(i) * 2.0)) * 0.5) + (sin((_155.time * 71.0) + 1.0) * 0.5);
        float sA = smoothstep(0.0, 0.01200000010430812835693359375, r.y);
        c *= mix(1.0, (0.550000011920928955078125 + (0.449999988079071044921875 * sA)) * 1.12000000476837158203125, B.w * r.x);
        float2 p = float2(r.z * _155.eD[i].x, (wy * (_155.eD[i].y + _155.eD[i].z)) * 0.5) / float2(0.078000001609325408935546875);
        float4 nz = noiseT.sample(noiseTSmplr, ((p * 0.10999999940395355224609375) + float2(_155.time * 0.070000000298023223876953125, (-_155.time) * 0.0500000007450580596923828125)), level(1.0));
        float3 N = fast::normalize(float3(((p * 0.800000011920928955078125) + ((nz.xy - float2(0.5)) * 0.2199999988079071044921875)) + (float2(tr, -tr) * 0.02999999932944774627685546875), 1.0));
        N = float3(N.xy, sqrt(fast::max(1.0 - dot(N.xy, N.xy), 0.0)));
        float3 R = reflect(float3(0.0, 0.0, -1.0), N);
        float3 param_10 = R;
        float param_11 = 3.400000095367431640625;
        float3 m = mirror(param_10, param_11, room, roomSmplr);
        c += ((((m * 0.054999999701976776123046875) * B.w) * r.x) * smoothstep(0.00200000009499490261077880859375, 0.01200000010430812835693359375, r.y));
        float hx = sign(sun.x + 0.00999999977648258209228515625);
        if (i == 0)
        {
            _2632 = _155.gz.xy;
        }
        else
        {
            _2632 = _155.gz.zw;
        }
        float2 z_1 = (((((p - float2(hx * 0.189999997615814208984375, -0.12999999523162841796875)) - (float2(tr, -tr) * 0.02199999988079071044921875)) - ((nz.xy - float2(0.5)) * 0.0500000007450580596923828125)) - (_2632 * 3.400000095367431640625)) / float2(0.1500000059604644775390625, 0.16500000655651092529296875)) / float2(1.0 + (0.07999999821186065673828125 * tr));
        z_1.x += ((z_1.y * 0.180000007152557373046875) * hx);
        float bent = powr(abs((z_1.x * z_1.x) * z_1.x) + abs((z_1.y * z_1.y) * z_1.y), 0.333000004291534423828125);
        c += (((((((K * 1.35000002384185791015625) + float3(0.07999999821186065673828125)) * (1.0 - smoothstep(0.449999988079071044921875, 1.2000000476837158203125, bent))) * (0.800000011920928955078125 + ((0.20000000298023223876953125 * z_1.y) * (-1.0)))) * B.w) * r.x) * smoothstep(0.0, 0.008000000379979610443115234375, r.y));
        z_1 = (p - float2((-sign(sun.x + 0.00999999977648258209228515625)) * 0.2599999904632568359375, 0.3400000035762786865234375 - (tr * 0.02999999932944774627685546875))) / float2(0.17000000178813934326171875, 0.085000000894069671630859375);
        c += ((((((K * 0.89999997615814208984375) + float3(0.0500000007450580596923828125)) * exp((-dot(z_1, z_1)) * 1.39999997615814208984375)) * 0.550000011920928955078125) * B.w) * r.x);
        float top = ((1.0 - (B.z * 0.560000002384185791015625)) + ((0.100000001490116119384765625 * (nz.z - 0.5)) * B.z)) + ((0.039999999105930328369140625 * sin((r.z * 7.0) + (_155.time * 19.0))) * B.z);
        float pool = smoothstep(top - 0.0599999986588954925537109375, top + 0.0599999986588954925537109375, wy) * step(0.00999999977648258209228515625, B.z);
        float param_12 = 0.949999988079071044921875;
        float param_13 = 0.3499999940395355224609375;
        float param_14 = abs(r.z);
        float bead = (exp(((-(wy - top)) * (wy - top)) / 0.0040000001899898052215576171875) * stepDown(param_12, param_13, param_14)) * smoothstep(0.300000011920928955078125, 0.75, nz.y + ((0.25 * sign(sun.x)) * r.z));
        c = mix(c, ((c * 1.2999999523162841796875) + (K * (0.04500000178813934326171875 + (0.75 * bead)))) + (amb * 0.02999999932944774627685546875), float3((pool * r.x) * fast::min(B.z * 4.0, 1.0)));
    }
    float2 param_15 = q;
    if (central(param_15))
    {
        for (int i_1 = 0; i_1 < 2; i_1++)
        {
            float4 r_1 = select(r1, r0, bool4(i_1 == 0));
            float2 z_2 = q - _155.eC[i_1].xy;
            float v = dot(z_2, float2(-_155.eC[i_1].w, _155.eC[i_1].z));
            float param_16 = (v - (_155.eD[i_1].z * fast::max(1.0 - (r_1.z * r_1.z), 0.0))) / 0.0074999998323619365692138671875;
            float param_17 = 1.0499999523162841796875;
            float param_18 = 0.85000002384185791015625;
            float param_19 = abs(r_1.z);
            c *= (1.0 - (((((_155.eB[i_1].y * edge) * 0.800000011920928955078125) * exp(-sq(param_16))) * stepDown(param_17, param_18, param_19)) * step(-0.4000000059604644775390625, r_1.y)));
        }
    }
    if (hole > 0.0)
    {
        float2 param_20 = q;
        float4 param_21 = l;
        float3 param_22 = K;
        c = mix(c, inside(param_20, param_21, param_22, _155, sun, amb, noiseT, noiseTSmplr), float3(hole));
    }
    if (_155.gate[1u] > 0.00999999977648258209228515625)
    {
        float4 nz_1 = noiseT.sample(noiseTSmplr, ((q * float2(3.099999904632568359375, 1.2999999523162841796875)) + float2(0.0, (-_155.time) * 0.0599999986588954925537109375)), level(1.0));
        float3 N_1 = float3(sk.xy, sqrt(fast::max(1.0 - dot(sk.xy, sk.xy), 0.0)));
        N_1 = fast::normalize(N_1 + (float3(nz_1.xy - float2(0.5), 0.0) * 0.3499999940395355224609375));
        float3 param_23 = reflect(float3(0.0, 0.0, -1.0), N_1);
        float param_24 = 2.599999904632568359375;
        float3 m_1 = mirror(param_23, param_24, room, roomSmplr);
        float w = (_155.gate[1u] * sk.w) * bare;
        float f = 1.0 - fast::max(N_1.z, 0.0);
        f *= f;
        float3 param_25 = c;
        c = (c * (1.0 - (0.14000000059604644775390625 * w))) + ((((m_1 * (0.02999999932944774627685546875 + ((0.4000000059604644775390625 * f) * f))) * w) * (0.449999988079071044921875 + (0.3499999940395355224609375 * smoothstep(0.20000000298023223876953125, 0.800000011920928955078125, nz_1.z)))) * fast::clamp(lum(param_25) * 9.0, 0.0599999986588954925537109375, 1.0));
    }
    float3 _3039;
    if (_155.fade < 1.0)
    {
        float2 param_26 = P;
        float3 _3044 = shot(param_26, _155, uv, cam, camSmplr);
        _3039 = mix(_3044, c, float3(_155.fade));
    }
    else
    {
        _3039 = c;
    }
    return _3039;
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _155 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> cam [[texture(1)]], texture2d<float> folds [[texture(2)]], texture2d<float> wet [[texture(3)]], texture2d<float> room [[texture(4)]], sampler noiseTSmplr [[sampler(0)]], sampler camSmplr [[sampler(1)]], sampler foldsSmplr [[sampler(2)]], sampler wetSmplr [[sampler(3)]], sampler roomSmplr [[sampler(4)]])
{
    pictureFragment_out out = {};
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _155.size;
    float2 P1 = P;
    float4 w0 = float4(0.0);
    float cov = 0.0;
    float film = 0.0;
    float hgt = 0.0;
    float S = _155.nearS;
    float shade = 0.0;
    float3 N = float3(0.0, 0.0, 1.0);
    float3 K = in.key1.xyz;
    bool _3149 = _155.gate[2u] > 0.5;
    bool _3166;
    if (_3149)
    {
        float2 param = P;
        float2 param_1 = P;
        float param_2 = length(local(param, _155) - float2(0.0, -0.2199999988079071044921875)) / fast::max(_155.fade, 0.001000000047497451305389404296875);
        _3166 = ownAt(param_1, param_2, _155) <= 0.0;
    }
    else
    {
        _3166 = _3149;
    }
    if (_3166)
    {
        discard_fragment();
    }
    if (_155.gate[0u] > 0.5)
    {
        w0 = wet.sample(wetSmplr, in.uv, level(0.0));
        if (w0.x > 0.0199999995529651641845703125)
        {
            film = fast::min(w0.z / fast::max(w0.x, 0.0199999995529651641845703125), 1.0);
            float4 param_3 = w0;
            hgt = waterHeight(param_3, _155);
            float2 e = float2(1.60000002384185791015625) / float2(int2(wet.get_width(), wet.get_height()));
            float4 param_4 = wet.sample(wetSmplr, (in.uv + float2(e.x, 0.0)), level(0.0));
            float4 param_5 = wet.sample(wetSmplr, (in.uv - float2(e.x, 0.0)), level(0.0));
            float4 param_6 = wet.sample(wetSmplr, (in.uv - float2(0.0, e.y)), level(0.0));
            float4 param_7 = wet.sample(wetSmplr, (in.uv + float2(0.0, e.y)), level(0.0));
            float2 g = float2(waterHeight(param_4, _155) - waterHeight(param_5, _155), waterHeight(param_6, _155) - waterHeight(param_7, _155)) / ((e * 2.0) * _155.size);
            cov = mix(smoothstep(0.17000000178813934326171875, 0.3400000035762786865234375, w0.x), smoothstep(0.0199999995529651641845703125, 0.300000011920928955078125, w0.x), film);
            g *= (1.2999999523162841796875 * mix(1.0, smoothstep(0.02999999932944774627685546875, 0.60000002384185791015625, w0.x), film));
            if (film > 0.0500000007450580596923828125)
            {
                float2 param_8 = P;
                float4 nz = noiseT.sample(noiseTSmplr, ((local(param_8, _155) * float2(4.599999904632568359375, 1.25)) - float2(0.0, _155.time * 1.25)), level(0.5));
                g += (((((nz.xy - float2(0.5)) * float2(1.7000000476837158203125, 0.800000011920928955078125)) * film) * cov) * smoothstep(0.0500000007450580596923828125, 0.5, w0.x));
            }
            N = fast::normalize(float3(-g, 1.0));
            P1 = P - ((N.xy * mix((hgt * 1.89999997615814208984375) + (S * 0.039999999105930328369140625), (hgt * 1.2999999523162841796875) + (S * 0.00999999977648258209228515625), film)) * cov);
        }
        float4 ws = wet.sample(wetSmplr, (in.uv + ((float2(in.sun1.x * 0.01600000075995922088623046875, (-in.sun1.y) * 0.0199999995529651641845703125) * S) / _155.size)), level(0.0));
        shade = (smoothstep(0.100000001490116119384765625, 0.75, ws.x) * (1.0 - cov)) * folds.sample(foldsSmplr, in.uv, level(0.0)).w;
    }
    bool _3356 = cov < 0.0040000001899898052215576171875;
    bool _3362;
    if (_3356)
    {
        _3362 = _155.cry.w >= 1.0;
    }
    else
    {
        _3362 = _3356;
    }
    if (_3362)
    {
        float2 param_9 = P;
        float param_10;
        float2 _3369 = place(param_9, param_10, _155);
        float ed = param_10;
        if (ed < 0.0040000001899898052215576171875)
        {
            out.o = float4(cam.sample(camSmplr, in.uv, level(0.0)).xyz, 1.0);
            return out;
        }
    }
    float2 param_11 = P1;
    float3 c = person(param_11, _155, room, roomSmplr, in.uv, cam, camSmplr, in.sun, in.amb, noiseT, noiseTSmplr, in.key, folds, foldsSmplr);
    c *= (1.0 - (0.4199999868869781494140625 * shade));
    if (cov > 0.0)
    {
        float f = dot(N.xy, in.sun1.xy) / fast::max(length(in.sun1.xy), 0.00999999977648258209228515625);
        float nz_1 = N.z;
        float F = 0.02999999932944774627685546875 + (0.800000011920928955078125 * powr(fast::max(1.0 - nz_1, 0.0), 3.2000000476837158203125));
        float3 R = reflect(float3(0.0, 0.0, -1.0), N);
        float3 param_12 = R;
        float param_13 = mix(1.60000002384185791015625, 2.2000000476837158203125, film);
        float3 m = mirror(param_12, param_13, room, roomSmplr);
        float3 param_14 = m;
        float3 param_15 = K;
        float Lm = lum(param_14) / fast::max(lum(param_15), 0.00999999977648258209228515625);
        float3 b = c * ((1.0 + (mix(0.550000011920928955078125, 0.949999988079071044921875, film) * fast::max(-f, 0.0))) - (mix(0.3499999940395355224609375, 0.2199999988079071044921875, film) * fast::max(f, 0.0)));
        float param_16 = 0.800000011920928955078125;
        float param_17 = 0.25;
        float param_18 = nz_1;
        float3 a = (b * (1.0 - (mix(0.4199999868869781494140625, 0.0, film) * stepDown(param_16, param_17, param_18)))) * mix(1.0, 0.89999997615814208984375, film);
        a = mix(a, m * 1.10000002384185791015625, float3(fast::min(F, 0.85000002384185791015625) * mix(0.800000011920928955078125, 0.2199999988079071044921875, film)));
        float sp = fast::max(dot(N, fast::normalize(in.sun1.xyz + float3(0.0, 0.0, 1.0))), 0.0);
        sp *= sp;
        sp *= sp;
        sp *= sp;
        sp *= sp;
        sp *= sp;
        a += (K * (((smoothstep(1.2999999523162841796875, 2.900000095367431640625, Lm) * 0.949999988079071044921875) * (1.0 - film)) + (film * (((((1.10000002384185791015625 * sp) * sp) * sp) + (0.100000001490116119384765625 * sp)) + 0.01200000010430812835693359375))));
        if (film < 0.9900000095367431640625)
        {
            float froth = (1.0 - smoothstep(0.0040000001899898052215576171875, 0.02999999932944774627685546875, hgt / S)) * (0.3499999940395355224609375 + (0.64999997615814208984375 * smoothstep(0.3499999940395355224609375, 0.75, noiseT.sample(noiseTSmplr, (((P / float2(S)) * float2(4.599999904632568359375, 2.2000000476837158203125)) + float2(0.0, (-_155.time) * 2.0)), level(0.0)).y)));
            a = mix(a, in.amb1 + (K * 0.85000002384185791015625), float3((froth * 0.5) * (1.0 - film)));
        }
        float3 param_19 = a;
        a /= float3(1.0 + (fast::max(lum(param_19) - 0.800000011920928955078125, 0.0) * 0.550000011920928955078125));
        c = mix(c, a, float3(cov));
    }
    c = sqrt(fast::max(c, float3(0.0)));
    float3 _3594;
    if (_155.cry.w < 1.0)
    {
        _3594 = mix(cam.sample(camSmplr, in.uv, level(0.0)).xyz, c, float3(_155.cry.w));
    }
    else
    {
        _3594 = c;
    }
    out.o = float4(_3594, 1.0);
    return out;
}
"""

    private val pictureFragment = MetalStage(
        text = PICTURE_FRAGMENT,
        entry = "pictureFragment",
        size = 432,
        numbers = mapOf(
            "other" to MetalNumbers(0, 4, count = 3, stride = 16),
            "size" to MetalNumbers(48, 2),
            "time" to MetalNumbers(56, 1),
            "fO" to MetalNumbers(64, 4),
            "fA" to MetalNumbers(80, 4),
            "fL" to MetalNumbers(96, 4),
            "mT" to MetalNumbers(112, 4),
            "mU" to MetalNumbers(128, 4),
            "hd" to MetalNumbers(144, 4),
            "ro" to MetalNumbers(160, 2),
            "bR" to MetalNumbers(176, 4),
            "bL" to MetalNumbers(192, 4),
            "bA" to MetalNumbers(208, 4),
            "nS" to MetalNumbers(224, 4),
            "eC" to MetalNumbers(240, 4, count = 2, stride = 16),
            "eS" to MetalNumbers(272, 4, count = 2, stride = 16),
            "eD" to MetalNumbers(304, 4, count = 2, stride = 16),
            "eB" to MetalNumbers(336, 4, count = 2, stride = 16),
            "gz" to MetalNumbers(368, 4),
            "cry" to MetalNumbers(384, 4),
            "fade" to MetalNumbers(400, 1),
            "gate" to MetalNumbers(416, 3),
            "nearS" to MetalNumbers(428, 1),
        ),
        textures = mapOf("noiseT" to 0, "cam" to 1, "folds" to 2, "wet" to 3, "room" to 4),
        samplers = mapOf("noiseT" to 0, "cam" to 1, "folds" to 2, "wet" to 3, "room" to 4),
    )

    private const val DROP_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    int slot;
    float2 size;
};

struct dropVertex_out
{
    float4 key [[user(locn0)]];
    float4 sun [[user(locn1)]];
    float3 amb [[user(locn2)]];
    float3 skin [[user(locn3)]];
    float2 z [[user(locn4)]];
    float4 v [[user(locn5)]];
    float4 mid [[user(locn6)]];
    float4 gl_Position [[position]];
};

struct dropVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
};

static inline __attribute__((always_inline))
void lamp(thread const int& s, texture2d<float> lightT, sampler lightTSmplr, thread float4& key, thread float3& amb, thread float3& skin, thread float4& sun)
{
    float side = (lightT.read(uint2(int2(2, s)), 0).x * 2.0) - 1.0;
    key = float4(lightT.read(uint2(int2(0, s)), 0).xyz, side);
    amb = lightT.read(uint2(int2(1, s)), 0).xyz;
    skin = lightT.read(uint2(int2(3, s)), 0).xyz;
    sun = float4(fast::normalize(float3(side * 0.4199999868869781494140625, -0.62000000476837158203125, 0.7799999713897705078125)), 0.0);
}

vertex dropVertex_out dropVertex(dropVertex_in in [[stage_in]], constant Numbers& _115 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], sampler lightTSmplr [[sampler(0)]], uint gl_VertexID [[vertex_id]])
{
    dropVertex_out out = {};
    out.z = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    out.v = float4(in.a.zw, in.b.z, in.b.w);
    out.mid = float4(in.a.x / _115.size.x, 1.0 - (in.a.y / _115.size.y), in.b.xy);
    int param = _115.slot;
    lamp(param, lightT, lightTSmplr, out.key, out.amb, out.skin, out.sun);
    float2 p = out.z * ((in.a.z * ((in.b.z > 0.5) ? 1.25 : 1.0)) + 1.5);
    if (in.b.z < 0.5)
    {
        float l = length(in.b.xy);
        if (l > 0.100000001490116119384765625)
        {
            float2 e = in.b.xy / float2(l);
            float s = dot(p, e);
            p += ((e * s) * fast::min((l / in.a.z) * 0.550000011920928955078125, 2.599999904632568359375));
        }
    }
    else
    {
        bool _194 = in.b.z < 1.5;
        bool _202;
        if (!_194)
        {
            _202 = in.b.z > 2.5;
        }
        else
        {
            _202 = _194;
        }
        if (_202)
        {
            float _209;
            if (out.z.y < 0.0)
            {
                _209 = p.y * (1.0 + in.b.x);
            }
            else
            {
                _209 = p.y;
            }
            p.y = _209;
        }
    }
    p += in.a.xy;
    out.gl_Position = float4(((p.x / _115.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _115.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val dropVertex = MetalStage(
        text = DROP_VERTEX,
        entry = "dropVertex",
        size = 16,
        numbers = mapOf(
            "slot" to MetalNumbers(0, 1),
            "size" to MetalNumbers(8, 2),
        ),
        textures = mapOf("lightT" to 0),
        samplers = mapOf("lightT" to 0),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4)),
    )

    private const val DROP_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct dropFragment_out
{
    float4 o [[color(0)]];
};

struct dropFragment_in
{
    float4 key [[user(locn0), flat]];
    float4 sun [[user(locn1), flat]];
    float3 amb [[user(locn2), flat]];
    float2 z [[user(locn4)]];
    float4 v [[user(locn5), flat]];
    float4 mid [[user(locn6), flat]];
};

static inline __attribute__((always_inline))
float3 mirror(thread const float3& R, thread const float& l, texture2d<float> room, sampler roomSmplr)
{
    float3 h = fast::normalize(R + float3(0.0, 0.0, 1.019999980926513671875));
    return room.sample(roomSmplr, ((h.xy * 0.5) + float2(0.5)), level(l)).xyz;
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

fragment dropFragment_out dropFragment(dropFragment_in in [[stage_in]], constant Numbers& _146 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> room [[texture(2)]], texture2d<float> noiseT [[texture(3)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler roomSmplr [[sampler(2)]], sampler noiseTSmplr [[sampler(3)]], float4 gl_FragCoord [[position]])
{
    dropFragment_out out = {};
    float r = in.v.x;
    float3 K = in.key.xyz;
    if (in.v.z < 0.5)
    {
        float d = length(in.z) * (r + 1.5);
        float cov = 1.0 - smoothstep(r - 1.0, r + 1.0, d);
        if (cov < 0.00999999977648258209228515625)
        {
            discard_fragment();
        }
        float2 u = gl_FragCoord.xy / _146.size;
        float2 w = (in.z * (r + 1.5)) / float2(fast::max(r, 1.0));
        float zz = sqrt(fast::max(1.0 - dot(w, w), 0.0));
        float3 N = fast::normalize(float3(w, zz + 0.0500000007450580596923828125));
        float3 R = reflect(float3(0.0, 0.0, -1.0), N);
        float3 param = R;
        float param_1 = 2.0;
        float3 m = mirror(param, param_1, room, roomSmplr);
        float3 param_2 = cam.sample(camSmplr, (u + (((float2(-N.x, N.y) * r) * 2.2000000476837158203125) / _146.size)), level(0.0)).xyz;
        float3 param_3 = m;
        float3 param_4 = K;
        float3 c = ((((lin(param_2) * (0.75 + (0.60000002384185791015625 * fast::max(N.y, 0.0)))) * (0.60000002384185791015625 + (0.4000000059604644775390625 * zz))) + (in.amb * 0.100000001490116119384765625)) + (m * (0.0599999986588954925537109375 + (0.550000011920928955078125 * powr(fast::max(1.0 - zz, 0.0), 3.0))))) + ((K * smoothstep(1.39999997615814208984375, 2.599999904632568359375, lum(param_3) / fast::max(lum(param_4), 0.00999999977648258209228515625))) * 1.10000002384185791015625);
        float l = length(in.mid.zw);
        float ln = fast::min((l / r) * 0.550000011920928955078125, 2.599999904632568359375);
        float _271;
        if (l > 0.100000001490116119384765625)
        {
            _271 = dot(w, in.mid.zw) / l;
        }
        else
        {
            _271 = 0.0;
        }
        float al = _271;
        float _285;
        if (l > 0.100000001490116119384765625)
        {
            _285 = ((w.x * in.mid.w) - (w.y * in.mid.z)) / l;
        }
        else
        {
            _285 = w.x;
        }
        float ac = _285;
        ac = (ac - 0.25) / 0.23999999463558197021484375;
        c += ((((K * 0.550000011920928955078125) * exp((-ac) * ac)) * (1.0 - (al * al))) * fast::min(ln, 1.0));
        float param_5 = 1.0 - zz;
        float3 param_6 = c;
        float a = fast::clamp((0.1599999964237213134765625 + (0.2199999988079071044921875 * sq(param_5))) + (lum(param_6) * 0.699999988079071044921875), 0.0, 0.949999988079071044921875) * mix(1.0, ((1.0 - (al * al)) * 1.25) / (1.0 + (0.300000011920928955078125 * ln)), fast::min(ln * 1.2000000476837158203125, 1.0));
        out.o = ((float4(sqrt(fast::max(c, float3(0.0))), 1.0) * a) * cov) * in.v.y;
        return out;
    }
    float2 w_1 = (in.z * ((r * 1.25) + 1.5)) / float2(r);
    if (in.v.z < 1.5)
    {
        float up = fast::max(-w_1.y, 0.0);
        w_1.x /= mix(1.0, 0.62000000476837158203125, smoothstep(0.100000001490116119384765625, 1.10000002384185791015625, up) * fast::min(in.mid.z, 1.0));
        float an = precise::atan2(w_1.y, w_1.x + 9.9999997473787516355514526367188e-05);
        float d_1 = length(w_1) * ((1.0 + (0.054999999701976776123046875 * sin((an * 2.0) + (in.v.w * 40.0)))) + (0.04500000178813934326171875 * sin((an * 3.0) + (in.v.w * 70.0))));
        float cov_1 = 1.0 - smoothstep(0.699999988079071044921875, 1.0499999523162841796875, d_1);
        if (cov_1 < 0.00999999977648258209228515625)
        {
            discard_fragment();
        }
        float b = d_1 * d_1;
        float2 g = w_1 * (0.550000011920928955078125 + (0.449999988079071044921875 * b));
        float3 param_7 = env.sample(envSmplr, fast::clamp(in.mid.xy + (float2(-g.x, g.y) * float2(0.3400000035762786865234375, 0.4000000059604644775390625)), float2(0.0199999995529651641845703125), float2(0.980000019073486328125)), level(1.2000000476837158203125)).xyz;
        float3 c_1 = lin(param_7);
        float3 param_8 = env.sample(envSmplr, (in.mid.xy + (((float2(w_1.x, -w_1.y) * r) * 0.5) / _146.size)), level(1.0)).xyz;
        c_1 = mix(c_1, lin(param_8), float3(0.300000011920928955078125));
        float f = dot(w_1, in.sun.xy) / fast::max(length(in.sun.xy), 0.00999999977648258209228515625);
        float param_9 = -0.20000000298023223876953125;
        float param_10 = -0.89999997615814208984375;
        float param_11 = f;
        c_1 *= ((1.10000002384185791015625 + ((0.60000002384185791015625 * stepDown(param_9, param_10, param_11)) * b)) * (1.0 - ((0.5 * smoothstep(0.550000011920928955078125, 1.0, d_1)) * (0.449999988079071044921875 + (0.550000011920928955078125 * smoothstep(-0.60000002384185791015625, 0.5, f))))));
        float2 s = (w_1 - (in.sun.xy * 0.62000000476837158203125)) / float2(0.23999999463558197021484375, 0.1500000059604644775390625);
        c_1 += (((K * 0.4799999892711639404296875) * exp((-dot(s, s)) * 1.10000002384185791015625)) + ((K * 0.180000007152557373046875) * exp((-dot(w_1 + (in.sun.xy * 0.60000002384185791015625), w_1 + (in.sun.xy * 0.60000002384185791015625))) * 9.0)));
        out.o = (float4(sqrt(fast::max(c_1, float3(0.0))), 1.0) * cov_1) * in.v.y;
        return out;
    }
    if (in.v.z > 2.5)
    {
        w_1.x /= mix(1.0, 0.449999988079071044921875, smoothstep(0.0, 1.14999997615814208984375, -w_1.y));
        float d_2 = length(w_1);
        float aa = 1.60000002384185791015625 / r;
        float cov_2 = 1.0 - smoothstep(1.0 - (aa * 2.0), 1.0 + aa, d_2);
        if (cov_2 < 0.00999999977648258209228515625)
        {
            discard_fragment();
        }
        float zz_1 = sqrt(fast::max(1.0 - (d_2 * d_2), 0.0));
        float f_1 = dot(w_1, in.sun.xy) / fast::max(length(in.sun.xy), 0.00999999977648258209228515625);
        float3 N_1 = fast::normalize(float3(w_1, zz_1 + 0.25));
        float3 param_12 = reflect(float3(0.0, 0.0, -1.0), N_1);
        float param_13 = 2.0;
        float3 m_1 = mirror(param_12, param_13, room, roomSmplr);
        float3 param_14 = cam.sample(camSmplr, ((gl_FragCoord.xy / _146.size) + (((float2(-w_1.x, w_1.y) * r) * 0.699999988079071044921875) / _146.size)), level(0.0)).xyz;
        float param_15 = 0.100000001490116119384765625;
        float param_16 = -0.949999988079071044921875;
        float param_17 = f_1;
        float3 c_2 = ((lin(param_14) * (0.87999999523162841796875 + ((0.89999997615814208984375 * stepDown(param_15, param_16, param_17)) * (0.4000000059604644775390625 + (0.60000002384185791015625 * d_2))))) * (1.0 - ((0.449999988079071044921875 * smoothstep(0.550000011920928955078125, 1.0, d_2)) * smoothstep(-0.300000011920928955078125, 0.60000002384185791015625, f_1)))) + (K * 0.02999999932944774627685546875);
        c_2 += (m_1 * (0.02999999932944774627685546875 + (0.449999988079071044921875 * powr(fast::max(1.0 - zz_1, 0.0), 3.0))));
        float2 s_1 = (w_1 - (in.sun.xy * float2(0.550000011920928955078125, 0.4199999868869781494140625))) / float2(0.1599999964237213134765625, 0.12999999523162841796875);
        c_2 += ((K * 1.0499999523162841796875) * exp(-dot(s_1, s_1)));
        out.o = ((float4(sqrt(fast::max(c_2, float3(0.0))), 1.0) * cov_2) * in.v.y) * mix(1.0, 0.800000011920928955078125, smoothstep(0.60000002384185791015625, 1.0, d_2));
        return out;
    }
    float d_3 = length(w_1);
    float aa_1 = 1.5 / r;
    float cov_3 = 1.0 - smoothstep(1.0 - aa_1, 1.0 + aa_1, d_3);
    if (cov_3 < 0.00999999977648258209228515625)
    {
        discard_fragment();
    }
    float zz_2 = sqrt(fast::max(1.0 - (d_3 * d_3), 0.0));
    float rim = 1.0 - zz_2;
    float3 N_2 = float3(w_1, zz_2);
    float3 B = float3((-w_1) * 0.920000016689300537109375, sqrt(fast::max(1.0 - ((d_3 * d_3) * 0.85000002384185791015625), 0.0)));
    float4 nz = noiseT.sample(noiseTSmplr, (((w_1 * 0.100000001490116119384765625) + float2(in.v.w)) + float2(0.0, in.mid.w * 0.119999997317790985107421875)), level(0.0));
    float _845;
    if (in.mid.z > 0.0)
    {
        _845 = smoothstep(in.mid.z - 0.119999997317790985107421875, in.mid.z + 0.0199999995529651641845703125, (nz.x * 0.800000011920928955078125) + (0.20000000298023223876953125 * nz.y));
    }
    else
    {
        _845 = 1.0;
    }
    float hole = _845;
    float3 param_18 = reflect(float3(0.0, 0.0, -1.0), N_2);
    float param_19 = 1.10000002384185791015625;
    float3 m_2 = mirror(param_18, param_19, room, roomSmplr);
    float3 param_20 = reflect(float3(0.0, 0.0, -1.0), B);
    float param_21 = 1.60000002384185791015625;
    float3 m2 = mirror(param_20, param_21, room, roomSmplr);
    float F = 0.04500000178813934326171875 + (((0.550000011920928955078125 * rim) * rim) * rim);
    float ph = ((9.0 * rim) + (nz.y * 7.0)) + (w_1.y * 2.0);
    float3 tint = float3(0.62000000476837158203125) + (cos(float3(ph) + float3(0.0, 2.099999904632568359375, 4.19999980926513671875)) * 0.37999999523162841796875);
    float3 param_22 = m_2;
    float3 param_23 = K;
    float3 param_24 = m2;
    float3 param_25 = K;
    float3 c_3 = ((((((m_2 * F) * 1.89999997615814208984375) + ((m2 * F) * 0.89999997615814208984375)) * mix(float3(1.0), tint * 1.35000002384185791015625, float3(0.75))) + (K * ((smoothstep(1.60000002384185791015625, 3.2000000476837158203125, lum(param_22) / fast::max(lum(param_23), 0.00999999977648258209228515625)) * 0.85000002384185791015625) + (smoothstep(1.7999999523162841796875, 3.2000000476837158203125, lum(param_24) / fast::max(lum(param_25), 0.00999999977648258209228515625)) * 0.2800000011920928955078125)))) + (((((in.amb * 0.5) + (K * 0.3499999940395355224609375)) * tint) * 0.85000002384185791015625) * powr(rim, 1.7999999523162841796875))) + ((K * 0.449999988079071044921875) * smoothstep(1.0 - (aa_1 * 3.5), 1.0 - aa_1, d_3));
    float3 param_26 = c_3;
    float a_1 = fast::clamp((0.0500000007450580596923828125 + (0.300000011920928955078125 * powr(rim, 2.5))) + (lum(param_26) * 0.550000011920928955078125), 0.0, 0.949999988079071044921875);
    out.o = (((float4(sqrt(fast::max(c_3, float3(0.0))), 1.0) * a_1) * cov_3) * hole) * in.v.y;
    return out;
}
"""

    private val dropFragment = MetalStage(
        text = DROP_FRAGMENT,
        entry = "dropFragment",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "room" to 2, "noiseT" to 3),
        samplers = mapOf("cam" to 0, "env" to 1, "room" to 2, "noiseT" to 3),
    )

    private const val PICTURE_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 other[3];
    float2 size;
    float time;
    float4 fO;
    float4 fA;
    float4 fL;
    float4 mT;
    float4 mU;
    float4 hd;
    float2 ro;
    float4 bR;
    float4 bL;
    float4 bA;
    float4 nS;
    float4 eC[2];
    float4 eS[2];
    float4 eD[2];
    float4 eB[2];
    float4 gz;
    float4 cry;
    float fade;
    char _m21_pad[12];
    packed_float3 gate;
    float nearS;
};

struct pictureFragment_out
{
    float4 o [[color(0)]];
};

struct pictureFragment_in
{
    float4 key [[user(locn0), flat]];
    float4 sun [[user(locn1), flat]];
    float3 amb [[user(locn2), flat]];
    float2 uv [[user(locn4)]];
    float4 key1 [[user(locn5), flat]];
    float4 sun1 [[user(locn6), flat]];
};

static inline __attribute__((always_inline))
float2 local(thread const float2& P, constant Numbers& _155)
{
    float2 d = (P - _155.fO.xy) / float2(_155.fO.z);
    return float2(dot(d, _155.fA.xy), dot(d, float2(-_155.fA.y, _155.fA.x)));
}

static inline __attribute__((always_inline))
float ownAt(thread const float2& p, thread const float& own, constant Numbers& _155)
{
    float a = 1.0;
    for (int j = 0; j < 3; j++)
    {
        if (_155.other[j].w > 0.0)
        {
            a *= mix(1.0, smoothstep(0.0, 0.100000001490116119384765625, (length(p - _155.other[j].xy) / fast::max(_155.other[j].z, 1.0)) - own), _155.other[j].w);
        }
    }
    return a;
}

static inline __attribute__((always_inline))
float waterHeight(thread const float4& w, constant Numbers& _155)
{
    float s = fast::min(w.x, 1.0);
    float m = 1.7000000476837158203125 * sqrt(fast::max(1.0 - sqrt(s), 0.0));
    float kr = w.y * 100.0;
    float R = kr / fast::max(w.x, 0.0199999995529651641845703125);
    float fo = fast::min(w.z / fast::max(w.x, 0.0199999995529651641845703125), 1.0);
    float _2994;
    if (m < 1.0)
    {
        _2994 = sqrt(1.0 - (m * m));
    }
    else
    {
        _2994 = 0.0;
    }
    return mix(R * (_2994 + (0.550000011920928955078125 * log(fast::max(w.x, 1.0)))), (kr * 0.62000000476837158203125) / (1.0 + ((kr / _155.nearS) * 10.0)), fo);
}

static inline __attribute__((always_inline))
float2 headBack(thread const float2& q, constant Numbers& _155)
{
    float2 e = q - float2(0.0, -0.25);
    float g = 1.0 - smoothstep(0.4199999868869781494140625, 1.12000000476837158203125, length(e * float2(0.949999988079071044921875, 0.819999992847442626953125)));
    return q - (((_155.hd.xy + (e * _155.hd.zw)) + (float2(0.64999997615814208984375 - q.y, q.x) * _155.ro.x)) * g);
}

static inline __attribute__((always_inline))
float2 place(thread const float2& P, thread float& edge, constant Numbers& _155)
{
    float2 param = P;
    float2 q = local(param, _155);
    float r = length(q - float2(0.0, -0.2199999988079071044921875));
    edge = 1.0 - smoothstep(0.800000011920928955078125, 1.12000000476837158203125, r);
    if (edge > 0.0)
    {
        float2 param_1 = P;
        float param_2 = r / fast::max(_155.fade, 0.001000000047497451305389404296875);
        edge *= ownAt(param_1, param_2, _155);
    }
    float2 _1469;
    if (edge < 0.0040000001899898052215576171875)
    {
        _1469 = q;
    }
    else
    {
        float2 param_3 = q;
        _1469 = mix(q, headBack(param_3, _155), float2(edge));
    }
    return _1469;
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 shot(thread float2& P, constant Numbers& _155, thread float2& uv, texture2d<float> cam, sampler camSmplr)
{
    float m = fast::clamp(distance(P, float2(uv.x, 1.0 - uv.y) * _155.size) - 0.5, 0.0, 4.0);
    float2 low = step(P, float2(m));
    float2 high = step(_155.size - float2(m), P);
    P = mix(mix(P, float2(2.0 * m) - P, low), ((_155.size - float2(m)) * 2.0) - P, high);
    float3 param = cam.sample(camSmplr, float2(P.x / _155.size.x, 1.0 - (P.y / _155.size.y)), level(0.0)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
bool central(thread const float2& q)
{
    float2 e = q - float2(0.0, -0.20000000298023223876953125);
    return dot(e, e) < 0.38440001010894775390625;
}

static inline __attribute__((always_inline))
float2 lids(thread const int& i, thread const float2& q, thread float4& r, constant Numbers& _155)
{
    r = float4(0.0, -1.0, 0.0, 0.0);
    float2 a = _155.eC[i].zw;
    float2 b = float2(-a.y, a.x);
    float2 d = q - _155.eC[i].xy;
    float u = dot(d, a);
    float v = dot(d, b);
    if (((u * u) + (v * v)) > 0.119999997317790985107421875)
    {
        return q;
    }
    float4 s = _155.eS[i];
    float4 k = _155.eD[i];
    float x = u / k.x;
    float f0 = fast::max(1.0 - (x * x), 0.0);
    float fd = powr(fast::max(f0, 9.9999997473787516355514526367188e-06), k.w);
    float up = (-k.y) * fd;
    float lo = k.z * fd;
    float us = u * mix(1.0, s.x / k.x, exp((-((u * u) + (v * v))) * 36.0));
    float xs = us / s.x;
    float fs = fast::max(1.0 - (xs * xs), 0.0);
    float mg = s.w * powr(fs, 0.3499999940395355224609375);
    float su = -((s.y * fs) + mg);
    float sl = (s.z * fs) + mg;
    float vs = v;
    float g = (((k.w * powr(fast::max(f0, 0.02999999932944774627685546875), k.w - 1.0)) * 2.0) * abs(x)) / k.x;
    float e = fast::min((v - up) / sqrt(1.0 + (((g * g) * k.y) * k.y)), (lo - v) / sqrt(1.0 + (((g * g) * k.z) * k.z)));
    if (f0 <= 0.0)
    {
        e = (-length(float2((abs(x) - 1.0) * k.x, v))) - 0.001000000047497451305389404296875;
    }
    float xw = x * 0.699999988079071044921875;
    float fw = fast::max(1.0 - (xw * xw), 0.0);
    fw = ((fw * fw) * fw) * 1.25;
    if (v < up)
    {
        float B = -(fast::max(s.y, k.y) + 0.125);
        float t = fast::clamp((v - up) / (B - up), 0.0, 1.0);
        vs = v + (((mix(su - up, (k.y - s.y) * fast::min(fw, 1.0), smoothstep(0.0, 0.300000011920928955078125 * (0.119999997317790985107421875 + (0.87999999523162841796875 * f0)), t)) * (1.0 - t)) * (1.0 - t)) * (1.0 + (2.0 * t)));
    }
    else
    {
        if (v > lo)
        {
            float B_1 = fast::max(s.z, k.z) + 0.10999999940395355224609375;
            float t_1 = fast::clamp((v - lo) / (B_1 - lo), 0.0, 1.0);
            vs = v + (((mix(sl - lo, (s.z - k.z) * fast::min(fw, 1.0), smoothstep(0.0, 0.300000011920928955078125 * (0.119999997317790985107421875 + (0.87999999523162841796875 * f0)), t_1)) * (1.0 - t_1)) * (1.0 - t_1)) * (1.0 + (2.0 * t_1)));
        }
        else
        {
            float y = (v - up) / fast::max(lo - up, 9.9999997473787516355514526367188e-05);
            float k1 = ((f0 * 4.0) * y) * (1.0 - y);
            float2 _731;
            if (i == 0)
            {
                _731 = _155.gz.xy;
            }
            else
            {
                _731 = _155.gz.zw;
            }
            float2 z = _731;
            vs = mix(su, sl, y) - (z.y * k1);
            us -= (z.x * k1);
        }
    }
    float ins = smoothstep(-0.89999997615814208984375, 0.89999997615814208984375, e * _155.fO.z) * smoothstep(0.0040000001899898052215576171875, 0.01400000043213367462158203125, lo - up);
    r = float4(ins, e, x, (v - (0.5 * (up + lo))) / fast::max(0.5 * (lo - up), 0.00200000009499490261077880859375));
    return (_155.eC[i].xy + (a * us)) + (b * vs);
}

static inline __attribute__((always_inline))
float4 lens(thread const float2& q, constant Numbers& _155)
{
    float x = q.x;
    float _199;
    if (x > 0.0)
    {
        _199 = _155.fA.w;
    }
    else
    {
        _199 = _155.fA.z;
    }
    float w = _199 * _155.mT.x;
    float t = fast::min(abs(x) / w, 1.0);
    float i2 = 1.0 - (t * t);
    float _227;
    if (x > 0.0)
    {
        _227 = _155.fL.w;
    }
    else
    {
        _227 = _155.fL.z;
    }
    float c = _227 + _155.mU.x;
    float m = powr(fast::max(i2, 0.0), _155.mT.w);
    float tr = (_155.mU.z * (sin((x * 41.0) + (_155.time * 61.0)) + (0.699999988079071044921875 * sin((x * 23.0) - (_155.time * 47.0))))) * i2;
    float wv = _155.ro.y * i2;
    return float4(((c + ((_155.mT.y - c) * powr(fast::max(i2, 0.0), mix(1.0, _155.mT.w, 0.60000002384185791015625)))) + (tr * 0.4000000059604644775390625)) + ((wv * sin((x * 15.0) + (_155.time * 31.0))) * 0.550000011920928955078125), ((c + ((_155.mT.z - c) * m)) + tr) + (wv * sin((x * 17.0) - (_155.time * 36.0))), t, m);
}

static inline __attribute__((always_inline))
float2 warp(thread float2& q, thread float4& r0, thread float4& r1, constant Numbers& _155)
{
    r1 = float4(0.0, -1.0, 0.0, 0.0);
    r0 = float4(0.0, -1.0, 0.0, 0.0);
    float2 param = q;
    if (central(param))
    {
        float4 _833;
        for (int n = 0; n < 2; n++)
        {
            if (n == 0)
            {
                _833 = _155.bR;
            }
            else
            {
                _833 = _155.bL;
            }
            float4 b = _833;
            float2 d = (q - b.xy) - float2(0.0, (-0.550000011920928955078125) * _155.bA.x);
            float g = exp((((-d.x) * d.x) / 0.0068000000901520252227783203125) - ((d.y * d.y) / ((d.y < 0.0) ? 0.01600000075995922088623046875 : 0.00340000004507601261138916015625)));
            q.y += (_155.bA.x * g);
            q.x += (((((n == 0) ? (-1.0) : 1.0) * _155.bA.z) * 0.0199999995529651641845703125) * g);
            d = q - b.zw;
            g = exp((((-d.x) * d.x) / 0.006000000052154064178466796875) - ((d.y * d.y) / ((d.y < 0.0) ? 0.01400000043213367462158203125 : 0.0040000001899898052215576171875)));
            q.y -= (_155.bA.y * g);
        }
        for (int n_1 = 0; n_1 < 2; n_1++)
        {
            float2 d_1 = q - _155.eC[n_1].xy;
            float w = dot(d_1, d_1);
            float g_1 = exp(((-w) * w) / 0.00052000000141561031341552734375);
            q -= ((d_1 * _155.eB[n_1].x) * g_1);
        }
        int param_1 = 0;
        float2 param_2 = q;
        float4 param_3;
        float2 _978 = lids(param_1, param_2, param_3, _155);
        r0 = param_3;
        q = _978;
        int param_4 = 1;
        float2 param_5 = q;
        float4 param_6;
        float2 _984 = lids(param_4, param_5, param_6, _155);
        r1 = param_6;
        q = _984;
        float2 e = (q - _155.nS.xy) - float2(0.0, (-0.04500000178813934326171875) * _155.nS.z);
        float g_2 = exp((-dot(e * float2(1.0, 0.85000002384185791015625), e * float2(1.0, 0.85000002384185791015625))) / 0.007000000216066837310791015625);
        q.x -= (((e.x * 0.3400000035762786865234375) * _155.nS.z) * g_2);
        q.y += ((((e.y * 0.449999988079071044921875) + 0.0419999994337558746337890625) * _155.nS.z) * g_2);
        float _1050;
        for (int n_2 = 0; n_2 < 2; n_2++)
        {
            if (n_2 == 0)
            {
                _1050 = -_155.fA.z;
            }
            else
            {
                _1050 = _155.fA.w;
            }
            float w_1 = _1050;
            float2 e_1 = q - float2(w_1 * 2.0499999523162841796875, -0.100000001490116119384765625);
            float g_3 = exp((-dot(e_1, e_1)) / 0.013500000350177288055419921875);
            q -= (((e_1 * 0.300000011920928955078125) * _155.nS.w) * g_3);
            q.y += ((0.017999999225139617919921875 * _155.nS.w) * g_3);
        }
    }
    float s = (q.x > 0.0) ? 1.0 : (-1.0);
    float _1105;
    if (s > 0.0)
    {
        _1105 = _155.fA.w;
    }
    else
    {
        _1105 = _155.fA.z;
    }
    float w_2 = _1105;
    float wo = w_2 * _155.mT.x;
    float a = abs(q.x);
    float _1126;
    if (s > 0.0)
    {
        _1126 = _155.fL.w;
    }
    else
    {
        _1126 = _155.fL.z;
    }
    float cs = _1126;
    float2 param_7 = q;
    float4 l = lens(param_7, _155);
    float t2 = l.z * l.z;
    float out1 = fast::max(fast::max(l.x - q.y, q.y - l.y), 0.0);
    float _1164;
    if (q.y < l.x)
    {
        _1164 = smoothstep(0.02999999932944774627685546875, 0.2199999988079071044921875, out1);
    }
    else
    {
        _1164 = smoothstep(0.02999999932944774627685546875, 0.20999999344348907470703125, out1);
    }
    float gy = 1.0 - _1164;
    float _1180;
    if (a < wo)
    {
        _1180 = mix(a, a / _155.mT.x, gy);
    }
    else
    {
        _1180 = a + (((w_2 - wo) * (1.0 - smoothstep(wo, wo + 0.23999999463558197021484375, a))) * gy);
    }
    float xs = _1180;
    float su = mix(_155.fL.x, cs, t2);
    float sl = mix(_155.fL.y, cs, t2);
    float hx = 1.0 - smoothstep(wo, wo * 2.2000000476837158203125, a);
    float y = q.y;
    if (q.y < l.x)
    {
        float d_2 = l.x - q.y;
        y = q.y + (((su - l.x) * (1.0 - smoothstep(0.01200000010430812835693359375, 0.1500000059604644775390625, d_2))) * hx);
    }
    else
    {
        if (q.y > l.y)
        {
            float d_3 = q.y - l.y;
            float fat = (((d_3 * _155.mU.y) * exp(((-d_3) * d_3) / 0.0030000000260770320892333984375)) * hx) * (1.0 - t2);
            float i2 = fast::max(1.0 - ((a * a) / ((wo * wo) * 1.7000000476837158203125)), 0.0);
            float c0 = cs + _155.mU.x;
            float ls = c0 + (((_155.mT.z - c0) * i2) * (2.0 - i2));
            float ss = cs + (((_155.fL.y - cs) * i2) * (2.0 - i2));
            float aw = smoothstep(0.004999999888241291046142578125, 0.100000001490116119384765625, d_3);
            ls = mix(l.y, ls, aw);
            d_3 = fast::max(q.y - ls, 0.0);
            float jaw = (_155.fL.y - _155.mT.z) * (1.0 - smoothstep(0.25, 0.579999983310699462890625, a));
            float lip = (mix(sl, ss, aw) - ls) * hx;
            float sh = mix(lip, jaw, smoothstep(0.0, 0.23999999463558197021484375, d_3));
            y = (q.y - fat) + (sh * (1.0 - smoothstep(_155.fO.w * 0.800000011920928955078125, _155.fO.w + 0.300000011920928955078125, d_3)));
        }
        else
        {
            y = mix(su, sl, (q.y - l.x) / fast::max(l.y - l.x, 9.9999997473787516355514526367188e-05));
        }
    }
    return float2(s * xs, y);
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 mirror(thread const float3& R, thread const float& l, texture2d<float> room, sampler roomSmplr)
{
    float3 h = fast::normalize(R + float3(0.0, 0.0, 1.019999980926513671875));
    return room.sample(roomSmplr, ((h.xy * 0.5) + float2(0.5)), level(l)).xyz;
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float3 inside(thread const float2& q, thread const float4& l, thread const float3& K, constant Numbers& _155, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float H = fast::max(_155.mT.z - _155.mT.y, 0.001000000047497451305389404296875);
    float v = (q.y - _155.mT.y) / H;
    float _1595;
    if (q.x > 0.0)
    {
        _1595 = _155.fA.w;
    }
    else
    {
        _1595 = _155.fA.z;
    }
    float x = q.x / (_1595 * _155.mT.x);
    float op = smoothstep(0.039999999105930328369140625, 0.12999999523162841796875, H);
    float dU = q.y - l.x;
    float dL = l.y - q.y;
    float3 hv = fast::normalize(sun.xyz + float3(0.0, 0.0, 1.0));
    float3 A = (amb * 0.800000011920928955078125) + (K * 0.20000000298023223876953125);
    float r = length(float2(x * 1.019999980926513671875, (v - 0.4199999868869781494140625) * 1.64999997615814208984375));
    float3 c = ((((A * float3(0.3400000035762786865234375, 0.0500000007450580596923828125, 0.04500000178813934326171875)) + (K * float3(0.12999999523162841796875, 0.01400000043213367462158203125, 0.01200000010430812835693359375))) * smoothstep(0.180000007152557373046875, 1.0, r)) * (0.25 + (0.89999997615814208984375 * smoothstep(0.1500000059604644775390625, 0.89999997615814208984375, v)))) * (0.550000011920928955078125 + (0.89999997615814208984375 * noiseT.sample(noiseTSmplr, float2(x * 0.3499999940395355224609375, q.y * 3.0), level(1.0)).y));
    float sw = (0.04500000178813934326171875 * sin(_155.time * 39.59999847412109375)) * _155.mU.w;
    float hang = 0.37000000476837158203125 + (0.02999999932944774627685546875 * sin(_155.time * 38.0));
    float y0 = fast::max((v - hang) + 0.070000000298023223876953125, 0.0);
    float ux = (x - (sw * smoothstep(0.100000001490116119384765625, 0.4000000059604644775390625, v))) / mix(0.085000000894069671630859375, 0.115000002086162567138671875, smoothstep(0.20000000298023223876953125, 0.36000001430511474609375, v));
    float k = fast::max((1.0 - (ux * ux)) - ((y0 * y0) / 0.00559999980032444000244140625), 0.0) * step(0.0500000007450580596923828125, v);
    float z = sqrt(k);
    float3 n = fast::normalize(float3(ux, y0 * 8.0, z + 0.20000000298023223876953125));
    float3 u = (float3(0.5, 0.100000001490116119384765625, 0.0900000035762786865234375) * ((A * 0.550000011920928955078125) + ((K * fast::max((dot(n, sun.xyz) * 0.699999988079071044921875) + 0.300000011920928955078125, 0.0)) * 0.4000000059604644775390625))) * smoothstep(0.0199999995529651641845703125, 0.3400000035762786865234375, v + 0.0199999995529651641845703125);
    u += ((K * 0.300000011920928955078125) * powr(fast::max(dot(n, hv), 0.0), 44.0));
    c = mix(c, u, float3(smoothstep(0.0, 0.25, k) * op));
    float wob = (0.02999999932944774627685546875 * sin((_155.time * 43.0) + (x * 5.0))) * op;
    float tw = 1.0 - powr(abs(x) / 0.7599999904632568359375, 2.599999904632568359375);
    float top = mix(1.0, (0.61000001430511474609375 - (0.0500000007450580596923828125 * cos(x * 4.0))) + wob, sqrt(fast::max(tw, 0.0)));
    float d = (v - top) * H;
    if (tw > 0.0)
    {
        float g = smoothstep(-0.001000000047497451305389404296875, 0.0040000001899898052215576171875, d);
        float y = fast::clamp(d / 0.0599999986588954925537109375, 0.0, 1.0);
        float4 tx = noiseT.sample(noiseTSmplr, (q * float2(9.0, 7.0)), level(1.0));
        float3 n_1 = fast::normalize(float3(((x * 0.800000011920928955078125) - (((x / (abs(x) + 0.070000000298023223876953125)) * 0.60000002384185791015625) * exp((-abs(x)) * 9.0))) + ((tx.y - 0.5) * 0.699999988079071044921875), (((-(1.0 - y)) * 1.2000000476837158203125) + (0.25 * y)) + ((tx.z - 0.5) * 0.60000002384185791015625), 0.75));
        float3 t = ((float3(0.4699999988079071044921875, 0.125, 0.115000002086162567138671875) * ((A * 0.800000011920928955078125) + ((K * fast::max((dot(n_1, sun.xyz) * 0.75) + 0.25, 0.0)) * 0.949999988079071044921875))) * (0.7200000286102294921875 + (0.550000011920928955078125 * tx.x))) * mix(0.1599999964237213134765625, 1.0, smoothstep(-0.0199999995529651641845703125, 0.085000000894069671630859375, d + 0.01200000010430812835693359375));
        t += ((K * ((0.3400000035762786865234375 * powr(fast::max(dot(n_1, hv), 0.0), 30.0)) * (0.300000011920928955078125 + (0.699999988079071044921875 * tx.x)))) * smoothstep(0.0, 0.039999999105930328369140625, d));
        c = mix(c, t, float3(g * op));
    }
    float a = abs(x);
    float z_1 = a * 5.599999904632568359375;
    float f = fract(z_1) - 0.5;
    float ed = (0.01899999938905239105224609375 * (1.0 - ((0.699999988079071044921875 * x) * x))) * op;
    float lo = (dL - ed) + (((0.0035000001080334186553955078125 * f) * f) * 4.0);
    float param = 0.7400000095367431640625;
    float param_1 = 0.60000002384185791015625;
    float param_2 = a;
    float k_1 = (1.0 - smoothstep(-0.002199999988079071044921875, 0.0013999999500811100006103515625, lo)) * stepDown(param, param_1, param_2);
    float3 t_1 = (((float3(0.699999988079071044921875, 0.60000002384185791015625, 0.4799999892711639404296875) * ((A * 0.64999997615814208984375) + (K * 0.3400000035762786865234375))) * (1.0 - (0.60000002384185791015625 * exp(((-(abs(f) - 0.5)) * (abs(f) - 0.5)) / 0.0040000001899898052215576171875)))) * mix(0.550000011920928955078125, 1.0, smoothstep(0.0, 0.00999999977648258209228515625, dL))) * (1.0 - ((0.5 * x) * x));
    float param_3 = 0.02999999932944774627685546875;
    float param_4 = 0.01200000010430812835693359375;
    float param_5 = dL;
    float param_6 = 0.800000011920928955078125;
    float param_7 = 0.5;
    float param_8 = a;
    c = mix(c * (1.0 - (((0.449999988079071044921875 * stepDown(param_3, param_4, param_5)) * stepDown(param_6, param_7, param_8)) * op)), t_1, float3(k_1));
    float a_1 = abs(x);
    float z_2 = (a_1 * 3.849999904632568359375) * (1.0 + (0.2800000011920928955078125 * a_1));
    float id = floor(z_2);
    float f_1 = fract(z_2) - 0.5;
    float _2072;
    if (id == 1.0)
    {
        _2072 = 0.89999997615814208984375;
    }
    else
    {
        _2072 = (id == 2.0) ? 1.0299999713897705078125 : 1.0;
    }
    float ed_1 = (0.034000001847743988037109375 * (1.0 - ((0.4199999868869781494140625 * x) * x))) * _2072;
    float lo_1 = (dU - ed_1) + (0.0074999998323619365692138671875 * powr(abs(f_1) * 2.0, 3.5));
    float param_9 = 0.98500001430511474609375;
    float param_10 = 0.86000001430511474609375;
    float param_11 = a_1;
    float k_2 = (1.0 - smoothstep(-0.002199999988079071044921875, 0.0013999999500811100006103515625, lo_1)) * stepDown(param_9, param_10, param_11);
    float3 n_2 = fast::normalize(float3(((f_1 * 1.2999999523162841796875) * sign(x)) + (x * 0.800000011920928955078125), ((dU / ed_1) - 0.449999988079071044921875) * 0.60000002384185791015625, 1.0));
    float gap = abs(f_1) - 0.5;
    float3 t_2 = (((mix(float3(0.800000011920928955078125, 0.7200000286102294921875, 0.60000002384185791015625), float3(0.86000001430511474609375, 0.829999983310699462890625, 0.7799999713897705078125), float3(smoothstep(0.20000000298023223876953125, 0.89999997615814208984375, dU / ed_1))) * ((A * 0.699999988079071044921875) + ((K * fast::max((dot(n_2, sun.xyz) * 0.75) + 0.25, 0.0)) * 0.7200000286102294921875))) * (1.0 - (0.550000011920928955078125 * exp(((-gap) * gap) / 0.002199999988079071044921875)))) * mix(0.4199999868869781494140625, 1.0, smoothstep(0.0, ed_1 * 0.75, dU))) * (1.0 - ((0.550000011920928955078125 * x) * x));
    t_2 += ((K * 0.4199999868869781494140625) * powr(fast::max(dot(n_2, hv), 0.0), 50.0));
    c = mix(c, t_2, float3(k_2 * op));
    return (c * mix(0.36000001430511474609375, 1.0, smoothstep(0.0, 0.017999999225139617919921875, dU))) * mix(0.5, 1.0, smoothstep(0.0, 0.00999999977648258209228515625, dL));
}

static inline __attribute__((always_inline))
float3 person(thread const float2& P, constant Numbers& _155, texture2d<float> room, sampler roomSmplr, thread float2& uv, texture2d<float> cam, sampler camSmplr, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, thread float4& key, texture2d<float> folds, sampler foldsSmplr)
{
    float2 param = P;
    float param_1;
    float2 _2208 = place(param, param_1, _155);
    float edge = param_1;
    float2 q = _2208;
    if (edge < 0.0040000001899898052215576171875)
    {
        float2 param_2 = P;
        float3 _2216 = shot(param_2, _155, uv, cam, camSmplr);
        return _2216;
    }
    float S = _155.fO.z;
    float2 ex = _155.fA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 param_3 = q;
    float4 param_4;
    float4 param_5;
    float2 _2240 = warp(param_3, param_4, param_5, _155);
    float4 r0 = param_4;
    float4 r1 = param_5;
    float2 s = mix(q, _2240, float2(edge));
    float2 param_6 = _155.fO.xy + (((ex * s.x) + (ey * s.y)) * S);
    float3 _2263 = shot(param_6, _155, uv, cam, camSmplr);
    float3 c = _2263;
    float3 K = key.xyz;
    float4 sk = folds.sample(foldsSmplr, float2(P.x / _155.size.x, 1.0 - (P.y / _155.size.y)), level(0.0));
    float2 param_7 = q;
    float4 l = lens(param_7, _155);
    float in1 = fast::min(q.y - l.x, l.y - q.y);
    float hole = ((smoothstep(-1.0, 1.0, in1 * S) * smoothstep(0.0, 0.006000000052154064178466796875, l.y - l.x)) * _155.mU.w) * edge;
    float ins = fast::max(r0.x, r1.x);
    float bare = (1.0 - ins) * (1.0 - hole);
    c *= mix(float3(1.0), powr(float3(fast::max(sk.z, 0.0199999995529651641845703125)), float3(0.800000011920928955078125, 1.059999942779541015625, 1.12000000476837158203125)), float3(bare));
    float2 param_8 = q;
    if (central(param_8))
    {
        float red = 0.0;
        float2 z = q - _155.nS.xy;
        red += exp((-dot(z, z)) / 0.004999999888241291046142578125);
        float _2391;
        for (int n = 0; n < 2; n++)
        {
            z = (q - _155.eC[n].xy) - float2(0.0, 0.014999999664723873138427734375);
            red += (0.75 * exp((-dot(z, z)) / 0.01200000010430812835693359375));
            if (n == 0)
            {
                _2391 = -_155.fA.z;
            }
            else
            {
                _2391 = _155.fA.w;
            }
            z = (q - (float2(_2391, 0.0) * 2.099999904632568359375)) - float2(0.0, -0.100000001490116119384765625);
            red += (0.60000002384185791015625 * exp((-dot(z, z)) / 0.010999999940395355224609375));
        }
        red = ((fast::min(red, 1.0) * _155.cry.x) * edge) * bare;
        float3 param_9 = c;
        float L = lum(param_9);
        c = mix(c, (float3(L) * float3(1.75, 0.699999988079071044921875, 0.680000007152557373046875)) + (c * float3(0.180000007152557373046875, 0.0, 0.0)), float3(red * 0.5));
    }
    float2 _2632;
    for (int i = 0; i < 2; i++)
    {
        float4 r = select(r1, r0, bool4(i == 0));
        if (r.x <= 0.0)
        {
            continue;
        }
        float4 B = _155.eB[i];
        float wy = r.w;
        float tr = (sin((_155.time * 52.0) + (float(i) * 2.0)) * 0.5) + (sin((_155.time * 71.0) + 1.0) * 0.5);
        float sA = smoothstep(0.0, 0.01200000010430812835693359375, r.y);
        c *= mix(1.0, (0.550000011920928955078125 + (0.449999988079071044921875 * sA)) * 1.12000000476837158203125, B.w * r.x);
        float2 p = float2(r.z * _155.eD[i].x, (wy * (_155.eD[i].y + _155.eD[i].z)) * 0.5) / float2(0.078000001609325408935546875);
        float4 nz = noiseT.sample(noiseTSmplr, ((p * 0.10999999940395355224609375) + float2(_155.time * 0.070000000298023223876953125, (-_155.time) * 0.0500000007450580596923828125)), level(1.0));
        float3 N = fast::normalize(float3(((p * 0.800000011920928955078125) + ((nz.xy - float2(0.5)) * 0.2199999988079071044921875)) + (float2(tr, -tr) * 0.02999999932944774627685546875), 1.0));
        N = float3(N.xy, sqrt(fast::max(1.0 - dot(N.xy, N.xy), 0.0)));
        float3 R = reflect(float3(0.0, 0.0, -1.0), N);
        float3 param_10 = R;
        float param_11 = 3.400000095367431640625;
        float3 m = mirror(param_10, param_11, room, roomSmplr);
        c += ((((m * 0.054999999701976776123046875) * B.w) * r.x) * smoothstep(0.00200000009499490261077880859375, 0.01200000010430812835693359375, r.y));
        float hx = sign(sun.x + 0.00999999977648258209228515625);
        if (i == 0)
        {
            _2632 = _155.gz.xy;
        }
        else
        {
            _2632 = _155.gz.zw;
        }
        float2 z_1 = (((((p - float2(hx * 0.189999997615814208984375, -0.12999999523162841796875)) - (float2(tr, -tr) * 0.02199999988079071044921875)) - ((nz.xy - float2(0.5)) * 0.0500000007450580596923828125)) - (_2632 * 3.400000095367431640625)) / float2(0.1500000059604644775390625, 0.16500000655651092529296875)) / float2(1.0 + (0.07999999821186065673828125 * tr));
        z_1.x += ((z_1.y * 0.180000007152557373046875) * hx);
        float bent = powr(abs((z_1.x * z_1.x) * z_1.x) + abs((z_1.y * z_1.y) * z_1.y), 0.333000004291534423828125);
        c += (((((((K * 1.35000002384185791015625) + float3(0.07999999821186065673828125)) * (1.0 - smoothstep(0.449999988079071044921875, 1.2000000476837158203125, bent))) * (0.800000011920928955078125 + ((0.20000000298023223876953125 * z_1.y) * (-1.0)))) * B.w) * r.x) * smoothstep(0.0, 0.008000000379979610443115234375, r.y));
        z_1 = (p - float2((-sign(sun.x + 0.00999999977648258209228515625)) * 0.2599999904632568359375, 0.3400000035762786865234375 - (tr * 0.02999999932944774627685546875))) / float2(0.17000000178813934326171875, 0.085000000894069671630859375);
        c += ((((((K * 0.89999997615814208984375) + float3(0.0500000007450580596923828125)) * exp((-dot(z_1, z_1)) * 1.39999997615814208984375)) * 0.550000011920928955078125) * B.w) * r.x);
        float top = ((1.0 - (B.z * 0.560000002384185791015625)) + ((0.100000001490116119384765625 * (nz.z - 0.5)) * B.z)) + ((0.039999999105930328369140625 * sin((r.z * 7.0) + (_155.time * 19.0))) * B.z);
        float pool = smoothstep(top - 0.0599999986588954925537109375, top + 0.0599999986588954925537109375, wy) * step(0.00999999977648258209228515625, B.z);
        float param_12 = 0.949999988079071044921875;
        float param_13 = 0.3499999940395355224609375;
        float param_14 = abs(r.z);
        float bead = (exp(((-(wy - top)) * (wy - top)) / 0.0040000001899898052215576171875) * stepDown(param_12, param_13, param_14)) * smoothstep(0.300000011920928955078125, 0.75, nz.y + ((0.25 * sign(sun.x)) * r.z));
        c = mix(c, ((c * 1.2999999523162841796875) + (K * (0.04500000178813934326171875 + (0.75 * bead)))) + (amb * 0.02999999932944774627685546875), float3((pool * r.x) * fast::min(B.z * 4.0, 1.0)));
    }
    float2 param_15 = q;
    if (central(param_15))
    {
        for (int i_1 = 0; i_1 < 2; i_1++)
        {
            float4 r_1 = select(r1, r0, bool4(i_1 == 0));
            float2 z_2 = q - _155.eC[i_1].xy;
            float v = dot(z_2, float2(-_155.eC[i_1].w, _155.eC[i_1].z));
            float param_16 = (v - (_155.eD[i_1].z * fast::max(1.0 - (r_1.z * r_1.z), 0.0))) / 0.0074999998323619365692138671875;
            float param_17 = 1.0499999523162841796875;
            float param_18 = 0.85000002384185791015625;
            float param_19 = abs(r_1.z);
            c *= (1.0 - (((((_155.eB[i_1].y * edge) * 0.800000011920928955078125) * exp(-sq(param_16))) * stepDown(param_17, param_18, param_19)) * step(-0.4000000059604644775390625, r_1.y)));
        }
    }
    if (hole > 0.0)
    {
        float2 param_20 = q;
        float4 param_21 = l;
        float3 param_22 = K;
        c = mix(c, inside(param_20, param_21, param_22, _155, sun, amb, noiseT, noiseTSmplr), float3(hole));
    }
    float3 _2945;
    if (_155.fade < 1.0)
    {
        float2 param_23 = P;
        float3 _2950 = shot(param_23, _155, uv, cam, camSmplr);
        _2945 = mix(_2950, c, float3(_155.fade));
    }
    else
    {
        _2945 = c;
    }
    return _2945;
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _155 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> cam [[texture(1)]], texture2d<float> folds [[texture(2)]], texture2d<float> wet [[texture(3)]], texture2d<float> room [[texture(4)]], sampler noiseTSmplr [[sampler(0)]], sampler camSmplr [[sampler(1)]], sampler foldsSmplr [[sampler(2)]], sampler wetSmplr [[sampler(3)]], sampler roomSmplr [[sampler(4)]])
{
    pictureFragment_out out = {};
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _155.size;
    float2 P1 = P;
    float4 w0 = float4(0.0);
    float cov = 0.0;
    float film = 0.0;
    float hgt = 0.0;
    float S = _155.nearS;
    float shade = 0.0;
    float3 N = float3(0.0, 0.0, 1.0);
    float3 K = in.key1.xyz;
    bool _3056 = _155.gate[2u] > 0.5;
    bool _3073;
    if (_3056)
    {
        float2 param = P;
        float2 param_1 = P;
        float param_2 = length(local(param, _155) - float2(0.0, -0.2199999988079071044921875)) / fast::max(_155.fade, 0.001000000047497451305389404296875);
        _3073 = ownAt(param_1, param_2, _155) <= 0.0;
    }
    else
    {
        _3073 = _3056;
    }
    if (_3073)
    {
        discard_fragment();
    }
    if (_155.gate[0u] > 0.5)
    {
        w0 = wet.sample(wetSmplr, in.uv, level(0.0));
        if (w0.x > 0.0199999995529651641845703125)
        {
            film = fast::min(w0.z / fast::max(w0.x, 0.0199999995529651641845703125), 1.0);
            float4 param_3 = w0;
            hgt = waterHeight(param_3, _155);
            float2 e = float2(1.60000002384185791015625) / float2(int2(wet.get_width(), wet.get_height()));
            float4 param_4 = wet.sample(wetSmplr, (in.uv + float2(e.x, 0.0)), level(0.0));
            float4 param_5 = wet.sample(wetSmplr, (in.uv - float2(e.x, 0.0)), level(0.0));
            float4 param_6 = wet.sample(wetSmplr, (in.uv - float2(0.0, e.y)), level(0.0));
            float4 param_7 = wet.sample(wetSmplr, (in.uv + float2(0.0, e.y)), level(0.0));
            float2 g = float2(waterHeight(param_4, _155) - waterHeight(param_5, _155), waterHeight(param_6, _155) - waterHeight(param_7, _155)) / ((e * 2.0) * _155.size);
            cov = mix(smoothstep(0.17000000178813934326171875, 0.3400000035762786865234375, w0.x), smoothstep(0.0199999995529651641845703125, 0.300000011920928955078125, w0.x), film);
            g *= (1.2999999523162841796875 * mix(1.0, smoothstep(0.02999999932944774627685546875, 0.60000002384185791015625, w0.x), film));
            N = fast::normalize(float3(-g, 1.0));
            P1 = P - ((N.xy * mix((hgt * 1.89999997615814208984375) + (S * 0.039999999105930328369140625), (hgt * 1.2999999523162841796875) + (S * 0.00999999977648258209228515625), film)) * cov);
        }
        float4 ws = wet.sample(wetSmplr, (in.uv + ((float2(in.sun1.x * 0.01600000075995922088623046875, (-in.sun1.y) * 0.0199999995529651641845703125) * S) / _155.size)), level(0.0));
        shade = (smoothstep(0.100000001490116119384765625, 0.75, ws.x) * (1.0 - cov)) * folds.sample(foldsSmplr, in.uv, level(0.0)).w;
    }
    bool _3229 = cov < 0.0040000001899898052215576171875;
    bool _3235;
    if (_3229)
    {
        _3235 = _155.cry.w >= 1.0;
    }
    else
    {
        _3235 = _3229;
    }
    if (_3235)
    {
        float2 param_8 = P;
        float param_9;
        float2 _3242 = place(param_8, param_9, _155);
        float ed = param_9;
        if (ed < 0.0040000001899898052215576171875)
        {
            out.o = float4(cam.sample(camSmplr, in.uv, level(0.0)).xyz, 1.0);
            return out;
        }
    }
    float2 param_10 = P1;
    float3 c = person(param_10, _155, room, roomSmplr, in.uv, cam, camSmplr, in.sun, in.amb, noiseT, noiseTSmplr, in.key, folds, foldsSmplr);
    c *= (1.0 - (0.4199999868869781494140625 * shade));
    if (cov > 0.0)
    {
        float f = dot(N.xy, in.sun1.xy) / fast::max(length(in.sun1.xy), 0.00999999977648258209228515625);
        float nz = N.z;
        float F = 0.02999999932944774627685546875 + (0.800000011920928955078125 * powr(fast::max(1.0 - nz, 0.0), 3.2000000476837158203125));
        float3 R = reflect(float3(0.0, 0.0, -1.0), N);
        float3 param_11 = R;
        float param_12 = mix(1.60000002384185791015625, 2.2000000476837158203125, film);
        float3 m = mirror(param_11, param_12, room, roomSmplr);
        float3 param_13 = m;
        float3 param_14 = K;
        float Lm = lum(param_13) / fast::max(lum(param_14), 0.00999999977648258209228515625);
        float3 b = c * ((1.0 + (mix(0.550000011920928955078125, 0.949999988079071044921875, film) * fast::max(-f, 0.0))) - (mix(0.3499999940395355224609375, 0.2199999988079071044921875, film) * fast::max(f, 0.0)));
        float param_15 = 0.800000011920928955078125;
        float param_16 = 0.25;
        float param_17 = nz;
        float3 a = (b * (1.0 - (mix(0.4199999868869781494140625, 0.0, film) * stepDown(param_15, param_16, param_17)))) * mix(1.0, 0.89999997615814208984375, film);
        a = mix(a, m * 1.10000002384185791015625, float3(fast::min(F, 0.85000002384185791015625) * mix(0.800000011920928955078125, 0.2199999988079071044921875, film)));
        float sp = fast::max(dot(N, fast::normalize(in.sun1.xyz + float3(0.0, 0.0, 1.0))), 0.0);
        sp *= sp;
        sp *= sp;
        sp *= sp;
        sp *= sp;
        sp *= sp;
        a += (K * (((smoothstep(1.2999999523162841796875, 2.900000095367431640625, Lm) * 0.949999988079071044921875) * (1.0 - film)) + (film * (((((1.10000002384185791015625 * sp) * sp) * sp) + (0.100000001490116119384765625 * sp)) + 0.01200000010430812835693359375))));
        float3 param_18 = a;
        a /= float3(1.0 + (fast::max(lum(param_18) - 0.800000011920928955078125, 0.0) * 0.550000011920928955078125));
        c = mix(c, a, float3(cov));
    }
    c = sqrt(fast::max(c, float3(0.0)));
    float3 _3424;
    if (_155.cry.w < 1.0)
    {
        _3424 = mix(cam.sample(camSmplr, in.uv, level(0.0)).xyz, c, float3(_155.cry.w));
    }
    else
    {
        _3424 = c;
    }
    out.o = float4(_3424, 1.0);
    return out;
}
"""

    private val pictureFragmentLight = MetalStage(
        text = PICTURE_FRAGMENT_LIGHT,
        entry = "pictureFragment",
        size = 432,
        numbers = mapOf(
            "other" to MetalNumbers(0, 4, count = 3, stride = 16),
            "size" to MetalNumbers(48, 2),
            "time" to MetalNumbers(56, 1),
            "fO" to MetalNumbers(64, 4),
            "fA" to MetalNumbers(80, 4),
            "fL" to MetalNumbers(96, 4),
            "mT" to MetalNumbers(112, 4),
            "mU" to MetalNumbers(128, 4),
            "hd" to MetalNumbers(144, 4),
            "ro" to MetalNumbers(160, 2),
            "bR" to MetalNumbers(176, 4),
            "bL" to MetalNumbers(192, 4),
            "bA" to MetalNumbers(208, 4),
            "nS" to MetalNumbers(224, 4),
            "eC" to MetalNumbers(240, 4, count = 2, stride = 16),
            "eS" to MetalNumbers(272, 4, count = 2, stride = 16),
            "eD" to MetalNumbers(304, 4, count = 2, stride = 16),
            "eB" to MetalNumbers(336, 4, count = 2, stride = 16),
            "gz" to MetalNumbers(368, 4),
            "cry" to MetalNumbers(384, 4),
            "fade" to MetalNumbers(400, 1),
            "gate" to MetalNumbers(416, 3),
            "nearS" to MetalNumbers(428, 1),
        ),
        textures = mapOf("noiseT" to 0, "cam" to 1, "folds" to 2, "wet" to 3, "room" to 4),
        samplers = mapOf("noiseT" to 0, "cam" to 1, "folds" to 2, "wet" to 3, "room" to 4),
    )

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xb4a75ada531e142buL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x86a418dce982bbfauL),
        "rows" to MetalProgram(fullVertex, lightRowsFragment, 0xa834ec23f51719d2uL),
        "mirror" to MetalProgram(mirrorVertex, mirrorFragment, 0x6b9996f202c67b86uL),
        "head" to MetalProgram(headVertex, headFragment, 0x1790f8686f397bebuL),
        "folds" to MetalProgram(faceVertex, foldsFragment, 0x3940a847da2ee57auL),
        "blob" to MetalProgram(blobVertex, blobFragment, 0x69507d0ca1bd87bduL),
        "picture" to MetalProgram(faceVertex, pictureFragment, 0xb9f000d16a42a8b5uL),
        "drop" to MetalProgram(dropVertex, dropFragment, 0x0dbbdf9f553ff437uL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xbfa7d47fc19bc0abuL),
        "room" to MetalProgram(fullVertex, roomFragment, 0xf12ae22c35f4957auL),
        "rows" to MetalProgram(fullVertex, lightRowsFragment, 0x27d770132474cf52uL),
        "mirror" to MetalProgram(mirrorVertex, mirrorFragment, 0x3e834fefe73df2c6uL),
        "head" to MetalProgram(headVertex, headFragment, 0x191a15defc49d1fbuL),
        "folds" to MetalProgram(faceVertex, foldsFragment, 0xd700e21b89c7c916uL),
        "blob" to MetalProgram(blobVertex, blobFragment, 0xee7790ff699870d9uL),
        "picture" to MetalProgram(faceVertex, pictureFragmentLight, 0x8aa914765d363da1uL),
        "drop" to MetalProgram(dropVertex, dropFragment, 0x870b2140bf632683uL),
    )
}
