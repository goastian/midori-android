package org.midorinext.android.vpn

import android.content.Context
import android.util.Log
import androidx.annotation.MainThread
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import mozilla.components.browser.engine.gecko.await
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import javax.inject.Inject
import javax.inject.Singleton

/** Installs MidoriVPN as a built-in Gecko extension, scoped to Midori's traffic. */
@Singleton
class MidoriVpnFeature @Inject constructor(
    @ApplicationContext private val context: Context,
    private val runtime: Lazy<GeckoRuntime>,
) {
    private val installLock = Mutex()
    private var installedExtension: WebExtension? = null
    private val bundledVersion: String? by lazy {
        runCatching {
            context.assets.open(ASSET_MANIFEST_PATH)
                .bufferedReader()
                .use { reader -> JSONObject(reader.readText()).getString("version") }
        }.onFailure { error ->
            Log.e(TAG, "Could not read the bundled MidoriVPN version", error)
        }.getOrNull()
    }

    @MainThread
    suspend fun install() {
        prepare(allowPrivateBrowsing = true)
    }

    @MainThread
    suspend fun popupUrl(privateMode: Boolean): String? {
        val metadata = prepare(allowPrivateBrowsing = privateMode)?.metaData ?: return null
        if (!metadata.enabled || (privateMode && !metadata.allowedInPrivateBrowsing)) return null
        val baseUrl = metadata.baseUrl?.takeIf { it.startsWith("moz-extension://") } ?: return null
        return "${baseUrl.trimEnd('/')}/$POPUP_PATH"
    }

    private suspend fun prepare(allowPrivateBrowsing: Boolean): WebExtension? = installLock.withLock {
        try {
            withTimeout(INSTALL_TIMEOUT_MS) {
                val controller = runtime.get().webExtensionController
                val extension = installedExtension ?: run {
                    val current = checkNotNull(controller.ensureBuiltIn(LOCATION, EXTENSION_ID).await())
                    val installed = if (needsReinstall(current.metaData.version, bundledVersion)) {
                        Log.i(TAG, "Updating bundled MidoriVPN ${current.metaData.version} -> $bundledVersion")
                        checkNotNull(controller.installBuiltIn(LOCATION).await())
                    } else {
                        current
                    }
                    installedExtension = installed
                    Log.i(TAG, "MidoriVPN ${installed.metaData.version} is ready")
                    installed
                }
                if (allowPrivateBrowsing && extension.metaData.enabled && !extension.metaData.allowedInPrivateBrowsing) {
                    checkNotNull(controller.setAllowedInPrivateBrowsing(extension, true).await()).also {
                        installedExtension = it
                    }
                } else {
                    extension
                }
            }
        } catch (error: TimeoutCancellationException) {
            Log.e(TAG, "Timed out preparing MidoriVPN", error)
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Could not prepare MidoriVPN", error)
            null
        }
    }

    companion object {
        private const val TAG = "MidoriVPN"
        const val EXTENSION_ID = "midorivpn@astian.org"
        const val LOCATION = "resource://android/assets/extensions/midori_vpn/"
        internal const val POPUP_PATH = "popup.html"
        private const val ASSET_MANIFEST_PATH = "extensions/midori_vpn/manifest.json"
        private const val INSTALL_TIMEOUT_MS = 10_000L

        internal fun needsReinstall(installedVersion: String?, bundledVersion: String?): Boolean =
            !bundledVersion.isNullOrBlank() && installedVersion != bundledVersion
    }
}
