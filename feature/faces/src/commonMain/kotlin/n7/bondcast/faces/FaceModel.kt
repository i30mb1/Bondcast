package n7.bondcast.faces

import n7.bondcast.logging.Log
import kotlin.concurrent.atomics.AtomicBoolean

/**
 * Модель в своём потоке. Одна на все камеры: открыть её дольше, чем разобрать кадр. Занята — кадр пропускается.
 *
 * @param P картинка, которую понимает модель платформы
 * @param open открыть модель; что вернётся — разбор одной картинки с точками в её пикселях. Зовут в потоке модели, как и сам разбор:
 * некоторые модели живут только в том, где открыты.
 * @param onFaces лица в пикселях кадра
 * @param run выполнить в потоке модели, он один и тот же
 */
internal class FaceModel<P : Any>(
    private val open: () -> (picture: P, timeNs: Long) -> List<Face>,
    private val onFaces: (faces: List<Face>, timeNs: Long) -> Unit,
    private val run: (work: () -> Unit) -> Unit,
) {
    private val isBusy = AtomicBoolean(false)

    /** Одна на все кадры. Трогать только внутри [offer]: в остальное время её читает модель. */
    private var picture: P? = null
    private var opened: ((picture: P, timeNs: Long) -> List<Face>)? = null

    /**
     * @param scale во сколько раз кадр крупнее картинки: [ModelSize.scale].
     * @param shoot снять картинку сейчас же, лучше в прошлую: её уже разобрали. Прошлая бывает другого размера. null — разбирать нечего.
     */
    fun offer(scale: Float, timeNs: Long, shoot: (last: P?) -> P?) {
        if (!isBusy.compareAndSet(expectedValue = false, newValue = true)) return
        var isHanded = false
        try {
            val shot = shoot(picture) ?: return
            picture = shot
            run { find(shot, scale, timeNs) }
            isHanded = true
        } finally {
            // сорвалось здесь — следующий показ всё равно должен найти лицо
            if (!isHanded) isBusy.store(false)
        }
    }

    private fun find(picture: P, scale: Float, timeNs: Long) {
        try {
            onFaces((opened ?: open().also { opened = it })(picture, timeNs).map { it.scaled(scale) }, timeNs)
        } catch (e: Throwable) {
            // и Error: библиотека может не загрузиться, памяти — не хватить. Показ отменится сам, а эфир ронять нельзя
            Log.w("FaceModel", "модель не разобрала кадр", e)
        } finally {
            isBusy.store(false)
        }
    }
}

/** Размер картинки для модели: уменьшенный кадр той же формы. */
internal class ModelSize(private val fullWidth: Int, private val fullHeight: Int) {

    val width: Int
    val height: Int

    init {
        val shrink = minOf(1f, LONG_SIDE / maxOf(fullWidth, fullHeight).toFloat())
        width = (fullWidth * shrink).toInt()
        height = (fullHeight * shrink).toInt()
    }

    /** Во сколько раз кадр крупнее. */
    val scale: Float get() = fullWidth.toFloat() / width

    fun isFor(fullWidth: Int, fullHeight: Int): Boolean = fullWidth == this.fullWidth && fullHeight == this.fullHeight

    private companion object {
        /** Хватает лицу в сотню точек, а копировать вдвое меньше, чем 720p. */
        const val LONG_SIDE = 960f
    }
}
