package com.salesassistant.data.local.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.salesassistant.core.common.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Contact data as stored by the user — we never infer or invent any of these fields. */
data class ContactInfo(
    val contactId: Long,
    val displayName: String,
    val phoneNumber: String,
    val company: String?,
    val postalAddress: String?,
    val email: String?,
)

interface ContactsDataSource {
    fun hasPermission(): Boolean
    suspend fun lookup(phoneNumber: String): ContactInfo?
    suspend fun findByName(name: String): List<ContactInfo>
}

@Singleton
class AndroidContactsDataSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : ContactsDataSource {

    override fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    override suspend fun lookup(phoneNumber: String): ContactInfo? = withContext(Dispatchers.IO) {
        if (!hasPermission() || phoneNumber.isBlank()) return@withContext null
        runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber))
            context.contentResolver.query(
                uri, arrayOf(ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val id = c.getLong(0)
                details(id, c.getString(1) ?: return@use null, phoneNumber)
            }
        }.onFailure { AppLog.w(TAG, "Contact lookup failed", it) }.getOrNull()
    }

    override suspend fun findByName(name: String): List<ContactInfo> = withContext(Dispatchers.IO) {
        if (!hasPermission() || name.isBlank()) return@withContext emptyList()
        runCatching {
            val out = mutableListOf<ContactInfo>()
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                ),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?", arrayOf(name), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val info = details(c.getLong(0), c.getString(1) ?: continue, c.getString(2) ?: continue)
                    out += info
                }
            }
            out.distinctBy { it.contactId }
        }.getOrDefault(emptyList())
    }

    private fun details(contactId: Long, displayName: String, number: String): ContactInfo {
        var company: String? = null
        var address: String? = null
        var email: String? = null
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} IN (?, ?, ?)",
            arrayOf(
                contactId.toString(),
                ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
            ),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                val value = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                when (c.getString(0)) {
                    ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> company = company ?: value
                    ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE -> address = address ?: value
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> email = email ?: value
                }
            }
        }
        return ContactInfo(contactId, displayName, number, company, address, email)
    }

    private companion object { const val TAG = "Contacts" }
}
