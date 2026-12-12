package com.example.aiphoneassistant

/** Requirements derived only from recognizable, positive user requests. The model cannot drop these steps. */
internal object CommandExpectations {
 data class Search(val app: String, val query: String)
 data class Required(val clicks: List<String>, val draft: String?, val search: Search? = null) {
  val wire get() = when {
   search != null || (draft != null && clicks.isNotEmpty()) -> "search_or_fill"
   draft != null -> "open_fill"
   else -> "navigation"
  }
  fun complete(action: String, target: String, value: String, steps: List<VoiceStep>): Boolean {
   if (action == "reply") return true
   val operations = if (action == "sequence") steps else listOf(VoiceStep(action, target, value))
   fun normalized(raw: String) = if (LocalScreenState.isSearchLabel(raw)) "поиск" else ScreenCommand.key(raw)
   val tapped = operations.filter { it.action == "click" }.map { normalized(it.target) }
   if (search != null) {
    val written = operations.lastOrNull() ?: return false
    return action == "sequence" && tapped.size == 1 && LocalScreenState.isSearchLabel(tapped.single()) &&
     written.action == "fill" && LocalScreenState.isSearchLabel(written.target) &&
     ScreenCommand.key(written.value) == ScreenCommand.key(search.query)
   }
   if (tapped != clicks.map(::normalized)) return false
   if (draft != null) {
    val last = operations.lastOrNull() ?: return false
    val searchField = clicks.lastOrNull()?.let(LocalScreenState::isSearchLabel) == true
    return (action == "sequence" || (clicks.isEmpty() && action == "fill")) &&
     last.action == "fill" && (!searchField || LocalScreenState.isSearchLabel(last.target)) &&
     ScreenCommand.key(last.value) == ScreenCommand.key(draft)
   }
   return operations.none { it.action == "fill" }
  }
 }

 private val courtesy = Regex("""^(?:(?:дипсик|помощник|пожалуйста|давай|можешь)(?:[,!:]?\s+))+""", RegexOption.IGNORE_CASE)
 private val shop = """(?:ozon|озон(?:е|а|у)?|wildberries|вайлдберри[зс](?:е|а|у)?|вальдберри[зс](?:е|а|у)?|вб|wb)"""
 private val find = """(?:найди|поищи|ищи)"""
 private val shopFirst = Regex("""^$find\s+(?:мне\s+)?(?:в|на)\s+(?:(?:приложении|магазине)\s+)?($shop)[,\s]+(.+)$""", RegexOption.IGNORE_CASE)
 private val shopLast = Regex("""^$find\s+(?:мне\s+)?(.+?)\s+(?:в|на)\s+(?:(?:приложении|магазине)\s+)?($shop)$""", RegexOption.IGNORE_CASE)
 private val shopOpen = Regex("""^(?:открой|запусти|зайди\s+в)\s+(?:(?:приложение|магазин)\s+)?($shop)(?:\s*[,;]\s*|\s+(?:и|затем|потом)\s+)(?:и\s+)?$find\s+(.+)$""", RegexOption.IGNORE_CASE)
 private val splitStep = Regex("""(?:\s*[,;]\s*(?:и\s+)?|\s+(?:и|затем|потом)\s+)(?=(?:нажми|нажмите|тапни|выбери|введи|впиши|набери|заполни|открой|перейди|оплати|закажи|отправь)(?:\s|$))""", RegexOption.IGNORE_CASE)
 private val looseStep = Regex("""\s+(?=(?:нажми|нажмите|тапни|выбери|введи|впиши|набери|заполни)(?:\s|$))""", RegexOption.IGNORE_CASE)
 private val finalWrite = Regex("""(?:\s*[,;]\s*(?:и\s+)?|\s+(?:и|затем|потом)\s+|\s+)(?=(?:введи|впиши|набери|заполни)\s+)""", RegexOption.IGNORE_CASE)
 private val tap = Regex("""^(?:нажми|нажмите|тапни|выбери)\s+(?:(?:на\s+)?(?:кнопку|вкладку|раздел)\s+)?(.+)$""", RegexOption.IGNORE_CASE)
 private val write = Regex("""^(?:введи|впиши|набери|заполни)\s+(.+)$""", RegexOption.IGNORE_CASE)
 private val dangerousSteps = Regex("""(?:^|[\s,;])(?:оплати|закажи|отправь|купи|забронируй|подтверди)(?:[\s,;]|$)""", RegexOption.IGNORE_CASE)

 private fun clean(raw: String) = raw.trim().replaceFirst(courtesy, "").trim().trimEnd('.', '!', '?')
 private fun unquote(raw: String) = raw.trim().trim('«', '»', '"', '\'').trim()

 fun shopSearch(raw: String): Search? {
  val text = clean(raw)
  if (dangerousSteps.containsMatchIn(text)) return null
  val first = shopFirst.matchEntire(text) ?: shopOpen.matchEntire(text)
  val last = if (first == null) shopLast.matchEntire(text) else null
  val app = first?.groupValues?.get(1) ?: last?.groupValues?.get(2) ?: return null
  val query = (first?.groupValues?.get(2) ?: last?.groupValues?.get(1))?.let(::unquote)
   ?.takeIf { it.isNotBlank() && it.length <= 420 && !splitStep.containsMatchIn(it) } ?: return null
  return Search(app, query)
 }

 fun required(raw: String): Required? {
  val shop = shopSearch(raw)
  if (shop != null) return Required(emptyList(), shop.query, shop)
  val text = clean(raw)
  if (ScreenCommand.isDictationOnly(text) || dangerousSteps.containsMatchIn(text) ||
   (ScreenCommand.namedMap(text) != null && " маршрут " in " ${ScreenCommand.key(text)} ")) return null
  val split = finalWrite.find(text)
  val prefix = if (split == null) text else text.substring(0, split.range.first)
  val suffix = split?.let { text.substring(it.range.last + 1) }
  val strict = prefix.split(splitStep)
  val beforeWrite = if (strict.size > 1 || ScreenCommand.launchTarget(prefix) == null) strict else prefix.split(looseStep)
  val parts = beforeWrite + listOfNotNull(suffix)
  if (parts.size < 2) return null
  val explicitOpen = ScreenCommand.launchTarget(parts.first()) != null
  val operations = if (explicitOpen) parts.drop(1) else parts
  val clicks = operations.mapNotNull { tap.matchEntire(it.trim())?.groupValues?.get(1)?.let(::unquote) }
  val draft = write.matchEntire(operations.last().trim())?.groupValues?.get(1)?.let(::unquote)
  if ((clicks.isEmpty() && (!explicitOpen || draft == null)) || clicks.any { !ScreenCommand.isNavigationLabel(it) } ||
   clicks.size + (if (draft == null) 0 else 1) != operations.size) return null
  if (!explicitOpen && operations.size < 2) return null
  return Required(clicks, draft)
 }
}
