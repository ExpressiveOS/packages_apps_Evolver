/*
 * Copyright (C) 2024-2026 Lunaris OS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.expressiveos.settings.utils

import android.app.Service
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.view.WindowManager

import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "WallpaperSubjectExtractorService"

private const val SETTING_AUTO_SUBJECT = "depth_wallpaper_auto_subject"
private const val SETTING_SUBJECT_URI = "depth_wallpaper_subject_image_uri"
private const val SETTING_DEPTH_ENABLED = "depth_wallpaper_enabled"

private const val DE_PHOTO_FILE = "wallpaper.jpg"
private const val FILE_PREFIX = "DEPTH_WALLPAPER_SUBJECT"
private const val MAX_DECODE_DIM = 2048

class WallpaperSubjectExtractorService : Service() {

    companion object {
        @JvmField
        val ACTION_EXTRACT_NOW = "com.android.intent.action.EXTRACT_DEPTH_SUBJECT_NOW"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val extractionExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "DepthWallpaperExtractor")
    }
    @Volatile private var currentGeneration = 0
    private var pendingExtraction: Runnable? = null

    private val DEBOUNCE_DELAY_MS = 500L

    private val wallpaperChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (isAutoSubjectEnabled() && isDepthEnabled()) {
                scheduleExtraction()
            } else {
                stopIfIdleOrDisabled()
            }
        }
    }

    private val colorsListener =
        WallpaperManager.OnColorsChangedListener { _, which ->
            if (which and (WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK) != 0) {
                if (isAutoSubjectEnabled() && isDepthEnabled()) {
                    scheduleExtraction()
                } else {
                    stopIfIdleOrDisabled()
                }
            }
        }

    private val depthEnabledObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (isAutoSubjectEnabled() && isDepthEnabled()) {
                scheduleExtraction()
            } else {
                stopIfIdleOrDisabled()
            }
        }
    }

    private val autoSubjectObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (isAutoSubjectEnabled() && isDepthEnabled()) {
                scheduleExtraction()
            } else {
                stopIfIdleOrDisabled()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        WallpaperManager.getInstance(this).addOnColorsChangedListener(colorsListener, handler)
        registerReceiver(
            wallpaperChangedReceiver,
            IntentFilter(Intent.ACTION_WALLPAPER_CHANGED),
            Context.RECEIVER_NOT_EXPORTED,
        )
        contentResolver.registerContentObserver(
            Settings.System.getUriFor(SETTING_DEPTH_ENABLED), false, depthEnabledObserver)
        contentResolver.registerContentObserver(
            Settings.System.getUriFor(SETTING_AUTO_SUBJECT), false, autoSubjectObserver)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXTRACT_NOW) {
            if (!isDepthEnabled()) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            scheduleExtraction(force = true, oneShotStartId = startId)
            return START_NOT_STICKY
        }
        if (!isDepthEnabled() || !isAutoSubjectEnabled()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching {
            WallpaperManager.getInstance(this).removeOnColorsChangedListener(colorsListener)
        }
        runCatching { unregisterReceiver(wallpaperChangedReceiver) }
        runCatching { contentResolver.unregisterContentObserver(depthEnabledObserver) }
        runCatching { contentResolver.unregisterContentObserver(autoSubjectObserver) }
        pendingExtraction?.let { handler.removeCallbacks(it) }
        pendingExtraction = null
        currentGeneration++
        extractionExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun isDepthEnabled() =
        Settings.System.getIntForUser(
            contentResolver, SETTING_DEPTH_ENABLED, 0, UserHandle.USER_CURRENT
        ) != 0

    private fun isAutoSubjectEnabled() =
        Settings.System.getIntForUser(
            contentResolver, SETTING_AUTO_SUBJECT, 0, UserHandle.USER_CURRENT
        ) != 0

    private fun stopIfIdleOrDisabled() {
        if (!isDepthEnabled() || !isAutoSubjectEnabled()) {
            pendingExtraction?.let { handler.removeCallbacks(it) }
            pendingExtraction = null
            currentGeneration++
            stopSelf()
        }
    }

    private fun scheduleExtraction(force: Boolean = false, oneShotStartId: Int? = null) {
        pendingExtraction?.let { handler.removeCallbacks(it) }
        val gen = ++currentGeneration
        val runnable = Runnable {
            if (extractionExecutor.isShutdown) return@Runnable
            extractionExecutor.execute {
                if (gen != currentGeneration) return@execute
                try {
                    runExtraction(force, gen)
                } catch (t: Throwable) {
                    Log.e(TAG, "Extraction failed", t)
                } finally {
                    handler.post {
                        if (gen == currentGeneration &&
                            (!isDepthEnabled() || !isAutoSubjectEnabled())
                        ) {
                            if (oneShotStartId != null) {
                                stopSelf(oneShotStartId)
                            } else {
                                stopSelf()
                            }
                        }
                    }
                }
            }
        }
        pendingExtraction = runnable
        handler.postDelayed(runnable, if (force) 0L else DEBOUNCE_DELAY_MS)
    }

    private fun runExtraction(force: Boolean, gen: Int) {
        if (!force) {
            if (!isAutoSubjectEnabled() || !isDepthEnabled()) return
        }
        if (gen != currentGeneration) return

        val storageState = Environment.getExternalStorageState()
        if (storageState != Environment.MEDIA_MOUNTED) {
            Log.e(TAG, "External storage not mounted: $storageState")
            return
        }

        val wm = WallpaperManager.getInstance(this)
        val isLive = wm.wallpaperInfo != null

        val wallpaperBitmap = loadWallpaperBitmap(wm, isLive)
        if (wallpaperBitmap == null) {
            Log.e(TAG, "loadWallpaperBitmap returned null — cannot extract")
            return
        }
        if (gen != currentGeneration) {
            wallpaperBitmap.recycle()
            return
        }

        val (cropped, _) = centerCropToDisplay(wallpaperBitmap)
        if (cropped !== wallpaperBitmap && !wallpaperBitmap.isRecycled) wallpaperBitmap.recycle()
        if (gen != currentGeneration) {
            if (!cropped.isRecycled) cropped.recycle()
            return
        }

        val segmenter = PortraitSegmenter(this)
        segmenter.init()

        if (!segmenter.isReady()) {
            Log.e(TAG, "Segmenter not ready after init() — models likely missing from assets/")
            if (!cropped.isRecycled) cropped.recycle()
            return
        }

        try {
            val foreground = segmenter.segment(cropped)
            if (foreground == null) {
                Log.w(TAG, "segment() returned null — no subject detected in wallpaper")
                return
            }
            if (gen != currentGeneration) {
                foreground.recycle()
                return
            }

            val savedPath = saveForeground(foreground)
            foreground.recycle()

            if (savedPath == null) {
                Log.e(TAG, "saveForeground() failed — check storage permissions and path")
                return
            }
            if (gen != currentGeneration) return

            Settings.System.putStringForUser(
                contentResolver,
                SETTING_SUBJECT_URI,
                savedPath,
                UserHandle.USER_CURRENT,
            )
        } finally {
            segmenter.release()
            if (!cropped.isRecycled) cropped.recycle()
        }
    }

    private fun saveForeground(foreground: Bitmap): String? {
        var file: File? = null
        return try {
            val baseDir = Environment.getExternalStorageDirectory()
            val dir = File(baseDir, "ExpressiveOS/depthwallpaper")

            if (!dir.exists() && !dir.mkdirs()) {
                Log.e(TAG, "Failed to create save directory")
                return null
            }

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            file = File(dir, "${FILE_PREFIX}_${stamp}.png")

            val compressed = FileOutputStream(file).use { out ->
                val ok = foreground.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
                ok
            }
            if (!compressed) {
                Log.e(TAG, "Bitmap.compress() returned false")
                file.delete()
                return null
            }

            dir.listFiles { _, name ->
                name.startsWith(FILE_PREFIX) && name.endsWith(".png")
            }?.forEach { old ->
                if (old != file && !old.delete()) {
                    Log.w(TAG, "Failed to delete stale subject: ${old.name}")
                }
            }

            file.absolutePath
        } catch (t: Throwable) {
            Log.e(TAG, "saveForeground failed", t)
            file?.delete()
            null
        }
    }

    private fun targetDecodeBounds(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        val maxBounds = wm?.maximumWindowMetrics?.bounds
        val dm = resources.displayMetrics
        val rawW = maxBounds?.width() ?: dm.widthPixels
        val rawH = maxBounds?.height() ?: dm.heightPixels
        val portraitW = minOf(rawW, rawH).coerceIn(720, MAX_DECODE_DIM)
        val portraitH = maxOf(rawW, rawH).coerceIn(1280, MAX_DECODE_DIM)
        return portraitW to portraitH
    }

    private fun calculateInSampleSize(outW: Int, outH: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (outW <= 0 || outH <= 0) return 1
        while (outW / inSampleSize > reqW || outH / inSampleSize > reqH) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun decodeFileBounded(path: String, reqW: Int, reqH: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, reqW, reqH)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(path, decodeOpts)
    }

    private fun loadWallpaperBitmap(wm: WallpaperManager, isLive: Boolean): Bitmap? {
        val (reqW, reqH) = targetDecodeBounds()
        if (isLive) {
            loadFromDeStorage(reqW, reqH)?.let { return it }
        }

        try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val hasBounds = wm.getWallpaperFile(WallpaperManager.FLAG_LOCK)?.use { pfd ->
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, boundsOpts)
                boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0
            } ?: false
            if (hasBounds) {
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = calculateInSampleSize(
                        boundsOpts.outWidth, boundsOpts.outHeight, reqW, reqH
                    )
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                wm.getWallpaperFile(WallpaperManager.FLAG_LOCK)?.use { pfd ->
                    val bmp = BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, decodeOpts)
                    if (bmp != null) return bmp
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Lock wallpaper load failed", t)
        }

        try {
            val drawable = wm.drawable
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                val src = drawable.bitmap
                val maxSide = max(src.width, src.height)
                return if (maxSide > MAX_DECODE_DIM) {
                    val scale = MAX_DECODE_DIM.toFloat() / maxSide
                    Bitmap.createScaledBitmap(
                        src,
                        (src.width * scale).roundToInt().coerceAtLeast(1),
                        (src.height * scale).roundToInt().coerceAtLeast(1),
                        true,
                    )
                } else {
                    src.copy(Bitmap.Config.ARGB_8888, false)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "WM drawable load failed", t)
        }

        if (!isLive) {
            loadFromDeStorage(reqW, reqH)?.let { return it }
        }

        Log.e(TAG, "All wallpaper loading strategies failed")
        return null
    }

    private fun loadFromDeStorage(reqW: Int, reqH: Int): Bitmap? {
        return try {
            val file = File(createDeviceProtectedStorageContext().filesDir, DE_PHOTO_FILE)
            if (file.exists()) decodeFileBounded(file.absolutePath, reqW, reqH) else null
        } catch (t: Throwable) {
            Log.w(TAG, "DE storage load failed", t)
            null
        }
    }

    private fun centerCropToDisplay(bitmap: Bitmap): Pair<Bitmap, Rect> {
        val wm = getSystemService(WindowManager::class.java)
        val maxBounds = wm?.maximumWindowMetrics?.bounds
        val dm = resources.displayMetrics
        val rawW = maxBounds?.width() ?: dm.widthPixels
        val rawH = maxBounds?.height() ?: dm.heightPixels
        // Lockscreen depth wallpaper always targets portrait orientation regardless of transient rotation.
        val dstW = minOf(rawW, rawH)
        val dstH = maxOf(rawW, rawH)

        val srcW = bitmap.width; val srcH = bitmap.height
        val fullRect = Rect(0, 0, srcW, srcH)

        if (dstW <= 0 || dstH <= 0) return Pair(bitmap, fullRect)

        val srcAR = srcW.toFloat() / srcH
        val dstAR = dstW.toFloat() / dstH

        val cropRect = if (srcAR > dstAR) {
            val cropW = (srcH * dstAR).roundToInt().coerceAtMost(srcW)
            val left = (srcW - cropW) / 2
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / dstAR).roundToInt().coerceAtMost(srcH)
            val top = (srcH - cropH) / 2
            Rect(0, top, srcW, top + cropH)
        }

        if (cropRect.width() >= srcW - 2 && cropRect.height() >= srcH - 2) {
            return Pair(bitmap, fullRect)
        }

        return try {
            Pair(
                Bitmap.createBitmap(bitmap, cropRect.left, cropRect.top, cropRect.width(), cropRect.height()),
                cropRect
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Center-crop failed", t)
            Pair(bitmap, fullRect)
        }
    }
}
