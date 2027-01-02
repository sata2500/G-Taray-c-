package com.gtarayici.browser.ui.screens

import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.Button
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.security.AppLock
import com.gtarayici.browser.ui.designsystem.RowIcon
import com.gtarayici.browser.ui.designsystem.Spacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Parola alanının durumu: yazılan parola, hata metni ve "Kilidi aç" işlemi (deneme sınırı dahil). */
private class PasswordEntry(private val scope: CoroutineScope, private val submitPassword: suspend (String) -> String?) {
    var text by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Parola denetleniyor (özet hesabı bir saniye kadar sürebilir). */
    var busy by mutableStateOf(false)
        private set

    fun change(value: String) {
        text = value
        error = null
    }

    fun submit() {
        if (text.isEmpty() || busy) return
        busy = true
        scope.launch {
            try {
                error = submitPassword(text)
                if (error != null) text = ""
            } finally {
                busy = false
            }
        }
    }
}

/** [key] alanını uygulama parolasıyla açar; olmazsa kullanıcıya gösterilecek nedeni döndürür. */
@Composable
private fun rememberPasswordEntry(key: String, onUnlocked: () -> Unit = {}): PasswordEntry {
    val lock = LocalContext.current.components.appLock
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    return remember(key) {
        PasswordEntry(scope) { password ->
            if (lock.unlockWithPassword(key, password)) {
                onUnlocked()
                null
            } else {
                passwordError(lock, resources)
            }
        }
    }
}

/** Yanlış parola ya da bekleme süresi metni. */
internal fun passwordError(lock: AppLock, resources: android.content.res.Resources): String {
    val wait = lock.lockoutSeconds()
    return if (wait > 0) resources.getString(R.string.lock_wait, wait) else resources.getString(R.string.lock_wrong_password)
}

@Composable
private fun PasswordField(entry: PasswordEntry, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = entry.text,
        onValueChange = entry::change,
        singleLine = true,
        readOnly = entry.busy,
        label = { Text(stringResource(R.string.lock_password)) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { entry.submit() }),
        isError = entry.error != null,
        supportingText = entry.error?.let { { Text(it) } },
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Uygulamadaki tek kilit ekranı: kilitli profil, gizli sekmeler, gizli kasa ve kayıtlı parolalar bunu kullanır.
 * Uygulama parolası ayarlıysa parola alanı, cihazda varsa parmak izi/yüz düğmesi gösterilir.
 */
@Composable
fun LockScreen(
    title: String,
    lockKey: String,
    modifier: Modifier = Modifier,
    /** Sayfanın kendi zemini görünecekse (ör. sekmelerin duvar kâğıdı) saydam verilir. */
    background: Color = MaterialTheme.colorScheme.surface,
    body: String = stringResource(R.string.lock_subtitle),
    /** Kilidi açmadan çıkış: gizli sekmelerde "Normal sekmelere dön", profilde "Başka profile geç". */
    leave: Pair<Int, () -> Unit>? = null,
    onBiometric: () -> Unit,
) {
    val context = LocalContext.current
    val lock = context.components.appLock
    val entry = rememberPasswordEntry(lockKey)
    Box(modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(Spacing.xxl),
        ) {
            val glow = MaterialTheme.colorScheme.primary
            Box(
                Modifier.size(136.dp).background(Brush.radialGradient(listOf(glow.copy(alpha = 0.28f), Color.Transparent)), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                RowIcon(
                    if (lock.hasBiometrics(context)) Icons.Rounded.Fingerprint else Icons.Rounded.Lock,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    container = MaterialTheme.colorScheme.primaryContainer,
                    size = 84.dp,
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.sm),
            )
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = Spacing.lg),
            )
            if (lock.hasPassword) {
                PasswordField(entry)
                Button(onClick = entry::submit, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = entry.text.isNotEmpty() && !entry.busy) {
                    Text(stringResource(R.string.lock_unlock))
                }
            }
            if (!lock.hasPassword) {
                Button(onClick = onBiometric, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { BiometricLabel(R.string.lock_unlock) }
            } else if (lock.hasBiometrics(context)) {
                TextButton(onClick = onBiometric) { BiometricLabel(R.string.lock_use_biometric) }
            }
            leave?.let { (label, onLeave) -> TextButton(onClick = onLeave) { Text(stringResource(label)) } }
        }
    }
}

@Composable
private fun BiometricLabel(text: Int) {
    Icon(Icons.Rounded.Fingerprint, null)
    Text(stringResource(text), modifier = Modifier.padding(start = Spacing.sm))
}

/**
 * Parola penceresi: kilit ekranı olmayan yerlerde (profile geçiş, eşitleme anahtarı, yedekleme, kilit ayarı) kullanıcı
 * "Parola kullan"ı seçince ya da cihazda parmak izi yoksa açılır. Arayüzün en üstünde bir kez durur.
 */
@Composable
fun UnlockDialog() {
    val lock = LocalContext.current.components.appLock
    val request = lock.passwordRequest ?: return
    val entry = rememberPasswordEntry(request.key) { lock.finishPasswordRequest(true) }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = { lock.finishPasswordRequest(false) },
        icon = { Icon(Icons.Rounded.Lock, null) },
        title = { Text(request.title, textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                request.subtitle?.let { Text(it) }
                PasswordField(entry, Modifier.focusRequester(focus))
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(onClick = entry::submit, enabled = entry.text.isNotEmpty() && !entry.busy) { Text(stringResource(R.string.lock_unlock)) }
        },
        dismissButton = {
            TextButton(onClick = { lock.finishPasswordRequest(false) }) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
