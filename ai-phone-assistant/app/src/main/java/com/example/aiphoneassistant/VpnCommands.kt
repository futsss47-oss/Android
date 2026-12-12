package com.example.aiphoneassistant

import java.util.Locale

internal data class VpnCommand(val enable: Boolean, val app: String? = null)

internal data class VpnCandidate(val packageName: String, val label: String)

internal object VpnCommands {
 // Google Play and the vendor's direct Android APK use different official package names.
 val happPackages = setOf("com.happproxy", "su.happ.proxyutility")

 fun happAction(packageName: String, enable: Boolean): String? =
  if (packageName !in happPackages) null else if (enable) "happ://connect" else "happ://disconnect"

 private val stem = """(?:впн|в\s*п\s*н|vpn|v\s*p\s*n|ви\s+п(?:и|е)\s*[еэ]н|ви\s+пен|вэ\s+пэ\s+эн|випиэн|випен)"""
 private val on = setOf("включи", "включить", "запусти", "запустить", "подключи", "подключить", "активируй")
 private val off = setOf("выключи", "выключить", "отключи", "отключить", "останови", "остановить", "отсоедини", "разорви", "деактивируй")
 private val toggles = on + off
 private val aliases = mapOf("хапп" to "happ", "хап" to "happ", "хаб" to "happ", "хаппа" to "happ", "хэп" to "happ", "hap" to "happ")
 // Anchored: a composite or hypothetical request is not an instruction to flip a switch.
 private val command = Regex("""^([\p{L}]+)\s+(?:(?:соединение|подключение)\s+)?$stem(?:[\s-]+(?:в(?:\s+приложении)?\s+|через\s+)?(.+))?$""")
 private val reversed = Regex("""^$stem\s+([\p{L}]+)$""")
 private val compound = Regex("""(?:^|\s)(?:и|потом|затем|без|если|но|или|не|после|перед|чтобы)(?:\s|$)""")
 private val positiveLabels = setOf("подключить", "подключиться", "включить впн", "включить vpn", "подключить впн", "подключить vpn",
  "connect", "connect vpn", "turn on vpn", "enable vpn", "start vpn", "подключить туннель")
 private val negativeLabels = setOf("отключить", "отключиться", "отключить впн", "отключить vpn", "выключить впн", "выключить vpn",
  "disconnect", "disconnect vpn", "turn off vpn", "disable vpn", "stop vpn", "отключить туннель")

 fun key(text: String): String = text.lowercase(Locale.ROOT).replace('ё', 'е')
  .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

 fun parse(raw: String): VpnCommand? {
  val cleaned = key(raw)
   .replace(Regex("""^(?:(?:дипсик|помощник|пожалуйста|давай|можешь)\s+)+"""), "")
   .replace(Regex("""\s+пожалуйста$"""), "")
  val match = command.matchEntire(cleaned) ?: reversed.matchEntire(cleaned) ?: return null
  val verb = match.groupValues[1]
  if (verb !in toggles) return null
  val app = match.groupValues.getOrNull(2)?.trim().orEmpty()
  if (app.length > 80 || compound.containsMatchIn(app)) return null
  return VpnCommand(verb in on, app.ifBlank { null })
 }

 // The model may interpret paraphrases but cannot invent permission to change networking.
 fun matchesPlan(command: VpnCommand, modelEnable: Boolean, modelApp: VpnCandidate?): Boolean {
  if (command.enable != modelEnable) return false
  if (command.app == null) return modelApp == null
  return modelApp != null && targetMatches(command.app, listOf(modelApp)).isNotEmpty()
 }

 fun exactLabel(text: CharSequence?, enable: Boolean): Boolean =
  text != null && key(text.toString()) in if (enable) positiveLabels else negativeLabels

 fun explicitVpnLabel(text: CharSequence?): Boolean = text != null &&
  Regex("""(?:^|\s)(?:vpn|впн|туннель)(?:\s|$)""").containsMatchIn(key(text.toString()))

 fun indicatesExpectedState(text: CharSequence?, enable: Boolean): Boolean {
  val label = text?.toString()?.let(::key) ?: return false
  val offState = setOf("отключен", "отключено", "не подключен", "не подключено", "disconnected", "not connected", "off",
   "vpn отключен", "впн отключен", "vpn disconnected", "vpn is off")
  val onState = setOf("подключен", "подключено", "активен", "connected", "on", "vpn подключен", "впн подключен",
   "vpn connected", "vpn is on")
  return label in if (enable) offState else onState
 }

 fun targetMatches(hint: String, candidates: List<VpnCandidate>): List<VpnCandidate> {
  val input = key(hint)
  val wanted = aliases[input] ?: input
  if (wanted == "happ") return candidates.filter { it.packageName in happPackages }
  return candidates.filter {
   val name = key(it.label)
   wanted == name || wanted == key(it.packageName) || name.removeSuffix(" vpn") == wanted
  }
 }

 fun preferred(candidates: List<VpnCandidate>, usages: Map<String, Int>): VpnCandidate? {
  if (candidates.size == 1) return candidates.first()
  val high = candidates.maxOfOrNull { usages[it.packageName] ?: 0 } ?: return null
  return if (high < 1) null else candidates.singleOrNull { usages[it.packageName] == high }
 }

 fun statedDirection(raw: String): Boolean? {
  val first = key(raw).removePrefix("дипсик ").removePrefix("пожалуйста ").substringBefore(' ')
  return when (first) { in on -> true; in off -> false; else -> null }
 }

 fun numberedChoice(raw: String): Int? {
  val s = key(raw).replace(Regex("""^(?:дай|выбери|включи|подключи|номер)\s+"""), "")
   .replace(Regex("""\s+(?:вариант|впн|vpn)$"""), "")
  return s.toIntOrNull() ?: when (s) {
   "первый", "первое", "один" -> 1
   "второй", "второе", "два" -> 2
   "третий", "третье", "три" -> 3
   "четвертый", "четвертое", "четыре" -> 4
   "пятый", "пятое", "пять" -> 5
   "шестой", "шестое", "шесть" -> 6
   else -> null
  }
 }
}

/** Local snapshot of choices already presented to the user, not a new provider search. */
internal data class VpnChoiceOffer(val enable: Boolean, val choices: List<VpnCandidate>, val scope: VoiceTurnScope) {
 fun resolve(raw: String, now: Long): VpnCommand? {
  if (now >= scope.until || VpnCommands.statedDirection(raw)?.let { it != enable } == true) return null
  val input = raw.trim().replace(Regex("""^(?:включи|подключи|выключи|отключи|выбери|через)\s+""", RegexOption.IGNORE_CASE), "")
  val index = VpnCommands.numberedChoice(raw)
  val item = if (index != null) choices.getOrNull(index - 1) else VpnCommands.targetMatches(input, choices).singleOrNull()
  return item?.let { VpnCommand(enable, it.packageName) }
 }

 fun resolveVoice(raw: String, spokenOn: VoiceScreenWindow?, live: VoiceScreenWindow?, now: Long): VpnCommand? =
  if (scope.allows(spokenOn, live, now)) resolve(raw, now) else null
}
