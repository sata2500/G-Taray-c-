package com.gtarayici.browser.reflex

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebRequestError

/**
 * Reklam engelleyicinin sürecini uygulama açılır açılmaz başlatır. GeckoView arka plan parçalarını ilk pencere açılıp
 * boşa düşünce ya da ilk istek gelince başlatır; ilk sayfa bu yüzden engelleyicinin uyanmasını bekliyordu. Bu istek onu
 * daha önce uyandırır (kural: reflex-engine/src/uyan.js). Adres gerçek değildir ve ağa çıkmaz: motor ".onion" adlarını
 * DNS'e sormaz, kural da isteği telefonun kendi kapalı bir kapısına yönlendirir. Motorun parçayı ne zaman tanıdığı
 * bildirilmediği için istek, kural devreye girene kadar kısa aralıklarla yinelenir.
 */
object EngineWake {
    fun start(runtime: GeckoRuntime, scope: CoroutineScope) {
        val executor = GeckoWebExecutor(runtime)
        var awake = false
        scope.launch {
            repeat(TRIES) {
                if (awake) return@launch
                runCatching {
                    executor.fetch(WebRequest.Builder("http://gtuyan.onion/").build()).accept({ awake = true }, { error ->
                        awake = (error as? WebRequestError)?.code == WebRequestError.ERROR_PROXY_CONNECTION_REFUSED
                    })
                }
                delay(GAP_MS)
            }
        }
    }

    private const val TRIES = 15
    private const val GAP_MS = 60L
}
