package com.snaptask.app.domain

enum class ThemeMode(val label: String) {
    SYSTEM("Системная"),
    LIGHT("Светлая"),
    DARK("Тёмная"),
    NEBULA("Небула"),
    GALAXY("Галактика"),
    SAKURA("Сакура"),
    LAVENDER("Лаванда"),
    CLOUDS("Облака"),
    NEON("Неон"),
    MOON("Лунная ночь"),
    BUTTERFLY("Бабочка"),
    AUTUMN("Осень"),
    AMETHYST("Аметист"),
    NIGHT_DRIVE("Ночной драйв"),
    SPRING_DRIVE("Весенний драйв");

    /** Обои (космические и фото) в отличие от базовых тем оформления. */
    val isWallpaper: Boolean
        get() = this != SYSTEM && this != LIGHT && this != DARK

    companion object {
        /** Базовые темы без обоев для списка «Тема оформления». */
        val baseThemes: List<ThemeMode> = listOf(SYSTEM, LIGHT, DARK)

        /** Все обои для окна выбора: «Небула», «Галактика» и 10 фотообоев. */
        val wallpapers: List<ThemeMode> = entries.filter { it.isWallpaper }
    }
}
