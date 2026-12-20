package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import com.snaptask.app.domain.TaskPriority
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventParserTest {

    private val today = LocalDate.of(2026, 12, 15)

    private val cleanOcr = """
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

    private val photoOcr = """
        Записать пациента
        14 декабря -20 Декабря записать пациента
        Максим Арефович Уведомление Пациент прошел профилактический медосмотр втек мо
        Регистратура- результат записи
        Отделение
        Услуга
        Запись завершена
        Услуга: Прием (осмотр, консультация) врача-стоматолога повторный
        Отделение/Кабинет Стоматологическое отделение(пр. Ленина 82)123 (пр. Ленина,82) Кабинет
        первичного приема
        Врач Маслянко М.А
        Дата назначения: 14.12.2026 09:20 Понедельник
    """.trimIndent()

    @Test
    fun `parses clean screenshot event and fills address and doctor from ocr`() {
        val raw = """
            Название: Приём у врача-стоматолога
            Описание: Кабинет Стоматологическое отделение (пр. Ленина 82/123)
            Дата: 14.12.2026 09:20
            Время: 09:20
        """.trimIndent()

        val event = EventParser.parse(raw, cleanOcr, today)

        assertEquals("Приём у врача-стоматолога", event.title)
        assertEquals(
            "Стоматологическое отделение (пр. Ленина 82/123), врач Маслянко М.А.",
            event.description,
        )
        assertEquals(LocalDate.of(2026, 12, 14), event.date)
        assertEquals(LocalTime.of(9, 20), event.time)
    }

    @Test
    fun `prefers time next to date and ignores status bar clock`() {
        val ocr = """
            1:13 о н п 4.5G 100
            Записать пациента
            Регистратура - результат записи
            Услуга: Прием (осмотр, консультация) врача-стоматолога повторный
            Отделение Кабинет: Стоматологическое отделение (пр. Ленина 82 123 (пр, Ленина.82 Кабинет
            первичного приема о Маслянко М.А.
            Дата назначения 14.12.2026 09.20 Понедельник
        """.trimIndent()
        val raw = """
            Название: Приём у врача-стоматолога
            Описание: врача стоматолога повторный Отделение Кабинет: Стоматологическое отделение (пр. Ленина 82 123 (пр, Ленина.82 Кабинет первичного приема о Маслянко М.А. Дата назначения 14.12.2026 09.20 ПН нно пе.
            Дата: 14.12.2026
            Время: 01:13
        """.trimIndent()

        val event = EventParser.parse(raw, ocr, today)

        assertEquals("Приём у врача-стоматолога", event.title)
        assertEquals(
            "Стоматологическое отделение (пр. Ленина 82/123), врач Маслянко М.А.",
            event.description,
        )
        assertEquals(LocalDate.of(2026, 12, 14), event.date)
        assertEquals(LocalTime.of(9, 20), event.time)
    }

    @Test
    fun `enriches photo description with full address when model shortened it`() {
        val raw = """
            Название: Приём у врача-стоматолога
            Описание: Кабинет Стоматологическое отделение (пр. Ленина 82)
            Дата: 14.12.2026
            Время: 09:20
        """.trimIndent()

        val event = EventParser.parse(raw, photoOcr, today)

        assertEquals("Приём у врача-стоматолога", event.title)
        assertEquals(
            "Стоматологическое отделение (пр. Ленина 82/123), врач Маслянко М.А.",
            event.description,
        )
        assertEquals(LocalDate.of(2026, 12, 14), event.date)
        assertEquals(LocalTime.of(9, 20), event.time)
    }

    @Test
    fun `parses short concert note and resolves year from today`() {
        val ocr = """
            29 декабря 15:00
            Концерт
            С собой паспорт
        """.trimIndent()
        val raw = """
            Название: Концерт
            Описание: С собой паспорт
            Дата: 29.12.15
            Время: 15:00
        """.trimIndent()

        val event = EventParser.parse(raw, ocr, today)

        assertEquals("Концерт", event.title)
        assertEquals("С собой паспорт.", event.description)
        assertEquals(LocalDate.of(2026, 12, 29), event.date)
        assertEquals(LocalTime.of(15, 0), event.time)
    }

    @Test
    fun `parses short cabinet note without trusting hallucinated model title`() {
        val ocr = """
            6 января 11:30
            301 кабинет
            Взять чек-лист
        """.trimIndent()
        val raw = """
            Название: Приём у врача-стоматолога
            Описание: 301 кабинет
            Дата: 6.1.11
            Время: 11:30
        """.trimIndent()

        val event = EventParser.parse(raw, ocr, today)

        assertEquals("301 кабинет", event.title)
        assertEquals("Взять чек-лист.", event.description)
        assertEquals(LocalDate.of(2027, 1, 6), event.date)
        assertEquals(LocalTime.of(11, 30), event.time)
    }

    @Test
    fun `keeps title that comes before date in short note`() {
        val ocr = """
            Концерт
            29 декабря 15:00
            С собой паспорт
        """.trimIndent()

        val event = EventParser.parse("", ocr, today)

        assertEquals("Концерт", event.title)
        assertEquals("С собой паспорт.", event.description)
        assertEquals(LocalDate.of(2026, 12, 29), event.date)
        assertEquals(LocalTime.of(15, 0), event.time)
    }

    @Test
    fun `parses handwritten note with only cabinet and floor`() {
        val ocr = """
            15 декабря в 15:00
            345 кабинет, 4 этаж
        """.trimIndent()

        val event = EventParser.parse("", ocr, today)

        assertEquals("Кабинет 345", event.title)
        assertEquals("4 этаж.", event.description)
        assertEquals(LocalDate.of(2026, 12, 15), event.date)
        assertEquals(LocalTime.of(15, 0), event.time)
    }

    @Test
    fun `parses relative date and skips when-only line`() {
        val ocr = """
            Завтра в 15:30
            Встреча с Ивановым
            Кафе Пушкин
        """.trimIndent()

        val event = EventParser.parse("", ocr, today)

        assertEquals("Встреча с Ивановым", event.title)
        assertEquals("Кафе Пушкин.", event.description)
        assertEquals(LocalDate.of(2026, 12, 16), event.date)
        assertEquals(LocalTime.of(15, 30), event.time)
    }

    @Test
    fun `falls back to date field for time and handles markdown labels`() {
        val raw = """
            **Название:** Встреча с Ивановым
            **Описание:** Кафе Пушкин, ул. Ленина 10
            **Дата:** 05.01.2027 15:30
        """.trimIndent()
        val ocr = """
            Встреча с Ивановым
            Кафе Пушкин, ул. Ленина 10
            05.01.2027 15:30
            Принести документы
            Обсудить меню
            Подтвердить количество гостей
            Позвонить заранее
        """.trimIndent()

        val event = EventParser.parse(raw, ocr, today)

        assertEquals("Встреча с Ивановым", event.title)
        assertEquals("Кафе Пушкин, ул. Ленина 10.", event.description)
        assertEquals(LocalDate.of(2027, 1, 5), event.date)
        assertEquals(LocalTime.of(15, 30), event.time)
    }

    @Test
    fun `uses ocr service title and date when model returns malformed lines`() {
        val event = EventParser.parse("не удалось разобрать ответ", cleanOcr, today)

        assertEquals("Приём у врача-стоматолога", event.title)
        assertTrue(event.description.contains("Стоматологическое отделение"))
        assertTrue(event.description.contains("врач Маслянко М.А."))
        assertTrue(!event.description.contains("Нуретдинов"))
        assertEquals(LocalDate.of(2026, 12, 14), event.date)
        assertEquals(LocalTime.of(9, 20), event.time)
    }

    @Test
    fun `returns null date and time when text has none`() {
        val ocr = """
            Позвонить маме
            Обсудить выходные
            Купить продукты
            Проверить почту
            Позвонить сестре
            Записать идеи
            Полить цветы
        """.trimIndent()
        val raw = """
            Название: Позвонить маме
            Описание: Обсудить выходные
            Дата: нет
            Время: нет
        """.trimIndent()

        val event = EventParser.parse(raw, ocr, today)

        assertEquals("Позвонить маме", event.title)
        assertEquals("Обсудить выходные.", event.description)
        assertNull(event.date)
        assertNull(event.time)
    }

    @Test
    fun `hasAllFields detects four labeled lines`() {
        assertEquals(false, EventParser.hasAllFields("Название: А\nОписание: Б\nДата: 01.01.2027"))
        assertEquals(
            true,
            EventParser.hasAllFields("Название: А\nОписание: Б\nДата: 01.01.2027\nВремя: 10:00\n"),
        )
    }

    @Test
    fun `parses voice-like relative date, bare hour and cleans title`() {
        val ocr = "завтра в 10 позвонить маме"

        val event = EventParser.parse("", ocr, today)

        assertEquals("Позвонить маме", event.title)
        assertEquals("", event.description)
        assertEquals(LocalDate.of(2026, 12, 16), event.date)
        assertEquals(LocalTime.of(10, 0), event.time)
        assertEquals(RecurrenceUnit.NONE, event.recurrence)
        assertTrue(EventParser.shouldUseQwen(ocr))
    }

    @Test
    fun `strips spoken time of day after clock time from title`() {
        val event = EventParser.parse(
            "",
            "5 декабря в 10:00 утра позвонить врачу.",
            LocalDate.of(2026, 12, 1),
        )

        assertEquals("Позвонить врачу", event.title)
        assertEquals(LocalDate.of(2026, 12, 5), event.date)
        assertEquals(LocalTime.of(10, 0), event.time)
    }

    @Test
    fun `parses weekly recurrence and anchors nearest weekday`() {
        val ocr = "каждый вторник в 19:00 тренировка"
        val raw = """
            Название: Тренировка
            Описание: пусто
            Дата: 16.12.2026
            Время: 19:00
            Категория: пусто
            Приоритет: пусто
            Повторение: Еженедельно
            Чек-лист: пусто
        """.trimIndent()

        val event = EventParser.parse(
            rawText = raw,
            ocrText = ocr,
            today = today,
            categories = EventParser.DEFAULT_CATEGORIES,
            trustModelForShortNotes = true,
        )

        assertEquals("Тренировка", event.title)
        assertEquals("", event.description)
        assertEquals(LocalDate.of(2026, 12, 15), event.date)
        assertEquals(LocalTime.of(19, 0), event.time)
        assertEquals(RecurrenceUnit.WEEKLY, event.recurrence)
        assertNull(event.category)
        assertNull(event.priority)
        assertTrue(event.checklist.isEmpty())
        assertTrue(EventParser.shouldUseQwen(ocr))

        val wednesday = EventParser.parse("", "каждую среду в 18:30 бассейн", today)
        assertEquals("Бассейн", wednesday.title)
        assertEquals(LocalDate.of(2026, 12, 16), wednesday.date)
        assertEquals(RecurrenceUnit.WEEKLY, wednesday.recurrence)
    }

    @Test
    fun `parses monthly recurrence and infers finance category`() {
        val ocr = "каждого 20 числа в 9:00 оплатить интернет"

        val event = EventParser.parse("", ocr, today)

        assertEquals("Оплатить интернет", event.title)
        assertEquals(LocalDate.of(2026, 12, 20), event.date)
        assertEquals(LocalTime.of(9, 0), event.time)
        assertEquals(RecurrenceUnit.MONTHLY, event.recurrence)
        assertEquals("Финансы", event.category)
        assertTrue(EventParser.shouldUseQwen(ocr))
    }

    @Test
    fun `parses inline checklist, infers purchases and strips list from title`() {
        val ocr = "купить продукты: молоко, хлеб, яйца"

        val event = EventParser.parse("", ocr, today)

        assertEquals("Купить продукты", event.title)
        assertEquals("", event.description)
        assertEquals("Покупки", event.category)
        assertEquals(listOf("Молоко", "Хлеб", "Яйца"), event.checklist)
        assertTrue(EventParser.shouldUseQwen(ocr))
    }

    @Test
    fun `accepts grounded model checklist for voice without punctuation`() {
        val ocr = "купить продукты молоко хлеб яйца"
        val raw = """
            Название: Купить продукты
            Описание: пусто
            Дата: пусто
            Время: пусто
            Категория: Покупки
            Приоритет: пусто
            Повторение: Нет
            Чек-лист: молоко; хлеб; яйца
        """.trimIndent()

        val event = EventParser.parse(
            rawText = raw,
            ocrText = ocr,
            today = today,
            categories = EventParser.DEFAULT_CATEGORIES,
            trustModelForShortNotes = true,
        )

        assertEquals("Купить продукты", event.title)
        assertEquals("", event.description)
        assertEquals("Покупки", event.category)
        assertEquals(listOf("Молоко", "Хлеб", "Яйца"), event.checklist)
        assertNull(event.date)
        assertNull(event.time)
        assertTrue(EventParser.shouldUseQwen(ocr))
    }

    @Test
    fun `does not treat phrase take checklist as a real checklist`() {
        val ocr = """
            6 января 11:30
            301 кабинет
            Взять чек-лист
        """.trimIndent()

        val event = EventParser.parse("", ocr, today)

        assertEquals("301 кабинет", event.title)
        assertEquals("Взять чек-лист.", event.description)
        assertTrue(event.checklist.isEmpty())
        assertFalse(EventParser.shouldUseQwen(ocr))
    }

    @Test
    fun `rejects hallucinated category, priority and recurrence from model`() {
        val ocr = "завтра в 10 позвонить маме"
        val raw = """
            Название: Позвонить маме
            Описание: пусто
            Дата: 16.12.2026
            Время: 10:00
            Категория: Спорт
            Приоритет: Высокий
            Повторение: Еженедельно
            Чек-лист: пусто
        """.trimIndent()

        val event = EventParser.parse(
            rawText = raw,
            ocrText = ocr,
            today = today,
            categories = listOf("Учёба", "Работа", "Дом", "Покупки", "Финансы"),
            trustModelForShortNotes = true,
        )

        assertEquals("Позвонить маме", event.title)
        assertEquals(LocalDate.of(2026, 12, 16), event.date)
        assertEquals(LocalTime.of(10, 0), event.time)
        assertNull(event.category)
        assertNull(event.priority)
        assertEquals(RecurrenceUnit.NONE, event.recurrence)
        assertTrue(event.checklist.isEmpty())
    }

    @Test
    fun `detects explicit priority markers and rejects model priority without marker`() {
        assertEquals(TaskPriority.URGENT, EventParser.parse("", "срочно позвонить маме", today).priority)
        assertEquals(TaskPriority.HIGH, EventParser.parse("", "важно: подготовить отчёт", today).priority)
        assertEquals(TaskPriority.LOW, EventParser.parse("", "не срочно полить цветы", today).priority)
        assertNull(EventParser.parse("", "позвонить маме", today).priority)

        val raw = """
            Название: Позвонить маме
            Описание: пусто
            Дата: пусто
            Время: пусто
            Категория: пусто
            Приоритет: Срочный
            Повторение: Нет
            Чек-лист: пусто
        """.trimIndent()
        val plain = EventParser.parse(
            rawText = raw,
            ocrText = "позвонить маме",
            today = today,
            categories = EventParser.DEFAULT_CATEGORIES,
            trustModelForShortNotes = true,
        )
        assertNull(plain.priority)
    }

    @Test
    fun `hybrid router keeps simple qa notes on heuristics and sends complex texts to qwen`() {
        val angle = "15 декабря в 15:00\n345 кабинет, 4 этаж"
        val overwrite = "29 декабря 15:00\nКонцерт\nС собой паспорт"
        val crowded = "6 января 11:30\n301 кабинет 3 этаж\nВзять чек-лист"

        assertFalse(EventParser.shouldUseQwen(angle))
        assertFalse(EventParser.shouldUseQwen(overwrite))
        assertFalse(EventParser.shouldUseQwen(crowded))
        assertFalse(EventParser.shouldUseQwen("Позвонить маме"))
        assertFalse(EventParser.shouldUseQwen("Купить хлеб"))

        assertTrue(EventParser.shouldUseQwen("завтра в 10 позвонить маме"))
        assertTrue(EventParser.shouldUseQwen("каждый вторник в 19:00 тренировка"))
        assertTrue(EventParser.shouldUseQwen("купить продукты: молоко, хлеб, яйца"))
        assertTrue(EventParser.shouldUseQwen("купить продукты молоко хлеб яйца"))
        assertTrue(EventParser.shouldUseQwen("Срочно позвонить маме"))
        assertTrue(EventParser.shouldUseQwen("на следующей неделе встреча с врачом"))
        assertTrue(
            EventParser.shouldUseQwen(
                "строка 1\nстрока 2\nстрока 3\nстрока 4\nстрока 5\nстрока 6\nстрока 7",
            ),
        )
    }

    @Test
    fun `hasCompleteAnswer waits for all eight labeled fields`() {
        val partial = "Название: А\nОписание: Б\nДата: 01.01.2027\nВремя: 10:00\n"
        val complete = partial +
            "Категория: пусто\nПриоритет: пусто\nПовторение: Нет\nЧек-лист: пусто\n"

        assertFalse(EventParser.hasCompleteAnswer(partial))
        assertTrue(EventParser.hasCompleteAnswer(complete))
    }

    @Test
    fun `parses weekdays recurrence and anchors at nearest weekday`() {
        val ocr = "по будням в 8:00 зарядка"

        val event = EventParser.parse("", ocr, today)

        assertEquals("Зарядка", event.title)
        assertEquals(LocalDate.of(2026, 12, 15), event.date)
        assertEquals(LocalTime.of(8, 0), event.time)
        assertEquals(RecurrenceUnit.WEEKDAYS, event.recurrence)
        assertTrue(EventParser.shouldUseQwen(ocr))
    }

    @Test
    fun `parses biweekly recurrence anchored to weekday`() {
        val ocr = "каждые 2 недели во вторник в 8:00 бассейн"

        val event = EventParser.parse("", ocr, today)

        assertEquals("Бассейн", event.title)
        assertEquals(LocalDate.of(2026, 12, 15), event.date)
        assertEquals(LocalTime.of(8, 0), event.time)
        assertEquals(RecurrenceUnit.BIWEEKLY, event.recurrence)
        assertTrue(EventParser.shouldUseQwen(ocr))
    }

    @Test
    fun `parses yearly recurrence and rolls passed date to next year`() {
        val ocr = "ежегодно 9 мая в 10:00 поздравить маму"

        val event = EventParser.parse("", ocr, today)

        assertEquals("Поздравить маму", event.title)
        assertEquals(LocalDate.of(2027, 5, 9), event.date)
        assertEquals(LocalTime.of(10, 0), event.time)
        assertEquals(RecurrenceUnit.YEARLY, event.recurrence)
        assertTrue(EventParser.shouldUseQwen(ocr))
    }

    @Test
    fun `accepts new recurrence values from model only with grounded cue`() {
        assertEquals(RecurrenceUnit.WEEKDAYS, EventHeuristics.parseRecurrenceValue("По будням"))
        assertEquals(
            RecurrenceUnit.BIWEEKLY,
            EventHeuristics.parseRecurrenceValue("Каждые 2 недели"),
        )
        assertEquals(RecurrenceUnit.YEARLY, EventHeuristics.parseRecurrenceValue("Ежегодно"))

        val grounded = EventParser.parse(
            rawText = "Повторение: Ежегодно",
            ocrText = "заниматься английским ежегодно",
            today = today,
        )
        assertEquals(RecurrenceUnit.YEARLY, grounded.recurrence)

        val hallucinated = EventParser.parse(
            rawText = "Повторение: Ежегодно",
            ocrText = "позвонить маме",
            today = today,
        )
        assertEquals(RecurrenceUnit.NONE, hallucinated.recurrence)
    }
}
