package com.gtarayici.browser.ui.designsystem

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/**
 * Metin alanı olan uzun pencerelerin içeriğinde çağrılır: klavye açılınca pencere kalan yere sığacak kadar kısalır,
 * içeriği kayar. Yoksa pencere olduğu yerde kalıyor ve "Kaydet" düğmesi klavyenin altında görünmez oluyordu.
 */
@Composable
fun FitDialogAboveKeyboard() {
    val view = LocalView.current
    SideEffect {
        @Suppress("DEPRECATION") // Pencere içeriğe göre boyutlandığı için sistemin yeniden boyutlaması gerekli.
        (view.parent as? DialogWindowProvider)?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
}
