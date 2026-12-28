package com.example.aiphoneassistant

/** Ranking is for highlighting only. It never grants permission to click. */
internal object ElementSearch {
 private const val prefix = "найди кнопку"
 private val step = Regex("""[?,;→]|->|\b(?:потом|затем)\b|\bи\s+(?:нажми|открой|запусти|выбери|найди|покажи|введи|прокрути|перейди)\b""",RegexOption.IGNORE_CASE)
 private fun words(raw:String) = ScreenCommand.key(raw).removePrefix("пожалуйста ").removeSuffix(" пожалуйста")
 fun requested(raw:String) = words(raw).let { it == prefix || it.startsWith("$prefix ") }
 fun query(raw:String):String? {
  if (raw.length !in 3..240 || step.containsMatchIn(raw)) return null
  val key = words(raw)
  if (!key.startsWith("$prefix ")) return null
  return key.removePrefix("$prefix ").takeIf { it.length in 2..80 && ScreenCommand.isNavigationLabel(it) }
 }
 fun score(q:String, names:List<String>, id:String?):Int {
  val labels = names.map(ScreenCommand::key)
  return when {
   q in labels -> 4
   labels.any { it.startsWith("$q ") } -> 3
   labels.any { " $it ".contains(" $q ") } -> 2
   q.length >= 3 && ScreenCommand.key(id.orEmpty().substringAfterLast('/')) == q -> 1
   else -> 0
  }
 }
}
