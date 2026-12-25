package n7.bondcast.faces

/**
 * [HoleShaders] на языке Metal. Собирает feature/faces/metal.py, руками не править.
 */
internal object HoleMetalShaders {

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

    private const val STREET_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 px;
};

struct streetFragment_out
{
    float4 A [[color(0)]];
    float4 B [[color(1)]];
};

struct streetFragment_in
{
    float2 uv [[user(locn0)]];
};

fragment streetFragment_out streetFragment(streetFragment_in in [[stage_in]], constant Numbers& _52 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> geo [[texture(1)]], sampler camSmplr [[sampler(0)]], sampler geoSmplr [[sampler(1)]])
{
    streetFragment_out out = {};
    float3 s = float3(0.0);
    for (int y = 0; y < 4; y++)
    {
        for (int x = 0; x < 4; x++)
        {
            s += cam.sample(camSmplr, (in.uv + (((float2(float(x), float(y)) - float2(1.5)) * _52.px) * 0.25))).xyz;
        }
    }
    s /= float3(16.0);
    float k = 1.0 - smoothstep(0.0199999995529651641845703125, 0.5, geo.sample(geoSmplr, in.uv).w);
    float l = dot(s, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
    out.A = float4(s, (l * l) * k);
    out.B = float4(s * k, k);
    return out;
}
"""

    private val streetFragment = MetalStage(
        text = STREET_FRAGMENT,
        entry = "streetFragment",
        size = 16,
        numbers = mapOf(
            "px" to MetalNumbers(0, 2),
        ),
        textures = mapOf("cam" to 0, "geo" to 1),
        samplers = mapOf("cam" to 0, "geo" to 1),
        outputs = 2,
    )

    private const val LAMP_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    char _m1_pad[8];
    packed_float3 lamp;
    float S;
    float dark;
};

struct lampFragment_out
{
    float4 o [[color(0)]];
};

struct lampFragment_in
{
    float2 uv [[user(locn0)]];
};

fragment lampFragment_out lampFragment(lampFragment_in in [[stage_in]], constant Numbers& _70 [[buffer(0)]], texture2d<float> geo [[texture(0)]], sampler geoSmplr [[sampler(0)]], float4 gl_FragCoord [[position]])
{
    lampFragment_out out = {};
    float4 g = geo.sample(geoSmplr, in.uv);
    float ok = smoothstep(-0.560000002384185791015625, -0.1599999964237213134765625, g.z) * smoothstep(0.0, 0.89999997615814208984375, g.w);
    g.z = fast::max(g.z, -0.3499999940395355224609375);
    if ((g.w < 0.00999999977648258209228515625) || (ok <= 0.0))
    {
        out.o = float4(0.0);
        return out;
    }
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _70.size;
    float3 n = float3(g.xy, sqrt(fast::max(0.0, 1.0 - dot(g.xy, g.xy))));
    float3 d = float3(float2(_70.lamp[0], _70.lamp[1]) - P, _70.lamp[2u] - (g.z * _70.S));
    float l = length(d);
    d /= float3(l);
    float dif = fast::max(dot(n, d) + 0.100000001490116119384765625, 0.0) / 1.10000002384185791015625;
    float open = 1.0;
    float step0 = fract(52.98291778564453125 * fract(dot(gl_FragCoord.xy, float2(0.067110560834407806396484375, 0.005837149918079376220703125))));
    for (int i = 0; i < 10; i++)
    {
        if (i >= 10)
        {
            break;
        }
        float s = (((float(i) + 0.3499999940395355224609375) + (step0 * 0.800000011920928955078125)) * 0.034000001847743988037109375) * _70.S;
        float3 q = float3(P, g.z * _70.S) + (d * s);
        float4 h = geo.sample(geoSmplr, float2(q.x / _70.size.x, 1.0 - (q.y / _70.size.y)));
        float over = ((h.z * _70.S) - q.z) - (0.01200000010430812835693359375 * _70.S);
        open = fast::min(open, 1.0 - (((smoothstep(0.0, 0.0350000001490116119384765625 * _70.S, over) * smoothstep(1.5499999523162841796875, 1.9500000476837158203125, h.w)) * smoothstep(1.2999999523162841796875, 1.7999999523162841796875, g.w)) * _70.dark));
    }
    float fall = 1.0 / (1.0 + ((l * l) / ((_70.S * _70.S) * 0.699999988079071044921875)));
    float rim = powr(1.0 - n.z, 2.0) * fast::max(dot(fast::normalize(n.xy + float2(9.9999997473787516355514526367188e-05)), fast::normalize(d.xy)), 0.0);
    out.o = float4((float2(dif * open, rim) * fall) * ok, ok, 1.0);
    return out;
}
"""

    private val lampFragment = MetalStage(
        text = LAMP_FRAGMENT,
        entry = "lampFragment",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "lamp" to MetalNumbers(16, 3),
            "S" to MetalNumbers(28, 1),
            "dark" to MetalNumbers(32, 1),
        ),
        textures = mapOf("geo" to 0),
        samplers = mapOf("geo" to 0),
    )

    private const val HOLE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float time;
    float fire;
    float bmax;
    float4 pose;
};

struct holeFragment_out
{
    float4 o [[color(0)]];
};

struct holeFragment_in
{
    float2 uv [[user(locn0)]];
};

static inline __attribute__((always_inline))
float ray(thread const float& b, thread const float& a, constant Numbers& _39, texture2d<float> rays, sampler raysSmplr)
{
    float d = b - 5.19600009918212890625;
    float _33;
    if (d > 0.0)
    {
        _33 = _39.bmax - 5.19600009918212890625;
    }
    else
    {
        _33 = 5.19600009918212890625;
    }
    float x = 0.5 + ((0.5 * sign(d)) * sqrt(abs(d) / _33));
    return rays.sample(raysSmplr, float2(a / 9.4247798919677734375, x), level(0.0)).x;
}

static inline __attribute__((always_inline))
float3 heat(thread float& t)
{
    t = fast::max(t, 0.0);
    return float3(1.0, 0.12999999523162841796875 + (0.62000000476837158203125 * smoothstep(0.3499999940395355224609375, 1.4500000476837158203125, t)), 0.014999999664723873138427734375 + (0.62000000476837158203125 * smoothstep(0.800000011920928955078125, 1.89999997615814208984375, t)));
}

