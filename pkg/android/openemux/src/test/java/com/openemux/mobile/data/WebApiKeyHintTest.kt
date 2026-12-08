package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the game's page hints at the missing Web API key, and which typed key is kept on leaving (issue 1261). */
class WebApiKeyHintTest {
    private val signedIn = AchievementsState(username = "player", token = "t0k")

    @Test
    fun `the hint shows only signed in without a key`() {
        assertTrue(signedIn.needsWebApiKey)
        assertFalse(signedIn.copy(webApiKey = "abc123").needsWebApiKey)
        assertFalse(AchievementsState().needsWebApiKey)
        assertFalse(AchievementsState(username = "player").needsWebApiKey)
    }

    @Test
    fun `a typed key is kept while signed in without one`() {
        assertEquals("abc123", webApiKeyToKeep("abc123", signedIn))
    }

    @Test
    fun `nothing is kept for an empty draft, a saved key or a signed out account`() {
        assertNull(webApiKeyToKeep("", signedIn))
        assertNull(webApiKeyToKeep("   ", signedIn))
        assertNull(webApiKeyToKeep("abc123", signedIn.copy(webApiKey = "saved")))
        assertNull(webApiKeyToKeep("abc123", AchievementsState()))
    }
}
