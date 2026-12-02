package com.notsonata.comixium.web

import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient

/** Things a WebView needs from whichever activity is currently showing it. */
interface ActivityServices {
    /** Open the system file picker for an `<input type=file>`; false if it couldn't be shown. */
    fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean

    /** The user long-pressed an image on a page. */
    fun onImageLongPress(imageUrl: String, pageTitle: String)

    /**
     * A series cover was tapped: show it full size. [caption] names which cover ("Vol. 2 · KO"), if
     * known; [profile] is the WebView profile of the page (spice mode's), for its cookies.
     */
    fun onImageView(imageUrl: String, title: String, caption: String, profile: String?)

    /** Whether the phone has a screen lock (PIN, pattern, password) that [unlock] can ask for. */
    val canUnlock: Boolean

    /**
     * Asks for the phone's screen lock (fingerprint, face, PIN, pattern or password); [onResult] is
     * true once it's given. Without a screen lock on the phone there's nothing to ask: true.
     */
    fun unlock(reason: String, onResult: (Boolean) -> Unit)
}
