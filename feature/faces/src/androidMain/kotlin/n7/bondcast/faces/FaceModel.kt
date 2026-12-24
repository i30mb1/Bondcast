package n7.bondcast.faces

import android.graphics.Bitmap
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Модель в своём потоке. Одна на все контексты GL: открыть её дольше, чем разобрать кадр. Занята — кадр пропускается. */
internal class FaceModel(
    private val finder: () -> FaceFinder,
    private val onFaces: (faces: List<Face>, timeNs: Long) -> Unit,
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
) {
    private val isBusy = AtomicBoolean(false)
    private var bitmap: Bitmap? = null

    /** Живёт в потоке модели: звать её можно только с того, который открыл. */
    private var opened: FaceFinder? = null

    /** @param scale во сколько раз кадр крупнее картинки. @param shoot снять картинку в [picture]; null — разбирать нечего. */
    fun offer(scale: Float, timeNs: Long, shoot: () -> Bitmap?) {
        if (!isBusy.compareAndSet(false, true)) return
        var isHanded = false
        try {
            val picture = shoot() ?: return
            worker.execute { find(picture, scale, timeNs) }
            isHanded = true
        } finally {
            // сорвалось здесь — следующий показ всё равно должен найти лицо
            if (!isHanded) isBusy.set(false)
        }
    }

    /** Одна на все кадры. Трогать только внутри [offer]: в остальное время её читает модель. */
    fun picture(width: Int, height: Int): Bitmap = bitmap?.takeIf { it.width == width && it.height == height }
        ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap = it }

    private fun find(picture: Bitmap, scale: Float, timeNs: Long) {
        try {
            onFaces((opened ?: finder().also { opened = it }).find(picture, timeNs).map { it.scaled(scale) }, timeNs)
        } catch (e: Throwable) {
            // и Error: библиотека может не загрузиться, памяти — не хватить. Показ отменится сам, а эфир ронять нельзя
            Log.w("FaceModel", "модель не разобрала кадр", e)
        } finally {
            isBusy.set(false)
        }
    }
}
