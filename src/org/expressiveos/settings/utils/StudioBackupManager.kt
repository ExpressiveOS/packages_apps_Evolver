/*
 * SPDX-FileCopyrightText: 2026 The ExpressiveOS Project
 * SPDX-License-Identifier: Apache-2.0
 *
 * SAF JSON backup/restore pattern adapted from AxionOS packages_apps_Sandbox
 * (com.android.axion.sandbox.io.BackupManager).
 */

package org.expressiveos.settings.utils

import android.content.Context
import android.net.Uri
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Exports and imports allowlisted Expressive Studio Settings.System and Settings.Secure keys
 * as a versioned JSON document via Storage Access Framework (SAF).
 *
 * Security boundary:
 * - Strictly allowlists Expressive Studio UI/customization keys.
 * - Explicitly blocklists spoofing, PIF, TrickyStore, keybox, attestation, and sensitive
 *   system/security/developer keys on BOTH export and import (defense in depth).
 * - Enforces maximum input file size and per-value length/character constraints.
 */
object StudioBackupManager {

    private const val TAG = "StudioBackupManager"
    const val SCHEMA_ID = "expressiveos.studio.backup"
    const val SCHEMA_VERSION = 1

    private const val MAX_BACKUP_BYTES = 1024 * 1024 // 1 MiB
    private const val MAX_VALUE_CHARS = 8192
    private const val READ_BUFFER_BYTES = 8192

    data class ExportResult(
        val success: Boolean,
        val exportedCount: Int,
        val errorMessage: String? = null,
    )

    data class ImportResult(
        val success: Boolean,
        val restoredCount: Int,
        val skippedCount: Int,
        val failedCount: Int,
        val errorMessage: String? = null,
    )

    /**
     * Explicit defense-in-depth blocklist patterns (matched case-insensitively).
     * None of these keys may ever be exported or imported by Expressive Studio backup.
     */
    private val BLOCKED_SUBSTRINGS = listOf(
        "spoofing",
        "spoof",
        "pif",
        "pihooks",
        "tricky",
        "keybox",
        "attestation",
        "play_integrity",
        "gms_cert",
        "pixel_props",
        "vending_props",
        "games_props",
        "tensor_targets",
        "pairip",
        "adb_",
        "development_settings",
        "lockscreen.password",
        "lock_pattern",
        "android_id",
        "bluetooth_address",
        "install_non_market_apps",
        "enabled_accessibility_services",
        "enabled_notification_listeners",
        "device_provisioned",
        "user_setup_complete",
        "charge_optimization_mode",
        "eos_charging_control",
        "pm_downgrade_allowed",
        "window_ignore_secure",
        "advanced_reboot_secured",
    )

