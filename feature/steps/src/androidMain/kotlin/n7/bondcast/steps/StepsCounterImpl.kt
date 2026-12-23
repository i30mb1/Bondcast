package n7.bondcast.steps

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

public fun stepsCounter(context: Context): StepsCounter = StepsCounterWithLogging(StepsCounterImpl(context))

internal class StepsCounterImpl(private val context: Context) :
    StepsCounter,
    SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)

    private val _rawSteps = MutableStateFlow(0)

    override val rawSteps: StateFlow<Int> = _rawSteps.asStateFlow()
    override val available: Boolean = sensor != null

    private val _status = MutableStateFlow(if (available) StepsStatus.CHECKING else StepsStatus.NO_SENSOR)
    override val status: StateFlow<StepsStatus> = _status.asStateFlow()

    private var listening = false

    override fun start() {
        val sensor = sensor ?: return
        if (listening) return
        // без разрешения датчик молчит, и в эфире висел бы ноль
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            _status.value = StepsStatus.NO_ACCESS
            return
        }
        // NORMAL, а не FASTEST: датчик всё равно шлёт событие на шаг, а телефон в эфире и так
        // на пределе по батарее и нагреву — лишние пробуждения тут ничего не дают
        listening = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        _status.value = if (listening) StepsStatus.READY else StepsStatus.NO_SENSOR
    }

    override fun stop() {
        if (!listening) return
        sensorManager.unregisterListener(this)
        listening = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_STEP_COUNTER) return
        _rawSteps.value = event.values.firstOrNull()?.toInt() ?: return
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int): Unit = Unit
}
