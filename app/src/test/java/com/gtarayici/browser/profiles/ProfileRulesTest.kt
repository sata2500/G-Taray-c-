package com.gtarayici.browser.profiles

import com.gtarayici.browser.data.DEFAULT_PROFILE_ID
import com.gtarayici.browser.data.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileRulesTest {
    private fun profile(id: String) = Profile(id, id, 0, contextId = id.takeIf { it != DEFAULT_PROFILE_ID }, createdAt = 0)
    private val stored = listOf(profile(DEFAULT_PROFILE_ID), profile("is"))

    @Test
    fun `silinmis profil seciliyse varsayilana donulur`() {
        assertEquals("is", ProfileRules.active(stored, "is")?.id)
        assertEquals(DEFAULT_PROFILE_ID, ProfileRules.active(stored, "silinmis")?.id)
        assertNull(ProfileRules.active(emptyList(), "is"))
    }

    @Test
    fun `yeni profil hemen gorunur, yazilinca iki kez gorunmez`() {
        val new = profile("yeni")
        assertEquals(listOf(DEFAULT_PROFILE_ID, "is", "yeni"), ProfileRules.visible(stored, mapOf("yeni" to new)).map { it.id })
        assertEquals(3, ProfileRules.visible(stored + new, mapOf("yeni" to new)).size)
    }
}