    /**
     * Verified Expressive Studio Settings.System customization keys (non-spoofing, non-security).
     */
    val ALLOWED_SYSTEM_KEYS: Set<String> = linkedSetOf(
        // Status bar & icons
        "bluetooth_show_battery",
        "double_tap_sleep_gesture",
        "lockscreen_show_carrier",
        "qs_quick_pulldown",
        "status_bar_am_pm",
        "status_bar_battery_style",
        "status_bar_brightness_control",
        "status_bar_brightness_control_lockscreen",
        "status_bar_clock",
        "status_bar_clock_auto_hide",
        "status_bar_clock_bold",
        "status_bar_clock_date_display",
        "status_bar_clock_date_position",
        "status_bar_clock_date_style",
        "status_bar_clock_period_separator",
        "status_bar_clock_seconds",
        "status_bar_logo",
        "status_bar_logo_color",
        "status_bar_logo_color_picker",
        "status_bar_logo_position",
        "status_bar_logo_style",
        "status_bar_scroll_to_top",
        "status_bar_scroll_to_top_restore",
        "status_bar_scroll_to_top_zone",
        "status_bar_show_battery_percent",
        "status_bar_triple_tap_freeform",
        "statusbar_battery_bar",
        "statusbar_battery_bar_animate",
        "statusbar_battery_bar_battery_low_color",
        "statusbar_battery_bar_blend_color",
        "statusbar_battery_bar_blend_color_reverse",
        "statusbar_battery_bar_charging_color",
        "statusbar_battery_bar_color",
        "statusbar_battery_bar_enable_charging_color",
        "statusbar_battery_bar_style",
        "statusbar_battery_bar_thickness",
        "statusbar_clock_chip",
        "statusbar_clock_chip_gradient_angle",
        "statusbar_clock_chip_gradient_end_color",
        "statusbar_clock_chip_gradient_mask_text",
        "statusbar_clock_chip_gradient_start_color",
        "statusbar_colored_icons",
        "statusbar_extra_padding_end",
        "statusbar_extra_padding_start",
        "statusbar_extra_padding_top",
        "statusbar_notif_count",

        // Network traffic
        "network_traffic_autohide",
        "network_traffic_autohide_threshold",
        "network_traffic_enabled",
        "network_traffic_hidearrow",
        "network_traffic_mode",
        "network_traffic_refresh_interval",
        "network_traffic_units",

        // Quick Settings & QS Studio
        "eos_qs_preset",
        "eos_qs_theme_spec",
        "media_waveform_seekbar",
        "qqs_tiles_rows",
        "qs_brightness_slider_gradient",
        "qs_brightness_slider_haptic",
        "qs_brightness_slider_shape",
        "qs_compact_media_player_mode",
        "qs_footer_show_edit",
        "qs_footer_show_power_menu",
        "qs_footer_show_settings",
        "qs_panel_style",
        "qs_show_data_usage",
        "qs_show_data_usage_window",
        "qs_show_ringer_mode",
        "qs_show_volume_slider",
        "qs_tile_animation_style",
        "qs_tile_gradient",
        "qs_tile_haptic",
        "qs_tile_icon_shape",
        "qs_tile_label_hide",
        "qs_tile_shape",
        "qs_tiles_columns",
        "qs_tiles_columns_landscape",
        "qs_tiles_rows",
        "qs_tiles_rows_landscape",
        "status_bar_custom_header",
        "status_bar_custom_header_height",
        "status_bar_custom_header_shadow",

        // Liquid Glass & gradients & themes
        "custom_gradient_color_mode",
        "custom_gradient_end_color",
        "custom_gradient_start_color",
        "eos_glass_blur_strength",
        "eos_glass_dispersion",
        "eos_glass_material",
        "eos_glass_readability",
        "eos_glass_refraction",
        "eos_glass_rim_light",
        "eos_glass_rim_width",
        "eos_glass_surfaces",
        "eos_glass_tilt_enabled",
        "eos_glass_tint",
        "eos_glass_touch_glow",
        "screen_off_animation",
        "volume_slider_gradient",
        "wallpaper_zoom_enabled",

        // Lock screen, charging animation, edge light, media art, depth wallpaper, lock glymps
        "charging_animation_enabled",
        "charging_animation_style",
        "charging_arc_count",
        "charging_color_mode",
        "charging_glow_intensity",
        "charging_ripple_opacity",
        "charging_show_on_aod",
        "charging_show_on_lockscreen",
        "custom_aod_image_enabled",
        "depth_wallpaper_auto_subject",
        "depth_wallpaper_bottom_fade",
        "depth_wallpaper_bottom_inset",
        "depth_wallpaper_enabled",
        "depth_wallpaper_fade_curve",
        "depth_wallpaper_opacity",
        "depth_wallpaper_spatial_effect",
        "depth_wallpaper_spatial_sensitivity",
        "edge_light_animation_effect",
        "edge_light_color_mode",
        "edge_light_custom_color",
        "edge_light_enabled",
        "edge_light_intensity",
        "edge_light_pulse_count",
        "edge_light_spread",
        "edge_light_stroke_width",
        "edge_light_style",
        "enable_ripple_effect",
        "face_unlock_animation",
        "fp_error_vibrate",
        "fp_success_vibrate",
        "lock_glymps_cache_size",
        "lock_glymps_change_on",
        "lock_glymps_enabled",
        "lock_glymps_source",
        "lock_glymps_timer_interval",
        "lock_glymps_wallpaper_target",
        "lock_glymps_wifi_only",
        "lockscreen_battery_info",
        "lockscreen_enable_power_menu",
        "lockscreen_info_widgets_enabled",
        "lockscreen_weather_enabled",
        "lockscreen_weather_humidity_info",
        "lockscreen_weather_location",
        "lockscreen_weather_text",
        "lockscreen_weather_wind_info",
        "lockscreen_widgets_color_mode",
        "lockscreen_widgets_custom_color",
        "lockscreen_widgets_enabled",
        "lockscreen_widgets_style",
        "lockscreen_widgets_transparency",
        "ls_media_art_aod_dim_level",
        "ls_media_art_aod_enabled",
        "ls_media_art_blur_level",
        "ls_media_art_enabled",
        "ls_media_art_fade_level",
        "ls_media_art_filter",
        "ls_media_art_pixel_size",
        "ls_media_art_status_bar_above",

        // Notifications
        "heads_up_timeout",
        "less_boring_heads_up",
        "notification_guts_kill_app_button",
        "notification_sound_vib_screen_on",

        // Pie controls, gestures, sound & misc UI preferences
        "disable_flash_sms",
        "eos_pie_actions",
        "eos_pie_edges",
        "eos_pie_enabled",
        "eos_pie_scale",
        "eos_pie_show_status",
        "eos_pie_style",
        "eos_pie_zone",
        "flashlight_on_call",
        "flashlight_on_call_ignore_dnd",
        "flashlight_on_call_rate",
        "hide_status_bar_in_screenshot",
        "key_three_fingers_swipe_action",
        "screenshot_clipboard_only",
        "shake_gestures_action",
        "shake_gestures_enabled",
        "shake_gestures_intensity",
        "torch_long_press_power_gesture",
        "torch_long_press_power_timeout",
        "volume_panel_vertical_sliders",
    )

