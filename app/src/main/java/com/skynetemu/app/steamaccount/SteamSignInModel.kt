package com.skynetemu.app.steamaccount

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList

enum class SignInTab { PASSWORD, QR }

enum class CodeKind { EMAIL, APP }

/** What the stored sign-in is known to be, as shown on the signed-in card. */
sealed interface CheckState {
    data object Checking : CheckState
    data class Valid(val atMillis: Long) : CheckState

    /** Steam could not be reached: the sign-in is kept, nothing is known about it. */
    data object Offline : CheckState
    data object Unknown : CheckState
}

/** Every screen of the sign-in dialog is one of these. */
sealed interface SignInState {
    /** The sign-in form: signed out, or [sessionEnded] when Steam stopped accepting the stored sign-in. */
    data class Form(
        val account: String,
        val error: String? = null,
        val sessionEnded: Boolean = false,
        val notice: String? = null,
    ) : SignInState

    data object Working : SignInState

    data class EnterCode(val kind: CodeKind, val emailHint: String?, val error: String?, val checking: Boolean) : SignInState

    data class WaitApproval(val canEnterCode: Boolean) : SignInState

    /** The QR tab; [url] is null until Steam has made the first challenge. */
    data class Qr(val url: String?, val error: String?) : SignInState

    data class SignedIn(
        val account: String,
        val steamId: Long,
        val check: CheckState,
        val confirmingSignOut: Boolean = false,
        val busy: Boolean = false,
    ) : SignInState
}

/**
 * The sign-in dialog's logic, with no Android and no JavaSteam in it: it turns what the person does and what Steam answers into [SignInState]s.
 * Safe to call from any thread; observers are told after the change, outside the lock, and must post to their own thread.
 */
