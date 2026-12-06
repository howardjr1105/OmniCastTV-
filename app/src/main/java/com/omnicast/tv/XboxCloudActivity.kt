package com.omnicast.tv

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.view.KeyEvent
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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URI

/** Destinos válidos de Xbox en WebView (lógica pura sin Android para pruebas JVM). */
object XboxDestinations {
    const val CLOUD_GAMING_URL = "https://play.xbox.com/es-ES"
    const val REMOTE_PLAY_URL = "https://play.xbox.com/remoteplay"
    const val EXTRA_URL = "extra_url"

    private val XBOX_HOSTS = setOf("xbox.com")
    private val NAVIGATION_ALLOWED_HOSTS = setOf(
        "xbox.com",
        "xboxlive.com",
        "live.com",
        "microsoftonline.com",
        "microsoft.com",
        "msauth.net",
        "msftauth.net"
    )

    /** Indica si [url] usa esquema HTTPS estricto sobre xbox.com o cualquiera de sus subdominios. */
    fun isXboxHttpsUrl(url: String?): Boolean = isHttpsAllowedHost(url, XBOX_HOSTS)

    /** Indica si [url] usa esquema HTTPS estricto sobre Xbox o dominios SSO de Microsoft. */
    fun isAllowedNavigationUrl(url: String?): Boolean = isHttpsAllowedHost(url, NAVIGATION_ALLOWED_HOSTS)

    private fun isHttpsAllowedHost(url: String?, allowedApexHosts: Set<String>): Boolean {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null || uri.rawUserInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase().orEmpty()
        return allowedApexHosts.any { apex -> host == apex || host.endsWith(".$apex") }
    }

    /** Devuelve la URL solicitada si es HTTPS sobre xbox.com; si no, usa Cloud Gaming por defecto. */
    fun resolveStartUrl(requestedUrl: String?): String {
        val trimmed = requestedUrl?.trim().orEmpty()
        return if (isXboxHttpsUrl(trimmed)) trimmed else CLOUD_GAMING_URL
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

        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(isDebuggable)

        val streamProfile = resolveStreamProfile()
        val rawJs = loadOptimizerScriptAsset()
        val optimizerScript = XboxPlaybackPolicy.buildOptimizerBootstrapScript(streamProfile, rawJs)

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
                allowFileAccess = false
                allowContentAccess = false
                cacheMode = WebSettings.LOAD_DEFAULT
                mediaPlaybackRequiresUserGesture = false
                setGeolocationEnabled(false)
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
                setNeedInitialFocus(false)
                userAgentString = "$userAgentString OculusBrowser VR"
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            val useFallbackScript = if (optimizerScript.isEmpty()) {
                false
            } else if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                try {
                    WebViewCompat.addDocumentStartJavaScript(
                        this,
                        optimizerScript,
                        setOf("https://*.xbox.com", "https://xbox.com")
                    )
                    false
                } catch (e: Exception) {
                    Log.w(TAG, "No se pudo registrar document-start JS; usando fallback", e)
                    true
                }
            } else {
                true
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    val url = uri?.toString()
                    if (!uri?.scheme.equals("https", ignoreCase = true)) {
                        Log.w(TAG, "Bloqueada navegación con esquema no HTTPS: $url")
                        return true
                    }
                    if (request.isForMainFrame && !XboxDestinations.isAllowedNavigationUrl(url)) {
                        Log.w(TAG, "Bloqueada navegación externa en marco principal: $url")
                        return true
                    }
                    return false
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    if (useFallbackScript && XboxDestinations.isXboxHttpsUrl(url)) {
                        view.evaluateJavascript(optimizerScript, null)
                    }
                }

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
                    exitCustomView()
                }
            }
        }
        root.addView(webView, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setContentView(root)
        webView.requestFocus()

        val targetUrl = XboxDestinations.resolveStartUrl(intent.getStringExtra(XboxDestinations.EXTRA_URL))
        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(targetUrl)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::webView.isInitialized) {
            webView.saveState(outState)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemUI()
            (customView ?: webView).requestFocus()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::webView.isInitialized && XboxPlaybackPolicy.shouldIgnoreGamepadBackKey(event.keyCode)) {
            window.superDispatchKeyEvent(event)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // BACK vuelve a OmniCast; dentro de una partida primero sale de pantalla completa
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) {
            exitCustomView()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun exitCustomView() {
        customView?.let { root.removeView(it) }
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        webView.visibility = View.VISIBLE
        webView.requestFocus()
        hideSystemUI()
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
        if (::webView.isInitialized) {
            exitCustomView()
            webView.stopLoading()
            webView.webChromeClient = null
            root.removeAllViews()
            webView.destroy()
        }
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

    private fun resolveStreamProfile(): XboxStreamProfile {
        val memInfo = ActivityManager.MemoryInfo()
        (getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memInfo)
        return XboxPlaybackPolicy.resolveStreamProfile(memInfo.totalMem, Process.is64Bit())
    }

    private fun loadOptimizerScriptAsset(): String {
        return try {
            assets.open("xbox_optimizer.js").bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo cargar xbox_optimizer.js", e)
            ""
        }
    }

    private companion object {
        const val TAG = "XboxCloud"
    }
}
