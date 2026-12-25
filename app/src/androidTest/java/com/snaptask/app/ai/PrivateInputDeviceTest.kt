package com.snaptask.app.ai

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.snaptask.app.data.CaptureTools
import com.snaptask.app.data.PhotoStorage
import java.io.File
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic testbed data only. No provider requests, user keys or gallery permissions. */
@RunWith(AndroidJUnit4::class)
class PrivateInputDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun requireTestbed() = assumeTrue(context.packageName == "com.snaptask.app.testbed")

    @Test
    fun anonymousCatalogAndRetriesShareOnePersistentLimit() {
        val file = "quota-test-${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String?, mode: Int) =
                super.getSharedPreferences(file, mode)
        }
        val options = AiOptions(consent = true, providers = setOf(Provider.OPEN_ROUTER))
        // Only prepare request headers. No real key, connection, or response.
        val request = URL("https://example.invalid/models").openConnection() as HttpsURLConnection
        try {
            val prefs = AiPreferences(isolated)
            repeat(15) {
                prefs.authorize(options, Provider.OPEN_ROUTER, request, post = false)
                prefs.finished(request)
            }
            assertNull(request.getRequestProperty("Authorization"))
            val reopened = AiPreferences(isolated)
            assertEquals(15, reopened.settings().used)
            for (post in listOf(false, true)) {
                val error = assertThrows(AiFailure::class.java) {
                    reopened.authorize(options, Provider.OPEN_ROUTER, request, post)
                }
                assertEquals(LIMIT_MESSAGE, error.reason)
            }
        } finally {
            request.disconnect()
            context.deleteSharedPreferences(file)
        }
    }

    @Test
    fun keystoreRoundTripAndRemoval() {
        val vault = KeyVault("snaptask-test.${UUID.randomUUID()}.")
        val provider = Provider.OPEN_ROUTER
        val fake = UUID.randomUUID().toString()
        try {
            val ciphertext = vault.encrypt(provider, fake)
            assertNotEquals(ciphertext, vault.encrypt(provider, fake))
            assertEquals(fake, vault.decrypt(provider, ciphertext))
            vault.delete(provider)
            assertThrows(IllegalStateException::class.java) { vault.decrypt(provider, ciphertext) }
        } finally {
            vault.delete(provider)
        }
    }

    @Test
    fun photoIsResizedAndSourceMetadataIsRemoved() {
        val source = File.createTempFile("photo-", ".jpg", context.cacheDir)
        val outgoing = File.createTempFile("outgoing-", ".jpg", context.cacheDir)
        try {
            writeJpeg(source, Bitmap.createBitmap(2000, 1000, Bitmap.Config.ARGB_8888))
            ExifInterface(source.path).apply {
                setAttribute(ExifInterface.TAG_ARTIST, "Test Artist")
                saveAttributes()
            }
            assertEquals("Test Artist", ExifInterface(source.path).getAttribute(ExifInterface.TAG_ARTIST))
            outgoing.writeBytes(privateJpeg(source))
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(outgoing.path, bounds)
            assertEquals(1600, bounds.outWidth)
            assertEquals(800, bounds.outHeight)
            assertNull(ExifInterface(outgoing.path).getAttribute(ExifInterface.TAG_ARTIST))
        } finally {
            source.delete()
            outgoing.delete()
        }
    }

    @Test
    fun readsCodesFromPrivatePhotoFiles() = runBlocking {
        val storage = PhotoStorage(context)
        val tools = CaptureTools(context, storage)
        for ((format, text) in listOf(
            BarcodeFormat.QR_CODE to "SnapTask QA", BarcodeFormat.EAN_8 to "96385074",
            BarcodeFormat.EAN_13 to "4006381333931", BarcodeFormat.CODE_128 to "TSK-29384",
        )) {
            val matrix = MultiFormatWriter().encode(text, format, 480, 480)
            val pixels = IntArray(480 * 480) { if (matrix[it % 480, it / 480]) Color.BLACK else Color.WHITE }
            val file = storage.newPhotoFile()
            try {
                writeJpeg(file, Bitmap.createBitmap(pixels, 480, 480, Bitmap.Config.ARGB_8888))
                assertEquals(text, tools.readCode(file.path))
            } finally {
                storage.delete(file.path)
            }
        }
    }

    private fun writeJpeg(file: File, bitmap: Bitmap) {
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        } finally {
            bitmap.recycle()
        }
    }
}
