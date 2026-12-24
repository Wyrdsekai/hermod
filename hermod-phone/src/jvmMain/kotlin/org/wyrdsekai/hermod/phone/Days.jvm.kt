package org.wyrdsekai.hermod.phone

import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId

internal actual fun dayIn(zone: String, at: Long): String? = try { Instant.ofEpochMilli(at).atZone(ZoneId.of(zone)).toLocalDate().toString() } catch (e: DateTimeException) { null }
