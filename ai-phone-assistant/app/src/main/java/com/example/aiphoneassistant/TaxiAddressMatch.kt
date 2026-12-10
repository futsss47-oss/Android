package com.example.aiphoneassistant

import java.util.Locale

/** Conservative matching for address suggestions; does not guess among duplicate rows. */
internal object TaxiAddressMatch {
 private data class Address(val street: String, val house: String, val entrance: String?, val city: String?, val streetType: String?)
 private val space = Regex("""\s+""")
 private val direction = Regex("""^(?:на|до|к|в|по адресу)\s+""")
 private val type = Regex("""(?:^|\s)(?:ул(?:ица|ицу|ице)?|пр-?т|проспект(?:а|у|е)?|пер(?:еулок)?|шоссе|бульвар|площадь)(?=\s|$)""")
 private val ending = Regex("""(?<=\S)(?:скую|ской|ская)$""")
 private val address = Regex("""^(.+?)[\s,]+(?:(?:д|дом)\.?\s+)?([0-9]+[а-яa-z]?(?:/[0-9]+[а-яa-z]?)?)(?=\s|,|$)(.*)$""")
 private val spacedHouseSuffix = Regex("""(?<=\d)[, ]+([а-яa-z])(?=\s*(?:,|$))""")
 private val letterOnly = Regex("""^[а-яa-z]$""")
 private val entrance = Regex("""(?:^|[,\s])(?:(?:подъезд)\s+([0-9]+)|([0-9]+)(?:-й|-ый)?\s+подъезд)(?=\s|,|$)""")
 private val distance = Regex("""^\d+(?:[.,]\d+)?\s*(?:км|м)$""")
 private val placeQualifier = Regex("""^(?:республика|область|край|округ|район)(?:\s|$)""")
 private fun isRegion(value: String) = placeQualifier.containsMatchIn(value) ||
  Regex("""(?:^|\s)(?:область|край|округ|район)$""").containsMatchIn(value)
 private val bareEntrance = Regex("""^подъезд\s+([0-9]+)$""")
 private val cityName = Regex("""^[а-яa-z]+(?:[- ][а-яa-z]+)*$""")
 private val housePart = Regex("""(?:^|\s)(?:корпус|корп|к|строение|стр|литера|лит|квартира|кв)(?:[.\s]|$)""")

 private fun clean(raw: String) = raw.lowercase(Locale.ROOT).replace('ё', 'е')
  .replace('\u00a0', ' ').replace(space, " ").trim(' ', '.', ',', ';', '!', '?', '«', '»')
 private fun street(raw: String): String = clean(raw).replace('.', ' ').replace(type, " ")
  .replace(space, " ").trim().replace(ending, "ск")
 private fun streetType(raw: String): String? = type.find(clean(raw).replace('.', ' '))?.value?.trim()?.let {
  when {
   it.startsWith("ул") -> "улица"
   it.startsWith("пр") -> "проспект"
   it.startsWith("пер") -> "переулок"
   else -> it
  }
 }
 private fun city(raw: String): String? {
  val name = clean(raw).replaceFirst(Regex("""^(?:г\.?|город|в)\s+"""), "")
  if (name.length < 2 || !cityName.matches(name) || isRegion(name)) return null
  return if (name == "уфе") "уфа" else name
 }

