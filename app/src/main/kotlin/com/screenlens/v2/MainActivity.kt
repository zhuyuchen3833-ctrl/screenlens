package com.screenlens.v2

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.screenlens.v2.overlay.InPlaceOverlayController
import com.screenlens.v2.service.CaptureAccessibilityService
import com.screenlens.v2.service.OverlayService
import com.screenlens.v2.translate.Ct2PackManager
import com.screenlens.v2.translate.EngineChoice
import com.screenlens.v2.translate.LanguageOption
import com.screenlens.v2.translate.TranslationCache
import com.screenlens.v2.translate.TranslationStore
import kotlin.math.cos
import kotlin.math.sin

/**
 * Native thumb-friendly Android UI with 3 focused bottom tabs (翻译 / 模型 / 设置)
 * and bottom-sheet pickers — zero PC dashboard clutter on the home screen.
 */
class MainActivity : Activity() {

    private enum class Tab { HOME, MODELS, SETTINGS }

    private var currentTab = Tab.HOME

    // Root containers
    private lateinit var contentHost: FrameLayout
    private lateinit var homePage: LinearLayout
    private lateinit var modelsPage: ScrollView
    private lateinit var settingsPage: ScrollView
    private val navItems = mutableMapOf<Tab, Pair<TabIconView, TextView>>()

    // Home tab views (kept minimal & calm)
    private lateinit var homeStatusPill: TextView
    private lateinit var homePermBanner: LinearLayout
    private lateinit var homePermText: TextView
    private lateinit var heroOrb: HeroOrbView
    private lateinit var heroTitle: TextView
    private lateinit var heroSub: TextView
    private lateinit var heroBtn: TextView
    private lateinit var quickDirText: TextView
    private lateinit var quickEngineText: TextView

    // Models tab views
    private lateinit var offlineTab: TextView
    private lateinit var onlineTab: TextView
    private lateinit var offlineSection: LinearLayout
    private lateinit var onlineSection: LinearLayout
    private lateinit var dirEnRow: LinearLayout
    private lateinit var dirEnCheck: TextView
    private lateinit var dirJaRow: LinearLayout
    private lateinit var dirJaCheck: TextView
    private lateinit var packInfoText: TextView
    private lateinit var onlineSrcBtn: TextView
    private lateinit var onlineDstBtn: TextView
    private lateinit var onlineSwapBtn: TextView
    private lateinit var apiTitle: TextView
    private lateinit var apiSub: TextView

    // Settings tab views
    private lateinit var permCountText: TextView
    private lateinit var permList: LinearLayout
    private lateinit var cacheSubText: TextView
    private lateinit var lastRunSubText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TranslationStore.load(this)
        setContentView(buildShell())
        switchTab(Tab.HOME)

