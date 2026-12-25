package n7.bondcast.faces

/**
 * [MidasShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.
 */
internal object MidasMetalShaders {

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

    private const val TILE_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct tileVertex_out
{
    float3 v [[user(locn0)]];
    float2 cu [[user(locn1)]];
    float4 gl_Position [[position]];
};

struct tileVertex_in
{
    float2 t [[attribute(0)]];
    float3 p [[attribute(1)]];
    float2 c [[attribute(2)]];
};

vertex tileVertex_out tileVertex(tileVertex_in in [[stage_in]])
{
    tileVertex_out out = {};
    out.v = in.p;
    out.cu = in.c;
    out.gl_Position = float4((in.t * 2.0) - float2(1.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val tileVertex = MetalStage(
        text = TILE_VERTEX,
        entry = "tileVertex",
        attributes = listOf(MetalAttribute("t", 0, 2), MetalAttribute("p", 1, 3), MetalAttribute("c", 2, 2)),
    )

    private const val SHAPE_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct shapeFragment_out
{
    float4 o [[color(0)]];
};

struct shapeFragment_in
{
    float3 v [[user(locn0)]];
};

fragment shapeFragment_out shapeFragment(shapeFragment_in in [[stage_in]])
{
    shapeFragment_out out = {};
    out.o = float4(in.v, 1.0);
    return out;
}
"""

    private val shapeFragment = MetalStage(
        text = SHAPE_FRAGMENT,
        entry = "shapeFragment",
    )

    private const val CAPTURE_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct captureFragment_out
{
    float4 o [[color(0)]];
};

struct captureFragment_in
{
    float2 cu [[user(locn1)]];
};

fragment captureFragment_out captureFragment(captureFragment_in in [[stage_in]], texture2d<float> cam [[texture(0)]], sampler camSmplr [[sampler(0)]])
{
    captureFragment_out out = {};
    float3 c = cam.sample(camSmplr, in.cu).xyz;
    out.o = float4(dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375)), 0.0, 1.0, 1.0);
    return out;
}
"""

    private val captureFragment = MetalStage(
        text = CAPTURE_FRAGMENT,
        entry = "captureFragment",
        textures = mapOf("cam" to 0),
        samplers = mapOf("cam" to 0),
    )

    private const val BLUR_FRAGMENT = """#include <metal_stdlib>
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

fragment blurFragment_out blurFragment(blurFragment_in in [[stage_in]], constant Numbers& _12 [[buffer(0)]], texture2d<float> src [[texture(0)]], sampler srcSmplr [[sampler(0)]])
{
    blurFragment_out out = {};
    float2 a = _12.d * 1.3849999904632568359375;
    float2 b = _12.d * 3.23099994659423828125;
    out.o = ((src.sample(srcSmplr, in.uv) * 0.2269999980926513671875) + ((src.sample(srcSmplr, (in.uv + a)) + src.sample(srcSmplr, (in.uv - a))) * 0.3160000145435333251953125)) + ((src.sample(srcSmplr, (in.uv + b)) + src.sample(srcSmplr, (in.uv - b))) * 0.07029999792575836181640625);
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

    private const val FILM_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

// Implementation of the GLSL mod() function, which is slightly different than Metal fmod()
template<typename Tx, typename Ty>
inline Tx mod(Tx x, Ty y)
{
    return x - y * floor(x / y);
}

// Implementation of signed integer mod accurate to SPIR-V specification
template<typename Tx, typename Ty>
inline Tx spvSMod(Tx x, Ty y)
{
    Tx remainder = x - y * (x / y);
    return select(Tx(remainder + y), remainder, remainder == 0 || (x >= 0) == (y >= 0));
}

struct Numbers
{
    float t;
    float phase;
    float solid;
    float side;
    float shown;
    float3 pour;
    float2 lids;
};

struct filmFragment_out
{
    float4 o [[color(0)]];
};

struct filmFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float4 cubic(thread const float2& u, texture2d<float> flow, sampler flowSmplr)
{
    float2 x = (u * 96.0) - float2(0.5);
    float2 i = floor(x);
    float2 f = x - i;
    float2 w0 = (((float2(1.0) - f) * (float2(1.0) - f)) * (float2(1.0) - f)) / float2(6.0);
    float2 w1 = ((float2(4.0) - ((f * 6.0) * f)) + (((f * 3.0) * f) * f)) / float2(6.0);
    float2 w3 = ((f * f) * f) / float2(6.0);
    float2 w2 = ((float2(1.0) - w0) - w1) - w3;
    float2 a = w0 + w1;
    float2 b = w2 + w3;
    float2 p = ((i - float2(0.5)) + (w1 / a)) / float2(96.0);
    float2 q = ((i + float2(1.5)) + (w3 / b)) / float2(96.0);
    return mix(mix(flow.sample(flowSmplr, q), flow.sample(flowSmplr, float2(p.x, q.y)), float4(a.x)), mix(flow.sample(flowSmplr, float2(q.x, p.y)), flow.sample(flowSmplr, p), float4(a.x)), float4(a.y));
}

static inline __attribute__((always_inline))
float smin(thread const float& a, thread const float& b, thread const float& k)
{
    float h = fast::clamp(0.5 + ((0.5 * (b - a)) / k), 0.0, 1.0);
    return mix(b, a, h) - ((k * h) * (1.0 - h));
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float dome(thread const float& d, thread const float& w)
{
    float k = 1.0 - fast::clamp(d / w, 0.0, 1.0);
    return w * sqrt(1.0 - (k * k));
}

static inline __attribute__((always_inline))
float fall(thread const float& a, thread const float& b, thread const float& x)
{
    return 1.0 - smoothstep(a, b, x);
}

fragment filmFragment_out filmFragment(filmFragment_in in [[stage_in]], constant Numbers& _229 [[buffer(0)]], texture2d<float> flow [[texture(0)]], texture2d<float> noiseT [[texture(1)]], sampler flowSmplr [[sampler(0)]], sampler noiseTSmplr [[sampler(1)]])
{
    filmFragment_out out = {};
    float2 at = float2(0.5 + ((in.uv.x - 0.5) * _229.side), in.uv.y);
    float2 param = at;
    float4 f = cubic(param, flow, flowSmplr);
    float2 e = float2(0.01200000010430812835693359375, 0.0);
    float2 param_1 = at + e;
    float2 param_2 = at - e;
    float2 param_3 = at + e.yx;
    float2 param_4 = at - e.yx;
    float2 ga = float2(cubic(param_1, flow, flowSmplr).x - cubic(param_2, flow, flowSmplr).x, cubic(param_3, flow, flowSmplr).x - cubic(param_4, flow, flowSmplr).x) / float2((2.0 * e.x) * 1.60000002384185791015625);
    float2 p = (in.uv - float2(0.5)) * 1.60000002384185791015625;
    float2 s = p;
    float4 n1 = noiseT.sample(noiseTSmplr, float2(s.x * 1.25, (s.y * 0.550000011920928955078125) - (_229.phase * 0.550000011920928955078125)));
    float4 n2 = noiseT.sample(noiseTSmplr, float2((s.x * 2.599999904632568359375) + 0.300000011920928955078125, ((s.y * 1.2000000476837158203125) - (_229.phase * 1.25)) + 0.100000001490116119384765625));
    float4 n3 = noiseT.sample(noiseTSmplr, ((s * 1.89999997615814208984375) + float2(0.60000002384185791015625)));
    float d1 = ((_229.t - f.x) + (((noiseT.sample(noiseTSmplr, ((s * 0.62000000476837158203125) + float2(0.20999999344348907470703125))).y - 0.5) * 0.119999997317790985107421875) * smoothstep(-0.0199999995529651641845703125, 0.1599999964237213134765625, _229.t - f.x))) * fast::min(1.0 / fast::max(length(ga), 0.5), 1.60000002384185791015625);
    float melt = f.z + ((n3.z - 0.5) * 0.02999999932944774627685546875);
    float d2 = (melt - _229.t) * 1.25;
    float bead = -1.0;
    float2 cell = float2(s.x, s.y) * 10.5;
    if (_229.t > 3.2999999523162841796875)
    {
        for (int i = 0; i < 9; i++)
        {
            float2 id = (floor(cell) + float2(float(spvSMod(i, 3)), float(i / 3))) - float2(1.0);
            float4 h = noiseT.read(uint2(int2(mod((id * float2(37.0, 59.0)) + float2(11.0, 7.0), float2(256.0)))), 0);
            h = fract(h * 17.299999237060546875);
            float age = _229.t - f.z;
            float life = 0.100000001490116119384765625 + ((0.550000011920928955078125 * h.z) * h.z);
            float a = fast::clamp(age / life, 0.0, 1.0);
            float2 c = (((id + float2(0.20000000298023223876953125)) + (h.xy * 0.60000002384185791015625)) + float2(0.0, (a * a) * 0.89999997615814208984375)) / float2(10.5);
            float2 q = s - c;
            q.y *= ((q.y < 0.0) ? 0.550000011920928955078125 : 1.0);
            float rb = (((0.004999999888241291046142578125 + ((0.02099999971687793731689453125 * h.w) * h.w)) * sqrt(1.0 - a)) * step(0.4199999868869781494140625, fract((h.x * 7.69999980926513671875) + (h.y * 3.099999904632568359375)))) + 9.9999997473787516355514526367188e-05;
            bead = fast::max(bead, ((rb * rb) - dot(q, q)) / (2.0 * rb));
        }
    }
    float param_5 = -d2;
    float param_6 = -bead;
    float param_7 = 0.01200000010430812835693359375;
    d2 = smin(param_5, param_6, param_7) * (-1.0);
    float param_8 = d1;
    float param_9 = f.y;
    float param_10 = 0.02999999932944774627685546875;
    float param_11 = smin(param_8, param_9, param_10);
    float param_12 = d2;
    float param_13 = 0.02999999932944774627685546875;
    float d = smin(param_11, param_12, param_13) - ((1.0 - _229.shown) * 0.550000011920928955078125);
    float _578;
    if (p.x < 0.0)
    {
        _578 = _229.lids.x;
    }
    else
    {
        _578 = _229.lids.y;
    }
    float open = _578;
    float2 q_1 = float2(abs(p.x) - 0.22200000286102294921875, p.y - (-0.15800000727176666259765625));
    float lens = 1.0;
    if (open > 0.00999999977648258209228515625)
    {
        float hh = fast::max((0.06599999964237213134765625 * open) * (1.0 + ((0.25 * q_1.x) / 0.1040000021457672119140625)), 0.00200000009499490261077880859375);
        float r = (0.010816000401973724365234375 + (hh * hh)) / (2.0 * hh);
        lens = (length(float2(q_1.x, (abs(q_1.y) + r) - hh)) - r) + (0.006000000052154064178466796875 * (1.0 - fast::min(open, 1.0)));
    }
    float molten = 1.0 - _229.solid;
    float param_14 = (d1 - 0.04500000178813934326171875) / 0.0350000001490116119384765625;
    float front = (exp(-sq(param_14)) * step(-0.20000000298023223876953125, d1)) * (1.0 - smoothstep(0.119999997317790985107421875, 0.5, _229.t - f.x));
    float param_15 = (d2 - 0.0500000007450580596923828125) / 0.04500000178813934326171875;
    float back = exp(-sq(param_15)) * smoothstep(3.400000095367431640625, 3.599999904632568359375, _229.t);
    float param_16 = d;
    float param_17 = 0.0419999994337558746337890625;
    float h_1 = (dome(param_16, param_17) * (0.62000000476837158203125 + (0.37999999523162841796875 * molten))) + (((0.02199999988079071044921875 * front) + (0.026000000536441802978515625 * back)) * smoothstep(0.0, 0.02999999932944774627685546875, d));
    float param_18 = lens;
    float param_19 = 0.02199999988079071044921875;
    float param_20 = (lens - 0.0240000002086162567138671875) / 0.01200000010430812835693359375;
    h_1 += ((dome(param_18, param_19) - 0.02199999988079071044921875) + (0.007000000216066837310791015625 * exp(-sq(param_20))));
    float param_21 = d;
    float param_22 = lens;
    float param_23 = 0.00999999977648258209228515625;
    d = smin(param_21, param_22, param_23);
    float wave = ((n1.x - 0.5) * 0.039999999105930328369140625) + ((n2.y - 0.5) * 0.007000000216066837310791015625);
    h_1 += ((wave * molten) * smoothstep(0.0, 0.0500000007450580596923828125, d));
    float dp = length(p - _229.pour.xy);
    h_1 += ((_229.pour.z * smoothstep(0.0, 0.0500000007450580596923828125, d)) * ((0.039999999105930328369140625 * exp(((-dp) * dp) / 0.0030000000260770320892333984375)) + ((0.0041999998502433300018310546875 * sin((dp * 80.0) - (_229.t * 44.0))) * exp((-dp) * 9.0))));
    h_1 += ((((noiseT.sample(noiseTSmplr, ((s * 1.14999997615814208984375) + float2(0.37000000476837158203125))).z - 0.5) * 0.007000000216066837310791015625) * _229.solid) * smoothstep(0.0, 0.0500000007450580596923828125, d));
    float hot = molten * (0.3499999940395355224609375 + (0.64999997615814208984375 * fast::clamp((front + back) + (0.60000002384185791015625 * (n1.x - 0.3499999940395355224609375)), 0.0, 1.0)));
    float param_24 = 0.0599999986588954925537109375;
    float param_25 = 0.300000011920928955078125;
    float param_26 = f.y;
    float param_27 = -0.36000001430511474609375;
    float param_28 = -0.23000000417232513427734375;
    float param_29 = p.y - (1.89999997615814208984375 * fast::max(abs(p.x) - 0.310000002384185791015625, 0.0));
    out.o = float4(h_1, d, (fall(param_24, param_25, param_26) * fall(param_27, param_28, param_29)) * (1.0 - (0.89999997615814208984375 * f.w)), hot);
    return out;
}
"""

    private val filmFragment = MetalStage(
        text = FILM_FRAGMENT,
        entry = "filmFragment",
        size = 64,
        numbers = mapOf(
            "t" to MetalNumbers(0, 1),
            "phase" to MetalNumbers(4, 1),
            "solid" to MetalNumbers(8, 1),
            "side" to MetalNumbers(12, 1),
            "shown" to MetalNumbers(16, 1),
            "pour" to MetalNumbers(32, 3),
            "lids" to MetalNumbers(48, 2),
        ),
        textures = mapOf("flow" to 0, "noiseT" to 1),
        samplers = mapOf("flow" to 0, "noiseT" to 1),
    )

    private const val BUMP_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float relief;
    float2 px;
};

struct bumpFragment_out
{
    float4 o [[color(0)]];
};

struct bumpFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float R(thread const float2& u, texture2d<float> cap, sampler capSmplr)
{
    float2 a = cap.sample(capSmplr, u, level(0.800000011920928955078125)).xz;
    float2 b = cap.sample(capSmplr, u, level(2.599999904632568359375)).xz;
    float2 c = cap.sample(capSmplr, u, level(5.19999980926513671875)).xz;
    float x = ((((a.x / fast::max(a.y, 0.00999999977648258209228515625)) * 0.64999997615814208984375) + ((b.x / fast::max(b.y, 0.00999999977648258209228515625)) * 0.3499999940395355224609375)) - (c.x / fast::max(c.y, 0.00999999977648258209228515625))) / ((c.x / fast::max(c.y, 0.00999999977648258209228515625)) + 0.0599999986588954925537109375);
    x *= smoothstep(0.00999999977648258209228515625, 0.0900000035762786865234375, abs(x));
    return x / (1.0 + (1.39999997615814208984375 * abs(x)));
}

static inline __attribute__((always_inline))
float fall(thread const float& a, thread const float& b, thread const float& x)
{
    return 1.0 - smoothstep(a, b, x);
}

fragment bumpFragment_out bumpFragment(bumpFragment_in in [[stage_in]], constant Numbers& _107 [[buffer(0)]], texture2d<float> film [[texture(0)]], texture2d<float> cap [[texture(1)]], texture2d<float> pos [[texture(2)]], sampler filmSmplr [[sampler(0)]], sampler capSmplr [[sampler(1)]], sampler posSmplr [[sampler(2)]])
{
    bumpFragment_out out = {};
    float2 e = float2(_107.px.x, 0.0);
    float2 g = float2(_107.px.y * 1.25, 0.0);
    float4 f = film.sample(filmSmplr, in.uv);
    float2 s = float2(film.sample(filmSmplr, (in.uv + e)).x - film.sample(filmSmplr, (in.uv - e)).x, film.sample(filmSmplr, (in.uv + e.yx)).x - film.sample(filmSmplr, (in.uv - e.yx)).x) / float2((2.0 * e.x) * 1.60000002384185791015625);
    s /= float2(1.0 + (length(s) * 0.300000011920928955078125));
    float2 param = in.uv + g;
    float2 param_1 = in.uv - g;
    float2 param_2 = in.uv + g.yx;
    float2 param_3 = in.uv - g.yx;
    float param_4 = -0.319999992847442626953125;
    float param_5 = -0.20000000298023223876953125;
    float param_6 = (in.uv.y - 0.5) * 1.60000002384185791015625;
    float2 r = ((((float2(R(param, cap, capSmplr) - R(param_1, cap, capSmplr), R(param_2, cap, capSmplr) - R(param_3, cap, capSmplr)) / float2((2.0 * g.x) * 1.60000002384185791015625)) * 0.02999999932944774627685546875) * _107.relief) * mix(1.0, 0.25, f.z)) * mix(1.0, 0.300000011920928955078125, fall(param_4, param_5, param_6));
    r /= float2(1.0 + (length(r) * 0.5));
    float4 p = pos.sample(posSmplr, in.uv, level(1.0));
    float4 q = pos.sample(posSmplr, in.uv, level(3.599999904632568359375));
    float4 m = pos.sample(posSmplr, in.uv, level(4.599999904632568359375));
    float c = (((q.z / fast::max(q.w, 0.0500000007450580596923828125)) - (p.z / fast::max(p.w, 0.0500000007450580596923828125))) * 14.0) + (((m.z / fast::max(m.w, 0.0500000007450580596923828125)) - (p.z / fast::max(p.w, 0.0500000007450580596923828125))) * 4.0);
    c = fast::clamp(c, 0.0, 1.0) * smoothstep(0.0199999995529651641845703125, 0.119999997317790985107421875, f.y);
    float2 param_7 = in.uv;
    float dark = fast::clamp((((-R(param_7, cap, capSmplr)) * 1.60000002384185791015625) * _107.relief) - 0.100000001490116119384765625, 0.0, 0.85000002384185791015625);
    out.o = float4(s + r, f.y, fast::clamp((c * 0.800000011920928955078125) + (dark * 0.699999988079071044921875), 0.0, 1.0));
    return out;
}
"""

    private val bumpFragment = MetalStage(
        text = BUMP_FRAGMENT,
        entry = "bumpFragment",
        size = 16,
        numbers = mapOf(
            "relief" to MetalNumbers(0, 1),
            "px" to MetalNumbers(8, 2),
        ),
        textures = mapOf("film" to 0, "cap" to 1, "pos" to 2),
        samplers = mapOf("film" to 0, "cap" to 1, "pos" to 2),
    )

    private const val MIRROR_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float4 cheeks;
};

struct mirrorVertex_out
{
    float2 uv [[user(locn0)]];
    float4 key [[user(locn1)]];
    float3 mean [[user(locn2)]];
    float4 gl_Position [[position]];
};

vertex mirrorVertex_out mirrorVertex(constant Numbers& _53 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]], uint gl_VertexID [[vertex_id]])
{
    mirrorVertex_out out = {};
    float2 p = float2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    out.uv = p;
    out.gl_Position = float4((p * 2.0) - float2(1.0), 0.0, 1.0);
    float3 a = env.sample(envSmplr, _53.cheeks.xy, level(2.5)).xyz;
    float3 b = env.sample(envSmplr, _53.cheeks.zw, level(2.5)).xyz;
    float3 w = float3(0.300000011920928955078125, 0.60000002384185791015625, 0.100000001490116119384765625);
    float la = dot(a, w);
    float lb = dot(b, w);
    float m = fast::max(la, lb);
    out.mean = env.sample(envSmplr, float2(0.5), level(7.0)).xyz;
    out.mean *= out.mean;
    float3 top = env.sample(envSmplr, float2(0.5, 0.85000002384185791015625), level(5.0)).xyz;
    top *= top;
    float3 c = mix(mix(out.mean, top, float3(0.4000000059604644775390625)), fast::max(a * a, b * b) / float3(1.0, 0.7200000286102294921875, 0.579999983310699462890625), float3(0.449999988079071044921875));
    c /= float3(fast::max(fast::max(c.x, c.y), fast::max(c.z, 0.0199999995529651641845703125)));
    c = mix(float3(1.0), c, float3(0.60000002384185791015625));
    out.key = float4(c * fast::clamp((((m * m) * 1.35000002384185791015625) + (dot(out.mean, w) * 0.3499999940395355224609375)) + 0.20000000298023223876953125, 0.2700000107288360595703125, 0.7200000286102294921875), fast::clamp(((lb - la) / ((la + lb) + 0.0500000007450580596923828125)) * 2.5, -1.0, 1.0));
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val mirrorVertex = MetalStage(
        text = MIRROR_VERTEX,
        entry = "mirrorVertex",
        size = 16,
        numbers = mapOf(
            "cheeks" to MetalNumbers(0, 4),
        ),
        textures = mapOf("env" to 0),
        samplers = mapOf("env" to 0),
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
float fall(thread const float& a, thread const float& b, thread const float& x)
{
    return 1.0 - smoothstep(a, b, x);
}

static inline __attribute__((always_inline))
float box(thread const float2& p, thread const float2& c, thread const float2& h, thread const float& s)
{
    float2 q = abs(p - c) - h;
    float d = length(fast::max(q, float2(0.0))) + fast::min(fast::max(q.x, q.y), 0.0);
    return 1.0 - smoothstep(-s, s, d);
}

fragment mirrorFragment_out mirrorFragment(mirrorFragment_in in [[stage_in]], constant Numbers& _147 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]])
{
    mirrorFragment_out out = {};
    float2 p = (in.uv * 2.0) - float2(1.0);
    float r = fast::min(dot(p, p), 0.999000012874603271484375);
    float3 n = float3(p, sqrt(1.0 - r));
    float3 R = float3(p * (2.0 * n.z), ((2.0 * n.z) * n.z) - 1.0);
    float el = asin(fast::clamp(-R.y, -1.0, 1.0)) + (_147.drift * 0.300000011920928955078125);
    float az = precise::atan2(R.x, R.z + 9.9999997473787516355514526367188e-05) + _147.drift;
    float3 W = float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375);
    float2 fu = float2(0.5) + (float2(R.x, -R.y) * float2(0.519999980926513671875, 0.5));
    float face = 1.0 - smoothstep(0.119999997317790985107421875, 0.36000001430511474609375, length(float2(fu.x - _147.at.x, fast::max(fu.y - _147.at.y, 0.0))));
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
    float param_7 = -1.0;
    float param_8 = -0.449999988079071044921875;
    float param_9 = el;
    float param_10 = 0.0;
    float param_11 = 0.100000001490116119384765625;
    float param_12 = abs(el + 0.36000001430511474609375);
    c += (((K * float3(1.0, 0.7400000095367431640625, 0.4799999892711639404296875)) * ground) * ((0.01200000010430812835693359375 + ((0.10999999940395355224609375 * fall(param_7, param_8, param_9)) * smoothstep(-1.62000000476837158203125, -1.14999997615814208984375, el))) + (0.100000001490116119384765625 * fall(param_10, param_11, param_12))));
    float param_13 = (el + 0.180000007152557373046875) / 0.5;
    float me = exp((((-az) * az) / 0.100000001490116119384765625) - sq(param_13));
    c *= (1.0 - (0.800000011920928955078125 * me));
    float roofs = ((0.12999999523162841796875 + (0.070000000298023223876953125 * sin((az * 2.2999999523162841796875) + 0.800000011920928955078125))) + (0.0500000007450580596923828125 * sin((az * 5.900000095367431640625) + 2.0))) + (0.0350000001490116119384765625 * smoothstep(-0.20000000298023223876953125, 0.20000000298023223876953125, sin(az * 13.0)));
    c *= (1.0 - ((0.699999988079071044921875 * (1.0 - smoothstep(roofs - 0.0500000007450580596923828125, roofs + 0.0500000007450580596923828125, el))) * smoothstep(-0.100000001490116119384765625, -0.0199999995529651641845703125, el)));
    c += ((((((K * float3(1.0, 0.7599999904632568359375, 0.5)) * ground) * 0.17000000178813934326171875) * smoothstep(-0.100000001490116119384765625, 1.0, sin(((el * 7.5) + (1.2999999523162841796875 * sin((az * 2.2999999523162841796875) + 1.0))) + (0.4000000059604644775390625 * sin(az * 5.099999904632568359375))))) * smoothstep(-1.5, -1.0, el)) * (0.449999988079071044921875 + (0.550000011920928955078125 * smoothstep(0.100000001490116119384765625, 0.699999988079071044921875, abs(az)))));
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
    float2 param_29 = float2((-sign(kaz)) * 0.89999997615814208984375, -0.119999997317790985107421875);
    float2 param_30 = float2(0.17000000178813934326171875, 0.62000000476837158203125);
    float param_31 = 0.1500000059604644775390625;
    float wall = box(param_28, param_29, param_30, param_31);
    float2 param_32 = float2(az, el);
    float2 param_33 = float2(kaz * 0.60000002384185791015625, -0.800000011920928955078125);
    float2 param_34 = float2(0.550000011920928955078125, 0.1599999964237213134765625);
    float param_35 = 0.20000000298023223876953125;
    float low = box(param_32, param_33, param_34, param_35);
    c += (K * (((((((float3(1.0, 0.800000011920928955078125, 0.550000011920928955078125) * low) * 1.25) + float3(lamp * 4.400000095367431640625)) + float3(big * 0.550000011920928955078125)) + float3(strip * 2.2000000476837158203125)) + float3(rim * 1.7000000476837158203125)) + float3(wall * 1.14999997615814208984375)));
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

    private const val METAL_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float3 C;
};

struct metalVertex_out
{
    float2 u [[user(locn0)]];
    float4 gl_Position [[position]];
};

struct metalVertex_in
{
    float2 t [[attribute(0)]];
    float3 p [[attribute(1)]];
};

vertex metalVertex_out metalVertex(metalVertex_in in [[stage_in]], constant Numbers& _18 [[buffer(0)]])
{
    metalVertex_out out = {};
    out.u = in.t;
    float2 q = _18.C.xy + (in.p.xy * _18.C.z);
    out.gl_Position = float4(((q.x / _18.size.x) * 2.0) - 1.0, 1.0 - ((q.y / _18.size.y) * 2.0), (-in.p.z) * 0.300000011920928955078125, 1.0);
    out.gl_Position.z = (out.gl_Position.z + out.gl_Position.w) * 0.5;       // Adjust clip-space for Metal
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val metalVertex = MetalStage(
        text = METAL_VERTEX,
        entry = "metalVertex",
        size = 32,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "C" to MetalNumbers(16, 3),
        ),
        attributes = listOf(MetalAttribute("t", 0, 2), MetalAttribute("p", 1, 3)),
    )

    private const val METAL_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float tone;
    float4 ding;
};

struct metalFragment_out
{
    float4 A [[color(0)]];
    float4 B [[color(1)]];
};

struct metalFragment_in
{
    float2 u [[user(locn0)]];
};

static inline __attribute__((always_inline))
float3 P(thread const float2& q, texture2d<float> pos, sampler posSmplr)
{
    float4 a = pos.sample(posSmplr, q, level(0.0));
    float4 b = pos.sample(posSmplr, q, level(3.2000000476837158203125));
    return ((a.xyz / float3(fast::max(a.w, 0.0199999995529651641845703125))) * 1.60000002384185791015625) - ((b.xyz / float3(fast::max(b.w, 0.0199999995529651641845703125))) * 0.60000002384185791015625);
}

static inline __attribute__((always_inline))
float fall(thread const float& a, thread const float& b, thread const float& x)
{
    return 1.0 - smoothstep(a, b, x);
}

static inline __attribute__((always_inline))
float tn(thread const float2& q, thread const float& l, texture2d<float> cap, sampler capSmplr)
{
    float2 a = cap.sample(capSmplr, q, level(l)).xz;
    a.x /= fast::max(a.y, 0.0199999995529651641845703125);
    return a.x * a.x;
}

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

fragment metalFragment_out metalFragment(metalFragment_in in [[stage_in]], constant Numbers& _278 [[buffer(0)]], texture2d<float> pos [[texture(0)]], texture2d<float> bump [[texture(1)]], texture2d<float> film [[texture(2)]], texture2d<float> cap [[texture(3)]], sampler posSmplr [[sampler(0)]], sampler bumpSmplr [[sampler(1)]], sampler filmSmplr [[sampler(2)]], sampler capSmplr [[sampler(3)]])
{
    metalFragment_out out = {};
    float4 b = bump.sample(bumpSmplr, in.u);
    if (b.z < (-0.0199999995529651641845703125))
    {
        discard_fragment();
    }
    float4 f = film.sample(filmSmplr, in.u);
    float2 e = float2(0.01171875, 0.0);
    float k = 1.0 / ((2.0 * e.x) * 1.60000002384185791015625);
    float2 param = in.u + e;
    float2 param_1 = in.u - e;
    float3 U = (P(param, pos, posSmplr) - P(param_1, pos, posSmplr)) * k;
    float2 param_2 = in.u + e.yx;
    float2 param_3 = in.u - e.yx;
    float3 V = (P(param_2, pos, posSmplr) - P(param_3, pos, posSmplr)) * k;
    float3 n = cross(U, V);
    n /= float3(fast::max(length(n), 9.9999997473787516355514526367188e-06));
    n = fast::normalize((n - (U * (b.x / fast::max(dot(U, U), 0.20000000298023223876953125)))) - (V * (b.y / fast::max(dot(V, V), 0.20000000298023223876953125))));
    float w = fast::clamp(0.3499999940395355224609375 + (b.z * 20.0), 0.0, 1.0) * mix(smoothstep(-0.0199999995529651641845703125, 0.2199999988079071044921875, n.z), 1.0, smoothstep(0.02999999932944774627685546875, 0.0900000035762786865234375, b.z));
    float param_4 = -0.25;
    float param_5 = -0.100000001490116119384765625;
    float param_6 = (in.u.y - 0.5) * 1.60000002384185791015625;
    float brow = fall(param_4, param_5, param_6);
    n.y -= (0.23999999463558197021484375 * brow);
    n.z = fast::max(n.z, 0.02999999932944774627685546875);
    n = fast::normalize(n);
    float2 param_7 = in.u;
    float param_8 = 1.5;
    float2 param_9 = in.u;
    float param_10 = 6.0;
    float2 param_11 = in.u;
    float param_12 = 8.0;
    float lt = mix(1.0, fast::clamp(tn(param_7, param_8, cap, capSmplr) / (((tn(param_9, param_10, cap, capSmplr) * 0.75) + (tn(param_11, param_12, cap, capSmplr) * 0.25)) + 0.0040000001899898052215576171875), mix(0.119999997317790985107421875, 0.75, brow), 2.2000000476837158203125), _278.tone);
    float way = length((in.u - _278.ding.xy) * 1.60000002384185791015625) - _278.ding.z;
    float param_13 = way / 0.02199999988079071044921875;
    float param_14 = way / 0.07500000298023223876953125;
    lt += ((4.0 * _278.ding.w) * (exp(-sq(param_13)) + (0.3499999940395355224609375 * exp(-sq(param_14)))));
    float _328;
    if (f.z > 0.0)
    {
        _328 = (b.w * (1.0 - smoothstep(0.0, 0.25, f.z))) - f.z;
    }
    else
    {
        _328 = b.w;
    }
    out.A = float4(n.xy, _328, 1.0) * w;
    out.B = float4(lt, f.w, (in.u.y - 0.5) * 1.60000002384185791015625, 1.0) * w;
    return out;
}
"""

    private val metalFragment = MetalStage(
        text = METAL_FRAGMENT,
        entry = "metalFragment",
        size = 32,
        numbers = mapOf(
            "tone" to MetalNumbers(0, 1),
            "ding" to MetalNumbers(16, 4),
        ),
        textures = mapOf("pos" to 0, "bump" to 1, "film" to 2, "cap" to 3),
        samplers = mapOf("pos" to 0, "bump" to 1, "film" to 2, "cap" to 3),
        outputs = 2,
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
    float4 vs [[user(locn1)]];
    float4 vk [[user(locn2)]];
    float3 ax [[user(locn3)]];
    float4 gl_Position [[position]];
};

struct dropVertex_in
{
    float4 a [[attribute(0)]];
    float4 s [[attribute(1)]];
    float4 k [[attribute(2)]];
};

vertex dropVertex_out dropVertex(dropVertex_in in [[stage_in]], constant Numbers& _117 [[buffer(0)]], uint gl_VertexID [[vertex_id]])
{
    dropVertex_out out = {};
    float2 e = in.a.zw - in.a.xy;
    float L = fast::max(length(e), 0.00999999977648258209228515625);
    float2 x = e / float2(L);
    float2 y = float2(-x.y, x.x);
    float2 c = float2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    float R = (fast::max(in.s.x, in.s.z) * 1.60000002384185791015625) + 3.0;
    out.q = float2(mix(-R, L + R, c.x), mix(-R, R, c.y));
    out.vs = in.s;
    out.vk = in.k;
    out.ax = float3(x, L);
    float2 p = (in.a.xy + (x * out.q.x)) + (y * out.q.y);
    out.gl_Position = float4(((p.x / _117.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _117.size.y) * 2.0), 0.0, 1.0);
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
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("s", 1, 4), MetalAttribute("k", 2, 4)),
    )

    private const val DROP_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct dropFragment_out
{
    float4 A [[color(0)]];
    float4 B [[color(1)]];
};

struct dropFragment_in
{
    float2 q [[user(locn0)]];
    float4 vs [[user(locn1), flat]];
    float4 vk [[user(locn2), flat]];
    float3 ax [[user(locn3), flat]];
};

static inline __attribute__((always_inline))
float sd(thread const float2& p, thread float3& ax, thread float4& vs, thread float4& vk)
{
    float L = ax.z;
    float h = fast::clamp(p.x / L, 0.0, 1.0);
    float r = mix(vs.x, vs.y, 1.0 - (((1.0 - h) * (1.0 - h)) * (1.0 - h)));
    r = fast::max(r, 0.00999999977648258209228515625);
    if (vk.z != 0.0)
    {
        r *= (1.0 + (((0.12999999523162841796875 * sin(((p.x / vs.y) * 0.4199999868869781494140625) - vk.z)) + (0.0900000035762786865234375 * sin((((p.x / vs.y) * 0.9700000286102294921875) - (vk.z * 1.7000000476837158203125)) + 1.0))) * smoothstep(1.0, 5.0, (L - p.x) / vs.y)));
    }
    float a = length(float2(p.x - fast::clamp(p.x, 0.0, L), p.y)) - r;
    float b = length(p - float2(L - (vs.z * 0.60000002384185791015625), 0.0)) - vs.z;
    float k = vs.z * 0.89999997615814208984375;
    float m = fast::clamp(0.5 + ((0.5 * (b - a)) / k), 0.0, 1.0);
    return mix(b, a, m) - ((k * m) * (1.0 - m));
}

fragment dropFragment_out dropFragment(dropFragment_in in [[stage_in]])
{
    dropFragment_out out = {};
    float2 param = in.q;
    float d = sd(param, in.ax, in.vs, in.vk);
    float R = mix(fast::max(in.vs.x, in.vs.y), in.vs.z, smoothstep(0.300000011920928955078125, 0.800000011920928955078125, in.q.x / in.ax.z));
    if (d > ((R * 0.60000002384185791015625) + 1.0))
    {
        discard_fragment();
    }
    float2 e = float2(0.75, 0.0);
    float2 param_1 = in.q + e;
    float2 param_2 = in.q - e;
    float2 param_3 = in.q + e.yx;
    float2 param_4 = in.q - e.yx;
    float2 g = float2(sd(param_1, in.ax, in.vs, in.vk) - sd(param_2, in.ax, in.vs, in.vk), sd(param_3, in.ax, in.vs, in.vk) - sd(param_4, in.ax, in.vs, in.vk));
    g /= float2(fast::max(length(g), 0.001000000047497451305389404296875));
    float m = fast::clamp(1.0 + (d / fast::max(R, 1.0)), 0.0, 1.0);
    float2 n = (g * powr(m, 1.14999997615814208984375)) * 0.98500001430511474609375;
    float2 x = in.ax.xy;
    float2 y = float2(-x.y, x.x);
    n = (x * n.x) + (y * n.y);
    float w = fast::clamp(0.3499999940395355224609375 - (d / fast::max(R * 0.550000011920928955078125, 1.60000002384185791015625)), 0.0, 1.2000000476837158203125);
    w *= mix(1.0, smoothstep(0.0, 1.0, in.q.x / ((in.ax.z * in.vs.w) + 0.00999999977648258209228515625)), step(0.001000000047497451305389404296875, in.vs.w));
    if (in.vs.w < 0.0)
    {
        w *= smoothstep(0.0, 1.0, (in.ax.z - in.q.x) / (-in.vs.w));
    }
    out.A = float4(n, 0.0, 1.0) * w;
    out.B = float4(in.vk.xyw, 1.0) * w;
    return out;
}
"""

    private val dropFragment = MetalStage(
        text = DROP_FRAGMENT,
        entry = "dropFragment",
        outputs = 2,
    )

    private const val GLOW_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float4 fO[4];
    int faces;
    float sweep;
    float sweepOn;
    float2 px;
};

struct glowFragment_out
{
    float4 o [[color(0)]];
};

struct glowFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float sq(thread const float& x)
{
    return x * x;
}

static inline __attribute__((always_inline))
float3 gold(thread const float2& P, thread const float4& a, thread const float4& b, thread const float& lod, constant Numbers& _86, texture2d<float> room, sampler roomSmplr)
{
    float iw = 1.0 / fast::max(a.w, 0.001000000047497451305389404296875);
    float2 m = a.xy * iw;
    float cav = fast::clamp(a.z * iw, 0.0, 1.0);
    float3 k = b.xyz * iw;
    float l2 = dot(m, m);
    if (l2 > 0.980000019073486328125)
    {
        m *= sqrt(0.980000019073486328125 / l2);
        l2 = 0.980000019073486328125;
    }
    float3 n = float3(m, sqrt(1.0 - l2));
    float2 c = _86.fO[0].xy;
    float S = _86.fO[0].z;
    float best = 1000000000.0;
    for (int i = 0; i < 4; i++)
    {
        if (i >= _86.faces)
        {
            break;
        }
        float d = length(P - _86.fO[i].xy) / _86.fO[i].z;
        if (d < best)
        {
            best = d;
            c = _86.fO[i].xy;
            S = _86.fO[i].z;
        }
    }
    float3 V = fast::normalize(float3(((c - P) / float2(S)) * 0.4199999868869781494140625, 1.0));
    float3 R = reflect(-V, n);
    float3 h = fast::normalize(R + float3(0.0, 0.0, 1.019999980926513671875));
    float3 e = room.sample(roomSmplr, ((h.xy * 0.5) + float2(0.5)), level(lod + (k.y * 0.60000002384185791015625))).xyz * mix(1.0, fast::min(k.x, 2.2000000476837158203125), 0.3499999940395355224609375);
    float3 e2 = room.sample(roomSmplr, ((h.xy * 0.4900000095367431640625) + float2(0.5)), level(4.599999904632568359375)).xyz * (0.3499999940395355224609375 + (0.75 * fast::min(k.x, 2.2000000476837158203125)));
    e = (e * 0.800000011920928955078125) + (e2 * 0.3400000035762786865234375);
    float nv = fast::max(dot(n, V), 0.0);
    float fr = powr(fast::clamp(1.0 - nv, 0.0, 1.0), 5.0);
    float3 F0 = float3(1.0, 0.699999988079071044921875, 0.2700000107288360595703125);
    float3 F = mix(F0, float3(1.0, 0.86000001430511474609375, 0.579999983310699462890625), float3(fr * 0.75));
    float occ = 1.0 - cav;
    float3 o = (e * F) * mix((F0 * F0) * float3(0.4199999868869781494140625, 0.300000011920928955078125, 0.20000000298023223876953125), float3(1.0), float3(occ));
    o += ((F0 * F0) * float3(0.02999999932944774627685546875, 0.02199999988079071044921875, 0.01600000075995922088623046875));
    float y = (k.z + (n.y * 0.04500000178813934326171875)) + (n.x * 0.02999999932944774627685546875);
    float param = (y - _86.sweep) / 0.0419999994337558746337890625;
    float param_1 = (y - _86.sweep) / 0.12999999523162841796875;
    o += (((F * _86.sweepOn) * ((exp(-sq(param)) * 0.800000011920928955078125) + (exp(-sq(param_1)) * 0.20000000298023223876953125))) * occ);
    o += (F * fast::max(k.x - 2.2000000476837158203125, 0.0));
    o += ((float3(1.0, 0.300000011920928955078125, 0.0350000001490116119384765625) * k.y) * ((0.04500000178813934326171875 + ((0.300000011920928955078125 * (1.0 - nv)) * (1.0 - nv))) + (0.14000000059604644775390625 * cav)));
    return o;
}

fragment glowFragment_out glowFragment(glowFragment_in in [[stage_in]], constant Numbers& _86 [[buffer(0)]], texture2d<float> A [[texture(0)]], texture2d<float> B [[texture(1)]], texture2d<float> room [[texture(2)]], sampler ASmplr [[sampler(0)]], sampler BSmplr [[sampler(1)]], sampler roomSmplr [[sampler(2)]])
{
    glowFragment_out out = {};
    float4 a = float4(0.0);
    float4 b = float4(0.0);
    for (int i = 0; i < 4; i++)
    {
        float2 u = in.uv + (((float2(float(i & 1), float(i >> 1)) - float2(0.5)) * _86.px) * 0.5);
        a += (A.sample(ASmplr, u) * 0.25);
        b += (B.sample(BSmplr, u) * 0.25);
    }
    float c = smoothstep(0.1500000059604644775390625, 0.5, a.w);
    if (c <= 0.0)
    {
        out.o = float4(0.0);
        return out;
    }
    float2 param = float2(in.uv.x, 1.0 - in.uv.y) * _86.size;
    float4 param_1 = a;
    float4 param_2 = b;
    float param_3 = 2.0;
    out.o = float4(fast::min(gold(param, param_1, param_2, param_3, _86, room, roomSmplr), float3(4.0)), 1.0) * c;
    return out;
}
"""

    private val glowFragment = MetalStage(
        text = GLOW_FRAGMENT,
        entry = "glowFragment",
        size = 112,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "fO" to MetalNumbers(16, 4, count = 4, stride = 16),
            "faces" to MetalNumbers(80, 1),
            "sweep" to MetalNumbers(84, 1),
            "sweepOn" to MetalNumbers(88, 1),
            "px" to MetalNumbers(96, 2),
        ),
        textures = mapOf("A" to 0, "B" to 1, "room" to 2),
        samplers = mapOf("A" to 0, "B" to 1, "room" to 2),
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
    float4 cheeks[4];
    float4 brow[4];
};

struct pictureVertex_out
{
    float2 uv [[user(locn0)]];
    float3 skin_0 [[user(locn1)]];
    float3 skin_1 [[user(locn2)]];
    float3 skin_2 [[user(locn3)]];
    float3 skin_3 [[user(locn4)]];
    float shade_0 [[user(locn5)]];
    float shade_1 [[user(locn6)]];
    float shade_2 [[user(locn7)]];
    float shade_3 [[user(locn8)]];
    float4 gl_Position [[position]];
};

vertex pictureVertex_out pictureVertex(constant Numbers& _68 [[buffer(0)]], texture2d<float> env [[texture(0)]], sampler envSmplr [[sampler(0)]], uint gl_VertexID [[vertex_id]])
{
    pictureVertex_out out = {};
    spvUnsafeArray<float3, 4> skin = {};
    spvUnsafeArray<float, 4> shade = {};
    float2 p = float2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    out.uv = p;
    out.gl_Position = float4((p * 2.0) - float2(1.0), 0.0, 1.0);
    for (int i = 0; i < 4; i++)
    {
        float3 a = env.sample(envSmplr, _68.cheeks[i].xy, level(2.5)).xyz;
        float3 b = env.sample(envSmplr, _68.cheeks[i].zw, level(2.5)).xyz;
        skin[i] = select(b, a, bool3(dot(a, float3(1.0)) > dot(b, float3(1.0))));
        shade[i] = fast::min(dot(skin[i], float3(1.0)), 1.2999999523162841796875 * dot(env.sample(envSmplr, _68.brow[i].xy, level(1.5)).xyz, float3(1.0)));
    }
    out.skin_0 = skin[0];
    out.skin_1 = skin[1];
    out.skin_2 = skin[2];
    out.skin_3 = skin[3];
    out.shade_0 = shade[0];
    out.shade_1 = shade[1];
    out.shade_2 = shade[2];
    out.shade_3 = shade[3];
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val pictureVertex = MetalStage(
        text = PICTURE_VERTEX,
        entry = "pictureVertex",
        size = 128,
        numbers = mapOf(
            "cheeks" to MetalNumbers(0, 4, count = 4, stride = 16),
            "brow" to MetalNumbers(64, 2, count = 4, stride = 16),
        ),
        textures = mapOf("env" to 0),
        samplers = mapOf("env" to 0),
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
    float4 fO[4];
    int faces;
    float sweep;
    float sweepOn;
    float4 box;
    float4 eyes[8];
    float4 gaze[4];
    float key;
    float2 shutter;
};

struct pictureFragment_out
{
    float4 o [[color(0)]];
};

struct pictureFragment_in
{
    float2 uv [[user(locn0)]];
    float3 skin_0 [[user(locn1), flat]];
    float3 skin_1 [[user(locn2), flat]];
    float3 skin_2 [[user(locn3), flat]];
    float3 skin_3 [[user(locn4), flat]];
    float shade_0 [[user(locn5), flat]];
    float shade_1 [[user(locn6), flat]];
    float shade_2 [[user(locn7), flat]];
    float shade_3 [[user(locn8), flat]];
};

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
float3 gold(thread const float2& P, thread const float4& a, thread const float4& b, thread const float& lod, constant Numbers& _98, texture2d<float> room, sampler roomSmplr)
{
    float iw = 1.0 / fast::max(a.w, 0.001000000047497451305389404296875);
    float2 m = a.xy * iw;
    float cav = fast::clamp(a.z * iw, 0.0, 1.0);
    float3 k = b.xyz * iw;
    float l2 = dot(m, m);
    if (l2 > 0.980000019073486328125)
    {
        m *= sqrt(0.980000019073486328125 / l2);
        l2 = 0.980000019073486328125;
    }
    float3 n = float3(m, sqrt(1.0 - l2));
    float2 c = _98.fO[0].xy;
    float S = _98.fO[0].z;
    float best = 1000000000.0;
    for (int i = 0; i < 4; i++)
    {
        if (i >= _98.faces)
        {
            break;
        }
        float d = length(P - _98.fO[i].xy) / _98.fO[i].z;
        if (d < best)
        {
            best = d;
            c = _98.fO[i].xy;
            S = _98.fO[i].z;
        }
    }
    float3 V = fast::normalize(float3(((c - P) / float2(S)) * 0.4199999868869781494140625, 1.0));
    float3 R = reflect(-V, n);
    float3 h = fast::normalize(R + float3(0.0, 0.0, 1.019999980926513671875));
    float3 e = room.sample(roomSmplr, ((h.xy * 0.5) + float2(0.5)), level(lod + (k.y * 0.60000002384185791015625))).xyz * mix(1.0, fast::min(k.x, 2.2000000476837158203125), 0.3499999940395355224609375);
    float3 e2 = room.sample(roomSmplr, ((h.xy * 0.4900000095367431640625) + float2(0.5)), level(4.599999904632568359375)).xyz * (0.3499999940395355224609375 + (0.75 * fast::min(k.x, 2.2000000476837158203125)));
    e = (e * 0.800000011920928955078125) + (e2 * 0.3400000035762786865234375);
    float nv = fast::max(dot(n, V), 0.0);
    float fr = powr(fast::clamp(1.0 - nv, 0.0, 1.0), 5.0);
    float3 F0 = float3(1.0, 0.699999988079071044921875, 0.2700000107288360595703125);
    float3 F = mix(F0, float3(1.0, 0.86000001430511474609375, 0.579999983310699462890625), float3(fr * 0.75));
    float occ = 1.0 - cav;
    float3 o = (e * F) * mix((F0 * F0) * float3(0.4199999868869781494140625, 0.300000011920928955078125, 0.20000000298023223876953125), float3(1.0), float3(occ));
    o += ((F0 * F0) * float3(0.02999999932944774627685546875, 0.02199999988079071044921875, 0.01600000075995922088623046875));
    float y = (k.z + (n.y * 0.04500000178813934326171875)) + (n.x * 0.02999999932944774627685546875);
    float param = (y - _98.sweep) / 0.0419999994337558746337890625;
    float param_1 = (y - _98.sweep) / 0.12999999523162841796875;
    o += (((F * _98.sweepOn) * ((exp(-sq(param)) * 0.800000011920928955078125) + (exp(-sq(param_1)) * 0.20000000298023223876953125))) * occ);
    o += (F * fast::max(k.x - 2.2000000476837158203125, 0.0));
    o += ((float3(1.0, 0.300000011920928955078125, 0.0350000001490116119384765625) * k.y) * ((0.04500000178813934326171875 + ((0.300000011920928955078125 * (1.0 - nv)) * (1.0 - nv))) + (0.14000000059604644775390625 * cav)));
    return o;
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _98 [[buffer(0)]], texture2d<float> A [[texture(0)]], texture2d<float> B [[texture(1)]], texture2d<float> room [[texture(2)]], texture2d<float> cam [[texture(3)]], texture2d<float> mini [[texture(4)]], texture2d<float> wide [[texture(5)]], sampler ASmplr [[sampler(0)]], sampler BSmplr [[sampler(1)]], sampler roomSmplr [[sampler(2)]], sampler camSmplr [[sampler(3)]], sampler miniSmplr [[sampler(4)]], sampler wideSmplr [[sampler(5)]], float4 gl_FragCoord [[position]])
{
    pictureFragment_out out = {};
    spvUnsafeArray<float3, 4> skin = {};
    spvUnsafeArray<float, 4> shade = {};
    skin[0] = in.skin_0;
    skin[1] = in.skin_1;
    skin[2] = in.skin_2;
    skin[3] = in.skin_3;
    shade[0] = in.shade_0;
    shade[1] = in.shade_1;
    shade[2] = in.shade_2;
    shade[3] = in.shade_3;
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _98.size;
    float4 a = A.sample(ASmplr, in.uv);
    float4 b = B.sample(BSmplr, in.uv);
    float grain = fract(52.98291778564453125 * fract(dot(gl_FragCoord.xy, float2(0.067110560834407806396484375, 0.005837149918079376220703125))));
    if (((_98.shutter.x * _98.shutter.x) + (_98.shutter.y * _98.shutter.y)) > 0.0)
    {
        for (int i = 1; i < 4; i++)
        {
            float2 k = (_98.shutter * (float(i) - grain)) / float2(3.0);
            a += (A.sample(ASmplr, (in.uv + k)) + A.sample(ASmplr, (in.uv - k)));
            b += (B.sample(BSmplr, (in.uv + k)) + B.sample(BSmplr, (in.uv - k)));
            if (i == 3)
            {
                a /= float4(7.0);
                b /= float4(7.0);
            }
        }
    }
    float fw = fwidth(a.w);
    float quick = length(_98.shutter * _98.size) / _98.fO[0].z;
    float2 E = P;
    float glow = 0.0;
    for (int i_1 = 0; i_1 < 8; i_1++)
    {
        if (i_1 >= (_98.faces * 2))
        {
            break;
        }
        float4 e = _98.eyes[i_1];
        float4 g = _98.gaze[i_1 >> 1];
        if (e.w <= 0.0)
        {
            continue;
        }
        float2 q = (P - e.xy) - g.xy;
        float k_1 = fast::max(0.0, 1.0 - (dot(q, q) / (e.z * e.z)));
        k_1 *= k_1;
        E -= ((g.xy + (q * g.z)) * k_1);
        glow += (k_1 * g.w);
    }
    float3 raw = cam.sample(camSmplr, float2(E.x / _98.size.x, 1.0 - (E.y / _98.size.y))).xyz;
    float3 param = raw;
    float3 c = lin(param);
    c *= (1.0 + (glow * exp((-3.0) * dot(c, float3(0.300000011920928955078125, 0.60000002384185791015625, 0.100000001490116119384765625)))));
    float S = _98.fO[0].z;
    float2 bd = fast::min(P - _98.box.xy, _98.box.zw - P) / float2(S);
    float edge = smoothstep(0.0, 0.180000007152557373046875, fast::min(bd.x, bd.y));
    float aa = fast::clamp(fw * 0.89999997615814208984375, 0.0500000007450580596923828125, 0.3400000035762786865234375);
    float cov = smoothstep(0.3499999940395355224609375 - aa, 0.3499999940395355224609375 + aa, a.w);
    cov = mix(cov, smoothstep(0.0199999995529651641845703125, 0.5, a.w), smoothstep(0.0, 0.01200000010430812835693359375, quick));
    float zone = fast::clamp((-a.z) / fast::max(a.w, 0.00999999977648258209228515625), 0.0, 1.0);
    if (zone > 0.0)
    {
        float3 sk = skin[0];
        float best = 1000000000.0;
        float sd = shade[0];
        for (int i_2 = 0; i_2 < 4; i_2++)
        {
            if (i_2 >= _98.faces)
            {
                break;
            }
            float d = length(P - _98.fO[i_2].xy) / _98.fO[i_2].z;
            if (d < best)
            {
                best = d;
                sk = skin[i_2];
                sd = shade[i_2];
                S = _98.fO[i_2].z;
            }
        }
        float ls = dot(sk, float3(1.0));
        float lc = dot(raw, float3(1.0));
        float3 q_1 = (raw / float3(lc + 0.02999999932944774627685546875)) - (sk / float3(ls + 0.02999999932944774627685546875));
        cov *= (1.0 - (smoothstep(0.119999997317790985107421875, 0.4199999868869781494140625, zone) * smoothstep(0.2800000011920928955078125, 0.560000002384185791015625, ((length(q_1) * 3.400000095367431640625) * smoothstep(0.3400000035762786865234375, 0.699999988079071044921875, lc)) + ((fast::max(0.0, 0.7200000286102294921875 - (lc / sd)) * 1.2999999523162841796875) * smoothstep(0.100000001490116119384765625, 0.3400000035762786865234375, sd)))));
    }
    float4 g_1 = mini.sample(miniSmplr, in.uv);
    float4 gw = wide.sample(wideSmplr, in.uv);
    float sh = mini.sample(miniSmplr, (in.uv + float2(0.0, (0.0280000008642673492431640625 * S) / _98.size.y))).w;
    float shw = wide.sample(wideSmplr, (in.uv + float2(0.0, (0.0500000007450580596923828125 * S) / _98.size.y))).w;
    c *= (1.0 - ((edge * ((0.5 * sh) + (0.300000011920928955078125 * shw))) / (1.0 + (0.60000002384185791015625 * glow))));
    float lit = dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
    float3 al = c / float3(_98.key + (lit * 0.60000002384185791015625));
    c += ((((al * edge) * gw.xyz) * float3(1.0, 0.86000001430511474609375, 0.550000011920928955078125)) * 0.60000002384185791015625);
    if (cov > 0.0)
    {
        float2 param_1 = P;
        float4 param_2 = a;
        float4 param_3 = b;
        float param_4 = 0.89999997615814208984375 + fast::min(quick * 40.0, 2.0);
        float3 m = gold(param_1, param_2, param_3, param_4, _98, room, roomSmplr);
        float3 x = fast::max(m - float3(0.7200000286102294921875), float3(0.0));
        c = mix(c, fast::min(m, float3(0.7200000286102294921875)) + ((float3(1.0) - exp((-x) / float3(0.4199999868869781494140625))) * 0.2800000011920928955078125), float3(cov));
    }
    c += (((((g_1.xyz * 0.0199999995529651641845703125) + (gw.xyz * 0.02999999932944774627685546875)) * edge) * smoothstep(0.100000001490116119384765625, 0.699999988079071044921875, gw.x)) * (1.0 - (0.699999988079071044921875 * cov)));
    out.o = float4(sqrt(fast::max(c, float3(0.0))), 1.0);
    return out;
}
"""

    private val pictureFragment = MetalStage(
        text = PICTURE_FRAGMENT,
        entry = "pictureFragment",
        size = 320,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "fO" to MetalNumbers(16, 4, count = 4, stride = 16),
            "faces" to MetalNumbers(80, 1),
            "sweep" to MetalNumbers(84, 1),
            "sweepOn" to MetalNumbers(88, 1),
            "box" to MetalNumbers(96, 4),
            "eyes" to MetalNumbers(112, 4, count = 8, stride = 16),
            "gaze" to MetalNumbers(240, 4, count = 4, stride = 16),
            "key" to MetalNumbers(304, 1),
            "shutter" to MetalNumbers(312, 2),
        ),
        textures = mapOf("A" to 0, "B" to 1, "room" to 2, "cam" to 3, "mini" to 4, "wide" to 5),
        samplers = mapOf("A" to 0, "B" to 1, "room" to 2, "cam" to 3, "mini" to 4, "wide" to 5),
    )

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0x24953ddc4bb63863uL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x0d38246066ea0e42uL),
        "shape" to MetalProgram(tileVertex, shapeFragment, 0x37e6e47e3084e7a2uL),
        "capture" to MetalProgram(tileVertex, captureFragment, 0xd4c32ecc72316b1fuL),
        "blur" to MetalProgram(fullVertex, blurFragment, 0xd2f1f4fc0d53ec32uL),
        "film" to MetalProgram(fullVertex, filmFragment, 0x03098aa4ec09002duL),
        "bump" to MetalProgram(fullVertex, bumpFragment, 0x47e8d356fb2caec5uL),
        "mirror" to MetalProgram(mirrorVertex, mirrorFragment, 0x9014ff480cda676euL),
        "metal" to MetalProgram(metalVertex, metalFragment, 0xc855c6259c7fda1cuL),
        "drop" to MetalProgram(dropVertex, dropFragment, 0x31c1b46f3921a35duL),
        "glow" to MetalProgram(fullVertex, glowFragment, 0x911a102b4f4660f9uL),
        "picture" to MetalProgram(pictureVertex, pictureFragment, 0xbf3313aabbc8029fuL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0x24953ddc4bb63863uL),
        "room" to MetalProgram(fullVertex, roomFragment, 0x0d38246066ea0e42uL),
        "shape" to MetalProgram(tileVertex, shapeFragment, 0x37e6e47e3084e7a2uL),
        "capture" to MetalProgram(tileVertex, captureFragment, 0xd4c32ecc72316b1fuL),
        "blur" to MetalProgram(fullVertex, blurFragment, 0xd2f1f4fc0d53ec32uL),
        "film" to MetalProgram(fullVertex, filmFragment, 0x03098aa4ec09002duL),
        "bump" to MetalProgram(fullVertex, bumpFragment, 0x47e8d356fb2caec5uL),
        "mirror" to MetalProgram(mirrorVertex, mirrorFragment, 0x9014ff480cda676euL),
        "metal" to MetalProgram(metalVertex, metalFragment, 0xc855c6259c7fda1cuL),
        "drop" to MetalProgram(dropVertex, dropFragment, 0x31c1b46f3921a35duL),
        "glow" to MetalProgram(fullVertex, glowFragment, 0x911a102b4f4660f9uL),
        "picture" to MetalProgram(pictureVertex, pictureFragment, 0xbf3313aabbc8029fuL),
    )
}
