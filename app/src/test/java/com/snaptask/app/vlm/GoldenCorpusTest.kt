package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.TaskPriority
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Золотые наборы «фото/голос → 8 полей задачи».
 *
 * Фиксируют поведение продуктового конвейера без загрузки ONNX-моделей:
 * эвристический маршрут (`QwenEventEngine` вызывает `EventParser.parse` с пустым
 * ответом модели), Qwen-маршрут (готовый ответ модели передаётся в парсер с
 * `trustModelForShortNotes = true`) и голосовой конвейер
 * (`SpokenTextNormalizer.normalize` → тот же разбор).
 *
 * Эталоны сняты с release 1.1.0. При изменении парсера, эвристик или
 * нормализатора тест покажет, какие именно кейсы и поля изменились.
 */
class GoldenCorpusTest {

    private data class Expected(
        val title: String,
        val description: String = "",
        val date: LocalDate? = null,
        val time: LocalTime? = null,
        val category: String? = null,
        val priority: TaskPriority? = null,
        val recurrence: RecurrenceUnit = RecurrenceUnit.NONE,
        val checklist: List<String> = emptyList(),
    )

    private data class PhotoCase(
        val name: String,
        val ocr: String,
        val raw: String = "",
        val expectQwen: Boolean,
        val expected: Expected,
    )

    private data class VoiceCase(
        val name: String,
        val spoken: String,
        val normalized: String,
        val raw: String = "",
        val today: LocalDate = TODAY,
        val expectQwen: Boolean,
        val expected: Expected,
    )

