package de.subpath.jayantic.device

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import de.subpath.jayantic.auth.AuthLog
import de.subpath.jayantic.auth.LoginStore
import de.subpath.jayantic.auth.Person
import de.subpath.jayantic.auth.RefreshToken
import de.subpath.jayantic.auth.StoredLogin
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The refresh token on disk, encrypted with AES-GCM. The AES key lives in the Android Keystore
 * (hardware-backed where the phone has it), is **not** tied to the screen lock or biometrics
 * (a start from a locked phone in the car must work after the first unlock, ADR-0030) and never
 * leaves it. The encrypted file is in the app's private storage and excluded from backup and
 * device transfer (`data_extraction_rules.xml`, `allowBackup=false`). If the key or the file is
 * gone or unreadable, the login is treated as gone: the person signs in again.
 *
 * Chosen over `androidx.security:security-crypto` (deprecated) and over DataStore plus Tink
 * (another dependency for one small value): `javax.crypto` and the Keystore are the platform's.
 */
fun newKeystoreLoginStore(context: Context, log: AuthLog): LoginStore =
    FileLoginStore(File(context.applicationContext.filesDir, "login.v1"), keystoreSealer(KEY_ALIAS), log)

private const val KEY_ALIAS = "jayantic_login_v1"

/** Encrypts and decrypts small values. [open] throws [GeneralSecurityException] for anything that is not [seal]'s output. */
internal interface Sealer {
    fun seal(plain: ByteArray): ByteArray

    fun open(sealed: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a fresh random IV per [seal]. The output is `version, iv length, iv, ciphertext
 * with tag`; [context] is authenticated but not stored, so a file cannot be swapped for another use of the key.
 */
internal class AesGcmSealer(private val key: () -> SecretKey, private val context: ByteArray) : Sealer {
    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(context)
        val iv = cipher.iv
        return byteArrayOf(VERSION, iv.size.toByte()) + iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        if (sealed.size < 2 || sealed[0] != VERSION) throw GeneralSecurityException("unknown format")
        val ivLength = sealed[1].toInt()
        if (ivLength != IV_BYTES || sealed.size < 2 + ivLength + TAG_BYTES) throw GeneralSecurityException("truncated")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BYTES * 8, sealed, 2, ivLength))
        cipher.updateAAD(context)
        return cipher.doFinal(sealed, 2 + ivLength, sealed.size - 2 - ivLength)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
    }
}

/** An [AesGcmSealer] with the Keystore key [alias], created on first use. */
internal fun keystoreSealer(alias: String): Sealer = AesGcmSealer({ keystoreKey(alias) }, "jayantic-login".toByteArray())

private fun keystoreKey(alias: String): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(alias, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .setRandomizedEncryptionRequired(true)
        // No user authentication and no unlocked-device requirement: refresh must work with the screen locked.
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(spec)
        generateKey()
    }
}

/** A [LoginStore] in one file, sealed by [sealer]. The file is replaced atomically. */
internal class FileLoginStore(private val file: File, private val sealer: Sealer, private val log: AuthLog = AuthLog {}) : LoginStore {
    @Serializable
    private class Contents(val refresh: String, val name: String? = null)

    override fun load(): StoredLogin? {
        if (!file.exists()) return null
        return try {
            val contents = Json.decodeFromString<Contents>(sealer.open(file.readBytes()).toString(Charsets.UTF_8))
            StoredLogin(RefreshToken.parse(contents.refresh), contents.name?.let(Person::parse))
        } catch (e: Exception) {
            // Wrong key (a restored phone), a damaged file or a format of the future: the login is lost.
            log.log("stored login unreadable (${e.javaClass.simpleName}), signing out")
            clear()
            null
        }
    }

    override fun save(login: StoredLogin) {
        val contents = Contents(login.refreshToken.reveal(), login.person?.name)
        val sealed = sealer.seal(Json.encodeToString(Contents.serializer(), contents).toByteArray())
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeBytes(sealed)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    override fun clear() {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
    }
}