fragment holeFragment_out holeFragment(holeFragment_in in [[stage_in]], constant Numbers& _39 [[buffer(0)]], texture2d<float> rays [[texture(0)]], texture2d<float> noiseT [[texture(1)]], sampler raysSmplr [[sampler(0)]], sampler noiseTSmplr [[sampler(1)]])
{
    holeFragment_out out = {};
    float2 p = ((in.uv * 2.0) - float2(1.0)) * 16.0;
    p = float2((p.x * _39.pose.x) + (p.y * _39.pose.y), (p.y * _39.pose.x) - (p.x * _39.pose.y));
    float b = length(p) + 9.9999997473787516355514526367188e-05;
    float2 e = p / float2(b);
    float ce = _39.pose.z;
    float se = _39.pose.w;
    float T = 1.0;
    float3 c = float3(0.0);
    float a1 = precise::atan2(se, (-e.y) * ce);
    float _289;
    for (int k = 0; k < 2; k++)
    {
        float a = a1 + (float(k) * 3.1415927410125732421875);
        float param = b;
        float param_1 = a;
        float u = ray(param, param_1, _39, rays, raysSmplr);
        float r = 1.0 / fast::max(u, 0.00999999977648258209228515625);
        float body = smoothstep(3.099999904632568359375, 5.400000095367431640625, r) * (1.0 - smoothstep(8.3999996185302734375, 13.5, r));
        if ((u > 0.0199999995529651641845703125) && (body > 0.0))
        {
            float3 X = float3(e * sin(a), cos(a));
            float az = precise::atan2(dot(X, float3(0.0, se, -ce)), X.x) * 0.15915493667125701904296875;
            float w = (7.19999980926513671875 * powr(r, -1.5)) * 2.2000000476837158203125;
            float f1 = fract(_39.time * 0.550000011920928955078125);
            float f2 = fract((_39.time * 0.550000011920928955078125) + 0.5);
            float m = abs((f1 * 2.0) - 1.0);
            float dens = 0.0;
            float fine = 0.0;
            for (int j = 0; j < 2; j++)
            {
                float f = (j == 0) ? f1 : f2;
                float s = ((az - (((w * (f - 0.5)) / 0.550000011920928955078125) * 0.4199999868869781494140625)) - (_39.time * 0.1599999964237213134765625)) + (float(j) * 0.37000000476837158203125);
                if (j == 0)
                {
                    _289 = 1.0 - m;
                }
                else
                {
                    _289 = m;
                }
                float q = _289;
                float4 n1 = noiseT.sample(noiseTSmplr, float2(s, (r * 0.085000000894069671630859375) + (float(j) * 0.4099999964237213134765625)), level(0.0));
                float4 n2 = noiseT.sample(noiseTSmplr, float2(s * 3.0, (r * 0.300000011920928955078125) + 0.300000011920928955078125), level(0.0));
                dens += (q * ((n1.x * 0.62000000476837158203125) + (n2.y * 0.37999999523162841796875)));
                fine += (q * n2.z);
            }
            float g = sqrt(fast::max(1.0 - (3.0 / r), 0.0500000007450580596923828125)) / (1.0 - ((dot(float2(1.0, 0.0), float2(cross(float3(0.0, ce, se), X).z, 0.0)) * 0.920000016689300537109375) * powr(r, -0.5)));
            float streak = smoothstep(0.2199999988079071044921875, 0.86000001430511474609375, dens);
            float al = (body * fast::clamp(0.449999988079071044921875 + (0.89999997615814208984375 * streak), 0.0, 1.0)) * ((k == 0) ? 0.959999978542327880859375 : 0.89999997615814208984375);
            float hot = (g * powr(7.0 / r, 0.800000011920928955078125)) * (0.75 + (0.550000011920928955078125 * fine));
            float param_2 = hot;
            float3 _402 = heat(param_2);
            float3 em = (((_402 * powr(g, 3.099999904632568359375)) * powr(7.0 / r, 1.89999997615814208984375)) * ((0.2199999988079071044921875 + ((2.400000095367431640625 * streak) * streak)) + ((0.89999997615814208984375 * fine) * streak))) * 3.599999904632568359375;
            if (k == 1)
            {
                al *= smoothstep(0.039999999105930328369140625, 0.300000011920928955078125, abs(b - 5.19600009918212890625));
            }
            c += ((em * T) * al);
            T *= (1.0 - al);
        }
    }
    T *= smoothstep(5.136000156402587890625, 5.296000003814697265625, b);
    float ring = exp((-abs((b - 5.19600009918212890625) - 0.0500000007450580596923828125)) * ((b > 5.19600009918212890625) ? 8.0 : 20.0));
    c += ((((float3(1.0, 0.62000000476837158203125, 0.300000011920928955078125) * ring) * 0.550000011920928955078125) * (1.0 - ((0.449999988079071044921875 * e.x) * (-1.0)))) * (T + 0.1500000059604644775390625));
    float edge = 1.0 - smoothstep(13.3999996185302734375, 15.69999980926513671875, length((in.uv * 2.0) - float2(1.0)) * 16.0);
    out.o = float4((c * _39.fire) * edge, (1.0 - mix(step(5.19600009918212890625, b), T, _39.fire)) * edge);
    return out;
}
"""

    private val holeFragment = MetalStage(
        text = HOLE_FRAGMENT,
        entry = "holeFragment",
        size = 32,
        numbers = mapOf(
            "time" to MetalNumbers(0, 1),
            "fire" to MetalNumbers(4, 1),
            "bmax" to MetalNumbers(8, 1),
            "pose" to MetalNumbers(16, 4),
        ),
        textures = mapOf("rays" to 0, "noiseT" to 1),
        samplers = mapOf("rays" to 0, "noiseT" to 1),
    )

    private const val PICTURE_FRAGMENT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float4 mO;
    float4 mA;
    float4 mJ;
    float4 mK;
    float4 bl[2];
    float4 puff;
    float4 eye[2];
    float4 hC;
    float4 hS;
    float4 tA;
    float4 tB;
    float4 wave;
    float4 lip;
    float4 ball;
    float2 O2;
    float4 look;
    float amount;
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
float2 toUv(thread const float2& p, constant Numbers& _92)
{
    return float2(p.x / _92.size.x, 1.0 - (p.y / _92.size.y));
}

static inline __attribute__((always_inline))
float2 jawShift(thread const float& x, thread const float& y, thread const float& w, thread const float& R, thread const float& chin)
{
    float h = y + 0.10999999940395355224609375;
    float W = w + (((R - w) * y) / h);
    float dW = ((R - w) * 0.10999999940395355224609375) / (h * h);
    float g = x / W;
    float e = fast::max(0.0, 1.0 - (g * g));
    float t = fast::clamp((y - chin) / 0.36000001430511474609375, 0.0, 1.0);
    float p = ((e * e) * 1.12000000476837158203125) / (e + 0.119999997317790985107421875);
    float dp = (((((((1.12000000476837158203125 * e) * (e + 0.23999999463558197021484375)) / ((e + 0.119999997317790985107421875) * (e + 0.119999997317790985107421875))) * 2.0) * g) * g) * dW) / W;
    float f = 1.0 - ((t * t) * (3.0 - (2.0 * t)));
    float df = (((-6.0) * t) * (1.0 - t)) / 0.36000001430511474609375;
    return float2(p * f, (dp * f) + (p * df));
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
float2 warp(thread float2& P, constant Numbers& _92)
{
    float2 O = _92.mO.xy;
    float S = _92.mO.z;
    float2 ex = _92.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 d = (P - O) / float2(S);
    bool _342 = dot(d, d) < 1.0;
    bool _355;
    if (_342)
    {
        _355 = (abs(_92.mJ.x) + abs(_92.mJ.y)) > 0.0005000000237487256526947021484375;
    }
    else
    {
        _355 = _342;
    }
    if (_355)
    {
        float2 q = float2(dot(d, ex), dot(d, ey));
        bool right = q.x >= 0.0;
        float x = abs(q.x);
        float _377;
        if (right)
        {
            _377 = _92.mA.w;
        }
        else
        {
            _377 = _92.mA.z;
        }
        float w = _377;
        float _389;
        if (right)
        {
            _389 = _92.mJ.w;
        }
        else
        {
            _389 = _92.mJ.z;
        }
        float corner = _389;
        float _400;
        if (right)
        {
            _400 = _92.mK.y;
        }
        else
        {
            _400 = _92.mK.x;
        }
        float R = _400;
        float t = fast::min(x / w, 1.0);
        float seam = mix(_92.mO.w, corner, t * t);
        float y0 = q.y - seam;
        bool low = y0 > 0.0;
        y0 = abs(y0);
        float y = y0;
        float a = 0.0;
        float b = y0 + fast::max(-fast::min(_92.mJ.x, _92.mJ.y), 0.0);
        float2 _458;
        for (int n = 0; n < 7; n++)
        {
            if (low)
            {
                float param = x;
                float param_1 = y;
                float param_2 = w;
                float param_3 = R;
                float param_4 = _92.mK.z;
                _458 = jawShift(param, param_1, param_2, param_3, param_4) * _92.mJ.x;
            }
            else
            {
                float param_5 = x;
                float param_6 = y;
                float param_7 = w;
                float param_8 = 1.0;
                float param_9 = 0.0199999995529651641845703125;
                float param_10 = 0.1500000059604644775390625;
                _458 = lipShift(param_5, param_6, param_7, param_8, param_9, param_10) * _92.mJ.y;
            }
            float2 m = _458;
            float e = (y + m.x) - y0;
            if (e > 0.0)
            {
                b = y;
            }
            else
            {
                a = y;
            }
            y -= (e / fast::max(1.0 + m.y, 0.20000000298023223876953125));
            if ((y < a) || (y > b))
            {
                y = 0.5 * (a + b);
            }
        }
        float _533;
        if (low)
        {
            _533 = seam + y;
        }
        else
        {
            _533 = seam - y;
        }
        q.y = _533;
        P = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    for (int n_1 = 0; n_1 < 2; n_1++)
    {
        if (abs(_92.bl[n_1].w) > 0.001000000047497451305389404296875)
        {
            float2 e_1 = P - _92.bl[n_1].xy;
            float g = exp((-dot(e_1, e_1)) / (_92.bl[n_1].z * _92.bl[n_1].z));
            P = _92.bl[n_1].xy + (e_1 * (1.0 - (_92.bl[n_1].w * g)));
        }
        if (_92.puff.y > 0.001000000047497451305389404296875)
        {
            float2 e_2 = P - _92.eye[n_1].xy;
            float r = _92.eye[n_1].z * 3.400000095367431640625;
            float g_1 = exp((-dot(e_2, e_2)) / (r * r));
            P = _92.eye[n_1].xy + (e_2 * (1.0 - (_92.puff.y * g_1)));
        }
    }
    return P;
}

static inline __attribute__((always_inline))
float3 behindHead(thread const float2& u, texture2d<float> plate, sampler plateSmplr)
{
    float4 p1 = plate.sample(plateSmplr, u, level(2.0));
    float4 p2 = plate.sample(plateSmplr, u, level(4.0));
    float4 p3 = plate.sample(plateSmplr, u, level(6.19999980926513671875));
    return p1.xyz + ((p2.xyz + ((p3.xyz * (1.0 - p2.w)) / float3(fast::max(p3.w, 0.0199999995529651641845703125)))) * (1.0 - p1.w));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float2 bend(thread const float2& q, thread const float& E, constant Numbers& _92)
{
    float r2 = dot(q, q) + 1.0;
    float an = _92.hS.x * exp((-sqrt(r2)) / (E * 1.14999997615814208984375));
    float ca = cos(an);
    float sa = sin(an);
    return float2((q.x * ca) - (q.y * sa), (q.x * sa) + (q.y * ca)) * (1.0 - (((E * E) / (r2 + ((E * E) * 0.0199999995529651641845703125))) * exp((-r2) / ((E * E) * 6.0))));
}

static inline __attribute__((always_inline))
float2 mir(thread float2& u)
{
    u = abs(u);
    return fast::clamp(float2(1.0) - abs(float2(1.0) - u), float2(0.001000000047497451305389404296875), float2(0.999000012874603271484375));
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float2 teeth(thread const float& x, thread const float& first, thread const float& next)
{
    float s = abs(x);
    float _703;
    if (s < first)
    {
        _703 = s / first;
    }
    else
    {
        _703 = 1.0 + ((s - first) / next);
    }
    float k = _703;
    float f = (fract(k) * 2.0) - 1.0;
    if (k < 1.0)
    {
        f = (k * 2.0) - 1.0;
    }
    float a = abs(f);
    return float2((1.0 - (0.4199999868869781494140625 * smoothstep(0.7200000286102294921875, 1.0, a))) * (1.0 - ((0.20000000298023223876953125 * a) * a)), ((a * a) * a) * a);
}

static inline __attribute__((always_inline))
float3 inside(thread const float2& P, thread const float& deep, thread const float3& night, thread const float& lamp, constant Numbers& _92, texture2d<float> env, sampler envSmplr, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float S = _92.mO.z;
    float2 ex = _92.mA.xy;
    float2 d = (P - _92.mO.xy) / float2(S);
    float x = dot(d, ex);
    float y = dot(d, float2(-ex.y, ex.x));
    bool right = x >= 0.0;
    float _788;
    if (right)
    {
        _788 = _92.mA.w;
    }
    else
    {
        _788 = _92.mA.z;
    }
    float w = _788;
    float t = fast::min(abs(x) / w, 1.0);
    float arch = 1.0 - (t * t);
    float _811;
    if (right)
    {
        _811 = _92.mJ.w;
    }
    else
    {
        _811 = _92.mJ.z;
    }
    y -= mix(_92.mO.w, _811, t * t);
    float top = -((_92.mJ.y * arch) + (_92.mK.w * arch));
    float low = (_92.mJ.x * arch) + (_92.mK.w * arch);
    float open = fast::max(low - top, 0.0040000001899898052215576171875);
    float up = low - y;
    float s = 0.1500000059604644775390625 * asin(fast::min((abs(x) * fast::clamp(0.14000000059604644775390625 / w, 1.0, 1.35000002384185791015625)) / 0.1500000059604644775390625, 0.980000019073486328125));
    float _872;
    if (right)
    {
        _872 = s;
    }
    else
    {
        _872 = -s;
    }
    s = _872;
    float3 fire = float3(1.0, 0.36000001430511474609375, 0.0900000035762786865234375);
    float2 param = _92.lip.xy;
    float3 param_1 = env.sample(envSmplr, toUv(param, _92), level(4.5)).xyz;
    float3 E = (lin(param_1) * night) * 2.2000000476837158203125;
    float room = smoothstep(0.0, 0.0500000007450580596923828125, open);
    float3 c = (E * float3(0.054999999701976776123046875, 0.01200000010430812835693359375, 0.0089999996125698089599609375)) * mix(1.0, 0.100000001490116119384765625, smoothstep(0.0500000007450580596923828125, 0.64999997615814208984375, deep));
    float2 te = float2(x / w, (y - mix(top, low, 0.62000000476837158203125)) / fast::max(open * 0.62000000476837158203125, 0.0199999995529651641845703125));
    float ti = exp((-dot(te, te)) * 2.099999904632568359375) * (0.449999988079071044921875 + (1.10000002384185791015625 * noiseT.sample(noiseTSmplr, ((te * 0.1599999964237213134765625) + float2(_92.puff.w * 0.0900000035762786865234375)), level(2.0)).x));
    c += (float3(0.4000000059604644775390625 * ti, (0.085000000894069671630859375 * ti) * ti, ((0.017999999225139617919921875 * ti) * ti) * ti) * (_92.look.y * (1.0 - (0.449999988079071044921875 * smoothstep(0.100000001490116119384765625, 0.699999988079071044921875, deep)))));
    float high = fast::min(0.0599999986588954925537109375, open * 0.550000011920928955078125) * (1.0 - ((t * t) * 1.35000002384185791015625));
    float h = up / fast::max(high, 0.0040000001899898052215576171875);
    float px = 1.5 / S;
    float on = smoothstep((-px) * 2.0, px * 2.0, high - up);
    if (on > 0.0)
    {
        float n = noiseT.sample(noiseTSmplr, (float2(s, up) * 7.0), level(1.0)).x;
        float groove = exp(((-s) * s) / 4.8999998398358002305030822753906e-05) * (1.0 - (h * 0.4000000059604644775390625));
        float side = 1.0 - (0.75 * smoothstep(0.449999988079071044921875, 0.949999988079071044921875, t));
        float lit = ((((0.20000000298023223876953125 + (0.800000011920928955078125 * powr(1.0 - fast::clamp(h, 0.0, 1.0), 0.800000011920928955078125))) * side) * (1.0 - (0.449999988079071044921875 * groove))) * (0.819999992847442626953125 + (0.36000001430511474609375 * n))) * smoothstep(-0.0040000001899898052215576171875, 0.01600000075995922088623046875, up);
        float2 g = float2(s + 0.02999999932944774627685546875, up - (high * 0.4199999868869781494140625)) / float2(0.026000000536441802978515625, 0.0074999998323619365692138671875);
        float2 g2 = float2(s - 0.026000000536441802978515625, up - (high * 0.36000001430511474609375)) / float2(0.017999999225139617919921875, 0.006000000052154064178466796875);
        float3 k = ((E * float3(0.37999999523162841796875, 0.07999999821186065673828125, 0.0599999986588954925537109375)) * lit) + ((((E * 0.1599999964237213134765625) * smoothstep(0.070000000298023223876953125, 0.12999999523162841796875, open)) * (exp(-dot(g, g)) + (0.60000002384185791015625 * exp(-dot(g2, g2))))) * (0.5 + n));
        k += (((fire * float3(0.800000011920928955078125, 0.5, 0.5)) * (((_92.look.y * 0.3400000035762786865234375) * (0.25 + (0.75 * fast::clamp(h, 0.0, 1.0)))) + ((lamp * 0.300000011920928955078125) * side))) * (0.699999988079071044921875 + (0.60000002384185791015625 * n)));
        c = mix(c, k, float3(on));
    }
    float3 bone = float3(0.800000011920928955078125, 0.699999988079071044921875, 0.550000011920928955078125);
    float param_2 = s;
    float param_3 = 0.02649999968707561492919921875;
    float param_4 = 0.0274999998509883880615234375;
    float2 b = teeth(param_2, param_3, param_4);
    float line = (((0.010999999940395355224609375 - (b.y * 0.0030000000260770320892333984375)) * (1.0 - ((t * t) * 1.10000002384185791015625))) * smoothstep(0.07500000298023223876953125, 0.12999999523162841796875, open)) * smoothstep(0.07999999821186065673828125, 0.119999997317790985107421875, (_92.mA.z + _92.mA.w) * 0.5);
    on = smoothstep(-px, px, line - up);
    c = mix(c, (bone * b.x) * ((((E * 0.17000000178813934326171875) * (1.0 - ((0.699999988079071044921875 * t) * t))) * smoothstep(-0.0040000001899898052215576171875, 0.01200000010430812835693359375, up)) + (fire * ((_92.look.y * 0.100000001490116119384765625) + (lamp * 0.2800000011920928955078125)))), float3(on * step(0.00200000009499490261077880859375, line)));
    float param_5 = s;
    float param_6 = 0.0439999997615814208984375;
    float param_7 = 0.036499999463558197021484375;
    b = teeth(param_5, param_6, param_7);
    bool _1262 = abs(s) > 0.0439999997615814208984375;
    bool _1269;
    if (_1262)
    {
        _1269 = abs(s) < 0.080499999225139617919921875;
    }
    else
    {
        _1269 = _1262;
    }
    line = ((fast::min(0.01400000043213367462158203125, top + (open * 0.36000001430511474609375)) - ((0.02999999932944774627685546875 * t) * t)) - (b.y * 0.0035000001080334186553955078125)) - (_1269 ? 0.0030000000260770320892333984375 : 0.0);
    on = smoothstep(-px, px, line - y);
    float under = y - top;
    float3 k_1 = (bone * b.x) * (((E * (0.070000000298023223876953125 + (0.3300000131130218505859375 * smoothstep(0.0, 0.02999999932944774627685546875, under)))) * (1.0 - ((0.87999999523162841796875 * t) * t))) + (fire * ((_92.look.y * 0.119999997317790985107421875) + (lamp * 0.550000011920928955078125))));
    float gum = smoothstep(0.0419999994337558746337890625, 0.0500000007450580596923828125, line - y);
    k_1 = mix(k_1, (E * float3(0.300000011920928955078125, 0.100000001490116119384765625, 0.0900000035762786865234375)) * 0.3499999940395355224609375, float3(gum));
    return mix(c, k_1, float3(on * smoothstep(0.0, 0.0199999995529651641845703125, open)));
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _92 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> plate [[texture(2)]], texture2d<float> geo [[texture(3)]], texture2d<float> light [[texture(4)]], texture2d<float> mask [[texture(5)]], texture2d<float> hole [[texture(6)]], texture2d<float> noiseT [[texture(7)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler plateSmplr [[sampler(2)]], sampler geoSmplr [[sampler(3)]], sampler lightSmplr [[sampler(4)]], sampler maskSmplr [[sampler(5)]], sampler holeSmplr [[sampler(6)]], sampler noiseTSmplr [[sampler(7)]])
{
    pictureFragment_out out = {};
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _92.size;
    float mn = fast::min(_92.size.x, _92.size.y);
    float2 bd = fast::min(P, _92.size - P) / float2(mn);
    float2 be = float2(1.0) - exp((-bd) / float2(0.054999999701976776123046875));
    float edge = be.x * be.y;
    float2 sh = float2(0.0);
    float crest = 0.0;
    float slope = 0.0;
    if (_92.wave.w > 0.00999999977648258209228515625)
    {
        float2 d = P - _92.wave.xy;
        float r = length(d) + 0.00999999977648258209228515625;
        float wd = (mn * 0.085000000894069671630859375) * (0.449999988079071044921875 + (0.550000011920928955078125 * smoothstep(0.0, mn * 0.60000002384185791015625, _92.wave.z)));
        float x = (r - _92.wave.z) / wd;
        crest = exp((-x) * x);
        slope = ((-2.0) * x) * crest;
        sh = (((d / float2(r)) * slope) * _92.wave.w) * edge;
    }
    float2 P1 = P - sh;
    float2 param = P1;
    float2 u1 = toUv(param, _92);
    float4 g = geo.sample(geoSmplr, u1);
    float4 L = light.sample(lightSmplr, u1);
    float2 m = mask.sample(maskSmplr, u1).xy;
    if (g.w > 0.00999999977648258209228515625)
    {
        float2 lp = float2(1.2999999523162841796875) / float2(int2(light.get_width(), light.get_height()));
        L = (((light.sample(lightSmplr, (u1 + (lp * float2(0.5, 1.0)))) + light.sample(lightSmplr, (u1 + (lp * float2(-1.0, 0.5))))) + light.sample(lightSmplr, (u1 + (lp * float2(-0.5, -1.0))))) + light.sample(lightSmplr, (u1 + (lp * float2(1.0, -0.5))))) * 0.25;
    }
    float face = smoothstep(1.4500000476837158203125, 1.89999997615814208984375, g.w);
    float hair = smoothstep(0.0, 0.60000002384185791015625, g.w);
    float S = _92.mO.z;
    float2 param_1 = P1;
    float2 _1595 = warp(param_1, _92);
    float2 Q = _1595;
    float2 q = P1 - _92.hC.xy;
    float r2 = dot(q, q) + 1.0;
    float E = _92.hC.w;
    bool rim0 = (hair > 0.0) && (face < 1.0);
    float lit = 1.0;
    float keep = 0.0;
    float3 c0 = float3(0.0);
    if (rim0)
    {
        float2 param_2 = Q;
        c0 = cam.sample(camSmplr, toUv(param_2, _92)).xyz;
        float2 param_3 = u1;
        float3 f = behindHead(param_3, plate, plateSmplr);
        float4 b1 = plate.sample(plateSmplr, u1, level(4.0)) + (plate.sample(plateSmplr, u1, level(6.0)) * 0.300000011920928955078125);
        float w1 = fast::max(b1.w, 0.0040000001899898052215576171875);
        float3 param_4 = b1.xyz;
        float m1 = lum(param_4) / w1;
        float v1 = ((env.sample(envSmplr, u1, level(4.0)).w + (env.sample(envSmplr, u1, level(6.0)).w * 0.300000011920928955078125)) / w1) - (m1 * m1);
        float3 param_5 = c0;
        float3 param_6 = f;
        float T = 0.039999999105930328369140625 + (0.2800000011920928955078125 * fast::max(lum(param_5), lum(param_6)));
        float d_1 = length(c0 - f);
        float in0 = smoothstep(1.0, 1.60000002384185791015625, g.w);
        float motley = smoothstep(0.0040000001899898052215576171875, 0.01400000043213367462158203125, v1);
        lit = mix(fast::max(in0, smoothstep(0.5 * T, 1.2999999523162841796875 * T, d_1)), smoothstep(0.20000000298023223876953125, 1.5, g.w), motley);
        keep = (hair * fast::max(in0, smoothstep(0.25 * T, 0.800000011920928955078125 * T, d_1))) * (1.0 - motley);
        hair = mix(keep, hair * smoothstep(0.20000000298023223876953125, 1.2000000476837158203125, g.w), motley);
        lit = mix(lit, in0, smoothstep(0.89999997615814208984375, 1.2999999523162841796875, length(P1 - _92.mO.xy) / S));
    }
    float2 bp = float2(abs(P1.x - _92.O2.x), P1.y - _92.mO.y) / float2(S);
    float free = (((1.0 - smoothstep(0.0500000007450580596923828125, 1.25, g.w)) * edge) * smoothstep(-0.1500000059604644775390625, 0.4000000059604644775390625, ((P1.x - _92.O2.x) * _92.O2.y) / S)) * (1.0 - (smoothstep(-0.1599999964237213134765625, 0.2599999904632568359375, bp.y) * (1.0 - smoothstep(1.39999997615814208984375, 2.2000000476837158203125, bp.x))));
    float2 param_7 = q;
    float param_8 = E;
    float2 disp = ((_92.hC.xy + bend(param_7, param_8, _92)) - Q) * free;
    float2 param_9 = Q + disp;
    float2 param_10 = toUv(param_9, _92);
    float2 _1816 = mir(param_10);
    float2 cu = _1816;
    float3 c;
    if ((_92.wave.w > 0.00999999977648258209228515625) && (crest > 0.0199999995529651641845703125))
    {
        float2 k = sh * 0.100000001490116119384765625;
        float2 param_11 = (Q + disp) - k;
        float2 param_12 = (Q + disp) + k;
        c = float3(cam.sample(camSmplr, toUv(param_11, _92)).x, cam.sample(camSmplr, cu).y, cam.sample(camSmplr, toUv(param_12, _92)).z);
    }
    else
    {
        c = cam.sample(camSmplr, cu).xyz;
    }
    float moved = smoothstep(0.0040000001899898052215576171875, 0.02999999932944774627685546875, length(disp) / mn);
    if (moved > 0.0)
    {
        float there = geo.sample(geoSmplr, cu).w;
        float hs = (smoothstep(0.1500000059604644775390625, 0.800000011920928955078125, there) * smoothstep(0.0500000007450580596923828125, 0.5, there - g.w)) * moved;
        if (hs > 0.0)
        {
            float2 param_13 = cu;
            float3 f_1 = behindHead(param_13, plate, plateSmplr);
            c = mix(c, f_1, float3(hs * smoothstep(0.039999999105930328369140625, 0.14000000059604644775390625, length(c - f_1))));
        }
    }
    if (keep > 0.0)
    {
        c = mix(c, c0, float3(keep * (1.0 - (smoothstep(0.300000011920928955078125, 0.89999997615814208984375, crest) * step(0.00999999977648258209228515625, _92.wave.w)))));
    }
    float3 param_14 = c;
    c = lin(param_14);
    float3 param_15 = env.sample(envSmplr, u1, level(3.5)).xyz;
    float3 ev = lin(param_15);
    float3 param_16 = ev;
    float3 param_17 = c;
    float3 alb = c / float3(((lum(param_16) * 0.75) + (lum(param_17) * 0.3499999940395355224609375)) + 0.0379999987781047821044921875);
    alb = fast::min(alb, float3(1.60000002384185791015625)) * 0.4000000059604644775390625;
    float3 param_18 = alb;
    alb = mix(float3(lum(param_18)), alb, float3(0.7799999713897705078125));
    float3 warm = float3(1.0, 0.4699999988079071044921875, 0.17000000178813934326171875);
    float dH = length(P1 - _92.hC.xy) / S;
    bool _1976 = _92.wave.w > 0.00999999977648258209228515625;
    bool _1983;
    if (!_1976)
    {
        _1983 = _92.look.x < 1.0;
    }
    else
    {
        _1983 = _1976;
    }
    float _1984;
    if (_1983)
    {
        _1984 = smoothstep(-0.0199999995529651641845703125, 0.100000001490116119384765625, (length(P - _92.wave.xy) - _92.wave.z) / mn);
    }
    else
    {
        _1984 = 1.0;
    }
    float quiet = _92.look.z * _1984;
    float dk = 1.0 - ((1.0 - ((_92.hS.w * (0.60000002384185791015625 + (0.4000000059604644775390625 * exp((-r2) / ((_92.hC.z * _92.hC.z) * 520.0))))) * mix(1.0, 0.5, face))) * (1.0 - quiet));
    float3 night = float3(1.0 - dk) * mix(float3(1.0), float3(1.08000004291534423828125, 0.920000016689300537109375, 1.10000002384185791015625), float3(dk));
    float3 dimmed = c * night;
    float3 param_19 = dimmed;
    dimmed = fast::max(mix(float3(lum(param_19)), dimmed, float3(1.0 + (0.300000011920928955078125 * dk))), float3(0.0));
    float power = _92.hS.y;
    float back = ((power * 0.550000011920928955078125) / (1.0 + ((dH * dH) * 7.0))) * (1.0 - (L.z * 0.89999997615814208984375));
    c = dimmed + (((alb * warm) * ((((power * ((L.x * 3.0) + (L.y * 1.2999999523162841796875))) * lit) * mix(0.4000000059604644775390625, 1.0, face)) + back)) * (1.0 - m.x));
    for (int n = 0; n < 2; n++)
    {
        bool _2113 = (_92.eye[n].w > 0.00999999977648258209228515625) && (power > 0.00999999977648258209228515625);
        bool _2119;
        if (_2113)
        {
            _2119 = _92.look.w > 0.0;
        }
        else
        {
            _2119 = _2113;
        }
        if (_2119)
        {
            float2 e = P1 - _92.eye[n].xy;
            float2 dr = fast::normalize(_92.hC.xy - _92.eye[n].xy);
            float R = _92.eye[n].z;
            float2 k_1 = (e - ((dr * R) * 0.4000000059604644775390625)) / float2(R * 0.4199999868869781494140625);
            if (dot(k_1, k_1) < 1.0)
            {
                float4 h = hole.sample(holeSmplr, ((float2(k_1.x, -k_1.y) * 0.5) + float2(0.5)), level(2.5));
                c += ((((h.xyz * 0.550000011920928955078125) * _92.eye[n].w) * (1.0 - dot(k_1, k_1))) * fast::min(power, 1.0));
            }
        }
    }
    bool _2195 = _92.puff.x > 0.001000000047497451305389404296875;
    bool _2207;
    if (!_2195)
    {
        _2207 = (abs(_92.bl[0].w) + abs(_92.bl[1].w)) > 0.001000000047497451305389404296875;
    }
    else
    {
        _2207 = _2195;
    }
    if (_2207)
    {
        float2 nb = float2(0.0);
        float2 ex = _92.mA.xy;
        float2 ey = float2(-ex.y, ex.x);
        float thin = 0.0;
        float halo = 0.0;
        for (int n_1 = 0; n_1 < 2; n_1++)
        {
            float2 e_1 = P1 - _92.bl[n_1].xy;
            float R_1 = _92.bl[n_1].z * 1.10000002384185791015625;
            float k_2 = dot(e_1, e_1) / (R_1 * R_1);
            float h_1 = exp(-k_2);
            nb += ((((e_1 / float2(R_1)) * h_1) * _92.bl[n_1].w) * 3.400000095367431640625);
            float2 a = float2(dot(e_1, ex), dot(e_1, ey)) / float2(S);
            float z = dot(a * float2(6.400000095367431640625, 7.400000095367431640625), a * float2(6.400000095367431640625, 7.400000095367431640625));
            thin += (exp(-z) * 0.4199999868869781494140625);
            halo += exp((-z) * 0.300000011920928955078125);
        }
        float cover = smoothstep(1.2999999523162841796875, 1.85000002384185791015625, g.w);
        float3 nn = fast::normalize(float3(nb, 1.0));
        float3 ld = float3(-0.342381179332733154296875, -0.733673989772796630859375, 0.586939156055450439453125);
        c *= mix(1.0, fast::clamp(dot(nn, ld) / ld.z, 0.4000000059604644775390625, 1.60000002384185791015625), cover * 0.85000002384185791015625);
        if (_92.puff.x > 0.001000000047497451305389404296875)
        {
            float2 e_2 = (P1 - _92.ball.xy) / float2(S);
            float2 a_1 = (P1 - _92.mO.xy) / float2(S);
            float near = exp((-dot(e_2, e_2)) * 30.0);
            float lips = exp((-dot((P1 - _92.lip.xy) / float2(S), (P1 - _92.lip.xy) / float2(S))) * 60.0);
            float4 n0 = noiseT.sample(noiseTSmplr, (a_1 * 0.550000011920928955078125), level(log2(140.8000030517578125 / S)));
            float light_1 = ((thin + (near * 0.7200000286102294921875)) + (lips * 0.2599999904632568359375)) + ((halo * 0.100000001490116119384765625) * (1.0 + near));
            float depth = ((1.2999999523162841796875 - (light_1 * 0.86000001430511474609375)) + ((n0.z - 0.5) * 0.20000000298023223876953125)) + ((n0.y - 0.5) * 0.100000001490116119384765625);
            float3 param_20 = alb;
            float pores = fast::clamp(lum(param_20) * 3.0, 0.550000011920928955078125, 1.5);
            float3 thru = (exp(float3(-0.550000011920928955078125, -4.30000019073486328125, -9.0) * fast::max(depth, 0.2700000107288360595703125)) * smoothstep(0.039999999105930328369140625, 1.0, light_1)) * mix(1.0, pores, 0.60000002384185791015625);
            float3 param_21 = alb;
            c += (((((((float3(lum(param_21)) * 1.60000002384185791015625) + (alb * 1.60000002384185791015625)) + float3(0.1599999964237213134765625)) * thru) * _92.puff.x) * cover) * (1.0 - m.x));
        }
    }
    if (m.x > 0.00200000009499490261077880859375)
    {
        float2 param_22 = P1;
        float param_23 = m.y / m.x;
        float3 param_24 = night;
        float param_25 = power * L.x;
        c = mix(c, inside(param_22, param_23, param_24, param_25, _92, env, envSmplr, noiseT, noiseTSmplr), float3(m.x));
    }
    float2 qh = q;
    float _2499;
    if (rim0)
    {
        _2499 = fast::min(hair, lit);
    }
    else
    {
        _2499 = hair;
    }
    float vis = mix(1.0 - _2499, 1.0 - (face * (1.0 - _92.hS.z)), _92.hS.z) * _92.look.w;
    float on = _92.tB.z;
    if (on > 0.001000000047497451305389404296875)
    {
        float2 a_2 = _92.tA.xy;
        float2 b = float2(-a_2.y, a_2.x);
        float2 d_2 = P1 - _92.lip.xy;
        float t = dot(d_2, a_2) / _92.tA.z;
        float tc = fast::clamp(t, 0.0, 1.0);
        float arc = ((((_92.tA.w * _92.tA.z) * 6.75) * tc) * (1.0 - tc)) * (1.0 - tc);
        float w = dot(d_2, b) - arc;
        float x_1 = t - _92.tB.x;
        float s = 1.0 + (x_1 * mix(_92.tB.y, 1.0, smoothstep(-0.4000000059604644775390625, 0.4000000059604644775390625, x_1)));
        float nar = mix(_92.tB.w, 1.0, smoothstep(-0.0500000007450580596923828125, 1.019999980926513671875, t));
        float sc = fast::clamp(s, 0.0, 1.0);
        qh = mix(q, ((a_2 * (s - 1.0)) * _92.tA.z) + (b * (w / nar)), float2(on));
        float in0_1 = smoothstep(-0.0199999995529651641845703125, 0.1500000059604644775390625, t);
        float r_1 = length(qh) / _92.hC.z;
        float pic = ((1.0 - smoothstep(6.5, 12.5, r_1)) * on) * in0_1;
        vis = mix(vis, in0_1, on) * _92.look.w;
        if (pic > 0.0)
        {
            float2 param_26 = qh;
            float param_27 = _92.hC.z * 12.0;
            float2 param_28 = _92.hC.xy + bend(param_26, param_27, _92);
            float2 su = toUv(param_28, _92);
            float2 param_29 = su;
            float2 _2671 = mir(param_29);
            float3 pc = cam.sample(camSmplr, _2671).xyz;
            float2 param_30 = su;
            pc = mix(pc, behindHead(param_30, plate, plateSmplr), float3(smoothstep(0.0500000007450580596923828125, 0.699999988079071044921875, geo.sample(geoSmplr, su).w)));
            float rim = smoothstep(7.0, 10.0, r_1) * (1.0 - smoothstep(10.0, 12.5, r_1));
            float3 param_31 = pc;
            c = mix(c, ((lin(param_31) * night) * (1.0 + (rim * 0.5))) + (((float3(1.0, 0.5, 0.20000000298023223876953125) * rim) * 0.0500000007450580596923828125) * (1.0 - smoothstep(0.20000000298023223876953125, 1.2000000476837158203125, t))), float3(pic * 0.920000016689300537109375));
        }
    }
    float2 hq = qh / float2(_92.hC.z);
    float2 hu = (float2(hq.x, -hq.y) / float2(32.0)) + float2(0.5);
    float2 hx = dfdx(hu);
    float2 hy = dfdy(hu);
    float3 em = float3(0.0);
    float dark = 0.0;
    if (fast::max(abs(hu.x - 0.5), abs(hu.y - 0.5)) < 0.5)
    {
        float4 h_2 = hole.sample(holeSmplr, hu, gradient2d(hx, hy));
        c *= (1.0 - (h_2.w * vis));
        em = h_2.xyz * vis;
        dark = h_2.w;
    }
    float2 bu = fast::clamp(hu, float2(0.0), float2(1.0));
    float bo = 1.0 - smoothstep(9.0, 19.0, length(hq));
    if (bo > 0.0)
    {
        float3 far = float3(0.0);
        for (int i = 0; i < 4; i++)
        {
            far += (hole.sample(holeSmplr, (bu + ((float2(float(i & 1), float(i >> 1)) - float2(0.5)) * 0.0500000007450580596923828125)), level(5.400000095367431640625)).xyz * 0.064999997615814208984375);
        }
        em += (((((hole.sample(holeSmplr, bu, level(3.599999904632568359375)).xyz * 0.14000000059604644775390625) + far) * bo) * vis) * (1.0 - (0.699999988079071044921875 * dark)));
    }
    if (_92.wave.w > 0.00999999977648258209228515625)
    {
        em += (((float3(1.0, 0.550000011920928955078125, 0.25) * crest) * _92.look.x) * 0.100000001490116119384765625);
        float lit_1 = slope * dot(fast::normalize((P - _92.wave.xy) + float2(0.00999999977648258209228515625)), float2(-0.449999988079071044921875, -0.88999998569488525390625));
        c *= (1.0 + (((lit_1 * 0.550000011920928955078125) * fast::min(_92.wave.w / (mn * 0.0199999995529651641845703125), 1.0)) * edge));
    }
    c = fast::max(c, float3(0.0));
    c += ((float3(1.0) - fast::min(c, float3(1.0))) * (float3(1.0) - exp(-em)));
    out.o = float4(mix(cam.sample(camSmplr, in.uv).xyz, sqrt(c), float3(_92.amount)), 1.0);
    return out;
}
"""

    private val pictureFragment = MetalStage(
        text = PICTURE_FRAGMENT,
        entry = "pictureFragment",
        size = 320,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "mO" to MetalNumbers(16, 4),
            "mA" to MetalNumbers(32, 4),
            "mJ" to MetalNumbers(48, 4),
            "mK" to MetalNumbers(64, 4),
            "bl" to MetalNumbers(80, 4, count = 2, stride = 16),
            "puff" to MetalNumbers(112, 4),
            "eye" to MetalNumbers(128, 4, count = 2, stride = 16),
            "hC" to MetalNumbers(160, 4),
            "hS" to MetalNumbers(176, 4),
            "tA" to MetalNumbers(192, 4),
            "tB" to MetalNumbers(208, 4),
            "wave" to MetalNumbers(224, 4),
            "lip" to MetalNumbers(240, 4),
            "ball" to MetalNumbers(256, 4),
            "O2" to MetalNumbers(272, 2),
            "look" to MetalNumbers(288, 4),
            "amount" to MetalNumbers(304, 1),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "plate" to 2, "geo" to 3, "light" to 4, "mask" to 5, "hole" to 6, "noiseT" to 7),
        samplers = mapOf("cam" to 0, "env" to 1, "plate" to 2, "geo" to 3, "light" to 4, "mask" to 5, "hole" to 6, "noiseT" to 7),
    )

    private const val SPARK_VERTEX = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
};

