package n7.bondcast.faces

/**
 * [TipsyShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.
 */
internal object TipsyMetalShaders {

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

    private const val ROWS_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

// Implementation of signed integer mod accurate to SPIR-V specification
template<typename Tx, typename Ty>
inline Tx spvSMod(Tx x, Ty y)
{
    Tx remainder = x - y * (x / y);
    return select(Tx(remainder + y), remainder, remainder == 0 || (x >= 0) == (y >= 0));
}

struct Numbers
{
    float4 cheeks[4];
    float4 share;
    float4 lamp;
    float3 spots[40];
};

struct rowsFragment_out
{
    float4 o [[color(0)]];
};

static inline __attribute__((always_inline))
float3 spot(thread const int& n, texture2d<float> env, sampler envSmplr, constant Numbers& _29)
{
    float3 c = env.sample(envSmplr, _29.spots[n].xy, level(_29.spots[n].z)).xyz;
    return c * c;
}

fragment rowsFragment_out rowsFragment(constant Numbers& _29 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]], float4 gl_FragCoord [[position]])
{
    rowsFragment_out out = {};
    int f = int(gl_FragCoord.y);
    int n = int(gl_FragCoord.x) - 4;
    float _70;
    if (f == 0)
    {
        _70 = _29.share.x;
    }
    else
    {
        float _79;
        if (f == 1)
        {
            _79 = _29.share.y;
        }
        else
        {
            float _88;
            if (f == 2)
            {
                _88 = _29.share.z;
            }
            else
            {
                _88 = _29.share.w;
            }
            _79 = _88;
        }
        _70 = _79;
    }
    float k = _70;
    if (n >= 0)
    {
        int j = spvSMod(n, 5);
        int e = ((f * 10) + n) - j;
        int param = e + j;
        float3 c = spot(param, env, envSmplr, _29);
        if (j > 2)
        {
            float3 w0 = float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375);
            float3 _134;
            if (j == 3)
            {
                int param_1 = e + 1;
                _134 = spot(param_1, env, envSmplr, _29);
            }
            else
            {
                int param_2 = e + 2;
                int param_3 = e + 1;
                _134 = mix(spot(param_2, env, envSmplr, _29), spot(param_3, env, envSmplr, _29), float3(0.5));
            }
            float3 near = _134;
            float la = dot(c, w0) + 0.00200000009499490261077880859375;
            float lb = dot(near, w0) + 0.00200000009499490261077880859375;
            float3 dc = (c / float3(la)) - (near / float3(lb));
            c = mix(near, c, float3((1.0 - smoothstep(0.25, 0.60000002384185791015625, length(dc))) * (1.0 - smoothstep(0.699999988079071044921875, 1.5, abs(log(la / lb))))));
        }
        out.o = float4(c, k);
        return out;
    }
    float4 q = _29.cheeks[f];
    float3 a = env.sample(envSmplr, q.xy, level(2.5)).xyz;
    float3 b = env.sample(envSmplr, q.zw, level(2.5)).xyz;
    float3 w = float3(0.300000011920928955078125, 0.60000002384185791015625, 0.100000001490116119384765625);
    float la_1 = dot(a, w);
    float lb_1 = dot(b, w);
    float m = fast::max(la_1, lb_1);
    float3 mean = env.sample(envSmplr, float2(0.5), level(7.0)).xyz;
    mean *= mean;
    float3 top = env.sample(envSmplr, float2(0.5, 0.85000002384185791015625), level(5.0)).xyz;
    top *= top;
    float3 c_1 = mix(mix(mean, top, float3(0.4000000059604644775390625)), fast::max(a * a, b * b) / float3(1.0, 0.7200000286102294921875, 0.579999983310699462890625), float3(0.449999988079071044921875));
    c_1 /= float3(fast::max(fast::max(c_1.x, c_1.y), fast::max(c_1.z, 0.0199999995529651641845703125)));
    c_1 = mix(float3(1.0), c_1, float3(0.60000002384185791015625));
    int i = int(gl_FragCoord.x);
    float3 _302;
    if (i == 0)
    {
        _302 = c_1 * fast::clamp((((m * m) * _29.lamp.x) + (dot(mean, w) * 0.3499999940395355224609375)) + _29.lamp.y, _29.lamp.z, _29.lamp.w);
    }
    else
    {
        float3 _330;
        if (i == 1)
        {
            _330 = mean;
        }
        else
        {
            float3 _337;
            if (i == 2)
            {
                _337 = float3((fast::clamp(((lb_1 - la_1) / ((la_1 + lb_1) + 0.0500000007450580596923828125)) * 2.5, -1.0, 1.0) * 0.5) + 0.5);
            }
            else
            {
                _337 = fast::max(a * a, b * b);
            }
            _330 = _337;
        }
        _302 = _330;
    }
    float3 r = _302;
    out.o = float4(r, k);
    return out;
}
"""

    private val rowsFragment = MetalStage(
        text = ROWS_FRAGMENT,
        entry = "rowsFragment",
        size = 736,
        numbers = mapOf(
            "cheeks" to MetalNumbers(0, 4, count = 4, stride = 16),
            "share" to MetalNumbers(64, 4),
            "lamp" to MetalNumbers(80, 4),
            "spots" to MetalNumbers(96, 3, count = 40, stride = 16),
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
    float4 quad;
    float4 head;
    float4 sway;
    float4 flap;
    float4 mO;
    float4 mA;
    float4 bA[14];
    float4 bB[14];
    float2 size;
    int slot;
    float4 eT[10];
    float4 eC[2];
    float4 fN;
    float4 fC[2];
};

struct faceVertex_out
{
    float4 key [[user(locn0)]];
    float4 sun [[user(locn1)]];
    float3 amb [[user(locn2)]];
    float3 skin [[user(locn3)]];
    float2 side [[user(locn4)]];
    float2 P [[user(locn5)]];
    float2 W [[user(locn6)]];
    float2 V [[user(locn7)]];
    float3 swell [[user(locn8)]];
    float4 gl_Position [[position]];
};

struct faceVertex_in
{
    float2 at [[attribute(0)]];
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
void sides(thread float3& skin, texture2d<float> env, sampler envSmplr, constant Numbers& _101, thread float2& side)
{
    float3 w = float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375);
    float3 a = env.sample(envSmplr, _101.cheek.xy, level(3.0)).xyz;
    float3 b = env.sample(envSmplr, _101.cheek.zw, level(3.0)).xyz;
    side = fast::clamp(powr(float2(dot(a * a, w), dot(b * b, w)) / float2(fast::max(dot(skin, w), 0.0040000001899898052215576171875)), float2(0.550000011920928955078125)), float2(0.4000000059604644775390625), float2(1.0));
}

vertex faceVertex_out faceVertex(faceVertex_in in [[stage_in]], constant Numbers& _101 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]])
{
    faceVertex_out out = {};
    out.P = mix(_101.quad.xy, _101.quad.zw, in.at);
    out.gl_Position = float4(((out.P.x / _101.size.x) * 2.0) - 1.0, 1.0 - ((out.P.y / _101.size.y) * 2.0), 0.0, 1.0);
    float mn = fast::min(_101.size.x, _101.size.y);
    float S = _101.mO.z;
    float2 bd = fast::max(fast::min(out.P, _101.size - out.P), float2(0.0)) / float2(mn);
    float2 be = float2(1.0) - exp((-bd) / float2(0.085000000894069671630859375));
    float2 ex = _101.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 hd = (out.P - _101.head.xy) / float2(S);
    hd = float2(dot(hd, ex), dot(hd, ey));
    float hr = length(hd * float2(0.920000016689300537109375, 0.800000011920928955078125));
    float hg = 1.0 - smoothstep(0.300000011920928955078125, 1.0499999523162841796875, hr);
    float2 q = (hd - _101.sway.xy) - float2(0.0, _101.sway.w);
    float cs = cos(_101.sway.z);
    float sn = sin(_101.sway.z);
    q = (float2((cs * q.x) + (sn * q.y), (cs * q.y) - (sn * q.x)) / (float2(1.0) + _101.head.zw)) + float2(0.0, _101.sway.w);
    q = ((q - hd) * hg) * S;
    float2 P1 = out.P + (((ex * q.x) + (ey * q.y)) * be);
    float2 m = float2(0.0);
    float2 g = float2(0.0);
    for (int i = 0; i < 14; i++)
    {
        float4 a = _101.bA[i];
        float4 b = _101.bB[i];
        float2 d = (P1 - a.xy) - a.zw;
        d = float2(dot(d, ex), dot(d, ey));
        float2 n = d * b.xy;
        float w = exp(-dot(n, n));
        float2 k = d * b.zw;
        m -= ((ex * (k.x * w)) + (ey * (k.y * w)));
        m -= (a.zw * w);
        g += ((n * w) * fast::max(b.z + b.w, 0.0));
    }
    float2 f = (P1 - _101.mO.xy) / float2(S);
    f = float2(dot(f, ex), dot(f, ey));
    float y = f.y - _101.mO.w;
    float lip = exp((((-f.x) * f.x) / 0.017999999225139617919921875) - ((y * y) / 0.0041999998502433300018310546875));
    m -= ((ey * (((S * _101.flap.x) * lip) * (((sin((f.x * _101.flap.y) - _101.flap.z) * sign(y)) * smoothstep(0.0, 0.0199999995529651641845703125, abs(y))) + (0.5 * sin(((f.x * _101.flap.y) * 0.5) + _101.flap.z))))) + (ex * ((S * _101.flap.w) * lip)));
    out.V = P1;
    out.W = P1 + (m * be);
    out.swell = float3(g, hr);
    int param = _101.slot;
    lamp(param, lightT, lightTSmplr, out.key, out.amb, out.skin, out.sun);
    sides(out.skin, env, envSmplr, _101, out.side);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val faceVertex = MetalStage(
        text = FACE_VERTEX,
        entry = "faceVertex",
        size = 816,
        numbers = mapOf(
            "cheek" to MetalNumbers(0, 4),
            "quad" to MetalNumbers(16, 4),
            "head" to MetalNumbers(32, 4),
            "sway" to MetalNumbers(48, 4),
            "flap" to MetalNumbers(64, 4),
            "mO" to MetalNumbers(80, 4),
            "mA" to MetalNumbers(96, 4),
            "bA" to MetalNumbers(112, 4, count = 14, stride = 16),
            "bB" to MetalNumbers(336, 4, count = 14, stride = 16),
            "size" to MetalNumbers(560, 2),
            "slot" to MetalNumbers(568, 1),
            "eT" to MetalNumbers(576, 2, count = 10, stride = 16),
            "eC" to MetalNumbers(736, 4, count = 2, stride = 16),
            "fN" to MetalNumbers(768, 4),
            "fC" to MetalNumbers(784, 4, count = 2, stride = 16),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("at", 0, 2)),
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
    float4 eT[10];
    float4 fm[17];
    float4 fx;
    float3 fk;
    float4 fN;
    float4 fC[2];
    float4 fW[2];
    packed_float3 fS;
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
    float2 W [[user(locn6)]];
    float2 V [[user(locn7)]];
    float3 swell [[user(locn8)]];
};

static inline __attribute__((always_inline))
float3 border(thread const float2& dir, thread const float4& q, thread float4& s, thread const float& cl, thread const float& inner)
{
    bool t = dir.y < 0.0;
    float4 _2273 = s;
    float4 _2275 = s;
    float _2279 = s.x;
    float2 _2287 = mix(_2273.yz, fast::max(_2275.yz, float2(0.4199999868869781494140625, 0.7200000286102294921875) * _2279), float2(0.85000002384185791015625 * fast::min(q.w, 1.0)));
    s.y = _2287.x;
    s.z = _2287.y;
    float g = q.w;
    float _2300;
    if (t)
    {
        _2300 = q.y;
    }
    else
    {
        _2300 = q.z;
    }
    float Rt = 1.0 / length(dir / float2(q.x, _2300));
    float _2318;
    if (t)
    {
        _2318 = s.y;
    }
    else
    {
        _2318 = s.z;
    }
    float Rs = 1.0 / length(dir / float2(s.x, _2318));
    float _2338;
    if ((dir.x * inner) > 0.0)
    {
        _2338 = s.w;
    }
    else
    {
        _2338 = 0.25;
    }
    float Bd = 1.0 / length(dir / float2(_2338, t ? 0.36000001430511474609375 : 0.2899999916553497314453125));
    float Ro = (Rt + (0.01400000043213367462158203125 * g)) + 0.00150000001303851604461669921875;
    float up = smoothstep(0.20000000298023223876953125, 0.85000002384185791015625, -dir.y);
    float sh = smoothstep(0.0, 0.20000000298023223876953125, cl);
    Bd = fast::max(Bd, Ro * 1.10000002384185791015625);
    Rs += (((((0.0320000015199184417724609375 * sh) + (0.0199999995529651641845703125 * cl)) * mix(0.300000011920928955078125, 1.0, fast::min(g, 1.0))) * up) + ((0.004999999888241291046142578125 + ((0.0130000002682209014892578125 * dir.y) * dir.y)) * g));
    float lim = Bd - (2.2000000476837158203125 * (Bd - Ro));
    float h = fast::clamp(0.5 + ((0.5 * (lim - Rs)) / 0.014999999664723873138427734375), 0.0, 1.0);
    return float3(Rt, mix(mix(Rs, lim, h) + (((0.014999999664723873138427734375 * h) * (1.0 - h)) * g), Rs, step(Ro, Rs)), Bd);
}

static inline __attribute__((always_inline))
Lids lidsAt(thread const int& i, thread const float2& l, thread const float& Rt, thread const float& soft, constant Numbers& _321)
{
    float4 q = _321.eD[i];
    float4 lid = _321.eL[i];
    float _1397;
    if (l.y < 0.0)
    {
        _1397 = q.y;
    }
    else
    {
        _1397 = q.z;
    }
    float qv = _1397;
    float x = l.x / q.x;
    float x1 = fast::clamp(x, -1.0, 1.0);
    float w = sqrt(fast::max(1.0 - (x1 * x1), 0.0));
    float meet = q.z * mix(0.87999999523162841796875, 0.62000000476837158203125, fast::min(q.w, 1.0));
    float ku = mix(-q.y, meet + 0.0040000001899898052215576171875, lid.x);
    float kl = mix(q.z, meet - 0.0040000001899898052215576171875, lid.y);
    float vu = ku * w;
    float vl = kl * w;
    float sl = x1 / (q.x * fast::max(w, 0.100000001490116119384765625));
    float _1469;
    if (l.y < vu)
    {
        _1469 = x1 / (q.x * fast::max(w, soft));
    }
    else
    {
        _1469 = sl;
    }
    float su = _1469;
    float eu = (l.y - vu) / sqrt(1.0 + (((ku * ku) * su) * su));
    float el = (vl - l.y) / sqrt(1.0 + (((kl * kl) * sl) * sl));
    float far = length(l / float2(q.x, qv));
    float ee = ((1.0 - far) * far) / fast::max(length(l / float2(q.x * q.x, qv * qv)), 0.001000000047497451305389404296875);
    if (length(l) < (0.300000011920928955078125 * Rt))
    {
        ee = 0.699999988079071044921875 * Rt;
    }
    bool _1551 = ku > 0.0;
    bool _1557;
    if (_1551)
    {
        _1557 = l.y < 0.0;
    }
    else
    {
        _1557 = _1551;
    }
    if (_1557)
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
float2 jawWarp(thread float2& p, constant Numbers& _321)
{
    float2 O = _321.mO.xy;
    float S = _321.mO.z;
    float2 ex = _321.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 d = (p - O) / float2(S);
    bool _370 = dot(d, d) < 0.449999988079071044921875;
    bool _383;
    if (_370)
    {
        _383 = (abs(_321.mJ.x) + abs(_321.mJ.y)) > 0.0005000000237487256526947021484375;
    }
    else
    {
        _383 = _370;
    }
    if (_383)
    {
        float2 q = float2(dot(d, ex), dot(d, ey));
        bool right = q.x >= 0.0;
        float x = abs(q.x);
        float _405;
        if (right)
        {
            _405 = _321.mA.w;
        }
        else
        {
            _405 = _321.mA.z;
        }
        float w = _405;
        float _416;
        if (right)
        {
            _416 = _321.mJ.w;
        }
        else
        {
            _416 = _321.mJ.z;
        }
        float corner = _416;
        float _427;
        if (right)
        {
            _427 = _321.mK.y;
        }
        else
        {
            _427 = _321.mK.x;
        }
        float k = _427;
        float t = fast::min(x / w, 1.0);
        float seam = mix(_321.mO.w, corner, t * t);
        float y0 = q.y - seam;
        bool low = y0 > 0.0;
        y0 = abs(y0);
        float3 _462;
        if (low)
        {
            _462 = float3(k, 0.039999999105930328369140625, 0.4199999868869781494140625);
        }
        else
        {
            _462 = float3(1.0, 0.0199999995529651641845703125, 0.1500000059604644775390625);
        }
        float3 z = _462;
        float y = y0;
        float _502;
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
                _502 = _321.mJ.x;
            }
            else
            {
                _502 = _321.mJ.y;
            }
            float2 m = lipShift(param, param_1, param_2, param_3, param_4, param_5) * _502;
            y = fast::max(y - (((y + m.x) - y0) / (1.0 + m.y)), 0.0);
        }
        float _528;
        if (low)
        {
            _528 = seam + y;
        }
        else
        {
            _528 = seam - y;
        }
        q.y = _528;
        p = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    return p;
}

static inline __attribute__((always_inline))
float2 toUv(thread const float2& p, constant Numbers& _321)
{
    return float2(p.x / _321.size.x, 1.0 - (p.y / _321.size.y));
}

static inline __attribute__((always_inline))
float3 camera(thread const float2& q, constant Numbers& _321, texture2d<float> cam, sampler camSmplr)
{
    float2 param = q;
    return cam.sample(camSmplr, toUv(param, _321)).xyz;
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 around(thread const int& i, thread const float2& p, thread const float& S, constant Numbers& _321, texture2d<float> lightT, sampler lightTSmplr)
{
    float4 s = float4(0.0);
    for (int j = 0; j < 5; j++)
    {
        float2 d = (p - _321.eT[(i * 5) + j].xy) / float2(S);
        float w = 1.0 / (dot(d, d) + 0.0030000000260770320892333984375);
        w *= w;
        s += (float4(lightT.read(uint2(int2((4 + (i * 5)) + j, _321.slot)), 0).xyz, 1.0) * w);
    }
    return s.xyz / float3(s.w);
}

static inline __attribute__((always_inline))
float3 env2(thread const float2& p, thread const float& l, constant Numbers& _321, texture2d<float> env, sampler envSmplr)
{
    float2 param = p;
    float3 param_1 = env.sample(envSmplr, toUv(param, _321), level(l)).xyz;
    return lin(param_1);
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 blush(thread float3& c, thread const float2& f, thread const float2& lf, constant Numbers& _321, thread float4& key, thread float3& skin, texture2d<float> noiseT, sampler noiseTSmplr)
{
    bool _3142 = (_321.fN.w + _321.fN.z) <= 0.001000000047497451305389404296875;
    bool _3150;
    if (!_3142)
    {
        _3150 = dot(f, f) > 0.60000002384185791015625;
    }
    else
    {
        _3150 = _3142;
    }
    if (_3150)
    {
        return c;
    }
    float _3166;
    for (int j = 0; j < 2; j++)
    {
        if (j == 0)
        {
            _3166 = _321.fS[1u];
        }
        else
        {
            _3166 = _321.fS[2u];
        }
        float k = _3166;
        float sd = (j == 0) ? (-1.0) : 1.0;
        float4 w = _321.fW[j];
        float h = (f.y - w.y) / fast::max(w.w - w.y, 0.0199999995529651641845703125);
        float x = ((f.x - mix(w.x, w.z, h)) - ((sd * 0.0199999995529651641845703125) * sin(fast::clamp(h, 0.0, 1.0) * 3.1415998935699462890625))) * sd;
        float in1 = smoothstep(-0.0500000007450580596923828125, 0.300000011920928955078125, h) * (1.0 - smoothstep(0.75, 1.25, h));
        c *= mix(float3(1.0), float3(0.519999980926513671875, 0.36000001430511474609375, 0.310000002384185791015625), float3(((k * in1) * 0.62000000476837158203125) * exp(((-x) * x) / ((x < 0.0) ? 3.9999998989515006542205810546875e-05 : 0.0001599999959580600261688232421875))));
        float param = (x - 0.02999999932944774627685546875) / 0.0199999995529651641845703125;
        c *= (1.0 + (((k * in1) * 0.20000000298023223876953125) * exp(-sq(param))));
    }
    float a = 0.0;
    for (int j_1 = 0; j_1 < 2; j_1++)
    {
        float2 d = (f - _321.fC[j_1].xy) / _321.fC[j_1].zw;
        a += exp(-dot(d, d));
    }
    float2 dn = (f - _321.fN.xy) / float2(0.0579999983310699462890625, 0.0599999986588954925537109375);
    float2 db = ((f - _321.fN.xy) + float2(0.0, 0.07500000298023223876953125)) / float2(0.12999999523162841796875, 0.0500000007450580596923828125);
    float no = exp((-dot(dn, dn)) * dot(dn, dn));
    float bridge = exp(-dot(db, db));
    float tip = exp((-dot(dn, dn)) * 1.60000002384185791015625);
    float blot = 0.7200000286102294921875 + (0.560000002384185791015625 * noiseT.sample(noiseTSmplr, ((f * 2.599999904632568359375) + float2(_321.fk.z)), level(0.0)).x);
    float v = fast::clamp(((fast::max(a, 0.550000011920928955078125 * bridge) * _321.fN.w) * blot) + ((no * _321.fN.z) * (1.0 - (0.5 * a))), 0.0, 1.0);
    float3 param_1 = c;
    float3 param_2 = skin;
    float l = lum(param_1) / fast::max(lum(param_2), 0.0040000001899898052215576171875);
    c *= mix(float3(1.0), float3(1.10000002384185791015625, 0.5, 0.439999997615814208984375), float3(v));
    c += (((skin * float3(0.119999997317790985107421875, 0.00999999977648258209228515625, 0.008000000379979610443115234375)) * v) * fast::min(l, 0.800000011920928955078125));
    float2 dt = (((f - _321.fN.xy) - (lf * float2(0.02999999932944774627685546875, 0.0199999995529651641845703125))) + float2(0.0, 0.0040000001899898052215576171875)) / float2(0.0170000009238719940185546875, 0.01200000010430812835693359375);
    c += (((key.xyz * _321.fS[0u]) * fast::min(l, 1.0)) * (((0.23999999463558197021484375 * exp(-dot(dt, dt))) + (0.04500000178813934326171875 * tip)) + (0.02999999932944774627685546875 * a)));
    return c;
}

static inline __attribute__((always_inline))
float3 throatAt(thread const float2& p, thread const float2& m, constant Numbers& _321, texture2d<float> env, sampler envSmplr, thread float4& key, thread float3& skin)
{
    float deep = m.y / fast::max(m.x, 0.0500000007450580596923828125);
    float2 param = p;
    float3 param_1 = env.sample(envSmplr, toUv(param, _321), level(5.0)).xyz;
    float3 en = lin(param_1);
    float3 t = mix((en * float3(0.1599999964237213134765625, 0.0350000001490116119384765625, 0.02999999932944774627685546875)) + (key.xyz * float3(0.0500000007450580596923828125, 0.0089999996125698089599609375, 0.008000000379979610443115234375)), float3(0.006000000052154064178466796875, 0.00200000009499490261077880859375, 0.00200000009499490261077880859375), float3(smoothstep(0.0, 0.62000000476837158203125, deep)));
    float2 param_2 = _321.mO.xy;
    float3 param_3 = env.sample(envSmplr, toUv(param_2, _321), level(3.0)).xyz;
    float3 param_4 = lin(param_3);
    float3 param_5 = skin;
    return t * fast::clamp((lum(param_4) / fast::max(lum(param_5), 0.00999999977648258209228515625)) * 1.5, 0.25, 1.0);
}

static inline __attribute__((always_inline))
float2 curve(thread const float& u, constant Numbers& _321)
{
    float k = fast::clamp(u, 0.0, 0.99989998340606689453125) * 16.0;
    int i = int(k);
    float t = k - float(i);
    float2 a = _321.fm[max((i - 1), 0)].xy;
    float2 b = _321.fm[i].xy;
    float2 c = _321.fm[i + 1].xy;
    float2 d = _321.fm[min((i + 2), 16)].xy;
    return ((((b * 2.0) + ((c - a) * t)) + ((((((a * 2.0) - (b * 5.0)) + (c * 4.0)) - d) * t) * t)) + (((((((b * 3.0) - a) - (c * 3.0)) + d) * t) * t) * t)) * 0.5;
}

static inline __attribute__((always_inline))
float foamBody(thread const float2& f, thread const float& fine, constant Numbers& _321, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float u = (f.x - _321.fx.x) * _321.fx.y;
    float s = (u * 2.0) - 1.0;
    float param = u;
    float2 k = curve(param, _321);
    float v = (((k.x - f.y) / fast::max(k.y, 0.0040000001899898052215576171875)) * 2.0) - 1.0;
    float big = noiseT.sample(noiseTSmplr, ((f * 3.099999904632568359375) + float2(_321.fk.z)), level(0.0)).x;
    float mid = 0.5;
    mid = noiseT.sample(noiseTSmplr, ((f * 7.30000019073486328125) + float2(_321.fk.z * 3.0)), level(0.5)).y;
    float gone = _321.fk.y * (0.550000011920928955078125 + (1.5 * noiseT.sample(noiseTSmplr, ((f * 2.2000000476837158203125) + float2(_321.fk.z * 7.0)), level(0.0)).z));
    return ((((((1.0 - (v * v)) - (powr(abs(s), 7.0) * 1.2000000476837158203125)) + ((big - 0.5) * 0.4000000059604644775390625)) + ((mid - 0.5) * 0.12999999523162841796875)) + fine) - ((1.0 - _321.fk.x) * (1.2999999523162841796875 + (1.60000002384185791015625 * abs(s))))) - gone;
}

static inline __attribute__((always_inline))
float3 shoulder(thread const float3& c)
{
    return mix(c, float3(0.62000000476837158203125) + ((float3(1.0) - exp((-(c - float3(0.62000000476837158203125))) / float3(0.37999999523162841796875))) * 0.37999999523162841796875), step(float3(0.62000000476837158203125), c));
}

static inline __attribute__((always_inline))
float3 foam(thread float3& c, thread const float2& f, thread const float2& lf, constant Numbers& _321, thread float3& skin, thread float2& side, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> bub, sampler bubSmplr)
{
    float u = (f.x - _321.fx.x) * _321.fx.y;
    bool _2693 = _321.fk.x <= 0.001000000047497451305389404296875;
    bool _2701;
    if (!_2693)
    {
        _2701 = _321.fk.y >= 1.89999997615814208984375;
    }
    else
    {
        _2701 = _2693;
    }
    if ((_2701 || (u < (-0.07999999821186065673828125))) || (u > 1.08000004291534423828125))
    {
        return c;
    }
    float param = u;
    float2 k = curve(param, _321);
    if (abs((f.y - k.x) + (k.y * 0.5)) > ((k.y * 0.5) + 0.04500000178813934326171875))
    {
        return c;
    }
    float lod = (log2(fast::max(512.0 / (0.1500000059604644775390625 * _321.mO.z), 1.0)) + _321.fx.w) - 0.4000000059604644775390625;
    float2 q1 = (f / float2(0.1500000059604644775390625)) + float2(_321.fk.z, 0.0);
    float2 q2 = (f.yx / float2(0.104999996721744537353515625)) + float2(0.300000011920928955078125, _321.fk.z);
    float4 b1 = bub.sample(bubSmplr, q1, level(lod));
    float4 b2 = float4(0.5, 0.5, 0.4199999868869781494140625, 1.0);
    b2 = bub.sample(bubSmplr, q2, level(lod + 0.5));
    float2 param_1 = f;
    float param_2 = 0.0;
    float E0 = foamBody(param_1, param_2, _321, noiseT, noiseTSmplr);
    float fine = (((b1.z - 0.4199999868869781494140625) * 0.12999999523162841796875) + ((b2.z - 0.4199999868869781494140625) * 0.070000000298023223876953125)) * (1.0 + (1.2000000476837158203125 * exp(((-E0) * E0) * 9.0)));
    float E = E0 + fine;
    float e = 0.006000000052154064178466796875;
    float H = k.y * 0.62000000476837158203125;
    float A = smoothstep(-0.0199999995529651641845703125, 0.0900000035762786865234375, E);
    float3 lit = (skin / float3(0.5, 0.3350000083446502685546875, 0.2599999904632568359375)) * mix(side.x, side.y, smoothstep(-0.119999997317790985107421875, 0.119999997317790985107421875, f.x));
    float3 param_3 = lit;
    float unit = lum(param_3);
    lit = mix(float3(unit) * float3(1.03999996185302734375, 1.0, 0.920000016689300537109375), lit, float3(0.1599999964237213134765625)) * 2.0799999237060546875;
    float3 L = fast::normalize(float3(lf, 0.7799999713897705078125));
    float3 hv = fast::normalize(L + float3(0.0, 0.0, 1.0));
    float2 param_4 = f + (lf * 0.01600000075995922088623046875);
    float param_5 = 0.0;
    float sh = foamBody(param_4, param_5, _321, noiseT, noiseTSmplr);
    c *= mix(float3(1.0), float3(0.519999980926513671875, 0.36000001430511474609375, 0.300000011920928955078125), float3((smoothstep(-0.60000002384185791015625, 0.300000011920928955078125, sh) * (1.0 - A)) * 0.75));
    float film = (smoothstep(-0.550000011920928955078125, -0.0199999995529651641845703125, E0) * (1.0 - A)) * _321.fx.z;
    c = mix(c, c * float3(1.059999942779541015625, 0.939999997615814208984375, 0.7400000095367431640625), float3(film * 0.699999988079071044921875));
    float one = smoothstep(0.62000000476837158203125, 0.7200000286102294921875, b1.z) * film;
    c = mix(c, (c * 1.12000000476837158203125) + (lit * (0.0500000007450580596923828125 + (0.1599999964237213134765625 * (1.0 - b1.w)))), float3(one));
    c += (((lit * one) * 1.10000002384185791015625) * powr(fast::max(dot(fast::normalize(float3(((b1.xy * 2.0) - float2(1.0)) * 0.949999988079071044921875, 0.60000002384185791015625)), hv), 0.0), 26.0));
    if (A > 0.00200000009499490261077880859375)
    {
        float2 param_6 = f + float2(e, 0.0);
        float param_7 = 0.0;
        float2 param_8 = f + float2(0.0, e);
        float param_9 = 0.0;
        float2 g = (float2(sqrt(fast::max(foamBody(param_6, param_7, _321, noiseT, noiseTSmplr), 0.0) + 0.100000001490116119384765625) - sqrt(fast::max(E0, 0.0) + 0.100000001490116119384765625), sqrt(fast::max(foamBody(param_8, param_9, _321, noiseT, noiseTSmplr), 0.0) + 0.100000001490116119384765625) - sqrt(fast::max(E0, 0.0) + 0.100000001490116119384765625)) * H) / float2(e);
        float2 mic = (((b1.xy * 2.0) - float2(1.0)) * 0.2599999904632568359375) + (((b2.xy * 2.0) - float2(1.0)) * 0.1500000059604644775390625);
        float3 n0 = fast::normalize(float3((-g) * 0.949999988079071044921875, 1.0));
        float3 n1 = fast::normalize(float3(((-g) * 0.949999988079071044921875) + mic, 1.0));
        float body = smoothstep(0.0, 0.800000011920928955078125, E);
        float d0 = fast::clamp((dot(n0, L) + 0.75) / 1.75, 0.0, 1.0);
        float d1 = fast::clamp((dot(n1, L) + 0.550000011920928955078125) / 1.5499999523162841796875, 0.0, 1.0);
        float d = mix(d0, d1, 0.5);
        d = mix(0.300000011920928955078125, 1.0, d * mix(1.0, d, 0.449999988079071044921875));
        float hole = ((1.0 - b1.w) * 0.4199999868869781494140625) + ((1.0 - b2.w) * 0.1599999964237213134765625);
        float3 col = (mix(float3(0.959999978542327880859375, 0.839999973773956298828125, 0.63999998569488525390625), float3(1.0, 0.98500001430511474609375, 0.939999997615814208984375), float3(body)) * lit) * ((d * 0.980000019073486328125) + 0.119999997317790985107421875);
        col *= mix(float3(1.0), float3(0.819999992847442626953125, 0.680000007152557373046875, 0.4799999892711639404296875), float3(hole));
        col += (lit * (((0.949999988079071044921875 * powr(fast::max(dot(fast::normalize(float3((((b1.xy * 2.0) - float2(1.0)) * 0.949999988079071044921875) - (g * 0.300000011920928955078125), 0.62000000476837158203125)), hv), 0.0), 30.0)) * smoothstep(0.300000011920928955078125, 0.60000002384185791015625, b1.z)) + ((0.3499999940395355224609375 * powr(fast::max(dot(fast::normalize(float3((((b2.xy * 2.0) - float2(1.0)) * 0.949999988079071044921875) - (g * 0.300000011920928955078125), 0.62000000476837158203125)), hv), 0.0), 30.0)) * b2.z)));
        float3 param_10 = col;
        c = mix(c, shoulder(param_10), float3(A * mix(0.62000000476837158203125, 1.0, smoothstep(0.0, 0.4000000059604644775390625, E))));
    }
    return c;
}

static inline __attribute__((always_inline))
float3 lidEdge(thread float3& c, thread const Lids& s, thread const int& i, thread const float2& l, thread const float& T, thread float3& rim, thread const float3& shine, thread const float3& ls, thread const float& inner, constant Numbers& _321, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float4 q = _321.eD[i];
    float4 lid = _321.eL[i];
    float eb = (-s.e) / T;
    float open = smoothstep(0.0, 0.0500000007450580596923828125, s.gap);
    float _1620;
    if (l.y < 0.0)
    {
        _1620 = q.y;
    }
    else
    {
        _1620 = q.z;
    }
    float qv = _1620;
    float G1 = fast::min(q.w, 1.0);
    bool _1635 = eb < 1.7999999523162841796875;
    bool _1641;
    if (_1635)
    {
        _1641 = lid.w > 0.5;
    }
    else
    {
        _1641 = _1635;
    }
    if (_1641)
    {
        float2 od = fast::normalize(mix(l / float2(q.x * q.x, qv * qv), float2(l.x * 2.0, -0.100000001490116119384765625), float2(s.top * step(0.300000011920928955078125, lid.x))) + float2(9.9999997473787516355514526367188e-06));
        float3 nr = fast::normalize(float3(od * ((fast::clamp(eb, 0.0, 1.2000000476837158203125) * 1.60000002384185791015625) - 1.0499999523162841796875), 0.699999988079071044921875));
        float wet = noiseT.sample(noiseTSmplr, float2(l.x * 2.599999904632568359375, (l.y * 2.599999904632568359375) + _321.eP[i].y), level(1.0)).z;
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
float3 ball(thread const int& i, thread const float3& n, thread const float& vis, thread const float& dr, constant Numbers& _321, thread float4& key, thread float3& skin, texture2d<float> room, sampler roomSmplr, thread float2& side, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> irisT, sampler irisTSmplr)
{
    float4 G = _321.eG[i];
    float4 B = _321.eP[i];
    float _715;
    if (i == 0)
    {
        _715 = side.x;
    }
    else
    {
        _715 = side.y;
    }
    float3 K = key.xyz * _715;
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
    bool _995 = q < 1.5;
    bool _1001;
    if (_995)
    {
        _1001 = d.z > 0.0;
    }
    else
    {
        _1001 = _995;
    }
    if (_1001)
    {
        float3 rf = refract(-vo, no, 0.745999991893768310546875);
        float3 p = d * (1.0 + (0.070000000298023223876953125 * cor));
        float t = ((ci - 0.0500000007450580596923828125) - p.z) / fast::min(rf.z, -0.119999997317790985107421875);
        float2 h = (p + (rf * t)).xy / float2(si);
        float ro = length(h);
        float f = precise::atan2(h.y, h.x + 9.9999997473787516355514526367188e-06) * 0.15915493667125701904296875;
        float pu = B.x;
        float so = 0.02999999932944774627685546875 + (B.w * 0.100000001490116119384765625);
        int e = (_321.slot * 2) + i;
        int e2 = ((_321.slot * 2) + 1) - i;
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
float3 wetBall(thread const float3& c, thread const Lids& s, thread const int& i, thread const float2& l, thread const float& px, constant Numbers& _321, thread float4& key, thread float3& skin, texture2d<float> room, sampler roomSmplr, thread float2& side, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> irisT, sampler irisTSmplr)
{
    float4 q = _321.eD[i];
    float2 a = _321.eC[i].zw;
    float2 b = float2(-a.y, a.x);
    float A = (_321.eL[i].w * smoothstep(-px, px, s.e * _321.mO.z)) * smoothstep(0.0, (0.0199999995529651641845703125 * q.x) + 9.9999997473787516355514526367188e-05, s.vl - s.vu);
    if (A <= 0.00200000009499490261077880859375)
    {
        return c;
    }
    float2 p = l / float2(q.x * 1.05499994754791259765625);
    p *= fast::min(1.0, 0.98500001430511474609375 / sqrt(fast::max(dot(p, p), 9.9999997473787516355514526367188e-05)));
    float3 n = float3(p, sqrt(fast::max(1.0 - dot(p, p), 0.0199999995529651641845703125)));
    n = float3((a * n.x) + (b * n.y), n.z);
    n = fast::normalize(n + float3(_321.eM[i].zw * (noiseT.sample(noiseTSmplr, ((l * 2.2000000476837158203125) + float2(_321.eP[i].y)), level(2.0)).xy - float2(0.5)), 0.0));
    float vis = (((1.0 - (0.699999988079071044921875 * exp((-fast::max(s.eu, 0.0)) / 0.0199999995529651641845703125))) - (0.2599999904632568359375 * exp((-fast::max(s.eu, 0.0)) / 0.07500000298023223876953125))) * (1.0 - (0.449999988079071044921875 * exp((-fast::max(s.el, 0.0)) / 0.01200000010430812835693359375)))) * (1.0 - (0.300000011920928955078125 * exp((-fast::max(s.ee, 0.0)) / 0.0199999995529651641845703125)));
    float dr = (smoothstep(0.0, 0.0280000008642673492431640625, s.eu) * smoothstep(-0.00200000009499490261077880859375, 0.00999999977648258209228515625, s.el)) * 0.85000002384185791015625;
    int param = i;
    float3 param_1 = n;
    float param_2 = fast::max(vis, 0.02999999932944774627685546875);
    float param_3 = dr;
    float3 w = ball(param, param_1, param_2, param_3, _321, key, skin, room, roomSmplr, side, sun, amb, noiseT, noiseTSmplr, irisT, irisTSmplr) * mix(0.62000000476837158203125, 1.0, smoothstep(0.100000001490116119384765625, 0.7200000286102294921875, n.z));
    w *= mix(0.550000011920928955078125, 1.0, smoothstep(0.0, 0.00999999977648258209228515625, s.e));
    float param_4 = (s.el - 0.0035000001080334186553955078125) / 0.0024000001139938831329345703125;
    float param_5 = 0.949999988079071044921875;
    float param_6 = 0.550000011920928955078125;
    float param_7 = abs(s.x1);
    float tear = exp(-sq(param_4)) * stepDown(param_5, param_6, param_7);
    float3 param_8 = fast::normalize(float3((-0.20000000298023223876953125) * s.x1, 0.3499999940395355224609375, 0.89999997615814208984375));
    float param_9 = 1.5;
    w += (((mirror(param_8, param_9, room, roomSmplr) * 0.20000000298023223876953125) + ((key.xyz * 0.300000011920928955078125) * smoothstep(0.3499999940395355224609375, 0.75, noiseT.sample(noiseTSmplr, float2((l.x * 3.0) + (_321.eM[i].z * 0.4000000059604644775390625), _321.eP[i].y), level(1.0)).z))) * tear);
    float3 param_10 = fast::max(w, float3(0.0));
    return mix(c, shoulder(param_10), float3(A));
}

static inline __attribute__((always_inline))
float h1(thread const float& n)
{
    return fract(sin(n * 12.98980045318603515625) * 43758.546875);
}

static inline __attribute__((always_inline))
float lashes(thread const Lids& s, thread const int& i, thread const float& T, thread const float& px, constant Numbers& _321)
{
    float4 q = _321.eD[i];
    float G1 = fast::min(q.w, 1.0);
    float kd = 1.0 - (2.099999904632568359375 * _321.eL[i].x);
    float hh = (-(s.eu + ((T * 0.89999997615814208984375) * step(0.0, kd)))) / (sign(kd) * fast::max(abs(kd), 0.119999997317790985107421875));
    float LL = (0.046999998390674591064453125 * G1) * (0.119999997317790985107421875 + (0.87999999523162841796875 * s.w));
    float al = 0.0;
    bool _2136 = ((G1 <= 0.0500000007450580596923828125) || (hh <= 0.0)) || (hh >= LL);
    bool _2144;
    if (!_2136)
    {
        _2144 = abs(s.x) >= 1.0;
    }
    else
    {
        _2144 = _2136;
    }
    if (_2144)
    {
        return 0.0;
    }
    float sa = asin(s.x1);
    float n0 = floor((sa * 13.0) + 0.5);
    float h = hh / LL;
    for (int j = -1; j <= 1; j++)
    {
        float id = n0 + float(j);
        float param = id + (_321.eP[i].y * 31.0);
        float rn = h1(param);
        float param_1 = (id * 1.7000000476837158203125) + 3.0;
        float th = h / (0.449999988079071044921875 + (0.550000011920928955078125 * h1(param_1)));
        if (th < 1.0)
        {
            float cx = ((id + ((rn - 0.5) * 0.89999997615814208984375)) / 13.0) + ((((sa * 0.100000001490116119384765625) + ((rn - 0.5) * 0.119999997317790985107421875)) * th) * th);
            float dx = (abs(sa - cx) * q.x) * fast::max(s.w, 0.3499999940395355224609375);
            float hw = 0.00209999992512166500091552734375 * (1.0 - (th * 0.89999997615814208984375));
            float aa = 0.0007999999797903001308441162109375 + ((px * 0.699999988079071044921875) / _321.mO.z);
            al = fast::max(al, (1.0 - smoothstep(hw - aa, hw + aa, dx)) * (1.0 - smoothstep(0.75, 1.0, th)));
        }
    }
    return (al * 0.85000002384185791015625) * smoothstep(0.100000001490116119384765625, 0.5, s.w);
}

static inline __attribute__((always_inline))
float ownAt(thread const float2& p, thread const float& own, constant Numbers& _321)
{
    float a = 1.0;
    for (int j = 0; j < 3; j++)
    {
        if (_321.other[j].w > 0.0)
        {
            a *= mix(1.0, smoothstep(0.0, 0.100000001490116119384765625, (length(p - _321.other[j].xy) / fast::max(_321.other[j].z, 1.0)) - own), _321.other[j].w);
        }
    }
    return a;
}

fragment faceFragment_out faceFragment(faceFragment_in in [[stage_in]], constant Numbers& _321 [[buffer(0)]], texture2d<float> env [[texture(0)]], texture2d<float> room [[texture(1)]], texture2d<float> irisT [[texture(2)]], texture2d<float> noiseT [[texture(3)]], texture2d<float> lightT [[texture(4)]], texture2d<float> bub [[texture(5)]], texture2d<float> cam [[texture(6)]], texture2d<float> mask [[texture(7)]], sampler envSmplr [[sampler(0)]], sampler roomSmplr [[sampler(1)]], sampler irisTSmplr [[sampler(2)]], sampler noiseTSmplr [[sampler(3)]], sampler lightTSmplr [[sampler(4)]], sampler bubSmplr [[sampler(5)]], sampler camSmplr [[sampler(6)]], sampler maskSmplr [[sampler(7)]])
{
    faceFragment_out out = {};
    float S = _321.mO.z;
    float2 ex = _321.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 P1 = in.W;
    float2 c0 = _321.eC[0].xy;
    float2 c1 = _321.eC[1].xy;
    float2 cc = c1 - c0;
    int i = (dot(P1 - ((c0 + c1) * 0.5), cc) < 0.0) ? 0 : 1;
    float inner = (i == 0) ? 1.0 : (-1.0);
    float4 C = _321.eC[i];
    float4 s = _321.eS[i];
    float4 q = _321.eD[i];
    float4 lid = _321.eL[i];
    float2 a = C.zw;
    float2 b = float2(-a.y, a.x);
    float2 d = (P1 - C.xy) / float2(S);
    float2 l = float2(dot(d, a), dot(d, b));
    float r = fast::max(length(l), 9.9999997473787516355514526367188e-05);
    float g = q.w;
    float G1 = fast::min(g, 1.0);
    float2 dir = l / float2(r);
    bool close = r < 0.5;
    float T = 0.00150000001303851604461669921875;
    float3 rg = float3(0.0);
    Lids k = Lids{ 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0 };
    if (close)
    {
        T += ((0.009499999694526195526123046875 + (0.00850000046193599700927734375 * mix(0.5, noiseT.sample(noiseTSmplr, ((dir * 0.23000000417232513427734375) + float2(_321.eP[i].y)), level(1.0)).x, smoothstep(0.0199999995529651641845703125, 0.070000000298023223876953125, r)))) * g);
        float2 param = dir;
        float4 param_1 = q;
        float4 param_2 = s;
        float param_3 = lid.x;
        float param_4 = inner;
        float3 _3604 = border(param, param_1, param_2, param_3, param_4);
        rg = _3604;
        int param_5 = i;
        float2 param_6 = l;
        float param_7 = rg.x;
        float param_8 = 0.60000002384185791015625;
        k = lidsAt(param_5, param_6, param_7, param_8, _321);
    }
    float px = 0.75 + dot(abs(float2(dot(_321.eM[i].xy, a), dot(_321.eM[i].xy, b)) * dir), float2(1.0));
    float Rt = rg.x;
    float Rs = rg.y;
    float Bd = rg.z;
    float Ro = Rt + T;
    float up = smoothstep(0.0, 0.60000002384185791015625, -dir.y);
    float out0 = fast::max(r - Rt, 0.0);
    float mid = smoothstep(0.0, 0.04500000178813934326171875, abs(dot(P1 - ((c0 + c1) * 0.5), cc)) / (length(cc) * S));
    float w = k.w;
    float2 src = l;
    float patch0 = 0.0;
    float fr = 1.0;
    if (!close)
    {
    }
    else
    {
        if (r > Rt)
        {
            float t = fast::clamp((r - Ro) / (Bd - Ro), 0.0, 1.0);
            float H = Bd - Ro;
            float m0 = mix(1.0, 0.62000000476837158203125, G1);
            float t2 = t * t;
            float t3 = t2 * t;
            float _3718;
            if (r >= Bd)
            {
                _3718 = r;
            }
            else
            {
                _3718 = ((((((2.0 * t3) - (3.0 * t2)) + 1.0) * Rs) + ((((t3 - (2.0 * t2)) + t) * H) * m0)) + ((((-2.0) * t3) + (3.0 * t2)) * Bd)) + ((t3 - t2) * H);
            }
            src = dir * _3718;
            float _3765;
            if (lid.z < 0.0)
            {
                _3765 = (1.25 * smoothstep(-0.12999999523162841796875, 0.100000001490116119384765625, l.x * inner)) - (0.300000011920928955078125 * smoothstep(0.0, 0.14000000059604644775390625, (-l.x) * inner));
            }
            else
            {
                _3765 = 1.0;
            }
            float param_9 = ((l.y + q.y) + 0.104999996721744537353515625) / ((lid.z < 0.0) ? 0.07500000298023223876953125 : 0.054999999701976776123046875);
            float param_10 = l.x / 0.17000000178813934326171875;
            src.y += ((((((lid.z * 0.039999999105930328369140625) * _3765) * exp((-sq(param_9)) - sq(param_10))) * step(l.y, 0.0)) * smoothstep(0.0199999995529651641845703125, 0.0900000035762786865234375, r - Rt)) * mid);
        }
        else
        {
            bool _3829 = k.e < 0.0;
            bool _3836;
            if (!_3829)
            {
                _3836 = lid.w < 0.5;
            }
            else
            {
                _3836 = _3829;
            }
            if (_3836)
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
                    float3 _3900 = border(param_11, param_12, param_13, param_14, param_15);
                    src = mix(float2((k.x1 * s.x) * 0.939999997615814208984375, (-(s.y + 0.01400000043213367462158203125)) * w), dc * _3900.y, float2(z));
                    fr = 1.0 - z;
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
                        float3 _3968 = border(param_16, param_17, param_18, param_19, param_20);
                        src = mix(float2((k.x1 * s.x) * 0.939999997615814208984375, (s.z + 0.00999999977648258209228515625) * w), dc_1 * _3968.y, float2(z_1));
                        patch0 = 1.0;
                    }
                }
            }
        }
    }
    float2 Q1 = C.xy + (((a * src.x) + (b * src.y)) * S);
    float2 param_21 = Q1;
    float2 _3992 = jawWarp(param_21, _321);
    float2 Q = _3992;
    float3 _4000;
    if (fast::clamp(length(fwidth(Q)), 0.0, 8.0) > 2.599999904632568359375)
    {
        float2 param_22 = Q;
        float2 param_23 = Q + (dfdx(Q) * 0.3300000131130218505859375);
        float2 param_24 = Q - (dfdx(Q) * 0.3300000131130218505859375);
        float2 param_25 = Q + (dfdy(Q) * 0.3300000131130218505859375);
        float2 param_26 = Q - (dfdy(Q) * 0.3300000131130218505859375);
        float3 param_27 = (((((camera(param_22, _321, cam, camSmplr) * 2.0) + camera(param_23, _321, cam, camSmplr)) + camera(param_24, _321, cam, camSmplr)) + camera(param_25, _321, cam, camSmplr)) + camera(param_26, _321, cam, camSmplr)) / float3(6.0);
        _4000 = lin(param_27);
    }
    else
    {
        float2 param_28 = Q;
        float3 param_29 = camera(param_28, _321, cam, camSmplr);
        _4000 = lin(param_29);
    }
    float3 c = _4000;
    float3 K = in.key.xyz;
    float3 ls = float3(dot(in.sun.xy, a), dot(in.sun.xy, b), in.sun.z);
    float3 tn = in.skin;
    bool _4070 = g > 0.001000000047497451305389404296875;
    bool _4077;
    if (!_4070)
    {
        _4077 = lid.x > 0.001000000047497451305389404296875;
    }
    else
    {
        _4077 = _4070;
    }
    bool drawn = _4077;
    float ls0 = length(src);
    bool _4093;
    if (drawn)
    {
        _4093 = ((patch0 > 0.5) || (out0 < 0.04500000178813934326171875)) || (ls0 < 0.2700000107288360595703125);
    }
    else
    {
        _4093 = drawn;
    }
    if (_4093)
    {
        int param_30 = i;
        float2 param_31 = P1;
        float param_32 = S;
        tn = around(param_30, param_31, param_32, _321, lightT, lightTSmplr);
        float pores = 1.0 + ((((noiseT.sample(noiseTSmplr, (l * 9.0), level(0.0)).x * 0.60000002384185791015625) + (noiseT.sample(noiseTSmplr, (l * 21.0), level(0.0)).y * 0.4000000059604644775390625)) - 0.5) * 0.1599999964237213134765625);
        if (patch0 > 0.5)
        {
            float2 param_33 = C.xy + (((((a * k.x1) * s.x) * 0.75) - (b * ((s.y * w) + 0.02999999932944774627685546875))) * S);
            float param_34 = 2.0;
            float3 fold = env2(param_33, param_34, _321, env, envSmplr);
            c = mix(c, fold * pores, float3((0.89999997615814208984375 * smoothstep(0.0500000007450580596923828125, 0.449999988079071044921875, lid.x)) * smoothstep(0.0, 0.550000011920928955078125, fr)));
            c = mix(c, tn * pores, float3(G1));
        }
        else
        {
            float2 param_35 = Q;
            float param_36 = log2(fast::max(((S / _321.size.x) * float(int2(env.get_width(), env.get_height()).x)) * 0.02999999932944774627685546875, 1.0));
            float3 far = env2(param_35, param_36, _321, env, envSmplr);
            float3 param_37 = far;
            float lf0 = lum(param_37) + 0.00200000009499490261077880859375;
            float nearEye = 1.0 - smoothstep(0.02999999932944774627685546875, 0.119999997317790985107421875, ls0 - Rs);
            float lm = mix(0.2800000011920928955078125, 0.0900000035762786865234375, nearEye);
            float edge = smoothstep(0.0, 0.04500000178813934326171875, out0);
            float3 param_38 = c;
            float dt = exp(lm * precise::tanh(fast::clamp(log((lum(param_38) + 0.00200000009499490261077880859375) / lf0) / lm, -8.0, 8.0))) * mix(1.0, pores, nearEye);
            float3 param_39 = tn;
            float3 param_40 = tn;
            float hair = (smoothstep(0.02999999932944774627685546875, 0.10999999940395355224609375, ls0 - Rs) * smoothstep(0.20000000298023223876953125, 0.449999988079071044921875, lf0 / lum(param_39))) * smoothstep(0.449999988079071044921875, 1.25, length((far / float3(lf0)) - (tn / float3(lum(param_40) + 0.00200000009499490261077880859375))));
            float even = (((1.0 - smoothstep(0.14000000059604644775390625, 0.2700000107288360595703125, ls0)) * mix(1.0, 1.0 - smoothstep(0.008000000379979610443115234375, 0.054999999701976776123046875, ls0 - Rs), up)) * mid) * (1.0 - hair);
            c = fast::min(c, mix(float3(9.0), (tn * 1.89999997615814208984375) + float3(0.008000000379979610443115234375), float3((G1 * (1.0 - edge)) * up)));
            c = mix(c, tn * mix(pores, dt, edge), float3((G1 * mix(1.0, 0.85000002384185791015625, edge)) * even));
        }
    }
    float2 fq = (Q - _321.mO.xy) / float2(S);
    float2 fv = (in.V - _321.mO.xy) / float2(S);
    float2 lf = float2(dot(in.sun.xy, ex), dot(in.sun.xy, ey));
    fq = float2(dot(fq, ex), dot(fq, ey));
    fv = float2(dot(fv, ex), dot(fv, ey) - _321.mK.w);
    c *= fast::clamp(1.0 + (dot(in.swell.xy, lf) * 1.25), 0.550000011920928955078125, 1.60000002384185791015625);
    float3 param_41 = c;
    float2 param_42 = fq;
    float2 param_43 = lf;
    float3 _4363 = blush(param_41, param_42, param_43, _321, in.key, in.skin, noiseT, noiseTSmplr);
    c = _4363;
    float2 param_44 = Q1;
    float2 m = mask.sample(maskSmplr, toUv(param_44, _321)).xy;
    if (m.x > 0.0)
    {
        float2 param_45 = Q1;
        float2 param_46 = m;
        c = mix(c, throatAt(param_45, param_46, _321, env, envSmplr, in.key, in.skin), float3(m.x));
    }
    float3 param_47 = c;
    float2 param_48 = mix(fq, fv, float2(_321.mK.z));
    float2 param_49 = lf;
    float3 _4398 = foam(param_47, param_48, param_49, _321, in.skin, in.side, noiseT, noiseTSmplr, bub, bubSmplr);
    c = _4398;
    bool _4409;
    if (drawn)
    {
        _4409 = r < fast::max(Bd, Rt + 0.2199999988079071044921875);
    }
    else
    {
        _4409 = drawn;
    }
    if (_4409)
    {
        float3 _4415;
        if (patch0 > 0.5)
        {
            float _4424;
            if (l.y < 0.0)
            {
                _4424 = q.y;
            }
            else
            {
                _4424 = q.z;
            }
            _4415 = fast::normalize(float3(l / (float2(q.x, _4424) * 1.10000002384185791015625), 0.550000011920928955078125));
        }
        else
        {
            _4415 = fast::normalize(float3((((dir * 1.5) * exp(-powr(out0 / 0.0500000007450580596923828125, 1.60000002384185791015625))) * (1.0 - smoothstep(0.449999988079071044921875, 1.0, (r - Ro) / (Bd - Ro)))) * mid, 1.0));
        }
        float3 nb = _4415;
        float lit = (fast::max(dot(nb, ls), 0.0) + 0.2199999988079071044921875) / (ls.z + 0.2199999988079071044921875);
        if (patch0 > 0.5)
        {
            lit = mix(1.0, powr(lit, 1.35000002384185791015625), mix(0.60000002384185791015625, 1.0, G1));
        }
        c *= mix(1.0, fast::clamp(lit, mix(0.62000000476837158203125, 0.800000011920928955078125, patch0), 1.35000002384185791015625), (((mix(0.4199999868869781494140625, 0.699999988079071044921875, patch0) * 1.0) * fast::max(G1, 0.550000011920928955078125 * patch0)) * mix(1.0, smoothstep(-0.004999999888241291046142578125, 0.04500000178813934326171875, k.ee), patch0)) * mix(1.0, smoothstep(0.0, 0.02999999932944774627685546875, out0), ((1.0 - patch0) * smoothstep(0.0, 0.25, lid.x)) * smoothstep(0.0, 0.300000011920928955078125, abs(dir.y))));
        float2 l2 = l + (ls.xy * float2(0.100000001490116119384765625, 0.12999999523162841796875));
        float _4537;
        if (l2.y < 0.0)
        {
            _4537 = q.y;
        }
        else
        {
            _4537 = q.z;
        }
        float e2 = (length(l2 / (float2(q.x, _4537) + float2(0.02999999932944774627685546875))) - 1.0) * Rt;
        c *= mix(float3(1.0), float3(0.60000002384185791015625, 0.4699999988079071044921875, 0.439999997615814208984375), float3(((((G1 * (1.0 - smoothstep(-0.0500000007450580596923828125, 0.07500000298023223876953125, e2))) * smoothstep(0.0, 0.0500000007450580596923828125, out0)) * 0.1599999964237213134765625) * (1.0 - patch0)) * mid));
        float hu = fast::max(k.vu + (q.y * w), 0.0);
        float hl = fast::max((q.z * w) - k.vl, 0.0);
        float _4595;
        if (patch0 <= 0.5)
        {
            _4595 = out0;
        }
        else
        {
            bool _4602 = l.y < 0.0;
            bool _4609;
            if (!_4602)
            {
                _4609 = k.eu < 0.0;
            }
            else
            {
                _4609 = _4602;
            }
            float _4610;
            if (_4609)
            {
                _4610 = fast::max(l.y + (q.y * w), 0.0);
            }
            else
            {
                _4610 = fast::max((q.z * w) - l.y, 0.0);
            }
            _4595 = _4610;
        }
        float dd = _4595;
        float hid = smoothstep(0.014999999664723873138427734375, 0.100000001490116119384765625, (k.eu < 0.0) ? hu : hl);
        c *= mix(float3(1.0), float3(0.4799999892711639404296875, 0.3499999940395355224609375, 0.319999992847442626953125), float3(((((fast::max(G1, 0.100000001490116119384765625 * lid.x) * hid) * ((k.eu < 0.0) ? 1.0 : 0.119999997317790985107421875)) * (1.0 - (0.449999988079071044921875 * smoothstep(0.75, 1.0, lid.x)))) * ((0.4199999868869781494140625 * exp((-dd) / 0.00650000013411045074462890625)) + (0.1599999964237213134765625 * exp((-dd) / 0.02999999932944774627685546875)))) * smoothstep(0.100000001490116119384765625, 0.75, w)));
        c += (((((K * tn) * 0.2199999988079071044921875) * G1) * patch0) * powr(fast::max(dot(nb, fast::normalize(ls + float3(0.0, 0.0, 1.0))), 0.0), 12.0));
        float3 param_50 = tn;
        float3 rim = mix(tn, float3(lum(param_50)) * float3(1.2999999523162841796875, 0.89999997615814208984375, 0.800000011920928955078125), float3(0.1500000059604644775390625)) * float3(1.059999942779541015625, 0.920000016689300537109375, 0.87999999523162841796875);
        float3 param_51 = tn;
        float3 param_52 = in.skin;
        float3 param_53 = c;
        Lids param_54 = k;
        int param_55 = i;
        float2 param_56 = l;
        float param_57 = T;
        float3 param_58 = rim;
        float3 param_59 = (K * 0.3400000035762786865234375) * fast::min(lum(param_51) / fast::max(lum(param_52), 0.0040000001899898052215576171875), 1.0);
        float3 param_60 = ls;
        float param_61 = inner;
        float3 _4740 = lidEdge(param_53, param_54, param_55, param_56, param_57, param_58, param_59, param_60, param_61, _321, noiseT, noiseTSmplr);
        c = _4740;
        float3 param_62 = c;
        Lids param_63 = k;
        int param_64 = i;
        float2 param_65 = l;
        float param_66 = px;
        c = wetBall(param_62, param_63, param_64, param_65, param_66, _321, in.key, in.skin, room, roomSmplr, in.side, in.sun, in.amb, noiseT, noiseTSmplr, irisT, irisTSmplr);
        Lids param_67 = k;
        int param_68 = i;
        float param_69 = T;
        float param_70 = px;
        c = mix(c, (tn * float3(0.100000001490116119384765625, 0.07500000298023223876953125, 0.070000000298023223876953125)) + float3(0.00200000009499490261077880859375), float3(lashes(param_67, param_68, param_69, param_70, _321) * smoothstep(0.100000001490116119384765625, 0.5, abs(1.0 - (2.099999904632568359375 * lid.x)))));
    }
    float3 _4784;
    if ((_321.show < 1.0) || (!drawn))
    {
        float2 param_71 = in.P;
        _4784 = camera(param_71, _321, cam, camSmplr);
    }
    else
    {
        _4784 = float3(0.0);
    }
    float3 plain = _4784;
    float moved = length(Q - in.P);
    float2 param_72 = in.P;
    float param_73 = length(in.P - _321.head.xy) / S;
    float a1 = ownAt(param_72, param_73, _321);
    out.o = float4(mix(plain, sqrt(fast::max(c, float3(0.0))), float3(_321.show)), a1);
    bool _4832 = (!drawn) && (moved < 0.0199999995529651641845703125);
    bool _4838;
    if (_4832)
    {
        _4838 = m.x <= 0.0;
    }
    else
    {
        _4838 = _4832;
    }
    if (_4838)
    {
        out.o.x = plain.x;
        out.o.y = plain.y;
        out.o.z = plain.z;
    }
    bool _4854 = (_321.show <= 0.0) || (a1 <= 0.0);
    bool _4868;
    if (!_4854)
    {
        _4868 = ((in.swell.z > 1.0499999523162841796875) && (r >= Bd)) && (moved < 0.0199999995529651641845703125);
    }
    else
    {
        _4868 = _4854;
    }
    if (_4868)
    {
        discard_fragment();
    }
    return out;
}
"""

    private val faceFragment = MetalStage(
        text = FACE_FRAGMENT,
        entry = "faceFragment",
        size = 944,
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
            "eT" to MetalNumbers(368, 2, count = 10, stride = 16),
            "fm" to MetalNumbers(528, 2, count = 17, stride = 16),
            "fx" to MetalNumbers(800, 4),
            "fk" to MetalNumbers(816, 3),
            "fN" to MetalNumbers(832, 4),
            "fC" to MetalNumbers(848, 4, count = 2, stride = 16),
            "fW" to MetalNumbers(880, 4, count = 2, stride = 16),
            "fS" to MetalNumbers(912, 3),
            "show" to MetalNumbers(924, 1),
            "head" to MetalNumbers(928, 4),
        ),
        textures = mapOf("env" to 0, "room" to 1, "irisT" to 2, "noiseT" to 3, "lightT" to 4, "bub" to 5, "cam" to 6, "mask" to 7),
        samplers = mapOf("env" to 0, "room" to 1, "irisT" to 2, "noiseT" to 3, "lightT" to 4, "bub" to 5, "cam" to 6, "mask" to 7),
    )

    private const val BUBBLES_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

