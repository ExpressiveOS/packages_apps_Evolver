/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.quicksettings

import android.content.ContentResolver
import android.os.UserHandle
import android.provider.Settings
import android.util.Base64
import android.util.Log
import java.nio.charset.StandardCharsets
import org.expressiveos.settings.preferences.QSTileIconShapes
import org.json.JSONObject

/**
 * Clean-room cross-process settings sync and share-code codec bridging Expressive Studio
 * preferences 1:1 with SystemUI's reactive QS Look Studio schema (`EosQsThemeCodec`).
 */
object EosQsStudioSync {

    private const val TAG = "EosQsStudioSync"
    const val SCHEMA_VERSION = 1
    const val MAX_PAYLOAD_CHARS = 16_384
    const val MAX_SETTINGS_SPEC_CHARS = 4_096
    private const val MAX_TILE_SPAN_ENTRIES = 64
    private const val MAX_TILE_SPEC_KEY_CHARS = 80
    private const val MAX_NAME_CHARS = 40
    private const val SHARE_CODE_PREFIX = "eosqs1:"

    private const val PRESET_EXPRESSIVE = 0
    private const val PRESET_CLASSIC = 1
    private const val PRESET_LIQUID_GLASS = 2
    private const val PRESET_BENTO = 3
    private const val PRESET_BLUEPRINT = 4
    private const val PRESET_SOFT_TONAL = 5

    private const val VOLUME_MODE_OFF = 0
    private const val VOLUME_MODE_DEFAULT_BELOW = 3

    private val CONTROL_AND_BIDI_REGEX =
        Regex("[\\p{Cc}\\p{Cf}\u202A-\u202E\u2066-\u2069]")
    private val WHITESPACE_REGEX = Regex("\\s+")

    private val RECOGNIZED_SEMANTIC_KEYS = setOf(
        "preset",
        "columnsOverride",
        "columns",
        "tileHeightDp",
        "activeCornerPercent",
        "activeCorner",
        "inactiveCornerPercent",
        "inactiveCorner",
        "fillStyle",
        "iconShapeKey",
        "iconShape",
        "labelMode",
        "showVolumeSlider",
        "showVolume",
        "brightnessSliderAtTop",
        "brightnessTop",
        "tileSpans",
        "customChrome",
    )

    internal data class PresetDefaults(
        val columnsOverride: Int?,
        val tileHeightDp: Int,
        val activeCornerPercent: Int,
        val inactiveCornerPercent: Int,
        val fillStyle: String,
        val iconShapeKey: String,
        val labelMode: String,
        val customChrome: Boolean,
    )

