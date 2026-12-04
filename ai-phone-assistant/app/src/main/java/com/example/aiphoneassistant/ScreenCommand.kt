package com.example.aiphoneassistant

import java.util.Locale

/** Only explicit application and control names enter the local navigation path. */
internal data class ScreenCommand(val app: String, val label: String) {
 companion object {
  private const val press = "(?:нажми|нажмите|нажать|кликни|тапни|выбери|выбрать|перейди|открой|покажи)"
  private const val tap = "(?:нажми|нажмите|нажать|кликни|тапни|выбери|выбрать)"
  private val courtesy = Regex("""^(?:(?:дипсик|помощник)\s*[,!:]?\s+)?(?:(?:пожалуйста|давай|можешь)\s*[,!:]?\s+)?""", RegexOption.IGNORE_CASE)
  private val inApp = Regex("""^(?:в|внутри)\s+(?:(?:приложении|программе)\s+)?(.+?)\s*,?\s+$press\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val launch = Regex("""^(?:открой|открыть|запусти|зайди(?:\s+в)?|перейди\s+в)\s+(?:(?:приложение|программу)\s+)?(.+?)(?:\s*[,.;:—–]\s*|\s+и\s+|\s+)(?:затем\s+|потом\s+|и\s+)?$press\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val buttonFirstExplicit = Regex("""^$press\s+(.+?)\s+(?:в|внутри)\s+(?:приложении|программе)\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val buttonFirst = Regex("""^$tap\s+(.+?)\s+в\s+(.+)$""", RegexOption.IGNORE_CASE)
  private val buttonOnly = Regex("""^$tap(?:\s+(.+))?$""", RegexOption.IGNORE_CASE)
  private val taxi = Regex("""^(?:вызови|вызвать|закажи|заказать|позови|покажи|открой)\s+(?:мне\s+)?такси(?:\s+(.+))?[.!?]*$""", RegexOption.IGNORE_CASE)
  private val launcher = Regex("""^(?:открой|открыть|запусти|зайди\s+в)\s+(?:(?:приложение|программу)\s+)?(.+?)[.!?]*$""", RegexOption.IGNORE_CASE)
  private val prefix = Regex("""^(?:на\s+)?(?:(?:вкладку|вкладка|раздел|кнопку|кнопка|пункт меню|пункт|таб)\s+)?""", RegexOption.IGNORE_CASE)
  private val risky = Regex("""отправ|удал|оплат|купит|покупк|перевод|подтверд|оформ|заброниров|разреш|установ|заказ|подпис|сброс|позвон|вызов|снять|перечисл|соглас|выход|войти|пин.код|код банка|парол|^ок$|^ok$|^да$|^yes$|^принять$|^accept$|\bsend\b|\bbuy\b|\bdelete\b|\bpay\b|\bconfirm\b|\ballow\b|\binstall\b""", RegexOption.IGNORE_CASE)
  private val multi = Regex("""\s(?:и|затем|потом)\s+(?:нажми|открой|покажи|перейди|введи|выбери)(?:\s|$)""", RegexOption.IGNORE_CASE)
  private val quotes = charArrayOf('"', '\'', '«', '»', '“', '”')
  private fun clean(value: String) = value.trim().trimEnd('.', '!', '?', ',').trim().trim(*quotes).trim()

  /** Returns null for a non-navigation request, but rejects unsafe or compound controls. */
  fun parse(raw: String, allowCurrent: Boolean = false): ScreenCommand? {
   val text = withoutCourtesy(raw)
   val appFirst = inApp.matchEntire(text) ?: launch.matchEntire(text)
   val buttonFirstMatch = if (appFirst == null) buttonFirstExplicit.matchEntire(text) ?: buttonFirst.matchEntire(text) else null
   val match = appFirst ?: buttonFirstMatch
   if (match == null) {
    val button = buttonOnly.matchEntire(text) ?: return null
    val label = clean(button.groupValues[1].replaceFirst(prefix, ""))
    require(allowCurrent && label.isNotBlank()) { "Назови кнопку и приложение. Например: нажми Табель в Сверхурочных." }
    require(label.length <= 80 && !multi.containsMatchIn(label) && isNavigationLabel(label)) {
     "Назови одну кнопку навигации. Подтверждения сделай вручную."
    }
    return ScreenCommand("", label)
   }
   val app = clean(match.groupValues[if (appFirst != null) 1 else 2])
   val label = clean(match.groupValues[if (appFirst != null) 2 else 1].replaceFirst(prefix, ""))
   require(app.length in 1..100 && label.length in 1..80 && !multi.containsMatchIn(label) && !multi.containsMatchIn(app)) {
    "Назови одно приложение и одну кнопку или вкладку."
   }
   require(isNavigationLabel(label)) { "Это действие нужно выполнить вручную." }
   return ScreenCommand(app, label)
  }

  private fun withoutCourtesy(raw: String): String = raw.trim().replaceFirst(courtesy, "").trim()
  fun taxiAddress(raw: String): String? = taxi.matchEntire(withoutCourtesy(raw))
   ?.groupValues?.get(1)?.trim()?.trimEnd('.', '!', '?')?.take(180)
  fun launchTarget(raw: String): String? = launcher.matchEntire(withoutCourtesy(raw))?.groupValues?.get(1)?.let(::clean)
  fun key(value: String): String = value.lowercase(Locale.ROOT).replace('ё', 'е')
   .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
  fun isDraftField(value: String): Boolean {
   val field = key(value)
   return field.length in 1..120 && !Regex("парол|password|passcode|security code|verification|одноразов|код|pin|cvv|cvc|номер карт|card number|платеж|payment|сумм")
    .containsMatchIn(field)
  }
  fun isNavigationLabel(value: String): Boolean = key(value).isNotBlank() && !risky.containsMatchIn(key(value))
 }
}
