package com.gtarayici.browser.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.gtarayici.browser.R
import com.gtarayici.browser.ui.designsystem.OverlayScaffold
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.navigation.ForgetWhenGone

@Composable
fun SettingsScreen(
    onClearData: () -> Unit,
    onReport: () -> Unit,
    onBack: () -> Unit,
    onPasswords: () -> Unit = {},
    onForms: () -> Unit = {},
    onFilters: () -> Unit = {},
    onGuide: () -> Unit = {},
    onVpn: () -> Unit = {},
    startPage: SettingsPage? = null,
    onOpenUrl: (String) -> Unit = {},
) {
    /** Girişten açık sayfaya giden yol; boşsa giriş. "İlgili ayarlar"dan geçilince de geri aynı yoldan dönülür. */
    var trail by rememberSaveable(stateSaver = TrailSaver) { mutableStateOf(startPage.toTrail()) }
    // Ekranın durumu geri dönülünce korunur; belirli bir sayfa istenmişse (rehberdeki "Aç") o sayfa öne geçer.
    var shownStart by rememberSaveable { mutableStateOf(startPage) }
    if (shownStart != startPage) {
        shownStart = startPage
        if (startPage != null) trail = startPage.toTrail()
    }
    var query by rememberSaveable { mutableStateOf("") }
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }
    val scrolls = rememberSaveableStateHolder()

    fun back() {
        when {
            trail.isNotEmpty() -> trail = trail.dropLast(1)
            query.isNotEmpty() -> query = ""
            else -> onBack()
        }
    }
    BackHandler(enabled = trail.isNotEmpty() || query.isNotEmpty()) { back() }

    val backup = rememberBackupUi()
    val sync = rememberSyncUi()
    val reflex = rememberReflexState()
    val actions = SettingsActions(
        open = { dialog = it },
        goTo = { page -> if (trail.lastOrNull() != page.name) trail = trail + page.name },
        onReport = onReport,
        onPasswords = onPasswords,
        onForms = onForms,
        onFilters = onFilters,
        onGuide = onGuide,
        onVpn = onVpn,
        onOpenUrl = onOpenUrl,
    )
    val pages = settingsPages(actions, backup, sync)
    val current = trail.lastOrNull()?.let(SettingsPage::valueOf)
    val slide = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()

    OverlayScaffold(title = stringResource(current?.title ?: R.string.menu_settings), onBack = ::back) { modifier ->
        AnimatedContent(
            targetState = trail,
            modifier = modifier,
            transitionSpec = {
                val side = if (targetState.size >= initialState.size) 1 else -1
                (slideInHorizontally(slide) { side * it / 6 } + fadeIn(fade)) togetherWith (slideOutHorizontally(slide) { -side * it / 6 } + fadeOut(fade)) using null
            },
            label = "ayar-sayfasi",
        ) { path ->
            val name = path.lastOrNull()
            // Çıkılan sayfa yeniden açılınca baştan başlar; dönülen sayfa kaldığı yerde durur.
            scrolls.ForgetWhenGone(name ?: HOME) { name == null || name in trail }
            scrolls.SaveableStateProvider(name ?: HOME) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                    when (val page = name?.let(SettingsPage::valueOf)) {
                        null -> {
                            // Arama alanı tek yerde durur: sonuçlar açılınca yeniden oluşturulursa odağı kaybolur, klavye kapanır.
                            SettingsSearchField(query) { query = it }
                            if (query.isBlank()) SettingsHome(reflex, sync, actions) else SettingsSearchResults(query, pages, actions.goTo)
                        }
                        SettingsPage.REFLEX -> ReflexPage(reflex, actions)
                        SettingsPage.BRIDGE -> BridgePage(actions)
                        else -> SettingSections(pages.getValue(page))
                    }
                    Spacer(Modifier.height(Spacing.xl))
                }
            }
        }
    }

    SettingsDialogs(dialog, onDismiss = { dialog = null }, open = { dialog = it }, onClearData = onClearData)
    backup.dialogs()
    sync.dialogs()
}

private const val HOME = "giris"

/** Yol düz metin olarak saklanır: listelerin her türü (ters çevrilmiş görünüm gibi) durum paketine konamıyor. */
private val TrailSaver = Saver<List<String>, String>(save = { it.joinToString("/") }, restore = { text -> text.split('/').filter(String::isNotEmpty) })

private fun SettingsPage?.toTrail(): List<String> = generateSequence(this) { it.parent }.map { it.name }.toList().asReversed()