// Implementation of the GLSL mod() function, which is slightly different than Metal fmod()
template<typename Tx, typename Ty>
inline Tx mod(Tx x, Ty y)
{
    return x - y * floor(x / y);
}

struct bubblesFragment_out
{
    float4 o [[color(0)]];
};

struct bubblesFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float3 h3(thread const float2& p, thread const float& s)
{
    float3 q = fract((float3(p.xyx) * float3(0.103100001811981201171875, 0.10300000011920928955078125, 0.097300000488758087158203125)) + float3(s));
    q += float3(dot(q, q.yxz + float3(33.3300018310546875)));
    return fract((q.xxy + q.yzz) * q.zyx);
}

static inline __attribute__((always_inline))
float4 layer(thread const float2& p, thread const float& n, thread const float& have, thread const float& s, thread const float& clear)
{
    float2 q = p * n;
    float2 c = floor(q);
    float4 best = float4(0.0);
    for (int y = -1; y <= 1; y++)
    {
        for (int x = -1; x <= 1; x++)
        {
            float2 id = c + float2(float(x), float(y));
            float2 param = mod(id, float2(n));
            float param_1 = s;
            float3 r = h3(param, param_1);
            if (r.z > have)
            {
                continue;
            }
            float R = 0.36000001430511474609375 + (0.319999992847442626953125 * fract(r.z * 37.700000762939453125));
            float2 d = ((q - id) - float2(0.5)) - ((r.xy - float2(0.5)) * 0.75);
            float z = (R * R) - dot(d, d);
            if (z > 0.0)
            {
                z = sqrt(z);
                if (z > best.z)
                {
                    float t = length(d) / R;
                    best = float4(d / float2(R), z, mix(1.0, mix(0.0, 1.0, smoothstep(0.550000011920928955078125, 0.920000016689300537109375, t)), clear));
                }
            }
        }
    }
    return best;
}

