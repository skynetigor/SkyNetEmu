package com.skynetemu.app.steamaccount

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FakeBackend : SteamAuthBackend {
    var listener: SteamAuthBackend.Listener? = null
    var password: String? = null
    var signInCalls = 0
    var qrCalls = 0
    val codes = mutableListOf<String>()
    var useCodeInsteadCalls = 0
    var cancelCalls = 0
    var checkResult = SessionCheck(SessionState.VALID)
    var signOutResult = true
    var signOutCalls = 0

    private val attempt = object : SteamAuthBackend.Attempt {
        override fun submitCode(code: String) { codes.add(code) }
        override fun useCodeInstead() { useCodeInsteadCalls++ }
        override fun cancel() { cancelCalls++ }
    }

    override fun signIn(account: String, password: CharArray, listener: SteamAuthBackend.Listener): SteamAuthBackend.Attempt {
        signInCalls++; this.password = String(password); this.listener = listener; return attempt
    }
    override fun signInWithQr(listener: SteamAuthBackend.Listener): SteamAuthBackend.Attempt { qrCalls++; this.listener = listener; return attempt }
    override fun check(account: SteamAccount) = checkResult
    override fun signOut(account: SteamAccount): Boolean { signOutCalls++; return signOutResult }
}

class SteamSignInModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var backend: FakeBackend
    private lateinit var cipher: FakeCipher
    private lateinit var store: SteamAccountStore
    private lateinit var log: SteamSessionLog
    private lateinit var model: SteamSignInModel
    private var remembered = "last"
    private var now = 1_700_000_000_000L
    private val seen = mutableListOf<SignInState>()

    @Before
    fun setUp() {
        backend = FakeBackend()
        cipher = FakeCipher()
        store = SteamAccountStore(File(tmp.root, "acct.bin"), cipher)
        log = SteamSessionLog(File(tmp.root, "log.txt")) { now }
        model = SteamSignInModel(backend, store, log, { remembered }, { remembered = it }, { it.run() }) { now }
        model.observe { seen.add(it) }
    }

    private fun signedInAccount() = SteamAccount("jdoe", 7656L, fakeToken(iat = now / 1000 - 7200), now)
    private fun form() = model.state as SignInState.Form

    @Test
    fun withNothingStoredTheFirstScreenIsTheFormWithTheLastAccountName() {
        model.start()
        assertEquals(SignInState.Form("last"), model.state)
    }

    @Test
    fun aStoredAccountStartsSignedInAndTheCheckConfirmsIt() {
        store.save(signedInAccount())
        model.start()
        val s = model.state as SignInState.SignedIn
        assertEquals("jdoe", s.account)
        assertEquals(CheckState.Valid(now), s.check)
        assertTrue(log.lines().single().contains("event=check result=VALID token_age_s=7200"))
    }

    @Test
    fun aRejectedStoredSignInTurnsIntoTheSessionEndedFormAndIsForgotten() {
        store.save(signedInAccount())
        backend.checkResult = SessionCheck(SessionState.REJECTED, 15)
        model.start()
        assertEquals(SignInState.Form("jdoe", sessionEnded = true), model.state)
        assertNull(store.load())
        assertTrue(cipher.destroyed)
        assertTrue(log.lines().single().contains("REJECTED_eresult_15"))
    }

    @Test
    fun noConnectionKeepsTheAccountAndSaysNothingIsKnown() {
        store.save(signedInAccount())
        backend.checkResult = SessionCheck(SessionState.OFFLINE)
        model.start()
        assertEquals(CheckState.Offline, (model.state as SignInState.SignedIn).check)
        assertNotNull(store.load())
    }

    @Test
    fun anEmptyOrBadAccountNameNeverReachesSteam() {
        model.signIn("", "pw".toCharArray())
        assertTrue(form().error!!.contains("account name"))
        model.signIn("has space", "pw".toCharArray())
        assertTrue(form().error!!.contains("account name"))
        model.signIn("jdoe", CharArray(0))
        assertTrue(form().error!!.contains("password"))
        assertEquals(0, backend.signInCalls)
    }

    @Test
    fun theEmailCodeFlowEndsSignedInAndSaved() {
        model.signIn(" jdoe ", "secret".toCharArray())
        assertEquals("jdoe", remembered)
        assertEquals("secret", backend.password)
        assertEquals(SignInState.Working, model.state)
        backend.listener!!.onEmailCode("j***@mail.com", false)
        assertEquals(SignInState.EnterCode(CodeKind.EMAIL, "j***@mail.com", null, false), model.state)
        model.submitCode("ab c12")
        assertEquals(listOf("ABC12"), backend.codes)
        assertTrue((model.state as SignInState.EnterCode).checking)
        backend.listener!!.onSuccess(AuthSuccess("jdoe", 7656L, fakeToken()))
        val s = model.state as SignInState.SignedIn
        assertEquals("jdoe", s.account)
        assertEquals("jdoe", store.load()!!.accountName)
        assertTrue(log.lines().any { it.contains("event=sign_in result=OK") })
    }

    @Test
    fun aWrongCodeShowsTheMessageAndAllowsAnotherTry() {
        model.signIn("jdoe", "secret".toCharArray())
        backend.listener!!.onEmailCode(null, false)
        model.submitCode("AAAAA")
        backend.listener!!.onEmailCode(null, true)
        val s = model.state as SignInState.EnterCode
        assertEquals(SteamSignInMessages.WRONG_CODE, s.error)
        assertFalse(s.checking)
        model.submitCode("BBBBB")
        assertEquals(listOf("AAAAA", "BBBBB"), backend.codes)
    }

    @Test
    fun aCodeIsSubmittedOnceWhileItIsBeingChecked() {
        model.signIn("jdoe", "secret".toCharArray())
        backend.listener!!.onDeviceCode(false)
        model.submitCode("AAAAA")
        model.submitCode("AAAAA")
        assertEquals(1, backend.codes.size)
    }

    @Test
    fun aCodeThatCannotBeACodeIsRefusedHere() {
        model.signIn("jdoe", "secret".toCharArray())
        backend.listener!!.onDeviceCode(false)
        model.submitCode("12")
        assertTrue(backend.codes.isEmpty())
        assertEquals(SteamSignInMessages.WRONG_CODE, (model.state as SignInState.EnterCode).error)
    }

    @Test
    fun approvalInTheAppCanFallBackToACode() {
        model.signIn("jdoe", "secret".toCharArray())
        backend.listener!!.onApproval(true)
        assertEquals(SignInState.WaitApproval(true), model.state)
        model.useCodeInstead()
        assertEquals(1, backend.useCodeInsteadCalls)
        backend.listener!!.onDeviceCode(false)
        assertEquals(CodeKind.APP, (model.state as SignInState.EnterCode).kind)
    }

    @Test
    fun aWrongPasswordKeepsTheAccountAndNamesTheProblem() {
        model.signIn("jdoe", "secret".toCharArray())
        backend.listener!!.onFailure(AuthFailure(eresult = 5))
        assertEquals(SignInState.Form("jdoe", error = SteamSignInMessages.forResult(5)), model.state)
        assertTrue(log.lines().single().contains("FAILED_eresult_5"))
    }

    @Test
    fun noConnectionIsNotAWrongPassword() {
        model.signIn("jdoe", "secret".toCharArray())
        backend.listener!!.onFailure(AuthFailure(network = true))
        assertEquals(SteamSignInMessages.NO_NETWORK, form().error)
    }

    @Test
    fun cancelGoesBackToTheFormAndLateAnswersAreIgnored() {
        model.signIn("jdoe", "secret".toCharArray())
        val late = backend.listener!!
        model.cancel()
        assertEquals(SignInState.Form("jdoe"), model.state)
        assertEquals(1, backend.cancelCalls)
        late.onSuccess(AuthSuccess("jdoe", 1, fakeToken()))
        late.onEmailCode(null, false)
        assertEquals(SignInState.Form("jdoe"), model.state)
        assertNull(store.load())
    }

    @Test
    fun theQrTabShowsEachChallengeAndEndsSignedIn() {
        model.start()
        model.chooseTab(SignInTab.QR)
        assertEquals(SignInState.Qr(null, null), model.state)
        backend.listener!!.onQr("https://s.team/q/1")
        assertEquals(SignInState.Qr("https://s.team/q/1", null), model.state)
        backend.listener!!.onQr("https://s.team/q/2")
        assertEquals(SignInState.Qr("https://s.team/q/2", null), model.state)
        backend.listener!!.onSuccess(AuthSuccess("jdoe", 1, fakeToken()))
        assertTrue(model.state is SignInState.SignedIn)
    }

    @Test
    fun aQrFailureStaysOnTheQrTabAndBackToThePasswordGoesToTheForm() {
        model.start()
        model.chooseTab(SignInTab.QR)
        backend.listener!!.onFailure(AuthFailure(network = true))
        assertEquals(SignInState.Qr(null, SteamSignInMessages.NO_NETWORK), model.state)
        model.chooseTab(SignInTab.PASSWORD)
        assertEquals(SignInState.Form("last"), model.state)
        assertEquals(0, backend.cancelCalls)   // the attempt had already ended
    }

    @Test
    fun leavingTheQrTabWhileItIsWaitingCancelsTheAttempt() {
        model.start()
        model.chooseTab(SignInTab.QR)
        backend.listener!!.onQr("https://s.team/q/1")
        model.chooseTab(SignInTab.PASSWORD)
        assertEquals(SignInState.Form("last"), model.state)
        assertEquals(1, backend.cancelCalls)
    }

    @Test
    fun signOutAsksFirstThenEndsTheSessionAndForgetsTheAccount() {
        store.save(signedInAccount())
        model.start()
        model.requestSignOut()
        assertTrue((model.state as SignInState.SignedIn).confirmingSignOut)
        model.dismissSignOut()
        assertFalse((model.state as SignInState.SignedIn).confirmingSignOut)
        model.requestSignOut()
        model.confirmSignOut()
        assertEquals(1, backend.signOutCalls)
        assertEquals(SignInState.Form("jdoe"), model.state)
        assertNull(store.load())
        assertTrue(log.lines().last().contains("event=sign_out result=OK"))
    }

    @Test
    fun signOutWithoutConnectionStillSignsOutHereAndSaysSo() {
        store.save(signedInAccount())
        backend.signOutResult = false
        model.start()
        model.requestSignOut()
        model.confirmSignOut()
        val form = form()
        assertTrue(form.notice!!.contains("could not be reached"))
        assertNull(store.load())
    }

    @Test
    fun noSecretReachesTheLogOrAnyStateText() {
        model.signIn("jdoe", "hunter2-password".toCharArray())
        backend.listener!!.onFailure(AuthFailure(eresult = 5))
        backend.listener!!.onFailure(AuthFailure(eresult = 5))
        val everything = (log.lines() + seen.map { it.toString() }).joinToString("\n")
        assertFalse(everything.contains("hunter2-password"))
    }

    @Test
    fun theCallersPasswordArrayIsWipedAfterTheHandOver() {
        val pw = "secret".toCharArray()
        model.signIn("jdoe", pw)
        assertTrue(pw.all { it == '\u0000' })
    }
}
