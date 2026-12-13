package org.midorinext.android.preferences.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.midorinext.android.usecases.SearchEngines
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class AppPreferencesSerializerTest {
    @Test
    fun closeTabsOnExitRequiresOptInForNewAndExistingProfiles() {
        assertFalse(AppPreferencesSerializer.defaultValue.closeTabsOnExit)
        assertFalse(AppPreferences.parseFrom(byteArrayOf()).closeTabsOnExit)
    }

    @Test
    fun persistsCloseTabsOnExitWithoutEnablingDataDeletion() = runBlocking {
        val preferences = AppPreferencesSerializer.defaultValue.toBuilder()
            .setCloseTabsOnExit(true)
            .build()
        val output = ByteArrayOutputStream()

        AppPreferencesSerializer.writeTo(preferences, output)
        val restored = AppPreferencesSerializer.readFrom(ByteArrayInputStream(output.toByteArray()))

        assertTrue(restored.closeTabsOnExit)
        assertFalse(restored.clearDataOnQuit)
        assertEquals(preferences, restored)
    }

    @Test
    fun newTabHomeIsShownByDefault() {
        assertFalse(AppPreferencesSerializer.defaultValue.openBlankNewTab)
    }

    @Test
    fun googleDefaultsMoveToAstianGoOnce() = runBlocking {
        val defaults = AppPreferencesSerializer.defaultValue
        assertEquals(SearchEnginePreference.ASTIANGO, defaults.searchEngine)
        assertEquals(SearchEnginePreference.ASTIANGO, defaults.privateSearchEngine)
        assertFalse(AstianGoDefaultMigration.shouldMigrate(defaults))

        val existing = AppPreferences.newBuilder()
            .setSearchEngine(SearchEnginePreference.GOOGLE)
            .setPrivateSearchEngine(SearchEnginePreference.GOOGLE)
            .setUseSeparatePrivateSearchEngine(true)
            .build()
        assertTrue(AstianGoDefaultMigration.shouldMigrate(existing))

        val migrated = AstianGoDefaultMigration.migrate(existing)
        assertEquals("astiango", SearchEngines.selectedId(migrated))
        assertEquals("astiango", SearchEngines.selectedId(migrated, private = true))
        assertTrue(migrated.useSeparatePrivateSearchEngine)

        val googleReselected = migrated.toBuilder()
            .setSearchEngine(SearchEnginePreference.GOOGLE)
            .setPrivateSearchEngine(SearchEnginePreference.GOOGLE)
            .build()
        val restored = AppPreferences.parseFrom(googleReselected.toByteArray())
        assertFalse(AstianGoDefaultMigration.shouldMigrate(restored))
        assertEquals("google", SearchEngines.selectedId(restored))
        assertEquals("google", SearchEngines.selectedId(restored, private = true))
    }

    @Test
    fun migratingSearchDefaultsPreservesOtherSelectedEngines() = runBlocking {
        val existing = AppPreferences.newBuilder()
            .setSearchEngine(SearchEnginePreference.GOOGLE)
            .setPrivateSearchEngine(SearchEnginePreference.QWANT)
            .setUseSeparatePrivateSearchEngine(true)
            .addCustomSearchEngines(
                CustomSearchEngine.newBuilder()
                    .setId("custom")
                    .setSearchUrlTemplate("https://example.org/?q=%s"),
            )
            .setCustomDefaultSearchEngineId("custom")
            .addHiddenSearchEngines("ecosia")
            .build()

        val migrated = AstianGoDefaultMigration.migrate(existing)
        assertEquals("custom", SearchEngines.selectedId(migrated))
        assertEquals("qwant", SearchEngines.selectedId(migrated, private = true))
        assertEquals(existing.customSearchEnginesList, migrated.customSearchEnginesList)
        assertEquals(existing.hiddenSearchEnginesList, migrated.hiddenSearchEnginesList)
    }

    @Test
    fun httpsOnlyIsEnabledForAllTabsByDefault() {
        assertEquals(
            HttpsOnlyLevel.ALL_TABS,
            AppPreferencesSerializer.defaultValue.httpsOnlyLevel,
        )
        assertTrue(AppPreferencesSerializer.defaultValue.httpsOnlyAllTabsMigrationCompleted)
    }

    @Test
    fun existingProfilesAreMigratedToHttpsOnlyOnce() = runBlocking {
        val existingPreferences = AppPreferences.newBuilder()
            .setHttpsOnlyLevel(HttpsOnlyLevel.OFF)
            .build()

        assertTrue(HttpsOnlyAllTabsMigration.shouldMigrate(existingPreferences))

        val migratedPreferences = HttpsOnlyAllTabsMigration.migrate(existingPreferences)
        assertEquals(HttpsOnlyLevel.ALL_TABS, migratedPreferences.httpsOnlyLevel)
        assertTrue(migratedPreferences.httpsOnlyAllTabsMigrationCompleted)
        assertFalse(HttpsOnlyAllTabsMigration.shouldMigrate(migratedPreferences))

        val disabledByUser = migratedPreferences.toBuilder()
            .setHttpsOnlyLevel(HttpsOnlyLevel.OFF)
            .build()
        assertFalse(HttpsOnlyAllTabsMigration.shouldMigrate(disabledByUser))
    }
}