fragment bubblesFragment_out bubblesFragment(bubblesFragment_in in [[stage_in]])
{
    bubblesFragment_out out = {};
    float2 param = in.uv;
    float param_1 = 9.0;
    float param_2 = 0.20000000298023223876953125;
    float param_3 = 0.12999999523162841796875;
    float param_4 = 1.0;
    float4 a = layer(param, param_1, param_2, param_3, param_4);
    float2 param_5 = in.uv + float2(0.37000000476837158203125);
    float param_6 = 19.0;
    float param_7 = 0.4199999868869781494140625;
    float param_8 = 0.4699999988079071044921875;
    float param_9 = 0.75;
    float4 b = layer(param_5, param_6, param_7, param_8, param_9);
    float2 param_10 = in.uv + float2(0.709999978542327880859375);
    float param_11 = 37.0;
    float param_12 = 1.0;
    float param_13 = 0.810000002384185791015625;
    float param_14 = 0.2199999988079071044921875;
    float4 c = layer(param_10, param_11, param_12, param_13, param_14);
    float ha = (a.z / 9.0) * 2.2000000476837158203125;
    float hb = (b.z / 19.0) * 2.099999904632568359375;
    float hc = (c.z / 37.0) * 2.0;
    float4 r = float4(c.xy, hc, c.w);
    if (hb > r.z)
    {
        r = float4(b.xy, hb, b.w);
    }
    if (ha > r.z)
    {
        r = float4(a.xy, ha, a.w);
    }
    out.o = float4((r.xy * 0.5) + float2(0.5), fast::clamp(r.z * 7.5, 0.0, 1.0), r.w);
    return out;
}
"""

    private val bubblesFragment = MetalStage(
        text = BUBBLES_FRAGMENT,
        entry = "bubblesFragment",
    )

    private const val FLECK_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct fleckVertex_out
{
    float4 key [[user(locn0)]];
    float4 sun [[user(locn1)]];
    float3 amb [[user(locn2)]];
    float3 skin [[user(locn3)]];
    float2 q [[user(locn4)]];
    float4 k [[user(locn5)]];
    float4 m [[user(locn6)]];
    float2 dir [[user(locn7)]];
    float4 gl_Position [[position]];
};

struct fleckVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
    float4 c [[attribute(2)]];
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

vertex fleckVertex_out fleckVertex(fleckVertex_in in [[stage_in]], constant Numbers& _170 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], sampler lightTSmplr [[sampler(0)]], uint gl_VertexID [[vertex_id]])
{
    fleckVertex_out out = {};
    float2 z = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    float l = length(in.a.zw);
    float2 _105;
    if (l > 0.00999999977648258209228515625)
    {
        _105 = in.a.zw / float2(l);
    }
    else
    {
        _105 = float2(1.0, 0.0);
    }
    float2 e = _105;
    float2 n = float2(-e.y, e.x);
    float st = l / in.b.x;
    float R = 1.4500000476837158203125 + in.c.x;
    out.q = z * float2(R + st, R);
    float2 p = in.a.xy + (((e * out.q.x) + (n * out.q.y)) * in.b.x);
    out.gl_Position = float4(((p.x / _170.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _170.size.y) * 2.0), 0.0, 1.0);
    out.k = in.b;
    out.m = float4(in.c.xyz, st);
    out.dir = e;
    int param = int(in.c.w);
    lamp(param, lightT, lightTSmplr, out.key, out.amb, out.skin, out.sun);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val fleckVertex = MetalStage(
        text = FLECK_VERTEX,
        entry = "fleckVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        textures = mapOf("lightT" to 0),
        samplers = mapOf("lightT" to 0),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 4)),
    )

    private const val FLECK_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct fleckFragment_out
{
    float4 o [[color(0)]];
};

struct fleckFragment_in
{
    float4 key [[user(locn0), flat]];
    float4 sun [[user(locn1), flat]];
    float3 amb [[user(locn2), flat]];
    float3 skin [[user(locn3), flat]];
    float2 q [[user(locn4)]];
    float4 k [[user(locn5), flat]];
    float4 m [[user(locn6), flat]];
    float2 dir [[user(locn7), flat]];
};

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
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

fragment fleckFragment_out fleckFragment(fleckFragment_in in [[stage_in]], texture2d<float> noiseT [[texture(0)]], texture2d<float> bub [[texture(1)]], texture2d<float> room [[texture(2)]], sampler noiseTSmplr [[sampler(0)]], sampler bubSmplr [[sampler(1)]], sampler roomSmplr [[sampler(2)]])
{
    fleckFragment_out out = {};
    float2 p = float2(sign(in.q.x) * fast::max(abs(in.q.x) - in.m.w, 0.0), in.q.y);
    float2 w = (in.dir * in.q.x) + (float2(-in.dir.y, in.dir.x) * in.q.y);
    p = (in.dir * p.x) + (float2(-in.dir.y, in.dir.x) * p.y);
    float r2 = dot(p, p);
    float3 L = in.sun.xyz;
    float al;
    float3 col;
    if (in.k.y < 0.5)
    {
        float rs = in.k.x / in.m.z;
        float4 b = bub.sample(bubSmplr, (((w * rs) / float2(0.17000000178813934326171875)) + float2(in.k.z * 7.0)), level(fast::clamp((log2(((512.0 * rs) / 0.17000000178813934326171875) / in.k.x) + (in.m.w * 1.5)) + (in.m.x * 7.0), 0.0, 7.0)));
        float an = in.k.z * 40.0;
        float ca = cos(an);
        float sa = sin(an);
        float2 el = float2((ca * p.x) + (sa * p.y), (ca * p.y) - (sa * p.x)) * float2(0.87999999523162841796875, 1.2200000286102294921875);
        float E = (((1.0 - dot(el, el)) + ((noiseT.sample(noiseTSmplr, ((w * 0.17000000178813934326171875) + float2(in.k.z)), level(0.0)).x - 0.5) * 1.25)) + ((noiseT.sample(noiseTSmplr, ((w * 0.4000000059604644775390625) + float2(in.k.z * 3.0)), level(0.0)).y - 0.5) * 0.300000011920928955078125)) + (((b.z - 0.4199999868869781494140625) * 0.2199999988079071044921875) * (1.0 - (in.m.x * 1.7999999523162841796875)));
        al = smoothstep((-0.0500000007450580596923828125) - (in.m.x * 0.89999997615814208984375), 0.1599999964237213134765625 + (in.m.x * 0.89999997615814208984375), E);
        al *= (1.0 - (smoothstep(0.25, 1.25, abs(in.q.x) / (1.0 + in.m.w)) * fast::min(in.m.w * 1.39999997615814208984375, 1.0)));
        if (al < 0.0040000001899898052215576171875)
        {
            discard_fragment();
        }
        float3 n = fast::normalize(float3((p * 0.949999988079071044921875) + (((b.xy * 2.0) - float2(1.0)) * 0.20000000298023223876953125), sqrt(fast::max(E, 0.0500000007450580596923828125)) + 0.1500000059604644775390625));
        float d = fast::clamp((dot(n, L) + 0.449999988079071044921875) / 1.4500000476837158203125, 0.0, 1.0);
        float3 lit = in.skin / float3(0.5, 0.3350000083446502685546875, 0.2599999904632568359375);
        float3 param = lit;
        lit = (mix(float3(lum(param)) * float3(1.03999996185302734375, 1.0, 0.920000016689300537109375), lit, float3(0.1599999964237213134765625)) * 2.2000000476837158203125) * in.m.y;
        lit *= mix(1.0, 1.25, fast::min(in.m.x * 2.0, 1.0));
        col = ((mix(float3(0.949999988079071044921875, 0.839999973773956298828125, 0.660000026226043701171875), float3(1.0, 0.980000019073486328125, 0.930000007152557373046875), float3(fast::clamp(E + 0.300000011920928955078125, 0.0, 1.0))) * lit) * mix(((d * 0.519999980926513671875) + ((d * d) * 0.36000001430511474609375)) + 0.20000000298023223876953125, 0.800000011920928955078125, fast::min(in.m.x * 1.60000002384185791015625, 1.0))) * mix(float3(0.800000011920928955078125, 0.689999997615814208984375, 0.540000021457672119140625), float3(1.0), float3(mix(b.w, 1.0, 0.25)));
        col += ((lit * 0.3499999940395355224609375) * powr(fast::max(dot(n, fast::normalize(L + float3(0.0, 0.0, 1.0))), 0.0), 50.0));
    }
    else
    {
        if (in.k.y > 2.5)
        {
            al = 1.0 - smoothstep(0.5, 1.0, sqrt(r2));
            float param_1 = 0.5;
            float param_2 = 0.100000001490116119384765625;
            float param_3 = length(p + float2(0.20000000298023223876953125, 0.300000011920928955078125));
            col = (in.skin * 0.800000011920928955078125) + (in.key.xyz * (0.25 + (0.89999997615814208984375 * stepDown(param_1, param_2, param_3))));
        }
        else
        {
            if (in.k.y < 1.5)
            {
                float r = sqrt(r2);
                float aa = (1.60000002384185791015625 / in.k.x) + (in.m.x * 0.300000011920928955078125);
                al = 1.0 - smoothstep(1.0 - aa, 1.0 + (aa * 0.300000011920928955078125), r);
                if (al < 0.0040000001899898052215576171875)
                {
                    discard_fragment();
                }
                float3 n_1 = float3(p, sqrt(fast::max(1.0 - r2, 0.0)));
                float f = powr(fast::max(1.0 - n_1.z, 0.0), 1.7000000476837158203125);
                float3 h = fast::normalize(n_1 + float3(0.0, 0.0, 0.0199999995529651641845703125));
                float3 e = room.sample(roomSmplr, (((h.xy * float2(1.0)) * 0.5) + float2(0.5)), level(0.60000002384185791015625 + (in.m.x * 3.0))).xyz;
                float3 e2 = room.sample(roomSmplr, (((-h.xy) * 0.3499999940395355224609375) + float2(0.5)), level(2.0)).xyz;
                float sw = noiseT.sample(noiseTSmplr, (((p * 0.12999999523162841796875) + float2(in.k.z)) + float2(0.0, in.m.y * 0.0500000007450580596923828125)), level(0.0)).x;
                float3 film = float3(0.550000011920928955078125) + (cos(((float3(1.0, 1.2200000286102294921875, 1.5) * (((f * 1.10000002384185791015625) + (sw * 0.89999997615814208984375)) + (p.y * 0.25))) + float3(0.0, 0.3300000131130218505859375, 0.62000000476837158203125)) * 6.283199787139892578125) * 0.449999988079071044921875);
                float param_4 = 0.02999999932944774627685546875;
                float param_5 = 0.01200000010430812835693359375;
                float param_6 = length(((p - float2(in.key.w * 0.300000011920928955078125, -0.519999980926513671875)) * float2x2(float2(0.949999988079071044921875, 0.300000011920928955078125), float2(-0.300000011920928955078125, 0.949999988079071044921875))) * float2(0.550000011920928955078125, 1.0)) - 0.0599999986588954925537109375;
                float lp = stepDown(param_4, param_5, param_6);
                float param_7 = 0.100000001490116119384765625;
                float param_8 = 0.0;
                float param_9 = abs(length(p + float2(in.key.w * 0.0500000007450580596923828125, -0.100000001490116119384765625)) - 0.7200000286102294921875);
                float lq = stepDown(param_7, param_8, param_9) * smoothstep(0.1500000059604644775390625, 0.89999997615814208984375, dot(fast::normalize(p + float2(9.9999997473787516355514526367188e-05)), fast::normalize(float2((-in.key.w) * 0.4000000059604644775390625, 0.800000011920928955078125))));
                float fr = 0.0599999986588954925537109375 + (0.939999997615814208984375 * f);
                col = ((((e * film) * 1.5) + ((e2 * 0.25) * float3(1.0, 0.800000011920928955078125, 0.5))) * fr) + (in.key.xyz * ((lp * 1.7999999523162841796875) + (lq * 0.449999988079071044921875)));
                col += ((in.key.xyz * 0.550000011920928955078125) * smoothstep(0.86000001430511474609375, 0.959999978542327880859375, r));
                float a1 = fast::clamp(((0.070000000298023223876953125 + (0.75 * f)) + (lp * 0.949999988079071044921875)) + (lq * 0.300000011920928955078125), 0.0, 1.0);
                col /= float3(fast::max(a1, 0.0500000007450580596923828125));
                al *= a1;
            }
            else
            {
                float r_1 = sqrt(r2);
                float param_10 = (r_1 - 1.0) / 0.070000000298023223876953125;
                al = (exp(-sq(param_10)) * 0.699999988079071044921875) * smoothstep(0.20000000298023223876953125, 0.699999988079071044921875, noiseT.sample(noiseTSmplr, float2(precise::atan2(p.y, p.x + 9.9999997473787516355514526367188e-05) * 0.4774999916553497314453125, in.k.z), level(0.0)).x);
                col = (in.key.xyz * 0.89999997615814208984375) + (in.amb * 0.100000001490116119384765625);
            }
        }
    }
    out.o = float4(sqrt(fast::max(fast::min(col, float3(1.0)), float3(0.0))), (al * in.k.w) / (1.0 + (in.m.w * 0.75)));
    return out;
}
"""

    private val fleckFragment = MetalStage(
        text = FLECK_FRAGMENT,
        entry = "fleckFragment",
        textures = mapOf("noiseT" to 0, "bub" to 1, "room" to 2),
        samplers = mapOf("noiseT" to 0, "bub" to 1, "room" to 2),
    )

    private const val FACE_VERTEX_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 cheek;
    float4 quad;
    float4 head;
    float4 sway;
    float4 flap;
    float4 mO;
    float4 mA;
    float4 bA[14];
    float4 bB[14];
    float2 size;
    int slot;
    float4 eT[10];
    float4 eC[2];
    float4 fN;
    float4 fC[2];
};

