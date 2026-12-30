package com.example.aiphoneassistant

/** Runtime parameters must never be serialized into route templates or diagnostics. */
internal data class AgentGoal(val app:String, val query:String, val field:String?=null, val toggle:Boolean?=null, val objective:String?=null) {
 val search get()=field==null && objective==null
 val destination get()=objective ?: when { toggle!=null -> "Настройки"; search -> "Поиск"; else -> "Поле формы" }
 companion object {
  private val navigate=Regex("""^(?:открой|покажи|перейди в|open)\s+(?:раздел\s+)?([\p{L}\p{M}\d ._&+–—/-]{2,80}?)\s+(?:в приложении|в|in)\s+([\p{L}\d ._-]{1,60})$""",RegexOption.IGNORE_CASE)
  private val form=Regex("""^введи\s+(.{1,100}?)\s+в поле\s+([\p{L} -]{2,45})\s+в приложении\s+([\p{L}\d ._-]{1,60})$""",RegexOption.IGNORE_CASE)
  private val switch=Regex("""^(включи|выключи)\s+([\p{L} -]{2,45})\s+в приложении\s+([\p{L}\d ._-]{1,60})$""",RegexOption.IGNORE_CASE)
  private val benign=mapOf("темную тему" to "темная тема","темную тему оформления" to "темная тема оформления",
   "темный режим" to "темный режим","компактный режим" to "компактный режим",
   "dark mode" to "dark mode","dark theme" to "dark theme")
  private val request = Regex("""^(?:найди|поищи|ищи|найти|search for|find)\s+(.{1,120})\s+(?:в|на|in|on)\s+(?:приложении\s+)?([\p{L}\d ._-]{1,60})$""",RegexOption.IGNORE_CASE)
  private val compound = Regex("""(?:^|\s)(?:затем|потом|отправь|нажми|оплати|удали|купи|закажи|открой|введи|позвони|then|send|buy|delete|pay)(?:\s|$)|[;:\n?→]""",RegexOption.IGNORE_CASE)
  /** The target is a title supplied by the user, never an action extracted from the screen. */
  fun navigation(app:String,raw:String):AgentGoal? {
   if(raw.length !in 3..240 || !ScreenCommand.isNavigationLabel(raw) || raw.contains(Regex("""[\n\r;→]"""))) return null
   val title=ScreenCommand.key(raw).replaceFirst(Regex("^(?:где находится|где найти|где|покажи|открой|перейди в|найди|open|show) "),"")
    .removePrefix("раздел ").trim()
   if(title.length !in 2..120 || compound.containsMatchIn(title)) return null
   if(!ControlText.safe(title)) return null
   return AgentGoal(app,"",objective=title)
  }
  fun parse(raw:String):AgentGoal? {
   val text=raw.trim().replaceFirst(Regex("""^(?:(?:помощник|дипсик|пожалуйста)[, ]+)+""",RegexOption.IGNORE_CASE),"")
   if(text.length>210) return null
   navigate.matchEntire(text)?.groupValues?.let { parts ->
    if(parts[2].isBlank() || compound.containsMatchIn(parts[2])) return null
    return navigation(parts[2].trim(),parts[1])
   }
   form.matchEntire(text)?.groupValues?.let { parts ->
    val label=ScreenCommand.key(parts[2])
    if(compound.containsMatchIn(parts[1]) || !ScreenCommand.isNavigationLabel(parts[1]) ||
     !ScreenCommand.isDraftField(label) || !ScreenCommand.isNavigationLabel(label) ||
     !ScreenCommand.isDraftField(parts[1]) || parts[3].isBlank()) return null
    return AgentGoal(parts[3].trim(),parts[1].trim(),label)
   }
   if(compound.containsMatchIn(text)) return null
   switch.matchEntire(text)?.groupValues?.let { parts ->
    val label=benign[ScreenCommand.key(parts[2])] ?: return null
    if(parts[3].isBlank()) return null
    return AgentGoal(parts[3].trim(),"",label,parts[1].equals("включи",true))
   }
   val (_,query,app)=request.matchEntire(text)?.groupValues ?: return null
   if(query.isBlank() || app.isBlank() || !ScreenCommand.isDraftField(query) || !ScreenCommand.isNavigationLabel(query)) return null
   return AgentGoal(app.trim(),query.trim())
  }
 }
}

internal enum class SearchEvidence { WAIT, RESULTS, EMPTY, ERROR }

/** The input value, a changed window and autocomplete alone do not prove success. */
internal object ResultEvidence {
 private val failure=Regex("""ошибка загрузки|нет подключения|не удалось загрузить|network error|try again""")
 private val loading=Regex("""загрузка|загружаем|идет поиск|loading|searching|подсказки|suggestions|история поиска|recent searches""")
 private val empty=Regex("""ничего не найдено|ничего не нашли|нет результатов|no results|no matches""")
 private val result=Regex("""результаты поиска|найдено \d+|search results|\d+ results""")
 fun check(labels:List<String>,query:String,queryVisible:Boolean,changed:Boolean):SearchEvidence {
  if(!changed) return SearchEvidence.WAIT
  if(labels.any(failure::containsMatchIn)) return SearchEvidence.ERROR
  if(!queryVisible || labels.any(loading::containsMatchIn)) return SearchEvidence.WAIT
  if(labels.any(empty::containsMatchIn)) return SearchEvidence.EMPTY
  val words=query.split(' ').filter(String::isNotBlank)
  val match=words.isNotEmpty() && labels.any { label ->
   label!=query && words.all { it in label.split(' ') } && !result.containsMatchIn(label)
  }
  return if(match && labels.any(result::containsMatchIn)) SearchEvidence.RESULTS else SearchEvidence.WAIT
 }
}

internal class AttemptHistory {
 private val attempted=mutableSetOf<Pair<String,String>>()
 fun take(screen:String,action:String):Boolean = attempted.size<12 && attempted.add(screen to action)
}

