package com.snaptask.app.update

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise Android JsonReader and JSONObject with signed fixtures, without the release key. */
@RunWith(AndroidJUnit4::class)
class SignedIndexDeviceTest {
    private val pair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val payload = """
        {"revision":1,"versionCode":17,"versionName":"1.5.0","minSupported":17,
         "apkUrl":"https://github.com/$REPOSITORY/releases/download/v1.5.0/fixture.apk",
         "size":609719375,"sha256":"${"a".repeat(64)}","changelog":"Тест",
         "aiConfig":{"promptVersion":1,"models":["openrouter/free"]},"packs":[]}
    """.trimIndent()

    private fun signed(text: String): String {
        val bytes = text.toByteArray()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(bytes)
            sign()
        }
        val encoder = Base64.getEncoder()
        return """{"payload":"${encoder.encodeToString(bytes)}","signature":"${encoder.encodeToString(signature)}"}"""
    }

    private fun read(envelope: String) = SignedIndex.read(envelope.toByteArray(), pair.public.encoded)

    @Test
    fun parsesRevisionAndSizeAsIntegers() {
        val release = read(signed(payload))
        assertEquals(1L, release.revision)
        assertEquals(609719375L, release.apk.size)
        assertEquals(17, release.versionCode)
        assertEquals(3_000_000_000L, read(signed(payload.replace("\"revision\":1", "\"revision\":3000000000"))).revision)
    }

    @Test
    fun rejectsInvalidEnvelopeAndSignedSchemaViolations() {
        val envelope = signed(payload)
        for (invalid in listOf(
            "$envelope{}",
            envelope.replaceFirst("{", """{"extra":1,"""),
            envelope.replaceFirst("payload", "wrong"),
            signed(payload.replaceFirst("{", """{"revision":2,""")),
            signed(payload.replaceFirst("{", """{"extra":true,""")),
            signed(payload.replace("\"revision\":1", "\"revision\":\"1\"")),
            signed(payload.replace("\"revision\":1", "\"revision\":0")),
            signed(payload.replace("openrouter/free", "provider/paid")),
        )) {
            assertThrows(UpdateFailure::class.java) { read(invalid) }
        }
    }
}
