package com.skynetemu.app.steamaccount

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * One line per sign-in, session check and sign-out: when, what, the result, how old the token was. No secret ever goes in (a value that looks like a
 * token is replaced). It exists to answer how long a Steam session lasts on this device, which the first tests could not explain.
 */
class SteamSessionLog(
    private val file: File,
    /** Told of every line's event and result. */
    private val onResult: (event: String, result: String) -> Unit = { _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val maxBytes = 64 * 1024
    private val keepLines = 300

    @Synchronized
    fun add(event: String, result: String, tokenAgeSeconds: Long? = null) {
        val stamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(clock()))
        val age = if (tokenAgeSeconds != null && tokenAgeSeconds >= 0) " token_age_s=$tokenAgeSeconds" else ""
        val line = "$stamp event=${clean(event)} result=${clean(result)}$age\n"
        try {
            file.parentFile?.mkdirs()
            if (file.length() > maxBytes) {
                val tail = file.readLines().takeLast(keepLines)
                file.writeText(tail.joinToString("\n", postfix = "\n"))
            }
            file.appendText(line)
        } catch (e: java.io.IOException) {
            // A log that cannot be written must not stop a sign-in.
        }
        onResult(event, clean(result))
    }

    fun lines(): List<String> = try { if (file.isFile) file.readLines() else emptyList() } catch (e: java.io.IOException) { emptyList() }

    private fun clean(value: String): String {
        val one = value.replace(Regex("\\s+"), "_")
        return if (looksSecret(one)) "[redacted]" else one.take(80)
    }

    private fun looksSecret(value: String): Boolean = value.contains("eyJ") || value.length > 120
}
