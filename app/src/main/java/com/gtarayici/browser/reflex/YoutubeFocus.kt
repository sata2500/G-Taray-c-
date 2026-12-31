package com.gtarayici.browser.reflex

/**
 * YouTube'u sadeleştirme: seçilen bölümler, kullanıcının kendi filtreleriyle aynı yoldan gizlenir. Video sayfası, arama ve
 * abonelikler değişmez; paylaşılan bir Shorts bağlantısı da açılır. Mobil (ytm) ve masaüstü (ytd) görünüm birlikte.
 */
object YoutubeFocus {
    private const val SITE = "youtube.com##"

    private val SHORTS = listOf(
        "ytm-pivot-bar-item-renderer:has(.pivot-shorts)",
        "grid-shelf-view-model:has(ytm-shorts-lockup-view-model)",
        "ytm-rich-section-renderer:has(ytm-shorts-lockup-view-model)",
        "ytm-reel-shelf-renderer",
        "ytm-video-with-context-renderer:has(a[href^=\"/shorts/\"])",
        "ytd-rich-section-renderer:has(ytd-rich-shelf-renderer[is-shorts])",
        "ytd-reel-shelf-renderer",
        "ytd-guide-entry-renderer:has(a[title=\"Shorts\"])",
        "ytd-mini-guide-entry-renderer:has(a[title=\"Shorts\"])",
    )
    private val RELATED = listOf(
        "ytm-item-section-renderer[section-identifier=\"related-items\"]",
        "ytd-watch-flexy #related",
        ".ytp-ce-element",
        ".ytp-endscreen-content",
    )
    private val COMMENTS = listOf(
        "yt-video-metadata-carousel-view-model:has(comments-entry-point-teaser-view-model)",
        "ytm-comments-entry-point-header-renderer",
        "ytd-comments#comments",
    )

    fun lines(shorts: Boolean, related: Boolean, comments: Boolean): List<String> = buildList {
        if (shorts) addAll(SHORTS)
        if (related) addAll(RELATED)
        if (comments) addAll(COMMENTS)
    }.map { SITE + it }
}
