package com.example.aiphoneassistant

internal enum class ScreenReadMode(val wire: String) {
 CONTENT("content"), CONTROLS("controls"), SEARCH("search");
 companion object { fun fromWire(raw: String) = entries.singleOrNull { it.wire == raw } }
}

internal object ScreenReadRequest {
 private val phrases = setOf(
  "прочитай экран", "прочти экран", "что на экране", "прочитай текст на экране", "прочти текст на экране",
  "что видно на экране", "что сейчас на экране", "какие кнопки на экране", "какие значки на экране",
  "опиши экран", "прочитай что на экране", "прочитай текущий экран", "что написано на экране"
 )
 private fun key(raw: String) = ScreenCommand.key(raw)
  .removePrefix("дипсик ").removePrefix("помощник ").removePrefix("пожалуйста ").removeSuffix(" пожалуйста")

 fun matches(raw: String): Boolean = key(raw) in phrases

 private val actionWords = Regex("""(?:^| )(?:нажми|нажмите|нажать|открой|откройте|открыть|введи|ввести|впиши|вписать|напиши|написать|набери|набрать|отправь|отправить|оплати|оплатить|закажи|заказать|купи|купить|удали|удалить|закрой|закрыть|выбери|выбрать|подтверди|подтвердить)(?: |$)""")
 private val negatedRead = Regex("""(?:^| )не (?:читай|читать|прочитай|прочитать|прочти|прочесть|показывай|показывать|озвучивай|озвучивать|озвучь|озвучить|описывай|описывать|опиши|описать)(?: |$)""")
 private val searchOrShow = Regex("""^(?:найди|покажи)(?: |$)""")
 private val explicitScreenSearch = Regex("""^(?:(?:найди|покажи) (?:мне )?(?:лупу|поиск)(?: тут| здесь| на экране)?(?: сейчас)?|покажи (?:где|что|какие) .+|покажи (?:видимые |доступные )?(?:кнопки|значки)(?: на экране)?)$""")
 private val inquiry = Regex("""^(?:подскажи|подскажите|скажи|скажите|расскажи|объясни|можешь|помоги|что|какие|какая|где|видишь|прочитай|прочти|опиши|перечисли|покажи|найди|назови|озвучь|проговори)(?: |$)""")
 private val subject = Regex("""(?:^| )(?:экран[а-я]*|кнопк[а-я]*|значк[а-я]*|иконк[а-я]*|поиск[а-я]*|луп[а-я]*|видно|видишь|написано)(?: |$)""")

 /** Broad read-only eligibility for model intent; unlike fallback, does not choose the answer mode. */
 fun allowsRemoteClassification(raw: String): Boolean {
  if (raw.length !in 1..180 || ScreenCommand.isDictationOnly(raw)) return false
  val text = key(raw)
  if (PlannedShopIdentity.explicitPackage(raw) != null || negatedRead.containsMatchIn(text) ||
   (searchOrShow.containsMatchIn(text) && !explicitScreenSearch.matches(text))) return false
  return inquiry.containsMatchIn(text) && subject.containsMatchIn(text) && !actionWords.containsMatchIn(text)
 }

 /** The deterministic offline fallback only promises phrases with a known mode. */
 fun classifyFallback(raw: String): ScreenReadMode? {
  if (!allowsRemoteClassification(raw)) return null
  val text = key(raw)
  if (Regex("""^(?:где (?:тут |здесь |на экране )?(?:поиск|лупа)|(?:покажи|найди) (?:мне )?(?:лупу|поиск)(?: тут| здесь| на экране)?)(?: сейчас)?$""").matches(text))
   return ScreenReadMode.SEARCH
  if (Regex("""^(?:(?:какие|что за) (?:кнопки|значки|элементы)(?: (?:ты|видишь|тут|здесь|сейчас|на|экране|есть))*|(?:перечисли|покажи|назови) (?:видимые |доступные )?(?:кнопки|значки)(?: на экране)?)$""").matches(text))
   return ScreenReadMode.CONTROLS
  if (text in phrases ||
   Regex("""^(?:что (?:ты )?(?:видишь|видно|показано|написано)(?: (?:тут|здесь|сейчас|на|экране))*|(?:прочитай|прочти|проговори|озвучь|скажи) (?:мне )?что (?:сейчас )?(?:написано|на экране|видно)(?: (?:тут|здесь|на|экране))*)$""").matches(text))
   return ScreenReadMode.CONTENT
  return null
 }

 /** A valid model response can narrow local output but never widen a buttons request to OCR. */
 fun restrictMode(raw: String, proposed: ScreenReadMode?, fallback: ScreenReadMode?): ScreenReadMode? {
  val mode = proposed ?: return fallback
  if (mode != ScreenReadMode.CONTENT) return mode
  if (fallback == ScreenReadMode.SEARCH || fallback == ScreenReadMode.CONTROLS) return fallback
  val text = key(raw)
  if (Regex("""(?:^| )(?:поиск[а-я]*|луп[а-я]*)(?: |$)""").containsMatchIn(text)) return ScreenReadMode.SEARCH
  if (Regex("""(?:^| )(?:кнопк[а-я]*|значк[а-я]*|иконк[а-я]*|элемент[а-я]*)(?: |$)""").containsMatchIn(text))
   return ScreenReadMode.CONTROLS
  return mode
 }

 fun screenOrdinal(raw: String): Int? {
  val phrase = key(raw).removePrefix("нажми ").removePrefix("нажмите ").removePrefix("выбери ")
   .removePrefix("кнопку ").removePrefix("значок ").removePrefix("номер ")
   .removeSuffix(" кнопку").removeSuffix(" значок")
  if (phrase.length <= 2) phrase.toIntOrNull()?.takeIf { it in 1..99 }?.let { return it - 1 }
  return VoiceFollowUp.ordinal(phrase) ?: when (phrase) {
   "четвертая", "четвертая кнопка", "четвертый", "четвертую", "четыре" -> 3
   "пятая", "пятый", "пятую", "пять" -> 4
   "шестая", "шестой", "шестую", "шесть" -> 5
   "седьмая", "седьмой", "седьмую", "семь" -> 6
   "восьмая", "восьмой", "восьмую", "восемь" -> 7
   "девятая", "девятый", "девятую", "девять" -> 8
   "десятая", "десятый", "десятую", "десять" -> 9
   else -> null
  }
 }

 fun isExplicitOrdinalClick(raw: String): Boolean {
  val phrase = key(raw)
  return (phrase.startsWith("нажми ") || phrase.startsWith("нажмите ")) && screenOrdinal(raw) != null &&
   !DropdownCommand.isFirstUtterance(raw)
 }
}