    internal fun defaultsForPreset(presetId: Int): PresetDefaults =
        when (presetId) {
            PRESET_CLASSIC -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 72,
                activeCornerPercent = 50,
                inactiveCornerPercent = 50,
                fillStyle = "solid_accent",
                iconShapeKey = "circle",
                labelMode = "below",
                customChrome = true,
            )
            PRESET_LIQUID_GLASS -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 72,
                activeCornerPercent = 36,
                inactiveCornerPercent = 36,
                fillStyle = "glass",
                iconShapeKey = "squircle",
                labelMode = "inside",
                customChrome = true,
            )
            PRESET_BENTO -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 76,
                activeCornerPercent = 24,
                inactiveCornerPercent = 24,
                fillStyle = "tonal_container",
                iconShapeKey = "four_sided_cookie",
                labelMode = "inside",
                customChrome = true,
            )
            PRESET_BLUEPRINT -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 70,
                activeCornerPercent = 22,
                inactiveCornerPercent = 22,
                fillStyle = "outline",
                iconShapeKey = "square",
                labelMode = "inside",
                customChrome = true,
            )
            PRESET_SOFT_TONAL -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 74,
                activeCornerPercent = 36,
                inactiveCornerPercent = 36,
                fillStyle = "tonal_container",
                iconShapeKey = "seven_sided_cookie",
                labelMode = "inside",
                customChrome = true,
            )
            else -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 72,
                activeCornerPercent = 33,
                inactiveCornerPercent = 50,
                fillStyle = "solid_accent",
                iconShapeKey = "circle",
                labelMode = "inside",
                customChrome = false,
            )
        }

    @JvmStatic
    fun readCurrentPresetId(cr: ContentResolver): Int {
        val raw = runCatching {
            Settings.System.getStringForUser(
                cr,
                Settings.System.EOS_QS_PRESET,
                UserHandle.USER_CURRENT,
            )
        }.getOrNull()
        val parsed = raw?.trim()?.toIntOrNull()
        if (parsed != null && parsed in PRESET_EXPRESSIVE..PRESET_SOFT_TONAL) {
            return parsed
        }
        val legacyStyle = runCatching {
            Settings.System.getIntForUser(
                cr,
                Settings.System.QS_PANEL_STYLE,
                0,
                UserHandle.USER_CURRENT,
            )
        }.getOrDefault(0)
        return if (legacyStyle == 1) PRESET_CLASSIC else PRESET_EXPRESSIVE
    }

    @JvmStatic
    fun isVolumeSliderEnabled(cr: ContentResolver): Boolean {
        val mode = runCatching {
            Settings.System.getIntForUser(
                cr,
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                VOLUME_MODE_DEFAULT_BELOW,
                UserHandle.USER_CURRENT,
            )
        }.getOrDefault(VOLUME_MODE_DEFAULT_BELOW)
        return mode != VOLUME_MODE_OFF
    }

    @JvmStatic
    fun applyPreset(cr: ContentResolver, rawPresetId: Int) {
        val presetId = rawPresetId.coerceIn(PRESET_EXPRESSIVE, PRESET_SOFT_TONAL)
        val currentObj = buildResolvedSpecObject(cr)
        val preservedCols = optInt(currentObj, "columnsOverride")
        val showVolume = isVolumeSliderEnabled(cr)
        val brightnessTop = runCatching {
            Settings.Secure.getIntForUser(
                cr,
                Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
                0,
                UserHandle.USER_CURRENT,
            ) == 0
        }.getOrDefault(true)
        val preservedSpans = currentObj.optJSONObject("tileSpans")
        val def = defaultsForPreset(presetId).copy(columnsOverride = preservedCols)
        val obj = buildBoundedCanonicalJson(
            presetId = presetId,
            def = def,
            showVolume = showVolume,
            brightnessTop = brightnessTop,
            tileSpans = preservedSpans,
        )
        persistSpecObject(cr, obj, presetId, def)
    }

    @JvmStatic
    fun setVolumeSliderEnabled(cr: ContentResolver, enabled: Boolean) {
        val curMode = runCatching {
            Settings.System.getIntForUser(
                cr,
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                VOLUME_MODE_DEFAULT_BELOW,
                UserHandle.USER_CURRENT,
            )
        }.getOrDefault(VOLUME_MODE_DEFAULT_BELOW)
        val nextMode = if (enabled) {
            if (curMode == VOLUME_MODE_OFF) VOLUME_MODE_DEFAULT_BELOW else curMode
        } else {
            VOLUME_MODE_OFF
        }
        val rawSpec = runCatching {
            Settings.System.getStringForUser(
                cr,
                Settings.System.EOS_QS_THEME_SPEC,
                UserHandle.USER_CURRENT,
            )
        }.getOrNull()
        val parsedObj = if (!rawSpec.isNullOrBlank() && rawSpec.length <= MAX_PAYLOAD_CHARS) {
            parseJsonSafe(rawSpec)
        } else {
            null
        }
        val targetObj = if (parsedObj != null && hasRecognizedKey(parsedObj)) {
            val normalized = normalizeSpecObject(
                parsedObj,
                optInt(parsedObj, "preset") ?: PRESET_EXPRESSIVE,
            )
            normalized.put("showVolumeSlider", enabled)
            trimSpansToSpecCap(normalized)
        } else {
            val resolved = buildResolvedSpecObject(cr)
            resolved.put("showVolumeSlider", enabled)
            trimSpansToSpecCap(resolved)
        }
        putSystemStringSafe(cr, Settings.System.EOS_QS_THEME_SPEC, targetObj.toString())
        if (curMode != nextMode) {
            putSystemIntSafe(cr, Settings.System.QS_SHOW_VOLUME_SLIDER, nextMode)
        }
    }

    @JvmStatic
    fun exportCurrentShareCode(cr: ContentResolver): String {
        val obj = trimSpansToSpecCap(buildResolvedSpecObject(cr))
        val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
        return SHARE_CODE_PREFIX + Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
    }

    @JvmStatic
    fun importShareCode(cr: ContentResolver, rawCode: String?): Boolean {
        val clean = decodeShareCodeToCanonicalJson(rawCode) ?: return false
        val bounded = trimSpansToSpecCap(clean)
        val presetId = bounded.getInt("preset")
        val cols = optInt(bounded, "columnsOverride")
        val customChrome = bounded.optBoolean("customChrome", false)
        val def = PresetDefaults(
            columnsOverride = cols,
            tileHeightDp = bounded.getInt("tileHeightDp"),
            activeCornerPercent = bounded.getInt("activeCornerPercent"),
            inactiveCornerPercent = bounded.getInt("inactiveCornerPercent"),
            fillStyle = bounded.getString("fillStyle"),
            iconShapeKey = bounded.getString("iconShapeKey"),
            labelMode = bounded.getString("labelMode"),
            customChrome = customChrome,
        )
        val showVolume = bounded.getBoolean("showVolumeSlider")
        val brightnessTop = bounded.getBoolean("brightnessSliderAtTop")
        persistSpecObject(cr, bounded, presetId, def)

        val curVol = runCatching {
            Settings.System.getIntForUser(
                cr,
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                VOLUME_MODE_DEFAULT_BELOW,
                UserHandle.USER_CURRENT,
            )
        }.getOrDefault(VOLUME_MODE_DEFAULT_BELOW)
        if (!showVolume && curVol != VOLUME_MODE_OFF) {
            putSystemIntSafe(cr, Settings.System.QS_SHOW_VOLUME_SLIDER, VOLUME_MODE_OFF)
        } else if (showVolume && curVol == VOLUME_MODE_OFF) {
            putSystemIntSafe(cr, Settings.System.QS_SHOW_VOLUME_SLIDER, VOLUME_MODE_DEFAULT_BELOW)
        }
        val targetPos = if (brightnessTop) 0 else 1
        val curPos = runCatching {
            Settings.Secure.getIntForUser(
                cr,
                Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
                0,
                UserHandle.USER_CURRENT,
            )
        }.getOrDefault(0)
        if (curPos != targetPos) {
            putSecureIntSafe(cr, Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION, targetPos)
        }
        return true
    }

    internal fun decodeShareCodeToCanonicalJson(rawCode: String?): JSONObject? {
        if (rawCode == null || rawCode.length > MAX_PAYLOAD_CHARS) return null
        val trimmed = rawCode.trim()
        if (trimmed.isEmpty()) return null

        val jsonStr = if (trimmed.startsWith(SHARE_CODE_PREFIX, ignoreCase = true)) {
            val encoded = trimmed.substring(SHARE_CODE_PREFIX.length).trim()
            if (encoded.isEmpty() || encoded.length > MAX_PAYLOAD_CHARS) return null
            val decoded = try {
                Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP)
            } catch (_: IllegalArgumentException) {
                return null
            }
            if (decoded.isEmpty() || decoded.size > MAX_PAYLOAD_CHARS) return null
            String(decoded, StandardCharsets.UTF_8)
        } else if (trimmed.startsWith("{")) {
            trimmed
        } else {
            return null
        }

        if (jsonStr.length > MAX_PAYLOAD_CHARS) return null
        val obj = parseJsonSafe(jsonStr) ?: return null
        if (!hasRecognizedKey(obj)) return null
        return normalizeSpecObject(obj, PRESET_EXPRESSIVE)
    }

    internal fun buildBoundedCanonicalJson(
        presetId: Int,
        def: PresetDefaults,
        showVolume: Boolean,
        brightnessTop: Boolean,
        tileSpans: JSONObject? = null,
        name: String? = null,
    ): JSONObject {
        val obj = buildCanonicalJson(
            presetId = presetId,
            def = def,
            showVolume = showVolume,
            brightnessTop = brightnessTop,
            tileSpans = tileSpans,
            name = name,
        )
        return trimSpansToSpecCap(obj)
    }

    private fun trimSpansToSpecCap(obj: JSONObject): JSONObject {
        if (obj.toString().length <= MAX_SETTINGS_SPEC_CHARS) return obj
        val spansObj = obj.optJSONObject("tileSpans") ?: return obj
        val keys = ArrayList<String>()
        val it = spansObj.keys()
        while (it.hasNext()) keys.add(it.next())
        var idx = keys.size - 1
        while (idx >= 0 && obj.toString().length > MAX_SETTINGS_SPEC_CHARS) {
            spansObj.remove(keys[idx])
            if (spansObj.length() == 0) {
                obj.remove("tileSpans")
            }
            idx--
        }
        return obj
    }

    internal fun buildCanonicalJson(
        presetId: Int,
        def: PresetDefaults,
        showVolume: Boolean,
        brightnessTop: Boolean,
        tileSpans: JSONObject? = null,
        name: String? = null,
    ): JSONObject {
        val safePreset = presetId.coerceIn(PRESET_EXPRESSIVE, PRESET_SOFT_TONAL)
        val clampedHeight = def.tileHeightDp.coerceIn(56, 88)
        val clampedActive = def.activeCornerPercent.coerceIn(0, 50)
        val clampedInactive = def.inactiveCornerPercent.coerceIn(0, 50)
        val nonDefaultGeometry = safePreset != PRESET_EXPRESSIVE ||
            clampedHeight != 72 ||
            clampedActive != 33 ||
            clampedInactive != 50 ||
            def.fillStyle != "solid_accent" ||
            def.labelMode == "below"
        val customChrome = def.customChrome || nonDefaultGeometry

        val obj = JSONObject()
            .put("v", SCHEMA_VERSION)
            .put("preset", safePreset)
        if (def.columnsOverride != null) {
            obj.put("columnsOverride", def.columnsOverride.coerceIn(2, 5))
        }
        obj.put("tileHeightDp", clampedHeight)
            .put("activeCornerPercent", clampedActive)
            .put("inactiveCornerPercent", clampedInactive)
            .put("fillStyle", def.fillStyle)
            .put("iconShapeKey", def.iconShapeKey)
            .put("labelMode", def.labelMode)
            .put("showVolumeSlider", showVolume)
            .put("brightnessSliderAtTop", brightnessTop)
            .put("customChrome", customChrome)
        if (tileSpans != null && tileSpans.length() > 0) {
            obj.put("tileSpans", tileSpans)
        }
        val cleanName = sanitizeName(name)
        if (cleanName != null) {
            obj.put("name", cleanName)
        }
        return obj
    }

    private fun normalizeSpecObject(obj: JSONObject, fallbackPresetId: Int): JSONObject {
        val rawPreset = optInt(obj, "preset")
        val presetId = if (rawPreset != null && rawPreset in PRESET_EXPRESSIVE..PRESET_SOFT_TONAL) {
            rawPreset
        } else {
            fallbackPresetId.coerceIn(PRESET_EXPRESSIVE, PRESET_SOFT_TONAL)
        }
        val def = defaultsForPreset(presetId)

        val cols = if (obj.has("columnsOverride")) {
            optInt(obj, "columnsOverride")?.coerceIn(2, 5)
        } else if (obj.has("columns")) {
            optInt(obj, "columns")?.coerceIn(2, 5)
        } else {
            def.columnsOverride
        }
        val spanClampCols = cols ?: 5
        val height = (optInt(obj, "tileHeightDp") ?: def.tileHeightDp).coerceIn(56, 88)
        val activeC = (
            optInt(obj, "activeCornerPercent")
                ?: optInt(obj, "activeCorner")
                ?: def.activeCornerPercent
            ).coerceIn(0, 50)
        val inactiveC = (
            optInt(obj, "inactiveCornerPercent")
                ?: optInt(obj, "inactiveCorner")
                ?: def.inactiveCornerPercent
            ).coerceIn(0, 50)
        val fill = sanitizeFillStyle(optString(obj, "fillStyle"), def.fillStyle)
        val rawShape = optString(obj, "iconShapeKey") ?: optString(obj, "iconShape")
        val shape = if (rawShape != null && QSTileIconShapes.PATH_BY_KEY.containsKey(rawShape)) {
            rawShape
        } else {
            def.iconShapeKey
        }
        val labelMode = sanitizeLabelMode(optString(obj, "labelMode"), def.labelMode)
        val showVolume = optBool(obj, "showVolumeSlider")
            ?: optBool(obj, "showVolume")
            ?: true
        val brightnessTop = optBool(obj, "brightnessSliderAtTop")
            ?: optBool(obj, "brightnessTop")
            ?: true

        var cleanSpans: JSONObject? = null
        val spansObj = obj.optJSONObject("tileSpans")
        if (spansObj != null) {
            val outSpans = JSONObject()
            val keys = spansObj.keys()
            var count = 0
            while (keys.hasNext() && count < MAX_TILE_SPAN_ENTRIES) {
                val key = keys.next().trim()
                if (key.isEmpty() || key.length > MAX_TILE_SPEC_KEY_CHARS) continue
                val item = spansObj.optJSONObject(key) ?: continue
                val w = (optInt(item, "w") ?: continue).coerceIn(1, spanClampCols)
                val h = (optInt(item, "h") ?: 1).coerceIn(1, 2)
                outSpans.put(key, JSONObject().put("w", w).put("h", h))
                count++
            }
            if (outSpans.length() > 0) cleanSpans = outSpans
        }

        val explicitCustomChrome = optBool(obj, "customChrome")
        val customChrome = explicitCustomChrome ?: (
            ((obj.has("iconShapeKey") || obj.has("iconShape")) && shape != "circle") ||
                (obj.has("labelMode") && labelMode != "inside")
            )

        val resolvedDefs = PresetDefaults(
            cols, height, activeC, inactiveC, fill, shape, labelMode, customChrome,
        )
        return buildBoundedCanonicalJson(
            presetId = presetId,
            def = resolvedDefs,
            showVolume = showVolume,
            brightnessTop = brightnessTop,
            tileSpans = cleanSpans,
            name = optString(obj, "name"),
        )
    }

    private fun buildResolvedSpecObject(cr: ContentResolver): JSONObject {
        val presetId = readCurrentPresetId(cr)
        val def = defaultsForPreset(presetId)
        val rawSpec = runCatching {
            Settings.System.getStringForUser(
                cr,
                Settings.System.EOS_QS_THEME_SPEC,
                UserHandle.USER_CURRENT,
            )
        }.getOrNull()
        val parsed = if (!rawSpec.isNullOrBlank() && rawSpec.length <= MAX_PAYLOAD_CHARS) {
            parseJsonSafe(rawSpec)
        } else {
            null
        }
        if (parsed != null && hasRecognizedKey(parsed)) {
            return normalizeSpecObject(parsed, presetId)
        }
        val rawCols = runCatching {
            Settings.System.getStringForUser(
                cr,
                Settings.System.QS_TILES_COLUMNS,
                UserHandle.USER_CURRENT,
            )
        }.getOrNull()?.trim()?.toIntOrNull()?.takeIf { it in 2..5 }
        val shape = runCatching {
            Settings.System.getStringForUser(
                cr,
                Settings.System.QS_TILE_ICON_SHAPE,
                UserHandle.USER_CURRENT,
            )
        }.getOrNull()?.takeIf { QSTileIconShapes.PATH_BY_KEY.containsKey(it) } ?: def.iconShapeKey
        val hideLabel = runCatching {
            Settings.System.getIntForUser(
                cr,
                Settings.System.QS_TILE_LABEL_HIDE,
                0,
                UserHandle.USER_CURRENT,
            )
        }.getOrDefault(0) != 0
        val labelMode = if (hideLabel && presetId == PRESET_CLASSIC) "hidden" else def.labelMode
        val showVol = isVolumeSliderEnabled(cr)
        val brightnessTop = runCatching {
            Settings.Secure.getIntForUser(
                cr,
                Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
                0,
                UserHandle.USER_CURRENT,
            ) == 0
        }.getOrDefault(true)
        return buildBoundedCanonicalJson(
            presetId = presetId,
            def = def.copy(
                columnsOverride = rawCols,
                iconShapeKey = shape,
                labelMode = labelMode,
            ),
            showVolume = showVol,
            brightnessTop = brightnessTop,
        )
    }

    private fun persistSpecObject(
        cr: ContentResolver,
        obj: JSONObject,
        presetId: Int,
        def: PresetDefaults,
    ) {
        val bounded = trimSpansToSpecCap(obj)
        putSystemStringSafe(cr, Settings.System.EOS_QS_THEME_SPEC, bounded.toString())

        val curPreset = runCatching {
            Settings.System.getStringForUser(
                cr, Settings.System.EOS_QS_PRESET, UserHandle.USER_CURRENT,
            )
        }.getOrNull()?.trim()?.toIntOrNull()
        if (curPreset != presetId) {
            putSystemIntSafe(cr, Settings.System.EOS_QS_PRESET, presetId)
        }

        val targetStyle = if (presetId == PRESET_CLASSIC) 1 else 0
        val curStyle = runCatching {
            Settings.System.getIntForUser(
                cr, Settings.System.QS_PANEL_STYLE, 0, UserHandle.USER_CURRENT,
            )
        }.getOrDefault(0)
        if (curStyle != targetStyle) {
            putSystemIntSafe(cr, Settings.System.QS_PANEL_STYLE, targetStyle)
        }

        if (def.customChrome) {
            val curShape = runCatching {
                Settings.System.getStringForUser(
                    cr, Settings.System.QS_TILE_ICON_SHAPE, UserHandle.USER_CURRENT,
                )
            }.getOrNull()
            if (curShape != def.iconShapeKey) {
                putSystemStringSafe(cr, Settings.System.QS_TILE_ICON_SHAPE, def.iconShapeKey)
            }

            val targetHide = if (def.labelMode == "hidden") 1 else 0
            val curHide = runCatching {
                Settings.System.getIntForUser(
                    cr, Settings.System.QS_TILE_LABEL_HIDE, 0, UserHandle.USER_CURRENT,
                )
            }.getOrDefault(0)
            if (curHide != targetHide) {
                putSystemIntSafe(cr, Settings.System.QS_TILE_LABEL_HIDE, targetHide)
            }
        }

        if (def.columnsOverride != null) {
            val targetCols = def.columnsOverride.coerceIn(2, 5)
            val curCols = runCatching {
                Settings.System.getStringForUser(
                    cr, Settings.System.QS_TILES_COLUMNS, UserHandle.USER_CURRENT,
                )
            }.getOrNull()?.trim()?.toIntOrNull()
            if (curCols != targetCols) {
                putSystemIntSafe(cr, Settings.System.QS_TILES_COLUMNS, targetCols)
            }
        }
    }

    private fun putSystemIntSafe(cr: ContentResolver, key: String, value: Int) {
        runCatching {
            Settings.System.putIntForUser(cr, key, value, UserHandle.USER_CURRENT)
        }.onFailure { Log.w(TAG, "Failed writing system int $key", it) }
    }

    private fun putSystemStringSafe(cr: ContentResolver, key: String, value: String?) {
        runCatching {
            Settings.System.putStringForUser(cr, key, value, UserHandle.USER_CURRENT)
        }.onFailure { Log.w(TAG, "Failed writing system string $key", it) }
    }

    private fun putSecureIntSafe(cr: ContentResolver, key: String, value: Int) {
        runCatching {
            Settings.Secure.putIntForUser(cr, key, value, UserHandle.USER_CURRENT)
        }.onFailure { Log.w(TAG, "Failed writing secure int $key", it) }
    }

    private fun hasRecognizedKey(obj: JSONObject): Boolean {
        val keys = obj.keys()
        while (keys.hasNext()) {
            if (keys.next() in RECOGNIZED_SEMANTIC_KEYS) return true
        }
        return false
    }

    private fun parseJsonSafe(raw: String): JSONObject? {
        val t = raw.trim()
        if (!t.startsWith("{")) return null
        return try {
            JSONObject(t)
        } catch (_: Throwable) {
            null
        }
    }

    internal fun sanitizeName(raw: String?): String? {
        if (raw == null) return null
        val cleaned = raw
            .replace(WHITESPACE_REGEX, " ")
            .replace(CONTROL_AND_BIDI_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
        if (cleaned.isEmpty()) return null
        return cleaned.take(MAX_NAME_CHARS)
    }

    private fun sanitizeFillStyle(raw: String?, fallback: String): String =
        when (raw?.trim()?.lowercase()) {
            "solid_accent", "tonal_container", "outline", "glass" -> raw.trim().lowercase()
            else -> fallback
        }

    private fun sanitizeLabelMode(raw: String?, fallback: String): String =
        when (raw?.trim()?.lowercase()) {
            "inside", "below", "hidden" -> raw.trim().lowercase()
            else -> fallback
        }

    private fun optInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return when (val v = obj.opt(key)) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
    }

    private fun optBool(obj: JSONObject, key: String): Boolean? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return when (val v = obj.opt(key)) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> when {
                v.equals("true", ignoreCase = true) || v == "1" -> true
                v.equals("false", ignoreCase = true) || v == "0" -> false
                else -> null
            }
            else -> null
        }
    }

    private fun optString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.opt(key) as? String
    }
}
