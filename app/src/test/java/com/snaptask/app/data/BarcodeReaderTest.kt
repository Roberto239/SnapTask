package com.snaptask.app.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeReaderTest {
    @Test fun offlineCodesBecomePlainNotes() {
        val examples = mapOf(
            BarcodeFormat.QR_CODE to "https://example.org/ticket",
            BarcodeFormat.EAN_8 to "96385074",
            BarcodeFormat.EAN_13 to "4006381333931",
            BarcodeFormat.CODE_128 to "TSK-29384",
        )
        for ((format, value) in examples) {
            val code = MultiFormatWriter().encode(value, format, 480, 480)
            val pixels = IntArray(480 * 480) { if (code[it % 480, it / 480]) 0xff000000.toInt() else -1 }
            assertEquals(value, BarcodeReader.decode(pixels, 480, 480))
        }
        assertNull(BarcodeReader.decode(IntArray(1600), 40, 40))
    }
}
