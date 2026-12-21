package n7.bondcast.camerax

import android.util.Range
import androidx.camera.core.CameraInfo
import androidx.camera.core.Preview
import androidx.camera.video.VideoCapture
import io.github.thibaultbee.streampack.core.elements.sources.video.VideoSourceConfig

/**
 * Частота кадров, которую камера отдаёт кодеру.
 *
 * Кодер выдаёт ровно столько кадров, сколько дала камера: KEY_FRAME_RATE ему только подсказка. Поэтому, если камера снимает
 * 30 вместо заданных 24, на каждый кадр приходится на 20 % меньше бит. Без диапазона CameraX берёт частоту шаблона камеры, а
 * у записи (VideoCapture) это обычно ровные 30 к/с. Прогулка 20.12.2026 шла на ровных 30 при «fps 24» в данных об эфире.
 */
internal data class FpsRange(val lower: Int, val upper: Int)

/**
 * Диапазон под целевую частоту [fps] из поддерживаемых камерой.
 *
 * Порядок важен именно из-за 24 к/с: жёсткий [24,24] есть не у всех сенсоров, а «просто содержащий 24» диапазон вроде
 * [7,30] или [15,30] — плавающий, и на свету камера в нём уедет к 30. Поэтому сначала жёсткая фиксация, потом диапазон с
 * ВЕРХНЕЙ границей ровно в целевой fps (там 24 — это потолок, ниже автоэкспозиция опускается только в темноте), и лишь в
 * последнюю очередь любой подходящий.
 */
internal fun pickFpsRange(fps: Int, supported: List<FpsRange>): FpsRange? =
    supported.firstOrNull { it.lower == fps && it.upper == fps }
        ?: supported.firstOrNull { it.upper == fps }
        ?: supported.firstOrNull { fps in it.lower..it.upper }

/** Диапазон для одиночной камеры: его ставят на всю сессию, и камера обязана его держать. null — камера такого не умеет. */
internal fun CameraInfo.pickFrameRateRange(fps: Int): Range<Int>? {
    val ranges = runCatching { supportedFrameRateRanges }.getOrNull() ?: return null
    val picked = pickFpsRange(fps, ranges.map { FpsRange(it.lower, it.upper) }) ?: return null
    return Range(picked.lower, picked.upper)
}

/**
 * Частота для двух камер разом (PiP). Диапазон сессии там поставить негде: CameraX собирает её сам из use-case'ов, поэтому
 * частоту просим у каждого из них. Это просьба, а не требование: CameraX возьмёт ближайшую, которую пара камер умеет, и бинд
 * из-за неё не упадёт. Без неё PiP шёл бы на 30 к/с шаблона VideoCapture.
 */
internal fun pipTargetFrameRate(fps: Int?, picked: Range<Int>?): Range<Int>? = picked ?: fps?.let { Range(it, it) }

internal fun VideoCapture.Builder<*>.withFrameRate(range: Range<Int>?) = apply { if (range != null) setTargetFrameRate(range) }

internal fun Preview.Builder.withFrameRate(range: Range<Int>?) = apply { if (range != null) setTargetFrameRate(range) }

/**
 * Камеру надо пересобрать, потому что поменялась только частота. Смену размера StreamPack пересобирает сам (новая
 * поверхность, а с ней и бинд), а одну частоту лишь передаёт в configure — и камера продолжала бы снимать с прежней:
 * после «Эксперта» с 60 к/с новичок шёл бы не на 24.
 */
internal fun fpsChangedOnly(old: VideoSourceConfig?, new: VideoSourceConfig): Boolean =
    old != null && old.fps != new.fps && old.resolution == new.resolution && old.dynamicRangeProfile == new.dynamicRangeProfile