        Thread({
            Ct2PackManager.ensureBundled(applicationContext) { msg ->
                runOnUiThread {
                    if (msg.isNotEmpty()) {
                        packInfoText.text = msg
                    } else {
                        refreshState()
                    }
                }
            }
            runOnUiThread { refreshState() }
        }, "v2-unpack").start()
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    // ---------- Helpers ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun shape(
        fillHex: String,
        radiusDp: Float = 14f,
        strokeHex: String? = null,
        strokeDp: Float = 1f,
    ): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        cornerRadius = dpf(radiusDp)
        if (strokeHex != null) {
            setStroke(dpf(strokeDp).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    private fun label(
        text: String,
        colorHex: String = C_MUTED,
        sp: Float = 12.5f,
        bold: Boolean = false,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sp
        setTextColor(Color.parseColor(colorHex))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(C_SURFACE, 18f, C_BORDER, 0.8f)
        elevation = dpf(1.5f)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        }
    }

    private fun divider(marginStartDp: Int = 16): View = View(this).apply {
        setBackgroundColor(Color.parseColor(C_DIVIDER))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1).apply {
            marginStart = dp(marginStartDp)
            marginEnd = dp(16)
        }
    }

    private fun primaryBtn(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 15.5f
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#FFFFFF"))
        background = shape(C_ACCENT, 26f)
        minimumHeight = dp(52)
        setPadding(dp(24), dp(12), dp(24), dp(12))
        isClickable = true
        isFocusable = true
        elevation = dpf(3f)
        setOnClickListener { onClick() }
    }

    private fun listRow(
        title: String,
        subtitle: String? = null,
        trailingView: View? = null,
        onClick: (() -> Unit)? = null,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        minimumHeight = dp(54)
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(title, C_TEXT, 14.5f, bold = false))
        if (subtitle != null) {
            col.addView(label(subtitle, C_MUTED, 12f).apply { setPadding(0, dp(2), 0, 0) })
        }
        addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (trailingView != null) addView(trailingView)
        if (onClick != null) {
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    // ---------- Shell + Bottom Navigation ----------

    private fun buildShell(): View {
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(C_BG))
        }

        contentHost = FrameLayout(this)
        homePage = buildHomeTab()
        modelsPage = buildModelsTab()
        settingsPage = buildSettingsTab()
        contentHost.addView(homePage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        contentHost.addView(modelsPage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        contentHost.addView(settingsPage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        shell.addView(contentHost, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Top hairline above bottom nav
        shell.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(C_BORDER))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1)
        })

        // Fixed thumb-friendly Bottom Navigation Bar (pixel-locked column & baseline alignment)
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            gravity = Gravity.TOP
            setBackgroundColor(Color.parseColor(C_SURFACE))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val tabs = listOf(
            Triple(Tab.HOME, 0, "翻译"),
            Triple(Tab.MODELS, 1, "模型"),
            Triple(Tab.SETTINGS, 2, "设置"),
        )
        tabs.forEach { (tab, iconIdx, title) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                setPadding(0, dp(8), 0, dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener { switchTab(tab) }
            }
            val icon = TabIconView(this, iconIdx)
            val txt = label(title, C_MUTED, 11.5f).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                includeFontPadding = false
                maxLines = 1
                isSingleLine = true
                setPadding(0, 0, 0, 0)
            }
            item.addView(
                icon,
                LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                },
            )
            item.addView(
                txt,
                LinearLayout.LayoutParams(MATCH_PARENT, dp(18)).apply {
                    topMargin = dp(4)
                },
            )
            navItems[tab] = icon to txt
            navBar.addView(item, LinearLayout.LayoutParams(0, dp(60), 1f))
        }
        shell.addView(navBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        shell.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            contentHost.setPadding(0, bars.top, 0, 0)
            navBar.setPadding(dp(8), dp(6), dp(8), bars.bottom + dp(6))
            insets
        }
        return shell
    }

    private fun switchTab(tab: Tab) {
        currentTab = tab
        homePage.visibility = if (tab == Tab.HOME) View.VISIBLE else View.GONE
        modelsPage.visibility = if (tab == Tab.MODELS) View.VISIBLE else View.GONE
        settingsPage.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE
        navItems.forEach { (t, pair) ->
            val active = t == tab
            pair.first.setActive(active)
            pair.second.setTextColor(Color.parseColor(if (active) C_ACCENT else C_MUTED))
            pair.second.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        refreshState()
    }

    // ---------- TAB 1: HOME (Minimal, airy, thumb-first) ----------

    private fun buildHomeTab(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(16))
        }

        // Minimal Top Header
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, dpf(9f))
                }
            }
        }
        topBar.addView(icon, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) })
        topBar.addView(label("ScreenLens", C_TEXT, 19f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        homeStatusPill = label("已就绪", C_ACCENT, 11.5f, bold = true).apply {
            background = shape(C_ACCENT_DIM, 16f, C_ACCENT_BORDER, 0.8f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        topBar.addView(homeStatusPill)
        page.addView(topBar)

        // Single subtle permission banner (only visible when something is missing)
        homePermBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(C_WARN_DIM, 14f, C_WARN_BORDER, 0.9f)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(14)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { switchTab(Tab.SETTINGS) }
        }
        homePermText = label("还有权限待开启", C_WARN, 13f, bold = true)
        homePermBanner.addView(homePermText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        homePermBanner.addView(label("去设置 ›", C_WARN, 12.5f, bold = true))
        page.addView(homePermBanner)

        // Generous Centered Hero Zone (the ONE focal point!)
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        heroOrb = HeroOrbView(this) { toggleOverlayService() }
        center.addView(heroOrb, LinearLayout.LayoutParams(dp(104), dp(104)).apply {
            bottomMargin = dp(20)
        })
        heroTitle = label("悬浮球未开启", C_TEXT, 22f, bold = true).apply {
            gravity = Gravity.CENTER
        }
        center.addView(heroTitle)
        heroSub = label("开启后轻点屏幕悬浮球翻译，再点取消", C_MUTED, 13.5f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(28))
        }
        center.addView(heroSub)
        heroBtn = primaryBtn("开启悬浮球") { toggleOverlayService() }
        center.addView(heroBtn, LinearLayout.LayoutParams(dp(220), WRAP_CONTENT))
        page.addView(center, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Compact Bottom Summary Pill (direct thumb access to direction/engine)
        val quickBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(C_SURFACE, 16f, C_BORDER, 0.9f)
            elevation = dpf(1.5f)
            setPadding(dp(18), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { switchTab(Tab.MODELS) }
        }
        val qLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        quickDirText = label("英语 → 中文", C_TEXT, 14.5f, bold = true)
        quickEngineText = label("离线模型", C_MUTED, 12f).apply { setPadding(0, dp(2), 0, 0) }
        qLeft.addView(quickDirText)
        qLeft.addView(quickEngineText)
        quickBar.addView(qLeft, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        quickBar.addView(label("切换 ›", C_ACCENT, 13f, bold = true))
        page.addView(quickBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        return page
    }

    private fun toggleOverlayService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (OverlayService.isRunning) OverlayService.stop(this) else OverlayService.start(this)
        window.decorView.postDelayed({ refreshState() }, 250)
    }

    // ---------- TAB 2: MODELS (Engine, Direction, Vendor API) ----------

    private fun buildModelsTab(): ScrollView {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
        }
        body.addView(label("模型与引擎", C_TEXT, 22f, bold = true).apply {
            setPadding(dp(2), 0, 0, dp(16))
        })

        // Segmented switch
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(C_TRACK, 13f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(18)
            }
        }
        offlineTab = makeSeg("离线模型") {
            TranslationStore.setEngine(this, EngineChoice.OFFLINE)
            refreshState()
        }
        onlineTab = makeSeg("在线 AI") {
            TranslationStore.setEngine(this, EngineChoice.ONLINE)
            refreshState()
        }
        track.addView(offlineTab, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        track.addView(onlineTab, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        body.addView(track)

        // Offline direction card
        offlineSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        offlineSection.addView(label("翻译方向", C_MUTED, 12f, bold = true).apply {
            setPadding(dp(6), 0, 0, dp(8))
        })
        val dirCard = card()
        dirEnCheck = label("✓", C_ACCENT, 16f, bold = true)
        dirEnRow = listRow("英语 → 中文", "内置离线包 · 断网可用", dirEnCheck) {
            TranslationStore.setDirection(this, "en->zh")
            refreshState()
        }
        dirJaCheck = label("✓", C_ACCENT, 16f, bold = true)
        dirJaRow = listRow("日语 → 中文", "内置离线包 · 自带日语识别", dirJaCheck) {
            TranslationStore.setDirection(this, "ja->zh")
            refreshState()
        }
        dirCard.addView(dirEnRow)
        dirCard.addView(divider())
        dirCard.addView(dirJaRow)
        offlineSection.addView(dirCard)

        packInfoText = label("本地离线包检测中…", C_MUTED, 12f).apply {
            setPadding(dp(6), 0, 0, 0)
        }
        offlineSection.addView(packInfoText)
        body.addView(offlineSection)

        // Online language & API card
        onlineSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        onlineSection.addView(label("语言方向（任意互译）", C_MUTED, 12f, bold = true).apply {
            setPadding(dp(6), 0, 0, dp(8))
        })
        val pairCard = card().apply { setPadding(dp(14), dp(14), dp(14), dp(14)) }
        val pairRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        onlineSrcBtn = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(C_TEXT))
            background = shape(C_BG, 12f, C_BORDER, 0.9f)
            minimumHeight = dp(46)
            setOnClickListener {
                showLanguageSheet("选择源语言", TranslationStore.onlineSourceOptions, TranslationStore.onlineSourceLanguage) { code ->
                    TranslationStore.setOnlineLanguages(this@MainActivity, code, TranslationStore.onlineTargetLanguage)
                    refreshState()
                }
            }
        }
        onlineSwapBtn = TextView(this).apply {
            text = "⇄"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(C_ACCENT))
            background = shape(C_TRACK, 12f)
            minimumHeight = dp(46)
            setOnClickListener {
                val src = TranslationStore.onlineSourceLanguage
                val dst = TranslationStore.onlineTargetLanguage
                if (src == "auto") {
                    Toast.makeText(this@MainActivity, "先选择具体源语言即可互换", Toast.LENGTH_SHORT).show()
                } else {
                    TranslationStore.setOnlineLanguages(this@MainActivity, dst, src)
                    refreshState()
                }
            }
        }
        onlineDstBtn = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(C_ACCENT))
            background = shape(C_ACCENT_DIM, 12f, C_ACCENT_BORDER, 0.9f)
            minimumHeight = dp(46)
            setOnClickListener {
                showLanguageSheet("选择目标语言", TranslationStore.onlineTargetOptions, TranslationStore.onlineTargetLanguage) { code ->
                    TranslationStore.setOnlineLanguages(this@MainActivity, TranslationStore.onlineSourceLanguage, code)
                    refreshState()
                }
            }
        }
        pairRow.addView(onlineSrcBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        pairRow.addView(onlineSwapBtn, LinearLayout.LayoutParams(dp(46), WRAP_CONTENT).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        })
        pairRow.addView(onlineDstBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        pairCard.addView(pairRow)
        onlineSection.addView(pairCard)

        onlineSection.addView(label("接口服务", C_MUTED, 12f, bold = true).apply {
            setPadding(dp(6), dp(4), 0, dp(8))
        })
        val apiCard = card()
        val apiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            isClickable = true
            isFocusable = true
            setOnClickListener { showApiSheet() }
        }
        val apiCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        apiTitle = label("DeepSeek", C_TEXT, 14.5f, bold = true)
        apiSub = label("点击填入 API Key", C_MUTED, 12f).apply { setPadding(0, dp(2), 0, 0) }
        apiCol.addView(apiTitle)
        apiCol.addView(apiSub)
        apiRow.addView(apiCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        apiRow.addView(label("配置 ›", C_ACCENT, 13f, bold = true))
        apiCard.addView(apiRow)
        onlineSection.addView(apiCard)
        body.addView(onlineSection)

        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }
    }

    private fun makeSeg(title: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = title
        textSize = 13.5f
        gravity = Gravity.CENTER
        minimumHeight = dp(38)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    // ---------- TAB 3: SETTINGS (Permissions, Cache, Log) ----------

    private fun buildSettingsTab(): ScrollView {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
        }
        body.addView(label("设置", C_TEXT, 22f, bold = true).apply {
            setPadding(dp(2), 0, 0, dp(16))
        })

        // Permissions header
        val pHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), dp(8))
        }
        pHead.addView(label("运行权限", C_MUTED, 12f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        permCountText = label("", C_MUTED, 12f)
        pHead.addView(permCountText)
        body.addView(pHead)

        val permCard = card()
        permList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        permCard.addView(permList)
        body.addView(permCard)

        // Tools & cache
        body.addView(label("维护与记录", C_MUTED, 12f, bold = true).apply {
            setPadding(dp(6), dp(4), 0, dp(8))
        })
        val toolCard = card()
        toolCard.addView(listRow("清除当前屏幕译文", "立刻收起悬浮译文遮罩", label("执行", C_ACCENT, 13f, bold = true)) {
            InPlaceOverlayController.clear()
            Toast.makeText(this, "已清除屏幕译文", Toast.LENGTH_SHORT).show()
        })
        toolCard.addView(divider())
        cacheSubText = label("0 条缓存", C_MUTED, 12f)
        val cacheRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                TranslationCache.shared(this@MainActivity).clear()
                Toast.makeText(this@MainActivity, "缓存已清空", Toast.LENGTH_SHORT).show()
                refreshState()
            }
        }
        val cCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cCol.addView(label("清空本地翻译缓存", C_TEXT, 14.5f))
        cCol.addView(cacheSubText.apply { setPadding(0, dp(2), 0, 0) })
        cacheRow.addView(cCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        cacheRow.addView(label("清空", C_MUTED, 13f))
        toolCard.addView(cacheRow)
        toolCard.addView(divider())
        lastRunSubText = label(TranslationStore.lastSummary, C_MUTED, 12f)
        val logRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        logRow.addView(label("最近一次运行", C_TEXT, 14.5f))
        logRow.addView(lastRunSubText.apply { setPadding(0, dp(4), 0, 0) })
        toolCard.addView(logRow)
        body.addView(toolCard)

        body.addView(label("ScreenLens · ${BuildConfig.VERSION_NAME}", C_SUBTLE, 12f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })

        return ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }
    }

    // ---------- Refresh ----------

    private fun refreshState() {
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yEnabled = CaptureAccessibilityService.isEnabledInSettings(this)
        val a11yLive = CaptureAccessibilityService.isConnected
        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        val checks = mutableListOf(
            PermItem("悬浮窗权限", overlayOk) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            PermItem("无障碍服务已开启", a11yEnabled) {
                startActivity(CaptureAccessibilityService.settingsIntent())
            },
            PermItem("无障碍服务运行中", a11yLive) {
                startActivity(CaptureAccessibilityService.settingsIntent())
            },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checks.add(PermItem("通知权限", notifOk) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            })
        }

        val missing = checks.count { !it.ok }
        val allReady = missing == 0
        homeStatusPill.text = if (allReady) "已就绪" else "待授权"
        homeStatusPill.setTextColor(Color.parseColor(if (allReady) C_ACCENT else C_WARN))
        homeStatusPill.background = shape(
            if (allReady) C_ACCENT_DIM else C_WARN_DIM,
            16f,
            if (allReady) C_ACCENT_BORDER else C_WARN_BORDER,
            0.8f,
        )
        homePermBanner.visibility = if (allReady) View.GONE else View.VISIBLE
        homePermText.text = "还有 $missing 项运行权限待开启"

        // Hero orb + button
        val running = OverlayService.isRunning
        heroOrb.setRunning(running)
        heroTitle.text = if (running) "悬浮球运行中" else "悬浮球未开启"
        heroSub.text = if (running) "轻点屏幕边缘悬浮球即可翻译" else "开启后轻点悬浮球翻译，再点取消"
        if (running) {
            heroBtn.text = "停止悬浮球"
            heroBtn.setTextColor(Color.parseColor(C_DANGER))
            heroBtn.background = shape(C_DANGER_DIM, 26f, C_DANGER_BORDER, 1f)
            heroBtn.elevation = 0f
        } else {
            heroBtn.text = "开启悬浮球"
            heroBtn.setTextColor(Color.parseColor("#FFFFFF"))
            heroBtn.background = shape(C_ACCENT, 26f)
            heroBtn.elevation = dpf(3f)
        }

        // Engine & quick summary
        val isOffline = TranslationStore.engineChoice == EngineChoice.OFFLINE
        val matched = TranslationStore.presets.firstOrNull {
            TranslationStore.baseUrl.startsWith(it.baseUrl.trimEnd('/'))
        }
        val vendorName = matched?.name ?: "自定义接口"
        if (isOffline) {
            quickDirText.text = if (TranslationStore.preferredDirection == "ja->zh") "日语 → 中文" else "英语 → 中文"
            quickEngineText.text = "本地离线模型"
        } else {
            quickDirText.text = "${TranslationStore.languageLabel(TranslationStore.onlineSourceLanguage)} → ${TranslationStore.languageLabel(TranslationStore.onlineTargetLanguage)}"
            quickEngineText.text = if (TranslationStore.hasApiKey()) "$vendorName · 在线" else "$vendorName · 待填密钥"
        }

        // Models tab
        styleSeg(offlineTab, isOffline)
        styleSeg(onlineTab, !isOffline)
        offlineSection.visibility = if (isOffline) View.VISIBLE else View.GONE
        onlineSection.visibility = if (isOffline) View.GONE else View.VISIBLE

        val jaSel = TranslationStore.preferredDirection == "ja->zh"
        dirEnCheck.visibility = if (!jaSel) View.VISIBLE else View.INVISIBLE
        dirJaCheck.visibility = if (jaSel) View.VISIBLE else View.INVISIBLE

        val installed = Ct2PackManager.scan(this)
        packInfoText.text = if (installed.isEmpty()) {
            "暂未检测到离线包，请确认使用完整整合包"
        } else {
            "已安装：" + installed.joinToString("、") { it.id }
        }

        onlineSrcBtn.text = "${TranslationStore.languageLabel(TranslationStore.onlineSourceLanguage)} ▾"
        onlineDstBtn.text = "${TranslationStore.languageLabel(TranslationStore.onlineTargetLanguage)} ▾"
        onlineSwapBtn.alpha = if (TranslationStore.onlineSourceLanguage == "auto") 0.4f else 1f
        apiTitle.text = "$vendorName · ${TranslationStore.model}"
        apiSub.text = if (TranslationStore.hasApiKey()) "密钥已保存，点击修改" else "尚未填入 API Key，点击配置"
        apiSub.setTextColor(Color.parseColor(if (TranslationStore.hasApiKey()) C_MUTED else C_WARN))

        // Settings tab
        permCountText.text = "${checks.size - missing} / ${checks.size}"
        permList.removeAllViews()
        checks.forEachIndexed { idx, item ->
            val badge = label(
                if (item.ok) "已开启" else "去开启",
                if (item.ok) C_MUTED else C_WARN,
                12f,
                bold = !item.ok,
            ).apply {
                background = shape(if (item.ok) C_BG else C_WARN_DIM, 10f, if (item.ok) null else C_WARN_BORDER, 0.8f)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            permList.addView(listRow(item.title, null, badge, item.onClick))
            if (idx < checks.lastIndex) permList.addView(divider())
        }
        cacheSubText.text = "当前已缓存 ${TranslationCache.shared(this).size} 条译文"
        lastRunSubText.text = TranslationStore.lastSummary
    }

    private fun styleSeg(tab: TextView, selected: Boolean) {
        if (selected) {
            tab.background = shape(C_SURFACE, 10f, C_BORDER, 0.6f)
            tab.setTextColor(Color.parseColor(C_TEXT))
            tab.typeface = Typeface.DEFAULT_BOLD
            tab.elevation = dpf(1f)
        } else {
            tab.background = null
            tab.setTextColor(Color.parseColor(C_MUTED))
            tab.typeface = Typeface.DEFAULT
            tab.elevation = 0f
        }
    }

    private data class PermItem(val title: String, val ok: Boolean, val onClick: () -> Unit)

    // ---------- Bottom-Sheet Modals (authentic mobile pattern) ----------

    private fun makeBottomSheet(content: LinearLayout): Dialog {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor(C_SURFACE))
                cornerRadii = floatArrayOf(dpf(24f), dpf(24f), dpf(24f), dpf(24f), 0f, 0f, 0f, 0f)
            }
            setPadding(dp(20), dp(12), dp(20), dp(24))
        }
        // Subtle drag handle
        val handle = View(this).apply {
            background = shape(C_BORDER, 3f)
        }
        wrap.addView(handle, LinearLayout.LayoutParams(dp(40), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(16)
        })
        wrap.addView(content)

        return Dialog(this).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(wrap)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setGravity(Gravity.BOTTOM)
            window?.setLayout(MATCH_PARENT, WRAP_CONTENT)
        }
    }

    private fun showLanguageSheet(
        title: String,
        options: List<LanguageOption>,
        selectedCode: String,
        onPick: (String) -> Unit,
    ) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(label(title, C_TEXT, 17f, bold = true).apply { setPadding(dp(4), 0, 0, dp(12)) })

        val dialog = makeBottomSheet(box)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { idx, opt ->
            val sel = opt.code == selectedCode
            val row = listRow(
                opt.label,
                null,
                if (sel) label("✓", C_ACCENT, 16f, bold = true) else null,
            ) {
                onPick(opt.code)
                dialog.dismiss()
            }
            if (sel) row.background = shape(C_ACCENT_DIM, 12f)
            list.addView(row)
            if (idx < options.lastIndex && !sel) list.addView(divider(12))
        }
        box.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        dialog.show()
    }

    private fun showApiSheet() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(label("配置在线 API", C_TEXT, 18f, bold = true))
        box.addView(label("选好厂商后只需粘贴密钥", C_MUTED, 12.5f).apply { setPadding(0, dp(4), 0, dp(14)) })

        val keyInput = styledInput(if (TranslationStore.hasApiKey()) "已保存密钥（留空保持不变）" else "sk-...", "", true)
        val urlInput = styledInput("https://api.deepseek.com/v1", TranslationStore.baseUrl)
        val modelInput = styledInput("deepseek-chat", TranslationStore.model)

        val chips = ArrayList<Pair<String, TextView>>()
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(14)) }
        fun paintChips(url: String) {
            chips.forEach { (u, tv) ->
                val act = url.startsWith(u.trimEnd('/'))
                tv.background = shape(if (act) C_ACCENT_DIM else C_TRACK, 16f, if (act) C_ACCENT_BORDER else null, 0.9f)
                tv.setTextColor(Color.parseColor(if (act) C_ACCENT else C_TEXT_2))
                tv.typeface = if (act) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }
        TranslationStore.presets.forEach { pr ->
            val tv = TextView(this).apply {
                text = pr.name
                textSize = 12.5f
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                setOnClickListener {
                    urlInput.setText(pr.baseUrl)
                    modelInput.setText(pr.model)
                    paintChips(pr.baseUrl)
                    keyInput.requestFocus()
                }
            }
            chips.add(pr.baseUrl to tv)
            chipRow.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        paintChips(TranslationStore.baseUrl)
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipRow) })

        box.addView(label("API Key", C_TEXT_2, 12.5f, bold = true).apply { setPadding(dp(2), 0, 0, dp(6)) })
        box.addView(keyInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) })

        // Collapsed advanced fields (URL / Model)
        val advWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        advWrap.addView(label("接口地址 (Base URL)", C_MUTED, 12f).apply { setPadding(dp(2), dp(6), 0, dp(4)) })
        advWrap.addView(urlInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
        advWrap.addView(label("模型名称 (Model)", C_MUTED, 12f).apply { setPadding(dp(2), 0, 0, dp(4)) })
        advWrap.addView(modelInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })

        val advToggle = label("▸ 自定义地址与模型（高级）", C_MUTED, 12.5f).apply {
            setPadding(dp(2), dp(6), dp(2), dp(14))
            isClickable = true
            setOnClickListener {
                val show = advWrap.visibility != View.VISIBLE
                advWrap.visibility = if (show) View.VISIBLE else View.GONE
                text = if (show) "▾ 自定义地址与模型（高级）" else "▸ 自定义地址与模型（高级）"
            }
        }
        box.addView(advToggle)
        box.addView(advWrap)

        val dialog = makeBottomSheet(box)
        box.addView(primaryBtn("保存配置") {
            TranslationStore.saveOnlineConfig(this, urlInput.text.toString(), keyInput.text.toString(), modelInput.text.toString())
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
            refreshState()
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        dialog.show()
    }

    private fun styledInput(hintText: String, initial: String, isPassword: Boolean = false): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.parseColor(C_SUBTLE))
            setTextColor(Color.parseColor(C_TEXT))
            setText(initial)
            textSize = 14f
            isSingleLine = true
            if (isPassword) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = shape(C_BG, 12f, C_BORDER, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnFocusChangeListener { v, hasFocus ->
                v.background = shape(C_BG, 12f, if (hasFocus) C_ACCENT else C_BORDER, if (hasFocus) 1.4f else 1f)
            }
        }

    // ---------- Custom Crisp Vector Views (Zero Emoji Icons) ----------

    private class HeroOrbView(context: android.content.Context, onTap: () -> Unit) : View(context) {
        private val d = context.resources.displayMetrics.density
        private var running = false
        private val shadowP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(26, 0, 0, 0) }
        private val haloP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(24, 15, 118, 110) }
        private val discP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * d
            color = Color.parseColor(C_ACCENT)
        }
        private val lensP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.8f * d
            color = Color.parseColor(C_TEXT)
        }
        private val dashP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 2.8f * d
            strokeCap = Paint.Cap.ROUND
            color = Color.parseColor(C_ACCENT)
        }

        init {
            isClickable = true
            isFocusable = true
            setOnClickListener { onTap() }
        }

        fun setRunning(isOn: Boolean) {
            if (running == isOn) return
            running = isOn
            val c = Color.parseColor(if (isOn) C_ACTIVE else C_ACCENT)
            ringP.color = c
            dashP.color = c
            haloP.color = if (isOn) Color.argb(32, 79, 70, 229) else Color.argb(22, 15, 118, 110)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(cx, cy) - 10f * d
            canvas.drawCircle(cx, cy, r + 9f * d, haloP)
            canvas.drawCircle(cx, cy + 4f * d, r + 1f * d, shadowP)
            canvas.drawCircle(cx, cy, r, discP)
            canvas.drawCircle(cx, cy, r, ringP)
            val lr = r * 0.30f
            canvas.drawCircle(cx, cy, lr, lensP)
            val gap = lr + 5f * d
            val out = r * 0.68f
            canvas.drawLine(cx - out, cy, cx - gap, cy, dashP)
            canvas.drawLine(cx + gap, cy, cx + out, cy, dashP)
        }
    }

    private class TabIconView(context: android.content.Context, private val kind: Int) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.9f * d
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.parseColor(C_MUTED)
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor(C_MUTED)
        }

        fun setActive(active: Boolean) {
            val c = Color.parseColor(if (active) C_ACCENT else C_MUTED)
            p.color = c
            dot.color = c
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            when (kind) {
                0 -> {
                    // Lens icon (Translate) — uniform 16dp optical box
                    canvas.drawCircle(cx, cy, 5.4f * d, p)
                    canvas.drawLine(cx - 8.4f * d, cy, cx - 6.9f * d, cy, p)
                    canvas.drawLine(cx + 6.9f * d, cy, cx + 8.4f * d, cy, p)
                }
                1 -> {
                    // Sunburst / Engine icon — uniform 16dp optical box
                    canvas.drawCircle(cx, cy, 3.5f * d, p)
                    for (i in 0 until 8) {
                        val a = i * Math.PI / 4.0
                        val x1 = cx + (cos(a) * 5.9 * d).toFloat()
                        val y1 = cy + (sin(a) * 5.9 * d).toFloat()
                        val x2 = cx + (cos(a) * 8.0 * d).toFloat()
                        val y2 = cy + (sin(a) * 8.0 * d).toFloat()
                        canvas.drawLine(x1, y1, x2, y2, p)
                    }
                }
                else -> {
                    // Sliders icon (Settings) — uniform 16dp optical box
                    val ys = floatArrayOf(cy - 5.2f * d, cy, cy + 5.2f * d)
                    val kx = floatArrayOf(cx - 2.6f * d, cx + 3.0f * d, cx - 0.8f * d)
                    for (i in 0..2) {
                        canvas.drawLine(cx - 7.8f * d, ys[i], cx + 7.8f * d, ys[i], p)
                        canvas.drawCircle(kx[i], ys[i], 2.1f * d, dot)
                    }
                }
            }
        }
    }

    companion object {
        private const val C_BG = "#ECEFF3"
        private const val C_SURFACE = "#FFFFFF"
        private const val C_TRACK = "#E2E6EC"
        private const val C_BORDER = "#D5DBE4"
        private const val C_DIVIDER = "#E8ECEF"
        private const val C_TEXT = "#12151A"
        private const val C_TEXT_2 = "#3B4252"
        private const val C_MUTED = "#646E7E"
        private const val C_SUBTLE = "#8A94A3"

        private const val C_ACCENT = "#0F766E"
        private const val C_ACCENT_DIM = "#E6F4F2"
        private const val C_ACCENT_BORDER = "#A7D7D2"

        private const val C_ACTIVE = "#4F46E5"

        private const val C_WARN = "#B45309"
        private const val C_WARN_DIM = "#FEF3C7"
        private const val C_WARN_BORDER = "#FCD34D"

        private const val C_DANGER = "#DC2626"
        private const val C_DANGER_DIM = "#FEE2E2"
        private const val C_DANGER_BORDER = "#FCA5A5"
    }
}
