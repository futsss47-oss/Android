package com.example.aiphoneassistant

fun main() {
 val play = HappAppIdentity.HAPP_PLAY
 val github = HappAppIdentity.HAPP_GITHUB
 val gaming = HappAppIdentity.GAMING_HUB
 val decoy = "another.app.happ"
 val both = setOf(play, github, gaming, decoy)
 fun resolve(name: String, installed: Set<String>, saved: String? = null) = HappAppIdentity.decide(name, saved, installed)
 fun open(pkg: String) = HappAppIdentity.Decision.Open(pkg)
 listOf("хап", "хапп", "хаппа", "Happ", "Happ Proxy", "ХАПП, пожалуйста!").forEach { name ->
  check(resolve(name, setOf(play, gaming, decoy)) == open(play)) { name }
  check(resolve(name, setOf(github, gaming, decoy)) == open(github)) { name }
  check(resolve(name, setOf(gaming, decoy)) == HappAppIdentity.Decision.MissingHapp) { name }
 }
 check(resolve("хаб", both, "$play/.Main") == open(play))
 check(resolve("хаб", both, "$github/.Main") == open(github))
 check(resolve("хаб", both, "$gaming/.Main") == HappAppIdentity.Decision.ClarifyHub)
 check(resolve("хаб", both, "$decoy/.Main") == HappAppIdentity.Decision.ClarifyHub)
 check(resolve("хаб", both, "$play/") == HappAppIdentity.Decision.ClarifyHub)
 check(resolve("хаб", both) == HappAppIdentity.Decision.ClarifyHub)
 check(resolve("хаб", setOf(gaming, github), "$play/.Main") == HappAppIdentity.Decision.MissingHapp)
 check(resolve("хап", both) == HappAppIdentity.Decision.ClarifyHappEdition)
 check(resolve("хап", both, "$gaming/.Main") == HappAppIdentity.Decision.ClarifyHappEdition)
 check(resolve("хап", both, "$github/.Main") == open(github))
 listOf("Happ из Google Play", "Хапп из Гугл Плей", play).forEach { name ->
  check(resolve(name, both, "$github/.Main") == open(play))
  check(resolve(name, setOf(github, gaming)) == HappAppIdentity.Decision.MissingHapp)
 }
 listOf("Happ с GitHub", "Хапп с Гитхаба", github).forEach { name ->
  check(resolve(name, both, "$play/.Main") == open(github))
  check(resolve(name, setOf(play, gaming)) == HappAppIdentity.Decision.MissingHapp)
 }
 listOf("Gaming Hub", "Гейминг хаб", "Samsung Gaming Hub").forEach { name ->
  check(resolve(name, both, "$play/.Main") == open(gaming))
  check(resolve(name, setOf(play, github)) == HappAppIdentity.Decision.MissingGamingHub)
 }
 check(resolve("GitHub", both) == HappAppIdentity.Decision.Unhandled)
 check(resolve("Умный хаб", both) == HappAppIdentity.Decision.Unhandled)
 println("Happ strict resolution smoke passed: 48 cases")
}
