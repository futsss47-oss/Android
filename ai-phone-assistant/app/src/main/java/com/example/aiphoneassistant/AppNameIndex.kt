package com.example.aiphoneassistant

import java.text.Normalizer
import java.util.Locale

/**
 * One immutable snapshot of launchable components. No package or brand dictionary.
 * Exact identity and spelling suggestions are separate APIs: a suggested row is
 * never authority to launch, fill an input, close an app or execute a recipe.
 */
internal class AppNameIndex<T>(entries: List<Entry<T>>) {
 data class Entry<T>(val value: T, val title: String, val application: String, val pkg: String)
 private class Form(raw: String) {
  val key = normalized(raw)
  val joined = key.replace(" ", "")
  val sound = phonetic(key)
  val words = key.split(' ').filter(String::isNotEmpty)
  val sounds = words.map(::phonetic)
  val initials = if (words.size >= 2) words.map { it.first() }.joinToString("") else ""
 }
 private class Row<T>(val item: Entry<T>) {
  val titles = listOf(item.title, item.application).filter { it.isNotBlank() }.distinct()
  val forms by lazy(LazyThreadSafetyMode.NONE) { titles.map { Form(splitCamel.replace(it, "$1 $2")) } }
  val segments by lazy(LazyThreadSafetyMode.NONE) {
   item.pkg.lowercase(Locale.ROOT).split('.').drop(1)
    .filter { it.length >= 4 && it !in ignoredSegments }.map(::Form)
  }
 }
 private val rows = entries.map(::Row)
 private val byName = mutableMapOf<String, MutableSet<T>>()
 private val byPackage = mutableMapOf<String, MutableSet<T>>()
 init {
  for (row in rows) {
   for (label in row.titles) {
    val key = normalized(label)
    if (key.isNotEmpty()) byName.getOrPut(key) { linkedSetOf() }.add(row.item.value)
   }
   byPackage.getOrPut(row.item.pkg.lowercase(Locale.ROOT)) { linkedSetOf() }.add(row.item.value)
  }
 }

 fun exact(name: String): List<T> =
  (byPackage[name.trim().lowercase(Locale.ROOT)] ?: byName[normalized(name)]).orEmpty().toList()

 /** Match all candidates before deciding how many to read out. */
 fun suggestions(names: List<String>, typing: Boolean = false): List<T> {
  val forms = names.distinct().take(3).map { Form(it.take(100)) }.filter { it.joined.isNotEmpty() }
  if (forms.isEmpty()) return emptyList()
  val matches = mutableListOf<Pair<Row<T>, Int>>()
  for (row in rows) {
   var best = 0
   for ((i, query) in forms.withIndex()) {
    val titleScore = row.forms.maxOfOrNull { score(query, it, typing) } ?: 0
    val pkgScore = when {
     typing && row.item.pkg.contains(query.key, ignoreCase = true) -> 57
     query.sound.length < 4 -> 0
     row.segments.any { it.sound == query.sound } -> 68
     else -> 0
    }
    best = maxOf(best, maxOf(titleScore, pkgScore) - 6 * i)
   }
   if (best > 0) matches += row to best
  }
  return matches.sortedWith(compareByDescending<Pair<Row<T>,Int>> { it.second }
   .thenBy { it.first.item.title.lowercase(Locale.ROOT) }.thenBy { it.first.item.pkg })
   .map { it.first.item.value }.distinct()
 }

 private fun score(q: Form, label: Form, typing: Boolean): Int {
  if (q.key == label.key) return 100
  if (q.joined == label.joined) return 98
  if (q.sound.length >= 2 && q.sound == label.sound) return 94
  if (q.joined.length >= 2 && q.joined == label.initials) return 85
  if (typing && label.joined.contains(q.joined)) return 82
  if (q.sound.length < 3) return 0
  if (q.joined in label.words || q.sound in label.sounds) return 88
  if (q.sounds.size > 1 && q.sounds.all { it.length >= 2 && it in label.sounds }) return 84
  if (q.sound.length >= 4 && label.sound.startsWith(q.sound)) return 78
  if (close(q.sound, label.sound)) return 76
  if (label.sounds.any { close(q.sound, it) }) return 70
  if (q.sound.length >= 4 && label.sounds.any { it.startsWith(q.sound) }) return 64
  return 0
 }

 companion object {
  private val splitCamel = Regex("""(\p{Ll})(\p{Lu})""")
  private val ignoredSegments = setOf("android", "mobile", "application", "client", "apps", "launcher", "release")
  private val marks = Regex("""\p{M}+""")
  private val punctuation = Regex("""[^\p{L}\p{N}]+""")
  private val repeated = Regex("""([a-z])\1+""")
  private val letters = mapOf(
   'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ж' to "zh",
   'з' to "z", 'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n",
   'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f",
   'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "i",
   'ь' to "", 'э' to "e", 'ю' to "iu", 'я' to "ia", 'w' to "v", 'y' to "i", 'x' to "ks", ' ' to ""
  )
  private fun normalized(raw: String) = punctuation.replace(
   Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace('ё','е'), " ").trim()
  fun phonetic(key: String): String {
   val latin = buildString { for (c in key) append(letters[c] ?: c.toString()) }
   val sound = marks.replace(Normalizer.normalize(latin, Normalizer.Form.NFD), "")
    .replace("ph","f").replace("ck","k").replace("qu","kv")
    .replace("ce","se").replace("ci","si").replace("ch","č").replace('c','k').replace("č","ch")
   return repeated.replace(sound, "$1")
  }

  // Bounded edit distance with adjacent transpositions. Do not mix up model numbers.
  private fun close(a: String, b: String): Boolean {
   val shortest = minOf(a.length, b.length)
   val limit = if (shortest >= 8) 2 else 1
   if (shortest !in 4..48 || kotlin.math.abs(a.length - b.length) > limit ||
    a.filter(Char::isDigit) != b.filter(Char::isDigit)) return false
   var older = IntArray(b.length + 1)
   var last = IntArray(b.length + 1) { it }
   var row = IntArray(b.length + 1)
   for (i in 1..a.length) {
    row[0] = i
    var best = i
    for (j in 1..b.length) {
     row[j] = minOf(last[j] + 1, row[j-1] + 1, last[j-1] + if (a[i-1] == b[j-1]) 0 else 1)
     if (i > 1 && j > 1 && a[i-1] == b[j-2] && a[i-2] == b[j-1]) row[j] = minOf(row[j], older[j-2] + 1)
     best = minOf(best, row[j])
    }
    if (best > limit) return false
    val next = older
    older = last
    last = row
    row = next
   }
   return last[b.length] <= limit
  }
 }
}
