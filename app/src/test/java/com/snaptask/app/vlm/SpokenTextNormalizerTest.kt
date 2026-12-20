package com.snaptask.app.vlm

import com.snaptask.app.domain.RecurrenceUnit
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTextNormalizerTest {

    private val today = LocalDate.of(2026, 12, 15)

    @Test
    fun `normalizes spoken bare hour after preposition`() {
        assertEquals(
            "завтра в 10:00 позвонить маме",
            SpokenTextNormalizer.normalize("завтра в десять позвонить маме"),
        )
        assertEquals(
            "в 09:00 встреча",
            SpokenTextNormalizer.normalize("в девять встреча"),
        )
        assertEquals(
            "в 22:00 принять лекарство",
            SpokenTextNormalizer.normalize("в десять часов вечера принять лекарство"),
        )
        assertEquals(
            "в 18:05 забрать посылку",
            SpokenTextNormalizer.normalize("в восемнадцать ноль пять забрать посылку"),
        )
    }

    @Test
    fun `normalizes spoken hours and minutes to colon time`() {
        assertEquals(
            "каждый вторник в 19:00 тренировка",
            SpokenTextNormalizer.normalize("каждый вторник в девятнадцать ноль ноль тренировка"),
        )
        assertEquals(
            "каждый вторник в 19:30 тренировка",
            SpokenTextNormalizer.normalize("каждый вторник в девятнадцать тридцать тренировка"),
        )
        assertEquals(
            "в 19:45 созвон",
            SpokenTextNormalizer.normalize("в девятнадцать часов сорок пять минут созвон"),
        )
        assertEquals(
            "в 15:00 приём",
            SpokenTextNormalizer.normalize("в пятнадцать часов приём"),
        )
    }

    @Test
    fun `keeps already formatted clock times untouched`() {
        assertEquals(
            "Каждый вторник в 19:00 тренировка.",
            SpokenTextNormalizer.normalize("Каждый вторник в 19:00 тренировка."),
        )
        assertEquals(
            "5 декабря в 10:00 утра позвонить врачу.",
            SpokenTextNormalizer.normalize("5 декабря в 10:00 утра позвонить врачу."),
        )
        assertEquals(
            "в 09:30 встреча",
            SpokenTextNormalizer.normalize("в 09:30 встреча"),
        )
        assertEquals(
            "встреча в 18.45",
            SpokenTextNormalizer.normalize("встреча в 18.45"),
        )
        assertEquals(
            "в 19:00:00 созвон",
            SpokenTextNormalizer.normalize("в 19:00:00 созвон"),
        )
    }

    @Test
    fun `normalizes afternoon hours with word of day`() {
        assertEquals(
            "в 14:00 стоматолог",
            SpokenTextNormalizer.normalize("в два часа дня стоматолог"),
        )
        assertEquals(
            "в среду в 14:00 стоматолог",
            SpokenTextNormalizer.normalize("в среду в два часа дня стоматолог"),
        )
        assertEquals(
            "в 17:00 встреча",
            SpokenTextNormalizer.normalize("в пять часов дня встреча"),
        )
        assertEquals(
            "в 14:00 стоматолог",
            SpokenTextNormalizer.normalize("в 2 часа дня стоматолог"),
        )
        assertEquals(
            "в 12:00 обед",
            SpokenTextNormalizer.normalize("в двенадцать часов дня обед"),
        )
        // «дня» без «часа» — это длительность, а не время суток.
        assertEquals("в два дня", SpokenTextNormalizer.normalize("в два дня"))
        assertEquals(
            "через 2 дня оплатить интернет",
            SpokenTextNormalizer.normalize("через два дня оплатить интернет"),
        )
    }

    @Test
    fun `keeps non-time number phrases untouched`() {
        assertEquals(
            "в десять раз больше",
            SpokenTextNormalizer.normalize("в десять раз больше"),
        )
        assertEquals(
            "в пять минут",
            SpokenTextNormalizer.normalize("в пять минут"),
        )
        assertEquals(
            "купить продукты молоко хлеб яйца",
            SpokenTextNormalizer.normalize("купить продукты молоко хлеб яйца"),
        )
    }

    @Test
    fun `normalizes spoken ordinals and through phrases`() {
        assertEquals(
            "5 декабря в 10:00 позвонить врачу",
            SpokenTextNormalizer.normalize("пятого декабря в десять позвонить врачу"),
        )
        assertEquals(
            "25 декабря в 18:30 концерт",
            SpokenTextNormalizer.normalize("двадцать пятого декабря в восемнадцать тридцать концерт"),
        )
        assertEquals(
            "через 2 дня оплатить интернет",
            SpokenTextNormalizer.normalize("через два дня оплатить интернет"),
        )
        assertEquals(
            "через 10 дней отчёт",
            SpokenTextNormalizer.normalize("через десять дней отчёт"),
        )
        assertEquals(
            "каждого 25 числа оплатить интернет",
            SpokenTextNormalizer.normalize("каждого двадцать пятого числа оплатить интернет"),
        )
    }

    @Test
    fun `normalized voice commands are parsed into fields`() {
        val call = EventParser.parse(
            "",
            SpokenTextNormalizer.normalize("завтра в десять позвонить маме"),
            today,
        )
        assertEquals("Позвонить маме", call.title)
        assertEquals(LocalDate.of(2026, 12, 16), call.date)
        assertEquals(LocalTime.of(10, 0), call.time)

        val training = EventParser.parse(
            "",
            SpokenTextNormalizer.normalize("каждый вторник в девятнадцать ноль ноль тренировка"),
            today,
        )
        assertEquals("Тренировка", training.title)
        assertEquals(LocalDate.of(2026, 12, 15), training.date)
        assertEquals(LocalTime.of(19, 0), training.time)
        assertEquals(RecurrenceUnit.WEEKLY, training.recurrence)

        val normalizedList = SpokenTextNormalizer.normalize("купить продукты молоко хлеб яйца")
        val shopping = EventParser.parse("", normalizedList, today)
        assertEquals("Купить продукты", shopping.title)
        assertEquals("", shopping.description)
        assertEquals("Покупки", shopping.category)
        assertEquals(listOf("Молоко", "Хлеб", "Яйца"), shopping.checklist)
        assertTrue(EventParser.shouldUseQwen(normalizedList))

        val doctorText = SpokenTextNormalizer.normalize(
            "пятого декабря в десять утра позвонить врачу",
        )
        assertEquals("5 декабря в 10:00 позвонить врачу", doctorText)
        val doctor = EventParser.parse("", doctorText, LocalDate.of(2026, 12, 1))
        assertEquals("Позвонить врачу", doctor.title)
        assertEquals(LocalDate.of(2026, 12, 5), doctor.date)
        assertEquals(LocalTime.of(10, 0), doctor.time)

        val internetText = SpokenTextNormalizer.normalize("через два дня оплатить интернет")
        val internet = EventParser.parse("", internetText, today)
        assertEquals("Оплатить интернет", internet.title)
        assertEquals(LocalDate.of(2026, 12, 17), internet.date)
        assertEquals(null, internet.time)
        assertTrue(EventParser.shouldUseQwen(internetText))

        val doctorText2 = SpokenTextNormalizer.normalize("в среду в два часа дня стоматолог")
        assertEquals("в среду в 14:00 стоматолог", doctorText2)
        val wednesdayDoctor = EventParser.parse("", doctorText2, today)
        assertEquals("Стоматолог", wednesdayDoctor.title)
        assertEquals(LocalDate.of(2026, 12, 16), wednesdayDoctor.date)
        assertEquals(LocalTime.of(14, 0), wednesdayDoctor.time)
    }
}
