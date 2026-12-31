package com.gtarayici.browser.ui.components

import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager

/**
 * Site izni penceresi (görünümü: layout/mozac_site_permissions_prompt.xml) dışına dokununca kapanmaz. Kapanınca site
 * sessizce reddedilmiş sayılıyor, sayfanın neden çalışmadığı anlaşılmıyordu. Geri tuşu yine kapatır.
 */
object PermissionPromptLook : FragmentManager.FragmentLifecycleCallbacks() {
    /** SitePermissionsFeature penceresini bu adla ekler. */
    private const val TAG = "mozac_feature_sitepermissions_prompt_dialog"

    override fun onFragmentStarted(manager: FragmentManager, fragment: Fragment) {
        if (fragment is DialogFragment && fragment.tag == TAG) {
            fragment.dialog?.setCanceledOnTouchOutside(false)
        }
    }
}
