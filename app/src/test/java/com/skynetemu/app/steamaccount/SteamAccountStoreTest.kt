package com.skynetemu.app.steamaccount

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import java.util.Base64

/** Reversible and recognisable, not secure: enough to prove the store encrypts and survives a wrong key. */
class FakeCipher(var key: Int = 7) : SecretCipher {
    var destroyed = false
    override fun encrypt(plain: ByteArray) = byteArrayOf(key.toByte()) + plain.map { (it.toInt() xor key).toByte() }
    override fun decrypt(data: ByteArray): ByteArray {
        if (data.isEmpty() || data[0].toInt() != key) throw GeneralSecurityException("wrong key")
        return data.drop(1).map { (it.toInt() xor key).toByte() }.toByteArray()
    }
    override fun destroy() { destroyed = true }
}

fun fakeToken(iat: Long = 1_700_000_000, exp: Long = 1_716_000_000): String {
    val enc = Base64.getUrlEncoder().withoutPadding()
    return enc.encodeToString("""{"alg":"none"}""".toByteArray()) + "." +
        enc.encodeToString("""{"iss":"steam","iat":$iat,"exp":$exp}""".toByteArray()) + ".sig"
}

class SteamAccountStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun file() = File(tmp.root, "steam/account.bin")

    @Test
    fun savedAccountComesBackAndTheFileHoldsNoPlainText() {
        val cipher = FakeCipher()
        val store = SteamAccountStore(file(), cipher)
        val token = fakeToken()
        store.save(SteamAccount("jdoe", 76561198000000000L, token, 123L))
        val back = store.load()!!
        assertEquals("jdoe", back.accountName)
        assertEquals(76561198000000000L, back.steamId)
        assertEquals(token, back.refreshToken)
        assertEquals(123L, back.signedInAtMillis)
        val raw = String(file().readBytes(), Charsets.ISO_8859_1)
        assertFalse(raw.contains("jdoe"))
        assertFalse(raw.contains(token))
    }

    @Test
    fun anUnreadableFileMeansNotSignedInAndIsRemoved() {
        val store = SteamAccountStore(file(), FakeCipher(7))
        store.save(SteamAccount("jdoe", 1, fakeToken(), 1))
        val changedKey = SteamAccountStore(file(), FakeCipher(9))
        assertNull(changedKey.load())
        assertFalse(file().exists())
    }

    @Test
    fun clearRemovesTheFileAndTheKey() {
        val cipher = FakeCipher()
        val store = SteamAccountStore(file(), cipher)
        store.save(SteamAccount("jdoe", 1, fakeToken(), 1))
        store.clear()
        assertNull(store.load())
        assertFalse(file().exists())
        assertTrue(cipher.destroyed)
    }

    @Test
    fun nothingStoredIsNotAnError() {
        assertNull(SteamAccountStore(file(), FakeCipher()).load())
    }

    @Test
    fun toStringNeverContainsTheToken() {
        val token = fakeToken()
        assertFalse(SteamAccount("jdoe", 1, token, 1).toString().contains(token))
        assertFalse(AuthSuccess("jdoe", 1, token).toString().contains(token))
    }

    @Test
    fun theTokenAgeIsReadFromTheTokenItself() {
        val account = SteamAccount("jdoe", 1, fakeToken(iat = 1_700_000_000), 1)
        assertEquals(1_700_000_000L, account.tokenIssuedAtSeconds)
        assertEquals(1_716_000_000L, SteamToken.expiresAtSeconds(account.refreshToken))
        assertEquals(0L, SteamToken.issuedAtSeconds("not a token"))
        assertNotNull(account)
    }
}
