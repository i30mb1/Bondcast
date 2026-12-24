package n7.bondcast.faces

import android.graphics.Bitmap

/** Ищет лица в кадре камеры. Зовут с одного потока; [find] ждёт ответа модели. */
public interface FaceFinder : AutoCloseable {

    /**
     * @param frame стоит прямо: поворот камеры уже снят
     * @param timeNs время кадра, только растёт
     * @return точки в пикселях [frame]
     */
    public fun find(frame: Bitmap, timeNs: Long): List<Face>
}
