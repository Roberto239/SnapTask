package com.snaptask.app.update

import com.snaptask.app.ai.AiConfig
import java.io.File
import java.net.URI
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec

internal const val REPOSITORY = "Roberto239/SnapTask-releases"
internal const val INDEX_URL = "https://github.com/$REPOSITORY/releases/latest/download/update.json"
internal const val PIN_PATH = "update/public-key.der"
internal const val MAX_INDEX_BYTES = 128 * 1024
internal const val MAX_UNPACKED = 6L * 1024 * 1024 * 1024

internal class UpdateFailure(val reason: String) : Exception(reason)

internal data class Artifact(val url: String, val size: Long, val sha256: String) {
    init {
        require(size in 1..2_147_483_647L && Regex("[0-9a-f]{64}").matches(sha256))
        require(allowedReleaseUrl(URI(url), redirect = false) && (url.endsWith(".zip") || url.endsWith(".apk")))
    }

    val fileName get() = "$sha256.${url.substringAfterLast('.')}"
}

internal data class ModelPack(
    val id: String,
    val version: Int,
    val minAppVersion: Int,
    val unpackedSize: Long,
    val archive: Artifact,
) {
    init {
        require(id in setOf("qwen3-0.6b", "qwen3-1.7b", "qwen3-4b"))
        require(version > 0 && minAppVersion > 0 && unpackedSize in 1..MAX_UNPACKED)
        require(archive.url.endsWith(".zip"))
    }

    val relativePath get() = "$id/$version"
    val ramGb get() = when (id) {
        "qwen3-4b" -> 12
        "qwen3-1.7b" -> 6
        else -> 4
    }

    fun incompatible(appVersion: Int, ramBytes: Long): String? = when {
        appVersion < minAppVersion -> "Сначала обновите приложение до сборки $minAppVersion."
        ramBytes < ramGb * 1_000_000_000L -> "Нужно не менее $ramGb ГБ оперативной памяти."
        else -> null
    }
}

internal data class Release(
    val revision: Long,
    val versionCode: Int,
    val versionName: String,
    val apk: Artifact,
    val changelog: String,
    val minSupported: Int,
    val aiConfig: AiConfig,
    val packs: List<ModelPack>,
) {
    init {
        require(revision > 0 && versionCode > 0 && minSupported in 1..versionCode)
        require(Regex("[a-zA-Z0-9][a-zA-Z0-9._+-]{0,63}").matches(versionName))
        require(apk.url.endsWith(".apk") && changelog.length in 1..6000 && changelog.isNotBlank())
        require(packs.size <= 3 && packs.distinctBy { it.id }.size == packs.size)
    }

    fun accepts(previous: Release?, installed: Int): Boolean {
        if (versionCode < installed) return false
        if (previous == null || this == previous) return true
        if (revision <= previous.revision || versionCode < previous.versionCode) return false
        if (versionCode == previous.versionCode && apk != previous.apk) return false
        return packs.all { pack ->
            val old = previous.packs.find { it.id == pack.id }
            old == null || pack.version > old.version || pack == old
        }
    }
}

private val githubAsset = Regex(
    """/$REPOSITORY/releases/download/[A-Za-z0-9][A-Za-z0-9._-]{0,99}/[A-Za-z0-9][A-Za-z0-9._-]{0,159}""",
)

/** Manifest URLs must name this release repository. The signed, expiring GitHub CDN URL
 * is accepted only as a redirect from the release download, never from configuration. */
internal fun allowedReleaseUrl(uri: URI, redirect: Boolean): Boolean {
    if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port != -1 || uri.rawFragment != null ||
        uri.host == null || uri.host != uri.rawAuthority || uri.normalize() != uri
    ) return false
    return when (uri.host) {
        "github.com" -> uri.rawQuery == null && (uri.toString() == INDEX_URL || githubAsset.matches(uri.rawPath))
        "release-assets.githubusercontent.com", "objects.githubusercontent.com" ->
            redirect && uri.rawPath.startsWith("/github-production-release-asset/")
        else -> false
    }
}

internal fun verifySignature(pin: ByteArray, payload: ByteArray, signature: ByteArray): Boolean {
    if (pin.size !in 64..256 || payload.size !in 2..MAX_INDEX_BYTES || signature.size !in 8..72) return false
    return runCatching {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(pin)) as ECPublicKey
        require(key.params.curve.field.fieldSize == 256 && pin.contentEquals(key.encoded))
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(payload)
            verify(signature)
        }
    }.getOrDefault(false)
}

internal fun File.matchesArtifact(asset: Artifact, checkCancelled: () -> Unit = {}): Boolean {
    if (!isFile || length() != asset.size) return false
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            checkCancelled()
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) } == asset.sha256
}