 private fun parse(raw: String): Address? {
  val rawFirst = clean(raw).replaceFirst(direction, "").replace(spacedHouseSuffix) { it.groupValues[1] }
  val commaBeforeNumbers = rawFirst.substringBefore(',').takeIf { it != rawFirst && it.none(Char::isDigit) }
  val rest = rawFirst.substringAfter(',', "").trim()
  // Accept an explicit city prefix (e.g. «Уфа, Вологодская 11»), not «Вологодская, 11».
  val prefixed = commaBeforeNumbers?.takeIf { streetType(it) == null }?.let(::city)?.takeIf {
   !rest.firstOrNull().let { it != null && it.isDigit() } && address.matchEntire(rest) != null
  }
  val m = address.matchEntire(if (prefixed != null) rest else rawFirst) ?: return null
  val street = street(m.groupValues[1])
  if (street.none(Char::isLetter) || street.length > 100) return null
  val suffix = m.groupValues[3]
  if (housePart.containsMatchIn(suffix.replace(',', ' '))) return null
  val doors = entrance.findAll(suffix).toList()
  if (doors.size > 1) return null
  val door = doors.singleOrNull()?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
  val remainder = suffix.replace(entrance, " ").trim()
  val suffixes = remainder.split(',').map(::clean).filter { it.isNotBlank() && !distance.matches(it) && !isRegion(it) }
  if (suffixes.size > 1 || (suffixes.isNotEmpty() && city(suffixes[0]) == null)) return null
  val trailing = suffixes.singleOrNull()?.let(::city)
  if (prefixed != null && trailing != null && trailing != prefixed) return null
  return Address(street, m.groupValues[2], door, prefixed ?: trailing, streetType(m.groupValues[1]))
 }

 /** Labels from separate nodes of one clickable row can repeat or contain a city on a second line. */
 private fun rowAddress(labels: List<String>): Address? {
  val lines = labels.flatMap(String::lines).map(::clean).filter(String::isNotBlank).distinct()
  if (lines.any { letterOnly.matches(it) || housePart.containsMatchIn(it.replace(',', ' ')) }) return null
  val parsed = lines.filterNot { bareEntrance.matches(it) || distance.matches(it) }.mapNotNull(::parse).distinct()
  val identities = parsed.map { it.street to it.house }.distinct()
  if (identities.size != 1) return null
  val types = parsed.mapNotNull(Address::streetType).distinct()
  val entrances = (parsed.mapNotNull(Address::entrance) +
   lines.mapNotNull { bareEntrance.matchEntire(it)?.groupValues?.get(1) }).distinct()
  val cities = parsed.mapNotNull(Address::city) + lines.filter { it.none(Char::isDigit) }
   .mapNotNull { line ->
    if (line.contains(',') && isRegion(clean(line.substringAfter(',')))) city(line.substringBefore(','))
    else city(line)
   }
  val known = cities.distinct()
  if (known.size > 1 || entrances.size > 1 || types.size > 1) return null
  return parsed.first().copy(city = known.singleOrNull(), entrance = entrances.singleOrNull(), streetType = types.singleOrNull())
 }

 fun isAddressLabel(label: String): Boolean = label.lines().any { parse(it) != null }

 fun isSameSearchText(query: String, typed: String): Boolean {
  val target = parse(query) ?: return false
  val other = parse(typed) ?: return false
  return target.street == other.street && target.house == other.house && target.entrance == other.entrance &&
   (target.city == null || target.city == other.city) &&
   (target.streetType == null || target.streetType == other.streetType)
 }

 /** Rows are supplied in visible order. Do not select among known different cities. */
 fun firstExactRow(query: String, rows: List<List<String>>): Int? {
  val target = parse(query) ?: return null
  val options = compatibleRows(target, rows)
  if (target.city == null && options.mapNotNull { it.second.city }.distinct().size > 1) return null
  if (target.streetType == null && options.mapNotNull { it.second.streetType }.distinct().size > 1) return null
  return options.firstOrNull()?.first
 }

 fun isAddressCommand(label: String): Boolean {
  val value = parse(label) ?: return false
  return value.streetType != null || label.contains(',') ||
   Regex("""[а-я](?:ская|ской|скую)\b""", RegexOption.IGNORE_CASE).containsMatchIn(label)
 }

 fun uniqueRow(query: String, rows: List<List<String>>): Int? {
  val target = parse(query) ?: return null
  return compatibleRows(target, rows).singleOrNull()?.first
 }

 private fun compatibleRows(target: Address, rows: List<List<String>>): List<Pair<Int, Address>> =
  rows.mapIndexedNotNull { index, labels ->
   val candidate = rowAddress(labels) ?: return@mapIndexedNotNull null
   if (candidate.street != target.street || candidate.house != target.house ||
    candidate.entrance != target.entrance ||
    (target.streetType != null && target.streetType != candidate.streetType) ||
    (target.city != null && target.city != candidate.city)) null
   else index to candidate
  }
}
