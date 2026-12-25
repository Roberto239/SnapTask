package com.snaptask.app.vlm

/**
 * Подбирает категорию только из реально существующих категорий пользователя.
 * Qwen может предложить категорию, но парсер принимает её, лишь если она есть
 * в списке; эвристика использует явные слова-маркеры и не создаёт новых категорий.
 */
internal object EventCategories {

    private data class CategoryRule(val category: String, val pattern: Regex)

    private val PLACEHOLDER = Regex(
        "(?iu)^\\s*(пусто|нет|без\\s+категории|другое|none|null|-–—)\\s*$",
    )

    private val RULES = listOf(
        CategoryRule(
            "Финансы",
            Regex(
                "(?iu)(?<![а-яё])(?:оплат[а-яё]*|оплач[а-яё]*|заплат[а-яё]*|счет[а-яё]*|" +
                    "квитанц[а-яё]*|налог[а-яё]*|банк[а-яё]*|кредит[а-яё]*|ипотек[а-яё]*|" +
                    "штраф[а-яё]*|страховк[а-яё]*|зарплат[а-яё]*|деньг[а-яё]*|перевод[а-яё]*|" +
                    "коммуналк[а-яё]*|жкх|бюджет[а-яё]*|расход[а-яё]*|доход[а-яё]*|взнос[а-яё]*)(?![а-яё])",
            ),
        ),
        CategoryRule(
            "Покупки",
            Regex(
                "(?iu)(?<![а-яё])(?:куп(?:ить|лю|ит|им|ите|ишь|ят|и|ил|ила|или|ленный|аю|ает|аем|аете|ают|ив)" +
                    "[а-яё]*|покупк[а-яё]*|продукт[а-яё]*|магазин[а-яё]*|супермаркет[а-яё]*|" +
                    "рын(?:ок|к[а-яё]*)|доставк[а-яё]*|заказ[а-яё]*|закаж[а-яё]*|корзин[а-яё]*|" +
                    "товар[а-яё]*)(?![а-яё])",
            ),
        ),
        CategoryRule(
            "Учёба",
            Regex(
                "(?iu)(?<![а-яё])(?:учеб[а-яё]*|урок[а-яё]*|лекц[а-яё]*|экзамен[а-яё]*|зачет[а-яё]*|" +
                    "семинар[а-яё]*|лаб(?:ы|у|ораторн[а-яё]*)?|школ[а-яё]*|университет[а-яё]*|колледж[а-яё]*|контрольн[а-яё]*|" +
                    "реферат[а-яё]*|курсов[а-яё]*|тест(?:ы|а|у|ов|ами)?|задани[а-яё]*|дз|домашк[а-яё]*)(?![а-яё])",
            ),
        ),
        CategoryRule(
            "Работа",
            Regex(
                "(?iu)(?<![а-яё])(?:работ[а-яё]*|созвон[а-яё]*|совещан[а-яё]*|проект[а-яё]*|отчет[а-яё]*|" +
                    "клиент[а-яё]*|начальник[а-яё]*|коллег[а-яё]*|дедлайн[а-яё]*|собеседован[а-яё]*|" +
                    "офис[а-яё]*|презентац[а-яё]*|митинг[а-яё]*|бриф|планерк[а-яё]*)(?![а-яё])",
            ),
        ),
        CategoryRule(
            "Дом",
            Regex(
                "(?iu)(?<![а-яё])(?:дом(?:а|у|ом|е|ой|ик[а-яё]*|ашн[а-яё]*)?|уборк[а-яё]*|" +
                    "убрать(?:ся)?|стирк[а-яё]*|постирать|посуд[а-яё]*|ремонт[а-яё]*|" +
                    "цвет(?:ы|ов|ам|ами|ах)?|растени[а-яё]*|кот(?:а|у|ом|е|ик[а-яё]*)?|кошк[а-яё]*|" +
                    "собак[а-яё]*|мусор[а-яё]*|приготов(?:ить|лю|ит|им)|готов(?:ить|лю|ит|им)|" +
                    "ужин[а-яё]*|завтрак[а-яё]*|обед[а-яё]*|полить)(?![а-яё])",
            ),
        ),
    )

    fun resolve(fieldValue: String, sourceText: String, categories: List<String>): String? {
        val active = categories.map { it.trim() }.filter { it.isNotEmpty() }
        if (active.isEmpty()) return null
        val byNormalized = LinkedHashMap<String, String>()
        active.forEach { name -> byNormalized.putIfAbsent(EventHeuristics.normalize(name), name) }

        val fieldNorm = EventHeuristics.normalize(fieldValue).trim(' ', '.', ':', '-', ';')
        if (fieldNorm.isNotBlank() && !PLACEHOLDER.matches(fieldNorm)) {
            byNormalized[fieldNorm]?.let { return it }
            defaultCategoryFor(fieldNorm)?.let { canonical ->
                byNormalized[EventHeuristics.normalize(canonical)]?.let { return it }
            }
            active.firstOrNull { name ->
                val catNorm = EventHeuristics.normalize(name)
                catNorm.length >= 3 && (catNorm.startsWith(fieldNorm) || fieldNorm.startsWith(catNorm))
            }?.let { return it }
        }

        if (sourceText.isBlank()) return null
        val source = EventHeuristics.normalize(sourceText)
        for (rule in RULES) {
            if (rule.pattern.containsMatchIn(source)) {
                byNormalized[EventHeuristics.normalize(rule.category)]?.let { return it }
            }
        }
        for (category in active) {
            if (mentioned(category, source)) return category
        }
        return null
    }

    private fun defaultCategoryFor(normalizedValue: String): String? =
        RULES.firstOrNull { it.pattern.containsMatchIn(normalizedValue) }?.category

    private fun mentioned(category: String, normalizedSource: String): Boolean {
        val norm = EventHeuristics.normalize(category).trim()
        if (norm.length < 3) return false
        val stem = if (norm.last() in "аяыиейоуюь") norm.dropLast(1) else norm
        if (stem.length < 3) return false
        val pattern = Regex(
            "(?iu)(?<![а-яё])" + Regex.escape(stem) + "[а-яё]{0,4}(?![а-яё])",
        )
        return pattern.containsMatchIn(normalizedSource)
    }
}
