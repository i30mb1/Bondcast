package n7.bondcast.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.io.files.Path
import n7.bondcast.home.HomeRoute
import n7.bondcast.settings.SettingsRepository
import n7.bondcast.thermal.ThermalMonitor
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceBatteryState
import platform.posix.uname
import platform.posix.utsname
import kotlin.experimental.ExperimentalNativeApi
import kotlin.math.roundToInt
import kotlin.time.Clock

public fun telemetry(settings: SettingsRepository, thermal: ThermalMonitor, homeRoute: HomeRoute): Telemetry {
    // не Caches: его система чистит сама
    val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
    val dir = "$support/telemetry"
    val http = HttpClient(Darwin) { telemetryDefaults() }
    return TelemetryImpl(
        settings = settings.settings,
        files = TelemetryFiles(Path(dir.also(::keepOutOfBackup))),
        api = TelemetryApiWithLogging(
            TelemetryApiWithHomeAddress(TelemetryApiImpl(http) { Clock.System.now().toEpochMilliseconds() }, homeRoute),
        ),
        app = appInfo(),
        thermal = thermal,
        power = batteryMonitor,
    )
}

/** В резервной копии iCloud этим данным делать нечего. */
@OptIn(ExperimentalForeignApi::class)
private fun keepOutOfBackup(dir: String) {
    NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    NSURL.fileURLWithPath(dir).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
}

@OptIn(ExperimentalNativeApi::class)
private fun appInfo(): AppInfo {
    val info = NSBundle.mainBundle.infoDictionary
    return AppInfo(
        version = info?.get("CFBundleShortVersionString") as? String ?: "",
        code = (info?.get("CFBundleVersion") as? String)?.toIntOrNull() ?: 0,
        debug = Platform.isDebugBinary,
        os = "ios",
        osVersion = UIDevice.currentDevice.systemVersion,
        model = machine(),
    )
}

/** «iPhone17,1»: UIDevice.model говорит просто «iPhone». */
@OptIn(ExperimentalForeignApi::class)
private fun machine(): String = memScoped {
    val names = alloc<utsname>()
    uname(names.ptr)
    names.machine.toKString()
}

private val batteryMonitor = PowerMonitor {
    flow {
        val device = UIDevice.currentDevice
        device.batteryMonitoringEnabled = true
        while (true) {
            val level = device.batteryLevel
            // -1 — неизвестно, так всегда в симуляторе
            if (level >= 0f) {
                val charging = device.batteryState.let {
                    it == UIDeviceBatteryState.UIDeviceBatteryStateCharging || it == UIDeviceBatteryState.UIDeviceBatteryStateFull
                }
                emit(PowerState((level * 100).roundToInt(), charging))
            }
            delay(POWER_POLL_MS)
        }
        // UIDevice — только с главного потока
    }.flowOn(Dispatchers.Main)
}
