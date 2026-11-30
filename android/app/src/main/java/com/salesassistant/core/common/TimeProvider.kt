package com.salesassistant.core.common

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Injectable clock so time-dependent logic (reminders, "today") is testable. */
interface TimeProvider {
    fun now(): Instant
    fun zone(): ZoneId
    fun nowMillis(): Long = now().toEpochMilli()
}

@Singleton
class SystemTimeProvider @Inject constructor() : TimeProvider {
    override fun now(): Instant = Clock.systemUTC().instant()
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

class FixedTimeProvider(var instant: Instant, private val zoneId: ZoneId) : TimeProvider {
    override fun now(): Instant = instant
    override fun zone(): ZoneId = zoneId
}
