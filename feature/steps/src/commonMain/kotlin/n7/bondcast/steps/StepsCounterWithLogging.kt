package n7.bondcast.steps

import n7.bondcast.logging.Log

internal class StepsCounterWithLogging(
    private val origin: StepsCounter,
) : StepsCounter by origin {

    override fun start() {
        Log.i(TAG, "start available=${origin.available}")
        origin.start()
    }

    override fun stop() {
        Log.i(TAG, "stop raw=${origin.rawSteps.value} status=${origin.status.value}")
        origin.stop()
    }

    private companion object {
        const val TAG = "StepsCounter"
    }
}
