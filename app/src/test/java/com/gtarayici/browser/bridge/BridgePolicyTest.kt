package com.gtarayici.browser.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgePolicyTest {
    private val app = BridgePolicy.DEBUG_APP
    private val debug = BridgePolicy(BridgeScope.DEBUG_APP, emptySet())
    private fun BridgePolicy.shell(command: String) = decide("shell,v2,TERM=xterm-256color,raw:$command")
    private fun denied(command: String, policy: BridgePolicy = debug) = assertTrue(command, policy.shell(command) is BridgeAction.Deny)
    private fun allowed(command: String, policy: BridgePolicy = debug) = assertFalse("$command → ${policy.shell(command)}", policy.shell(command) is BridgeAction.Deny)

    @Test
    fun `deneme sürümüyle ilgili komutlar çalışır`() {
        listOf(
            "am start -n $app/com.gtarayici.browser.MainActivity", "am start -W -a android.intent.action.VIEW -d https://example.com -p $app",
            "am start -n $app/.MainActivity --es ad 'iki sözcük'", "am force-stop $app", "pm clear $app", "pm grant $app android.permission.CAMERA",
            "cmd package dump $app", "run-as $app sh -c 'cat files/a | head -1'", "pidof $app", "dumpsys meminfo $app", "dumpsys gfxinfo $app reset",
            "monkey -p $app -c android.intent.category.LAUNCHER 1", "input tap 10 20", "input keyevent KEYCODE_BACK", "input text 'merhaba dünya'",
            "screencap -p", "uiautomator dump /dev/tty", "getprop ro.build.version.sdk", "wm size", "echo tamam",
        ).forEach(::allowed)
    }

    @Test
    fun `başka uygulamaya, ayara ve kabuğa geçilemez`() {
        listOf(
            "", "sh", "ls /sdcard", "cat /sdcard/a", "settings put global adb_enabled 0", "svc wifi disable", "reboot", "content query --uri content://sms",
            "am start -n com.whatsapp/.Main", "am start -a android.intent.action.CALL -d tel:112", "am start -n $app/.A -n com.whatsapp/.Main",
            "am start -f 1 -d content://sms -n $app/.A", "am force-stop com.whatsapp", "am broadcast -a x", "pm uninstall com.gtarayici.browser", "pm clear com.gtarayici.browser",
            "pm list packages", "pm disable-user $app", "dumpsys activity", "dumpsys notification $app", "getprop ro.serialno", "wm density 200",
            "input keyevent HOME", "input keyevent 26", "input keyevent KEYCODE_BACK KEYCODE_HOME", "screencap -p /sdcard/a.png", "run-as com.whatsapp ls",
            "monkey 500", "monkey -p $app 500", "monkey -p $app -p com.whatsapp -c android.intent.category.LAUNCHER 1",
        ).forEach(::denied)
        listOf("sync:", "tcp:5555", "tcpip:5555", "root:", "framebuffer:", "localabstract:x", "jdwp:1", "reboot:", "shell:").forEach { assertTrue(it, debug.decide(it) is BridgeAction.Deny) }
    }

    @Test
    fun `komutun arasına başka komut sokulamaz`() {
        listOf(
            "am force-stop $app; reboot", "am force-stop $app && reboot", "am force-stop $app | sh", "am force-stop $app\nreboot", "echo \$(reboot)", "echo `reboot`",
            "echo \"\$(reboot)\"", "echo a > /sdcard/a", "echo 'a", "am force-stop $app & reboot", "echo {a,b}", "echo *",
        ).forEach(::denied)
        // Tırnak içindeki işaretler tek sözcük olarak ve yeniden tırnaklanarak gider.
        assertEquals(BridgeAction.Run("shell:echo 'a; reboot'"), debug.decide("shell:echo 'a; reboot'"))
        assertEquals(BridgeAction.Run("shell:echo 'a'\\''; reboot'"), debug.decide("shell:echo a\\''; reboot'"))
        assertNull(BridgePolicy.words("a\\\nb"))
    }

    @Test
    fun `ekrana dokunmadan önce öndeki uygulama denetlenir`() {
        assertTrue((debug.shell("input tap 1 2") as BridgeAction.Run).screen)
        assertTrue((debug.shell("screencap -p") as BridgeAction.Run).screen)
        fun screen(resumed: String, focus: String) = "  topResumedActivity=ActivityRecord{a1 u0 $resumed t5}\n  mCurrentFocus=Window{b2 u0 $focus}\n"
        val main = "$app/com.gtarayici.browser.MainActivity"
        assertTrue(debug.mayTouch(screen(main, main)))
        assertTrue(debug.mayTouch(screen(main, "PopupWindow:4f2a")))
        assertTrue(debug.mayTouch(screen("com.android.permissioncontroller/com.android.permissioncontroller.permission.ui.GrantPermissionsActivity", "com.android.permissioncontroller/com.android.permissioncontroller.permission.ui.GrantPermissionsActivity")))
        assertFalse(debug.mayTouch(screen("com.android.permissioncontroller/com.android.permissioncontroller.permission.ui.ManagePermissionsActivity", main)))
        assertFalse(debug.mayTouch(screen(main, "NotificationShade")))
        assertFalse(debug.mayTouch(screen(main, "com.whatsapp/com.whatsapp.Pencere")))
        assertFalse(debug.mayTouch(screen("com.gtarayici.browser/com.gtarayici.browser.MainActivity", "com.gtarayici.browser/com.gtarayici.browser.MainActivity")))
        assertFalse(debug.mayTouch(""))
    }

    @Test
    fun `kurulum yalnızca izinli uygulama içindir`() {
        assertEquals(BridgeAction.Install(1234, listOf("-r", "-t")), debug.decide("exec:cmd package 'install' '-r' '-t' '-S' '1234'"))
        assertEquals(BridgeAction.Install(1234, listOf("-r")), debug.decide("abb_exec:package\u0000install\u0000-r\u0000-S\u00001234\u0000"))
        denied("cmd package install -r --user 10 -S 12")
        denied("pm install /data/local/tmp/a.apk")
        assertTrue(debug.mayInstall(app, true))
        assertFalse(debug.mayInstall("com.ornek", false))

        val chosen = BridgePolicy(BridgeScope.CHOSEN_APPS, setOf("com.secilen"))
        assertTrue(chosen.mayInstall("com.yeni", alreadyOnPhone = false))
        assertFalse(chosen.mayInstall("com.whatsapp", alreadyOnPhone = true))
        assertTrue(chosen.mayInstall("com.secilen", alreadyOnPhone = true))
        assertFalse(chosen.mayInstall(BridgePolicy.OWN_APP, alreadyOnPhone = false))
        denied("am force-stop com.yeni", chosen)
        chosen.installed("com.yeni")
        allowed("am force-stop com.yeni", chosen)
        allowed("am force-stop com.secilen", chosen)
    }

    @Test
    fun `günlük yalnızca izinli uygulamanındır`() {
        assertEquals(BridgeAction.Logcat(app, listOf("-d", "-v", "time")), debug.shell("export ANDROID_LOG_TAGS=\"\"; exec logcat '-d' '-v' 'time'"))
        assertEquals(BridgeAction.Logcat(app, listOf("-d")), debug.shell("export ANDROID_LOG_TAGS=''; exec logcat '-d'"))
        denied("export ANDROID_LOG_TAGS=''; exec sh")
        listOf("logcat -f /sdcard/a", "logcat --pid=1", "logcat -b all", "logcat -c").forEach(::denied)
    }

    @Test
    fun `tüm telefon izninde komut olduğu gibi geçer`() {
        val all = BridgePolicy(BridgeScope.WHOLE_PHONE, emptySet())
        listOf("shell:ls | head; reboot", "sync:", "shell,v2:").forEach { assertEquals(BridgeAction.Run(it), all.decide(it)) }
    }

    @Test
    fun `ayrı ekran açıkken dokunma, açma ve görüntü oraya gider`() {
        val all = BridgePolicy(BridgeScope.WHOLE_PHONE, emptySet()) { 7 }
        assertEquals(BridgeAction.Run("shell:input -d 7 tap 1 2"), all.decide("shell:input tap 1 2"))
        assertEquals(BridgeAction.Run("shell:input touchscreen -d 7 swipe 1 2 3 4"), all.decide("shell:input touchscreen swipe 1 2 3 4"))
        assertEquals(BridgeAction.Run("shell:am start --display 7 --activity-exclude-from-recents -n a/.B"), all.decide("shell:am start -n a/.B"))
        assertEquals(BridgeAction.VirtualShot, all.decide("exec:screencap -p"))
        assertEquals(BridgeAction.VirtualTree, all.decide("exec:uiautomator dump /dev/tty"))
        listOf("ls", "ls; dumpsys input | head", "input -d 7 tap 1 2; sleep 1", "am start --display 7 -d https://a.b -n a/.B && echo x", "screencap -d 0 -p", "cat /sdcard/input; ls")
            .forEach { assertEquals(BridgeAction.Run("shell:$it"), all.decide("shell:$it")) }
        // Yönlendirilemeyen komut sessizce kullanıcının ekranına gitmez.
        listOf(
            "input tap 1 2; sleep 1", "sleep 1 && input swipe 1 2 3 4", "uiautomator dump /sdcard/a.xml", "uiautomator dump /dev/tty | head", "screencap /sdcard/a.png",
            "monkey -p a -c android.intent.category.LAUNCHER 1", "for i in 1 2; do input tap 1 2; done", "am start -d https://a.b -n a/.B; ls", "sh -c 'input tap 1 2; ls'; ls",
        ).forEach { assertTrue(it, all.decide("shell:$it") is BridgeAction.Deny) }
        val narrow = BridgePolicy(BridgeScope.DEBUG_APP, emptySet()) { 7 }
        assertEquals(BridgeAction.Run("shell:am start --display 7 --activity-exclude-from-recents -n $app/.B"), narrow.decide("shell:am start -n $app/.B"))
        assertTrue(narrow.decide("shell:am start -n com.whatsapp/.B") is BridgeAction.Deny)
        assertTrue(narrow.decide("shell:am start --display 0 -n $app/.B") is BridgeAction.Deny)
        assertTrue(narrow.decide("shell:input -d 0 tap 1 2") is BridgeAction.Deny)
        assertTrue(narrow.decide("shell:input keyevent HOME") is BridgeAction.Deny)
    }

    @Test
    fun `köprünün kendi istekleri kapsama uyar`() {
        val all = BridgePolicy(BridgeScope.WHOLE_PHONE, emptySet())
        assertEquals(BridgeAction.Text("a:b çığ", screen = false), all.decide("gt:text:a:b çığ"))
        assertEquals(BridgeAction.Text("x", screen = true), debug.decide("gt:text:x"))
        assertEquals(BridgeAction.Tree(screen = true), debug.decide("gt:tree"))
        assertEquals(BridgeAction.Index(app), debug.decide("gt:index:$app"))
        assertEquals(BridgeAction.Install(9, listOf("-r"), app), debug.decide("gt:patch:$app:-S 9 -r"))
        listOf("gt:index:com.whatsapp", "gt:patch:com.whatsapp:-S 9 -r", "gt:patch:$app:-S 9; ls", "gt:baska", "gt:index:a b").forEach {
            assertTrue(it, debug.decide(it) is BridgeAction.Deny)
        }
        assertTrue(all.decide("gt:index:x;reboot") is BridgeAction.Deny)
    }

    @Test
    fun `bildirim ve soru temizlenip sınırlanır`() {
        assertEquals(BridgeAction.Notify("Bitti: 3/3 🎈"), debug.decide("gt:notify: Bitti: 3/3 🎈\u0007"))
        assertEquals(BridgeAction.Notify("a".repeat(600)), debug.decide("gt:notify:" + "a".repeat(5_000)))
        assertEquals(BridgeAction.Ask("Hangisi?", listOf("A", "B")), debug.decide("gt:ask:Hangisi?\tA\tB\tB\t "))
        assertEquals(BridgeAction.Ask("Adı?", emptyList()), debug.decide("gt:ask:Adı?"))
        listOf("gt:notify: ", "gt:ask:", "gt:ask:\tA", "gt:ask:s\ta\tb\tc\td").forEach { assertTrue(it, debug.decide(it) is BridgeAction.Deny) }
    }

    @Test
    fun `ekrandaki emoji korunur, bozuk karakter boşluk olur`() {
        assertEquals("Çığ 🎈 a b", ScreenTree.printable("Çığ 🎈\na\u0001b"))
        assertEquals("x y", ScreenTree.printable("x\uD83Cy"))
    }
}
