package com.gtarayici.browser.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

/** Ölçülen uygulama: release yapılandırmasının ayrı paket adlı kopyası (gerçek kurulu sürüme dokunulmaz). */
const val TARGET_PACKAGE = "com.gtarayici.browser.benchmark"

private const val WAIT_MS = 5_000L

/** İlk açılış tanıtımı çıkarsa geçilir (yeni kurulumda bir kez gösterilir). */
fun MacrobenchmarkScope.skipOnboarding() {
    device.wait(Until.findObject(By.text("Atla")), 2_000L)?.click()
    device.waitForIdle()
}

/** En sık kullanılan yollar: menü, sekmeler ve ayarlar açılıp kapanır. Her adım bulunamazsa atlanır. */
fun MacrobenchmarkScope.commonJourney() {
    device.wait(Until.findObject(By.desc("Menü")), WAIT_MS)?.let { menu ->
        menu.click()
        device.wait(Until.findObject(By.text("Ayarlar")), WAIT_MS)
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }
    device.wait(Until.findObject(By.descStartsWith("Sekmeler")), WAIT_MS)?.let { tabs ->
        tabs.click()
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }
}

/** Adres yazma, sayfa açma ve kaydırma, menüdeki listeler. */
fun MacrobenchmarkScope.browseJourney() {
    val middle = device.displayWidth / 2
    device.wait(Until.findObject(By.textStartsWith("Ara veya adres gir")), WAIT_MS)?.click()
    device.waitForIdle()
    device.executeShellCommand("input text example.com")
    device.waitForIdle()
    device.pressEnter()
    device.wait(Until.findObject(By.textContains("Example Domain")), 15_000L)
    repeat(2) {
        device.swipe(middle, device.displayHeight * 3 / 4, middle, device.displayHeight / 4, 12)
        device.swipe(middle, device.displayHeight / 4, middle, device.displayHeight * 3 / 4, 12)
    }
    device.waitForIdle()
    for (item in listOf("Geçmiş", "Yer imleri", "İndirilenler")) openFromMenu(item)
}

fun MacrobenchmarkScope.settingsJourney() {
    openFromMenu("Ayarlar") {
        for (page in listOf("Reflex koruması", "Görünüm")) {
            device.wait(Until.findObject(By.text(page)), WAIT_MS)?.click() ?: continue
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
        }
    }
}

private fun MacrobenchmarkScope.openFromMenu(item: String, inside: () -> Unit = {}) {
    device.wait(Until.findObject(By.desc("Menü")), WAIT_MS)?.click() ?: return
    val target = device.wait(Until.findObject(By.text(item)), WAIT_MS)
    if (target != null) {
        target.click()
        device.waitForIdle()
        inside()
    }
    device.pressBack()
    device.waitForIdle()
}
