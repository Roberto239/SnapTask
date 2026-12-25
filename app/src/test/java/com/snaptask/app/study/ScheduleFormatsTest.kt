package com.snaptask.app.study

import com.snaptask.app.domain.RecurrenceUnit
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleFormatsTest {
    private val today = LocalDate.of(2026, 12, 23)

    @Test
    fun icsEventUsesLocationNotesEndTimeAndUnfoldsLines() {
        val ics = listOf(
            "BEGIN:VCALENDAR",
            "BEGIN:VEVENT",
            "SUMMARY:Защита лабораторной\\, часть 2",
            "DTSTART:20261225T155500",
            "DTEND:20261225T170000",
            "LOCATION:ауд. 125",
            "DESCRIPTION:Принести отчёт и ",
            " ноутбук\\; билеты",
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r\n")
        val classes = ScheduleFormats.parseIcs(ics, today, ZoneOffset.UTC)
        assertEquals(1, classes.size)
        val item = classes.single()
        val event = item.event
        assertEquals("Защита лабораторной, часть 2", event.title)
        assertEquals(LocalDate.of(2026, 12, 25), event.date)
        assertEquals(LocalTime.of(15, 55), event.time)
        assertEquals(LocalTime.of(17, 0), event.endTime)
        assertEquals(RecurrenceUnit.NONE, event.recurrence)
        assertEquals("ауд. 125 · Принести отчёт и ноутбук; билеты", event.description)
        assertEquals("ICS · Защита лабораторной, часть 2", event.rawText)
        assertNull(item.until)
    }

    @Test
    fun icsWeeklyRuleExpandsByDayAndHonoursUntil() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Семинар
            DTSTART:20261223T090000
            DTEND:20261223T103000
            RRULE:FREQ=WEEKLY;BYDAY=MO,WE;UNTIL=20261231T235959Z
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val classes = ScheduleFormats.parseIcs(ics, today, ZoneOffset.UTC)
        assertEquals(2, classes.size)
        assertEquals(listOf(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 23)), classes.map { it.event.date })
        classes.forEach { item ->
            assertEquals("Семинар", item.event.title)
            assertEquals(LocalTime.of(9, 0), item.event.time)
            assertEquals(LocalTime.of(10, 30), item.event.endTime)
            assertEquals(RecurrenceUnit.WEEKLY, item.event.recurrence)
            assertEquals(LocalDate.of(2026, 12, 31), item.until)
        }
    }

    @Test
    fun icsMovesPastWeeklySeriesToNextOccurrence() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Лекция
            DTSTART:20260105T100000
            RRULE:FREQ=WEEKLY;BYDAY=MO;UNTIL=20271231
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val item = ScheduleFormats.parseIcs(ics, today, ZoneOffset.UTC).single()
        assertEquals(LocalDate.of(2026, 12, 28), item.event.date)
        assertEquals(RecurrenceUnit.WEEKLY, item.event.recurrence)
        assertEquals(LocalDate.of(2027, 12, 31), item.until)
    }

    @Test
    fun icsCountAndIntervalBecomeEndDateAndRecurrence() {
        val weekly = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Практика
            DTSTART:20261207T140000
            RRULE:FREQ=WEEKLY;BYDAY=TU;COUNT=4
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val first = ScheduleFormats.parseIcs(weekly, LocalDate.of(2026, 12, 1), ZoneOffset.UTC).single()
        assertEquals(LocalDate.of(2026, 12, 8), first.event.date)
        assertEquals(RecurrenceUnit.WEEKLY, first.event.recurrence)
        // The first Tuesday is the 8th; the fourth is the 29th.
        assertEquals(LocalDate.of(2026, 12, 29), first.until)

        val biweekly = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Лабораторная
            DTSTART:20261207T140000
            RRULE:FREQ=WEEKLY;INTERVAL=2;COUNT=3
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val second = ScheduleFormats.parseIcs(biweekly, LocalDate.of(2026, 12, 1), ZoneOffset.UTC).single()
        assertEquals(LocalDate.of(2026, 12, 7), second.event.date)
        assertEquals(RecurrenceUnit.BIWEEKLY, second.event.recurrence)
        assertEquals(LocalDate.of(2027, 1, 4), second.until)
    }

    @Test
    fun icsTimeZoneConvertsStartEndAndWeekdayAcrossMidnight() {
        val ics = """
            BEGIN:VEVENT
            SUMMARY:Практика
            DTSTART;TZID=Europe/Moscow:20261228T010000
            DTEND;TZID="Europe/Moscow":20261228T023000
            RRULE:FREQ=WEEKLY;BYDAY=MO;COUNT=2
            END:VEVENT
        """.trimIndent()
        val item = ScheduleFormats.parseIcs(ics, today, ZoneOffset.UTC).single()
        assertEquals(LocalDate.of(2026, 12, 27), item.event.date)
        assertEquals(LocalTime.of(22, 0), item.event.time)
        assertEquals(LocalTime.of(23, 30), item.event.endTime)
        assertEquals(LocalDate.of(2027, 1, 3), item.until)
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleFormats.parseIcs(ics.replace("Europe/Moscow", "Missing/Zone"), today, ZoneOffset.UTC)
        }
    }

    @Test
    fun icsCountSpansAllWeekdaysAndIncludesPastDates() {
        val ics = """
            BEGIN:VEVENT
            SUMMARY:Лекция
            DTSTART:20261221T090000
            RRULE:FREQ=WEEKLY;BYDAY=WE,MO;COUNT=3
            END:VEVENT
        """.trimIndent()
        val last = LocalDate.of(2026, 12, 28)
        val items = ScheduleFormats.parseIcs(ics, today, ZoneOffset.UTC)
        assertEquals(listOf(today, last), items.map { it.event.date })
        assertTrue(items.all { it.until == last })
        assertTrue(ScheduleFormats.parseIcs(ics, last.plusDays(1), ZoneOffset.UTC).isEmpty())
        assertTrue(ScheduleFormats.parseIcs(ics.replace("COUNT=3", "COUNT=1"), today, ZoneOffset.UTC).isEmpty())
    }

    @Test
    fun biweeklySeriesKeepsTheOriginalWeekAndSkipsTheGap() {
        val ics = """
            BEGIN:VEVENT
            SUMMARY:Практика
            DTSTART:20261223T090000
            RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE;COUNT=3
            END:VEVENT
        """.trimIndent()
        val items = ScheduleFormats.parseIcs(ics, today.plusDays(1), ZoneOffset.UTC)
        val last = LocalDate.of(2027, 1, 6)
        assertEquals(listOf(last.minusDays(2), last), items.map { it.event.date })
        assertTrue(items.all { it.until == last && it.event.recurrence == RecurrenceUnit.BIWEEKLY })
    }

    @Test
    fun malformedEndOfSeriesCannotCreateAnUnboundedReminder() {
        for (limit in listOf("COUNT=0", "COUNT=abc", "COUNT=1001", "UNTIL=20260229")) {
            val ics = "BEGIN:VEVENT\nSUMMARY:Тест\nDTSTART:20261228T090000\nRRULE:FREQ=WEEKLY;$limit\nEND:VEVENT"
            assertThrows(IllegalArgumentException::class.java) {
                ScheduleFormats.parseIcs(ics, today, ZoneOffset.UTC)
            }
        }
    }

    @Test
    fun icsSkipsEndedSeriesAndBrokenEvents() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Прошедший курс
            DTSTART:20260105T100000
            RRULE:FREQ=WEEKLY;BYDAY=MO;UNTIL=20260601
            END:VEVENT
            BEGIN:VEVENT
            SUMMARY:X
            DTSTART:20261225T100000
            END:VEVENT
            BEGIN:VEVENT
            SUMMARY:Без даты
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        assertTrue(ScheduleFormats.parseIcs(ics, today, ZoneOffset.UTC).isEmpty())
    }

    @Test
    fun icsConvertsUtcTimestamps() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Онлайн-встреча
            DTSTART:20261224T210000Z
            DTEND:20261224T220000Z
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val event = ScheduleFormats.parseIcs(ics, LocalDate.of(2026, 12, 1), ZoneOffset.UTC).single().event
        assertEquals(LocalDate.of(2026, 12, 24), event.date)
        assertEquals(LocalTime.of(21, 0), event.time)
        assertEquals(LocalTime.of(22, 0), event.endTime)

        val begin = LocalDate.of(2026, 12, 24).atTime(21, 0).toInstant(ZoneOffset.UTC)
            .atZone(java.time.ZoneId.systemDefault())
        val local = ScheduleFormats.parseIcs(ics, LocalDate.of(2026, 12, 1)).single().event
        assertEquals(begin.toLocalDate(), local.date)
        assertEquals(begin.toLocalTime(), local.time)
    }

    @Test
    fun delimitedParserHandlesQuotesAndDetectsDelimiter() {
        val csv = "День;Время;Предмет;Аудитория\nПонедельник;09:00-10:30;\"Математика; практикум\";\"ауд. 301\"\n"
        val rows = ScheduleFormats.parseDelimited(csv)
        assertEquals(2, rows.size)
        assertEquals(listOf("День", "Время", "Предмет", "Аудитория"), rows[0])
        assertEquals(listOf("Понедельник", "09:00-10:30", "Математика; практикум", "ауд. 301"), rows[1])

        val classes = StudySchedule.fromRows(rows, today)
        assertEquals(1, classes.size)
        val event = classes.single().event
        assertEquals("Математика; практикум", event.title)
        assertEquals("ауд. 301", event.description)
        assertEquals(DayOfWeek.MONDAY, event.date?.dayOfWeek)
        assertEquals(RecurrenceUnit.WEEKLY, event.recurrence)

        val tsv = "a\tb\tc\n\"line 1\nline 2\"\t2\t3\n"
        assertEquals(
            listOf(listOf("a", "b", "c"), listOf("line 1\nline 2", "2", "3")),
            ScheduleFormats.parseDelimited(tsv),
        )

        val escaped = "name,city\n\"Иван \"\"Петров\"\"\",Москва"
        assertEquals(
            listOf(listOf("name", "city"), listOf("Иван \"Петров\"", "Москва")),
            ScheduleFormats.parseDelimited(escaped),
        )

        assertTrue(ScheduleFormats.parseDelimited("Понедельник 09:00-10:30 Математика").isEmpty())
        assertTrue(ScheduleFormats.parseDelimited("   \n ").isEmpty())
    }

    @Test
    fun xlsxSharedStringsInlineTextAndMissingCellsAreRead() {
        val shared = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="11" uniqueCount="11">
            <si><t>День</t></si>
            <si><t>Время</t></si>
            <si><t>Предмет</t></si>
            <si><t>Аудитория</t></si>
            <si><t>Вторник</t></si>
            <si><t>10:00-11:30</t></si>
            <si><t>Программирование</t></si>
            <si><t>ауд. 205</t></si>
            <si><r><t>Базы </t></r><r><t>данных</t></r></si>
            <si><t>Среда</t></si>
            <si><t>12:10-13:40</t></si>
            </sst>
        """.trimIndent()
        val sheet = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
            <sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c><c r="D1" t="s"><v>3</v></c></row>
            <row r="2"><c r="A2" t="s"><v>4</v></c><c r="B2" t="s"><v>5</v></c><c r="C2" t="s"><v>6</v></c><c r="D2" t="s"><v>7</v></c></row>
            <row r="3"><c r="A3" t="s"><v>9</v></c><c r="B3" t="s"><v>10</v></c><c r="C3" t="s"><v>8</v></c><c r="D3" t="inlineStr"><is><t>лаб. 13</t></is></c></row>
            </sheetData>
            </worksheet>
        """.trimIndent()
        val rows = ScheduleFormats.parseXlsx(xlsx(shared, sheet))
        assertEquals(3, rows.size)
        assertEquals(listOf("День", "Время", "Предмет", "Аудитория"), rows[0])
        assertEquals(listOf("Вторник", "10:00-11:30", "Программирование", "ауд. 205"), rows[1])
        assertEquals(listOf("Среда", "12:10-13:40", "Базы данных", "лаб. 13"), rows[2])

        val classes = StudySchedule.fromRows(rows, today)
        assertEquals(2, classes.size)
        // Sorted by date: Wednesday (today) comes before Tuesday of the next week.
        assertEquals("Базы данных", classes[0].event.title)
        assertEquals(LocalDate.of(2026, 12, 23), classes[0].event.date)
        assertEquals("лаб. 13", classes[0].event.description)
        assertEquals("Программирование", classes[1].event.title)
        assertEquals(LocalDate.of(2026, 12, 29), classes[1].event.date)
        assertEquals("ауд. 205", classes[1].event.description)
    }

    @Test
    fun xlsxRejectsMissingSheetAndDoctype() {
        val empty = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("xl/workbook.xml"))
                zip.write("<workbook/>".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        assertThrows(IllegalStateException::class.java) { ScheduleFormats.parseXlsx(empty) }

        val doctype = """
            <?xml version="1.0"?>
            <!DOCTYPE sst [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <sst><si><t>&xxe;</t></si></sst>
        """.trimIndent()
        val malicious = xlsx(doctype, "<worksheet><sheetData/></worksheet>")
        val error = runCatching { ScheduleFormats.parseXlsx(malicious) }.exceptionOrNull()
        assertTrue(error != null)
    }

    private fun xlsx(shared: String?, sheet: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            if (shared != null) {
                zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
                zip.write(shared.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(sheet.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }
}
