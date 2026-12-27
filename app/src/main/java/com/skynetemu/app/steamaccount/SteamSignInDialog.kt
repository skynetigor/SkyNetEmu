package com.skynetemu.app.steamaccount

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.text.format.DateUtils
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.winlator.cmod.ui.GamepadNavigation
import com.winlator.cmod.ui.theme.WinZTheme

/**
 * The Steam sign-in dialog (Settings > Environments > Steam account). One card whose content is the state of a [SteamSignInModel]; the words,
 * the states and the reasons are in docs/steam-app-client-ux-phase1-2026-12-26.md of the companion repository.
 */
object SteamSignInDialog {
    @JvmStatic
    fun show(context: Context, onClosed: Runnable?) {
        val model = SteamAccounts.newModel(context)
        val dialog = ComponentDialog(context, com.winlator.cmod.R.style.GameSavesDialog)
        dialog.show()
        val controllerInput = dialog.window?.let(GamepadNavigation::install)
        dialog.setOnDismissListener {
            controllerInput?.close()
            model.close()
            onClosed?.run()
        }
        dialog.window?.apply {
            // No screenshots or recents thumbnail of a password being typed. Only a debug build can lift this, to take screenshots of the screens.
            if (!SteamAccounts.allowScreenshots(context)) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            decorView.setBackgroundColor(AndroidColor.TRANSPARENT)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.setContentView(ComposeView(context).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setContent { WinZTheme { SteamSignInPanel(model, autoFocus = !SteamAccounts.allowScreenshots(context), onClose = dialog::dismiss) } }
        })
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        model.start()
    }
}

private object Words {
    const val TRUST = "Your password goes to Steam only. SkyNetEmu does not save it."
    const val QR_NEEDS_APP = "Needs the Steam mobile app with Steam Guard."
    const val ENDED = "Steam ended your session. This happens now and then. Your games and settings are untouched."
}

/** True while the sign-in card sits inside a page (the Steam tab) instead of floating over the screen: no scrim, no close button. */
private val LocalInline = androidx.compose.runtime.compositionLocalOf { false }

