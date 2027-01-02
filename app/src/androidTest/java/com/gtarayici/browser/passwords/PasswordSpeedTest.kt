package com.gtarayici.browser.passwords

import android.os.Bundle
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gtarayici.browser.data.AppDatabase
import com.gtarayici.browser.data.LoginRow
import java.io.File
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Yüzlerce parolada hız: gerçek güvenlik çipi ve gerçek veritabanıyla (bellekte; kullanıcının kayıtlarına dokunmaz). */
@RunWith(AndroidJUnit4::class)
class PasswordSpeedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val key = File(context.cacheDir, "hiz-anahtari")
    private val old = KeystoreLoginCipher()
    private lateinit var db: AppDatabase

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        clean()
    }

    @After fun close() {
        db.close()
        clean()
    }

    private fun clean() = listOf("", ".kilit", ".yeni").forEach { File(key.path + it).delete() }

    private fun store() = PasswordStore(context, db.logins(), DataKeyCipher(key), { "p" })

    private fun report(name: String, millis: Long) = instrumentation.sendStatus(0, Bundle().apply { putString("sure_$name", "$millis ms") })

    @Test fun importAndListThreeHundred() = runBlocking {
        val entries = (1..300).map { PasswordCsv.Entry("https://site$it.example.com", "kullanici$it", "parola-$it") }
        val import = measureTimeMillis { assertEquals(300, store().addAll(entries)) }
        // Yeni süreç gibi: veri anahtarı diskten ve çipten yeniden açılır.
        val list = measureTimeMillis { assertEquals(300, store().logins("p").first().size) }
        val again = measureTimeMillis { assertEquals(0, store().addAll(entries)) }
        report("aktar300", import); report("liste300", list); report("yinelenen300", again)
        assertTrue("aktarma $import, liste $list", import < 5000 && list < 2000)
    }

    @Test fun oldRecordsAreUpgradedWithoutLoss() = runBlocking {
        val rows = (1..20).map {
            LoginRow("g$it", "p", "https://s$it.example.com", "s$it.example.com", null, null, "", "", old.encrypt("k$it"), old.encrypt("p$it"), 0, 1, 1, 1)
        }
        db.logins().upsertAll(rows + rows.first().copy(guid = "bozuk", username = "k1:bozuk", password = "k1:bozuk"))
        report("eski_tek_islem", measureTimeMillis { repeat(10) { old.decrypt(rows[it].password) } } / 10)
        val store = store()
        assertEquals(0, store.logins("p").first().size)
        assertEquals(20, store.all().size)
        report("gecis20", measureTimeMillis { store.upgrade() })
        assertEquals((1..20).map { "k$it" to "p$it" }.toSet(), store.logins("p").first().map { it.username to it.password }.toSet())
        // Açılamayan kayıt silinmez.
        assertEquals("k1:bozuk", db.logins().get("bozuk")?.password)
        store.upgrade()
        assertEquals(20, store.ready().size)
    }
}
