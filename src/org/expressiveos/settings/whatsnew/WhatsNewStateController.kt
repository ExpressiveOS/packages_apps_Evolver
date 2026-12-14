/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.whatsnew

import android.content.ContentResolver
import android.content.SharedPreferences
import android.os.UserHandle
import android.provider.Settings
import java.util.concurrent.CopyOnWriteArraySet
import org.expressiveos.settings.fragments.quicksettings.EosQsStudioSync
import org.json.JSONObject

/**
 * Pure-Black-aware state controller backing the interactive What's New onboarding tour.
 * Abstracts [SettingsStore] and [PureBlackSessionStore] so every state transition—including
 * Activity destruction and recreation triggered by Pure Black RRO overlay toggles—is 100%
 * deterministically unit-testable while delegating Quick Settings mutations 1:1 with
 * [EosQsStudioSync].
 */
class WhatsNewStateController @JvmOverloads constructor(
    private val store: SettingsStore,
    private val sessionStore: PureBlackSessionStore = InMemoryPureBlackSessionStore(),
    restoredSnapshot: PureBlackSessionSnapshot? = null,
    isFreshLaunch: Boolean = false,
) {

    data class PureBlackSessionSnapshot(
        val initialEosBlack: Int,
        val initialBerryBlack: Int,
        val autoClearedPureBlack: Boolean,
    )

    interface PureBlackSessionStore {
        fun read(): PureBlackSessionSnapshot?
        fun write(snapshot: PureBlackSessionSnapshot)
        fun clear()
    }

    class InMemoryPureBlackSessionStore(
        initial: PureBlackSessionSnapshot? = null,
    ) : PureBlackSessionStore {
        private var current: PureBlackSessionSnapshot? = initial

        override fun read(): PureBlackSessionSnapshot? = current

        override fun write(snapshot: PureBlackSessionSnapshot) {
            current = snapshot
        }

        override fun clear() {
            current = null
        }
    }

    class SharedPreferencesPureBlackSessionStore(
        private val prefs: SharedPreferences,
        private val userId: Int = UserHandle.myUserId(),
    ) : PureBlackSessionStore {

        private fun keyActive(): String = "pb_session_active_u$userId"
        private fun keyInitialEos(): String = "pb_initial_eos_u$userId"
        private fun keyInitialBerry(): String = "pb_initial_berry_u$userId"
        private fun keyAutoCleared(): String = "pb_auto_cleared_u$userId"

        override fun read(): PureBlackSessionSnapshot? {
            return runCatching {
                if (!prefs.getBoolean(keyActive(), false)) {
                    null
                } else {
                    PureBlackSessionSnapshot(
                        initialEosBlack = prefs.getInt(keyInitialEos(), 0),
                        initialBerryBlack = prefs.getInt(keyInitialBerry(), 0),
                        autoClearedPureBlack = prefs.getBoolean(keyAutoCleared(), false),
                    )
                }
            }.getOrNull()
        }

        override fun write(snapshot: PureBlackSessionSnapshot) {
            runCatching {
                prefs.edit()
                    .putBoolean(keyActive(), true)
                    .putInt(keyInitialEos(), snapshot.initialEosBlack)
                    .putInt(keyInitialBerry(), snapshot.initialBerryBlack)
                    .putBoolean(keyAutoCleared(), snapshot.autoClearedPureBlack)
                    .apply()
            }
        }

        override fun clear() {
            runCatching {
                prefs.edit()
                    .remove(keyActive())
                    .remove(keyInitialEos())
                    .remove(keyInitialBerry())
                    .remove(keyAutoCleared())
                    .apply()
            }
        }
    }

    interface SettingsStore {
        fun getSystemInt(key: String, defaultValue: Int): Int
        fun putSystemInt(key: String, value: Int)
        fun getSystemString(key: String): String?
        fun putSystemString(key: String, value: String?)
        fun getSecureInt(key: String, defaultValue: Int): Int
        fun putSecureInt(key: String, value: Int)
        fun getSecureString(key: String): String?
        fun putSecureString(key: String, value: String?)

        fun readQsPresetId(): Int {
            val raw = getSystemString(Settings.System.EOS_QS_PRESET)
            val parsed = raw?.trim()?.toIntOrNull()
            if (parsed != null && parsed in 0..5) return parsed
            val legacy = getSystemInt(Settings.System.QS_PANEL_STYLE, 0)
            return if (legacy == 1) 1 else 0
        }

        fun isQsVolumeSliderEnabled(): Boolean =
            getSystemInt(Settings.System.QS_SHOW_VOLUME_SLIDER, VOLUME_MODE_DEFAULT_BELOW) !=
                VOLUME_MODE_OFF

        fun applyQsPreset(presetId: Int) {
            val safePreset = presetId.coerceIn(0, 5)
            val existingObj = getSystemString(Settings.System.EOS_QS_THEME_SPEC)
                ?.takeIf { it.trim().startsWith("{") }
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
            val preservedCols = if (existingObj != null && existingObj.has("columnsOverride")) {
                existingObj.optInt("columnsOverride").takeIf { it in 2..5 }
            } else {
                getSystemString(Settings.System.QS_TILES_COLUMNS)
                    ?.trim()?.toIntOrNull()?.takeIf { it in 2..5 }
            }
            val preservedSpans = existingObj?.optJSONObject("tileSpans")
            val showVolume = isQsVolumeSliderEnabled()
            val brightnessTop =
                getSecureInt(Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION, 0) == 0
            val def = presetDefaultsForStore(safePreset).copy(columnsOverride = preservedCols)
            val bounded = EosQsStudioSync.buildBoundedCanonicalJson(
                presetId = safePreset,
                def = def,
                showVolume = showVolume,
                brightnessTop = brightnessTop,
                tileSpans = preservedSpans,
            )
            putSystemString(Settings.System.EOS_QS_THEME_SPEC, bounded.toString())
            putSystemInt(Settings.System.EOS_QS_PRESET, safePreset)
            putSystemInt(Settings.System.QS_PANEL_STYLE, if (safePreset == 1) 1 else 0)
            if (def.customChrome) {
                putSystemString(Settings.System.QS_TILE_ICON_SHAPE, def.iconShapeKey)
                putSystemInt(
                    Settings.System.QS_TILE_LABEL_HIDE,
                    if (def.labelMode == "hidden") 1 else 0,
                )
            }
            if (preservedCols != null) {
                putSystemInt(Settings.System.QS_TILES_COLUMNS, preservedCols)
            }
        }

        fun setQsVolumeSliderEnabled(enabled: Boolean) {
            val curMode = getSystemInt(
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                VOLUME_MODE_DEFAULT_BELOW,
            )
            val nextMode = if (enabled) {
                if (curMode == VOLUME_MODE_OFF) VOLUME_MODE_DEFAULT_BELOW else curMode
            } else {
                VOLUME_MODE_OFF
            }
            val presetId = readQsPresetId()
            val existingRaw = getSystemString(Settings.System.EOS_QS_THEME_SPEC)
            val existingObj = existingRaw
                ?.takeIf { it.trim().startsWith("{") }
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
            val updatedJson = if (existingObj != null) {
                existingObj.put("showVolumeSlider", enabled)
                existingObj.toString()
            } else {
                val brightnessTop =
                    getSecureInt(Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION, 0) == 0
                EosQsStudioSync.buildBoundedCanonicalJson(
                    presetId = presetId,
                    def = presetDefaultsForStore(presetId),
                    showVolume = enabled,
                    brightnessTop = brightnessTop,
                ).toString()
            }
            putSystemString(Settings.System.EOS_QS_THEME_SPEC, updatedJson)
            if (curMode != nextMode) {
                putSystemInt(Settings.System.QS_SHOW_VOLUME_SLIDER, nextMode)
            }
        }
    }

    class ContentResolverSettingsStore(
        val contentResolver: ContentResolver,
    ) : SettingsStore {
        override fun getSystemInt(key: String, defaultValue: Int): Int =
            runCatching {
                Settings.System.getIntForUser(
                    contentResolver,
                    key,
                    defaultValue,
                    UserHandle.USER_CURRENT,
                )
            }.getOrDefault(defaultValue)

        override fun putSystemInt(key: String, value: Int) {
            Settings.System.putIntForUser(
                contentResolver,
                key,
                value,
                UserHandle.USER_CURRENT,
            )
        }

        override fun getSystemString(key: String): String? =
            runCatching {
                Settings.System.getStringForUser(
                    contentResolver,
                    key,
                    UserHandle.USER_CURRENT,
                )
            }.getOrNull()

        override fun putSystemString(key: String, value: String?) {
            Settings.System.putStringForUser(
                contentResolver,
                key,
                value,
                UserHandle.USER_CURRENT,
            )
        }

        override fun getSecureInt(key: String, defaultValue: Int): Int =
            runCatching {
                Settings.Secure.getIntForUser(
                    contentResolver,
                    key,
                    defaultValue,
                    UserHandle.USER_CURRENT,
                )
            }.getOrDefault(defaultValue)

        override fun putSecureInt(key: String, value: Int) {
            Settings.Secure.putIntForUser(
                contentResolver,
                key,
                value,
                UserHandle.USER_CURRENT,
            )
        }

        override fun getSecureString(key: String): String? =
            runCatching {
                Settings.Secure.getStringForUser(
                    contentResolver,
                    key,
                    UserHandle.USER_CURRENT,
                )
            }.getOrNull()

        override fun putSecureString(key: String, value: String?) {
            Settings.Secure.putStringForUser(
                contentResolver,
                key,
                value,
                UserHandle.USER_CURRENT,
            )
        }

        override fun readQsPresetId(): Int =
            EosQsStudioSync.readCurrentPresetId(contentResolver)

        override fun isQsVolumeSliderEnabled(): Boolean =
            EosQsStudioSync.isVolumeSliderEnabled(contentResolver)

        override fun applyQsPreset(presetId: Int) {
            EosQsStudioSync.applyPreset(contentResolver, presetId)
        }

        override fun setQsVolumeSliderEnabled(enabled: Boolean) {
            EosQsStudioSync.setVolumeSliderEnabled(contentResolver, enabled)
        }
    }

    data class Snapshot(
        val glassMaterial: Int,
        val glassBlurStrength: Int,
        val glassRimLight: Int,
        val pureBlackActive: Boolean,
        val autoClearedPureBlack: Boolean,
        val qsPreset: Int,
        val qsVolumeSliderEnabled: Boolean,
        val pieEnabled: Boolean,
        val pieStyle: Int,
        val pieEdges: Int,
    )

    fun interface Listener {
        fun onStateChanged(snapshot: Snapshot)
    }

    companion object {
        const val GLASS_SOLID = 0
        const val GLASS_FROSTED = 1
        const val GLASS_LIQUID = 2

        const val DEFAULT_GLASS_BLUR_STRENGTH = 65
        const val DEFAULT_GLASS_REFRACTION = 45
        const val DEFAULT_GLASS_RIM_LIGHT = 55
        const val DEFAULT_GLASS_RIM_WIDTH_DP = 2
        const val MIN_GLASS_RIM_WIDTH_DP = 1
        const val MAX_GLASS_RIM_WIDTH_DP = 6
        const val DEFAULT_GLASS_DISPERSION = 25
        const val DEFAULT_GLASS_TINT = 20

        const val PIE_STYLE_CLASSIC = 0
        const val PIE_STYLE_FROSTED_GLASS = 1
        const val PIE_STYLE_NEON = 2

        const val PIE_EDGES_LEFT = 0
        const val PIE_EDGES_RIGHT = 1
        const val PIE_EDGES_BOTH = 2

        private const val KEY_BERRY_BLACK_THEME = "berry_black_theme"
        private const val VOLUME_MODE_OFF = 0
        private const val VOLUME_MODE_DEFAULT_BELOW = 3

        @JvmStatic
        @JvmOverloads
        fun fromContentResolver(
            contentResolver: ContentResolver,
            sessionStore: PureBlackSessionStore = InMemoryPureBlackSessionStore(),
            restoredSnapshot: PureBlackSessionSnapshot? = null,
            isFreshLaunch: Boolean = false,
        ): WhatsNewStateController = WhatsNewStateController(
            store = ContentResolverSettingsStore(contentResolver),
            sessionStore = sessionStore,
            restoredSnapshot = restoredSnapshot,
            isFreshLaunch = isFreshLaunch,
        )

        private fun resolveOrCreateSession(
            store: SettingsStore,
            sessionStore: PureBlackSessionStore,
            restoredSnapshot: PureBlackSessionSnapshot?,
            isFreshLaunch: Boolean,
        ): PureBlackSessionSnapshot {
            if (isFreshLaunch) {
                sessionStore.clear()
            } else {
                val persisted = sessionStore.read() ?: restoredSnapshot
                if (persisted != null) {
                    sessionStore.write(persisted)
                    return persisted
                }
            }
            val fresh = PureBlackSessionSnapshot(
                initialEosBlack = store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, 0),
                initialBerryBlack = store.getSecureInt(KEY_BERRY_BLACK_THEME, 0),
                autoClearedPureBlack = false,
            )
            sessionStore.write(fresh)
            return fresh
        }

        private fun presetDefaultsForStore(presetId: Int): EosQsStudioSync.PresetDefaults =
            when (presetId) {
                1 -> EosQsStudioSync.PresetDefaults(
                    columnsOverride = null,
                    tileHeightDp = 72,
                    activeCornerPercent = 50,
                    inactiveCornerPercent = 50,
                    fillStyle = "solid_accent",
                    iconShapeKey = "circle",
                    labelMode = "below",
                    customChrome = true,
                )
                2 -> EosQsStudioSync.PresetDefaults(
                    columnsOverride = null,
                    tileHeightDp = 72,
                    activeCornerPercent = 36,
                    inactiveCornerPercent = 50,
                    fillStyle = "glass",
                    iconShapeKey = "squircle",
                    labelMode = "inside",
                    customChrome = true,
                )
                3 -> EosQsStudioSync.PresetDefaults(
                    columnsOverride = null,
                    tileHeightDp = 76,
                    activeCornerPercent = 29,
                    inactiveCornerPercent = 29,
                    fillStyle = "tonal_container",
                    iconShapeKey = "four_sided_cookie",
                    labelMode = "inside",
                    customChrome = true,
                )
                4 -> EosQsStudioSync.PresetDefaults(
                    columnsOverride = null,
                    tileHeightDp = 70,
                    activeCornerPercent = 22,
                    inactiveCornerPercent = 22,
                    fillStyle = "outline",
                    iconShapeKey = "square",
                    labelMode = "inside",
                    customChrome = true,
                )
                5 -> EosQsStudioSync.PresetDefaults(
                    columnsOverride = null,
                    tileHeightDp = 74,
                    activeCornerPercent = 38,
                    inactiveCornerPercent = 50,
                    fillStyle = "tonal_container",
                    iconShapeKey = "seven_sided_cookie",
                    labelMode = "inside",
                    customChrome = true,
                )
                else -> EosQsStudioSync.PresetDefaults(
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
    }

    private val initialSession: PureBlackSessionSnapshot =
        resolveOrCreateSession(store, sessionStore, restoredSnapshot, isFreshLaunch)

    var initialEosBlack: Int = initialSession.initialEosBlack
        private set

    var initialBerryBlack: Int = initialSession.initialBerryBlack
        private set

    var autoClearedPureBlack: Boolean = initialSession.autoClearedPureBlack
        private set

    val pureBlackAutoCleared: Boolean
        get() = autoClearedPureBlack

    val pureBlackSessionSnapshot: PureBlackSessionSnapshot
        get() = PureBlackSessionSnapshot(
            initialEosBlack = initialEosBlack,
            initialBerryBlack = initialBerryBlack,
            autoClearedPureBlack = autoClearedPureBlack,
        )

    private val listeners = CopyOnWriteArraySet<Listener>()

    var snapshot: Snapshot = readSnapshot()
        private set

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun reload() {
        publishUpdatedSnapshot(readSnapshot())
    }

    /** Clears persisted Pure Black session snapshot on explicit tour exit or completion. */
    fun clearSession() {
        sessionStore.clear()
    }

    /** Re-initializes Pure Black baseline from current live settings on a fresh Studio replay. */
    fun resetForFreshReplay() {
        val fresh = resolveOrCreateSession(
            store = store,
            sessionStore = sessionStore,
            restoredSnapshot = null,
            isFreshLaunch = true,
        )
        initialEosBlack = fresh.initialEosBlack
        initialBerryBlack = fresh.initialBerryBlack
        autoClearedPureBlack = fresh.autoClearedPureBlack
        publishUpdatedSnapshot(readSnapshot())
    }

    fun selectGlassMaterial(materialId: Int) {
        val clamped = materialId.coerceIn(GLASS_SOLID, GLASS_LIQUID)
        store.putSystemInt(Settings.System.EOS_GLASS_MATERIAL, clamped)
        val eosBlack = store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, 0)
        val berryBlack = store.getSecureInt(KEY_BERRY_BLACK_THEME, 0)
        var nextPureBlackActive = eosBlack == 1 || berryBlack == 1
        if (clamped in GLASS_FROSTED..GLASS_LIQUID && nextPureBlackActive) {
            store.putSecureInt(Settings.Secure.EOS_BLACK_THEME, 0)
            store.putSecureInt(KEY_BERRY_BLACK_THEME, 0)
            autoClearedPureBlack = true
            nextPureBlackActive = false
            sessionStore.write(pureBlackSessionSnapshot)
        } else if (clamped == GLASS_SOLID && autoClearedPureBlack) {
            store.putSecureInt(Settings.Secure.EOS_BLACK_THEME, initialEosBlack)
            store.putSecureInt(KEY_BERRY_BLACK_THEME, initialBerryBlack)
            autoClearedPureBlack = false
            nextPureBlackActive = initialEosBlack == 1 || initialBerryBlack == 1
            sessionStore.write(pureBlackSessionSnapshot)
        }
        publishUpdatedSnapshot(
            snapshot.copy(
                glassMaterial = clamped,
                pureBlackActive = nextPureBlackActive,
                autoClearedPureBlack = autoClearedPureBlack,
            )
        )
    }

    fun setGlassBlurStrength(strength: Int) {
        val clamped = strength.coerceIn(0, 100)
        store.putSystemInt(Settings.System.EOS_GLASS_BLUR_STRENGTH, clamped)
        publishUpdatedSnapshot(snapshot.copy(glassBlurStrength = clamped))
    }

    fun setGlassRimLight(rimLight: Int) {
        val clamped = rimLight.coerceIn(0, 100)
        store.putSystemInt(Settings.System.EOS_GLASS_RIM_LIGHT, clamped)
        publishUpdatedSnapshot(snapshot.copy(glassRimLight = clamped))
    }

    fun selectQsPreset(presetId: Int) {
        val clamped = presetId.coerceIn(0, 5)
        store.applyQsPreset(clamped)
        publishUpdatedSnapshot(snapshot.copy(qsPreset = clamped))
    }

    fun setQsVolumeSliderEnabled(enabled: Boolean) {
        store.setQsVolumeSliderEnabled(enabled)
        publishUpdatedSnapshot(snapshot.copy(qsVolumeSliderEnabled = enabled))
    }

    fun setPieEnabled(enabled: Boolean) {
        store.putSystemInt(Settings.System.EOS_PIE_ENABLED, if (enabled) 1 else 0)
        publishUpdatedSnapshot(snapshot.copy(pieEnabled = enabled))
    }

    fun selectPieStyle(styleId: Int) {
        val clamped = styleId.coerceIn(PIE_STYLE_CLASSIC, PIE_STYLE_NEON)
        store.putSystemInt(Settings.System.EOS_PIE_STYLE, clamped)
        publishUpdatedSnapshot(snapshot.copy(pieStyle = clamped))
    }

    fun selectPieEdges(edgesId: Int) {
        val clamped = edgesId.coerceIn(PIE_EDGES_LEFT, PIE_EDGES_BOTH)
        store.putSystemInt(Settings.System.EOS_PIE_EDGES, clamped)
        publishUpdatedSnapshot(snapshot.copy(pieEdges = clamped))
    }

    fun markTourCompleted(buildVersion: String) {
        store.putSecureInt(
            Settings.Secure.EOS_WHATS_NEW_SEEN_REV,
            WhatsNewCatalog.LATEST_CATALOG_REV,
        )
        store.putSecureString(Settings.Secure.EOS_WHATS_NEW_SEEN_BUILD, buildVersion)
        store.putSecureString(Settings.Secure.EOS_WHATS_NEW_INSTALL_MODE, "")
        sessionStore.clear()
        for (listener in listeners) {
            listener.onStateChanged(snapshot)
        }
    }

    private fun publishUpdatedSnapshot(next: Snapshot) {
        snapshot = next
        for (listener in listeners) {
            listener.onStateChanged(next)
        }
    }

    private fun readSnapshot(): Snapshot {
        val eosBlack = store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, 0) == 1
        val berryBlack = store.getSecureInt(KEY_BERRY_BLACK_THEME, 0) == 1
        return Snapshot(
            glassMaterial = store.getSystemInt(
                Settings.System.EOS_GLASS_MATERIAL,
                GLASS_SOLID,
            ).coerceIn(GLASS_SOLID, GLASS_LIQUID),
            glassBlurStrength = store.getSystemInt(
                Settings.System.EOS_GLASS_BLUR_STRENGTH,
                DEFAULT_GLASS_BLUR_STRENGTH,
            ).coerceIn(0, 100),
            glassRimLight = store.getSystemInt(
                Settings.System.EOS_GLASS_RIM_LIGHT,
                DEFAULT_GLASS_RIM_LIGHT,
            ).coerceIn(0, 100),
            pureBlackActive = eosBlack || berryBlack,
            autoClearedPureBlack = autoClearedPureBlack,
            qsPreset = store.readQsPresetId().coerceIn(0, 5),
            qsVolumeSliderEnabled = store.isQsVolumeSliderEnabled(),
            pieEnabled = store.getSystemInt(Settings.System.EOS_PIE_ENABLED, 0) != 0,
            pieStyle = store.getSystemInt(
                Settings.System.EOS_PIE_STYLE,
                PIE_STYLE_CLASSIC,
            ).coerceIn(PIE_STYLE_CLASSIC, PIE_STYLE_NEON),
            pieEdges = store.getSystemInt(
                Settings.System.EOS_PIE_EDGES,
                PIE_EDGES_BOTH,
            ).coerceIn(PIE_EDGES_LEFT, PIE_EDGES_BOTH),
        )
    }
}
