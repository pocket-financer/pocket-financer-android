package com.pocketfinancer.ui.theme

import com.pocketfinancer.setup.FakeSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AppearancePreferencesTest {

    @Test
    fun defaultsToAutoWhenUnset() {
        val fakePrefs = FakeSharedPreferences()
        val store = AppearancePreferences(fakePrefs.preferences)

        assertEquals(AppearanceMode.AUTO, store.appearanceMode.value)
    }

    @Test
    fun loadsPersistedAppearanceModesOnInit() {
        val lightStore = AppearancePreferences(
            FakeSharedPreferences(
                mapOf(AppearancePreferences.KEY_APPEARANCE_MODE to "light")
            ).preferences
        )
        assertEquals(AppearanceMode.LIGHT, lightStore.appearanceMode.value)

        val darkStore = AppearancePreferences(
            FakeSharedPreferences(
                mapOf(AppearancePreferences.KEY_APPEARANCE_MODE to "dark")
            ).preferences
        )
        assertEquals(AppearanceMode.DARK, darkStore.appearanceMode.value)

        val autoStore = AppearancePreferences(
            FakeSharedPreferences(
                mapOf(AppearancePreferences.KEY_APPEARANCE_MODE to "system")
            ).preferences
        )
        assertEquals(AppearanceMode.AUTO, autoStore.appearanceMode.value)
    }

    @Test
    fun fallsBackToAutoForUnknownOrCorruptStoredValue() {
        val store = AppearancePreferences(
            FakeSharedPreferences(
                mapOf(AppearancePreferences.KEY_APPEARANCE_MODE to "sepia_invalid")
            ).preferences
        )

        assertEquals(AppearanceMode.AUTO, store.appearanceMode.value)
    }

    @Test
    fun setAppearanceMode_persistsSynchronouslyAndUpdatesStateFlow() {
        val fakePrefs = FakeSharedPreferences()
        val store = AppearancePreferences(fakePrefs.preferences)

        store.setAppearanceMode(AppearanceMode.DARK)
        assertEquals(AppearanceMode.DARK, store.appearanceMode.value)
        assertEquals("dark", fakePrefs.values[AppearancePreferences.KEY_APPEARANCE_MODE])

        store.setAppearanceMode(AppearanceMode.LIGHT)
        assertEquals(AppearanceMode.LIGHT, store.appearanceMode.value)
        assertEquals("light", fakePrefs.values[AppearancePreferences.KEY_APPEARANCE_MODE])

        store.setAppearanceMode(AppearanceMode.AUTO)
        assertEquals(AppearanceMode.AUTO, store.appearanceMode.value)
        assertEquals("system", fakePrefs.values[AppearancePreferences.KEY_APPEARANCE_MODE])
    }

    @Test
    fun setAppearanceMode_doesNotMutateStateWhenCommitFails() {
        val fakePrefs = FakeSharedPreferences()
        val store = AppearancePreferences(fakePrefs.preferences)
        store.setAppearanceMode(AppearanceMode.LIGHT)

        fakePrefs.commitSucceeds = false
        assertThrows(IllegalStateException::class.java) {
            store.setAppearanceMode(AppearanceMode.DARK)
        }

        assertEquals(AppearanceMode.LIGHT, store.appearanceMode.value)
        assertEquals("light", fakePrefs.values[AppearancePreferences.KEY_APPEARANCE_MODE])
    }
}
