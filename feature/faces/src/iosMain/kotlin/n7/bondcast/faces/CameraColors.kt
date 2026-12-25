package n7.bondcast.faces

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.reinterpret
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCompare
import platform.CoreFoundation.kCFCompareEqualTo
import platform.CoreVideo.CVBufferCopyAttachment
import platform.CoreVideo.CVPixelBufferGetHeight
import platform.CoreVideo.CVPixelBufferGetPixelFormatType
import platform.CoreVideo.CVPixelBufferGetWidth
import platform.CoreVideo.CVPixelBufferRef
import platform.CoreVideo.kCVImageBufferYCbCrMatrixKey
import platform.CoreVideo.kCVImageBufferYCbCrMatrix_ITU_R_601_4
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8BiPlanarFullRange
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange

/** Как камера пишет цвет: яркость отдельно, цвет — один на четыре точки. Те же правила, что у оверлеев, см. OverlayStamp.swift. */
internal data class CameraColors(val isFullRange: Boolean, val isBt601: Boolean) {

    /** Числа для [CameraShaders], по порядку их структуры. */
    fun numbers(): FloatArray = floatArrayOf(
        if (isBt601) .299f else .2126f,
        if (isBt601) .114f else .0722f,
        if (isFullRange) 0f else 16 / 255f,
        if (isFullRange) 1f else 219 / 255f,
        if (isFullRange) 1f else 224 / 255f,
    )

    companion object {
        /** null — такой кадр не умеем: другой формат или нечётная сторона, а цвет один на две точки. */
        @OptIn(ExperimentalForeignApi::class)
        fun of(frame: CVPixelBufferRef): CameraColors? {
            val isFullRange = when (CVPixelBufferGetPixelFormatType(frame)) {
                kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange -> false
                kCVPixelFormatType_420YpCbCr8BiPlanarFullRange -> true
                else -> return null
            }
            if (CVPixelBufferGetWidth(frame) % 2u != 0uL || CVPixelBufferGetHeight(frame) % 2u != 0uL) return null
            val matrix = CVBufferCopyAttachment(frame, kCVImageBufferYCbCrMatrixKey, null) ?: return CameraColors(isFullRange, isBt601 = false)
            val isBt601 = CFStringCompare(matrix.reinterpret(), kCVImageBufferYCbCrMatrix_ITU_R_601_4, 0u) == kCFCompareEqualTo
            CFRelease(matrix)
            return CameraColors(isFullRange, isBt601)
        }
    }
}

/**
 * Кадр камеры в RGB и обратно. Здесь же, и больше нигде, переворот: у камеры строка 0 верхняя, у эффекта нижняя.
 *
 * Обратно пересчитываем только то, что эффект поменял: где RGB остался прежним, точка возвращается той же, что пришла от камеры. Иначе
 * с началом показа весь кадр чуть сдвинулся бы в цвете.
 */
internal object CameraShaders {

    private const val TEXT = """#include <metal_stdlib>
using namespace metal;

struct Colors { float kr; float kb; float zero; float luma; float chroma; };

vertex float4 cameraVertex(uint i [[vertex_id]])
{
    return float4(float2(float((i << 1) & 2), float(i & 2)) * 2.0 - 1.0, 0.0, 1.0);
}

static float brightness(float3 c, constant Colors& k) { return dot(c, float3(k.kr, 1.0 - k.kr - k.kb, k.kb)); }

static float toY(float3 c, constant Colors& k) { return k.zero + brightness(c, k) * k.luma; }

static float2 toCbCr(float3 c, constant Colors& k)
{
    return 128.0 / 255.0 + float2((c.b - brightness(c, k)) / (2.0 - 2.0 * k.kb), (c.r - brightness(c, k)) / (2.0 - 2.0 * k.kr)) * k.chroma;
}

static float same(float3 was, float3 now)
{
    float3 d = abs(now - was);
    return 1.0 - saturate(max(d.r, max(d.g, d.b)) * 16.0);
}

fragment float4 cameraToRgb(float4 at [[position]], constant Colors& k [[buffer(0)]], texture2d<float> luma [[texture(0)]], texture2d<float> chroma [[texture(1)]], sampler s [[sampler(0)]])
{
    float2 size = float2(luma.get_width(), luma.get_height());
    float2 p = float2(at.x, size.y - at.y);
    float y = (luma.read(uint2(p)).r - k.zero) / k.luma;
    float2 c = (chroma.sample(s, p / size).rg - 128.0 / 255.0) / k.chroma;
    float r = y + (2.0 - 2.0 * k.kr) * c.y;
    float b = y + (2.0 - 2.0 * k.kb) * c.x;
    float g = (y - k.kr * r - k.kb * b) / (1.0 - k.kr - k.kb);
    return float4(saturate(float3(r, g, b)), 1.0);
}

fragment float4 cameraToLuma(float4 at [[position]], constant Colors& k [[buffer(0)]], texture2d<float> luma [[texture(0)]], texture2d<float> was [[texture(2)]], texture2d<float> now [[texture(3)]])
{
    uint2 p = uint2(at.xy);
    uint2 q = uint2(p.x, now.get_height() - 1 - p.y);
    float3 a = was.read(q).rgb;
    float3 b = now.read(q).rgb;
    return float4(toY(b, k) + (luma.read(p).r - toY(a, k)) * same(a, b));
}

fragment float4 cameraToChroma(float4 at [[position]], constant Colors& k [[buffer(0)]], texture2d<float> chroma [[texture(1)]], texture2d<float> was [[texture(2)]], texture2d<float> now [[texture(3)]], sampler s [[sampler(0)]])
{
    uint2 p = uint2(at.xy);
    float2 uv = at.xy / float2(chroma.get_width(), chroma.get_height());
    uv.y = 1.0 - uv.y;
    float3 a = was.sample(s, uv).rgb;
    float3 b = now.sample(s, uv).rgb;
    return float4(toCbCr(b, k) + (chroma.read(p).rg - toCbCr(a, k)) * same(a, b), 0.0, 1.0);
}
"""

    val vertex = MetalStage(TEXT, "cameraVertex")
    val toRgb = MetalStage(TEXT, "cameraToRgb")
    val toLuma = MetalStage(TEXT, "cameraToLuma")
    val toChroma = MetalStage(TEXT, "cameraToChroma")

    const val LUMA = 0
    const val CHROMA = 1

    /** RGB того же кадра до эффекта и после. */
    const val WAS = 2
    const val NOW = 3
}