class SteamSignInModel(
    private val backend: SteamAuthBackend,
    private val store: SteamAccountStore,
    private val log: SteamSessionLog,
    private val lastAccountName: () -> String,
    private val rememberAccountName: (String) -> Unit,
    /** Runs blocking work (a Steam connection) off the caller's thread. */
    private val background: (Runnable) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val observers = CopyOnWriteArrayList<(SignInState) -> Unit>()
    private var current: SignInState = SignInState.Form(lastAccountName())
    private var attempt: SteamAuthBackend.Attempt? = null
    private var attemptId = 0
    private var attemptIsQr = false

    val state: SignInState get() = synchronized(lock) { current }

    fun observe(observer: (SignInState) -> Unit): Closeable {
        observers.add(observer)
        observer(state)
        return Closeable { observers.remove(observer) }
    }

    /** Decides the first screen from what is stored, and checks a stored sign-in with Steam. */
    fun start() {
        val account = store.load()
        if (account == null) {
            set(SignInState.Form(lastAccountName()))
            return
        }
        set(SignInState.SignedIn(account.accountName, account.steamId, CheckState.Checking))
        runCheck(account)
    }

    /** Asks Steam again whether the stored sign-in is accepted. */
    fun recheck() {
        val account = synchronized(lock) { if (current is SignInState.SignedIn) store.load() else null } ?: return
        update { (it as? SignInState.SignedIn)?.copy(check = CheckState.Checking) ?: it }
        runCheck(account)
    }

    private fun runCheck(account: SteamAccount) {
        background(Runnable {
            val result = try {
                backend.check(account)
            } catch (e: Exception) {
                SessionCheck(SessionState.ERROR)
            }
            val age = ageSeconds(account)
            log.add("check", result.state.name + (if (result.eresult != 0) "_eresult_${result.eresult}" else ""), age)
            when (result.state) {
                SessionState.VALID -> update { (it as? SignInState.SignedIn)?.copy(check = CheckState.Valid(clock())) ?: it }
                SessionState.OFFLINE -> update { (it as? SignInState.SignedIn)?.copy(check = CheckState.Offline) ?: it }
                SessionState.ERROR -> update { (it as? SignInState.SignedIn)?.copy(check = CheckState.Unknown) ?: it }
                SessionState.REJECTED -> {
                    // Steam does not accept it any more: it is of no use, so forget it and ask for a new sign-in.
                    store.clear()
                    set(SignInState.Form(account.accountName, sessionEnded = true))
                }
            }
        })
    }

    fun signIn(account: String, password: CharArray) {
        val name = account.trim()
        if (!ACCOUNT.matches(name)) {
            password.fill('\u0000')
            set(SignInState.Form(account, error = "Type the account name you sign in to Steam with."))
            return
        }
        if (password.isEmpty() || password.size > 256) {
            password.fill('\u0000')
            set(SignInState.Form(name, error = "Type your password."))
            return
        }
        rememberAccountName(name)
        val id = beginAttempt(qr = false)
        set(SignInState.Working)
        val copy = password.copyOf()
        password.fill('\u0000')
        background(Runnable {
            try {
                val started = backend.signIn(name, copy, listenerFor(id, name))
                attach(id, started)
            } catch (e: Exception) {
                fail(id, name, AuthFailure(network = true))
            } finally {
                copy.fill('\u0000')
            }
        })
    }

    fun chooseTab(tab: SignInTab) {
        val s = state
        if (tab == SignInTab.QR && s is SignInState.Form) {
            val id = beginAttempt(qr = true)
            set(SignInState.Qr(null, null))
            background(Runnable {
                try {
                    attach(id, backend.signInWithQr(listenerFor(id, s.account)))
                } catch (e: Exception) {
                    fail(id, s.account, AuthFailure(network = true))
                }
            })
        } else if (tab == SignInTab.PASSWORD && s is SignInState.Qr) {
            cancel()
        }
    }

    /** The person typed a code. Ignored while a code is being checked. */
    fun submitCode(raw: String) {
        val code = raw.filter { !it.isWhitespace() }.uppercase()
        val (started, id) = synchronized(lock) { Pair(current as? SignInState.EnterCode, attemptId) }
        if (started == null || started.checking) return
        if (!CODE.matches(code)) {
            set(started.copy(error = SteamSignInMessages.WRONG_CODE))
            return
        }
        set(started.copy(error = null, checking = true))
        val a = synchronized(lock) { attempt }
        background(Runnable { if (id == synchronized(lock) { attemptId }) a?.submitCode(code) })
    }

    fun useCodeInstead() {
        val (a, id) = synchronized(lock) { Pair(attempt, attemptId) }
        background(Runnable { if (id == synchronized(lock) { attemptId }) a?.useCodeInstead() })
    }

    /** Gives up the sign-in in progress and goes back to an empty form (the account name is kept). */
    fun cancel() {
        val a = synchronized(lock) { attemptId++; attempt.also { attempt = null } }
        if (a != null) background(Runnable { a.cancel() })
        if (state !is SignInState.SignedIn) set(SignInState.Form(lastAccountName()))
    }

    /** The dialog closed: abandon whatever is in progress. */
    fun close() {
        val a = synchronized(lock) { attemptId++; attempt.also { attempt = null } }
        a?.let { background(Runnable { it.cancel() }) }
    }

    fun requestSignOut() = update { (it as? SignInState.SignedIn)?.copy(confirmingSignOut = true) ?: it }

    fun dismissSignOut() = update { (it as? SignInState.SignedIn)?.copy(confirmingSignOut = false) ?: it }

    fun confirmSignOut() {
        val account = synchronized(lock) { if ((current as? SignInState.SignedIn)?.busy == false) store.load() else null } ?: return
        update { (it as? SignInState.SignedIn)?.copy(busy = true, confirmingSignOut = false) ?: it }
        background(Runnable {
            val ended = try { backend.signOut(account) } catch (e: Exception) { false }
            log.add("sign_out", if (ended) "OK" else "STEAM_NOT_REACHED", ageSeconds(account))
            store.clear()
            set(
                SignInState.Form(
                    account.accountName,
                    notice = if (ended) null else "Signed out on this device. Steam could not be reached, so the session there may stay open until it ends.",
                ),
            )
        })
    }

    // --- Steam's answers -----------------------------------------------------------------------------------------------------------

    private fun beginAttempt(qr: Boolean): Int = synchronized(lock) {
        val old = attempt
        attempt = null
        attemptId++
        attemptIsQr = qr
        old?.let { o -> background(Runnable { o.cancel() }) }
        attemptId
    }

    private fun attach(id: Int, started: SteamAuthBackend.Attempt) {
        val cancelNow = synchronized(lock) {
            if (id == attemptId) { attempt = started; false } else true
        }
        if (cancelNow) started.cancel()
    }

    private fun listenerFor(id: Int, account: String) = object : SteamAuthBackend.Listener {
        private fun live() = synchronized(lock) { id == attemptId }

        override fun onEmailCode(emailHint: String?, previousWasWrong: Boolean) {
            if (live()) set(SignInState.EnterCode(CodeKind.EMAIL, emailHint, if (previousWasWrong) SteamSignInMessages.WRONG_CODE else null, false))
        }

        override fun onDeviceCode(previousWasWrong: Boolean) {
            if (live()) set(SignInState.EnterCode(CodeKind.APP, null, if (previousWasWrong) SteamSignInMessages.WRONG_CODE else null, false))
        }

        override fun onApproval(canEnterCode: Boolean) {
            if (live()) set(SignInState.WaitApproval(canEnterCode))
        }

        override fun onQr(url: String) {
            if (live()) set(SignInState.Qr(url, null))
        }

        override fun onSuccess(success: AuthSuccess) {
            if (!live()) return
            val saved = SteamAccount(success.accountName, success.steamId, success.refreshToken, clock())
            try {
                store.save(saved)
            } catch (e: Exception) {
                log.add("sign_in", "SAVE_FAILED")
                fail(id, account, AuthFailure())
                return
            }
            synchronized(lock) { attempt = null }
            log.add("sign_in", "OK", ageSeconds(saved))
            set(SignInState.SignedIn(saved.accountName, saved.steamId, CheckState.Valid(clock())))
        }

        override fun onFailure(failure: AuthFailure) = fail(id, account, failure)
    }

    private fun fail(id: Int, account: String, failure: AuthFailure) {
        if (synchronized(lock) { id != attemptId }) return
        synchronized(lock) { attempt = null }
        if (failure.cancelled) return
        log.add("sign_in", if (failure.network) "NETWORK" else "FAILED_eresult_${failure.eresult}")
        val message = SteamSignInMessages.forFailure(failure)
        val wasQr = synchronized(lock) { attemptIsQr }
        set(if (wasQr) SignInState.Qr(null, message) else SignInState.Form(account, error = message))
    }

    private fun ageSeconds(account: SteamAccount): Long? {
        val issued = account.tokenIssuedAtSeconds
        return if (issued > 0) clock() / 1000 - issued else null
    }

    private fun set(next: SignInState) = update { next }

    private fun update(change: (SignInState) -> SignInState) {
        val next = synchronized(lock) {
            val n = change(current)
            if (n == current) return
            current = n
            n
        }
        for (observer in observers) observer(next)
    }

    companion object {
        private val ACCOUNT = Regex("^[\\x21-\\x7e]{2,64}$")
        private val CODE = Regex("^[A-Z0-9]{5,8}$")
    }
}
