package n7.bondcast.faces

/**
 * [GumShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.
 */
internal object GumMetalShaders {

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

    private const val LIGHT_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 cheeks[4];
};

struct lightFragment_out
{
    float4 o [[color(0)]];
};

fragment lightFragment_out lightFragment(constant Numbers& _15 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]], float4 gl_FragCoord [[position]])
{
    lightFragment_out out = {};
    float4 k = _15.cheeks[int(gl_FragCoord.x)];
    float3 a = env.sample(envSmplr, k.xy, level(2.0)).xyz;
    float3 b = env.sample(envSmplr, k.zw, level(2.0)).xyz;
    float la = dot(a, float3(0.300000011920928955078125, 0.60000002384185791015625, 0.100000001490116119384765625));
    float lb = dot(b, float3(0.300000011920928955078125, 0.60000002384185791015625, 0.100000001490116119384765625));
    float m = fast::max(la, lb);
    float side = fast::clamp(((lb - la) / ((la + lb) + 0.0500000007450580596923828125)) * 2.5, -1.0, 1.0);
    float3 room = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    room *= room;
    float3 c = mix(room, fast::max(a * a, b * b), float3(0.3499999940395355224609375));
    c /= float3(fast::max(fast::max(c.x, c.y), fast::max(c.z, 0.0199999995529651641845703125)));
    out.o = float4(c * fast::clamp(((m * m) * 3.5) + 0.20000000298023223876953125, 0.17000000178813934326171875, 1.35000002384185791015625), side);
    return out;
}
"""

    private val lightFragment = MetalStage(
        text = LIGHT_FRAGMENT,
        entry = "lightFragment",
        size = 64,
        numbers = mapOf(
            "cheeks" to MetalNumbers(0, 4, count = 4, stride = 16),
        ),
        textures = mapOf("env" to 0),
        samplers = mapOf("env" to 0),
    )

    private const val RELIEF_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 seed;
    float2 form;
};

struct reliefFragment_out
{
    float4 o [[color(0)]];
};

struct reliefFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float4 N(thread const float2& p, texture2d<float> noiseT, sampler noiseTSmplr, constant Numbers& _104)
{
    return noiseT.sample(noiseTSmplr, (p + _104.seed.xy), level(0.0));
}

static inline __attribute__((always_inline))
float2 h2(thread float2& p)
{
    p = fract(p * float2(0.103100001811981201171875, 0.10300000011920928955078125));
    p += float2(dot(p, p.yx + float2(33.3300018310546875)));
    return fract(float2((p.x + p.y) * p.y, ((p.x * 2.0) + p.y) * p.x));
}

static inline __attribute__((always_inline))
float ridge(thread const float& n, thread const float& w)
{
    float a = abs(n - 0.5) * 2.0;
    return exp(((-a) * a) / (w * w));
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

fragment reliefFragment_out reliefFragment(reliefFragment_in in [[stage_in]], constant Numbers& _104 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], sampler noiseTSmplr [[sampler(0)]])
{
    reliefFragment_out out = {};
    float2 p0 = float2((in.uv.x - 0.5) * 0.959999978542327880859375, mix(-0.560000002384185791015625, 0.3400000035762786865234375, in.uv.y));
    float2 param = (p0 * 0.89999997615814208984375) + float2(0.12999999523162841796875);
    float2 param_1 = (p0 * 3.099999904632568359375) + float2(0.4000000059604644775390625);
    float2 p = (p0 + ((N(param, noiseT, noiseTSmplr, _104).xy - float2(0.5)) * 0.07500000298023223876953125)) + ((N(param_1, noiseT, noiseTSmplr, _104).zw - float2(0.5)) * 0.01600000075995922088623046875);
    float2 q = (p - float2(_104.form.y * 0.100000001490116119384765625, -0.06800000369548797607421875)) / float2(1.15999996662139892578125, 1.0);
    q.y += (q.x * _104.form.y);
    float r = length(q);
    float2 e = q / float2(fast::max(r, 9.9999997473787516355514526367188e-05));
    float2 param_2 = (e * 0.10999999940395355224609375) + float2(0.310000002384185791015625);
    float lobe = N(param_2, noiseT, noiseTSmplr, _104).x;
    float2 param_3 = (e * 0.20999999344348907470703125) + float2(0.670000016689300537109375);
    float tongue = N(param_3, noiseT, noiseTSmplr, _104).y;
    float2 param_4 = (e * 0.519999980926513671875) + float2(0.10999999940395355224609375);
    float fringe = N(param_4, noiseT, noiseTSmplr, _104).z;
    float2 param_5 = (e * 0.3300000131130218505859375) + float2(0.829999983310699462890625);
    float rho = ((((_104.form.x + (0.12999999523162841796875 * (lobe - 0.5))) + (0.14499999582767486572265625 * (tongue - 0.5))) + (0.085000000894069671630859375 * smoothstep(0.60000002384185791015625, 0.949999988079071044921875, N(param_5, noiseT, noiseTSmplr, _104).w))) + (0.02999999932944774627685546875 * (fringe - 0.5))) + (0.0350000001490116119384765625 * smoothstep(0.20000000298023223876953125, 0.89999997615814208984375, -e.y));
    float d = (rho - r) * 0.800000011920928955078125;
    float dh = 9.0;
    for (int l = 0; l < 2; l++)
    {
        float sc = (l == 0) ? 6.5 : 14.0;
        float2 g = (p * sc) + float2(float(l) * 7.30000019073486328125);
        float2 c = floor(g);
        for (int y = -1; y <= 1; y++)
        {
            for (int x = -1; x <= 1; x++)
            {
                float2 i = c + float2(float(x), float(y));
                float2 param_6 = (i + float2(3.7000000476837158203125)) + _104.seed.zw;
                float2 _359 = h2(param_6);
                float2 a = _359;
                float2 param_7 = (i + float2(19.1000003814697265625)) + _104.seed.zw;
                float2 _370 = h2(param_7);
                float2 b = _370;
                float rr = fast::max(b.x - ((l == 0) ? 0.7400000095367431640625 : 0.89999997615814208984375), 0.0) * ((l == 0) ? 1.25 : 1.2999999523162841796875);
                if (rr <= 0.0)
                {
                    continue;
                }
                float2 v = g - ((i + float2(0.20000000298023223876953125)) + (a * 0.60000002384185791015625));
                v *= float2x2(float2(0.949999988079071044921875, 0.310000002384185791015625), float2(-0.310000002384185791015625, 0.949999988079071044921875));
                v.x *= mix(1.0, 1.7000000476837158203125, b.y);
                dh = fast::min(dh, ((length(v) - rr) / sc) / 1.25);
            }
        }
    }
    d = fast::min(d, dh);
    float2 param_8 = (p0 * 0.800000011920928955078125) + float2(0.769999980926513671875);
    float2 ey = ((float2(abs(p0.x), p0.y) - float2(0.2150000035762786865234375, -0.430000007152557373046875)) + ((N(param_8, noiseT, noiseTSmplr, _104).xy - float2(0.5)) * float2(0.100000001490116119384765625, 0.0900000035762786865234375))) / float2(1.4500000476837158203125, 0.85000002384185791015625);
    float2 param_9 = (p0 * 0.550000011920928955078125) + float2(0.300000011920928955078125);
    float2 param_10 = p0 * 3.400000095367431640625;
    float de = (((length(ey) - 0.119999997317790985107421875) - (0.0500000007450580596923828125 * (N(param_9, noiseT, noiseTSmplr, _104).w - 0.5))) - (0.039999999105930328369140625 * (fringe - 0.5))) - (0.02999999932944774627685546875 * (N(param_10, noiseT, noiseTSmplr, _104).x - 0.5));
    float hh = fast::max(0.0500000007450580596923828125 - abs(d - de), 0.0) / 0.0500000007450580596923828125;
    d = fast::min(d, de) - ((hh * hh) * 0.012500000186264514923095703125);
    float2 param_11 = ((e * 0.2700000107288360595703125) + (float2(0.1599999964237213134765625, 0.10999999940395355224609375) * r)) + float2(0.0500000007450580596923828125);
    float param_12 = N(param_11, noiseT, noiseTSmplr, _104).y;
    float param_13 = 0.3400000035762786865234375;
    float f1 = ridge(param_12, param_13) * smoothstep(0.07999999821186065673828125, 0.2199999988079071044921875, r);
    float2 param_14 = (p * 0.62000000476837158203125) + float2(0.20999999344348907470703125);
    float param_15 = N(param_14, noiseT, noiseTSmplr, _104).x;
    float param_16 = 0.2199999988079071044921875;
    float f2 = ridge(param_15, param_16);
    float2 param_17 = p * 1.10000002384185791015625;
    float2 param_18 = ((p * 2.2999999523162841796875) + (N(param_17, noiseT, noiseTSmplr, _104).xy * 0.3499999940395355224609375)) + float2(0.699999988079071044921875);
    float param_19 = N(param_18, noiseT, noiseTSmplr, _104).z;
    float param_20 = 0.17000000178813934326171875;
    float f3 = ridge(param_19, param_20);
    float2 param_21 = ((e * 0.85000002384185791015625) + (float2(0.300000011920928955078125, 0.20000000298023223876953125) * r)) + float2(0.4000000059604644775390625);
    float param_22 = N(param_21, noiseT, noiseTSmplr, _104).w;
    float param_23 = 0.23999999463558197021484375;
    float param_24 = 0.0900000035762786865234375;
    float param_25 = 0.0;
    float param_26 = d;
    float f4 = (ridge(param_22, param_23) * stepDown(param_24, param_25, param_26)) * smoothstep(0.07999999821186065673828125, 0.1599999964237213134765625, r);
    float fold = fast::max(fast::max(f1 * 0.800000011920928955078125, f2 * 0.75), f3 * 0.1599999964237213134765625) + (f4 * 0.300000011920928955078125);
    float taut = exp((-dot(p - float2(0.0, -0.23499999940395355224609375), p - float2(0.0, -0.23499999940395355224609375))) / 0.00449999980628490447998046875);
    float2 param_27 = (p * 0.85000002384185791015625) + float2(0.5);
    float thick = mix(0.039999999105930328369140625, 1.0, smoothstep(0.300000011920928955078125, 0.800000011920928955078125, N(param_27, noiseT, noiseTSmplr, _104).y)) * (1.0 - (0.64999997615814208984375 * taut));
    float param_28 = (d - 0.00850000046193599700927734375) / 0.0074999998323619365692138671875;
    float rim = exp(-sq(param_28));
    float body = 1.0 - exp((-fast::max(d, 0.0)) / 0.00999999977648258209228515625);
    float2 param_29 = p * 3.099999904632568359375;
    float h = (((body * (0.3400000035762786865234375 + (0.20000000298023223876953125 * thick))) + (rim * 0.300000011920928955078125)) + (((fold * 0.4199999868869781494140625) * body) * (1.0 - (0.60000002384185791015625 * taut)))) + (((N(param_29, noiseT, noiseTSmplr, _104).x - 0.5) * 0.100000001490116119384765625) * body);
    float air = 0.0;
    float2 g_1 = p * 52.0;
    float2 c_1 = floor(g_1);
    for (int y_1 = -1; y_1 <= 1; y_1++)
    {
        for (int x_1 = -1; x_1 <= 1; x_1++)
        {
            float2 i_1 = c_1 + float2(float(x_1), float(y_1));
            float2 param_30 = (i_1 + float2(41.0)) + _104.seed.zw;
            float2 _722 = h2(param_30);
            float2 a_1 = _722;
            float2 param_31 = (i_1 + float2(77.0)) + _104.seed.zw;
            float2 _733 = h2(param_31);
            float2 b_1 = _733;
            if (b_1.x < 0.800000011920928955078125)
            {
                continue;
            }
            float v_1 = length(g_1 - ((i_1 + float2(0.20000000298023223876953125)) + (a_1 * 0.60000002384185791015625))) / (0.1599999964237213134765625 + (0.3400000035762786865234375 * b_1.y));
            air = fast::max(air, 1.0 - smoothstep(0.550000011920928955078125, 1.0, v_1));
        }
    }
    out.o = float4(d, h + ((air * 0.100000001490116119384765625) * body), fast::clamp(((0.62000000476837158203125 * thick) + (rim * 0.75)) + (fold * 0.62000000476837158203125), 0.0, 1.7999999523162841796875) * body, air);
    return out;
}
"""

    private val reliefFragment = MetalStage(
        text = RELIEF_FRAGMENT,
        entry = "reliefFragment",
        size = 32,
        numbers = mapOf(
            "seed" to MetalNumbers(0, 4),
            "form" to MetalNumbers(16, 2),
        ),
        textures = mapOf("noiseT" to 0),
        samplers = mapOf("noiseT" to 0),
    )

    private const val PICTURE_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"
#pragma clang diagnostic ignored "-Wmissing-braces"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

template<typename T, uint Num>
struct spvUnsafeArray
{
    T elements[Num ? Num : 1];
    
    thread T& operator [] (size_t pos) thread
    {
        return elements[pos];
    }
    constexpr const thread T& operator [] (size_t pos) const thread
    {
        return elements[pos];
    }
    
    device T& operator [] (size_t pos) device
    {
        return elements[pos];
    }
    constexpr const device T& operator [] (size_t pos) const device
    {
        return elements[pos];
    }
    
    constexpr const constant T& operator [] (size_t pos) const constant
    {
        return elements[pos];
    }
    
    threadgroup T& operator [] (size_t pos) threadgroup
    {
        return elements[pos];
    }
    constexpr const threadgroup T& operator [] (size_t pos) const threadgroup
    {
        return elements[pos];
    }
};

struct Numbers
{
    int4 slot[4];
};

struct pictureVertex_out
{
    float2 uv [[user(locn0)]];
    float4 lit_0 [[user(locn1)]];
    float4 lit_1 [[user(locn2)]];
    float4 lit_2 [[user(locn3)]];
    float4 lit_3 [[user(locn4)]];
    float3 amb [[user(locn5)]];
    float4 gl_Position [[position]];
};

