package com.example.aiphoneassistant

import java.util.Locale

/** Only explicit application and control names enter the local navigation path. */
internal data class ScreenCommand(val app: String, val label: String) {
 companion object {
  private val inApp = Regex("""^в\s+приложении\s+(.+?)\s*,?\s+(?:нажми|открой|покажи|перейди)\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val launch = Regex("""^(?:открой|открыть|запусти)\s+(?:приложение\s+)?(.+?)(?:\s*[,.;]\s*|\s+и\s+|\s+)(?:затем\s+|потом\s+|и\s+)?(?:нажми|открой|покажи|перейди)\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val launcher = Regex("""^(?:открой|открыть|запусти)\s+(?:приложение\s+)?(.+?)[.!?]*$""", RegexOption.IGNORE_CASE)
  private val prefix = Regex("""^(?:на\s+)?(?:(?:вкладку|вкладка|раздел|кнопку|таб)\s+)?""", RegexOption.IGNORE_CASE)
  private val risky = Regex("""отправ|удал|оплат|купит|покупк|перевод|подтверд|разреш|установ|заказ|подпис|сброс|позвон|вызов|снять|перечисл|соглас|выход|войти|пин.код|код банка|парол|^ок$|^ok$|^да$|^yes$|^принять$|^accept$|\bsend\b|\bbuy\b|\bdelete\b|\bpay\b|\bconfirm\b|\ballow\b|\binstall\b""", RegexOption.IGNORE_CASE)
  private val multi = Regex("""\s(?:и|затем|потом)\s+(?:нажми|открой|покажи|перейди|введи|выбери)(?:\s|$)""", RegexOption.IGNORE_CASE)
  private val quotes = charArrayOf('"', '\'', '«', '»', '“', '”')
  private fun clean(value: String) = value.trim().trimEnd('.', '!', '?', ',').trim().trim(*quotes).trim()

  /** Returns null for a non-navigation request, but rejects unsafe or compound controls. */
  fun parse(raw: String): ScreenCommand? {
   val match = inApp.matchEntire(raw.trim()) ?: launch.matchEntire(raw.trim()) ?: return null
   val app = clean(match.groupValues[1])
   val label = clean(match.groupValues[2].replaceFirst(prefix, ""))
   require(app.length in 1..100 && label.length in 1..80 && !multi.containsMatchIn(label)) {
    "Назови одно приложение и одну кнопку или вкладку."
   }
   require(isNavigationLabel(label)) { "Это действие нужно выполнить вручную." }
   return ScreenCommand(app, label)
  }

  fun launchTarget(raw: String): String? = launcher.matchEntire(raw.trim())?.groupValues?.get(1)?.let(::clean)
  fun key(value: String): String = value.lowercase(Locale.ROOT).replace('ё', 'е')
   .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
  fun isNavigationLabel(value: String): Boolean = key(value).isNotBlank() && !risky.containsMatchIn(key(value))
 }
}
