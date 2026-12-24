package n7.bondcast.rewards

import n7.bondcast.logging.Log

internal class RewardDeskWithLogging(private val origin: RewardDesk) : RewardDesk by origin {

    override fun refund(orderId: String) {
        Log.i(TAG, "стример возвращает баллы за $orderId")
        origin.refund(orderId)
    }

    private companion object {
        const val TAG = "Rewards"
    }
}