struct faceVertex_out
{
    float4 key [[user(locn0)]];
    float4 sun [[user(locn1)]];
    float3 amb [[user(locn2)]];
    float3 skin [[user(locn3)]];
    float2 side [[user(locn4)]];
    float2 P [[user(locn5)]];
    float2 W [[user(locn6)]];
    float2 V [[user(locn7)]];
    float3 swell [[user(locn8)]];
    float3 tone [[user(locn9)]];
    float4 warm [[user(locn10)]];
    float4 gl_Position [[position]];
};

struct faceVertex_in
{
    float2 at [[attribute(0)]];
};

static inline __attribute__((always_inline))
float3 around(thread const int& i, thread const float2& p, thread const float& S, texture2d<float> lightT, sampler lightTSmplr, constant Numbers& _108)
{
    float4 s = float4(0.0);
    for (int j = 0; j < 5; j++)
    {
        float2 d = (p - _108.eT[(i * 5) + j].xy) / float2(S);
        float w = 1.0 / (dot(d, d) + 0.0030000000260770320892333984375);
        w *= w;
        s += (float4(lightT.read(uint2(int2((4 + (i * 5)) + j, _108.slot)), 0).xyz, 1.0) * w);
    }
    return s.xyz / float3(s.w);
}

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
void sides(thread float3& skin, texture2d<float> env, sampler envSmplr, constant Numbers& _108, thread float2& side)
{
    float3 w = float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375);
    float3 a = env.sample(envSmplr, _108.cheek.xy, level(3.0)).xyz;
    float3 b = env.sample(envSmplr, _108.cheek.zw, level(3.0)).xyz;
    side = fast::clamp(powr(float2(dot(a * a, w), dot(b * b, w)) / float2(fast::max(dot(skin, w), 0.0040000001899898052215576171875)), float2(0.550000011920928955078125)), float2(0.4000000059604644775390625), float2(1.0));
}

