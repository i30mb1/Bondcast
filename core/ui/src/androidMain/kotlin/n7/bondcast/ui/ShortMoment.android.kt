package n7.bondcast.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

public actual fun shortMoment(atMs: Long): String {
    val locale = Locale.getDefault()
    val format = if (DateUtils.isToday(atMs)) {
        // этот, в отличие от остальных, помнит, 24 часа у телефона или 12
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale)
    } else {
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale)
    }
    return format.format(Date(atMs))
}
