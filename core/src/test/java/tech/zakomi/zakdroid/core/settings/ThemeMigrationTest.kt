package tech.zakomi.zakdroid.core.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Settings stored by versions with the Light / Navy Dark themes must still load. */
class ThemeMigrationTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `old and unknown theme values map to zakomi Dark`() {
        // Persisted keys of the removed themes, the enum names, and missing or unknown values.
        for (old in listOf("light", "navy-dark", "Light", "NavyDark", "", "solarized", null)) {
            assertEquals("for $old", ThemeId.ZakomiDark, ThemeId.fromStorageKey(old))
        }
        assertEquals(ThemeId.ZakomiDark, ThemeId.fromStorageKey("zakomi-dark"))
    }

    @Test
    fun `a DataStore written by an old version loads and is rewritten with the new key`() = runBlocking {
        for (old in listOf("light", "navy-dark", "Light", "NavyDark")) {
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val file = tmp.newFile("settings-$old.preferences_pb").also { it.delete() }
            val store = PreferenceDataStoreFactory.create(scope = scope) { file }
            store.edit { it[stringPreferencesKey("theme")] = old }

            val repository = DataStoreSettingsRepository(store)
            assertEquals(ThemeId.ZakomiDark, repository.settings.first().theme)

            // Any later settings change stores the new theme key.
            repository.update { it.copy(wordWrap = true) }
            assertEquals("zakomi-dark", store.data.first()[stringPreferencesKey("theme")])
            scope.cancel()
        }
    }
}
