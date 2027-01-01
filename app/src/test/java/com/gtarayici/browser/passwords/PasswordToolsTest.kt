package com.gtarayici.browser.passwords

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordToolsTest {
    private fun login(guid: String, origin: String, password: String, user: String = "ali") = SavedLogin(guid, origin, user, password, 1, 0, 0)

    @Test
    fun `uretilen parola her turden karakter icerir ve zayif degildir`() {
        repeat(200) {
            val made = PasswordMaker.create(12)
            assertEquals(12, made.length)
            assertTrue(made, made.any(Char::isDigit) && made.any(Char::isUpperCase) && made.any(Char::isLowerCase) && made.any { !it.isLetterOrDigit() })
            assertFalse(made, PasswordCheck.isWeak(made))
        }
        assertEquals(40, PasswordMaker.create(500).length)
        assertEquals(100, (1..100).map { PasswordMaker.create() }.toSet().size)
    }

    @Test
    fun `zayif parolalar`() {
        listOf("123456", "12345678", "parola123!", "Galatasaray1905", "aaaaaaaaaa", "salihhhh").forEach { assertTrue(it, PasswordCheck.isWeak(it)) }
        assertTrue(PasswordCheck.isWeak("Mehmet.1990", "mehmet@ornek.com"))
        listOf("kirmizi kapi dokuz deniz", "x7Kp-tR2qLm9", "Yaz.Tatili2031!").forEach { assertFalse(it, PasswordCheck.isWeak(it)) }
    }

    @Test
    fun `yinelenen parola ayni sitede sayilmaz`() {
        val same = listOf(login("1", "https://a.com", "x"), login("2", "https://www.a.com", "x"))
        assertTrue(PasswordCheck.report(same).reused.isEmpty())
        assertEquals(1, PasswordCheck.report(same + login("3", "https://b.com", "x")).reused.size)
    }

    @Test
    fun `sizinti yaniti`() {
        val (prefix, rest) = PasswordCheck.hash("password")
        assertEquals("5BAA6", prefix)
        assertEquals(42, PasswordCheck.seen("AAAA:5\r\n$rest:42\r\nBBBB:0", rest))
        assertEquals(0, PasswordCheck.seen("AAAA:5", rest))
    }

    @Test
    fun `csv gidis donus`() {
        val logins = listOf(login("1", "https://ornek.com", "a,b\"c\nd", "ali@ornek.com"), login("2", "android://com.ornek.app", " bosluk "))
        val back = PasswordCsv.parse(PasswordCsv.write(logins))!!
        assertEquals(logins.map { Triple(it.origin, it.username, it.password) }, back.map { Triple(it.origin, it.username, it.password) })
    }

    @Test
    fun `chrome firefox ve bitwarden dosyalari`() {
        val chrome = "name,url,username,password,note\nornek,https://giris.ornek.com/login?a=1,ali,p1,\nuyg,android://AbC==@com.ornek/,veli,p2,\nbos,https://x.com/,a,,\n"
        assertEquals(listOf("https://giris.ornek.com", "android://com.ornek"), PasswordCsv.parse(chrome)!!.map { it.origin })
        val firefox = "\"url\",\"username\",\"password\",\"httpRealm\"\r\n\"https://ornek.com\",\"ali\",\"p\"\"1\",\"\"\r\n"
        assertEquals("p\"1", PasswordCsv.parse(firefox)!!.single().password)
        val bitwarden = "folder,favorite,type,name,login_uri,login_username,login_password\n,,login,x,ornek.com,ali,p\n"
        assertEquals("https://ornek.com", PasswordCsv.parse(bitwarden)!!.single().origin)
        assertNull(PasswordCsv.parse("ad,soyad\nali,veli"))
        assertTrue(PasswordCsv.parse("url,username,password\njavascript:alert(1),a,b\nfile:///x,a,b")!!.isEmpty())
    }
}
