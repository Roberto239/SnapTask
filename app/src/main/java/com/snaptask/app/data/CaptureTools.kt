package com.snaptask.app.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object BarcodeReader {
    private val hints = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.POSSIBLE_FORMATS to listOf(
            BarcodeFormat.QR_CODE, BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.CODE_128,
        ),
    )

    fun decode(pixels: IntArray, width: Int, height: Int): String? {
        val source = RGBLuminanceSource(width, height, pixels)
        val reader = MultiFormatReader()
        for (frame in listOf(source, source.invert())) {
            try {
                return reader.decode(BinaryBitmap(HybridBinarizer(frame)), hints).text
                    .replace("\u0000", "").trim().take(4000).takeIf { it.isNotBlank() }
            } catch (_: NotFoundException) {
                // Retry a light code printed on a dark background.
            } finally {
                reader.reset()
            }
        }
        return null
    }
}

class CaptureTools @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storage: PhotoStorage,
) {
    suspend fun readCode(path: String): String = withContext(Dispatchers.Default) {
        val image = bitmap(path)
        try {
            val w = image.width
            val h = image.height
            val pixels = IntArray(w * h)
            image.getPixels(pixels, 0, w, 0, 0, w, h)
            BarcodeReader.decode(pixels, w, h) ?: error("Код не найден. Снимите его крупнее и без бликов.")
        } finally {
            image.recycle()
        }
    }

    /** Only the recompressed copy is shared. Never grant another app access to filesDir. */
    suspend fun share(text: String, path: String?, chatGpt: Boolean): Intent = withContext(Dispatchers.IO) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text.take(32_000))
        }
        if (path != null) {
            val image = bitmap(path)
            val dir = File(context.cacheDir, "outgoing").apply { mkdirs() }
            val file = File.createTempFile("task-", ".jpg", dir)
            try {
                file.outputStream().use { require(image.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
            } finally {
                image.recycle()
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
            send.type = "image/jpeg"
            send.putExtra(Intent.EXTRA_STREAM, uri)
            send.clipData = ClipData.newUri(context.contentResolver, "SnapTask", uri)
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (chatGpt) {
            send.setPackage("com.openai.chatgpt")
            if (send.resolveActivity(context.packageManager) != null) return@withContext send
            send.setPackage(null)
        }
        Intent.createChooser(send, if (chatGpt) "Выберите ChatGPT" else "Напомнить другому")
    }

    private fun bitmap(path: String): Bitmap {
        require(storage.isOwnedPhoto(File(path))) { "Фото недоступно" }
        val image = PhotoStorage.decodePhoto(path, 1600) ?: error("Фото недоступно")
        val ratio = 1600f / maxOf(image.width, image.height)
        if (ratio >= 1f) return image
        return Bitmap.createScaledBitmap(
            image, (image.width * ratio).roundToInt().coerceAtLeast(1),
            (image.height * ratio).roundToInt().coerceAtLeast(1), true,
        ).also { if (image !== it) image.recycle() }
    }
}
