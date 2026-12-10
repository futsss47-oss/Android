package com.example.aiphoneassistant

import kotlin.math.max
import kotlin.math.min

/** OCR is data only: word geometry can identify a caller-verified row, never a tap coordinate. */
internal object TaxiOcrGeometry {
 data class Box(val left: Int,val top: Int,val right: Int,val bottom: Int) {
  val width get() = right-left
  val height get() = bottom-top
  fun contains(other: Box) = other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom
  fun overlaps(other: Box) = max(left,other.left) < min(right,other.right) && max(top,other.top) < min(bottom,other.bottom)
 }
 data class Word(val box: Box, val value: String, val confidence: Float)
 data class Row(val box: Box,val labels: List<String>)

 private val meters = Regex("""(?:^|\s)\d+(?:[.,]\d+)?\s+(?:км|м)\s*$""",RegexOption.IGNORE_CASE)
 private val separatedHouseLetter = Regex("""(?<=\d)\s+([а-яa-z])(?=\s*[,;.!]?\s*$)""",RegexOption.IGNORE_CASE)
 private val unsafe = Regex("""(?iu)(?:^|\s)(?:заказать|купить|оплатить|подтвердить|отправить)(?:\s|$)""")

 fun clean(row: String): String {
  val withoutMeters = row.replace(meters,"").trim().trimEnd(',',';')
  // Never ask the address matcher to interpret a standalone suffix letter as a city.
  return withoutMeters.replace(separatedHouseLetter) { it.groupValues[1] }
 }

 fun select(query: String, rows: List<Row>, words: List<Word>): Int? {
  if (rows.size !in 1..8 || words.size !in 1..192 ||
   rows.any { it.box.width <= 0 || it.box.height <= 0 }) return null
  if (rows.withIndex().any { (i, row) -> rows.drop(i+1).any { row.box.overlaps(it.box) } }) return null
  val merged = rows.map { row ->
   val within = words.filter { row.box.contains(it.box) }
   // Do not drop a potentially distinguishing digit or entrance cut by a row boundary.
   if (words.any { row.box.overlaps(it.box) && !row.box.contains(it.box) }) return null
   val lines = visualLines(within)
   val labels = row.labels.flatMap(String::lines).map(::clean).filter(String::isNotBlank).distinct()
   if (labels.any { unsafe.containsMatchIn(it) } || lines.any { unsafe.containsMatchIn(it.first) }) return null
   val visual = lines.filter { it.second }.map { it.first }
   val hasReadableAddress = visual.any(TaxiAddressMatch::isAddressLabel)
   if (!hasReadableAddress && labels.none(TaxiAddressMatch::isAddressLabel)) return null
   // Low-confidence body/destination text can contain a missing house suffix or entrance.
   if (lines.any { (line, confident) -> !confident && line.isNotBlank() }) return null
   labels + visual
  }
  val selected = TaxiAddressMatch.uniqueRow(query, merged) ?: return null
  // The selected result must itself be backed by readable pixels, not labels alone.
  val supports = visualLines(words.filter { rows[selected].box.contains(it.box) })
   .any { (line,confident) -> confident && TaxiAddressMatch.isAddressLabel(line) }
  return selected.takeIf { supports }
 }

 private fun visualLines(words: List<Word>): List<Pair<String,Boolean>> {
  val result = mutableListOf<MutableList<Word>>()
  for (word in words.sortedBy { (it.box.top+it.box.bottom)/2 }) {
   val line = result.lastOrNull()
   val nearest = line?.lastOrNull()
   val fits = nearest != null &&
    min(word.box.bottom,nearest.box.bottom)-max(word.box.top,nearest.box.top) >= min(word.box.height,nearest.box.height)*0.48
   if (fits) line!!.add(word) else result += mutableListOf(word)
  }
  return result.map { line ->
   val text = clean(line.sortedBy { it.box.left }.joinToString(" ") { it.value })
   text to line.all { it.confidence.isFinite() && it.confidence >= 72f }
  }.filter { it.first.isNotBlank() }
 }
}
