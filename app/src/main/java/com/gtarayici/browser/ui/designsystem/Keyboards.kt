package com.gtarayici.browser.ui.designsystem

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType

/**
 * Metin alanlarının klavye ayarları. Adres, bağlantı ve kullanıcı adı alanlarında otomatik düzeltme ve büyük harfe
 * çevirme kapalıdır: klavye yapıştırılan ya da yazılan bağlantıyı "düzeltip" bozmasın.
 */
object Keyboards {
    val link = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)
    val username = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email)
    val password = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password)

    /** Yazılan harfler olduğu gibi aranır. */
    val search = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search)
}
