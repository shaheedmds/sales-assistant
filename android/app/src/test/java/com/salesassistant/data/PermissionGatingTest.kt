package com.salesassistant.data

import android.Manifest
import android.app.Application
import com.salesassistant.BuildConfig
import com.salesassistant.data.local.calllog.AndroidCallLogDataSource
import com.salesassistant.data.local.contacts.AndroidContactsDataSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PermissionGatingTest {
    private val app: Application get() = TestDb.context as Application

    @Test fun `contacts lookup returns nothing without permission`() = runTest {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CONTACTS)
        val ds = AndroidContactsDataSource(app)
        assertFalse(ds.hasPermission())
        assertNull(ds.lookup("9845012345"))
    }

    @Test fun `call log is unavailable unless compiled in AND granted`() = runTest {
        val ds = AndroidCallLogDataSource(app)
        shadowOf(app).denyPermissions(AndroidCallLogDataSource.PERMISSION)
        assertFalse(ds.isAvailable())
        assertTrue(ds.since(0).isEmpty())
        shadowOf(app).grantPermissions(AndroidCallLogDataSource.PERMISSION)
        assertEquals(BuildConfig.CALL_LOG_FEATURE, ds.isAvailable())
    }

    @Test fun `call log type mapping`() {
        assertEquals(com.salesassistant.domain.model.CallStatus.MISSED, AndroidCallLogDataSource.mapType(android.provider.CallLog.Calls.INCOMING_TYPE, 0).second)
        assertEquals(com.salesassistant.domain.model.CallType.REJECTED, AndroidCallLogDataSource.mapType(android.provider.CallLog.Calls.REJECTED_TYPE, 0).first)
    }
}
