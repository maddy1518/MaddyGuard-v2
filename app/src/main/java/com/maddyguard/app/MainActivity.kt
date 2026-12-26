package com.maddyguard.app

import android.Manifest
import android.app.AppOpsManager
import android.app.Dialog
import android.app.admin.DevicePolicyManager
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ==================== 7-DAY ROYAL BLUE ACTIVITY BAR CHART ====================
class WeeklyChartView(context: Context) : View(context) {
    private var data: List<Pair<String, Int>> = emptyList()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bgBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EEF2FF")
        style = Paint.Style.FILL
    }
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1D4ED8")
        textSize = 26f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = 24f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun setData(points: List<Pair<String, Int>>) {
        data = points
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (data.isEmpty()) return
        val w = width.toFloat()
        val h = height.toFloat()
        val topPad = 36f
        val botPad = 42f
        val chartH = (h - topPad - botPad).coerceAtLeast(20f)
        val colW = w / data.size
        val barW = (colW * 0.44f).coerceIn(18f, 44f)
        val maxVal = (data.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)

        data.forEachIndexed { idx, (lbl, count) ->
            val cx = colW * idx + colW / 2f
            val left = cx - barW / 2f
            val right = cx + barW / 2f
            val bottom = h - botPad

            // Track
            canvas.drawRoundRect(RectF(left, topPad, right, bottom), 12f, 12f, bgBarPaint)

            // Filled bar
            val bh = if (count > 0) (chartH * (count.toFloat() / maxVal)).coerceAtLeast(14f) else 6f
            val top = bottom - bh
            val isToday = idx == data.lastIndex
            barPaint.color = Color.parseColor(if (isToday) "#1D4ED8" else "#60A5FA")
            canvas.drawRoundRect(RectF(left, top, right, bottom), 12f, 12f, barPaint)

            if (count > 0) {
                canvas.drawText(count.toString(), cx, top - 10f, valPaint)
            }
            lblPaint.color = Color.parseColor(if (isToday) "#0F172A" else "#64748B")
            lblPaint.typeface = if (isToday) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            canvas.drawText(lbl, cx, h - 10f, lblPaint)
        }
    }
}