vertex pictureVertex_out pictureVertex(constant Numbers& _53 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], uint gl_VertexID [[vertex_id]])
{
    pictureVertex_out out = {};
    spvUnsafeArray<float4, 4> lit = {};
    float2 p = float2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    out.uv = p;
    for (int i = 0; i < 4; i++)
    {
        lit[i] = lightT.read(uint2(int2(_53.slot[i].x, 0)), 0);
    }
    out.amb = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    out.amb *= out.amb;
    out.gl_Position = float4((p * 2.0) - float2(1.0), 0.0, 1.0);
    out.lit_0 = lit[0];
    out.lit_1 = lit[1];
    out.lit_2 = lit[2];
    out.lit_3 = lit[3];
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val pictureVertex = MetalStage(
        text = PICTURE_VERTEX,
        entry = "pictureVertex",
        size = 64,
        numbers = mapOf(
            "slot" to MetalNumbers(0, 1, count = 4, stride = 16),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
    )

    private const val PICTURE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"
#pragma clang diagnostic ignored "-Wmissing-braces"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

template<typename T, uint Num>
struct spvUnsafeArray
{
    T elements[Num ? Num : 1];
    
    thread T& operator [] (size_t pos) thread
    {
        return elements[pos];
    }
    constexpr const thread T& operator [] (size_t pos) const thread
    {
        return elements[pos];
    }
    
    device T& operator [] (size_t pos) device
    {
        return elements[pos];
    }
    constexpr const device T& operator [] (size_t pos) const device
    {
        return elements[pos];
    }
    
    constexpr const constant T& operator [] (size_t pos) const constant
    {
        return elements[pos];
    }
    
    threadgroup T& operator [] (size_t pos) threadgroup
    {
        return elements[pos];
    }
    constexpr const threadgroup T& operator [] (size_t pos) const threadgroup
    {
        return elements[pos];
    }
};

struct Numbers
{
    float2 size;
    float2 envK;
    int faces;
    float4 fO[4];
    float4 fA[4];
    float4 fJ[4];
    float4 fK[4];
    float4 ball[4];
    float4 oval[4];
};

struct pictureFragment_out
{
    float4 o [[color(0)]];
};

struct pictureFragment_in
{
    float2 uv [[user(locn0)]];
    float4 lit_0 [[user(locn1), flat]];
    float4 lit_1 [[user(locn2), flat]];
    float4 lit_2 [[user(locn3), flat]];
    float4 lit_3 [[user(locn4), flat]];
};

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float2 warp(thread float2& P, thread float& hole, constant Numbers& _91)
{
    float2 b = fast::min(P, _91.size - P) / float2(fast::min(_91.size.x, _91.size.y));
    float edge = smoothstep(0.0, 0.070000000298023223876953125, fast::min(b.x, b.y));
    hole = 0.0;
    float2 P0 = P;
    float _219;
    float _243;
    float _441;
    float _489;
    for (int i = 0; i < 4; i++)
    {
        if (i >= _91.faces)
        {
            break;
        }
        float2 O = _91.fO[i].xy;
        float S = _91.fO[i].z;
        float2 ex = _91.fA[i].xy;
        float2 ey = float2(-ex.y, ex.x);
        float2 d = (P - O) / float2(S);
        if (dot(d, d) > 0.550000011920928955078125)
        {
            continue;
        }
        float2 q = float2(dot(d, ex), dot(d, ey));
        float4 K = _91.fK[i];
        float out0 = 1.0 - smoothstep(0.3499999940395355224609375, 0.550000011920928955078125, dot(d, d));
        float wl = _91.fA[i].z;
        float wr = _91.fA[i].w;
        float w = (q.x >= 0.0) ? wr : wl;
        if (q.x >= 0.0)
        {
            _219 = _91.fJ[i].w;
        }
        else
        {
            _219 = _91.fJ[i].z;
        }
        float c = _219;
        for (int n = 0; n < 2; n++)
        {
            if (n == 0)
            {
                _243 = (-wl) * 2.25;
            }
            else
            {
                _243 = wr * 2.25;
            }
            float2 e = q - float2(_243, 0.0);
            float g = exp((-dot(e, e)) / 0.013500000350177288055419921875);
            q -= (e * fast::clamp((0.4000000059604644775390625 * K.y) * g, -0.300000011920928955078125, 0.449999988079071044921875));
        }
        q *= (1.0 + (((0.1599999964237213134765625 * K.z) * exp((-dot(q, q)) / 0.054999999701976776123046875)) * out0));
        float py = q.y - _91.fO[i].w;
        float g_1 = exp((((-q.x) * q.x) / ((w * w) * 2.900000095367431640625)) - ((py * py) / 0.0062000001780688762664794921875));
        q.x *= (1.0 + (((0.800000011920928955078125 * K.x) * g_1) * fast::min(0.7200000286102294921875 + (2.0 * abs(py)), 0.89999997615814208984375)));
        float tp = fast::min(abs(q.x) / w, 1.0);
        q.y = _91.fO[i].w + (py * ((1.0 - ((0.2599999904632568359375 * K.x) * g_1)) + ((((1.10000002384185791015625 * K.x) * g_1) * tp) * tp)));
        float x = abs(q.x);
        float t = fast::min(x / w, 1.0);
        float raise = ((((c - _91.fO[i].w) * K.w) * t) * t) * (1.0 - smoothstep(w, w * 2.400000095367431640625, x));
        float seam = mix(_91.fO[i].w, c, t * t) - raise;
        float y = q.y - seam;
        float a = abs(y);
        float J = _91.fJ[i].x;
        float m = fast::max(1.0 - ((x / w) * (x / w)), 0.0);
        if (J < 0.0)
        {
            _441 = m * (2.0 - m);
        }
        else
        {
            _441 = m * (1.5499999523162841796875 - (0.550000011920928955078125 * m));
        }
        float p = _441;
        float up = ((0.2800000011920928955078125 * J) * p) * (1.0 - smoothstep(0.0199999995529651641845703125, 0.1599999964237213134765625, a));
        float dn = ((0.7200000286102294921875 * J) * p) * (1.0 - smoothstep(0.0500000007450580596923828125, 0.300000011920928955078125, a));
        float v = a - ((y < 0.0) ? up : dn);
        if (J > 0.0)
        {
            float param = 1.2000000476837158203125;
            float param_1 = -1.2000000476837158203125;
            float param_2 = v * S;
            _489 = (stepDown(param, param_1, param_2) * smoothstep(0.0, 0.02999999932944774627685546875, J)) * smoothstep(0.0, 0.1500000059604644775390625, m);
        }
        else
        {
            _489 = 0.0;
        }
        hole = fast::max(hole, _489);
        q.y = (seam + (sign(y) * fast::max(v, 0.0))) + (raise * (1.0 - smoothstep(0.0199999995529651641845703125, 0.20000000298023223876953125, a)));
        P = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    return mix(P0, P, float2(edge));
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _91 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]])
{
    pictureFragment_out out = {};
    spvUnsafeArray<float4, 4> lit = {};
    lit[0] = in.lit_0;
    lit[1] = in.lit_1;
    lit[2] = in.lit_2;
    lit[3] = in.lit_3;
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _91.size;
    float2 param = P;
    float param_1;
    float2 _567 = warp(param, param_1, _91);
    float hole = param_1;
    float2 Q = _567;
    float3 param_2 = cam.sample(camSmplr, float2(Q.x / _91.size.x, 1.0 - (Q.y / _91.size.y))).xyz;
    float3 c = lin(param_2);
    float2 param_3 = in.uv;
    float param_4 = 5.0;
    c = mix(c, (envAt(param_3, param_4, env, envSmplr) * float3(0.0599999986588954925537109375, 0.0130000002682209014892578125, 0.01200000010430812835693359375)) + float3(0.00120000005699694156646728515625, 0.00039999998989515006542205810546875, 0.00039999998989515006542205810546875), float3(hole));
    for (int i = 0; i < 4; i++)
    {
        if (i >= _91.faces)
        {
            break;
        }
        float4 B = _91.ball[i];
        if (B.w <= 0.0)
        {
            continue;
        }
        float2 v = (P - B.xy) - (float2((-lit[i].w) * 0.300000011920928955078125, 0.2599999904632568359375) * B.z);
        float s = B.w * (1.0 - smoothstep(0.449999988079071044921875, 1.41999995708465576171875, length(v) / B.z));
        float a = B.w * (1.0 - smoothstep(0.550000011920928955078125, 1.17999994754791259765625, length(P - B.xy) / B.z));
        float2 fv = float2(dot(P - _91.oval[i].xy, _91.fA[i].xy), dot(P - _91.oval[i].xy, float2(-_91.fA[i].y, _91.fA[i].x))) / _91.oval[i].zw;
        float on = 1.0 - smoothstep(0.800000011920928955078125, 1.12000000476837158203125, length(fv));
        s *= on;
        a *= on;
        c *= (float3(1.0) - (float3(0.7200000286102294921875, 1.0, 0.939999997615814208984375) * (s * 0.60000002384185791015625)));
        c *= (float3(1.0) - (float3(0.60000002384185791015625, 1.0, 0.89999997615814208984375) * (a * 0.2199999988079071044921875)));
    }
    out.o = float4(sqrt(fast::max(c, float3(0.0))), 1.0);
    return out;
}
"""

    private val pictureFragment = MetalStage(
        text = PICTURE_FRAGMENT,
        entry = "pictureFragment",
        size = 416,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "faces" to MetalNumbers(16, 1),
            "fO" to MetalNumbers(32, 4, count = 4, stride = 16),
            "fA" to MetalNumbers(96, 4, count = 4, stride = 16),
            "fJ" to MetalNumbers(160, 4, count = 4, stride = 16),
            "fK" to MetalNumbers(224, 4, count = 4, stride = 16),
            "ball" to MetalNumbers(288, 4, count = 4, stride = 16),
            "oval" to MetalNumbers(352, 4, count = 4, stride = 16),
        ),
        textures = mapOf("cam" to 0, "env" to 1),
        samplers = mapOf("cam" to 0, "env" to 1),
    )

    private const val WEB_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    int slot;
};

struct webVertex_out
{
    float4 t [[user(locn0)]];
    float2 z [[user(locn1)]];
    float4 k [[user(locn2)]];
    float3 amb [[user(locn3)]];
    float4 gl_Position [[position]];
};

struct webVertex_in
{
    float4 a [[attribute(0)]];
    float2 b [[attribute(1)]];
};

vertex webVertex_out webVertex(webVertex_in in [[stage_in]], constant Numbers& _28 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]])
{
    webVertex_out out = {};
    out.t = in.a;
    out.z = in.b;
    out.k = lightT.read(uint2(int2(_28.slot, 0)), 0);
    out.amb = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    out.amb *= out.amb;
    out.gl_Position = float4(((in.a.x / _28.size.x) * 2.0) - 1.0, 1.0 - ((in.a.y / _28.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val webVertex = MetalStage(
        text = WEB_VERTEX,
        entry = "webVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "slot" to MetalNumbers(8, 1),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 2)),
    )

    private const val WEB_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float S;
    float on;
    float seed;
    float wear;
    float born;
};

struct webFragment_out
{
    float4 o [[color(0)]];
};

struct webFragment_in
{
    float4 t [[user(locn0)]];
    float2 z [[user(locn1)]];
    float4 k [[user(locn2), flat]];
    float3 amb [[user(locn3), flat]];
};

static inline __attribute__((always_inline))
float lodOf(thread const float& f)
{
    return fast::max(log2(f) + 8.0, 0.0);
}

static inline __attribute__((always_inline))
float2 h2(thread float2& p)
{
    p = fract(p * float2(0.103100001811981201171875, 0.10300000011920928955078125));
    p += float2(dot(p, p.yx + float2(33.3300018310546875)));
    return fract(float2((p.x + p.y) * p.y, ((p.x * 2.0) + p.y) * p.x));
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr, constant Numbers& _150)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float2 param_2 = u + ((float2(R.x, -R.y) * 0.25) * _150.envK);
    float param_3 = l + 0.800000011920928955078125;
    e = (e * 0.75) + (envAt(param_2, param_3, env, envSmplr) * 0.25);
    float3 param_4 = e;
    float m = lum(param_4);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment webFragment_out webFragment(webFragment_in in [[stage_in]], constant Numbers& _150 [[buffer(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], float4 gl_FragCoord [[position]])
{
    webFragment_out out = {};
    if (in.z.y < 0.5)
    {
        discard_fragment();
    }
    float param = 1.0 / _150.S;
    float l0 = lodOf(param);
    float px = in.t.z / _150.S;
    float y = in.t.w;
    float e = abs((y * 2.0) - 1.0);
    float2 g = float2((((px * 21.0) + ((noiseT.sample(noiseTSmplr, float2((px * 0.89999997615814208984375) + _150.seed, y * 0.100000001490116119384765625), level(l0)).x - 0.5) * 1.89999997615814208984375)) + ((y - 0.5) * 0.89999997615814208984375)) + (_150.seed * 17.0), ((y * 1.35000002384185791015625) + ((noiseT.sample(noiseTSmplr, float2((px * 1.10000002384185791015625) + (_150.seed * 0.699999988079071044921875), 0.4000000059604644775390625), level(l0)).y - 0.5) * 1.2999999523162841796875)) + (_150.seed * 5.0));
    float2 m = float2(_150.S / 21.0, in.z.y / 1.35000002384185791015625);
    float2 c = floor(g);
    float best = 9.0;
    float sum = 0.0;
    float2 n = float2(0.0);
    for (int j = -1; j <= 1; j++)
    {
        for (int i = -1; i <= 1; i++)
        {
            float2 q = c + float2(float(i), float(j));
            float2 param_1 = q + float2(7.099999904632568359375);
            float2 _492 = h2(param_1);
            float2 h = _492;
            float2 param_2 = q + float2(31.700000762939453125);
            float2 _499 = h2(param_2);
            float2 w = _499;
            float2 v = g - ((q + float2(0.1500000059604644775390625)) + (h * 0.699999988079071044921875));
            float at = w.x * 0.5;
            float l = length(v);
            float rr = (smoothstep(at, at + 0.119999997317790985107421875, _150.wear) * (0.300000011920928955078125 + (0.20000000298023223876953125 * w.y))) + (fast::max(_150.wear - at, 0.0) * 0.4199999868869781494140625);
            rr *= (1.0 - (0.550000011920928955078125 * powr(e, 3.0)));
            if (rr <= 0.0)
            {
                continue;
            }
            float d = l - rr;
            float k = exp((-d) * 14.0);
            sum += k;
            n += ((v / float2(fast::max(l, 0.001000000047497451305389404296875))) * k);
            best = fast::min(best, d);
        }
    }
    float _583;
    if (sum > 0.0)
    {
        _583 = (-log(sum)) / 14.0;
    }
    else
    {
        _583 = 9.0;
    }
    float d_1 = _583;
    float2 ns = (n / float2(fast::max(sum, 9.9999999747524270787835121154785e-07))) / m;
    float gl = fast::max(length(ns), 9.9999997473787516355514526367188e-06);
    float q_1 = d_1 / gl;
    ns /= float2(gl);
    if (sum <= 0.0)
    {
        ns = float2(0.0);
    }
    float cov = smoothstep(-0.699999988079071044921875, 0.699999988079071044921875, q_1) * _150.born;
    if (cov < 0.00999999977648258209228515625)
    {
        discard_fragment();
    }
    float w_1 = _150.S * (0.0052000000141561031341552734375 + ((0.006000000052154064178466796875 * e) * e));
    float v_1 = fast::clamp(q_1 / w_1, 0.0, 1.0);
    float rim = (1.0 - v_1) * (1.0 - v_1);
    float param_3 = 3.400000095367431640625 / _150.S;
    float l1 = lodOf(param_3);
    float b0 = noiseT.sample(noiseTSmplr, (g * 0.1599999964237213134765625), level(l1)).x;
    float2 b = float2(b0 - noiseT.sample(noiseTSmplr, ((g * 0.1599999964237213134765625) + float2(0.00999999977648258209228515625, 0.0)), level(l1)).x, b0 - noiseT.sample(noiseTSmplr, ((g * 0.1599999964237213134765625) + float2(0.0, 0.00999999977648258209228515625)), level(l1)).x) * 5.0;
    float3 N = fast::normalize(float3((((-ns.x) * (1.0 - v_1)) * 1.5) + b.x, ((-((((-ns.y) * (1.0 - v_1)) * 1.5) + b.y)) * (-1.0)) - ((y - 0.5) * 0.5), 1.0));
    float param_4 = (v_1 - 0.449999988079071044921875) / 0.4000000059604644775390625;
    float T = (0.319999992847442626953125 + (1.0 * exp(-sq(param_4)))) + (((0.89999997615814208984375 * e) * e) * e);
    float2 u = gl_FragCoord.xy / _150.size;
    float2 param_5 = u;
    float param_6 = 5.0;
    float2 param_7 = u;
    float3 param_8 = N;
    float param_9 = T;
    float3 param_10 = envAt(param_5, param_6, env, envSmplr) * float3(0.070000000298023223876953125, 0.0199999995529651641845703125, 0.0199999995529651641845703125);
    float4 param_11 = in.k;
    float3 param_12 = in.amb;
    float param_13 = mix(0.699999988079071044921875, 1.0, e);
    float3 col = flesh(param_7, param_8, param_9, param_10, param_11, param_12, param_13, env, envSmplr);
    float4 param_14 = in.k;
    float nh = fast::max(dot(N, fast::normalize(keyDir(param_14) + float3(0.0, 0.0, 1.0))), 0.0);
    float2 param_15 = u;
    float3 param_16 = reflect(float3(0.0, 0.0, -1.0), N);
    float param_17 = 3.0;
    col += ((in.k.xyz * ((powr(nh, 90.0) * 0.60000002384185791015625) + (powr(nh, 20.0) * 0.100000001490116119384765625))) + ((mirror(param_15, param_16, param_17, env, envSmplr, _150) * (0.02999999932944774627685546875 + (0.300000011920928955078125 * powr(fast::max(1.0 - N.z, 0.0), 3.0)))) * 0.699999988079071044921875));
    out.o = (((float4(sqrt(fast::max(col, float3(0.0))), 1.0) * cov) * _150.on) * in.z.x) * smoothstep(0.5, 2.5, in.z.y);
    return out;
}
"""

    private val webFragment = MetalStage(
        text = WEB_FRAGMENT,
        entry = "webFragment",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "S" to MetalNumbers(16, 1),
            "on" to MetalNumbers(20, 1),
            "seed" to MetalNumbers(24, 1),
            "wear" to MetalNumbers(28, 1),
            "born" to MetalNumbers(32, 1),
        ),
        textures = mapOf("env" to 1, "noiseT" to 2),
        samplers = mapOf("env" to 1, "noiseT" to 2),
    )

    private const val SKIN_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float4 cheek;
    int slot;
};

struct skinVertex_out
{
    float4 t [[user(locn0)]];
    float3 n [[user(locn1)]];
    float4 k [[user(locn2)]];
    float3 amb [[user(locn3)]];
    float3 skinL [[user(locn4)]];
    float3 skinR [[user(locn5)]];
    float2 u [[user(locn6)]];
    float4 gl_Position [[position]];
};

struct skinVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
    float3 c [[attribute(2)]];
};

