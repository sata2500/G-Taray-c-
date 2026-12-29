package com.gtarayici.browser.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

/** Ölçülen uygulama: release yapılandırmasının ayrı paket adlı kopyası (gerçek kurulu sürüme dokunulmaz). */
const val TARGET_PACKAGE = "com.gtarayici.browser.benchmark"

private const val WAIT_MS = 15_000L

// Adımlar bulunamayınca hata verir. Eskiden sessizce atlanıyordu: tanıtımdaki düğmenin adı değişince üretici aylarca
// tanıtım ekranında kalmış, profile hiçbir ekran girmemişti.
private fun MacrobenchmarkScope.need(what: BySelector): UiObject2 =
    checkNotNull(device.wait(Until.findObject(what), WAIT_MS)) { "ekranda yok: $what" }

/** İlk açılıştaki tanıtım (yeni kurulumda bir kez) geçilir; ana ekran görünene dek beklenir. */
fun MacrobenchmarkScope.skipOnboarding() {
    val end = System.currentTimeMillis() + 60_000L
    while (!device.hasObject(By.desc("Menü"))) {
        check(System.currentTimeMillis() < end) { "ana ekran gelmedi" }
        device.wait(Until.findObject(By.text("Başla")), 1_000L)?.click()
        device.waitForIdle()
    }
}

/** En sık kullanılan yollar: menü ve sekmeler açılıp kapanır. */
fun MacrobenchmarkScope.commonJourney() {
    need(By.desc("Menü")).click()
    need(By.text("Ayarlar"))
    device.waitForIdle()
    device.pressBack()
    device.waitForIdle()
    need(By.descStartsWith("Sekmeler")).click()
    device.waitForIdle()
    device.pressBack()
    device.waitForIdle()
}

/** Haber akışını açıp kaydırma (yalnızca ilk kurulumda, ana sayfadayken). İnternete bağlı olduğu için isteğe bağlıdır. */
fun MacrobenchmarkScope.feedJourney() {
    device.wait(Until.findObject(By.text("Aç")), 3_000L)?.click() ?: return
    device.wait(Until.findObject(By.text("Gündem")), WAIT_MS) ?: return
    scroll()
}

/** Adres yazma, sayfa açma ve kaydırma, menüdeki listeler. */
fun MacrobenchmarkScope.browseJourney() {
    device.executeShellCommand("am start -W -n $TARGET_PACKAGE/com.gtarayici.browser.MainActivity -a com.gtarayici.browser.NEW_TAB")
    need(By.clazz("android.widget.EditText"))
    device.executeShellCommand("input text example.com")
    device.waitForIdle()
    device.pressEnter()
    need(By.descStartsWith("Sekmeler"))
    device.wait(Until.findObject(By.textContains("Example Domain")), WAIT_MS)
    scroll()
    for (item in listOf("Geçmiş", "Yer imleri", "İndirilenler")) openFromMenu(item)
}

fun MacrobenchmarkScope.settingsJourney() {
    openFromMenu("Ayarlar") {
        for (page in listOf("Reflex koruması", "Görünüm")) {
            need(By.text(page)).click()
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
        }
    }
}

private fun MacrobenchmarkScope.scroll() {
    val middle = device.displayWidth / 2
    repeat(2) {
        device.swipe(middle, device.displayHeight * 3 / 4, middle, device.displayHeight / 4, 12)
        device.waitForIdle()
    }
    repeat(2) {
        device.swipe(middle, device.displayHeight / 4, middle, device.displayHeight * 3 / 4, 12)
        device.waitForIdle()
    }
}

private fun MacrobenchmarkScope.openFromMenu(item: String, inside: () -> Unit = {}) {
    need(By.desc("Menü")).click()
    need(By.text("Ayarlar"))
    if (!device.hasObject(By.text(item))) device.findObject(By.text("Daha fazla"))?.click()
    need(By.text(item)).click()
    // Menü kapanıp ekran açılmadan geri tuşuna basılırsa ekran hiç çizilmez.
    check(device.wait(Until.gone(By.descStartsWith("Sekmeler")), WAIT_MS)) { "açılmadı: $item" }
    device.waitForIdle()
    inside()
    device.pressBack()
    device.waitForIdle()
}
