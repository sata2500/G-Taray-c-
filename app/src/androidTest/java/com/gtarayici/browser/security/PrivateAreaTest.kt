package com.gtarayici.browser.security

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gtarayici.browser.BrowserActivity
import com.gtarayici.browser.components
import com.gtarayici.browser.ui.BrowserController
import com.gtarayici.browser.ui.Overlay
import kotlinx.coroutines.runBlocking
import mozilla.components.browser.state.selector.privateTabs
import mozilla.components.browser.state.selector.selectedTab
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Gizli sekmelerin kilidi: bölümde kalındığı sürece bir kez sorulur, çıkınca kilitlenir. ekran=N ile başka ekranda açılır. */
@RunWith(AndroidJUnit4::class)
class PrivateAreaTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private val context = tools.targetContext
    private val components = context.components
    private lateinit var activity: Activity
    private lateinit var controller: BrowserController

    @Before
    fun open() {
        val monitor = tools.addMonitor(BrowserActivity::class.java.name, null, false)
        val display = InstrumentationRegistry.getArguments().getString("ekran")?.toInt()
        context.startActivity(
            Intent(context, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            display?.let { ActivityOptions.makeBasic().setLaunchDisplayId(it).toBundle() },
        )
        activity = requireNotNull(monitor.waitForActivityWithTimeout(20_000))
        Thread.sleep(3_000)
        controller = BrowserActivity::class.java.getDeclaredField("controller").apply { isAccessible = true }.get(activity) as BrowserController
        main { components.settings.setLockPrivateTabs(true); components.settings.setLockPrivateOnLeave(true); components.settings.setSecurePrivateTabs(true) }
    }

    @After
    fun close() {
        main {
            components.settings.setLockPrivateTabs(false)
            components.settings.setSecurePrivateTabs(true)
            components.tabsUseCases.removeAllTabs()
            activity.finish()
        }
        components.appLock.removePassword()
    }

    private fun main(block: () -> Unit) {
        tools.runOnMainSync(block)
        Thread.sleep(1_500)
    }

    private fun unlocked() = components.appLock.isUnlocked(AppLock.PRIVATE)
    private fun secure() = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    private fun private() = components.store.state.privateTabs.size

    @Test
    fun lockIsAskedOnceWhileInPrivateArea() {
        runBlocking { components.appLock.setPassword("deneme-parolasi"); assertTrue(components.appLock.unlockWithPassword(AppLock.PRIVATE, "deneme-parolasi")) }
        main { controller.newTab(private = true) }
        assertEquals(1, private())
        assertTrue("gizli sekmede açık", unlocked())
        assertTrue("gizli sekme korunur", secure())

        main { controller.overlay = Overlay.TABS }
        main { controller.closeTab(components.store.state.privateTabs.single().id) }
        assertEquals(0, private())
        assertFalse(components.store.state.selectedTab?.content?.private == true)
        assertTrue("son sekme kapandı, bölümde kalındı", unlocked())
        assertTrue("boş gizli bölüm de korunur", secure())

        main { controller.newTab(private = true) }
        assertTrue("yeni sekmede yeniden sorulmaz", unlocked())

        main { components.tabsUseCases.addTab("about:blank", selectTab = true) }
        assertFalse("normal sekmeye geçince kilitlenir", unlocked())
        assertFalse(secure())
    }

    @Test
    fun lockWaitsForLeavingTheAppWhenChosen() {
        runBlocking { components.appLock.setPassword("deneme-parolasi"); components.appLock.unlockWithPassword(AppLock.PRIVATE, "deneme-parolasi") }
        main { components.settings.setLockPrivateOnLeave(false); components.settings.setSecurePrivateTabs(false) }
        main { controller.newTab(private = true) }
        assertFalse("ekran görüntüsüne izin verildi", secure())
        main { components.tabsUseCases.addTab("about:blank", selectTab = true) }
        assertTrue(unlocked())
        main { components.appLock.lockAll() }
        assertFalse(unlocked())
    }
}
