package com.notsonata.comixium.mangabaka

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.notsonata.comixium.ComixiumApplication
import com.notsonata.comixium.MainActivity

/**
 * Where MangaBaka's sign-in sends the browser back to (com.notsonata.comixium:/oauth/mangabaka): hands
 * the answer over, then returns to the app, closing the browser tab on top of it. Shows nothing.
 */
class MangaBakaRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let { uri -> (application as? ComixiumApplication)?.mangabaka?.onRedirect(uri) }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
