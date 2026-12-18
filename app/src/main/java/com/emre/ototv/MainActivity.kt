package com.emre.ototv

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import kotlin.concurrent.thread

data class AppTheme(val name: String, val bg: Int, val bar: Int, val accent: Int)
data class Channel(val name: String, val url: String)

class MainActivity : AppCompatActivity() {

    private val themes = listOf(
        AppTheme("Sinema Moru", Color.parseColor("#0C0814"), Color.parseColor("#E61A102B"), Color.parseColor("#A855F7")),
        AppTheme("Kadife Bordo", Color.parseColor("#120609"), Color.parseColor("#E6260D14"), Color.parseColor("#E11D48")),
        AppTheme("Kehribar", Color.parseColor("#120C04"), Color.parseColor("#E6261A0A"), Color.parseColor("#F59E0B")),
        AppTheme("Gece Zümrüdü", Color.parseColor("#05120D"), Color.parseColor("#E60C261D"), Color.parseColor("#10B981"))
    )

    private var themeIndex = 0
    private var zoomCover = false
    private var currentMode = "YT"

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var iptvContainer: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var iptvSetupCard: LinearLayout
    private lateinit var btnChannels: Button
    private lateinit var controlBar: LinearLayout
    private lateinit var btnToggleMenu: Button
    private lateinit var btnFit: Button
    private lateinit var btnTheme: Button
    private lateinit var splashOverlay: LinearLayout

    private var exoPlayer: ExoPlayer? = null
    private val channels = mutableListOf<Channel>()
    private val prefs by lazy { getSharedPreferences("emre_oto_tv", MODE_PRIVATE) }

