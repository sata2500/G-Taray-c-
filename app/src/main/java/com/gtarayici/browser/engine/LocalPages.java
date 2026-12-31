package com.gtarayici.browser.engine;

import mozilla.components.browser.engine.gecko.GeckoEngineSession;
import mozilla.components.concept.engine.EngineSession;
import org.mozilla.geckoview.GeckoSession;

/**
 * Uygulamanın kendi klasöründeki saklanmış sayfayı açar. Mozilla Android Components, web sayfaları kötüye kullanmasın
 * diye file:// adreslerini {@code loadUrl} içinde durdurur; burada yalnızca uygulamanın seçtiği dosya doğrudan motora
 * verilir. (Oturumun kendisi Kotlin'de modül içi görünür olduğundan bu sınıf Java'dır.)
 */
public final class LocalPages {
    private LocalPages() {}

    public static boolean load(EngineSession session, String fileUri) {
        if (!(session instanceof GeckoEngineSession)) return false;
        ((GeckoEngineSession) session)
                .getGeckoSession$browser_engine_gecko()
                .load(new GeckoSession.Loader().uri(fileUri));
        return true;
    }
}
