package org.wyrdsekai.hermod.phone

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeZoneWithName

internal actual fun dayIn(zone: String, at: Long): String? {
    val place = NSTimeZone.timeZoneWithName(zone) ?: return null
    val writes = NSDateFormatter()
    writes.locale = NSLocale(localeIdentifier = "en_US_POSIX") // whatever calendar and digits the phone is set to
    writes.timeZone = place
    writes.dateFormat = "yyyy-MM-dd"
    return writes.stringFromDate(NSDate.dateWithTimeIntervalSince1970(at / 1000.0))
}
