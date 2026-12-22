package com.gtarayici.browser.ui.screens

import androidx.compose.foundation.selection.toggleable

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.gtarayici.browser.vpn.ProfileVpnMode
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.gtarayici.browser.ui.designsystem.ListRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gtarayici.browser.R
import com.gtarayici.browser.components
import com.gtarayici.browser.data.DEFAULT_PROFILE_ID
import com.gtarayici.browser.data.Profile
import com.gtarayici.browser.profiles.PROFILE_COLORS
import com.gtarayici.browser.ui.BrowserController
import com.gtarayici.browser.ui.designsystem.AddFab
import com.gtarayici.browser.ui.components.colorOption
import com.gtarayici.browser.ui.designsystem.OverlayScaffold

fun profileColor(profile: Profile) = Color(PROFILE_COLORS[profile.colorIndex.mod(PROFILE_COLORS.size)])

@Composable
fun ProfileAvatar(profile: Profile, size: Dp = 32.dp, selected: Boolean = false) {
    // Profile bir Google hesabı bağlıysa onun fotoğrafı gösterilir.
    val accounts by LocalContext.current.components.googleAccounts.accounts.collectAsState()
    val photo = accounts[profile.id]?.photo
    if (photo != null) {
        val image = remember(photo) { photo.asImageBitmap() }
        androidx.compose.foundation.Image(
            image,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
        )
        return
    }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(profileColor(profile))
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            profile.name.firstOrNull()?.uppercase() ?: "?",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.45f).sp,
        )
    }
}

@Composable
fun ProfilesScreen(controller: BrowserController, onBack: () -> Unit) {
    val components = LocalContext.current.components
    val profiles by components.profiles.profiles.collectAsState()
    val active by components.profiles.active.collectAsState()
    var editing by remember { mutableStateOf<Profile?>(null) }
    var creating by remember { mutableStateOf(false) }

    OverlayScaffold(
        title = stringResource(R.string.profiles_title),
        onBack = onBack,
        floatingActionButton = {
            AddFab(stringResource(R.string.profile_add)) { creating = true }
        },
    ) { modifier ->
        LazyColumn(modifier) {
            item {
                Text(
                    stringResource(R.string.profiles_info),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(profiles, key = { it.id }) { profile ->
                ListRow(
                    leading = { ProfileAvatar(profile, 40.dp, selected = profile.id == active.id) },
                    headline = { Text(profile.name) },
                    supporting = {
                        val parts = listOfNotNull(
                            stringResource(R.string.profile_active).takeIf { profile.id == active.id },
                            stringResource(R.string.profile_locked).takeIf { profile.locked },
                        )
                        if (parts.isNotEmpty()) Text(parts.joinToString(" · "))
                    },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (profile.locked) Icon(Icons.Rounded.Lock, null, modifier = Modifier.size(18.dp))
                            // Kilitli profil kimlik sorulmadan düzenlenemez: kilidi buradan kaldırılabiliyordu.
                            IconButton(onClick = { controller.withProfileUnlocked(profile) { editing = profile } }) {
                                Icon(Icons.Rounded.Edit, stringResource(R.string.profile_edit))
                            }
                        }
                    },
                    modifier = Modifier.clickable { controller.switchProfile(profile) },
                )
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }

    if (creating) {
        ProfileEditor(
            initial = null,
            initialVpn = ProfileVpnMode.Global,
            onSave = { name, color, locked, vpnMode ->
                creating = false
                val created = components.profiles.create(name, color, locked)
                components.profileVpn.set(created.id, vpnMode)
                controller.switchProfile(created)
            },
            onDelete = null,
            onDismiss = { creating = false },
        )
    }
    editing?.let { profile ->
        ProfileEditor(
            initial = profile,
            initialVpn = components.profileVpn.modeFor(profile.id),
            onSave = { name, color, locked, vpnMode ->
                editing = null
                components.profiles.update(profile.copy(name = name.ifBlank { profile.name }, colorIndex = color, locked = locked))
                components.profileVpn.set(profile.id, vpnMode)
            },
            onDelete = if (profile.id != DEFAULT_PROFILE_ID) {
                {
                    editing = null
                    controller.deleteProfile(profile)
                }
            } else {
                null
            },
            onDismiss = { editing = null },
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ProfileEditor(
    initial: Profile?,
    initialVpn: ProfileVpnMode,
    onSave: (String, Int, Boolean, ProfileVpnMode) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var color by remember { mutableIntStateOf(initial?.colorIndex ?: (1 until PROFILE_COLORS.size).random()) }
    var locked by remember { mutableStateOf(initial?.locked ?: false) }
    var vpnMode by remember { mutableStateOf(initialVpn) }
    var confirmDelete by remember { mutableStateOf(false) }

    // Alt sayfa klavyenin üstünde kalır, uzun içeriği kayar; düğmeler hep görünür. (Ortadaki pencerede "Kaydet"
    // klavyenin altında kalıyor, dokunuş klavyedeki öneriye gidiyordu.)
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = com.gtarayici.browser.ui.designsystem.rememberFullSheetState(),
    ) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
            Text(
                stringResource(if (initial == null) R.string.profile_add else R.string.profile_edit),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.profile_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                com.gtarayici.browser.ui.designsystem.ColorPicker(
                    colors = PROFILE_COLORS.map { Color(it) },
                    selected = color,
                    onSelect = { color = it },
                )
                Spacer(Modifier.height(8.dp))
                // Pencere dar olduğu için açıklama anahtarın altında tam genişlikte (büyük yazıda dar sütuna sıkışıyordu).
                Column(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = locked, role = androidx.compose.ui.semantics.Role.Switch) { locked = it }
                        .padding(vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Fingerprint, null)
                        Text(
                            stringResource(R.string.profile_lock),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                        )
                        Switch(checked = locked, onCheckedChange = null)
                    }
                    Text(
                        stringResource(R.string.profile_lock_summary),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                ProfileVpnPicker(vpnMode) { vpnMode = it }
                if (onDelete != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(stringResource(R.string.profile_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                Spacer(Modifier.width(8.dp))
                androidx.compose.material3.Button(onClick = { onSave(name, color, locked, vpnMode) }) {
                    Text(stringResource(R.string.profile_save))
                }
            }
        }
    }

    if (confirmDelete && initial != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.profile_delete_confirm, initial.name)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Profil düzenleyicide VPN kuralı seçimi: genel ayarı izle, kapalı ya da kayıtlı sunuculardan biri. */
@Composable
private fun ProfileVpnPicker(mode: ProfileVpnMode, onChange: (ProfileVpnMode) -> Unit) {
    val servers by LocalContext.current.components.vpn.servers.collectAsState()
    var open by remember { mutableStateOf(false) }
    val label = when (mode) {
        ProfileVpnMode.Global -> stringResource(R.string.profile_vpn_global)
        ProfileVpnMode.Off -> stringResource(R.string.profile_vpn_off)
        is ProfileVpnMode.Server -> servers.firstOrNull { it.id == mode.serverId }
            ?.let { stringResource(R.string.profile_vpn_server, it.name) }
            ?: stringResource(R.string.profile_vpn_global)
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { open = true }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.VpnKey, null)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(stringResource(R.string.profile_vpn), style = MaterialTheme.typography.bodyLarge)
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
                Icon(Icons.Rounded.ArrowDropDown, null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.profile_vpn_global)) },
                    onClick = { open = false; onChange(ProfileVpnMode.Global) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.profile_vpn_off)) },
                    onClick = { open = false; onChange(ProfileVpnMode.Off) },
                )
                servers.forEach { server ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.profile_vpn_server, server.name)) },
                        onClick = { open = false; onChange(ProfileVpnMode.Server(server.id)) },
                    )
                }
            }
        }
        Text(
            stringResource(if (servers.isEmpty()) R.string.profile_vpn_no_servers else R.string.profile_vpn_summary),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Araç çubuğundaki profil simgesine dokununca açılan hızlı profil değiştirici. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSwitcherSheet(controller: BrowserController) {
    val components = LocalContext.current.components
    val profiles by components.profiles.profiles.collectAsState()
    val active by components.profiles.active.collectAsState()
    ModalBottomSheet(
        onDismissRequest = { controller.profileSwitcherOpen = false },
        sheetState = com.gtarayici.browser.ui.designsystem.rememberFullSheetState(),
    ) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            GoogleAccountCard(active)
            Text(
                stringResource(R.string.profile_switch),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            profiles.forEach { profile ->
                ListRow(
                    leading = { ProfileAvatar(profile, 36.dp, selected = profile.id == active.id) },
                    headline = { Text(profile.name) },
                    trailing = {
                        when {
                            profile.id == active.id -> Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                            profile.locked -> Icon(Icons.Rounded.Lock, null)
                        }
                    },
                    modifier = Modifier.clickable { controller.switchProfile(profile) },
                )
            }
            ListRow(
                leading = { Icon(Icons.Rounded.Edit, null) },
                headline = { Text(stringResource(R.string.menu_profiles)) },
                modifier = Modifier.clickable {
                    controller.profileSwitcherOpen = false
                    controller.open(com.gtarayici.browser.ui.Overlay.PROFILES)
                },
            )
        }
    }
}

