package n7.bondcast.ui

import platform.Foundation.NSCalendar
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.dateWithTimeIntervalSince1970

public actual fun shortMoment(atMs: Long): String {
    val date = NSDate.dateWithTimeIntervalSince1970(atMs / 1_000.0)
    val format = NSDateFormatter().apply {
        if (NSCalendar.currentCalendar.isDateInToday(date)) {
            dateStyle = NSDateFormatterNoStyle
            timeStyle = NSDateFormatterShortStyle
        } else {
            setLocalizedDateFormatFromTemplate("dMMM")
        }
    }
    return format.stringFromDate(date)
}
