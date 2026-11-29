package com.pocketfinancer.pipeline

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SlmProcessingPreferencesTest {

    @Test
    fun `missing grammar and strict span preferences default off and explicit values survive recreation`() {
        val context = mockk<Context>()
        val sharedPreferences = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        var storedGrammarValue: Boolean? = null
        var storedStrictSpanValue: Boolean? = null

        every {
            context.getSharedPreferences(
                SlmProcessingPreferences.PREFERENCES_NAME,
                Context.MODE_PRIVATE
            )
        } returns sharedPreferences
        every {
            sharedPreferences.getBoolean(
                SlmProcessingPreferences.KEY_GBNF_GRAMMAR_ENABLED,
                SlmProcessingPreferences.DEFAULT_GBNF_GRAMMAR_ENABLED
            )
        } answers {
            storedGrammarValue ?: SlmProcessingPreferences.DEFAULT_GBNF_GRAMMAR_ENABLED
        }
        every {
            sharedPreferences.getBoolean(
                SlmProcessingPreferences.KEY_STRICT_SPAN_COORDINATES,
                SlmProcessingPreferences.DEFAULT_STRICT_SPAN_COORDINATES
            )
        } answers {
            storedStrictSpanValue ?: SlmProcessingPreferences.DEFAULT_STRICT_SPAN_COORDINATES
        }
        every { sharedPreferences.edit() } returns editor
        every {
            editor.putBoolean(
                SlmProcessingPreferences.KEY_GBNF_GRAMMAR_ENABLED,
                any()
            )
        } answers {
            storedGrammarValue = secondArg()
            editor
        }
        every {
            editor.putBoolean(
                SlmProcessingPreferences.KEY_STRICT_SPAN_COORDINATES,
                any()
            )
        } answers {
            storedStrictSpanValue = secondArg()
            editor
        }
        every { editor.commit() } returns true

        val preferences = SlmProcessingPreferences(context)
        assertFalse(preferences.gbnfGrammarEnabled.value)
        assertFalse(preferences.strictSpanCoordinates.value)

        preferences.setGbnfGrammarEnabled(true)
        preferences.setStrictSpanCoordinates(true)
        assertTrue(preferences.gbnfGrammarEnabled.value)
        assertTrue(preferences.strictSpanCoordinates.value)

        val recreatedPreferences = SlmProcessingPreferences(context)
        assertTrue(recreatedPreferences.gbnfGrammarEnabled.value)
        assertTrue(recreatedPreferences.strictSpanCoordinates.value)

        recreatedPreferences.setGbnfGrammarEnabled(false)
        recreatedPreferences.setStrictSpanCoordinates(false)
        assertFalse(recreatedPreferences.gbnfGrammarEnabled.value)
        assertFalse(recreatedPreferences.strictSpanCoordinates.value)

        val finalPreferences = SlmProcessingPreferences(context)
        assertFalse(finalPreferences.gbnfGrammarEnabled.value)
        assertFalse(finalPreferences.strictSpanCoordinates.value)
    }
}
