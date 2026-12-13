package org.midorinext.android.preferences.app

import androidx.datastore.core.DataMigration

object AstianGoDefaultMigration : DataMigration<AppPreferences> {
    override suspend fun shouldMigrate(currentData: AppPreferences): Boolean =
        !currentData.astiangoDefaultMigrationCompleted

    override suspend fun migrate(currentData: AppPreferences): AppPreferences =
        currentData.toBuilder().apply {
            if (searchEngine == SearchEnginePreference.GOOGLE) {
                searchEngine = SearchEnginePreference.ASTIANGO
            }
            if (privateSearchEngine == SearchEnginePreference.GOOGLE) {
                privateSearchEngine = SearchEnginePreference.ASTIANGO
            }
            astiangoDefaultMigrationCompleted = true
        }.build()

    override suspend fun cleanUp() = Unit
}
