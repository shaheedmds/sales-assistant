package com.salesassistant.di

import android.content.Context
import androidx.room.Room
import com.salesassistant.core.common.SystemTimeProvider
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.security.DatabasePassphrase
import com.salesassistant.core.security.EncryptedTokenStore
import com.salesassistant.core.security.KeystoreCipher
import com.salesassistant.core.security.SecretCipher
import com.salesassistant.core.security.TokenStore
import com.salesassistant.data.local.calendar.AndroidCalendarDataSource
import com.salesassistant.data.local.calendar.CalendarDataSource
import com.salesassistant.data.local.calllog.AndroidCallLogDataSource
import com.salesassistant.data.local.calllog.CallLogDataSource
import com.salesassistant.data.local.contacts.AndroidContactsDataSource
import com.salesassistant.data.local.contacts.ContactsDataSource
import com.salesassistant.data.local.recordings.AndroidAudioMetadataReader
import com.salesassistant.data.local.recordings.AudioMetadataReader
import com.salesassistant.data.local.recordings.DocumentAccess
import com.salesassistant.data.local.recordings.SafDocumentAccess
import com.salesassistant.data.repository.ActionRepositoryImpl
import com.salesassistant.data.repository.CallRepositoryImpl
import com.salesassistant.data.repository.CustomerRepositoryImpl
import com.salesassistant.data.repository.InsightRepositoryImpl
import com.salesassistant.data.repository.RecordingRepositoryImpl
import com.salesassistant.data.repository.ReminderRepositoryImpl
import com.salesassistant.domain.repository.ActionRepository
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CallRepository
import com.salesassistant.domain.repository.CustomerRepository
import com.salesassistant.domain.repository.InsightRepository
import com.salesassistant.domain.repository.RecordingRepository
import com.salesassistant.domain.repository.ReminderRepository
import com.salesassistant.reminders.AlarmScheduler
import com.salesassistant.reminders.AndroidAlarmScheduler
import com.salesassistant.workers.WorkScheduler
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context, passphrase: DatabasePassphrase): AppDatabase {
        System.loadLibrary("sqlcipher")
        return Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .openHelperFactory(SupportOpenHelperFactory(passphrase.get()))
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {
    @Binds abstract fun time(impl: SystemTimeProvider): TimeProvider
    @Binds abstract fun cipher(impl: KeystoreCipher): SecretCipher
    @Binds abstract fun tokens(impl: EncryptedTokenStore): TokenStore
    @Binds abstract fun contacts(impl: AndroidContactsDataSource): ContactsDataSource
    @Binds abstract fun callLog(impl: AndroidCallLogDataSource): CallLogDataSource
    @Binds abstract fun docs(impl: SafDocumentAccess): DocumentAccess
    @Binds abstract fun audio(impl: AndroidAudioMetadataReader): AudioMetadataReader
    @Binds abstract fun calendar(impl: AndroidCalendarDataSource): CalendarDataSource
    @Binds abstract fun alarms(impl: AndroidAlarmScheduler): AlarmScheduler
    @Binds abstract fun scheduler(impl: WorkScheduler): BackgroundScheduler
    @Binds abstract fun customers(impl: CustomerRepositoryImpl): CustomerRepository
    @Binds abstract fun calls(impl: CallRepositoryImpl): CallRepository
    @Binds abstract fun recordings(impl: RecordingRepositoryImpl): RecordingRepository
    @Binds abstract fun insights(impl: InsightRepositoryImpl): InsightRepository
    @Binds abstract fun actions(impl: ActionRepositoryImpl): ActionRepository
    @Binds @Singleton abstract fun reminders(impl: ReminderRepositoryImpl): ReminderRepository
}
