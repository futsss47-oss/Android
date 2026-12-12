package com.example.aiphoneassistant

internal object TripAppIdentity {
 // Official Google Play listing by Trip.com Group: play.google.com/store/apps/details?id=ctrip.english
 const val PACKAGE = "ctrip.english"
 private val provider = """(?:trip\s*com|трип\s*ком(?:е|а|у)?|трипком(?:е|а|у)?)"""
 private val official = Regex("""^$provider$""")
 private val names = Regex("""(?:^| )$provider(?: |$)""")
 private val providerClause = Regex("""(?:^| )(?:на |в |во )?(?:(?:приложении|сервисе) )?$provider(?: |$)""")
 private val hotel = Regex("""(?:^| )(?:отел[ьяеий]|гостиниц[ауые]|гостиницу)(?: |$)""")
 private val ask = Regex("""^(?:найди|поищи|ищи|подбери|посмотри)(?: |$)""")
 private val dateOnly = Regex("""^(?:на\s+)?(?:сегодня|завтра|послезавтра|выходные|[0-9].*)$""")
 fun name(raw: String): Boolean = official.matches(ScreenCommand.key(raw))
 fun explicitHotel(raw: String): Boolean {
  if (ScreenCommand.isDictationOnly(raw)) return false
  val key = ScreenCommand.key(raw).removePrefix("дипсик ").removePrefix("пожалуйста ")
  return ask.containsMatchIn(key) && hotel.containsMatchIn(key) && names.containsMatchIn(key) &&
   !Regex("""(?:^| )(?:закажи|забронируй|оплати|купи|не)(?: |$)""").containsMatchIn(key)
 }

 /** Only report a clearly named destination, not a date or the provider itself. */
 fun destination(raw: String): String? {
  if (!explicitHotel(raw)) return null
  val text = ScreenCommand.key(raw)
  val stripped = providerClause.replace(text, " ").trim()
  val match = Regex("""(?:^| )(?:в|во|городе)\s+(.+)$""").find(stripped) ?: return null
  val value = match.groupValues[1].trim().split(Regex("""\s+(?:на|с|после|до)\s+"""), limit = 2).first().removeSuffix(" на").removeSuffix(" в")
  return value.takeIf { it.length in 2..80 && !dateOnly.matches(it) && it.any(Char::isLetter) &&
   it !in setOf("приложении", "городе", "магазине") }
 }

 fun cityAnswer(raw: String): String? {
  val heard = ScreenCommand.key(raw)
  if (listOf("в ", "во ", "город ").none(heard::startsWith)) return null
  val answer = heard.removePrefix("в ").removePrefix("во ").removePrefix("город ")
  val tokens = answer.split(' ')
  val forbidden = setOf("нет", "да", "ладно", "спасибо", "стоп", "продолжи", "первый", "второй",
   "открой", "найди", "включи", "выключи", "нажми", "назад", "домой", "сегодня", "завтра",
   "оплати", "вызови", "выбери", "закажи", "отель", "гостиницу", "приложении", "браузере", "trip", "трип")
  return answer.takeIf { tokens.size in 1..3 && tokens.none { it in forbidden } &&
   tokens.all { Regex("""[a-zа-я]{2,28}""").matches(it) } && !name(answer) }
 }

 fun explicitPackage(raw: String): String? {
  if (explicitHotel(raw)) return PACKAGE
  val requested = ScreenCommand.launchTarget(raw) ?: return null
  return PACKAGE.takeIf { name(requested) }
 }
}