    // Geri vites / arama / navigasyon sirasinda sesi otomatik kesip sonra devam ettirmek icin AudioFocus
    private lateinit var audioManager: AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var pausedByAudioFocus = false

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (currentMode == "IPTV") {
                    if (exoPlayer?.isPlaying == true) {
                        pausedByAudioFocus = true
                        exoPlayer?.pause()
                    }
                } else {
                    pausedByAudioFocus = true
                    webView.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause();});", null)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedByAudioFocus) {
                    pausedByAudioFocus = false
                    if (currentMode == "IPTV") {
                        exoPlayer?.play()
                    } else {
                        webView.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.play().catch(function(){});});", null)
                    }
                }
            }
        }
    }

    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val query = matches?.firstOrNull()?.trim().orEmpty()
            if (query.isNotEmpty()) {
                handleVoiceQuery(query)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tamEkranModu()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        requestCarAudioFocus()

        themeIndex = prefs.getInt("theme_idx", 0).coerceIn(0, themes.lastIndex)

        root = FrameLayout(this)

        webView = WebView(this).apply {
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
        root.addView(webView, FrameLayout.LayoutParams(-1, -1))

        iptvContainer = FrameLayout(this).apply { visibility = View.GONE }
        playerView = PlayerView(this).apply {
            useController = true
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        iptvContainer.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        iptvSetupCard = buildIptvSetupCard()
        iptvContainer.addView(
            iptvSetupCard,
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
        )

        btnChannels = makePillButton("Kanallar") { showChannelDialog() }.apply {
            visibility = View.GONE
        }
        iptvContainer.addView(
            btnChannels,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                topMargin = 18
                marginStart = 18
            }
        )
        root.addView(iptvContainer, FrameLayout.LayoutParams(-1, -1))

        controlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
            visibility = View.GONE
        }

        val btnYt = makePillButton("YT") { switchMode("YT") }
        val btnMusic = makePillButton("Müzik") { switchMode("MUSIC") }
        val btnIptv = makePillButton("IPTV") { switchMode("IPTV") }
        val btnVoice = makePillButton("🎤") { startVoiceSearch() }
        btnFit = makePillButton("Doldur") {
            zoomCover = !zoomCover
            btnFit.text = if (zoomCover) "Sığdır" else "Doldur"
            ekraniDoldurEnjekteEt()
            playerView.resizeMode = if (zoomCover) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
        btnTheme = makePillButton("Tema") {
            themeIndex = (themeIndex + 1) % themes.size
            prefs.edit().putInt("theme_idx", themeIndex).apply()
            applyTheme()
            Toast.makeText(this, "Tema: ${themes[themeIndex].name}", Toast.LENGTH_SHORT).show()
        }

        listOf(btnYt, btnMusic, btnIptv, btnVoice, btnFit, btnTheme).forEach { btn ->
            controlBar.addView(
                btn,
                LinearLayout.LayoutParams(-2, -2).apply {
                    marginStart = 6
                    marginEnd = 6
                }
            )
        }

        root.addView(
            controlBar,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = 68
            }
        )

        btnToggleMenu = makePillButton("☰ Menü") {
            controlBar.visibility = if (controlBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }.apply {
            visibility = View.GONE
        }
        root.addView(
            btnToggleMenu,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                bottomMargin = 68
                marginStart = 14
            }
        )

        // Duzeltilmis Acilis Ekrani (Ortalama + ust katman + menuyu gizleme)
        splashOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = 100f

            val iv = ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.logo)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(220, 220).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val tv = TextView(this@MainActivity).apply {
                text = "Emre Oto TV"
                textSize = 26f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = 20
                }
            }
            addView(iv)
            addView(tv)
        }
        root.addView(splashOverlay, FrameLayout.LayoutParams(-1, -1))

        setContentView(root)
        applyTheme()
        webView.loadUrl("https://m.youtube.com")

        val savedM3u = prefs.getString("m3u_url", null)
        if (!savedM3u.isNullOrBlank()) {
            loadM3uFromUrl(savedM3u, silent = true)
        }

        Handler(Looper.getMainLooper()).postDelayed({
            splashOverlay.animate().alpha(0f).setDuration(300).withEndAction {
                splashOverlay.visibility = View.GONE
                btnToggleMenu.visibility = View.VISIBLE
            }.start()
        }, 1200)
    }

    private fun requestCarAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioFocusRequest?.let { audioManager.requestAudioFocus(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonCarAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    private fun buildIptvSetupCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(40, 32, 40, 32)
            val title = TextView(this@MainActivity).apply {
                text = "IPTV Girişi"
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 18)
            }
            val btnM3u = makePillButton("M3U URL Gir") { showM3uDialog() }
            val btnXtream = makePillButton("Xtream Codes Giriş") { showXtreamDialog() }
            addView(title)
            addView(btnM3u, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })
            addView(btnXtream, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun makePillButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setPadding(22, 10, 22, 10)
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { onClick() }
        }
    }

    private fun applyTheme() {
        val t = themes[themeIndex]
        root.setBackgroundColor(t.bg)
        webView.setBackgroundColor(t.bg)
        iptvContainer.setBackgroundColor(t.bg)
        splashOverlay.setBackgroundColor(t.bg)

        controlBar.background = roundedBg(t.bar, t.accent, 24f, 2)
        iptvSetupCard.background = roundedBg(t.bar, t.accent, 24f, 2)
        btnToggleMenu.background = roundedBg(t.bar, t.accent, 20f, 2)
        btnChannels.background = roundedBg(t.bar, t.accent, 20f, 2)

        for (i in 0 until controlBar.childCount) {
            val child = controlBar.getChildAt(i)
            child.background = roundedBg(t.accent, Color.TRANSPARENT, 16f, 0)
        }
        for (i in 0 until iptvSetupCard.childCount) {
            val child = iptvSetupCard.getChildAt(i)
            if (child is Button) {
                child.background = roundedBg(t.accent, Color.TRANSPARENT, 16f, 0)
            }
        }
    }

    private fun roundedBg(fill: Int, stroke: Int, radius: Float, strokeW: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius
            if (strokeW > 0) setStroke(strokeW, stroke)
        }
    }

    private fun switchMode(mode: String) {
        currentMode = mode
        controlBar.visibility = View.GONE
        if (mode == "IPTV") {
            webView.onPause()
            webView.visibility = View.GONE
            iptvContainer.visibility = View.VISIBLE
            ensurePlayer()
            if (channels.isEmpty()) {
                iptvSetupCard.visibility = View.VISIBLE
                btnChannels.visibility = View.GONE
            } else {
                iptvSetupCard.visibility = View.GONE
                btnChannels.visibility = View.VISIBLE
                showChannelDialog()
            }
        } else {
            exoPlayer?.pause()
            iptvContainer.visibility = View.GONE
            webView.visibility = View.VISIBLE
            webView.onResume()
            val targetUrl = if (mode == "MUSIC") "https://music.youtube.com" else "https://m.youtube.com"
            webView.loadUrl(targetUrl)
        }
    }

    private fun ensurePlayer() {
        if (exoPlayer == null) {
            exoPlayer = ExoPlayer.Builder(this).build()
            playerView.player = exoPlayer
        }
    }

    private fun playChannel(ch: Channel) {
        requestCarAudioFocus()
        ensurePlayer()
        iptvSetupCard.visibility = View.GONE
        btnChannels.visibility = View.VISIBLE
        exoPlayer?.setMediaItem(MediaItem.fromUri(Uri.parse(ch.url)))
        exoPlayer?.prepare()
        exoPlayer?.playWhenReady = true
        Toast.makeText(this, ch.name, Toast.LENGTH_SHORT).show()
    }

    private fun showM3uDialog() {
        val input = EditText(this).apply {
            hint = "http://.../playlist.m3u"
            setText(prefs.getString("m3u_url", ""))
        }
        AlertDialog.Builder(this)
            .setTitle("M3U Liste URL")
            .setView(input)
            .setPositiveButton("Yükle") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) {
                    prefs.edit().putString("m3u_url", url).apply()
                    loadM3uFromUrl(url, silent = false)
                }
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun showXtreamDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 0)
        }
        val etHost = EditText(this).apply { hint = "Sunucu (http://ornek.com:8080)" }
        val etUser = EditText(this).apply { hint = "Kullanıcı Adı" }
        val etPass = EditText(this).apply { hint = "Şifre" }
        layout.addView(etHost)
        layout.addView(etUser)
        layout.addView(etPass)

        AlertDialog.Builder(this)
            .setTitle("Xtream Codes Giriş")
            .setView(layout)
            .setPositiveButton("Bağlan") { _, _ ->
                val host = etHost.text.toString().trim().trimEnd('/')
                val user = etUser.text.toString().trim()
                val pass = etPass.text.toString().trim()
                if (host.isNotEmpty() && user.isNotEmpty() && pass.isNotEmpty()) {
                    val m3uUrl = "$host/get.php?username=${URLEncoder.encode(user, "UTF-8")}&password=${URLEncoder.encode(pass, "UTF-8")}&type=m3u_plus&output=m3u8"
                    prefs.edit().putString("m3u_url", m3uUrl).apply()
                    loadM3uFromUrl(m3uUrl, silent = false)
                }
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun openConn(urlStr: String): HttpURLConnection {
        var current = urlStr
        var redirects = 0
        while (redirects < 5) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "IPTVSmartersPro")
            conn.setRequestProperty("Accept", "*/*")
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location") ?: return conn
                conn.disconnect()
                current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                redirects++
            } else {
                return conn
            }
        }
        return URL(current).openConnection() as HttpURLConnection
    }

    private fun tryXtreamJsonApi(m3uUrl: String): List<Channel> {
        if (!m3uUrl.contains("/get.php?")) return emptyList()
        return try {
            val uri = Uri.parse(m3uUrl)
            val host = "${uri.scheme}://${uri.authority}"
            val user = uri.getQueryParameter("username") ?: return emptyList()
            val pass = uri.getQueryParameter("password") ?: return emptyList()
            val apiUrl = "$host/player_api.php?username=${URLEncoder.encode(user, "UTF-8")}&password=${URLEncoder.encode(pass, "UTF-8")}&action=get_live_streams"
            val conn = openConn(apiUrl)
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return emptyList()
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            conn.disconnect()
            val arr = JSONArray(body)
            val out = mutableListOf<Channel>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "Kanal ${i + 1}")
                val id = obj.optString("stream_id", "")
                if (id.isNotEmpty()) {
                    out.add(Channel(name, "$host/live/$user/$pass/$id.m3u8"))
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadM3uFromUrl(urlStr: String, silent: Boolean) {
        if (!silent) Toast.makeText(this, "Liste yükleniyor...", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val conn = openConn(urlStr)
                val code = conn.responseCode
                val parsed = mutableListOf<Channel>()
                if (code in 200..299) {
                    val reader = BufferedReader(InputStreamReader(conn.inputStream))
                    var pendingName: String? = null
                    reader.forEachLine { raw ->
                        val line = raw.trim()
                        if (line.startsWith("#EXTINF")) {
                            pendingName = line.substringAfterLast(",").trim()
                        } else if (line.startsWith("http")) {
                            parsed.add(Channel(pendingName ?: "Kanal ${parsed.size + 1}", line))
                            pendingName = null
                        }
                    }
                    reader.close()
                }
                conn.disconnect()

                // get.php engelliyse / bos donerse Xtream JSON API dene
                if (parsed.isEmpty()) {
                    val apiList = tryXtreamJsonApi(urlStr)
                    if (apiList.isNotEmpty()) {
                        parsed.addAll(apiList)
                    }
                }

                runOnUiThread {
                    channels.clear()
                    channels.addAll(parsed)
                    if (channels.isNotEmpty()) {
                        iptvSetupCard.visibility = View.GONE
                        btnChannels.visibility = View.VISIBLE
                        if (!silent) {
                            Toast.makeText(this, "${channels.size} kanal yüklendi", Toast.LENGTH_SHORT).show()
                            showChannelDialog()
                        }
                    } else if (!silent) {
                        Toast.makeText(this, "Sunucu yanıtı: HTTP $code (Bilgi/liste kontrol et)", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!silent) Toast.makeText(this, "Bağlantı hatası: ${e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showChannelDialog() {
        val listView = ListView(this)
        val names = channels.map { it.name }
        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, names)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Kanallar (${channels.size})")
            .setView(listView)
            .setNeutralButton("Liste Değiştir") { _, _ ->
                iptvSetupCard.visibility = View.VISIBLE
            }
            .setNegativeButton("Kapat", null)
            .create()
        listView.setOnItemClickListener { _, _, pos, _ ->
            dialog.dismiss()
            playChannel(channels[pos])
        }
        dialog.show()
    }

    private fun startVoiceSearch() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Ne açalım patron?")
        }
        try {
            speechLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Sesli arama desteklenmiyor", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleVoiceQuery(query: String) {
        val enc = URLEncoder.encode(query, "UTF-8")
        if (currentMode == "IPTV" && channels.isNotEmpty()) {
            val found = channels.firstOrNull { it.name.contains(query, ignoreCase = true) }
            if (found != null) {
                playChannel(found)
                return
            }
        }
        currentMode = if (currentMode == "MUSIC") "MUSIC" else "YT"
        iptvContainer.visibility = View.GONE
        webView.visibility = View.VISIBLE
        val url = if (currentMode == "MUSIC") {
            "https://music.youtube.com/search?q=$enc"
        } else {
            "https://m.youtube.com/results?search_query=$enc"
        }
        webView.loadUrl(url)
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

    override fun onDestroy() {
        abandonCarAudioFocus()
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (controlBar.visibility == View.VISIBLE) {
            controlBar.visibility = View.GONE
        } else if (currentMode != "IPTV" && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
