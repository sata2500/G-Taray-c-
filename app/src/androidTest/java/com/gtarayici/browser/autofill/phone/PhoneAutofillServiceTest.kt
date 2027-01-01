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
}
