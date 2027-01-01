package com.gtarayici.browser.sites

import mozilla.components.feature.sitepermissions.SitePermissionsRules
import mozilla.components.feature.sitepermissions.SitePermissionsRules.Action
import mozilla.components.feature.sitepermissions.SitePermissionsRules.AutoplayAction

/**
 * Sitelerin izin isteklerine verilecek varsayılan yanıtlar (tarayıcı ve yüklü web uygulamaları için aynı). Korumalı videolar
 * (dizi ve film siteleri) normal sekmede sormadan oynar, Chrome gibi. Gizli sekmede sorulur: oynatma için telefona ait bir
 * kimlik kullanılır.
 */
fun sitePermissionRules(saving: Boolean, private: Boolean) = SitePermissionsRules(
    autoplayAudible = AutoplayAction.BLOCKED,
    autoplayInaudible = if (saving) AutoplayAction.BLOCKED else AutoplayAction.ALLOWED,
    camera = Action.ASK_TO_ALLOW,
    location = Action.ASK_TO_ALLOW,
    notification = Action.ASK_TO_ALLOW,
    microphone = Action.ASK_TO_ALLOW,
    persistentStorage = Action.ASK_TO_ALLOW,
    mediaKeySystemAccess = if (private) Action.ASK_TO_ALLOW else Action.ALLOWED,
    crossOriginStorageAccess = Action.ASK_TO_ALLOW,
    localDeviceAccess = Action.ASK_TO_ALLOW,
    localNetworkAccess = Action.ASK_TO_ALLOW,
)
