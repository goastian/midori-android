package org.midorinext.android.vpn

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MidoriVpnFeatureTest {
    @Test
    fun verifiedMidoriVpnBundleIsPackagedWithItsPopupAndProxyPermissions() {
        val manifest = JSONObject(asset("manifest.json").readText())
        val metadata = JSONObject(asset("upstream.json").readText())
        val gecko = manifest
            .getJSONObject("browser_specific_settings")
            .getJSONObject("gecko")
        val permissions = manifest.getJSONArray("permissions").let { values ->
            List(values.length()) { index -> values.getString(index) }.toSet()
        }

        assertEquals(3, manifest.getInt("manifest_version"))
        assertEquals("MidoriVPN", manifest.getString("name"))
        assertEquals(MidoriVpnFeature.EXTENSION_ID, gecko.getString("id"))
        assertEquals(MidoriVpnFeature.POPUP_PATH, manifest.getJSONObject("action").getString("default_popup"))
        assertFalse(manifest.has("sidebar_action"))
        assertFalse(manifest.getJSONObject("background").has("persistent"))
        assertTrue(manifest.getJSONObject("content_security_policy").getString("extension_pages").isNotBlank())
        assertEquals(manifest.getString("version"), metadata.getString("version"))
        assertEquals(4, metadata.getInt("compatibilityRevision"))
        assertEquals(
            "${metadata.getString("sourceVersion")}.${metadata.getInt("compatibilityRevision")}",
            metadata.getString("version"),
        )
        assertEquals("https://github.com/goastian/midorivpn-extension", metadata.getString("sourceRepository"))
        val zipName = metadata.getJSONObject("release").getJSONObject("firefoxAsset").getString("name")
        val assetBase = "midorivpn-extension-${metadata.getString("sourceVersion")}"
        assertTrue(zipName in setOf("$assetBase.zip", "$assetBase-firefox.zip"))
        assertTrue(metadata.getString("bundleSha256").matches(Regex("[0-9a-f]{64}")))
        assertTrue(
            metadata
                .getJSONObject("release")
                .getJSONObject("firefoxAsset")
                .getString("sha256")
                .matches(Regex("[0-9a-f]{64}")),
        )
        assertTrue(setOf("proxy", "webRequest", "webRequestBlocking").all(permissions::contains))
        val hosts = manifest.getJSONArray("host_permissions")
        assertTrue((0 until hosts.length()).any { hosts.getString(it) == "<all_urls>" })
        assertFalse("<all_urls>" in permissions)
        val background = asset("background.js").readText()
        assertTrue(background.contains(Regex("""proxy\??\.onRequest""")))
        assertTrue(
            background.contains(
                Regex(
                    """\.then\((?:\w+=>\{\w+=!0;return \w+\},\(\)=>\{\w+=!0;return !1\}""" +
                        """|\w+=>\(?\w+=!0,\w+\)[\s\S]{0,160}?,\w+=!0,!1\))\)"""),
            ),
        )
        assertTrue(asset(MidoriVpnFeature.POPUP_PATH).readText().contains("<title>MidoriVPN</title>"))
        assertTrue(
            asset(MidoriVpnFeature.POPUP_PATH).readText()
                .contains("midori-android-compact-popup"),
        )
        assertTrue(asset("icons/icon64.png").isFile)
        assertTrue(asset("LICENSE.upstream").readText().contains("GNU AFFERO GENERAL PUBLIC LICENSE"))
        assertFalse(manifest.toString().contains("ten - VPN"))
    }

    @Test
    fun changedBundledVersionTriggersAReinstall() {
        assertTrue(MidoriVpnFeature.needsReinstall("1.9.9.1", "1.9.9.2"))
        assertTrue(MidoriVpnFeature.needsReinstall("1.0.19", "1.0.19.1"))
        assertTrue(MidoriVpnFeature.needsReinstall(null, "1.0.19.1"))
        assertFalse(MidoriVpnFeature.needsReinstall("1.0.19.1", "1.0.19.1"))
        assertFalse(MidoriVpnFeature.needsReinstall("1.0.19", null))
    }

    private fun asset(path: String) = File("src/main/assets/extensions/midori_vpn", path)
}
