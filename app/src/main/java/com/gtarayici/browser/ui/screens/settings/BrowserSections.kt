package com.gtarayici.browser.ui.screens.settings

import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.gtarayici.browser.R
import com.gtarayici.browser.widget.SearchWidget
import androidx.compose.material.icons.rounded.Interests
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Widgets
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.components.icon
import com.gtarayici.browser.ui.components.label
import com.gtarayici.browser.links.AppLinksMode
import com.gtarayici.browser.search.CustomSearch
import com.gtarayici.browser.search.SearchEngine
import com.gtarayici.browser.search.SearchShortcuts
import com.gtarayici.browser.settings.PrivateLook
import com.gtarayici.browser.settings.ThemeMode
import com.gtarayici.browser.sites.DarkLook
import com.gtarayici.browser.sites.TextZoom
import com.gtarayici.browser.ui.components.isDefaultBrowser
import com.gtarayici.browser.ui.components.rememberDefaultBrowserRequest

// Arama, görünüm, gezinme ve video sayfaları.

@Composable
internal fun searchEngineLabel(): String {
    val settings = LocalContext.current.components.settings
    val engine by settings.searchEngine.collectAsState()
    val custom by settings.customSearchUrl.collectAsState()
    return if (engine == SearchEngine.CUSTOM) CustomSearch.label(custom) else engine.title
}

@Composable
internal fun searchSections(actions: SettingsActions): List<SettingSection> {
    val context = LocalContext.current
    val settings = context.components.settings
    val suggest by settings.searchSuggestions.collectAsState()
    val appLinks by settings.appLinks.collectAsState()
    val allowed by settings.appLinksAllowed.collectAsState()
    var isDefault by remember { mutableStateOf(isDefaultBrowser(context)) }
    val requestDefault = rememberDefaultBrowserRequest { isDefault = it }
    return listOf(
        SettingSection(
            stringResource(R.string.section_search),
            listOf(
                SettingItem.Choice(stringResource(R.string.settings_search_engine), searchEngineLabel(), Icons.Rounded.Search) { actions.open(SettingsDialog.ENGINE) },
                SettingItem.Toggle(stringResource(R.string.settings_search_suggestions), stringResource(R.string.settings_search_suggestions_summary), Icons.Rounded.Lightbulb, suggest) {
                    settings.setSearchSuggestions(it)
                },
                SettingItem.Info(stringResource(R.string.settings_search_shortcuts), SearchShortcuts.ALL.joinToString(" · ") { "${it.keyword} = ${it.title}" }, Icons.Rounded.Bolt),
            ),
            note = stringResource(R.string.note_suggestions),
        ),
        SettingSection(
            stringResource(R.string.section_open_with),
            listOfNotNull(
                SettingItem.Action(
                    stringResource(R.string.settings_default_browser),
                    stringResource(if (isDefault) R.string.settings_default_browser_active else R.string.settings_default_browser_summary),
                    Icons.Rounded.OpenInBrowser,
                ) { requestDefault() },
                if (SearchWidget.canPin(context)) {
                    SettingItem.Action(stringResource(R.string.settings_widget), stringResource(R.string.settings_widget_summary), Icons.Rounded.Widgets) {
                        SearchWidget.pin(context)
                    }
                } else null,
                SettingItem.Segments(
                    stringResource(R.string.settings_app_links),
                    stringResource(R.string.opt_apps_summary),
                    Icons.Rounded.Apps,
                    listOf(
                        AppLinksMode.ASK to stringResource(R.string.opt_apps_ask),
                        AppLinksMode.ALWAYS to stringResource(R.string.opt_apps_always),
                        AppLinksMode.NEVER to stringResource(R.string.opt_apps_never),
                    ),
                    appLinks,
                ) { settings.setAppLinks(it) },
                if (allowed.isNotEmpty()) {
                    SettingItem.Action(
                        stringResource(R.string.settings_app_links_reset),
                        pluralStringResource(R.plurals.settings_app_links_reset_summary, allowed.size, allowed.size),
                        Icons.Rounded.RestartAlt,
                    ) { settings.setAppLinksAllowed(emptySet()) }
                } else null,
            ),
        ),
    )
}

