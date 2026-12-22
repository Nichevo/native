package com.nativefinds.app.data

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** When a photo was taken, from its EXIF text ("2026:01:31 14:05:09", with "+13:00" if the camera recorded it). */
object ExifDate {
    private val format = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")

    /** Milliseconds since 1970, or null if it's missing, unreadable or later than [now]. */
    fun parse(dateTime: String?, offset: String?, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): Long? {
        val local = runCatching { LocalDateTime.parse(dateTime.orEmpty().trim(), format) }.getOrNull() ?: return null
        val at: Instant = runCatching { local.toInstant(ZoneOffset.of(offset.orEmpty().trim())) }.getOrNull()
            ?: local.atZone(zone).toInstant()
        return at.toEpochMilli().takeIf { it in 1..now }
    }
}