vertex skinVertex_out skinVertex(skinVertex_in in [[stage_in]], constant Numbers& _20 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]])
{
    skinVertex_out out = {};
    out.skinL = env.sample(envSmplr, _20.cheek.xy, level(3.0)).xyz;
    out.skinR = env.sample(envSmplr, _20.cheek.zw, level(3.0)).xyz;
    out.skinL *= out.skinL;
    out.skinR *= out.skinR;
    out.t = in.b;
    out.n = in.c;
    out.k = lightT.read(uint2(int2(_20.slot, 0)), 0);
    out.amb = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    out.amb *= out.amb;
    out.u = float2(in.a.z / _20.size.x, 1.0 - (in.a.w / _20.size.y));
    out.gl_Position = float4(((in.a.x / _20.size.x) * 2.0) - 1.0, 1.0 - ((in.a.y / _20.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val skinVertex = MetalStage(
        text = SKIN_VERTEX,
        entry = "skinVertex",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "cheek" to MetalNumbers(16, 4),
            "slot" to MetalNumbers(32, 1),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 3)),
    )

    private const val SKIN_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float S;
    float show;
    float sl;
    float time;
    float flip;
    float seen;
};

struct skinFragment_out
{
    float4 o [[color(0)]];
};

struct skinFragment_in
{
    float4 t [[user(locn0)]];
    float3 n [[user(locn1)]];
    float4 k [[user(locn2), flat]];
    float3 amb [[user(locn3), flat]];
    float3 skinL [[user(locn4), flat]];
    float3 skinR [[user(locn5), flat]];
    float2 u [[user(locn6)]];
};

static inline __attribute__((always_inline))
float2 place(thread float2& p, thread float& s, constant Numbers& _149, texture2d<float> noiseT, sampler noiseTSmplr)
{
    p.x *= _149.flip;
    float r = length(p);
    float2 e = p / float2(fast::max(r, 9.9999997473787516355514526367188e-05));
    float lag = noiseT.sample(noiseTSmplr, ((e * 0.20999999344348907470703125) + float2(0.670000016689300537109375)), level(0.0)).y;
    float s2 = 1.0 - smoothstep(0.100000001490116119384765625 + (0.3400000035762786865234375 * lag), 0.62000000476837158203125 + (0.37999999523162841796875 * lag), _149.sl);
    s = fast::max(s2, 0.0199999995529651641845703125);
    p /= float2(s);
    p.y -= ((0.017999999225139617919921875 * smoothstep(2.7000000476837158203125, 4.19999980926513671875, _149.time)) * (0.300000011920928955078125 + (1.39999997615814208984375 * lag)));
    return float2((p.x / 0.959999978542327880859375) + 0.5, (p.y + 0.560000002384185791015625) / 0.89999997615814208984375);
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float hairAt(thread const float3& here, thread const float3& around, thread const float3& skin)
{
    float3 param = here;
    float a = lum(param);
    float3 param_1 = around;
    float b = lum(param_1) + 0.0030000000260770320892333984375;
    float streak = smoothstep(0.20000000298023223876953125, 0.550000011920928955078125, abs(a - b) / b);
    float3 param_2 = skin;
    float dark = 1.0 - smoothstep(0.100000001490116119384765625, 0.300000011920928955078125, b / (lum(param_2) + 0.0030000000260770320892333984375));
    float3 p = around / float3(((around.x + around.y) + around.z) + 0.0030000000260770320892333984375);
    float3 q = skin / float3(((skin.x + skin.y) + skin.z) + 0.0030000000260770320892333984375);
    return fast::max(streak, fast::max(dark, smoothstep(0.100000001490116119384765625, 0.20000000298023223876953125, length(p - q))));
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float lodOf(thread const float& f)
{
    return fast::max(log2(f) + 8.0, 0.0);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr, constant Numbers& _149)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float2 param_2 = u + ((float2(R.x, -R.y) * 0.25) * _149.envK);
    float param_3 = l + 0.800000011920928955078125;
    e = (e * 0.75) + (envAt(param_2, param_3, env, envSmplr) * 0.25);
    float3 param_4 = e;
    float m = lum(param_4);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment skinFragment_out skinFragment(skinFragment_in in [[stage_in]], constant Numbers& _149 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], texture2d<float> gumT [[texture(3)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], sampler gumTSmplr [[sampler(3)]], float4 gl_FragCoord [[position]])
{
    skinFragment_out out = {};
    float2 gx = dfdx(in.t.xy);
    float2 gy = dfdy(in.t.xy);
    float2 param = in.t.xy;
    float param_1;
    float2 _475 = place(param, param_1, _149, noiseT, noiseTSmplr);
    float s = param_1;
    float2 tx = _475;
    float2 param_2 = in.t.xy + gx;
    float param_3;
    float2 _485 = place(param_2, param_3, _149, noiseT, noiseTSmplr);
    float s3 = param_3;
    float2 dx = _485 - tx;
    float2 param_4 = in.t.xy + gy;
    float param_5;
    float2 _496 = place(param_4, param_5, _149, noiseT, noiseTSmplr);
    s3 = param_5;
    float2 dy = _496 - tx;
    float melt = 1.0 + (7.0 * smoothstep(0.119999997317790985107421875, 0.75, _149.sl));
    float off = ((mix(0.17000000178813934326171875, 0.0, _149.show) - ((0.01200000010430812835693359375 * exp((-(_149.time - 2.7599999904632568359375)) * 9.0)) * step(2.7599999904632568359375, _149.time))) + (0.006000000052154064178466796875 * smoothstep(2.7000000476837158203125, 4.19999980926513671875, _149.time))) + (0.0500000007450580596923828125 * smoothstep(0.3499999940395355224609375, 1.0, _149.sl));
    float4 g = gumT.sample(gumTSmplr, tx, gradient2d(dx * melt, dy * melt));
    float d = ((g.x - off) * _149.S) * s;
    float cov = smoothstep(-0.800000011920928955078125, 0.800000011920928955078125, d);
    float2 lo = (((((-dx) * in.k.w) * 0.75) - (dy * 0.800000011920928955078125)) * _149.S) * 0.00999999977648258209228515625;
    float sh = ((smoothstep(-0.01200000010430812835693359375, 0.00999999977648258209228515625, gumT.sample(gumTSmplr, (tx - (lo * float2(1.0))), gradient2d(dx, dy)).x - off) * 0.12999999523162841796875) + (smoothstep(-0.00999999977648258209228515625, 0.00200000009499490261077880859375, g.x - off) * 0.100000001490116119384765625)) * (1.0 - smoothstep(0.25, 0.60000002384185791015625, _149.sl));
    float edge = smoothstep(0.039999999105930328369140625, 0.2800000011920928955078125, fast::normalize(in.n).z) * in.t.z;
    if (((cov + sh) * edge) < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float2 st = float2(_149.S / 420.0) / _149.size;
    float3 param_6 = cam.sample(camSmplr, (in.u + st)).xyz;
    float3 param_7 = cam.sample(camSmplr, (in.u - st)).xyz;
    float3 here = lin(param_6) + lin(param_7);
    float3 param_8 = cam.sample(camSmplr, (in.u + float2(st.x, -st.y))).xyz;
    float3 param_9 = cam.sample(camSmplr, (in.u - float2(st.x, -st.y))).xyz;
    here = ((here + lin(param_8)) + lin(param_9)) * 0.25;
    float2 param_10 = in.u;
    float param_11 = 1.60000002384185791015625;
    float3 around = envAt(param_10, param_11, env, envSmplr);
    float3 skin = mix(in.skinL, in.skinR, float3(smoothstep(-0.1500000059604644775390625, 0.1500000059604644775390625, in.t.x)));
    float3 param_12 = here;
    float3 param_13 = around;
    float3 param_14 = skin;
    float hair = hairAt(param_12, param_13, param_14);
    float e = 1.60000002384185791015625 * sqrt(melt);
    float2 slope = float2(gumT.sample(gumTSmplr, (tx + (dx * e)), gradient2d(dx * melt, dy * melt)).y - gumT.sample(gumTSmplr, (tx - (dx * e)), gradient2d(dx * melt, dy * melt)).y, gumT.sample(gumTSmplr, (tx - (dy * e)), gradient2d(dx * melt, dy * melt)).y - gumT.sample(gumTSmplr, (tx + (dy * e)), gradient2d(dx * melt, dy * melt)).y);
    float A = (_149.S * 0.017999999225139617919921875) * (1.0 + (0.300000011920928955078125 * smoothstep(0.0, 0.60000002384185791015625, _149.sl)));
    float2 grad = (slope * A) / float2(2.0 * e);
    grad /= float2(1.0 + (length(grad) * 0.3499999940395355224609375));
    float3 nf = fast::normalize(in.n);
    float3 N = fast::normalize(float3((nf.xy / float2(fast::max(nf.z, 0.25))) - grad, 1.0));
    float cav = fast::clamp(0.62000000476837158203125 + (g.y * 0.62000000476837158203125), 0.449999988079071044921875, 1.12000000476837158203125);
    float T = (0.1500000059604644775390625 + ((0.949999988079071044921875 * g.z) * g.z)) * (1.0 + (1.7999999523162841796875 * smoothstep(0.100000001490116119384765625, 0.699999988079071044921875, _149.sl)));
    float3 param_15 = cam.sample(camSmplr, (in.u + (((float2(N.x - nf.x, -(N.y - nf.y)) * 0.01400000043213367462158203125) * _149.S) / _149.size))).xyz;
    float3 back = lin(param_15) * (1.0 - (0.100000001490116119384765625 * cav));
    float2 param_16 = in.u;
    float param_17 = 3.599999904632568359375;
    float3 param_18 = envAt(param_16, param_17, env, envSmplr);
    float3 param_19 = fast::max(in.skinL, in.skinR);
    float near = fast::clamp(lum(param_18) / (lum(param_19) + 0.0040000001899898052215576171875), 0.119999997317790985107421875, 1.25);
    float shade = mix(1.0, near, 0.75);
    float2 param_20 = gl_FragCoord.xy / _149.size;
    float3 param_21 = N;
    float param_22 = T;
    float3 param_23 = back;
    float4 param_24 = float4(in.k.xyz * shade, in.k.w);
    float3 param_25 = in.amb * shade;
    float param_26 = cav;
    float3 c = flesh(param_20, param_21, param_22, param_23, param_24, param_25, param_26, env, envSmplr);
    c = mix(c, c * float3(1.10000002384185791015625, 1.15999996662139892578125, 1.13999998569488525390625), float3(g.w * 0.60000002384185791015625));
    float4 param_27 = in.k;
    float3 L = keyDir(param_27);
    float3 H = fast::normalize(L + float3(0.0, 0.0, 1.0));
    float3 L2 = fast::normalize(float3(((-in.k.w) * 0.699999988079071044921875) + 0.1500000059604644775390625, -0.449999988079071044921875, 0.60000002384185791015625));
    float3 H2 = fast::normalize(L2 + float3(0.0, 0.0, 1.0));
    float nh = fast::max(dot(N, H), 0.0);
    float nh2 = fast::max(dot(N, H2), 0.0);
    float f = 0.04500000178813934326171875 + (0.62000000476837158203125 * powr(1.0 - fast::clamp(N.z, 0.0, 1.0), 3.5));
    float param_28 = 2.7999999523162841796875 / _149.S;
    float wet = mix(0.60000002384185791015625, 1.0, noiseT.sample(noiseTSmplr, (tx * 2.7000000476837158203125), level(lodOf(param_28))).y);
    float2 param_29 = gl_FragCoord.xy / _149.size;
    float3 param_30 = reflect(float3(0.0, 0.0, -1.0), N);
    float param_31 = 2.400000095367431640625;
    c += ((((mirror(param_29, param_30, param_31, env, envSmplr, _149) * float3(0.958000004291534423828125, 0.5065000057220458984375, 0.604499995708465576171875)) * f) * cav) * mix(1.0, shade, 0.85000002384185791015625));
    c += ((((in.k.xyz * ((powr(nh, 30.0) * 0.119999997317790985107421875) + ((powr(nh, 190.0) * 1.5) * wet))) + (((mix(in.amb, in.k.xyz, float3(0.3499999940395355224609375)) * powr(nh2, 110.0)) * 0.5) * wet)) * cav) * mix(1.0, shade, 0.60000002384185791015625));
    float beard = smoothstep(-0.1500000059604644775390625, -0.070000000298023223876953125, in.t.y) * (1.0 - smoothstep(0.2199999988079071044921875, 0.3400000035762786865234375, abs(in.t.x)));
    float param_32 = 1.7000000476837158203125 / _149.S;
    float clump = smoothstep(0.4000000059604644775390625, 0.62000000476837158203125, noiseT.sample(noiseTSmplr, ((in.t.xy * 1.7000000476837158203125) + float2(0.20000000298023223876953125)), level(lodOf(param_32))).z);
    cov *= (1.0 - ((hair * mix(0.920000016689300537109375, mix(0.87999999523162841796875, 0.4199999868869781494140625, clump), beard)) * (1.0 - (0.60000002384185791015625 * smoothstep(0.550000011920928955078125, 1.10000002384185791015625, g.z)))));
    sh *= (1.0 - hair);
    out.o = (float4(sqrt(fast::max(c, float3(0.0))) * cov, cov + ((1.0 - cov) * sh)) * edge) * _149.seen;
    return out;
}
"""

    private val skinFragment = MetalStage(
        text = SKIN_FRAGMENT,
        entry = "skinFragment",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "S" to MetalNumbers(16, 1),
            "show" to MetalNumbers(20, 1),
            "sl" to MetalNumbers(24, 1),
            "time" to MetalNumbers(28, 1),
            "flip" to MetalNumbers(32, 1),
            "seen" to MetalNumbers(36, 1),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "noiseT" to 2, "gumT" to 3),
        samplers = mapOf("cam" to 0, "env" to 1, "noiseT" to 2, "gumT" to 3),
    )

    private const val ROPE_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float flip;
    int slot;
};

struct ropeVertex_out
{
    float3 q [[user(locn0)]];
    float4 k [[user(locn1)]];
    float2 ax [[user(locn2)]];
    float3 amb [[user(locn3)]];
    float4 gl_Position [[position]];
};

struct ropeVertex_in
{
    float4 a [[attribute(0)]];
    float3 b [[attribute(1)]];
    float2 root [[attribute(2)]];
};

vertex ropeVertex_out ropeVertex(ropeVertex_in in [[stage_in]], constant Numbers& _31 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> gumT [[texture(2)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler gumTSmplr [[sampler(2)]])
{
    ropeVertex_out out = {};
    out.q = in.b;
    out.q.y *= smoothstep(0.00200000009499490261077880859375, 0.01600000075995922088623046875, gumT.sample(gumTSmplr, float2(((in.root.x * _31.flip) / 0.959999978542327880859375) + 0.5, (in.root.y + 0.560000002384185791015625) / 0.89999997615814208984375), level(1.0)).x);
    if (out.q.y < 0.300000011920928955078125)
    {
        out.q.y = 0.0;
    }
    out.ax = in.a.zw;
    out.k = lightT.read(uint2(int2(_31.slot, 0)), 0);
    out.amb = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    out.amb *= out.amb;
    float _111;
    if (out.q.y > 0.0)
    {
        _111 = out.q.y + 1.0;
    }
    else
    {
        _111 = 0.0;
    }
    float2 p = in.a.xy + ((in.a.zw * in.b.x) * _111);
    out.gl_Position = float4(((p.x / _31.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _31.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val ropeVertex = MetalStage(
        text = ROPE_VERTEX,
        entry = "ropeVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "flip" to MetalNumbers(8, 1),
            "slot" to MetalNumbers(12, 1),
        ),
        textures = mapOf("lightT" to 0, "env" to 1, "gumT" to 2),
        samplers = mapOf("lightT" to 0, "env" to 1, "gumT" to 2),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 3), MetalAttribute("root", 2, 2)),
    )

    private const val ROPE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float S;
    float seen;
};

struct ropeFragment_out
{
    float4 o [[color(0)]];
};

struct ropeFragment_in
{
    float3 q [[user(locn0)]];
    float4 k [[user(locn1), flat]];
    float2 ax [[user(locn2)]];
    float3 amb [[user(locn3), flat]];
};

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr, constant Numbers& _127)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float2 param_2 = u + ((float2(R.x, -R.y) * 0.25) * _127.envK);
    float param_3 = l + 0.800000011920928955078125;
    e = (e * 0.75) + (envAt(param_2, param_3, env, envSmplr) * 0.25);
    float3 param_4 = e;
    float m = lum(param_4);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment ropeFragment_out ropeFragment(ropeFragment_in in [[stage_in]], constant Numbers& _127 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], float4 gl_FragCoord [[position]])
{
    ropeFragment_out out = {};
    float r = in.q.y;
    float d = abs(in.q.x) * (r + 1.0);
    float cov = ((1.0 - smoothstep(r - 0.800000011920928955078125, r + 0.800000011920928955078125, d)) * fast::min(r, 1.0)) * smoothstep(0.0, 0.0900000035762786865234375, in.q.z);
    if (cov < 0.00999999977648258209228515625)
    {
        discard_fragment();
    }
    float v = fast::clamp((in.q.x * (r + 1.0)) / fast::max(r, 0.5), -1.0, 1.0);
    float3 N = fast::normalize(float3((in.ax * v) * 0.949999988079071044921875, sqrt(1.0 - (v * v)) + 0.20000000298023223876953125));
    float T = fast::clamp((r / _127.S) * 110.0, 0.25, 2.0) * (0.4000000059604644775390625 + (0.60000002384185791015625 * sqrt(1.0 - (v * v))));
    float2 u = gl_FragCoord.xy / _127.size;
    float3 param = cam.sample(camSmplr, (u - (((float2(N.x, -N.y) * r) * 0.800000011920928955078125) / _127.size))).xyz;
    float3 back = lin(param);
    float2 param_1 = u;
    float3 param_2 = N;
    float param_3 = T;
    float3 param_4 = back;
    float4 param_5 = in.k;
    float3 param_6 = in.amb;
    float param_7 = 1.0;
    float3 c = flesh(param_1, param_2, param_3, param_4, param_5, param_6, param_7, env, envSmplr);
    float4 param_8 = in.k;
    float nh = fast::max(dot(N, fast::normalize(keyDir(param_8) + float3(0.0, 0.0, 1.0))), 0.0);
    float2 param_9 = u;
    float3 param_10 = reflect(float3(0.0, 0.0, -1.0), N);
    float param_11 = 2.7999999523162841796875;
    c += ((in.k.xyz * ((powr(nh, 110.0) * 0.800000011920928955078125) + (powr(nh, 20.0) * 0.12999999523162841796875))) + (mirror(param_9, param_10, param_11, env, envSmplr, _127) * (0.039999999105930328369140625 + (0.449999988079071044921875 * powr(fast::max(1.0 - N.z, 0.0), 3.0)))));
    out.o = (float4(sqrt(fast::max(c, float3(0.0))), 1.0) * cov) * _127.seen;
    return out;
}
"""

    private val ropeFragment = MetalStage(
        text = ROPE_FRAGMENT,
        entry = "ropeFragment",
        size = 32,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "S" to MetalNumbers(16, 1),
            "seen" to MetalNumbers(20, 1),
        ),
        textures = mapOf("cam" to 0, "env" to 1),
        samplers = mapOf("cam" to 0, "env" to 1),
    )

    private const val BALL_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    int slot;
    float3 M;
    float3 axisX;
    float3 axisY;
    float3 axisZ;
    float4 shape;
    float4 lag;
    float4 jelly;
    float S;
    float time;
    float tremble;
    float lump;
};

struct ballVertex_out
{
    float3 n [[user(locn0)]];
    float3 d [[user(locn1)]];
    float4 s [[user(locn2)]];
    float4 k [[user(locn3)]];
    float3 amb [[user(locn4)]];
    float4 gl_Position [[position]];
};

struct ballVertex_in
{
    float2 a [[attribute(0)]];
};

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float3 at(thread float3& d, constant Numbers& _59)
{
    d = fast::normalize(d);
    float c = d.z;
    float q = length(d.xy);
    float R = _59.shape.x;
    float u = 0.5 + (0.5 * c);
    float w = ((0.01400000043213367462158203125 * sin((d.x * 3.099999904632568359375) + (_59.time * 2.2999999523162841796875))) * sin((d.y * 2.7000000476837158203125) - (_59.time * 1.89999997615814208984375))) + (0.00999999977648258209228515625 * sin(((d.z * 5.0) + (_59.time * 3.099999904632568359375)) + (d.x * 4.0)));
    w += (_59.tremble * ((sin((d.x * 9.0) + (_59.time * 83.0)) * sin((d.y * 8.0) - (_59.time * 71.0))) + (0.60000002384185791015625 * sin((d.z * 13.0) + (_59.time * 97.0)))));
    w += (_59.lump * (((0.100000001490116119384765625 * sin((d.x * 3.599999904632568359375) + 1.0)) * sin(((d.y * 4.0) + (d.z * 3.0)) + 0.60000002384185791015625)) + (0.0350000001490116119384765625 * sin(((d.x * 7.0) - (d.y * 5.0)) + (d.z * 4.0)))));
    w += ((((dot(d.xy, _59.jelly.xy) * d.z) * 1.60000002384185791015625) + (_59.jelly.z * ((d.x * d.x) - (d.y * d.y)))) + (((_59.jelly.w * d.x) * d.y) * 2.0));
    float3 p = float3(0.0, 0.0, (R * 0.930000007152557373046875) + _59.shape.w) + ((d * R) * (1.0 + w));
    float param = -0.5;
    float param_1 = -1.0;
    float param_2 = c;
    float nk = stepDown(param, param_1, param_2);
    p = mix(p, float3(((d.xy / float2(fast::max(q, 0.0040000001899898052215576171875))) * float2(1.25, 0.85000002384185791015625)) * _59.shape.y, (_59.shape.w * 0.20000000298023223876953125) * (1.0 + c)), float3((nk * nk) * (3.0 - (2.0 * nk))));
    float3 g = ((_59.axisX * p.x) + (_59.axisY * p.y)) + (_59.axisZ * p.z);
    g.y += (((_59.shape.z * R) * u) * u);
    float3 _333 = g;
    float2 _335 = _333.xy + (_59.lag.xy * powr(u, 1.2999999523162841796875));
    g.x = _335.x;
    g.y = _335.y;
    g.z -= (((length(_59.lag.xy) * 0.25) * u) * u);
    float2 l = _59.lag.xy / float2(fast::max(R, 1.0));
    float ll = dot(l, l);
    if (ll > 9.9999997473787516355514526367188e-06)
    {
        float2 e = l / float2(sqrt(ll));
        float2 m = g.xy - _59.lag.xy;
        float al = dot(g.xy - (_59.lag.xy * u), e);
        float3 _408 = g;
        float2 _410 = _408.xy + ((((e * al) * fast::min(sqrt(ll), 0.60000002384185791015625)) * 0.300000011920928955078125) * u);
        g.x = _410.x;
        g.y = _410.y;
    }
    g += _59.M;
    float3 _423 = g;
    float _430 = g.z;
    float2 _440 = _59.M.xy + ((_423.xy - _59.M.xy) / float2(fast::max(1.0 - (_430 / (_59.S * 3.099999904632568359375)), 0.300000011920928955078125)));
    g.x = _440.x;
    g.y = _440.y;
    return g;
}

vertex ballVertex_out ballVertex(ballVertex_in in [[stage_in]], constant Numbers& _59 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]])
{
    ballVertex_out out = {};
    float e = 0.01200000010430812835693359375;
    float2 b = float2(fast::min(in.a.x, 3.0499999523162841796875), in.a.y);
    float sx = sin(b.x);
    float cx = cos(b.x);
    float sy = sin(b.y);
    float cy = cos(b.y);
    out.d = float3(sx * cy, sx * sy, cx);
    float3 param = out.d;
    float3 _490 = at(param, _59);
    float3 p = _490;
    float3 param_1 = out.d + (float3(cx * cy, cx * sy, -sx) * e);
    float3 _506 = at(param_1, _59);
    float3 q = _506;
    float3 param_2 = out.d + (float3(-sy, cy, 0.0) * e);
    float3 _517 = at(param_2, _59);
    float3 r = _517;
    out.n = cross(q - p, r - p);
    out.n /= float3(fast::max(length(out.n), 9.9999999747524270787835121154785e-07));
    out.s = float4(p, b.x);
    out.k = lightT.read(uint2(int2(_59.slot, 0)), 0);
    out.amb = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    out.amb *= out.amb;
    out.gl_Position = float4(((p.x / _59.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _59.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val ballVertex = MetalStage(
        text = BALL_VERTEX,
        entry = "ballVertex",
        size = 144,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "slot" to MetalNumbers(8, 1),
            "M" to MetalNumbers(16, 3),
            "axisX" to MetalNumbers(32, 3),
            "axisY" to MetalNumbers(48, 3),
            "axisZ" to MetalNumbers(64, 3),
            "shape" to MetalNumbers(80, 4),
            "lag" to MetalNumbers(96, 4),
            "jelly" to MetalNumbers(112, 4),
            "S" to MetalNumbers(128, 1),
            "time" to MetalNumbers(132, 1),
            "tremble" to MetalNumbers(136, 1),
            "lump" to MetalNumbers(140, 1),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("a", 0, 2)),
    )

    private const val BALL_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    int faces;
    float4 fO[4];
    float4 fA[4];
    float4 fJ[4];
    float4 fK[4];
    float4 shape;
    float S;
    float thin;
    float on;
    float free;
    float corner;
    float4 spot;
    float4 mouth;
    float2 C;
};

struct ballFragment_out
{
    float4 o [[color(0)]];
};

struct ballFragment_in
{
    float3 n [[user(locn0)]];
    float3 d [[user(locn1)]];
    float4 k [[user(locn3), flat]];
    float3 amb [[user(locn4), flat]];
};

static inline __attribute__((always_inline))
float lodOf(thread const float& f)
{
    return fast::max(log2(f) + 8.0, 0.0);
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float2 warp(thread float2& P, thread float& hole, constant Numbers& _176)
{
    float2 b = fast::min(P, _176.size - P) / float2(fast::min(_176.size.x, _176.size.y));
    float edge = smoothstep(0.0, 0.070000000298023223876953125, fast::min(b.x, b.y));
    hole = 0.0;
    float2 P0 = P;
    float _462;
    float _486;
    float _678;
    float _724;
    for (int i = 0; i < 4; i++)
    {
        if (i >= _176.faces)
        {
            break;
        }
        float2 O = _176.fO[i].xy;
        float S = _176.fO[i].z;
        float2 ex = _176.fA[i].xy;
        float2 ey = float2(-ex.y, ex.x);
        float2 d = (P - O) / float2(S);
        if (dot(d, d) > 0.550000011920928955078125)
        {
            continue;
        }
        float2 q = float2(dot(d, ex), dot(d, ey));
        float4 K = _176.fK[i];
        float out0 = 1.0 - smoothstep(0.3499999940395355224609375, 0.550000011920928955078125, dot(d, d));
        float wl = _176.fA[i].z;
        float wr = _176.fA[i].w;
        float w = (q.x >= 0.0) ? wr : wl;
        if (q.x >= 0.0)
        {
            _462 = _176.fJ[i].w;
        }
        else
        {
            _462 = _176.fJ[i].z;
        }
        float c = _462;
        for (int n = 0; n < 2; n++)
        {
            if (n == 0)
            {
                _486 = (-wl) * 2.25;
            }
            else
            {
                _486 = wr * 2.25;
            }
            float2 e = q - float2(_486, 0.0);
            float g = exp((-dot(e, e)) / 0.013500000350177288055419921875);
            q -= (e * fast::clamp((0.4000000059604644775390625 * K.y) * g, -0.300000011920928955078125, 0.449999988079071044921875));
        }
        q *= (1.0 + (((0.1599999964237213134765625 * K.z) * exp((-dot(q, q)) / 0.054999999701976776123046875)) * out0));
        float py = q.y - _176.fO[i].w;
        float g_1 = exp((((-q.x) * q.x) / ((w * w) * 2.900000095367431640625)) - ((py * py) / 0.0062000001780688762664794921875));
        q.x *= (1.0 + (((0.800000011920928955078125 * K.x) * g_1) * fast::min(0.7200000286102294921875 + (2.0 * abs(py)), 0.89999997615814208984375)));
        float tp = fast::min(abs(q.x) / w, 1.0);
        q.y = _176.fO[i].w + (py * ((1.0 - ((0.2599999904632568359375 * K.x) * g_1)) + ((((1.10000002384185791015625 * K.x) * g_1) * tp) * tp)));
        float x = abs(q.x);
        float t = fast::min(x / w, 1.0);
        float raise = ((((c - _176.fO[i].w) * K.w) * t) * t) * (1.0 - smoothstep(w, w * 2.400000095367431640625, x));
        float seam = mix(_176.fO[i].w, c, t * t) - raise;
        float y = q.y - seam;
        float a = abs(y);
        float J = _176.fJ[i].x;
        float m = fast::max(1.0 - ((x / w) * (x / w)), 0.0);
        if (J < 0.0)
        {
            _678 = m * (2.0 - m);
        }
        else
        {
            _678 = m * (1.5499999523162841796875 - (0.550000011920928955078125 * m));
        }
        float p = _678;
        float up = ((0.2800000011920928955078125 * J) * p) * (1.0 - smoothstep(0.0199999995529651641845703125, 0.1599999964237213134765625, a));
        float dn = ((0.7200000286102294921875 * J) * p) * (1.0 - smoothstep(0.0500000007450580596923828125, 0.300000011920928955078125, a));
        float v = a - ((y < 0.0) ? up : dn);
        if (J > 0.0)
        {
            float param = 1.2000000476837158203125;
            float param_1 = -1.2000000476837158203125;
            float param_2 = v * S;
            _724 = (stepDown(param, param_1, param_2) * smoothstep(0.0, 0.02999999932944774627685546875, J)) * smoothstep(0.0, 0.1500000059604644775390625, m);
        }
        else
        {
            _724 = 0.0;
        }
        hole = fast::max(hole, _724);
        q.y = (seam + (sign(y) * fast::max(v, 0.0))) + (raise * (1.0 - smoothstep(0.0199999995529651641845703125, 0.20000000298023223876953125, a)));
        P = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    return mix(P0, P, float2(edge));
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr, constant Numbers& _176)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float2 param_2 = u + ((float2(R.x, -R.y) * 0.25) * _176.envK);
    float param_3 = l + 0.800000011920928955078125;
    e = (e * 0.75) + (envAt(param_2, param_3, env, envSmplr) * 0.25);
    float3 param_4 = e;
    float m = lum(param_4);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment ballFragment_out ballFragment(ballFragment_in in [[stage_in]], constant Numbers& _176 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], float4 gl_FragCoord [[position]])
{
    ballFragment_out out = {};
    float3 N = fast::normalize(in.n);
    float R = _176.shape.x;
    float z = N.z;
    float cov = smoothstep(0.0, 1.5, ((z * z) * 0.5) * R) * step(0.0, z);
    float2 u = gl_FragCoord.xy / _176.size;
    float ex = 0.5 + (0.5 * in.d.z);
    float2 pl = in.d.xy / float2((1.0499999523162841796875 + in.d.z) + (0.3499999940395355224609375 * (1.0 - ex)));
    float2 rd = in.d.xy / float2(fast::max(length(in.d.xy), 0.001000000047497451305389404296875));
    float turn = R * fast::max(length(in.d.xy), 0.0199999995529651641845703125);
    float param = 0.20999999344348907470703125 / R;
    float4 n1 = noiseT.sample(noiseTSmplr, ((pl * 0.20999999344348907470703125) + float2(0.37000000476837158203125)), level(lodOf(param)));
    float param_1 = 0.550000011920928955078125 / R;
    float4 n2 = noiseT.sample(noiseTSmplr, (((pl * 0.519999980926513671875) + (n1.xy * 0.1599999964237213134765625)) + float2(0.10999999940395355224609375)), level(lodOf(param_1)));
    float param_2 = 0.949999988079071044921875;
    float param_3 = 0.3499999940395355224609375;
    float param_4 = ex;
    float fall = stepDown(param_2, param_3, param_4);
    float param_5 = 0.300000011920928955078125 / turn;
    float st = noiseT.sample(noiseTSmplr, (((rd * 0.300000011920928955078125) + (pl * 0.02999999932944774627685546875)) + float2(0.60000002384185791015625)), level(lodOf(param_5))).z;
    float param_6 = 0.75 / turn;
    float st2 = noiseT.sample(noiseTSmplr, ((rd * 0.75) + (pl * 0.0500000007450580596923828125)), level(lodOf(param_6))).x;
    float un = (((0.4000000059604644775390625 + (1.35000002384185791015625 * smoothstep(0.25, 0.85000002384185791015625, n1.z))) + (0.699999988079071044921875 * (n2.x - 0.5))) + (((st - 0.5) * 1.7000000476837158203125) * fall)) + (((st2 - 0.5) * 1.0) * fall);
    un *= mix(1.0, 0.7200000286102294921875 + (0.75 * smoothstep(-0.699999988079071044921875, 0.800000011920928955078125, in.d.y)), _176.thin);
    un = fast::max(un, 0.180000007152557373046875);
    float2 hs = (float2(dfdx(un), -dfdy(un)) * R) * mix(0.054999999701976776123046875, 0.0199999995529651641845703125, _176.thin);
    if (cov <= 0.0)
    {
        discard_fragment();
    }
    float base = mix(2.599999904632568359375, 0.1500000059604644775390625, sqrt(_176.thin));
    float param_7 = 0.4199999868869781494140625;
    float param_8 = 0.0599999986588954925537109375;
    float param_9 = ex;
    float neck = stepDown(param_7, param_8, param_9);
    float T = (base * un) + (neck * 0.800000011920928955078125);
    float2 kn = (float2(gl_FragCoord.x, _176.size.y - gl_FragCoord.y) - _176.C) / (float2(1.7000000476837158203125, 1.14999997615814208984375) * _176.shape.y);
    float kr = length(kn);
    float knot = (exp(((-kr) * kr) * 0.89999997615814208984375) * (0.75 + (0.5 * noiseT.sample(noiseTSmplr, (((kn / float2(fast::max(kr, 0.00999999977648258209228515625))) * 0.5) + float2(0.20000000298023223876953125)), level(1.0)).x))) * smoothstep(0.1500000059604644775390625, 0.5, _176.thin);
    T += (knot * 1.5);
    float3 N0 = N;
    hs /= float2(1.0 + (length(hs) * 2.0));
    N = fast::normalize(float3(N.xy - hs, fast::max(N.z, 0.0199999995529651641845703125)));
    float zz = fast::clamp(N.z, 0.100000001490116119384765625, 1.0);
    float path = fast::min(T / zz, T * 4.5) * mix(1.0, 2.0, _176.thin);
    float bend = powr(1.0 - zz, 2.2000000476837158203125);
    float2 P = ((float2(u.x, 1.0 - u.y) * _176.size) + ((N.xy * R) * (((-0.300000011920928955078125) * bend) - 0.0350000001490116119384765625))) + ((hs * R) * 0.100000001490116119384765625);
    float2 param_10 = P;
    float param_11;
    float2 _1116 = warp(param_10, param_11, _176);
    float hole = param_11;
    float2 Q = _1116;
    float2 cu = float2(Q.x / _176.size.x, 1.0 - (Q.y / _176.size.y));
    float3 param_12 = cam.sample(camSmplr, cu).xyz;
    float3 sharp = lin(param_12);
    float2 param_13 = cu;
    float param_14 = 2.599999904632568359375;
    float3 soft = envAt(param_13, param_14, env, envSmplr);
    float3 back = (mix(sharp, soft, float3(fast::clamp((0.0599999986588954925537109375 + (0.3400000035762786865234375 * path)) + (bend * 0.60000002384185791015625), 0.0, 1.0))) * (1.0 - (hole * 0.89999997615814208984375))) * float3(0.920000016689300537109375, 0.800000011920928955078125, 0.839999973773956298828125);
    float fr = 1.0 - zz;
    float2 param_15 = u;
    float3 param_16 = N;
    float param_17 = path;
    float3 param_18 = back;
    float4 param_19 = in.k;
    float3 param_20 = in.amb;
    float param_21 = 1.0;
    float3 c = flesh(param_15, param_16, param_17, param_18, param_19, param_20, param_21, env, envSmplr);
    c *= mix(float3(1.0), float3(0.800000011920928955078125, 0.519999980926513671875, 0.60000002384185791015625), float3(smoothstep(0.449999988079071044921875, 1.0, fr) * _176.thin));
    float2 g = pl * mix(9.0, 22.0, _176.thin);
    float2 ci = floor(g);
    float air = 0.0;
    for (int y = 0; y < 2; y++)
    {
        for (int x = 0; x < 2; x++)
        {
            float2 i = ci + float2(float(x), float(y));
            float2 a = fract(sin(float2(dot(i, float2(127.09999847412109375, 311.70001220703125)), dot(i, float2(269.5, 183.3000030517578125)))) * 43.757999420166015625);
            if (a.x < 0.7200000286102294921875)
            {
                continue;
            }
            float v = length((g - i) - ((a - float2(0.5)) * 0.4000000059604644775390625)) / (0.070000000298023223876953125 + (0.12999999523162841796875 * a.y));
            air = fast::max(air, (1.0 - smoothstep(0.699999988079071044921875, 1.0, v)) * (0.449999988079071044921875 + (0.550000011920928955078125 * smoothstep(0.20000000298023223876953125, 0.89999997615814208984375, v))));
        }
    }
    float3 param_22 = in.k.xyz;
    c = mix(c, (c * 1.12000000476837158203125) + ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * lum(param_22)) * 0.0500000007450580596923828125), float3((air * 0.550000011920928955078125) * smoothstep(0.1500000059604644775390625, 0.449999988079071044921875, ex)));
    float3 Rr = reflect(float3(0.0, 0.0, -1.0), N);
    float3 Rb = float3((-Rr.xy) * 0.800000011920928955078125, Rr.z);
    float f = 0.04500000178813934326171875 + (0.62000000476837158203125 * powr(fr, 3.599999904632568359375));
    float gl = mix(0.75, 1.0, _176.thin);
    float2 param_23 = u;
    float3 param_24 = Rr;
    float param_25 = mix(2.599999904632568359375, 1.2999999523162841796875, _176.thin);
    c += (((mirror(param_23, param_24, param_25, env, envSmplr, _176) * f) * gl) * 1.25);
    float2 param_26 = u;
    float3 param_27 = Rb;
    float param_28 = 2.599999904632568359375;
    c += (((mirror(param_26, param_27, param_28, env, envSmplr, _176) * (0.02999999932944774627685546875 + ((0.100000001490116119384765625 * fr) * fr))) * exp((-path) * 0.60000002384185791015625)) * _176.thin);
    float4 param_29 = in.k;
    float3 L = keyDir(param_29);
    float3 H = fast::normalize(L + float3(0.0, 0.0, 1.0));
    float3 hx = fast::normalize(cross(float3(0.0, 1.0, 0.0), H));
    float3 hy = cross(H, hx);
    float3 Nh = fast::normalize(mix(N, N0, float3(0.85000002384185791015625)));
    float2 w = float2(dot(Nh, hx), dot(Nh, hy));
    w.x += ((w.y * w.y) * 1.2000000476837158203125);
    float2 b = abs(w) - float2(0.07500000298023223876953125, 0.115000002086162567138671875);
    float box = length(fast::max(b, float2(0.0))) + fast::min(fast::max(b.x, b.y), 0.0);
    float win = 1.0 - smoothstep(-0.01200000010430812835693359375, 0.04500000178813934326171875, box);
    float nh = fast::max(dot(Nh, H), 0.0);
    float3 Lb = fast::normalize(float3((-L.xy) * 0.949999988079071044921875, L.z));
    float3 Hb = fast::normalize(Lb + float3(0.0, 0.0, 1.0));
    float nb = fast::max(dot(Nh, Hb), 0.0);
    c += ((in.k.xyz * ((((win * mix(0.449999988079071044921875, 0.949999988079071044921875, _176.thin)) * (0.75 + (0.25 * n2.y))) + (powr(nh, 22.0) * 0.17000000178813934326171875)) + (powr(nh, 240.0) * 0.800000011920928955078125))) + ((((in.k.xyz * float3(1.0, 0.7200000286102294921875, 0.800000011920928955078125)) * ((powr(nb, 70.0) * 0.23999999463558197021484375) + (powr(nb, 500.0) * 0.699999988079071044921875))) * _176.thin) * exp((-path) * 0.5)));
    if (_176.free < 0.5)
    {
        float2 A = ((float2(u.x, 1.0 - u.y) * _176.size) - _176.spot.xy) / float2(_176.S);
        A = float2(dot(A, _176.spot.zw), dot(A, float2(-_176.spot.w, _176.spot.z)));
        float _1551;
        if (A.x < 0.0)
        {
            _1551 = (-A.x) / _176.mouth.z;
        }
        else
        {
            _1551 = A.x / _176.mouth.w;
        }
        float side = _1551;
        float t = side * side;
        float up = mix(_176.mouth.x, _176.corner, t);
        float low = mix(_176.mouth.y, _176.corner, t);
        float gap = fast::min(A.y - up, low - A.y);
        cov *= smoothstep(-0.699999988079071044921875, 0.699999988079071044921875, (gap + _176.free) * _176.S);
        c *= mix(0.4199999868869781494140625 + (0.579999983310699462890625 * smoothstep(0.0, 0.550000011920928955078125, (A.y - up) / fast::max(low - up, 0.00200000009499490261077880859375))), 1.0, smoothstep(0.0, 0.119999997317790985107421875, _176.free));
    }
    out.o = (float4(sqrt(fast::max(c, float3(0.0))), 1.0) * cov) * _176.on;
    return out;
}
"""

    private val ballFragment = MetalStage(
        text = BALL_FRAGMENT,
        entry = "ballFragment",
        size = 384,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "faces" to MetalNumbers(16, 1),
            "fO" to MetalNumbers(32, 4, count = 4, stride = 16),
            "fA" to MetalNumbers(96, 4, count = 4, stride = 16),
            "fJ" to MetalNumbers(160, 4, count = 4, stride = 16),
            "fK" to MetalNumbers(224, 4, count = 4, stride = 16),
            "shape" to MetalNumbers(288, 4),
            "S" to MetalNumbers(304, 1),
            "thin" to MetalNumbers(308, 1),
            "on" to MetalNumbers(312, 1),
            "free" to MetalNumbers(316, 1),
            "corner" to MetalNumbers(320, 1),
            "spot" to MetalNumbers(336, 4),
            "mouth" to MetalNumbers(352, 4),
            "C" to MetalNumbers(368, 2),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "noiseT" to 2),
        samplers = mapOf("cam" to 0, "env" to 1, "noiseT" to 2),
    )

    private const val TEAR_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    int slot;
    float burst;
    float3 hole0;
    float3 M;
    float3 axisX;
    float3 axisY;
    float3 axisZ;
    float4 shape;
    float4 lag;
    float4 jelly;
    float S;
    float time;
    float tremble;
    float lump;
};

struct tearVertex_out
{
    float3 n [[user(locn0)]];
    float3 d [[user(locn1)]];
    float2 fall [[user(locn2)]];
    float4 k [[user(locn3)]];
    float3 amb [[user(locn4)]];
    float4 gl_Position [[position]];
};

struct tearVertex_in
{
    float2 a [[attribute(0)]];
};

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float3 at(thread float3& d, constant Numbers& _64)
{
    d = fast::normalize(d);
    float c = d.z;
    float q = length(d.xy);
    float R = _64.shape.x;
    float u = 0.5 + (0.5 * c);
    float w = ((0.01400000043213367462158203125 * sin((d.x * 3.099999904632568359375) + (_64.time * 2.2999999523162841796875))) * sin((d.y * 2.7000000476837158203125) - (_64.time * 1.89999997615814208984375))) + (0.00999999977648258209228515625 * sin(((d.z * 5.0) + (_64.time * 3.099999904632568359375)) + (d.x * 4.0)));
    w += (_64.tremble * ((sin((d.x * 9.0) + (_64.time * 83.0)) * sin((d.y * 8.0) - (_64.time * 71.0))) + (0.60000002384185791015625 * sin((d.z * 13.0) + (_64.time * 97.0)))));
    w += (_64.lump * (((0.100000001490116119384765625 * sin((d.x * 3.599999904632568359375) + 1.0)) * sin(((d.y * 4.0) + (d.z * 3.0)) + 0.60000002384185791015625)) + (0.0350000001490116119384765625 * sin(((d.x * 7.0) - (d.y * 5.0)) + (d.z * 4.0)))));
    w += ((((dot(d.xy, _64.jelly.xy) * d.z) * 1.60000002384185791015625) + (_64.jelly.z * ((d.x * d.x) - (d.y * d.y)))) + (((_64.jelly.w * d.x) * d.y) * 2.0));
    float3 p = float3(0.0, 0.0, (R * 0.930000007152557373046875) + _64.shape.w) + ((d * R) * (1.0 + w));
    float param = -0.5;
    float param_1 = -1.0;
    float param_2 = c;
    float nk = stepDown(param, param_1, param_2);
    p = mix(p, float3(((d.xy / float2(fast::max(q, 0.0040000001899898052215576171875))) * float2(1.25, 0.85000002384185791015625)) * _64.shape.y, (_64.shape.w * 0.20000000298023223876953125) * (1.0 + c)), float3((nk * nk) * (3.0 - (2.0 * nk))));
    float3 g = ((_64.axisX * p.x) + (_64.axisY * p.y)) + (_64.axisZ * p.z);
    g.y += (((_64.shape.z * R) * u) * u);
    float3 _338 = g;
    float2 _340 = _338.xy + (_64.lag.xy * powr(u, 1.2999999523162841796875));
    g.x = _340.x;
    g.y = _340.y;
    g.z -= (((length(_64.lag.xy) * 0.25) * u) * u);
    float2 l = _64.lag.xy / float2(fast::max(R, 1.0));
    float ll = dot(l, l);
    if (ll > 9.9999997473787516355514526367188e-06)
    {
        float2 e = l / float2(sqrt(ll));
        float2 m = g.xy - _64.lag.xy;
        float al = dot(g.xy - (_64.lag.xy * u), e);
        float3 _413 = g;
        float2 _415 = _413.xy + ((((e * al) * fast::min(sqrt(ll), 0.60000002384185791015625)) * 0.300000011920928955078125) * u);
        g.x = _415.x;
        g.y = _415.y;
    }
    g += _64.M;
    float3 _428 = g;
    float _435 = g.z;
    float2 _445 = _64.M.xy + ((_428.xy - _64.M.xy) / float2(fast::max(1.0 - (_435 / (_64.S * 3.099999904632568359375)), 0.300000011920928955078125)));
    g.x = _445.x;
    g.y = _445.y;
    return g;
}

static inline __attribute__((always_inline))
float3 torn(thread float3& d, thread float& c, constant Numbers& _64)
{
    d = fast::normalize(d);
    float3 param = d;
    float3 _458 = at(param, _64);
    float3 g = _458;
    float far = acos(fast::clamp(dot(d, _64.hole0), -1.0, 1.0));
    float th = acos(fast::clamp(d.z, -1.0, 1.0));
    float late = (0.5 + ((0.2800000011920928955078125 * sin((d.x * 5.0) + (_64.hole0.x * 9.0))) * sin((d.y * 4.0) + (_64.hole0.y * 7.0)))) + (0.2199999988079071044921875 * sin(((d.x * 11.0) - (d.y * 9.0)) + (_64.hole0.x * 20.0)));
    c = smoothstep(0.039999999105930328369140625 + (0.300000011920928955078125 * late), 0.5 + (0.4199999868869781494140625 * late), _64.burst);
    float2 e = d.xy / float2(fast::max(length(d.xy), 0.001000000047497451305389404296875));
    float r = 0.310000002384185791015625 * powr(fast::clamp((3.1415998935699462890625 - th) / 2.400000095367431640625, 0.0, 1.2000000476837158203125), 0.75);
    float2 q = ((e * r) * float2(1.08000004291534423828125, 1.0)) + float2(0.0, -0.0500000007450580596923828125);
    float h = (((0.100000001490116119384765625 * exp((-dot(q - float2(0.0, -0.20000000298023223876953125), q - float2(0.0, -0.20000000298023223876953125))) / 0.006000000052154064178466796875)) - ((0.550000011920928955078125 * q.x) * q.x)) + (((0.02199999988079071044921875 * sin(((th * 9.0) + (d.x * 6.0)) + (_64.hole0.x * 20.0))) + (0.01600000075995922088623046875 * sin((precise::atan2(d.y, d.x + 9.9999997473787516355514526367188e-05) * 9.0) + (th * 5.0)))) * (1.0 - _64.burst))) + 0.0199999995529651641845703125;
    float3 land = _64.M + ((((_64.axisX * q.x) + (_64.axisY * q.y)) + (_64.axisZ * h)) * _64.S);
    float3 off = d - (_64.hole0 * dot(d, _64.hole0));
    off /= float3(fast::max(length(off), 0.0500000007450580596923828125));
    float3 push = ((((((_64.axisX * off.x) + (_64.axisY * off.y)) + (_64.axisZ * off.z)) * exp((-far) * 1.10000002384185791015625)) * _64.shape.x) * 0.550000011920928955078125) * sin(fast::min(_64.burst * 2.599999904632568359375, 1.57000005245208740234375));
    float air = _64.burst * (1.0 - c);
    push += ((((((_64.axisX * d.x) + (_64.axisY * d.y)) + (_64.axisZ * d.z)) * _64.shape.x) * air) * (((0.23999999463558197021484375 * sin(((d.x * 7.0) + (d.y * 4.0)) + (_64.burst * 9.0))) * sin((d.y * 6.0) - (d.z * 5.0))) + (0.100000001490116119384765625 * sin(((d.x * 13.0) - (d.y * 10.0)) + (_64.burst * 14.0)))));
    return mix(g + push, land, float3(c));
}

vertex tearVertex_out tearVertex(tearVertex_in in [[stage_in]], constant Numbers& _64 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]])
{
    tearVertex_out out = {};
    float e = 0.02999999932944774627685546875;
    float2 b = float2(fast::min(in.a.x, 3.0499999523162841796875), in.a.y);
    float sx = sin(b.x);
    float cx = cos(b.x);
    float sy = sin(b.y);
    float cy = cos(b.y);
    out.d = float3(sx * cy, sx * sy, cx);
    float3 param = out.d;
    float param_1;
    float3 _810 = torn(param, param_1, _64);
    float c = param_1;
    float3 p = _810;
    float3 param_2 = out.d + (float3(cx * cy, cx * sy, -sx) * e);
    float param_3;
    float3 _829 = torn(param_2, param_3, _64);
    float c2 = param_3;
    float3 q = _829;
    float3 param_4 = out.d + (float3(-sy, cy, 0.0) * e);
    float param_5;
    float3 _842 = torn(param_4, param_5, _64);
    c2 = param_5;
    float3 r = _842;
    out.n = cross(q - p, r - p);
    out.n /= float3(fast::max(length(out.n), 9.9999999747524270787835121154785e-07));
    out.fall = float2(c, b.y);
    out.k = lightT.read(uint2(int2(_64.slot, 0)), 0);
    out.amb = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    out.amb *= out.amb;
    out.gl_Position = float4(((p.x / _64.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _64.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val tearVertex = MetalStage(
        text = TEAR_VERTEX,
        entry = "tearVertex",
        size = 160,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "slot" to MetalNumbers(8, 1),
            "burst" to MetalNumbers(12, 1),
            "hole0" to MetalNumbers(16, 3),
            "M" to MetalNumbers(32, 3),
            "axisX" to MetalNumbers(48, 3),
            "axisY" to MetalNumbers(64, 3),
            "axisZ" to MetalNumbers(80, 3),
            "shape" to MetalNumbers(96, 4),
            "lag" to MetalNumbers(112, 4),
            "jelly" to MetalNumbers(128, 4),
            "S" to MetalNumbers(144, 1),
            "time" to MetalNumbers(148, 1),
            "tremble" to MetalNumbers(152, 1),
            "lump" to MetalNumbers(156, 1),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("a", 0, 2)),
    )

    private const val TEAR_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float S;
    float burst;
    float on;
    float3 hole0;
};

struct tearFragment_out
{
    float4 o [[color(0)]];
};

struct tearFragment_in
{
    float3 n [[user(locn0)]];
    float3 d [[user(locn1)]];
    float2 fall [[user(locn2)]];
    float4 k [[user(locn3), flat]];
    float3 amb [[user(locn4), flat]];
};

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr, constant Numbers& _127)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float2 param_2 = u + ((float2(R.x, -R.y) * 0.25) * _127.envK);
    float param_3 = l + 0.800000011920928955078125;
    e = (e * 0.75) + (envAt(param_2, param_3, env, envSmplr) * 0.25);
    float3 param_4 = e;
    float m = lum(param_4);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment tearFragment_out tearFragment(tearFragment_in in [[stage_in]], constant Numbers& _127 [[buffer(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], float4 gl_FragCoord [[position]])
{
    tearFragment_out out = {};
    float3 dd = fast::normalize(in.d);
    float3 N = fast::normalize(in.n);
    if (N.z < 0.0)
    {
        N = -N;
    }
    float2 pl = in.d.xy / float2(1.39999997615814208984375 + in.d.z);
    float2 u = gl_FragCoord.xy / _127.size;
    float3 h1 = fast::normalize((_127.hole0.zxy * float3(1.0, -1.0, 0.60000002384185791015625)) + float3(0.3499999940395355224609375, 0.100000001490116119384765625, 0.550000011920928955078125));
    float3 h2 = fast::normalize(float3(-_127.hole0.y, _127.hole0.x, 0.20000000298023223876953125) - float3(0.3499999940395355224609375, -0.25, -0.300000011920928955078125));
    float j = ((noiseT.sample(noiseTSmplr, ((pl * 0.3400000035762786865234375) + _127.hole0.xy), level(1.0)).y - 0.5) * 1.0) + ((noiseT.sample(noiseTSmplr, ((pl * 0.949999988079071044921875) + _127.hole0.yx), level(0.0)).x - 0.5) * 0.4199999868869781494140625);
    float open = 1.0 - powr(1.0 - _127.burst, 1.89999997615814208984375);
    float w = fast::min(acos(fast::clamp(dot(dd, _127.hole0), -1.0, 1.0)) - (open * 1.75), fast::min((acos(fast::clamp(dot(dd, h1), -1.0, 1.0)) - (open * 1.0499999523162841796875)) + 0.1599999964237213134765625, (acos(fast::clamp(dot(dd, h2), -1.0, 1.0)) - (open * 0.949999988079071044921875)) + 0.2199999988079071044921875)) + ((j * 0.800000011920928955078125) * fast::min(_127.burst * 4.0, 1.0));
    float fw = fast::max(fwidth(w), 9.9999997473787516355514526367188e-05);
    float torn = smoothstep((-fw) * 0.60000002384185791015625, fw * 0.60000002384185791015625, w);
    float rim = exp(((-w) * w) / 0.01400000043213367462158203125);
    float nz = noiseT.sample(noiseTSmplr, ((pl * 0.800000011920928955078125) + float2(0.300000011920928955078125)), level(1.0)).z;
    float fold = noiseT.sample(noiseTSmplr, (float2(in.fall.y * 0.319999992847442626953125, in.d.z * 0.100000001490116119384765625) + _127.hole0.yz), level(0.0)).x;
    float2 hs = ((float2(dfdx(fold + (rim * 0.3499999940395355224609375)), -dfdy(fold + (rim * 0.3499999940395355224609375))) * _127.S) * 0.0350000001490116119384765625) * (0.4000000059604644775390625 + _127.burst);
    if (torn <= 0.0)
    {
        discard_fragment();
    }
    hs /= float2(1.0 + (length(hs) * 0.800000011920928955078125));
    N = fast::normalize(float3(N.xy - hs, fast::max(N.z, 0.1500000059604644775390625)));
    float T = (((0.1599999964237213134765625 + (0.300000011920928955078125 * _127.burst)) + ((0.449999988079071044921875 * nz) * _127.burst)) + (rim * 1.10000002384185791015625)) + ((0.3499999940395355224609375 * smoothstep(0.550000011920928955078125, 0.89999997615814208984375, fold)) * _127.burst);
    float zz = fast::clamp(N.z, 0.20000000298023223876953125, 1.0);
    float path = fast::min(T / zz, T * 3.0);
    float2 param = u;
    float param_1 = 3.0;
    float2 param_2 = u;
    float3 param_3 = N;
    float param_4 = path;
    float3 param_5 = envAt(param, param_1, env, envSmplr) * float3(0.949999988079071044921875, 0.7200000286102294921875, 0.7799999713897705078125);
    float4 param_6 = in.k;
    float3 param_7 = in.amb;
    float param_8 = mix(1.0, 0.86000001430511474609375, fold * _127.burst);
    float3 c = flesh(param_2, param_3, param_4, param_5, param_6, param_7, param_8, env, envSmplr);
    float a = mix(0.62000000476837158203125, 1.0, 1.0 - exp((-path) * 2.2000000476837158203125));
    float4 param_9 = in.k;
    float3 H = fast::normalize(keyDir(param_9) + float3(0.0, 0.0, 1.0));
    float nh = fast::max(dot(N, H), 0.0);
    float3 R = reflect(float3(0.0, 0.0, -1.0), N);
    float2 param_10 = u;
    float3 param_11 = R;
    float param_12 = 2.2000000476837158203125;
    float3 sheen = (mirror(param_10, param_11, param_12, env, envSmplr, _127) * (0.0500000007450580596923828125 + (0.60000002384185791015625 * powr(1.0 - zz, 3.2000000476837158203125)))) + (in.k.xyz * ((powr(nh, 24.0) * 0.1599999964237213134765625) + (powr(nh, 150.0) * 1.10000002384185791015625)));
    a *= (1.0 - (smoothstep(0.800000011920928955078125, 1.0, in.fall.x) * smoothstep(0.62000000476837158203125, 1.0, _127.burst)));
    out.o = ((float4(sqrt(fast::max(c + sheen, float3(0.0))), 1.0) * torn) * _127.on) * a;
    return out;
}
"""

    private val tearFragment = MetalStage(
        text = TEAR_FRAGMENT,
        entry = "tearFragment",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "S" to MetalNumbers(16, 1),
            "burst" to MetalNumbers(20, 1),
            "on" to MetalNumbers(24, 1),
            "hole0" to MetalNumbers(32, 3),
        ),
        textures = mapOf("env" to 1, "noiseT" to 2),
        samplers = mapOf("env" to 1, "noiseT" to 2),
    )

    private const val SHRED_VERTEX = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct shredVertex_out
{
    float2 q [[user(locn0)]];
    float4 vb [[user(locn1)]];
    float4 vc [[user(locn2)]];
    float4 k [[user(locn3)]];
    float3 amb [[user(locn4)]];
    float3 ax [[user(locn5)]];
    float3 ay [[user(locn6)]];
    float3 az [[user(locn7)]];
    float4 gl_Position [[position]];
};

