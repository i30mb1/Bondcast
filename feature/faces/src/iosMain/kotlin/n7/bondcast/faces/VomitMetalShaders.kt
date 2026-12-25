package n7.bondcast.faces

/**
 * [VomitShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.
 */
internal object VomitMetalShaders {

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

    private const val FILM_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 grav[4];
    float dt;
};

struct filmFragment_out
{
    float4 o [[color(0)]];
};

struct filmFragment_in
{
    float2 uv [[user(locn0)]];
};

fragment filmFragment_out filmFragment(filmFragment_in in [[stage_in]], constant Numbers& _27 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> film [[texture(1)]], sampler noiseTSmplr [[sampler(0)]], sampler filmSmplr [[sampler(1)]])
{
    filmFragment_out out = {};
    float tile = floor(in.uv.x * 4.0);
    float4 k = _27.grav[int(tile)];
    float2 g = k.xy;
    float dry = k.z;
    float2 t = float2((in.uv.x * 4.0) - tile, in.uv.y);
    float ch = noiseT.sample(noiseTSmplr, ((t * float2(2.599999904632568359375, 0.5)) + float2(tile * 0.310000002384185791015625)), level(1.79354918003082275390625)).x;
    float h0 = film.sample(filmSmplr, in.uv).x;
    float2 v = ((g * (0.0040000001899898052215576171875 + ((0.0500000007450580596923828125 * h0) * h0))) * (0.20000000298023223876953125 + (1.60000002384185791015625 * ch))) + ((((g * 0.4199999868869781494140625) * k.w) * (0.25 + (1.2999999523162841796875 * ch))) * smoothstep(0.0500000007450580596923828125, 0.89999997615814208984375, h0));
    float2 q = fast::clamp(t - (v * _27.dt), float2(0.0040000001899898052215576171875), float2(0.995999991893768310546875));
    float2 e = float2(0.001302083372138440608978271484375, 0.0052083334885537624359130859375);
    float2 s = float2((q.x + tile) / 4.0, q.y);
    float4 c = film.sample(filmSmplr, s);
    float4 b = (((film.sample(filmSmplr, (s + float2(e.x, 0.0))) + film.sample(filmSmplr, (s - float2(e.x, 0.0)))) + film.sample(filmSmplr, (s + float2(0.0, e.y)))) + film.sample(filmSmplr, (s - float2(0.0, e.y)))) * 0.25;
    c = mix(c, b, float4(1.0 - exp(((-_27.dt) * 18.0) * dry)));
    float m = (smoothstep(0.0, 0.02999999932944774627685546875, t.x) * (1.0 - smoothstep(0.9700000286102294921875, 1.0, t.x))) * (1.0 - smoothstep(0.9700000286102294921875, 1.0, t.y));
    out.o = float4(fast::max(0.0, c.x - ((_27.dt * dry) * (0.3499999940395355224609375 + c.x))) * m, 0.0, c.z, 1.0);
    return out;
}
"""

    private val filmFragment = MetalStage(
        text = FILM_FRAGMENT,
        entry = "filmFragment",
        size = 80,
        numbers = mapOf(
            "grav" to MetalNumbers(0, 4, count = 4, stride = 16),
            "dt" to MetalNumbers(64, 1),
        ),
        textures = mapOf("noiseT" to 0, "film" to 1),
        samplers = mapOf("noiseT" to 0, "film" to 1),
    )

    private const val DAB_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct dabVertex_out
{
    float2 q [[user(locn0)]];
    float4 v [[user(locn1)]];
    float4 gl_Position [[position]];
};

struct dabVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
};

vertex dabVertex_out dabVertex(dabVertex_in in [[stage_in]], uint gl_VertexID [[vertex_id]])
{
    dabVertex_out out = {};
    float2 c = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    out.q = c;
    out.v = in.b;
    float2 t = in.a.xy + (c * in.a.zw);
    out.gl_Position = float4(((in.b.x + fast::clamp(t.x, 0.0, 1.0)) / 2.0) - 1.0, (t.y * 2.0) - 1.0, 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val dabVertex = MetalStage(
        text = DAB_VERTEX,
        entry = "dabVertex",
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4)),
    )

    private const val DAB_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct dabFragment_out
{
    float4 o [[color(0)]];
};

struct dabFragment_in
{
    float2 q [[user(locn0)]];
    float4 v [[user(locn1), flat]];
};

fragment dabFragment_out dabFragment(dabFragment_in in [[stage_in]])
{
    dabFragment_out out = {};
    float d = dot(in.q, in.q);
    if (d > 1.0)
    {
        discard_fragment();
    }
    float k = 1.0 - d;
    out.o = float4((in.v.y * k) * sqrt(k), in.v.y * k, in.v.z, 1.0);
    return out;
}
"""

    private val dabFragment = MetalStage(
        text = DAB_FRAGMENT,
        entry = "dabFragment",
    )

    private const val MASK_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct maskVertex_out
{
    float4 v [[user(locn0)]];
    float4 gl_Position [[position]];
};

struct maskVertex_in
{
    float2 a [[attribute(0)]];
    float4 b [[attribute(1)]];
};