@Composable
internal fun appearanceSections(actions: SettingsActions): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val theme by settings.theme.collectAsState()
    val look by settings.privateLook.collectAsState()
    val dark by settings.darkSites.collectAsState()
    val darkLook by settings.darkLook.collectAsState()
    val zoom by settings.textZoom.collectAsState()
    val feed by components.feed.prefs.enabled.collectAsState()
    val hints by settings.contextualHints.collectAsState()
    val button by settings.toolbarButton.collectAsState()
    val wallpaper by settings.homeWallpaper.collectAsState()
    val context = LocalContext.current
    return listOf(
        SettingSection(
            stringResource(R.string.section_colors),
            listOf(
                SettingItem.Segments(
                    stringResource(R.string.settings_theme),
                    null,
                    Icons.Rounded.Palette,
                    ThemeMode.entries.map { it to themeLabel(it) },
                    theme,
                ) { settings.setTheme(it) },
                SettingItem.Choice(
                    stringResource(R.string.color_title),
                    stringResource(if (com.gtarayici.browser.ui.theme.AppColor.seed == com.gtarayici.browser.ui.theme.AppColor.PHONE) R.string.color_phone else R.string.color_own),
                    Icons.Rounded.ColorLens,
                ) { actions.open(SettingsDialog.APP_COLOR) },
                SettingItem.Segments(
                    stringResource(R.string.settings_private_look),
                    stringResource(R.string.opt_look_summary),
                    Icons.Rounded.VisibilityOff,
                    listOf(
                        PrivateLook.ACCENT to stringResource(R.string.opt_look_accent),
                        PrivateLook.FULL to stringResource(R.string.opt_look_full),
                        PrivateLook.NONE to stringResource(R.string.opt_look_none),
                    ),
                    look,
                ) { settings.setPrivateLook(it) },
                SettingItem.Steps(
                    stringResource(R.string.settings_text_zoom),
                    Icons.Rounded.TextFields,
                    TextZoom.CHOICES.map { stringResource(R.string.text_zoom_value, it) },
                    TextZoom.CHOICES.indexOf(zoom).takeIf { it >= 0 } ?: TextZoom.CHOICES.indexOf(100),
                    below = { index ->
                        val style = MaterialTheme.typography.bodyLarge
                        Text(stringResource(R.string.text_zoom_sample), style = style, fontSize = style.fontSize * (TextZoom.CHOICES[index] / 100f), lineHeight = style.lineHeight * (TextZoom.CHOICES[index] / 100f))
                    },
                ) { settings.setTextZoom(TextZoom.CHOICES[it]) },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_dark_sites),
            listOfNotNull(
                SettingItem.Toggle(stringResource(R.string.settings_dark_sites), stringResource(R.string.settings_dark_sites_summary), Icons.Rounded.DarkMode, dark) {
                    settings.setDarkSites(it)
                },
                if (!dark) null else SettingItem.Steps(
                    stringResource(R.string.dark_brightness),
                    Icons.Rounded.BrightnessMedium,
                    DarkLook.BRIGHTNESS.map { stringResource(R.string.text_zoom_value, it) },
                    DarkLook.BRIGHTNESS.indexOf(darkLook.brightness).takeIf { it >= 0 } ?: DarkLook.BRIGHTNESS.indexOf(100),
                ) { settings.setDarkLook(darkLook.copy(brightness = DarkLook.BRIGHTNESS[it])) },
                if (!dark) null else SettingItem.Steps(
                    stringResource(R.string.dark_warmth),
                    Icons.Rounded.WbSunny,
                    DarkLook.WARMTH.map { stringResource(R.string.text_zoom_value, it) },
                    DarkLook.WARMTH.indexOf(darkLook.warmth).coerceAtLeast(0),
                ) { settings.setDarkLook(darkLook.copy(warmth = DarkLook.WARMTH[it])) },
                if (!dark) null else SettingItem.Toggle(stringResource(R.string.dark_black), stringResource(R.string.dark_black_summary), Icons.Rounded.Contrast, darkLook.black) {
                    settings.setDarkLook(darkLook.copy(black = it))
                },
                if (!dark) null else SettingItem.Toggle(stringResource(R.string.dark_dim_images), stringResource(R.string.dark_dim_images_summary), Icons.Rounded.Image, darkLook.dimImages) {
                    settings.setDarkLook(darkLook.copy(dimImages = it))
                },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_toolbar),
            listOf(
                SettingItem.Choice(stringResource(R.string.toolbar_button), stringResource(button.label), button.icon) { actions.open(SettingsDialog.TOOLBAR_BUTTON) },
                SettingItem.Choice(stringResource(R.string.icon_title), stringResource((com.gtarayici.browser.ui.AppIcon.pending ?: com.gtarayici.browser.ui.AppIcon.current(context)).label), Icons.Rounded.Interests) { actions.open(SettingsDialog.APP_ICON) },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_home),
            listOf(
                SettingItem.Choice(stringResource(R.string.wallpaper_title), stringResource(wallpaper.label), Icons.Rounded.Wallpaper) { actions.open(SettingsDialog.WALLPAPER) },
                SettingItem.Toggle(stringResource(R.string.settings_feed), stringResource(R.string.settings_feed_summary), Icons.Rounded.Newspaper, feed) { components.feed.setEnabled(it) },
                SettingItem.Toggle(stringResource(R.string.settings_hints), stringResource(R.string.settings_hints_summary), Icons.Rounded.Lightbulb, hints) { settings.setContextualHints(it) },
            ),
        ),
    )
}

