package com.skynetemu.app.steamaccount

import java.io.File
import java.io.StringReader
import java.io.StringWriter
import java.util.Properties

/** Encrypts and decrypts the stored account. The real one keeps its key in the Android Keystore ([KeystoreCipher]); the tests use a plain one. */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray

    /** @throws java.security.GeneralSecurityException when the data cannot be read (changed key, damaged file) */
    fun decrypt(data: ByteArray): ByteArray

    /** Throws the key away: nothing written before can be read again. */
    fun destroy()
}

/**
 * The one signed-in Steam account of this device, in one encrypted file. No password is ever stored. A file that cannot be read (the key
 * changed, the file was damaged) counts as "not signed in" and is removed, so the person is asked to sign in again instead of meeting an error.
 */
class SteamAccountStore(private val file: File, private val cipher: SecretCipher) {
    @Synchronized
    fun load(): SteamAccount? {
        if (!file.isFile) return null
        return try {
            val props = Properties()
            props.load(StringReader(String(cipher.decrypt(file.readBytes()), Charsets.UTF_8)))
            if (props.getProperty("v") != "1") throw IllegalStateException("unknown format")
            SteamAccount(
                accountName = props.getProperty("account") ?: throw IllegalStateException("no account"),
                steamId = props.getProperty("steamId")?.toLong() ?: throw IllegalStateException("no id"),
                refreshToken = props.getProperty("token") ?: throw IllegalStateException("no token"),
                signedInAtMillis = props.getProperty("signedIn")?.toLongOrNull() ?: 0L,
            )
        } catch (e: Exception) {
            // Whatever the reason, the stored data is of no use: forget it (the message names no value).
            file.delete()
            null
        }
    }

    @Synchronized
    fun save(account: SteamAccount) {
        val props = Properties()
        props.setProperty("v", "1")
        props.setProperty("account", account.accountName)
        props.setProperty("steamId", account.steamId.toString())
        props.setProperty("token", account.refreshToken)
        props.setProperty("signedIn", account.signedInAtMillis.toString())
        val text = StringWriter().also { props.store(it, null) }.toString()
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(cipher.encrypt(text.toByteArray(Charsets.UTF_8)))
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw java.io.IOException("Cannot save the Steam account")
        }
    }

    /** Signs out locally: the file and the key. */
    @Synchronized
    fun clear() {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
        cipher.destroy()
    }
}