    /**
     * Verified Expressive Studio Settings.Secure customization keys (non-spoofing, non-security).
     */
    val ALLOWED_SECURE_KEYS: Set<String> = linkedSetOf(
        // Dynamic bar & lyrics
        "ax_dynamic_bar_compact_notifications",
        "ax_dynamic_bar_enabled",
        "ax_dynamic_bar_keyguard_battery_chip_mode",
        "ax_dynamic_bar_keyguard_enabled",
        "status_bar_show_lyric",

        // Cutout progress ring
        "cutout_progress_badge_offset_x_dp10",
        "cutout_progress_badge_offset_y_dp10",
        "cutout_progress_badge_text_size_sp10",
        "cutout_progress_battery_indicator_enabled",
        "cutout_progress_bg_ring_color",
        "cutout_progress_bg_ring_enabled",
        "cutout_progress_bg_ring_opacity",
        "cutout_progress_charging_pulse_enabled",
        "cutout_progress_charging_ring_enabled",
        "cutout_progress_clockwise",
        "cutout_progress_completion_pulse",
        "cutout_progress_easing",
        "cutout_progress_enabled",
        "cutout_progress_error_color",
        "cutout_progress_filename_bold",
        "cutout_progress_filename_enabled",
        "cutout_progress_filename_max_chars",
        "cutout_progress_filename_position",
        "cutout_progress_filename_size_sp10",
        "cutout_progress_filename_truncate",
        "cutout_progress_finish_exit_ms",
        "cutout_progress_finish_flash_color",
        "cutout_progress_finish_hold_ms",
        "cutout_progress_finish_style",
        "cutout_progress_finish_use_flash",
        "cutout_progress_glow_enabled",
        "cutout_progress_glow_radius_dp10",
        "cutout_progress_min_vis_enabled",
        "cutout_progress_min_vis_ms",
        "cutout_progress_music_clockwise",
        "cutout_progress_music_color_mode",
        "cutout_progress_music_custom_color",
        "cutout_progress_music_enabled",
        "cutout_progress_music_opacity",
        "cutout_progress_music_stroke_dp10",
        "cutout_progress_opacity",
        "cutout_progress_path_mode",
        "cutout_progress_percent_bold",
        "cutout_progress_percent_enabled",
        "cutout_progress_percent_position",
        "cutout_progress_percent_size_sp10",
        "cutout_progress_ring_color",
        "cutout_progress_ring_color_mode",
        "cutout_progress_ring_gap_x1000",
        "cutout_progress_ring_offset_x_dp10",
        "cutout_progress_ring_offset_y_dp10",
        "cutout_progress_ring_scale_x_x1000",
        "cutout_progress_ring_scale_y_x1000",
        "cutout_progress_show_count_badge",
        "cutout_progress_stroke_width_dp10",

        // Lock screen custom clock & AOD
        "custom_clock_weather",
        "doze_always_on_wallpaper_enabled",
        "lock_screen_custom_clock_album_art_color",
        "lock_screen_custom_clock_aod_anim",
        "lock_screen_custom_clock_color_mode",
        "lock_screen_custom_clock_gradient_anchor_y",
        "lock_screen_custom_clock_gradient_enabled",
        "lock_screen_custom_clock_gradient_radius",
        "lock_screen_custom_clock_margin_start",
        "lock_screen_custom_clock_margin_top",
        "lock_screen_custom_clock_opacity",
        "lock_screen_custom_clock_size_scale",
        "lock_screen_custom_clock_wobble_on_charge",

        // Pulse visualizer
        "lockscreen_pulse_enabled",
        "media_player_pulse_enabled",
        "pulse_bar_count",
        "pulse_bass_haptics",
        "pulse_capture_mode",
        "pulse_color",
        "pulse_custom_color",
        "pulse_height_multiplier",
        "pulse_renderer",
        "pulse_rounded_bars",
        "pulse_show_on_ambient",

        // Quick Settings, Notifications, Power Menu, Smart Pixels & Misc UI
        "advanced_reboot",
        "enable_lockscreen_quick_settings",
        "global_actions_use_compose_dialog",
        "media_squiggle_animation",
        "notification_row_transparency",
        "notification_row_transparency_lockscreen",
        "qs_brightness_slider_position",
        "qs_show_auto_brightness",
        "qs_show_brightness_slider",
        "qstile_requires_unlocking",
        "show_rotation_suggestions",
        "smart_pixel_filter_enabled",
        "smart_pixel_filter_percent",
    )

