package com.pocketfinancer.pipeline

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persistent settings that affect SLM-based SMS extraction.
 *
 * Consumers must snapshot [gbnfGrammarEnabled] and [strictSpanCoordinates] once
 * when an SMS starts processing so a preference change cannot alter an
 * in-flight operation.
 */
@Singleton
class SlmProcessingPreferences @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    private val _gbnfGrammarEnabled = MutableStateFlow(
        preferences.getBoolean(KEY_GBNF_GRAMMAR_ENABLED, DEFAULT_GBNF_GRAMMAR_ENABLED)
    )
    val gbnfGrammarEnabled: StateFlow<Boolean> = _gbnfGrammarEnabled.asStateFlow()

    private val _strictSpanCoordinates = MutableStateFlow(
        preferences.getBoolean(KEY_STRICT_SPAN_COORDINATES, DEFAULT_STRICT_SPAN_COORDINATES)
    )
    val strictSpanCoordinates: StateFlow<Boolean> = _strictSpanCoordinates.asStateFlow()

    fun setGbnfGrammarEnabled(enabled: Boolean) {
        check(
            preferences.edit()
                .putBoolean(KEY_GBNF_GRAMMAR_ENABLED, enabled)
                .commit()
        ) {
            "Could not persist the GBNF grammar preference."
        }
        _gbnfGrammarEnabled.value = enabled
    }

    fun setStrictSpanCoordinates(enabled: Boolean) {
        check(
            preferences.edit()
                .putBoolean(KEY_STRICT_SPAN_COORDINATES, enabled)
                .commit()
        ) {
            "Could not persist the strict span coordinate preference."
        }
        _strictSpanCoordinates.value = enabled
    }

    companion object {
        internal const val PREFERENCES_NAME = ".app_settings"
        internal const val KEY_GBNF_GRAMMAR_ENABLED = "gbnf_grammar_enabled"
        internal const val DEFAULT_GBNF_GRAMMAR_ENABLED = false
        internal const val KEY_STRICT_SPAN_COORDINATES = "strict_span_coordinates"
        internal const val DEFAULT_STRICT_SPAN_COORDINATES = false
    }
}
