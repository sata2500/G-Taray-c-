package com.gtarayici.browser.ui.controller

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import com.gtarayici.browser.Components
import com.gtarayici.browser.data.Profile
import com.gtarayici.browser.reader.ReaderControls
import com.gtarayici.browser.ui.Overlay
import com.gtarayici.browser.ui.screens.ReportRequest
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.feature.readerview.ReaderViewFeature

/**
 * Arayüzün gözlediği durum: hangi tam ekran sayfanın, alt sayfanın veya pencerenin açık olduğu.
 * Değerler Compose durumudur; değişince ilgili ekran kendini yeniden çizer.
 */
class BrowserUiState {
    private var pages by mutableStateOf(listOf(Overlay.NONE))

    /** En üstteki tam ekran sayfa. Doğrudan atanırsa altında bekleyen sayfalar kapanır. */
    var overlay: Overlay
        get() = pages.last()
        set(value) { pages = if (value == Overlay.NONE) listOf(value) else listOf(Overlay.NONE, value) }

    /** Altta bekleyen sayfalar (ör. Ayarlar'dan Parolalar açıldığında Ayarlar): geri gelinince durumları korunur. */
    val pagesBelow: List<Overlay> get() = pages.dropLast(1)

    /** Sayfayı açık olanın üstüne açar; "geri" alttaki sayfaya döner. Sayfa zaten alttaysa ona dönülür. */
    fun push(page: Overlay) {
        val index = pages.indexOf(page)
        pages = when {
            page == Overlay.NONE -> listOf(page)
            index >= 0 -> pages.take(index + 1)
            // Arama ve sekmeler bir yere gitmek içindir; oradan açılan sayfadan geri gelince onlara dönülmez.
            else -> pages.filter { it != Overlay.SEARCH && it != Overlay.TABS } + page
        }
    }

    /** Geri: en üstteki sayfayı kapatır, altta sayfa varsa ona dönülür. */
    fun pop() {
        if (pages.size > 1) pages = pages.dropLast(1)
    }

    var menuOpen by mutableStateOf(false)
    var findInPageOpen by mutableStateOf(false)
    var youtubeUrl by mutableStateOf<String?>(null)
    /** Toplu indirilecek oynatma listesinin adresi (pencere açıkken). */
    var playlistUrl by mutableStateOf<String?>(null)
    /** Gizli kasa açılınca doğrudan gösterilecek dosya (ör. İndirilenler'den). */
    var vaultOpenId by mutableStateOf<String?>(null)
    /** Uygulamanın görüntüleyicisinde açılacak dosyalar ve ilk gösterilecek dosya. */
    var viewer by mutableStateOf<Pair<List<com.gtarayici.browser.viewer.FileSource>, Int>?>(null)
    var profileSwitcherOpen by mutableStateOf(false)

    /** "Verileri sil" penceresi. */
    var fireOpen by mutableStateOf(false)
    var installDialogOpen by mutableStateOf(false)
    var translateOpen by mutableStateOf(false)
    var siteInfoOpen by mutableStateOf(false)
    var pageDownloadsOpen by mutableStateOf(false)
    /** Liste, videonun üstündeki düğmeden açıldı: yalnızca video ve sesler gösterilir. */
    var pageDownloadsMediaOnly by mutableStateOf(false)
    /** Onay bekleyen indirme. */
    var downloadPrompt by mutableStateOf<com.gtarayici.browser.ui.components.DownloadPrompt?>(null)

    /** İlk açılış tanıtımı gösteriliyor mu (yalnızca yeni kurulumda, bir kez). */
    var onboarding by mutableStateOf(false)

    /** Görünür sekme yokken yeni sekmelerin gizli açılıp açılmayacağı. */
    var privateMode by mutableStateOf(false)

    /** "Sorun bildir" için toplanan bağlam; [Overlay.REPORT] açıkken dolu. */
    var reportRequest by mutableStateOf<ReportRequest?>(null)

    fun closeOverlay() {
        overlay = Overlay.NONE
    }
}

/** Denetleyici parçalarının ortak bağlamı: etkinlik, uygulama bileşenleri, arayüz durumu ve seçili sekme. */
class ControllerContext(
    val activity: FragmentActivity,
    val components: Components,
    val ui: BrowserUiState,
) {
    /** Okuma görünümü: Mozilla bileşeni etkinlik tarafından bağlanır, ayarları arayüzde gösterilir. */
    var readerFeature: () -> ReaderViewFeature? = { null }
    val readerControls = ReaderControls(activity)

    val store get() = components.store
    val messenger get() = components.messenger
    val profile: Profile get() = components.profiles.activeProfile

    /** Seçili sekme, yalnızca etkin profile aitse görünür kabul edilir. */
    val selectedTab: TabSessionState?
        get() = store.state.selectedTab?.takeIf { it.contextId == profile.contextId }
}