struct sparkVertex_out
{
    float2 q [[user(locn0)]];
    float3 col [[user(locn1)]];
    float4 gl_Position [[position]];
};

struct sparkVertex_in
{
    float4 a [[attribute(0)]];
    float4 b [[attribute(1)]];
};

vertex sparkVertex_out sparkVertex(sparkVertex_in in [[stage_in]], constant Numbers& _108 [[buffer(0)]], uint gl_VertexID [[vertex_id]])
{
    sparkVertex_out out = {};
    float2 z = (float2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0) - float2(1.0);
    out.q = z;
    float l = length(in.a.zw) + 0.001000000047497451305389404296875;
    float2 x = in.a.zw / float2(l);
    float2 y = float2(-x.y, x.x);
    float2 p = (in.a.xy + ((x * z.x) * (l + in.b.x))) + ((y * z.y) * in.b.x);
    out.col = float3(1.0, 0.25 + (0.5 * in.b.z), 0.039999999105930328369140625 + ((0.5 * in.b.z) * in.b.z)) * in.b.y;
    out.gl_Position = float4(((p.x / _108.size.x) * 2.0) - 1.0, 1.0 - ((p.y / _108.size.y) * 2.0), 0.0, 1.0);
    out.gl_Position.y = -(out.gl_Position.y);    // Invert Y-axis for Metal
    return out;
}
"""

    private val sparkVertex = MetalStage(
        text = SPARK_VERTEX,
        entry = "sparkVertex",
        size = 16,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
        ),
        attributes = listOf(MetalAttribute("a", 0, 4), MetalAttribute("b", 1, 4)),
    )

    private const val SPARK_FRAGMENT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct sparkFragment_out
{
    float4 o [[color(0)]];
};

struct sparkFragment_in
{
    float2 q [[user(locn0)]];
    float3 col [[user(locn1), flat]];
};

fragment sparkFragment_out sparkFragment(sparkFragment_in in [[stage_in]])
{
    sparkFragment_out out = {};
    float k = fast::max(0.0, 1.0 - dot(in.q, in.q));
    out.o = float4((in.col * k) * k, 0.0);
    return out;
}
"""

    private val sparkFragment = MetalStage(
        text = SPARK_FRAGMENT,
        entry = "sparkFragment",
    )

    private const val LAMP_FRAGMENT_LIGHT = """#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    char _m1_pad[8];
    packed_float3 lamp;
    float S;
    float dark;
};

struct lampFragment_out
{
    float4 o [[color(0)]];
};

struct lampFragment_in
{
    float2 uv [[user(locn0)]];
};

fragment lampFragment_out lampFragment(lampFragment_in in [[stage_in]], constant Numbers& _70 [[buffer(0)]], texture2d<float> geo [[texture(0)]], sampler geoSmplr [[sampler(0)]], float4 gl_FragCoord [[position]])
{
    lampFragment_out out = {};
    float4 g = geo.sample(geoSmplr, in.uv);
    float ok = smoothstep(-0.560000002384185791015625, -0.1599999964237213134765625, g.z) * smoothstep(0.0, 0.89999997615814208984375, g.w);
    g.z = fast::max(g.z, -0.3499999940395355224609375);
    if ((g.w < 0.00999999977648258209228515625) || (ok <= 0.0))
    {
        out.o = float4(0.0);
        return out;
    }
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _70.size;
    float3 n = float3(g.xy, sqrt(fast::max(0.0, 1.0 - dot(g.xy, g.xy))));
    float3 d = float3(float2(_70.lamp[0], _70.lamp[1]) - P, _70.lamp[2u] - (g.z * _70.S));
    float l = length(d);
    d /= float3(l);
    float dif = fast::max(dot(n, d) + 0.100000001490116119384765625, 0.0) / 1.10000002384185791015625;
    float open = 1.0;
    float step0 = fract(52.98291778564453125 * fract(dot(gl_FragCoord.xy, float2(0.067110560834407806396484375, 0.005837149918079376220703125))));
    for (int i = 0; i < 10; i++)
    {
        if (i >= 6)
        {
            break;
        }
        float s = (((float(i) + 0.3499999940395355224609375) + (step0 * 0.800000011920928955078125)) * 0.054999999701976776123046875) * _70.S;
        float3 q = float3(P, g.z * _70.S) + (d * s);
        float4 h = geo.sample(geoSmplr, float2(q.x / _70.size.x, 1.0 - (q.y / _70.size.y)));
        float over = ((h.z * _70.S) - q.z) - (0.01200000010430812835693359375 * _70.S);
        open = fast::min(open, 1.0 - (((smoothstep(0.0, 0.0350000001490116119384765625 * _70.S, over) * smoothstep(1.5499999523162841796875, 1.9500000476837158203125, h.w)) * smoothstep(1.2999999523162841796875, 1.7999999523162841796875, g.w)) * _70.dark));
    }
    float fall = 1.0 / (1.0 + ((l * l) / ((_70.S * _70.S) * 0.699999988079071044921875)));
    float rim = powr(1.0 - n.z, 2.0) * fast::max(dot(fast::normalize(n.xy + float2(9.9999997473787516355514526367188e-05)), fast::normalize(d.xy)), 0.0);
    out.o = float4((float2(dif * open, rim) * fall) * ok, ok, 1.0);
    return out;
}
"""

    private val lampFragmentLight = MetalStage(
        text = LAMP_FRAGMENT_LIGHT,
        entry = "lampFragment",
        size = 48,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "lamp" to MetalNumbers(16, 3),
            "S" to MetalNumbers(28, 1),
            "dark" to MetalNumbers(32, 1),
        ),
        textures = mapOf("geo" to 0),
        samplers = mapOf("geo" to 0),
    )

    private const val PICTURE_FRAGMENT_LIGHT = """#pragma clang diagnostic ignored "-Wmissing-prototypes"

#include <metal_stdlib>
#include <simd/simd.h>

using namespace metal;

struct Numbers
{
    float2 size;
    float4 mO;
    float4 mA;
    float4 mJ;
    float4 mK;
    float4 bl[2];
    float4 puff;
    float4 eye[2];
    float4 hC;
    float4 hS;
    float4 tA;
    float4 tB;
    float4 wave;
    float4 lip;
    float4 ball;
    float2 O2;
    float4 look;
    float amount;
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
float2 toUv(thread const float2& p, constant Numbers& _92)
{
    return float2(p.x / _92.size.x, 1.0 - (p.y / _92.size.y));
}

static inline __attribute__((always_inline))
float2 jawShift(thread const float& x, thread const float& y, thread const float& w, thread const float& R, thread const float& chin)
{
    float h = y + 0.10999999940395355224609375;
    float W = w + (((R - w) * y) / h);
    float dW = ((R - w) * 0.10999999940395355224609375) / (h * h);
    float g = x / W;
    float e = fast::max(0.0, 1.0 - (g * g));
    float t = fast::clamp((y - chin) / 0.36000001430511474609375, 0.0, 1.0);
    float p = ((e * e) * 1.12000000476837158203125) / (e + 0.119999997317790985107421875);
    float dp = (((((((1.12000000476837158203125 * e) * (e + 0.23999999463558197021484375)) / ((e + 0.119999997317790985107421875) * (e + 0.119999997317790985107421875))) * 2.0) * g) * g) * dW) / W;
    float f = 1.0 - ((t * t) * (3.0 - (2.0 * t)));
    float df = (((-6.0) * t) * (1.0 - t)) / 0.36000001430511474609375;
    return float2(p * f, (dp * f) + (p * df));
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
float2 warp(thread float2& P, constant Numbers& _92)
{
    float2 O = _92.mO.xy;
    float S = _92.mO.z;
    float2 ex = _92.mA.xy;
    float2 ey = float2(-ex.y, ex.x);
    float2 d = (P - O) / float2(S);
    bool _342 = dot(d, d) < 1.0;
    bool _355;
    if (_342)
    {
        _355 = (abs(_92.mJ.x) + abs(_92.mJ.y)) > 0.0005000000237487256526947021484375;
    }
    else
    {
        _355 = _342;
    }
    if (_355)
    {
        float2 q = float2(dot(d, ex), dot(d, ey));
        bool right = q.x >= 0.0;
        float x = abs(q.x);
        float _377;
        if (right)
        {
            _377 = _92.mA.w;
        }
        else
        {
            _377 = _92.mA.z;
        }
        float w = _377;
        float _389;
        if (right)
        {
            _389 = _92.mJ.w;
        }
        else
        {
            _389 = _92.mJ.z;
        }
        float corner = _389;
        float _400;
        if (right)
        {
            _400 = _92.mK.y;
        }
        else
        {
            _400 = _92.mK.x;
        }
        float R = _400;
        float t = fast::min(x / w, 1.0);
        float seam = mix(_92.mO.w, corner, t * t);
        float y0 = q.y - seam;
        bool low = y0 > 0.0;
        y0 = abs(y0);
        float y = y0;
        float a = 0.0;
        float b = y0 + fast::max(-fast::min(_92.mJ.x, _92.mJ.y), 0.0);
        float2 _458;
        for (int n = 0; n < 7; n++)
        {
            if (low)
            {
                float param = x;
                float param_1 = y;
                float param_2 = w;
                float param_3 = R;
                float param_4 = _92.mK.z;
                _458 = jawShift(param, param_1, param_2, param_3, param_4) * _92.mJ.x;
            }
            else
            {
                float param_5 = x;
                float param_6 = y;
                float param_7 = w;
                float param_8 = 1.0;
                float param_9 = 0.0199999995529651641845703125;
                float param_10 = 0.1500000059604644775390625;
                _458 = lipShift(param_5, param_6, param_7, param_8, param_9, param_10) * _92.mJ.y;
            }
            float2 m = _458;
            float e = (y + m.x) - y0;
            if (e > 0.0)
            {
                b = y;
            }
            else
            {
                a = y;
            }
            y -= (e / fast::max(1.0 + m.y, 0.20000000298023223876953125));
            if ((y < a) || (y > b))
            {
                y = 0.5 * (a + b);
            }
        }
        float _533;
        if (low)
        {
            _533 = seam + y;
        }
        else
        {
            _533 = seam - y;
        }
        q.y = _533;
        P = O + (((ex * q.x) + (ey * q.y)) * S);
    }
    for (int n_1 = 0; n_1 < 2; n_1++)
    {
        if (abs(_92.bl[n_1].w) > 0.001000000047497451305389404296875)
        {
            float2 e_1 = P - _92.bl[n_1].xy;
            float g = exp((-dot(e_1, e_1)) / (_92.bl[n_1].z * _92.bl[n_1].z));
            P = _92.bl[n_1].xy + (e_1 * (1.0 - (_92.bl[n_1].w * g)));
        }
        if (_92.puff.y > 0.001000000047497451305389404296875)
        {
            float2 e_2 = P - _92.eye[n_1].xy;
            float r = _92.eye[n_1].z * 3.400000095367431640625;
            float g_1 = exp((-dot(e_2, e_2)) / (r * r));
            P = _92.eye[n_1].xy + (e_2 * (1.0 - (_92.puff.y * g_1)));
        }
    }
    return P;
}

static inline __attribute__((always_inline))
float3 behindHead(thread const float2& u, texture2d<float> plate, sampler plateSmplr)
{
    float4 p1 = plate.sample(plateSmplr, u, level(2.0));
    float4 p2 = plate.sample(plateSmplr, u, level(4.0));
    float4 p3 = plate.sample(plateSmplr, u, level(6.19999980926513671875));
    return p1.xyz + ((p2.xyz + ((p3.xyz * (1.0 - p2.w)) / float3(fast::max(p3.w, 0.0199999995529651641845703125)))) * (1.0 - p1.w));
}

static inline __attribute__((always_inline))
float lum(thread const float3& c)
{
    return dot(c, float3(0.300000011920928955078125, 0.589999973773956298828125, 0.10999999940395355224609375));
}

static inline __attribute__((always_inline))
float2 bend(thread const float2& q, thread const float& E, constant Numbers& _92)
{
    float r2 = dot(q, q) + 1.0;
    float an = _92.hS.x * exp((-sqrt(r2)) / (E * 1.14999997615814208984375));
    float ca = cos(an);
    float sa = sin(an);
    return float2((q.x * ca) - (q.y * sa), (q.x * sa) + (q.y * ca)) * (1.0 - (((E * E) / (r2 + ((E * E) * 0.0199999995529651641845703125))) * exp((-r2) / ((E * E) * 6.0))));
}

static inline __attribute__((always_inline))
float2 mir(thread float2& u)
{
    u = abs(u);
    return fast::clamp(float2(1.0) - abs(float2(1.0) - u), float2(0.001000000047497451305389404296875), float2(0.999000012874603271484375));
}

static inline __attribute__((always_inline))
float3 lin(thread const float3& c)
{
    return c * c;
}

static inline __attribute__((always_inline))
float2 teeth(thread const float& x, thread const float& first, thread const float& next)
{
    float s = abs(x);
    float _703;
    if (s < first)
    {
        _703 = s / first;
    }
    else
    {
        _703 = 1.0 + ((s - first) / next);
    }
    float k = _703;
    float f = (fract(k) * 2.0) - 1.0;
    if (k < 1.0)
    {
        f = (k * 2.0) - 1.0;
    }
    float a = abs(f);
    return float2((1.0 - (0.4199999868869781494140625 * smoothstep(0.7200000286102294921875, 1.0, a))) * (1.0 - ((0.20000000298023223876953125 * a) * a)), ((a * a) * a) * a);
}

static inline __attribute__((always_inline))
float3 inside(thread const float2& P, thread const float& deep, thread const float3& night, thread const float& lamp, constant Numbers& _92, texture2d<float> env, sampler envSmplr, texture2d<float> noiseT, sampler noiseTSmplr)
{
    float S = _92.mO.z;
    float2 ex = _92.mA.xy;
    float2 d = (P - _92.mO.xy) / float2(S);
    float x = dot(d, ex);
    float y = dot(d, float2(-ex.y, ex.x));
    bool right = x >= 0.0;
    float _788;
    if (right)
    {
        _788 = _92.mA.w;
    }
    else
    {
        _788 = _92.mA.z;
    }
    float w = _788;
    float t = fast::min(abs(x) / w, 1.0);
    float arch = 1.0 - (t * t);
    float _811;
    if (right)
    {
        _811 = _92.mJ.w;
    }
    else
    {
        _811 = _92.mJ.z;
    }
    y -= mix(_92.mO.w, _811, t * t);
    float top = -((_92.mJ.y * arch) + (_92.mK.w * arch));
    float low = (_92.mJ.x * arch) + (_92.mK.w * arch);
    float open = fast::max(low - top, 0.0040000001899898052215576171875);
    float up = low - y;
    float s = 0.1500000059604644775390625 * asin(fast::min((abs(x) * fast::clamp(0.14000000059604644775390625 / w, 1.0, 1.35000002384185791015625)) / 0.1500000059604644775390625, 0.980000019073486328125));
    float _872;
    if (right)
    {
        _872 = s;
    }
    else
    {
        _872 = -s;
    }
    s = _872;
    float3 fire = float3(1.0, 0.36000001430511474609375, 0.0900000035762786865234375);
    float2 param = _92.lip.xy;
    float3 param_1 = env.sample(envSmplr, toUv(param, _92), level(4.5)).xyz;
    float3 E = (lin(param_1) * night) * 2.2000000476837158203125;
    float room = smoothstep(0.0, 0.0500000007450580596923828125, open);
    float3 c = (E * float3(0.054999999701976776123046875, 0.01200000010430812835693359375, 0.0089999996125698089599609375)) * mix(1.0, 0.100000001490116119384765625, smoothstep(0.0500000007450580596923828125, 0.64999997615814208984375, deep));
    float2 te = float2(x / w, (y - mix(top, low, 0.62000000476837158203125)) / fast::max(open * 0.62000000476837158203125, 0.0199999995529651641845703125));
    float ti = exp((-dot(te, te)) * 2.099999904632568359375) * (0.449999988079071044921875 + (1.10000002384185791015625 * noiseT.sample(noiseTSmplr, ((te * 0.1599999964237213134765625) + float2(_92.puff.w * 0.0900000035762786865234375)), level(2.0)).x));
    c += (float3(0.4000000059604644775390625 * ti, (0.085000000894069671630859375 * ti) * ti, ((0.017999999225139617919921875 * ti) * ti) * ti) * (_92.look.y * (1.0 - (0.449999988079071044921875 * smoothstep(0.100000001490116119384765625, 0.699999988079071044921875, deep)))));
    float high = fast::min(0.0599999986588954925537109375, open * 0.550000011920928955078125) * (1.0 - ((t * t) * 1.35000002384185791015625));
    float h = up / fast::max(high, 0.0040000001899898052215576171875);
    float px = 1.5 / S;
    float on = smoothstep((-px) * 2.0, px * 2.0, high - up);
    if (on > 0.0)
    {
        float n = noiseT.sample(noiseTSmplr, (float2(s, up) * 7.0), level(1.0)).x;
        float groove = exp(((-s) * s) / 4.8999998398358002305030822753906e-05) * (1.0 - (h * 0.4000000059604644775390625));
        float side = 1.0 - (0.75 * smoothstep(0.449999988079071044921875, 0.949999988079071044921875, t));
        float lit = ((((0.20000000298023223876953125 + (0.800000011920928955078125 * powr(1.0 - fast::clamp(h, 0.0, 1.0), 0.800000011920928955078125))) * side) * (1.0 - (0.449999988079071044921875 * groove))) * (0.819999992847442626953125 + (0.36000001430511474609375 * n))) * smoothstep(-0.0040000001899898052215576171875, 0.01600000075995922088623046875, up);
        float2 g = float2(s + 0.02999999932944774627685546875, up - (high * 0.4199999868869781494140625)) / float2(0.026000000536441802978515625, 0.0074999998323619365692138671875);
        float2 g2 = float2(s - 0.026000000536441802978515625, up - (high * 0.36000001430511474609375)) / float2(0.017999999225139617919921875, 0.006000000052154064178466796875);
        float3 k = ((E * float3(0.37999999523162841796875, 0.07999999821186065673828125, 0.0599999986588954925537109375)) * lit) + ((((E * 0.1599999964237213134765625) * smoothstep(0.070000000298023223876953125, 0.12999999523162841796875, open)) * (exp(-dot(g, g)) + (0.60000002384185791015625 * exp(-dot(g2, g2))))) * (0.5 + n));
        k += (((fire * float3(0.800000011920928955078125, 0.5, 0.5)) * (((_92.look.y * 0.3400000035762786865234375) * (0.25 + (0.75 * fast::clamp(h, 0.0, 1.0)))) + ((lamp * 0.300000011920928955078125) * side))) * (0.699999988079071044921875 + (0.60000002384185791015625 * n)));
        c = mix(c, k, float3(on));
    }
    float3 bone = float3(0.800000011920928955078125, 0.699999988079071044921875, 0.550000011920928955078125);
    float param_2 = s;
    float param_3 = 0.02649999968707561492919921875;
    float param_4 = 0.0274999998509883880615234375;
    float2 b = teeth(param_2, param_3, param_4);
    float line = (((0.010999999940395355224609375 - (b.y * 0.0030000000260770320892333984375)) * (1.0 - ((t * t) * 1.10000002384185791015625))) * smoothstep(0.07500000298023223876953125, 0.12999999523162841796875, open)) * smoothstep(0.07999999821186065673828125, 0.119999997317790985107421875, (_92.mA.z + _92.mA.w) * 0.5);
    on = smoothstep(-px, px, line - up);
    c = mix(c, (bone * b.x) * ((((E * 0.17000000178813934326171875) * (1.0 - ((0.699999988079071044921875 * t) * t))) * smoothstep(-0.0040000001899898052215576171875, 0.01200000010430812835693359375, up)) + (fire * ((_92.look.y * 0.100000001490116119384765625) + (lamp * 0.2800000011920928955078125)))), float3(on * step(0.00200000009499490261077880859375, line)));
    float param_5 = s;
    float param_6 = 0.0439999997615814208984375;
    float param_7 = 0.036499999463558197021484375;
    b = teeth(param_5, param_6, param_7);
    bool _1262 = abs(s) > 0.0439999997615814208984375;
    bool _1269;
    if (_1262)
    {
        _1269 = abs(s) < 0.080499999225139617919921875;
    }
    else
    {
        _1269 = _1262;
    }
    line = ((fast::min(0.01400000043213367462158203125, top + (open * 0.36000001430511474609375)) - ((0.02999999932944774627685546875 * t) * t)) - (b.y * 0.0035000001080334186553955078125)) - (_1269 ? 0.0030000000260770320892333984375 : 0.0);
    on = smoothstep(-px, px, line - y);
    float under = y - top;
    float3 k_1 = (bone * b.x) * (((E * (0.070000000298023223876953125 + (0.3300000131130218505859375 * smoothstep(0.0, 0.02999999932944774627685546875, under)))) * (1.0 - ((0.87999999523162841796875 * t) * t))) + (fire * ((_92.look.y * 0.119999997317790985107421875) + (lamp * 0.550000011920928955078125))));
    float gum = smoothstep(0.0419999994337558746337890625, 0.0500000007450580596923828125, line - y);
    k_1 = mix(k_1, (E * float3(0.300000011920928955078125, 0.100000001490116119384765625, 0.0900000035762786865234375)) * 0.3499999940395355224609375, float3(gum));
    return mix(c, k_1, float3(on * smoothstep(0.0, 0.0199999995529651641845703125, open)));
}

fragment pictureFragment_out pictureFragment(pictureFragment_in in [[stage_in]], constant Numbers& _92 [[buffer(0)]], texture2d<float> cam [[texture(0)]], texture2d<float> env [[texture(1)]], texture2d<float> plate [[texture(2)]], texture2d<float> geo [[texture(3)]], texture2d<float> light [[texture(4)]], texture2d<float> mask [[texture(5)]], texture2d<float> hole [[texture(6)]], texture2d<float> noiseT [[texture(7)]], sampler camSmplr [[sampler(0)]], sampler envSmplr [[sampler(1)]], sampler plateSmplr [[sampler(2)]], sampler geoSmplr [[sampler(3)]], sampler lightSmplr [[sampler(4)]], sampler maskSmplr [[sampler(5)]], sampler holeSmplr [[sampler(6)]], sampler noiseTSmplr [[sampler(7)]])
{
    pictureFragment_out out = {};
    float2 P = float2(in.uv.x, 1.0 - in.uv.y) * _92.size;
    float mn = fast::min(_92.size.x, _92.size.y);
    float2 bd = fast::min(P, _92.size - P) / float2(mn);
    float2 be = float2(1.0) - exp((-bd) / float2(0.054999999701976776123046875));
    float edge = be.x * be.y;
    float2 sh = float2(0.0);
    float crest = 0.0;
    float slope = 0.0;
    if (_92.wave.w > 0.00999999977648258209228515625)
    {
        float2 d = P - _92.wave.xy;
        float r = length(d) + 0.00999999977648258209228515625;
        float wd = (mn * 0.085000000894069671630859375) * (0.449999988079071044921875 + (0.550000011920928955078125 * smoothstep(0.0, mn * 0.60000002384185791015625, _92.wave.z)));
        float x = (r - _92.wave.z) / wd;
        crest = exp((-x) * x);
        slope = ((-2.0) * x) * crest;
        sh = (((d / float2(r)) * slope) * _92.wave.w) * edge;
    }
    float2 P1 = P - sh;
    float2 param = P1;
    float2 u1 = toUv(param, _92);
    float4 g = geo.sample(geoSmplr, u1);
    float4 L = light.sample(lightSmplr, u1);
    float2 m = mask.sample(maskSmplr, u1).xy;
    float face = smoothstep(1.4500000476837158203125, 1.89999997615814208984375, g.w);
    float hair = smoothstep(0.0, 0.60000002384185791015625, g.w);
    float S = _92.mO.z;
    float2 param_1 = P1;
    float2 _1547 = warp(param_1, _92);
    float2 Q = _1547;
    float2 q = P1 - _92.hC.xy;
    float r2 = dot(q, q) + 1.0;
    float E = _92.hC.w;
    bool rim0 = (hair > 0.0) && (face < 1.0);
    float lit = 1.0;
    float keep = 0.0;
    float3 c0 = float3(0.0);
    if (rim0)
    {
        float2 param_2 = Q;
        c0 = cam.sample(camSmplr, toUv(param_2, _92)).xyz;
        float2 param_3 = u1;
        float3 f = behindHead(param_3, plate, plateSmplr);
        float4 b1 = plate.sample(plateSmplr, u1, level(4.0)) + (plate.sample(plateSmplr, u1, level(6.0)) * 0.300000011920928955078125);
        float w1 = fast::max(b1.w, 0.0040000001899898052215576171875);
        float3 param_4 = b1.xyz;
        float m1 = lum(param_4) / w1;
        float v1 = ((env.sample(envSmplr, u1, level(4.0)).w + (env.sample(envSmplr, u1, level(6.0)).w * 0.300000011920928955078125)) / w1) - (m1 * m1);
        float3 param_5 = c0;
        float3 param_6 = f;
        float T = 0.039999999105930328369140625 + (0.2800000011920928955078125 * fast::max(lum(param_5), lum(param_6)));
        float d_1 = length(c0 - f);
        float in0 = smoothstep(1.0, 1.60000002384185791015625, g.w);
        float motley = smoothstep(0.0040000001899898052215576171875, 0.01400000043213367462158203125, v1);
        lit = mix(fast::max(in0, smoothstep(0.5 * T, 1.2999999523162841796875 * T, d_1)), smoothstep(0.20000000298023223876953125, 1.5, g.w), motley);
        keep = (hair * fast::max(in0, smoothstep(0.25 * T, 0.800000011920928955078125 * T, d_1))) * (1.0 - motley);
        hair = mix(keep, hair * smoothstep(0.20000000298023223876953125, 1.2000000476837158203125, g.w), motley);
        lit = mix(lit, in0, smoothstep(0.89999997615814208984375, 1.2999999523162841796875, length(P1 - _92.mO.xy) / S));
    }
    float2 bp = float2(abs(P1.x - _92.O2.x), P1.y - _92.mO.y) / float2(S);
    float free = (((1.0 - smoothstep(0.0500000007450580596923828125, 1.25, g.w)) * edge) * smoothstep(-0.1500000059604644775390625, 0.4000000059604644775390625, ((P1.x - _92.O2.x) * _92.O2.y) / S)) * (1.0 - (smoothstep(-0.1599999964237213134765625, 0.2599999904632568359375, bp.y) * (1.0 - smoothstep(1.39999997615814208984375, 2.2000000476837158203125, bp.x))));
    float2 param_7 = q;
    float param_8 = E;
    float2 disp = ((_92.hC.xy + bend(param_7, param_8, _92)) - Q) * free;
    float2 param_9 = Q + disp;
    float2 param_10 = toUv(param_9, _92);
    float2 _1769 = mir(param_10);
    float2 cu = _1769;
    float3 c;
    if ((_92.wave.w > 0.00999999977648258209228515625) && (crest > 0.0199999995529651641845703125))
    {
        float2 k = sh * 0.100000001490116119384765625;
        float2 param_11 = (Q + disp) - k;
        float2 param_12 = (Q + disp) + k;
        c = float3(cam.sample(camSmplr, toUv(param_11, _92)).x, cam.sample(camSmplr, cu).y, cam.sample(camSmplr, toUv(param_12, _92)).z);
    }
    else
    {
        c = cam.sample(camSmplr, cu).xyz;
    }
    float moved = smoothstep(0.0040000001899898052215576171875, 0.02999999932944774627685546875, length(disp) / mn);
    if (moved > 0.0)
    {
        float there = geo.sample(geoSmplr, cu).w;
        float hs = (smoothstep(0.1500000059604644775390625, 0.800000011920928955078125, there) * smoothstep(0.0500000007450580596923828125, 0.5, there - g.w)) * moved;
        if (hs > 0.0)
        {
            float2 param_13 = cu;
            float3 f_1 = behindHead(param_13, plate, plateSmplr);
            c = mix(c, f_1, float3(hs * smoothstep(0.039999999105930328369140625, 0.14000000059604644775390625, length(c - f_1))));
        }
    }
    if (keep > 0.0)
    {
        c = mix(c, c0, float3(keep * (1.0 - (smoothstep(0.300000011920928955078125, 0.89999997615814208984375, crest) * step(0.00999999977648258209228515625, _92.wave.w)))));
    }
    float3 param_14 = c;
    c = lin(param_14);
    float3 param_15 = env.sample(envSmplr, u1, level(3.5)).xyz;
    float3 ev = lin(param_15);
    float3 param_16 = ev;
    float3 param_17 = c;
    float3 alb = c / float3(((lum(param_16) * 0.75) + (lum(param_17) * 0.3499999940395355224609375)) + 0.0379999987781047821044921875);
    alb = fast::min(alb, float3(1.60000002384185791015625)) * 0.4000000059604644775390625;
    float3 param_18 = alb;
    alb = mix(float3(lum(param_18)), alb, float3(0.7799999713897705078125));
    float3 warm = float3(1.0, 0.4699999988079071044921875, 0.17000000178813934326171875);
    float dH = length(P1 - _92.hC.xy) / S;
    bool _1929 = _92.wave.w > 0.00999999977648258209228515625;
    bool _1936;
    if (!_1929)
    {
        _1936 = _92.look.x < 1.0;
    }
    else
    {
        _1936 = _1929;
    }
    float _1937;
    if (_1936)
    {
        _1937 = smoothstep(-0.0199999995529651641845703125, 0.100000001490116119384765625, (length(P - _92.wave.xy) - _92.wave.z) / mn);
    }
    else
    {
        _1937 = 1.0;
    }
    float quiet = _92.look.z * _1937;
    float dk = 1.0 - ((1.0 - ((_92.hS.w * (0.60000002384185791015625 + (0.4000000059604644775390625 * exp((-r2) / ((_92.hC.z * _92.hC.z) * 520.0))))) * mix(1.0, 0.5, face))) * (1.0 - quiet));
    float3 night = float3(1.0 - dk) * mix(float3(1.0), float3(1.08000004291534423828125, 0.920000016689300537109375, 1.10000002384185791015625), float3(dk));
    float3 dimmed = c * night;
    float3 param_19 = dimmed;
    dimmed = fast::max(mix(float3(lum(param_19)), dimmed, float3(1.0 + (0.300000011920928955078125 * dk))), float3(0.0));
    float power = _92.hS.y;
    float back = ((power * 0.550000011920928955078125) / (1.0 + ((dH * dH) * 7.0))) * (1.0 - (L.z * 0.89999997615814208984375));
    c = dimmed + (((alb * warm) * ((((power * ((L.x * 3.0) + (L.y * 1.2999999523162841796875))) * lit) * mix(0.4000000059604644775390625, 1.0, face)) + back)) * (1.0 - m.x));
    for (int n = 0; n < 2; n++)
    {
        bool _2066 = (_92.eye[n].w > 0.00999999977648258209228515625) && (power > 0.00999999977648258209228515625);
        bool _2072;
        if (_2066)
        {
            _2072 = _92.look.w > 0.0;
        }
        else
        {
            _2072 = _2066;
        }
        if (_2072)
        {
            float2 e = P1 - _92.eye[n].xy;
            float2 dr = fast::normalize(_92.hC.xy - _92.eye[n].xy);
            float R = _92.eye[n].z;
            float2 k_1 = (e - ((dr * R) * 0.4000000059604644775390625)) / float2(R * 0.4199999868869781494140625);
            if (dot(k_1, k_1) < 1.0)
            {
                float4 h = hole.sample(holeSmplr, ((float2(k_1.x, -k_1.y) * 0.5) + float2(0.5)), level(2.5));
                c += ((((h.xyz * 0.550000011920928955078125) * _92.eye[n].w) * (1.0 - dot(k_1, k_1))) * fast::min(power, 1.0));
            }
        }
    }
    bool _2148 = _92.puff.x > 0.001000000047497451305389404296875;
    bool _2160;
    if (!_2148)
    {
        _2160 = (abs(_92.bl[0].w) + abs(_92.bl[1].w)) > 0.001000000047497451305389404296875;
    }
    else
    {
        _2160 = _2148;
    }
    if (_2160)
    {
        float2 nb = float2(0.0);
        float2 ex = _92.mA.xy;
        float2 ey = float2(-ex.y, ex.x);
        float thin = 0.0;
        float halo = 0.0;
        for (int n_1 = 0; n_1 < 2; n_1++)
        {
            float2 e_1 = P1 - _92.bl[n_1].xy;
            float R_1 = _92.bl[n_1].z * 1.10000002384185791015625;
            float k_2 = dot(e_1, e_1) / (R_1 * R_1);
            float h_1 = exp(-k_2);
            nb += ((((e_1 / float2(R_1)) * h_1) * _92.bl[n_1].w) * 3.400000095367431640625);
            float2 a = float2(dot(e_1, ex), dot(e_1, ey)) / float2(S);
            float z = dot(a * float2(6.400000095367431640625, 7.400000095367431640625), a * float2(6.400000095367431640625, 7.400000095367431640625));
            thin += (exp(-z) * 0.4199999868869781494140625);
            halo += exp((-z) * 0.300000011920928955078125);
        }
        float cover = smoothstep(1.2999999523162841796875, 1.85000002384185791015625, g.w);
        float3 nn = fast::normalize(float3(nb, 1.0));
        float3 ld = float3(-0.342381179332733154296875, -0.733673989772796630859375, 0.586939156055450439453125);
        c *= mix(1.0, fast::clamp(dot(nn, ld) / ld.z, 0.4000000059604644775390625, 1.60000002384185791015625), cover * 0.85000002384185791015625);
        if (_92.puff.x > 0.001000000047497451305389404296875)
        {
            float2 e_2 = (P1 - _92.ball.xy) / float2(S);
            float2 a_1 = (P1 - _92.mO.xy) / float2(S);
            float near = exp((-dot(e_2, e_2)) * 30.0);
            float lips = exp((-dot((P1 - _92.lip.xy) / float2(S), (P1 - _92.lip.xy) / float2(S))) * 60.0);
            float4 n0 = noiseT.sample(noiseTSmplr, (a_1 * 0.550000011920928955078125), level(log2(140.8000030517578125 / S)));
            float light_1 = ((thin + (near * 0.7200000286102294921875)) + (lips * 0.2599999904632568359375)) + ((halo * 0.100000001490116119384765625) * (1.0 + near));
            float depth = ((1.2999999523162841796875 - (light_1 * 0.86000001430511474609375)) + ((n0.z - 0.5) * 0.20000000298023223876953125)) + ((n0.y - 0.5) * 0.100000001490116119384765625);
            float3 param_20 = alb;
            float pores = fast::clamp(lum(param_20) * 3.0, 0.550000011920928955078125, 1.5);
            float3 thru = (exp(float3(-0.550000011920928955078125, -4.30000019073486328125, -9.0) * fast::max(depth, 0.2700000107288360595703125)) * smoothstep(0.039999999105930328369140625, 1.0, light_1)) * mix(1.0, pores, 0.60000002384185791015625);
            float3 param_21 = alb;
            c += (((((((float3(lum(param_21)) * 1.60000002384185791015625) + (alb * 1.60000002384185791015625)) + float3(0.1599999964237213134765625)) * thru) * _92.puff.x) * cover) * (1.0 - m.x));
        }
    }
    if (m.x > 0.00200000009499490261077880859375)
    {
        float2 param_22 = P1;
        float param_23 = m.y / m.x;
        float3 param_24 = night;
        float param_25 = power * L.x;
        c = mix(c, inside(param_22, param_23, param_24, param_25, _92, env, envSmplr, noiseT, noiseTSmplr), float3(m.x));
    }
    float2 qh = q;
    float _2452;
    if (rim0)
    {
        _2452 = fast::min(hair, lit);
    }
    else
    {
        _2452 = hair;
    }
    float vis = mix(1.0 - _2452, 1.0 - (face * (1.0 - _92.hS.z)), _92.hS.z) * _92.look.w;
    float on = _92.tB.z;
    if (on > 0.001000000047497451305389404296875)
    {
        float2 a_2 = _92.tA.xy;
        float2 b = float2(-a_2.y, a_2.x);
        float2 d_2 = P1 - _92.lip.xy;
        float t = dot(d_2, a_2) / _92.tA.z;
        float tc = fast::clamp(t, 0.0, 1.0);
        float arc = ((((_92.tA.w * _92.tA.z) * 6.75) * tc) * (1.0 - tc)) * (1.0 - tc);
        float w = dot(d_2, b) - arc;
        float x_1 = t - _92.tB.x;
        float s = 1.0 + (x_1 * mix(_92.tB.y, 1.0, smoothstep(-0.4000000059604644775390625, 0.4000000059604644775390625, x_1)));
        float nar = mix(_92.tB.w, 1.0, smoothstep(-0.0500000007450580596923828125, 1.019999980926513671875, t));
        float sc = fast::clamp(s, 0.0, 1.0);
        qh = mix(q, ((a_2 * (s - 1.0)) * _92.tA.z) + (b * (w / nar)), float2(on));
        float in0_1 = smoothstep(-0.0199999995529651641845703125, 0.1500000059604644775390625, t);
        float r_1 = length(qh) / _92.hC.z;
        float pic = ((1.0 - smoothstep(6.5, 12.5, r_1)) * on) * in0_1;
        vis = mix(vis, in0_1, on) * _92.look.w;
        if (pic > 0.0)
        {
            float2 param_26 = qh;
            float param_27 = _92.hC.z * 12.0;
            float2 param_28 = _92.hC.xy + bend(param_26, param_27, _92);
            float2 su = toUv(param_28, _92);
            float2 param_29 = su;
            float2 _2624 = mir(param_29);
            float3 pc = cam.sample(camSmplr, _2624).xyz;
            float2 param_30 = su;
            pc = mix(pc, behindHead(param_30, plate, plateSmplr), float3(smoothstep(0.0500000007450580596923828125, 0.699999988079071044921875, geo.sample(geoSmplr, su).w)));
            float rim = smoothstep(7.0, 10.0, r_1) * (1.0 - smoothstep(10.0, 12.5, r_1));
            float3 param_31 = pc;
            c = mix(c, ((lin(param_31) * night) * (1.0 + (rim * 0.5))) + (((float3(1.0, 0.5, 0.20000000298023223876953125) * rim) * 0.0500000007450580596923828125) * (1.0 - smoothstep(0.20000000298023223876953125, 1.2000000476837158203125, t))), float3(pic * 0.920000016689300537109375));
        }
    }
    float2 hq = qh / float2(_92.hC.z);
    float2 hu = (float2(hq.x, -hq.y) / float2(32.0)) + float2(0.5);
    float2 hx = dfdx(hu);
    float2 hy = dfdy(hu);
    float3 em = float3(0.0);
    float dark = 0.0;
    if (fast::max(abs(hu.x - 0.5), abs(hu.y - 0.5)) < 0.5)
    {
        float4 h_2 = hole.sample(holeSmplr, hu, gradient2d(hx, hy));
        c *= (1.0 - (h_2.w * vis));
        em = h_2.xyz * vis;
        dark = h_2.w;
    }
    float2 bu = fast::clamp(hu, float2(0.0), float2(1.0));
    float bo = 1.0 - smoothstep(9.0, 19.0, length(hq));
    if (bo > 0.0)
    {
        float3 far = float3(0.0);
        for (int i = 0; i < 4; i++)
        {
            far += (hole.sample(holeSmplr, (bu + ((float2(float(i & 1), float(i >> 1)) - float2(0.5)) * 0.0500000007450580596923828125)), level(4.6630001068115234375)).xyz * 0.064999997615814208984375);
        }
        em += (((((hole.sample(holeSmplr, bu, level(2.86299991607666015625)).xyz * 0.14000000059604644775390625) + far) * bo) * vis) * (1.0 - (0.699999988079071044921875 * dark)));
    }
    if (_92.wave.w > 0.00999999977648258209228515625)
    {
        em += (((float3(1.0, 0.550000011920928955078125, 0.25) * crest) * _92.look.x) * 0.100000001490116119384765625);
        float lit_1 = slope * dot(fast::normalize((P - _92.wave.xy) + float2(0.00999999977648258209228515625)), float2(-0.449999988079071044921875, -0.88999998569488525390625));
        c *= (1.0 + (((lit_1 * 0.550000011920928955078125) * fast::min(_92.wave.w / (mn * 0.0199999995529651641845703125), 1.0)) * edge));
    }
    c = fast::max(c, float3(0.0));
    c += ((float3(1.0) - fast::min(c, float3(1.0))) * (float3(1.0) - exp(-em)));
    out.o = float4(mix(cam.sample(camSmplr, in.uv).xyz, sqrt(c), float3(_92.amount)), 1.0);
    return out;
}
"""

    private val pictureFragmentLight = MetalStage(
        text = PICTURE_FRAGMENT_LIGHT,
        entry = "pictureFragment",
        size = 320,
        numbers = mapOf(
            "size" to MetalNumbers(0, 2),
            "mO" to MetalNumbers(16, 4),
            "mA" to MetalNumbers(32, 4),
            "mJ" to MetalNumbers(48, 4),
            "mK" to MetalNumbers(64, 4),
            "bl" to MetalNumbers(80, 4, count = 2, stride = 16),
            "puff" to MetalNumbers(112, 4),
            "eye" to MetalNumbers(128, 4, count = 2, stride = 16),
            "hC" to MetalNumbers(160, 4),
            "hS" to MetalNumbers(176, 4),
            "tA" to MetalNumbers(192, 4),
            "tB" to MetalNumbers(208, 4),
            "wave" to MetalNumbers(224, 4),
            "lip" to MetalNumbers(240, 4),
            "ball" to MetalNumbers(256, 4),
            "O2" to MetalNumbers(272, 2),
            "look" to MetalNumbers(288, 4),
            "amount" to MetalNumbers(304, 1),
        ),
        textures = mapOf("cam" to 0, "env" to 1, "plate" to 2, "geo" to 3, "light" to 4, "mask" to 5, "hole" to 6, "noiseT" to 7),
        samplers = mapOf("cam" to 0, "env" to 1, "plate" to 2, "geo" to 3, "light" to 4, "mask" to 5, "hole" to 6, "noiseT" to 7),
    )

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xa11686a23621f1eduL),
        "head" to MetalProgram(headVertex, headFragment, 0x4be207e2985408bfuL),
        "mouth" to MetalProgram(mouthVertex, mouthFragment, 0x352372e4bf424334uL),
        "street" to MetalProgram(fullVertex, streetFragment, 0xecf76aa28a9b7154uL),
        "lamp" to MetalProgram(fullVertex, lampFragment, 0xf533ad484140438euL),
        "hole" to MetalProgram(fullVertex, holeFragment, 0x96798622b256af2buL),
        "picture" to MetalProgram(fullVertex, pictureFragment, 0x8c71b5907bec55d9uL),
        "spark" to MetalProgram(sparkVertex, sparkFragment, 0x27266184c916e2aeuL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0x87d747f1a195d34duL),
        "head" to MetalProgram(headVertex, headFragment, 0xcb52a74efd2f85a3uL),
        "mouth" to MetalProgram(mouthVertex, mouthFragment, 0x524fa1a93f58feb4uL),
        "street" to MetalProgram(fullVertex, streetFragment, 0x6815564050b64074uL),
        "lamp" to MetalProgram(fullVertex, lampFragmentLight, 0xd1b90bb006705eaeuL),
        "hole" to MetalProgram(fullVertex, holeFragment, 0xdd0bd1a603ab1f8buL),
        "picture" to MetalProgram(fullVertex, pictureFragmentLight, 0x281f020f768cd479uL),
        "spark" to MetalProgram(sparkVertex, sparkFragment, 0x9e3e9313d0e4bf82uL),
    )
}
