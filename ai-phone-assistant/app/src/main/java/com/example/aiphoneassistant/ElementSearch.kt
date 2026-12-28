package com.example.aiphoneassistant

/** Ranking is for highlighting only. It never grants permission to click. */
internal object ElementSearch {
 fun query(raw:String):String? {
  val key = ScreenCommand.key(raw)
  if (!key.startsWith("найди кнопку ") || '?' in raw) return null
  return key.removePrefix("найди кнопку ").takeIf { it.length in 2..80 && ScreenCommand.isNavigationLabel(it) }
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