@Composable
internal fun themeLabel(mode: ThemeMode) = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.opt_theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    },
)

@Composable
internal fun browsingSections(actions: SettingsActions): List<SettingSection> {
    val components = LocalContext.current.components
    val settings = components.settings
    val hideToolbar by settings.hideToolbarOnScroll.collectAsState()
    val pull by settings.pullToRefresh.collectAsState()
    val swipe by settings.toolbarSwipeTabs.collectAsState()
    val unload by settings.unloadInactiveTabs.collectAsState()
    val closeEmpty by settings.closeEmptyTabs.collectAsState()
    val push by settings.sitePush.collectAsState()
    val sites by components.siteSettings.sites.collectAsState()
    return listOf(
        SettingSection(
            stringResource(R.string.section_gestures),
            listOf(
                SettingItem.Toggle(stringResource(R.string.settings_hide_toolbar), stringResource(R.string.settings_hide_toolbar_summary), Icons.Rounded.Fullscreen, hideToolbar) {
                    settings.setHideToolbarOnScroll(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_pull_to_refresh), stringResource(R.string.settings_pull_to_refresh_summary), Icons.Rounded.Refresh, pull) {
                    settings.setPullToRefresh(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_toolbar_swipe), stringResource(R.string.settings_toolbar_swipe_summary), Icons.Rounded.Swipe, swipe) {
                    settings.setToolbarSwipeTabs(it)
                },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_tabs_sites),
            listOf(
                SettingItem.Toggle(stringResource(R.string.settings_unload_tabs), stringResource(R.string.settings_unload_tabs_summary), Icons.Rounded.Bedtime, unload) {
                    settings.setUnloadInactiveTabs(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_close_empty), stringResource(R.string.settings_close_empty_summary), Icons.Rounded.Tab, closeEmpty) {
                    settings.setCloseEmptyTabs(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_push), stringResource(R.string.settings_push_summary), Icons.Rounded.Notifications, push) {
                    settings.setSitePush(it)
                    if (!it) components.sitePush.clear()
                },
                SettingItem.Action(
                    stringResource(R.string.settings_site_prefs),
                    if (sites.isEmpty()) stringResource(R.string.settings_site_prefs_none) else pluralStringResource(R.plurals.settings_site_prefs_count, sites.size, sites.size),
                    Icons.Rounded.Language,
                ) { actions.open(SettingsDialog.SITES) },
            ),
        ),
    )
}

