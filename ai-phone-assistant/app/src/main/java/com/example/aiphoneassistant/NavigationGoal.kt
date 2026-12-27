package com.example.aiphoneassistant

/** Match the entire request. A mention in a longer task is not a request to click. */
internal object NavigationGoal {
 data class VoiceTarget(val label: String, val highlight: Boolean)

 private fun words(raw: String) = ScreenCommand.key(raw)
  .removePrefix("дипсик ").removePrefix("пожалуйста ").removeSuffix(" пожалуйста")

 private fun destination(raw: String): String? {
  val label = raw.removePrefix("кнопку ").removePrefix("раздел ").removePrefix("вкладку ")
  return when (label) {
   "поиск товаров", "строку поиска", "лупу" -> "Поиск"
   "фильтры товаров", "фильтр товаров" -> "Фильтры"
   "сортировку", "сортировку товаров" -> "Сортировка"
   "каталог товаров" -> "Каталог"
   else -> NavigationVisionLabels.label(label)
  }
 }

 private val explicit = Regex("""^(?:открой|откройте|открыть|нажми|нажмите|перейди в) (.+)$""")
 fun destinationForTask(raw: String): String? {
  if (raw.length !in 1..240 || '?' in raw) return null
  val key = words(raw)
  return destination(explicit.matchEntire(key)?.groupValues?.get(1) ?: key)
 }

 // Keep "открой настройки" (Android settings) and "открой <app>" on their existing paths.
 private val currentAction = Regex("""^(нажми|нажмите|открой здесь|открой тут|подсвети|покажи здесь) (.+)$""")
 fun voice(raw: String): VoiceTarget? {
  if (raw.length !in 1..120 || '?' in raw) return null
  val parts = currentAction.matchEntire(words(raw))?.groupValues ?: return null
  val label = destination(parts[2].removeSuffix(" на этом экране")) ?: return null
  return VoiceTarget(label, parts[1] == "подсвети" || parts[1] == "покажи здесь")
 }

 fun controlKey(raw: String): String = when (val key = NavigationVisionLabels.key(raw)) {
  "искать", "лупа" -> "поиск"
  else -> key
 }
}
