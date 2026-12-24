package n7.bondcast.telemetry

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.BatteryManager
import android.os.Build
import android.telephony.TelephonyManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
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
        cellular = cellularMonitor(app),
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

/** Android 13+: нужно READ_BASIC_PHONE_STATE, его дают без вопроса. Раньше такого разрешения не было, и поколение неизвестно. */
private fun cellularMonitor(context: Context) = CellularMonitor {
    val telephony = context.getSystemService(TelephonyManager::class.java)
    flow {
        while (true) {
            emit(telephony?.generation())
            delay(CELLULAR_POLL_MS)
        }
    }.distinctUntilChanged()
}

/** 5G поверх вышки 4G телефон называет LTE: так сеть и устроена. */
@SuppressLint("MissingPermission")
private fun TelephonyManager.generation(): CellularGeneration? = when (runCatching { dataNetworkType }.getOrNull()) {
    TelephonyManager.NETWORK_TYPE_GPRS,
    TelephonyManager.NETWORK_TYPE_EDGE,
    TelephonyManager.NETWORK_TYPE_GSM,
    -> CellularGeneration.G2

    TelephonyManager.NETWORK_TYPE_UMTS,
    TelephonyManager.NETWORK_TYPE_HSDPA,
    TelephonyManager.NETWORK_TYPE_HSUPA,
    TelephonyManager.NETWORK_TYPE_HSPA,
    TelephonyManager.NETWORK_TYPE_HSPAP,
    TelephonyManager.NETWORK_TYPE_TD_SCDMA,
    -> CellularGeneration.G3

    TelephonyManager.NETWORK_TYPE_LTE -> CellularGeneration.G4

    TelephonyManager.NETWORK_TYPE_NR -> CellularGeneration.G5

    else -> null
}
