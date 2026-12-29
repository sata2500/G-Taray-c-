package com.gtarayici.browser.ui.screens.settings

import androidx.compose.ui.graphics.Color
import com.gtarayici.browser.ui.designsystem.glass
import com.gtarayici.browser.ui.designsystem.glassColors
import com.gtarayici.browser.ui.designsystem.GlassLevel
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.gtarayici.browser.R
import com.gtarayici.browser.search.TextMatch
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.ui.designsystem.AppShape
import com.gtarayici.browser.ui.designsystem.EmptyState
import com.gtarayici.browser.ui.designsystem.InfoRow
import com.gtarayici.browser.ui.designsystem.NavRow
import com.gtarayici.browser.ui.designsystem.SectionCard
import com.gtarayici.browser.ui.designsystem.SectionHeader
import com.gtarayici.browser.ui.designsystem.SegmentedRow
import com.gtarayici.browser.ui.designsystem.Spacing
import com.gtarayici.browser.ui.designsystem.StepsRow
import com.gtarayici.browser.ui.designsystem.SwitchRow
import com.gtarayici.browser.ui.theme.GTarayiciTheme

/**
 * Ayarlar tek bir veri modelinden çizilir: aynı satırlar hem kendi sayfasında hem de arama sonuçlarında kullanılır
 * (önceden her ayar iki kez yazılıyordu ve ikisi birbirinden ayrışabiliyordu).
 */
sealed interface SettingItem {
    val title: String
    val summary: String?
    val icon: ImageVector

    /** Açık/kapalı ayar. */
    class Toggle(
        override val title: String,
        override val summary: String?,
        override val icon: ImageVector,
        val checked: Boolean,
        val onChange: (Boolean) -> Unit,
    ) : SettingItem

    /** Uzun bir listeden seçim: açıklamada seçili değer durur, sonda aşağı ok vardır. */
    class Choice(
        override val title: String,
        override val summary: String?,
        override val icon: ImageVector,
        val onClick: () -> Unit,
    ) : SettingItem

    /** İki üç kısa seçenek satırın içinde görünür; tek dokunuşla değişir. */
    class Segments<T>(
        override val title: String,
        override val summary: String?,
        override val icon: ImageVector,
        val options: List<Pair<T, String>>,
        val selected: T,
        val onSelect: (T) -> Unit,
    ) : SettingItem

    /** Basamaklı kaydırıcı; [below] seçilen basamağın örneğini çizer. */
    class Steps(
        override val title: String,
        override val icon: ImageVector,
        val labels: List<String>,
        val index: Int,
        val below: @Composable (Int) -> Unit = {},
        val onIndex: (Int) -> Unit,
    ) : SettingItem {
        override val summary get() = labels[index]
    }

    /** Pencere açan veya bir işlem başlatan satır. [opensPage] ise sonda ok gösterilir. */
    class Action(
        override val title: String,
        override val summary: String?,
        override val icon: ImageVector,
        val opensPage: Boolean = false,
        val onClick: () -> Unit,
    ) : SettingItem

    /** Yalnızca bilgi (sürüm, lisans…). */
    class Info(override val title: String, override val summary: String, override val icon: ImageVector) : SettingItem
}

/** Başlıklı bir ayar grubu (tek segmentli kart); [note] kartın altında, grubun tamamı için geçerli kısa açıklamadır. */
class SettingSection(val header: String?, val items: List<SettingItem>, val note: String? = null)

@Composable
fun SettingRow(item: SettingItem) = when (item) {
    is SettingItem.Toggle -> SwitchRow(item.title, item.summary, item.checked, item.icon, onCheckedChange = item.onChange)
    is SettingItem.Action -> NavRow(item.title, item.summary, item.icon, showChevron = item.opensPage, onClick = item.onClick)
    is SettingItem.Choice -> NavRow(item.title, item.summary, item.icon, trailingIcon = Icons.Rounded.KeyboardArrowDown, onClick = item.onClick)
    is SettingItem.Segments<*> -> Segments(item)
    is SettingItem.Steps -> StepsRow(item.title, item.icon, item.labels, item.index, item.onIndex, item.below)
    is SettingItem.Info -> InfoRow(item.title, item.summary, item.icon)
}

@Composable
private fun <T> Segments(item: SettingItem.Segments<T>) = SegmentedRow(item.title, item.summary, item.icon, item.options, item.selected, item.onSelect)

@Composable
fun SettingSections(sections: List<SettingSection>) {
    sections.filter { it.items.isNotEmpty() }.forEach { section ->
        if (section.header != null) SectionHeader(section.header) else Spacer(Modifier.padding(top = Spacing.sm))
        SectionCard(section.items.map { item -> { SettingRow(item) } })
        section.note?.let { SectionNote(it) }
    }
}

@Composable
internal fun SectionNote(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = Spacing.lg + Spacing.xs, end = Spacing.lg + Spacing.xs, top = Spacing.sm),
)

