package org.midorinext.android.preferences.app

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.google.protobuf.InvalidProtocolBufferException
import mozilla.components.concept.engine.Engine
import org.midorinext.android.newtab.HomeWallpaper
import org.midorinext.android.usecases.SearchEngines
import java.io.InputStream
import java.io.OutputStream


object AppPreferencesSerializer : Serializer<AppPreferences> {
    override val defaultValue: AppPreferences = AppPreferences.getDefaultInstance().toBuilder()
        .setToolbarPosition(ToolbarPosition.BOTTOM)
        .setHideToolbarOnScroll(true)
        .setTabsView(TabsViewOption.GRID)
        .setCloseTabsOnExit(false)
        .setSearchEngine(SearchEngines.defaultEngine)
        .setPrivateSearchEngine(SearchEngines.defaultEngine)
        .setAstiangoDefaultMigrationCompleted(true)
        .setClearDataOnQuit(false)
        .setClearDataHistory(true)
        .setClearDataTabs(true)
        .setClearDataBrowsingdata(Engine.BrowsingData.ALL)
        .setPrivacyGlobalPrivacyControl(true)
        .setPrivacyFingerprintingProtection(true)
        .setPrivacyCookiePartitioning(true)
        .setPrivacyStrictTrackingProtection(true)
        .setTrackingProtectionLevel(TrackingProtectionLevel.STANDARD)
        .setDohProvider(DoHProvider.DOH_DEFAULT)
        .setHttpsOnlyLevel(HttpsOnlyLevel.ALL_TABS)
        .setHttpsOnlyAllTabsMigrationCompleted(true)
        .setOpenBlankNewTab(false)
        .setHomeWallpaperId(HomeWallpaper.DEFAULT.id)
        .setPullToRefreshEnabled(true)
        .setSavePasswordsEnabled(true)
        .setPasswordAutofillEnabled(true)
        .setAutofillAddressesEnabled(false)
        .setAutofillCardsEnabled(false)
        .setAccessibilityAutomaticFontSizing(false)
        .setAccessibilityFontScale(100)
        .setAccessibilityForceZoomEnabled(false)
        .setHomepageOpeningScreen(HomepageOpeningScreen.HOMEPAGE_AFTER_FOUR_HOURS)
        .setToolbarShortcut(ToolbarShortcut.TOOLBAR_SHORTCUT_NEW_TAB)
        .setSwipeAddressBarToSwitchTabsEnabled(true)
        .setSwipeToolbarToShowTabsEnabled(true)
        .setShakeToSummarizeEnabled(false)
        .setDownloadRemovalBehavior(DownloadRemovalBehavior.DOWNLOAD_REMOVAL_ASK)
        .setManageDownloadsWithOtherApp(false)
        .setTranslationsDisabled(false)
        .setTranslationsDownloadInDataSaver(false)
        .build()

    override suspend fun readFrom(input: InputStream): AppPreferences {
        try {
            return AppPreferences.parseFrom(input)
        } catch (exception: InvalidProtocolBufferException) {
            throw CorruptionException("Cannot read protobuf.", exception)
        }
    }

    override suspend fun writeTo(t: AppPreferences, output: OutputStream) = t.writeTo(output)
}
