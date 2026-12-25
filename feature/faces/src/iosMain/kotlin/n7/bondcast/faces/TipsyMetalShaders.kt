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

    private val full = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xb4a75ada531e142buL),
    )

    private val light = mapOf(
        "copy" to MetalProgram(fullVertex, copyFragment, 0xb4a75ada531e142buL),
    )
}
