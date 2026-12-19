package n7.bondcast.camerax

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.camera.core.Camera
import androidx.camera.core.CameraState

/**
 * Поднимает камеру, которую система закрыла, пока приложения не было на экране: вне эфира это
 * происходит через несколько секунд в фоне, в эфире — если камеру забрало другое приложение. Сам
 * CameraX её не открывает заново, и на экране остаётся застывший кадр.
 */
internal class CameraRevival(
    context: Context,
    private val camera: () -> Camera?,
    private val revive: () -> Unit,
) : Application.ActivityLifecycleCallbacks {

    private val application = context.applicationContext as Application

    fun start() {
        stop()
        application.registerActivityLifecycleCallbacks(this)
    }

    fun stop() {
        application.unregisterActivityLifecycleCallbacks(this)
    }

    // не onStarted: до возвращения на экран система камеру ещё не даёт
    override fun onActivityResumed(activity: Activity) {
        val state = camera()?.cameraInfo?.cameraState?.value ?: return
        if (!state.isDead()) return
        Log.i("CameraXSource", "камера закрыта системой, открываем заново: $state")
        revive()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?): Unit = Unit
    override fun onActivityStarted(activity: Activity): Unit = Unit
    override fun onActivityPaused(activity: Activity): Unit = Unit
    override fun onActivityStopped(activity: Activity): Unit = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle): Unit = Unit
    override fun onActivityDestroyed(activity: Activity): Unit = Unit
}

/** Открывающуюся без ошибки не трогаем: пересборка только задержит картинку. */
internal fun CameraState.isDead(): Boolean =
    error != null || type != CameraState.Type.OPEN && type != CameraState.Type.OPENING
