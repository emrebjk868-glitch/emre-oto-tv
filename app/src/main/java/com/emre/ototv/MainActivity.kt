package com.emre.ototv

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

data class AppTheme(val name: String, val bg: Int, val bar: Int, val accent: Int)
data class Channel(val name: String, val url: String, val group: String = "Genel")

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private val themes = listOf(
        AppTheme("Sinema Moru", Color.parseColor("#0C0814"), Color.parseColor("#E61A102B"), Color.parseColor("#A855F7")),
        AppTheme("Kadife Bordo", Color.parseColor("#120609"), Color.parseColor("#E6260D14"), Color.parseColor("#E11D48")),
        AppTheme("Kehribar", Color.parseColor("#120C04"), Color.parseColor("#E6261A0A"), Color.parseColor("#F59E0B")),
        AppTheme("Gece Zümrüdü", Color.parseColor("#05120D"), Color.parseColor("#E60C261D"), Color.parseColor("#10B981"))
    )

    private var themeIndex = 0
    private var zoomCover = true
    private var currentMode = "YT"
    private var uiRetryCount = 0
    private val maxUiRetries = 3
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var iptvContainer: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var iptvSetupCard: LinearLayout
    private lateinit var btnChannels: Button
    private lateinit var tvChannelBadge: TextView
    private lateinit var controlBar: LinearLayout
    private lateinit var btnToggleMenu: Button
    private lateinit var btnFit: Button
    private lateinit var btnTheme: Button
    private lateinit var splashOverlay: LinearLayout

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var pendingChannelIdx = -1

    private val channels = mutableListOf<Channel>()
    private var currentChannelIdx = -1
    private var selectedGroup: String? = null
    private val prefs by lazy { getSharedPreferences("emre_oto_tv", MODE_PRIVATE) }

    private lateinit var audioManager: AudioManager
    private var webFocusRequest: AudioFocusRequest? = null
    private var webPausedByFocus = false
    private var webDuckedByFocus = false

    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (currentMode != "IPTV" || currentChannelIdx !in channels.indices) return
            if (uiRetryCount < maxUiRetries) {
                uiRetryCount++
                val msg = "Yayın koptu, yeniden bağlanılıyor ($uiRetryCount/$maxUiRetries)..."
                tvChannelBadge.text = msg
                tvChannelBadge.visibility = View.VISIBLE
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            } else {
                val msg = "Yayın açılamadı (${error.errorCodeName})"
                tvChannelBadge.text = msg
                tvChannelBadge.visibility = View.VISIBLE
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                uiRetryCount = 0
                if (currentChannelIdx in channels.indices) {
                    val ch = channels[currentChannelIdx]
                    tvChannelBadge.text = "${ch.group} • ${ch.name}"
                    tvChannelBadge.visibility = View.VISIBLE
                }
            }
        }
    }

    private val webFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (currentMode == "IPTV") return@OnAudioFocusChangeListener
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                webPausedByFocus = true
                pauseWebMedia()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                webDuckedByFocus = true
                setWebMediaVolume(0.2f)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (webDuckedByFocus) {
                    webDuckedByFocus = false
                    setWebMediaVolume(1.0f)
                }
                if (webPausedByFocus) {
                    webPausedByFocus = false
                    resumeWebMedia()
                }
            }
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Bildirim izni verildi veya reddedildi; oynatma her durumda calisir */ }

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
        themeIndex = prefs.getInt("theme_idx", 0).coerceIn(0, themes.lastIndex)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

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
            setShowFastForwardButton(false)
            setShowRewindButton(false)
            setShowPreviousButton(false)
            setShowNextButton(false)
            controllerShowTimeoutMs = 3500
            resizeMode = if (zoomCover) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
        iptvContainer.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        iptvSetupCard = buildIptvSetupCard()
        iptvContainer.addView(
            iptvSetupCard,
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
        )

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnChannels = makePillButton("Kategoriler") { showCategoryDialog() }.apply {
            visibility = View.GONE
        }
        tvChannelBadge = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(16, 8, 16, 8)
            visibility = View.GONE
        }
        topBar.addView(btnChannels)
        topBar.addView(tvChannelBadge, LinearLayout.LayoutParams(-2, -2).apply { marginStart = 10 })

        iptvContainer.addView(
            topBar,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                topMargin = 22
                marginStart = 18
            }
        )
        root.addView(iptvContainer, FrameLayout.LayoutParams(-1, -1))

        controlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
            visibility = View.GONE
            elevation = 20f
        }

        val btnYt = makePillButton("YT") { switchMode("YT") }
        val btnMusic = makePillButton("Müzik") { switchMode("MUSIC") }
        val btnIptv = makePillButton("IPTV") { switchMode("IPTV") }
        val btnVoice = makePillButton("🎤") { startVoiceSearch() }
        btnFit = makePillButton(if (zoomCover) "Sığdır" else "Doldur") {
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
            ekraniDoldurEnjekteEt()
            Toast.makeText(this, "Tema: ${themes[themeIndex].name}", Toast.LENGTH_SHORT).show()
        }

        listOf(btnYt, btnMusic, btnIptv, btnVoice, btnFit, btnTheme).forEach { btn ->
            controlBar.addView(
                btn,
                LinearLayout.LayoutParams(-2, -2).apply {
                    marginStart = 5
                    marginEnd = 5
                }
            )
        }

        root.addView(
            controlBar,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = 14
            }
        )

        btnToggleMenu = makePillButton("☰ Menü") {
            controlBar.visibility = if (controlBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }.apply {
            visibility = View.GONE
            elevation = 20f
        }
        root.addView(
            btnToggleMenu,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                bottomMargin = 14
                marginStart = 14
            }
        )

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

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    iptvSetupCard.visibility == View.VISIBLE -> iptvSetupCard.visibility = View.GONE
                    controlBar.visibility == View.VISIBLE -> controlBar.visibility = View.GONE
                    currentMode != "IPTV" && webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        val savedM3u = prefs.getString("m3u_url", null)
        if (!savedM3u.isNullOrBlank()) {
            loadM3uFromUrl(savedM3u, silent = true)
        }

        val startMode = intent?.getStringExtra("start_mode")
        if (startMode != null) {
            switchMode(startMode)
        } else {
            requestWebAudioFocus()
            webView.loadUrl("https://m.youtube.com")
        }

        uiHandler.postDelayed({
            splashOverlay.animate().alpha(0f).setDuration(300).withEndAction {
                splashOverlay.visibility = View.GONE
                btnToggleMenu.visibility = View.VISIBLE
            }.start()
        }, 1200)
    }

    override fun onStart() {
        super.onStart()
        connectMediaController()
    }

    override fun onStop() {
        playerView.player = null
        mediaController?.removeListener(playerListener)
        mediaController = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    private fun connectMediaController() {
        if (controllerFuture != null) return
        val token = SessionToken(this, ComponentName(this, EmrePlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val controller = future.get()
                mediaController = controller
                playerView.player = controller
                controller.addListener(playerListener)

                if (pendingChannelIdx in channels.indices) {
                    val idx = pendingChannelIdx
                    pendingChannelIdx = -1
                    playChannelOnController(controller, idx)
                } else if (currentMode == "IPTV" && controller.currentMediaItem != null) {
                    val meta = controller.mediaMetadata
                    val title = meta.displayTitle?.toString() ?: meta.title?.toString()
                    val group = meta.subtitle?.toString() ?: meta.artist?.toString()
                    if (!title.isNullOrBlank()) {
                        iptvSetupCard.visibility = View.GONE
                        btnChannels.visibility = View.VISIBLE
                        tvChannelBadge.text = if (!group.isNullOrBlank()) "$group • $title" else title
                        tvChannelBadge.visibility = View.VISIBLE
                    }
                }
            } catch (_: Exception) {
                Toast.makeText(this, "Oynatma servisi başlatılamadı", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopIptvPlayback() {
        pendingChannelIdx = -1
        uiRetryCount = 0
        mediaController?.run {
            pause()
            clearMediaItems()
        }
        tvChannelBadge.visibility = View.GONE
    }

    private fun pauseWebMedia() {
        webView.evaluateJavascript(
            "document.querySelectorAll('video,audio').forEach(function(m){m.pause();});",
            null
        )
    }

    private fun resumeWebMedia() {
        webView.evaluateJavascript(
            "document.querySelectorAll('video,audio').forEach(function(m){m.play().catch(function(){});});",
            null
        )
    }

    private fun setWebMediaVolume(vol: Float) {
        webView.evaluateJavascript(
            "document.querySelectorAll('video,audio').forEach(function(m){m.volume=$vol;});",
            null
        )
    }

    private fun requestWebAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(webFocusListener)
                .build()
            webFocusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                webFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonWebAudioFocus() {
        webPausedByFocus = false
        webDuckedByFocus = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            webFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(webFocusListener)
        }
    }

    private fun currentTheme(): AppTheme = themes[themeIndex]

    private fun buildIptvSetupCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(44, 34, 44, 34)
            elevation = 30f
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
            setPadding(20, 10, 20, 10)
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { onClick() }
        }
    }

    private fun applyTheme() {
        val t = currentTheme()
        root.setBackgroundColor(t.bg)
        webView.setBackgroundColor(t.bg)
        iptvContainer.setBackgroundColor(t.bg)
        splashOverlay.setBackgroundColor(t.bg)

        controlBar.background = roundedBg(t.bar, t.accent, 24f, 2)
        iptvSetupCard.background = roundedBg(t.bar, t.accent, 24f, 2)
        btnToggleMenu.background = roundedBg(t.bar, t.accent, 20f, 2)
        btnChannels.background = roundedBg(t.bar, t.accent, 20f, 2)
        tvChannelBadge.background = roundedBg(t.bar, t.accent, 18f, 1)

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

    private fun styleThemedDialog(dialog: AlertDialog, listView: ListView? = null) {
        val t = currentTheme()
        dialog.window?.let { win ->
            win.setBackgroundDrawable(roundedBg(t.bg, t.accent, 24f, 3))
        }
        listView?.apply {
            setBackgroundColor(Color.TRANSPARENT)
            divider = roundedBg(t.accent, Color.TRANSPARENT, 0f, 0).apply { setSize(1, 1) }
            dividerHeight = 1
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(t.accent)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Color.WHITE)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(t.accent)
        }
    }

    private fun makeDialogTitle(titleText: String): TextView {
        val t = currentTheme()
        return TextView(this).apply {
            text = titleText
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(t.accent)
            setPadding(36, 28, 36, 16)
        }
    }

    private fun makeThemedAdapter(items: List<String>): ArrayAdapter<String> {
        val t = currentTheme()
        return object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = 14f
                v.setPadding(32, 22, 32, 22)
                v.setBackgroundColor(if (position % 2 == 0) t.bar else Color.TRANSPARENT)
                return v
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
            pauseWebMedia()
            webView.onPause()
            abandonWebAudioFocus()
            webView.visibility = View.GONE
            iptvContainer.visibility = View.VISIBLE
            connectMediaController()
            if (channels.isEmpty()) {
                iptvSetupCard.visibility = View.VISIBLE
                btnChannels.visibility = View.GONE
                tvChannelBadge.visibility = View.GONE
            } else {
                iptvSetupCard.visibility = View.GONE
                btnChannels.visibility = View.VISIBLE
                val activeItem = mediaController?.currentMediaItem
                if (currentChannelIdx < 0 && activeItem == null) {
                    showCategoryDialog()
                }
            }
        } else {
            stopIptvPlayback()
            iptvContainer.visibility = View.GONE
            webView.visibility = View.VISIBLE
            webView.onResume()
            requestWebAudioFocus()
            val targetUrl = if (mode == "MUSIC") "https://music.youtube.com" else "https://m.youtube.com"
            webView.loadUrl(targetUrl)
        }
    }

    private fun playChannel(index: Int) {
        if (index !in channels.indices) return
        currentMode = "IPTV"
        pauseWebMedia()
        webView.onPause()
        abandonWebAudioFocus()
        webView.visibility = View.GONE
        iptvContainer.visibility = View.VISIBLE

        val controller = mediaController
        if (controller != null) {
            playChannelOnController(controller, index)
        } else {
            pendingChannelIdx = index
            connectMediaController()
        }
    }

    private fun playChannelOnController(controller: MediaController, index: Int) {
        if (index !in channels.indices) return
        uiRetryCount = 0
        currentChannelIdx = index
        val ch = channels[index]
        iptvSetupCard.visibility = View.GONE
        btnChannels.visibility = View.VISIBLE
        tvChannelBadge.text = "${ch.group} • ${ch.name}"
        tvChannelBadge.visibility = View.VISIBLE

        val item = MediaItem.Builder()
            .setMediaId("ch_$index")
            .setUri(Uri.parse(ch.url))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(ch.name)
                    .setDisplayTitle(ch.name)
                    .setArtist(ch.group)
                    .setSubtitle(ch.group)
                    .build()
            )
            .build()

        controller.setMediaItem(item)
        controller.prepare()
        controller.play()
        Toast.makeText(this, ch.name, Toast.LENGTH_SHORT).show()
    }

    private fun showM3uDialog() {
        val input = EditText(this).apply {
            hint = "http://.../playlist.m3u"
            setText(prefs.getString("m3u_url", ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(36, 24, 36, 24)
        }
        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(makeDialogTitle("M3U Liste URL"))
            .setView(input)
            .setPositiveButton("Yükle") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) {
                    prefs.edit().putString("m3u_url", url).apply()
                    loadM3uFromUrl(url, silent = false)
                }
            }
            .setNegativeButton("İptal", null)
            .create()
        styleThemedDialog(dialog)
        dialog.show()
    }

    private fun showXtreamDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 0)
        }
        val etHost = EditText(this).apply { hint = "Sunucu (http://ornek.com:8080)"; setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY) }
        val etUser = EditText(this).apply { hint = "Kullanıcı Adı"; setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY) }
        val etPass = EditText(this).apply { hint = "Şifre"; setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY) }
        layout.addView(etHost)
        layout.addView(etUser)
        layout.addView(etPass)

        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(makeDialogTitle("Xtream Codes Giriş"))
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
            .create()
        styleThemedDialog(dialog)
        dialog.show()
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

    private fun extractGroupTitle(extinfLine: String): String {
        val idx = extinfLine.indexOf("group-title=")
        if (idx < 0) return "Genel"
        val rest = extinfLine.substring(idx + 12).trim()
        if (rest.isEmpty()) return "Genel"
        val quote = rest[0]
        if (quote == '"' || quote == '\'') {
            val end = rest.indexOf(quote, 1)
            if (end > 1) return rest.substring(1, end).trim().ifEmpty { "Genel" }
        }
        return "Genel"
    }

    private fun tryXtreamJsonApi(m3uUrl: String): List<Channel> {
        if (!m3uUrl.contains("/get.php?")) return emptyList()
        return try {
            val uri = Uri.parse(m3uUrl)
            val host = "${uri.scheme}://${uri.authority}"
            val user = uri.getQueryParameter("username") ?: return emptyList()
            val pass = uri.getQueryParameter("password") ?: return emptyList()

            val catMap = mutableMapOf<String, String>()
            try {
                val catConn = openConn("$host/player_api.php?username=${URLEncoder.encode(user, "UTF-8")}&password=${URLEncoder.encode(pass, "UTF-8")}&action=get_live_categories")
                if (catConn.responseCode in 200..299) {
                    val catBody = BufferedReader(InputStreamReader(catConn.inputStream)).use { it.readText() }
                    val catArr = JSONArray(catBody)
                    for (i in 0 until catArr.length()) {
                        val c = catArr.optJSONObject(i) ?: continue
                        val cid = c.optString("category_id", "")
                        val cname = c.optString("category_name", "Genel")
                        if (cid.isNotEmpty()) catMap[cid] = cname
                    }
                }
                catConn.disconnect()
            } catch (_: Exception) {}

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
                val catId = obj.optString("category_id", "")
                val group = catMap[catId] ?: "Genel"
                if (id.isNotEmpty()) {
                    out.add(Channel(name, "$host/live/$user/$pass/$id.m3u8", group))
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
                    var pendingGroup = "Genel"
                    reader.forEachLine { raw ->
                        val line = raw.trim()
                        if (line.startsWith("#EXTINF")) {
                            pendingGroup = extractGroupTitle(line)
                            pendingName = line.substringAfterLast(",").trim()
                        } else if (line.startsWith("http")) {
                            parsed.add(Channel(pendingName ?: "Kanal ${parsed.size + 1}", line, pendingGroup))
                            pendingName = null
                            pendingGroup = "Genel"
                        }
                    }
                    reader.close()
                }
                conn.disconnect()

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
                            val groupCount = channels.map { it.group }.distinct().size
                            Toast.makeText(this, "${channels.size} kanal • $groupCount kategori", Toast.LENGTH_SHORT).show()
                            showCategoryDialog()
                        }
                    } else if (!silent) {
                        Toast.makeText(this, "Sunucu yanıtı: HTTP $code", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!silent) Toast.makeText(this, "Bağlantı hatası: ${e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showCategoryDialog() {
        if (channels.isEmpty()) {
            iptvSetupCard.visibility = View.VISIBLE
            return
        }
        val t = currentTheme()
        val grouped = channels.groupBy { it.group }
            .toList()
            .sortedByDescending { it.second.size }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
        }
        val etSearch = EditText(this).apply {
            hint = "Kategori veya kanal ara..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            background = roundedBg(t.bar, t.accent, 16f, 2)
            setPadding(24, 16, 24, 16)
        }
        val listView = ListView(this)
        container.addView(etSearch, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })
        container.addView(listView, LinearLayout.LayoutParams(-1, 760))

        val labels = mutableListOf<String>()
        val keys = mutableListOf<String>()

        fun rebuild(filter: String) {
            labels.clear()
            keys.clear()
            val q = filter.trim().lowercase()
            if (q.isEmpty()) {
                labels.add("Tümü (${channels.size})")
                keys.add("__ALL__")
                grouped.forEach { (g, list) ->
                    labels.add("$g (${list.size})")
                    keys.add(g)
                }
            } else {
                channels.forEachIndexed { idx, ch ->
                    if (ch.name.lowercase().contains(q) || ch.group.lowercase().contains(q)) {
                        labels.add("${ch.name}  [${ch.group}]")
                        keys.add("CH:$idx")
                    }
                }
            }
            listView.adapter = makeThemedAdapter(labels)
        }

        rebuild("")
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                rebuild(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(makeDialogTitle("Kategoriler (${grouped.size})"))
            .setView(container)
            .setNeutralButton("Liste Değiştir") { _, _ ->
                iptvSetupCard.visibility = View.VISIBLE
            }
            .setNegativeButton("Kapat", null)
            .create()

        listView.setOnItemClickListener { _, _, pos, _ ->
            val key = keys[pos]
            dialog.dismiss()
            if (key.startsWith("CH:")) {
                playChannel(key.removePrefix("CH:").toInt())
            } else {
                selectedGroup = if (key == "__ALL__") null else key
                showChannelsInGroup(selectedGroup)
            }
        }
        styleThemedDialog(dialog, listView)
        dialog.show()
    }

    private fun showChannelsInGroup(group: String?) {
        val indexed = channels.mapIndexed { idx, ch -> idx to ch }
            .filter { (_, ch) -> group == null || ch.group == group }

        val title = group?.let { "$it (${indexed.size})" } ?: "Tüm Kanallar (${indexed.size})"
        val listView = ListView(this)
        val names = indexed.map { (_, ch) -> ch.name }
        listView.adapter = makeThemedAdapter(names)

        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(makeDialogTitle(title))
            .setView(listView)
            .setNeutralButton("Kategoriler") { _, _ -> showCategoryDialog() }
            .setNegativeButton("Kapat", null)
            .create()

        listView.setOnItemClickListener { _, _, pos, _ ->
            dialog.dismiss()
            playChannel(indexed[pos].first)
        }
        styleThemedDialog(dialog, listView)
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
            val idx = channels.indexOfFirst { it.name.contains(query, ignoreCase = true) }
            if (idx >= 0) {
                playChannel(idx)
                return
            }
        }
        stopIptvPlayback()
        iptvContainer.visibility = View.GONE
        webView.visibility = View.VISIBLE
        webView.onResume()
        requestWebAudioFocus()
        currentMode = if (currentMode == "MUSIC") "MUSIC" else "YT"
        val url = if (currentMode == "MUSIC") {
            "https://music.youtube.com/search?q=$enc"
        } else {
            "https://m.youtube.com/results?search_query=$enc"
        }
        webView.loadUrl(url)
    }

    private fun ekraniDoldurEnjekteEt() {
        val fitMode = if (zoomCover) "cover" else "contain"
        val bgHex = String.format("#%06X", 0xFFFFFF and currentTheme().bg)
        val js = """
            (function() {
                var style = document.getElementById('emre-oto-style');
                if (!style) {
                    style = document.createElement('style');
                    style.id = 'emre-oto-style';
                    document.head.appendChild(style);
                }
                style.innerHTML = 'video, .html5-main-video { object-fit: $fitMode !important; width: 100vw !important; height: 100vh !important; max-width: 100vw !important; max-height: 100vh !important; } html, body { background: $bgHex !important; margin: 0 !important; padding: 0 !important; overflow-x: hidden !important; }';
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("start_mode")?.let { switchMode(it) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) tamEkranModu()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        abandonWebAudioFocus()
        super.onDestroy()
    }
}
