package com.emre.ototv

import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class EmreCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        return object : Session() {
            override fun onCreateScreen(intent: Intent): Screen {
                return EmreCarDashboardScreen(carContext)
            }
        }
    }
}

class EmreCarDashboardScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback {

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: EmreCarPresentation? = null
    private var currentSurface: Surface? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var surfaceDpi = 160

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                try {
                    carContext.getCarService(AppManager::class.java)
                        .setSurfaceCallback(this@EmreCarDashboardScreen)
                } catch (_: Exception) {
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                tearDownDisplay()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("TV")
                    .setBackgroundColor(CarColor.createCustom(0xFF7C3AED.toInt(), 0xFF7C3AED.toInt()))
                    .setOnClickListener { openMode("IPTV", "IPTV açılıyor...") }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("YT")
                    .setBackgroundColor(CarColor.createCustom(0xFFDC2626.toInt(), 0xFFDC2626.toInt()))
                    .setOnClickListener { openMode("YT", "YouTube açılıyor...") }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Müzik")
                    .setBackgroundColor(CarColor.createCustom(0xFF059669.toInt(), 0xFF059669.toInt()))
                    .setOnClickListener { openMode("MUSIC", "YouTube Music açılıyor...") }
                    .build()
            )
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .build()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface ?: return
        val w = surfaceContainer.width
        val h = surfaceContainer.height
        val dpi = if (surfaceContainer.dpi > 0) surfaceContainer.dpi else 160
        if (w <= 0 || h <= 0) return

        currentSurface = surface
        surfaceWidth = w
        surfaceHeight = h
        surfaceDpi = dpi

        createOrUpdatePresentation(surface, w, h, dpi)
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        // Tam ekran dashboard olarak çiziliyor
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        // Gerekirse kenar boşlukları buradan güncellenebilir
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        tearDownDisplay()
    }

    override fun onClick(x: Float, y: Float) {
        presentation?.dispatchCarClick(x, y)
    }

    private fun createOrUpdatePresentation(surface: Surface, w: Int, h: Int, dpi: Int) {
        tearDownDisplay()
        try {
            val dm = carContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            virtualDisplay = dm.createVirtualDisplay(
                "EmreOtoTVDashboard",
                w,
                h,
                dpi,
                surface,
                flags
            )
            val display = virtualDisplay?.display ?: return
            presentation = EmreCarPresentation(carContext, display) { mode, label ->
                openMode(mode, label)
            }.also { it.show() }
        } catch (_: Exception) {
        }
    }

    private fun tearDownDisplay() {
        try {
            presentation?.dismiss()
        } catch (_: Exception) {
        }
        presentation = null
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        currentSurface = null
    }

    private fun openMode(mode: String, msg: String) {
        CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
        val intent = Intent(carContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("start_mode", mode)
        }
        try {
            carContext.startActivity(intent)
        } catch (_: Exception) {
        }
    }
}

