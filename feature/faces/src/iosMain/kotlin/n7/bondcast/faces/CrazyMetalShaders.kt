package n7.bondcast.faces

/**
 * [CrazyShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.
 */
internal object CrazyMetalShaders {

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

    private const val IRIS_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float4 at[8];
};

struct irisFragment_out
{
    float4 o [[color(0)]];
};

fragment irisFragment_out irisFragment(constant Numbers& _16 [[buffer(0)]], texture2d<float> cam [[texture(0)]], sampler camSmplr [[sampler(0)]], float4 gl_FragCoord [[position]])
{
    irisFragment_out out = {};
    float4 k = _16.at[int(gl_FragCoord.x)];
    float4 s = float4(0.0);
    for (int i = 0; i < 16; i++)
    {
        float a = ((float(i) + 0.5) * 0.19634999334812164306640625) - 0.3499999940395355224609375;
        float r = ((i & 1) == 0) ? 0.62000000476837158203125 : 0.800000011920928955078125;
        float2 p = k.xy + ((float2(cos(a * 1.269999980926513671875), sin(a * 1.269999980926513671875)) * k.z) * r);
        float3 c = cam.sample(camSmplr, float2(p.x / _16.size.x, 1.0 - (p.y / _16.size.y))).xyz;
        c *= c;
        float l = dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
        s += (float4(c, 1.0) / float4((l * l) + 0.0040000001899898052215576171875));
    }
    out.o = float4(s.xyz / float3(s.w), k.w);
    return out;
}
"""

    private val irisFragment = MetalStage(
        text = IRIS_FRAGMENT,
        entry = "irisFragment",
        size = 144,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "at" to MetalNumbers(16, 4, count = 8, stride = 16),
        ),
        textures = mapOf("cam" to 0),
        samplers = mapOf("cam" to 0),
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
    float drift;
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

fragment mirrorFragment_out mirrorFragment(mirrorFragment_in in [[stage_in]], constant Numbers& _159 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]])
{
    mirrorFragment_out out = {};
    float2 p = (in.uv * 2.0) - float2(1.0);
    float r = fast::min(dot(p, p), 0.999000012874603271484375);
    float3 n = float3(p, sqrt(1.0 - r));
    float3 R = float3(p * (2.0 * n.z), ((2.0 * n.z) * n.z) - 1.0);
    float el = asin(fast::clamp(-R.y, -1.0, 1.0)) + (_159.drift * 0.300000011920928955078125);
    float az = precise::atan2(R.x, R.z + 9.9999997473787516355514526367188e-05) + _159.drift;
    float3 W = float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375);
    float2 fu = float2(0.5) + (float2(R.x, -R.y) * float2(0.519999980926513671875, 0.5));
    float face = 1.0 - smoothstep(0.119999997317790985107421875, 0.36000001430511474609375, length(float2(fu.x - _159.at.x, fast::max(fu.y - _159.at.y, 0.0))));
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
    c += ((((((K * float3(1.0, 0.7599999904632568359375, 0.5)) * ground) * 0.17000000178813934326171875) * smoothstep(-0.100000001490116119384765625, 1.0, sin(((el * 7.5) + (1.2999999523162841796875 * sin((az * 2.2999999523162841796875) + 1.0))) + (0.4000000059604644775390625 * sin(az * 5.099999904632568359375))))) * smoothstep(-1.5, -1.0, el)) * (0.449999988079071044921875 + (0.550000011920928955078125 * smoothstep(0.100000001490116119384765625, 0.699999988079071044921875, abs(az)))));
    c *= fast::min(1.0, (1.25 * unit) / fast::max(dot(c, W), 9.9999997473787516355514526367188e-05));
    float side = in.key.w;
    float kaz = (side * 0.949999988079071044921875) + ((side >= 0.0) ? 0.119999997317790985107421875 : (-0.119999997317790985107421875));
    float2 param_14 = float2(az, el);
    float2 param_15 = float2(kaz, 0.7799999713897705078125);
    float2 param_16 = float2(0.4600000083446502685546875, 0.2700000107288360595703125);
    float param_17 = 0.039999999105930328369140625;
    float lamp = box(param_14, param_15, param_16, param_17);
    lamp *= (0.550000011920928955078125 + (0.449999988079071044921875 * smoothstep(0.5, 1.0499999523162841796875, el)));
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
    float2 param_28 = float2(az, el);
    float2 param_29 = float2(kaz * 0.60000002384185791015625, -0.800000011920928955078125);
    float2 param_30 = float2(0.550000011920928955078125, 0.1599999964237213134765625);
    float param_31 = 0.20000000298023223876953125;
    float low = box(param_28, param_29, param_30, param_31);
    c += (K * ((((((float3(1.0, 0.800000011920928955078125, 0.550000011920928955078125) * low) * 1.25) + float3(lamp * 4.400000095367431640625)) + float3(big * 0.449999988079071044921875)) + float3(strip * 1.2999999523162841796875)) + float3(rim * 0.5)));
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
            "drift" to MetalNumbers(8, 1),
        ),
        textures = mapOf("env" to 0),
        samplers = mapOf("env" to 0),
    )

    private const val MOUTH_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct mouthVertex_out
{
    float2 v [[user(locn0)]];
    float4 gl_Position [[position]];
};

struct mouthVertex_in
{
    float2 a [[attribute(0)]];
    float2 b [[attribute(1)]];
};

vertex mouthVertex_out mouthVertex(mouthVertex_in in [[stage_in]], constant Numbers& _27 [[buffer(0)]])
{
    mouthVertex_out out = {};
    out.v = in.b;
    out.gl_Position = float4(((in.a.x / _27.size.x) * 2.0) - 1.0, 1.0 - ((in.a.y / _27.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val mouthVertex = MetalStage(
        text = MOUTH_VERTEX,
        entry = "mouthVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        attributes = listOf(MetalAttribute("a", 0, 2), MetalAttribute("b", 1, 2)),
    )

    private const val MOUTH_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct mouthFragment_out
{
    float4 o [[color(0)]];
};

struct mouthFragment_in
{
    float2 v [[user(locn0)]];
};

fragment mouthFragment_out mouthFragment(mouthFragment_in in [[stage_in]])
{
    mouthFragment_out out = {};
    out.o = float4(in.v, 0.0, 1.0);
    return out;
}
"""

    private val mouthFragment = MetalStage(
        text = MOUTH_FRAGMENT,
        entry = "mouthFragment",
    )

    private const val FACE_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 cheek;
    float2 size;
    int slot;
};

struct faceVertex_out
{
    float4 key [[user(locn0)]];
    float4 sun [[user(locn1)]];
    float3 amb [[user(locn2)]];
    float3 skin [[user(locn3)]];
    float2 side [[user(locn4)]];
    float2 P [[user(locn5)]];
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

static inline __attribute__((always_inline))
void sides(thread float3& skin, texture2d<float> env, sampler envSmplr, constant Numbers& _93, thread float2& side)
{
    float3 w = float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375);
    float3 a = env.sample(envSmplr, _93.cheek.xy, level(3.0)).xyz;
    float3 b = env.sample(envSmplr, _93.cheek.zw, level(3.0)).xyz;
    side = fast::clamp(powr(float2(dot(a * a, w), dot(b * b, w)) / float2(fast::max(dot(skin, w), 0.0040000001899898052215576171875)), float2(0.550000011920928955078125)), float2(0.4000000059604644775390625), float2(1.0));
}

