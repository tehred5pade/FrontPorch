package io.tehred5pade.frontporch.ui.player

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView

object WebViewPool {
    private var pooledWebView: BackgroundWebView? = null
    private var nextLeaseId: Long = 0L

    fun obtain(context: Context): BackgroundWebView {
        val wv = pooledWebView ?: BackgroundWebView(context.applicationContext).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor(android.graphics.Color.BLACK)
            setInitialScale(100)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
        }
        pooledWebView = null
        wv.keepAliveInBackground = true
        wv.isRecycledForPool = false
        // A fresh lease marks this as a new owner. A previous owner that disposes later
        // still holds the old lease and must not steal this instance back from the pool.
        wv.leaseId = ++nextLeaseId
        return wv
    }

    fun recycle(webView: BackgroundWebView, leaseId: Long) {
        // Ignore a release from an owner that no longer holds this WebView.
        if (webView.leaseId != leaseId) return
        // PlaybackSessionHolder and the player composable can both release the same
        // WebView. Recycling twice used to destroy the instance that was already in the
        // pool, so the next video got a dead WebView and never played.
        if (webView.isRecycledForPool) return
        webView.isRecycledForPool = true

        runCatching {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.loadData("<html><body style='background:black;'></body></html>", "text/html", "UTF-8")
            webView.clearHistory()
        }
        if (pooledWebView == null) {
            pooledWebView = webView
        } else if (pooledWebView !== webView) {
            runCatching { webView.destroy() }
        }
    }
}

class BackgroundWebView(context: Context) : WebView(context) {
    var keepAliveInBackground: Boolean = true

    /** Identifies the current owner of this WebView for [WebViewPool.recycle]. */
    internal var leaseId: Long = 0L

    /** Guards [WebViewPool.recycle] against destroying a WebView that is already pooled. */
    internal var isRecycledForPool: Boolean = false

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        setBackgroundColor(android.graphics.Color.BLACK)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (keepAliveInBackground && visibility != View.VISIBLE) {
            // Chromium suspends its AudioTrack when the window is hidden. Report it as
            // visible and keep timers running so background playback stays audible.
            super.onWindowVisibilityChanged(View.VISIBLE)
            resumeTimers()
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }

    override fun onPause() {
        if (keepAliveInBackground) {
            // Keep Chromium's audio renderer alive when app is minimized or screen locks.
            onResume()
            resumeTimers()
        } else {
            super.onPause()
        }
    }
}
