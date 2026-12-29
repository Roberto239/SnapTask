package com.snaptask.app.vlm

import android.content.Context

/** Выбор офлайн-модели: основная Qwen3-1.7B (пакет) или встроенная Qwen3-0.6B. */
internal object ModelChoice {
    private const val PREFS = "model-v1"
    private const val KEY = "active"
    const val PACK_17B = "qwen3-1.7b/1"
    const val BUILTIN_06B = "builtin"

    fun selected(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, PACK_17B) ?: PACK_17B

    fun select(context: Context, value: String) {
        require(value == PACK_17B || value == BUILTIN_06B)
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value).commit())
    }

    fun installedPack(context: Context): String? = QwenPacks.active(context)?.relative
}
