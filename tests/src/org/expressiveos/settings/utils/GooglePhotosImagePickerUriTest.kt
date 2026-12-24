/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.utils

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.android.systemui.eos.EosSameThreadWatchdogRule
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GooglePhotosImagePickerUriTest {

    @Rule(order = 1)
    @JvmField
    val perTestTimeout: TestRule = EosSameThreadWatchdogRule(timeoutMs = 15_000L)

    private lateinit var appContext: Application
    private lateinit var backingPngFile: File
    private val createdFiles = mutableListOf<File>()

    class FakeGooglePhotosProvider : ContentProvider() {
        companion object {
            const val AUTHORITY = "com.google.android.apps.photos.contentprovider"
            val allowedUris = LinkedHashSet<Uri>()
            lateinit var pngFile: File
        }

        override fun onCreate(): Boolean = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (uri !in allowedUris) {
                throw FileNotFoundException("URI not granted by picker: $uri")
            }
            return ParcelFileDescriptor.open(pngFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
            val pfd = openFile(uri, mode)
            return AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        }

        override fun getType(uri: Uri): String? = if (uri in allowedUris) "image/png" else null
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        backingPngFile = File.createTempFile("fake_google_photos_src_", ".png").also {
            createdFiles.add(it)
        }
        val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.CYAN)
        FileOutputStream(backingPngFile).use { out ->
            assertThat(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)).isTrue()
        }
        bitmap.recycle()

        FakeGooglePhotosProvider.allowedUris.clear()
        FakeGooglePhotosProvider.pngFile = backingPngFile
        Robolectric.setupContentProvider(
            FakeGooglePhotosProvider::class.java,
            FakeGooglePhotosProvider.AUTHORITY,
        )
    }

    @After
    fun tearDown() {
        FakeGooglePhotosProvider.allowedUris.clear()
        createdFiles.forEach { file ->
            runCatching { file.delete() }
        }
        createdFiles.clear()
    }

    @Test
    fun saveImageToInternalStorage_googlePhotosCloudMediaKeyUri_readsDirectProviderStream() {
        // Google Photos URI whose segment[2] decodes to an ungranted content:// URI while the
        // outer picker URI itself has temporary read access on FakeGooglePhotosProvider.
        val ungrantedInner = "content%3A%2F%2F${FakeGooglePhotosProvider.AUTHORITY}%2Fungranted%2F99"
        val photosUri = Uri.parse(
            "content://${FakeGooglePhotosProvider.AUTHORITY}/-1/1/" +
                "$ungrantedInner/ORIGINAL/NONE/1948271"
        )
        FakeGooglePhotosProvider.allowedUris.add(photosUri)

        val savedPath = ImageUtils.saveImageToInternalStorage(
            appContext,
            photosUri,
            "lockscreen_aod_image",
            "LOCKSCREEN_CUSTOM_AOD_IMAGE",
        )

        assertThat(savedPath).isNotNull()
        val savedFile = File(savedPath!!).also { createdFiles.add(it) }
        assertThat(savedFile.exists()).isTrue()
        assertThat(savedFile.length()).isGreaterThan(0L)
    }

    @Test
    fun saveImageToInternalStorage_googlePhotosShortSegmentUri_readsDirectProviderStream() {
        val shortPhotosUri = Uri.parse(
            "content://${FakeGooglePhotosProvider.AUTHORITY}/item/42"
        )
        FakeGooglePhotosProvider.allowedUris.add(shortPhotosUri)

        val savedPath = ImageUtils.saveImageToInternalStorage(
            appContext,
            shortPhotosUri,
            "lockscreen_aod_image",
            "LOCKSCREEN_CUSTOM_AOD_IMAGE",
        )

        assertThat(savedPath).isNotNull()
        val savedFile = File(savedPath!!).also { createdFiles.add(it) }
        assertThat(savedFile.exists()).isTrue()
    }

    @Test
    fun saveLogoImage_googlePhotosCloudMediaKeyUri_readsDirectProviderStream() {
        val ungrantedInner = "content%3A%2F%2F${FakeGooglePhotosProvider.AUTHORITY}%2Fungranted%2F88"
        val photosUri = Uri.parse(
            "content://${FakeGooglePhotosProvider.AUTHORITY}/-1/1/" +
                "$ungrantedInner/ORIGINAL/NONE/99123"
        )
        FakeGooglePhotosProvider.allowedUris.add(photosUri)

        val savedPath = StatusBarLogoImageUtils.saveLogoImage(appContext, photosUri)

        assertThat(savedPath).isNotNull()
        val savedFile = File(savedPath!!).also { createdFiles.add(it) }
        assertThat(savedFile.exists()).isTrue()
        assertThat(savedFile.length()).isGreaterThan(0L)
    }
}
