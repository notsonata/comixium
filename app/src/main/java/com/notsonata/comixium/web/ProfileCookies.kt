package com.notsonata.comixium.web

import android.webkit.CookieManager
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature

/**
 * The cookies of a WebView profile (spice mode's), or the app's own for null: what the app sends
 * when it fetches something from comix itself, behind its Cloudflare check. Call on the main thread.
 */
fun cookieManagerFor(profile: String?): CookieManager =
    profile?.takeIf { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }
        ?.let { runCatching { ProfileStore.getInstance().getOrCreateProfile(it).cookieManager }.getOrNull() }
        ?: CookieManager.getInstance()
