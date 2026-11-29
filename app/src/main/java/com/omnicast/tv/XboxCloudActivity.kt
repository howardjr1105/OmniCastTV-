package com.omnicast.tv

import android.annotation.SuppressLint
import android.graphics.Color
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

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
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
                    Log.d(TAG, "${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                    return true
                }

                // xCloud pide pantalla completa al iniciar una partida
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    customView = view
                    customViewCallback = callback
                    webView.visibility = View.GONE
                    root.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }

                override fun onHideCustomView() {
                    customView?.let { root.removeView(it) }
                    customView = null
                    customViewCallback?.onCustomViewHidden()
                    webView.visibility = View.VISIBLE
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

    override fun onPause() {
        webView.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        root.removeAllViews()
        webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "XboxCloud"
    }
}
