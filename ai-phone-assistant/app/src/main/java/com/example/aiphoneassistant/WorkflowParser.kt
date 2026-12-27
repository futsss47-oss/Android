package com.example.aiphoneassistant

/** Local, bounded navigation recipe; inspired by Skyphone's ordered CommandExecutor.
 * No raw tap coordinates, arbitrary remote execution, shell input, account or payment action.
 */
internal object WorkflowParser {
 data class Step(val action: String, val value: String)
 private val separators = Regex("""(?:\s*[,;]\s*(?:и\s+)?|\s+(?:и|потом|затем)\s+)(?=(?:открой|запусти|нажми|выбери|прокрути|введи|набери|найди|поищи)(?:\s|$))""", RegexOption.IGNORE_CASE)
 private val launch = Regex("""^(?:открой|запусти)\s+(?:приложение\s+)?(.+)$""", RegexOption.IGNORE_CASE)
 private val click = Regex("""^(?:нажми|выбери)\s+(?:(?:кнопку|вкладку|раздел)\s+)?(.+)$""", RegexOption.IGNORE_CASE)
 private val fill = Regex("""^(?:введи|набери|найди|поищи)\s+(.+)$""", RegexOption.IGNORE_CASE)
 private val unsafe = Regex("""(?:^|\s)(?:не|без|отправ\p{L}*|оплат\p{L}*|куп\p{L}*|закаж\p{L}*|подтверд\p{L}*|брони\p{L}*|удал\p{L}*|перевед\p{L}*|парол\p{L}*|код\s+подтверждения|установ\p{L}*|звон\p{L}*|войти)(?:\s|$)""", RegexOption.IGNORE_CASE)
 private val complex = Regex("""(?:дешевле|дороже|рейтинг|отзыв\p{L}*|отсортир\p{L}*|сравни|вариант\p{L}*|выбери)""", RegexOption.IGNORE_CASE)
 fun parse(raw: String): List<Step>? {
  val text = raw.trim().trimEnd('.', '!', '?')
  if (text.length !in 1..500 || unsafe.containsMatchIn(ScreenCommand.key(text))) return null
  val parts = text.split(separators).map { it.trim().trimEnd(',', ';') }
  if (parts.size !in 2..12) return null
  val steps = mutableListOf<Step>()
  for (part in parts) {
   val app = launch.matchEntire(part)?.groupValues?.get(1)?.trim()
   val label = click.matchEntire(part)?.groupValues?.get(1)?.trim()?.trim('«','»','"')
   val draft = fill.matchEntire(part)?.groupValues?.get(1)?.trim()?.trim('«','»','"')
   val step = when {
    app != null && app.length in 1..80 && !Regex("""\b(?:и|затем|потом)\b""",RegexOption.IGNORE_CASE).containsMatchIn(app) -> Step("open",app)
    label != null && label.length in 1..80 && ScreenCommand.isNavigationLabel(label) -> Step("click",label)
    part.equals("прокрути вниз",true) -> Step("scroll_down","")
    part.equals("прокрути вверх",true) -> Step("scroll_up","")
    draft != null && draft.length in 1..180 && !complex.containsMatchIn(draft) &&
     steps.lastOrNull()?.let { it.action == "click" && isSearch(it.value) } == true -> Step("fill_search",draft)
    else -> return null
   }
   if (steps.isEmpty() && step.action != "open") return null
   // Search drafting is the final step: don't move away or submit on a guessed result.
   if (steps.lastOrNull()?.action == "fill_search") return null
   steps.add(step)
  }
  return steps
 }
 fun isSearch(label: String) = ScreenCommand.key(label) in setOf("поиск","искать","лупа","search","поиск товаров")
 fun shopDraft(query: String): Boolean = query.length in 1..180 && !unsafe.containsMatchIn(ScreenCommand.key(query)) && !complex.containsMatchIn(query)
}
