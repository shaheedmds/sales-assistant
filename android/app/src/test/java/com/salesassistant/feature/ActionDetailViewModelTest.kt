package com.salesassistant.feature

import androidx.lifecycle.SavedStateHandle
import com.salesassistant.core.common.Ids
import com.salesassistant.core.database.ActionEntity
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.data.FakeAlarms
import com.salesassistant.data.FakeCalendar
import com.salesassistant.data.FakeContacts
import com.salesassistant.data.FakeDocumentAccess
import com.salesassistant.data.FakeScheduler
import com.salesassistant.data.TestDb
import com.salesassistant.data.repository.ActionRepositoryImpl
import com.salesassistant.data.repository.CustomerRepositoryImpl
import com.salesassistant.data.repository.ReminderRepositoryImpl
import com.salesassistant.data.repository.RemoteDeletionQueue
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionSourceType
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.feature.actions.ActionDetailViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ActionDetailViewModelTest {
    private lateinit var db: AppDatabase
    private val alarms = FakeAlarms()

    @Before fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()); db = TestDb.create() }
    @After fun tearDown() { db.close(); Dispatchers.resetMain() }

    @Test fun `approving an action with no time creates an all-day reminder at working start`() = runTest {
        val prefs = TestDb.prefs()
        val time = TestDb.time("2026-11-29T04:30:00Z")
        val reminders = ReminderRepositoryImpl(db, alarms, FakeCalendar(), prefs, time)
        val actions = ActionRepositoryImpl(db, reminders, time, FakeScheduler())
        val customers = CustomerRepositoryImpl(db, FakeContacts(), time, FakeDocumentAccess(), alarms, FakeScheduler(), RemoteDeletionQueue(TestDb.context))
        db.customerDao().upsert(TestDb.customer("Arjun", "9000000002", id = "c"))
        val id = Ids.newId()
        db.actionDao().upsert(ActionEntity(id, "c", null, "Follow up after two weeks", null, null, ActionPriority.MEDIUM, ActionType.CALL, ActionSourceType.CUSTOMER_COMMITMENT,
            "2026-12-13", null, "after two weeks", false, null, null, 0.8, ActionStatus.SUGGESTED, true, "k", emptyList(), null, null, false, false, 0, 0))

        val vm = ActionDetailViewModel(SavedStateHandle(mapOf("actionId" to id)), actions, reminders, customers, prefs, time)
        vm.approve(LocalDate.of(2026, 12, 13), null, allDay = false).join()
        ShadowLooper.idleMainLooper()

        val r = db.reminderDao().activeForAction(id)!!
        assertTrue(r.allDay)
        assertEquals("2026-12-13T09:30", r.localDateTime) // default working start, not an invented time
        assertEquals(ActionStatus.SCHEDULED, db.actionDao().get(id)!!.status)
        assertTrue(vm.message.value!!.startsWith("Reminder set"))
    }
}
