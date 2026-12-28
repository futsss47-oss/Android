package com.example.aiphoneassistant

/** Session-only progress. Only a verified transition may advance the cursor. */
internal class NavigationTask private constructor(val steps:List<Step>) {
 data class Step(val button:String?, val find:String?)
 var index = 0
  private set
 val active get() = steps[index]
 val history = mutableListOf<String>()
 val status get() = "Этап "+(index+1)+" из "+steps.size+" · "+(active.button ?: active.find)
 fun verified(label:String):Boolean {
  history += label
  if (active.button == null || NavigationGoal.controlKey(label) != NavigationGoal.controlKey(active.button!!)) return false
  if (index == steps.lastIndex) return true
  index++
  return false
 }
 companion object {
  private val separator = Regex("""\s*(?:→|->|;|,\s*(?:затем\s+|потом\s+)?)\s*|\s+(?:затем|потом)\s+""", RegexOption.IGNORE_CASE)
  private val and = Regex("""\s+и\s+""",RegexOption.IGNORE_CASE)
  fun compound(raw:String) = separator.containsMatchIn(raw) || and.containsMatchIn(raw)
  private fun parts(group:String):List<String> {
   // “Меню и Найди кнопку Звук и вибрация” has two stages. Preserve the final label.
   val parts = mutableListOf<String>()
   var tail = group
   while (!ElementSearch.requested(tail)) {
    val split = and.find(tail) ?: break
    parts += tail.substring(0,split.range.first)
    tail = tail.substring(split.range.last+1)
   }
   return parts + tail
  }
  fun parse(raw:String):NavigationTask? {
   if (raw.length !in 3..240 || '?' in raw || !ScreenCommand.isNavigationLabel(raw)) return null
   val parts = raw.split(separator).flatMap(::parts)
   if (parts.size !in 1..5) return null
   val steps = parts.mapIndexed { i, part ->
    val label = NavigationGoal.destinationForTask(part)
    val find = if (i == parts.lastIndex) ElementSearch.query(part) else null
    if (label == null && find == null) return null
    Step(label,find)
   }
   if (steps.zipWithNext().any { it.first == it.second }) return null
   return NavigationTask(steps)
  }
 }
}
