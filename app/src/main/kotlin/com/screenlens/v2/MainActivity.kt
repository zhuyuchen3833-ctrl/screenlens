package com.screenlens.v2

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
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
import android.view.WindowInsets
import android.widget.EditText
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
import com.screenlens.v2.translate.TranslationCache
import com.screenlens.v2.translate.TranslationStore

/**
 * Pure Android View dashboard (zero Compose / Material3 / AppCompat overhead).
 * Visual palette mirrors the original ScreenLens icon (#0B1019 / #3BE0CE / #8B7CFF).
 */
class MainActivity : Activity() {

    private lateinit var readyPill: TextView
    private lateinit var bubbleBtn: TextView
    private lateinit var offlineTab: TextView
    private lateinit var onlineTab: TextView
    private lateinit var directionSection: LinearLayout
    private lateinit var onlineSection: LinearLayout
    private lateinit var onlineSrcBtn: TextView
    private lateinit var onlineDstBtn: TextView
    private lateinit var onlineSwapBtn: TextView
    private lateinit var onlineSummaryBox: LinearLayout
    private lateinit var onlineSummaryTitle: TextView
    private lateinit var onlineSummarySub: TextView
    private lateinit var dirEnZhTab: TextView
    private lateinit var dirJaZhTab: TextView
    private lateinit var permCountView: TextView
    private lateinit var permList: LinearLayout
    private lateinit var packRow: LinearLayout
    private lateinit var packStatusText: TextView
    private lateinit var summaryView: TextView
    private lateinit var clearCacheBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TranslationStore.load(this)
        setContentView(buildUi())

