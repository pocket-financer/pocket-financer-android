package com.pocketfinancer.ui.theme

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * User-selectable appearance override for Direction B ("Rams Counterbalance").
 *
 * Defaults to [AUTO] (Follow System), resolving Paper Light in day mode and
 * Carbon Dark in night mode.
 */
enum class AppearanceMode(
    val storageValue: String,
    val label: String
) {
    AUTO(storageValue = "system", label = "Auto"),
    LIGHT(storageValue = "light", label = "Light"),
    DARK(storageValue = "dark", label = "Dark");

    fun resolveDarkTheme(systemInDarkTheme: Boolean): Boolean = when (this) {
        AUTO -> systemInDarkTheme
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromStorageValue(value: String?): AppearanceMode =
            entries.firstOrNull { it.storageValue == value } ?: AUTO
    }
}

/**
 * SharedPreferences-backed persistence for the in-app `Auto / Light / Dark`
 * appearance preference.
 *
 * Stored under `.app_settings` alongside other non-financial app preferences so
 * it survives local financial data erasure.
 */
@Singleton
class AppearancePreferences internal constructor(
    private val preferences: SharedPreferences
) {
    @Inject
    constructor(
        @ApplicationContext context: Context
    ) : this(
        preferences = context.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )
    )

    private val _appearanceMode = MutableStateFlow(readPersistedMode())
    val appearanceMode: StateFlow<AppearanceMode> = _appearanceMode.asStateFlow()

    @Synchronized
    fun setAppearanceMode(mode: AppearanceMode) {
        check(
            preferences.edit()
                .putString(KEY_APPEARANCE_MODE, mode.storageValue)
                .commit()
        ) {
            "Could not persist the appearance mode preference."
        }
        _appearanceMode.value = mode
    }

    private fun readPersistedMode(): AppearanceMode =
        AppearanceMode.fromStorageValue(
            preferences.getString(KEY_APPEARANCE_MODE, DEFAULT_MODE.storageValue)
        )

    companion object {
        const val PREFERENCES_NAME = ".app_settings"
        const val KEY_APPEARANCE_MODE = "appearance_mode"
        val DEFAULT_MODE: AppearanceMode = AppearanceMode.AUTO
    }
}
