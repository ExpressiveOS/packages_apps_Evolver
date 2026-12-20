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
 * Interactive preview card inside Expressive Studio and the What's New wizard demonstrating live
 * intra-window [View.setBackdropRenderEffect] Gaussian blur over a vivid gradient backdrop paired
 * with the clean-room iOS 27 flat frosted hairline AGSL shader, WCAG AA contrast floor, and touch
 * light pool.
 */
class LiquidGlassPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    companion object {
        private const val DEFAULT_BLUR_STRENGTH = 65
        private const val DEFAULT_REFRACTION = 45
        private const val DEFAULT_RIM_LIGHT = 55
        private const val DEFAULT_RIM_WIDTH_DP = 2
        private const val MIN_RIM_WIDTH_DP = 1
        private const val MAX_RIM_WIDTH_DP = 6
        private const val DEFAULT_DISPERSION = 25
        private const val DEFAULT_TINT = 20
        private const val CARD_CORNER_RADIUS_DP = 28f

        private const val DEFAULT_LIGHT_DIR_X = -0.4472136f
        private const val DEFAULT_LIGHT_DIR_Y = -0.8944272f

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
            uniform float uDensity;
            uniform float2 uLightDir;
            uniform float uRimLight;
            uniform float uRefraction;
            uniform float uDispersion;
            uniform float uTintAlpha;
            uniform float4 uTintColor;
            uniform float2 uTouchPos;
            uniform float uTouchAlpha;
            uniform float uIsLightTheme;
            uniform float uSuppressInteriorTint;