    @Test
    fun `photo golden corpus`() {
        val failures = ArrayList<String>()
        for (case in PHOTO_CASES) {
            val route = EventParser.shouldUseQwen(case.ocr)
            if (route != case.expectQwen) {
                failures += "${case.name}: маршрут Qwen ожидался=${case.expectQwen}, получен=$route"
            }
            if (!route && case.raw.isNotEmpty()) {
                failures += "${case.name}: ответ модели задан для эвристического маршрута"
            }
            val parsed = parseLikeProduction(case.ocr, case.raw, route, TODAY)
            compare(case.name, case.expected, parsed, failures)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `voice golden corpus`() {
        val failures = ArrayList<String>()
        for (case in VOICE_CASES) {
            val normalized = SpokenTextNormalizer.normalize(case.spoken)
            if (normalized != case.normalized) {
                failures += "${case.name}: нормализация ожидалась [${case.normalized}], получена [$normalized]"
            }
            val route = EventParser.shouldUseQwen(normalized)
            if (route != case.expectQwen) {
                failures += "${case.name}: маршрут Qwen ожидался=${case.expectQwen}, получен=$route"
            }
            if (!route && case.raw.isNotEmpty()) {
                failures += "${case.name}: ответ модели задан для эвристического маршрута"
            }
            val parsed = parseLikeProduction(normalized, case.raw, route, case.today)
            compare(case.name, case.expected, parsed, failures)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun parseLikeProduction(
        text: String,
        raw: String,
        routeToQwen: Boolean,
        today: LocalDate,
    ): EventParser.ParsedEvent =
        if (routeToQwen) {
            EventParser.parse(
                rawText = raw,
                ocrText = text,
                today = today,
                categories = EventParser.DEFAULT_CATEGORIES,
                trustModelForShortNotes = true,
            )
        } else {
            EventParser.parse(
                rawText = "",
                ocrText = text,
                today = today,
                categories = EventParser.DEFAULT_CATEGORIES,
            )
        }

    private fun compare(
        name: String,
        expected: Expected,
        actual: EventParser.ParsedEvent,
        failures: MutableList<String>,
    ) {
        fun check(field: String, want: Any?, got: Any?) {
            if (want != got) failures += "$name: $field ожидалось [$want], получено [$got]"
        }
        check("название", expected.title, actual.title)
        check("описание", expected.description, actual.description)
        check("дата", expected.date, actual.date)
        check("время", expected.time, actual.time)
        check("категория", expected.category, actual.category)
        check("приоритет", expected.priority, actual.priority)
        check("повторение", expected.recurrence, actual.recurrence)
        check("чек-лист", expected.checklist, actual.checklist)
    }

    private companion object {
        val TODAY: LocalDate = LocalDate.of(2026, 12, 15)

        fun model(
            title: String,
            description: String = "пусто",
            date: String = "пусто",
            time: String = "пусто",
            category: String = "пусто",
            priority: String = "пусто",
            recurrence: String = "Нет",
            checklist: String = "пусто",
        ): String = listOf(
            "Название: $title",
            "Описание: $description",
            "Дата: $date",
            "Время: $time",
            "Категория: $category",
            "Приоритет: $priority",
            "Повторение: $recurrence",
            "Чек-лист: $checklist",
        ).joinToString("\n")

        val MEDICAL_OCR = """
            dc.zdrav74.ru/inst
            ОбычНЫй Записать пациента
            14 декабря - 20 Декабря записать пациента ое
            Максим Арефович Уведомление: Пациент прошел профилактический медосмотр в тек. МО
            Нуретдинов Вадим
            Регистратура - результат записи
            Отделение
            Ленин
            Запись завершена
            Услуга
            Врач Пациент
            Нуретдинов Вадим Айратович
            Вид
            Записан на услугу
            Услуга: Прием (осмотр, консультация) врача-стоматолога повторный
            Отделение/Кабинет: Стоматологическое отделение (пр. Ленина 82/123 (пр. Ленина, 82) Кабинет
            первичного приема
            Врач: Маслянко М.А.
            Дата назначения: 14.12.2026 09:20 Понедельник
            Печать: Амбулаторной карты  Медицинской карты стоматологического больного
        """.trimIndent()

        val PHOTO_CASES = listOf(
            // Реальные QA-фото release 1.1.0: эвристика без загрузки Qwen.
            PhotoCase(
                name = "photo crowded (release OCR)",
                ocr = "6 января 11:30\n301 кабинет 3 этаж\nВзять чек-лист",
                expectQwen = false,
                expected = Expected(
                    title = "301 кабинет 3 этаж",
                    description = "Взять чек-лист.",
                    date = LocalDate.of(2027, 1, 6),
                    time = LocalTime.of(11, 30),
                ),
            ),
            PhotoCase(
                name = "photo crowded (single cabinet line)",
                ocr = "6 января 11:30\n301 кабинет\nВзять чек-лист",
                expectQwen = false,
                expected = Expected(
                    title = "301 кабинет",
                    description = "Взять чек-лист.",
                    date = LocalDate.of(2027, 1, 6),
                    time = LocalTime.of(11, 30),
                ),
            ),
            PhotoCase(
                name = "photo overwrite (crossed-out note)",
                ocr = "29 декабря 15:00\nКонцерт\nС собой паспорт",
                expectQwen = false,
                expected = Expected(
                    title = "Концерт",
                    description = "С собой паспорт.",
                    date = LocalDate.of(2026, 12, 29),
                    time = LocalTime.of(15, 0),
                ),
            ),
            PhotoCase(
                name = "photo angle (three lines)",
                ocr = "15 декабря в 15:00\n345 кабинет\n4 этаж",
                expectQwen = false,
                expected = Expected(
                    title = "345 кабинет",
                    description = "4 этаж.",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(15, 0),
                ),
            ),
            PhotoCase(
                name = "photo angle (single line with floor)",
                ocr = "15 декабря в 15:00\n345 кабинет, 4 этаж",
                expectQwen = false,
                expected = Expected(
                    title = "Кабинет 345",
                    description = "4 этаж.",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(15, 0),
                ),
            ),
            PhotoCase(
                name = "photo new year doctor note",
                ocr = "5 января 2027 в 10:00\nПриём у стоматолога\nВзять полис",
                expectQwen = false,
                expected = Expected(
                    title = "Приём у стоматолога",
                    description = "Взять полис.",
                    date = LocalDate.of(2027, 1, 5),
                    time = LocalTime.of(10, 0),
                ),
            ),
            PhotoCase(
                name = "photo plain note without date",
                ocr = "Позвонить маме",
                expectQwen = false,
                expected = Expected(title = "Позвонить маме"),
            ),
            PhotoCase(
                name = "photo note without date infers category",
                ocr = "Позвонить маме\nКупить хлеб",
                expectQwen = false,
                expected = Expected(
                    title = "Позвонить маме",
                    description = "Купить хлеб.",
                    category = "Покупки",
                ),
            ),
            PhotoCase(
                name = "photo numeric short date",
                ocr = "позвонить маме 16.12 в 10:00",
                expectQwen = false,
                expected = Expected(
                    title = "Позвонить маме",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(10, 0),
                ),
            ),

            // Qwen-маршрут: сложные заметки (повтор, относительная дата, список, приоритет).
            PhotoCase(
                name = "photo weekly training with priority",
                ocr = "Каждый вторник в 19:00\nТренировка\nСрочно",
                raw = model(
                    title = "Тренировка",
                    date = "15.12.2026",
                    time = "19:00",
                    priority = "Срочный",
                    recurrence = "Еженедельно",
                ),
                expectQwen = true,
                expected = Expected(
                    title = "Тренировка",
                    description = "Срочно.",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(19, 0),
                    priority = TaskPriority.URGENT,
                    recurrence = RecurrenceUnit.WEEKLY,
                ),
            ),
            PhotoCase(
                name = "photo meeting tomorrow (qwen answer)",
                ocr = "Завтра в 15:30\nВстреча с Ивановым\nКафе Пушкин",
                raw = model("Встреча с Ивановым", "Кафе Пушкин", "16.12.2026", "15:30"),
                expectQwen = true,
                expected = Expected(
                    title = "Встреча с Ивановым",
                    description = "Кафе Пушкин.",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(15, 30),
                ),
            ),
            PhotoCase(
                name = "photo meeting tomorrow (without model answer)",
                ocr = "Завтра в 15:30\nВстреча с Ивановым\nКафе Пушкин",
                expectQwen = true,
                expected = Expected(
                    title = "Встреча с Ивановым",
                    description = "Кафе Пушкин.",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(15, 30),
                ),
            ),
            PhotoCase(
                name = "photo monthly internet payment",
                ocr = "каждого 20 числа в 9:00 оплатить интернет",
                expectQwen = true,
                expected = Expected(
                    title = "Оплатить интернет",
                    date = LocalDate.of(2026, 12, 20),
                    time = LocalTime.of(9, 0),
                    category = "Финансы",
                    recurrence = RecurrenceUnit.MONTHLY,
                ),
            ),
            PhotoCase(
                name = "photo daily morning charge",
                ocr = "ежедневно в 8:00 зарядка",
                expectQwen = true,
                expected = Expected(
                    title = "Зарядка",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(8, 0),
                    recurrence = RecurrenceUnit.DAILY,
                ),
            ),
            PhotoCase(
                name = "photo checklist with colon (qwen answer)",
                ocr = "купить продукты: молоко, хлеб, яйца",
                raw = model(
                    title = "Купить продукты",
                    category = "Покупки",
                    checklist = "молоко; хлеб; яйца",
                ),
                expectQwen = true,
                expected = Expected(
                    title = "Купить продукты",
                    category = "Покупки",
                    checklist = listOf("Молоко", "Хлеб", "Яйца"),
                ),
            ),
            PhotoCase(
                name = "photo checklist with bullets (without model answer)",
                ocr = "Купить продукты:\n- молоко\n- хлеб\n- яйца",
                expectQwen = true,
                expected = Expected(
                    title = "Купить продукты",
                    category = "Покупки",
                    checklist = listOf("Молоко", "Хлеб", "Яйца"),
                ),
            ),
            PhotoCase(
                name = "photo checklist with multiline list (without model answer)",
                ocr = "купить продукты\nмолоко\nхлеб\nяйца",
                expectQwen = true,
                expected = Expected(
                    title = "Купить продукты",
                    category = "Покупки",
                    checklist = listOf("Молоко", "Хлеб", "Яйца"),
                ),
            ),
            PhotoCase(
                name = "photo medical screenshot (qwen answer)",
                ocr = MEDICAL_OCR,
                raw = model(
                    title = "Приём у врача-стоматолога",
                    description = "Кабинет Стоматологическое отделение (пр. Ленина 82/123)",
                    date = "14.12.2026 09:20",
                    time = "09:20",
                ),
                expectQwen = true,
                expected = Expected(
                    title = "Приём у врача-стоматолога",
                    description = "Стоматологическое отделение (пр. Ленина 82/123), врач Маслянко М.А.",
                    date = LocalDate.of(2026, 12, 14),
                    time = LocalTime.of(9, 20),
                ),
            ),
            PhotoCase(
                name = "photo medical screenshot (without model answer)",
                ocr = MEDICAL_OCR,
                expectQwen = true,
                expected = Expected(
                    title = "Приём у врача-стоматолога",
                    description = "Стоматологическое отделение (пр. Ленина 82/123), врач Маслянко М.А.",
                    date = LocalDate.of(2026, 12, 14),
                    time = LocalTime.of(9, 20),
                ),
            ),
            PhotoCase(
                name = "photo urgent priority marker",
                ocr = "Срочно позвонить маме",
                raw = model("Позвонить маме", priority = "Срочный"),
                expectQwen = true,
                expected = Expected(title = "Позвонить маме", priority = TaskPriority.URGENT),
            ),
            PhotoCase(
                name = "photo high priority marker",
                ocr = "Важно: подготовить отчёт",
                raw = model("Подготовить отчёт", category = "Работа", priority = "Высокий"),
                expectQwen = true,
                expected = Expected(
                    title = "Подготовить отчёт",
                    category = "Работа",
                    priority = TaskPriority.HIGH,
                ),
            ),
            PhotoCase(
                name = "photo low priority marker",
                ocr = "Не срочно полить цветы",
                raw = model("Полить цветы", priority = "Низкий"),
                expectQwen = true,
                expected = Expected(
                    title = "Полить цветы",
                    category = "Дом",
                    priority = TaskPriority.LOW,
                ),
            ),
            PhotoCase(
                name = "photo hallucinated model fields rejected",
                ocr = "завтра в 10 позвонить маме",
                raw = model(
                    title = "Позвонить маме",
                    date = "16.12.2026",
                    time = "10:00",
                    category = "Спорт",
                    priority = "Высокий",
                    recurrence = "Еженедельно",
                    checklist = "паспорт",
                ),
                expectQwen = true,
                expected = Expected(
                    title = "Позвонить маме",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(10, 0),
                ),
            ),
            PhotoCase(
                name = "photo weekdays charge",
                ocr = "по будням в 8:00 зарядка",
                expectQwen = true,
                expected = Expected(
                    title = "Зарядка",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(8, 0),
                    recurrence = RecurrenceUnit.WEEKDAYS,
                ),
            ),
            PhotoCase(
                name = "photo biweekly pool",
                ocr = "каждые 2 недели во вторник в 8:00 бассейн",
                raw = model("Бассейн", date = "15.12.2026", time = "08:00", recurrence = "Каждые 2 недели"),
                expectQwen = true,
                expected = Expected(
                    title = "Бассейн",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(8, 0),
                    recurrence = RecurrenceUnit.BIWEEKLY,
                ),
            ),
            PhotoCase(
                name = "photo yearly birthday greeting",
                ocr = "ежегодно 9 мая в 10:00 поздравить маму",
                expectQwen = true,
                expected = Expected(
                    title = "Поздравить маму",
                    date = LocalDate.of(2027, 5, 9),
                    time = LocalTime.of(10, 0),
                    recurrence = RecurrenceUnit.YEARLY,
                ),
            ),
        )

        val VOICE_CASES = listOf(
            VoiceCase(
                name = "voice call mom tomorrow (qwen answer)",
                spoken = "завтра в десять позвонить маме",
                normalized = "завтра в 10:00 позвонить маме",
                raw = model("Позвонить маме", date = "16.12.2026", time = "10:00"),
                expectQwen = true,
                expected = Expected(
                    title = "Позвонить маме",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(10, 0),
                ),
            ),
            VoiceCase(
                name = "voice call mom tomorrow (without model answer)",
                spoken = "завтра в десять позвонить маме",
                normalized = "завтра в 10:00 позвонить маме",
                expectQwen = true,
                expected = Expected(
                    title = "Позвонить маме",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(10, 0),
                ),
            ),
            VoiceCase(
                name = "voice weekly training (qwen answer)",
                spoken = "каждый вторник в девятнадцать ноль ноль тренировка",
                normalized = "каждый вторник в 19:00 тренировка",
                raw = model(
                    title = "Тренировка",
                    date = "16.12.2026",
                    time = "19:00",
                    recurrence = "Еженедельно",
                ),
                expectQwen = true,
                expected = Expected(
                    title = "Тренировка",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(19, 0),
                    recurrence = RecurrenceUnit.WEEKLY,
                ),
            ),
            VoiceCase(
                name = "voice doctor on fifth of december",
                spoken = "пятого декабря в десять утра позвонить врачу",
                normalized = "5 декабря в 10:00 позвонить врачу",
                today = LocalDate.of(2026, 12, 1),
                expectQwen = false,
                expected = Expected(
                    title = "Позвонить врачу",
                    date = LocalDate.of(2026, 12, 5),
                    time = LocalTime.of(10, 0),
                ),
            ),
            VoiceCase(
                name = "voice internet in two days (qwen answer)",
                spoken = "через два дня оплатить интернет",
                normalized = "через 2 дня оплатить интернет",
                raw = model("Оплатить интернет", date = "17.12.2026", category = "Финансы"),
                expectQwen = true,
                expected = Expected(
                    title = "Оплатить интернет",
                    date = LocalDate.of(2026, 12, 17),
                    category = "Финансы",
                ),
            ),
            VoiceCase(
                name = "voice internet in two days (without model answer)",
                spoken = "через два дня оплатить интернет",
                normalized = "через 2 дня оплатить интернет",
                expectQwen = true,
                expected = Expected(
                    title = "Оплатить интернет",
                    date = LocalDate.of(2026, 12, 17),
                    category = "Финансы",
                ),
            ),
            VoiceCase(
                name = "voice groceries list (qwen answer)",
                spoken = "купить продукты молоко хлеб яйца",
                normalized = "купить продукты молоко хлеб яйца",
                raw = model(
                    title = "Купить продукты",
                    category = "Покупки",
                    checklist = "молоко; хлеб; яйца",
                ),
                expectQwen = true,
                expected = Expected(
                    title = "Купить продукты",
                    category = "Покупки",
                    checklist = listOf("Молоко", "Хлеб", "Яйца"),
                ),
            ),
            VoiceCase(
                name = "voice groceries list (without model answer)",
                spoken = "купить продукты молоко хлеб яйца",
                normalized = "купить продукты молоко хлеб яйца",
                expectQwen = true,
                expected = Expected(
                    title = "Купить продукты",
                    category = "Покупки",
                    checklist = listOf("Молоко", "Хлеб", "Яйца"),
                ),
            ),
            VoiceCase(
                name = "voice hallucinated model fields rejected",
                spoken = "завтра в десять позвонить маме",
                normalized = "завтра в 10:00 позвонить маме",
                raw = model(
                    title = "Позвонить маме",
                    date = "16.12.2026",
                    time = "10:00",
                    category = "Спорт",
                    priority = "Высокий",
                    recurrence = "Еженедельно",
                    checklist = "паспорт",
                ),
                expectQwen = true,
                expected = Expected(
                    title = "Позвонить маме",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(10, 0),
                ),
            ),
            VoiceCase(
                name = "voice monthly internet on 25th",
                spoken = "каждого двадцать пятого числа оплатить интернет",
                normalized = "каждого 25 числа оплатить интернет",
                expectQwen = true,
                expected = Expected(
                    title = "Оплатить интернет",
                    date = LocalDate.of(2026, 12, 25),
                    category = "Финансы",
                    recurrence = RecurrenceUnit.MONTHLY,
                ),
            ),
            VoiceCase(
                name = "voice call sister day after tomorrow in the evening",
                spoken = "послезавтра в девять вечера позвонить сестре",
                normalized = "послезавтра в 21:00 позвонить сестре",
                raw = model("Позвонить сестре", date = "17.12.2026", time = "21:00"),
                expectQwen = true,
                expected = Expected(
                    title = "Позвонить сестре",
                    date = LocalDate.of(2026, 12, 17),
                    time = LocalTime.of(21, 0),
                ),
            ),
            VoiceCase(
                name = "voice training at 19 30",
                spoken = "каждый вторник в девятнадцать тридцать тренировка",
                normalized = "каждый вторник в 19:30 тренировка",
                expectQwen = true,
                expected = Expected(
                    title = "Тренировка",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(19, 30),
                    recurrence = RecurrenceUnit.WEEKLY,
                ),
            ),
            VoiceCase(
                name = "voice daily morning charge",
                spoken = "каждое утро в семь зарядка",
                normalized = "каждое утро в 07:00 зарядка",
                expectQwen = true,
                expected = Expected(
                    title = "Зарядка",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(7, 0),
                    recurrence = RecurrenceUnit.DAILY,
                ),
            ),
            VoiceCase(
                name = "voice friday evening with friends (qwen answer)",
                spoken = "в пятницу в шесть вечера встреча с друзьями",
                normalized = "в пятницу в 18:00 встреча с друзьями",
                raw = model("Встреча с друзьями", date = "18.12.2026", time = "18:00"),
                expectQwen = true,
                expected = Expected(
                    title = "Встреча с друзьями",
                    date = LocalDate.of(2026, 12, 18),
                    time = LocalTime.of(18, 0),
                ),
            ),
            VoiceCase(
                name = "voice report in three days (qwen answer)",
                spoken = "через три дня сдать отчёт",
                normalized = "через 3 дня сдать отчёт",
                raw = model("Сдать отчёт", date = "18.12.2026", category = "Работа"),
                expectQwen = true,
                expected = Expected(
                    title = "Сдать отчёт",
                    date = LocalDate.of(2026, 12, 18),
                    category = "Работа",
                ),
            ),
            VoiceCase(
                name = "voice party on 25 december",
                spoken = "двадцать пятого декабря в шесть вечера корпоратив",
                normalized = "25 декабря в 18:00 корпоратив",
                expectQwen = false,
                expected = Expected(
                    title = "Корпоратив",
                    date = LocalDate.of(2026, 12, 25),
                    time = LocalTime.of(18, 0),
                ),
            ),
            VoiceCase(
                name = "voice monday morning doctor (qwen answer)",
                spoken = "в понедельник в девять утра позвонить врачу",
                normalized = "в понедельник в 09:00 позвонить врачу",
                raw = model("Позвонить врачу", date = "21.12.2026", time = "09:00"),
                expectQwen = true,
                expected = Expected(
                    title = "Позвонить врачу",
                    date = LocalDate.of(2026, 12, 21),
                    time = LocalTime.of(9, 0),
                ),
            ),
            VoiceCase(
                name = "voice tomorrow morning call without model answer",
                spoken = "завтра в десять утра позвонить маме",
                normalized = "завтра в 10:00 позвонить маме",
                expectQwen = true,
                expected = Expected(
                    title = "Позвонить маме",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(10, 0),
                ),
            ),
            VoiceCase(
                name = "voice wednesday 2 pm doctor (without model answer)",
                spoken = "в среду в два часа дня стоматолог",
                normalized = "в среду в 14:00 стоматолог",
                expectQwen = true,
                expected = Expected(
                    title = "Стоматолог",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(14, 0),
                ),
            ),
            VoiceCase(
                name = "voice wednesday 2 pm doctor (qwen answer)",
                spoken = "в среду в два часа дня стоматолог",
                normalized = "в среду в 14:00 стоматолог",
                raw = model("Стоматолог", date = "16.12.2026", time = "14:00"),
                expectQwen = true,
                expected = Expected(
                    title = "Стоматолог",
                    date = LocalDate.of(2026, 12, 16),
                    time = LocalTime.of(14, 0),
                ),
            ),
            VoiceCase(
                name = "voice weekdays morning charge",
                spoken = "по будням в восемь утра зарядка",
                normalized = "по будням в 08:00 зарядка",
                expectQwen = true,
                expected = Expected(
                    title = "Зарядка",
                    date = LocalDate.of(2026, 12, 15),
                    time = LocalTime.of(8, 0),
                    recurrence = RecurrenceUnit.WEEKDAYS,
                ),
            ),
            VoiceCase(
                name = "voice yearly greet mom on ninth of may",
                spoken = "ежегодно девятого мая в десять утра поздравить маму",
                normalized = "ежегодно 9 мая в 10:00 поздравить маму",
                expectQwen = true,
                expected = Expected(
                    title = "Поздравить маму",
                    date = LocalDate.of(2027, 5, 9),
                    time = LocalTime.of(10, 0),
                    recurrence = RecurrenceUnit.YEARLY,
                ),
            ),
        )
    }
}
