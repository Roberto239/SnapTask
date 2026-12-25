package com.snaptask.app.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.time.LocalDate
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.HttpsURLConnection

internal class KeyVault(private val prefix: String = "com.snaptask.ai.v1.") {
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(alias: String, create: Boolean): SecretKey {
        val existing = store().getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        check(create)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    fun encrypt(provider: Provider, secret: String): String {
        require(secret.length in 12..512 && secret.all { it.code in 33..126 })
        val alias = prefix + provider.name
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(alias, create = true))
        cipher.updateAAD(alias.toByteArray())
        val plain = secret.toByteArray()
        try {
            check(cipher.iv.size == 12)
            return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plain))
        } finally {
            plain.fill(0)
        }
    }

    fun decrypt(provider: Provider, encrypted: String): String {
        val alias = prefix + provider.name
        val bytes = Base64.getDecoder().decode(encrypted)
        require(bytes.size in 29..540)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(alias, create = false), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(alias.toByteArray())
        val plain = cipher.doFinal(bytes, 12, bytes.size - 12)
        return try { plain.toString(Charsets.UTF_8) } finally { plain.fill(0) }
    }

    fun delete(provider: Provider) = store().deleteEntry(prefix + provider.name)
}

internal data class AiSettings(val options: AiOptions, val used: Int)

/** All state transitions, key access and quota reservations are serialized. Only called on IO. */
@Singleton
internal class AiPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val prefs by lazy { context.getSharedPreferences("private-ai-v1", Context.MODE_PRIVATE) }
    private val vault = KeyVault()
    private var generation = 0L
    private var connection: HttpsURLConnection? = null
    private val cache = LinkedHashMap<String, AnalysisResult>(16, 0.75f, true)

    private fun usage() = DailyUsage(prefs.getLong("day", 0), prefs.getInt("count", 0))

    @Synchronized
    fun settings() = AiSettings(
        AiOptions(
            mode = when (val name = prefs.getString("mode", null)) {
                null -> AiMode.AUTO
                else -> AiMode.entries.find { it.name == name } ?: AiMode.OFFLINE
            },
            consent = prefs.getBoolean("consent", false),
            textOnly = prefs.getBoolean("textOnly", false),
            providers = Provider.entries.filterTo(mutableSetOf()) { prefs.contains(it.name) },
            generation = generation,
        ),
        used = usage().used(LocalDate.now().toEpochDay()),
    )

    private fun invalidate() {
        generation++
        cache.clear()
        connection?.disconnect()
        connection = null
    }

    @Synchronized
    fun setMode(mode: AiMode) {
        invalidate()
        check(prefs.edit().putString("mode", mode.name).commit())
    }

    @Synchronized
    fun setConsent(consent: Boolean, textOnly: Boolean) {
        invalidate()
        check(prefs.edit().putBoolean("consent", consent).putBoolean("textOnly", textOnly).commit())
    }

    @Synchronized
    fun setKey(provider: Provider, value: String?) {
        invalidate()
        if (value == null) {
            check(prefs.edit().remove(provider.name).commit())
            vault.delete(provider)
        } else {
            val encrypted = vault.encrypt(provider, value.trim())
            check(prefs.edit().putString(provider.name, encrypted).commit())
        }
    }

    @Synchronized
    fun cached(options: AiOptions, hash: String): AnalysisResult? {
        checkAccess(options)
        return cache[hash]
    }

    @Synchronized
    fun remember(options: AiOptions, hash: String, result: AnalysisResult) {
        checkAccess(options)
        cache[hash] = result
        if (cache.size > 12) cache.remove(cache.keys.first())
    }

    @Synchronized
    fun checkAccess(options: AiOptions) {
        if (options.generation != generation || options.mode == AiMode.OFFLINE || !options.consent) {
            throw AiFailure("Настройки анализа изменились.")
        }
    }

    @Synchronized
    fun checkLimit(provider: Provider) {
        if (usage().used(LocalDate.now().toEpochDay()) >= DAILY_LIMIT) throw AiFailure(LIMIT_MESSAGE)
        val remaining = prefs.getLong("until-$provider", 0) - System.currentTimeMillis()
        if (remaining > 0) throw AiFailure(rateMessage(provider, (remaining + 999) / 1000))
    }

    @Synchronized
    fun throttled(provider: Provider, retryAfter: String?): AiFailure {
        val now = System.currentTimeMillis()
        val seconds = retryAfterSeconds(retryAfter, now)
        prefs.edit().putLong("until-$provider", now + seconds * 1000).commit()
        return AiFailure(rateMessage(provider, seconds))
    }

    private fun rateMessage(provider: Provider, seconds: Long) =
        "${provider.label}: лимит (429). Повторите через $seconds с."

    /** Every provider request spends quota, including the anonymous model catalogue GET. */
    @Synchronized
    fun authorize(options: AiOptions, provider: Provider, request: HttpsURLConnection, post: Boolean) {
        checkAccess(options)
        checkLimit(provider)
        if (provider !in options.providers) throw AiFailure("Ключ удалён.")
        if (post) {
            val secret = try {
                vault.decrypt(provider, checkNotNull(prefs.getString(provider.name, null)))
            } catch (_: Exception) {
                throw AiFailure("${provider.label}: удалите ключ и введите его заново.")
            }
            when (provider) {
                Provider.OPEN_ROUTER -> request.setRequestProperty("Authorization", "Bearer $secret")
                Provider.GEMINI -> request.setRequestProperty("x-goog-api-key", secret)
            }
        }
        val next = usage().reserve(LocalDate.now().toEpochDay())
        if (!prefs.edit().putLong("day", next.day).putInt("count", next.count).commit()) {
            throw AiFailure("Не удалось сохранить счётчик запросов.")
        }
        connection = request
    }

    @Synchronized
    fun finished(request: HttpsURLConnection) {
        if (connection === request) connection = null
    }
}
