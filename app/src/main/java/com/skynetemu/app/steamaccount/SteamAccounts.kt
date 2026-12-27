package com.skynetemu.app.steamaccount

import android.content.Context
import androidx.preference.PreferenceManager
import com.winlator.cmod.core.AppUtils
import java.io.File
import java.util.concurrent.Executors

/**
 * Wires the Steam sign-in to the app: where the encrypted account and the session log live, the one connection backend, and whether the
 * feature is on. It is on in debug builds and, in release builds, only when the preference [PREF_ENABLED] is set: the older Steam client
 * path is untouched either way.
 */
object SteamAccounts {
    const val PREF_ENABLED = "steam_app_client"
    private const val PREF_LAST_ACCOUNT = "steam_account_last_name"
    private const val PREF_ENDED = "steam_account_session_ended"

    private val backend: SteamAuthBackend by lazy { JavaSteamBackend() }
    private val executor = Executors.newCachedThreadPool { r -> Thread(r, "steam-account").apply { isDaemon = true } }

    @JvmStatic
    fun visible(context: Context): Boolean =
        AppUtils.isDebugBuild(context) || PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_ENABLED, false)

    /** Debug builds only: the preference `steam_signin_allow_screenshots` lifts the dialog's secure window, for documenting the screens. */
    fun allowScreenshots(context: Context): Boolean =
        AppUtils.isDebugBuild(context) && PreferenceManager.getDefaultSharedPreferences(context).getBoolean("steam_signin_allow_screenshots", false)

    private fun folder(context: Context) = File(context.noBackupFilesDir, "steam-account")

    private fun store(context: Context) = SteamAccountStore(File(folder(context), "account.bin"), KeystoreCipher())

    /** The signed-in account with its login token, or null. For the host program only: never show or log it. */
    fun account(context: Context): SteamAccount? = try { store(context.applicationContext).load() } catch (e: Exception) { null }

    /** Valve's Windows client library that the host program uses (48 MB, downloaded once, checked against pinned hashes). */
    fun runtime(context: Context): com.skynetemu.app.steamhost.SteamRuntimeInstaller =
        com.skynetemu.app.steamhost.SteamRuntimeInstaller(File(context.applicationContext.filesDir, "steam-runtime/win")) { url, target, progress ->
            com.skynetemu.app.steamhost.SteamRuntimeDownload.fetch(url, target, progress)
        }

    /** Valve's Linux client libraries for the Linux host and the games (96 MB downloaded once, 164 MB on disk). */
    fun linuxRuntime(context: Context): com.skynetemu.app.steamhost.SteamLinuxRuntimeInstaller =
        com.skynetemu.app.steamhost.SteamLinuxRuntimeInstaller(File(context.applicationContext.filesDir, "steam-runtime/linux")) { url, target, progress ->
            com.skynetemu.app.steamhost.SteamRuntimeDownload.fetch(url, target, progress)
        }

    private fun log(context: Context) = SteamSessionLog(File(folder(context), "session.log"))

    /** The line under "Steam account" in Settings. */
    @JvmStatic
    fun summary(context: Context): String {
        val account = try { store(context).load() } catch (e: Exception) { null }
        if (account != null) return "Signed in as ${account.accountName}"
        val ended = PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_ENDED, false)
        return if (ended) "Session ended, sign in again" else "Not signed in"
    }

    /** A new model for one showing of the dialog. Call [SteamSignInModel.start] to begin and [SteamSignInModel.close] when the dialog goes. */
    fun newModel(context: Context): SteamSignInModel {
        val app = context.applicationContext
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val model = SteamSignInModel(
            backend = backend,
            store = store(app),
            log = log(app),
            lastAccountName = { prefs.getString(PREF_LAST_ACCOUNT, "") ?: "" },
            rememberAccountName = { prefs.edit().putString(PREF_LAST_ACCOUNT, it).apply() },
            background = { executor.execute(it) },
        )
        // What Settings shows without asking Steam: whether the last known state is a session that ended.
        model.observe { s ->
            // The library tab shows the account's list only while there is an account.
            if (s is SignInState.Form && account(app) == null) com.skynetemu.app.steamlibrary.SteamTab.signedOut(app)
            when {
                s is SignInState.Form && s.sessionEnded -> prefs.edit().putBoolean(PREF_ENDED, true).apply()
                s is SignInState.SignedIn || (s is SignInState.Form && !s.sessionEnded) -> prefs.edit().remove(PREF_ENDED).apply()
            }
        }
        return model
    }

    /** The session log (no secrets), for support and for the question of how long a Steam session lasts. */
    fun sessionLog(context: Context): List<String> = log(context.applicationContext).lines()
}