// ==================== MAIN ACTIVITY (VARIANT 3: ROYAL TRUST BLUE & CRISP WHITE) ====================
class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val uiScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var localTts: TextToSpeech? = null
    private var localTtsReady = false

    private var activeTab = "home"
    private var pinUnlocked = false

    private lateinit var homeView: ScrollView
    private lateinit var listView: LinearLayout
    private lateinit var settingsView: ScrollView
    private lateinit var pinOverlay: LinearLayout
    private val navTabs = HashMap<String, LinearLayout>()

    // Home UI refs
    private lateinit var txtGuardState: TextView
    private lateinit var switchGuard: Switch
    private lateinit var txtVoicePill: TextView
    private lateinit var txtStatUnlocks: TextView
    private lateinit var txtStatActive: TextView
    private lateinit var txtStatAlerts: TextView
    private lateinit var permBanner: LinearLayout
    private lateinit var weeklyChart: WeeklyChartView
    private lateinit var topAppsStrip: LinearLayout
    private lateinit var recentContainer: LinearLayout

    // Timeline / Alerts UI refs
    private lateinit var txtPageTitle: TextView
    private lateinit var txtPageSub: TextView
    private lateinit var btnClearPage: TextView
    private lateinit var recycler: RecyclerView
    private lateinit var sessionAdapter: SessionAdapter

    // Settings UI refs
    private lateinit var settingsContainer: LinearLayout

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshAllData()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        localTts = TextToSpeech(this, this)
        setContentView(buildRootLayout())

        val filter = IntentFilter(GuardService.BROADCAST_SESSION_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(updateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(updateReceiver, filter)
        }

        pinOverlay.visibility = if (GuardPrefs.getAppPin(this).isNotEmpty() && !pinUnlocked) View.VISIBLE else View.GONE
        switchTab("home")
        refreshAllData()
    }

    override fun onResume() {
        super.onResume()
        refreshAllData()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
        try { unregisterReceiver(updateReceiver) } catch (_: Exception) {}
        try { localTts?.stop(); localTts?.shutdown() } catch (_: Exception) {}
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            localTtsReady = true
            localTts?.setSpeechRate(0.96f)
            localTts?.setPitch(1.06f)
        }
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun rounded(fill: String, stroke: String? = null, r: Int = 16, strokeDp: Float = 1f): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fill))
            cornerRadius = dp(r).toFloat()
            if (stroke != null) setStroke((strokeDp * resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.parseColor(stroke))
        }
    }

    private fun blueHeroBg(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.parseColor("#1D4ED8"), Color.parseColor("#2563EB"))
    )

    private fun ripple(bg: GradientDrawable, color: String = "#22000000"): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(Color.parseColor(color)), bg, null)

    private fun speakLocalTest(text: String, locale: Locale) {
        if (!localTtsReady) {
            Toast.makeText(this, "Voice engine starting, try again in 1 sec", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            localTts?.language = locale
            val voices = localTts?.voices
            if (voices != null) {
                val matching = voices.filter { it.locale.language.equals(locale.language, ignoreCase = true) }
                if (matching.isNotEmpty()) {
                    val fem = matching.firstOrNull { v ->
                        val n = v.name.lowercase(Locale.US)
                        n.contains("female") || n.contains("-f-") || n.contains("guj") || n.endsWith("-a") || n.endsWith("-c")
                    }
                    localTts?.voice = fem ?: matching.first()
                }
            }
            localTts?.setPitch(1.08f)
            localTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "local_test")
            Toast.makeText(this, "🔊 $text", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Install Gujarati voice in Phone TTS Settings", Toast.LENGTH_LONG).show()
        }
    }

    private fun buildRootLayout(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F3F6FA")) }
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val content = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        homeView = buildHomeScreen()
        listView = buildListScreen()
        settingsView = buildSettingsScreen()

        content.addView(homeView)
        content.addView(listView)
        content.addView(settingsView)

        shell.addView(content)
        shell.addView(buildBottomNav())
        root.addView(shell)

        pinOverlay = buildPinOverlay()
        root.addView(pinOverlay)
        return root
    }

    private fun buildHomeScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(24))
        }

        // ---- ROYAL TRUST BLUE HERO ----
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = blueHeroBg()
            setPadding(dp(18), dp(18), dp(18), dp(54))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        topRow.addView(TextView(this).apply {
            text = "🛡️"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setPadding(0, 0, dp(8), 0)
        })
        topRow.addView(TextView(this).apply {
            text = "Maddy Guard"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(TextView(this).apply {
            text = "🔒"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            background = ripple(rounded("#24FFFFFF", "#44FFFFFF", 18), "#44FFFFFF")
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { showSetPinDialog() }
        })
        hero.addView(topRow)

        val guardRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        txtGuardState = TextView(this).apply {
            text = "Guard Active"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        switchGuard = Switch(this).apply {
            scaleX = 1.25f
            scaleY = 1.25f
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            trackTintList = ColorStateList.valueOf(Color.parseColor("#66FFFFFF"))
            setOnCheckedChangeListener { _, checked -> onGuardToggled(checked) }
        }
        guardRow.addView(txtGuardState)
        guardRow.addView(switchGuard)
        hero.addView(guardRow)

        txtVoicePill = TextView(this).apply {
            text = "🎙️  Smart Voice & Battery Guard ON"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = ripple(rounded("#26FFFFFF", "#45FFFFFF", 20), "#44FFFFFF")
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
            setOnClickListener {
                speakLocalTest(GuardPrefs.getVoiceMessage(this@MainActivity), Locale("en", "IN"))
            }
        }
        hero.addView(txtVoicePill)
        col.addView(hero)

        // ---- OVERLAPPING 3 WHITE STAT CARDS ----
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), 0, dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = -dp(36)
            }
        }
        fun makeStatCard(icon: String, label: String, valColor: String, me: Int): Pair<LinearLayout, TextView> {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = rounded("#FFFFFF", "#E2E8F0", 18, 1f)
                elevation = dp(4).toFloat()
                setPadding(dp(10), dp(14), dp(10), dp(14))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(me) }
            }
            card.addView(TextView(this).apply { text = icon; setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f) })
            val tv = TextView(this).apply {
                text = "0"
                setTextColor(Color.parseColor(valColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                setPadding(0, dp(4), 0, dp(2))
            }
            card.addView(tv)
            card.addView(TextView(this).apply {
                text = label
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
            return card to tv
        }
        val (c1, v1) = makeStatCard("🔓", "Unlocks", "#0F172A", 8)
        val (c2, v2) = makeStatCard("⏱️", "Active", "#0F172A", 8)
        val (c3, v3) = makeStatCard("🔔", "Alerts", "#DC2626", 0)
        txtStatUnlocks = v1; txtStatActive = v2; txtStatAlerts = v3
        c1.setOnClickListener { switchTab("timeline") }
        c2.setOnClickListener { switchTab("timeline") }
        c3.setOnClickListener { switchTab("alerts") }
        statsRow.addView(c1); statsRow.addView(c2); statsRow.addView(c3)
        col.addView(statsRow)

        // ---- SETUP PERMISSION BANNER ----
        permBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded("#EFF6FF", "#BFDBFE", 14, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(14), dp(14), dp(14), 0)
            }
            setOnClickListener { switchTab("settings") }
        }
        permBanner.addView(TextView(this).apply {
            text = "⚙️  Finish quick permissions in Settings so photos & app logs work automatically →"
            setTextColor(Color.parseColor("#1E40AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        })
        col.addView(permBanner)

        // ---- 7-DAY ACTIVITY GRAPH CARD ----
        val chartCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded("#FFFFFF", "#E2E8F0", 18, 1f)
            elevation = dp(2).toFloat()
            setPadding(dp(14), dp(14), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(14), dp(14), dp(14), 0)
            }
        }
        chartCard.addView(TextView(this).apply {
            text = "7-Day Unlock Activity"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        })
        weeklyChart = WeeklyChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(125)).apply {
                topMargin = dp(8)
            }
        }
        chartCard.addView(weeklyChart)

        topAppsStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        chartCard.addView(topAppsStrip)
        col.addView(chartCard)

        // ---- RECENT UNLOCK SESSIONS ----
        val secHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(10))
        }
        secHdr.addView(TextView(this).apply {
            text = "Recent Unlock Sessions"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        secHdr.addView(TextView(this).apply {
            text = "See all"
            setTextColor(Color.parseColor("#2563EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { switchTab("timeline") }
        })
        col.addView(secHdr)

        recentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
        }
        col.addView(recentContainer)

        scroll.addView(col)
        return scroll
    }

    private fun buildListScreen(): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = blueHeroBg()
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val tCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        txtPageTitle = TextView(this).apply {
            text = "Unlock Timeline"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        }
        txtPageSub = TextView(this).apply {
            text = "Saved in Pictures/Maddy Guard"
            setTextColor(Color.parseColor("#DBEAFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        tCol.addView(txtPageTitle); tCol.addView(txtPageSub)
        btnClearPage = TextView(this).apply {
            text = "Clear"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = ripple(rounded("#26FFFFFF", "#45FFFFFF", 10), "#44FFFFFF")
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { confirmClearHistory(activeTab == "alerts") }
        }
        hdr.addView(tCol); hdr.addView(btnClearPage)
        col.addView(hdr)

        recycler = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(16))
            clipToPadding = false
        }
        sessionAdapter = SessionAdapter(onClick = { s -> showSessionDetailDialog(s) }, scope = uiScope)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = sessionAdapter
        col.addView(recycler)
        return col
    }

    private fun buildSettingsScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = blueHeroBg()
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        hdr.addView(TextView(this).apply {
            text = "Settings & Pro Alerts"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        })
        hdr.addView(TextView(this).apply {
            text = "Gujarati female voice, battery alarm, private vault & permissions"
            setTextColor(Color.parseColor("#DBEAFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        outer.addView(hdr)
        settingsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(28))
        }
        outer.addView(settingsContainer)
        scroll.addView(outer)
        return scroll
    }

    private fun buildBottomNav(): LinearLayout {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            elevation = dp(10).toFloat()
            setPadding(dp(4), dp(8), dp(4), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        listOf(
            Triple("home", "🏠", "Home"),
            Triple("timeline", "🕒", "Timeline"),
            Triple("alerts", "🔔", "Alerts"),
            Triple("settings", "⚙️", "Settings")
        ).forEach { (key, icon, title) ->
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(4), dp(4), dp(4))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                isClickable = true
                setOnClickListener { switchTab(key) }
            }
            tab.addView(TextView(this).apply { text = icon; setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f) })
            tab.addView(TextView(this).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(2), 0, 0)
            })
            navTabs[key] = tab
            nav.addView(tab)
        }
        return nav
    }

    private fun buildPinOverlay(): LinearLayout {
        val ov = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = blueHeroBg()
            setPadding(dp(28), dp(28), dp(28), dp(28))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isClickable = true
        }
        ov.addView(TextView(this).apply { text = "🛡️"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f) })
        ov.addView(TextView(this).apply {
            text = "Maddy Guard Locked"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
        })
        ov.addView(TextView(this).apply {
            text = "Enter your 4-digit PIN"
            setTextColor(Color.parseColor("#DBEAFE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(18))
        })
        val input = EditText(this).apply {
            hint = "PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            background = rounded("#FFFFFF", null, 14)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        ov.addView(input)
        ov.addView(TextView(this).apply {
            text = "Unlock App"
            setTextColor(Color.parseColor("#1D4ED8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = ripple(rounded("#FFFFFF", null, 14))
            setPadding(dp(24), dp(12), dp(24), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) }
            setOnClickListener {
                if (input.text.toString() == GuardPrefs.getAppPin(this@MainActivity)) {
                    pinUnlocked = true; input.setText(""); ov.visibility = View.GONE
                } else {
                    input.setText(""); Toast.makeText(this@MainActivity, "Wrong PIN!", Toast.LENGTH_SHORT).show()
                }
            }
        })
        return ov
    }

    private fun switchTab(tab: String) {
        activeTab = tab
        homeView.visibility = if (tab == "home") View.VISIBLE else View.GONE
        listView.visibility = if (tab == "timeline" || tab == "alerts") View.VISIBLE else View.GONE
        settingsView.visibility = if (tab == "settings") View.VISIBLE else View.GONE
        navTabs.forEach { (k, view) ->
            val lbl = view.getChildAt(1) as TextView
            if (k == tab) {
                lbl.setTextColor(Color.parseColor("#2563EB"))
                view.background = rounded("#EFF6FF", null, 12)
            } else {
                lbl.setTextColor(Color.parseColor("#64748B"))
                view.background = null
            }
        }
        refreshAllData()
    }

    private fun refreshAllData() {
        val enabled = GuardPrefs.isGuardEnabled(this)
        switchGuard.setOnCheckedChangeListener(null)
        switchGuard.isChecked = enabled
        switchGuard.setOnCheckedChangeListener { _, c -> onGuardToggled(c) }
        txtGuardState.text = if (enabled) "Guard Active" else "Guard Paused"

        val batTarget = GuardPrefs.getBatteryTargetPct(this)
        txtVoicePill.text = if (GuardPrefs.isBatteryFullEnabled(this))
            "🎙️  Voice ON  •  🔋 Battery Alarm $batTarget%"
        else "🎙️  Voice: ${GuardPrefs.getVoiceMessage(this)}"

        val all = SessionStore.loadAll(this)
        val todayStart = SessionStore.startOfTodayMs()
        val todaySessions = all.filter { it.unlockTime >= todayStart }
        txtStatUnlocks.text = todaySessions.count { !it.isWrongPin }.toString()
        txtStatActive.text = formatDurationShort(todaySessions.sumOf { it.durationMs })
        txtStatAlerts.text = all.count { it.isWrongPin }.toString()

        permBanner.visibility = if (!hasCameraPerm() || !hasUsageAccess()) View.VISIBLE else View.GONE

        weeklyChart.setData(SessionStore.getLast7DaysCounts(all))
        renderTopApps(SessionStore.getTopAppsLast7Days(all))
        renderRecentCards(all.take(4))

        when (activeTab) {
            "timeline" -> {
                txtPageTitle.text = "Unlock Timeline"
                txtPageSub.text = "${all.size} sessions • " + if (GuardPrefs.isPrivateVault(this)) "Private Vault 🔒" else "Pictures/Maddy Guard"
                sessionAdapter.submit(all)
            }
            "alerts" -> {
                val alerts = all.filter { it.isWrongPin }
                txtPageTitle.text = "Wrong PIN Alerts"
                txtPageSub.text = "${alerts.size} failed attempt(s)"
                sessionAdapter.submit(alerts)
            }
            "settings" -> renderSettingsCards()
        }
    }

    private fun renderTopApps(top: List<Pair<String, Long>>) {
        topAppsStrip.removeAllViews()
        if (top.isEmpty()) return
        top.take(3).forEach { (name, ms) ->
            topAppsStrip.addView(TextView(this).apply {
                text = "${name.take(10)} ${formatDurationShort(ms)}"
                setTextColor(Color.parseColor("#1D4ED8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                background = rounded("#EFF6FF", "#DBEAFE", 8)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                }
            })
        }
    }

    private fun renderRecentCards(items: List<UnlockSession>) {
        recentContainer.removeAllViews()
        if (items.isEmpty()) {
            recentContainer.addView(TextView(this).apply {
                text = "Turn ON Guard Active above, lock your phone, and unlock it to see your first CCTV-stamped photo & app usage log!"
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                background = rounded("#FFFFFF", "#E2E8F0", 16, 1f)
                setPadding(dp(18), dp(22), dp(18), dp(22))
            })
            return
        }
        items.forEach { s -> recentContainer.addView(buildSessionCardView(s)) }
    }

    private fun buildSessionCardView(s: UnlockSession): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(rounded("#FFFFFF", if (s.isWrongPin) "#FECACA" else "#E2E8F0", 16, 1f))
            elevation = dp(2).toFloat()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
            setOnClickListener { showSessionDetailDialog(s) }
        }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(if (s.isWrongPin) "#FEE2E2" else "#EFF6FF", null, 12)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginEnd = dp(12) }
        }
        loadPhotoThumb(thumb, s.photoUri)
        card.addView(thumb)

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val topLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val timeFmt = SimpleDateFormat("hh:mm a", Locale.US).format(Date(s.unlockTime))
        val durTxt = if (s.isWrongPin) "Failed Attempt" else if (s.durationMs > 0) formatDurationShort(s.durationMs) else "Active now"
        topLine.addView(TextView(this).apply {
            text = "$timeFmt  •  $durTxt"
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (s.isWrongPin) {
            topLine.addView(TextView(this).apply {
                text = "WRONG PIN"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                typeface = Typeface.DEFAULT_BOLD
                background = rounded("#EF4444", null, 8)
                setPadding(dp(7), dp(3), dp(7), dp(3))
            })
        } else {
            topLine.addView(TextView(this).apply { text = "●"; setTextColor(Color.parseColor("#10B981")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) })
        }
        info.addView(topLine)

        val pillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        }
        if (s.isWrongPin) {
            pillsRow.addView(TextView(this).apply {
                text = "Unauthorized attempt • Tap for Proof Card"
                setTextColor(Color.parseColor("#B91C1C"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
        } else if (s.apps.isEmpty()) {
            pillsRow.addView(TextView(this).apply {
                text = if (s.lockTime == 0L) "Session active — logs apps when locked" else "Home screen / Quick check"
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
        } else {
            val cols = listOf("#DCFCE7" to "#166534", "#EFF6FF" to "#1D4ED8", "#FEF3C7" to "#92400E")
            s.apps.take(3).forEachIndexed { idx, app ->
                val (bg, tx) = cols[idx % cols.size]
                pillsRow.addView(TextView(this).apply {
                    text = "${app.appName.take(10)} ${formatDurationShort(app.durationMs)}"
                    setTextColor(Color.parseColor(tx))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    background = rounded(bg, null, 8)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(5) }
                })
            }
        }
        info.addView(pillsRow)
        card.addView(info)
        return card
    }

    // ==================== SETTINGS SCREEN (ALL v2.0 PRO CONTROLS) ====================
    private fun renderSettingsCards() {
        settingsContainer.removeAllViews()

        fun sec(t: String) {
            settingsContainer.addView(TextView(this).apply {
                text = t
                setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(12), 0, dp(6))
            })
        }

        fun row(title: String, sub: String, right: String, rightCol: String, click: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ripple(rounded("#FFFFFF", "#E2E8F0", 14, 1f))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }
                setOnClickListener { click() }
            }
            val l = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            l.addView(TextView(this).apply {
                text = title; setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f); typeface = Typeface.DEFAULT_BOLD
            })
            l.addView(TextView(this).apply {
                text = sub; setTextColor(Color.parseColor("#64748B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f); setPadding(0, dp(2), 0, 0)
            })
            r.addView(l)
            r.addView(TextView(this).apply {
                text = right; setTextColor(Color.parseColor(rightCol))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), 0, 0, 0)
            })
            settingsContainer.addView(r)
        }

        sec("🔋 FULL BATTERY ALARM (GUJARATI FEMALE VOICE)")
        val batOn = GuardPrefs.isBatteryFullEnabled(this)
        row("Battery Full Charge Alarm", "Alert when phone reaches target %", if (batOn) "ON" else "OFF", if (batOn) "#10B981" else "#94A3B8") {
            GuardPrefs.setBatteryFullEnabled(this, !batOn); refreshAllData()
        }
        row("Charge Alarm Level", "Ring & speak when battery reaches", "${GuardPrefs.getBatteryTargetPct(this)}%", "#2563EB") { showBatteryTargetDialog() }
        val mode = GuardPrefs.getBatteryAlertMode(this)
        val modeLbl = when (mode) { "voice" -> "Voice Only"; "alarm" -> "Alarm Only"; else -> "Voice + Alarm" }
        row("Battery Alert Style", "Choose Gujarati voice, alarm bell, or both", modeLbl, "#2563EB") { showBatteryModeDialog() }
        row("Test Battery Gujarati Voice", "\"${GuardPrefs.getBatteryFullText(this)}\"", "▶ Test", "#10B981") {
            speakLocalTest(GuardPrefs.getBatteryFullText(this), Locale("gu", "IN"))
        }

        sec("🚨 WRONG PASSWORD ALERT (GUJARATI FEMALE VOICE)")
        row("Wrong PIN Trigger Count", "Speak Gujarati warning & alarm after", "${GuardPrefs.getWrongPinLimit(this)} Wrong", "#DC2626") { showWrongPinLimitDialog() }
        val siren = GuardPrefs.isWrongPinSirenEnabled(this)
        row("Wrong PIN Siren Alarm", "Loud alarm after warning until unlocked", if (siren) "ON" else "OFF", if (siren) "#10B981" else "#94A3B8") {
            GuardPrefs.setWrongPinSirenEnabled(this, !siren); refreshAllData()
        }
        row("Test Wrong PIN Gujarati Voice", "\"${GuardPrefs.getWrongPinText(this)}\"", "▶ Test", "#DC2626") {
            speakLocalTest(GuardPrefs.getWrongPinText(this), Locale("gu", "IN"))
        }

        sec("🎙️ UNLOCK GREETING")
        val vOn = GuardPrefs.isVoiceEnabled(this)
        row("Welcome Voice on Unlock", "Speaks greeting when phone unlocks", if (vOn) "ON" else "OFF", if (vOn) "#10B981" else "#94A3B8") {
            GuardPrefs.setVoiceEnabled(this, !vOn); refreshAllData()
        }
        val smart = GuardPrefs.isSmartTimeGreeting(this)
        row("Smart Morning/Afternoon/Evening", if (smart) "Auto-greets Kaushik Sanghani by time" else "Fixed: ${GuardPrefs.getVoiceMessage(this)}", if (smart) "Smart" else "Fixed", "#2563EB") {
            GuardPrefs.setSmartTimeGreeting(this, !smart); refreshAllData()
        }
        val lowBat = GuardPrefs.isLowBatteryVoice(this)
        row("Low Battery Reminder (≤20%)", "Reminds to charge when battery is low", if (lowBat) "ON" else "OFF", if (lowBat) "#10B981" else "#94A3B8") {
            GuardPrefs.setLowBatteryVoice(this, !lowBat); refreshAllData()
        }
        val sil = GuardPrefs.isRespectSilent(this)
        row("Stay Quiet on Silent Mode", "Skip normal greeting when phone is silent", if (sil) "ON" else "OFF", if (sil) "#10B981" else "#94A3B8") {
            GuardPrefs.setRespectSilent(this, !sil); refreshAllData()
        }
        row("Phone Voice Engine (Gujarati)", "If Gujarati voice doesn't play, open TTS Settings", "Open →", "#2563EB") {
            try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }

        sec("🔐 PRIVACY, CCTV STAMP & STORAGE")
        val priv = GuardPrefs.isPrivateVault(this)
        row("Private Vault (Hide from Gallery)", if (priv) "Hidden inside Maddy Guard only" else "Visible in Pictures/Maddy Guard", if (priv) "PRIVATE" else "GALLERY", if (priv) "#10B981" else "#2563EB") {
            GuardPrefs.setPrivateVault(this, !priv); refreshAllData()
        }
        val stamp = GuardPrefs.isCctvStampEnabled(this)
        row("CCTV Date/Time/Battery Stamp", "Adds proof strip at bottom of every photo", if (stamp) "ON" else "OFF", if (stamp) "#10B981" else "#94A3B8") {
            GuardPrefs.setCctvStampEnabled(this, !stamp); refreshAllData()
        }
        val hasPin = GuardPrefs.getAppPin(this).isNotEmpty()
        row("4-Digit App PIN Lock", if (hasPin) "PIN protects your photos & logs" else "Lock Maddy Guard with PIN", if (hasPin) "Change" else "Set PIN", "#2563EB") {
            showSetPinDialog()
        }
        val days = GuardPrefs.getAutoCleanDays(this)
        row("Auto-Clean Old Normal Photos", "Wrong PIN alerts stay safe forever", if (days == 0) "Off" else "$days Days", "#2563EB") {
            showAutoCleanDialog()
        }

        sec("⚙️ PERMISSIONS (ONE-TIME SETUP)")
        row("1. Camera Permission", "Captures front selfie on unlock", if (hasCameraPerm()) "✅ Ready" else "Allow →", if (hasCameraPerm()) "#10B981" else "#DC2626") { requestRuntimePermissions() }
        row("2. App Usage Access", "Logs apps used per unlock session", if (hasUsageAccess()) "✅ Ready" else "Enable →", if (hasUsageAccess()) "#10B981" else "#DC2626") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        row("3. Wrong PIN Admin", "Required for 2-wrong-PIN Gujarati alert", if (isDeviceAdminActive()) "✅ Ready" else "Enable →", if (isDeviceAdminActive()) "#10B981" else "#DC2626") { requestDeviceAdmin() }
        row("4. Battery Unrestricted", "Keeps Guard & Battery Alarm running 24/7", if (isBatteryIgnoring()) "✅ Ready" else "Open →", if (isBatteryIgnoring()) "#10B981" else "#2563EB") {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    // ==================== TOGGLE & PERMISSIONS ====================
    private fun onGuardToggled(enabled: Boolean) {
        if (enabled) {
            if (!hasCameraPerm()) {
                requestRuntimePermissions()
                switchGuard.isChecked = false
                return
            }
            GuardPrefs.setGuardEnabled(this, true)
            try { ContextCompat.startForegroundService(this, Intent(this, GuardService::class.java)) } catch (_: Exception) {}
            Toast.makeText(this, "Maddy Guard Active 🛡️", Toast.LENGTH_SHORT).show()
        } else {
            GuardPrefs.setGuardEnabled(this, false)
            stopService(Intent(this, GuardService::class.java))
            Toast.makeText(this, "Maddy Guard Paused", Toast.LENGTH_SHORT).show()
        }
        refreshAllData()
    }

    private fun hasCameraPerm(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hasUsageAccess(): Boolean {
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) { false }
    }

    private fun isDeviceAdminActive(): Boolean {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.isAdminActive(ComponentName(this, GuardAdminReceiver::class.java))
    }

    private fun isBatteryIgnoring(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestRuntimePermissions() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
            perms.add(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 2001)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2001 && hasCameraPerm()) onGuardToggled(true)
    }

    private fun requestDeviceAdmin() {
        val comp = ComponentName(this, GuardAdminReceiver::class.java)
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp)
            putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Allows Maddy Guard to detect wrong PIN attempts and play your Gujarati warning.")
        }
        startActivity(intent)
    }

    // ==================== DIALOGS ====================
    private fun showBatteryTargetDialog() {
        val labels = arrayOf("85% (Best Battery Life)", "90%", "95%", "100% (Full Charge)")
        val vals = intArrayOf(85, 90, 95, 100)
        AlertDialog.Builder(this).setTitle("Battery Charge Alarm Level").setItems(labels) { _, i ->
            GuardPrefs.setBatteryTargetPct(this, vals[i]); refreshAllData()
        }.show()
    }

    private fun showBatteryModeDialog() {
        val labels = arrayOf("Gujarati Voice + Alarm Bell", "Gujarati Voice Only", "Alarm Bell Only")
        val vals = arrayOf("both", "voice", "alarm")
        AlertDialog.Builder(this).setTitle("Battery Alert Style").setItems(labels) { _, i ->
            GuardPrefs.setBatteryAlertMode(this, vals[i]); refreshAllData()
        }.show()
    }

    private fun showWrongPinLimitDialog() {
        val labels = arrayOf("After 2 Wrong Passwords", "After 3 Wrong Passwords")
        val vals = intArrayOf(2, 3)
        AlertDialog.Builder(this).setTitle("Wrong Password Warning Trigger").setItems(labels) { _, i ->
            GuardPrefs.setWrongPinLimit(this, vals[i]); refreshAllData()
        }.show()
    }

    private fun showSetPinDialog() {
        val edit = EditText(this).apply {
            hint = "4-digit PIN (blank to remove)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("Maddy Guard App PIN")
            .setView(edit)
            .setPositiveButton("Save") { _, _ ->
                val p = edit.text.toString().trim()
                when {
                    p.isEmpty() -> { GuardPrefs.setAppPin(this, ""); Toast.makeText(this, "PIN removed", Toast.LENGTH_SHORT).show() }
                    p.length == 4 -> { GuardPrefs.setAppPin(this, p); pinUnlocked = true; Toast.makeText(this, "PIN saved 🔒", Toast.LENGTH_SHORT).show() }
                    else -> Toast.makeText(this, "Enter exactly 4 digits", Toast.LENGTH_SHORT).show()
                }
                refreshAllData()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAutoCleanDialog() {
        val labels = arrayOf("Keep Forever (Off)", "After 7 Days", "After 15 Days", "After 30 Days")
        val vals = intArrayOf(0, 7, 15, 30)
        AlertDialog.Builder(this).setTitle("Auto-Clean Old Normal Photos").setItems(labels) { _, i ->
            GuardPrefs.setAutoCleanDays(this, vals[i]); SessionStore.runAutoClean(this); refreshAllData()
        }.show()
    }

    private fun confirmClearHistory(alertsOnly: Boolean) {
        AlertDialog.Builder(this)
            .setTitle(if (alertsOnly) "Clear All Alerts?" else "Clear All History?")
            .setMessage("This will delete these records and their saved photos.")
            .setPositiveButton("Clear") { _, _ -> SessionStore.clearAll(this, alertsOnly); refreshAllData() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSessionDetailDialog(s: UnlockSession) {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded("#FFFFFF", "#E2E8F0", 20, 1f)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val fullTime = SimpleDateFormat("dd MMM, hh:mm:ss a", Locale.US).format(Date(s.unlockTime))
        box.addView(TextView(this).apply {
            text = if (s.isWrongPin) "🚨 Wrong PIN Attempt" else "🔓 Unlock Session"
            setTextColor(Color.parseColor(if (s.isWrongPin) "#DC2626" else "#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        })
        val bat = if (s.batteryPct >= 0) "  •  🔋 ${s.batteryPct}%" else ""
        box.addView(TextView(this).apply {
            text = "$fullTime  •  ${if (s.durationMs > 0) formatDurationShort(s.durationMs) else "—"}$bat"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, dp(10))
        })

        val photo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = rounded("#0F172A", null, 14)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(245))
        }
        loadPhotoThumb(photo, s.photoUri, 720)
        box.addView(photo)

        if (s.apps.isNotEmpty()) {
            box.addView(TextView(this).apply {
                text = "Apps Used In This Session"
                setTextColor(Color.parseColor("#0F172A"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(12), 0, dp(6))
            })
            s.apps.forEach { app ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(3), dp(4), dp(3)) }
                r.addView(TextView(this).apply {
                    text = app.appName; setTextColor(Color.parseColor("#1E293B")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                r.addView(TextView(this).apply {
                    text = formatDurationShort(app.durationMs); setTextColor(Color.parseColor("#2563EB"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); typeface = Typeface.DEFAULT_BOLD
                })
                box.addView(r)
            }
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) }
        }
        fun dlgBtn(txt: String, bg: String, tc: String, act: () -> Unit): TextView = TextView(this).apply {
            text = txt; setTextColor(Color.parseColor(tc)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = ripple(rounded(bg, null, 10))
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
            setOnClickListener { act() }
        }
        btnRow.addView(dlgBtn("Proof Card", "#2563EB", "#FFFFFF") { shareProofCard(s) })
        btnRow.addView(dlgBtn("Delete", "#FEE2E2", "#DC2626") {
            SessionStore.deleteSession(this, s.id, true); dlg.dismiss(); refreshAllData()
        })
        btnRow.addView(dlgBtn("Close", "#F1F5F9", "#334155") { dlg.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        })
        box.addView(btnRow)

        dlg.setContentView(box)
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun shareProofCard(s: UnlockSession) {
        uiScope.launch {
            val file = withContext(Dispatchers.IO) { ProofCardGenerator.generate(this@MainActivity, s) }
            if (file == null) {
                Toast.makeText(this@MainActivity, "Could not create Proof Card", Toast.LENGTH_SHORT).show()
                return@launch
            }
            try {
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "Share Maddy Guard Proof Card"))
            } catch (_: Exception) {
                Toast.makeText(this@MainActivity, "Could not share Proof Card", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadPhotoThumb(iv: ImageView, uriStr: String?, maxDim: Int = 180) {
        if (uriStr.isNullOrBlank()) return
        uiScope.launch(Dispatchers.IO) {
            val bmp = decodeScaledBitmap(this@MainActivity, uriStr, maxDim)
            withContext(Dispatchers.Main) { if (bmp != null) iv.setImageBitmap(bmp) }
        }
    }

    companion object {
        fun decodeScaledBitmap(c: Context, uriStr: String, maxDim: Int): Bitmap? {
            return try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (uriStr.startsWith("content://")) {
                    c.contentResolver.openInputStream(Uri.parse(uriStr))?.use { BitmapFactory.decodeStream(it, null, opts) }
                } else BitmapFactory.decodeFile(uriStr, opts)
                var sample = 1
                while (opts.outWidth / sample > maxDim * 2 || opts.outHeight / sample > maxDim * 2) sample *= 2
                val real = BitmapFactory.Options().apply { inSampleSize = sample }
                if (uriStr.startsWith("content://")) {
                    c.contentResolver.openInputStream(Uri.parse(uriStr))?.use { BitmapFactory.decodeStream(it, null, real) }
                } else BitmapFactory.decodeFile(uriStr, real)
            } catch (_: Throwable) { null }
        }

        fun formatDurationShort(ms: Long): String {
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return when {
                h > 0 -> "${h}h ${m}m"
                m > 0 -> "${m}m ${s}s"
                else -> "${s}s"
            }
        }
    }
}

class SessionAdapter(
    private val onClick: (UnlockSession) -> Unit,
    private val scope: CoroutineScope
) : RecyclerView.Adapter<SessionAdapter.VH>() {

    private var list: List<UnlockSession> = emptyList()
    fun submit(items: List<UnlockSession>) { list = items; notifyDataSetChanged() }

    class VH(val card: LinearLayout, val thumb: ImageView, val title: TextView, val badge: TextView, val sub: TextView) : RecyclerView.ViewHolder(card)

    private fun dp(c: Context, v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val c = parent.context
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12)); elevation = dp(c, 2).toFloat()
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(c, 10) }
        }
        val thumb = ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(c, 54), dp(c, 54)).apply { marginEnd = dp(c, 12) }
        }
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        val top = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(c).apply {
            setTextColor(Color.parseColor("#0F172A")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val badge = TextView(c).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f); typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(c, 7), dp(c, 3), dp(c, 7), dp(c, 3))
        }
        top.addView(title); top.addView(badge)
        val sub = TextView(c).apply {
            setTextColor(Color.parseColor("#64748B")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(c, 4), 0, 0)
        }
        col.addView(top); col.addView(sub)
        card.addView(thumb); card.addView(col)
        return VH(card, thumb, title, badge, sub)
    }

    override fun onBindViewHolder(h: VH, pos: Int) {
        val s = list[pos]; val c = h.card.context
        h.card.background = GradientDrawable().apply {
            setColor(Color.WHITE); cornerRadius = dp(c, 16).toFloat()
            setStroke(dp(c, 1), Color.parseColor(if (s.isWrongPin) "#FECACA" else "#E2E8F0"))
        }
        h.thumb.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (s.isWrongPin) "#FEE2E2" else "#EFF6FF")); cornerRadius = dp(c, 12).toFloat()
        }
        h.thumb.setImageDrawable(null); h.thumb.tag = s.id
        if (!s.photoUri.isNullOrBlank()) {
            val id = s.id
            scope.launch(Dispatchers.IO) {
                val bmp = MainActivity.decodeScaledBitmap(c, s.photoUri, 180)
                withContext(Dispatchers.Main) { if (bmp != null && h.thumb.tag == id) h.thumb.setImageBitmap(bmp) }
            }
        }
        val timeFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(Date(s.unlockTime))
        val dur = if (s.isWrongPin) "Failed" else if (s.durationMs > 0) MainActivity.formatDurationShort(s.durationMs) else "Active"
        h.title.text = "$timeFmt • $dur"
        if (s.isWrongPin) {
            h.badge.visibility = View.VISIBLE; h.badge.text = "WRONG PIN"; h.badge.setTextColor(Color.WHITE)
            h.badge.background = GradientDrawable().apply { setColor(Color.parseColor("#EF4444")); cornerRadius = dp(c, 8).toFloat() }
            h.sub.text = "Wrong PIN alert • Tap for Proof Card"; h.sub.setTextColor(Color.parseColor("#B91C1C"))
        } else {
            h.badge.visibility = View.GONE; h.sub.setTextColor(Color.parseColor("#475569"))
            h.sub.text = if (s.apps.isEmpty()) "Home screen / Quick unlock"
            else s.apps.take(4).joinToString("  •  ") { "${it.appName} (${MainActivity.formatDurationShort(it.durationMs)})" }
        }
        h.card.setOnClickListener { onClick(s) }
    }

    override fun getItemCount(): Int = list.size
}
