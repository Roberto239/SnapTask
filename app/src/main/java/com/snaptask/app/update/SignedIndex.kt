package com.snaptask.app.update

import com.snaptask.app.ai.AiConfig
import com.snaptask.app.ai.only
import com.snaptask.app.ai.strictObject
import java.nio.ByteBuffer
import java.util.Base64
import org.json.JSONObject

internal object SignedIndex {
    fun read(bytes: ByteArray, pin: ByteArray): Release {
        try {
            require(bytes.size in 2..MAX_INDEX_BYTES)
            val envelope = strictObject(bytes.utf8(), MAX_INDEX_BYTES)
            envelope.only("payload", "signature")
            val payload = Base64.getDecoder().decode(envelope.string("payload"))
            val signature = Base64.getDecoder().decode(envelope.string("signature"))
            require(verifySignature(pin, payload, signature))
            val json = strictObject(payload.utf8(), MAX_INDEX_BYTES)
            json.only(
                "revision", "versionCode", "versionName", "apkUrl", "size", "sha256", "changelog",
                "minSupported", "aiConfig", "packs",
            )
            val config = json.getJSONObject("aiConfig")
            config.only("promptVersion", "models")
            val models = config.getJSONArray("models")
            val packs = json.getJSONArray("packs")
            return Release(
                revision = json.get("revision") as Long,
                versionCode = json.positive("versionCode"),
                versionName = json.string("versionName"),
                apk = json.artifact("apkUrl"),
                changelog = json.string("changelog"),
                minSupported = json.positive("minSupported"),
                aiConfig = AiConfig(
                    promptVersion = config.positive("promptVersion"),
                    models = List(models.length()) { models.get(it) as String },
                ),
                packs = List(packs.length()) { index ->
                    val pack = packs.getJSONObject(index)
                    pack.only("id", "version", "minAppVersion", "unpackedSize", "url", "size", "sha256")
                    ModelPack(
                        id = pack.string("id"),
                        version = pack.positive("version"),
                        minAppVersion = pack.positive("minAppVersion"),
                        unpackedSize = pack.get("unpackedSize") as Long,
                        archive = pack.artifact("url"),
                    )
                },
            )
        } catch (_: Exception) {
            throw UpdateFailure("Подпись или содержимое update.json не прошли проверку.")
        }
    }

    private fun ByteArray.utf8() = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(this)).toString()
    private fun JSONObject.string(key: String) = get(key) as String
    private fun JSONObject.positive(key: String) =
        (get(key) as Long).also { require(it in 1L..Int.MAX_VALUE.toLong()) }.toInt()

    private fun JSONObject.artifact(link: String) =
        Artifact(string(link), get("size") as Long, string("sha256"))
}
