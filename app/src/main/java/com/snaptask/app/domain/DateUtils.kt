package com.snaptask.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object DateUtils {

    val zone: ZoneId
        get() = ZoneId.systemDefault()

    fun toLocalDate(epochMillis: Long): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

    fun startOfDay(date: LocalDate): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()
}