vertex maskVertex_out maskVertex(maskVertex_in in [[stage_in]], constant Numbers& _28 [[buffer(0)]])
{
    maskVertex_out out = {};
    out.v = in.b;
    out.gl_Position = float4(((in.a.x / _28.size.x) * 2.0) - 1.0, 1.0 - ((in.a.y / _28.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val maskVertex = MetalStage(
        text = MASK_VERTEX,
        entry = "maskVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        attributes = listOf(MetalAttribute("a", 0, 2), MetalAttribute("b", 1, 4)),
    )

    private const val MASK_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct maskFragment_out
{
    float4 o [[color(0)]];
};

struct maskFragment_in
{
    float4 v [[user(locn0)]];
};

fragment maskFragment_out maskFragment(maskFragment_in in [[stage_in]])
{
    maskFragment_out out = {};
    out.o = in.v;
    return out;
}
"""

    private val maskFragment = MetalStage(
        text = MASK_FRAGMENT,
        entry = "maskFragment",
    )

    private const val SEGMENT_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct segmentVertex_out
{
    float2 q [[user(locn0)]];
    float4 vb [[user(locn1)]];
    float4 vc [[user(locn2)]];
    float4 vd [[user(locn3)]];
    float4 gl_Position [[position]];
};

struct segmentVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
    float4 c [[attribute(2)]];
    float4 d [[attribute(3)]];
};

vertex segmentVertex_out segmentVertex(segmentVertex_in in [[stage_in]], constant Numbers& _126 [[buffer(0)]], uint gl_VertexID [[vertex_id]])
{
    segmentVertex_out out = {};
    float2 k = float2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    float2 e = in.a.zw - in.a.xy;
    float L = length(e);
    float2 _39;
    if (L > 0.00999999977648258209228515625)
    {
        _39 = e / float2(L);
    }
    else
    {
        _39 = float2(0.0, 1.0);
    }
    float2 x = _39;
    float2 y = float2(-x.y, x.x);
    float R = fast::max(in.b.x, in.b.y) * 2.0;
    out.q = float2(mix(-R, L + R, k.x), mix(-R, R, k.y));
    out.vb = in.b;
    out.vc = in.c;
    out.vd = float4(L, in.d.xyz);
    float2 p = (in.a.xy + (x * out.q.x)) + (y * out.q.y);
    out.gl_Position = float4(((p.x / _126.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _126.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val segmentVertex = MetalStage(
        text = SEGMENT_VERTEX,
        entry = "segmentVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 4), MetalAttribute("d", 3, 4)),
    )

    private const val SEGMENT_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct segmentFragment_out
{
    float4 A [[color(0)]];
    float4 B [[color(1)]];
};

struct segmentFragment_in
{
    float2 q [[user(locn0)]];
    float4 vb [[user(locn1), flat]];
    float4 vc [[user(locn2), flat]];
    float4 vd [[user(locn3), flat]];
};

static inline __attribute__((always_inline))
float turnOf(thread const float2& q)
{
    float _20;
    if (dot(q, q) > 9.9999999392252902907785028219223e-09)
    {
        _20 = precise::atan2(q.y, q.x) * 0.15915499627590179443359375;
    }
    else
    {
        _20 = 0.0;
    }
    return _20;
}

fragment segmentFragment_out segmentFragment(segmentFragment_in in [[stage_in]], texture2d<float> noiseT [[texture(0)]], sampler noiseTSmplr [[sampler(0)]])
{
    segmentFragment_out out = {};
    float L = in.vd.x;
    float r;
    float v;
    float F;
    if (in.vd.y < 0.5)
    {
        float t = fast::clamp(in.q.x / fast::max(L, 0.00999999977648258209228515625), 0.0, 1.0);
        r = mix(in.vb.x, in.vb.y, t);
        v = mix(in.vb.z, in.vb.w, t);
        F = exp(((-in.q.y) * in.q.y) / (r * r)) * (smoothstep(-1.2000000476837158203125, 1.2000000476837158203125, in.q.x / r) - smoothstep(-1.2000000476837158203125, 1.2000000476837158203125, (in.q.x - L) / r));
    }
    else
    {
        r = in.vb.x;
        v = in.vb.z;
        if (in.vd.y > 1.5)
        {
            float far = length(in.q);
            float2 param = in.q;
            float n = noiseT.sample(noiseTSmplr, float2(turnOf(param) + in.vd.z, in.vd.z * 3.7000000476837158203125), level(log2(81.48799896240234375 / fast::max(far, 2.0)))).y;
            float w = mix(1.0, 0.550000011920928955078125 + (0.89999997615814208984375 * n), smoothstep(0.100000001490116119384765625, 1.10000002384185791015625, far / r));
            float dd = dot(in.q, in.q) / (((r * r) * w) * w);
            if (dd > 4.0)
            {
                discard_fragment();
            }
            float k = exp(-dd) * in.vc.z;
            F = k * 0.800000011920928955078125;
            out.A = float4(F, (F * r) * 0.5, 0.0, 0.0);
            out.B = float4(F * in.vc.y, (F * in.vc.w) * 0.001000000047497451305389404296875, (((k * (1.0 - (0.550000011920928955078125 * dd))) * (1.0 - smoothstep(2.599999904632568359375, 4.0, dd))) * r) / in.vc.w, 0.0);
            return out;
        }
        F = exp((-dot(in.q, in.q)) / (r * r));
    }
    F *= in.vc.z;
    if (F < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float w_1 = F * in.vd.w;
    float _258;
    if (in.vd.y < 0.5)
    {
        _258 = fast::clamp(in.q.y / r, -1.60000002384185791015625, 1.60000002384185791015625) * 0.1500000059604644775390625;
    }
    else
    {
        _258 = 0.0;
    }
    out.A = float4(F, F * r, w_1 * (in.vc.x - _258), w_1 * v);
    out.B = float4(F * in.vc.y, (F * in.vc.w) * 0.001000000047497451305389404296875, 0.0, w_1);
    return out;
}
"""

    private val segmentFragment = MetalStage(
        text = SEGMENT_FRAGMENT,
        entry = "segmentFragment",
        textures = mapOf("noiseT" to 0),
        samplers = mapOf("noiseT" to 0),
        outputs = 2,
    )

    private const val SKIN_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct skinVertex_out
{
    float3 t [[user(locn0)]];
    float4 gl_Position [[position]];
};

struct skinVertex_in
{
    float2 a [[attribute(0)]];
    float3 b [[attribute(1)]];
};

vertex skinVertex_out skinVertex(skinVertex_in in [[stage_in]], constant Numbers& _29 [[buffer(0)]])
{
    skinVertex_out out = {};
    out.t = in.b;
    out.gl_Position = float4(((in.a.x / _29.size.x) * 2.0) - 1.0, 1.0 - ((in.a.y / _29.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val skinVertex = MetalStage(
        text = SKIN_VERTEX,
        entry = "skinVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        attributes = listOf(MetalAttribute("a", 0, 2), MetalAttribute("b", 1, 3)),
    )

    private const val SKIN_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float tile;
    float S;
    float drain;
    float shown;
};

struct skinFragment_out
{
    float4 A [[color(0)]];
    float4 B [[color(1)]];
};

struct skinFragment_in
{
    float3 t [[user(locn0)]];
};

static inline __attribute__((always_inline))
float lodOf(thread const float2& dx, thread const float2& dy)
{
    return (0.5 * log2(fast::max(fast::max(dot(dx, dx), dot(dy, dy)), 9.9999999600419720025001879548654e-13))) + 8.0;
}

static inline __attribute__((always_inline))
float4 noiseAt(thread const float2& k, thread const float& shift, texture2d<float> noiseT, sampler noiseTSmplr, thread float3& t, constant Numbers& _51, thread float2& gx, thread float2& gy)
{
    float2 param = gx * k;
    float2 param_1 = gy * k;
    return noiseT.sample(noiseTSmplr, ((t.xy * k) + float2(_51.tile * shift)), level(lodOf(param, param_1)));
}

fragment skinFragment_out skinFragment(skinFragment_in in [[stage_in]], constant Numbers& _51 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> film [[texture(1)]], sampler noiseTSmplr [[sampler(0)]], sampler filmSmplr [[sampler(1)]])
{
    skinFragment_out out = {};
    float2 gx = dfdx(in.t.xy);
    float2 gy = dfdy(in.t.xy);
    bool _89 = in.t.x < 0.0;
    bool _97;
    if (!_89)
    {
        _97 = in.t.x > 1.0;
    }
    else
    {
        _97 = _89;
    }
    bool _105;
    if (!_97)
    {
        _105 = in.t.y < 0.0;
    }
    else
    {
        _105 = _97;
    }
    bool _112;
    if (!_105)
    {
        _112 = in.t.y > 1.0;
    }
    else
    {
        _112 = _105;
    }
    if (_112)
    {
        discard_fragment();
    }
    float4 f = film.sample(filmSmplr, float2((_51.tile + fast::clamp(in.t.x, 0.00999999977648258209228515625, 0.9900000095367431640625)) / 4.0, in.t.y));
    float2 param = float2(1.5, 0.62000000476837158203125);
    float param_1 = 0.37000000476837158203125;
    float2 param_2 = float2(4.099999904632568359375, 1.89999997615814208984375);
    float param_3 = 0.20999999344348907470703125;
    float n = (noiseAt(param, param_1, noiseT, noiseTSmplr, in.t, _51, gx, gy).x * 0.60000002384185791015625) + (noiseAt(param_2, param_3, noiseT, noiseTSmplr, in.t, _51, gx, gy).y * 0.4000000059604644775390625);
    float low = fast::clamp((in.t.y - 0.2199999988079071044921875) / 0.319999992847442626953125, 0.0, 1.0);
    float h = fast::max(f.x - (fast::max((_51.drain * 2.349999904632568359375) - (low * 0.800000011920928955078125), 0.0) * (0.62000000476837158203125 + (0.62000000476837158203125 * n))), 0.0);
    float F = ((fast::max(h - (((n - 0.300000011920928955078125) * 1.0499999523162841796875) * (1.0 - smoothstep(0.449999988079071044921875, 0.949999988079071044921875, h))), 0.0) * 1.2999999523162841796875) * smoothstep(0.0, 0.60000002384185791015625, in.t.z)) * _51.shown;
    if (F < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float2 param_4 = float2(3.2999999523162841796875, 1.89999997615814208984375);
    float param_5 = 0.430000007152557373046875;
    float2 param_6 = float2(5.69999980926513671875, 3.400000095367431640625);
    float param_7 = 0.12999999523162841796875;
    float w = (noiseAt(param_4, param_5, noiseT, noiseTSmplr, in.t, _51, gx, gy).z * 0.5) + (noiseAt(param_6, param_7, noiseT, noiseTSmplr, in.t, _51, gx, gy).w * 0.5);
    out.A = float4(F, (((F * _51.S) * (0.0054999999701976776123046875 + (0.0074999998323619365692138671875 * h))) * (0.100000001490116119384765625 + (1.89999997615814208984375 * w))) * (1.0 - (0.3499999940395355224609375 * _51.drain)), 0.0, 0.0);
    out.B = float4(F * f.z, (F * _51.S) * 0.001000000047497451305389404296875, 0.0, 0.0);
    return out;
}
"""

    private val skinFragment = MetalStage(
        text = SKIN_FRAGMENT,
        entry = "skinFragment",
        size = 16,
        numbers = mapOf(
            "tile" to MetalNumbers(0, 1),
            "S" to MetalNumbers(4, 1),
            "drain" to MetalNumbers(8, 1),
            "shown" to MetalNumbers(12, 1),
        ),
        textures = mapOf("noiseT" to 0, "film" to 1),
        samplers = mapOf("noiseT" to 0, "film" to 1),
        outputs = 2,
    )

    private const val SURFACE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 px;
    float S0;
    float stripe;
    float time;
};

struct surfaceFragment_out
{
    float4 o [[color(0)]];
};

struct surfaceFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float2 flowAt(thread const float2& p, texture2d<float> A, sampler ASmplr, texture2d<float> B, sampler BSmplr)
{
    return A.sample(ASmplr, p).zw / float2(fast::max(B.sample(BSmplr, p).w, 9.9999997473787516355514526367188e-05));
}

static inline __attribute__((always_inline))
float lodOf(thread const float2& dx, thread const float2& dy)
{
    return (0.5 * log2(fast::max(fast::max(dot(dx, dx), dot(dy, dy)), 9.9999999600419720025001879548654e-13))) + 8.0;
}

static inline __attribute__((always_inline))
float4 noiseAt(thread const float2& p, thread const float2& k, texture2d<float> noiseT, sampler noiseTSmplr, thread float2& gx, thread float2& gy)
{
    float2 param = gx * k;
    float2 param_1 = gy * k;
    return noiseT.sample(noiseTSmplr, p, level(lodOf(param, param_1)));
}

fragment surfaceFragment_out surfaceFragment(surfaceFragment_in in [[stage_in]], constant Numbers& _116 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> A [[texture(1)]], texture2d<float> B [[texture(2)]], texture2d<float> mask [[texture(3)]], sampler noiseTSmplr [[sampler(0)]], sampler ASmplr [[sampler(1)]], sampler BSmplr [[sampler(2)]], sampler maskSmplr [[sampler(3)]])
{
    surfaceFragment_out out = {};
    float4 a = A.sample(ASmplr, in.uv);
    float4 b = B.sample(BSmplr, in.uv);
    float2 fl = a.zw / float2(fast::max(b.w, 9.9999997473787516355514526367188e-05));
    float2 gx = dfdx(fl);
    float2 gy = dfdy(fl);
    if (a.x < 0.0199999995529651641845703125)
    {
        out.o = float4(-0.20000000298023223876953125, _116.S0 * 0.001000000047497451305389404296875, 0.5, 0.0);
        return out;
    }
    float2 h2 = _116.px * 2.0;
    float2 param = in.uv + float2(h2.x, 0.0);
    float2 param_1 = in.uv - float2(h2.x, 0.0);
    float2 param_2 = in.uv + float2(0.0, h2.y);
    float2 param_3 = in.uv - float2(0.0, h2.y);
    float2 fw = abs(flowAt(param, A, ASmplr, B, BSmplr) - flowAt(param_1, A, ASmplr, B, BSmplr)) + abs(flowAt(param_2, A, ASmplr, B, BSmplr) - flowAt(param_3, A, ASmplr, B, BSmplr));
    float occ = 0.0;
    for (int i = 0; i < 4; i++)
    {
        occ += (mask.sample(maskSmplr, (in.uv + (((float2(float(i & 1), float(i >> 1)) - float2(0.5)) * _116.px) * 2.599999904632568359375))).x * 0.25);
    }
    float F = a.x * (1.0 - occ);
    float r = a.y / a.x;
    float wb = smoothstep(0.00999999977648258209228515625, 0.100000001490116119384765625, b.w / a.x);
    float S = fast::max((b.y / a.x) * 1000.0, 1.0);
    float col = b.x / a.x;
    float age = fl.y;
    fw *= ((1.0 * S) / 2600.0);
    float2 fc = float2(fl.x, _116.time - fl.y);
    float k1 = (wb * (1.0 - smoothstep(0.0500000007450580596923828125, 0.12999999523162841796875, fw.x))) * (1.0 - smoothstep(0.006000000052154064178466796875, 0.017999999225139617919921875, fw.y));
    float k3 = wb * (1.0 - smoothstep(0.02199999988079071044921875, 0.0599999986588954925537109375, fw.x));
    float2 param_4 = float2(fc.x * 0.23999999463558197021484375, fc.y * 1.5499999523162841796875);
    float2 param_5 = float2(0.23999999463558197021484375, 1.5499999523162841796875);
    float4 t1 = noiseAt(param_4, param_5, noiseT, noiseTSmplr, gx, gy);
    float n1 = mix(0.5, t1.x, k1);
    float a1 = (2.0 * n1) - 1.0;
    float fold = sqrt((a1 * a1) + 0.02999999932944774627685546875);
    float2 param_6 = float2((fc.x * 0.5) + 0.300000011920928955078125, fc.y * 3.2999999523162841796875);
    float2 param_7 = float2(0.5, 3.2999999523162841796875);
    float4 t2 = noiseAt(param_6, param_7, noiseT, noiseTSmplr, gx, gy);
    float k2 = (wb * (1.0 - smoothstep(0.02999999932944774627685546875, 0.07999999821186065673828125, fw.x))) * (1.0 - smoothstep(0.0013999999500811100006103515625, 0.0046000001020729541778564453125, fw.y));
    float n2 = mix(0.5, t2.y, k2);
    float a2 = (2.0 * n2) - 1.0;
    float fold2 = sqrt((a2 * a2) + 0.039999999105930328369140625);
    float2 param_8 = float2((fc.x * 0.3400000035762786865234375) + 0.699999988079071044921875, fc.y * 1.5);
    float2 param_9 = float2(0.3400000035762786865234375, 1.5);
    float2 param_10 = float2((fc.x * 0.800000011920928955078125) + 0.100000001490116119384765625, fc.y * 2.900000095367431640625);
    float2 param_11 = float2(0.800000011920928955078125, 2.900000095367431640625);
    float tear = (noiseAt(param_8, param_9, noiseT, noiseTSmplr, gx, gy).z * 0.64999997615814208984375) + (noiseAt(param_10, param_11, noiseT, noiseTSmplr, gx, gy).x * 0.3499999940395355224609375);
    float torn = fast::max(smoothstep(0.300000011920928955078125, 0.7200000286102294921875, age), ((1.0 - smoothstep(0.550000011920928955078125, 1.7000000476837158203125, F)) * smoothstep(0.100000001490116119384765625, 0.300000011920928955078125, age)) * 0.60000002384185791015625) * mix(0.300000011920928955078125, 1.0, smoothstep(0.25, 0.75, abs(fc.x)));
    F *= mix(1.0, fast::clamp(((tear - 0.23999999463558197021484375) - (0.300000011920928955078125 * smoothstep(0.36000001430511474609375, 0.7799999713897705078125, age))) * 3.2000000476837158203125, 0.00999999977648258209228515625, 1.2999999523162841796875), (torn * fast::max(k1, k3)) * 0.920000016689300537109375);
    float q = log(fast::max(F, 9.9999997473787516355514526367188e-05) / 0.300000011920928955078125) + (wb * ((1.0 * (fold - 0.3400000035762786865234375)) + (0.5 * (fold2 - 0.3400000035762786865234375))));
    float rr = fast::min(r, S * 0.034000001847743988037109375);
    float d = (q * rr) / 2.2000000476837158203125;
    float Rs = fast::min(r, S * 0.02199999988079071044921875);
    float _480;
    if (d > 0.0)
    {
        _480 = Rs * (1.0 - exp(((-2.2000000476837158203125) * d) / Rs));
    }
    else
    {
        _480 = 2.2000000476837158203125 * d;
    }
    float H = _480;
    float body = ((smoothstep(0.100000001490116119384765625, 1.0, q) * smoothstep(0.006000000052154064178466796875, 0.0199999995529651641845703125, r / S)) * smoothstep(4.0, 9.0, r)) * wb;
    float relief = ((S * body) * ((0.07400000095367431640625 * (fold - 0.3400000035762786865234375)) + ((0.034000001847743988037109375 * (fold2 - 0.3400000035762786865234375)) * k2))) + (((S * 0.008000000379979610443115234375) * body) * fast::min(fast::max(q, 0.0), 2.599999904632568359375));
    float lump = ((b.z * wb) * S) * 0.4000000059604644775390625;
    H *= (1.0 - (0.800000011920928955078125 * occ));
    if (d > 0.0)
    {
        H = fast::max((H + relief) + (lump * smoothstep(0.0, 0.699999988079071044921875, q)), H * 0.5);
    }
    float2 param_12 = float2((fc.x * 0.17000000178813934326171875) + 0.5299999713897705078125, fc.y * 0.4000000059604644775390625);
    float2 param_13 = float2(0.17000000178813934326171875, 0.4000000059604644775390625);
    float streak = smoothstep(0.5, 0.7200000286102294921875, noiseAt(param_12, param_13, noiseT, noiseTSmplr, gx, gy).w) * wb;
    float c0 = fast::clamp(((0.23999999463558197021484375 + ((fold - 0.3400000035762786865234375) * 0.449999988079071044921875)) + ((n2 - 0.5) * 0.25)) + ((col - 0.5) * 0.449999988079071044921875), 0.0, 0.60000002384185791015625);
    float c1 = fast::clamp(mix(col, 0.5 + ((0.5 * fc.x) * 0.949999988079071044921875), wb) + ((n1 - 0.5) * 0.1599999964237213134765625), 0.0, 1.0);
    c0 = mix(c0, 0.660000026226043701171875 + ((n1 - 0.5) * 0.4000000059604644775390625), streak * 0.85000002384185791015625);
    float2 param_14 = float2(((fc.x * 0.36000001430511474609375) + 0.20000000298023223876953125) + ((t2.w - 0.5) * 0.100000001490116119384765625), (fc.y * 0.89999997615814208984375) + ((t2.x - 0.5) * 0.1599999964237213134765625));
    float2 param_15 = float2(1.10000002384185791015625, 2.7000000476837158203125);
    c0 = mix(c0, 0.959999978542327880859375, (smoothstep(0.62000000476837158203125, 0.89999997615814208984375, noiseAt(param_14, param_15, noiseT, noiseTSmplr, gx, gy).y + ((t2.z - 0.5) * 0.550000011920928955078125)) * k1) * 0.60000002384185791015625);
    out.o = float4(fast::clamp(H, -4.0, 80.0) * 0.0500000007450580596923828125, S * 0.001000000047497451305389404296875, mix(c0, c1, _116.stripe), wb);
    return out;
}
"""

    private val surfaceFragment = MetalStage(
        text = SURFACE_FRAGMENT,
        entry = "surfaceFragment",
        size = 32,
        numbers = mapOf(
            "px" to MetalNumbers(0, 2),
            "S0" to MetalNumbers(8, 1),
            "stripe" to MetalNumbers(12, 1),
            "time" to MetalNumbers(16, 1),
        ),
        textures = mapOf("noiseT" to 0, "A" to 1, "B" to 2, "mask" to 3),
        samplers = mapOf("noiseT" to 0, "A" to 1, "B" to 2, "mask" to 3),
    )

    private const val BLUR_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 d;
};

struct blurFragment_out
{
    float4 o [[color(0)]];
};

struct blurFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float at(thread const float2& p, texture2d<float> src, sampler srcSmplr)
{
    return fast::clamp(src.sample(srcSmplr, p).x, 0.0, 8.0);
}

fragment blurFragment_out blurFragment(blurFragment_in in [[stage_in]], constant Numbers& _32 [[buffer(0)]], texture2d<float> src [[texture(0)]], sampler srcSmplr [[sampler(0)]])
{
    blurFragment_out out = {};
    float2 a = _32.d * 1.3849999904632568359375;
    float2 b = _32.d * 3.23099994659423828125;
    float2 param = in.uv;
    float2 param_1 = in.uv + a;
    float2 param_2 = in.uv - a;
    float2 param_3 = in.uv + b;
    float2 param_4 = in.uv - b;
    out.o = float4(((at(param, src, srcSmplr) * 0.2269999980926513671875) + ((at(param_1, src, srcSmplr) + at(param_2, src, srcSmplr)) * 0.3160000145435333251953125)) + ((at(param_3, src, srcSmplr) + at(param_4, src, srcSmplr)) * 0.07029999792575836181640625));
    return out;
}
"""

    private val blurFragment = MetalStage(
        text = BLUR_FRAGMENT,
        entry = "blurFragment",
        size = 16,
        numbers = mapOf(
            "d" to MetalNumbers(0, 2),
        ),
        textures = mapOf("src" to 0),
        samplers = mapOf("src" to 0),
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
    float3 ramp[6];
    packed_float3 absorbK;
    float tintK;
    int faces;
    float4 fO[4];
    float4 fA[4];
    float4 fJ[4];
    float4 fK[4];
    float2 px;
    float2 mini;
    float amount;
    float depths;
    float wet;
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
    float3 amb [[user(locn5), flat]];
};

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
float2 warp(thread float2& P, constant Numbers& _108)
{
    float _614;
    float _627;
    float _640;
    float4 _678;
    float _739;
    for (int i = 0; i < 4; i++)
    {
        if (i >= _108.faces)
        {
            break;
        }
        float2 O = _108.fO[i].xy;
        float S = _108.fO[i].z;
        float2 ex = _108.fA[i].xy;
        float2 ey = float2(-ex.y, ex.x);
        float2 d = (P - O) / float2(S);
        if (dot(d, d) > 0.60000002384185791015625)
        {
            continue;
        }
        float2 q = float2(dot(d, ex), dot(d, ey));
        bool right = q.x >= 0.0;
        float x = abs(q.x);
        float J = _108.fJ[i].x;
        if (right)
        {
            _614 = _108.fA[i].w;
        }
        else
        {
            _614 = _108.fA[i].z;
        }
        float w = _614;
        if (right)
        {
            _627 = _108.fJ[i].w;
        }
        else
        {
            _627 = _108.fJ[i].z;
        }
        float corner = _627;
        if (right)
        {
            _640 = _108.fK[i].y;
        }
        else
        {
            _640 = _108.fK[i].x;
        }
        float k = _640;
        float t = fast::min(x / w, 1.0);
        float seam = mix(_108.fO[i].w, corner, t * t);
        float y0 = q.y - seam;
        bool low = y0 > 0.0;
        y0 = abs(y0);
        if (low)
        {
            _678 = float4(k, 0.039999999105930328369140625, 0.4199999868869781494140625, 1.0);
        }
        else
        {
            _678 = float4(1.0, 0.0199999995529651641845703125, 0.1500000059604644775390625, 0.2800000011920928955078125);
        }
        float4 z = _678;
        float y = y0;
        for (int n = 0; n < 3; n++)
        {
            float param = x;
            float param_1 = y;
            float param_2 = w;
            float param_3 = z.x;
            float param_4 = z.y;
            float param_5 = z.z;
            float2 m = (lipShift(param, param_1, param_2, param_3, param_4, param_5) * J) * z.w;
            y = fast::max(y - (((y + m.x) - y0) / (1.0 + m.y)), 0.0);
        }
        if (low)
        {
            _739 = seam + y;
        }
        else
        {
            _739 = seam - y;
        }
        float2 s = float2(q.x, _739);
        float p = _108.fJ[i].y;
        if (p > 0.001000000047497451305389404296875)
        {
            for (int n_1 = 0; n_1 < 2; n_1++)
            {
                float2 c = float2((n_1 == 0) ? (-0.189999997615814208984375) : 0.189999997615814208984375, 0.0199999995529651641845703125);
                float2 e = s - c;
                float g = exp((-dot(e, e)) / 0.01200000010430812835693359375);
                s = c + (e * (1.0 - ((0.300000011920928955078125 * p) * g)));
            }
        }
        P = O + (((ex * s.x) + (ey * s.y)) * S);
    }
    return P;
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
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 rampAt(thread const float& c, constant Numbers& _108)
{
    float x = fast::clamp(c, 0.0, 1.0) * 4.999000072479248046875;
    int i = int(x);
    int _120;
    if ((i + 1) < 6)
    {
        _120 = i + 1;
    }
    else
    {
        _120 = 5;
    }
    return mix(_108.ramp[i], _108.ramp[_120], float3(fract(x)));
}

static inline __attribute__((always_inline))
float3 liquid(thread const float2& u, thread const float3& n, thread const float& T, thread const float& col, thread const float& cav, thread const float3& back, thread const float4& k, thread const float& gloss, texture2d<float> env, sampler envSmplr, constant Numbers& _108, thread float3& amb)
{
    float3 L = fast::normalize(float3(k.w * 0.75, -0.550000011920928955078125, 0.579999983310699462890625));
    float3 L2 = fast::normalize(float3(((-k.w) * 0.699999988079071044921875) + 0.119999997317790985107421875, -0.4000000059604644775390625, 0.62000000476837158203125));
    float3 key = k.xyz;
    float2 dir = float2(n.x, -n.y);
    float param = col;
    float3 al = rampAt(param, _108);
    float3 filt = mix(float3(_108.absorbK), (float3(1.0499999523162841796875) - (al / float3(fast::max(fast::max(al.x, al.y), al.z)))) * 2.599999904632568359375, float3(_108.tintK));
    float dif = (dot(n, L) * 0.680000007152557373046875) + 0.319999992847442626953125;
    dif = 0.5 * ((dif + 0.23999999463558197021484375) + sqrt(((dif - 0.23999999463558197021484375) * (dif - 0.23999999463558197021484375)) + 0.0199999995529651641845703125));
    float2 param_1 = u + ((dir * float2(0.2133300006389617919921875, 0.119999997317790985107421875)) * _108.envK);
    float param_2 = 4.0;
    float3 ambient = mix(amb, envAt(param_1, param_2, env, envSmplr), float3(0.449999988079071044921875));
    float3 param_3 = ambient;
    ambient = mix(float3(lum(param_3)), ambient, float3(0.2800000011920928955078125)) * (0.7799999713897705078125 - (0.36000001430511474609375 * n.y));
    float3 param_4 = key;
    float3 light = (((ambient * 1.0499999523162841796875) + ((mix(float3(lum(param_4)), key, float3(0.23999999463558197021484375)) * dif) * 1.36000001430511474609375)) * cav) * 0.949999988079071044921875;
    float3 tr = exp(((-filt) * T) * 170.0);
    float mur = 1.0 - exp((-(T / 0.00850000046193599700927734375)) * (T / 0.00850000046193599700927734375));
    float3 param_5 = key;
    float3 body = (al * light) + ((((al * mix(float3(lum(param_5)), key, float3(0.20000000298023223876953125))) * 0.1599999964237213134765625) * exp((-T) * 55.0)) * cav);
    float3 c = mix((back * tr) + (((al * light) * 0.4000000059604644775390625) * (float3(1.0) - tr)), body, float3(mur));
    float gate = (smoothstep(0.00039999998989515006542205810546875, 0.0035999999381601810455322265625, T) * cav) * gloss;
    float3 R = reflect(float3(0.0, 0.0, -1.0), n);
    float2 param_6 = u + (((float2(R.x, -R.y) * float2(0.4977799952030181884765625, 0.4199999868869781494140625)) + float2(0.0, 0.07999999821186065673828125)) * _108.envK);
    float param_7 = 2.5;
    float3 er = envAt(param_6, param_7, env, envSmplr);
    float2 param_8 = u;
    float param_9 = 4.5;
    er = mix(er, envAt(param_8, param_9, env, envSmplr), float3(0.3499999940395355224609375));
    float fr = 0.02999999932944774627685546875 + (0.9700000286102294921875 * powr(1.0 - fast::clamp(n.z, 0.0, 1.0), 4.0));
    c = mix(c, er * 1.2000000476837158203125, float3(fast::min(fr * 0.800000011920928955078125, 0.550000011920928955078125) * gate));
    float nh = fast::max(dot(n, fast::normalize(L + float3(0.0, 0.0, 1.0))), 0.0);
    float nh2 = fast::max(dot(n, fast::normalize(L2 + float3(0.0, 0.0, 1.0))), 0.0);
    c += (((key * ((powr(nh, 190.0) * 2.599999904632568359375) + (powr(nh, 34.0) * 0.20000000298023223876953125))) + ((mix(amb, key, float3(0.300000011920928955078125)) * powr(nh2, 90.0)) * 0.550000011920928955078125)) * gate);
    return c;
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _108 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> surf [[texture(2)]], texture2d<float> mask [[texture(3)]], texture2d<float> blurT [[texture(4)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler surfSmplr [[sampler(2)]], sampler maskSmplr [[sampler(3)]], sampler blurTSmplr [[sampler(4)]])
{
    pictureFragment_out out = {};
    spvUnsafeArray<float4, 4> lit = {};
    lit[0] = in.lit_0;
    lit[1] = in.lit_1;
    lit[2] = in.lit_2;
    lit[3] = in.lit_3;
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _108.size;
    float2 param = P;
    float2 _832 = warp(param, _108);
    float2 Q = _832;
    float2 cu = float2(Q.x / _108.size.x, 1.0 - (Q.y / _108.size.y));
    float4 m = float4(0.0);
    for (int i = 0; i < 4; i++)
    {
        m += (mask.sample(maskSmplr, (in.uv + (((float2(float(i & 1), float(i >> 1)) - float2(0.5)) * _108.px) * 1.2999999523162841796875))) * 0.25);
    }
    float4 k = float4(0.0);
    float ws = 0.0;
    float near = 0.0;
    float SS = 0.0;
    float inside = 0.0;
    for (int i_1 = 0; i_1 < 4; i_1++)
    {
        if (i_1 >= _108.faces)
        {
            break;
        }
        float2 v = P - _108.fO[i_1].xy;
        float S = _108.fO[i_1].z;
        float d = length(v) / S;
        float w = 1.0 / (0.0199999995529651641845703125 + (((d * d) * d) * d));
        k += (lit[i_1] * w);
        ws += w;
        SS += (S * w);
        near = fast::max(near, 1.0 - smoothstep(0.4000000059604644775390625, 0.949999988079071044921875, d));
        inside += (w * (1.0 - smoothstep(-0.070000000298023223876953125, 0.02999999932944774627685546875, (dot(v, float2(-_108.fA[i_1].y, _108.fA[i_1].x)) / S) - _108.fK[i_1].z)));
    }
    ws = fast::max(ws, 9.9999997473787516355514526367188e-05);
    k /= float4(ws);
    SS /= ws;
    inside /= ws;
    float3 param_1 = cam.sample(camSmplr, cu).xyz;
    float3 c = lin(param_1);
    float3 param_2 = c;
    float l = lum(param_2);
    c = mix(c, mix(float3(l), c, float3(0.60000002384185791015625)) * float3(0.9700000286102294921875, 1.03999996185302734375, 0.89999997615814208984375), float3(m.z * 0.550000011920928955078125));
    float depth = m.w / fast::max(m.y, 0.0500000007450580596923828125);
    float hole = fast::clamp(m.y, 0.0, 1.0);
    float2 param_3 = in.uv;
    float param_4 = 5.0;
    float3 throat = envAt(param_3, param_4, env, envSmplr) * mix(float3(0.04500000178813934326171875, 0.010999999940395355224609375, 0.008000000379979610443115234375), float3(0.006000000052154064178466796875, 0.0030000000260770320892333984375, 0.00200000009499490261077880859375), float3(smoothstep(0.0500000007450580596923828125, 0.64999997615814208984375, depth)));
    c = mix(c, throat, float3(hole));
    float b0 = blurT.sample(blurTSmplr, in.uv).x;
    float b1 = blurT.sample(blurTSmplr, (in.uv + (((float2(k.w * 0.028443999588489532470703125, 0.034000001847743988037109375) * _108.envK) * SS) / float2(fast::min(_108.size.x, _108.size.y))))).x;
    float hs = 20.0 / SS;
    float3 dark = float3(1.0) - (float3(0.920000016689300537109375, 1.0, 1.0499999523162841796875) * (((0.62000000476837158203125 * near) * (1.0 - exp(((-b1) * hs) * 22.0))) * _108.amount));
    c *= dark;
    float4 s = surf.sample(surfSmplr, in.uv);
    float Hp = s.x * 20.0;
    float edge = 1.0;
    if (Hp > ((-1.7000000476837158203125) * edge))
    {
        float2 e = _108.px * 1.5;
        float S_1 = fast::max(s.y * 1000.0, 1.0);
        float x0 = surf.sample(surfSmplr, (in.uv - float2(e.x, 0.0))).x;
        float x1 = surf.sample(surfSmplr, (in.uv + float2(e.x, 0.0))).x;
        float y0 = surf.sample(surfSmplr, (in.uv + float2(0.0, e.y))).x;
        float y1 = surf.sample(surfSmplr, (in.uv - float2(0.0, e.y))).x;
        float cov = smoothstep((-1.7000000476837158203125) * edge, 2.099999904632568359375 * edge, Hp) * _108.amount;
        float T = fast::max(((((((s.x * 2.0) + x0) + x1) + y0) + y1) / 6.0) * 20.0, 0.0) / S_1;
        float2 mg = (float2(blurT.sample(blurTSmplr, (in.uv + float2(_108.mini.x, 0.0))).x - blurT.sample(blurTSmplr, (in.uv - float2(_108.mini.x, 0.0))).x, blurT.sample(blurTSmplr, (in.uv - float2(0.0, _108.mini.y))).x - blurT.sample(blurTSmplr, (in.uv + float2(0.0, _108.mini.y))).x) * 20.0) / float2(16.0);
        float2 g = (((float2(x1 - x0, y1 - y0) * 20.0) / float2((2.0 * e.x) * _108.size.x)) * 0.949999988079071044921875) + (mg * 1.7999999523162841796875);
        g /= float2(1.0 + (length(g) * 0.1599999964237213134765625));
        float3 n = fast::normalize(float3(-g, 1.0));
        float cav = fast::clamp(1.03999996185302734375 - (((b0 - s.x) * hs) * 17.0), 0.5, 1.12000000476837158203125);
        cav = fast::max(cav * (1.0 - (0.4000000059604644775390625 * fast::clamp(((b1 - b0) * hs) * 26.0, 0.0, 1.0))), 0.7400000095367431640625);
        cav *= mix(1.0, 0.070000000298023223876953125, (smoothstep(0.100000001490116119384765625, 0.800000011920928955078125, depth) * fast::clamp(m.y * 1.2999999523162841796875, 0.0, 1.0)) * mix(0.449999988079071044921875, 1.0, s.w));
        cav *= (1.0 - (_108.depths * (0.449999988079071044921875 + (0.4199999868869781494140625 * inside))));
        float2 ru = cu + (((float2(n.x, -n.y) * _108.envK) * 1.777780055999755859375) * fast::min(T * 1.2999999523162841796875, 0.02199999988079071044921875));
        float3 param_5 = cam.sample(camSmplr, ru).xyz;
        float3 back = lin(param_5) * dark;
        back = mix(back, throat, float3(hole * 0.89999997615814208984375));
        float2 param_6 = in.uv;
        float3 param_7 = n;
        float param_8 = T;
        float param_9 = s.z;
        float param_10 = cav;
        float3 param_11 = back;
        float4 param_12 = k;
        float param_13 = mix(_108.wet, 1.0, s.w);
        c = mix(c, liquid(param_6, param_7, param_8, param_9, param_10, param_11, param_12, param_13, env, envSmplr, _108, in.amb), float3(cov));
    }
    out.o = float4(sqrt(fast::max(c, float3(0.0))), 1.0);
    return out;
}
"""

    private val pictureFragment = MetalStage(
        text = PICTURE_FRAGMENT,
        entry = "pictureFragment",
        size = 432,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "ramp" to MetalNumbers(16, 3, count = 6, stride = 16),
            "absorbK" to MetalNumbers(112, 3),
            "tintK" to MetalNumbers(124, 1),
            "faces" to MetalNumbers(128, 1),
            "fO" to MetalNumbers(144, 4, count = 4, stride = 16),
            "fA" to MetalNumbers(208, 4, count = 4, stride = 16),
            "fJ" to MetalNumbers(272, 4, count = 4, stride = 16),
            "fK" to MetalNumbers(336, 4, count = 4, stride = 16),
            "px" to MetalNumbers(400, 2),
            "mini" to MetalNumbers(408, 2),
            "amount" to MetalNumbers(416, 1),
            "depths" to MetalNumbers(420, 1),
            "wet" to MetalNumbers(424, 1),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "surf" to 2, "mask" to 3, "blurT" to 4),
        samplers = mapOf("cam" to 0, "env" to 1, "surf" to 2, "mask" to 3, "blurT" to 4),
    )

    private const val DROP_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct dropVertex_out
{
    float2 q [[user(locn0)]];
    float2 u [[user(locn1)]];
    float4 vb [[user(locn2)]];
    float4 vc [[user(locn3)]];
    float4 k [[user(locn4)]];
    float2 ax [[user(locn5)]];
    float3 amb [[user(locn6)]];
    float4 gl_Position [[position]];
};

struct dropVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
    float4 c [[attribute(2)]];
};

vertex dropVertex_out dropVertex(dropVertex_in in [[stage_in]], constant Numbers& _143 [[buffer(0)]], texture2d<float> lightT [[texture(0)]], texture2d<float> env [[texture(1)]], sampler lightTSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], uint gl_VertexID [[vertex_id]])
{
    dropVertex_out out = {};
    float2 z = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    float L = length(in.a.zw);
    out.q = z * (1.12000000476837158203125 + (1.2000000476837158203125 / in.b.x));
    float2 _53;
    if (L > 0.00999999977648258209228515625)
    {
        _53 = in.a.zw / float2(L);
    }
    else
    {
        _53 = float2(0.0, 1.0);
    }
    float2 x = _53;
    float2 y = float2(-x.y, x.x);
    out.ax = x;
    out.vb = float4(in.b.xyz, L);
    out.vc = in.c;
    out.k = lightT.read(uint2(int2(int(in.c.z), 0)), 0);
    out.amb = env.sample(envSmplr, float2(0.5, 0.60000002384185791015625), level(7.0)).xyz;
    out.amb *= out.amb;
    float2 p = (in.a.xy + ((x * out.q.x) * (in.b.x + L))) + ((y * out.q.y) * in.b.x);
    out.u = float2(p.x / _143.size.x, 1.0 - (p.y / _143.size.y));
    out.gl_Position = float4((out.u * 2.0) - float2(1.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val dropVertex = MetalStage(
        text = DROP_VERTEX,
        entry = "dropVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        textures = mapOf("lightT" to 0, "env" to 1),
        samplers = mapOf("lightT" to 0, "env" to 1),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4), MetalAttribute("c", 2, 4)),
    )

    private const val DROP_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float3 ramp[6];
    packed_float3 absorbK;
    float tintK;
    float3 chunkC[3];
};

struct dropFragment_out
{
    float4 o [[color(0)]];
};

struct dropFragment_in
{
    float2 q [[user(locn0)]];
    float2 u [[user(locn1)]];
    float4 vb [[user(locn2), flat]];
    float4 vc [[user(locn3), flat]];
    float4 k [[user(locn4), flat]];
    float2 ax [[user(locn5), flat]];
    float3 amb [[user(locn6), flat]];
};

static inline __attribute__((always_inline))
float turnOf(thread const float2& q)
{
    float _63;
    if (dot(q, q) > 9.9999999392252902907785028219223e-09)
    {
        _63 = precise::atan2(q.y, q.x) * 0.15915499627590179443359375;
    }
    else
    {
        _63 = 0.0;
    }
    return _63;
}

static inline __attribute__((always_inline))
float4 rim(thread const float& turn, thread const float& shift, thread const float& layer, texture2d<float> noiseT, sampler noiseTSmplr, thread float2& q, thread float4& vc, thread float4& vb)
{
    float2 param = q;
    return noiseT.sample(noiseTSmplr, float2((turnOf(param) * turn) + shift, vc.x * layer), level(log2((40.743999481201171875 * turn) / fast::max(length(q) * vb.x, 1.0))));
}

static inline __attribute__((always_inline))
float4 grain(thread const float2& p, thread const float& k, texture2d<float> noiseT, sampler noiseTSmplr, thread float4& vb)
{
    return noiseT.sample(noiseTSmplr, p, level(log2((256.0 * k) / vb.x)));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 rampAt(thread const float& c, constant Numbers& _129)
{
    float x = fast::clamp(c, 0.0, 1.0) * 4.999000072479248046875;
    int i = int(x);
    int _140;
    if ((i + 1) < 6)
    {
        _140 = i + 1;
    }
    else
    {
        _140 = 5;
    }
    return mix(_129.ramp[i], _129.ramp[_140], float3(fract(x)));
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 liquid(thread const float2& u, thread const float3& n, thread const float& T, thread const float& col, thread const float& cav, thread const float3& back, thread const float4& k, thread const float& gloss, texture2d<float> env, sampler envSmplr, constant Numbers& _129, thread float3& amb)
{
    float3 L = fast::normalize(float3(k.w * 0.75, -0.550000011920928955078125, 0.579999983310699462890625));
    float3 L2 = fast::normalize(float3(((-k.w) * 0.699999988079071044921875) + 0.119999997317790985107421875, -0.4000000059604644775390625, 0.62000000476837158203125));
    float3 key = k.xyz;
    float2 dir = float2(n.x, -n.y);
    float param = col;
    float3 al = rampAt(param, _129);
    float3 filt = mix(float3(_129.absorbK), (float3(1.0499999523162841796875) - (al / float3(fast::max(fast::max(al.x, al.y), al.z)))) * 2.599999904632568359375, float3(_129.tintK));
    float dif = (dot(n, L) * 0.680000007152557373046875) + 0.319999992847442626953125;
    dif = 0.5 * ((dif + 0.23999999463558197021484375) + sqrt(((dif - 0.23999999463558197021484375) * (dif - 0.23999999463558197021484375)) + 0.0199999995529651641845703125));
    float2 param_1 = u + ((dir * float2(0.2133300006389617919921875, 0.119999997317790985107421875)) * _129.envK);
    float param_2 = 4.0;
    float3 ambient = mix(amb, envAt(param_1, param_2, env, envSmplr), float3(0.449999988079071044921875));
    float3 param_3 = ambient;
    ambient = mix(float3(lum(param_3)), ambient, float3(0.2800000011920928955078125)) * (0.7799999713897705078125 - (0.36000001430511474609375 * n.y));
    float3 param_4 = key;
    float3 light = (((ambient * 1.0499999523162841796875) + ((mix(float3(lum(param_4)), key, float3(0.23999999463558197021484375)) * dif) * 1.36000001430511474609375)) * cav) * 0.949999988079071044921875;
    float3 tr = exp(((-filt) * T) * 170.0);
    float mur = 1.0 - exp((-(T / 0.00850000046193599700927734375)) * (T / 0.00850000046193599700927734375));
    float3 param_5 = key;
    float3 body = (al * light) + ((((al * mix(float3(lum(param_5)), key, float3(0.20000000298023223876953125))) * 0.1599999964237213134765625) * exp((-T) * 55.0)) * cav);
    float3 c = mix((back * tr) + (((al * light) * 0.4000000059604644775390625) * (float3(1.0) - tr)), body, float3(mur));
    float gate = (smoothstep(0.00039999998989515006542205810546875, 0.0035999999381601810455322265625, T) * cav) * gloss;
    float3 R = reflect(float3(0.0, 0.0, -1.0), n);
    float2 param_6 = u + (((float2(R.x, -R.y) * float2(0.4977799952030181884765625, 0.4199999868869781494140625)) + float2(0.0, 0.07999999821186065673828125)) * _129.envK);
    float param_7 = 2.5;
    float3 er = envAt(param_6, param_7, env, envSmplr);
    float2 param_8 = u;
    float param_9 = 4.5;
    er = mix(er, envAt(param_8, param_9, env, envSmplr), float3(0.3499999940395355224609375));
    float fr = 0.02999999932944774627685546875 + (0.9700000286102294921875 * powr(1.0 - fast::clamp(n.z, 0.0, 1.0), 4.0));
    c = mix(c, er * 1.2000000476837158203125, float3(fast::min(fr * 0.800000011920928955078125, 0.550000011920928955078125) * gate));
    float nh = fast::max(dot(n, fast::normalize(L + float3(0.0, 0.0, 1.0))), 0.0);
    float nh2 = fast::max(dot(n, fast::normalize(L2 + float3(0.0, 0.0, 1.0))), 0.0);
    c += (((key * ((powr(nh, 190.0) * 2.599999904632568359375) + (powr(nh, 34.0) * 0.20000000298023223876953125))) + ((mix(amb, key, float3(0.300000011920928955078125)) * powr(nh2, 90.0)) * 0.550000011920928955078125)) * gate);
    return c;
}

fragment dropFragment_out dropFragment(dropFragment_in in [[stage_in]], constant Numbers& _129 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> cam [[texture(1)]], texture2d<float> env [[texture(2)]], texture2d<float> surf [[texture(3)]], sampler noiseTSmplr [[sampler(0)]], sampler camSmplr [[sampler(1)]], sampler envSmplr [[sampler(2)]], sampler surfSmplr [[sampler(3)]])
{
    dropFragment_out out = {};
    float r = in.vb.x;
    float S = in.vb.y;
    float2 y = float2(-in.ax.y, in.ax.x);
    if (in.vc.w > 0.5)
    {
        float param = 0.5;
        float param_1 = in.vc.x;
        float param_2 = 3.0;
        float param_3 = 1.2999999523162841796875;
        float param_4 = in.vc.x * 2.0;
        float param_5 = 5.0;
        float w = (0.7799999713897705078125 + (0.60000002384185791015625 * (rim(param, param_1, param_2, noiseT, noiseTSmplr, in.q, in.vc, in.vb).y - 0.5))) + (0.20000000298023223876953125 * (rim(param_3, param_4, param_5, noiseT, noiseTSmplr, in.q, in.vc, in.vb).z - 0.5));
        float d = length(in.q * float2(1.0, 1.2799999713897705078125)) / w;
        float e = 0.89999997615814208984375 / r;
        float cov = (1.0 - smoothstep(1.0 - e, 1.0 + e, d)) * in.vc.y;
        if (cov <= 0.0)
        {
            discard_fragment();
        }
        float2 nu = (in.q * 0.100000001490116119384765625) + float2(in.vc.x * 7.0);
        float st = 0.01200000010430812835693359375;
        float2 param_6 = nu + float2(st, 0.0);
        float param_7 = 0.100000001490116119384765625;
        float2 param_8 = nu - float2(st, 0.0);
        float param_9 = 0.100000001490116119384765625;
        float2 param_10 = nu + float2(0.0, st);
        float param_11 = 0.100000001490116119384765625;
        float2 param_12 = nu - float2(0.0, st);
        float param_13 = 0.100000001490116119384765625;
        float2 bump = float2(grain(param_6, param_7, noiseT, noiseTSmplr, in.vb).x - grain(param_8, param_9, noiseT, noiseTSmplr, in.vb).x, grain(param_10, param_11, noiseT, noiseTSmplr, in.vb).x - grain(param_12, param_13, noiseT, noiseTSmplr, in.vb).x);
        float2 g = (in.q * (0.3499999940395355224609375 + (0.89999997615814208984375 * smoothstep(0.449999988079071044921875, 1.0, d)))) - (bump * 2.2000000476837158203125);
        float3 n = fast::normalize(float3((in.ax * g.x) + (y * g.y), 0.85000002384185791015625));
        float3 L = fast::normalize(float3(in.k.w * 0.75, -0.550000011920928955078125, 0.579999983310699462890625));
        float3 key = in.k.xyz;
        float2 param_14 = ((in.q * 0.054999999701976776123046875) + float2(in.vc.x * 3.0)) + float2(0.4000000059604644775390625);
        float param_15 = 0.054999999701976776123046875;
        float slime = smoothstep(0.5, 0.560000002384185791015625, grain(param_14, param_15, noiseT, noiseTSmplr, in.vb).z + (in.q.y * 0.100000001490116119384765625));
        float2 param_16 = nu * 2.2999999523162841796875;
        float param_17 = 0.23000000417232513427734375;
        float3 al = _129.chunkC[int(in.vc.w + 0.5) - 1] * (0.800000011920928955078125 + (0.449999988079071044921875 * grain(param_16, param_17, noiseT, noiseTSmplr, in.vb).y));
        float3 param_18 = in.amb;
        float3 param_19 = key;
        float3 c = al * ((mix(float3(lum(param_18)), in.amb, float3(0.4000000059604644775390625)) * 1.10000002384185791015625) + ((mix(float3(lum(param_19)), key, float3(0.25)) * fast::clamp((dot(n, L) * 0.85000002384185791015625) + 0.1500000059604644775390625, 0.0, 1.0)) * 1.5));
        c *= (1.0 - (0.62000000476837158203125 * smoothstep(1.0 - (3.2000000476837158203125 * e), 1.0 - (e * 0.60000002384185791015625), d)));
        c += (key * (powr(fast::max(dot(n, fast::normalize(L + float3(0.0, 0.0, 1.0))), 0.0), 60.0) * 0.89999997615814208984375));
        out.o = float4(sqrt(fast::max(c, float3(0.0))), cov * (1.0 - slime));
        return out;
    }
    float a = in.vc.y * (1.0 - smoothstep(-0.0199999995529651641845703125, 0.100000001490116119384765625, surf.sample(surfSmplr, in.u).x));
    if (a < 0.00999999977648258209228515625)
    {
        discard_fragment();
    }
    float param_20 = 1.0;
    float param_21 = in.vc.x;
    float param_22 = 3.0;
    float w_1 = mix(1.0, 0.7200000286102294921875 + (0.5 * rim(param_20, param_21, param_22, noiseT, noiseTSmplr, in.q, in.vc, in.vb).y), 0.800000011920928955078125);
    float d_1 = (length(in.q) / sqrt(w_1)) * (1.0 + ((0.2199999988079071044921875 * in.q.x) * smoothstep(0.0, 2.0, in.vb.w / r)));
    float e_1 = (0.89999997615814208984375 / r) + (0.2199999988079071044921875 * fast::min((in.vb.w / r) * 0.300000011920928955078125, 1.0));
    float cov_1 = 1.0 - smoothstep(1.0 - e_1, 1.0 + (e_1 * 0.60000002384185791015625), d_1);
    if (cov_1 <= 0.0)
    {
        discard_fragment();
    }
    d_1 = fast::min(d_1, 1.0);
    float z = sqrt(fast::max(0.0, 1.0 - (d_1 * d_1)));
    float3 n_1 = fast::normalize(float3((in.ax * in.q.x) + (y * in.q.y), z + 0.20000000298023223876953125));
    float T = ((r * z) * 1.10000002384185791015625) / S;
    float2 ru = in.u - (((float2(n_1.x, -n_1.y) * r) * 1.2000000476837158203125) / _129.size);
    float3 param_23 = cam.sample(camSmplr, ru).xyz;
    float3 back = lin(param_23);
    float2 param_24 = in.u;
    float3 param_25 = n_1;
    float param_26 = T + 0.004999999888241291046142578125;
    float param_27 = in.vb.z;
    float param_28 = 1.0;
    float3 param_29 = back;
    float4 param_30 = in.k;
    float param_31 = 1.0;
    float3 c_1 = liquid(param_24, param_25, param_26, param_27, param_28, param_29, param_30, param_31, env, envSmplr, _129, in.amb);
    out.o = float4(sqrt(fast::max(c_1, float3(0.0))), cov_1 * a);
    return out;
}
"""

    private val dropFragment = MetalStage(
        text = DROP_FRAGMENT,
        entry = "dropFragment",
        size = 176,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "ramp" to MetalNumbers(16, 3, count = 6, stride = 16),
            "absorbK" to MetalNumbers(112, 3),
            "tintK" to MetalNumbers(124, 1),
            "chunkC" to MetalNumbers(128, 3, count = 3, stride = 16),
        ),
        textures = mapOf("noiseT" to 0, "cam" to 1, "env" to 2, "surf" to 3),
        samplers = mapOf("noiseT" to 0, "cam" to 1, "env" to 2, "surf" to 3),
    )

    private const val SEGMENT_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct segmentFragment_out
{
    float4 A [[color(0)]];
    float4 B [[color(1)]];
};

struct segmentFragment_in
{
    float2 q [[user(locn0)]];
    float4 vb [[user(locn1), flat]];
    float4 vc [[user(locn2), flat]];
    float4 vd [[user(locn3), flat]];
};

static inline __attribute__((always_inline))
float turnOf(thread const float2& q)
{
    float _20;
    if (dot(q, q) > 9.9999999392252902907785028219223e-09)
    {
        _20 = precise::atan2(q.y, q.x) * 0.15915499627590179443359375;
    }
    else
    {
        _20 = 0.0;
    }
    return _20;
}

fragment segmentFragment_out segmentFragment(segmentFragment_in in [[stage_in]], texture2d<float> noiseT [[texture(0)]], sampler noiseTSmplr [[sampler(0)]])
{
    segmentFragment_out out = {};
    float L = in.vd.x;
    float r;
    float v;
    float F;
    if (in.vd.y < 0.5)
    {
        float t = fast::clamp(in.q.x / fast::max(L, 0.00999999977648258209228515625), 0.0, 1.0);
        r = mix(in.vb.x, in.vb.y, t);
        v = mix(in.vb.z, in.vb.w, t);
        F = exp(((-in.q.y) * in.q.y) / (r * r)) * (smoothstep(-1.2000000476837158203125, 1.2000000476837158203125, in.q.x / r) - smoothstep(-1.2000000476837158203125, 1.2000000476837158203125, (in.q.x - L) / r));
    }
    else
    {
        r = in.vb.x;
        v = in.vb.z;
        if (in.vd.y > 1.5)
        {
            float far = length(in.q);
            float2 param = in.q;
            float n = noiseT.sample(noiseTSmplr, float2(turnOf(param) + in.vd.z, in.vd.z * 3.7000000476837158203125), level(log2(122.23200225830078125 / fast::max(far, 3.0)))).y;
            float w = mix(1.0, 0.550000011920928955078125 + (0.89999997615814208984375 * n), smoothstep(0.100000001490116119384765625, 1.10000002384185791015625, far / r));
            float dd = dot(in.q, in.q) / (((r * r) * w) * w);
            if (dd > 4.0)
            {
                discard_fragment();
            }
            float k = exp(-dd) * in.vc.z;
            F = k * 0.800000011920928955078125;
            out.A = float4(F, (F * r) * 0.5, 0.0, 0.0);
            out.B = float4(F * in.vc.y, (F * in.vc.w) * 0.001000000047497451305389404296875, (((k * (1.0 - (0.550000011920928955078125 * dd))) * (1.0 - smoothstep(2.599999904632568359375, 4.0, dd))) * r) / in.vc.w, 0.0);
            return out;
        }
        F = exp((-dot(in.q, in.q)) / (r * r));
    }
    F *= in.vc.z;
    if (F < 0.0040000001899898052215576171875)
    {
        discard_fragment();
    }
    float w_1 = F * in.vd.w;
    float _258;
    if (in.vd.y < 0.5)
    {
        _258 = fast::clamp(in.q.y / r, -1.60000002384185791015625, 1.60000002384185791015625) * 0.1500000059604644775390625;
    }
    else
    {
        _258 = 0.0;
    }
    out.A = float4(F, F * r, w_1 * (in.vc.x - _258), w_1 * v);
    out.B = float4(F * in.vc.y, (F * in.vc.w) * 0.001000000047497451305389404296875, 0.0, w_1);
    return out;
}
"""

    private val segmentFragmentLight = MetalStage(
        text = SEGMENT_FRAGMENT_LIGHT,
        entry = "segmentFragment",
        textures = mapOf("noiseT" to 0),
        samplers = mapOf("noiseT" to 0),
        outputs = 2,
    )

    private const val SURFACE_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 px;
    float S0;
    float stripe;
    float time;
};

struct surfaceFragment_out
{
    float4 o [[color(0)]];
};

struct surfaceFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float lodOf(thread const float2& dx, thread const float2& dy)
{
    return (0.5 * log2(fast::max(fast::max(dot(dx, dx), dot(dy, dy)), 9.9999999600419720025001879548654e-13))) + 8.0;
}

static inline __attribute__((always_inline))
float4 noiseAt(thread const float2& p, thread const float2& k, texture2d<float> noiseT, sampler noiseTSmplr, thread float2& gx, thread float2& gy)
{
    float2 param = gx * k;
    float2 param_1 = gy * k;
    return noiseT.sample(noiseTSmplr, p, level(lodOf(param, param_1)));
}

fragment surfaceFragment_out surfaceFragment(surfaceFragment_in in [[stage_in]], constant Numbers& _99 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> A [[texture(1)]], texture2d<float> B [[texture(2)]], texture2d<float> mask [[texture(3)]], sampler noiseTSmplr [[sampler(0)]], sampler ASmplr [[sampler(1)]], sampler BSmplr [[sampler(2)]], sampler maskSmplr [[sampler(3)]])
{
    surfaceFragment_out out = {};
    float4 a = A.sample(ASmplr, in.uv);
    float4 b = B.sample(BSmplr, in.uv);
    float2 fl = a.zw / float2(fast::max(b.w, 9.9999997473787516355514526367188e-05));
    float2 gx = dfdx(fl);
    float2 gy = dfdy(fl);
    if (a.x < 0.0199999995529651641845703125)
    {
        out.o = float4(-0.20000000298023223876953125, _99.S0 * 0.001000000047497451305389404296875, 0.5, 0.0);
        return out;
    }
    float2 fw = (abs(gx) + abs(gy)) * 4.0;
    float occ = mask.sample(maskSmplr, in.uv).x;
    float F = a.x * (1.0 - occ);
    float r = a.y / a.x;
    float wb = smoothstep(0.00999999977648258209228515625, 0.100000001490116119384765625, b.w / a.x);
    float S = fast::max((b.y / a.x) * 1000.0, 1.0);
    float col = b.x / a.x;
    float age = fl.y;
    fw *= ((0.666666686534881591796875 * S) / 2600.0);
    float2 fc = float2(fl.x, _99.time - fl.y);
    float k1 = (wb * (1.0 - smoothstep(0.0500000007450580596923828125, 0.12999999523162841796875, fw.x))) * (1.0 - smoothstep(0.006000000052154064178466796875, 0.017999999225139617919921875, fw.y));
    float k3 = wb * (1.0 - smoothstep(0.02199999988079071044921875, 0.0599999986588954925537109375, fw.x));
    float2 param = float2(fc.x * 0.23999999463558197021484375, fc.y * 1.5499999523162841796875);
    float2 param_1 = float2(0.23999999463558197021484375, 1.5499999523162841796875);
    float4 t1 = noiseAt(param, param_1, noiseT, noiseTSmplr, gx, gy);
    float n1 = mix(0.5, t1.x, k1);
    float a1 = (2.0 * n1) - 1.0;
    float fold = sqrt((a1 * a1) + 0.02999999932944774627685546875);
    float n2 = 0.5;
    float k2 = 0.0;
    float fold2 = 0.3400000035762786865234375;
    float2 param_2 = float2((fc.x * 0.3400000035762786865234375) + 0.699999988079071044921875, fc.y * 1.5);
    float2 param_3 = float2(0.3400000035762786865234375, 1.5);
    float tear = noiseAt(param_2, param_3, noiseT, noiseTSmplr, gx, gy).z;
    float torn = fast::max(smoothstep(0.300000011920928955078125, 0.7200000286102294921875, age), ((1.0 - smoothstep(0.550000011920928955078125, 1.7000000476837158203125, F)) * smoothstep(0.100000001490116119384765625, 0.300000011920928955078125, age)) * 0.60000002384185791015625) * mix(0.300000011920928955078125, 1.0, smoothstep(0.25, 0.75, abs(fc.x)));
    F *= mix(1.0, fast::clamp(((tear - 0.23999999463558197021484375) - (0.300000011920928955078125 * smoothstep(0.36000001430511474609375, 0.7799999713897705078125, age))) * 3.2000000476837158203125, 0.00999999977648258209228515625, 1.2999999523162841796875), (torn * fast::max(k1, k3)) * 0.920000016689300537109375);
    float q = log(fast::max(F, 9.9999997473787516355514526367188e-05) / 0.300000011920928955078125) + (wb * ((1.0 * (fold - 0.3400000035762786865234375)) + (0.5 * (fold2 - 0.3400000035762786865234375))));
    float rr = fast::min(r, S * 0.034000001847743988037109375);
    float d = (q * rr) / 2.2000000476837158203125;
    float Rs = fast::min(r, S * 0.02199999988079071044921875);
    float _340;
    if (d > 0.0)
    {
        _340 = Rs * (1.0 - exp(((-2.2000000476837158203125) * d) / Rs));
    }
    else
    {
        _340 = 2.2000000476837158203125 * d;
    }
    float H = _340;
    float body = ((smoothstep(0.100000001490116119384765625, 1.0, q) * smoothstep(0.006000000052154064178466796875, 0.0199999995529651641845703125, r / S)) * smoothstep(6.0, 13.5, r)) * wb;
    float relief = ((S * body) * ((0.07400000095367431640625 * (fold - 0.3400000035762786865234375)) + ((0.034000001847743988037109375 * (fold2 - 0.3400000035762786865234375)) * k2))) + (((S * 0.008000000379979610443115234375) * body) * fast::min(fast::max(q, 0.0), 2.599999904632568359375));
    float lump = ((b.z * wb) * S) * 0.4000000059604644775390625;
    H *= (1.0 - (0.800000011920928955078125 * occ));
    if (d > 0.0)
    {
        H = fast::max((H + relief) + (lump * smoothstep(0.0, 0.699999988079071044921875, q)), H * 0.5);
    }
    float2 param_4 = float2((fc.x * 0.17000000178813934326171875) + 0.5299999713897705078125, fc.y * 0.4000000059604644775390625);
    float2 param_5 = float2(0.17000000178813934326171875, 0.4000000059604644775390625);
    float streak = smoothstep(0.5, 0.7200000286102294921875, noiseAt(param_4, param_5, noiseT, noiseTSmplr, gx, gy).w) * wb;
    float c0 = fast::clamp(((0.23999999463558197021484375 + ((fold - 0.3400000035762786865234375) * 0.449999988079071044921875)) + ((n2 - 0.5) * 0.25)) + ((col - 0.5) * 0.449999988079071044921875), 0.0, 0.60000002384185791015625);
    float c1 = fast::clamp(mix(col, 0.5 + ((0.5 * fc.x) * 0.949999988079071044921875), wb) + ((n1 - 0.5) * 0.1599999964237213134765625), 0.0, 1.0);
    c0 = mix(c0, 0.660000026226043701171875 + ((n1 - 0.5) * 0.4000000059604644775390625), streak * 0.85000002384185791015625);
    out.o = float4(fast::clamp(H, -4.0, 80.0) * 0.0500000007450580596923828125, S * 0.001000000047497451305389404296875, mix(c0, c1, _99.stripe), wb);
    return out;
}
"""

    private val surfaceFragmentLight = MetalStage(
        text = SURFACE_FRAGMENT_LIGHT,
        entry = "surfaceFragment",
        size = 32,
        numbers = mapOf(
            "px" to MetalNumbers(0, 2),
            "S0" to MetalNumbers(8, 1),
            "stripe" to MetalNumbers(12, 1),
            "time" to MetalNumbers(16, 1),
        ),
        textures = mapOf("noiseT" to 0, "A" to 1, "B" to 2, "mask" to 3),
        samplers = mapOf("noiseT" to 0, "A" to 1, "B" to 2, "mask" to 3),
    )

    private const val PICTURE_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"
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
    float3 ramp[6];
    packed_float3 absorbK;
    float tintK;
    int faces;
    float4 fO[4];
    float4 fA[4];
    float4 fJ[4];
    float4 fK[4];
    float2 px;
    float2 mini;
    float amount;
    float depths;
    float wet;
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
    float3 amb [[user(locn5), flat]];
};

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
float2 warp(thread float2& P, constant Numbers& _108)
{
    float _605;
    float _618;
    float _631;
    float4 _669;
    float _730;
    for (int i = 0; i < 4; i++)
    {
        if (i >= _108.faces)
        {
            break;
        }
        float2 O = _108.fO[i].xy;
        float S = _108.fO[i].z;
        float2 ex = _108.fA[i].xy;
        float2 ey = float2(-ex.y, ex.x);
        float2 d = (P - O) / float2(S);
        if (dot(d, d) > 0.60000002384185791015625)
        {
            continue;
        }
        float2 q = float2(dot(d, ex), dot(d, ey));
        bool right = q.x >= 0.0;
        float x = abs(q.x);
        float J = _108.fJ[i].x;
        if (right)
        {
            _605 = _108.fA[i].w;
        }
        else
        {
            _605 = _108.fA[i].z;
        }
        float w = _605;
        if (right)
        {
            _618 = _108.fJ[i].w;
        }
        else
        {
            _618 = _108.fJ[i].z;
        }
        float corner = _618;
        if (right)
        {
            _631 = _108.fK[i].y;
        }
        else
        {
            _631 = _108.fK[i].x;
        }
        float k = _631;
        float t = fast::min(x / w, 1.0);
        float seam = mix(_108.fO[i].w, corner, t * t);
        float y0 = q.y - seam;
        bool low = y0 > 0.0;
        y0 = abs(y0);
        if (low)
        {
            _669 = float4(k, 0.039999999105930328369140625, 0.4199999868869781494140625, 1.0);
        }
        else
        {
            _669 = float4(1.0, 0.0199999995529651641845703125, 0.1500000059604644775390625, 0.2800000011920928955078125);
        }
        float4 z = _669;
        float y = y0;
        for (int n = 0; n < 3; n++)
        {
            float param = x;
            float param_1 = y;
            float param_2 = w;
            float param_3 = z.x;
            float param_4 = z.y;
            float param_5 = z.z;
            float2 m = (lipShift(param, param_1, param_2, param_3, param_4, param_5) * J) * z.w;
            y = fast::max(y - (((y + m.x) - y0) / (1.0 + m.y)), 0.0);
        }
        if (low)
        {
            _730 = seam + y;
        }
        else
        {
            _730 = seam - y;
        }
        float2 s = float2(q.x, _730);
        float p = _108.fJ[i].y;
        if (p > 0.001000000047497451305389404296875)
        {
            for (int n_1 = 0; n_1 < 2; n_1++)
            {
                float2 c = float2((n_1 == 0) ? (-0.189999997615814208984375) : 0.189999997615814208984375, 0.0199999995529651641845703125);
                float2 e = s - c;
                float g = exp((-dot(e, e)) / 0.01200000010430812835693359375);
                s = c + (e * (1.0 - ((0.300000011920928955078125 * p) * g)));
            }
        }
        P = O + (((ex * s.x) + (ey * s.y)) * S);
    }
    return P;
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
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 rampAt(thread const float& c, constant Numbers& _108)
{
    float x = fast::clamp(c, 0.0, 1.0) * 4.999000072479248046875;
    int i = int(x);
    int _120;
    if ((i + 1) < 6)
    {
        _120 = i + 1;
    }
    else
    {
        _120 = 5;
    }
    return mix(_108.ramp[i], _108.ramp[_120], float3(fract(x)));
}

static inline __attribute__((always_inline))
float3 liquid(thread const float2& u, thread const float3& n, thread const float& T, thread const float& col, thread const float& cav, thread const float3& back, thread const float4& k, thread const float& gloss, texture2d<float> env, sampler envSmplr, constant Numbers& _108, thread float3& amb)
{
    float3 L = fast::normalize(float3(k.w * 0.75, -0.550000011920928955078125, 0.579999983310699462890625));
    float3 L2 = fast::normalize(float3(((-k.w) * 0.699999988079071044921875) + 0.119999997317790985107421875, -0.4000000059604644775390625, 0.62000000476837158203125));
    float3 key = k.xyz;
    float2 dir = float2(n.x, -n.y);
    float param = col;
    float3 al = rampAt(param, _108);
    float3 filt = mix(float3(_108.absorbK), (float3(1.0499999523162841796875) - (al / float3(fast::max(fast::max(al.x, al.y), al.z)))) * 2.599999904632568359375, float3(_108.tintK));
    float dif = (dot(n, L) * 0.680000007152557373046875) + 0.319999992847442626953125;
    dif = 0.5 * ((dif + 0.23999999463558197021484375) + sqrt(((dif - 0.23999999463558197021484375) * (dif - 0.23999999463558197021484375)) + 0.0199999995529651641845703125));
    float2 param_1 = u + ((dir * float2(0.2133300006389617919921875, 0.119999997317790985107421875)) * _108.envK);
    float param_2 = 4.0;
    float3 ambient = mix(amb, envAt(param_1, param_2, env, envSmplr), float3(0.449999988079071044921875));
    float3 param_3 = ambient;
    ambient = mix(float3(lum(param_3)), ambient, float3(0.2800000011920928955078125)) * (0.7799999713897705078125 - (0.36000001430511474609375 * n.y));
    float3 param_4 = key;
    float3 light = (((ambient * 1.0499999523162841796875) + ((mix(float3(lum(param_4)), key, float3(0.23999999463558197021484375)) * dif) * 1.36000001430511474609375)) * cav) * 0.949999988079071044921875;
    float3 tr = exp(((-filt) * T) * 170.0);
    float mur = 1.0 - exp((-(T / 0.00850000046193599700927734375)) * (T / 0.00850000046193599700927734375));
    float3 param_5 = key;
    float3 body = (al * light) + ((((al * mix(float3(lum(param_5)), key, float3(0.20000000298023223876953125))) * 0.1599999964237213134765625) * exp((-T) * 55.0)) * cav);
    float3 c = mix((back * tr) + (((al * light) * 0.4000000059604644775390625) * (float3(1.0) - tr)), body, float3(mur));
    float gate = (smoothstep(0.00039999998989515006542205810546875, 0.0035999999381601810455322265625, T) * cav) * gloss;
    float3 R = reflect(float3(0.0, 0.0, -1.0), n);
    float2 param_6 = u + (((float2(R.x, -R.y) * float2(0.4977799952030181884765625, 0.4199999868869781494140625)) + float2(0.0, 0.07999999821186065673828125)) * _108.envK);
    float param_7 = 2.5;
    float3 er = envAt(param_6, param_7, env, envSmplr);
    float fr = 0.02999999932944774627685546875 + (0.9700000286102294921875 * powr(1.0 - fast::clamp(n.z, 0.0, 1.0), 4.0));
    c = mix(c, er * 1.2000000476837158203125, float3(fast::min(fr * 0.800000011920928955078125, 0.550000011920928955078125) * gate));
    float nh = fast::max(dot(n, fast::normalize(L + float3(0.0, 0.0, 1.0))), 0.0);
    float nh2 = fast::max(dot(n, fast::normalize(L2 + float3(0.0, 0.0, 1.0))), 0.0);
    c += (((key * ((powr(nh, 190.0) * 2.599999904632568359375) + (powr(nh, 34.0) * 0.20000000298023223876953125))) + ((mix(amb, key, float3(0.300000011920928955078125)) * powr(nh2, 90.0)) * 0.550000011920928955078125)) * gate);
    return c;
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _108 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> surf [[texture(2)]], texture2d<float> mask [[texture(3)]], texture2d<float> blurT [[texture(4)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler surfSmplr [[sampler(2)]], sampler maskSmplr [[sampler(3)]], sampler blurTSmplr [[sampler(4)]])
{
    pictureFragment_out out = {};
    spvUnsafeArray<float4, 4> lit = {};
    lit[0] = in.lit_0;
    lit[1] = in.lit_1;
    lit[2] = in.lit_2;
    lit[3] = in.lit_3;
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _108.size;
    float2 param = P;
    float2 _823 = warp(param, _108);
    float2 Q = _823;
    float2 cu = float2(Q.x / _108.size.x, 1.0 - (Q.y / _108.size.y));
    float4 m = mask.sample(maskSmplr, in.uv);
    float4 k = float4(0.0);
    float ws = 0.0;
    float near = 0.0;
    float SS = 0.0;
    float inside = 0.0;
    for (int i = 0; i < 4; i++)
    {
        if (i >= _108.faces)
        {
            break;
        }
        float2 v = P - _108.fO[i].xy;
        float S = _108.fO[i].z;
        float d = length(v) / S;
        float w = 1.0 / (0.0199999995529651641845703125 + (((d * d) * d) * d));
        k += (lit[i] * w);
        ws += w;
        SS += (S * w);
        near = fast::max(near, 1.0 - smoothstep(0.4000000059604644775390625, 0.949999988079071044921875, d));
        inside += (w * (1.0 - smoothstep(-0.070000000298023223876953125, 0.02999999932944774627685546875, (dot(v, float2(-_108.fA[i].y, _108.fA[i].x)) / S) - _108.fK[i].z)));
    }
    ws = fast::max(ws, 9.9999997473787516355514526367188e-05);
    k /= float4(ws);
    SS /= ws;
    inside /= ws;
    float3 param_1 = cam.sample(camSmplr, cu).xyz;
    float3 c = lin(param_1);
    float3 param_2 = c;
    float l = lum(param_2);
    c = mix(c, mix(float3(l), c, float3(0.60000002384185791015625)) * float3(0.9700000286102294921875, 1.03999996185302734375, 0.89999997615814208984375), float3(m.z * 0.550000011920928955078125));
    float depth = m.w / fast::max(m.y, 0.0500000007450580596923828125);
    float hole = fast::clamp(m.y, 0.0, 1.0);
    float2 param_3 = in.uv;
    float param_4 = 5.0;
    float3 throat = envAt(param_3, param_4, env, envSmplr) * mix(float3(0.04500000178813934326171875, 0.010999999940395355224609375, 0.008000000379979610443115234375), float3(0.006000000052154064178466796875, 0.0030000000260770320892333984375, 0.00200000009499490261077880859375), float3(smoothstep(0.0500000007450580596923828125, 0.64999997615814208984375, depth)));
    c = mix(c, throat, float3(hole));
    float b0 = blurT.sample(blurTSmplr, in.uv).x;
    float b1 = blurT.sample(blurTSmplr, (in.uv + (((float2(k.w * 0.028443999588489532470703125, 0.034000001847743988037109375) * _108.envK) * SS) / float2(fast::min(_108.size.x, _108.size.y))))).x;
    float hs = 20.0 / SS;
    float3 dark = float3(1.0) - (float3(0.920000016689300537109375, 1.0, 1.0499999523162841796875) * (((0.62000000476837158203125 * near) * (1.0 - exp(((-b1) * hs) * 22.0))) * _108.amount));
    c *= dark;
    float4 s = surf.sample(surfSmplr, in.uv);
    float Hp = s.x * 20.0;
    float edge = 1.5;
    if (Hp > ((-1.7000000476837158203125) * edge))
    {
        float2 e = _108.px * 1.5;
        float S_1 = fast::max(s.y * 1000.0, 1.0);
        float x0 = surf.sample(surfSmplr, (in.uv - float2(e.x, 0.0))).x;
        float x1 = surf.sample(surfSmplr, (in.uv + float2(e.x, 0.0))).x;
        float y0 = surf.sample(surfSmplr, (in.uv + float2(0.0, e.y))).x;
        float y1 = surf.sample(surfSmplr, (in.uv - float2(0.0, e.y))).x;
        float cov = smoothstep((-1.7000000476837158203125) * edge, 2.099999904632568359375 * edge, Hp) * _108.amount;
        float T = fast::max(((((((s.x * 2.0) + x0) + x1) + y0) + y1) / 6.0) * 20.0, 0.0) / S_1;
        float2 mg = ((float2(blurT.sample(blurTSmplr, (in.uv + float2(_108.mini.x, 0.0))).x - b0, blurT.sample(blurTSmplr, (in.uv - float2(0.0, _108.mini.y))).x - b0) * 2.0) * 20.0) / float2(16.0);
        float2 g = (((float2(x1 - x0, y1 - y0) * 20.0) / float2((2.0 * e.x) * _108.size.x)) * 0.949999988079071044921875) + (mg * 1.7999999523162841796875);
        g /= float2(1.0 + (length(g) * 0.1599999964237213134765625));
        float3 n = fast::normalize(float3(-g, 1.0));
        float cav = fast::clamp(1.03999996185302734375 - (((b0 - s.x) * hs) * 17.0), 0.5, 1.12000000476837158203125);
        cav = fast::max(cav * (1.0 - (0.4000000059604644775390625 * fast::clamp(((b1 - b0) * hs) * 26.0, 0.0, 1.0))), 0.7400000095367431640625);
        cav *= mix(1.0, 0.070000000298023223876953125, (smoothstep(0.100000001490116119384765625, 0.800000011920928955078125, depth) * fast::clamp(m.y * 1.2999999523162841796875, 0.0, 1.0)) * mix(0.449999988079071044921875, 1.0, s.w));
        cav *= (1.0 - (_108.depths * (0.449999988079071044921875 + (0.4199999868869781494140625 * inside))));
        float2 ru = cu + (((float2(n.x, -n.y) * _108.envK) * 1.777780055999755859375) * fast::min(T * 1.2999999523162841796875, 0.02199999988079071044921875));
        float3 param_5 = cam.sample(camSmplr, ru).xyz;
        float3 back = lin(param_5) * dark;
        back = mix(back, throat, float3(hole * 0.89999997615814208984375));
        float2 param_6 = in.uv;
        float3 param_7 = n;
        float param_8 = T;
        float param_9 = s.z;
        float param_10 = cav;
        float3 param_11 = back;
        float4 param_12 = k;
        float param_13 = mix(_108.wet, 1.0, s.w);
        c = mix(c, liquid(param_6, param_7, param_8, param_9, param_10, param_11, param_12, param_13, env, envSmplr, _108, in.amb), float3(cov));
    }
    out.o = float4(sqrt(fast::max(c, float3(0.0))), 1.0);
    return out;
}
"""

    private val pictureFragmentLight = MetalStage(
        text = PICTURE_FRAGMENT_LIGHT,
        entry = "pictureFragment",
        size = 432,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "ramp" to MetalNumbers(16, 3, count = 6, stride = 16),
            "absorbK" to MetalNumbers(112, 3),
            "tintK" to MetalNumbers(124, 1),
            "faces" to MetalNumbers(128, 1),
            "fO" to MetalNumbers(144, 4, count = 4, stride = 16),
            "fA" to MetalNumbers(208, 4, count = 4, stride = 16),
            "fJ" to MetalNumbers(272, 4, count = 4, stride = 16),
            "fK" to MetalNumbers(336, 4, count = 4, stride = 16),
            "px" to MetalNumbers(400, 2),
            "mini" to MetalNumbers(408, 2),
            "amount" to MetalNumbers(416, 1),
            "depths" to MetalNumbers(420, 1),
            "wet" to MetalNumbers(424, 1),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "surf" to 2, "mask" to 3, "blurT" to 4),
        samplers = mapOf("cam" to 0, "env" to 1, "surf" to 2, "mask" to 3, "blurT" to 4),
    )

    private const val DROP_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float2 envK;
    float3 ramp[6];
    packed_float3 absorbK;
    float tintK;
    float3 chunkC[3];
};

struct dropFragment_out
{
    float4 o [[color(0)]];
};

struct dropFragment_in
{
    float2 q [[user(locn0)]];
    float2 u [[user(locn1)]];
    float4 vb [[user(locn2), flat]];
    float4 vc [[user(locn3), flat]];
    float4 k [[user(locn4), flat]];
    float2 ax [[user(locn5), flat]];
    float3 amb [[user(locn6), flat]];
};

static inline __attribute__((always_inline))
float turnOf(thread const float2& q)
{
    float _63;
    if (dot(q, q) > 9.9999999392252902907785028219223e-09)
    {
        _63 = precise::atan2(q.y, q.x) * 0.15915499627590179443359375;
    }
    else
    {
        _63 = 0.0;
    }
    return _63;
}

static inline __attribute__((always_inline))
float4 rim(thread const float& turn, thread const float& shift, thread const float& layer, texture2d<float> noiseT, sampler noiseTSmplr, thread float2& q, thread float4& vc, thread float4& vb)
{
    float2 param = q;
    return noiseT.sample(noiseTSmplr, float2((turnOf(param) * turn) + shift, vc.x * layer), level(log2((40.743999481201171875 * turn) / fast::max(length(q) * vb.x, 1.0))));
}

static inline __attribute__((always_inline))
float4 grain(thread const float2& p, thread const float& k, texture2d<float> noiseT, sampler noiseTSmplr, thread float4& vb)
{
    return noiseT.sample(noiseTSmplr, p, level(log2((256.0 * k) / vb.x)));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float3 rampAt(thread const float& c, constant Numbers& _129)
{
    float x = fast::clamp(c, 0.0, 1.0) * 4.999000072479248046875;
    int i = int(x);
    int _140;
    if ((i + 1) < 6)
    {
        _140 = i + 1;
    }
    else
    {
        _140 = 5;
    }
    return mix(_129.ramp[i], _129.ramp[_140], float3(fract(x)));
}

static inline __attribute__((always_inline))
float3 envAt(thread const float2& u, thread const float& l, texture2d<float> env, sampler envSmplr)
{
    float3 param = env.sample(envSmplr, fast::clamp(u, float2(0.00999999977648258209228515625), float2(0.9900000095367431640625)), level(l)).xyz;
    return lin(param);
}

static inline __attribute__((always_inline))
float3 liquid(thread const float2& u, thread const float3& n, thread const float& T, thread const float& col, thread const float& cav, thread const float3& back, thread const float4& k, thread const float& gloss, texture2d<float> env, sampler envSmplr, constant Numbers& _129, thread float3& amb)
{
    float3 L = fast::normalize(float3(k.w * 0.75, -0.550000011920928955078125, 0.579999983310699462890625));
    float3 L2 = fast::normalize(float3(((-k.w) * 0.699999988079071044921875) + 0.119999997317790985107421875, -0.4000000059604644775390625, 0.62000000476837158203125));
    float3 key = k.xyz;
    float2 dir = float2(n.x, -n.y);
    float param = col;
    float3 al = rampAt(param, _129);
    float3 filt = mix(float3(_129.absorbK), (float3(1.0499999523162841796875) - (al / float3(fast::max(fast::max(al.x, al.y), al.z)))) * 2.599999904632568359375, float3(_129.tintK));
    float dif = (dot(n, L) * 0.680000007152557373046875) + 0.319999992847442626953125;
    dif = 0.5 * ((dif + 0.23999999463558197021484375) + sqrt(((dif - 0.23999999463558197021484375) * (dif - 0.23999999463558197021484375)) + 0.0199999995529651641845703125));
    float2 param_1 = u + ((dir * float2(0.2133300006389617919921875, 0.119999997317790985107421875)) * _129.envK);
    float param_2 = 4.0;
    float3 ambient = mix(amb, envAt(param_1, param_2, env, envSmplr), float3(0.449999988079071044921875));
    float3 param_3 = ambient;
    ambient = mix(float3(lum(param_3)), ambient, float3(0.2800000011920928955078125)) * (0.7799999713897705078125 - (0.36000001430511474609375 * n.y));
    float3 param_4 = key;
    float3 light = (((ambient * 1.0499999523162841796875) + ((mix(float3(lum(param_4)), key, float3(0.23999999463558197021484375)) * dif) * 1.36000001430511474609375)) * cav) * 0.949999988079071044921875;
    float3 tr = exp(((-filt) * T) * 170.0);
    float mur = 1.0 - exp((-(T / 0.00850000046193599700927734375)) * (T / 0.00850000046193599700927734375));
    float3 param_5 = key;
    float3 body = (al * light) + ((((al * mix(float3(lum(param_5)), key, float3(0.20000000298023223876953125))) * 0.1599999964237213134765625) * exp((-T) * 55.0)) * cav);
    float3 c = mix((back * tr) + (((al * light) * 0.4000000059604644775390625) * (float3(1.0) - tr)), body, float3(mur));
    float gate = (smoothstep(0.00039999998989515006542205810546875, 0.0035999999381601810455322265625, T) * cav) * gloss;
    float3 R = reflect(float3(0.0, 0.0, -1.0), n);
    float2 param_6 = u + (((float2(R.x, -R.y) * float2(0.4977799952030181884765625, 0.4199999868869781494140625)) + float2(0.0, 0.07999999821186065673828125)) * _129.envK);
    float param_7 = 2.5;
    float3 er = envAt(param_6, param_7, env, envSmplr);
    float fr = 0.02999999932944774627685546875 + (0.9700000286102294921875 * powr(1.0 - fast::clamp(n.z, 0.0, 1.0), 4.0));
    c = mix(c, er * 1.2000000476837158203125, float3(fast::min(fr * 0.800000011920928955078125, 0.550000011920928955078125) * gate));
    float nh = fast::max(dot(n, fast::normalize(L + float3(0.0, 0.0, 1.0))), 0.0);
    float nh2 = fast::max(dot(n, fast::normalize(L2 + float3(0.0, 0.0, 1.0))), 0.0);
    c += (((key * ((powr(nh, 190.0) * 2.599999904632568359375) + (powr(nh, 34.0) * 0.20000000298023223876953125))) + ((mix(amb, key, float3(0.300000011920928955078125)) * powr(nh2, 90.0)) * 0.550000011920928955078125)) * gate);
    return c;
}

fragment dropFragment_out dropFragment(dropFragment_in in [[stage_in]], constant Numbers& _129 [[buffer(0)]], texture2d<float> noiseT [[texture(0)]], texture2d<float> cam [[texture(1)]], texture2d<float> env [[texture(2)]], texture2d<float> surf [[texture(3)]], sampler noiseTSmplr [[sampler(0)]], sampler camSmplr [[sampler(1)]], sampler envSmplr [[sampler(2)]], sampler surfSmplr [[sampler(3)]])
{
    dropFragment_out out = {};
    float r = in.vb.x;
    float S = in.vb.y;
    float2 y = float2(-in.ax.y, in.ax.x);
    if (in.vc.w > 0.5)
    {
        float param = 0.5;
        float param_1 = in.vc.x;
        float param_2 = 3.0;
        float param_3 = 1.2999999523162841796875;
        float param_4 = in.vc.x * 2.0;
        float param_5 = 5.0;
        float w = (0.7799999713897705078125 + (0.60000002384185791015625 * (rim(param, param_1, param_2, noiseT, noiseTSmplr, in.q, in.vc, in.vb).y - 0.5))) + (0.20000000298023223876953125 * (rim(param_3, param_4, param_5, noiseT, noiseTSmplr, in.q, in.vc, in.vb).z - 0.5));
        float d = length(in.q * float2(1.0, 1.2799999713897705078125)) / w;
        float e = 0.89999997615814208984375 / r;
        float cov = (1.0 - smoothstep(1.0 - e, 1.0 + e, d)) * in.vc.y;
        if (cov <= 0.0)
        {
            discard_fragment();
        }
        float2 nu = (in.q * 0.100000001490116119384765625) + float2(in.vc.x * 7.0);
        float st = 0.01200000010430812835693359375;
        float2 param_6 = nu + float2(st, 0.0);
        float param_7 = 0.100000001490116119384765625;
        float2 param_8 = nu - float2(st, 0.0);
        float param_9 = 0.100000001490116119384765625;
        float2 param_10 = nu + float2(0.0, st);
        float param_11 = 0.100000001490116119384765625;
        float2 param_12 = nu - float2(0.0, st);
        float param_13 = 0.100000001490116119384765625;
        float2 bump = float2(grain(param_6, param_7, noiseT, noiseTSmplr, in.vb).x - grain(param_8, param_9, noiseT, noiseTSmplr, in.vb).x, grain(param_10, param_11, noiseT, noiseTSmplr, in.vb).x - grain(param_12, param_13, noiseT, noiseTSmplr, in.vb).x);
        float2 g = (in.q * (0.3499999940395355224609375 + (0.89999997615814208984375 * smoothstep(0.449999988079071044921875, 1.0, d)))) - (bump * 2.2000000476837158203125);
        float3 n = fast::normalize(float3((in.ax * g.x) + (y * g.y), 0.85000002384185791015625));
        float3 L = fast::normalize(float3(in.k.w * 0.75, -0.550000011920928955078125, 0.579999983310699462890625));
        float3 key = in.k.xyz;
        float2 param_14 = ((in.q * 0.054999999701976776123046875) + float2(in.vc.x * 3.0)) + float2(0.4000000059604644775390625);
        float param_15 = 0.054999999701976776123046875;
        float slime = smoothstep(0.5, 0.560000002384185791015625, grain(param_14, param_15, noiseT, noiseTSmplr, in.vb).z + (in.q.y * 0.100000001490116119384765625));
        float2 param_16 = nu * 2.2999999523162841796875;
        float param_17 = 0.23000000417232513427734375;
        float3 al = _129.chunkC[int(in.vc.w + 0.5) - 1] * (0.800000011920928955078125 + (0.449999988079071044921875 * grain(param_16, param_17, noiseT, noiseTSmplr, in.vb).y));
        float3 param_18 = in.amb;
        float3 param_19 = key;
        float3 c = al * ((mix(float3(lum(param_18)), in.amb, float3(0.4000000059604644775390625)) * 1.10000002384185791015625) + ((mix(float3(lum(param_19)), key, float3(0.25)) * fast::clamp((dot(n, L) * 0.85000002384185791015625) + 0.1500000059604644775390625, 0.0, 1.0)) * 1.5));
        c *= (1.0 - (0.62000000476837158203125 * smoothstep(1.0 - (3.2000000476837158203125 * e), 1.0 - (e * 0.60000002384185791015625), d)));
        c += (key * (powr(fast::max(dot(n, fast::normalize(L + float3(0.0, 0.0, 1.0))), 0.0), 60.0) * 0.89999997615814208984375));
        out.o = float4(sqrt(fast::max(c, float3(0.0))), cov * (1.0 - slime));
        return out;
    }
    float a = in.vc.y * (1.0 - smoothstep(-0.0199999995529651641845703125, 0.100000001490116119384765625, surf.sample(surfSmplr, in.u).x));
    if (a < 0.00999999977648258209228515625)
    {
        discard_fragment();
    }
    float param_20 = 1.0;
    float param_21 = in.vc.x;
    float param_22 = 3.0;
    float w_1 = mix(1.0, 0.7200000286102294921875 + (0.5 * rim(param_20, param_21, param_22, noiseT, noiseTSmplr, in.q, in.vc, in.vb).y), 0.800000011920928955078125);
    float d_1 = (length(in.q) / sqrt(w_1)) * (1.0 + ((0.2199999988079071044921875 * in.q.x) * smoothstep(0.0, 2.0, in.vb.w / r)));
    float e_1 = (0.89999997615814208984375 / r) + (0.2199999988079071044921875 * fast::min((in.vb.w / r) * 0.300000011920928955078125, 1.0));
    float cov_1 = 1.0 - smoothstep(1.0 - e_1, 1.0 + (e_1 * 0.60000002384185791015625), d_1);
    if (cov_1 <= 0.0)
    {
        discard_fragment();
    }
    d_1 = fast::min(d_1, 1.0);
    float z = sqrt(fast::max(0.0, 1.0 - (d_1 * d_1)));
    float3 n_1 = fast::normalize(float3((in.ax * in.q.x) + (y * in.q.y), z + 0.20000000298023223876953125));
    float T = ((r * z) * 1.10000002384185791015625) / S;
    float2 ru = in.u - (((float2(n_1.x, -n_1.y) * r) * 1.2000000476837158203125) / _129.size);
    float3 param_23 = cam.sample(camSmplr, ru).xyz;
    float3 back = lin(param_23);
    float2 param_24 = in.u;
    float3 param_25 = n_1;
    float param_26 = T + 0.004999999888241291046142578125;
    float param_27 = in.vb.z;
    float param_28 = 1.0;
    float3 param_29 = back;
    float4 param_30 = in.k;
    float param_31 = 1.0;
    float3 c_1 = liquid(param_24, param_25, param_26, param_27, param_28, param_29, param_30, param_31, env, envSmplr, _129, in.amb);
    out.o = float4(sqrt(fast::max(c_1, float3(0.0))), cov_1 * a);
    return out;
}
"""

    private val dropFragmentLight = MetalStage(
        text = DROP_FRAGMENT_LIGHT,
        entry = "dropFragment",
        size = 176,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "envK" to MetalNumbers(8, 2),
            "ramp" to MetalNumbers(16, 3, count = 6, stride = 16),
            "absorbK" to MetalNumbers(112, 3),
            "tintK" to MetalNumbers(124, 1),
            "chunkC" to MetalNumbers(128, 3, count = 3, stride = 16),
        ),
        textures = mapOf("noiseT" to 0, "cam" to 1, "env" to 2, "surf" to 3),
        samplers = mapOf("noiseT" to 0, "cam" to 1, "env" to 2, "surf" to 3),
    )

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0x90a32ef91e2d45b9uL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x32e4a63576051790uL),
        "light" to MetalProgram(fullVertex, lightFragment, 0x3ab385a96926033duL),
        "film" to MetalProgram(fullVertex, filmFragment, 0x9f09a8d0f19dd94duL),
        "dab" to MetalProgram(dabVertex, dabFragment, 0xb0657dcd2b1dc46fuL),
        "mask" to MetalProgram(maskVertex, maskFragment, 0xab4332755bf11da2uL),
        "segment" to MetalProgram(segmentVertex, segmentFragment, 0x6bb0c7b8c21eee36uL),
        "skin" to MetalProgram(skinVertex, skinFragment, 0xd8feea4c63c3796buL),
        "surface" to MetalProgram(fullVertex, surfaceFragment, 0x961c0dff62efcb16uL),
        "blur" to MetalProgram(fullVertex, blurFragment, 0xc40b9aa526439d4euL),
        "picture" to MetalProgram(pictureVertex, pictureFragment, 0x75c36b156acf3ed2uL),
        "drop" to MetalProgram(dropVertex, dropFragment, 0x8e4f4ce7ae1569d0uL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0x1ca50294164a6741uL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x5bfdac2769606a28uL),
        "light" to MetalProgram(fullVertex, lightFragment, 0x80d3ff6927e5e4b5uL),
        "film" to MetalProgram(fullVertex, filmFragment, 0x5720645f62b40d45uL),
        "dab" to MetalProgram(dabVertex, dabFragment, 0x6c4fcebb788b013duL),
        "mask" to MetalProgram(maskVertex, maskFragment, 0x89168848aa19deacuL),
        "segment" to MetalProgram(segmentVertex, segmentFragmentLight, 0x8e515c7664692c94uL),
        "skin" to MetalProgram(skinVertex, skinFragment, 0xeb60335d51897621uL),
        "surface" to MetalProgram(fullVertex, surfaceFragmentLight, 0x9ebc1bc58c9a430euL),
        "blur" to MetalProgram(fullVertex, blurFragment, 0xe2de4ac6884cd206uL),
        "picture" to MetalProgram(pictureVertex, pictureFragmentLight, 0x9b3edac7aa91d262uL),
        "drop" to MetalProgram(dropVertex, dropFragmentLight, 0x100d4c3cf42db514uL),
    )
}
