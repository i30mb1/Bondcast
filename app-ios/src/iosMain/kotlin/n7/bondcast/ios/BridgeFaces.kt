package n7.bondcast.ios

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.reinterpret
import n7.bondcast.faces.FacePainter
import n7.bondcast.faces.FaceSight
import n7.bondcast.faces.play
import n7.bondcast.memes.FaceStage
import platform.CoreVideo.CVPixelBufferRef
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillResignActiveNotification

/**
 * Эффекты на лицах: мост ищет лица и показывает кадры основной камеры, рисует общий с Android код.
 *
 * Отдельно от [MediaBridge], как и [BridgeSecondCamera]: мост может этого не уметь — тогда такой мем не сыграет и баллы вернутся.
 */
public interface BridgeFaces {

    /** Кому отдавать кадры. Зовут один раз, на старте. */
    public fun setFaceEffects(effects: FaceEffects)

    /**
     * Снять копию кадра для модели, сразу. Поток камеры, изнутри [FaceEffects.draw].
     *
     * @param frame тот же CVPixelBuffer. @return false — не вышло, кадр пропускаем.
     */
    @OptIn(ExperimentalForeignApi::class)
    public fun snapFaces(frame: COpaquePointer, timeMs: Long): Boolean

    /**
     * Разобрать последнюю копию. Свой поток, по одному вызову за раз; первый раз модель ещё и открывается.
     *
     * @param points память под Float: [maxFaces] лиц по 478 точек, у каждой x, y вниз и глубина в пикселях кадра.
     * @return сколько лиц записано, −1 — сорвалось.
     */
    @OptIn(ExperimentalForeignApi::class)
    public fun findFaces(points: COpaquePointer, maxFaces: Int): Int
}

/** Рисует эффект в кадре камеры. Без показа ничего не делает. */
public interface FaceEffects {

    /**
     * Каждый кадр основной камеры, до врезки и оверлеев. Возвращается, когда кадром уже можно пользоваться; не бросает.
     *
     * @param frame CVPixelBuffer: останется как есть или вернётся с эффектом. @param timeNs время кадра.
     */
    @OptIn(ExperimentalForeignApi::class)
    public fun draw(frame: COpaquePointer, timeNs: Long)
}

/** null — мост лиц искать не умеет. Главный поток. */
@OptIn(ExperimentalForeignApi::class)
internal fun faceStage(bridge: MediaBridge): FaceStage? {
    val faces = bridge as? BridgeFaces ?: return null
    val painter = FacePainter(
        object : FaceSight {
            override fun snap(frame: CVPixelBufferRef, timeMs: Long) = faces.snapFaces(frame, timeMs)
            override fun find(points: CPointer<FloatVar>, maxFaces: Int) = faces.findFaces(points, maxFaces)
        },
    )
    faces.setFaceEffects(
        object : FaceEffects {
            override fun draw(frame: COpaquePointer, timeNs: Long) = painter.draw(frame.reinterpret(), timeNs)
        },
    )
    // без очереди: система ждёт, пока вернёмся, и чип успевает закончить начатый кадр
    for ((name, isAway) in listOf(
        UIApplicationWillResignActiveNotification to true,
        UIApplicationDidEnterBackgroundNotification to true,
        UIApplicationDidBecomeActiveNotification to false,
    )) NSNotificationCenter.defaultCenter.addObserverForName(name, null, null) { painter.setAway(isAway) }
    return FaceStage { meme, onStarted -> painter.play(meme.look, meme.everyone, meme.parts, onStarted) }
}
