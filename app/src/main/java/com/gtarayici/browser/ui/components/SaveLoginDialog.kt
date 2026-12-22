package com.gtarayici.browser.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.rememberFullSheetState
import com.gtarayici.browser.ui.feedback.UiText

/** Giriş yapılınca "Parola kaydedilsin mi?" / "Parola güncellensin mi?" sorusu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveLoginSheet() {
    val components = LocalContext.current.components
    val prompts = components.loginSavePrompts
    val pending = prompts.pending.collectAsState().value ?: return
    var username by remember(pending) { mutableStateOf(pending.entry.username) }
    var password by remember(pending) { mutableStateOf(pending.entry.password) }
    var visible by remember(pending) { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = { prompts.dismiss() }, sheetState = rememberFullSheetState()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = Spacing.xl, end = Spacing.xl, bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (pending.update) R.string.passwords_update_title else R.string.passwords_save_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(pending.host, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                singleLine = true,
                label = { Text(stringResource(R.string.passwords_username)) },
                keyboardOptions = com.gtarayici.browser.ui.designsystem.Keyboards.username,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                singleLine = true,
                label = { Text(stringResource(R.string.passwords_password)) },
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            stringResource(if (visible) R.string.passwords_hide else R.string.passwords_show),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!pending.update) {
                    TextButton(onClick = { prompts.never() }) { Text(stringResource(R.string.passwords_never_here)) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { prompts.dismiss() }) { Text(stringResource(R.string.action_not_now)) }
                Button(
                    onClick = {
                        prompts.save(username, password)
                        components.messenger.success(
                            UiText.res(if (pending.update) R.string.passwords_updated else R.string.passwords_saved),
                        )
                    },
                    enabled = password.isNotEmpty(),
                ) { Text(stringResource(if (pending.update) R.string.action_update else R.string.action_save)) }
            }
        }
    }
}
