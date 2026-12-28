package com.example.aiphoneassistant

import java.util.Locale

/** Only explicit application and control names enter the local navigation path. */
internal data class ScreenCommand(val app: String, val label: String) {
 companion object {
  private const val press = "(?:нажми|нажмите|нажать|кликни|тапни|выбери|выбрать|перейди|открой|покажи)"
  private const val tap = "(?:нажми|нажмите|нажать|кликни|тапни|выбери|выбрать)"
  private val courtesy = Regex("""^(?:(?:дипсик|помощник)\s*[,!:]?\s+)?(?:(?:пожалуйста|давай|можешь)\s*[,!:]?\s+)?""", RegexOption.IGNORE_CASE)
  private val inApp = Regex("""^(?:в|внутри)\s+(?:(?:приложении|программе)\s+)?(.+?)\s*,?\s+$press\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val launch = Regex("""^(?:открой|открыть|запусти|зайди(?:\s+в)?|перейди\s+в)\s+(?:(?:приложение|программу)\s+)?(.+?)(?:\s*[,.;:—–]\s*|\s+и\s+|\s+)(?:затем\s+|потом\s+|и\s+)?$press\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val buttonFirstExplicit = Regex("""^$press\s+(.+?)\s+(?:в|внутри)\s+(?:приложении|программе)\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val buttonFirst = Regex("""^$tap\s+(.+?)\s+в\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val buttonOnly = Regex("""^$tap(?:\s+(.+))?$""", RegexOption.IGNORE_CASE)
  private val taxi = Regex("""^(?:вызови|вызвать|закажи|заказать|позови|покажи|открой)\s+(?:мне\s+)?такси(?:\s+(.+))?[.!?]*$""", RegexOption.IGNORE_CASE)
  private val launcher = Regex("""^(?:открой|откройте|открыть|запусти|запустите|зайди\s+в|перейди\s+в)\s+(?:мне\s+)?(?:(?:приложение|программу)\s+)?(.+?)(?:,?\s+пожалуйста)?[.!?]*$""", RegexOption.IGNORE_CASE)
  private val prefix = Regex("""^(?:на\s+)?(?:(?:вкладку|вкладка|раздел|кнопку|кнопка|пункт меню|пункт|таб)\s+)?""", RegexOption.IGNORE_CASE)
  private val risky = Regex("""отправ|удал|оплат|купит|покупк|перевод|подтверд|оформ|заброниров|разреш|установ|заказ|подпис|сброс|позвон|вызов|снять|перечисл|соглас|выход|войти|пин.код|код банка|парол|^ок$|^ok$|^да$|^yes$|^принять$|^accept$|\bsend\b|\bbuy\b|\bdelete\b|\bpay\b|\bconfirm\b|\ballow\b|\binstall\b""", RegexOption.IGNORE_CASE)
  private val multi = Regex("""\s(?:и|затем|потом)\s+(?:нажми|открой|покажи|перейди|введи|выбери)(?:\s|$)""", RegexOption.IGNORE_CASE)
  private val quotes = charArrayOf('"', '\'', '«', '»', '“', '”')
  private fun clean(value: String) = value.trim().trimEnd('.', '!', '?', ',').trim().trim(*quotes).trim()

  /** Returns null for a non-navigation request, but rejects unsafe or compound controls. */
  fun parse(raw: String, allowCurrent: Boolean = false): ScreenCommand? {
   val text = withoutCourtesy(raw)
   val appFirst = inApp.matchEntire(text) ?: launch.matchEntire(text)
   val buttonFirstMatch = if (appFirst == null) buttonFirstExplicit.matchEntire(text) ?: buttonFirst.matchEntire(text) else null
   val match = appFirst ?: buttonFirstMatch
   if (match == null) {
    val button = buttonOnly.matchEntire(text) ?: return null
    val label = clean(button.groupValues[1].replaceFirst(prefix, ""))
    require(allowCurrent && label.isNotBlank()) { "Назови кнопку и приложение. Например: нажми Табель в Сверхурочных." }
    require(label.length <= 80 && !multi.containsMatchIn(label) && isNavigationLabel(label)) {
     "Назови одну кнопку навигации. Подтверждения сделай вручную."
    }
    return ScreenCommand("", label)
   }
   val app = clean(match.groupValues[if (appFirst != null) 1 else 2])
   val label = clean(match.groupValues[if (appFirst != null) 2 else 1].replaceFirst(prefix, ""))
   require(app.length in 1..100 && label.length in 1..80 && !multi.containsMatchIn(label) && !multi.containsMatchIn(app)) {
    "Назови одно приложение и одну кнопку или вкладку."
   }
   require(isNavigationLabel(label)) { "Это действие нужно выполнить вручную." }
   return ScreenCommand(app, label)
  }

  private fun withoutCourtesy(raw: String): String = raw.trim().replaceFirst(courtesy, "").trim()
  fun isDictationOnly(raw: String): Boolean =
   Regex("""^(?:введи|введите|впиши|впишите|набери|наберите|напиши|напишите|заполни|заполните|продиктуй)\s+""",
    RegexOption.IGNORE_CASE).containsMatchIn(withoutCourtesy(raw))
  fun taxiAddress(raw: String): String? = taxi.matchEntire(withoutCourtesy(raw))
   ?.groupValues?.get(1)?.trim()?.trimEnd('.', '!', '?')?.take(180)
  fun launchTarget(raw: String): String? = launcher.matchEntire(withoutCourtesy(raw))?.groupValues?.get(1)?.let(::clean)
  fun key(value: String): String = value.lowercase(Locale.ROOT).replace('ё', 'е')
   .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
  private val mapNames = linkedMapOf(
   "ru.yandex.yandexmaps" to Regex("""(?:яндекс(?:а)?\s+карт[а-я]*|yandex\s+maps)"""),
   "com.google.android.apps.maps" to Regex("""(?:гугл\s+карт[а-я]*|google\s+maps)"""),
   "ru.dublgis.dgismobile" to Regex("""(?:2\s*гис|2gis|два\s+гис|дубль\s*гис)""")
  )
  fun isMapPackage(pkg: String) = pkg in mapNames
  fun namedMap(input: String): String? =
   mapNames.entries.singleOrNull { (_, pattern) -> pattern.containsMatchIn(key(input)) }?.key

  fun mapQuery(input: String): String? {
   val text = withoutCourtesy(input)
   val openAndFind = Regex("""^(?:открой|откройте|открыть|запусти)\s+(.+?)\s*(?:,\s*|\s+и\s+|\s+затем\s+|\s+потом\s+)(?:найди|поищи|найти)\s+(.+)$""", RegexOption.IGNORE_CASE)
    .matchEntire(text)
   if (openAndFind != null && (key(openAndFind.groupValues[1]) in setOf("карты", "карту") || namedMap(openAndFind.groupValues[1]) != null)) {
    return clean(openAndFind.groupValues[2]).take(180).ifBlank { null }
   }
   val findIn = Regex("""^(?:найди|поищи|найти)\s+(.+?)\s+(?:в|на)\s+(.+)$""", RegexOption.IGNORE_CASE).matchEntire(text)
    ?: return null
   if (key(findIn.groupValues[2]) !in setOf("карте", "картах") && namedMap(findIn.groupValues[2]) == null) return null
   return clean(findIn.groupValues[1]).take(180).ifBlank { null }
  }

  val taxiDestinationFields = setOf("куда поедете", "пункт назначения")
  private val ordinals = listOf(
   setOf("первое", "первый", "первый вариант", "первую", "номер один", "1"),
   setOf("второе", "второй", "второй вариант", "вторую", "номер два", "2"),
   setOf("третье", "третий", "третий вариант", "третью", "номер три", "3")
  )

  fun clarifyChoice(input: String, request: String, question: String): String? {
   if (!question.trimEnd().endsWith("?")) return null
   val answer = key(input)
   val choice = ordinals.indexOfFirst { answer in it }
   val options = question.substringAfterLast('!').trim()
   if (choice >= 0) {
    val alternatives = options.trimEnd('?').split(Regex("""\s+или\s+""", RegexOption.IGNORE_CASE))
    val numbered = Regex("""(?:^|\s)[123][).:]\s+""").containsMatchIn(question)
    if (!numbered && alternatives.size <= choice.coerceAtLeast(1)) return null
    val selected = alternatives.getOrNull(choice)?.trim()?.takeIf { alternatives.size > 1 }
    val verbatim = selected?.replaceFirst(Regex("""^(?:открыть|выбрать|использовать|искать (?:в|на))\s+""", RegexOption.IGNORE_CASE), "")
     ?.trim('«', '»', '"')
    val prefix = if (verbatim.isNullOrBlank()) "Выбираю вариант ${choice + 1}." else "Выбираю «$verbatim»."
    return "$prefix Исходная задача: ${request.take(250)}. Предложенные варианты: ${question.take(170)}".take(500)
   }
   if (answer !in setOf("да", "давай", "подтверждаю") || !key(options).startsWith("открыть ")) return null
   return "Да, ${options.take(160)} Исходная задача: ${request.take(250)}".take(500)
  }

  fun isShanghaiHotelRequest(input: String): Boolean {
   val words = key(input)
   return Regex("""(?:^| )отел[ьяеи](?: |$)""").containsMatchIn(words) &&
    Regex("""(?:^| )ш[ао]нха[йяе](?: |$)""").containsMatchIn(words)
  }

  fun namesTripCom(input: String): Boolean =
   Regex("""(?:^| )(?:trip com|трип ком|трипком)(?: |$)""").containsMatchIn(key(input))

  fun sequenceContainsDraft(command: String, draft: String): Boolean {
   val value = key(draft)
   return value.isNotBlank() && (" " + key(command) + " ").contains(" $value ")
  }

  fun isDraftField(value: String): Boolean {
   val field = key(value)
   return field.length in 1..120 && !Regex("парол|password|passcode|security code|verification|одноразов|код|pin|cvv|cvc|номер карт|card number|платеж|payment|сумм")
    .containsMatchIn(field)
  }
  fun isNavigationLabel(value: String): Boolean = key(value).isNotBlank() && !risky.containsMatchIn(key(value))
 }
}
