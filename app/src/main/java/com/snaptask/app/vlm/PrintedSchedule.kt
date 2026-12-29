package com.snaptask.app.vlm

import java.time.LocalDate
import java.time.Month
import java.util.Locale

/** Нормализует однозначные записи перед разбором. Исходный OCR в редакторе не меняется. */
internal object PrintedSchedule {
    private val englishDate = Regex(
        """(?i)\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|""" +
            """aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.? +(\d{1,2}),? +((?:19|20)\d{2})\b""",
    )
    private val amPm = Regex("""(?iu)(?<![\d:])(0?[1-9]|1[0-2]):([0-5]\d) *([aаpр])\.? *[mм]\b\.?""")
    private val russianHour = Regex("""(?iu)(?<![\d:])(0?[1-9]|1[0-2]) *ч(?:\.|ас(?:а|ов)?)? *(утра|вечера)\b""")
    private val oldMonth = Regex(
        """(?iu)\b(\d{1,2}) +сего +(января|февраля|марта|апр[еѣъ]ля|мая|июня|июля|августа|сентября|октября|ноября|декабря)\b""",
    )
    private val cashier = Regex("""(?iu)\b(?:cashier|касс?ир|кассовый чек|оплата проезда|фискальн\p{L}* (?:признак|чека?))\b""")
    private val fare = Regex("""(?iu)\b(?:автобус|трамвай|троллейбус|метро)\b""")
    private val serial = Regex("""(?iu)\bсерия\b""")
    private val price = Regex("""(?iu)\d+\s*руб\.?(?:\s|$)""")
    private val departure = Regex("""(?iu)\b(?:отправление|отправляется|прибытие|выезд|рейс|посадка)\b|\d:\d\d""")
    private val hours = Regex("""(?iu)\b(?:режим|часы|график) работы\b""")
    private val dated = Regex("""(?iu)\b(?:\d{1,2}[./]\d{1,2}[./]\d{2,4}|\d{1,2} (?:янв|фев|мар|апр|мая|июн|июл|авг|сен|окт|ноя|дек)\p{L}*|(?:после)?завтра|сегодня)\b""")
    private val openingRange = Regex("""\b\d{1,2}[:.]\d\d\s*[-–—]\s*\d{1,2}[:.]\d\d\b""")
    private val exception = Regex("""(?iu)\b(?:выходно[йеы]|перерыв|без выходных)\p{L}*\b""")
    private val visit = Regex("""(?iu)\b(?:встреча|запись|приём|прием|экскурсия|забрать|состоится|прийти|посетить|напомни\p{L}*)\b""")
    private val payment = Regex("""(?iu)\b(?:cash|tender|change|subtotal|сдача|итого|сумма|сума|гот[іiи]вка|наличными|безналичными)\b""")
    private val transaction = Regex("""(?<!\d)(?:\d{1,2}:[0-5]\d:[0-5]\d|\d+[.,]\d{2})(?!\d)""")
    private val followUp = Regex("""(?iu)\b(?:срок|забрать|получить|самовывоз|доставка|напомни\p{L}*|pickup|delivery)\b""")

    fun normalize(source: String): String {
        // Opening hours and undated fare stubs are not appointments.
        if (hours.containsMatchIn(source) && openingRange.containsMatchIn(source) &&
            exception.containsMatchIn(source) && !visit.containsMatchIn(source) &&
            !dated.containsMatchIn(source) && !followUp.containsMatchIn(source) &&
            !departure.containsMatchIn(openingRange.replaceFirst(source, ""))
        ) return "Режим работы"
        if (fare.containsMatchIn(source) && serial.containsMatchIn(source) && price.containsMatchIn(source) &&
            !departure.containsMatchIn(source) && !followUp.containsMatchIn(source) &&
            !dated.containsMatchIn(source) && !visit.containsMatchIn(source)
        ) return "Проездной билет"
        // На чеках несколько меток оплаты/печати и цены вида 12.30. Они не задают срок.
        val text = if (cashier.containsMatchIn(source) && payment.containsMatchIn(source) &&
            transaction.containsMatchIn(source)
        ) {
            val actions = source.lineSequence().filter(followUp::containsMatchIn).toList()
            actions.joinToString("\n").ifBlank { "Кассовый чек" }
        } else source
        val dates = englishDate.replace(text) { match ->
            val (month, day, year) = match.destructured
            val prefix = month.take(3).uppercase(Locale.ROOT)
            val number = Month.entries.first { it.name.startsWith(prefix) }.value
            runCatching { LocalDate.of(year.toInt(), number, day.toInt()).toString() }.getOrDefault(match.value)
        }
        val localized = oldMonth.replace(dates) {
            it.groupValues[1] + " " + it.groupValues[2].replace('ѣ', 'е').replace('ъ', 'е')
        }
        val withHours = russianHour.replace(localized) {
            val hour = it.groupValues[1].toInt()
            val evening = it.groupValues[2].equals("вечера", true)
            if (hour == 12) it.value else "${if (evening) hour + 12 else hour}:00"
        }
        return amPm.replace(withHours) {
            val (hour, minute, half) = it.destructured
            val pm = half.single().lowercaseChar() in "pр"
            "${hour.toInt() % 12 + if (pm) 12 else 0}:$minute"
        }
    }
}