@Composable
internal fun mediaSections(actions: SettingsActions): List<SettingSection> {
    val settings = LocalContext.current.components.settings
    val player by settings.ownPlayer.collectAsState()
    val auto by settings.ownPlayerAuto.collectAsState()
    val background by settings.backgroundPlay.collectAsState()
    val autoPip by settings.autoPictureInPicture.collectAsState()
    val inAppPip by settings.inAppPictureInPicture.collectAsState()
    val sponsor by settings.sponsorBlock.collectAsState()
    val hideShorts by settings.youtubeHideShorts.collectAsState()
    val hideRelated by settings.youtubeHideRelated.collectAsState()
    val hideComments by settings.youtubeHideComments.collectAsState()
    val assistant by settings.videoDownloadButton.collectAsState()
    return listOf(
        SettingSection(
            stringResource(R.string.section_player),
            listOfNotNull(
                SettingItem.Toggle(stringResource(R.string.settings_own_player), stringResource(R.string.settings_own_player_summary), Icons.Rounded.SmartDisplay, player) { settings.setOwnPlayer(it) },
                if (player) {
                    SettingItem.Toggle(stringResource(R.string.settings_own_player_auto), stringResource(R.string.settings_own_player_auto_summary), Icons.Rounded.AutoMode, auto) {
                        settings.setOwnPlayerAuto(it)
                    }
                } else null,
            ),
        ),
        SettingSection(
            stringResource(R.string.section_leaving_video),
            listOf(
                SettingItem.Toggle(stringResource(R.string.settings_background_play), stringResource(R.string.settings_background_play_summary), Icons.Rounded.Headphones, background) {
                    settings.setBackgroundPlay(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_auto_pip), stringResource(R.string.settings_auto_pip_summary), Icons.Rounded.PictureInPictureAlt, autoPip) {
                    settings.setAutoPictureInPicture(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_in_app_pip), stringResource(R.string.settings_in_app_pip_summary), Icons.Rounded.PictureInPicture, inAppPip) {
                    settings.setInAppPictureInPicture(it)
                },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_youtube),
            listOf(
                SettingItem.Toggle(stringResource(R.string.settings_sponsorblock), stringResource(R.string.settings_sponsorblock_summary), Icons.Rounded.SkipNext, sponsor) { settings.setSponsorBlock(it) },
                SettingItem.Toggle(stringResource(R.string.settings_assistant), stringResource(R.string.settings_assistant_summary), Icons.Rounded.AutoAwesome, assistant) {
                    settings.setVideoDownloadButton(it)
                },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_short_video),
            listOf(
                SettingItem.Choice(stringResource(R.string.settings_short_limit), shortLimitLabel(settings.shortVideoLimit.collectAsState().value), Icons.Rounded.HourglassBottom) {
                    actions.open(SettingsDialog.SHORT_LIMIT)
                },
            ),
        ),
        SettingSection(
            stringResource(R.string.section_youtube_focus),
            listOf(
                SettingItem.Toggle(stringResource(R.string.settings_youtube_shorts), stringResource(R.string.settings_youtube_shorts_summary), Icons.Rounded.VisibilityOff, hideShorts) {
                    settings.setYoutubeHideShorts(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_youtube_related), stringResource(R.string.settings_youtube_related_summary), Icons.Rounded.VisibilityOff, hideRelated) {
                    settings.setYoutubeHideRelated(it)
                },
                SettingItem.Toggle(stringResource(R.string.settings_youtube_comments), null, Icons.Rounded.VisibilityOff, hideComments) { settings.setYoutubeHideComments(it) },
            ),
        ),
    )
}
