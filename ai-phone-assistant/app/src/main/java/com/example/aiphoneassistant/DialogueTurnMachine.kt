package com.example.aiphoneassistant

import java.util.Locale

/**
 * Volatile user-speech context for follow-ups. No device I/O, persistence, screen data or network.
 * An amended goal is a request to plan, never authorization to execute a plan. The runtime must
 * still independently validate the effect, screen and consent, on its serialized dispatcher.
 */
internal class DialogueTurnMachine(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }) {
 data class Turn(val revision: Long, val goal: String)
 sealed class Input {
  object Stop : Input()
  data class Replace(val goal: String) : Input()
  data class Amend(val change: String) : Input()
  object Other : Input()
 }
 sealed class Decision {
  object Ignored : Decision()
  object Stopped : Decision()
  data class Ready(val turn: Turn) : Decision()
  data class Clarify(val message: String) : Decision()
 }

 private enum class Effect { NOT_SENT, SENT, CONFIRMED, UNCERTAIN }
 private class Session(var ticket: Turn, val started: Long, var edits: Int = 0,
  var frozen: Boolean = false, var effect: Effect = Effect.NOT_SENT)
 private var session: Session? = null
 private var generation = 0L

 private fun live(): Session? {
  val s = session ?: return null
  val age = nowMs() - s.started
  if (age !in 0L until TTL_MS) { clear(); return null }
  return s
 }
 @Synchronized fun clear() { generation++; session = null }
 /** An invalid or unrelated command never inherits a prior shopping/search goal. */
 @Synchronized fun begin(goal: String): Turn? {
  clear()
  val full = safeGoal(goal) ?: return null
  return Turn(generation, full).also { session = Session(it, nowMs()) }
 }
 @Synchronized fun current(): Turn? =
  live()?.takeUnless { it.frozen || it.effect == Effect.UNCERTAIN }?.ticket
 @Synchronized fun isCurrent(turn: Turn): Boolean = current() === turn

 /** Revoke callbacks immediately without interpreting a partial transcript as intent to act. */
 @Synchronized fun freeze(): Boolean {
  val s = live() ?: return false
  if (!s.frozen) { generation++; s.frozen = true }
  return true
 }
 /** One-shot reservation immediately before the first potentially observable external operation. */
 @Synchronized fun markDispatched(turn: Turn): Boolean {
  val s = live() ?: return false
  if (s.frozen || s.ticket !== turn || s.effect != Effect.NOT_SENT) return false
  s.effect = Effect.SENT
  return true
 }
 @Synchronized fun markConfirmed(turn: Turn): Boolean {
  val s = live() ?: return false
  if (s.frozen || s.ticket !== turn || s.effect != Effect.SENT) return false
  s.effect = Effect.CONFIRMED
  return true
 }
 @Synchronized fun markUncertain(turn: Turn) {
  val s = live() ?: return
  if (s.ticket === turn) { s.effect = Effect.UNCERTAIN; s.frozen = true; generation++ }
 }

 /** Call only with a final transcript from the user; prefixes are anchored to avoid ambient speech. */
 fun classify(utterance: String): Input {
  val line = clean(utterance) ?: run {
   // A bad suffix after an explicit interruption must not let the old task continue.
   val head = WAKE.replaceFirst(utterance.take(120).trimStart(), "")
   return if (PAUSE.containsMatchIn(head) || NEW.containsMatchIn(head) || EDIT.containsMatchIn(head))
    Input.Amend("") else Input.Other
  }
  val spoken = WAKE.replaceFirst(line, "").trim()
  if (spoken.isEmpty()) return Input.Other
  if (DialogueControls.isStop(spoken) || EXACT_STOP.matches(spoken)) return Input.Stop
  val marker = PAUSE.find(spoken)
  val tail = marker?.let { spoken.substring(it.range.last + 1).trimStart(' ', ',', '!', ':', '—', '-') } ?: spoken
  if (marker != null && tail.isBlank()) return Input.Stop
  NEW.find(tail)?.let { return Input.Replace(tail.substring(it.range.last + 1).trim()) }
  val correction = EDIT.find(tail)
  if (correction != null) {
   val rest = tail.substring(correction.range.last + 1).trim()
   if (correction.value.trim().startsWith("только", true)) return Input.Amend("только $rest")
   return if (COMMAND.containsMatchIn(rest)) Input.Replace(rest) else Input.Amend(rest)
  }
  if (SWAP.matches(tail)) return Input.Amend(tail)
  if (marker != null) return if (COMMAND.containsMatchIn(tail)) Input.Replace(tail) else Input.Amend(tail)
  return Input.Other
 }

