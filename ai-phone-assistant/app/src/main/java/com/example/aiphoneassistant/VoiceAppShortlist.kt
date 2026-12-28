package com.example.aiphoneassistant

/** Rank on-device before imposing any cap. Only shortlist labels and request-local IDs reach the model. */
internal object VoiceAppShortlist {
 const val LIMIT = 24
 private fun containsPhrase(text: String, phrase: String) =
  phrase.isNotBlank() && " $text ".contains(" $phrase ")

 internal data class Utterance(val text: String, val appNames: Set<String> = emptySet())
 fun create(installed: List<PhoneActions.InstalledApp>, currentPackage: String?,
  alternatives: List<Utterance>, namedPackages: Map<String, Int>): VoiceCatalog {
  val unique = installed.distinctBy { it.component.packageName }
  val current = unique.firstOrNull { it.component.packageName == currentPackage }
  val index by lazy { installed.nameIndex() }
  val scores = namedPackages.toMutableMap()
  val heard = alternatives.take(3).mapIndexed { position, utterance ->
   val penalty = position * 7
   // Some callers, notably the planner, supply pre-resolved package scores.
   for (name in utterance.appNames) {
    val exact = index.exact(name)
    val options = exact.ifEmpty { index.suggestions(listOf(name)) }
    for (app in options) {
     val pkg = app.component.packageName
     if (pkg in VpnCommands.happPackages || pkg == HappAppIdentity.GAMING_HUB) continue
     scores[pkg] = maxOf(scores[pkg] ?: 0, (if (exact.isEmpty()) 55 else 105) - penalty)
    }
   }
   ScreenCommand.key(utterance.text.take(500)) to penalty
  }
  val ranked = unique.mapNotNull { app ->
   val label = ScreenCommand.key(app.label)
   if (label.isBlank()) return@mapNotNull null
   var score = scores[app.component.packageName] ?: 0
   val strictHub = app.component.packageName in VpnCommands.happPackages ||
    app.component.packageName == HappAppIdentity.GAMING_HUB
   if (!strictHub && label.length >= 3) for ((text, penalty) in heard) {
    if (containsPhrase(text,label)) score = maxOf(score, 86 - penalty)
   }
   if (score > 0 && app != current) app to score else null
  }.sortedWith(compareByDescending<Pair<PhoneActions.InstalledApp, Int>> { it.second }
   .thenBy { ScreenCommand.key(it.first.label) }.thenBy { it.first.component.packageName })
  val apps = (listOfNotNull(current) + ranked.map { it.first }).take(LIMIT)
  return VoiceCatalog(apps, if (current == null) null else 0)
 }
}
