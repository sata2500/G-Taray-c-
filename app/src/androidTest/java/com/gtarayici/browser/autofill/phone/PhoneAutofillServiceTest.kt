package com.gtarayici.browser.autofill.phone

import android.app.Activity
import android.app.ActivityOptions
import android.app.assist.AssistStructure
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.os.CancellationSignal
import android.service.autofill.FillCallback
import android.service.autofill.FillContext
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.widget.EditText
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gtarayici.browser.components
import com.gtarayici.browser.reflex.scan.FileReportActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Hizmet, telefonun gerçek ekran yapısı, istek nesneleri ve anahtar deposuyla denenir; kimlik doğrulama ve klavye bu testin
 * dışındadır. Gizli Android kurucuları için: am instrument --no-hidden-api-checks; ekran=N ile başka ekranda açılır.
 */
@RunWith(AndroidJUnit4::class)
class PhoneAutofillServiceTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private val context = tools.targetContext
    private lateinit var activity: Activity
    private lateinit var user: EditText
    private lateinit var password: EditText

    @Before
    fun open() {
        // Boş bir pencere yeter: içine gerçek giriş kutuları konur.
        val monitor = tools.addMonitor(FileReportActivity::class.java.name, null, false)
        val display = InstrumentationRegistry.getArguments().getString("ekran")?.toInt()
        context.startActivity(FileReportActivity.list(context), display?.let { ActivityOptions.makeBasic().setLaunchDisplayId(it).toBundle() })
        activity = requireNotNull(monitor.waitForActivityWithTimeout(15_000))
        tools.runOnMainSync {
            user = EditText(activity).apply { hint = "E-posta"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
            password = EditText(activity).apply { hint = "Parola"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
            activity.setContentView(LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; addView(user); addView(password) })
        }
        tools.waitForIdleSync()
        Thread.sleep(500)
    }

    @After
    fun close() = tools.runOnMainSync { activity.finish() }

    private fun fillContext(focused: View, owner: String? = null): FillContext {
        lateinit var structure: AssistStructure
        tools.runOnMainSync {
            structure = AssistStructure::class.java.getDeclaredConstructor(Activity::class.java, Boolean::class.java, Int::class.java)
            .apply { isAccessible = true }.newInstance(activity, true, 0)
        }
        if (owner != null) AssistStructure::class.java.getDeclaredField("mActivityComponent").apply { isAccessible = true }.set(structure, ComponentName(owner, "$owner.Giris"))
        return FillContext::class.java.getDeclaredConstructor(Int::class.java, AssistStructure::class.java, AutofillId::class.java)
            .apply { isAccessible = true }.newInstance(1, structure, focused.autofillId)
    }

    private fun ask(focused: View, owner: String? = null): FillResponse? {
        val request = FillRequest::class.java.declaredConstructors.filter { it.parameterTypes.firstOrNull() == Int::class.java }.maxBy { it.parameterCount }
            .apply { isAccessible = true }
            .let { maker ->
                maker.newInstance(*maker.parameterTypes.mapIndexed { index, type ->
                    when {
                        index == 0 -> 1
                        type == Int::class.java -> 0
                        List::class.java.isAssignableFrom(type) -> if (index == 1) listOf(fillContext(focused, owner)) else emptyList<String>()
                        else -> null
                    }
                }.toTypedArray()) as FillRequest
            }
        val done = CountDownLatch(1)
        var result: FillResponse? = null
        val callback = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Class.forName("android.service.autofill.IFillCallback"))) { _, method, args ->
            if (method.name == "onSuccess") { result = args[0] as FillResponse?; done.countDown() }
            null
        }
        val fill = FillCallback::class.java.declaredConstructors.first().apply { isAccessible = true }.newInstance(callback, 1) as FillCallback
        val service = PhoneAutofillService()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }.invoke(service, context)
        service.onFillRequest(request, CancellationSignal(), fill)
        assertTrue("yanıt gelmedi", done.await(20, TimeUnit.SECONDS))
        return result
    }

    @Test
    fun reads_a_real_login_screen() {
        tools.runOnMainSync { user.setText("ali@ornek.com") }
        val screen = requireNotNull(FillStructure.read(fillContext(password)))
        val form = requireNotNull(FieldRules.form(screen.fields.map { it.info }))
        assertEquals(FillForm.Type.LOGIN, form.type)
        assertEquals(setOf(FieldKind.USERNAME, FieldKind.PASSWORD), form.fields.values.toSet())
        assertEquals("ali@ornek.com", screen.fields.first().text)
    }

    @Test
    fun own_screens_are_left_alone() = assertNull(ask(password))

    @Test
    fun other_apps_get_locked_suggestions() = runBlocking {
        val store = context.components.passwords
        store.add("https://ornek.com", "ali@ornek.com", "Gizli12345")
        try {
            val response = requireNotNull(ask(password, "com.ornek"))
            // Parola yanıtın içinde düz durmaz; yalnızca kimlik doğrulanınca verilir.
            assertFalse("Gizli12345" in response.toString())
        } finally {
            store.all().filter { it.origin == "https://ornek.com" }.forEach { store.delete(it.guid) }
        }
    }

    @Test
    fun open_link_can_be_prepared() {
        val screen = requireNotNull(FillStructure.read(fillContext(password)))
        val form = requireNotNull(FieldRules.form(screen.fields.map { it.info }))
        val target = FillTarget("com.ornek", "Örnek", "ab", "", "", trusted = false)
        assertNotNull(FillActivity.sender(context, target, form, screen, "1"))
    }

    private fun show(view: View) {
        tools.runOnMainSync { (view.parent as? android.view.ViewGroup)?.removeView(view); activity.setContentView(LinearLayout(activity).apply { addView(view) }) }
        tools.waitForIdleSync()
        Thread.sleep(300)
    }

    private fun save(contexts: List<FillContext>): Boolean {
        val maker = android.service.autofill.SaveRequest::class.java.declaredConstructors.first { it.parameterTypes.firstOrNull() != android.os.Parcel::class.java }.apply { isAccessible = true }
        val request = maker.newInstance(*maker.parameterTypes.mapIndexed { index, _ -> if (index == 0) ArrayList(contexts) else null }.toTypedArray()) as android.service.autofill.SaveRequest
        val done = CountDownLatch(1)
        var saved = false
        val callback = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Class.forName("android.service.autofill.ISaveCallback"))) { _, method, _ ->
            saved = method.name == "onSuccess"
            done.countDown()
            null
        }
        val answer = android.service.autofill.SaveCallback::class.java.declaredConstructors.first().apply { isAccessible = true }.newInstance(callback) as android.service.autofill.SaveCallback
        val service = PhoneAutofillService()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }.invoke(service, context)
        service.onSaveRequest(request, answer)
        assertTrue("yanıt gelmedi", done.await(20, TimeUnit.SECONDS))
        return saved
    }

    @Test
    fun login_split_over_two_screens_is_saved_for_the_app() = runBlocking {
        val store = context.components.passwords
        val mine = { runBlocking { store.all().filter { it.origin == "android://com.ornek" } } }
        try {
            tools.runOnMainSync { user.setText("ali@ornek.com") }
            show(user)
            val asked = ask(user, "com.ornek")
            assertNotNull("ilk ekran sonrakine taşınmalı", asked)
            val first = fillContext(user, "com.ornek")
            tools.runOnMainSync { password.setText("Gizli12345") }
            show(password)
            assertTrue(save(listOf(first, fillContext(password, "com.ornek"))))
            assertEquals(listOf("ali@ornek.com" to "Gizli12345"), mine().map { it.username to it.password })
            // Aynı hesabın yeni parolası ikinci kayıt açmaz.
            tools.runOnMainSync { password.setText("Yeni67890") }
            assertTrue(save(listOf(first, fillContext(password, "com.ornek"))))
            assertEquals(listOf("Yeni67890"), mine().map { it.password })
        } finally {
            mine().forEach { store.delete(it.guid) }
        }
    }

    @Test
    fun links_belong_to_the_signed_app() {
        val links = com.gtarayici.browser.passwords.AppLinks(context)
        val app = context.packageName
        try {
            links.link(app, "deneme-kaydi")
            assertEquals(listOf(app), links.appsOf("deneme-kaydi"))
            assertEquals(setOf("deneme-kaydi"), links.linked(app))
            assertTrue("başka imza aynı bağı kullanamaz", links.linked(app, "baska-imza").isEmpty())
            links.link("com.kurulu.degil", "deneme-kaydi")
            assertEquals(listOf(app), links.appsOf("deneme-kaydi"))
        } finally {
            links.unlink(app, "deneme-kaydi")
        }
        assertTrue(links.appsOf("deneme-kaydi").isEmpty())
    }
}
