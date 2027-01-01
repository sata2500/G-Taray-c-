package com.gtarayici.browser.autofill.phone

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.autofill.InlinePresentation
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.R

/** Klavyenin öneri çubuğundaki öneri. */
@RequiresApi(Build.VERSION_CODES.R)
internal object InlineRow {
    @SuppressLint("RestrictedApi")
    fun create(context: Context, title: String, note: String, spec: InlinePresentationSpec): InlinePresentation? {
        if (UiVersions.INLINE_UI_VERSION_1 !in UiVersions.getVersions(spec.style)) return null
        // Öneriye uzun basınca açılan: hangi uygulamanın önerdiği.
        val about = PendingIntent.getActivity(context, 0, Intent(context, BrowserActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val content = InlineSuggestionUi.newContentBuilder(about)
            .setTitle(title)
            .setSubtitle(note)
            .setStartIcon(Icon.createWithResource(context, R.drawable.ic_autofill_key))
            .setContentDescription("$title, $note")
            .build()
        return InlinePresentation(content.slice, spec, false)
    }
}
