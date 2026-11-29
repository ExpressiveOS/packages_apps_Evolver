/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.holiday

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.annotation.WorkerThread
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** What a holiday theme changes. Each part can be switched off on its own. */
enum class HolidayPart {
    /** The holiday's picture on the home and lock screens. */
    WALLPAPER,

    /** The Material You colors, from the holiday's seed. */
    COLORS,

    /** The icons on Settings' main page, in the holiday's petals. */
    ICONS,

    /**
     * Expressive Studio's tiles, in the holiday's petals, and the greeting at the top of Settings
     * (HolidayHeaderController).
     */
    LOOK,

    /**
     * The colors of the glowing ExpressiveOS wordmark (in About, the Updater and the header at the
     * top of Settings) and of the easter egg's stars.
     */
    BANNER,

    /** The lock screen clock's color. Its face and font stay the user's. */
    LOCK_CLOCK,

    /** The holiday's picture at the top of Quick Settings, as its header image. */
    QS_HEADER,

    /**
     * The boot animation in the holiday's colors, from the next restart. Only the phone owner's
     * engine puts it on: it's the whole phone's.
     */
    BOOT_ANIMATION,
}

/**
 * ExpressiveOS's holiday themes: which holiday's theme should be showing, and putting it on and
 * taking it off part by part. The user's own wallpaper and colors are saved before the first
 * holiday and come back after the last one, unless the user changed them in between: then their
 * change stays.
 *
 * State lives in credential-protected storage, so nothing happens until the user has unlocked.
 * All the work runs on one background thread, never two reconciles at once.
 */
object HolidayThemes {
    private const val TAG = "HolidayThemes"

    private const val PREFS = "holiday_themes"
    private const val KEY_AUTO = "auto"
    private const val KEY_PART = "part_"
    private const val KEY_SKIPPED = "skipped"
    private const val KEY_TRIAL = "trial"
    private const val KEY_APPLIED = "applied"
    private const val KEY_APPLIED_PARTS = "applied_parts"
    private const val KEY_NOTIFIED = "notified"

    /**
     * The boot animation first, so SystemUI already takes the holiday's colors for it when the
     * colors going on have it write them; colors before the wallpaper, so the new wallpaper's
     * colors don't win, and the lock screen clock after it, so its tone is the one for the
     * holiday's lock wallpaper.
     */
    private val APPLY_ORDER = listOf(
        HolidayPart.BOOT_ANIMATION,
        HolidayPart.COLORS,
        HolidayPart.WALLPAPER,
        HolidayPart.LOCK_CLOCK,
        HolidayPart.ICONS,
        HolidayPart.BANNER,
        HolidayPart.LOOK,
        HolidayPart.QS_HEADER,
    )
    /**
     * The boot animation first, so the user's own colors going back have SystemUI write theirs
     * for it, not the holiday's; colors before the wallpaper, so SystemUI judges the user's own
     * colors against the wallpaper put back (keeping a wallpaper color option of that wallpaper,
     * dropping any other), as it does for any wallpaper change.
     */
    private val RESTORE_ORDER = listOf(
        HolidayPart.BOOT_ANIMATION,
        HolidayPart.QS_HEADER,
        HolidayPart.LOCK_CLOCK,
        HolidayPart.LOOK,
        HolidayPart.BANNER,
        HolidayPart.ICONS,
        HolidayPart.COLORS,
        HolidayPart.WALLPAPER,
    )

