package com.salesassistant.core.security

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Random 32-byte SQLCipher passphrase, stored only in wrapped (Keystore-encrypted) form in
 * no-backup storage. If the Keystore key is lost (e.g. device reset) the DB is unreadable by design.
 */
@Singleton
class DatabasePassphrase @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cipher: SecretCipher,
) {
    fun get(): ByteArray {
        val file = File(context.noBackupFilesDir, "db.key")
        if (file.exists()) return cipher.decrypt(file.readBytes())
        val pass = ByteArray(32).also { SecureRandom().nextBytes(it) }
        file.writeBytes(cipher.encrypt(pass))
        return pass
    }
}