 @Synchronized fun interrupt(input: Input): Decision {
  if (input === Input.Other) return Decision.Ignored
  if (input === Input.Stop) { clear(); return Decision.Stopped }
  fun refuse(why: String): Decision.Clarify { clear(); return Decision.Clarify(why) }
  val s = live() ?: return refuse("Нет актуальной задачи. Назови новую команду целиком.")
  if (s.effect != Effect.NOT_SENT)
   return refuse("Предыдущее действие уже могло выполниться. Не повторяю его. Проверь экран и назови новую задачу.")
  if (input is Input.Replace) {
   val next = begin(input.goal) ?: return refuse("Нужна новая безопасная задача целиком.")
   return Decision.Ready(next)
  }
  check(input is Input.Amend)
  if (s.edits >= MAX_EDITS) return refuse("Слишком много поправок. Скажи задачу заново.")
  val merged = amend(s.ticket.goal, input.change)?.let(::safeGoal)
   ?: return refuse("Не удалось однозначно изменить условие. Ничего не выполняю; назови задачу целиком.")
  val next = Turn(++generation, merged)
  s.ticket = next
  s.edits++
  s.frozen = false
  return Decision.Ready(next)
 }

 private fun amend(goal: String, raw: String): String? {
  val change = clean(raw)?.let { ADD.replaceFirst(it, "") } ?: return null
  if (!safeText(change)) return null
  val swap = SWAP.matchEntire(change)
  if (swap != null) {
   val old = swap.groupValues[1].trim()
   val replacement = swap.groupValues[2].trim()
   if (!qualifier(old) || !qualifier(replacement) || !old.any(Char::isLetter) ||
    !replacement.any(Char::isLetter)) return null
   val firstVerb = COMMAND.find(goal) ?: return null
   val target = Regex("""(?<![\p{L}\p{N}])${Regex.escape(old)}(?![\p{L}\p{N}])""", opts)
    .findAll(goal).toList().singleOrNull() ?: return null
   if (target.range.first <= firstVerb.range.last) return null
   return goal.replaceRange(target.range, replacement)
  }
  val budget = NEW_BUDGET.matchEntire(change)
  if (budget != null) {
   val ceiling = amount(budget.groupValues[1]) ?: return null
   val only = budget.groupValues[2].trim()
   if (only.isNotEmpty() && !qualifier(only)) return null
   // Only replace an *explicit rouble* upper bound; never guess whether “до 11” is an address,
   // age or size. Preserve the rest of the original request verbatim.
   val old = RUB_CAP.findAll(goal).toList().singleOrNull() ?: return null
   // Do not silently drop a second non-rouble bound or leave ambiguous competing caps behind.
   val outside = goal.removeRange(old.range)
   if (ANY_CAP.containsMatchIn(outside)) return null
   var result = goal.replaceRange(old.range, "до $ceiling рублей")
   if (only.isNotEmpty()) result = withOnly(result, only) ?: return null
   return result
  }
  val only = ONLY.matchEntire(change)?.groupValues?.get(1) ?: return null
  return if (qualifier(only)) withOnly(goal, only) else null
 }

 private fun withOnly(goal: String, value: String): String? {
  val suffix = "только $value"
  // A second exclusive constraint may conflict with the first. Do not silently overwrite it.
  if (Regex("""(?:^|\s)только\s+""", opts).containsMatchIn(goal))
   return goal.takeIf { it.endsWith(suffix, true) }
  return goal.trimEnd('.', '!', '?', ',') + " и $suffix"
 }
 private fun qualifier(value: String): Boolean = QUALIFIER.matches(value) && safeText(value) &&
  !MORE_COMMANDS.containsMatchIn(value) && !ANY_CAP.containsMatchIn(value)

