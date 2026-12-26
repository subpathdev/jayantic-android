package de.subpath.jayantic.device

import de.subpath.jayantic.auth.Person
import de.subpath.jayantic.auth.RefreshToken
import de.subpath.jayantic.auth.StoredLogin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** The real AES-GCM code with a software key; only the Keystore key itself needs a device. */
class LoginStoreTest {
    @get:Rule
    val dir = TemporaryFolder()

    private fun key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun sealer(key: SecretKey = key()) = AesGcmSealer({ key }, "ctx".toByteArray())

    @Test
    fun `seal and open round trip, with a new IV each time`() {
        val s = sealer()
        val a = s.seal("hello".toByteArray())
        val b = s.seal("hello".toByteArray())
        assertFalse(a.contentEquals(b))
        assertArrayEquals("hello".toByteArray(), s.open(a))
    }

    @Test
    fun `tampering, another key and another context are refused`() {
        val k = key()
        val sealed = sealer(k).seal("secret".toByteArray())
        val flipped = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertThrows(GeneralSecurityException::class.java) { sealer(k).open(flipped) }
        assertThrows(GeneralSecurityException::class.java) { sealer(key()).open(sealed) }
        assertThrows(GeneralSecurityException::class.java) { AesGcmSealer({ k }, "other".toByteArray()).open(sealed) }
        assertThrows(GeneralSecurityException::class.java) { sealer(k).open(sealed.copyOf(5)) }
        assertThrows(GeneralSecurityException::class.java) { sealer(k).open(byteArrayOf(9, 12)) }
    }

    @Test
    fun `the store keeps the login, and the file holds no plain token`() {
        val file = dir.newFile("login.v1")
        val store = FileLoginStore(file, sealer())
        assertNull(FileLoginStore(dir.root.resolve("none"), sealer()).load())
        store.save(StoredLogin(RefreshToken.parse("refresh-s3cret"), Person.parse("Jan")))
        assertFalse(file.readText(Charsets.ISO_8859_1).contains("refresh-s3cret"))
        val back = store.load()!!
        assertEquals(RefreshToken.parse("refresh-s3cret"), back.refreshToken)
        assertEquals(Person.parse("Jan"), back.person)
        store.save(StoredLogin(RefreshToken.parse("r2"), null))
        assertNull(store.load()!!.person)
    }

    @Test
    fun `a file that cannot be read means signed out and is removed`() {
        val file = dir.root.resolve("login.v1")
        FileLoginStore(file, sealer()).save(StoredLogin(RefreshToken.parse("r"), null))
        // the Keystore key is gone (new phone, wiped key): another key opens nothing
        assertNull(FileLoginStore(file, sealer()).load())
        assertFalse(file.exists())
    }

    @Test
    fun `clear removes the file`() {
        val file = dir.root.resolve("login.v1")
        val store = FileLoginStore(file, sealer())
        store.save(StoredLogin(RefreshToken.parse("r"), null))
        store.clear()
        assertFalse(file.exists())
        assertNull(store.load())
    }
}
