package com.emre.ototv

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var zoomCover = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Araç ekranında sürekli açık kalsın
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tamEkranModu()

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF0A0A0F.toInt())
        }

        webView = WebView(this).apply {
            setBackgroundColor(0xFF0A0A0F.toInt())
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                userAgentString = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
            }
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    ekraniDoldurEnjekteEt()
                }
            }
        }

        // Araç içi kolay dokunulur Tam Ekran / Doldur butonu
        val btnFit = Button(this).apply {
            text = "DOLDUR"
            textSize = 11f
            alpha = 0.72f
            setBackgroundColor(0xCC1E1630.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener {
                zoomCover = !zoomCover
                text = if (zoomCover) "SIĞDIR" else "DOLDUR"
                ekraniDoldurEnjekteEt()
            }
        }

        val btnParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = 16
            marginEnd = 16
        }

        root.addView(webView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(btnFit, btnParams)
        setContentView(root)

        webView.loadUrl("https://m.youtube.com")
    }

    private fun ekraniDoldurEnjekteEt() {
        val fitMode = if (zoomCover) "cover" else "contain"
        val js = """
            (function() {
                var style = document.getElementById('emre-oto-style');
                if (!style) {
                    style = document.createElement('style');
                    style.id = 'emre-oto-style';
                    document.head.appendChild(style);
                }
                style.innerHTML = 'video, .html5-main-video { object-fit: $fitMode !important; width: 100vw !important; height: 100vh !important; max-width: 100vw !important; max-height: 100vh !important; } html, body { background: #0A0A0F !important; margin: 0 !important; padding: 0 !important; overflow-x: hidden !important; }';
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun tamEkranModu() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) tamEkranModu()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}