            half4 main(float2 fragCoord) {
                if (uResolution.x <= 1.0 || uResolution.y <= 1.0) {
                    return half4(0.0);
                }

                float2 halfSize = 0.5 * uResolution;
                float2 p = fragCoord - halfSize;

                float r = (p.x >= 0.0)
                    ? ((p.y >= 0.0) ? uRadii.z : uRadii.y)
                    : ((p.y >= 0.0) ? uRadii.w : uRadii.x);
                float maxR = 0.5 * min(uResolution.x, uResolution.y);
                r = clamp(r, 0.0, maxR);

                float2 q = abs(p) - halfSize + float2(r);
                float qMax = max(q.x, q.y);
                float2 qPos = max(q, float2(0.0));
                float dist = min(qMax, 0.0) + length(qPos) - r;

                float insideMask = 1.0 - smoothstep(-0.75, 0.75, dist);
                if (insideMask <= 0.001) {
                    return half4(0.0);
                }

                float depth = max(0.0, -dist);
                float rimW = max(1.0, min(uRimWidth, 0.35 * min(uResolution.x, uResolution.y)));
                if (depth > rimW && uTouchAlpha <= 0.001) {
                    if (uSuppressInteriorTint > 0.5) {
                        return half4(0.0);
                    }
                    float maxDim = max(uResolution.x, uResolution.y);
                    float planeSheen = 0.024 * clamp(dot(p / maxDim, uLightDir), -1.0, 1.0);
                    float sheetA = clamp(uTintAlpha + max(0.0, planeSheen), 0.0, 1.0) * insideMask;
                    if (sheetA <= 0.0001) {
                        return half4(0.0);
                    }
                    float sheenLift = clamp(max(0.0, planeSheen) * 8.0, 0.0, 0.25);
                    float3 sheetRgb = mix(uTintColor.rgb, float3(1.0), sheenLift);
                    return half4(half3(sheetRgb * sheetA), half(sheetA));
                }

                float2 signP = float2(p.x >= 0.0 ? 1.0 : -1.0, p.y >= 0.0 ? 1.0 : -1.0);
                float2 normal;
                float qLen = length(qPos);
                if (qLen > 0.0001) {
                    normal = (qPos / qLen) * signP;
                } else if (q.x > q.y) {
                    normal = float2(signP.x, 0.0);
                } else {
                    normal = float2(0.0, signP.y);
                }

                float safeDensity = max(1.0, uDensity);
                float rimWin = 1.0 - smoothstep(0.45 * rimW, rimW, depth);
                rimWin *= rimWin;
                float hairline = exp(-depth / max(1.0, (1.15 + 1.10 * uRefraction) * safeDensity)) * rimWin;
                float nDotL = dot(normal, uLightDir);
                float primaryFresnel = pow(max(0.0, nDotL), 1.35);
                float grazingBounce = pow(max(0.0, -nDotL), 2.10) * (0.20 + 0.28 * uRefraction);
                float specularGlint = pow(max(0.0, nDotL), 4.5) * (0.32 + 0.72 * uRefraction);

                float microEdge = exp(-depth / max(1.0, rimW * 0.65)) * rimWin;
                float rimGain = mix(0.90, 1.55, step(0.05, uRefraction));
                float rimEnergy = (
                    (0.24 + 0.82 * (primaryFresnel + grazingBounce)) * hairline
                        + specularGlint * hairline
                        + microEdge * uRefraction * 0.62 * (0.35 + 0.65 * primaryFresnel)
                ) * uRimLight * rimGain;

                float dispShift = 1.55 * safeDensity * uDispersion;
                float edgeR = exp(-max(0.0, depth - dispShift * 0.5) / max(1.0, rimW * 0.65)) * rimWin;
                float edgeB = exp(-(depth + dispShift * 0.5) / max(1.0, rimW * 0.65)) * rimWin;
                float dispMix = microEdge * uDispersion * (0.38 + 0.62 * (primaryFresnel + grazingBounce));
                float3 dispTint = float3(
                    mix(1.0, 1.0 + 0.42 * (edgeR - microEdge + 0.08), dispMix),
                    mix(1.0, 1.0 + 0.06 * (microEdge - edgeB), dispMix),
                    mix(1.0, 1.0 + 0.48 * (edgeB - edgeR + 0.10), dispMix)
                );

                float3 baseHighlight = mix(
                    float3(0.96, 0.98, 1.0), float3(1.0, 1.0, 1.0), uIsLightTheme);
                float lightThemeAtten = mix(1.0, 0.84, uIsLightTheme);
                float suppressTint = step(0.5, uSuppressInteriorTint);

                float touchRadius = max(36.0, 0.42 * min(uResolution.x, uResolution.y));
                float dTouch = length(fragCoord - uTouchPos);
                float gaussian = exp(-(dTouch * dTouch) / (2.0 * touchRadius * touchRadius * 0.25));
                float touchEnergy = gaussian * (0.14 + 0.34 * microEdge) * uTouchAlpha;

                float3 glowRgb = clamp(
                    baseHighlight * dispTint * (rimEnergy * lightThemeAtten + touchEnergy),
                    0.0,
                    1.0
                ) * insideMask;
                float glowA = clamp(max(glowRgb.r, max(glowRgb.g, glowRgb.b)), 0.0, 1.0);

                float maxDim = max(uResolution.x, uResolution.y);
                float planeSheen = 0.024 * clamp(dot(p / maxDim, uLightDir), -1.0, 1.0);
                float sheenLift = clamp(max(0.0, planeSheen) * 8.0, 0.0, 0.25);
                float3 tintRgb = mix(uTintColor.rgb, float3(1.0), sheenLift);
                float tintA = (1.0 - suppressTint)
                    * clamp(uTintAlpha + max(0.0, planeSheen), 0.0, 1.0) * insideMask;

                float3 outRgb = glowRgb + tintRgb * tintA * (1.0 - glowA);
                float outA = clamp(glowA + tintA * (1.0 - glowA), 0.0, 1.0);
                return half4(half3(outRgb), half(outA));
            }
        """
    }

    private val density = context.resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val powerManager = context.getSystemService(PowerManager::class.java)
    private val uiModeManager = context.getSystemService(UiModeManager::class.java)

    private var material = 0
    private var blurStrength = DEFAULT_BLUR_STRENGTH
    private var refraction = DEFAULT_REFRACTION
    private var rimLight = DEFAULT_RIM_LIGHT
    private var rimWidthDp = DEFAULT_RIM_WIDTH_DP
    private var dispersion = DEFAULT_DISPERSION
    private var tint = DEFAULT_TINT
    private var touchGlowEnabled = true
    private var disableBlurs = false
    private var wmBlurEnabled = true
    private var pureBlackDark = false
    private var isPowerSaveActive = false
    private var highContrastActive = false

    private var cachedBlurEffect: RenderEffect? = null
    private var lastCachedBlurRadius = -1f
    private var lastCachedMaterialMode = 0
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
            setShadowLayer(dp(4f), 0f, dp(1.5f), 0x66060A18)
        }
        innerText.addView(titleTextView)

        subtitleTextView.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setText(R.string.liquid_glass_preview_subtitle)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setShadowLayer(dp(3f), 0f, dp(1f), 0x59060A18)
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

    /** Immediately refreshes the preview card against current [Settings] values. */
    fun refreshFromSettings() {
        reloadFromSettings()
    }

    /**
     * Updates active material, blur strength, and rim light in memory without performing any
     * [Settings] binder reads, invalidating only when an effective visual input changed.
     */
    @JvmOverloads
    fun applyPreviewOverrides(
        overrideMaterial: Int,
        overrideBlurStrength: Int,
        overrideRimLight: Int,
        overridePureBlackActive: Boolean? = null,
    ) {
        val clampedMaterial = overrideMaterial.coerceIn(0, 2)
        val clampedBlur = overrideBlurStrength.coerceIn(0, 100)
        val clampedRim = overrideRimLight.coerceIn(0, 100)
        val nightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val nextPureBlackDark = if (overridePureBlackActive != null) {
            nightMode && overridePureBlackActive
        } else {
            pureBlackDark
        }
        if (
            material == clampedMaterial &&
            blurStrength == clampedBlur &&
            rimLight == clampedRim &&
            pureBlackDark == nextPureBlackDark
        ) {
            return
        }
        material = clampedMaterial
        blurStrength = clampedBlur
        rimLight = clampedRim
        pureBlackDark = nextPureBlackDark
        applyPreviewEffect()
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
            DEFAULT_BLUR_STRENGTH,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        refraction = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_REFRACTION,
            DEFAULT_REFRACTION,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        rimLight = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_RIM_LIGHT,
            DEFAULT_RIM_LIGHT,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        rimWidthDp = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_RIM_WIDTH,
            DEFAULT_RIM_WIDTH_DP,
            UserHandle.USER_CURRENT,
        ).coerceIn(MIN_RIM_WIDTH_DP, MAX_RIM_WIDTH_DP)
        dispersion = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_DISPERSION,
            DEFAULT_DISPERSION,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 100)
        tint = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_TINT,
            DEFAULT_TINT,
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

        val isLiquid = material == 2
        if (active) {
            val s = blurStrength.toFloat()
            val scale = (0.10f + 0.0115f * s + 0.000145f * s * s).coerceIn(0.10f, 2.70f)
            val materialBlurMultiplier = if (isLiquid) 0.65f else 1.42f
            val targetSaturation = if (isLiquid) 1.82f else 1.18f
            val blurRadius = (dp(22f) * scale * materialBlurMultiplier).coerceIn(1.5f, 112f)
            val materialModeKey = if (isLiquid) 2 else 1
            if (
                !lastCachedBlurActive ||
                lastCachedMaterialMode != materialModeKey ||
                abs(blurRadius - lastCachedBlurRadius) > 0.25f
            ) {
                cachedBlurEffect = runCatching {
                    val blur = RenderEffect.createBlurEffect(
                        blurRadius,
                        blurRadius,
                        Shader.TileMode.CLAMP,
                    )
                    val matrix = ColorMatrix().apply { setSaturation(targetSaturation) }
                    RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), blur)
                }.getOrNull()
                lastCachedBlurRadius = blurRadius
                lastCachedMaterialMode = materialModeKey
                lastCachedBlurActive = true
                glassCardView.setBackdropRenderEffect(cachedBlurEffect)
            }
        } else if (lastCachedBlurActive || cachedBlurEffect != null) {
            cachedBlurEffect = null
            lastCachedBlurRadius = -1f
            lastCachedMaterialMode = 0
            lastCachedBlurActive = false
            glassCardView.setBackdropRenderEffect(null)
        }

        val fillColor: Int
        val primaryInk: Int
        val subtitleInk: Int
        if (!active) {
            val cardBaseRgb = if (nightMode) 0xFF1D2230.toInt() else 0xFFF4F7FC.toInt()
            val solid = resolveContrastSafeCardColors(
                baseRgb = cardBaseRgb,
                lightPrimary = Color.WHITE,
                lightSubtitle = 0xFFE3E8F4.toInt(),
                darkPrimary = 0xFF1A1C1E.toInt(),
                darkSubtitle = 0xFF2C313A.toInt(),
                tintPercent = 100,
                minAlpha = 0xF2,
            )
            fillColor = solid.first
            primaryInk = solid.second
            subtitleInk = solid.third
        } else if (isLiquid) {
            // Crystal-clear optical Liquid Glass over the vivid jewel backdrop: low interior haze
            // so refracted shapes and colors shine through distinctly from matte Frosted acrylic.
            val blurFrac = blurStrength.coerceIn(0, 100) / 100f
            val tintFrac = tint.coerceIn(0, 100) / 100f
            val liquidAlpha = (0x18 + (blurFrac * 0x16) + (tintFrac * 0x1E))
                .roundToInt()
                .coerceIn(0x16, 0x4C)
            val liquidBase = if (nightMode) 0xFF141B30.toInt() else 0xFFEFF5FF.toInt()
            fillColor = ColorUtils.setAlphaComponent(liquidBase, liquidAlpha)
            primaryInk = Color.WHITE
            subtitleInk = 0xFFF0F4FF.toInt()
        } else {
            // Matte Frosted acrylic: milky/satin translucent sheet whose frost haze deepens visibly
            // as the user increases Frost depth.
            val blurFrac = blurStrength.coerceIn(0, 100) / 100f
            val tintFrac = tint.coerceIn(0, 100) / 100f
            val frostedAlpha = (0x4C + (blurFrac * 0x42) + (tintFrac * 0x1C))
                .roundToInt()
                .coerceIn(0x46, 0xAA)
            val frostedBase = if (nightMode) 0xFF262D42.toInt() else 0xFFF5F8FF.toInt()
            fillColor = ColorUtils.setAlphaComponent(frostedBase, frostedAlpha)
            if (!nightMode && frostedAlpha >= 0x86) {
                primaryInk = 0xFF141824.toInt()
                subtitleInk = 0xFF2B3245.toInt()
            } else {
                primaryInk = Color.WHITE
                subtitleInk = 0xFFE8EEFA.toInt()
            }
        }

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
        private val shapeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shapeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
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

            // Crisp high-contrast geometric shapes crossing the glass card boundary so Frost depth
            // visibly blurs sharp contours into velvety frost in real time.
            val pillRadius = dp(18f)
            shapeFillPaint.color = 0xEE36F1FF.toInt()
            canvas.save()
            canvas.rotate(-14f, cachedW * 0.22f, cachedH * 0.26f)
            canvas.drawRoundRect(
                cachedW * 0.04f,
                cachedH * 0.12f,
                cachedW * 0.42f,
                cachedH * 0.36f,
                pillRadius,
                pillRadius,
                shapeFillPaint,
            )
            canvas.restore()

            shapeFillPaint.color = 0xEEFFB732.toInt()
            canvas.drawCircle(cachedW * 0.83f, cachedH * 0.74f, dp(36f), shapeFillPaint)

            shapeFillPaint.color = 0xD8FF4FA3.toInt()
            canvas.save()
            canvas.rotate(18f, cachedW * 0.62f, cachedH * 0.38f)
            canvas.drawRoundRect(
                cachedW * 0.48f,
                cachedH * 0.20f,
                cachedW * 0.78f,
                cachedH * 0.44f,
                dp(16f),
                dp(16f),
                shapeFillPaint,
            )
            canvas.restore()

            shapeStrokePaint.strokeWidth = dp(2.5f)
            shapeStrokePaint.color = 0xCCFFFFFF.toInt()
            canvas.drawCircle(cachedW * 0.40f, cachedH * 0.68f, dp(26f), shapeStrokePaint)
            shapeStrokePaint.strokeWidth = dp(1.5f)
            shapeStrokePaint.color = 0x80FFFFFF.toInt()
            canvas.drawRoundRect(
                cachedW * 0.20f,
                cachedH * 0.52f,
                cachedW * 0.68f,
                cachedH * 0.84f,
                dp(14f),
                dp(14f),
                shapeStrokePaint,
            )
        }
    }

    private inner class GlassForegroundCard(context: Context) : FrameLayout(context) {
        var cardBgColor: Int = 0xE61D2230.toInt()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
        }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var cachedSheenShader: LinearGradient? = null
        private var cachedSheenW = -1f
        private var cachedSheenH = -1f
        private var cachedSheenAlpha = -1
        private var runtimeShader: RuntimeShader? = null
        private var shaderFailed = false

        init {
            setWillNotDraw(false)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val maxCorner = 0.5f * min(view.width.toFloat(), view.height.toFloat())
                    val corner = dp(CARD_CORNER_RADIUS_DP).coerceIn(0f, maxCorner)
                    outline.setRoundRect(0, 0, view.width, view.height, corner)
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 1f || h <= 1f) return
            val corner = min(dp(CARD_CORNER_RADIUS_DP), 0.5f * min(w, h))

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
            val safeDensity = if (density.isFinite()) density.coerceAtLeast(1f) else 1f
            val effectiveRimDp = if (isLiquid) {
                maxOf(rimWidthDp.toFloat(), 4.2f)
            } else {
                1.6f
            }
            val rimPx = (effectiveRimDp * safeDensity).coerceIn(1f, 0.35f * min(w, h))
            val rimFrac = (rimLight / 100f).coerceIn(0f, 1f)

            if (isLiquid && rimFrac > 0.01f) {
                // Glossy diagonal optical glass reflection across the upper-left lens face,
                // scaling directly with Specular rim to distinguish Liquid Glass from matte Frosted.
                val peakAlpha = (0x54 * rimFrac).roundToInt().coerceIn(0, 0x58)
                if (
                    cachedSheenShader == null ||
                    cachedSheenW != w ||
                    cachedSheenH != h ||
                    cachedSheenAlpha != peakAlpha
                ) {
                    val midAlpha = (peakAlpha * 0.34f).roundToInt()
                    cachedSheenShader = LinearGradient(
                        0f,
                        0f,
                        w * 0.72f,
                        h * 0.92f,
                        intArrayOf(
                            ColorUtils.setAlphaComponent(Color.WHITE, peakAlpha),
                            ColorUtils.setAlphaComponent(Color.WHITE, midAlpha),
                            Color.TRANSPARENT,
                        ),
                        floatArrayOf(0f, 0.38f, 0.78f),
                        Shader.TileMode.CLAMP,
                    )
                    cachedSheenW = w
                    cachedSheenH = h
                    cachedSheenAlpha = peakAlpha
                }
                sheenPaint.shader = cachedSheenShader
                canvas.drawRoundRect(0f, 0f, w, h, corner, corner, sheenPaint)
            } else if (!isLiquid && rimFrac > 0.01f) {
                // Matte Frosted satin inner perimeter keyline.
                borderPaint.strokeWidth = dp(1.1f)
                val satinAlpha = (0x66 * rimFrac).roundToInt().coerceIn(0, 0x6E)
                borderPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, satinAlpha)
                canvas.drawRoundRect(0.6f, 0.6f, w - 0.6f, h - 0.6f, corner, corner, borderPaint)
            }

            val effectiveRefraction = if (isLiquid) {
                maxOf(refraction, 70) / 100f
            } else {
                0f
            }
            val effectiveDispersion = if (isLiquid) {
                maxOf(dispersion, 60) / 100f
            } else {
                0f
            }
            val uniformsBound = runCatching {
                rt.setFloatUniform("uResolution", w, h)
                rt.setFloatUniform("uRadii", corner, corner, corner, corner)
                rt.setFloatUniform("uRimWidth", rimPx)
                rt.setFloatUniform("uDensity", safeDensity)
                rt.setFloatUniform("uLightDir", DEFAULT_LIGHT_DIR_X, DEFAULT_LIGHT_DIR_Y)
                rt.setFloatUniform("uRimLight", rimFrac)
                rt.setFloatUniform("uRefraction", effectiveRefraction)
                rt.setFloatUniform("uDispersion", effectiveDispersion)
                rt.setFloatUniform("uTintAlpha", 0f)
                rt.setFloatUniform("uTintColor", 1f, 1f, 1f, 1f)
                rt.setFloatUniform("uTouchPos", touchX.coerceIn(0f, w), touchY.coerceIn(0f, h))
                rt.setFloatUniform("uTouchAlpha", if (touchGlowEnabled) touchAlpha else 0f)
                rt.setFloatUniform("uIsLightTheme", isLight)
                rt.setFloatUniform("uSuppressInteriorTint", 1f)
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
}
