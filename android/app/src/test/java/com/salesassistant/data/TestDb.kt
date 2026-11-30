package com.salesassistant.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.salesassistant.core.common.FixedTimeProvider
import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.PhoneNumbers
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.CallEntity
import com.salesassistant.core.database.CustomerEntity
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.CallSource
import com.salesassistant.domain.model.CallStatus
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.CustomerSource
import com.salesassistant.domain.model.CustomerStatus
import com.salesassistant.domain.model.ProcessingStatus
import java.time.Instant
import java.time.ZoneId

object TestDb {
    val context: Context get() = ApplicationProvider.getApplicationContext()
    fun create(): AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    fun time(iso: String = "2026-11-29T10:00:00Z") = FixedTimeProvider(Instant.parse(iso), ZoneId.of("Asia/Kolkata"))
    suspend fun prefs(): UserPreferencesRepository = UserPreferencesRepository(context).also { p ->
        p.clearAll(); p.update { it.copy(timezone = "Asia/Kolkata") }
    }

    fun customer(name: String, phone: String?, id: String = Ids.newId(), demo: Boolean = false) = CustomerEntity(
        id, name, phone, PhoneNumbers.normalize(phone), null, null, null, null, null, CustomerStatus.NEW, emptyList(), null, null, null,
        if (demo) CustomerSource.DEMO else CustomerSource.MANUAL, demo, null, null, 0, 0,
    )

    fun call(customerId: String?, phone: String?, start: Long, duration: Long?, id: String = Ids.newId()) = CallEntity(
        id, customerId, phone, PhoneNumbers.normalize(phone), CallType.INCOMING, CallStatus.ANSWERED, start, duration?.let { start + it * 1000 },
        duration, CallSource.CALL_LOG, null, ProcessingStatus.NONE, false, null, start,
    )
}