    @JvmStatic
    fun isBlockedKey(key: String): Boolean {
        val normalized = key.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return true
        return BLOCKED_SUBSTRINGS.any { blocked -> normalized.contains(blocked) }
    }

    @JvmStatic
    fun isAllowedSystemKey(key: String): Boolean =
        key in ALLOWED_SYSTEM_KEYS && !isBlockedKey(key)

    @JvmStatic
    fun isAllowedSecureKey(key: String): Boolean =
        key in ALLOWED_SECURE_KEYS && !isBlockedKey(key)

    @JvmStatic
    fun suggestedBackupFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "expressive-studio-backup-$stamp.json"
    }

    @JvmStatic
    fun exportBackup(context: Context, uri: Uri): ExportResult {
        val cr = context.contentResolver
        return try {
            val systemObj = JSONObject()
            val secureObj = JSONObject()
            var count = 0

            for (key in ALLOWED_SYSTEM_KEYS) {
                if (isBlockedKey(key)) continue
                val value = Settings.System.getStringForUser(cr, key, UserHandle.USER_CURRENT)
                if (value != null && isSafeValue(value)) {
                    systemObj.put(key, value)
                    count++
                }
            }

            for (key in ALLOWED_SECURE_KEYS) {
                if (isBlockedKey(key)) continue
                val value = Settings.Secure.getStringForUser(cr, key, UserHandle.USER_CURRENT)
                if (value != null && isSafeValue(value)) {
                    secureObj.put(key, value)
                    count++
                }
            }

            val root = JSONObject().apply {
                put("schema", SCHEMA_ID)
                put("version", SCHEMA_VERSION)
                put("timestamp", System.currentTimeMillis())
                put("system", systemObj)
                put("secure", secureObj)
            }

            val bytes = root.toString(2).toByteArray(StandardCharsets.UTF_8)
            val stream = cr.openOutputStream(uri, "wt")
                ?: return ExportResult(false, 0, "Unable to open destination file")
            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
            ExportResult(success = true, exportedCount = count)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to export Expressive Studio backup", e)
            ExportResult(success = false, exportedCount = 0, errorMessage = e.message)
        }
    }

    @JvmStatic
    fun importBackup(context: Context, uri: Uri): ImportResult {
        val cr = context.contentResolver
        return try {
            val rawText = readBoundedUtf8(context, uri)
                ?: return ImportResult(false, 0, 0, 0, "Unable to read backup file")

            val root = JSONObject(rawText)
            val schema = root.optString("schema", "")
            val version = root.optInt("version", -1)
            if (schema != SCHEMA_ID || version != SCHEMA_VERSION) {
                Log.w(TAG, "Rejected backup file: schema='$schema' version=$version")
                return ImportResult(false, 0, 0, 0, "Invalid or unsupported backup format")
            }

            var restored = 0
            var skipped = 0
            var failed = 0

            val systemObj = root.optJSONObject("system")
            if (systemObj != null) {
                val keys = systemObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (!isAllowedSystemKey(key)) {
                        skipped++
                        continue
                    }
                    val value = extractSafePrimitive(systemObj, key)
                    if (value == null) {
                        skipped++
                        continue
                    }
                    val ok = try {
                        Settings.System.putStringForUser(cr, key, value, UserHandle.USER_CURRENT)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed restoring System key '$key'", e)
                        false
                    }
                    if (ok) restored++ else failed++
                }
            }

            val secureObj = root.optJSONObject("secure")
            if (secureObj != null) {
                val keys = secureObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (!isAllowedSecureKey(key)) {
                        skipped++
                        continue
                    }
                    val value = extractSafePrimitive(secureObj, key)
                    if (value == null) {
                        skipped++
                        continue
                    }
                    val ok = try {
                        Settings.Secure.putStringForUser(cr, key, value, UserHandle.USER_CURRENT)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed restoring Secure key '$key'", e)
                        false
                    }
                    if (ok) restored++ else failed++
                }
            }

            ImportResult(
                success = failed == 0 || restored > 0,
                restoredCount = restored,
                skippedCount = skipped,
                failedCount = failed,
            )
        } catch (e: JSONException) {
            Log.e(TAG, "Invalid JSON in Expressive Studio backup", e)
            ImportResult(false, 0, 0, 0, "Invalid JSON backup file")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import Expressive Studio backup", e)
            ImportResult(false, 0, 0, 0, e.message)
        }
    }

    private fun readBoundedUtf8(context: Context, uri: Uri): String? {
        val stream = context.contentResolver.openInputStream(uri) ?: return null
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(READ_BUFFER_BYTES)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_BACKUP_BYTES) {
                    throw IllegalArgumentException("Backup file exceeds maximum size")
                }
                out.write(buffer, 0, read)
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun extractSafePrimitive(obj: JSONObject, key: String): String? {
        if (obj.isNull(key)) return null
        val raw = obj.opt(key) ?: return null
        if (raw is JSONObject || raw is JSONArray) return null
        val str = raw.toString()
        return if (isSafeValue(str)) str else null
    }

    private fun isSafeValue(value: String): Boolean {
        if (value.length > MAX_VALUE_CHARS) return false
        return value.indexOf('\u0000') < 0
    }
}
