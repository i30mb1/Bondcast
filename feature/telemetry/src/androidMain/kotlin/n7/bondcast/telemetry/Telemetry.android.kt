package n7.bondcast.telemetry

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.BatteryManager
import android.os.Build
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.io.files.Path
import n7.bondcast.home.HomeRoute
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.thermal.ThermalMonitor

public fun telemetry(context: Context, settings: SettingsRepository, thermal: ThermalMonitor, homeRoute: HomeRoute): Telemetry {
    val app = context.applicationContext
    return TelemetryImpl(
        settings = settings.settings,
        // не кэш: его система чистит сама. И мимо резервных копий — данным там делать нечего
        files = TelemetryFiles(Path(app.noBackupFilesDir.path, "telemetry")),
        api = TelemetryApiWithLogging(
            TelemetryApiWithHomeAddress(TelemetryApiImpl(HttpClient(OkHttp) { telemetryDefaults() }, System::currentTimeMillis), homeRoute),
        ),
        app = appInfo(app),
        thermal = thermal,
        power = batteryMonitor(app),
    )
}

private fun appInfo(context: Context): AppInfo {
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    return AppInfo(
        version = info?.versionName.orEmpty(),
        code = info?.longVersionCode?.toInt() ?: 0,
        debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
        os = "android",
        osVersion = Build.VERSION.RELEASE,
        model = Build.MODEL,
    )
}

private fun batteryMonitor(context: Context) = PowerMonitor {
    val battery = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    flow {
        while (true) {
            val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            // не умеет — отдаёт Integer.MIN_VALUE
            if (percent in 0..100) emit(PowerState(percent, battery.isCharging))
            delay(POWER_POLL_MS)
        }
    }
}