/** Arama sonuçları: önce adı uyan sayfalar, sonra eşleşen satırlar bulundukları yerin yolu altında; hepsi burada da değiştirilebilir. */
@Composable
internal fun SettingsSearchResults(query: String, pages: Map<SettingsPage, List<SettingSection>>, onPage: (SettingsPage) -> Unit) {
    val pageHits = pages.keys.filter { matchesSettingQuery(query, stringResource(it.title), stringResource(it.summary)) }
    val results = pages.mapNotNull { (page, sections) ->
        val matches = sections.flatMap { it.items }.filter { matchesSettingQuery(query, it.title, it.summary.orEmpty()) }
        val parent = page.parent
        val path = if (parent == null) stringResource(page.title) else stringResource(R.string.search_path, stringResource(parent.title), stringResource(page.title))
        matches.takeIf { it.isNotEmpty() }?.let { SettingSection(path, it) }
    }
    if (results.isEmpty() && pageHits.isEmpty()) {
        EmptyState(stringResource(R.string.search_try, query.trim()), icon = Icons.Rounded.SearchOff)
        return
    }
    SettingSections(results)
    if (pageHits.isNotEmpty()) {
        SectionHeader(stringResource(R.string.search_pages))
        SectionCard(pageHits.map { page -> { NavRow(stringResource(page.title), stringResource(page.summary), page.icon, hue = Color(page.hue)) { onPage(page) } } })
    }
}

/** Ayar araması: harf/aksan duyarsız; kısaltmalar ("pip", "doh") ve günlük sözcükler ("şifre", "gece") karşılıklarıyla da aranır. */
fun matchesSettingQuery(query: String, vararg texts: String): Boolean {
    if (query.isBlank()) return true
    if (TextMatch.containsAny(query.trim(), *texts)) return true
    return SETTINGS_SYNONYMS[TextMatch.fold(query.trim())].orEmpty().any { TextMatch.containsAny(it, *texts) }
}

/** Kullanıcının yazabileceği sözcük → ayarlarda geçen karşılıkları. */
private val SETTINGS_SYNONYMS = listOf(
    "adb" to listOf("cihaz köprüsü"),
    "geliştirici" to listOf("cihaz köprüsü"),
    "hata ayıklama" to listOf("cihaz köprüsü"),
    "pip" to listOf("resim içinde resim", "küçük pencere"),
    "doh" to listOf("dns"),
    "adblock" to listOf("reklam"),
    "ublock" to listOf("reklam"),
    "sponsorblock" to listOf("sponsor"),
    "log" to listOf("tanılama"),
    "hata" to listOf("sorun"),
    "reflex" to listOf("koruma", "izleyici"),
    "virüs" to listOf("zararlı"),
    "apk" to listOf("zararlı"),
    "play store" to listOf("uygulama bağlantıları"),
    "player" to listOf("oynatıcı"),
    "şifre" to listOf("parola"),
    "pin" to listOf("parola"),
    "gece" to listOf("tema", "karanlık"),
    "font" to listOf("yazı boyutu"),
    "punto" to listOf("yazı boyutu"),
    "sync" to listOf("eşitle"),
    "senkron" to listOf("eşitle"),
    "cache" to listOf("önbellek"),
    "cookie" to listOf("çerez"),
    "incognito" to listOf("gizli sekme"),
    "ip" to listOf("tor", "vpn"),
    "internet" to listOf("veri tasarrufu"),
    "haber" to listOf("haber akışı"),
    "google" to listOf("arama motoru"),
).associate { (word, meanings) -> TextMatch.fold(word) to meanings }

@Composable
fun SettingsSearchField(value: String, onChange: (String) -> Unit) {
    TextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (value.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.action_clear)) }
            }
        },
        placeholder = { Text(stringResource(R.string.settings_search_hint)) },
        keyboardOptions = com.gtarayici.browser.ui.designsystem.Keyboards.search,
        shape = AppShape.full,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.screen, vertical = Spacing.sm)
            .glass(AppShape.full, glassColors(GlassLevel.OverBackdrop)),
    )
}

@Preview(name = "Ayar satırları", showBackground = true)
@Preview(name = "Ayar satırları – büyük yazı", showBackground = true, fontScale = 2f)
@Composable
private fun SettingSectionsPreview() {
    GTarayiciTheme(mode = ThemeMode.SYSTEM) {
        Column {
            SettingSections(
                listOf(
                    SettingSection(
                        "Koruma",
                        listOf(
                            SettingItem.Toggle("Sıkı izleyici koruması", "Reklam ve izleyicileri engeller", Icons.Rounded.Search, true) {},
                            SettingItem.Action("Güvenli DNS", "Cloudflare", Icons.Rounded.Search) {},
                            SettingItem.Info("Sürüm", "0.8.0", Icons.Rounded.Search),
                        ),
                    ),
                ),
            )
        }
    }
}