private class EmreCarPresentation(
    context: Context,
    display: Display,
    private val onTileClick: (mode: String, label: String) -> Unit
) : Presentation(context, display) {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var clockText: TextView
    private lateinit var dateText: TextView
    private lateinit var weatherTempText: TextView
    private lateinit var weatherCityText: TextView
    private lateinit var bgImageView: ImageView

    private val clockRunnable = object : Runnable {
        override fun run() {
            val now = Date()
            val tr = Locale("tr", "TR")
            clockText.text = SimpleDateFormat("HH:mm", tr).format(now)
            dateText.text = SimpleDateFormat("d MMMM, EEEE", tr).format(now)
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF1A0B2E.toInt(), 0xFF0E0818.toInt(), 0xFF1E1138.toInt())
            )
        }

        // 1) Tam ekran özel fotoğraf arka planı (varsa)
        bgImageView = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        loadCustomBackground(bgImageView)
        root.addView(bgImageView)

        // Hafif karartma katmanı (kartların ve simgelerin okunması için)
        root.addView(View(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0x38000000)
        })

        // 2) Üst-sol başlık rozeti
        val topBadge = TextView(context).apply {
            text = "EMRE OTO TV"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = glassCardDrawable(0x661C1033, 0x669333EA.toInt(), 16f)
        }
        root.addView(
            topBadge,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                setMargins(dp(18), dp(16), 0, 0)
            }
        )

        // 3) Sağ sütun: Saat / Tarih + Aksaray Hava Durumu cam kartları
        val rightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }

        val clockCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = glassCardDrawable(0x6614141E, 0x55FFFFFF, 22f)
        }
        clockText = TextView(context).apply {
            text = "--:--"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            typeface = Typeface.DEFAULT_BOLD
        }
        dateText = TextView(context).apply {
            text = ""
            setTextColor(0xFFE5E7EB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        clockCard.addView(clockText)
        clockCard.addView(dateText)

        val weatherCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = glassCardDrawable(0x6614141E, 0x55FFFFFF, 22f)
        }
        val sunIcon = TextView(context).apply {
            text = "☀"
            setTextColor(0xFFFBBF24.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setPadding(0, 0, dp(10), 0)
        }
        val weatherTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        weatherTempText = TextView(context).apply {
            text = "--°"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
        }
        weatherCityText = TextView(context).apply {
            text = "Aksaray"
            setTextColor(0xFFE5E7EB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        weatherTextCol.addView(weatherTempText)
        weatherTextCol.addView(weatherCityText)
        weatherCard.addView(sunIcon)
        weatherCard.addView(weatherTextCol)

        rightCol.addView(
            clockCard,
            LinearLayout.LayoutParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        )
        rightCol.addView(
            weatherCard,
            LinearLayout.LayoutParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        root.addView(
            rightCol,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                setMargins(0, dp(24), dp(20), 0)
            }
        )

        // 4) Alt alan: Hızlı işlem sırası + Renkli kare dock
        val bottomArea = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
        }

        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val quickItems = listOf(
            Triple("📡", 0xFF0284C7.toInt(), "IPTV" to "Canlı Yayın açılıyor..."),
            Triple("🎤", 0xFF16A34A.toInt(), "VOICE" to "Sesli komut açılıyor..."),
            Triple("⚙", 0xFF4B5563.toInt(), "SETTINGS" to "Ayarlar açılıyor...")
        )
        quickItems.forEach { (emoji, color, action) ->
            quickRow.addView(
                makeTile(emoji, null, color, 58, 58, 16f) {
                    onTileClick(action.first, action.second)
                },
                LinearLayout.LayoutParams(dp(58), dp(58)).apply {
                    rightMargin = dp(10)
                }
            )
        }

        val dockRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(8))
        }
        val dockItems = listOf(
            Triple("📺", "Canlı", 0xFFEF4444.toInt() to ("IPTV" to "IPTV Canlı Yayın açılıyor...")),
            Triple("🎬", "Dizi", 0xFF8B5CF6.toInt() to ("VOD" to "Film/Dizi açılıyor...")),
            Triple("▶", "YT", 0xFFDC2626.toInt() to ("YT" to "YouTube açılıyor...")),
            Triple("🎵", "Müzik", 0xFFEA580C.toInt() to ("MUSIC" to "YouTube Music açılıyor...")),
            Triple("📻", "Radyo", 0xFFF59E0B.toInt() to ("RADIO" to "Radyo açılıyor...")),
            Triple("📋", "IPTV", 0xFF0D9488.toInt() to ("IPTV" to "IPTV listesi açılıyor...")),
            Triple("🌐", "Web", 0xFF2563EB.toInt() to ("WEB" to "Tarayıcı açılıyor...")),
            Triple("🏆", "Spor", 0xFF7E22CE.toInt() to ("SPORT" to "Spor kanalları açılıyor..."))
        )
        dockItems.forEach { (emoji, label, meta) ->
            val (color, action) = meta
            dockRow.addView(
                makeTile(emoji, label, color, 66, 66, 18f) {
                    onTileClick(action.first, action.second)
                },
                LinearLayout.LayoutParams(dp(66), dp(66)).apply {
                    rightMargin = dp(10)
                }
            )
        }

        bottomArea.addView(
            quickRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(8)
                bottomMargin = dp(10)
            }
        )
        bottomArea.addView(dockRow)

        root.addView(
            bottomArea,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            ).apply {
                setMargins(dp(14), 0, dp(14), dp(14))
            }
        )

        setContentView(root)
        handler.post(clockRunnable)
        fetchAksarayWeather()
    }

    fun dispatchCarClick(x: Float, y: Float) {
        val decor = window?.decorView ?: return
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + 40L, MotionEvent.ACTION_UP, x, y, 0)
        decor.dispatchTouchEvent(down)
        decor.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    override fun onStop() {
        handler.removeCallbacks(clockRunnable)
        super.onStop()
    }

    private fun makeTile(
        emoji: String,
        label: String?,
        bgColor: Int,
        wDp: Int,
        hDp: Int,
        radiusDp: Float,
        onClick: () -> Unit
    ): View {
        val tile = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(radiusDp.toInt()).toFloat()
                setColor(bgColor)
            }
            setOnClickListener { onClick() }
        }
        val icon = TextView(context).apply {
            text = emoji
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label == null) 22f else 20f)
        }
        tile.addView(icon)
        if (label != null) {
            tile.addView(TextView(context).apply {
                text = label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.DEFAULT_BOLD
            })
        }
        return tile
    }

    private fun glassCardDrawable(fillColor: Int, strokeColor: Int, radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
    }

    private fun loadCustomBackground(iv: ImageView) {
        try {
            val prefs = context.getSharedPreferences("emre_oto_prefs", Context.MODE_PRIVATE)
            val savedPath = prefs.getString("dashboard_bg_path", null)
            val candidates = listOfNotNull(
                savedPath?.let { File(it) },
                File(context.filesDir, "dashboard_bg.jpg")
            )
            val found = candidates.firstOrNull { it.exists() && it.length() > 1000L }
            if (found != null) {
                val bmp: Bitmap? = BitmapFactory.decodeFile(found.absolutePath)
                if (bmp != null) {
                    iv.setImageBitmap(bmp)
                    return
                }
            }
            val uriStr = prefs.getString("dashboard_bg_uri", null)
            if (!uriStr.isNullOrBlank()) {
                context.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.let { iv.setImageBitmap(it) }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun fetchAksarayWeather() {
        thread {
            try {
                // Aksaray merkez koordinatları: 38.3687, 34.0370
                val url = URL("https://api.open-meteo.com/v1/forecast?latitude=38.3687&longitude=34.0370&current=temperature_2m&timezone=Europe%2FIstanbul")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val temp = JSONObject(body).getJSONObject("current").getDouble("temperature_2m")
                val tempInt = Math.round(temp).toInt()
                handler.post {
                    weatherTempText.text = "${tempInt}°"
                    weatherCityText.text = "Aksaray"
                }
            } catch (_: Exception) {
                handler.post {
                    weatherTempText.text = "--°"
                    weatherCityText.text = "Aksaray"
                }
            }
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }
}
