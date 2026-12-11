package com.example.aiphoneassistant

import java.util.Locale

/** Stable Android package identities: never infer an app from a partial launcher label. */
internal object HappAppIdentity {
 const val HAPP_PLAY = "com.happproxy"
 const val HAPP_GITHUB = "su.happ.proxyutility"
 const val GAMING_HUB = "com.samsung.android.game.gamehome"
 private val happPackages = setOf(HAPP_PLAY, HAPP_GITHUB)

 enum class NameKind { HAPP, HAPP_PLAY, HAPP_GITHUB, GAMING_HUB, AMBIGUOUS_HUB, OTHER }

 sealed interface Decision {
  data class Open(val packageName: String) : Decision
  data object MissingHapp : Decision
  data object MissingGamingHub : Decision
  data object ClarifyHappEdition : Decision
  data object ClarifyHub : Decision
  data object Unhandled : Decision
 }

 private val nonWord = Regex("""[^\p{L}\p{N}]+""")
 private val exactHapp = setOf("happ", "happ proxy", "happ proxy utility", "хап", "хапп", "хапа", "хаппа",
  "хэп", "хэпп", "хап прокси", "хапп прокси", "хаппа прокси")
 private val exactPlay = setOf("com happproxy", "happ play", "хапп плей", "happ из google play", "хапп из гугл плей", "хап из гугл плей")
 private val exactGitHub = setOf("su happ proxyutility", "happ github", "хапп гитхаб",
  "happ с github", "хапп с гитхаба", "хап с гитхаба")
 private val exactGaming = setOf("gaming hub", "samsung gaming hub", "гейминг хаб", "гейминговый хаб",
  "самсунг гейминг хаб", "игровой хаб", "game launcher", "гейм лаунчер", "com samsung android game gamehome")

 fun kind(name: String): NameKind =
  when (name.lowercase(Locale.ROOT).replace(nonWord, " ").trim().removeSuffix(" пожалуйста").trim()) {
   in exactHapp -> NameKind.HAPP
   in exactPlay -> NameKind.HAPP_PLAY
   in exactGitHub -> NameKind.HAPP_GITHUB
   in exactGaming -> NameKind.GAMING_HUB
   "хаб", "хаба", "hub" -> NameKind.AMBIGUOUS_HUB
   else -> NameKind.OTHER
  }

 /** Never choose one installed app from conflicting plausible voice alternatives. */
 fun conflictingAlternatives(names: List<String>, installed: Set<String>): Boolean {
  val alternatives = names.map(::kind).toSet()
  return GAMING_HUB in installed && installed.any { it in happPackages } &&
   NameKind.GAMING_HUB in alternatives &&
   alternatives.any { it == NameKind.HAPP || it == NameKind.HAPP_PLAY || it == NameKind.HAPP_GITHUB }
 }

 /** Accept a saved alias only if it points to an official package. Stale activity classes can be rediscovered. */
 fun decide(name: String, savedComponent: String?, installedPackages: Set<String>): Decision {
  val saved = savedComponent?.takeIf { it.substringAfter('/', "").isNotBlank() }
   ?.substringBefore('/')?.takeIf { it in happPackages }
  fun openHapp(pkg: String): Decision = if (pkg in installedPackages) Decision.Open(pkg) else Decision.MissingHapp
  return when (kind(name)) {
   NameKind.HAPP_PLAY -> openHapp(HAPP_PLAY)
   NameKind.HAPP_GITHUB -> openHapp(HAPP_GITHUB)
   NameKind.HAPP -> {
    if (saved != null && saved in installedPackages) Decision.Open(saved)
    else {
     val installed = happPackages.intersect(installedPackages)
     when (installed.size) {
      0 -> Decision.MissingHapp
      1 -> Decision.Open(installed.single())
      else -> Decision.ClarifyHappEdition
     }
    }
   }
   NameKind.GAMING_HUB -> if (GAMING_HUB in installedPackages) Decision.Open(GAMING_HUB) else Decision.MissingGamingHub
   NameKind.AMBIGUOUS_HUB -> if (saved != null) openHapp(saved) else Decision.ClarifyHub
   NameKind.OTHER -> Decision.Unhandled
  }
 }
}
