package com.snaptask.app.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.snaptask.app.data.CaptureTools
import com.snaptask.app.data.PhotoStorage
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    /** Аналог перекодирования для ручного обмена: EXIF не попадает в копию для отправки. */
    private fun privateJpeg(file: File): ByteArray {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = 1600.0 / maxOf(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize(
                (info.size.width * scale).toInt().coerceAtLeast(1),
                (info.size.height * scale).toInt().coerceAtLeast(1),
            )
        }
        return try {
            val bytes = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes))
            bytes.toByteArray()
        } finally {
            bitmap.recycle()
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
