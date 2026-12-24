package org.wyrdsekai.hermod.phone

/**
 * The day of a moment, as `2026-03-03`, by the calendar and the clock of a place: every phone's own system knows these.
 *
 * @param zone such as `Europe/Berlin`
 * @return nothing where the system does not know that place
 */
internal expect fun dayIn(zone: String, at: Long): String?