@Composable
internal fun SteamSignInPanel(model: SteamSignInModel, autoFocus: Boolean = true, inline: Boolean = false, onClose: () -> Unit) {
    var state by remember { mutableStateOf(model.state) }
    DisposableEffect(model) {
        val subscription = model.observe { state = it }
        onDispose { subscription.close() }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalInline provides inline) {
    Box(
        Modifier
            .fillMaxSize()
            .then(if (inline) Modifier else Modifier.background(Color.Black.copy(alpha = 0.6f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (inline) MaterialTheme.colorScheme.surface.copy(alpha = 0.92f) else MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.padding(16.dp).widthIn(max = 460.dp).fillMaxWidth().imePadding(),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (val s = state) {
                    is SignInState.Form -> FormCard(s, model, autoFocus, onClose)
                    SignInState.Working -> WorkingCard(model, onClose)
                    is SignInState.EnterCode -> CodeCard(s, model, autoFocus, onClose)
                    is SignInState.WaitApproval -> ApprovalCard(s, model, onClose)
                    is SignInState.Qr -> QrCard(s, model, onClose)
                    is SignInState.SignedIn -> SignedInCard(s, model, onClose)
                }
            }
        }
    }
    }
}

@Composable
private fun Header(title: String, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (!LocalInline.current) IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Close") }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** An error under the thing that needs fixing: an icon and words, announced to screen readers. */
@Composable
private fun ErrorLine(text: String) {
    Row(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.ErrorOutline, contentDescription = "Error", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Waiting(text: String) {
    Row(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Actions(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) { content() }
}

// --- the form ---------------------------------------------------------------------------------------------------------------------------

@Composable
private fun FormCard(s: SignInState.Form, model: SteamSignInModel, autoFocus: Boolean, onClose: () -> Unit) {
    var account by remember(s.account) { mutableStateOf(s.account) }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val accountFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    fun submit() {
        if (account.isBlank() || password.isEmpty()) return
        val chars = password.toCharArray()
        password = ""
        focus.clearFocus()
        model.signIn(account, chars)
    }
    // The first empty field gets the focus (and so the keyboard), unless a debug screenshot run asked to keep the keyboard away.
    LaunchedEffect(Unit) { if (autoFocus) (if (account.isBlank()) accountFocus else passwordFocus).requestFocus() }

    Header(if (s.sessionEnded) "Sign in again" else "Sign in to Steam", onClose)
    if (s.sessionEnded) Hint(Words.ENDED)
    s.notice?.let { Hint(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = true, onClick = { }, label = { Text("Password") })
        FilterChip(selected = false, onClick = { model.chooseTab(SignInTab.QR) }, label = { Text("QR code") })
    }
    OutlinedTextField(
        value = account,
        onValueChange = { account = it.filter { c -> !c.isWhitespace() }.take(64) },
        label = { Text("Account name") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
        modifier = Modifier.fillMaxWidth().focusRequester(accountFocus),
    )
    OutlinedTextField(
        value = password,
        onValueChange = { password = it.take(256) },
        label = { Text("Password") },
        singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        trailingIcon = {
            IconButton(onClick = { show = !show }) {
                Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = if (show) "Hide password" else "Show password")
            }
        },
        modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus),
    )
    Hint(Words.TRUST)
    s.error?.let { ErrorLine(it) }
    Actions {
        if (!LocalInline.current) TextButton(onClick = onClose) { Text("Cancel") }
        Button(onClick = { submit() }, enabled = account.isNotBlank() && password.isNotEmpty()) { Text("Sign in") }
    }
}

@Composable
private fun WorkingCard(model: SteamSignInModel, onClose: () -> Unit) {
    Header("Signing in…", onClose)
    Waiting("Contacting Steam…")
    Actions { TextButton(onClick = { model.cancel() }) { Text("Cancel") } }
}

// --- Steam Guard ------------------------------------------------------------------------------------------------------------------------

@Composable
private fun CodeCard(s: SignInState.EnterCode, model: SteamSignInModel, autoFocus: Boolean, onClose: () -> Unit) {
    var code by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    // A refused code leaves the box empty for the next try.
    LaunchedEffect(s.checking) { if (!s.checking) { code = ""; if (autoFocus) focus.requestFocus() } }
    fun send(value: String) { if (value.length >= 5 && !s.checking) model.submitCode(value) }

    Header(if (s.kind == CodeKind.EMAIL) "Check your email" else "Enter your Steam Guard code", onClose)
    Hint(
        when {
            s.kind == CodeKind.APP -> "Open the Steam mobile app, then Steam Guard, and type the code."
            s.emailHint != null -> "Steam sent a code to ${s.emailHint}."
            else -> "Steam sent a code to the email address of your account."
        },
    )
    OutlinedTextField(
        value = code,
        onValueChange = { raw ->
            val next = raw.filter { it.isLetterOrDigit() }.uppercase().take(8)
            code = next
            // Steam's codes have five characters: send as soon as they are all there, as Steam's own client does.
            if (next.length == 5) send(next)
        },
        label = { Text("Code") },
        singleLine = true,
        enabled = !s.checking,
        textStyle = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace, letterSpacing = 6.sp),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { send(code) }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
    if (s.checking) Waiting("Checking the code…")
    s.error?.let { ErrorLine(it) }
    Actions {
        TextButton(onClick = { model.cancel() }) { Text("Cancel") }
        Button(onClick = { send(code) }, enabled = code.length >= 5 && !s.checking) { Text("Next") }
    }
}

@Composable
private fun ApprovalCard(s: SignInState.WaitApproval, model: SteamSignInModel, onClose: () -> Unit) {
    Header("Approve in the Steam app", onClose)
    Hint("Open the Steam mobile app and tap Approve. This screen continues by itself.")
    Waiting("Waiting for your approval…")
    Actions {
        if (s.canEnterCode) TextButton(onClick = { model.useCodeInstead() }) { Text("Enter a code instead") }
        TextButton(onClick = { model.cancel() }) { Text("Cancel") }
    }
}

// --- QR code ----------------------------------------------------------------------------------------------------------------------------

@Composable
private fun QrCard(s: SignInState.Qr, model: SteamSignInModel, onClose: () -> Unit) {
    Header("Sign in with the Steam app", onClose)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = false, onClick = { model.chooseTab(SignInTab.PASSWORD) }, label = { Text("Password") })
        FilterChip(selected = true, onClick = { }, label = { Text("QR code") })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(176.dp), contentAlignment = Alignment.Center) {
            if (s.url != null) QrImage(s.url) else if (s.error == null) CircularProgressIndicator(modifier = Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("1  Open the Steam mobile app", style = MaterialTheme.typography.bodyMedium)
            Text("2  Open Steam Guard", style = MaterialTheme.typography.bodyMedium)
            Text("3  Scan this code", style = MaterialTheme.typography.bodyMedium)
        }
    }
    Hint(Words.QR_NEEDS_APP)
    s.error?.let { ErrorLine(it) }
    Actions {
        TextButton(onClick = { model.chooseTab(SignInTab.PASSWORD) }) { Text("Cancel") }
        if (s.error != null) Button(onClick = { model.cancel(); model.chooseTab(SignInTab.QR) }) { Text("Try again") }
    }
}

/** The challenge as a QR code: black modules on a white square with a quiet zone, whatever the theme (scanners need that contrast). */
@Composable
private fun QrImage(url: String) {
    val matrix = remember(url) {
        QRCodeWriter().encode(
            url, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
        )
    }
    Canvas(
        Modifier
            .size(176.dp)
            .background(Color.White, RoundedCornerShape(8.dp))
            .padding(10.dp)
            .semantics { contentDescription = "Sign-in code. Scan it with the Steam mobile app." },
    ) {
        val cell = size.width / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix.get(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

// --- signed in --------------------------------------------------------------------------------------------------------------------------

@Composable
private fun SignedInCard(s: SignInState.SignedIn, model: SteamSignInModel, onClose: () -> Unit) {
    Header("Steam", onClose)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Text(s.account.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column {
            Text(s.account, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Signed in on this device", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    when (val check = s.check) {
        CheckState.Checking -> Waiting("Checking the session…")
        is CheckState.Valid -> Text(
            "Session checked ${relative(check.atMillis)} ✓",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        CheckState.Offline -> Hint("Could not reach Steam to check the session. You stay signed in.")
        CheckState.Unknown -> Hint("The session could not be checked just now.")
    }
    Hint("Your password is not stored here.")
    RuntimeRows()
    if (s.busy) Waiting("Signing out…")
    val context = LocalContext.current
    Actions {
        TextButton(onClick = onClose) { Text("Close") }
        Button(
            onClick = { model.requestSignOut() },
            enabled = !s.busy,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
        ) { Text("Sign out") }
    }
    if (s.confirmingSignOut) {
        AlertDialog(
            onDismissRequest = { model.dismissSignOut() },
            title = { Text("Sign out of Steam?") },
            text = { Text("This signs you out on this device and ends the session with Steam. Downloaded games stay.") },
            confirmButton = { TextButton(onClick = { model.confirmSignOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { model.dismissSignOut() }) { Text("Cancel") } },
        )
    }
}

/** What the card needs from a runtime (Valve's client libraries, downloaded once): whether it is there, how big the download is, and how to install it. */
private class RuntimeAccess(val isInstalled: () -> Boolean, val downloadMb: () -> Long, val install: ((Float, String) -> Unit) -> Unit)

/** One runtime of Valve's Steam client libraries (see SteamWindowsRuntime): shown installed, or offered to install. */
@Composable
private fun RuntimeRow(title: String, why: String, installedText: String, access: RuntimeAccess) {
    var installed by remember { mutableStateOf(access.isInstalled()) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var phase by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        when {
            installed -> Hint(installedText)
            progress != null -> {
                Hint("$phase…")
                LinearProgressIndicator(progress = { progress ?: 0f }, modifier = Modifier.fillMaxWidth())
            }
            else -> {
                Hint("$why ${access.downloadMb()} MB, downloaded once from Valve.")
                OutlinedButton(onClick = {
                    error = null
                    progress = 0f
                    Thread {
                        try {
                            access.install { f, p -> progress = f; phase = p }
                            installed = true
                        } catch (e: java.io.IOException) {
                            error = e.message ?: "The download did not work."
                        }
                        progress = null
                    }.start()
                }) { Text("Install") }
            }
        }
        error?.let { ErrorLine(it) }
    }
}

@Composable
private fun RuntimeRows() {
    val context = LocalContext.current
    val windows = remember { SteamAccounts.runtime(context) }
    val linux = remember { SteamAccounts.linuxRuntime(context) }
    RuntimeRow(
        "Windows runtime",
        "Windows games need a small part of Valve's Steam client to find your sign-in:",
        "Installed. Windows games can start with this Steam sign-in.",
        RuntimeAccess({ windows.isInstalled() }, { windows.downloadSize / 1_000_000 }, { p -> windows.install { f, t -> p(f, t) } }),
    )
    RuntimeRow(
        "Linux runtime",
        "Linux games need a small part of Valve's Steam client to find your sign-in:",
        "Installed. Linux games can start with this Steam sign-in.",
        RuntimeAccess({ linux.isInstalled() }, { linux.downloadSize / 1_000_000 }, { p -> linux.install { f, t -> p(f, t) } }),
    )
    // Steam lets one device play at a time: the newest wins. Offline mode would avoid this and is not available yet.
    Hint("A game started this way puts your account online on this device. If a game is running on another device of yours, it stops.")
}

private fun relative(atMillis: Long): String {
    val now = System.currentTimeMillis()
    return if (now - atMillis < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(atMillis, now, DateUtils.MINUTE_IN_MILLIS).toString()
}
