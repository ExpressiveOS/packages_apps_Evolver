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
 * preferences with SystemUI's reactive QS Look Studio repository.
 */
object EosQsStudioSync {

    const val MAX_PAYLOAD_CHARS = 16_384
    private const val MAX_TILE_SPAN_ENTRIES = 64
    private const val MAX_TILE_SPEC_KEY_CHARS = 80
    private const val SHARE_CODE_PREFIX = "eosqs1:"

    private const val PRESET_EXPRESSIVE = 0
    private const val PRESET_CLASSIC = 1
    private const val PRESET_LIQUID_GLASS = 2
    private const val PRESET_BENTO = 3
    private const val PRESET_BLUEPRINT = 4
    private const val PRESET_SOFT_TONAL = 5

    private const val VOLUME_MODE_OFF = 0
    private const val VOLUME_MODE_DEFAULT_BELOW = 3

    private data class PresetDefaults(
        val columns: Int,
        val tileHeightDp: Int,
        val activeCornerPct: Int,
        val inactiveCornerPct: Int,
        val fillStyle: String,
        val iconShapeKey: String,
        val labelMode: String,
    )

    private fun defaultsForPreset(presetId: Int): PresetDefaults =
        when (presetId) {
            PRESET_CLASSIC -> PresetDefaults(
                columns = 4,
                tileHeightDp = 64,
                activeCornerPct = 50,
                inactiveCornerPct = 50,
                fillStyle = "solid_accent",
                iconShapeKey = "circle",
                labelMode = "below",
            )
            PRESET_LIQUID_GLASS -> PresetDefaults(
                columns = 4,
                tileHeightDp = 72,
                activeCornerPct = 36,
                inactiveCornerPct = 44,
                fillStyle = "glass",
                iconShapeKey = "squircle",
                labelMode = "inside",
            )
            PRESET_BENTO -> PresetDefaults(
                columns = 4,
                tileHeightDp = 76,
                activeCornerPct = 28,
                inactiveCornerPct = 32,
                fillStyle = "tonal_container",
                iconShapeKey = "ios_rounded_square",
                labelMode = "inside",
            )
            PRESET_BLUEPRINT -> PresetDefaults(
                columns = 4,
                tileHeightDp = 70,
                activeCornerPct = 24,
                inactiveCornerPct = 24,
                fillStyle = "outline",
                iconShapeKey = "square",
                labelMode = "inside",
            )
            PRESET_SOFT_TONAL -> PresetDefaults(
                columns = 4,
                tileHeightDp = 74,
                activeCornerPct = 32,
                inactiveCornerPct = 42,
                fillStyle = "tonal_container",
                iconShapeKey = "seven_sided_cookie",
                labelMode = "inside",
            )
            else -> PresetDefaults(
                columns = 4,
                tileHeightDp = 72,
                activeCornerPct = 28,
                inactiveCornerPct = 50,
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
        val obj = JSONObject()
            .put("preset", presetId)
            .put("columns", def.columns)
            .put("tileHeightDp", def.tileHeightDp)
            .put("activeCorner", def.activeCornerPct)
            .put("inactiveCorner", def.inactiveCornerPct)
            .put("fillStyle", def.fillStyle)
            .put("iconShape", def.iconShapeKey)
            .put("labelMode", def.labelMode)
            .put("showVolume", showVolume)
            .put("brightnessTop", brightnessTop)
        persistSpecObject(cr, obj, presetId, def)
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
        Settings.System.putIntForUser(
            cr,
            Settings.System.QS_SHOW_VOLUME_SLIDER,
            nextMode,
            UserHandle.USER_CURRENT,
        )
        val rawSpec = Settings.System.getStringForUser(
            cr,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        if (!rawSpec.isNullOrBlank() && rawSpec.length <= MAX_PAYLOAD_CHARS) {
            val obj = parseJsonSafe(rawSpec) ?: return
            obj.put("showVolume", enabled)
            Settings.System.putStringForUser(
                cr,
                Settings.System.EOS_QS_THEME_SPEC,
                obj.toString(),
                UserHandle.USER_CURRENT,
            )
        }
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
        if (rawCode == null || rawCode.length > MAX_PAYLOAD_CHARS) return false
        val trimmed = rawCode.trim()
        if (trimmed.isEmpty()) return false

        val jsonStr = if (trimmed.startsWith(SHARE_CODE_PREFIX, ignoreCase = true)) {
            val encoded = trimmed.substring(SHARE_CODE_PREFIX.length).trim()
            if (encoded.isEmpty() || encoded.length > MAX_PAYLOAD_CHARS) return false
            val decoded = try {
                Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP)
            } catch (_: IllegalArgumentException) {
                return false
            }
            if (decoded.size > MAX_PAYLOAD_CHARS) return false
            String(decoded, StandardCharsets.UTF_8)
        } else if (trimmed.startsWith("{")) {
            trimmed
        } else {
            return false
        }

        if (jsonStr.length > MAX_PAYLOAD_CHARS) return false
        val obj = parseJsonSafe(jsonStr) ?: return false
        val presetId = (optInt(obj, "preset") ?: PRESET_EXPRESSIVE)
            .coerceIn(PRESET_EXPRESSIVE, PRESET_SOFT_TONAL)
        val def = defaultsForPreset(presetId)

        val cols = (optInt(obj, "columns") ?: def.columns).coerceIn(2, 5)
        val height = (optInt(obj, "tileHeightDp") ?: def.tileHeightDp).coerceIn(56, 88)
        val activeC = (optInt(obj, "activeCorner") ?: def.activeCornerPct).coerceIn(0, 50)
        val inactiveC = (optInt(obj, "inactiveCorner") ?: def.inactiveCornerPct).coerceIn(0, 50)
        val fill = sanitizeFillStyle(obj.optString("fillStyle", def.fillStyle), def.fillStyle)
        val rawShape = obj.optString("iconShape", def.iconShapeKey)
        val shape = if (QSTileIconShapes.PATH_BY_KEY.containsKey(rawShape)) {
            rawShape
        } else {
            def.iconShapeKey
        }
        val labelMode = sanitizeLabelMode(obj.optString("labelMode", def.labelMode), def.labelMode)
        val showVolume = optBool(obj, "showVolume") ?: true
        val brightnessTop = optBool(obj, "brightnessTop") ?: true

        val clean = JSONObject()
            .put("preset", presetId)
            .put("columns", cols)
            .put("tileHeightDp", height)
            .put("activeCorner", activeC)
            .put("inactiveCorner", inactiveC)
            .put("fillStyle", fill)
            .put("iconShape", shape)
            .put("labelMode", labelMode)
            .put("showVolume", showVolume)
            .put("brightnessTop", brightnessTop)

        val spansObj = obj.optJSONObject("tileSpans")
        if (spansObj != null) {
            val cleanSpans = JSONObject()
            val keys = spansObj.keys()
            var count = 0
            while (keys.hasNext() && count < MAX_TILE_SPAN_ENTRIES) {
                val key = keys.next().trim()
                if (key.isEmpty() || key.length > MAX_TILE_SPEC_KEY_CHARS) continue
                val item = spansObj.optJSONObject(key) ?: continue
                val w = (optInt(item, "w") ?: continue).coerceIn(1, cols)
                val h = (optInt(item, "h") ?: 1).coerceIn(1, 2)
                cleanSpans.put(key, JSONObject().put("w", w).put("h", h))
                count++
            }
            if (cleanSpans.length() > 0) {
                clean.put("tileSpans", cleanSpans)
            }
        }

        val resolvedDefs = PresetDefaults(cols, height, activeC, inactiveC, fill, shape, labelMode)
        persistSpecObject(cr, clean, presetId, resolvedDefs)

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
        if (parsed != null) {
            return parsed
        }
        val cols = Settings.System.getIntForUser(
            cr,
            Settings.System.QS_TILES_COLUMNS,
            def.columns,
            UserHandle.USER_CURRENT,
        ).coerceIn(2, 5)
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
        return JSONObject()
            .put("preset", presetId)
            .put("columns", cols)
            .put("tileHeightDp", def.tileHeightDp)
            .put("activeCorner", def.activeCornerPct)
            .put("inactiveCorner", def.inactiveCornerPct)
            .put("fillStyle", def.fillStyle)
            .put("iconShape", shape)
            .put("labelMode", labelMode)
            .put("showVolume", showVol)
            .put("brightnessTop", brightnessTop)
    }

    private fun persistSpecObject(
        cr: ContentResolver,
        obj: JSONObject,
        presetId: Int,
        def: PresetDefaults,
    ) {
        Settings.System.putIntForUser(
            cr,
            Settings.System.EOS_QS_PRESET,
            presetId,
            UserHandle.USER_CURRENT,
        )
        Settings.System.putStringForUser(
            cr,
            Settings.System.EOS_QS_THEME_SPEC,
            obj.toString(),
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
        Settings.System.putIntForUser(
            cr,
            Settings.System.QS_TILES_COLUMNS,
            def.columns.coerceIn(2, 5),
            UserHandle.USER_CURRENT,
        )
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

    private fun sanitizeFillStyle(raw: String, fallback: String): String =
        when (raw.trim().lowercase()) {
            "solid_accent", "tonal_container", "outline", "glass" -> raw.trim().lowercase()
            else -> fallback
        }

    private fun sanitizeLabelMode(raw: String, fallback: String): String =
        when (raw.trim().lowercase()) {
            "inside", "below", "hidden" -> raw.trim().lowercase()
            else -> fallback
        }

    private fun optInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.opt(key)
        return when (v) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
    }

    private fun optBool(obj: JSONObject, key: String): Boolean? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.opt(key)
        return when (v) {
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
}
