package com.salesassistant.data.repository

import androidx.room.withTransaction
import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.PhoneNumbers
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.InteractionEntity
import com.salesassistant.core.database.toDomain
import com.salesassistant.core.database.toEntity
import com.salesassistant.data.local.contacts.ContactsDataSource
import com.salesassistant.data.local.recordings.DocumentAccess
import com.salesassistant.domain.model.Customer
import com.salesassistant.domain.model.CustomerSource
import com.salesassistant.domain.model.CustomerStatus
import com.salesassistant.domain.model.Interaction
import com.salesassistant.domain.model.InteractionType
import com.salesassistant.domain.model.MemoryFact
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CallerIdentity
import com.salesassistant.domain.repository.CustomerRepository
import com.salesassistant.reminders.AlarmScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CustomerRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val contacts: ContactsDataSource,
    private val time: TimeProvider,
    private val docs: DocumentAccess,
    private val alarms: AlarmScheduler,
    private val scheduler: BackgroundScheduler,
    private val deletionQueue: RemoteDeletionQueue,
) : CustomerRepository {

    override fun search(query: String, status: CustomerStatus?): Flow<List<Customer>> =
        db.customerDao().search(query.trim(), status).map { l -> l.map { it.toDomain() } }

    override fun observe(id: String): Flow<Customer?> = db.customerDao().observe(id).map { it?.toDomain() }
    override suspend fun get(id: String): Customer? = db.customerDao().get(id)?.toDomain()

    override suspend fun save(customer: Customer) {
        require(customer.name.isNotBlank()) { "Name is required" }
        db.customerDao().upsert(customer.copy(updatedAt = time.nowMillis()).toEntity(db.customerDao().get(customer.id)?.syncedAt))
        scheduler.enqueueSync()
    }

    /** Deletes the customer and everything derived from them, locally and (queued) on the server. */
    override suspend fun delete(id: String) {
        val recordings = db.callDao().forCustomer(id).first().mapNotNull { c -> c.recordingId?.let { db.recordingDao().get(it) } }
        val reminders = db.actionDao().openForCustomer(id).mapNotNull { db.reminderDao().activeForAction(it.id) }
        reminders.forEach { alarms.cancel(it.id) }
        db.withTransaction {
            recordings.forEach { db.recordingDao().delete(it.id) }
            db.customerDao().delete(id) // cascades calls, actions, reminders, memory, interactions
        }
        recordings.filter { it.isAppCopy }.forEach { docs.deletePrivateCopy(android.net.Uri.parse(it.localUri)) }
        deletionQueue.enqueueCustomer(id)
        scheduler.enqueueSync()
    }

    override suspend fun findByPhone(phone: String): List<Customer> {
        val n = PhoneNumbers.normalize(phone) ?: return emptyList()
        return db.customerDao().findByPhone(n).map { it.toDomain() }
    }

    override suspend fun identify(phone: String): CallerIdentity {
        val customer = findByPhone(phone).let { if (it.size == 1) it.single() else it.maxByOrNull { c -> c.lastInteractionAt ?: 0 } }
        val contact = contacts.lookup(phone)
        val pending = customer?.let { db.actionDao().openForCustomer(it.id).map { a -> a.toDomain() } }.orEmpty()
        val last = customer?.let { db.interactionDao().forCustomer(it.id).first().firstOrNull()?.toDomain() }
        return CallerIdentity(phone, customer, contact?.displayName, contact?.company, contact?.postalAddress, pending.sortedBy { it.priority.rank }, last)
    }

    override suspend fun createProvisional(phone: String): Customer {
        findByPhone(phone).firstOrNull()?.let { return it }
        val contact = contacts.lookup(phone)
        val now = time.nowMillis()
        val c = Customer(
            id = Ids.newId(),
            // Name comes only from the user's contact card; otherwise we label it as the number.
            name = contact?.displayName ?: phone,
            phoneNumber = phone, email = contact?.email, company = contact?.company, address = contact?.postalAddress,
            status = CustomerStatus.NEW,
            source = if (contact != null) CustomerSource.CONTACT else CustomerSource.PROVISIONAL,
            createdAt = now, updatedAt = now,
        )
        db.customerDao().upsert(c.toEntity())
        scheduler.enqueueSync()
        return c
    }

    override fun timeline(customerId: String): Flow<List<Interaction>> = db.interactionDao().forCustomer(customerId).map { l -> l.map { it.toDomain() } }
    override fun memory(customerId: String): Flow<List<MemoryFact>> = db.memoryDao().forCustomer(customerId).map { l -> l.map { it.toDomain() } }

    override suspend fun addNote(customerId: String, note: String) {
        if (note.isBlank()) return
        val now = time.nowMillis()
        db.interactionDao().upsert(InteractionEntity(Ids.newId(), customerId, null, InteractionType.NOTE, note.trim(), now, "user"))
        db.customerDao().touchInteraction(customerId, now, now)
    }
}