struct shredVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
    float4 c [[attribute(2)]];
};

static inline __attribute__((always_inline))
float3x3 rot(thread const float3& r)
{
    float3 s = sin(r);
    float3 c = cos(r);
    return (float3x3(float3(c.z, s.z, 0.0), float3(-s.z, c.z, 0.0), float3(0.0, 0.0, 1.0)) * float3x3(float3(1.0, 0.0, 0.0), float3(0.0, c.x, s.x), float3(0.0, -s.x, c.x))) * float3x3(float3(c.y, 0.0, -s.y), float3(0.0, 1.0, 0.0), float3(s.y, 0.0, c.y));
}

vertex shredVertex_out shredVertex(shredVertex_in in [[stage_in]], constant Numbers& _249 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], uint gl_VertexID [[vertex_id]])
{
    shredVertex_out out = {};
    float2 z = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    float3 param = float3(1.14999997615814208984375 * sin(in.b.x), 1.0499999523162841796875 * sin(in.b.y), in.b.z);
    float3x3 m = rot(param);
    if (m[2].z < 0.0)
    {
        m[2] = -m[2];
    }
    out.ax = m[0];
    out.ay = m[1];
    out.az = m[2];
    float g = 1.25 + (in.a.w / in.a.z);
    out.q = z * g;
    out.vb = float4(in.a.zw, in.b.w, in.c.z);
    out.vc = in.c;
    out.k = lightT.read(uint2(int2(int(in.c.w), 0)), 0);
    out.amb = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    out.amb *= out.amb;
    float L = length(in.c.xy);
    float2 _193;
    if (L > 0.100000001490116119384765625)
    {
        _193 = in.c.xy / float2(L);
    }
    else
    {
        _193 = float2(0.0, 1.0);
    }
    float2 e = _193;
    float2 p = ((m[0].xy * out.q.x) + ((m[1].xy * out.q.y) * 0.800000011920928955078125)) * in.a.z;
    p += (((e * dot(p, e)) * fast::min(L / in.a.z, 2.0)) * 0.5);
    p += in.a.xy;
    out.gl_Position = float4(((p.x / _249.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _249.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val shredVertex = MetalStage(
        text = SHRED_VERTEX,
        entry = "shredVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 4)),
    )

    private const val SHRED_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
};

struct shredFragment_out
{
    float4 o [[color(0)]];
};

struct shredFragment_in
{
    float2 q [[user(locn0)]];
    float4 vb [[user(locn1), flat]];
    float4 k [[user(locn3), flat]];
    float3 amb [[user(locn4), flat]];
    float3 ax [[user(locn5), flat]];
    float3 ay [[user(locn6), flat]];
    float3 az [[user(locn7), flat]];
};

static inline __attribute__((always_inline))
float D(thread const float2& p, thread const float& s, thread const float& l, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float2 w = ((noiseT.sample(noiseTSmplr, ((p * 0.0500000007450580596923828125) + float2(s * 0.37000000476837158203125)), level(l)).xy - float2(0.5)) * 1.10000002384185791015625) + ((noiseT.sample(noiseTSmplr, ((p * 0.17000000178813934326171875) + float2(s * 0.709999978542327880859375)), level(l + 1.7000000476837158203125)).zw - float2(0.5)) * 0.37999999523162841796875);
    float2 v = p + w;
    v.x += (((v.y * v.y) * (fract(s * 7.30000019073486328125) - 0.5)) * 1.2999999523162841796875);
    v.x *= (1.0 + (2.2000000476837158203125 * fract(s * 3.7000000476837158203125)));
    return 0.60000002384185791015625 - length(v);
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float lodOf(thread const float& f)
{
    return fast::max(log2(f) + 8.0, 0.0);
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr, constant Numbers& _152)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float2 param_2 = u + ((float2(R.x, -R.y) * 0.25) * _152.envK);
    float param_3 = l + 0.800000011920928955078125;
    e = (e * 0.75) + (envAt(param_2, param_3, env, envSmplr) * 0.25);
    float3 param_4 = e;
    float m = lum(param_4);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment shredFragment_out shredFragment(shredFragment_in in [[stage_in]], constant Numbers& _152 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], float4 gl_FragCoord [[position]])
{
    shredFragment_out out = {};
    float s = in.vb.z;
    float r = in.vb.x;
    float soft = (1.2000000476837158203125 + in.vb.y) / r;
    float l = fast::max(log2(12.80000019073486328125 / r), 0.0);
    float2 param = in.q;
    float param_1 = s;
    float param_2 = l;
    float d = D(param, param_1, param_2, noiseT, noiseTSmplr);
    float aa = fast::max(soft * 0.5, fwidth(d) * 0.800000011920928955078125);
    float cov = smoothstep(-aa, aa, d) * in.vb.w;
    if (cov < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float e = 0.0500000007450580596923828125;
    float2 param_3 = in.q + float2(e, 0.0);
    float param_4 = s;
    float param_5 = l;
    float2 param_6 = in.q + float2(0.0, e);
    float param_7 = s;
    float param_8 = l;
    float2 g = float2(D(param_3, param_4, param_5, noiseT, noiseTSmplr) - d, D(param_6, param_7, param_8, noiseT, noiseTSmplr) - d) / float2(e);
    float param_9 = (d - 0.070000000298023223876953125) / 0.0599999986588954925537109375;
    float rim = exp(-sq(param_9));
    float param_10 = 0.12999999523162841796875 / r;
    float l1 = lodOf(param_10);
    float nz = noiseT.sample(noiseTSmplr, ((in.q * 0.12999999523162841796875) + float2(s)), level(l1)).x;
    float2 h = float2(noiseT.sample(noiseTSmplr, (((in.q * 0.12999999523162841796875) + float2(s)) + float2(0.01200000010430812835693359375, 0.0)), level(l1)).x - nz, noiseT.sample(noiseTSmplr, (((in.q * 0.12999999523162841796875) + float2(s)) + float2(0.0, 0.01200000010430812835693359375)), level(l1)).x - nz) * 7.0;
    float2 cu = (((in.q * float2(0.550000011920928955078125, -0.25)) * ((fract(s * 5.099999904632568359375) * 2.0) - 0.60000002384185791015625)) - (((g * (0.070000000298023223876953125 - d)) * step(d, 0.14000000059604644775390625)) * 6.0)) - h;
    float3 N = fast::normalize(((in.ax * cu.x) + (in.ay * cu.y)) + (in.az * 0.89999997615814208984375));
    if (N.z < 0.0)
    {
        N.z = -N.z;
    }
    N = fast::normalize(N + float3(0.0, 0.0, 0.119999997317790985107421875));
    float T = (0.4199999868869781494140625 + (rim * 0.89999997615814208984375)) + (nz * 0.699999988079071044921875);
    float2 u = gl_FragCoord.xy / _152.size;
    float3 param_11 = cam.sample(camSmplr, (u + (((float2(N.x, -N.y) * r) * 0.1500000059604644775390625) / _152.size))).xyz;
    float3 back = lin(param_11);
    float2 param_12 = u;
    float3 param_13 = N;
    float param_14 = T / fast::max(N.z, 0.3499999940395355224609375);
    float3 param_15 = back;
    float4 param_16 = in.k;
    float3 param_17 = in.amb;
    float param_18 = 1.0;
    float3 c = flesh(param_12, param_13, param_14, param_15, param_16, param_17, param_18, env, envSmplr);
    float4 param_19 = in.k;
    float3 H = fast::normalize(keyDir(param_19) + float3(0.0, 0.0, 1.0));
    float nh = fast::max(dot(N, H), 0.0);
    float2 param_20 = u;
    float3 param_21 = reflect(float3(0.0, 0.0, -1.0), N);
    float param_22 = 2.7999999523162841796875;
    c += ((in.k.xyz * ((powr(nh, 60.0) * 0.699999988079071044921875) + (powr(nh, 14.0) * 0.1599999964237213134765625))) + (mirror(param_20, param_21, param_22, env, envSmplr, _152) * (0.0500000007450580596923828125 + (0.5 * powr(fast::max(1.0 - N.z, 0.0), 3.0)))));
    out.o = float4(sqrt(fast::max(c, float3(0.0))), 1.0) * cov;
    return out;
}
"""

    private val shredFragment = MetalStage(
        text = SHRED_FRAGMENT,
        entry = "shredFragment",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "noiseT" to 2),
        samplers = mapOf("cam" to 0, "env" to 1, "noiseT" to 2),
    )

    private const val WEB_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float S;
    float on;
    float seed;
    float wear;
    float born;
};

struct webFragment_out
{
    float4 o [[color(0)]];
};

struct webFragment_in
{
    float4 t [[user(locn0)]];
    float2 z [[user(locn1)]];
    float4 k [[user(locn2), flat]];
    float3 amb [[user(locn3), flat]];
};

static inline __attribute__((always_inline))
float lodOf(thread const float& f)
{
    return fast::max(log2(f) + 8.0, 0.0);
}

static inline __attribute__((always_inline))
float2 h2(thread float2& p)
{
    p = fract(p * float2(0.103100001811981201171875, 0.10300000011920928955078125));
    p += float2(dot(p, p.yx + float2(33.3300018310546875)));
    return fract(float2((p.x + p.y) * p.y, ((p.x * 2.0) + p.y) * p.x));
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float3 param_2 = e;
    float m = lum(param_2);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment webFragment_out webFragment(webFragment_in in [[stage_in]], constant Numbers& _338 [[buffer(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], float4 gl_FragCoord [[position]])
{
    webFragment_out out = {};
    if (in.z.y < 0.5)
    {
        discard_fragment();
    }
    float param = 1.0 / _338.S;
    float l0 = lodOf(param);
    float px = in.t.z / _338.S;
    float y = in.t.w;
    float e = abs((y * 2.0) - 1.0);
    float2 g = float2((((px * 21.0) + ((noiseT.sample(noiseTSmplr, float2((px * 0.89999997615814208984375) + _338.seed, y * 0.100000001490116119384765625), level(l0)).x - 0.5) * 1.89999997615814208984375)) + ((y - 0.5) * 0.89999997615814208984375)) + (_338.seed * 17.0), ((y * 1.35000002384185791015625) + ((noiseT.sample(noiseTSmplr, float2((px * 1.10000002384185791015625) + (_338.seed * 0.699999988079071044921875), 0.4000000059604644775390625), level(l0)).y - 0.5) * 1.2999999523162841796875)) + (_338.seed * 5.0));
    float2 m = float2(_338.S / 21.0, in.z.y / 1.35000002384185791015625);
    float2 c = floor(g);
    float best = 9.0;
    float sum = 0.0;
    float2 n = float2(0.0);
    for (int j = -1; j <= 1; j++)
    {
        for (int i = -1; i <= 1; i++)
        {
            float2 q = c + float2(float(i), float(j));
            float2 param_1 = q + float2(7.099999904632568359375);
            float2 _469 = h2(param_1);
            float2 h = _469;
            float2 param_2 = q + float2(31.700000762939453125);
            float2 _476 = h2(param_2);
            float2 w = _476;
            float2 v = g - ((q + float2(0.1500000059604644775390625)) + (h * 0.699999988079071044921875));
            float at = w.x * 0.5;
            float l = length(v);
            float rr = (smoothstep(at, at + 0.119999997317790985107421875, _338.wear) * (0.300000011920928955078125 + (0.20000000298023223876953125 * w.y))) + (fast::max(_338.wear - at, 0.0) * 0.4199999868869781494140625);
            rr *= (1.0 - (0.550000011920928955078125 * powr(e, 3.0)));
            if (rr <= 0.0)
            {
                continue;
            }
            float d = l - rr;
            float k = exp((-d) * 14.0);
            sum += k;
            n += ((v / float2(fast::max(l, 0.001000000047497451305389404296875))) * k);
            best = fast::min(best, d);
        }
    }
    float _560;
    if (sum > 0.0)
    {
        _560 = (-log(sum)) / 14.0;
    }
    else
    {
        _560 = 9.0;
    }
    float d_1 = _560;
    float2 ns = (n / float2(fast::max(sum, 9.9999999747524270787835121154785e-07))) / m;
    float gl = fast::max(length(ns), 9.9999997473787516355514526367188e-06);
    float q_1 = d_1 / gl;
    ns /= float2(gl);
    if (sum <= 0.0)
    {
        ns = float2(0.0);
    }
    float cov = smoothstep(-0.699999988079071044921875, 0.699999988079071044921875, q_1) * _338.born;
    if (cov < 0.00999999977648258209228515625)
    {
        discard_fragment();
    }
    float w_1 = _338.S * (0.0052000000141561031341552734375 + ((0.006000000052154064178466796875 * e) * e));
    float v_1 = fast::clamp(q_1 / w_1, 0.0, 1.0);
    float rim = (1.0 - v_1) * (1.0 - v_1);
    float param_3 = 3.400000095367431640625 / _338.S;
    float l1 = lodOf(param_3);
    float b0 = noiseT.sample(noiseTSmplr, (g * 0.1599999964237213134765625), level(l1)).x;
    float2 b = float2(b0 - noiseT.sample(noiseTSmplr, ((g * 0.1599999964237213134765625) + float2(0.00999999977648258209228515625, 0.0)), level(l1)).x, b0 - noiseT.sample(noiseTSmplr, ((g * 0.1599999964237213134765625) + float2(0.0, 0.00999999977648258209228515625)), level(l1)).x) * 5.0;
    float3 N = fast::normalize(float3((((-ns.x) * (1.0 - v_1)) * 1.5) + b.x, ((-((((-ns.y) * (1.0 - v_1)) * 1.5) + b.y)) * (-1.0)) - ((y - 0.5) * 0.5), 1.0));
    float param_4 = (v_1 - 0.449999988079071044921875) / 0.4000000059604644775390625;
    float T = (0.319999992847442626953125 + (1.0 * exp(-sq(param_4)))) + (((0.89999997615814208984375 * e) * e) * e);
    float2 u = gl_FragCoord.xy / _338.size;
    float2 param_5 = u;
    float param_6 = 5.0;
    float2 param_7 = u;
    float3 param_8 = N;
    float param_9 = T;
    float3 param_10 = envAt(param_5, param_6, env, envSmplr) * float3(0.070000000298023223876953125, 0.0199999995529651641845703125, 0.0199999995529651641845703125);
    float4 param_11 = in.k;
    float3 param_12 = in.amb;
    float param_13 = mix(0.699999988079071044921875, 1.0, e);
    float3 col = flesh(param_7, param_8, param_9, param_10, param_11, param_12, param_13, env, envSmplr);
    float4 param_14 = in.k;
    float nh = fast::max(dot(N, fast::normalize(keyDir(param_14) + float3(0.0, 0.0, 1.0))), 0.0);
    float2 param_15 = u;
    float3 param_16 = reflect(float3(0.0, 0.0, -1.0), N);
    float param_17 = 3.0;
    col += ((in.k.xyz * ((powr(nh, 90.0) * 0.60000002384185791015625) + (powr(nh, 20.0) * 0.100000001490116119384765625))) + ((mirror(param_15, param_16, param_17, env, envSmplr) * (0.02999999932944774627685546875 + (0.300000011920928955078125 * powr(fast::max(1.0 - N.z, 0.0), 3.0)))) * 0.699999988079071044921875));
    out.o = (((float4(sqrt(fast::max(col, float3(0.0))), 1.0) * cov) * _338.on) * in.z.x) * smoothstep(0.5, 2.5, in.z.y);
    return out;
}
"""

    private val webFragmentLight = MetalStage(
        text = WEB_FRAGMENT_LIGHT,
        entry = "webFragment",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "S" to MetalNumbers(16, 1),
            "on" to MetalNumbers(20, 1),
            "seed" to MetalNumbers(24, 1),
            "wear" to MetalNumbers(28, 1),
            "born" to MetalNumbers(32, 1),
        ),
        textures = mapOf("env" to 1, "noiseT" to 2),
        samplers = mapOf("env" to 1, "noiseT" to 2),
    )

    private const val SKIN_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float S;
    float show;
    float sl;
    float time;
    float flip;
    float seen;
};

struct skinFragment_out
{
    float4 o [[color(0)]];
};

struct skinFragment_in
{
    float4 t [[user(locn0)]];
    float3 n [[user(locn1)]];
    float4 k [[user(locn2), flat]];
    float3 amb [[user(locn3), flat]];
    float3 skinL [[user(locn4), flat]];
    float3 skinR [[user(locn5), flat]];
    float2 u [[user(locn6)]];
};

static inline __attribute__((always_inline))
float2 place(thread float2& p, thread float& s, constant Numbers& _288, texture2d<float> noiseT, sampler noiseTSmplr)
{
    p.x *= _288.flip;
    float r = length(p);
    float2 e = p / float2(fast::max(r, 9.9999997473787516355514526367188e-05));
    float lag = noiseT.sample(noiseTSmplr, ((e * 0.20999999344348907470703125) + float2(0.670000016689300537109375)), level(0.0)).y;
    float s2 = 1.0 - smoothstep(0.100000001490116119384765625 + (0.3400000035762786865234375 * lag), 0.62000000476837158203125 + (0.37999999523162841796875 * lag), _288.sl);
    s = fast::max(s2, 0.0199999995529651641845703125);
    p /= float2(s);
    p.y -= ((0.017999999225139617919921875 * smoothstep(2.7000000476837158203125, 4.19999980926513671875, _288.time)) * (0.300000011920928955078125 + (1.39999997615814208984375 * lag)));
    return float2((p.x / 0.959999978542327880859375) + 0.5, (p.y + 0.560000002384185791015625) / 0.89999997615814208984375);
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float hairAt(thread const float3& here, thread const float3& around, thread const float3& skin)
{
    float3 param = here;
    float a = lum(param);
    float3 param_1 = around;
    float b = lum(param_1) + 0.0030000000260770320892333984375;
    float streak = smoothstep(0.20000000298023223876953125, 0.550000011920928955078125, abs(a - b) / b);
    float3 param_2 = skin;
    float dark = 1.0 - smoothstep(0.100000001490116119384765625, 0.300000011920928955078125, b / (lum(param_2) + 0.0030000000260770320892333984375));
    float3 p = around / float3(((around.x + around.y) + around.z) + 0.0030000000260770320892333984375);
    float3 q = skin / float3(((skin.x + skin.y) + skin.z) + 0.0030000000260770320892333984375);
    return fast::max(streak, fast::max(dark, smoothstep(0.100000001490116119384765625, 0.20000000298023223876953125, length(p - q))));
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float lodOf(thread const float& f)
{
    return fast::max(log2(f) + 8.0, 0.0);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float3 param_2 = e;
    float m = lum(param_2);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment skinFragment_out skinFragment(skinFragment_in in [[stage_in]], constant Numbers& _288 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], texture2d<float> gumT [[texture(3)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], sampler gumTSmplr [[sampler(3)]], float4 gl_FragCoord [[position]])
{
    skinFragment_out out = {};
    float2 gx = dfdx(in.t.xy);
    float2 gy = dfdy(in.t.xy);
    float2 param = in.t.xy;
    float param_1;
    float2 _451 = place(param, param_1, _288, noiseT, noiseTSmplr);
    float s = param_1;
    float2 tx = _451;
    float2 param_2 = in.t.xy + gx;
    float param_3;
    float2 _461 = place(param_2, param_3, _288, noiseT, noiseTSmplr);
    float s3 = param_3;
    float2 dx = _461 - tx;
    float2 param_4 = in.t.xy + gy;
    float param_5;
    float2 _472 = place(param_4, param_5, _288, noiseT, noiseTSmplr);
    s3 = param_5;
    float2 dy = _472 - tx;
    float melt = 1.0 + (7.0 * smoothstep(0.119999997317790985107421875, 0.75, _288.sl));
    float off = ((mix(0.17000000178813934326171875, 0.0, _288.show) - ((0.01200000010430812835693359375 * exp((-(_288.time - 2.7599999904632568359375)) * 9.0)) * step(2.7599999904632568359375, _288.time))) + (0.006000000052154064178466796875 * smoothstep(2.7000000476837158203125, 4.19999980926513671875, _288.time))) + (0.0500000007450580596923828125 * smoothstep(0.3499999940395355224609375, 1.0, _288.sl));
    float4 g = gumT.sample(gumTSmplr, tx, gradient2d(dx * melt, dy * melt));
    float d = ((g.x - off) * _288.S) * s;
    float cov = smoothstep(-0.800000011920928955078125, 0.800000011920928955078125, d);
    float2 lo = (((((-dx) * in.k.w) * 0.75) - (dy * 0.800000011920928955078125)) * _288.S) * 0.00999999977648258209228515625;
    float sh = ((smoothstep(-0.01200000010430812835693359375, 0.00999999977648258209228515625, gumT.sample(gumTSmplr, (tx - (lo * float2(1.0))), gradient2d(dx, dy)).x - off) * 0.12999999523162841796875) + (smoothstep(-0.00999999977648258209228515625, 0.00200000009499490261077880859375, g.x - off) * 0.100000001490116119384765625)) * (1.0 - smoothstep(0.25, 0.60000002384185791015625, _288.sl));
    float edge = smoothstep(0.039999999105930328369140625, 0.2800000011920928955078125, fast::normalize(in.n).z) * in.t.z;
    if (((cov + sh) * edge) < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float2 st = float2(_288.S / 420.0) / _288.size;
    float3 param_6 = cam.sample(camSmplr, (in.u + st)).xyz;
    float3 param_7 = cam.sample(camSmplr, (in.u - st)).xyz;
    float3 here = lin(param_6) + lin(param_7);
    here *= 0.5;
    float2 param_8 = in.u;
    float param_9 = 1.60000002384185791015625;
    float3 around = envAt(param_8, param_9, env, envSmplr);
    float3 skin = mix(in.skinL, in.skinR, float3(smoothstep(-0.1500000059604644775390625, 0.1500000059604644775390625, in.t.x)));
    float3 param_10 = here;
    float3 param_11 = around;
    float3 param_12 = skin;
    float hair = hairAt(param_10, param_11, param_12);
    float e = 1.60000002384185791015625 * sqrt(melt);
    float2 slope = float2(gumT.sample(gumTSmplr, (tx + (dx * e)), gradient2d(dx * melt, dy * melt)).y - g.y, gumT.sample(gumTSmplr, (tx - (dy * e)), gradient2d(dx * melt, dy * melt)).y - g.y) * 2.0;
    float A = (_288.S * 0.017999999225139617919921875) * (1.0 + (0.300000011920928955078125 * smoothstep(0.0, 0.60000002384185791015625, _288.sl)));
    float2 grad = (slope * A) / float2(2.0 * e);
    grad /= float2(1.0 + (length(grad) * 0.3499999940395355224609375));
    float3 nf = fast::normalize(in.n);
    float3 N = fast::normalize(float3((nf.xy / float2(fast::max(nf.z, 0.25))) - grad, 1.0));
    float cav = fast::clamp(0.62000000476837158203125 + (g.y * 0.62000000476837158203125), 0.449999988079071044921875, 1.12000000476837158203125);
    float T = (0.1500000059604644775390625 + ((0.949999988079071044921875 * g.z) * g.z)) * (1.0 + (1.7999999523162841796875 * smoothstep(0.100000001490116119384765625, 0.699999988079071044921875, _288.sl)));
    float3 param_13 = cam.sample(camSmplr, (in.u + (((float2(N.x - nf.x, -(N.y - nf.y)) * 0.01400000043213367462158203125) * _288.S) / _288.size))).xyz;
    float3 back = lin(param_13) * (1.0 - (0.100000001490116119384765625 * cav));
    float2 param_14 = in.u;
    float param_15 = 3.599999904632568359375;
    float3 param_16 = envAt(param_14, param_15, env, envSmplr);
    float3 param_17 = fast::max(in.skinL, in.skinR);
    float near = fast::clamp(lum(param_16) / (lum(param_17) + 0.0040000001899898052215576171875), 0.119999997317790985107421875, 1.25);
    float shade = mix(1.0, near, 0.75);
    float2 param_18 = gl_FragCoord.xy / _288.size;
    float3 param_19 = N;
    float param_20 = T;
    float3 param_21 = back;
    float4 param_22 = float4(in.k.xyz * shade, in.k.w);
    float3 param_23 = in.amb * shade;
    float param_24 = cav;
    float3 c = flesh(param_18, param_19, param_20, param_21, param_22, param_23, param_24, env, envSmplr);
    c = mix(c, c * float3(1.10000002384185791015625, 1.15999996662139892578125, 1.13999998569488525390625), float3(g.w * 0.60000002384185791015625));
    float4 param_25 = in.k;
    float3 L = keyDir(param_25);
    float3 H = fast::normalize(L + float3(0.0, 0.0, 1.0));
    float3 L2 = fast::normalize(float3(((-in.k.w) * 0.699999988079071044921875) + 0.1500000059604644775390625, -0.449999988079071044921875, 0.60000002384185791015625));
    float3 H2 = fast::normalize(L2 + float3(0.0, 0.0, 1.0));
    float nh = fast::max(dot(N, H), 0.0);
    float nh2 = fast::max(dot(N, H2), 0.0);
    float f = 0.04500000178813934326171875 + (0.62000000476837158203125 * powr(1.0 - fast::clamp(N.z, 0.0, 1.0), 3.5));
    float param_26 = 2.7999999523162841796875 / _288.S;
    float wet = mix(0.60000002384185791015625, 1.0, noiseT.sample(noiseTSmplr, (tx * 2.7000000476837158203125), level(lodOf(param_26))).y);
    float2 param_27 = gl_FragCoord.xy / _288.size;
    float3 param_28 = reflect(float3(0.0, 0.0, -1.0), N);
    float param_29 = 2.400000095367431640625;
    c += ((((mirror(param_27, param_28, param_29, env, envSmplr) * float3(0.958000004291534423828125, 0.5065000057220458984375, 0.604499995708465576171875)) * f) * cav) * mix(1.0, shade, 0.85000002384185791015625));
    c += ((((in.k.xyz * ((powr(nh, 30.0) * 0.119999997317790985107421875) + ((powr(nh, 190.0) * 1.5) * wet))) + (((mix(in.amb, in.k.xyz, float3(0.3499999940395355224609375)) * powr(nh2, 110.0)) * 0.5) * wet)) * cav) * mix(1.0, shade, 0.60000002384185791015625));
    float beard = smoothstep(-0.1500000059604644775390625, -0.070000000298023223876953125, in.t.y) * (1.0 - smoothstep(0.2199999988079071044921875, 0.3400000035762786865234375, abs(in.t.x)));
    float param_30 = 1.7000000476837158203125 / _288.S;
    float clump = smoothstep(0.4000000059604644775390625, 0.62000000476837158203125, noiseT.sample(noiseTSmplr, ((in.t.xy * 1.7000000476837158203125) + float2(0.20000000298023223876953125)), level(lodOf(param_30))).z);
    cov *= (1.0 - ((hair * mix(0.920000016689300537109375, mix(0.87999999523162841796875, 0.4199999868869781494140625, clump), beard)) * (1.0 - (0.60000002384185791015625 * smoothstep(0.550000011920928955078125, 1.10000002384185791015625, g.z)))));
    sh *= (1.0 - hair);
    out.o = (float4(sqrt(fast::max(c, float3(0.0))) * cov, cov + ((1.0 - cov) * sh)) * edge) * _288.seen;
    return out;
}
"""

    private val skinFragmentLight = MetalStage(
        text = SKIN_FRAGMENT_LIGHT,
        entry = "skinFragment",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "S" to MetalNumbers(16, 1),
            "show" to MetalNumbers(20, 1),
            "sl" to MetalNumbers(24, 1),
            "time" to MetalNumbers(28, 1),
            "flip" to MetalNumbers(32, 1),
            "seen" to MetalNumbers(36, 1),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "noiseT" to 2, "gumT" to 3),
        samplers = mapOf("cam" to 0, "env" to 1, "noiseT" to 2, "gumT" to 3),
    )

    private const val ROPE_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float S;
    float seen;
};

struct ropeFragment_out
{
    float4 o [[color(0)]];
};

struct ropeFragment_in
{
    float3 q [[user(locn0)]];
    float4 k [[user(locn1), flat]];
    float2 ax [[user(locn2)]];
    float3 amb [[user(locn3), flat]];
};

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float3 param_2 = e;
    float m = lum(param_2);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment ropeFragment_out ropeFragment(ropeFragment_in in [[stage_in]], constant Numbers& _332 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], float4 gl_FragCoord [[position]])
{
    ropeFragment_out out = {};
    float r = in.q.y;
    float d = abs(in.q.x) * (r + 1.0);
    float cov = ((1.0 - smoothstep(r - 0.800000011920928955078125, r + 0.800000011920928955078125, d)) * fast::min(r, 1.0)) * smoothstep(0.0, 0.0900000035762786865234375, in.q.z);
    if (cov < 0.00999999977648258209228515625)
    {
        discard_fragment();
    }
    float v = fast::clamp((in.q.x * (r + 1.0)) / fast::max(r, 0.5), -1.0, 1.0);
    float3 N = fast::normalize(float3((in.ax * v) * 0.949999988079071044921875, sqrt(1.0 - (v * v)) + 0.20000000298023223876953125));
    float T = fast::clamp((r / _332.S) * 110.0, 0.25, 2.0) * (0.4000000059604644775390625 + (0.60000002384185791015625 * sqrt(1.0 - (v * v))));
    float2 u = gl_FragCoord.xy / _332.size;
    float3 param = cam.sample(camSmplr, (u - (((float2(N.x, -N.y) * r) * 0.800000011920928955078125) / _332.size))).xyz;
    float3 back = lin(param);
    float2 param_1 = u;
    float3 param_2 = N;
    float param_3 = T;
    float3 param_4 = back;
    float4 param_5 = in.k;
    float3 param_6 = in.amb;
    float param_7 = 1.0;
    float3 c = flesh(param_1, param_2, param_3, param_4, param_5, param_6, param_7, env, envSmplr);
    float4 param_8 = in.k;
    float nh = fast::max(dot(N, fast::normalize(keyDir(param_8) + float3(0.0, 0.0, 1.0))), 0.0);
    float2 param_9 = u;
    float3 param_10 = reflect(float3(0.0, 0.0, -1.0), N);
    float param_11 = 2.7999999523162841796875;
    c += ((in.k.xyz * ((powr(nh, 110.0) * 0.800000011920928955078125) + (powr(nh, 20.0) * 0.12999999523162841796875))) + (mirror(param_9, param_10, param_11, env, envSmplr) * (0.039999999105930328369140625 + (0.449999988079071044921875 * powr(fast::max(1.0 - N.z, 0.0), 3.0)))));
    out.o = (float4(sqrt(fast::max(c, float3(0.0))), 1.0) * cov) * _332.seen;
    return out;
}
"""

    private val ropeFragmentLight = MetalStage(
        text = ROPE_FRAGMENT_LIGHT,
        entry = "ropeFragment",
        size = 32,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "S" to MetalNumbers(16, 1),
            "seen" to MetalNumbers(20, 1),
        ),
        textures = mapOf("cam" to 0, "env" to 1),
        samplers = mapOf("cam" to 0, "env" to 1),
    )

    private const val BALL_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    int faces;
    float4 fO[4];
    float4 fA[4];
    float4 fJ[4];
    float4 fK[4];
    float4 shape;
    float S;
    float thin;
    float on;
    float free;
    float corner;
    float4 spot;
    float4 mouth;
    float2 C;
};

struct ballFragment_out
{
    float4 o [[color(0)]];
};

struct ballFragment_in
{
    float3 n [[user(locn0)]];
    float3 d [[user(locn1)]];
    float4 k [[user(locn3), flat]];
    float3 amb [[user(locn4), flat]];
};

static inline __attribute__((always_inline))
float lodOf(thread const float& f)
{
    return fast::max(log2(f) + 8.0, 0.0);
}

static inline __attribute__((always_inline))
float stepDown(thread const float& a, thread const float& b, thread const float& x)
{
    float t = fast::clamp((x - a) / (b - a), 0.0, 1.0);
    return (t * t) * (3.0 - (2.0 * t));
}

static inline __attribute__((always_inline))
float2 warp(thread float2& P, thread float& hole, constant Numbers& _316)
{
    float2 b = fast::min(P, _316.size - P) / float2(fast::min(_316.size.x, _316.size.y));
    float edge = smoothstep(0.0, 0.070000000298023223876953125, fast::min(b.x, b.y));
    hole = 0.0;
    float2 P0 = P;
    float _439;
    float _463;
    float _656;
    float _702;
    for (int i = 0; i < 4; i++)
    {
        if (i >= _316.faces)
        {
            break;
        }
        float2 O = _316.fO[i].xy;
        float S = _316.fO[i].z;
        float2 ex = _316.fA[i].xy;
        float2 ey = float2(-ex.y, ex.x);
        float2 d = (P - O) / float2(S);
        if (dot(d, d) > 0.550000011920928955078125)
        {
            continue;
        }
        float2 q = float2(dot(d, ex), dot(d, ey));
        float4 K = _316.fK[i];
        float out0 = 1.0 - smoothstep(0.3499999940395355224609375, 0.550000011920928955078125, dot(d, d));
        float wl = _316.fA[i].z;
        float wr = _316.fA[i].w;
        float w = (q.x >= 0.0) ? wr : wl;
        if (q.x >= 0.0)
        {
            _439 = _316.fJ[i].w;
        }
        else
        {
            _439 = _316.fJ[i].z;
        }
        float c = _439;
        for (int n = 0; n < 2; n++)
        {
            if (n == 0)
            {
                _463 = (-wl) * 2.25;
            }
            else
            {
                _463 = wr * 2.25;
            }
            float2 e = q - float2(_463, 0.0);
            float g = exp((-dot(e, e)) / 0.013500000350177288055419921875);
            q -= (e * fast::clamp((0.4000000059604644775390625 * K.y) * g, -0.300000011920928955078125, 0.449999988079071044921875));
        }
        q *= (1.0 + (((0.1599999964237213134765625 * K.z) * exp((-dot(q, q)) / 0.054999999701976776123046875)) * out0));
        float py = q.y - _316.fO[i].w;
        float g_1 = exp((((-q.x) * q.x) / ((w * w) * 2.900000095367431640625)) - ((py * py) / 0.0062000001780688762664794921875));
        q.x *= (1.0 + (((0.800000011920928955078125 * K.x) * g_1) * fast::min(0.7200000286102294921875 + (2.0 * abs(py)), 0.89999997615814208984375)));
        float tp = fast::min(abs(q.x) / w, 1.0);
        q.y = _316.fO[i].w + (py * ((1.0 - ((0.2599999904632568359375 * K.x) * g_1)) + ((((1.10000002384185791015625 * K.x) * g_1) * tp) * tp)));
        float x = abs(q.x);
        float t = fast::min(x / w, 1.0);
        float raise = ((((c - _316.fO[i].w) * K.w) * t) * t) * (1.0 - smoothstep(w, w * 2.400000095367431640625, x));
        float seam = mix(_316.fO[i].w, c, t * t) - raise;
        float y = q.y - seam;
        float a = abs(y);
        float J = _316.fJ[i].x;
        float m = fast::max(1.0 - ((x / w) * (x / w)), 0.0);
        if (J < 0.0)
        {
            _656 = m * (2.0 - m);
        }
        else
        {
            _656 = m * (1.5499999523162841796875 - (0.550000011920928955078125 * m));
        }
        float p = _656;
        float up = ((0.2800000011920928955078125 * J) * p) * (1.0 - smoothstep(0.0199999995529651641845703125, 0.1599999964237213134765625, a));
        float dn = ((0.7200000286102294921875 * J) * p) * (1.0 - smoothstep(0.0500000007450580596923828125, 0.300000011920928955078125, a));
        float v = a - ((y < 0.0) ? up : dn);
        if (J > 0.0)
        {
            float param = 1.2000000476837158203125;
            float param_1 = -1.2000000476837158203125;
            float param_2 = v * S;
            _702 = (stepDown(param, param_1, param_2) * smoothstep(0.0, 0.02999999932944774627685546875, J)) * smoothstep(0.0, 0.1500000059604644775390625, m);
        }
        else
        {
            _702 = 0.0;
        }
        hole = fast::max(hole, _702);
        q.y = (seam + (sign(y) * fast::max(v, 0.0))) + (raise * (1.0 - smoothstep(0.0199999995529651641845703125, 0.20000000298023223876953125, a)));
        P = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    return mix(P0, P, float2(edge));
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float3 param_2 = e;
    float m = lum(param_2);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment ballFragment_out ballFragment(ballFragment_in in [[stage_in]], constant Numbers& _316 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], float4 gl_FragCoord [[position]])
{
    ballFragment_out out = {};
    float3 N = fast::normalize(in.n);
    float R = _316.shape.x;
    float z = N.z;
    float cov = smoothstep(0.0, 1.5, ((z * z) * 0.5) * R) * step(0.0, z);
    float2 u = gl_FragCoord.xy / _316.size;
    float ex = 0.5 + (0.5 * in.d.z);
    float2 pl = in.d.xy / float2((1.0499999523162841796875 + in.d.z) + (0.3499999940395355224609375 * (1.0 - ex)));
    float2 rd = in.d.xy / float2(fast::max(length(in.d.xy), 0.001000000047497451305389404296875));
    float turn = R * fast::max(length(in.d.xy), 0.0199999995529651641845703125);
    float param = 0.20999999344348907470703125 / R;
    float4 n1 = noiseT.sample(noiseTSmplr, ((pl * 0.20999999344348907470703125) + float2(0.37000000476837158203125)), level(lodOf(param)));
    float param_1 = 0.550000011920928955078125 / R;
    float4 n2 = noiseT.sample(noiseTSmplr, (((pl * 0.519999980926513671875) + (n1.xy * 0.1599999964237213134765625)) + float2(0.10999999940395355224609375)), level(lodOf(param_1)));
    float param_2 = 0.949999988079071044921875;
    float param_3 = 0.3499999940395355224609375;
    float param_4 = ex;
    float fall = stepDown(param_2, param_3, param_4);
    float param_5 = 0.300000011920928955078125 / turn;
    float st = noiseT.sample(noiseTSmplr, (((rd * 0.300000011920928955078125) + (pl * 0.02999999932944774627685546875)) + float2(0.60000002384185791015625)), level(lodOf(param_5))).z;
    float param_6 = 0.75 / turn;
    float st2 = noiseT.sample(noiseTSmplr, ((rd * 0.75) + (pl * 0.0500000007450580596923828125)), level(lodOf(param_6))).x;
    float un = (((0.4000000059604644775390625 + (1.35000002384185791015625 * smoothstep(0.25, 0.85000002384185791015625, n1.z))) + (0.699999988079071044921875 * (n2.x - 0.5))) + (((st - 0.5) * 1.7000000476837158203125) * fall)) + (((st2 - 0.5) * 1.0) * fall);
    un *= mix(1.0, 0.7200000286102294921875 + (0.75 * smoothstep(-0.699999988079071044921875, 0.800000011920928955078125, in.d.y)), _316.thin);
    un = fast::max(un, 0.180000007152557373046875);
    float2 hs = (float2(dfdx(un), -dfdy(un)) * R) * mix(0.054999999701976776123046875, 0.0199999995529651641845703125, _316.thin);
    if (cov <= 0.0)
    {
        discard_fragment();
    }
    float base = mix(2.599999904632568359375, 0.1500000059604644775390625, sqrt(_316.thin));
    float param_7 = 0.4199999868869781494140625;
    float param_8 = 0.0599999986588954925537109375;
    float param_9 = ex;
    float neck = stepDown(param_7, param_8, param_9);
    float T = (base * un) + (neck * 0.800000011920928955078125);
    float2 kn = (float2(gl_FragCoord.x, _316.size.y - gl_FragCoord.y) - _316.C) / (float2(1.7000000476837158203125, 1.14999997615814208984375) * _316.shape.y);
    float kr = length(kn);
    float knot = (exp(((-kr) * kr) * 0.89999997615814208984375) * (0.75 + (0.5 * noiseT.sample(noiseTSmplr, (((kn / float2(fast::max(kr, 0.00999999977648258209228515625))) * 0.5) + float2(0.20000000298023223876953125)), level(1.0)).x))) * smoothstep(0.1500000059604644775390625, 0.5, _316.thin);
    T += (knot * 1.5);
    float3 N0 = N;
    hs /= float2(1.0 + (length(hs) * 2.0));
    N = fast::normalize(float3(N.xy - hs, fast::max(N.z, 0.0199999995529651641845703125)));
    float zz = fast::clamp(N.z, 0.100000001490116119384765625, 1.0);
    float path = fast::min(T / zz, T * 4.5) * mix(1.0, 2.0, _316.thin);
    float bend = powr(1.0 - zz, 2.2000000476837158203125);
    float2 P = ((float2(u.x, 1.0 - u.y) * _316.size) + ((N.xy * R) * (((-0.300000011920928955078125) * bend) - 0.0350000001490116119384765625))) + ((hs * R) * 0.100000001490116119384765625);
    float2 param_10 = P;
    float param_11;
    float2 _1095 = warp(param_10, param_11, _316);
    float hole = param_11;
    float2 Q = _1095;
    float2 cu = float2(Q.x / _316.size.x, 1.0 - (Q.y / _316.size.y));
    float3 param_12 = cam.sample(camSmplr, cu).xyz;
    float3 sharp = lin(param_12);
    float2 param_13 = cu;
    float param_14 = 2.599999904632568359375;
    float3 soft = envAt(param_13, param_14, env, envSmplr);
    float3 back = (mix(sharp, soft, float3(fast::clamp((0.0599999986588954925537109375 + (0.3400000035762786865234375 * path)) + (bend * 0.60000002384185791015625), 0.0, 1.0))) * (1.0 - (hole * 0.89999997615814208984375))) * float3(0.920000016689300537109375, 0.800000011920928955078125, 0.839999973773956298828125);
    float fr = 1.0 - zz;
    float2 param_15 = u;
    float3 param_16 = N;
    float param_17 = path;
    float3 param_18 = back;
    float4 param_19 = in.k;
    float3 param_20 = in.amb;
    float param_21 = 1.0;
    float3 c = flesh(param_15, param_16, param_17, param_18, param_19, param_20, param_21, env, envSmplr);
    c *= mix(float3(1.0), float3(0.800000011920928955078125, 0.519999980926513671875, 0.60000002384185791015625), float3(smoothstep(0.449999988079071044921875, 1.0, fr) * _316.thin));
    float3 Rr = reflect(float3(0.0, 0.0, -1.0), N);
    float3 Rb = float3((-Rr.xy) * 0.800000011920928955078125, Rr.z);
    float f = 0.04500000178813934326171875 + (0.62000000476837158203125 * powr(fr, 3.599999904632568359375));
    float gl = mix(0.75, 1.0, _316.thin);
    float2 param_22 = u;
    float3 param_23 = Rr;
    float param_24 = mix(2.599999904632568359375, 1.2999999523162841796875, _316.thin);
    c += (((mirror(param_22, param_23, param_24, env, envSmplr) * f) * gl) * 1.25);
    float4 param_25 = in.k;
    float3 L = keyDir(param_25);
    float3 H = fast::normalize(L + float3(0.0, 0.0, 1.0));
    float3 hx = fast::normalize(cross(float3(0.0, 1.0, 0.0), H));
    float3 hy = cross(H, hx);
    float3 Nh = fast::normalize(mix(N, N0, float3(0.85000002384185791015625)));
    float2 w = float2(dot(Nh, hx), dot(Nh, hy));
    w.x += ((w.y * w.y) * 1.2000000476837158203125);
    float2 b = abs(w) - float2(0.07500000298023223876953125, 0.115000002086162567138671875);
    float box = length(fast::max(b, float2(0.0))) + fast::min(fast::max(b.x, b.y), 0.0);
    float win = 1.0 - smoothstep(-0.01200000010430812835693359375, 0.04500000178813934326171875, box);
    float nh = fast::max(dot(Nh, H), 0.0);
    float3 Lb = fast::normalize(float3((-L.xy) * 0.949999988079071044921875, L.z));
    float3 Hb = fast::normalize(Lb + float3(0.0, 0.0, 1.0));
    float nb = fast::max(dot(Nh, Hb), 0.0);
    c += ((in.k.xyz * ((((win * mix(0.449999988079071044921875, 0.949999988079071044921875, _316.thin)) * (0.75 + (0.25 * n2.y))) + (powr(nh, 22.0) * 0.17000000178813934326171875)) + (powr(nh, 240.0) * 0.800000011920928955078125))) + ((((in.k.xyz * float3(1.0, 0.7200000286102294921875, 0.800000011920928955078125)) * ((powr(nb, 70.0) * 0.23999999463558197021484375) + (powr(nb, 500.0) * 0.699999988079071044921875))) * _316.thin) * exp((-path) * 0.5)));
    if (_316.free < 0.5)
    {
        float2 A = ((float2(u.x, 1.0 - u.y) * _316.size) - _316.spot.xy) / float2(_316.S);
        A = float2(dot(A, _316.spot.zw), dot(A, float2(-_316.spot.w, _316.spot.z)));
        float _1403;
        if (A.x < 0.0)
        {
            _1403 = (-A.x) / _316.mouth.z;
        }
        else
        {
            _1403 = A.x / _316.mouth.w;
        }
        float side = _1403;
        float t = side * side;
        float up = mix(_316.mouth.x, _316.corner, t);
        float low = mix(_316.mouth.y, _316.corner, t);
        float gap = fast::min(A.y - up, low - A.y);
        cov *= smoothstep(-0.699999988079071044921875, 0.699999988079071044921875, (gap + _316.free) * _316.S);
        c *= mix(0.4199999868869781494140625 + (0.579999983310699462890625 * smoothstep(0.0, 0.550000011920928955078125, (A.y - up) / fast::max(low - up, 0.00200000009499490261077880859375))), 1.0, smoothstep(0.0, 0.119999997317790985107421875, _316.free));
    }
    out.o = (float4(sqrt(fast::max(c, float3(0.0))), 1.0) * cov) * _316.on;
    return out;
}
"""

    private val ballFragmentLight = MetalStage(
        text = BALL_FRAGMENT_LIGHT,
        entry = "ballFragment",
        size = 384,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "faces" to MetalNumbers(16, 1),
            "fO" to MetalNumbers(32, 4, count = 4, stride = 16),
            "fA" to MetalNumbers(96, 4, count = 4, stride = 16),
            "fJ" to MetalNumbers(160, 4, count = 4, stride = 16),
            "fK" to MetalNumbers(224, 4, count = 4, stride = 16),
            "shape" to MetalNumbers(288, 4),
            "S" to MetalNumbers(304, 1),
            "thin" to MetalNumbers(308, 1),
            "on" to MetalNumbers(312, 1),
            "free" to MetalNumbers(316, 1),
            "corner" to MetalNumbers(320, 1),
            "spot" to MetalNumbers(336, 4),
            "mouth" to MetalNumbers(352, 4),
            "C" to MetalNumbers(368, 2),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "noiseT" to 2),
        samplers = mapOf("cam" to 0, "env" to 1, "noiseT" to 2),
    )

    private const val TEAR_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float S;
    float burst;
    float on;
    float3 hole0;
};

struct tearFragment_out
{
    float4 o [[color(0)]];
};

struct tearFragment_in
{
    float3 n [[user(locn0)]];
    float3 d [[user(locn1)]];
    float2 fall [[user(locn2)]];
    float4 k [[user(locn3), flat]];
    float3 amb [[user(locn4), flat]];
};

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float3 param_2 = e;
    float m = lum(param_2);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment tearFragment_out tearFragment(tearFragment_in in [[stage_in]], constant Numbers& _299 [[buffer(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], float4 gl_FragCoord [[position]])
{
    tearFragment_out out = {};
    float3 dd = fast::normalize(in.d);
    float3 N = fast::normalize(in.n);
    if (N.z < 0.0)
    {
        N = -N;
    }
    float2 pl = in.d.xy / float2(1.39999997615814208984375 + in.d.z);
    float2 u = gl_FragCoord.xy / _299.size;
    float3 h1 = fast::normalize((_299.hole0.zxy * float3(1.0, -1.0, 0.60000002384185791015625)) + float3(0.3499999940395355224609375, 0.100000001490116119384765625, 0.550000011920928955078125));
    float3 h2 = fast::normalize(float3(-_299.hole0.y, _299.hole0.x, 0.20000000298023223876953125) - float3(0.3499999940395355224609375, -0.25, -0.300000011920928955078125));
    float j = ((noiseT.sample(noiseTSmplr, ((pl * 0.3400000035762786865234375) + _299.hole0.xy), level(1.0)).y - 0.5) * 1.0) + ((noiseT.sample(noiseTSmplr, ((pl * 0.949999988079071044921875) + _299.hole0.yx), level(0.0)).x - 0.5) * 0.4199999868869781494140625);
    float open = 1.0 - powr(1.0 - _299.burst, 1.89999997615814208984375);
    float w = fast::min(acos(fast::clamp(dot(dd, _299.hole0), -1.0, 1.0)) - (open * 1.75), fast::min((acos(fast::clamp(dot(dd, h1), -1.0, 1.0)) - (open * 1.0499999523162841796875)) + 0.1599999964237213134765625, (acos(fast::clamp(dot(dd, h2), -1.0, 1.0)) - (open * 0.949999988079071044921875)) + 0.2199999988079071044921875)) + ((j * 0.800000011920928955078125) * fast::min(_299.burst * 4.0, 1.0));
    float fw = fast::max(fwidth(w), 9.9999997473787516355514526367188e-05);
    float torn = smoothstep((-fw) * 0.60000002384185791015625, fw * 0.60000002384185791015625, w);
    float rim = exp(((-w) * w) / 0.01400000043213367462158203125);
    float nz = noiseT.sample(noiseTSmplr, ((pl * 0.800000011920928955078125) + float2(0.300000011920928955078125)), level(1.0)).z;
    float fold = noiseT.sample(noiseTSmplr, (float2(in.fall.y * 0.319999992847442626953125, in.d.z * 0.100000001490116119384765625) + _299.hole0.yz), level(0.0)).x;
    float2 hs = ((float2(dfdx(fold + (rim * 0.3499999940395355224609375)), -dfdy(fold + (rim * 0.3499999940395355224609375))) * _299.S) * 0.0350000001490116119384765625) * (0.4000000059604644775390625 + _299.burst);
    if (torn <= 0.0)
    {
        discard_fragment();
    }
    hs /= float2(1.0 + (length(hs) * 0.800000011920928955078125));
    N = fast::normalize(float3(N.xy - hs, fast::max(N.z, 0.1500000059604644775390625)));
    float T = (((0.1599999964237213134765625 + (0.300000011920928955078125 * _299.burst)) + ((0.449999988079071044921875 * nz) * _299.burst)) + (rim * 1.10000002384185791015625)) + ((0.3499999940395355224609375 * smoothstep(0.550000011920928955078125, 0.89999997615814208984375, fold)) * _299.burst);
    float zz = fast::clamp(N.z, 0.20000000298023223876953125, 1.0);
    float path = fast::min(T / zz, T * 3.0);
    float2 param = u;
    float param_1 = 3.0;
    float2 param_2 = u;
    float3 param_3 = N;
    float param_4 = path;
    float3 param_5 = envAt(param, param_1, env, envSmplr) * float3(0.949999988079071044921875, 0.7200000286102294921875, 0.7799999713897705078125);
    float4 param_6 = in.k;
    float3 param_7 = in.amb;
    float param_8 = mix(1.0, 0.86000001430511474609375, fold * _299.burst);
    float3 c = flesh(param_2, param_3, param_4, param_5, param_6, param_7, param_8, env, envSmplr);
    float a = mix(0.62000000476837158203125, 1.0, 1.0 - exp((-path) * 2.2000000476837158203125));
    float4 param_9 = in.k;
    float3 H = fast::normalize(keyDir(param_9) + float3(0.0, 0.0, 1.0));
    float nh = fast::max(dot(N, H), 0.0);
    float3 R = reflect(float3(0.0, 0.0, -1.0), N);
    float2 param_10 = u;
    float3 param_11 = R;
    float param_12 = 2.2000000476837158203125;
    float3 sheen = (mirror(param_10, param_11, param_12, env, envSmplr) * (0.0500000007450580596923828125 + (0.60000002384185791015625 * powr(1.0 - zz, 3.2000000476837158203125)))) + (in.k.xyz * ((powr(nh, 24.0) * 0.1599999964237213134765625) + (powr(nh, 150.0) * 1.10000002384185791015625)));
    a *= (1.0 - (smoothstep(0.800000011920928955078125, 1.0, in.fall.x) * smoothstep(0.62000000476837158203125, 1.0, _299.burst)));
    out.o = ((float4(sqrt(fast::max(c + sheen, float3(0.0))), 1.0) * torn) * _299.on) * a;
    return out;
}
"""

    private val tearFragmentLight = MetalStage(
        text = TEAR_FRAGMENT_LIGHT,
        entry = "tearFragment",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "S" to MetalNumbers(16, 1),
            "burst" to MetalNumbers(20, 1),
            "on" to MetalNumbers(24, 1),
            "hole0" to MetalNumbers(32, 3),
        ),
        textures = mapOf("env" to 1, "noiseT" to 2),
        samplers = mapOf("env" to 1, "noiseT" to 2),
    )

    private const val SHRED_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
};

struct shredFragment_out
{
    float4 o [[color(0)]];
};

struct shredFragment_in
{
    float2 q [[user(locn0)]];
    float4 vb [[user(locn1), flat]];
    float4 k [[user(locn3), flat]];
    float3 amb [[user(locn4), flat]];
    float3 ax [[user(locn5), flat]];
    float3 ay [[user(locn6), flat]];
    float3 az [[user(locn7), flat]];
};

static inline __attribute__((always_inline))
float D(thread const float2& p, thread const float& s, thread const float& l, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float2 w = ((noiseT.sample(noiseTSmplr, ((p * 0.0500000007450580596923828125) + float2(s * 0.37000000476837158203125)), level(l)).xy - float2(0.5)) * 1.10000002384185791015625) + ((noiseT.sample(noiseTSmplr, ((p * 0.17000000178813934326171875) + float2(s * 0.709999978542327880859375)), level(l + 1.7000000476837158203125)).zw - float2(0.5)) * 0.37999999523162841796875);
    float2 v = p + w;
    v.x += (((v.y * v.y) * (fract(s * 7.30000019073486328125) - 0.5)) * 1.2999999523162841796875);
    v.x *= (1.0 + (2.2000000476837158203125 * fract(s * 3.7000000476837158203125)));
    return 0.60000002384185791015625 - length(v);
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float lodOf(thread const float& f)
{
    return fast::max(log2(f) + 8.0, 0.0);
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 keyDir(thread const float4& k)
{
    return fast::normalize(float3(k.w * 0.75, -0.579999983310699462890625, 0.62000000476837158203125));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 flesh(thread const float2& u, thread const float3& n, thread const float& T, thread const float3& back, thread const float4& k, thread const float3& amb, thread const float& cav, texture2d<float> env, sampler envSmplr)
{
    float4 param = k;
    float3 L = keyDir(param);
    float3 param_1 = k.xyz;
    float3 key = mix(float3(lum(param_1)), k.xyz, float3(0.319999992847442626953125));
    float nl = dot(n, L);
    float3 w = float3(0.75, 0.37999999523162841796875, 0.4600000083446502685546875);
    float3 d = fast::max((float3(nl) + w) / (float3(1.0) + w), float3(0.0));
    d *= d;
    float3 param_2 = amb;
    float3 a = mix(float3(lum(param_2)), amb, float3(0.319999992847442626953125)) * (0.949999988079071044921875 - (0.4000000059604644775390625 * n.y));
    float3 light = ((a * 1.14999997615814208984375) + ((key * d) * 1.10000002384185791015625)) * cav;
    float3 deep = powr(float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625), float3(1.0 + (0.20000000298023223876953125 * fast::min(T, 2.2000000476837158203125))));
    float2 param_3 = u;
    float param_4 = 4.5;
    float3 behind = envAt(param_3, param_4, env, envSmplr);
    float s = 1.0 - exp((-T) * 1.5499999523162841796875);
    float3 tr = exp(float3(0.2199999988079071044921875, 1.25, 0.800000011920928955078125) * (-T));
    float3 glow = ((float3(0.939999997615814208984375, 0.2949999868869781494140625, 0.435000002384185791015625) * ((behind * 0.550000011920928955078125) + (key * 0.1599999964237213134765625))) * exp((-T) * 0.89999997615814208984375)) * (1.0 - (s * 0.4000000059604644775390625));
    return ((back * tr) * (1.0 - (s * 0.800000011920928955078125))) + (((deep * light) + (glow * 0.800000011920928955078125)) * s);
}

static inline __attribute__((always_inline))
float3 mirror(thread const float2& u, thread const float3& R, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float2 param = float2(0.5) + ((float2(R.x, -R.y) * float2(0.4199999868869781494140625, 0.4000000059604644775390625)) + float2(0.0, 0.0599999986588954925537109375));
    float param_1 = l;
    float3 e = envAt(param, param_1, env, envSmplr);
    float3 param_2 = e;
    float m = lum(param_2);
    return e * (1.0 + ((5.0 * m) * m));
}

fragment shredFragment_out shredFragment(shredFragment_in in [[stage_in]], constant Numbers& _575 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> noiseT [[texture(2)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler noiseTSmplr [[sampler(2)]], float4 gl_FragCoord [[position]])
{
    shredFragment_out out = {};
    float s = in.vb.z;
    float r = in.vb.x;
    float soft = (1.2000000476837158203125 + in.vb.y) / r;
    float l = fast::max(log2(12.80000019073486328125 / r), 0.0);
    float2 param = in.q;
    float param_1 = s;
    float param_2 = l;
    float d = D(param, param_1, param_2, noiseT, noiseTSmplr);
    float aa = fast::max(soft * 0.5, fwidth(d) * 0.800000011920928955078125);
    float cov = smoothstep(-aa, aa, d) * in.vb.w;
    if (cov < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float e = 0.0500000007450580596923828125;
    float2 param_3 = in.q + float2(e, 0.0);
    float param_4 = s;
    float param_5 = l;
    float2 param_6 = in.q + float2(0.0, e);
    float param_7 = s;
    float param_8 = l;
    float2 g = float2(D(param_3, param_4, param_5, noiseT, noiseTSmplr) - d, D(param_6, param_7, param_8, noiseT, noiseTSmplr) - d) / float2(e);
    float param_9 = (d - 0.070000000298023223876953125) / 0.0599999986588954925537109375;
    float rim = exp(-sq(param_9));
    float param_10 = 0.12999999523162841796875 / r;
    float l1 = lodOf(param_10);
    float nz = noiseT.sample(noiseTSmplr, ((in.q * 0.12999999523162841796875) + float2(s)), level(l1)).x;
    float2 h = float2(noiseT.sample(noiseTSmplr, (((in.q * 0.12999999523162841796875) + float2(s)) + float2(0.01200000010430812835693359375, 0.0)), level(l1)).x - nz, noiseT.sample(noiseTSmplr, (((in.q * 0.12999999523162841796875) + float2(s)) + float2(0.0, 0.01200000010430812835693359375)), level(l1)).x - nz) * 7.0;
    float2 cu = (((in.q * float2(0.550000011920928955078125, -0.25)) * ((fract(s * 5.099999904632568359375) * 2.0) - 0.60000002384185791015625)) - (((g * (0.070000000298023223876953125 - d)) * step(d, 0.14000000059604644775390625)) * 6.0)) - h;
    float3 N = fast::normalize(((in.ax * cu.x) + (in.ay * cu.y)) + (in.az * 0.89999997615814208984375));
    if (N.z < 0.0)
    {
        N.z = -N.z;
    }
    N = fast::normalize(N + float3(0.0, 0.0, 0.119999997317790985107421875));
    float T = (0.4199999868869781494140625 + (rim * 0.89999997615814208984375)) + (nz * 0.699999988079071044921875);
    float2 u = gl_FragCoord.xy / _575.size;
    float3 param_11 = cam.sample(camSmplr, (u + (((float2(N.x, -N.y) * r) * 0.1500000059604644775390625) / _575.size))).xyz;
    float3 back = lin(param_11);
    float2 param_12 = u;
    float3 param_13 = N;
    float param_14 = T / fast::max(N.z, 0.3499999940395355224609375);
    float3 param_15 = back;
    float4 param_16 = in.k;
    float3 param_17 = in.amb;
    float param_18 = 1.0;
    float3 c = flesh(param_12, param_13, param_14, param_15, param_16, param_17, param_18, env, envSmplr);
    float4 param_19 = in.k;
    float3 H = fast::normalize(keyDir(param_19) + float3(0.0, 0.0, 1.0));
    float nh = fast::max(dot(N, H), 0.0);
    float2 param_20 = u;
    float3 param_21 = reflect(float3(0.0, 0.0, -1.0), N);
    float param_22 = 2.7999999523162841796875;
    c += ((in.k.xyz * ((powr(nh, 60.0) * 0.699999988079071044921875) + (powr(nh, 14.0) * 0.1599999964237213134765625))) + (mirror(param_20, param_21, param_22, env, envSmplr) * (0.0500000007450580596923828125 + (0.5 * powr(fast::max(1.0 - N.z, 0.0), 3.0)))));
    out.o = float4(sqrt(fast::max(c, float3(0.0))), 1.0) * cov;
    return out;
}
"""

    private val shredFragmentLight = MetalStage(
        text = SHRED_FRAGMENT_LIGHT,
        entry = "shredFragment",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "noiseT" to 2),
        samplers = mapOf("cam" to 0, "env" to 1, "noiseT" to 2),
    )

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xa11686a23621f1eduL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x7f5dd2a64d24a214uL),
        "light" to MetalProgram(fullVertex, lightFragment, 0x66a9a81ce614bd61uL),
        "relief" to MetalProgram(fullVertex, reliefFragment, 0x38ca6abf600d28efuL),
        "picture" to MetalProgram(pictureVertex, pictureFragment, 0xc41b94e0aa820bebuL),
        "web" to MetalProgram(webVertex, webFragment, 0x2da1bf8dc3762327uL),
        "skin" to MetalProgram(skinVertex, skinFragment, 0x98cd3e6fcbaa7c92uL),
        "rope" to MetalProgram(ropeVertex, ropeFragment, 0xec9cb3df456af9a0uL),
        "ball" to MetalProgram(ballVertex, ballFragment, 0xe9b0e719e8594752uL),
        "tear" to MetalProgram(tearVertex, tearFragment, 0xc6275148efe93504uL),
        "shred" to MetalProgram(shredVertex, shredFragment, 0x555b354b3236041duL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0x87d747f1a195d34duL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x92d2f84b4478d8f4uL),
        "light" to MetalProgram(fullVertex, lightFragment, 0xae7b2e5d116b8341uL),
        "relief" to MetalProgram(fullVertex, reliefFragment, 0x30c25d59f654990fuL),
        "picture" to MetalProgram(pictureVertex, pictureFragment, 0x47f6e1c271ee2453uL),
        "web" to MetalProgram(webVertex, webFragmentLight, 0xd891f7c7f0555883uL),
        "skin" to MetalProgram(skinVertex, skinFragmentLight, 0x8666da585f25025auL),
        "rope" to MetalProgram(ropeVertex, ropeFragmentLight, 0x876ba2f63977c908uL),
        "ball" to MetalProgram(ballVertex, ballFragmentLight, 0xf829d511e83f0e1euL),
        "tear" to MetalProgram(tearVertex, tearFragmentLight, 0x2a0b0f6ac591c158uL),
        "shred" to MetalProgram(shredVertex, shredFragmentLight, 0x94396a9e0b5beddduL),
    )
}
