package n7.bondcast.alerts

import n7.bondcast.logging.Log

/** Имён, сумм и текста в журнале нет: его прикладывают к жалобам. */
internal class DonationDeskWithLogging(private val origin: DonationDesk) : DonationDesk by origin {

    override fun replay(id: Long) {
        Log.i(TAG, "стример повторяет донат $id")
        origin.replay(id)
    }

    override fun skip() {
        Log.i(TAG, "стример пропускает донат")
        origin.skip()
    }

    override fun stop() {
        Log.i(TAG, "стример нажал «Стоп»")
        origin.stop()
    }

    private companion object {
        const val TAG = "Donations"
    }
}