vertex faceVertex_out faceVertex(faceVertex_in in [[stage_in]], constant Numbers& _108 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]])
{
    faceVertex_out out = {};
    out.P = mix(_108.quad.xy, _108.quad.zw, in.at);
    out.gl_Position = float4(((out.P.x / _108.size.x) * 2.0) - 1.0, 1.0 - ((out.P.y / _108.size.y) * 2.0), 0.0, 1.0);
    float mn = fast::min(_108.size.x, _108.size.y);
    float S = _108.mO.z;
    float2 bd = fast::max(fast::min(out.P, _108.size - out.P), float2(0.0)) / float2(mn);
    float2 be = float2(1.0) - exp((-bd) / float2(0.085000000894069671630859375));
    float2 ex = _108.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 hd = (out.P - _108.head.xy) / float2(S);
    hd = float2(dot(hd, ex), dot(hd, ey));
    float hr = length(hd * float2(0.920000016689300537109375, 0.800000011920928955078125));
    float hg = 1.0 - smoothstep(0.300000011920928955078125, 1.0499999523162841796875, hr);
    float2 q = (hd - _108.sway.xy) - float2(0.0, _108.sway.w);
    float cs = cos(_108.sway.z);
    float sn = sin(_108.sway.z);
    q = (float2((cs * q.x) + (sn * q.y), (cs * q.y) - (sn * q.x)) / (float2(1.0) + _108.head.zw)) + float2(0.0, _108.sway.w);
    q = ((q - hd) * hg) * S;
    float2 P1 = out.P + (((ex * q.x) + (ey * q.y)) * be);
    float2 m = float2(0.0);
    float2 g = float2(0.0);
    for (int i = 0; i < 14; i++)
    {
        float4 a = _108.bA[i];
        float4 b = _108.bB[i];
        float2 d = (P1 - a.xy) - a.zw;
        d = float2(dot(d, ex), dot(d, ey));
        float2 n = d * b.xy;
        float w = exp(-dot(n, n));
        float2 k = d * b.zw;
        m -= ((ex * (k.x * w)) + (ey * (k.y * w)));
        m -= (a.zw * w);
        g += ((n * w) * fast::max(b.z + b.w, 0.0));
    }
    float2 f = (P1 - _108.mO.xy) / float2(S);
    f = float2(dot(f, ex), dot(f, ey));
    float y = f.y - _108.mO.w;
    float lip = exp((((-f.x) * f.x) / 0.017999999225139617919921875) - ((y * y) / 0.0041999998502433300018310546875));
    m -= ((ey * (((S * _108.flap.x) * lip) * (((sin((f.x * _108.flap.y) - _108.flap.z) * sign(y)) * smoothstep(0.0, 0.0199999995529651641845703125, abs(y))) + (0.5 * sin(((f.x * _108.flap.y) * 0.5) + _108.flap.z))))) + (ex * ((S * _108.flap.w) * lip)));
    out.V = P1;
    out.W = P1 + (m * be);
    out.swell = float3(g, hr);
    int param = (dot(out.W - ((_108.eC[0].xy + _108.eC[1].xy) * 0.5), _108.eC[1].xy - _108.eC[0].xy) < 0.0) ? 0 : 1;
    float2 param_1 = out.W;
    float param_2 = S;
    out.tone = around(param, param_1, param_2, lightT, lightTSmplr, _108);
    f = (out.W - _108.mO.xy) / float2(S);
    f = float2(dot(f, ex), dot(f, ey));
    float2 dn = (f - _108.fN.xy) / float2(0.0579999983310699462890625, 0.0599999986588954925537109375);
    float2 db = ((f - _108.fN.xy) + float2(0.0, 0.07500000298023223876953125)) / float2(0.12999999523162841796875, 0.0500000007450580596923828125);
    float2 d0 = (f - _108.fC[0].xy) / _108.fC[0].zw;
    float2 d1 = (f - _108.fC[1].xy) / _108.fC[1].zw;
    float nn = dot(dn, dn);
    out.warm = float4(exp(-dot(d0, d0)) + exp(-dot(d1, d1)), exp(-dot(db, db)), exp((-nn) * nn), exp((-nn) * 1.60000002384185791015625));
    int param_3 = _108.slot;
    lamp(param_3, lightT, lightTSmplr, out.key, out.amb, out.skin, out.sun);
    sides(out.skin, env, envSmplr, _108, out.side);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val faceVertexLight = MetalStage(
        text = FACE_VERTEX_LIGHT,
        entry = "faceVertex",
        size = 816,
        numbers = mapOf(
            "cheek" to MetalNumbers(0, 4),
            "quad" to MetalNumbers(16, 4),
            "head" to MetalNumbers(32, 4),
            "sway" to MetalNumbers(48, 4),
            "flap" to MetalNumbers(64, 4),
            "mO" to MetalNumbers(80, 4),
            "mA" to MetalNumbers(96, 4),
            "bA" to MetalNumbers(112, 4, count = 14, stride = 16),
            "bB" to MetalNumbers(336, 4, count = 14, stride = 16),
            "size" to MetalNumbers(560, 2),
            "slot" to MetalNumbers(568, 1),
            "eT" to MetalNumbers(576, 2, count = 10, stride = 16),
            "eC" to MetalNumbers(736, 4, count = 2, stride = 16),
            "fN" to MetalNumbers(768, 4),
            "fC" to MetalNumbers(784, 4, count = 2, stride = 16),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("at", 0, 2)),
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
    float4 eT[10];
    float4 fm[17];
    float4 fx;
    float3 fk;
    float4 fN;
    float4 fC[2];
    float4 fW[2];
    packed_float3 fS;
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
    float2 W [[user(locn6)]];
    float2 V [[user(locn7)]];
    float3 swell [[user(locn8)]];
    float3 tone [[user(locn9)]];
    float4 warm [[user(locn10)]];
};

static inline __attribute__((always_inline))
float3 border(thread const float2& dir, thread const float4& q, thread float4& s, thread const float& cl, thread const float& inner)
{
    bool t = dir.y < 0.0;
    float4 _2037 = s;
    float4 _2039 = s;
    float _2043 = s.x;
    float2 _2051 = mix(_2037.yz, fast::max(_2039.yz, float2(0.4199999868869781494140625, 0.7200000286102294921875) * _2043), float2(0.85000002384185791015625 * fast::min(q.w, 1.0)));
    s.y = _2051.x;
    s.z = _2051.y;
    float g = q.w;
    float _2064;
    if (t)
    {
        _2064 = q.y;
    }
    else
    {
        _2064 = q.z;
    }
    float Rt = 1.0 / length(dir / float2(q.x, _2064));
    float _2082;
    if (t)
    {
        _2082 = s.y;
    }
    else
    {
        _2082 = s.z;
    }
    float Rs = 1.0 / length(dir / float2(s.x, _2082));
    float _2102;
    if ((dir.x * inner) > 0.0)
    {
        _2102 = s.w;
    }
    else
    {
        _2102 = 0.25;
    }
    float Bd = 1.0 / length(dir / float2(_2102, t ? 0.36000001430511474609375 : 0.2899999916553497314453125));
    float Ro = (Rt + (0.01400000043213367462158203125 * g)) + 0.00150000001303851604461669921875;
    float up = smoothstep(0.20000000298023223876953125, 0.85000002384185791015625, -dir.y);
    float sh = smoothstep(0.0, 0.20000000298023223876953125, cl);
    Bd = fast::max(Bd, Ro * 1.10000002384185791015625);
    Rs += (((((0.0320000015199184417724609375 * sh) + (0.0199999995529651641845703125 * cl)) * mix(0.300000011920928955078125, 1.0, fast::min(g, 1.0))) * up) + ((0.004999999888241291046142578125 + ((0.0130000002682209014892578125 * dir.y) * dir.y)) * g));
    float lim = Bd - (2.2000000476837158203125 * (Bd - Ro));
    float h = fast::clamp(0.5 + ((0.5 * (lim - Rs)) / 0.014999999664723873138427734375), 0.0, 1.0);
    return float3(Rt, mix(mix(Rs, lim, h) + (((0.014999999664723873138427734375 * h) * (1.0 - h)) * g), Rs, step(Ro, Rs)), Bd);
}

static inline __attribute__((always_inline))
Lids lidsAt(thread const int& i, thread const float2& l, thread const float& Rt, thread const float& soft, constant Numbers& _305)
{
    float4 q = _305.eD[i];
    float4 lid = _305.eL[i];
    float _1344;
    if (l.y < 0.0)
    {
        _1344 = q.y;
    }
    else
    {
        _1344 = q.z;
    }
    float qv = _1344;
    float x = l.x / q.x;
    float x1 = fast::clamp(x, -1.0, 1.0);
    float w = sqrt(fast::max(1.0 - (x1 * x1), 0.0));
    float meet = q.z * mix(0.87999999523162841796875, 0.62000000476837158203125, fast::min(q.w, 1.0));
    float ku = mix(-q.y, meet + 0.0040000001899898052215576171875, lid.x);
    float kl = mix(q.z, meet - 0.0040000001899898052215576171875, lid.y);
    float vu = ku * w;
    float vl = kl * w;
    float sl = x1 / (q.x * fast::max(w, 0.100000001490116119384765625));
    float _1416;
    if (l.y < vu)
    {
        _1416 = x1 / (q.x * fast::max(w, soft));
    }
    else
    {
        _1416 = sl;
    }
    float su = _1416;
    float eu = (l.y - vu) / sqrt(1.0 + (((ku * ku) * su) * su));
    float el = (vl - l.y) / sqrt(1.0 + (((kl * kl) * sl) * sl));
    float far = length(l / float2(q.x, qv));
    float ee = ((1.0 - far) * far) / fast::max(length(l / float2(q.x * q.x, qv * qv)), 0.001000000047497451305389404296875);
    if (length(l) < (0.300000011920928955078125 * Rt))
    {
        ee = 0.699999988079071044921875 * Rt;
    }
    bool _1498 = ku > 0.0;
    bool _1504;
    if (_1498)
    {
        _1504 = l.y < 0.0;
    }
    else
    {
        _1504 = _1498;
    }
    if (_1504)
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
float2 jawWarp(thread float2& p, constant Numbers& _305)
{
    float2 O = _305.mO.xy;
    float S = _305.mO.z;
    float2 ex = _305.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 d = (p - O) / float2(S);
    bool _354 = dot(d, d) < 0.449999988079071044921875;
    bool _367;
    if (_354)
    {
        _367 = (abs(_305.mJ.x) + abs(_305.mJ.y)) > 0.0005000000237487256526947021484375;
    }
    else
    {
        _367 = _354;
    }
    if (_367)
    {
        float2 q = float2(dot(d, ex), dot(d, ey));
        bool right = q.x >= 0.0;
        float x = abs(q.x);
        float _389;
        if (right)
        {
            _389 = _305.mA.w;
        }
        else
        {
            _389 = _305.mA.z;
        }
        float w = _389;
        float _400;
        if (right)
        {
            _400 = _305.mJ.w;
        }
        else
        {
            _400 = _305.mJ.z;
        }
        float corner = _400;
        float _411;
        if (right)
        {
            _411 = _305.mK.y;
        }
        else
        {
            _411 = _305.mK.x;
        }
        float k = _411;
        float t = fast::min(x / w, 1.0);
        float seam = mix(_305.mO.w, corner, t * t);
        float y0 = q.y - seam;
        bool low = y0 > 0.0;
        y0 = abs(y0);
        float3 _446;
        if (low)
        {
            _446 = float3(k, 0.039999999105930328369140625, 0.4199999868869781494140625);
        }
        else
        {
            _446 = float3(1.0, 0.0199999995529651641845703125, 0.1500000059604644775390625);
        }
        float3 z = _446;
        float y = y0;
        float _486;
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
                _486 = _305.mJ.x;
            }
            else
            {
                _486 = _305.mJ.y;
            }
            float2 m = lipShift(param, param_1, param_2, param_3, param_4, param_5) * _486;
            y = fast::max(y - (((y + m.x) - y0) / (1.0 + m.y)), 0.0);
        }
        float _512;
        if (low)
        {
            _512 = seam + y;
        }
        else
        {
            _512 = seam - y;
        }
        q.y = _512;
        p = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    return p;
}

static inline __attribute__((always_inline))
float2 toUv(thread const float2& p, constant Numbers& _305)
{
    return float2(p.x / _305.size.x, 1.0 - (p.y / _305.size.y));
}

static inline __attribute__((always_inline))
float3 camera(thread const float2& q, constant Numbers& _305, texture2d<float> cam, sampler camSmplr)
{
    float2 param = q;
    return cam.sample(camSmplr, toUv(param, _305)).xyz;
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 env2(thread const float2& p, thread const float& l, constant Numbers& _305, texture2d<float> env, sampler envSmplr)
{
    float2 param = p;
    float3 param_1 = env.sample(envSmplr, toUv(param, _305), level(l)).xyz;
    return lin(param_1);
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 blush(thread float3& c, thread const float2& f, thread const float2& lf, constant Numbers& _305, thread float4& key, thread float3& skin, texture2d<float> noiseT, sampler noiseTSmplr, thread float4& warm)
{
    bool _2826 = (_305.fN.w + _305.fN.z) <= 0.001000000047497451305389404296875;
    bool _2834;
    if (!_2826)
    {
        _2834 = dot(f, f) > 0.60000002384185791015625;
    }
    else
    {
        _2834 = _2826;
    }
    if (_2834)
    {
        return c;
    }
    int j = (f.x < _305.fN.x) ? 0 : 1;
    float _2849;
    if (j == 0)
    {
        _2849 = _305.fS[1u];
    }
    else
    {
        _2849 = _305.fS[2u];
    }
    float k = _2849;
    float sd = (j == 0) ? (-1.0) : 1.0;
    float4 w = _305.fW[j];
    float h = (f.y - w.y) / fast::max(w.w - w.y, 0.0199999995529651641845703125);
    float x = ((f.x - mix(w.x, w.z, h)) - ((sd * 0.0199999995529651641845703125) * sin(fast::clamp(h, 0.0, 1.0) * 3.1415998935699462890625))) * sd;
    float in1 = smoothstep(-0.0500000007450580596923828125, 0.300000011920928955078125, h) * (1.0 - smoothstep(0.75, 1.25, h));
    c *= mix(float3(1.0), float3(0.519999980926513671875, 0.36000001430511474609375, 0.310000002384185791015625), float3(((k * in1) * 0.62000000476837158203125) * exp(((-x) * x) / ((x < 0.0) ? 3.9999998989515006542205810546875e-05 : 0.0001599999959580600261688232421875))));
    float param = (x - 0.02999999932944774627685546875) / 0.0199999995529651641845703125;
    c *= (1.0 + (((k * in1) * 0.20000000298023223876953125) * exp(-sq(param))));
    float a = warm.x;
    float bridge = warm.y;
    float no = warm.z;
    float tip = warm.w;
    float blot = 0.7200000286102294921875 + (0.560000002384185791015625 * noiseT.sample(noiseTSmplr, ((f * 2.599999904632568359375) + float2(_305.fk.z)), level(0.0)).x);
    float v = fast::clamp(((fast::max(a, 0.550000011920928955078125 * bridge) * _305.fN.w) * blot) + ((no * _305.fN.z) * (1.0 - (0.5 * a))), 0.0, 1.0);
    float3 param_1 = c;
    float3 param_2 = skin;
    float l = lum(param_1) / fast::max(lum(param_2), 0.0040000001899898052215576171875);
    c *= mix(float3(1.0), float3(1.10000002384185791015625, 0.5, 0.439999997615814208984375), float3(v));
    c += (((skin * float3(0.119999997317790985107421875, 0.00999999977648258209228515625, 0.008000000379979610443115234375)) * v) * fast::min(l, 0.800000011920928955078125));
    float2 dt = (((f - _305.fN.xy) - (lf * float2(0.02999999932944774627685546875, 0.0199999995529651641845703125))) + float2(0.0, 0.0040000001899898052215576171875)) / float2(0.0170000009238719940185546875, 0.01200000010430812835693359375);
    c += (((key.xyz * _305.fS[0u]) * fast::min(l, 1.0)) * (((0.23999999463558197021484375 * exp(-dot(dt, dt))) + (0.04500000178813934326171875 * tip)) + (0.02999999932944774627685546875 * a)));
    return c;
}

static inline __attribute__((always_inline))
float3 throatAt(thread const float2& p, thread const float2& m, constant Numbers& _305, texture2d<float> env, sampler envSmplr, thread float4& key, thread float3& skin)
{
    float deep = m.y / fast::max(m.x, 0.0500000007450580596923828125);
    float2 param = p;
    float3 param_1 = env.sample(envSmplr, toUv(param, _305), level(5.0)).xyz;
    float3 en = lin(param_1);
    float3 t = mix((en * float3(0.1599999964237213134765625, 0.0350000001490116119384765625, 0.02999999932944774627685546875)) + (key.xyz * float3(0.0500000007450580596923828125, 0.0089999996125698089599609375, 0.008000000379979610443115234375)), float3(0.006000000052154064178466796875, 0.00200000009499490261077880859375, 0.00200000009499490261077880859375), float3(smoothstep(0.0, 0.62000000476837158203125, deep)));
    float2 param_2 = _305.mO.xy;
    float3 param_3 = env.sample(envSmplr, toUv(param_2, _305), level(3.0)).xyz;
    float3 param_4 = lin(param_3);
    float3 param_5 = skin;
    return t * fast::clamp((lum(param_4) / fast::max(lum(param_5), 0.00999999977648258209228515625)) * 1.5, 0.25, 1.0);
}

static inline __attribute__((always_inline))
float2 curve(thread const float& u, constant Numbers& _305)
{
    float k = fast::clamp(u, 0.0, 0.99989998340606689453125) * 16.0;
    int i = int(k);
    float t = k - float(i);
    float2 a = _305.fm[max((i - 1), 0)].xy;
    float2 b = _305.fm[i].xy;
    float2 c = _305.fm[i + 1].xy;
    float2 d = _305.fm[min((i + 2), 16)].xy;
    return ((((b * 2.0) + ((c - a) * t)) + ((((((a * 2.0) - (b * 5.0)) + (c * 4.0)) - d) * t) * t)) + (((((((b * 3.0) - a) - (c * 3.0)) + d) * t) * t) * t)) * 0.5;
}

static inline __attribute__((always_inline))
float foamBody(thread const float2& f, thread const float& fine, constant Numbers& _305, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float u = (f.x - _305.fx.x) * _305.fx.y;
    float s = (u * 2.0) - 1.0;
    float param = u;
    float2 k = curve(param, _305);
    float v = (((k.x - f.y) / fast::max(k.y, 0.0040000001899898052215576171875)) * 2.0) - 1.0;
    float big = noiseT.sample(noiseTSmplr, ((f * 3.099999904632568359375) + float2(_305.fk.z)), level(0.0)).x;
    float mid = 0.5;
    float gone = _305.fk.y * (0.550000011920928955078125 + (1.5 * noiseT.sample(noiseTSmplr, ((f * 2.2000000476837158203125) + float2(_305.fk.z * 7.0)), level(0.0)).z));
    return ((((((1.0 - (v * v)) - (powr(abs(s), 7.0) * 1.2000000476837158203125)) + ((big - 0.5) * 0.4000000059604644775390625)) + ((mid - 0.5) * 0.12999999523162841796875)) + fine) - ((1.0 - _305.fk.x) * (1.2999999523162841796875 + (1.60000002384185791015625 * abs(s))))) - gone;
}

static inline __attribute__((always_inline))
float3 shoulder(thread const float3& c)
{
    return mix(c, float3(0.62000000476837158203125) + ((float3(1.0) - exp((-(c - float3(0.62000000476837158203125))) / float3(0.37999999523162841796875))) * 0.37999999523162841796875), step(float3(0.62000000476837158203125), c));
}

static inline __attribute__((always_inline))
float3 foam(thread float3& c, thread const float2& f, thread const float2& lf, constant Numbers& _305, thread float3& skin, thread float2& side, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> bub, sampler bubSmplr)
{
    float u = (f.x - _305.fx.x) * _305.fx.y;
    bool _2382 = _305.fk.x <= 0.001000000047497451305389404296875;
    bool _2390;
    if (!_2382)
    {
        _2390 = _305.fk.y >= 1.89999997615814208984375;
    }
    else
    {
        _2390 = _2382;
    }
    if ((_2390 || (u < (-0.07999999821186065673828125))) || (u > 1.08000004291534423828125))
    {
        return c;
    }
    float param = u;
    float2 k = curve(param, _305);
    if (abs((f.y - k.x) + (k.y * 0.5)) > ((k.y * 0.5) + 0.04500000178813934326171875))
    {
        return c;
    }
    float lod = (log2(fast::max(512.0 / (0.1500000059604644775390625 * _305.mO.z), 1.0)) + _305.fx.w) - 0.4000000059604644775390625;
    float2 q1 = (f / float2(0.1500000059604644775390625)) + float2(_305.fk.z, 0.0);
    float2 q2 = (f.yx / float2(0.104999996721744537353515625)) + float2(0.300000011920928955078125, _305.fk.z);
    float4 b1 = bub.sample(bubSmplr, q1, level(lod));
    float4 b2 = float4(0.5, 0.5, 0.4199999868869781494140625, 1.0);
    float2 param_1 = f;
    float param_2 = 0.0;
    float E0 = foamBody(param_1, param_2, _305, noiseT, noiseTSmplr);
    float fine = (((b1.z - 0.4199999868869781494140625) * 0.12999999523162841796875) + ((b2.z - 0.4199999868869781494140625) * 0.070000000298023223876953125)) * (1.0 + (1.2000000476837158203125 * exp(((-E0) * E0) * 9.0)));
    float E = E0 + fine;
    float e = 0.006000000052154064178466796875;
    float H = k.y * 0.62000000476837158203125;
    float A = smoothstep(-0.0199999995529651641845703125, 0.0900000035762786865234375, E);
    float3 lit = (skin / float3(0.5, 0.3350000083446502685546875, 0.2599999904632568359375)) * mix(side.x, side.y, smoothstep(-0.119999997317790985107421875, 0.119999997317790985107421875, f.x));
    float3 param_3 = lit;
    float unit = lum(param_3);
    lit = mix(float3(unit) * float3(1.03999996185302734375, 1.0, 0.920000016689300537109375), lit, float3(0.1599999964237213134765625)) * 2.0799999237060546875;
    float3 L = fast::normalize(float3(lf, 0.7799999713897705078125));
    float3 hv = fast::normalize(L + float3(0.0, 0.0, 1.0));
    float2 param_4 = f + (lf * 0.01600000075995922088623046875);
    float param_5 = 0.0;
    float sh = foamBody(param_4, param_5, _305, noiseT, noiseTSmplr);
    c *= mix(float3(1.0), float3(0.519999980926513671875, 0.36000001430511474609375, 0.300000011920928955078125), float3((smoothstep(-0.60000002384185791015625, 0.300000011920928955078125, sh) * (1.0 - A)) * 0.75));
    float film = (smoothstep(-0.550000011920928955078125, -0.0199999995529651641845703125, E0) * (1.0 - A)) * _305.fx.z;
    c = mix(c, c * float3(1.059999942779541015625, 0.939999997615814208984375, 0.7400000095367431640625), float3(film * 0.699999988079071044921875));
    float one = smoothstep(0.62000000476837158203125, 0.7200000286102294921875, b1.z) * film;
    c = mix(c, (c * 1.12000000476837158203125) + (lit * (0.0500000007450580596923828125 + (0.1599999964237213134765625 * (1.0 - b1.w)))), float3(one));
    c += (((lit * one) * 1.10000002384185791015625) * powr(fast::max(dot(fast::normalize(float3(((b1.xy * 2.0) - float2(1.0)) * 0.949999988079071044921875, 0.60000002384185791015625)), hv), 0.0), 26.0));
    if (A > 0.00200000009499490261077880859375)
    {
        float2 param_6 = f + float2(e, 0.0);
        float param_7 = 0.0;
        float2 param_8 = f + float2(0.0, e);
        float param_9 = 0.0;
        float2 g = (float2(sqrt(fast::max(foamBody(param_6, param_7, _305, noiseT, noiseTSmplr), 0.0) + 0.100000001490116119384765625) - sqrt(fast::max(E0, 0.0) + 0.100000001490116119384765625), sqrt(fast::max(foamBody(param_8, param_9, _305, noiseT, noiseTSmplr), 0.0) + 0.100000001490116119384765625) - sqrt(fast::max(E0, 0.0) + 0.100000001490116119384765625)) * H) / float2(e);
        float2 mic = (((b1.xy * 2.0) - float2(1.0)) * 0.2599999904632568359375) + (((b2.xy * 2.0) - float2(1.0)) * 0.1500000059604644775390625);
        float3 n0 = fast::normalize(float3((-g) * 0.949999988079071044921875, 1.0));
        float3 n1 = fast::normalize(float3(((-g) * 0.949999988079071044921875) + mic, 1.0));
        float body = smoothstep(0.0, 0.800000011920928955078125, E);
        float d0 = fast::clamp((dot(n0, L) + 0.75) / 1.75, 0.0, 1.0);
        float d1 = fast::clamp((dot(n1, L) + 0.550000011920928955078125) / 1.5499999523162841796875, 0.0, 1.0);
        float d = mix(d0, d1, 0.5);
        d = mix(0.300000011920928955078125, 1.0, d * mix(1.0, d, 0.449999988079071044921875));
        float hole = ((1.0 - b1.w) * 0.4199999868869781494140625) + ((1.0 - b2.w) * 0.1599999964237213134765625);
        float3 col = (mix(float3(0.959999978542327880859375, 0.839999973773956298828125, 0.63999998569488525390625), float3(1.0, 0.98500001430511474609375, 0.939999997615814208984375), float3(body)) * lit) * ((d * 0.980000019073486328125) + 0.119999997317790985107421875);
        col *= mix(float3(1.0), float3(0.819999992847442626953125, 0.680000007152557373046875, 0.4799999892711639404296875), float3(hole));
        col += (lit * (((0.949999988079071044921875 * powr(fast::max(dot(fast::normalize(float3((((b1.xy * 2.0) - float2(1.0)) * 0.949999988079071044921875) - (g * 0.300000011920928955078125), 0.62000000476837158203125)), hv), 0.0), 30.0)) * smoothstep(0.300000011920928955078125, 0.60000002384185791015625, b1.z)) + ((0.3499999940395355224609375 * powr(fast::max(dot(fast::normalize(float3((((b2.xy * 2.0) - float2(1.0)) * 0.949999988079071044921875) - (g * 0.300000011920928955078125), 0.62000000476837158203125)), hv), 0.0), 30.0)) * b2.z)));
        float3 param_10 = col;
        c = mix(c, shoulder(param_10), float3(A * mix(0.62000000476837158203125, 1.0, smoothstep(0.0, 0.4000000059604644775390625, E))));
    }
    return c;
}

static inline __attribute__((always_inline))
float3 lidEdge(thread float3& c, thread const Lids& s, thread const int& i, thread const float2& l, thread const float& T, thread float3& rim, thread const float3& shine, thread const float3& ls, thread const float& inner, constant Numbers& _305, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float4 q = _305.eD[i];
    float4 lid = _305.eL[i];
    float eb = (-s.e) / T;
    float open = smoothstep(0.0, 0.0500000007450580596923828125, s.gap);
    float _1567;
    if (l.y < 0.0)
    {
        _1567 = q.y;
    }
    else
    {
        _1567 = q.z;
    }
    float qv = _1567;
    float G1 = fast::min(q.w, 1.0);
    bool _1582 = eb < 1.7999999523162841796875;
    bool _1588;
    if (_1582)
    {
        _1588 = lid.w > 0.5;
    }
    else
    {
        _1588 = _1582;
    }
    if (_1588)
    {
        float2 od = fast::normalize(mix(l / float2(q.x * q.x, qv * qv), float2(l.x * 2.0, -0.100000001490116119384765625), float2(s.top * step(0.300000011920928955078125, lid.x))) + float2(9.9999997473787516355514526367188e-06));
        float3 nr = fast::normalize(float3(od * ((fast::clamp(eb, 0.0, 1.2000000476837158203125) * 1.60000002384185791015625) - 1.0499999523162841796875), 0.699999988079071044921875));
        float wet = noiseT.sample(noiseTSmplr, float2(l.x * 2.599999904632568359375, (l.y * 2.599999904632568359375) + _305.eP[i].y), level(1.0)).z;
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
float3 ball(thread const int& i, thread const float3& n, thread const float& vis, thread const float& dr, constant Numbers& _305, thread float4& key, thread float3& skin, texture2d<float> room, sampler roomSmplr, thread float2& side, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> irisT, sampler irisTSmplr)
{
    float4 G = _305.eG[i];
    float4 B = _305.eP[i];
    float _690;
    if (i == 0)
    {
        _690 = side.x;
    }
    else
    {
        _690 = side.y;
    }
    float3 K = key.xyz * _690;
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
    bool _949 = q < 1.5;
    bool _955;
    if (_949)
    {
        _955 = d.z > 0.0;
    }
    else
    {
        _955 = _949;
    }
    if (_955)
    {
        float3 rf = refract(-vo, no, 0.745999991893768310546875);
        float3 p = d * (1.0 + (0.070000000298023223876953125 * cor));
        float t = ((ci - 0.0500000007450580596923828125) - p.z) / fast::min(rf.z, -0.119999997317790985107421875);
        float2 h = (p + (rf * t)).xy / float2(si);
        float ro = length(h);
        float f = precise::atan2(h.y, h.x + 9.9999997473787516355514526367188e-06) * 0.15915493667125701904296875;
        float pu = B.x;
        float so = 0.02999999932944774627685546875 + (B.w * 0.100000001490116119384765625);
        int e = (_305.slot * 2) + i;
        int e2 = ((_305.slot * 2) + 1) - i;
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
float3 wetBall(thread const float3& c, thread const Lids& s, thread const int& i, thread const float2& l, thread const float& px, constant Numbers& _305, thread float4& key, thread float3& skin, texture2d<float> room, sampler roomSmplr, thread float2& side, thread float4& sun, thread float3& amb, texture2d<float> noiseT, sampler noiseTSmplr, texture2d<float> irisT, sampler irisTSmplr)
{
    float4 q = _305.eD[i];
    float2 a = _305.eC[i].zw;
    float2 b = float2(-a.y, a.x);
    float A = (_305.eL[i].w * smoothstep(-px, px, s.e * _305.mO.z)) * smoothstep(0.0, (0.0199999995529651641845703125 * q.x) + 9.9999997473787516355514526367188e-05, s.vl - s.vu);
    if (A <= 0.00200000009499490261077880859375)
    {
        return c;
    }
    float2 p = l / float2(q.x * 1.05499994754791259765625);
    p *= fast::min(1.0, 0.98500001430511474609375 / sqrt(fast::max(dot(p, p), 9.9999997473787516355514526367188e-05)));
    float3 n = float3(p, sqrt(fast::max(1.0 - dot(p, p), 0.0199999995529651641845703125)));
    n = float3((a * n.x) + (b * n.y), n.z);
    n = fast::normalize(n + float3(_305.eM[i].zw * (noiseT.sample(noiseTSmplr, ((l * 2.2000000476837158203125) + float2(_305.eP[i].y)), level(2.0)).xy - float2(0.5)), 0.0));
    float vis = (((1.0 - (0.699999988079071044921875 * exp((-fast::max(s.eu, 0.0)) / 0.0199999995529651641845703125))) - (0.2599999904632568359375 * exp((-fast::max(s.eu, 0.0)) / 0.07500000298023223876953125))) * (1.0 - (0.449999988079071044921875 * exp((-fast::max(s.el, 0.0)) / 0.01200000010430812835693359375)))) * (1.0 - (0.300000011920928955078125 * exp((-fast::max(s.ee, 0.0)) / 0.0199999995529651641845703125)));
    float dr = (smoothstep(0.0, 0.0280000008642673492431640625, s.eu) * smoothstep(-0.00200000009499490261077880859375, 0.00999999977648258209228515625, s.el)) * 0.85000002384185791015625;
    int param = i;
    float3 param_1 = n;
    float param_2 = fast::max(vis, 0.02999999932944774627685546875);
    float param_3 = dr;
    float3 w = ball(param, param_1, param_2, param_3, _305, key, skin, room, roomSmplr, side, sun, amb, noiseT, noiseTSmplr, irisT, irisTSmplr) * mix(0.62000000476837158203125, 1.0, smoothstep(0.100000001490116119384765625, 0.7200000286102294921875, n.z));
    w *= mix(0.550000011920928955078125, 1.0, smoothstep(0.0, 0.00999999977648258209228515625, s.e));
    float param_4 = (s.el - 0.0035000001080334186553955078125) / 0.0024000001139938831329345703125;
    float param_5 = 0.949999988079071044921875;
    float param_6 = 0.550000011920928955078125;
    float param_7 = abs(s.x1);
    float tear = exp(-sq(param_4)) * stepDown(param_5, param_6, param_7);
    float3 param_8 = fast::normalize(float3((-0.20000000298023223876953125) * s.x1, 0.3499999940395355224609375, 0.89999997615814208984375));
    float param_9 = 1.5;
    w += (((mirror(param_8, param_9, room, roomSmplr) * 0.20000000298023223876953125) + ((key.xyz * 0.300000011920928955078125) * smoothstep(0.3499999940395355224609375, 0.75, noiseT.sample(noiseTSmplr, float2((l.x * 3.0) + (_305.eM[i].z * 0.4000000059604644775390625), _305.eP[i].y), level(1.0)).z))) * tear);
    float3 param_10 = fast::max(w, float3(0.0));
    return mix(c, shoulder(param_10), float3(A));
}

static inline __attribute__((always_inline))
float ownAt(thread const float2& p, thread const float& own, constant Numbers& _305)
{
    float a = 1.0;
    for (int j = 0; j < 3; j++)
    {
        if (_305.other[j].w > 0.0)
        {
            a *= mix(1.0, smoothstep(0.0, 0.100000001490116119384765625, (length(p - _305.other[j].xy) / fast::max(_305.other[j].z, 1.0)) - own), _305.other[j].w);
        }
    }
    return a;
}

fragment faceFragment_out faceFragment(faceFragment_in in [[stage_in]], constant Numbers& _305 [[buffer(0)]], texture2d<float> env [[texture(0)]], texture2d<float> room [[texture(1)]], texture2d<float> irisT [[texture(2)]], texture2d<float> noiseT [[texture(3)]], texture2d<float> bub [[texture(5)]], texture2d<float> cam [[texture(6)]], texture2d<float> mask [[texture(7)]], sampler envSmplr [[sampler(0)]], sampler roomSmplr [[sampler(1)]], sampler irisTSmplr [[sampler(2)]], sampler noiseTSmplr [[sampler(3)]], sampler bubSmplr [[sampler(5)]], sampler camSmplr [[sampler(6)]], sampler maskSmplr [[sampler(7)]])
{
    faceFragment_out out = {};
    float S = _305.mO.z;
    float2 ex = _305.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 P1 = in.W;
    float2 c0 = _305.eC[0].xy;
    float2 c1 = _305.eC[1].xy;
    float2 cc = c1 - c0;
    int i = (dot(P1 - ((c0 + c1) * 0.5), cc) < 0.0) ? 0 : 1;
    float inner = (i == 0) ? 1.0 : (-1.0);
    float4 C = _305.eC[i];
    float4 s = _305.eS[i];
    float4 q = _305.eD[i];
    float4 lid = _305.eL[i];
    float2 a = C.zw;
    float2 b = float2(-a.y, a.x);
    float2 d = (P1 - C.xy) / float2(S);
    float2 l = float2(dot(d, a), dot(d, b));
    float r = fast::max(length(l), 9.9999997473787516355514526367188e-05);
    float g = q.w;
    float G1 = fast::min(g, 1.0);
    float2 dir = l / float2(r);
    bool close = r < 0.5;
    float T = 0.00150000001303851604461669921875;
    float3 rg = float3(0.0);
    Lids k = Lids{ 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0 };
    if (close)
    {
        T += ((0.009499999694526195526123046875 + (0.00850000046193599700927734375 * mix(0.5, noiseT.sample(noiseTSmplr, ((dir * 0.23000000417232513427734375) + float2(_305.eP[i].y)), level(1.0)).x, smoothstep(0.0199999995529651641845703125, 0.070000000298023223876953125, r)))) * g);
        float2 param = dir;
        float4 param_1 = q;
        float4 param_2 = s;
        float param_3 = lid.x;
        float param_4 = inner;
        float3 _3225 = border(param, param_1, param_2, param_3, param_4);
        rg = _3225;
        int param_5 = i;
        float2 param_6 = l;
        float param_7 = rg.x;
        float param_8 = 0.60000002384185791015625;
        k = lidsAt(param_5, param_6, param_7, param_8, _305);
    }
    float px = 0.75 + dot(abs(float2(dot(_305.eM[i].xy, a), dot(_305.eM[i].xy, b)) * dir), float2(1.0));
    float Rt = rg.x;
    float Rs = rg.y;
    float Bd = rg.z;
    float Ro = Rt + T;
    float up = smoothstep(0.0, 0.60000002384185791015625, -dir.y);
    float out0 = fast::max(r - Rt, 0.0);
    float mid = smoothstep(0.0, 0.04500000178813934326171875, abs(dot(P1 - ((c0 + c1) * 0.5), cc)) / (length(cc) * S));
    float w = k.w;
    float2 src = l;
    float patch0 = 0.0;
    float fr = 1.0;
    if (!close)
    {
    }
    else
    {
        if (r > Rt)
        {
            float t = fast::clamp((r - Ro) / (Bd - Ro), 0.0, 1.0);
            float H = Bd - Ro;
            float m0 = mix(1.0, 0.62000000476837158203125, G1);
            float t2 = t * t;
            float t3 = t2 * t;
            float _3339;
            if (r >= Bd)
            {
                _3339 = r;
            }
            else
            {
                _3339 = ((((((2.0 * t3) - (3.0 * t2)) + 1.0) * Rs) + ((((t3 - (2.0 * t2)) + t) * H) * m0)) + ((((-2.0) * t3) + (3.0 * t2)) * Bd)) + ((t3 - t2) * H);
            }
            src = dir * _3339;
            float _3386;
            if (lid.z < 0.0)
            {
                _3386 = (1.25 * smoothstep(-0.12999999523162841796875, 0.100000001490116119384765625, l.x * inner)) - (0.300000011920928955078125 * smoothstep(0.0, 0.14000000059604644775390625, (-l.x) * inner));
            }
            else
            {
                _3386 = 1.0;
            }
            float param_9 = ((l.y + q.y) + 0.104999996721744537353515625) / ((lid.z < 0.0) ? 0.07500000298023223876953125 : 0.054999999701976776123046875);
            float param_10 = l.x / 0.17000000178813934326171875;
            src.y += ((((((lid.z * 0.039999999105930328369140625) * _3386) * exp((-sq(param_9)) - sq(param_10))) * step(l.y, 0.0)) * smoothstep(0.0199999995529651641845703125, 0.0900000035762786865234375, r - Rt)) * mid);
        }
        else
        {
            bool _3450 = k.e < 0.0;
            bool _3457;
            if (!_3450)
            {
                _3457 = lid.w < 0.5;
            }
            else
            {
                _3457 = _3450;
            }
            if (_3457)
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
                    float3 _3521 = border(param_11, param_12, param_13, param_14, param_15);
                    src = mix(float2((k.x1 * s.x) * 0.939999997615814208984375, (-(s.y + 0.01400000043213367462158203125)) * w), dc * _3521.y, float2(z));
                    fr = 1.0 - z;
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
                        float3 _3589 = border(param_16, param_17, param_18, param_19, param_20);
                        src = mix(float2((k.x1 * s.x) * 0.939999997615814208984375, (s.z + 0.00999999977648258209228515625) * w), dc_1 * _3589.y, float2(z_1));
                        patch0 = 1.0;
                    }
                }
            }
        }
    }
    float2 Q1 = C.xy + (((a * src.x) + (b * src.y)) * S);
    float2 param_21 = Q1;
    float2 _3613 = jawWarp(param_21, _305);
    float2 Q = _3613;
    float2 param_22 = Q;
    float3 param_23 = camera(param_22, _305, cam, camSmplr);
    float3 c = lin(param_23);
    float3 K = in.key.xyz;
    float3 ls = float3(dot(in.sun.xy, a), dot(in.sun.xy, b), in.sun.z);
    float3 tn = in.skin;
    bool _3639 = g > 0.001000000047497451305389404296875;
    bool _3646;
    if (!_3639)
    {
        _3646 = lid.x > 0.001000000047497451305389404296875;
    }
    else
    {
        _3646 = _3639;
    }
    bool drawn = _3646;
    float ls0 = length(src);
    bool _3662;
    if (drawn)
    {
        _3662 = ((patch0 > 0.5) || (out0 < 0.04500000178813934326171875)) || (ls0 < 0.2700000107288360595703125);
    }
    else
    {
        _3662 = drawn;
    }
    if (_3662)
    {
        tn = in.tone;
        if (patch0 > 0.5)
        {
            float2 param_24 = C.xy + (((((a * k.x1) * s.x) * 0.75) - (b * ((s.y * w) + 0.02999999932944774627685546875))) * S);
            float param_25 = 2.0;
            float3 fold = env2(param_24, param_25, _305, env, envSmplr);
            c = mix(c, fold * 1.0, float3((0.89999997615814208984375 * smoothstep(0.0500000007450580596923828125, 0.449999988079071044921875, lid.x)) * smoothstep(0.0, 0.550000011920928955078125, fr)));
            c = mix(c, tn * 1.0, float3(G1));
        }
        else
        {
            float2 param_26 = Q;
            float param_27 = log2(fast::max(((S / _305.size.x) * float(int2(env.get_width(), env.get_height()).x)) * 0.02999999932944774627685546875, 1.0));
            float3 far = env2(param_26, param_27, _305, env, envSmplr);
            float3 param_28 = far;
            float lf0 = lum(param_28) + 0.00200000009499490261077880859375;
            float nearEye = 1.0 - smoothstep(0.02999999932944774627685546875, 0.119999997317790985107421875, ls0 - Rs);
            float lm = mix(0.2800000011920928955078125, 0.0900000035762786865234375, nearEye);
            float edge = smoothstep(0.0, 0.04500000178813934326171875, out0);
            float3 param_29 = c;
            float dt = exp(lm * precise::tanh(fast::clamp(log((lum(param_29) + 0.00200000009499490261077880859375) / lf0) / lm, -8.0, 8.0))) * mix(1.0, 1.0, nearEye);
            float3 param_30 = tn;
            float3 param_31 = tn;
            float hair = (smoothstep(0.02999999932944774627685546875, 0.10999999940395355224609375, ls0 - Rs) * smoothstep(0.20000000298023223876953125, 0.449999988079071044921875, lf0 / lum(param_30))) * smoothstep(0.449999988079071044921875, 1.25, length((far / float3(lf0)) - (tn / float3(lum(param_31) + 0.00200000009499490261077880859375))));
            float even = (((1.0 - smoothstep(0.14000000059604644775390625, 0.2700000107288360595703125, ls0)) * mix(1.0, 1.0 - smoothstep(0.008000000379979610443115234375, 0.054999999701976776123046875, ls0 - Rs), up)) * mid) * (1.0 - hair);
            c = fast::min(c, mix(float3(9.0), (tn * 1.89999997615814208984375) + float3(0.008000000379979610443115234375), float3((G1 * (1.0 - edge)) * up)));
            c = mix(c, tn * mix(1.0, dt, edge), float3((G1 * mix(1.0, 0.85000002384185791015625, edge)) * even));
        }
    }
    float2 fq = (Q - _305.mO.xy) / float2(S);
    float2 fv = (in.V - _305.mO.xy) / float2(S);
    float2 lf = float2(dot(in.sun.xy, ex), dot(in.sun.xy, ey));
    fq = float2(dot(fq, ex), dot(fq, ey));
    fv = float2(dot(fv, ex), dot(fv, ey) - _305.mK.w);
    c *= fast::clamp(1.0 + (dot(in.swell.xy, lf) * 1.25), 0.550000011920928955078125, 1.60000002384185791015625);
    float3 param_32 = c;
    float2 param_33 = fq;
    float2 param_34 = lf;
    float3 _3906 = blush(param_32, param_33, param_34, _305, in.key, in.skin, noiseT, noiseTSmplr, in.warm);
    c = _3906;
    float2 param_35 = Q1;
    float2 m = mask.sample(maskSmplr, toUv(param_35, _305)).xy;
    if (m.x > 0.0)
    {
        float2 param_36 = Q1;
        float2 param_37 = m;
        c = mix(c, throatAt(param_36, param_37, _305, env, envSmplr, in.key, in.skin), float3(m.x));
    }
    float3 param_38 = c;
    float2 param_39 = mix(fq, fv, float2(_305.mK.z));
    float2 param_40 = lf;
    float3 _3941 = foam(param_38, param_39, param_40, _305, in.skin, in.side, noiseT, noiseTSmplr, bub, bubSmplr);
    c = _3941;
    float fade = 1.0 - smoothstep(0.0599999986588954925537109375, 0.100000001490116119384765625, out0);
    if (drawn && (out0 < 0.100000001490116119384765625))
    {
        float3 _3955;
        if (patch0 > 0.5)
        {
            float _3964;
            if (l.y < 0.0)
            {
                _3964 = q.y;
            }
            else
            {
                _3964 = q.z;
            }
            _3955 = fast::normalize(float3(l / (float2(q.x, _3964) * 1.10000002384185791015625), 0.550000011920928955078125));
        }
        else
        {
            _3955 = fast::normalize(float3((((dir * 1.5) * exp(-powr(out0 / 0.0500000007450580596923828125, 1.60000002384185791015625))) * (1.0 - smoothstep(0.449999988079071044921875, 1.0, (r - Ro) / (Bd - Ro)))) * mid, 1.0));
        }
        float3 nb = _3955;
        float lit = (fast::max(dot(nb, ls), 0.0) + 0.2199999988079071044921875) / (ls.z + 0.2199999988079071044921875);
        if (patch0 > 0.5)
        {
            lit = mix(1.0, powr(lit, 1.35000002384185791015625), mix(0.60000002384185791015625, 1.0, G1));
        }
        c *= mix(1.0, fast::clamp(lit, mix(0.62000000476837158203125, 0.800000011920928955078125, patch0), 1.35000002384185791015625), (((mix(0.4199999868869781494140625, 0.699999988079071044921875, patch0) * fade) * fast::max(G1, 0.550000011920928955078125 * patch0)) * mix(1.0, smoothstep(-0.004999999888241291046142578125, 0.04500000178813934326171875, k.ee), patch0)) * mix(1.0, smoothstep(0.0, 0.02999999932944774627685546875, out0), ((1.0 - patch0) * smoothstep(0.0, 0.25, lid.x)) * smoothstep(0.0, 0.300000011920928955078125, abs(dir.y))));
        float hu = fast::max(k.vu + (q.y * w), 0.0);
        float hl = fast::max((q.z * w) - k.vl, 0.0);
        float _4086;
        if (patch0 <= 0.5)
        {
            _4086 = out0;
        }
        else
        {
            bool _4093 = l.y < 0.0;
            bool _4100;
            if (!_4093)
            {
                _4100 = k.eu < 0.0;
            }
            else
            {
                _4100 = _4093;
            }
            float _4101;
            if (_4100)
            {
                _4101 = fast::max(l.y + (q.y * w), 0.0);
            }
            else
            {
                _4101 = fast::max((q.z * w) - l.y, 0.0);
            }
            _4086 = _4101;
        }
        float dd = _4086;
        float hid = smoothstep(0.014999999664723873138427734375, 0.100000001490116119384765625, (k.eu < 0.0) ? hu : hl);
        c *= mix(float3(1.0), float3(0.4799999892711639404296875, 0.3499999940395355224609375, 0.319999992847442626953125), float3(((((fast::max(G1, 0.100000001490116119384765625 * lid.x) * hid) * ((k.eu < 0.0) ? 1.0 : 0.119999997317790985107421875)) * (1.0 - (0.449999988079071044921875 * smoothstep(0.75, 1.0, lid.x)))) * ((0.4199999868869781494140625 * exp((-dd) / 0.00650000013411045074462890625)) + (0.1599999964237213134765625 * exp((-dd) / 0.02999999932944774627685546875)))) * smoothstep(0.100000001490116119384765625, 0.75, w)));
        c += (((((K * tn) * 0.2199999988079071044921875) * G1) * patch0) * powr(fast::max(dot(nb, fast::normalize(ls + float3(0.0, 0.0, 1.0))), 0.0), 12.0));
        float3 param_41 = tn;
        float3 rim = mix(tn, float3(lum(param_41)) * float3(1.2999999523162841796875, 0.89999997615814208984375, 0.800000011920928955078125), float3(0.1500000059604644775390625)) * float3(1.059999942779541015625, 0.920000016689300537109375, 0.87999999523162841796875);
        float3 param_42 = tn;
        float3 param_43 = in.skin;
        float3 param_44 = c;
        Lids param_45 = k;
        int param_46 = i;
        float2 param_47 = l;
        float param_48 = T;
        float3 param_49 = rim;
        float3 param_50 = (K * 0.3400000035762786865234375) * fast::min(lum(param_42) / fast::max(lum(param_43), 0.0040000001899898052215576171875), 1.0);
        float3 param_51 = ls;
        float param_52 = inner;
        float3 _4231 = lidEdge(param_44, param_45, param_46, param_47, param_48, param_49, param_50, param_51, param_52, _305, noiseT, noiseTSmplr);
        c = _4231;
        float3 param_53 = c;
        Lids param_54 = k;
        int param_55 = i;
        float2 param_56 = l;
        float param_57 = px;
        c = wetBall(param_53, param_54, param_55, param_56, param_57, _305, in.key, in.skin, room, roomSmplr, in.side, in.sun, in.amb, noiseT, noiseTSmplr, irisT, irisTSmplr);
    }
    float3 _4251;
    if ((_305.show < 1.0) || (!drawn))
    {
        float2 param_58 = in.P;
        _4251 = camera(param_58, _305, cam, camSmplr);
    }
    else
    {
        _4251 = float3(0.0);
    }
    float3 plain = _4251;
    float moved = length(Q - in.P);
    float2 param_59 = in.P;
    float param_60 = length(in.P - _305.head.xy) / S;
    float a1 = ownAt(param_59, param_60, _305);
    out.o = float4(mix(plain, sqrt(fast::max(c, float3(0.0))), float3(_305.show)), a1);
    bool _4299 = (!drawn) && (moved < 0.0199999995529651641845703125);
    bool _4305;
    if (_4299)
    {
        _4305 = m.x <= 0.0;
    }
    else
    {
        _4305 = _4299;
    }
    if (_4305)
    {
        out.o.x = plain.x;
        out.o.y = plain.y;
        out.o.z = plain.z;
    }
    bool _4321 = (_305.show <= 0.0) || (a1 <= 0.0);
    bool _4335;
    if (!_4321)
    {
        _4335 = ((in.swell.z > 1.0499999523162841796875) && (r >= Bd)) && (moved < 0.0199999995529651641845703125);
    }
    else
    {
        _4335 = _4321;
    }
    if (_4335)
    {
        discard_fragment();
    }
    return out;
}
"""

    private val faceFragmentLight = MetalStage(
        text = FACE_FRAGMENT_LIGHT,
        entry = "faceFragment",
        size = 944,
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
            "eT" to MetalNumbers(368, 2, count = 10, stride = 16),
            "fm" to MetalNumbers(528, 2, count = 17, stride = 16),
            "fx" to MetalNumbers(800, 4),
            "fk" to MetalNumbers(816, 3),
            "fN" to MetalNumbers(832, 4),
            "fC" to MetalNumbers(848, 4, count = 2, stride = 16),
            "fW" to MetalNumbers(880, 4, count = 2, stride = 16),
            "fS" to MetalNumbers(912, 3),
            "show" to MetalNumbers(924, 1),
            "head" to MetalNumbers(928, 4),
        ),
        textures = mapOf("env" to 0, "room" to 1, "irisT" to 2, "noiseT" to 3, "bub" to 5, "cam" to 6, "mask" to 7),
        samplers = mapOf("env" to 0, "room" to 1, "irisT" to 2, "noiseT" to 3, "bub" to 5, "cam" to 6, "mask" to 7),
    )

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xb4a75ada531e142buL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x86a418dce982bbfauL),
        "rows" to MetalProgram(fullVertex, rowsFragment, 0x5bfb003b9dfd5fefuL),
        "iris" to MetalProgram(fullVertex, irisFragment, 0x14ecb8722883a773uL),
        "mirror" to MetalProgram(mirrorVertex, mirrorFragment, 0x4026a7431996048euL),
        "mouth" to MetalProgram(mouthVertex, mouthFragment, 0x729a9bbabde57960uL),
        "face" to MetalProgram(faceVertex, faceFragment, 0xbbff8ff475f914e3uL),
        "bubbles" to MetalProgram(fullVertex, bubblesFragment, 0x5c20ba45335b7989uL),
        "fleck" to MetalProgram(fleckVertex, fleckFragment, 0xd683f600a91bbe2cuL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xbfa7d47fc19bc0abuL),
        "room" to MetalProgram(fullVertex, roomFragment, 0xf12ae22c35f4957auL),
        "rows" to MetalProgram(fullVertex, rowsFragment, 0xe80a3ef55144d96fuL),
        "iris" to MetalProgram(fullVertex, irisFragment, 0xb2a371a50ddc60f3uL),
        "mirror" to MetalProgram(mirrorVertex, mirrorFragment, 0xaaf6e18fe7d69dceuL),
        "mouth" to MetalProgram(mouthVertex, mouthFragment, 0xbf45fe6e517a83bcuL),
        "face" to MetalProgram(faceVertexLight, faceFragmentLight, 0xd65c449785f941afuL),
        "bubbles" to MetalProgram(fullVertex, bubblesFragment, 0x8ae6d58bd27ba609uL),
        "fleck" to MetalProgram(fleckVertex, fleckFragment, 0xe50e962cd884e100uL),
    )
}
