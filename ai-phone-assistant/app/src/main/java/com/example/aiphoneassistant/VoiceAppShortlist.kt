package com.example.aiphoneassistant

/** Rank on-device before imposing any cap. Only shortlist labels and request-local IDs reach the model. */
internal object VoiceAppShortlist {
 const val LIMIT = 24
 private val letters = mapOf(
  'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ж' to "zh", 'з' to "z",
  'и' to "i", 'й' to "i", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p",
  'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch",
  'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "i", 'ь' to "", 'э' to "e", 'ю' to "iu", 'я' to "ya",
  'w' to "v", 'y' to "i"
 )
 private fun phonetic(key: String): String = buildString {
  for (c in key) append(letters[c] ?: c.toString())
 }.replace(Regex("""([a-z])\1+"""), "$1")

 private fun containsPhrase(text: String, phrase: String) =
  phrase.isNotBlank() && " $text ".contains(" $phrase ")

 /** Only near-match an explicitly requested short app name; do not fuzzy-match arbitrary dictated content. */
 private fun near(first: String, second: String): Boolean {
  if (minOf(first.length, second.length) < 5 || maxOf(first.length, second.length) > 32 ||
   first.first() != second.first() || kotlin.math.abs(first.length - second.length) > 1) return false
  var i = 0
  var j = 0
  while (i < first.length && j < second.length && first[i] == second[j]) { i++; j++ }
  return when {
   first.length == second.length -> first.drop(i + 1) == second.drop(j + 1)
   first.length > second.length -> first.drop(i + 1) == second.drop(j)
   else -> first.drop(i) == second.drop(j + 1)
  }
 }

 // Similarity is only a reason to offer a choice, never permission to launch.
 fun resembles(name: String, label: String): Boolean {
  val query = ScreenCommand.key(name)
  val target = ScreenCommand.key(label)
  if (query.length !in 3..48 || target.isBlank()) return false
  val a = phonetic(query).replace(" ", "")
  val b = phonetic(target).replace(" ", "")
  return a.length >= 3 && (a == b || near(a, b) || containsPhrase(target, query) ||
   (a.length >= 4 && containsPhrase(phonetic(target), phonetic(query))))
 }

 internal data class Utterance(val text: String, val appNames: Set<String> = emptySet())
 private data class Heard(val text: String, val sounds: String, val names: Set<String>, val spokenNames: List<String>, val penalty: Int)

 fun create(installed: List<PhoneActions.InstalledApp>, currentPackage: String?,
  alternatives: List<Utterance>, namedPackages: Map<String, Int>): VoiceCatalog {
  val unique = installed.distinctBy { it.component.packageName }
  val current = unique.firstOrNull { it.component.packageName == currentPackage }
  val heard = alternatives.take(3).mapIndexed { index, utterance ->
   val text = ScreenCommand.key(utterance.text.take(500))
   val names = utterance.appNames.map(ScreenCommand::key).filter { it.length in 2..80 }.toSet()
   Heard(text, phonetic(text), names, names.map(::phonetic), index * 7)
  }
  val ranked = unique.mapNotNull { app ->
   val label = ScreenCommand.key(app.label)
   if (label.isBlank()) return@mapNotNull null
   val sound = phonetic(label)
   var score = namedPackages[app.component.packageName] ?: 0
   // Happ and Gaming Hub are never fuzzy substitutes for one another.
   val strictHub = app.component.packageName in VpnCommands.happPackages ||
    app.component.packageName == HappAppIdentity.GAMING_HUB
   if (!strictHub) for ((text, sounds, names, namedSound, penalty) in heard) {
    val match = when {
     label in names -> 105
     label.length >= 3 && containsPhrase(text, label) -> 86
     sound in namedSound -> 80
     sound.length >= 5 && containsPhrase(sounds, sound) -> 65
     namedSound.any { near(it, sound) } -> 55
     else -> 0
    }
    if (match > 0) score = maxOf(score, match - penalty)
   }
   if (score > 0 && app != current) app to score else null
  }.sortedWith(compareByDescending<Pair<PhoneActions.InstalledApp, Int>> { it.second }
   .thenBy { ScreenCommand.key(it.first.label) }.thenBy { it.first.component.packageName })
  val apps = (listOfNotNull(current) + ranked.map { it.first }).take(LIMIT)
  return VoiceCatalog(apps, if (current == null) null else 0)
 }
}
