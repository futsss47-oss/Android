package com.example.aiphoneassistant

import java.util.Locale

/** A request to leave either the current app or a named current app, not to kill its process. */
internal data class AppCloseCommand private constructor(val targetName: String?) {
 companion object {
  private val command = Regex(
   """^(?:(?:дипсик|помощник)\s*[,!:]?\s+)?(?:пожалуйста\s*,?\s+)?(?:закрой(?:те)?|сверни(?:те)?|выйди(?:те)?\s+из)\s+(.+)$""",
   RegexOption.IGNORE_CASE
  )
  private val appPrefix = Regex("""^приложени(?:е|я)\s+""", RegexOption.IGNORE_CASE)
  private val courtesySuffix = Regex("""[\s,]+пожалуйста$""", RegexOption.IGNORE_CASE)
  private val nextAction = Regex(
   """(?:[;,]|(?<!\S)(?:и|или|потом|затем)\s+)(?:\s*(?:потом|затем|и)\s+)*\s*(?:открой|включи|выключи|закрой|сверни|удали|отправь|нажми|покажи|перейди|выйди)\p{L}*(?=\s|$|[,.;!?])""",
   RegexOption.IGNORE_CASE
  )
  private val current = setOf("приложение", "приложения", "это приложение", "текущее приложение", "текущего приложения",
   "открытое приложение", "открытого приложения", "активное приложение", "активного приложения", "текущую программу")
  private val nonApp = Regex("""^(?:вкладк\p{L}*|меню|окно|страниц\p{L}*|уведомлени\p{L}*|диалог|клавиатур\p{L}*|реклам\p{L}*|впн|vpn)(?:\s|$)""")
  private val keyNoise = Regex("""[^\p{L}\p{N}]+""")
  private fun key(raw: String) = raw.lowercase(Locale.ROOT).replace('ё', 'е').replace(keyNoise, " ").trim()
  private fun clean(raw: String) = raw.trim().trimEnd('.', '!', '?').replace(courtesySuffix, "")
   .trim(' ', ',', '"', '«', '»')

  fun parse(text: String): AppCloseCommand? {
   val raw = command.matchEntire(text.trim())?.groupValues?.get(1) ?: return null
   return named(raw)
  }

  /** For an already-classified app exit intent. */
  fun named(targetName: String?): AppCloseCommand? {
   if (targetName.isNullOrBlank()) return AppCloseCommand(null)
   val label = clean(targetName)
   if (key(label) in current) return AppCloseCommand(null)
   val name = clean(label.replaceFirst(appPrefix, ""))
   val key = key(name)
   if (name.length !in 1..100 || key.isEmpty() || nonApp.containsMatchIn(key) ||
    nextAction.containsMatchIn(name) || name.any(Char::isISOControl) ||
    name.any { it == ';' || it == '\n' }) return null
   return AppCloseCommand(name)
  }
 }
}

internal object AppClosePolicy {
 /** Match a name first; do not resolve ambiguity by assuming that the foreground app is intended. */
 fun decide(foreground: String?, blocked: Set<String>, installed: Set<String>, named: Set<String>?): Decision {
  if (named != null && named.size != 1) return Decision.NAMED_UNRESOLVED
  if (foreground == null || foreground in blocked || foreground !in installed ||
   foreground.contains("permissioncontroller", ignoreCase = true)) return Decision.NO_ELIGIBLE_FOREGROUND
  return if (named == null || foreground in named) Decision.EXIT else Decision.DIFFERENT_APP
 }

 enum class Decision { EXIT, NO_ELIGIBLE_FOREGROUND, NAMED_UNRESOLVED, DIFFERENT_APP }
}