 companion object {
  const val TTL_MS = 90_000L
  const val MAX_EDITS = 4
  private val opts = RegexOption.IGNORE_CASE
  private val WAKE = Regex("""^(?:дипси[кч]|помощник)[,:!]?\s+""", opts)
  private val EXACT_STOP = Regex("""^(?:стоп|стой|остановись|подожди|отмена|отмени(?: задачу)?|прекрати)(?:[, ]+пожалуйста)?[.!]*$""", opts)
  private val PAUSE = Regex("""^(?:стоп|стой|подожди|остановись)(?=$|[\s,:!—-])""", opts)
  private val NEW = Regex("""^(?:новая задача|измени задачу на|вместо этого)[\s:,-]+""", opts)
  private val EDIT = Regex("""^(?:лучше давай|давай|лучше|нет|только|уточнение|поправка|поменяй условие|измени условие)[\s:,-]+""", opts)
  private val ADD = Regex("""^(?:давай|добавь условие)[\s:,-]+""", opts)
  private val SWAP = Regex("""^не\s+([^,]{1,75}?)\s*,?\s+а\s+([^,]{1,75})$""",opts)
  private val ONLY = Regex("""^только\s+(.+)$""",opts)
  private val COMMAND = Regex("""^(?:(?:пожалуйста|давай)[, ]+)?(?:найди|поищи|покажи|сравни|открой|прочитай|расскажи|объясни|посмотри|построй маршрут)\s+""", opts)
  private val MORE_COMMANDS = Regex("""(?:^|\s)(?:найди|поищи|покажи|открой|запусти|нажми|введи|выбери|продолжи|поделись|пошли|купи|забронируй|скачай|включи|выключи|опубликуй|переведи|сотри|размести)(?:\s|$)""",opts)
  private val PERSONAL = Regex("""(?:^|\s)(?:логин|токен|пин|pin|cvv|cvc|otp|одноразов\p{L}*|секрет\p{L}*|ключ api|api key|код подтверждения|смс код|куп[иь]\p{L}*|переведи|пошли|забронируй|поделись|потрать|опубликуй|скачай|сотри|размести|заплати|включи|выключи|спиши|списать)(?:\s|$)""",opts)
  private val QUALIFIER = Regex("""[\p{L}\p{N}][\p{L}\p{N} -]{0,74}""")
  private val ANY_CAP = Regex("""(?:^|\s)(?:до|не дороже|дешевле)\s+""",opts)
  // Amount clause is fully anchored and disallows mixed currencies, malformed grouping or decimals.
  private const val DIGITS = """(?:[1-9]\d{0,2}(?:[ \u00a0]\d{3}){1,2}|[1-9]\d{0,6})"""
  private const val THOUSANDS = """(?:[1-9]\d?|одн(?:ой|а|у)|дв(?:е|ух)|тр(?:и|ех|ёх)|четыр(?:е|ех|ёх)|пят[ьи]|шест[ьи]|сем[ьи]|вос(?:емь|ьми)|девят[ьи]|десят[ьи])\s+тысяч(?:и|у|а)?"""
  private const val AMOUNT = "(?:$THOUSANDS|$DIGITS)"
  private const val RUB = """(?:рублей|рубля|рубль|руб\.?|₽)"""
  private val NEW_BUDGET = Regex("""^(?:до|не дороже)\s+($AMOUNT)(?:\s*$RUB)?(?:[ ,]+(?:и\s+)?только\s+(.+?))?[.!]?$""",opts)
  private val RUB_CAP = Regex("""(?<![\p{L}\p{N}])(?:до|не дороже)\s+$AMOUNT\s*$RUB(?![\p{L}\p{N}])""",opts)
  private val factors = listOf(setOf("одной","одна","одну"),setOf("две","двух"),setOf("три","трех"),
   setOf("четыре","четырех"),setOf("пять","пяти"),setOf("шесть","шести"),setOf("семь","семи"),
   setOf("восемь","восьми"),setOf("девять","девяти"),setOf("десять","десяти"))
  private fun amount(phrase: String): Int? {
   val normalized = phrase.lowercase(Locale.ROOT).replace('ё','е')
   val k = normalized.substringBefore(' ')
   val n = if (normalized.contains("тысяч")) (k.toIntOrNull() ?: (factors.indexOfFirst { k in it } + 1)) * 1000
    else normalized.filter(Char::isDigit).toIntOrNull()
   return n?.takeIf { it in 1..9_999_999 }
  }
  private val PRIVATE_CHARS = Regex("""[\p{Cc}\p{Cf}]|https?://|@|(?<!\d)\d{10,}(?!\d)""",opts)
  private fun clean(raw: String): String? = raw.trim().takeIf {
   raw.length <= 500 && it.isNotBlank() && !PRIVATE_CHARS.containsMatchIn(raw)
  }
  private fun safeText(raw: String) = ScreenCommand.isNavigationLabel(raw) && !PERSONAL.containsMatchIn(ScreenCommand.key(raw))
  private fun safeGoal(raw: String): String? = clean(raw)?.takeIf { COMMAND.containsMatchIn(it) && safeText(it) }
 }
}
