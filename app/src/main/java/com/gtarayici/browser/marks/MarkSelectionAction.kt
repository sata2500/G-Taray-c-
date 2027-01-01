package com.gtarayici.browser.marks

import mozilla.components.concept.engine.selection.SelectionActionDelegate

/** Sayfada yazı seçilince çıkan çubuğa "Vurgula"yı ekler; diğer eylemler olduğu gibi kalır. */
class MarkSelectionAction(private val title: String, private val available: () -> Boolean, private val onMark: () -> Unit) : SelectionActionDelegate {
    override fun getAllActions(): Array<String> = arrayOf(ID)

    override fun isActionAvailable(id: String, selectedText: String): Boolean = id == ID && selectedText.isNotBlank() && available()

    override fun getActionTitle(id: String): CharSequence? = title.takeIf { id == ID }

    override fun performAction(id: String, selectedText: String): Boolean {
        if (id != ID) return false
        onMark()
        return true
    }

    /** Kopyala'dan hemen sonra dursun, "üç nokta"nın altında kaybolmasın. */
    override fun sortedActions(actions: Array<String>): Array<String> {
        val others = actions.filter { it != ID }
        return (others.take(FIRST) + ID + others.drop(FIRST)).toTypedArray()
    }

    private companion object {
        const val ID = "com.gtarayici.browser.VURGULA"
        const val FIRST = 1
    }
}