    private val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, TAG) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val evaluating = Any()

    /** A theme to show: [holiday] in [parts], by date in [window], or a trial when it's null. */
    private class Plan(val holiday: Holiday, val window: DateWindow?, val parts: Set<HolidayPart>)

    // -------------------------------------------------------------------------
    // Settings: a change takes effect at the next [evaluate], which the page runs through
    // HolidayActionReceiver.evaluate
    // -------------------------------------------------------------------------

    fun isAuto(context: Context): Boolean = prefs(context)?.getBoolean(KEY_AUTO, false) ?: false

    fun setAuto(context: Context, on: Boolean) {
        prefs(context)?.edit()?.putBoolean(KEY_AUTO, on)?.apply()
    }

    fun isPartOn(context: Context, part: HolidayPart): Boolean =
        prefs(context)?.getBoolean(KEY_PART + part.name, true) ?: true

    fun setPartOn(context: Context, part: HolidayPart, on: Boolean) {
        val editor = prefs(context)?.edit() ?: return
        editor.putBoolean(KEY_PART + part.name, on)
        // Switched back on, the Quick Settings picture is asked for again, though the user turned
        // the header image off during a holiday
        if (part == HolidayPart.QS_HEADER && on) HolidayQsHeader.askAgain(editor)
        editor.apply()
    }

    /**
     * Whether the Quick Settings picture stays off, the user having turned the header image off
     * during a holiday: switching its part off and on asks for it again.
     */
    fun isQsHeaderHeldOff(context: Context): Boolean =
        prefs(context)?.let { HolidayQsHeader.isHeldOff(context, it) } ?: false

    /**
     * Whether the boot animation can take a holiday's colors for this user: the phone's owner, on
     * a build with the holiday animation. The page leaves its part out otherwise.
     */
    fun isBootAnimationOffered(context: Context): Boolean = try {
        HolidayBootAnim.isOffered(context)
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't check for the holiday boot animation", e)
        false
    }

    fun trial(context: Context): Holiday? = prefs(context)?.let { trial(it) }

    fun setTrial(context: Context, holiday: Holiday?) {
        prefs(context)?.edit()?.putString(KEY_TRIAL, holiday?.id)?.apply()
    }

    /** The theme showing now. */
    fun applied(context: Context): Holiday? = prefs(context)?.let { applied(it) }

    /** The holiday whose dates hold [today], with its window, ignoring auto and skips. */
    fun scheduled(today: LocalDate = LocalDate.now()): Pair<Holiday, DateWindow>? {
        val holiday = HolidayCatalog.activeOn(today) ?: return null
        val window = holiday.windowContaining(today) ?: return null
        return holiday to window
    }

    fun isSkipped(context: Context, holiday: Holiday, window: DateWindow): Boolean =
        prefs(context)?.let { isSkipped(it, holiday, window) } ?: false

    /** Turns [scheduled]'s theme off until the holiday comes round again next year. */
    fun skipThisYear(context: Context) {
        skip(context, null)
    }

    /** The notification's "Skip this year": [skip], then puts the theme off. */
    internal fun skipThisYear(context: Context, key: String?, onDone: (() -> Unit)?) {
        skip(context, key)
        evaluateAsync(context, onDone)
    }

    /**
     * Skips the window [key] names (a [skipKey], as the notification carries it: by the time it's
     * tapped the date may have moved on to the next holiday), or [scheduled]'s when it's null.
     */
    private fun skip(context: Context, key: String?) {
        val prefs = prefs(context)
        val named: Holiday? = key?.let { HolidayCatalog.byId(it.substringBefore(':')) }
        val skip: Pair<Holiday, String>? = if (key != null && named != null) {
            named to key
        } else {
            scheduled()?.let { (holiday, window) -> holiday to skipKey(holiday, window) }
        }
        if (prefs != null && skip != null) {
            val (holiday, windowKey) = skip
            val editor = prefs.edit().putStringSet(KEY_SKIPPED, skipped(prefs) + windowKey)
            // Trying the very holiday that's on would keep it showing
            if (trial(prefs) == holiday) editor.remove(KEY_TRIAL)
            editor.apply()
        }
    }

    /** Undoes [skipThisYear] for [scheduled]'s window. */
    fun unskip(context: Context) {
        val prefs = prefs(context)
        val scheduled = scheduled()
        if (prefs != null && scheduled != null) {
            val (holiday, window) = scheduled
            prefs.edit()
                .putStringSet(KEY_SKIPPED, skipped(prefs) - skipKey(holiday, window))
                .apply()
        }
    }

    /**
     * What Studio's tiles are drawn in, and the holiday the header at the top of Settings greets:
     * the applied holiday while its LOOK part is applied.
     */
    fun studioHoliday(context: Context): Holiday? {
        val prefs = prefs(context) ?: return null
        return if (HolidayPart.LOOK in appliedParts(prefs)) applied(prefs) else null
    }

    /**
     * For [listen]: calls [onChange] on the main thread each time the theme showing changes
     * ([applied], its parts and so [studioHoliday]), with true, or the one tried, with false.
     */
    fun listener(onChange: (applied: Boolean) -> Unit) =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                // Null when all of it went
                null, KEY_APPLIED, KEY_APPLIED_PARTS -> onChange(true)
                KEY_TRIAL -> onChange(false)
            }
        }

    /**
     * Has [listener] follow the engine's state until [unlisten]. The state holds it weakly, so
     * the caller keeps it.
     */
    fun listen(context: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs(context)?.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unlisten(context: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs(context)?.unregisterOnSharedPreferenceChangeListener(listener)
    }

    // -------------------------------------------------------------------------
    // Reconciling
    // -------------------------------------------------------------------------

    /**
     * Puts on the theme that should be showing now and takes off what shouldn't, then sets the
     * alarm for the next date that can change it. Blocking IO; [evaluateAsync] runs it on the
     * engine's thread.
     */
    @WorkerThread
    fun evaluate(context: Context) {
        synchronized(evaluating) {
            val prefs = prefs(context) ?: return
            // A work profile shares its parent's screen, and the parent shows the theme
            if (context.getSystemService(UserManager::class.java)?.isProfile == true) return
            val isAutoBefore = prefs.getBoolean(KEY_AUTO, false)
            val hasTrialBefore = trial(prefs) != null
            val hasAppliedBefore = applied(prefs) != null || appliedParts(prefs).isNotEmpty()
            if (!isAutoBefore && !hasTrialBefore && !hasAppliedBefore) {
                try {
                    HolidayNotifications.cancel(context)
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't cancel the holiday theme notification", e)
                }
                cancelAlarm(context)
                unregisterScreenOffReceiver(context)
                return
            }
            val today = LocalDate.now()
            val plan = try {
                planFor(context, prefs, today)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't work out the holiday theme", e)
                return
            }
            val applied = try {
                reconcile(context, prefs, plan)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't update the holiday theme", e)
                appliedParts(prefs)
            }
            try {
                updateNotification(context, prefs, plan, applied)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't update the holiday theme notification", e)
            }
            try {
                val isAuto = prefs.getBoolean(KEY_AUTO, false)
                val hasTrial = trial(prefs) != null
                val hasApplied = applied(prefs) != null || appliedParts(prefs).isNotEmpty()
                val retry = pending(context, prefs, plan)
                if (!isAuto && !hasTrial && !hasApplied) {
                    cancelAlarm(context)
                } else if (isAuto || retry) {
                    schedule(context, today, retry)
                } else {
                    cancelAlarm(context)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't schedule the next holiday theme change", e)
            }
            unregisterScreenOffReceiver(context)
        }
    }

    /** Runs [evaluate] on the engine's thread, then [onDone] on the main thread. */
    fun evaluateAsync(context: Context, onDone: (() -> Unit)? = null) {
        runAsync(context, onDone) { evaluate(it) }
    }

    @Volatile
    private var screenOffReceiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (Intent.ACTION_SCREEN_OFF == intent.action) {
                unregisterScreenOffReceiver(context)
                evaluateAsync(context)
            }
        }
    }

    private fun registerScreenOffReceiver(app: Context) {
        synchronized(screenOffReceiver) {
            if (!screenOffReceiverRegistered) {
                try {
                    app.registerReceiver(
                        screenOffReceiver,
                        IntentFilter(Intent.ACTION_SCREEN_OFF),
                        Context.RECEIVER_NOT_EXPORTED,
                    )
                    screenOffReceiverRegistered = true
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't register screen off receiver", e)
                }
            }
        }
    }

    private fun unregisterScreenOffReceiver(context: Context) {
        synchronized(screenOffReceiver) {
            if (screenOffReceiverRegistered) {
                try {
                    (context.applicationContext ?: context).unregisterReceiver(screenOffReceiver)
                } catch (ignored: Exception) {
                } finally {
                    screenOffReceiverRegistered = false
                }
            }
        }
    }

    /**
     * The alarm at a holiday's start or end. Themes switch while the screen is off, so nothing
     * jumps while the phone is in use: with the screen on, a change waits 15 minutes and looks
     * again. A user in the background isn't on the screen, so theirs doesn't wait.
     */
    fun onAlarm(context: Context) {
        onAlarm(context, null)
    }

    internal fun onAlarm(context: Context, onDone: (() -> Unit)?) {
        runAsync(context, onDone) { app ->
            val prefs = prefs(app)
            if (prefs == null) return@runAsync
            val isAuto = prefs.getBoolean(KEY_AUTO, false)
            val hasTrial = trial(prefs) != null
            val hasApplied = applied(prefs) != null || appliedParts(prefs).isNotEmpty()
            if (!isAuto && !hasTrial && !hasApplied) {
                cancelAlarm(app)
                unregisterScreenOffReceiver(app)
                return@runAsync
            }
            val screenOn = app.getSystemService(PowerManager::class.java)?.isInteractive == true
            val foreground = app.getSystemService(UserManager::class.java)?.isUserForeground == true
            if (screenOn && foreground && wouldChange(app, prefs)) {
                registerScreenOffReceiver(app)
            } else {
                unregisterScreenOffReceiver(app)
                evaluate(app)
            }
        }
    }

    private fun runAsync(context: Context, onDone: (() -> Unit)?, work: (Context) -> Unit) {
        val app = context.applicationContext ?: context
        try {
            executor.execute {
                try {
                    work(app)
                } catch (t: Throwable) {
                    Log.w(TAG, "Holiday themes failed", t)
                } finally {
                    if (onDone != null) mainHandler.post { onDone() }
                }
            }
        } catch (e: RejectedExecutionException) {
            Log.w(TAG, "Couldn't queue holiday themes work", e)
            if (onDone != null) mainHandler.post { onDone() }
        }
    }

    /** What should be showing: the trial, else the date's holiday unless off or skipped. */
    private fun planFor(context: Context, prefs: SharedPreferences, today: LocalDate): Plan? {
        val trial = trial(prefs)
        val dated = if (trial == null && prefs.getBoolean(KEY_AUTO, false)) {
            scheduled(today)?.takeIf { (holiday, window) -> !isSkipped(prefs, holiday, window) }
        } else {
            null
        }
        val holiday = trial ?: dated?.first ?: return null
        val parts = HolidayPart.entries.filter { part ->
            prefs.getBoolean(KEY_PART + part.name, true) &&
                (part != HolidayPart.WALLPAPER || wallpaperAllowed(context)) &&
                (part != HolidayPart.BOOT_ANIMATION || bootAnimationAllowed(context))
        }.toSet()
        // A theme with every part off is no theme
        return if (parts.isEmpty()) null else Plan(holiday, dated?.second, parts)
    }

    private fun wouldChange(context: Context, prefs: SharedPreferences): Boolean =
        pending(context, prefs, planFor(context, prefs, LocalDate.now()))

    /**
     * Whether what's showing isn't [plan] yet: another holiday or other parts, the wallpaper still
     * an earlier holiday's, the lock screen clock in the tone for another lock wallpaper, the
     * Quick Settings picture off though it's asked for, or the boot animation not ours or in an
     * earlier holiday's colors where a change didn't finish.
     */
    private fun pending(context: Context, prefs: SharedPreferences, plan: Plan?): Boolean {
        val parts = appliedParts(prefs)
        return plan?.holiday != applied(prefs) || plan?.parts.orEmpty() != parts ||
            (plan != null && parts.any { showsOther(context, it, plan.holiday, prefs) })
    }

    /** Applies and restores part by part, persists what's on and returns it. */
    private fun reconcile(context: Context, prefs: SharedPreferences, plan: Plan?): Set<HolidayPart> {
        val target = plan?.holiday
        val wanted = plan?.parts.orEmpty()
        val before = appliedParts(prefs)
        // Going straight from one holiday to the next, the new one goes on over the old one:
        // the user's own wallpaper and colors stay saved from before the first.
        val switching = target != applied(prefs)
        val now = before.toMutableSet()
        // A wallpaper set before its holiday was noted is the one recorded as showing
        if (HolidayPart.WALLPAPER in before) {
            applied(prefs)?.let { HolidayWallpaper.noteHoliday(context, it) }
        }
        // Colors saved before their home wallpaper was noted go with the one we set
        HolidayMonet.noteHomeWallpaper(context, prefs)
        // The holiday boot animation left on with nothing recording it (the engine's state lost,
        // or putting it on cut short) comes off: no restore would take it off otherwise
        HolidayBootAnim.sweep(context, prefs, applied = HolidayPart.BOOT_ANIMATION in before)

        // A part whose restore fails stays recorded as on, so the next evaluate tries again
        for (part in RESTORE_ORDER) {
            if (part in before && part !in wanted) {
                if (restorePart(context, part, prefs)) now -= part
            }
        }
        if (target != null) {
            for (part in APPLY_ORDER) {
                if (part !in wanted) continue
                // On already, unless it still shows an earlier holiday (it couldn't come off then),
                // the lock screen clock a tone for another lock wallpaper, the Quick Settings
                // picture is off though it's asked for, or the boot animation isn't ours or is in
                // an earlier holiday's colors where a change didn't finish
                val stale = part in before && !switching
                if (stale && !showsOther(context, part, target, prefs)) continue
                if (applyPart(context, part, target, prefs, refresh = stale)) {
                    now += part
                } else if (part in before) {
                    // Don't leave the last holiday's version showing
                    if (restorePart(context, part, prefs)) now -= part
                }
            }
        }

        val editor = prefs.edit()
        // While a part is still on (one that didn't come off), so is the holiday it shows
        val shown = target ?: applied(prefs)
        if (shown != null && now.isNotEmpty()) {
            editor.putString(KEY_APPLIED, shown.id)
        } else {
            editor.remove(KEY_APPLIED)
        }
        editor.putStringSet(KEY_APPLIED_PARTS, now.mapTo(HashSet()) { it.name })
        editor.commit()
        return if (target != null) now else emptySet()
    }

    /**
     * Puts [part] of [holiday] on, or with [refresh] onto what still shows an earlier holiday's.
     * False (or a throw, caught here) when it didn't go on.
     */
    private fun applyPart(
        context: Context,
        part: HolidayPart,
        holiday: Holiday,
        prefs: SharedPreferences,
        refresh: Boolean = false,
    ): Boolean = try {
        when (part) {
            HolidayPart.COLORS -> HolidayMonet.apply(context, holiday, prefs)
            HolidayPart.WALLPAPER -> HolidayMonet.changingWallpaper(context, prefs) {
                if (refresh) {
                    HolidayWallpaper.refresh(context, holiday)
                } else {
                    HolidayWallpaper.apply(context, holiday)
                }
            }
            HolidayPart.LOCK_CLOCK -> HolidayLockClock.apply(context, holiday, prefs)
            HolidayPart.ICONS -> HolidayOverlay.apply(context, holiday)
            HolidayPart.BANNER -> Settings.Secure.putString(
                context.contentResolver,
                HolidayCatalog.KEY_BRAND_PALETTE,
                HolidayCatalog.brandPalette(holiday),
            )
            // Studio and the Settings header read studioHoliday()
            HolidayPart.LOOK -> true
            HolidayPart.QS_HEADER -> HolidayQsHeader.apply(context, holiday, prefs)
            HolidayPart.BOOT_ANIMATION -> HolidayBootAnim.apply(context, holiday, prefs)
        }.also { applied ->
            if (!applied) Log.w(TAG, "Couldn't apply ${holiday.id}'s ${part.name}")
        }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't apply ${holiday.id}'s ${part.name}", e)
        false
    }

    /** Takes [part] off. False (or a throw, caught here) when it's still on. */
    private fun restorePart(
        context: Context,
        part: HolidayPart,
        prefs: SharedPreferences,
    ): Boolean = try {
        when (part) {
            HolidayPart.COLORS -> HolidayMonet.restore(context, prefs)
            HolidayPart.WALLPAPER -> HolidayMonet.changingWallpaper(context, prefs) {
                HolidayWallpaper.restore(context)
            }
            HolidayPart.LOCK_CLOCK -> HolidayLockClock.restore(context, prefs)
            HolidayPart.ICONS -> HolidayOverlay.remove(context)
            HolidayPart.BANNER -> Settings.Secure.putString(
                context.contentResolver, HolidayCatalog.KEY_BRAND_PALETTE, null
            )
            HolidayPart.LOOK -> true
            HolidayPart.QS_HEADER -> HolidayQsHeader.restore(context, prefs)
            HolidayPart.BOOT_ANIMATION -> HolidayBootAnim.restore(context, prefs)
        }.also { restored ->
            if (!restored) Log.w(TAG, "Couldn't restore ${part.name}")
        }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't restore ${part.name}", e)
        false
    }

    /**
     * Whether [part] shows other than [holiday]'s: the wallpaper, which can't come off while
     * wallpapers can't be set, can still show the one before a switch, the lock screen clock can
     * be in the tone for another lock wallpaper than the one up now, the Quick Settings picture
     * can be off, left off for the user, who has since asked for it again, and the boot animation
     * can be the user's own again from a restore that didn't finish, or ours in an earlier
     * holiday's colors from a switch that couldn't go on and then couldn't come off.
     */
    private fun showsOther(
        context: Context,
        part: HolidayPart,
        holiday: Holiday,
        prefs: SharedPreferences,
    ): Boolean = when (part) {
        HolidayPart.WALLPAPER ->
            HolidayWallpaper.setHoliday(context).let { it != null && it != holiday.id }
        HolidayPart.LOCK_CLOCK -> HolidayLockClock.needsRefresh(context, holiday, prefs)
        HolidayPart.QS_HEADER -> HolidayQsHeader.needsRefresh(context, prefs)
        HolidayPart.BOOT_ANIMATION -> HolidayBootAnim.needsRefresh(context, holiday, prefs)
        else -> false
    }

    private fun wallpaperAllowed(context: Context): Boolean = try {
        HolidayWallpaper.isAllowed(context)
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't check whether the wallpaper can be set", e)
        false
    }

    private fun bootAnimationAllowed(context: Context): Boolean = try {
        HolidayBootAnim.isAllowed(context)
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't check whether the boot animation can be colored", e)
        false
    }

    /** Posts "theme is on" once per holiday window by date; cancels it when that's not showing. */
    private fun updateNotification(
        context: Context,
        prefs: SharedPreferences,
        plan: Plan?,
        applied: Set<HolidayPart>,
    ) {
        val window = plan?.window
        if (plan == null || window == null || applied.isEmpty()) {
            HolidayNotifications.cancel(context)
            return
        }
        val key = skipKey(plan.holiday, window)
        if (prefs.getString(KEY_NOTIFIED, null) != key) {
            HolidayNotifications.showOn(context, plan.holiday, window)
            prefs.edit().putString(KEY_NOTIFIED, key).commit()
        }
    }

    // -------------------------------------------------------------------------
    // Scheduling
    // -------------------------------------------------------------------------

    /**
     * Wakes the engine at the start of the next day a theme can start or end, or tomorrow to
     * [retry]. Only a day a theme starts or ends needs to be on time.
     */
    private fun schedule(context: Context, today: LocalDate, retry: Boolean) {
        val change = HolidayCatalog.nextChange(today)
        val next = if (retry) today.plusDays(1) else change
        setAlarm(
            context,
            next.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        )
    }

    private fun setAlarm(context: Context, atMillis: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, HolidayActionReceiver::class.java)
                .setAction(HolidayActionReceiver.ACTION_ALARM),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Non-wakeup inexact RTC alarm so holiday transitions never wake the AP from Doze.
        alarms.set(AlarmManager.RTC, atMillis, intent)
    }

    private fun cancelAlarm(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, HolidayActionReceiver::class.java)
                .setAction(HolidayActionReceiver.ACTION_ALARM),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        ) ?: return
        alarms.cancel(intent)
        intent.cancel()
    }

    // -------------------------------------------------------------------------
    // State
    // -------------------------------------------------------------------------

    /** The engine's state, or null while the user's storage is still locked. */
    private fun prefs(context: Context): SharedPreferences? {
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return null
        return try {
            context.createCredentialProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        } catch (e: Exception) {
            Log.w(TAG, "Holiday theme state isn't available", e)
            null
        }
    }

    private fun trial(prefs: SharedPreferences): Holiday? =
        HolidayCatalog.byId(prefs.getString(KEY_TRIAL, null))

    private fun applied(prefs: SharedPreferences): Holiday? =
        HolidayCatalog.byId(prefs.getString(KEY_APPLIED, null))

    private fun appliedParts(prefs: SharedPreferences): Set<HolidayPart> =
        prefs.getStringSet(KEY_APPLIED_PARTS, null).orEmpty()
            .mapNotNullTo(HashSet()) { name -> HolidayPart.entries.firstOrNull { it.name == name } }

    private fun skipped(prefs: SharedPreferences): Set<String> =
        prefs.getStringSet(KEY_SKIPPED, null).orEmpty().toSet()

    private fun isSkipped(prefs: SharedPreferences, holiday: Holiday, window: DateWindow) =
        skipKey(holiday, window) in skipped(prefs)

    /** "<id>:<window start>", e.g. "halloween:2026-10-24". */
    internal fun skipKey(holiday: Holiday, window: DateWindow) = "${holiday.id}:${window.start}"
}
