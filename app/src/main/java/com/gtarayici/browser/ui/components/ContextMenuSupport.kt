package com.gtarayici.browser.ui.components

import android.content.Context
import android.view.View
import androidx.compose.ui.text.style.TextOverflow
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.gtarayici.browser.search.UrlInput
import com.gtarayici.browser.ui.feedback.MessageAction
import com.gtarayici.browser.ui.feedback.Messenger
import com.gtarayici.browser.ui.feedback.UiText
import mozilla.components.feature.contextmenu.ContextMenuFragment
import mozilla.components.ui.widgets.SnackbarDelegate

/** Uzun basma menüsünün mesajları ("Yeni sekme açıldı · Buna geç") uygulamanın kendi mesaj çubuğunda gösterilir. */
class MessengerSnackbar(private val messenger: Messenger) : SnackbarDelegate {
    override fun show(
        snackBarParentView: View,
        text: Int,
        subText: String?,
        subTextOverflow: TextOverflow?,
        duration: Int,
        isError: Boolean,
        action: Int,
        withDismissAction: Boolean,
        listener: ((View) -> Unit)?,
    ) = message(UiText.res(text), isError, action.takeIf { it != 0 }?.let { UiText.res(it) }, snackBarParentView, listener)

    override fun show(
        snackBarParentView: View,
        text: String,
        subText: String?,
        subTextOverflow: TextOverflow?,
        duration: Int,
        isError: Boolean,
        action: String?,
        withDismissAction: Boolean,
        listener: ((View) -> Unit)?,
    ) = message(UiText.Plain(text), isError, action?.let { UiText.Plain(it) }, snackBarParentView, listener)

    private fun message(text: UiText, error: Boolean, action: UiText?, view: View, listener: ((View) -> Unit)?) {
        val button = if (action != null && listener != null) MessageAction(action) { listener(view) } else null
        if (error) messenger.error(text, button) else messenger.info(text, button)
    }
}

/** Uzun basma menüsünün başlığındaki adres okunur yazılır ("%C4%B0zmir" yerine "İzmir"). */
object ReadableContextMenuTitle : FragmentManager.FragmentLifecycleCallbacks() {
    override fun onFragmentPreAttached(fm: FragmentManager, f: Fragment, context: Context) {
        if (f !is ContextMenuFragment) return
        val arguments = f.arguments ?: return
        arguments.getString(KEY_TITLE)?.let { arguments.putString(KEY_TITLE, UrlInput.decodeForDisplay(it)) }
    }

    /** Mozilla bileşeninin başlık anahtarı. */
    private const val KEY_TITLE = "title"
}