        Thread({
            Ct2PackManager.ensureBundled(applicationContext) { msg ->
                runOnUiThread {
                    if (msg.isNotEmpty()) {
                        packStatusText.text = msg
                        packStatusText.visibility = View.VISIBLE
                    } else {
                        renderPackBadges()
                    }
                }
            }
            runOnUiThread { renderPackBadges() }
        }, "v2-unpack").start()
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun shape(
        fillHex: String,
        radiusDp: Float = 12f,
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
        colorHex: String = C_TEXT_MUTED,
        sp: Float = 12f,
        bold: Boolean = false,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sp
        setTextColor(Color.parseColor(colorHex))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun card(padV: Int = 16): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(padV), dp(16), dp(padV))
        background = shape(C_SURFACE, 16f, C_BORDER, 1f)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        }
    }

    private fun pillButton(
        text: String,
        fillHex: String,
        textHex: String,
        strokeHex: String? = null,
        heightDp: Int = 44,
        radiusDp: Float = 12f,
        sp: Float = 14f,
        bold: Boolean = true,
        onClick: () -> Unit,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sp
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor(textHex))
        if (bold) typeface = Typeface.DEFAULT_BOLD
        background = shape(fillHex, radiusDp, strokeHex, 1f)
        minimumHeight = dp(heightDp)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun segmentTab(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(9), dp(8), dp(9))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(28))
            setBackgroundColor(Color.parseColor(C_BG))
        }

        // Adapt cleanly to real status bar / punch-hole cutout & gesture nav bar
        root.setOnApplyWindowInsetsListener { v, insets ->
            val topInset = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
            val bottomInset = insets.getInsets(WindowInsets.Type.systemBars()).bottom
            v.setPadding(dp(16), topInset + dp(18), dp(16), bottomInset + dp(24))
            insets
        }

        // Header with original ScreenLens icon + title + version badge + status pill
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(16))
        }
        val iconView = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(C_BG, 12f, C_BORDER_STRONG, 1f)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dpf(12f))
                }
            }
        }
        header.addView(iconView, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(label("ScreenLens", C_TEXT, 22f, bold = true))
        val verBadge = label("v2", C_ACCENT, 11f, bold = true).apply {
            background = shape(C_ACCENT_DIM, 6f, C_ACCENT_BORDER, 0.8f)
            setPadding(dp(6), dp(1), dp(6), dp(2))
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
        }
        titleRow.addView(verBadge)
        titleCol.addView(titleRow)
        titleCol.addView(label("屏幕即译 · 英日转中离线 · 滑动即隐", C_TEXT_MUTED, 12f).apply {
            setPadding(0, dp(2), 0, 0)
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        readyPill = label("● 已就绪", C_ACCENT, 11f, bold = true).apply {
            background = shape(C_ACCENT_DIM, 20f, C_ACCENT_BORDER, 0.9f)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }
        header.addView(readyPill)
        root.addView(header)

        // Hero Control Card
        val heroCard = card(padV = 16)
        bubbleBtn = pillButton(
            text = "●  启动悬浮球",
            fillHex = C_ACCENT,
            textHex = "#062024",
            heightDp = 48,
            radiusDp = 12f,
            sp = 15f,
            bold = true,
        ) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                return@pillButton
            }
            if (OverlayService.isRunning) OverlayService.stop(this) else OverlayService.start(this)
            window.decorView.postDelayed({ refreshState() }, 250)
        }
        heroCard.addView(bubbleBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        heroCard.addView(label("长按悬浮球 350ms 翻译当前屏幕，滑动或切换页面自动隐去", C_TEXT_SUBTLE, 11.5f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(12))
        })

        val quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quickRow.addView(
            pillButton("清除屏幕译文", C_SURFACE_ALT, C_TEXT_SECONDARY, C_BORDER_STRONG, heightDp = 40, radiusDp = 10f, sp = 13f, bold = false) {
                InPlaceOverlayController.clear()
                Toast.makeText(this, "已清除屏幕译文", Toast.LENGTH_SHORT).show()
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
        )
        quickRow.addView(
            pillButton("配置在线 API", C_SURFACE_ALT, C_TEXT_SECONDARY, C_BORDER_STRONG, heightDp = 40, radiusDp = 10f, sp = 13f, bold = false) {
                showOnlineConfigDialog()
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        heroCard.addView(quickRow)
        root.addView(heroCard)

        // Engine & Direction Card
        val engineCard = card(padV = 15)
        engineCard.addView(label("翻译引擎", C_TEXT, 14f, bold = true).apply {
            setPadding(0, 0, 0, dp(10))
        })

        val engineTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(C_BG, 11f, C_BORDER, 1f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        offlineTab = segmentTab("离线模型 (本机)") {
            TranslationStore.setEngine(this, EngineChoice.OFFLINE)
            refreshState()
        }
        onlineTab = segmentTab("在线 API (流式)") {
            TranslationStore.setEngine(this, EngineChoice.ONLINE)
            refreshState()
        }
        engineTrack.addView(offlineTab, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        engineTrack.addView(onlineTab, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        engineCard.addView(engineTrack)

        // Offline direction selector (explicit en->zh or ja->zh)
        directionSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        directionSection.addView(label("离线方向", C_TEXT_MUTED, 12f).apply {
            setPadding(0, 0, 0, dp(6))
        })
        val dirTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(C_BG, 10f, C_BORDER, 1f)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        dirEnZhTab = segmentTab("英 → 中") { TranslationStore.setDirection(this, "en->zh"); refreshState() }
        dirJaZhTab = segmentTab("日 → 中") { TranslationStore.setDirection(this, "ja->zh"); refreshState() }
        dirTrack.addView(dirEnZhTab, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        dirTrack.addView(dirJaZhTab, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        directionSection.addView(dirTrack)
        engineCard.addView(directionSection)

        // Online section: free source -> target language selector + API summary card
        onlineSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        onlineSection.addView(label("翻译方向（任意互译）", C_TEXT_MUTED, 12f).apply {
            setPadding(0, 0, 0, dp(6))
        })
        val pairRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        onlineSrcBtn = pillButton(
            text = "自动识别 ▾",
            fillHex = C_BG,
            textHex = C_TEXT,
            strokeHex = C_BORDER_STRONG,
            heightDp = 40,
            radiusDp = 10f,
            sp = 13f,
            bold = true,
        ) {
            showLanguagePicker("选择源语言", TranslationStore.onlineSourceOptions, TranslationStore.onlineSourceLanguage) { code ->
                TranslationStore.setOnlineLanguages(this, code, TranslationStore.onlineTargetLanguage)
                refreshState()
            }
        }
        onlineSwapBtn = pillButton(
            text = "⇄",
            fillHex = C_SURFACE_ALT,
            textHex = C_ACCENT,
            strokeHex = C_BORDER_STRONG,
            heightDp = 40,
            radiusDp = 10f,
            sp = 15f,
            bold = true,
        ) {
            val src = TranslationStore.onlineSourceLanguage
            val dst = TranslationStore.onlineTargetLanguage
            if (src == "auto") {
                Toast.makeText(this, "先选择具体源语言即可一键互换", Toast.LENGTH_SHORT).show()
                return@pillButton
            }
            TranslationStore.setOnlineLanguages(this, dst, src)
            refreshState()
        }
        onlineDstBtn = pillButton(
            text = "中文 ▾",
            fillHex = C_BG,
            textHex = C_ACCENT,
            strokeHex = C_ACCENT_BORDER,
            heightDp = 40,
            radiusDp = 10f,
            sp = 13f,
            bold = true,
        ) {
            showLanguagePicker("选择目标语言", TranslationStore.onlineTargetOptions, TranslationStore.onlineTargetLanguage) { code ->
                TranslationStore.setOnlineLanguages(this, TranslationStore.onlineSourceLanguage, code)
                refreshState()
            }
        }
        pairRow.addView(onlineSrcBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        pairRow.addView(onlineSwapBtn, LinearLayout.LayoutParams(dp(44), WRAP_CONTENT).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        })
        pairRow.addView(onlineDstBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        onlineSection.addView(pairRow)

        onlineSummaryBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(C_BG, 11f, C_BORDER, 1f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { showOnlineConfigDialog() }
        }
        val onlineTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        onlineSummaryTitle = label("", C_TEXT, 13f, bold = true)
        onlineTop.addView(onlineSummaryTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        onlineTop.addView(label("修改 ›", C_ACCENT, 12f, bold = true))
        onlineSummarySub = label("", C_TEXT_MUTED, 11.5f).apply {
            setPadding(0, dp(3), 0, 0)
        }
        onlineSummaryBox.addView(onlineTop)
        onlineSummaryBox.addView(onlineSummarySub)
        onlineSection.addView(onlineSummaryBox)
        engineCard.addView(onlineSection)
        root.addView(engineCard)

        // Permissions Card (compact rows with pill status badges)
        val permCard = card(padV = 14)
        val permHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        permHeader.addView(label("运行权限", C_TEXT, 14f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        permCountView = label("0 / 4 已就绪", C_TEXT_MUTED, 12f)
        permHeader.addView(permCountView)
        permCard.addView(permHeader)
        permList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        permCard.addView(permList)
        root.addView(permCard)

        // Packs & Diagnostics Card
        val infoCard = card(padV = 14)
        val infoHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        infoHeader.addView(label("离线模型 & 缓存", C_TEXT, 14f, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        clearCacheBtn = label("清空缓存", C_TEXT_SECONDARY, 11.5f, bold = true).apply {
            background = shape(C_SURFACE_ALT, 8f, C_BORDER_STRONG, 0.9f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                TranslationCache.shared(this@MainActivity).clear()
                Toast.makeText(this@MainActivity, "缓存已清空", Toast.LENGTH_SHORT).show()
                refreshState()
            }
        }
        infoHeader.addView(clearCacheBtn)
        infoCard.addView(infoHeader)

        packRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        infoCard.addView(packRow)
        packStatusText = label("", C_VIOLET, 12f).apply {
            setPadding(0, dp(4), 0, dp(4))
            visibility = View.GONE
        }
        infoCard.addView(packStatusText)

        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor(C_BORDER))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
        }
        infoCard.addView(divider)

        summaryView = label(TranslationStore.lastSummary, C_TEXT_MUTED, 12f).apply {
            typeface = Typeface.MONOSPACE
            setLineSpacing(dpf(2f), 1f)
        }
        infoCard.addView(summaryView)
        root.addView(infoCard)

        return ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(C_BG))
            isVerticalScrollBarEnabled = false
            addView(root)
        }
    }

    private fun refreshState() {
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yEnabled = CaptureAccessibilityService.isEnabledInSettings(this)
        val a11yLive = CaptureAccessibilityService.isConnected
        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        val checks = ArrayList<PermItem>(4)
        checks.add(PermItem("悬浮窗权限", overlayOk) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        checks.add(PermItem("无障碍服务已开启", a11yEnabled) {
            startActivity(CaptureAccessibilityService.settingsIntent())
        })
        checks.add(PermItem("无障碍服务运行中", a11yLive) {
            startActivity(CaptureAccessibilityService.settingsIntent())
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checks.add(PermItem("通知权限", notifOk) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            })
        }

        val okCount = checks.count { it.ok }
        val allReady = okCount == checks.size
        readyPill.text = if (allReady) "● 已就绪" else "● 待授权"
        readyPill.setTextColor(Color.parseColor(if (allReady) C_ACCENT else C_WARN))
        readyPill.background = shape(
            if (allReady) C_ACCENT_DIM else C_WARN_DIM,
            20f,
            if (allReady) C_ACCENT_BORDER else C_WARN_BORDER,
            0.9f,
        )
        permCountView.text = "$okCount / ${checks.size} 已就绪"
        permCountView.setTextColor(Color.parseColor(if (allReady) C_ACCENT else C_WARN))
        renderPermRows(checks)

        val isOffline = TranslationStore.engineChoice == EngineChoice.OFFLINE
        styleSegment(offlineTab, isOffline, C_VIOLET_DIM, C_VIOLET_BORDER, "#E2DCFF")
        styleSegment(onlineTab, !isOffline, C_ACCENT_DIM, C_ACCENT_BORDER, C_ACCENT)
        directionSection.visibility = if (isOffline) View.VISIBLE else View.GONE
        onlineSection.visibility = if (isOffline) View.GONE else View.VISIBLE

        styleSegment(dirEnZhTab, TranslationStore.preferredDirection != "ja->zh", C_SURFACE_ALT, C_BORDER_STRONG, C_TEXT)
        styleSegment(dirJaZhTab, TranslationStore.preferredDirection == "ja->zh", C_SURFACE_ALT, C_BORDER_STRONG, C_TEXT)

        onlineSrcBtn.text = "${TranslationStore.languageLabel(TranslationStore.onlineSourceLanguage)} ▾"
        onlineDstBtn.text = "${TranslationStore.languageLabel(TranslationStore.onlineTargetLanguage)} ▾"
        onlineSwapBtn.alpha = if (TranslationStore.onlineSourceLanguage == "auto") 0.45f else 1f

        val matchedPreset = TranslationStore.presets.firstOrNull {
            TranslationStore.baseUrl.startsWith(it.baseUrl.trimEnd('/'))
        }
        val vendorName = matchedPreset?.name ?: "自定义接口"
        onlineSummaryTitle.text = "$vendorName · ${TranslationStore.model}"
        onlineSummarySub.text = if (TranslationStore.hasApiKey()) {
            "密钥已保存 · 流式逐块渲染"
        } else {
            "尚未填入 API Key，点击配置"
        }
        onlineSummarySub.setTextColor(Color.parseColor(if (TranslationStore.hasApiKey()) C_TEXT_MUTED else C_WARN))

        val running = OverlayService.isRunning
        if (running) {
            bubbleBtn.text = "■  停止悬浮球"
            bubbleBtn.setTextColor(Color.parseColor(C_DANGER))
            bubbleBtn.background = shape(C_DANGER_DIM, 12f, C_DANGER_BORDER, 1f)
        } else {
            bubbleBtn.text = "●  启动悬浮球"
            bubbleBtn.setTextColor(Color.parseColor("#062024"))
            bubbleBtn.background = shape(C_ACCENT, 12f)
        }

        renderPackBadges()
        val cacheSize = TranslationCache.shared(this).size
        clearCacheBtn.text = "清空缓存 ($cacheSize)"
        summaryView.text = TranslationStore.lastSummary
    }

    private data class PermItem(val title: String, val ok: Boolean, val onClick: () -> Unit)

    private fun renderPermRows(items: List<PermItem>) {
        permList.removeAllViews()
        items.forEachIndexed { idx, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(10), dp(2), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener { item.onClick() }
            }
            val dot = View(this).apply {
                background = shape(if (item.ok) C_ACCENT else C_WARN, 4f)
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(10) })
            row.addView(
                label(item.title, if (item.ok) C_TEXT_SECONDARY else C_TEXT, 13f),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            val badge = label(
                if (item.ok) "已开启" else "去开启",
                if (item.ok) C_TEXT_SUBTLE else C_WARN,
                11f,
                bold = !item.ok,
            ).apply {
                background = if (item.ok) {
                    shape(C_BG, 8f, C_BORDER, 0.8f)
                } else {
                    shape(C_WARN_DIM, 8f, C_WARN_BORDER, 0.9f)
                }
                setPadding(dp(9), dp(3), dp(9), dp(3))
            }
            row.addView(badge)
            permList.addView(row)
            if (idx < items.lastIndex) {
                permList.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor(C_BORDER_SOFT))
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1)
                })
            }
        }
    }

    private fun renderPackBadges() {
        val installed = Ct2PackManager.scan(this)
        packRow.removeAllViews()
        if (installed.isEmpty()) {
            packStatusText.text = "内置模型解压中或未打包"
            packStatusText.visibility = View.VISIBLE
            return
        }
        packStatusText.visibility = View.GONE
        packRow.addView(label("已就绪", C_TEXT_MUTED, 12f).apply {
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
        })
        installed.forEach { pack ->
            val chip = label("${pack.id} · int8", "#C8BEFF", 11f, bold = true).apply {
                background = shape(C_VIOLET_DIM, 8f, C_VIOLET_BORDER, 0.9f)
                setPadding(dp(9), dp(4), dp(9), dp(4))
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                }
            }
            packRow.addView(chip)
        }
    }

    private fun styleSegment(
        tab: TextView,
        selected: Boolean,
        activeBg: String,
        activeStroke: String,
        activeText: String,
    ) {
        if (selected) {
            tab.background = shape(activeBg, 8f, activeStroke, 0.9f)
            tab.setTextColor(Color.parseColor(activeText))
            tab.typeface = Typeface.DEFAULT_BOLD
        } else {
            tab.background = null
            tab.setTextColor(Color.parseColor(C_TEXT_MUTED))
            tab.typeface = Typeface.DEFAULT
        }
    }

    private fun styledInput(hintText: String, initial: String, isPassword: Boolean = false): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(Color.parseColor(C_TEXT_SUBTLE))
            setTextColor(Color.parseColor(C_TEXT))
            setText(initial)
            textSize = 13.5f
            isSingleLine = true
            if (isPassword) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            background = shape(C_BG, 10f, C_BORDER_STRONG, 1f)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            setOnFocusChangeListener { v, hasFocus ->
                v.background = shape(C_BG, 10f, if (hasFocus) C_ACCENT else C_BORDER_STRONG, if (hasFocus) 1.3f else 1f)
            }
        }

    private fun showLanguagePicker(
        title: String,
        options: List<com.screenlens.v2.translate.LanguageOption>,
        selectedCode: String,
        onPick: (String) -> Unit,
    ) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(14))
            background = shape(C_SURFACE, 20f, C_BORDER_STRONG, 1f)
        }
        container.addView(label(title, C_TEXT, 16f, bold = true).apply {
            setPadding(dp(4), 0, dp(4), dp(10))
        })

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        options.forEach { opt ->
            val selected = opt.code == selectedCode
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = if (selected) shape(C_ACCENT_DIM, 10f, C_ACCENT_BORDER, 0.9f) else shape(C_BG, 10f, C_BORDER, 0.6f)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    onPick(opt.code)
                    dialog.dismiss()
                }
            }
            row.addView(
                label(opt.label, if (selected) C_ACCENT else C_TEXT, 14f, bold = selected),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            row.addView(label(opt.code, if (selected) C_ACCENT else C_TEXT_SUBTLE, 12f))
            listBox.addView(row)
        }
        container.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
        })
        dialog.show()
    }

    private fun showOnlineConfigDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(18))
            background = shape(C_SURFACE, 20f, C_BORDER_STRONG, 1f)
        }

        container.addView(label("配置在线 API", C_TEXT, 18f, bold = true))
        container.addView(label("选择厂商自动填入地址与模型，只需粘贴密钥", C_TEXT_MUTED, 12f).apply {
            setPadding(0, dp(4), 0, dp(12))
        })

        val keyInput = styledInput(
            hintText = if (TranslationStore.hasApiKey()) "已保存密钥（留空保持不变）" else "sk-...",
            initial = "",
            isPassword = true,
        )
        val urlInput = styledInput("https://api.deepseek.com/v1", TranslationStore.baseUrl)
        val modelInput = styledInput("deepseek-chat", TranslationStore.model)

        val presetButtons = ArrayList<Pair<String, TextView>>()
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(14))
        }
        fun highlightPreset(activeUrl: String) {
            for ((url, b) in presetButtons) {
                val active = activeUrl.startsWith(url.trimEnd('/'))
                b.background = shape(
                    if (active) C_ACCENT_DIM else C_BG,
                    18f,
                    if (active) C_ACCENT else C_BORDER_STRONG,
                    1f,
                )
                b.setTextColor(Color.parseColor(if (active) C_ACCENT else C_TEXT_SECONDARY))
                b.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }
        TranslationStore.presets.forEach { preset ->
            val chip = TextView(this).apply {
                text = preset.name
                textSize = 11.5f
                setPadding(dp(9), dp(6), dp(9), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    urlInput.setText(preset.baseUrl)
                    modelInput.setText(preset.model)
                    highlightPreset(preset.baseUrl)
                    keyInput.requestFocus()
                }
            }
            presetButtons.add(preset.baseUrl to chip)
            chipRow.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = dp(5)
            })
        }
        highlightPreset(TranslationStore.baseUrl)
        container.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        fun addField(caption: String, input: EditText, bottomGap: Int = 10) {
            container.addView(label(caption, C_TEXT_SECONDARY, 12f, bold = true).apply {
                setPadding(dp(2), 0, 0, dp(5))
            })
            container.addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(bottomGap)
            })
        }
        addField("API Key", keyInput)
        addField("接口地址 (Base URL)", urlInput)
        addField("模型名称 (Model)", modelInput, bottomGap = 16)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val footer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        footer.addView(
            pillButton("取消", C_SURFACE_ALT, C_TEXT_SECONDARY, C_BORDER_STRONG, heightDp = 42, radiusDp = 10f, sp = 14f, bold = false) {
                dialog.dismiss()
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
        )
        footer.addView(
            pillButton("保存配置", C_ACCENT, "#062024", heightDp = 42, radiusDp = 10f, sp = 14f, bold = true) {
                TranslationStore.saveOnlineConfig(
                    this,
                    urlInput.text.toString(),
                    keyInput.text.toString(),
                    modelInput.text.toString(),
                )
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                refreshState()
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        container.addView(footer)
        dialog.show()
    }

    companion object {
        private const val C_BG = "#0B1019"
        private const val C_SURFACE = "#131A26"
        private const val C_SURFACE_ALT = "#1B2434"
        private const val C_BORDER = "#212B3D"
        private const val C_BORDER_SOFT = "#1B2434"
        private const val C_BORDER_STRONG = "#2E3B52"
        private const val C_TEXT = "#ECF2F8"
        private const val C_TEXT_SECONDARY = "#CBD5E1"
        private const val C_TEXT_MUTED = "#94A3B8"
        private const val C_TEXT_SUBTLE = "#64748B"

        private const val C_ACCENT = "#3BE0CE"
        private const val C_ACCENT_DIM = "#112D32"
        private const val C_ACCENT_BORDER = "#247A74"

        private const val C_VIOLET = "#8B7CFF"
        private const val C_VIOLET_DIM = "#1E1B33"
        private const val C_VIOLET_BORDER = "#4F468C"

        private const val C_WARN = "#F59E0B"
        private const val C_WARN_DIM = "#2C2210"
        private const val C_WARN_BORDER = "#6B4F1B"

        private const val C_DANGER = "#F87171"
        private const val C_DANGER_DIM = "#2A151B"
        private const val C_DANGER_BORDER = "#5C2630"
    }
}
