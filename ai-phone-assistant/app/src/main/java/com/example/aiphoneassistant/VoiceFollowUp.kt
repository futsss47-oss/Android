package com.example.aiphoneassistant

import java.util.Locale

/** Ephemeral, single-turn scope. Reading it does not launch anything. */
internal data class VoiceTurnScope(val window: VoiceScreenWindow?, val until: Long) {
 fun allows(spokenOn: VoiceScreenWindow?, live: VoiceScreenWindow?, now: Long): Boolean =
  window != null && now < until && window == spokenOn && window == live

 companion object { const val TTL = 55_000L }
}

/** The voice loop consumes at most one pending step before checking or performing any action. */
internal class VoiceOneShot<T : Any> {
 private var saved: T? = null
 fun offer(value: T) { saved = value }
 fun take(): T? = saved.also { saved = null }
 fun clear() { saved = null }
}

internal object VoiceFollowUp {
 private fun key(raw: String) = ScreenCommand.key(raw).removePrefix("дипсик ").removePrefix("пожалуйста ")

 fun continuation(raw: String): Boolean = key(raw) in setOf("продолжи", "продолжай", "продолжить", "продолжи ввод")
 fun ordinal(raw: String): Int? = when (key(raw).removePrefix("выбери ").removePrefix("выберите ")) {
  "первый", "первое", "первую", "первый вариант", "номер один", "один", "1" -> 0
  "второй", "второе", "вторую", "второй вариант", "номер два", "два", "2" -> 1
  "третий", "третье", "третью", "третий вариант", "номер три", "три", "3" -> 2
  else -> null
 }

 // The caller must still check a live app choice and the current foreground window.
 fun rememberOption(raw: String): Int? {
  val phrase = key(raw)
  if ('?' in raw || !phrase.endsWith(" запомни")) return null
  return ordinal(phrase.removeSuffix(" запомни").removeSuffix(" и"))
 }

 fun appAlias(raw: String): String? {
  val phrase = key(raw)
  val prefix = "запомни это приложение как "
  if (!phrase.startsWith(prefix) || '?' in raw) return null
  return phrase.removePrefix(prefix).takeIf { it.length in 1..100 }
 }

 sealed interface AddressChange {
  data class House(val value: String) : AddressChange
  data object ToYandexGo : AddressChange
 }

 private val houseIntent = Regex("""^(?:нет\s*[,]?\s*)?дом\s*([1-9]\d{0,4}(?:\s*[\p{L}])?)$""", RegexOption.IGNORE_CASE)
 private val markedHouse = Regex("""(?:^|[\s,])(?:дом|д\.)\s*([1-9]\d{0,4}(?:\s*[\p{L}])?)(?=$|[\s,;])""", RegexOption.IGNORE_CASE)
 private val bareHouse = Regex("""(?:^|[\s,])([1-9]\d{0,4}(?:\s*[\p{L}])?)\s*$""", RegexOption.IGNORE_CASE)
 private val extension = Regex("""(?:^|[\s,])(?:корп(?:ус|\.|\b)|стр(?:оение|\.|\b)|кв(?:артира|\.|\b)|подъезд|лит(?:ера|\.|\b))""", RegexOption.IGNORE_CASE)
 private val streetEvidence = Regex("""(?:^|[\s,])(?:ул(?:ица|\.|\b)|проспект|просп\.|переулок|пер\.|площадь|пл\.|шоссе|набережная|наб\.?|бульвар|тракт|проезд)""", RegexOption.IGNORE_CASE)
 private val goChange = Regex("""^(?:нет\s+)?не\s+(?:яндекс\s+)?карт[ыау]\s+а\s+(?:яндекс\s+)?(?:go|го)$""")
 private val latinHouse = mapOf('A' to 'А', 'B' to 'В', 'C' to 'С', 'E' to 'Е', 'H' to 'Н', 'K' to 'К',
  'M' to 'М', 'O' to 'О', 'P' to 'Р', 'T' to 'Т', 'X' to 'Х', 'Y' to 'У')

 private fun house(raw: String): String? {
  val text = raw.replace(" ", "").uppercase(Locale.ROOT)
  if (!Regex("""[1-9]\d{0,4}[\p{L}]?""").matches(text)) return null
  val suffix = text.last()
  return when {
   suffix.isDigit() || suffix in 'А'..'Я' -> text
   suffix in latinHouse -> text.dropLast(1) + latinHouse.getValue(suffix)
   else -> null
  }
 }

 fun addressChange(raw: String): AddressChange? {
  val trimmed = raw.trim().trimEnd('.', '!', '?')
  houseIntent.matchEntire(trimmed)?.groupValues?.get(1)?.let(::house)?.let { return AddressChange.House(it) }
  return AddressChange.ToYandexGo.takeIf { goChange.matches(key(trimmed)) }
 }

 fun isCorrectionIntent(raw: String): Boolean = addressChange(raw) != null ||
  Regex("""^(?:нет )?дом(?: |$)|^(?:нет )?не (?:яндекс )?карт[ыау] а(?: |$)""").containsMatchIn(key(raw))

 fun editHouse(address: String, newHouse: String): String? {
  val replacement = house(newHouse) ?: return null
  val marked = markedHouse.findAll(address).toList()
  val group = when {
   marked.size == 1 -> marked.single().groups[1]
   marked.isNotEmpty() || extension.containsMatchIn(address) -> null
   else -> bareHouse.find(address)?.groups?.get(1)
  } ?: return null
  val prefix = address.substring(0, group.range.first)
  if (prefix.count(Char::isLetter) < 3 || (prefix.any(Char::isDigit) && marked.isEmpty() && !streetEvidence.containsMatchIn(prefix)))
   return null
  return address.replaceRange(group.range, replacement)
 }

 fun addressInCommand(command: String, value: String): Boolean {
  val address = ScreenCommand.key(value)
  return address.isNotBlank() && (" " + ScreenCommand.key(command) + " ").contains(" $address ")
 }
}
