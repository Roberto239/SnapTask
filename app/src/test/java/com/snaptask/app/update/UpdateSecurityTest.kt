package com.snaptask.app.update

import com.snaptask.app.ai.AiConfig
import java.io.File
import java.net.URI
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateSecurityTest {
    @get:Rule val folder = TemporaryFolder()
    private val base = "https://github.com/$REPOSITORY/releases/download/v2.0.0/"
    private val artifact = Artifact("${base}SnapTask.apk", 12L, "a".repeat(64))
    private val release = Release(123, 17, "2.0.0", artifact, "Тест", 16, AiConfig(), emptyList())
    private val pack = ModelPack("qwen3-1.7b", 1, 16, 3, artifact.copy(url = "${base}qwen.zip"))

    @Test fun onlyPinnedSignatureOverExactBytesIsAccepted() {
        // Ephemeral test fixtures; no signing material is persisted or exported.
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val pair = generator.generateKeyPair()
        val bytes = """{"versionCode":17}""".toByteArray()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(bytes)
            sign()
        }
        assertTrue(verifySignature(pair.public.encoded, bytes, signature))
        assertFalse(verifySignature(pair.public.encoded, bytes + 32.toByte(), signature))
        assertFalse(verifySignature(generator.generateKeyPair().public.encoded, bytes, signature))
        assertFalse(verifySignature(byteArrayOf(), bytes, signature))
        assertFalse(verifySignature(pair.public.encoded, bytes, signature.copyOf(20)))
    }

    @Test fun redirectsCannotLeaveReleaseInfrastructure() {
        assertTrue(allowedReleaseUrl(URI(INDEX_URL), false))
        assertTrue(allowedReleaseUrl(URI(artifact.url), false))
        val cdn = URI("https://release-assets.githubusercontent.com/github-production-release-asset/23/asset?sig=example")
        assertFalse(allowedReleaseUrl(cdn, false))
        assertTrue(allowedReleaseUrl(cdn, true))
        listOf(
            base.replace("https:", "http:") + "test.apk",
            base.replace(REPOSITORY, "wrong/repo") + "test.apk",
            base.replace("github.com", "github.com@elsewhere.test") + "test.apk",
            base.replace("github.com", "github.com:443") + "test.apk",
            base + "../test.apk",
            base + "%2e%2e/test.apk",
            base + "test.apk?token=bad",
            "https://release-assets.githubusercontent.com.evil.test/github-production-release-asset/test",
        ).forEach { assertFalse(it, allowedReleaseUrl(URI(it), true)) }
    }

    @Test fun versionPackageAndEntireSignerSetMustMatch() {
        val current = ApkIdentity("com.snaptask.app", 16, "1.4.1", setOf("A", "B"))
        val candidate = current.copy(versionCode = 17, versionName = "2.0.0")
        assertTrue(current.accepts(candidate, release))
        assertFalse(current.accepts(candidate.copy(packageName = "com.example"), release))
        assertFalse(current.accepts(candidate.copy(signers = setOf("B")), release))
        assertFalse(current.accepts(candidate.copy(versionCode = 18), release))
        assertFalse(candidate.accepts(candidate, release))
        assertFalse(current.copy(signers = emptySet()).accepts(candidate.copy(signers = emptySet()), release))
    }

    @Test fun rejectsCatalogRollbackAndChangesToAlreadyPublishedApk() {
        assertTrue(release.accepts(null, 16))
        assertTrue(release.accepts(release, 16))
        assertFalse(release.accepts(null, 18))
        assertFalse(release.copy(revision = 100).accepts(release, 16))
        assertFalse(release.copy(revision = 124, apk = artifact.copy(size = 22)).accepts(release, 16))
        assertTrue(release.copy(revision = 124, aiConfig = AiConfig(2)).accepts(release, 16))
    }

    @Test fun lengthsRangesAndIgnoredResume() {
        assertEquals(10L, resumeOffset(206, "bytes 10-19/20", 10, 10, 20))
        assertEquals(0L, resumeOffset(200, null, 20, 10, 20))
        assertThrows(UpdateFailure::class.java) { resumeOffset(206, "bytes 0-19/20", 20, 10, 20) }
        assertThrows(UpdateFailure::class.java) { resumeOffset(206, "bytes 10-19/21", 10, 10, 20) }
        assertThrows(UpdateFailure::class.java) { resumeOffset(200, null, 21, 0, 20) }
    }

    @Test fun integrityChecksBothSizeAndDigest() {
        val file = folder.newFile().apply { writeText("test") }
        val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val match = artifact.copy(size = file.length(), sha256 = digest)
        assertTrue(file.matchesArtifact(match))
        assertFalse(file.matchesArtifact(match.copy(size = 1)))
        file.writeText("fake")
        assertFalse(file.matchesArtifact(match))
    }

    @Test fun gateLargePackByMemoryAndInstalledVersion() {
        val heavy = pack.copy(id = "qwen3-4b")
        assertNull(heavy.incompatible(16, 12_000_000_000))
        assertTrue(heavy.incompatible(16, 11_999_999_999) != null)
        assertTrue(heavy.incompatible(15, 16_000_000_000) != null)
        assertThrows(IllegalArgumentException::class.java) { pack.copy(id = "../other") }
    }

    @Test fun badZipOrCancellationNeverSwitchesPointer() {
        val root = folder.newFolder("model-packs")
        val store = PackStorage(root)
        val files = listOf("model.onnx", "tokens.txt", "merges.txt")
        val good = zip(files)
        store.activate(pack, good, 16, 12_000_000_000) { }
        assertEquals("qwen3-1.7b/1", store.active())
        assertTrue(store.installed(pack))
        val next = pack.copy(version = 2)
        for (unsafe in listOf("../escape", "folder/model.onnx", "/root", "classes.dex", ".sha256", "a\\b")) {
            val bad = zip(files + unsafe)
            assertThrows(UpdateFailure::class.java) { store.activate(next, bad, 16, 12_000_000_000) { } }
            assertEquals(pack.relativePath, store.active())
        }
        assertThrows(UpdateFailure::class.java) {
            store.activate(next.copy(unpackedSize = 2), good, 16, 12_000_000_000) { }
        }
        assertThrows(UpdateFailure::class.java) {
            store.activate(next, zip(files.drop(1)), 16, 12_000_000_000) { }
        }
        assertThrows(InterruptedException::class.java) {
            store.activate(next, good, 16, 12_000_000_000) { throw InterruptedException() }
        }
        assertFalse(File(root, ".staging").exists())
        assertFalse(File(root, "escape").exists())
        assertEquals(pack.relativePath, store.active())
        store.useBuiltIn()
        assertNull(store.active())
    }

    private fun zip(names: List<String>): File = folder.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(1)
                zip.closeEntry()
            }
        }
    }
}