/**
 * Etkin profilin Google hesabı: bağlıysa fotoğraf, ad ve e-posta ile "Oturumu kapat"; değilse "Google ile oturum aç".
 * Uygulama bir OAuth istemci kimliğiyle derlenmediyse ve hesap yoksa hiç görünmez.
 */
@Composable
private fun GoogleAccountCard(profile: Profile) {
    val context = LocalContext.current
    val repo = context.components.googleAccounts
    val accounts by repo.accounts.collectAsState()
    val account = accounts[profile.id]
    if (account == null && !repo.available) return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.account_sign_in_failed)
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ProfileAvatar(profile, 52.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                if (account != null) {
                    Text(account.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(
                        account.email,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                } else {
                    Text(profile.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(
                        stringResource(R.string.account_sign_in_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (account != null) {
                androidx.compose.material3.TextButton(onClick = { repo.signOut(profile.id) }) {
                    Text(stringResource(R.string.account_sign_out))
                }
            } else {
                androidx.compose.material3.FilledTonalButton(
                    enabled = !busy,
                    onClick = {
                        val activity = context.findActivity() ?: return@FilledTonalButton
                        busy = true
                        scope.launch {
                            val result = repo.signIn(activity, profile.id)
                            busy = false
                            if (result == com.gtarayici.browser.profiles.SignInResult.NoAccount) {
                                context.components.messenger.warning(com.gtarayici.browser.ui.feedback.UiText.res(R.string.account_none_on_device))
                            }
                            if (result is com.gtarayici.browser.profiles.SignInResult.Failed) {
                                com.gtarayici.browser.diagnostics.Diagnostics.log("Google ile oturum açılamadı: ${result.message ?: "bilinmiyor"}")
                                android.widget.Toast.makeText(context, failed, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ) { Text(stringResource(R.string.account_sign_in)) }
            }
        }
    }
}

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
