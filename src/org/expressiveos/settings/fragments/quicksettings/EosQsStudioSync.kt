/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.quicksettings

import android.content.ContentResolver
import android.os.UserHandle
import android.provider.Settings
import android.util.Base64
import java.nio.charset.StandardCharsets
import org.expressiveos.settings.preferences.QSTileIconShapes
import org.json.JSONObject

/**
 * Clean-room cross-process settings sync and share-code codec bridging Expressive Studio
 * preferences 1:1 with SystemUI's reactive QS Look Studio schema (`EosQsThemeCodec`).
 */
object EosQsStudioSync {

    const val SCHEMA_VERSION = 1
    const val MAX_PAYLOAD_CHARS = 16_384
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
        Regex("[\\p{Cc}\\p{Cf}\\u202A-\\u202E\\u2066-\\u2069]")
    private val WHITESPACE_REGEX = Regex("\\s+")

    private val RECOGNIZED_KEYS = setOf(
        "v",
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
    )

    internal data class PresetDefaults(
        val columnsOverride: Int?,
        val tileHeightDp: Int,
        val activeCornerPercent: Int,
        val inactiveCornerPercent: Int,
        val fillStyle: String,
        val iconShapeKey: String,
        val labelMode: String,
    )

    private fun defaultsForPreset(presetId: Int): PresetDefaults =
        when (presetId) {
            PRESET_CLASSIC -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 72,
                activeCornerPercent = 50,
                inactiveCornerPercent = 50,
                fillStyle = "solid_accent",
                iconShapeKey = "circle",
                labelMode = "below",
            )
            PRESET_LIQUID_GLASS -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 72,
                activeCornerPercent = 36,
                inactiveCornerPercent = 50,
                fillStyle = "glass",
                iconShapeKey = "squircle",
                labelMode = "inside",
            )
            PRESET_BENTO -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 76,
                activeCornerPercent = 29,
                inactiveCornerPercent = 29,
                fillStyle = "tonal_container",
                iconShapeKey = "four_sided_cookie",
                labelMode = "inside",
            )
            PRESET_BLUEPRINT -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 70,
                activeCornerPercent = 22,
                inactiveCornerPercent = 22,
                fillStyle = "outline",
                iconShapeKey = "square",
                labelMode = "inside",
            )
            PRESET_SOFT_TONAL -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 74,
                activeCornerPercent = 38,
                inactiveCornerPercent = 50,
                fillStyle = "tonal_container",
                iconShapeKey = "seven_sided_cookie",
                labelMode = "inside",
            )
            else -> PresetDefaults(
                columnsOverride = null,
                tileHeightDp = 72,
                activeCornerPercent = 33,
                inactiveCornerPercent = 50,
                fillStyle = "solid_accent",
                iconShapeKey = "circle",
                labelMode = "inside",
            )
        }

    @JvmStatic
    fun readCurrentPresetId(cr: ContentResolver): Int {
        val raw = Settings.System.getStringForUser(
            cr,
            Settings.System.EOS_QS_PRESET,
            UserHandle.USER_CURRENT,
        )
        val parsed = raw?.trim()?.toIntOrNull()
        if (parsed != null && parsed in PRESET_EXPRESSIVE..PRESET_SOFT_TONAL) {
            return parsed
        }
        val legacyStyle = Settings.System.getIntForUser(
            cr,
            Settings.System.QS_PANEL_STYLE,
            0,
            UserHandle.USER_CURRENT,
        )
        return if (legacyStyle == 1) PRESET_CLASSIC else PRESET_EXPRESSIVE
    }

    @JvmStatic
    fun isVolumeSliderEnabled(cr: ContentResolver): Boolean {
        val mode = Settings.System.getIntForUser(
            cr,
            Settings.System.QS_SHOW_VOLUME_SLIDER,
            VOLUME_MODE_DEFAULT_BELOW,
            UserHandle.USER_CURRENT,
        )
        return mode != VOLUME_MODE_OFF
    }

    @JvmStatic
    fun applyPreset(cr: ContentResolver, rawPresetId: Int) {
        val presetId = rawPresetId.coerceIn(PRESET_EXPRESSIVE, PRESET_SOFT_TONAL)
        val showVolume = isVolumeSliderEnabled(cr)
        val brightnessTop = Settings.Secure.getIntForUser(
            cr,
            Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
            0,
            UserHandle.USER_CURRENT,
        ) == 0
        val def = defaultsForPreset(presetId)
        val obj = buildCanonicalJson(
            presetId = presetId,
            def = def,
            showVolume = showVolume,
            brightnessTop = brightnessTop,
        )
        persistSpecObject(cr, obj, presetId, def, clearColumnsIfNull = true)
    }

    @JvmStatic
    fun setVolumeSliderEnabled(cr: ContentResolver, enabled: Boolean) {
        val curMode = Settings.System.getIntForUser(
            cr,
            Settings.System.QS_SHOW_VOLUME_SLIDER,
            VOLUME_MODE_DEFAULT_BELOW,
            UserHandle.USER_CURRENT,
        )
        val nextMode = if (enabled) {
            if (curMode == VOLUME_MODE_OFF) VOLUME_MODE_DEFAULT_BELOW else curMode
        } else {
            VOLUME_MODE_OFF
        }
        val rawSpec = Settings.System.getStringForUser(
            cr,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        val parsedObj = if (!rawSpec.isNullOrBlank() && rawSpec.length <= MAX_PAYLOAD_CHARS) {
            parseJsonSafe(rawSpec)
        } else {
            null
        }
        val targetObj = if (parsedObj != null && hasRecognizedKey(parsedObj)) {
            normalizeSpecObject(parsedObj, parsedObj.optInt("preset", PRESET_EXPRESSIVE)).apply {
                put("showVolumeSlider", enabled)
            }
        } else {
            val presetId = readCurrentPresetId(cr)
            val brightnessTop = Settings.Secure.getIntForUser(
                cr,
                Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
                0,
                UserHandle.USER_CURRENT,
            ) == 0
            buildCanonicalJson(
                presetId = presetId,
                def = defaultsForPreset(presetId),
                showVolume = enabled,
                brightnessTop = brightnessTop,
            )
        }
        Settings.System.putStringForUser(
            cr,
            Settings.System.EOS_QS_THEME_SPEC,
            targetObj.toString(),
            UserHandle.USER_CURRENT,
        )
        Settings.System.putIntForUser(
            cr,
            Settings.System.QS_SHOW_VOLUME_SLIDER,
            nextMode,
            UserHandle.USER_CURRENT,
        )
    }

    @JvmStatic
    fun exportCurrentShareCode(cr: ContentResolver): String {
        val obj = buildResolvedSpecObject(cr)
        val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
        return SHARE_CODE_PREFIX + Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
    }

    @JvmStatic
    fun importShareCode(cr: ContentResolver, rawCode: String?): Boolean {
        val clean = decodeShareCodeToCanonicalJson(rawCode) ?: return false
        val presetId = clean.getInt("preset")
        val cols = optInt(clean, "columnsOverride")
        val def = PresetDefaults(
            columnsOverride = cols,
            tileHeightDp = clean.getInt("tileHeightDp"),
            activeCornerPercent = clean.getInt("activeCornerPercent"),
            inactiveCornerPercent = clean.getInt("inactiveCornerPercent"),
            fillStyle = clean.getString("fillStyle"),
            iconShapeKey = clean.getString("iconShapeKey"),
            labelMode = clean.getString("labelMode"),
        )
        val showVolume = clean.getBoolean("showVolumeSlider")
        val brightnessTop = clean.getBoolean("brightnessSliderAtTop")
        persistSpecObject(cr, clean, presetId, def, clearColumnsIfNull = true)

        val curVol = Settings.System.getIntForUser(
            cr,
            Settings.System.QS_SHOW_VOLUME_SLIDER,
            VOLUME_MODE_DEFAULT_BELOW,
            UserHandle.USER_CURRENT,
        )
        if (!showVolume && curVol != VOLUME_MODE_OFF) {
            Settings.System.putIntForUser(
                cr,
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                VOLUME_MODE_OFF,
                UserHandle.USER_CURRENT,
            )
        } else if (showVolume && curVol == VOLUME_MODE_OFF) {
            Settings.System.putIntForUser(
                cr,
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                VOLUME_MODE_DEFAULT_BELOW,
                UserHandle.USER_CURRENT,
            )
        }
        Settings.Secure.putIntForUser(
            cr,
            Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
            if (brightnessTop) 0 else 1,
            UserHandle.USER_CURRENT,
        )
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

    internal fun buildCanonicalJson(
        presetId: Int,
        def: PresetDefaults,
        showVolume: Boolean,
        brightnessTop: Boolean,
        tileSpans: JSONObject? = null,
        name: String? = null,
    ): JSONObject {
        val safePreset = presetId.coerceIn(PRESET_EXPRESSIVE, PRESET_SOFT_TONAL)
        val obj = JSONObject()
            .put("v", SCHEMA_VERSION)
            .put("preset", safePreset)
        if (def.columnsOverride != null) {
            obj.put("columnsOverride", def.columnsOverride.coerceIn(2, 5))
        }
        obj.put("tileHeightDp", def.tileHeightDp.coerceIn(56, 88))
            .put("activeCornerPercent", def.activeCornerPercent.coerceIn(0, 50))
            .put("inactiveCornerPercent", def.inactiveCornerPercent.coerceIn(0, 50))
            .put("fillStyle", def.fillStyle)
            .put("iconShapeKey", def.iconShapeKey)
            .put("labelMode", def.labelMode)
            .put("showVolumeSlider", showVolume)
            .put("brightnessSliderAtTop", brightnessTop)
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

        val resolvedDefs = PresetDefaults(cols, height, activeC, inactiveC, fill, shape, labelMode)
        return buildCanonicalJson(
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
        val rawSpec = Settings.System.getStringForUser(
            cr,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        val parsed = if (!rawSpec.isNullOrBlank() && rawSpec.length <= MAX_PAYLOAD_CHARS) {
            parseJsonSafe(rawSpec)
        } else {
            null
        }
        if (parsed != null && hasRecognizedKey(parsed)) {
            return normalizeSpecObject(parsed, presetId)
        }
        val rawCols = Settings.System.getStringForUser(
            cr,
            Settings.System.QS_TILES_COLUMNS,
            UserHandle.USER_CURRENT,
        )?.trim()?.toIntOrNull()?.coerceIn(2, 5)
        val shape = Settings.System.getStringForUser(
            cr,
            Settings.System.QS_TILE_ICON_SHAPE,
            UserHandle.USER_CURRENT,
        )?.takeIf { QSTileIconShapes.PATH_BY_KEY.containsKey(it) } ?: def.iconShapeKey
        val hideLabel = Settings.System.getIntForUser(
            cr,
            Settings.System.QS_TILE_LABEL_HIDE,
            0,
            UserHandle.USER_CURRENT,
        ) != 0
        val labelMode = if (hideLabel) "hidden" else def.labelMode
        val showVol = isVolumeSliderEnabled(cr)
        val brightnessTop = Settings.Secure.getIntForUser(
            cr,
            Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
            0,
            UserHandle.USER_CURRENT,
        ) == 0
        return buildCanonicalJson(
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
        clearColumnsIfNull: Boolean,
    ) {
        // Persist EOS_QS_THEME_SPEC BEFORE EOS_QS_PRESET to match SystemUI write ordering.
        Settings.System.putStringForUser(
            cr,
            Settings.System.EOS_QS_THEME_SPEC,
            obj.toString(),
            UserHandle.USER_CURRENT,
        )
        Settings.System.putIntForUser(
            cr,
            Settings.System.EOS_QS_PRESET,
            presetId,
            UserHandle.USER_CURRENT,
        )
        Settings.System.putIntForUser(
            cr,
            Settings.System.QS_PANEL_STYLE,
            if (presetId == PRESET_CLASSIC) 1 else 0,
            UserHandle.USER_CURRENT,
        )
        Settings.System.putStringForUser(
            cr,
            Settings.System.QS_TILE_ICON_SHAPE,
            def.iconShapeKey,
            UserHandle.USER_CURRENT,
        )
        Settings.System.putIntForUser(
            cr,
            Settings.System.QS_TILE_LABEL_HIDE,
            if (def.labelMode == "hidden") 1 else 0,
            UserHandle.USER_CURRENT,
        )
        if (def.columnsOverride != null) {
            Settings.System.putIntForUser(
                cr,
                Settings.System.QS_TILES_COLUMNS,
                def.columnsOverride.coerceIn(2, 5),
                UserHandle.USER_CURRENT,
            )
        } else if (clearColumnsIfNull) {
            Settings.System.putStringForUser(
                cr,
                Settings.System.QS_TILES_COLUMNS,
                null,
                UserHandle.USER_CURRENT,
            )
        }
    }

    private fun hasRecognizedKey(obj: JSONObject): Boolean {
        val keys = obj.keys()
        while (keys.hasNext()) {
            if (keys.next() in RECOGNIZED_KEYS) return true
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

    private fun sanitizeName(raw: String?): String? {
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
