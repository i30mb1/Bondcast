package n7.bondcast.ui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import n7.bondcast.feature.stream.R

/**
 * Держит приложение живым, пока человек входит в браузере: через минуту в фоне Android замораживает процесс, и ответ на
 * 127.0.0.1:8081 принять было бы некому. Служба короткая — без особых разрешений, но не дольше трёх минут.
 */
internal class LoginService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = getString(R.string.stream_donations_login)
        val channel = NotificationChannel(CHANNEL_ID, title, NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_login_notification)
            .setContentTitle(title)
            .setOngoing(true)
            // к той же вкладке: она в нашей задаче
            .setContentIntent(PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE))
            .build()
        // короткие службы появились в Android 14, раньше типа у службы могло не быть
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        return START_NOT_STICKY
    }

    /** Три минуты вышли: не остановиться — система сочтёт приложение зависшим. */
    override fun onTimeout(startId: Int) = stopSelf()

    companion object {
        private const val CHANNEL_ID = "login"

        /** Единица — у службы эфира. */
        private const val NOTIFICATION_ID = 2

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LoginService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LoginService::class.java))
        }
    }
}
