package com.salesassistant.data

import com.salesassistant.core.database.AppDatabase
import com.salesassistant.domain.model.CustomerStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DaoTest {
    private lateinit var db: AppDatabase
    @Before fun setUp() { db = TestDb.create() }
    @After fun tearDown() = db.close()

    @Test fun `customer search covers name, company, location, product and status`() = runTest {
        db.customerDao().upsert(TestDb.customer("Priya", "9000000001").copy(company = "Northwind", location = "Bengaluru", productsOfInterest = listOf("Workstations"), status = CustomerStatus.ACTIVE))
        db.customerDao().upsert(TestDb.customer("Arjun", "9000000002").copy(company = "Mehta Logistics", status = CustomerStatus.LOST))
        val dao = db.customerDao()
        assertEquals(1, dao.search("north", null).first().size)
        assertEquals(1, dao.search("bengal", null).first().size)
        assertEquals(1, dao.search("workst", null).first().size)
        assertEquals(1, dao.search("90000 00002".filter { it.isDigit() }.takeLast(4), null).first().size)
        assertEquals("Arjun", dao.search("", CustomerStatus.LOST).first().single().name)
    }

    @Test fun `deleting a customer cascades to calls and actions`() = runTest {
        val c = TestDb.customer("X", "9000000003"); db.customerDao().upsert(c)
        val call = TestDb.call(c.id, c.phoneNumber, 1000, 10); db.callDao().upsert(call)
        db.customerDao().delete(c.id)
        assertNull(db.callDao().get(call.id))
    }

    @Test fun `call filters by type, recording and query`() = runTest {
        val c = TestDb.customer("Priya", "9000000001"); db.customerDao().upsert(c)
        db.callDao().upsert(TestDb.call(c.id, c.phoneNumber, 1000, 10))
        db.callDao().upsert(TestDb.call(null, "9111111111", 2000, 10).copy(callType = com.salesassistant.domain.model.CallType.MISSED))
        assertEquals(1, db.callDao().search(0, Long.MAX_VALUE, null, "MISSED", "", false).first().size)
        assertEquals(1, db.callDao().search(0, Long.MAX_VALUE, null, null, "priya", false).first().size)
        assertEquals(0, db.callDao().search(0, Long.MAX_VALUE, null, null, "", true).first().size)
        assertEquals(2, db.callDao().search(0, Long.MAX_VALUE, null, null, "", false).first().size)
    }

    @Test fun `demo data is removable without touching real data`() = runTest {
        db.customerDao().upsert(TestDb.customer("Real", "9000000009"))
        db.customerDao().upsert(TestDb.customer("Demo", "9000000008", demo = true))
        db.customerDao().deleteDemo()
        assertEquals(listOf("Real"), db.customerDao().all().map { it.name })
    }
}
