package io.tehred5pade.frontporch.ui.player

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView

object WebViewPool {
    private var pooledWebView: BackgroundWebView? = null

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
        return wv
    }

    fun recycle(webView: BackgroundWebView) {
        runCatching {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
        }
        if (pooledWebView == null) {
            pooledWebView = webView
        } else {
            runCatching { webView.destroy() }
        }
    }
}

class BackgroundWebView(context: Context) : WebView(context) {
    var keepAliveInBackground: Boolean = true

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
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