vertex faceVertex_out faceVertex(constant Numbers& _93 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], uint gl_VertexID [[vertex_id]])
{
    faceVertex_out out = {};
    float2 p = float2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    out.gl_Position = float4((p * 2.0) - float2(1.0), 0.0, 1.0);
    out.P = float2(p.x, 1.0 - p.y) * _93.size;
    int param = _93.slot;
    lamp(param, lightT, lightTSmplr, out.key, out.amb, out.skin, out.sun);
    sides(out.skin, env, envSmplr, _93, out.side);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val faceVertex = MetalStage(
        text = FACE_VERTEX,
        entry = "faceVertex",
        size = 32,
        numbers = mapOf(
            "cheek" to MetalNumbers(0, 4),
            "size" to MetalNumbers(16, 2),
            "slot" to MetalNumbers(24, 1),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
    )

    private const val FACE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Lids
{
    float x;
    float x1;
    float w;
    float vu;
    float vl;
    float gap;
    float eu;
    float el;
    float ee;
    float e;
    float top;
};

struct Numbers
{
    float4 mO;
    float4 mA;
    float4 mJ;
    float4 mK;
    float2 size;
    float4 other[3];
    int slot;
    float4 eC[2];
    float4 eS[2];
    float4 eD[2];
    float4 eL[2];
    float4 eG[2];
    float4 eP[2];
    float4 eM[2];
    float show;
    float4 head;
};

struct faceFragment_out
{
    float4 o [[color(0)]];
};

struct faceFragment_in
{
    float4 key [[user(locn0), flat]];
    float4 sun [[user(locn1), flat]];
    float3 amb [[user(locn2), flat]];
    float3 skin [[user(locn3), flat]];
    float2 side [[user(locn4), flat]];
    float2 P [[user(locn5)]];
};

static inline __attribute__((always_inline))
float3 border(thread const float2& dir, thread const float4& q, thread const float4& s, thread const float& cl, thread const float& inner)
{
    bool t = dir.y < 0.0;
    float g = q.w;
    float _2250;
    if (t)
    {
        _2250 = q.y;
    }
    else
    {
        _2250 = q.z;
    }
    float Rt = 1.0 / length(dir / float2(q.x, _2250));
    float _2268;
    if (t)
    {
        _2268 = s.y;
    }
    else
    {
        _2268 = s.z;
    }
    float Rs = 1.0 / length(dir / float2(s.x, _2268));
    float _2288;
    if ((dir.x * inner) > 0.0)
    {
        _2288 = s.w;
    }
    else
    {
        _2288 = 0.3300000131130218505859375;
    }
    float Bd = 1.0 / length(dir / float2(_2288, t ? 0.4199999868869781494140625 : 0.3400000035762786865234375));
    float Ro = (Rt + (0.01400000043213367462158203125 * g)) + 0.00150000001303851604461669921875;
    float up = smoothstep(0.20000000298023223876953125, 0.85000002384185791015625, -dir.y);
    float sh = smoothstep(0.0, 0.20000000298023223876953125, cl);
    Bd = fast::max(Bd, Ro * 1.10000002384185791015625);
    Rs += (((((0.0320000015199184417724609375 * sh) + (0.0199999995529651641845703125 * cl)) * mix(0.300000011920928955078125, 1.0, fast::min(g, 1.0))) * up) + ((0.004999999888241291046142578125 + (0.0130000002682209014892578125 * abs(dir.y))) * g));
    float lim = Bd - (2.2000000476837158203125 * (Bd - Ro));
    float h = fast::clamp(0.5 + ((0.5 * (lim - Rs)) / 0.014999999664723873138427734375), 0.0, 1.0);
    return float3(Rt, mix(mix(Rs, lim, h) + (((0.014999999664723873138427734375 * h) * (1.0 - h)) * g), Rs, step(Ro, Rs)), Bd);
}

static inline __attribute__((always_inline))
Lids lidsAt(thread const int& i, thread const float2& l, thread const float& Rt, thread const float& soft, constant Numbers& _290)
{
    float4 q = _290.eD[i];
    float4 lid = _290.eL[i];
    float _1366;
    if (l.y < 0.0)
    {
        _1366 = q.y;
    }
    else
    {
        _1366 = q.z;
    }
    float qv = _1366;
    float x = l.x / q.x;
    float x1 = fast::clamp(x, -1.0, 1.0);
    float w = sqrt(fast::max(1.0 - (x1 * x1), 0.0));
    float meet = q.z * mix(0.87999999523162841796875, 0.62000000476837158203125, fast::min(q.w, 1.0));
    float ku = mix(-q.y, meet + 0.0040000001899898052215576171875, lid.x);
    float kl = mix(q.z, meet - 0.0040000001899898052215576171875, lid.y);
    float vu = ku * w;
    float vl = kl * w;
    float sl = x1 / (q.x * fast::max(w, 0.100000001490116119384765625));
    float _1438;
    if (l.y < vu)
    {
        _1438 = x1 / (q.x * fast::max(w, soft));
    }
    else
    {
        _1438 = sl;
    }
    float su = _1438;
    float eu = (l.y - vu) / sqrt(1.0 + (((ku * ku) * su) * su));
    float el = (vl - l.y) / sqrt(1.0 + (((kl * kl) * sl) * sl));
    float far = length(l / float2(q.x, qv));
    float ee = ((1.0 - far) * far) / fast::max(length(l / float2(q.x * q.x, qv * qv)), 0.001000000047497451305389404296875);
    if (length(l) < (0.300000011920928955078125 * Rt))
    {
        ee = 0.699999988079071044921875 * Rt;
    }
    bool _1520 = ku > 0.0;
    bool _1526;
    if (_1520)
    {
        _1526 = l.y < 0.0;
    }
    else
    {
        _1526 = _1520;
    }
    if (_1526)
    {
        eu = fast::min(eu, -length(float2(fast::max(abs(l.x) - q.x, 0.0), l.y)));
    }
    return Lids{ x, x1, w, vu, vl, kl - ku, eu, el, ee, fast::min(fast::min(eu, el), ee), smoothstep(-0.02999999932944774627685546875, 0.02999999932944774627685546875, el - eu) };
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float2 lipShift(thread const float& x, thread const float& y, thread const float& w, thread const float& k, thread const float& a, thread const float& b)
{
    float W = w + (y * k);
    float g = x / W;
    float e = fast::max(0.0, 1.0 - (g * g));
    float t = fast::clamp((y - a) / (b - a), 0.0, 1.0);
    float p = (e * e) * (3.0 - (2.0 * e));
    float dp = ((((((6.0 * e) * (1.0 - e)) * 2.0) * g) * g) * k) / W;
    float f = 1.0 - ((t * t) * (3.0 - (2.0 * t)));
    float df = (((-6.0) * t) * (1.0 - t)) / (b - a);
    return float2(p * f, (dp * f) + (p * df));
}

static inline __attribute__((always_inline))
float2 jawWarp(thread float2& p, constant Numbers& _290)
{
    float2 O = _290.mO.xy;
    float S = _290.mO.z;
    float2 ex = _290.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 d = (p - O) / float2(S);
    bool _339 = dot(d, d) < 0.449999988079071044921875;
    bool _352;
    if (_339)
    {
        _352 = (abs(_290.mJ.x) + abs(_290.mJ.y)) > 0.0005000000237487256526947021484375;
    }
    else
    {
        _352 = _339;
    }
    if (_352)
    {
        float2 q = float2(dot(d, ex), dot(d, ey));
        bool right = q.x >= 0.0;
        float x = abs(q.x);
        float _374;
        if (right)
        {
            _374 = _290.mA.w;
        }
        else
        {
            _374 = _290.mA.z;
        }
        float w = _374;
        float _385;
        if (right)
        {
            _385 = _290.mJ.w;
        }
        else
        {
            _385 = _290.mJ.z;
        }
        float corner = _385;
        float _396;
        if (right)
        {
            _396 = _290.mK.y;
        }
        else
        {
            _396 = _290.mK.x;
        }
        float k = _396;
        float t = fast::min(x / w, 1.0);
        float seam = mix(_290.mO.w, corner, t * t);
        float y0 = q.y - seam;
        bool low = y0 > 0.0;
        y0 = abs(y0);
        float3 _431;
        if (low)
        {
            _431 = float3(k, 0.039999999105930328369140625, 0.4199999868869781494140625);
        }
        else
        {
            _431 = float3(1.0, 0.0199999995529651641845703125, 0.1500000059604644775390625);
        }
        float3 z = _431;
        float y = y0;
        float _471;
        for (int n = 0; n < 3; n++)
        {
            float param = x;
            float param_1 = y;
            float param_2 = w;
            float param_3 = z.x;
            float param_4 = z.y;
            float param_5 = z.z;
            if (low)
            {
                _471 = _290.mJ.x;
            }
            else
            {
                _471 = _290.mJ.y;
            }
            float2 m = lipShift(param, param_1, param_2, param_3, param_4, param_5) * _471;
            y = fast::max(y - (((y + m.x) - y0) / (1.0 + m.y)), 0.0);
        }
        float _497;
        if (low)
        {
            _497 = seam + y;
        }
        else
        {
            _497 = seam - y;
        }
        q.y = _497;
        p = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    return p;
}

static inline __attribute__((always_inline))
float2 toUv(thread const float2& p, constant Numbers& _290)
{
    return float2(p.x / _290.size.x, 1.0 - (p.y / _290.size.y));
}

static inline __attribute__((always_inline))
float3 camera(thread const float2& q, constant Numbers& _290, texture2d<float> cam, sampler camSmplr)
{
    float2 param = q;
    return cam.sample(camSmplr, toUv(param, _290)).xyz;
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
float3 throatAt(thread const float2& p, thread const float2& m, constant Numbers& _290, texture2d<float> env, sampler envSmplr, thread float4& key, thread float3& skin)
{
    float deep = m.y / fast::max(m.x, 0.0500000007450580596923828125);
    float2 param = p;
    float3 param_1 = env.sample(envSmplr, toUv(param, _290), level(5.0)).xyz;
    float3 en = lin(param_1);
    float3 t = mix((en * float3(0.1599999964237213134765625, 0.0350000001490116119384765625, 0.02999999932944774627685546875)) + (key.xyz * float3(0.0500000007450580596923828125, 0.0089999996125698089599609375, 0.008000000379979610443115234375)), float3(0.006000000052154064178466796875, 0.00200000009499490261077880859375, 0.00200000009499490261077880859375), float3(smoothstep(0.0, 0.62000000476837158203125, deep)));
    float2 param_2 = _290.mO.xy;
    float3 param_3 = env.sample(envSmplr, toUv(param_2, _290), level(3.0)).xyz;
    float3 param_4 = lin(param_3);
    float3 param_5 = skin;
    return t * fast::clamp((lum(param_4) / fast::max(lum(param_5), 0.00999999977648258209228515625)) * 1.5, 0.25, 1.0);
}

static inline __attribute__((always_inline))
float3 env2(thread const float2& p, thread const float& l, constant Numbers& _290, texture2d<float> env, sampler envSmplr)
{
    float2 param = p;
    float3 param_1 = env.sample(envSmplr, toUv(param, _290), level(l)).xyz;
    return lin(param_1);
}

static inline __attribute__((always_inline))
float3 lidEdge(thread float3& c, thread const Lids& s, thread const int& i, thread const float2& l, thread const float& T, thread float3& rim, thread const float3& shine, thread const float3& ls, thread const float& inner, constant Numbers& _290, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float4 q = _290.eD[i];
    float4 lid = _290.eL[i];
    float eb = (-s.e) / T;
    float open = smoothstep(0.0, 0.0500000007450580596923828125, s.gap);
    float _1589;
    if (l.y < 0.0)
    {
        _1589 = q.y;
    }
    else
    {
        _1589 = q.z;
    }
    float qv = _1589;
    float G1 = fast::min(q.w, 1.0);
    bool _1604 = eb < 1.7999999523162841796875;
    bool _1610;
    if (_1604)
    {
        _1610 = lid.w > 0.5;
    }
    else
    {
        _1610 = _1604;
    }
    if (_1610)
    {
        float2 od = fast::normalize(mix(l / float2(q.x * q.x, qv * qv), float2(l.x * 2.0, -0.100000001490116119384765625), float2(s.top * step(0.300000011920928955078125, lid.x))) + float2(9.9999997473787516355514526367188e-06));
        float3 nr = fast::normalize(float3(od * ((fast::clamp(eb, 0.0, 1.2000000476837158203125) * 1.60000002384185791015625) - 1.0499999523162841796875), 0.699999988079071044921875));
        float wet = noiseT.sample(noiseTSmplr, float2(l.x * 2.599999904632568359375, (l.y * 2.599999904632568359375) + _290.eP[i].y), level(1.0)).z;
        rim *= (0.20000000298023223876953125 + (fast::max(dot(nr, ls) + 0.25, 0.0) / 1.25));
        rim += (((shine * powr(fast::max(dot(nr, fast::normalize(ls + float3(0.0, 0.0, 1.0))), 0.0), 30.0)) * smoothstep(0.3499999940395355224609375, 0.800000011920928955078125, wet)) * (1.0 - (0.699999988079071044921875 * s.top)));
        rim *= mix(float3(1.0), float3(0.800000011920928955078125, 0.7400000095367431640625, 0.730000019073486328125), float3(s.top));
        rim = mix(rim, rim * float3(1.2200000286102294921875, 0.86000001430511474609375, 0.819999992847442626953125), float3((smoothstep(0.550000011920928955078125, 0.949999988079071044921875, s.x * inner) * smoothstep(-0.0599999986588954925537109375, 0.0, l.y)) * (1.0 - smoothstep(0.0199999995529651641845703125, 0.070000000298023223876953125, l.y))));
        c = mix(c, rim, float3(((1.0 - smoothstep(0.550000011920928955078125, 1.75, eb)) * G1) * mix(0.3499999940395355224609375, 1.0, open)));
    }
    float param = (l.y - (0.5 * (s.vu + s.vl))) / 0.003800000064074993133544921875;
    c *= (1.0 - ((((0.7200000286102294921875 * (1.0 - open)) * fast::max(G1, 0.800000011920928955078125 * lid.x)) * exp(-sq(param))) * smoothstep(0.0, 0.20000000298023223876953125, s.w)));
    float param_1 = (eb - 1.5) / 0.800000011920928955078125;
    return c * (1.0 - (((mix(0.100000001490116119384765625, 0.550000011920928955078125, s.top * smoothstep(0.100000001490116119384765625, 0.60000002384185791015625, s.w)) * exp(-sq(param_1))) * smoothstep(-0.20000000298023223876953125, 0.60000002384185791015625, eb)) * fast::max(G1, lid.x)));
}

static inline __attribute__((always_inline))
float3 mirror(thread const float3& R, thread const float& l, texture2d<float> room, sampler roomSmplr)
{
    float3 h = fast::normalize(R + float3(0.0, 0.0, 1.019999980926513671875));
    return room.sample(roomSmplr, ((h.xy * 0.5) + float2(0.5)), level(l)).xyz;
}

static inline __attribute__((always_inline))
float3 ball(thread const int& i, thread const float3& n, thread const float& vis, thread const float& dr, constant Numbers& _290, thread float4& key, thread float3& skin, texture2d<float> room, sampler roomSmplr, thread float2& side, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> irisT, sampler irisTSmplr)
{
    float4 G = _290.eG[i];
    float4 B = _290.eP[i];
    float _684;
    if (i == 0)
    {
        _684 = side.x;
    }
    else
    {
        _684 = side.y;
    }
    float3 K = key.xyz * _684;
    float3 L = sun.xyz;
    float3 g = G.xyz;
    float3 tx = fast::normalize(float3(g.z, 0.0, -g.x));
    float3 ty = cross(g, tx);
    float3x3 T = float3x3(float3(tx), float3(ty), float3(g));
    float3 d = n * T;
    float3 vo = float3(0.0, 0.0, 1.0) * T;
    float si = G.w;
    float ci = sqrt(1.0 - (si * si));
    float rr = length(d.xy);
    float q = rr / si;
    float cor = (1.0 - smoothstep(0.800000011920928955078125, 1.2200000286102294921875, q)) * step(0.0, d.z);
    float3 no = fast::normalize(d + float3((d.xy * 0.4199999868869781494140625) * cor, 0.0));
    float3 nw = fast::normalize(n + (T * float3((d.xy * 0.4199999868869781494140625) * cor, 0.0)));
    float ndl = dot(n, L);
    float wrap = powr(fast::clamp((ndl + 0.4199999868869781494140625) / 1.41999995708465576171875, 0.0, 1.0), 1.25);
    float3 light = ((((K * wrap) * 1.62000000476837158203125) + (amb * (0.75 - (0.3499999940395355224609375 * n.y)))) * vis) + ((skin * ((fast::max(n.y, 0.0) * 0.3400000035762786865234375) + 0.0500000007450580596923828125)) * (0.4000000059604644775390625 + (0.60000002384185791015625 * vis)));
    float a = precise::atan2(d.y, d.x + 9.9999997473787516355514526367188e-06) * 0.15915493667125701904296875;
    float th = acos(fast::clamp(d.z, -1.0, 1.0)) * 0.31830990314483642578125;
    float3 w = mix(float3(0.959999978542327880859375, 0.944999992847442626953125, 0.920000016689300537109375), float3(0.89999997615814208984375, 0.699999988079071044921875, 0.62000000476837158203125), float3(smoothstep(0.20000000298023223876953125, 0.62000000476837158203125, th) * 0.550000011920928955078125));
    float ve = powr(1.0 - abs((noiseT.sample(noiseTSmplr, float2((a * 2.0) + B.y, (th * 0.550000011920928955078125) + (0.100000001490116119384765625 * sin(a * 31.3999996185302734375))), level(1.0)).x * 2.0) - 1.0), 18.0);
    float f3 = 0.5;
    ve += (0.449999988079071044921875 * powr(1.0 - abs((noiseT.sample(noiseTSmplr, float2(a * 4.0, (th * 0.89999997615814208984375) + B.y), level(0.800000011920928955078125)).y * 2.0) - 1.0), 20.0));
    w = mix(w, float3(0.699999988079071044921875, 0.1599999964237213134765625, 0.119999997317790985107421875), float3((ve * smoothstep(0.20000000298023223876953125, 0.439999997615814208984375, th)) * B.z));
    float3 param = light;
    light = mix(light, float3(lum(param)), float3(0.300000011920928955078125));
    float3 param_1 = K;
    float3 c = (w * light) + (((float3(0.100000001490116119384765625, 0.02199999988079071044921875, 0.01200000010430812835693359375) * lum(param_1)) * exp(((-ndl) * ndl) * 14.0)) * vis);
    bool _964 = q < 1.5;
    bool _970;
    if (_964)
    {
        _970 = d.z > 0.0;
    }
    else
    {
        _970 = _964;
    }
    if (_970)
    {
        float3 rf = refract(-vo, no, 0.745999991893768310546875);
        float3 p = d * (1.0 + (0.070000000298023223876953125 * cor));
        float t = ((ci - 0.0500000007450580596923828125) - p.z) / fast::min(rf.z, -0.119999997317790985107421875);
        float2 h = (p + (rf * t)).xy / float2(si);
        float ro = length(h);
        float f = precise::atan2(h.y, h.x + 9.9999997473787516355514526367188e-06) * 0.15915493667125701904296875;
        float pu = B.x;
        float so = 0.02999999932944774627685546875 + (B.w * 0.100000001490116119384765625);
        int e = (_290.slot * 2) + i;
        int e2 = ((_290.slot * 2) + 1) - i;
        float3 own = mix(irisT.read(uint2(int2(e, 0)), 0).xyz, irisT.read(uint2(int2(e2, 0)), 0).xyz, float3(0.449999988079071044921875));
        own.x = fast::min(own.x, own.y * 2.2000000476837158203125);
        float3 param_2 = own;
        float ol = lum(param_2);
        own = mix(float3(0.20000000298023223876953125, 0.100000001490116119384765625, 0.04500000178813934326171875), (own / float3(fast::max(ol, 9.9999997473787516355514526367188e-05))) * fast::clamp((ol * 2.400000095367431640625) + 0.04500000178813934326171875, 0.0599999986588954925537109375, 0.20000000298023223876953125), float3(smoothstep(0.00150000001303851604461669921875, 0.01200000010430812835693359375, ol)));
        float3 param_3 = own;
        own = fast::max(mix(float3(lum(param_3)), own, float3(0.980000019073486328125)), float3(0.0040000001899898052215576171875));
        float lo = B.w * 3.0;
        float rn = (ro - pu) / fast::max(1.0 - pu, 0.100000001490116119384765625);
        float f1 = noiseT.sample(noiseTSmplr, float2(f * 5.0, (rn * 0.100000001490116119384765625) + B.y), level(lo)).x;
        float f2 = noiseT.sample(noiseTSmplr, float2(f * 14.0, (rn * 0.20000000298023223876953125) + B.y), level(lo)).y;
        f3 = noiseT.sample(noiseTSmplr, float2(f * 3.0, rn * 0.5), level(0.0)).z;
        float3 ic = (own * ((0.3400000035762786865234375 + ((2.2000000476837158203125 * f1) * f1)) + ((1.7000000476837158203125 * f2) * f2))) * (0.800000011920928955078125 + (0.4000000059604644775390625 * f3));
        float param_4 = (rn - 0.20000000298023223876953125) / 0.12999999523162841796875;
        ic += (((own * float3(1.60000002384185791015625, 1.2000000476837158203125, 0.800000011920928955078125)) * exp(-sq(param_4))) * (0.4000000059604644775390625 + f2));
        ic *= (1.0 - (0.89999997615814208984375 * smoothstep(0.7200000286102294921875, 1.0, ro)));
        float2 lo2 = (L * T).xy;
        float cau = fast::max(dot(h, -lo2), 0.0);
        float3 il = ((K * ((1.14999997615814208984375 + ((3.599999904632568359375 * cau) * cau)) + (1.0 * cau))) + (amb * 1.10000002384185791015625)) * (0.3499999940395355224609375 + (0.64999997615814208984375 * vis));
        ic *= (il * smoothstep(pu - so, pu + so, ro));
        ic += float3(0.0035000001080334186553955078125);
        float m = (1.0 - smoothstep(0.930000007152557373046875 - (so * 0.60000002384185791015625), 1.0299999713897705078125 + (so * 0.60000002384185791015625), ro)) * (1.0 - smoothstep(1.059999942779541015625, 1.2200000286102294921875, q));
        c *= (1.0 - (0.4199999868869781494140625 * (1.0 - smoothstep(0.980000019073486328125, 1.2999999523162841796875, q))));
        c = mix(c, ic, float3(m));
    }
    float3 R = reflect(float3(-0.0, -0.0, -1.0), nw);
    float3 param_5 = R;
    float param_6 = B.w * 2.5;
    float3 e_1 = mirror(param_5, param_6, room, roomSmplr);
    float nv = fast::max(nw.z, 0.0);
    float F = 0.04500000178813934326171875 + (0.699999988079071044921875 * powr(fast::max(1.0 - nv, 0.0), 4.5));
    float3 param_7 = key.xyz;
    float kl = lum(param_7);
    float3 param_8 = K;
    float3 param_9 = e_1;
    float3 param_10 = R;
    float param_11 = 2.2000000476837158203125;
    float3 param_12 = mirror(param_10, param_11, room, roomSmplr);
    return ((c * (1.0 - (F * 0.800000011920928955078125))) + ((((e_1 * F) * 1.2000000476837158203125) * dr) * (0.3499999940395355224609375 + ((0.64999997615814208984375 * lum(param_8)) / kl)))) + (((key.xyz * ((smoothstep(2.2999999523162841796875, 4.0, lum(param_9) / kl) * 0.920000016689300537109375) + (smoothstep(1.2999999523162841796875, 2.599999904632568359375, lum(param_12) / kl) * 0.070000000298023223876953125))) * dr) * smoothstep(0.0500000007450580596923828125, 0.4000000059604644775390625, nv));
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float3 shoulder(thread const float3& c)
{
    return mix(c, float3(0.62000000476837158203125) + ((float3(1.0) - exp((-(c - float3(0.62000000476837158203125))) / float3(0.37999999523162841796875))) * 0.37999999523162841796875), step(float3(0.62000000476837158203125), c));
}

static inline __attribute__((always_inline))
float3 wetBall(thread const float3& c, thread const Lids& s, thread const int& i, thread const float2& l, thread const float& px, constant Numbers& _290, thread float4& key, thread float3& skin, texture2d<float> room, sampler roomSmplr, thread float2& side, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> irisT, sampler irisTSmplr)
{
    float4 q = _290.eD[i];
    float2 a = _290.eC[i].zw;
    float2 b = float2(-a.y, a.x);
    float A = (_290.eL[i].w * smoothstep(-px, px, s.e * _290.mO.z)) * smoothstep(0.0, (0.0199999995529651641845703125 * q.x) + 9.9999997473787516355514526367188e-05, s.vl - s.vu);
    if (A <= 0.00200000009499490261077880859375)
    {
        return c;
    }
    float2 p = l / float2(q.x * 1.05499994754791259765625);
    p *= fast::min(1.0, 0.98500001430511474609375 / sqrt(fast::max(dot(p, p), 9.9999997473787516355514526367188e-05)));
    float3 n = float3(p, sqrt(fast::max(1.0 - dot(p, p), 0.0199999995529651641845703125)));
    n = float3((a * n.x) + (b * n.y), n.z);
    n = fast::normalize(n + float3(_290.eM[i].zw * (noiseT.sample(noiseTSmplr, ((l * 2.2000000476837158203125) + float2(_290.eP[i].y)), level(2.0)).xy - float2(0.5)), 0.0));
    float vis = (((1.0 - (0.699999988079071044921875 * exp((-fast::max(s.eu, 0.0)) / 0.0199999995529651641845703125))) - (0.2599999904632568359375 * exp((-fast::max(s.eu, 0.0)) / 0.07500000298023223876953125))) * (1.0 - (0.449999988079071044921875 * exp((-fast::max(s.el, 0.0)) / 0.01200000010430812835693359375)))) * (1.0 - (0.300000011920928955078125 * exp((-fast::max(s.ee, 0.0)) / 0.0199999995529651641845703125)));
    float dr = (smoothstep(0.0, 0.0280000008642673492431640625, s.eu) * smoothstep(-0.00200000009499490261077880859375, 0.00999999977648258209228515625, s.el)) * 0.85000002384185791015625;
    int param = i;
    float3 param_1 = n;
    float param_2 = fast::max(vis, 0.02999999932944774627685546875);
    float param_3 = dr;
    float3 w = ball(param, param_1, param_2, param_3, _290, key, skin, room, roomSmplr, side, sun, amb, noiseT, noiseTSmplr, irisT, irisTSmplr) * mix(0.62000000476837158203125, 1.0, smoothstep(0.100000001490116119384765625, 0.7200000286102294921875, n.z));
    w *= mix(0.550000011920928955078125, 1.0, smoothstep(0.0, 0.00999999977648258209228515625, s.e));
    float param_4 = (s.el - 0.0035000001080334186553955078125) / 0.0024000001139938831329345703125;
    float param_5 = 0.949999988079071044921875;
    float param_6 = 0.550000011920928955078125;
    float param_7 = abs(s.x1);
    float tear = exp(-sq(param_4)) * stepDown(param_5, param_6, param_7);
    float3 param_8 = fast::normalize(float3((-0.20000000298023223876953125) * s.x1, 0.3499999940395355224609375, 0.89999997615814208984375));
    float param_9 = 1.5;
    w += (((mirror(param_8, param_9, room, roomSmplr) * 0.20000000298023223876953125) + ((key.xyz * 0.300000011920928955078125) * smoothstep(0.3499999940395355224609375, 0.75, noiseT.sample(noiseTSmplr, float2((l.x * 3.0) + (_290.eM[i].z * 0.4000000059604644775390625), _290.eP[i].y), level(1.0)).z))) * tear);
    float3 param_10 = fast::max(w, float3(0.0));
    return mix(c, shoulder(param_10), float3(A));
}

static inline __attribute__((always_inline))
float h1(thread const float& n)
{
    return fract(sin(n * 12.98980045318603515625) * 43758.546875);
}

static inline __attribute__((always_inline))
float lashes(thread const Lids& s, thread const int& i, thread const float& T, thread const float& px, constant Numbers& _290)
{
    float4 q = _290.eD[i];
    float G1 = fast::min(q.w, 1.0);
    float kd = 1.0 - (2.099999904632568359375 * _290.eL[i].x);
    float hh = (-(s.eu + ((T * 0.89999997615814208984375) * step(0.0, kd)))) / (sign(kd) * fast::max(abs(kd), 0.119999997317790985107421875));
    float LL = (0.046999998390674591064453125 * G1) * (0.119999997317790985107421875 + (0.87999999523162841796875 * s.w));
    float al = 0.0;
    bool _2105 = ((G1 <= 0.0500000007450580596923828125) || (hh <= 0.0)) || (hh >= LL);
    bool _2113;
    if (!_2105)
    {
        _2113 = abs(s.x) >= 1.0;
    }
    else
    {
        _2113 = _2105;
    }
    if (_2113)
    {
        return 0.0;
    }
    float sa = asin(s.x1);
    float n0 = floor((sa * 13.0) + 0.5);
    float h = hh / LL;
    for (int j = -1; j <= 1; j++)
    {
        float id = n0 + float(j);
        float param = id + (_290.eP[i].y * 31.0);
        float rn = h1(param);
        float param_1 = (id * 1.7000000476837158203125) + 3.0;
        float th = h / (0.449999988079071044921875 + (0.550000011920928955078125 * h1(param_1)));
        if (th < 1.0)
        {
            float cx = ((id + ((rn - 0.5) * 0.89999997615814208984375)) / 13.0) + ((((sa * 0.100000001490116119384765625) + ((rn - 0.5) * 0.119999997317790985107421875)) * th) * th);
            float dx = (abs(sa - cx) * q.x) * fast::max(s.w, 0.3499999940395355224609375);
            float hw = 0.00209999992512166500091552734375 * (1.0 - (th * 0.89999997615814208984375));
            float aa = 0.0007999999797903001308441162109375 + ((px * 0.699999988079071044921875) / _290.mO.z);
            al = fast::max(al, (1.0 - smoothstep(hw - aa, hw + aa, dx)) * (1.0 - smoothstep(0.75, 1.0, th)));
        }
    }
    return (al * 0.85000002384185791015625) * smoothstep(0.100000001490116119384765625, 0.5, s.w);
}

static inline __attribute__((always_inline))
float ownAt(thread const float2& p, thread const float& own, constant Numbers& _290)
{
    float a = 1.0;
    for (int j = 0; j < 3; j++)
    {
        if (_290.other[j].w > 0.0)
        {
            a *= mix(1.0, smoothstep(0.0, 0.100000001490116119384765625, (length(p - _290.other[j].xy) / fast::max(_290.other[j].z, 1.0)) - own), _290.other[j].w);
        }
    }
    return a;
}

fragment faceFragment_out faceFragment(faceFragment_in in [[stage_in]], constant Numbers& _290 [[buffer(0)]], texture2d<float> env [[texture(0)]], texture2d<float> room [[texture(1)]], texture2d<float> irisT [[texture(2)]], texture2d<float> noiseT [[texture(3)]], texture2d<float> cam [[texture(4)]], texture2d<float> mask [[texture(5)]], sampler envSmplr [[sampler(0)]], sampler roomSmplr [[sampler(1)]], sampler irisTSmplr [[sampler(2)]], sampler noiseTSmplr [[sampler(3)]], sampler camSmplr [[sampler(4)]], sampler maskSmplr [[sampler(5)]])
{
    faceFragment_out out = {};
    float mn = fast::min(_290.size.x, _290.size.y);
    float S = _290.mO.z;
    float2 bd = fast::max(fast::min(in.P, _290.size - in.P), float2(0.0)) / float2(mn);
    float2 be = float2(1.0) - exp((-bd) / float2(0.054999999701976776123046875));
    float2 ex = _290.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 hd = (in.P - _290.head.xy) / float2(S);
    hd = float2(dot(hd, ex), dot(hd, ey));
    float hr = length(hd * float2(0.920000016689300537109375, 0.800000011920928955078125));
    float hg = ((1.0 - smoothstep(0.300000011920928955078125, 1.0499999523162841796875, hr)) * be.x) * be.y;
    float2 P1 = in.P - (((((ex * hd.x) * _290.head.z) + ((ey * hd.y) * _290.head.w)) * hg) * S);
    float2 c0 = _290.eC[0].xy;
    float2 c1 = _290.eC[1].xy;
    float2 cc = c1 - c0;
    int i = (dot(P1 - ((c0 + c1) * 0.5), cc) < 0.0) ? 0 : 1;
    float inner = (i == 0) ? 1.0 : (-1.0);
    float4 C = _290.eC[i];
    float4 s = _290.eS[i];
    float4 q = _290.eD[i];
    float4 lid = _290.eL[i];
    float2 a = C.zw;
    float2 b = float2(-a.y, a.x);
    float2 d = (P1 - C.xy) / float2(S);
    float2 l = float2(dot(d, a), dot(d, b));
    float r = fast::max(length(l), 9.9999997473787516355514526367188e-05);
    float g = q.w;
    float2 dir = l / float2(r);
    bool close = r < 0.5;
    bool _2586 = g > 0.001000000047497451305389404296875;
    bool _2593;
    if (!_2586)
    {
        _2593 = lid.x > 0.001000000047497451305389404296875;
    }
    else
    {
        _2593 = _2586;
    }
    bool drawn = _2593;
    float T = 0.00150000001303851604461669921875;
    float3 rg = float3(0.0);
    Lids k = Lids{ 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0 };
    if (close)
    {
        T += ((0.009499999694526195526123046875 + (0.00850000046193599700927734375 * noiseT.sample(noiseTSmplr, ((dir * 0.23000000417232513427734375) + float2(_290.eP[i].y)), level(1.0)).x)) * g);
        float2 param = dir;
        float4 param_1 = q;
        float4 param_2 = s;
        float param_3 = lid.x;
        float param_4 = inner;
        rg = border(param, param_1, param_2, param_3, param_4);
        int param_5 = i;
        float2 param_6 = l;
        float param_7 = rg.x;
        float param_8 = 0.100000001490116119384765625;
        k = lidsAt(param_5, param_6, param_7, param_8, _290);
    }
    float px = 0.75 + dot(abs(float2(dot(_290.eM[i].xy, a), dot(_290.eM[i].xy, b)) * dir), float2(1.0));
    float Rt = rg.x;
    float Rs = rg.y;
    float Bd = rg.z;
    float Ro = Rt + T;
    float mid = smoothstep(0.0, 0.04500000178813934326171875, abs(dot(P1 - ((c0 + c1) * 0.5), cc)) / (length(cc) * S));
    float w = k.w;
    float2 src = l;
    float patch0 = 0.0;
    if (!close)
    {
    }
    else
    {
        if (r > Rt)
        {
            float t = fast::clamp((r - Ro) / (Bd - Ro), 0.0, 1.0);
            float H = Bd - Ro;
            float m0 = mix(1.0, 0.62000000476837158203125, fast::min(g, 1.0));
            float t2 = t * t;
            float t3 = t2 * t;
            float _2736;
            if (r >= Bd)
            {
                _2736 = r;
            }
            else
            {
                _2736 = ((((((2.0 * t3) - (3.0 * t2)) + 1.0) * Rs) + ((((t3 - (2.0 * t2)) + t) * H) * m0)) + ((((-2.0) * t3) + (3.0 * t2)) * Bd)) + ((t3 - t2) * H);
            }
            src = dir * _2736;
            float param_9 = ((l.y + q.y) + 0.104999996721744537353515625) / 0.054999999701976776123046875;
            float param_10 = l.x / 0.1500000059604644775390625;
            src.y += (((((lid.z * 0.039999999105930328369140625) * exp((-sq(param_9)) - sq(param_10))) * step(l.y, 0.0)) * smoothstep(0.0199999995529651641845703125, 0.0900000035762786865234375, r - Rt)) * mid);
        }
        else
        {
            bool _2818 = k.e < 0.0;
            bool _2825;
            if (!_2818)
            {
                _2825 = lid.w < 0.5;
            }
            else
            {
                _2825 = _2818;
            }
            if (_2825)
            {
                if (k.eu < 0.0)
                {
                    float z = fast::clamp((k.vu - l.y) / fast::max(k.vu + (q.y * w), 0.00200000009499490261077880859375), 0.0, 1.0);
                    float2 dc = fast::normalize(float2(q.x * k.x1, (-q.y) * w) + float2(9.9999997473787516355514526367188e-06));
                    float2 param_11 = dc;
                    float4 param_12 = q;
                    float4 param_13 = s;
                    float param_14 = lid.x;
                    float param_15 = inner;
                    src = mix(float2((k.x1 * s.x) * 0.939999997615814208984375, (-(s.y + 0.01400000043213367462158203125)) * w), dc * border(param_11, param_12, param_13, param_14, param_15).y, float2(z));
                    patch0 = 1.0;
                }
                else
                {
                    if (k.el < 0.0)
                    {
                        float z_1 = fast::clamp((l.y - k.vl) / fast::max((q.z * w) - k.vl, 0.00200000009499490261077880859375), 0.0, 1.0);
                        float2 dc_1 = fast::normalize(float2(q.x * k.x1, q.z * w) + float2(9.9999997473787516355514526367188e-06));
                        float2 param_16 = dc_1;
                        float4 param_17 = q;
                        float4 param_18 = s;
                        float param_19 = lid.x;
                        float param_20 = inner;
                        src = mix(float2((k.x1 * s.x) * 0.939999997615814208984375, (s.z + 0.00999999977648258209228515625) * w), dc_1 * border(param_16, param_17, param_18, param_19, param_20).y, float2(z_1));
                        patch0 = 1.0;
                    }
                }
            }
        }
    }
    float2 Q1 = C.xy + (((a * src.x) + (b * src.y)) * S);
    float2 param_21 = Q1;
    float2 _2980 = jawWarp(param_21, _290);
    float2 Q = _2980;
    float3 _2988;
    if (fast::clamp(length(fwidth(Q)), 0.0, 8.0) > 2.599999904632568359375)
    {
        float2 param_22 = Q;
        float2 param_23 = Q + (dfdx(Q) * 0.3300000131130218505859375);
        float2 param_24 = Q - (dfdx(Q) * 0.3300000131130218505859375);
        float2 param_25 = Q + (dfdy(Q) * 0.3300000131130218505859375);
        float2 param_26 = Q - (dfdy(Q) * 0.3300000131130218505859375);
        float3 param_27 = (((((camera(param_22, _290, cam, camSmplr) * 2.0) + camera(param_23, _290, cam, camSmplr)) + camera(param_24, _290, cam, camSmplr)) + camera(param_25, _290, cam, camSmplr)) + camera(param_26, _290, cam, camSmplr)) / float3(6.0);
        _2988 = lin(param_27);
    }
    else
    {
        float2 param_28 = Q;
        float3 param_29 = camera(param_28, _290, cam, camSmplr);
        _2988 = lin(param_29);
    }
    float3 c = _2988;
    float2 param_30 = Q1;
    float2 m = mask.sample(maskSmplr, toUv(param_30, _290)).xy;
    if (m.x > 0.0)
    {
        float2 param_31 = Q1;
        float2 param_32 = m;
        c = mix(c, throatAt(param_31, param_32, _290, env, envSmplr, in.key, in.skin), float3(m.x));
    }
    bool _3071;
    if (drawn)
    {
        _3071 = r < fast::max(Bd, Rt + 0.2199999988079071044921875);
    }
    else
    {
        _3071 = drawn;
    }
    if (_3071)
    {
        float3 K = in.key.xyz;
        float3 ls = float3(dot(in.sun.xy, a), dot(in.sun.xy, b), in.sun.z);
        float G1 = fast::min(g, 1.0);
        float _3096;
        if (l.y < 0.0)
        {
            _3096 = q.y;
        }
        else
        {
            _3096 = q.z;
        }
        float qv = _3096;
        float up = smoothstep(0.0, 0.60000002384185791015625, -dir.y);
        float out0 = fast::max(r - Rt, 0.0);
        float _3118;
        if (i == 0)
        {
            _3118 = in.side.x;
        }
        else
        {
            _3118 = in.side.y;
        }
        float here = _3118;
        float3 _3130;
        if (patch0 > 0.5)
        {
            _3130 = fast::normalize(float3(l / (float2(q.x, qv) * 1.10000002384185791015625), 0.550000011920928955078125));
        }
        else
        {
            _3130 = fast::normalize(float3((((dir * 1.5) * exp(-powr(out0 / 0.0500000007450580596923828125, 1.60000002384185791015625))) * (1.0 - smoothstep(0.449999988079071044921875, 1.0, (r - Ro) / (Bd - Ro)))) * mid, 1.0));
        }
        float3 nb = _3130;
        float sp = fast::clamp((length(_290.eM[i].xy) / S) * 2.0, 0.0, 0.0599999986588954925537109375);
        float lit = (fast::max(dot(nb, ls), 0.0) + 0.2199999988079071044921875) / (ls.z + 0.2199999988079071044921875);
        float2 param_33 = C.xy - ((b * (s.y + mix(0.0199999995529651641845703125, 0.0419999994337558746337890625, G1))) * S);
        float param_34 = 1.2000000476837158203125;
        float3 near = env2(param_33, param_34, _290, env, envSmplr);
        c = mix(c, fast::min(c, (near * 2.0) + float3(0.008000000379979610443115234375)), float3(((fast::max(G1, patch0) * (1.0 - smoothstep(0.02999999932944774627685546875 + sp, 0.07999999821186065673828125 + sp, out0))) * smoothstep(0.3499999940395355224609375, 0.800000011920928955078125, -dir.y)) * mid));
        float2 param_35 = C.xy + ((b * (s.z + 0.054999999701976776123046875)) * S);
        float param_36 = 2.2000000476837158203125;
        float3 under = env2(param_35, param_36, _290, env, envSmplr);
        float3 tone = mix(fast::max(near, under * 0.62000000476837158203125), mix(under, (in.skin * here) * 0.800000011920928955078125, float3(0.5)), float3(mix(0.550000011920928955078125, 0.699999988079071044921875, G1)));
        float _3283;
        if (l.y < 0.0)
        {
            _3283 = s.y + 0.02999999932944774627685546875;
        }
        else
        {
            _3283 = s.z + 0.02999999932944774627685546875;
        }
        float2 param_37 = C.xy + (((((a * dir.x) * s.x) * 1.25) + ((b * dir.y) * _3283)) * S);
        float param_38 = 2.2000000476837158203125;
        float3 loc = env2(param_37, param_38, _290, env, envSmplr);
        float _3306;
        if (k.eu < 0.0)
        {
            _3306 = fast::clamp((l.y + (q.y * w)) / fast::max(k.vu + (q.y * w), 0.00200000009499490261077880859375), 0.0, 1.0);
        }
        else
        {
            _3306 = 1.0;
        }
        float fr = _3306;
        float3 _3331;
        if (G1 < 1.0)
        {
            float2 param_39 = C.xy + (((((a * k.x1) * s.x) * 0.75) - (b * ((s.y * w) + 0.034000001847743988037109375))) * S);
            float param_40 = 2.0;
            _3331 = env2(param_39, param_40, _290, env, envSmplr);
        }
        else
        {
            _3331 = tone;
        }
        float3 fold = _3331;
        float3 real = mix(fold, tone * 1.019999980926513671875, float3(((patch0 * smoothstep(0.119999997317790985107421875, 0.949999988079071044921875, fr)) * 0.85000002384185791015625) * smoothstep(0.100000001490116119384765625, 0.800000011920928955078125, w)));
        float _3384;
        if (patch0 > 0.5)
        {
            _3384 = mix((0.87999999523162841796875 * smoothstep(0.0500000007450580596923828125, 0.449999988079071044921875, lid.x)) * smoothstep(0.0, 0.449999988079071044921875, w), 0.699999988079071044921875, G1);
        }
        else
        {
            float param_41 = out0 / 0.01600000075995922088623046875;
            _3384 = fast::max((0.62000000476837158203125 * G1) * exp((-out0) / 0.03599999845027923583984375), (((0.800000011920928955078125 * (1.0 - G1)) * smoothstep(0.300000011920928955078125, 1.0, lid.x)) * exp(-sq(param_41))) * smoothstep(0.0, 0.3499999940395355224609375, -dir.y)) * mid;
        }
        c = mix(c, mix(real, tone, float3(G1)), float3(_3384));
        if (patch0 > 0.5)
        {
            lit = mix(1.0, powr(lit, 1.35000002384185791015625), mix(0.60000002384185791015625, 1.0, G1));
        }
        c *= mix(1.0, fast::clamp(lit, 0.36000001430511474609375, 1.39999997615814208984375), 0.85000002384185791015625 * fast::max(G1, 0.550000011920928955078125 * patch0));
        float param_42 = (out0 - 0.0579999983310699462890625) / 0.0240000002086162567138671875;
        c *= mix(float3(1.0), float3(0.660000026226043701171875, 0.540000021457672119140625, 0.519999980926513671875), float3(((((G1 * 0.5) * exp(-sq(param_42))) * (0.25 + (0.75 * up))) * (1.0 - patch0)) * mid));
        float2 l2 = l + (ls.xy * float2(0.100000001490116119384765625, 0.12999999523162841796875));
        float _3496;
        if (l2.y < 0.0)
        {
            _3496 = q.y;
        }
        else
        {
            _3496 = q.z;
        }
        float e2 = (length(l2 / (float2(q.x, _3496) + float2(0.02999999932944774627685546875))) - 1.0) * Rt;
        c *= mix(float3(1.0), float3(0.60000002384185791015625, 0.4699999988079071044921875, 0.439999997615814208984375), float3((((((G1 * (1.0 - smoothstep(-0.0500000007450580596923828125, 0.07500000298023223876953125, e2))) * smoothstep(0.0, 0.0500000007450580596923828125, out0)) * 0.37999999523162841796875) * 1.0) * (1.0 - patch0)) * mid));
        bool _3536 = G1 > 0.00999999977648258209228515625;
        bool _3543;
        if (!_3536)
        {
            _3543 = lid.x > 0.00999999977648258209228515625;
        }
        else
        {
            _3543 = _3536;
        }
        if (_3543)
        {
            float hu = fast::max(k.vu + (q.y * w), 0.0);
            float hl = fast::max((q.z * w) - k.vl, 0.0);
            float _3567;
            if (patch0 <= 0.5)
            {
                _3567 = out0;
            }
            else
            {
                bool _3574 = l.y < 0.0;
                bool _3581;
                if (!_3574)
                {
                    _3581 = k.eu < 0.0;
                }
                else
                {
                    _3581 = _3574;
                }
                float _3582;
                if (_3581)
                {
                    _3582 = fast::max(l.y + (q.y * w), 0.0);
                }
                else
                {
                    _3582 = fast::max((q.z * w) - l.y, 0.0);
                }
                _3567 = _3582;
            }
            float dd = _3567;
            float hid = smoothstep(0.014999999664723873138427734375, 0.100000001490116119384765625, (k.eu < 0.0) ? hu : hl);
            c *= mix(float3(1.0), float3(0.3400000035762786865234375, 0.25, 0.23999999463558197021484375), float3((((fast::max(G1, 0.100000001490116119384765625 * lid.x) * hid) * ((k.eu < 0.0) ? 1.0 : 0.449999988079071044921875)) * ((0.4000000059604644775390625 * exp((-dd) / 0.00850000046193599700927734375)) + (0.2599999904632568359375 * exp((-dd) / 0.03599999845027923583984375)))) * smoothstep(0.0, 0.449999988079071044921875, w)));
            if (patch0 > 0.5)
            {
                float po = noiseT.sample(noiseTSmplr, (l * 17.0), level(0.0)).x;
                float wr = noiseT.sample(noiseTSmplr, float2(l.x * 1.10000002384185791015625, (dd * 9.0) + ((l.x * l.x) * 2.0)), level(1.0)).y;
                c *= mix(1.0, (0.949999988079071044921875 + (0.100000001490116119384765625 * po)) * (1.0 - ((0.300000011920928955078125 * exp((-dd) / 0.0350000001490116119384765625)) * smoothstep(0.449999988079071044921875, 0.75, wr))), G1);
            }
            c += (((((K * in.skin) * 0.300000011920928955078125) * G1) * patch0) * powr(fast::max(dot(nb, fast::normalize(ls + float3(0.0, 0.0, 1.0))), 0.0), 12.0));
        }
        float3 rim = mix(loc, in.skin, float3(0.449999988079071044921875));
        float3 param_43 = rim;
        rim = mix(rim, float3(lum(param_43)) * float3(1.2999999523162841796875, 0.89999997615814208984375, 0.800000011920928955078125), float3(0.3499999940395355224609375));
        float3 param_44 = c;
        Lids param_45 = k;
        int param_46 = i;
        float2 param_47 = l;
        float param_48 = T;
        float3 param_49 = rim;
        float3 param_50 = K * 0.3400000035762786865234375;
        float3 param_51 = ls;
        float param_52 = inner;
        float3 _3743 = lidEdge(param_44, param_45, param_46, param_47, param_48, param_49, param_50, param_51, param_52, _290, noiseT, noiseTSmplr);
        c = _3743;
        float3 param_53 = c;
        Lids param_54 = k;
        int param_55 = i;
        float2 param_56 = l;
        float param_57 = px;
        c = wetBall(param_53, param_54, param_55, param_56, param_57, _290, in.key, in.skin, room, roomSmplr, in.side, in.sun, in.amb, noiseT, noiseTSmplr, irisT, irisTSmplr);
        Lids param_58 = k;
        int param_59 = i;
        float param_60 = T;
        float param_61 = px;
        c = mix(c, (loc * float3(0.100000001490116119384765625, 0.07500000298023223876953125, 0.070000000298023223876953125)) + float3(0.00200000009499490261077880859375), float3(lashes(param_58, param_59, param_60, param_61, _290)));
    }
    float3 _3780;
    if ((_290.show < 1.0) || (!drawn))
    {
        float2 param_62 = in.P;
        _3780 = camera(param_62, _290, cam, camSmplr);
    }
    else
    {
        _3780 = float3(0.0);
    }
    float3 plain = _3780;
    float moved = length(Q - in.P);
    float2 param_63 = in.P;
    float param_64 = length(in.P - _290.head.xy) / S;
    float a1 = ownAt(param_63, param_64, _290);
    out.o = float4(mix(plain, sqrt(fast::max(c, float3(0.0))), float3(_290.show)), a1);
    bool _3826 = (!drawn) && (moved < 0.0199999995529651641845703125);
    bool _3832;
    if (_3826)
    {
        _3832 = m.x <= 0.0;
    }
    else
    {
        _3832 = _3826;
    }
    if (_3832)
    {
        out.o.x = plain.x;
        out.o.y = plain.y;
        out.o.z = plain.z;
    }
    bool _3848 = (_290.show <= 0.0) || (a1 <= 0.0);
    bool _3861;
    if (!_3848)
    {
        _3861 = ((hr > 1.0499999523162841796875) && (r >= Bd)) && (moved < 0.0199999995529651641845703125);
    }
    else
    {
        _3861 = _3848;
    }
    if (_3861)
    {
        discard_fragment();
    }
    return out;
}
"""

    private val faceFragment = MetalStage(
        text = FACE_FRAGMENT,
        entry = "faceFragment",
        size = 400,
        numbers = mapOf(
            "mO" to MetalNumbers(0, 4),
            "mA" to MetalNumbers(16, 4),
            "mJ" to MetalNumbers(32, 4),
            "mK" to MetalNumbers(48, 4),
            "size" to MetalNumbers(64, 2),
            "other" to MetalNumbers(80, 4, count = 3, stride = 16),
            "slot" to MetalNumbers(128, 1),
            "eC" to MetalNumbers(144, 4, count = 2, stride = 16),
            "eS" to MetalNumbers(176, 4, count = 2, stride = 16),
            "eD" to MetalNumbers(208, 4, count = 2, stride = 16),
            "eL" to MetalNumbers(240, 4, count = 2, stride = 16),
            "eG" to MetalNumbers(272, 4, count = 2, stride = 16),
            "eP" to MetalNumbers(304, 4, count = 2, stride = 16),
            "eM" to MetalNumbers(336, 4, count = 2, stride = 16),
            "show" to MetalNumbers(368, 1),
            "head" to MetalNumbers(384, 4),
        ),
        textures = mapOf("env" to 0, "room" to 1, "irisT" to 2, "noiseT" to 3, "cam" to 4, "mask" to 5),
        samplers = mapOf("env" to 0, "room" to 1, "irisT" to 2, "noiseT" to 3, "cam" to 4, "mask" to 5),
    )

    private const val FACE_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Lids
{
    float x;
    float x1;
    float w;
    float vu;
    float vl;
    float gap;
    float eu;
    float el;
    float ee;
    float e;
    float top;
};

struct Numbers
{
    float4 mO;
    float4 mA;
    float4 mJ;
    float4 mK;
    float2 size;
    float4 other[3];
    int slot;
    float4 eC[2];
    float4 eS[2];
    float4 eD[2];
    float4 eL[2];
    float4 eG[2];
    float4 eP[2];
    float4 eM[2];
    float show;
    float4 head;
};

struct faceFragment_out
{
    float4 o [[color(0)]];
};

struct faceFragment_in
{
    float4 key [[user(locn0), flat]];
    float4 sun [[user(locn1), flat]];
    float3 amb [[user(locn2), flat]];
    float3 skin [[user(locn3), flat]];
    float2 side [[user(locn4), flat]];
    float2 P [[user(locn5)]];
};

static inline __attribute__((always_inline))
float3 border(thread const float2& dir, thread const float4& q, thread const float4& s, thread const float& cl, thread const float& inner)
{
    bool t = dir.y < 0.0;
    float g = q.w;
    float _2020;
    if (t)
    {
        _2020 = q.y;
    }
    else
    {
        _2020 = q.z;
    }
    float Rt = 1.0 / length(dir / float2(q.x, _2020));
    float _2038;
    if (t)
    {
        _2038 = s.y;
    }
    else
    {
        _2038 = s.z;
    }
    float Rs = 1.0 / length(dir / float2(s.x, _2038));
    float _2058;
    if ((dir.x * inner) > 0.0)
    {
        _2058 = s.w;
    }
    else
    {
        _2058 = 0.3300000131130218505859375;
    }
    float Bd = 1.0 / length(dir / float2(_2058, t ? 0.4199999868869781494140625 : 0.3400000035762786865234375));
    float Ro = (Rt + (0.01400000043213367462158203125 * g)) + 0.00150000001303851604461669921875;
    float up = smoothstep(0.20000000298023223876953125, 0.85000002384185791015625, -dir.y);
    float sh = smoothstep(0.0, 0.20000000298023223876953125, cl);
    Bd = fast::max(Bd, Ro * 1.10000002384185791015625);
    Rs += (((((0.0320000015199184417724609375 * sh) + (0.0199999995529651641845703125 * cl)) * mix(0.300000011920928955078125, 1.0, fast::min(g, 1.0))) * up) + ((0.004999999888241291046142578125 + (0.0130000002682209014892578125 * abs(dir.y))) * g));
    float lim = Bd - (2.2000000476837158203125 * (Bd - Ro));
    float h = fast::clamp(0.5 + ((0.5 * (lim - Rs)) / 0.014999999664723873138427734375), 0.0, 1.0);
    return float3(Rt, mix(mix(Rs, lim, h) + (((0.014999999664723873138427734375 * h) * (1.0 - h)) * g), Rs, step(Ro, Rs)), Bd);
}

static inline __attribute__((always_inline))
Lids lidsAt(thread const int& i, thread const float2& l, thread const float& Rt, thread const float& soft, constant Numbers& _280)
{
    float4 q = _280.eD[i];
    float4 lid = _280.eL[i];
    float _1319;
    if (l.y < 0.0)
    {
        _1319 = q.y;
    }
    else
    {
        _1319 = q.z;
    }
    float qv = _1319;
    float x = l.x / q.x;
    float x1 = fast::clamp(x, -1.0, 1.0);
    float w = sqrt(fast::max(1.0 - (x1 * x1), 0.0));
    float meet = q.z * mix(0.87999999523162841796875, 0.62000000476837158203125, fast::min(q.w, 1.0));
    float ku = mix(-q.y, meet + 0.0040000001899898052215576171875, lid.x);
    float kl = mix(q.z, meet - 0.0040000001899898052215576171875, lid.y);
    float vu = ku * w;
    float vl = kl * w;
    float sl = x1 / (q.x * fast::max(w, 0.100000001490116119384765625));
    float _1391;
    if (l.y < vu)
    {
        _1391 = x1 / (q.x * fast::max(w, soft));
    }
    else
    {
        _1391 = sl;
    }
    float su = _1391;
    float eu = (l.y - vu) / sqrt(1.0 + (((ku * ku) * su) * su));
    float el = (vl - l.y) / sqrt(1.0 + (((kl * kl) * sl) * sl));
    float far = length(l / float2(q.x, qv));
    float ee = ((1.0 - far) * far) / fast::max(length(l / float2(q.x * q.x, qv * qv)), 0.001000000047497451305389404296875);
    if (length(l) < (0.300000011920928955078125 * Rt))
    {
        ee = 0.699999988079071044921875 * Rt;
    }
    bool _1473 = ku > 0.0;
    bool _1479;
    if (_1473)
    {
        _1479 = l.y < 0.0;
    }
    else
    {
        _1479 = _1473;
    }
    if (_1479)
    {
        eu = fast::min(eu, -length(float2(fast::max(abs(l.x) - q.x, 0.0), l.y)));
    }
    return Lids{ x, x1, w, vu, vl, kl - ku, eu, el, ee, fast::min(fast::min(eu, el), ee), smoothstep(-0.02999999932944774627685546875, 0.02999999932944774627685546875, el - eu) };
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float2 lipShift(thread const float& x, thread const float& y, thread const float& w, thread const float& k, thread const float& a, thread const float& b)
{
    float W = w + (y * k);
    float g = x / W;
    float e = fast::max(0.0, 1.0 - (g * g));
    float t = fast::clamp((y - a) / (b - a), 0.0, 1.0);
    float p = (e * e) * (3.0 - (2.0 * e));
    float dp = ((((((6.0 * e) * (1.0 - e)) * 2.0) * g) * g) * k) / W;
    float f = 1.0 - ((t * t) * (3.0 - (2.0 * t)));
    float df = (((-6.0) * t) * (1.0 - t)) / (b - a);
    return float2(p * f, (dp * f) + (p * df));
}

static inline __attribute__((always_inline))
float2 jawWarp(thread float2& p, constant Numbers& _280)
{
    float2 O = _280.mO.xy;
    float S = _280.mO.z;
    float2 ex = _280.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 d = (p - O) / float2(S);
    bool _329 = dot(d, d) < 0.449999988079071044921875;
    bool _342;
    if (_329)
    {
        _342 = (abs(_280.mJ.x) + abs(_280.mJ.y)) > 0.0005000000237487256526947021484375;
    }
    else
    {
        _342 = _329;
    }
    if (_342)
    {
        float2 q = float2(dot(d, ex), dot(d, ey));
        bool right = q.x >= 0.0;
        float x = abs(q.x);
        float _364;
        if (right)
        {
            _364 = _280.mA.w;
        }
        else
        {
            _364 = _280.mA.z;
        }
        float w = _364;
        float _375;
        if (right)
        {
            _375 = _280.mJ.w;
        }
        else
        {
            _375 = _280.mJ.z;
        }
        float corner = _375;
        float _386;
        if (right)
        {
            _386 = _280.mK.y;
        }
        else
        {
            _386 = _280.mK.x;
        }
        float k = _386;
        float t = fast::min(x / w, 1.0);
        float seam = mix(_280.mO.w, corner, t * t);
        float y0 = q.y - seam;
        bool low = y0 > 0.0;
        y0 = abs(y0);
        float3 _421;
        if (low)
        {
            _421 = float3(k, 0.039999999105930328369140625, 0.4199999868869781494140625);
        }
        else
        {
            _421 = float3(1.0, 0.0199999995529651641845703125, 0.1500000059604644775390625);
        }
        float3 z = _421;
        float y = y0;
        float _461;
        for (int n = 0; n < 3; n++)
        {
            float param = x;
            float param_1 = y;
            float param_2 = w;
            float param_3 = z.x;
            float param_4 = z.y;
            float param_5 = z.z;
            if (low)
            {
                _461 = _280.mJ.x;
            }
            else
            {
                _461 = _280.mJ.y;
            }
            float2 m = lipShift(param, param_1, param_2, param_3, param_4, param_5) * _461;
            y = fast::max(y - (((y + m.x) - y0) / (1.0 + m.y)), 0.0);
        }
        float _487;
        if (low)
        {
            _487 = seam + y;
        }
        else
        {
            _487 = seam - y;
        }
        q.y = _487;
        p = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    return p;
}

static inline __attribute__((always_inline))
float2 toUv(thread const float2& p, constant Numbers& _280)
{
    return float2(p.x / _280.size.x, 1.0 - (p.y / _280.size.y));
}

static inline __attribute__((always_inline))
float3 camera(thread const float2& q, constant Numbers& _280, texture2d<float> cam, sampler camSmplr)
{
    float2 param = q;
    return cam.sample(camSmplr, toUv(param, _280)).xyz;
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
float3 throatAt(thread const float2& p, thread const float2& m, constant Numbers& _280, texture2d<float> env, sampler envSmplr, thread float4& key, thread float3& skin)
{
    float deep = m.y / fast::max(m.x, 0.0500000007450580596923828125);
    float2 param = p;
    float3 param_1 = env.sample(envSmplr, toUv(param, _280), level(5.0)).xyz;
    float3 en = lin(param_1);
    float3 t = mix((en * float3(0.1599999964237213134765625, 0.0350000001490116119384765625, 0.02999999932944774627685546875)) + (key.xyz * float3(0.0500000007450580596923828125, 0.0089999996125698089599609375, 0.008000000379979610443115234375)), float3(0.006000000052154064178466796875, 0.00200000009499490261077880859375, 0.00200000009499490261077880859375), float3(smoothstep(0.0, 0.62000000476837158203125, deep)));
    float2 param_2 = _280.mO.xy;
    float3 param_3 = env.sample(envSmplr, toUv(param_2, _280), level(3.0)).xyz;
    float3 param_4 = lin(param_3);
    float3 param_5 = skin;
    return t * fast::clamp((lum(param_4) / fast::max(lum(param_5), 0.00999999977648258209228515625)) * 1.5, 0.25, 1.0);
}

static inline __attribute__((always_inline))
float3 env2(thread const float2& p, thread const float& l, constant Numbers& _280, texture2d<float> env, sampler envSmplr)
{
    float2 param = p;
    float3 param_1 = env.sample(envSmplr, toUv(param, _280), level(l)).xyz;
    return lin(param_1);
}

static inline __attribute__((always_inline))
float3 lidEdge(thread float3& c, thread const Lids& s, thread const int& i, thread const float2& l, thread const float& T, thread float3& rim, thread const float3& shine, thread const float3& ls, thread const float& inner, constant Numbers& _280, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float4 q = _280.eD[i];
    float4 lid = _280.eL[i];
    float eb = (-s.e) / T;
    float open = smoothstep(0.0, 0.0500000007450580596923828125, s.gap);
    float _1542;
    if (l.y < 0.0)
    {
        _1542 = q.y;
    }
    else
    {
        _1542 = q.z;
    }
    float qv = _1542;
    float G1 = fast::min(q.w, 1.0);
    bool _1557 = eb < 1.7999999523162841796875;
    bool _1563;
    if (_1557)
    {
        _1563 = lid.w > 0.5;
    }
    else
    {
        _1563 = _1557;
    }
    if (_1563)
    {
        float2 od = fast::normalize(mix(l / float2(q.x * q.x, qv * qv), float2(l.x * 2.0, -0.100000001490116119384765625), float2(s.top * step(0.300000011920928955078125, lid.x))) + float2(9.9999997473787516355514526367188e-06));
        float3 nr = fast::normalize(float3(od * ((fast::clamp(eb, 0.0, 1.2000000476837158203125) * 1.60000002384185791015625) - 1.0499999523162841796875), 0.699999988079071044921875));
        float wet = noiseT.sample(noiseTSmplr, float2(l.x * 2.599999904632568359375, (l.y * 2.599999904632568359375) + _280.eP[i].y), level(1.0)).z;
        rim *= (0.20000000298023223876953125 + (fast::max(dot(nr, ls) + 0.25, 0.0) / 1.25));
        rim += (((shine * powr(fast::max(dot(nr, fast::normalize(ls + float3(0.0, 0.0, 1.0))), 0.0), 30.0)) * smoothstep(0.3499999940395355224609375, 0.800000011920928955078125, wet)) * (1.0 - (0.699999988079071044921875 * s.top)));
        rim *= mix(float3(1.0), float3(0.800000011920928955078125, 0.7400000095367431640625, 0.730000019073486328125), float3(s.top));
        rim = mix(rim, rim * float3(1.2200000286102294921875, 0.86000001430511474609375, 0.819999992847442626953125), float3((smoothstep(0.550000011920928955078125, 0.949999988079071044921875, s.x * inner) * smoothstep(-0.0599999986588954925537109375, 0.0, l.y)) * (1.0 - smoothstep(0.0199999995529651641845703125, 0.070000000298023223876953125, l.y))));
        c = mix(c, rim, float3(((1.0 - smoothstep(0.550000011920928955078125, 1.75, eb)) * G1) * mix(0.3499999940395355224609375, 1.0, open)));
    }
    float param = (l.y - (0.5 * (s.vu + s.vl))) / 0.003800000064074993133544921875;
    c *= (1.0 - ((((0.7200000286102294921875 * (1.0 - open)) * fast::max(G1, 0.800000011920928955078125 * lid.x)) * exp(-sq(param))) * smoothstep(0.0, 0.20000000298023223876953125, s.w)));
    float param_1 = (eb - 1.5) / 0.800000011920928955078125;
    return c * (1.0 - (((mix(0.100000001490116119384765625, 0.550000011920928955078125, s.top * smoothstep(0.100000001490116119384765625, 0.60000002384185791015625, s.w)) * exp(-sq(param_1))) * smoothstep(-0.20000000298023223876953125, 0.60000002384185791015625, eb)) * fast::max(G1, lid.x)));
}

static inline __attribute__((always_inline))
float3 mirror(thread const float3& R, thread const float& l, texture2d<float> room, sampler roomSmplr)
{
    float3 h = fast::normalize(R + float3(0.0, 0.0, 1.019999980926513671875));
    return room.sample(roomSmplr, ((h.xy * 0.5) + float2(0.5)), level(l)).xyz;
}

static inline __attribute__((always_inline))
float3 ball(thread const int& i, thread const float3& n, thread const float& vis, thread const float& dr, constant Numbers& _280, thread float4& key, thread float3& skin, texture2d<float> room, sampler roomSmplr, thread float2& side, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> irisT, sampler irisTSmplr)
{
    float4 G = _280.eG[i];
    float4 B = _280.eP[i];
    float _665;
    if (i == 0)
    {
        _665 = side.x;
    }
    else
    {
        _665 = side.y;
    }
    float3 K = key.xyz * _665;
    float3 L = sun.xyz;
    float3 g = G.xyz;
    float3 tx = fast::normalize(float3(g.z, 0.0, -g.x));
    float3 ty = cross(g, tx);
    float3x3 T = float3x3(float3(tx), float3(ty), float3(g));
    float3 d = n * T;
    float3 vo = float3(0.0, 0.0, 1.0) * T;
    float si = G.w;
    float ci = sqrt(1.0 - (si * si));
    float rr = length(d.xy);
    float q = rr / si;
    float cor = (1.0 - smoothstep(0.800000011920928955078125, 1.2200000286102294921875, q)) * step(0.0, d.z);
    float3 no = fast::normalize(d + float3((d.xy * 0.4199999868869781494140625) * cor, 0.0));
    float3 nw = fast::normalize(n + (T * float3((d.xy * 0.4199999868869781494140625) * cor, 0.0)));
    float ndl = dot(n, L);
    float wrap = powr(fast::clamp((ndl + 0.4199999868869781494140625) / 1.41999995708465576171875, 0.0, 1.0), 1.25);
    float3 light = ((((K * wrap) * 1.62000000476837158203125) + (amb * (0.75 - (0.3499999940395355224609375 * n.y)))) * vis) + ((skin * ((fast::max(n.y, 0.0) * 0.3400000035762786865234375) + 0.0500000007450580596923828125)) * (0.4000000059604644775390625 + (0.60000002384185791015625 * vis)));
    float a = precise::atan2(d.y, d.x + 9.9999997473787516355514526367188e-06) * 0.15915493667125701904296875;
    float th = acos(fast::clamp(d.z, -1.0, 1.0)) * 0.31830990314483642578125;
    float3 w = mix(float3(0.959999978542327880859375, 0.944999992847442626953125, 0.920000016689300537109375), float3(0.89999997615814208984375, 0.699999988079071044921875, 0.62000000476837158203125), float3(smoothstep(0.20000000298023223876953125, 0.62000000476837158203125, th) * 0.550000011920928955078125));
    float ve = powr(1.0 - abs((noiseT.sample(noiseTSmplr, float2((a * 2.0) + B.y, (th * 0.550000011920928955078125) + (0.100000001490116119384765625 * sin(a * 31.3999996185302734375))), level(1.0)).x * 2.0) - 1.0), 18.0);
    float f3 = 0.5;
    w = mix(w, float3(0.699999988079071044921875, 0.1599999964237213134765625, 0.119999997317790985107421875), float3((ve * smoothstep(0.20000000298023223876953125, 0.439999997615814208984375, th)) * B.z));
    float3 param = light;
    light = mix(light, float3(lum(param)), float3(0.300000011920928955078125));
    float3 param_1 = K;
    float3 c = (w * light) + (((float3(0.100000001490116119384765625, 0.02199999988079071044921875, 0.01200000010430812835693359375) * lum(param_1)) * exp(((-ndl) * ndl) * 14.0)) * vis);
    bool _924 = q < 1.5;
    bool _930;
    if (_924)
    {
        _930 = d.z > 0.0;
    }
    else
    {
        _930 = _924;
    }
    if (_930)
    {
        float3 rf = refract(-vo, no, 0.745999991893768310546875);
        float3 p = d * (1.0 + (0.070000000298023223876953125 * cor));
        float t = ((ci - 0.0500000007450580596923828125) - p.z) / fast::min(rf.z, -0.119999997317790985107421875);
        float2 h = (p + (rf * t)).xy / float2(si);
        float ro = length(h);
        float f = precise::atan2(h.y, h.x + 9.9999997473787516355514526367188e-06) * 0.15915493667125701904296875;
        float pu = B.x;
        float so = 0.02999999932944774627685546875 + (B.w * 0.100000001490116119384765625);
        int e = (_280.slot * 2) + i;
        int e2 = ((_280.slot * 2) + 1) - i;
        float3 own = mix(irisT.read(uint2(int2(e, 0)), 0).xyz, irisT.read(uint2(int2(e2, 0)), 0).xyz, float3(0.449999988079071044921875));
        own.x = fast::min(own.x, own.y * 2.2000000476837158203125);
        float3 param_2 = own;
        float ol = lum(param_2);
        own = mix(float3(0.20000000298023223876953125, 0.100000001490116119384765625, 0.04500000178813934326171875), (own / float3(fast::max(ol, 9.9999997473787516355514526367188e-05))) * fast::clamp((ol * 2.400000095367431640625) + 0.04500000178813934326171875, 0.0599999986588954925537109375, 0.20000000298023223876953125), float3(smoothstep(0.00150000001303851604461669921875, 0.01200000010430812835693359375, ol)));
        float3 param_3 = own;
        own = fast::max(mix(float3(lum(param_3)), own, float3(0.980000019073486328125)), float3(0.0040000001899898052215576171875));
        float lo = B.w * 3.0;
        float rn = (ro - pu) / fast::max(1.0 - pu, 0.100000001490116119384765625);
        float f1 = noiseT.sample(noiseTSmplr, float2(f * 5.0, (rn * 0.100000001490116119384765625) + B.y), level(lo)).x;
        float f2 = noiseT.sample(noiseTSmplr, float2(f * 14.0, (rn * 0.20000000298023223876953125) + B.y), level(lo)).y;
        float3 ic = (own * ((0.3400000035762786865234375 + ((2.2000000476837158203125 * f1) * f1)) + ((1.7000000476837158203125 * f2) * f2))) * (0.800000011920928955078125 + (0.4000000059604644775390625 * f3));
        float param_4 = (rn - 0.20000000298023223876953125) / 0.12999999523162841796875;
        ic += (((own * float3(1.60000002384185791015625, 1.2000000476837158203125, 0.800000011920928955078125)) * exp(-sq(param_4))) * (0.4000000059604644775390625 + f2));
        ic *= (1.0 - (0.89999997615814208984375 * smoothstep(0.7200000286102294921875, 1.0, ro)));
        float2 lo2 = (L * T).xy;
        float cau = fast::max(dot(h, -lo2), 0.0);
        float3 il = ((K * ((1.14999997615814208984375 + ((3.599999904632568359375 * cau) * cau)) + (1.0 * cau))) + (amb * 1.10000002384185791015625)) * (0.3499999940395355224609375 + (0.64999997615814208984375 * vis));
        ic *= (il * smoothstep(pu - so, pu + so, ro));
        ic += float3(0.0035000001080334186553955078125);
        float m = (1.0 - smoothstep(0.930000007152557373046875 - (so * 0.60000002384185791015625), 1.0299999713897705078125 + (so * 0.60000002384185791015625), ro)) * (1.0 - smoothstep(1.059999942779541015625, 1.2200000286102294921875, q));
        c *= (1.0 - (0.4199999868869781494140625 * (1.0 - smoothstep(0.980000019073486328125, 1.2999999523162841796875, q))));
        c = mix(c, ic, float3(m));
    }
    float3 R = reflect(float3(-0.0, -0.0, -1.0), nw);
    float3 param_5 = R;
    float param_6 = B.w * 2.5;
    float3 e_1 = mirror(param_5, param_6, room, roomSmplr);
    float nv = fast::max(nw.z, 0.0);
    float F = 0.04500000178813934326171875 + (0.699999988079071044921875 * powr(fast::max(1.0 - nv, 0.0), 4.5));
    float3 param_7 = key.xyz;
    float kl = lum(param_7);
    float3 param_8 = K;
    float3 param_9 = e_1;
    float3 param_10 = R;
    float param_11 = 2.2000000476837158203125;
    float3 param_12 = mirror(param_10, param_11, room, roomSmplr);
    return ((c * (1.0 - (F * 0.800000011920928955078125))) + ((((e_1 * F) * 1.2000000476837158203125) * dr) * (0.3499999940395355224609375 + ((0.64999997615814208984375 * lum(param_8)) / kl)))) + (((key.xyz * ((smoothstep(2.2999999523162841796875, 4.0, lum(param_9) / kl) * 0.920000016689300537109375) + (smoothstep(1.2999999523162841796875, 2.599999904632568359375, lum(param_12) / kl) * 0.070000000298023223876953125))) * dr) * smoothstep(0.0500000007450580596923828125, 0.4000000059604644775390625, nv));
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float3 shoulder(thread const float3& c)
{
    return mix(c, float3(0.62000000476837158203125) + ((float3(1.0) - exp((-(c - float3(0.62000000476837158203125))) / float3(0.37999999523162841796875))) * 0.37999999523162841796875), step(float3(0.62000000476837158203125), c));
}

static inline __attribute__((always_inline))
float3 wetBall(thread const float3& c, thread const Lids& s, thread const int& i, thread const float2& l, thread const float& px, constant Numbers& _280, thread float4& key, thread float3& skin, texture2d<float> room, sampler roomSmplr, thread float2& side, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> irisT, sampler irisTSmplr)
{
    float4 q = _280.eD[i];
    float2 a = _280.eC[i].zw;
    float2 b = float2(-a.y, a.x);
    float A = (_280.eL[i].w * smoothstep(-px, px, s.e * _280.mO.z)) * smoothstep(0.0, (0.0199999995529651641845703125 * q.x) + 9.9999997473787516355514526367188e-05, s.vl - s.vu);
    if (A <= 0.00200000009499490261077880859375)
    {
        return c;
    }
    float2 p = l / float2(q.x * 1.05499994754791259765625);
    p *= fast::min(1.0, 0.98500001430511474609375 / sqrt(fast::max(dot(p, p), 9.9999997473787516355514526367188e-05)));
    float3 n = float3(p, sqrt(fast::max(1.0 - dot(p, p), 0.0199999995529651641845703125)));
    n = float3((a * n.x) + (b * n.y), n.z);
    n = fast::normalize(n + float3(_280.eM[i].zw * (noiseT.sample(noiseTSmplr, ((l * 2.2000000476837158203125) + float2(_280.eP[i].y)), level(2.0)).xy - float2(0.5)), 0.0));
    float vis = (((1.0 - (0.699999988079071044921875 * exp((-fast::max(s.eu, 0.0)) / 0.0199999995529651641845703125))) - (0.2599999904632568359375 * exp((-fast::max(s.eu, 0.0)) / 0.07500000298023223876953125))) * (1.0 - (0.449999988079071044921875 * exp((-fast::max(s.el, 0.0)) / 0.01200000010430812835693359375)))) * (1.0 - (0.300000011920928955078125 * exp((-fast::max(s.ee, 0.0)) / 0.0199999995529651641845703125)));
    float dr = (smoothstep(0.0, 0.0280000008642673492431640625, s.eu) * smoothstep(-0.00200000009499490261077880859375, 0.00999999977648258209228515625, s.el)) * 0.85000002384185791015625;
    int param = i;
    float3 param_1 = n;
    float param_2 = fast::max(vis, 0.02999999932944774627685546875);
    float param_3 = dr;
    float3 w = ball(param, param_1, param_2, param_3, _280, key, skin, room, roomSmplr, side, sun, amb, noiseT, noiseTSmplr, irisT, irisTSmplr) * mix(0.62000000476837158203125, 1.0, smoothstep(0.100000001490116119384765625, 0.7200000286102294921875, n.z));
    w *= mix(0.550000011920928955078125, 1.0, smoothstep(0.0, 0.00999999977648258209228515625, s.e));
    float param_4 = (s.el - 0.0035000001080334186553955078125) / 0.0024000001139938831329345703125;
    float param_5 = 0.949999988079071044921875;
    float param_6 = 0.550000011920928955078125;
    float param_7 = abs(s.x1);
    float tear = exp(-sq(param_4)) * stepDown(param_5, param_6, param_7);
    float3 param_8 = fast::normalize(float3((-0.20000000298023223876953125) * s.x1, 0.3499999940395355224609375, 0.89999997615814208984375));
    float param_9 = 1.5;
    w += (((mirror(param_8, param_9, room, roomSmplr) * 0.20000000298023223876953125) + ((key.xyz * 0.300000011920928955078125) * smoothstep(0.3499999940395355224609375, 0.75, noiseT.sample(noiseTSmplr, float2((l.x * 3.0) + (_280.eM[i].z * 0.4000000059604644775390625), _280.eP[i].y), level(1.0)).z))) * tear);
    float3 param_10 = fast::max(w, float3(0.0));
    return mix(c, shoulder(param_10), float3(A));
}

static inline __attribute__((always_inline))
float ownAt(thread const float2& p, thread const float& own, constant Numbers& _280)
{
    float a = 1.0;
    for (int j = 0; j < 3; j++)
    {
        if (_280.other[j].w > 0.0)
        {
            a *= mix(1.0, smoothstep(0.0, 0.100000001490116119384765625, (length(p - _280.other[j].xy) / fast::max(_280.other[j].z, 1.0)) - own), _280.other[j].w);
        }
    }
    return a;
}

fragment faceFragment_out faceFragment(faceFragment_in in [[stage_in]], constant Numbers& _280 [[buffer(0)]], texture2d<float> env [[texture(0)]], texture2d<float> room [[texture(1)]], texture2d<float> irisT [[texture(2)]], texture2d<float> noiseT [[texture(3)]], texture2d<float> cam [[texture(4)]], texture2d<float> mask [[texture(5)]], sampler envSmplr [[sampler(0)]], sampler roomSmplr [[sampler(1)]], sampler irisTSmplr [[sampler(2)]], sampler noiseTSmplr [[sampler(3)]], sampler camSmplr [[sampler(4)]], sampler maskSmplr [[sampler(5)]])
{
    faceFragment_out out = {};
    float mn = fast::min(_280.size.x, _280.size.y);
    float S = _280.mO.z;
    float2 bd = fast::max(fast::min(in.P, _280.size - in.P), float2(0.0)) / float2(mn);
    float2 be = float2(1.0) - exp((-bd) / float2(0.054999999701976776123046875));
    float2 ex = _280.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 hd = (in.P - _280.head.xy) / float2(S);
    hd = float2(dot(hd, ex), dot(hd, ey));
    float hr = length(hd * float2(0.920000016689300537109375, 0.800000011920928955078125));
    float hg = ((1.0 - smoothstep(0.300000011920928955078125, 1.0499999523162841796875, hr)) * be.x) * be.y;
    float2 P1 = in.P - (((((ex * hd.x) * _280.head.z) + ((ey * hd.y) * _280.head.w)) * hg) * S);
    float2 c0 = _280.eC[0].xy;
    float2 c1 = _280.eC[1].xy;
    float2 cc = c1 - c0;
    int i = (dot(P1 - ((c0 + c1) * 0.5), cc) < 0.0) ? 0 : 1;
    float inner = (i == 0) ? 1.0 : (-1.0);
    float4 C = _280.eC[i];
    float4 s = _280.eS[i];
    float4 q = _280.eD[i];
    float4 lid = _280.eL[i];
    float2 a = C.zw;
    float2 b = float2(-a.y, a.x);
    float2 d = (P1 - C.xy) / float2(S);
    float2 l = float2(dot(d, a), dot(d, b));
    float r = fast::max(length(l), 9.9999997473787516355514526367188e-05);
    float g = q.w;
    float2 dir = l / float2(r);
    bool close = r < 0.5;
    bool _2356 = g > 0.001000000047497451305389404296875;
    bool _2363;
    if (!_2356)
    {
        _2363 = lid.x > 0.001000000047497451305389404296875;
    }
    else
    {
        _2363 = _2356;
    }
    bool drawn = _2363;
    float T = 0.00150000001303851604461669921875;
    float3 rg = float3(0.0);
    Lids k = Lids{ 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0 };
    if (close)
    {
        T += ((0.009499999694526195526123046875 + (0.00850000046193599700927734375 * noiseT.sample(noiseTSmplr, ((dir * 0.23000000417232513427734375) + float2(_280.eP[i].y)), level(1.0)).x)) * g);
        float2 param = dir;
        float4 param_1 = q;
        float4 param_2 = s;
        float param_3 = lid.x;
        float param_4 = inner;
        rg = border(param, param_1, param_2, param_3, param_4);
        int param_5 = i;
        float2 param_6 = l;
        float param_7 = rg.x;
        float param_8 = 0.100000001490116119384765625;
        k = lidsAt(param_5, param_6, param_7, param_8, _280);
    }
    float px = 0.75 + dot(abs(float2(dot(_280.eM[i].xy, a), dot(_280.eM[i].xy, b)) * dir), float2(1.0));
    float Rt = rg.x;
    float Rs = rg.y;
    float Bd = rg.z;
    float Ro = Rt + T;
    float mid = smoothstep(0.0, 0.04500000178813934326171875, abs(dot(P1 - ((c0 + c1) * 0.5), cc)) / (length(cc) * S));
    float w = k.w;
    float2 src = l;
    float patch0 = 0.0;
    if (!close)
    {
    }
    else
    {
        if (r > Rt)
        {
            float t = fast::clamp((r - Ro) / (Bd - Ro), 0.0, 1.0);
            float H = Bd - Ro;
            float m0 = mix(1.0, 0.62000000476837158203125, fast::min(g, 1.0));
            float t2 = t * t;
            float t3 = t2 * t;
            float _2506;
            if (r >= Bd)
            {
                _2506 = r;
            }
            else
            {
                _2506 = ((((((2.0 * t3) - (3.0 * t2)) + 1.0) * Rs) + ((((t3 - (2.0 * t2)) + t) * H) * m0)) + ((((-2.0) * t3) + (3.0 * t2)) * Bd)) + ((t3 - t2) * H);
            }
            src = dir * _2506;
            float param_9 = ((l.y + q.y) + 0.104999996721744537353515625) / 0.054999999701976776123046875;
            float param_10 = l.x / 0.1500000059604644775390625;
            src.y += (((((lid.z * 0.039999999105930328369140625) * exp((-sq(param_9)) - sq(param_10))) * step(l.y, 0.0)) * smoothstep(0.0199999995529651641845703125, 0.0900000035762786865234375, r - Rt)) * mid);
        }
        else
        {
            bool _2588 = k.e < 0.0;
            bool _2595;
            if (!_2588)
            {
                _2595 = lid.w < 0.5;
            }
            else
            {
                _2595 = _2588;
            }
            if (_2595)
            {
                if (k.eu < 0.0)
                {
                    float z = fast::clamp((k.vu - l.y) / fast::max(k.vu + (q.y * w), 0.00200000009499490261077880859375), 0.0, 1.0);
                    float2 dc = fast::normalize(float2(q.x * k.x1, (-q.y) * w) + float2(9.9999997473787516355514526367188e-06));
                    float2 param_11 = dc;
                    float4 param_12 = q;
                    float4 param_13 = s;
                    float param_14 = lid.x;
                    float param_15 = inner;
                    src = mix(float2((k.x1 * s.x) * 0.939999997615814208984375, (-(s.y + 0.01400000043213367462158203125)) * w), dc * border(param_11, param_12, param_13, param_14, param_15).y, float2(z));
                    patch0 = 1.0;
                }
                else
                {
                    if (k.el < 0.0)
                    {
                        float z_1 = fast::clamp((l.y - k.vl) / fast::max((q.z * w) - k.vl, 0.00200000009499490261077880859375), 0.0, 1.0);
                        float2 dc_1 = fast::normalize(float2(q.x * k.x1, q.z * w) + float2(9.9999997473787516355514526367188e-06));
                        float2 param_16 = dc_1;
                        float4 param_17 = q;
                        float4 param_18 = s;
                        float param_19 = lid.x;
                        float param_20 = inner;
                        src = mix(float2((k.x1 * s.x) * 0.939999997615814208984375, (s.z + 0.00999999977648258209228515625) * w), dc_1 * border(param_16, param_17, param_18, param_19, param_20).y, float2(z_1));
                        patch0 = 1.0;
                    }
                }
            }
        }
    }
    float2 Q1 = C.xy + (((a * src.x) + (b * src.y)) * S);
    float2 param_21 = Q1;
    float2 _2750 = jawWarp(param_21, _280);
    float2 Q = _2750;
    float2 param_22 = Q;
    float3 param_23 = camera(param_22, _280, cam, camSmplr);
    float3 c = lin(param_23);
    float2 param_24 = Q1;
    float2 m = mask.sample(maskSmplr, toUv(param_24, _280)).xy;
    if (m.x > 0.0)
    {
        float2 param_25 = Q1;
        float2 param_26 = m;
        c = mix(c, throatAt(param_25, param_26, _280, env, envSmplr, in.key, in.skin), float3(m.x));
    }
    float fade = 1.0 - smoothstep(0.0900000035762786865234375, 0.14000000059604644775390625, fast::max(r - Rt, 0.0));
    bool _2795;
    if (drawn)
    {
        _2795 = r < (Rt + 0.14000000059604644775390625);
    }
    else
    {
        _2795 = drawn;
    }
    if (_2795)
    {
        float3 K = in.key.xyz;
        float3 ls = float3(dot(in.sun.xy, a), dot(in.sun.xy, b), in.sun.z);
        float G1 = fast::min(g, 1.0);
        float _2820;
        if (l.y < 0.0)
        {
            _2820 = q.y;
        }
        else
        {
            _2820 = q.z;
        }
        float qv = _2820;
        float up = smoothstep(0.0, 0.60000002384185791015625, -dir.y);
        float out0 = fast::max(r - Rt, 0.0);
        float _2842;
        if (i == 0)
        {
            _2842 = in.side.x;
        }
        else
        {
            _2842 = in.side.y;
        }
        float here = _2842;
        float3 _2854;
        if (patch0 > 0.5)
        {
            _2854 = fast::normalize(float3(l / (float2(q.x, qv) * 1.10000002384185791015625), 0.550000011920928955078125));
        }
        else
        {
            _2854 = fast::normalize(float3((((dir * 1.5) * exp(-powr(out0 / 0.0500000007450580596923828125, 1.60000002384185791015625))) * (1.0 - smoothstep(0.449999988079071044921875, 1.0, (r - Ro) / (Bd - Ro)))) * mid, 1.0));
        }
        float3 nb = _2854;
        float sp = fast::clamp((length(_280.eM[i].xy) / S) * 2.0, 0.0, 0.0599999986588954925537109375);
        float lit = (fast::max(dot(nb, ls), 0.0) + 0.2199999988079071044921875) / (ls.z + 0.2199999988079071044921875);
        float2 param_27 = C.xy - ((b * (s.y + mix(0.0199999995529651641845703125, 0.0419999994337558746337890625, G1))) * S);
        float param_28 = 1.2000000476837158203125;
        float3 near = env2(param_27, param_28, _280, env, envSmplr);
        c = mix(c, fast::min(c, (near * 2.0) + float3(0.008000000379979610443115234375)), float3(((fast::max(G1, patch0) * (1.0 - smoothstep(0.02999999932944774627685546875 + sp, 0.07999999821186065673828125 + sp, out0))) * smoothstep(0.3499999940395355224609375, 0.800000011920928955078125, -dir.y)) * mid));
        float2 param_29 = C.xy + ((b * (s.z + 0.054999999701976776123046875)) * S);
        float param_30 = 2.2000000476837158203125;
        float3 under = env2(param_29, param_30, _280, env, envSmplr);
        float3 tone = mix(fast::max(near, under * 0.62000000476837158203125), mix(under, (in.skin * here) * 0.800000011920928955078125, float3(0.5)), float3(mix(0.550000011920928955078125, 0.699999988079071044921875, G1)));
        float3 loc = mix(under, near, float3(smoothstep(-0.300000011920928955078125, 0.300000011920928955078125, -dir.y)));
        float _3004;
        if (k.eu < 0.0)
        {
            _3004 = fast::clamp((l.y + (q.y * w)) / fast::max(k.vu + (q.y * w), 0.00200000009499490261077880859375), 0.0, 1.0);
        }
        else
        {
            _3004 = 1.0;
        }
        float fr = _3004;
        float3 _3029;
        if (G1 < 1.0)
        {
            float2 param_31 = C.xy + (((((a * k.x1) * s.x) * 0.75) - (b * ((s.y * w) + 0.034000001847743988037109375))) * S);
            float param_32 = 2.0;
            _3029 = env2(param_31, param_32, _280, env, envSmplr);
        }
        else
        {
            _3029 = tone;
        }
        float3 fold = _3029;
        float3 real = mix(fold, tone * 1.019999980926513671875, float3(((patch0 * smoothstep(0.119999997317790985107421875, 0.949999988079071044921875, fr)) * 0.85000002384185791015625) * smoothstep(0.100000001490116119384765625, 0.800000011920928955078125, w)));
        float _3082;
        if (patch0 > 0.5)
        {
            _3082 = mix((0.87999999523162841796875 * smoothstep(0.0500000007450580596923828125, 0.449999988079071044921875, lid.x)) * smoothstep(0.0, 0.449999988079071044921875, w), 0.699999988079071044921875, G1);
        }
        else
        {
            float param_33 = out0 / 0.01600000075995922088623046875;
            _3082 = fast::max((0.62000000476837158203125 * G1) * exp((-out0) / 0.03599999845027923583984375), (((0.800000011920928955078125 * (1.0 - G1)) * smoothstep(0.300000011920928955078125, 1.0, lid.x)) * exp(-sq(param_33))) * smoothstep(0.0, 0.3499999940395355224609375, -dir.y)) * mid;
        }
        c = mix(c, mix(real, tone, float3(G1)), float3(_3082));
        if (patch0 > 0.5)
        {
            lit = mix(1.0, powr(lit, 1.35000002384185791015625), mix(0.60000002384185791015625, 1.0, G1));
        }
        c *= mix(1.0, fast::clamp(lit, 0.36000001430511474609375, 1.39999997615814208984375), (0.85000002384185791015625 * fade) * fast::max(G1, 0.550000011920928955078125 * patch0));
        float param_34 = (out0 - 0.0579999983310699462890625) / 0.0240000002086162567138671875;
        c *= mix(float3(1.0), float3(0.660000026226043701171875, 0.540000021457672119140625, 0.519999980926513671875), float3(((((G1 * 0.5) * exp(-sq(param_34))) * (0.25 + (0.75 * up))) * (1.0 - patch0)) * mid));
        float2 l2 = l + (ls.xy * float2(0.100000001490116119384765625, 0.12999999523162841796875));
        float _3196;
        if (l2.y < 0.0)
        {
            _3196 = q.y;
        }
        else
        {
            _3196 = q.z;
        }
        float e2 = (length(l2 / (float2(q.x, _3196) + float2(0.02999999932944774627685546875))) - 1.0) * Rt;
        c *= mix(float3(1.0), float3(0.60000002384185791015625, 0.4699999988079071044921875, 0.439999997615814208984375), float3((((((G1 * (1.0 - smoothstep(-0.0500000007450580596923828125, 0.07500000298023223876953125, e2))) * smoothstep(0.0, 0.0500000007450580596923828125, out0)) * 0.37999999523162841796875) * fade) * (1.0 - patch0)) * mid));
        bool _3237 = G1 > 0.00999999977648258209228515625;
        bool _3244;
        if (!_3237)
        {
            _3244 = lid.x > 0.00999999977648258209228515625;
        }
        else
        {
            _3244 = _3237;
        }
        if (_3244)
        {
            float hu = fast::max(k.vu + (q.y * w), 0.0);
            float hl = fast::max((q.z * w) - k.vl, 0.0);
            float _3268;
            if (patch0 <= 0.5)
            {
                _3268 = out0;
            }
            else
            {
                bool _3275 = l.y < 0.0;
                bool _3282;
                if (!_3275)
                {
                    _3282 = k.eu < 0.0;
                }
                else
                {
                    _3282 = _3275;
                }
                float _3283;
                if (_3282)
                {
                    _3283 = fast::max(l.y + (q.y * w), 0.0);
                }
                else
                {
                    _3283 = fast::max((q.z * w) - l.y, 0.0);
                }
                _3268 = _3283;
            }
            float dd = _3268;
            float hid = smoothstep(0.014999999664723873138427734375, 0.100000001490116119384765625, (k.eu < 0.0) ? hu : hl);
            c *= mix(float3(1.0), float3(0.3400000035762786865234375, 0.25, 0.23999999463558197021484375), float3((((fast::max(G1, 0.100000001490116119384765625 * lid.x) * hid) * ((k.eu < 0.0) ? 1.0 : 0.449999988079071044921875)) * ((0.4000000059604644775390625 * exp((-dd) / 0.00850000046193599700927734375)) + (0.2599999904632568359375 * exp((-dd) / 0.03599999845027923583984375)))) * smoothstep(0.0, 0.449999988079071044921875, w)));
            c *= (1.0 - (((0.100000001490116119384765625 * G1) * patch0) * exp((-dd) / 0.0350000001490116119384765625)));
            c += (((((K * in.skin) * 0.300000011920928955078125) * G1) * patch0) * powr(fast::max(dot(nb, fast::normalize(ls + float3(0.0, 0.0, 1.0))), 0.0), 12.0));
        }
        float3 rim = mix(loc, in.skin, float3(0.449999988079071044921875));
        float3 param_35 = rim;
        rim = mix(rim, float3(lum(param_35)) * float3(1.2999999523162841796875, 0.89999997615814208984375, 0.800000011920928955078125), float3(0.3499999940395355224609375));
        float3 param_36 = c;
        Lids param_37 = k;
        int param_38 = i;
        float2 param_39 = l;
        float param_40 = T;
        float3 param_41 = rim;
        float3 param_42 = K * 0.3400000035762786865234375;
        float3 param_43 = ls;
        float param_44 = inner;
        float3 _3410 = lidEdge(param_36, param_37, param_38, param_39, param_40, param_41, param_42, param_43, param_44, _280, noiseT, noiseTSmplr);
        c = _3410;
        float3 param_45 = c;
        Lids param_46 = k;
        int param_47 = i;
        float2 param_48 = l;
        float param_49 = px;
        c = wetBall(param_45, param_46, param_47, param_48, param_49, _280, in.key, in.skin, room, roomSmplr, in.side, in.sun, in.amb, noiseT, noiseTSmplr, irisT, irisTSmplr);
    }
    float3 _3430;
    if ((_280.show < 1.0) || (!drawn))
    {
        float2 param_50 = in.P;
        _3430 = camera(param_50, _280, cam, camSmplr);
    }
    else
    {
        _3430 = float3(0.0);
    }
    float3 plain = _3430;
    float moved = length(Q - in.P);
    float2 param_51 = in.P;
    float param_52 = length(in.P - _280.head.xy) / S;
    float a1 = ownAt(param_51, param_52, _280);
    out.o = float4(mix(plain, sqrt(fast::max(c, float3(0.0))), float3(_280.show)), a1);
    bool _3476 = (!drawn) && (moved < 0.0199999995529651641845703125);
    bool _3482;
    if (_3476)
    {
        _3482 = m.x <= 0.0;
    }
    else
    {
        _3482 = _3476;
    }
    if (_3482)
    {
        out.o.x = plain.x;
        out.o.y = plain.y;
        out.o.z = plain.z;
    }
    bool _3498 = (_280.show <= 0.0) || (a1 <= 0.0);
    bool _3511;
    if (!_3498)
    {
        _3511 = ((hr > 1.0499999523162841796875) && (r >= Bd)) && (moved < 0.0199999995529651641845703125);
    }
    else
    {
        _3511 = _3498;
    }
    if (_3511)
    {
        discard_fragment();
    }
    return out;
}
"""

    private val faceFragmentLight = MetalStage(
        text = FACE_FRAGMENT_LIGHT,
        entry = "faceFragment",
        size = 400,
        numbers = mapOf(
            "mO" to MetalNumbers(0, 4),
            "mA" to MetalNumbers(16, 4),
            "mJ" to MetalNumbers(32, 4),
            "mK" to MetalNumbers(48, 4),
            "size" to MetalNumbers(64, 2),
            "other" to MetalNumbers(80, 4, count = 3, stride = 16),
            "slot" to MetalNumbers(128, 1),
            "eC" to MetalNumbers(144, 4, count = 2, stride = 16),
            "eS" to MetalNumbers(176, 4, count = 2, stride = 16),
            "eD" to MetalNumbers(208, 4, count = 2, stride = 16),
            "eL" to MetalNumbers(240, 4, count = 2, stride = 16),
            "eG" to MetalNumbers(272, 4, count = 2, stride = 16),
            "eP" to MetalNumbers(304, 4, count = 2, stride = 16),
            "eM" to MetalNumbers(336, 4, count = 2, stride = 16),
            "show" to MetalNumbers(368, 1),
            "head" to MetalNumbers(384, 4),
        ),
        textures = mapOf("env" to 0, "room" to 1, "irisT" to 2, "noiseT" to 3, "cam" to 4, "mask" to 5),
        samplers = mapOf("env" to 0, "room" to 1, "irisT" to 2, "noiseT" to 3, "cam" to 4, "mask" to 5),
    )

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xb4a75ada531e142buL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x86a418dce982bbfauL),
        "rows" to MetalProgram(fullVertex, lightRowsFragment, 0xa834ec23f51719d2uL),
        "iris" to MetalProgram(fullVertex, irisFragment, 0x14ecb8722883a773uL),
        "mirror" to MetalProgram(mirrorVertex, mirrorFragment, 0x4026a7431996048euL),
        "mouth" to MetalProgram(mouthVertex, mouthFragment, 0x729a9bbabde57960uL),
        "face" to MetalProgram(faceVertex, faceFragment, 0xf2d67925b177317duL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xbfa7d47fc19bc0abuL),
        "room" to MetalProgram(fullVertex, roomFragment, 0xf12ae22c35f4957auL),
        "rows" to MetalProgram(fullVertex, lightRowsFragment, 0x27d770132474cf52uL),
        "iris" to MetalProgram(fullVertex, irisFragment, 0xb2a371a50ddc60f3uL),
        "mirror" to MetalProgram(mirrorVertex, mirrorFragment, 0xaaf6e18fe7d69dceuL),
        "mouth" to MetalProgram(mouthVertex, mouthFragment, 0xbf45fe6e517a83bcuL),
        "face" to MetalProgram(faceVertex, faceFragmentLight, 0x4933777e29dbb149uL),
    )
}
