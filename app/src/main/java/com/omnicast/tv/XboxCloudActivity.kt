package com.omnicast.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import java.net.URI

/** Destinos válidos de Xbox en WebView (lógica pura sin Android para pruebas JVM). */
object XboxDestinations {
    const val CLOUD_GAMING_URL = "https://www.xbox.com/es-ES/play"
    const val REMOTE_PLAY_URL = "https://play.xbox.com/remoteplay"
    const val EXTRA_URL = "extra_url"

    /** Devuelve la URL solicitada si es HTTPS sobre xbox.com; si no, usa Cloud Gaming por defecto. */
    fun resolveStartUrl(requestedUrl: String?): String {
        val trimmed = requestedUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return CLOUD_GAMING_URL
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return CLOUD_GAMING_URL
        }
        val host = uri.host?.lowercase().orEmpty()
        val isXboxHttps = uri.scheme.equals("https", ignoreCase = true) &&
            (host == "xbox.com" || host.endsWith(".xbox.com"))
        return if (isXboxHttps) trimmed else CLOUD_GAMING_URL
    }
}

/**
 * Visor de Xbox Cloud Gaming (xbox.com/play) y Xbox Remote Play (play.xbox.com/remoteplay) dentro de OmniCast.
 * Usa el WebView del sistema con el mismo perfil de navegador que Better xCloud en Android TV
 * ("OculusBrowser VR"), que hace que xCloud muestre su diseño para mando y TV.
 * El mando Bluetooth llega a la página por la Gamepad API del WebView.
 */
class XboxCloudActivity : AppCompatActivity() {

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(null)
        volumeControlStream = AudioManager.STREAM_MUSIC
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        hideSystemUI()

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            // Mantener LAYER_TYPE_NONE (hardwareAccelerated=true en Manifest) evita la copia FBO 1080p extra por frame
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true
            isFocusableInTouchMode = true
            isHapticFeedbackEnabled = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                defaultFocusHighlightEnabled = false
                // Evita que Android degrade el proceso renderer de WebRTC/Video bajo presión de RAM
                setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            }
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                cacheMode = WebSettings.LOAD_DEFAULT
                mediaPlaybackRequiresUserGesture = false
                setGeolocationEnabled(false)
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
                setNeedInitialFocus(false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    safeBrowsingEnabled = false
                }
                userAgentString = "$userAgentString OculusBrowser VR"
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) Log.w(TAG, "Error cargando ${request.url}: ${error.description}")
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (XboxPlaybackPolicy.shouldLogConsoleLevel(m.messageLevel().name)) {
                        Log.e(TAG, "${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                    }
                    return true
                }

                // xCloud pide pantalla completa al iniciar una partida
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    if (customView != null) {
                        callback.onCustomViewHidden()
                        return
                    }
                    customView = view
                    customViewCallback = callback
                    // INVISIBLE en lugar de GONE mantiene activo el layout/superficie del WebView debajo
                    webView.visibility = View.INVISIBLE
                    view.isFocusable = true
                    view.isFocusableInTouchMode = true
                    root.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    view.requestFocus()
                    hideSystemUI()
                }

                override fun onHideCustomView() {
                    customView?.let { root.removeView(it) }
                    customView = null
                    customViewCallback?.onCustomViewHidden()
                    customViewCallback = null
                    webView.visibility = View.VISIBLE
                    webView.requestFocus()
                    hideSystemUI()
                }
            }
        }
        root.addView(webView, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setContentView(root)
        webView.requestFocus()

        if (savedInstanceState == null) {
            val targetUrl = XboxDestinations.resolveStartUrl(intent.getStringExtra(XboxDestinations.EXTRA_URL))
            webView.loadUrl(targetUrl)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemUI()
            (customView ?: webView).requestFocus()
        }
    }

    // BACK vuelve a OmniCast; dentro de una partida primero sale de pantalla completa
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) {
            webView.webChromeClient?.onHideCustomView()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUI() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_FULLSCREEN
        )
    }

    override fun onStart() {
        super.onStart()
        if (wifiLock == null) {
            wifiLock = WifiLocks.acquireLowLatency(this, "OmniCastXboxWifi")
        }
        requestGameAudioFocus()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onStop() {
        CookieManager.getInstance().flush()
        abandonGameAudioFocus()
        WifiLocks.releaseQuietly(wifiLock)
        wifiLock = null
        super.onStop()
    }

    override fun onDestroy() {
        abandonGameAudioFocus()
        WifiLocks.releaseQuietly(wifiLock)
        wifiLock = null
        webView.stopLoading()
        root.removeAllViews()
        webView.destroy()
        super.onDestroy()
    }

    private fun requestGameAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
                    )
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { }
                    .build()
                    .also { audioFocusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        } catch (_: Throwable) {}
    }

    private fun abandonGameAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Throwable) {}
    }

    private companion object {
        const val TAG = "XboxCloud"
    }
}
