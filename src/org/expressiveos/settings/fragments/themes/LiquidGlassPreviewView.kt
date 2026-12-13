/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.themes

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.UserHandle
import android.provider.Settings
import android.util.AttributeSet
import android.util.TypedValue
import android.view.CrossWindowBlurListeners
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.android.settings.R
import java.util.function.Consumer
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive preview card inside Expressive Studio demonstrating live intra-window
 * [View.setBackdropRenderEffect] Gaussian blur over a vivid gradient backdrop paired with the
 * clean-room AGSL Liquid/Frosted glass rim shader, WCAG AA contrast floor, and touch light pool.
 */
class LiquidGlassPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = context.resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val powerManager = context.getSystemService(PowerManager::class.java)
    private val uiModeManager = context.getSystemService(UiModeManager::class.java)

    private var material = 0
    private var blurStrength = 50
    private var refraction = 50
    private var rimLight = 65
    private var rimWidthDp = 14
    private var dispersion = 40
    private var tint = 22
    private var touchGlowEnabled = true
    private var disableBlurs = false
    private var wmBlurEnabled = true
    private var pureBlackDark = false
    private var isPowerSaveActive = false
    private var highContrastActive = false

    private var cachedBlurEffect: RenderEffect? = null
    private var lastCachedBlurRadius = -1f
    private var lastCachedBlurActive = false

    private var touchX = 0f
    private var touchY = 0f
    private var touchAlpha = 0f
    private var powerReceiverRegistered = false
    private var wmBlurListenerRegistered = false
    private var contrastListenerRegistered = false

    private var backdropLinearShader: LinearGradient? = null
    private var orb1Shader: RadialGradient? = null
    private var orb2Shader: RadialGradient? = null
    private var orb3Shader: RadialGradient? = null

    private val backdropView = BackdropArtView(context)
    private val glassCardView = GlassForegroundCard(context)
    private val badgeTextView = TextView(context)
    private val titleTextView = TextView(context)
    private val subtitleTextView = TextView(context)

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            reloadFromSettings()
        }
    }

    private val powerSaveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            reloadFromSettings()
        }
    }

    private val wmBlurListener = Consumer<Boolean> { enabled ->
        wmBlurEnabled = enabled
        applyPreviewEffect()
    }

    private val contrastChangeListener = UiModeManager.ContrastChangeListener {
        reloadFromSettings()
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        val marginH = dp(24f).roundToInt()
        val marginV = dp(24f).roundToInt()

        addView(
            backdropView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )

        val innerText = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            val padH = dp(18f).roundToInt()
            val padV = dp(14f).roundToInt()
            setPadding(padH, padV, padH, padV)
        }

        badgeTextView.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(typeface, Typeface.BOLD)
            val pH = dp(10f).roundToInt()
            val pV = dp(3f).roundToInt()
            setPadding(pH, pV, pH, pV)
        }
        val badgeLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            bottomMargin = dp(6f).roundToInt()
        }
        innerText.addView(badgeTextView, badgeLp)

        titleTextView.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setText(R.string.liquid_glass_preview_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create(typeface, Typeface.BOLD)
        }
        innerText.addView(titleTextView)

        subtitleTextView.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setText(R.string.liquid_glass_preview_subtitle)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        innerText.addView(subtitleTextView)

        glassCardView.addView(
            innerText,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )

        val cardLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            setMargins(marginH, marginV, marginH, marginV)
        }
        addView(glassCardView, cardLp)

        reloadFromSettings()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val cr = context.contentResolver
        for (key in OBSERVED_SYSTEM_KEYS) {
            cr.registerContentObserver(
                Settings.System.getUriFor(key),
                false,
                settingsObserver,
                UserHandle.USER_ALL,
            )
        }
        cr.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.EOS_BLACK_THEME),
            false,
            settingsObserver,
            UserHandle.USER_ALL,
        )
        cr.registerContentObserver(
            Settings.Secure.getUriFor("berry_black_theme"),
            false,
            settingsObserver,
            UserHandle.USER_ALL,
        )
        cr.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_HIGH_TEXT_CONTRAST_ENABLED),
            false,
            settingsObserver,
            UserHandle.USER_ALL,
        )
        cr.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.DISABLE_WINDOW_BLURS),
            false,
            settingsObserver,
        )
        if (!wmBlurListenerRegistered && CrossWindowBlurListeners.CROSS_WINDOW_BLUR_SUPPORTED) {
            wmBlurListenerRegistered = runCatching {
                CrossWindowBlurListeners.getInstance()
                    .addListener(context.mainExecutor, wmBlurListener)
                true
            }.getOrDefault(false)
        }
        if (!contrastListenerRegistered) {
            contrastListenerRegistered = runCatching {
                uiModeManager?.addContrastChangeListener(
                    context.mainExecutor,
                    contrastChangeListener,
                )
                uiModeManager != null
            }.getOrDefault(false)
        }
        if (!powerReceiverRegistered) {
            runCatching {
                context.registerReceiver(
                    powerSaveReceiver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    Context.RECEIVER_NOT_EXPORTED,
                )
                powerReceiverRegistered = true
            }
        }
        reloadFromSettings()
    }

    override fun onDetachedFromWindow() {
        context.contentResolver.unregisterContentObserver(settingsObserver)
        if (wmBlurListenerRegistered) {
            runCatching { CrossWindowBlurListeners.getInstance().removeListener(wmBlurListener) }
            wmBlurListenerRegistered = false
        }
        if (contrastListenerRegistered) {
            runCatching { uiModeManager?.removeContrastChangeListener(contrastChangeListener) }
            contrastListenerRegistered = false
        }
        if (powerReceiverRegistered) {
            runCatching { context.unregisterReceiver(powerSaveReceiver) }
            powerReceiverRegistered = false
        }
        cachedBlurEffect = null
        lastCachedBlurRadius = -1f
        lastCachedBlurActive = false
        backdropView.setBackdropRenderEffect(null)
        glassCardView.setBackdropRenderEffect(null)
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!touchGlowEnabled || !isGlassActive()) {
            return super.onTouchEvent(event)
        }
        val localX = event.x - glassCardView.left
        val localY = event.y - glassCardView.top
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                touchX = localX
                touchY = localY
                touchAlpha = 1f
                glassCardView.invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touchAlpha = 0f
                glassCardView.invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun reloadFromSettings() {
        val cr = context.contentResolver
        material = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_MATERIAL,
            0,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 2)
        blurStrength = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_BLUR_STRENGTH,
            50,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        refraction = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_REFRACTION,
            50,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        rimLight = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_RIM_LIGHT,
            65,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        rimWidthDp = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_RIM_WIDTH,
            14,
            UserHandle.USER_CURRENT,
        ).coerceIn(4, 32)
        dispersion = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_DISPERSION,
            40,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        tint = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_TINT,
            22,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        touchGlowEnabled = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_TOUCH_GLOW,
            1,
            UserHandle.USER_CURRENT,
        ) != 0
        disableBlurs = Settings.Global.getInt(cr, Settings.Global.DISABLE_WINDOW_BLURS, 0) != 0
        wmBlurEnabled = if (CrossWindowBlurListeners.CROSS_WINDOW_BLUR_SUPPORTED) {
            runCatching { CrossWindowBlurListeners.getInstance().isCrossWindowBlurEnabled }
                .getOrDefault(true)
        } else {
            false
        }
        isPowerSaveActive = powerManager?.isPowerSaveMode == true

        val nightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val eosBlack = Settings.Secure.getIntForUser(
            cr,
            Settings.Secure.EOS_BLACK_THEME,
            0,
            UserHandle.USER_CURRENT,
        ) == 1
        val berryBlack = Settings.Secure.getIntForUser(
            cr,
            "berry_black_theme",
            0,
            UserHandle.USER_CURRENT,
        ) == 1
        pureBlackDark = nightMode && (eosBlack || berryBlack)
        val highTextContrast = Settings.Secure.getIntForUser(
            cr,
            Settings.Secure.ACCESSIBILITY_HIGH_TEXT_CONTRAST_ENABLED,
            0,
            UserHandle.USER_CURRENT,
        ) == 1
        val uiContrast = runCatching { uiModeManager?.contrast ?: 0f }.getOrDefault(0f)
        highContrastActive = highTextContrast || uiContrast >= 0.5f

        applyPreviewEffect()
    }

    private fun isGlassActive(): Boolean =
        material != 0 &&
            !disableBlurs &&
            wmBlurEnabled &&
            !isPowerSaveActive &&
            !pureBlackDark &&
            !highContrastActive

    private fun applyPreviewEffect() {
        val active = isGlassActive()
        val nightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val modeTextRes = when {
            pureBlackDark || disableBlurs || !wmBlurEnabled ||
                isPowerSaveActive || highContrastActive -> R.string.liquid_glass_material_solid
            material == 1 -> R.string.liquid_glass_material_frosted
            material == 2 -> R.string.liquid_glass_material_liquid
            else -> R.string.liquid_glass_material_solid
        }
        badgeTextView.setText(modeTextRes)
        val modeLabel = context.getString(modeTextRes)
        contentDescription = context.getString(
            R.string.liquid_glass_preview_a11y,
            modeLabel,
        )

        if (active) {
            val s = blurStrength.toFloat()
            val scale = (0.15f + 0.0105f * s + 0.00013f * s * s).coerceIn(0.15f, 2.5f)
            val blurRadius = (dp(20f) * scale).coerceIn(2f, 96f)
            if (!lastCachedBlurActive || abs(blurRadius - lastCachedBlurRadius) > 0.25f) {
                cachedBlurEffect = runCatching {
                    val blur = RenderEffect.createBlurEffect(
                        blurRadius,
                        blurRadius,
                        Shader.TileMode.CLAMP,
                    )
                    val matrix = ColorMatrix().apply { setSaturation(1.45f) }
                    RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), blur)
                }.getOrNull()
                lastCachedBlurRadius = blurRadius
                lastCachedBlurActive = true
                glassCardView.setBackdropRenderEffect(cachedBlurEffect)
            }
        } else if (lastCachedBlurActive || cachedBlurEffect != null) {
            cachedBlurEffect = null
            lastCachedBlurRadius = -1f
            lastCachedBlurActive = false
            glassCardView.setBackdropRenderEffect(null)
        }

        val cardBaseRgb = if (nightMode) 0xFF1D2230.toInt() else 0xFFF4F7FC.toInt()
        val desiredTintPct = if (active) tint else 100
        val (fillColor, primaryInk, subtitleInk) = resolveContrastSafeCardColors(
            baseRgb = cardBaseRgb,
            lightPrimary = Color.WHITE,
            lightSubtitle = 0xFFE3E8F4.toInt(),
            darkPrimary = 0xFF1A1C1E.toInt(),
            darkSubtitle = 0xFF2C313A.toInt(),
            tintPercent = desiredTintPct,
            minAlpha = if (active) 0x48 else 0xEB,
        )

        titleTextView.setTextColor(primaryInk)
        subtitleTextView.setTextColor(subtitleInk)
        badgeTextView.setTextColor(primaryInk)
        val badgeContrastPill = ColorUtils.setAlphaComponent(
            if (ColorUtils.calculateLuminance(primaryInk) > 0.5) {
                0xFF0B1020.toInt()
            } else {
                0xFFFFFFFF.toInt()
            },
            0x2E,
        )
        val badgeOverCard = ColorUtils.compositeColors(badgeContrastPill, fillColor)
        val badgeBg = if (worstCaseContrast(badgeOverCard, primaryInk) >= 4.5) {
            badgeContrastPill
        } else {
            Color.TRANSPARENT
        }
        badgeTextView.setBackgroundColor(badgeBg)

        glassCardView.cardBgColor = fillColor
        glassCardView.invalidate()
    }

    private fun resolveContrastSafeCardColors(
        baseRgb: Int,
        lightPrimary: Int,
        lightSubtitle: Int,
        darkPrimary: Int,
        darkSubtitle: Int,
        tintPercent: Int,
        minAlpha: Int,
    ): Triple<Int, Int, Int> {
        val floor = minAlpha.coerceIn(0x38, 0xFF)
        val frac = tintPercent.coerceIn(0, 100) / 100f
        var alpha = (floor + (frac * (0xE8 - floor))).roundToInt().coerceIn(floor, 0xFF)
        while (true) {
            val fill = ColorUtils.setAlphaComponent(baseRgb, alpha)
            val lightWorst = min(
                worstCaseContrast(fill, lightPrimary),
                worstCaseContrast(fill, lightSubtitle),
            )
            val darkWorst = min(
                worstCaseContrast(fill, darkPrimary),
                worstCaseContrast(fill, darkSubtitle),
            )
            if (lightWorst >= 4.5 && darkWorst >= 4.5) {
                return if (lightWorst >= darkWorst) {
                    Triple(fill, lightPrimary, lightSubtitle)
                } else {
                    Triple(fill, darkPrimary, darkSubtitle)
                }
            }
            if (lightWorst >= 4.5) return Triple(fill, lightPrimary, lightSubtitle)
            if (darkWorst >= 4.5) return Triple(fill, darkPrimary, darkSubtitle)
            if (alpha >= 0xFF) break
            alpha = minOf(0xFF, alpha + 8)
        }
        val opaque = ColorUtils.setAlphaComponent(baseRgb, 0xFF)
        val whiteC = ColorUtils.calculateContrast(Color.WHITE, opaque)
        val blackC = ColorUtils.calculateContrast(Color.BLACK, opaque)
        return if (whiteC >= blackC) {
            Triple(opaque, Color.WHITE, 0xFFE6EBF5.toInt())
        } else {
            Triple(opaque, Color.BLACK, 0xFF20242A.toInt())
        }
    }

    private fun worstCaseContrast(fill: Int, ink: Int): Double {
        if (Color.alpha(fill) >= 0xFE) {
            return ColorUtils.calculateContrast(ink, ColorUtils.setAlphaComponent(fill, 0xFF))
        }
        val overBlack = ColorUtils.compositeColors(fill, Color.BLACK)
        val overWhite = ColorUtils.compositeColors(fill, Color.WHITE)
        return min(
            ColorUtils.calculateContrast(ink, overBlack),
            ColorUtils.calculateContrast(ink, overWhite),
        )
    }

    private fun dp(value: Float): Float = value * density

    private inner class BackdropArtView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var cachedW = 0f
        private var cachedH = 0f

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) {
                backdropLinearShader = null
                orb1Shader = null
                orb2Shader = null
                orb3Shader = null
                return
            }
            val fw = w.toFloat()
            val fh = h.toFloat()
            cachedW = fw
            cachedH = fh
            backdropLinearShader = LinearGradient(
                0f,
                0f,
                fw,
                fh,
                intArrayOf(
                    0xFF2B2E83.toInt(),
                    0xFF6B3FA0.toInt(),
                    0xFFD94A8C.toInt(),
                    0xFFF28B50.toInt(),
                ),
                floatArrayOf(0f, 0.35f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
            orb1Shader = RadialGradient(
                fw * 0.22f,
                fh * 0.28f,
                fw * 0.38f,
                intArrayOf(0xCC5CE1E6.toInt(), 0x005CE1E6),
                null,
                Shader.TileMode.CLAMP,
            )
            orb2Shader = RadialGradient(
                fw * 0.78f,
                fh * 0.72f,
                fw * 0.42f,
                intArrayOf(0xCCFFD166.toInt(), 0x00FFD166),
                null,
                Shader.TileMode.CLAMP,
            )
            orb3Shader = RadialGradient(
                fw * 0.56f,
                fh * 0.22f,
                fw * 0.30f,
                intArrayOf(0x99FF6B9D.toInt(), 0x00FF6B9D),
                null,
                Shader.TileMode.CLAMP,
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val lin = backdropLinearShader ?: return
            bgPaint.shader = lin
            canvas.drawRect(0f, 0f, cachedW, cachedH, bgPaint)

            orbPaint.shader = orb1Shader
            canvas.drawCircle(cachedW * 0.22f, cachedH * 0.28f, cachedW * 0.38f, orbPaint)

            orbPaint.shader = orb2Shader
            canvas.drawCircle(cachedW * 0.78f, cachedH * 0.72f, cachedW * 0.42f, orbPaint)

            orbPaint.shader = orb3Shader
            canvas.drawCircle(cachedW * 0.56f, cachedH * 0.22f, cachedW * 0.30f, orbPaint)
        }
    }

    private inner class GlassForegroundCard(context: Context) : FrameLayout(context) {
        var cardBgColor: Int = 0xE61D2230.toInt()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
        }
        private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var runtimeShader: RuntimeShader? = null
        private var shaderFailed = false

        init {
            setWillNotDraw(false)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(22f))
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 1f || h <= 1f) return
            val corner = dp(22f)

            fillPaint.color = cardBgColor
            canvas.drawRoundRect(0f, 0f, w, h, corner, corner, fillPaint)

            if (!isGlassActive()) {
                borderPaint.color = 0x33FFFFFF
                canvas.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, corner, corner, borderPaint)
                return
            }

            val rt = obtainShader() ?: return
            val nightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val isLight = if (nightMode) 0f else 1f
            val isLiquid = material == 2
            val rimPx = (rimWidthDp * density).coerceIn(1f, 0.45f * min(w, h))

            val uniformsBound = runCatching {
                rt.setFloatUniform("uResolution", w, h)
                rt.setFloatUniform("uRadii", corner, corner, corner, corner)
                rt.setFloatUniform("uRimWidth", rimPx)
                rt.setFloatUniform("uLightDir", -0.4472136f, -0.8944272f)
                rt.setFloatUniform("uRimLight", rimLight / 100f)
                rt.setFloatUniform("uRefraction", if (isLiquid) refraction / 100f else 0f)
                rt.setFloatUniform("uDispersion", if (isLiquid) dispersion / 100f else 0f)
                rt.setFloatUniform("uTouchPos", touchX.coerceIn(0f, w), touchY.coerceIn(0f, h))
                rt.setFloatUniform("uTouchAlpha", if (touchGlowEnabled) touchAlpha else 0f)
                rt.setFloatUniform("uIsLightTheme", isLight)
            }.isSuccess
            if (!uniformsBound) {
                shaderFailed = true
                runtimeShader = null
                shaderPaint.shader = null
                borderPaint.color = 0x33FFFFFF
                canvas.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, corner, corner, borderPaint)
                return
            }

            shaderPaint.shader = rt
            canvas.drawRect(0f, 0f, w, h, shaderPaint)
        }

        private fun obtainShader(): RuntimeShader? {
            if (shaderFailed) return null
            val existing = runtimeShader
            if (existing != null) return existing
            val created = runCatching { RuntimeShader(PREVIEW_AGSL) }.getOrNull()
            if (created == null) {
                shaderFailed = true
            } else {
                runtimeShader = created
            }
            return created
        }
    }

    companion object {
        private val OBSERVED_SYSTEM_KEYS = listOf(
            Settings.System.EOS_GLASS_MATERIAL,
            Settings.System.EOS_GLASS_BLUR_STRENGTH,
            Settings.System.EOS_GLASS_REFRACTION,
            Settings.System.EOS_GLASS_RIM_LIGHT,
            Settings.System.EOS_GLASS_RIM_WIDTH,
            Settings.System.EOS_GLASS_DISPERSION,
            Settings.System.EOS_GLASS_TINT,
            Settings.System.EOS_GLASS_TILT_ENABLED,
            Settings.System.EOS_GLASS_TOUCH_GLOW,
        )

        private const val PREVIEW_AGSL = """
            uniform float2 uResolution;
            uniform float4 uRadii;
            uniform float uRimWidth;
            uniform float2 uLightDir;
            uniform float uRimLight;
            uniform float uRefraction;
            uniform float uDispersion;
            uniform float2 uTouchPos;
            uniform float uTouchAlpha;
            uniform float uIsLightTheme;

            half4 main(float2 fragCoord) {
                if (uResolution.x <= 1.0 || uResolution.y <= 1.0) return half4(0.0);
                float2 halfSize = 0.5 * uResolution;
                float2 p = fragCoord - halfSize;
                float r = clamp(uRadii.x, 0.0, 0.5 * min(uResolution.x, uResolution.y));
                float2 q = abs(p) - halfSize + float2(r);
                float dist = min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - r;
                float insideMask = 1.0 - smoothstep(-0.75, 0.75, dist);
                if (insideMask <= 0.001) return half4(0.0);

                float depth = max(0.0, -dist);
                float rimW = max(1.0, min(uRimWidth, 0.45 * min(uResolution.x, uResolution.y)));
                if (depth > rimW && uTouchAlpha <= 0.001) return half4(0.0);

                float2 signP = float2(p.x >= 0.0 ? 1.0 : -1.0, p.y >= 0.0 ? 1.0 : -1.0);
                float2 qPos = max(q, float2(0.0));
                float qLen = length(qPos);
                float2 normal = (qLen > 0.0001) ? ((qPos / qLen) * signP)
                    : ((q.x > q.y) ? float2(signP.x, 0.0) : float2(0.0, signP.y));

                float rimPhase = clamp(depth / rimW, 0.0, 1.0);
                float bevel = pow(1.0 - rimPhase, 2.0);
                float hairline = exp(-depth * 0.85);
                float nDotL = dot(normal, uLightDir);
                float primaryLight = pow(max(0.0, nDotL), 1.35);
                float bounceLight = pow(max(0.0, -nDotL), 2.2) * 0.28;
                float glint = pow(max(0.0, nDotL), 7.0) * (0.45 + 0.55 * uRefraction);
                float causticBand =
                    sin(rimPhase * 3.14159265) * (0.28 + 0.72 * abs(nDotL)) * uRefraction * 0.34;
                float rimEnergy =
                    ((0.14 + 0.86 * (primaryLight + bounceLight))
                        * bevel * (1.0 + 0.50 * uRefraction)
                        + glint * hairline
                        + causticBand) * uRimLight;

                float dispShift = 2.4 * uDispersion;
                float dR = max(0.0, depth - dispShift * 0.5);
                float tR = pow(clamp(1.0 - dR / rimW, 0.0, 1.0), 2.1);
                float tB = pow(clamp(1.0 - (depth + dispShift * 0.5) / rimW, 0.0, 1.0), 1.9);
                float dispMix = uDispersion * (0.35 + 0.65 * (primaryLight + bounceLight));
                float3 dispTint = float3(
                    mix(1.0, 1.0 + 0.34 * (tR - bevel + 0.12), dispMix),
                    mix(1.0, 1.0 + 0.06 * (bevel - tB), dispMix),
                    mix(1.0, 1.0 + 0.38 * (tB - tR + 0.14), dispMix)
                );

                float touchRadius = max(36.0, 0.42 * min(uResolution.x, uResolution.y));
                float dTouch = length(fragCoord - uTouchPos);
                float gaussian = exp(-(dTouch * dTouch) / (2.0 * touchRadius * touchRadius * 0.25));
                float touchEnergy = gaussian * (0.16 + 0.52 * bevel) * uTouchAlpha;

                float lightAtten = mix(1.0, 0.82, uIsLightTheme);
                float3 glowRgb = clamp(
                    dispTint * (rimEnergy * lightAtten + touchEnergy), 0.0, 1.0) * insideMask;
                float glowA = clamp(max(glowRgb.r, max(glowRgb.g, glowRgb.b)), 0.0, 1.0);
                return half4(half3(glowRgb), half(glowA));
            }
        """
    }
}
