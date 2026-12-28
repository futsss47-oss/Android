package com.example.aiphoneassistant

import java.util.Locale

/** Local gate between the recognizer and command handling. Its clock is injected by the service. */
internal class DialogueStandby(private var idleTimeoutMs: Long = 5_000) {
 enum class Phase { INACTIVE, LISTENING, SPEECH, STANDBY }

 var phase = Phase.INACTIVE
  private set
 var deadlineMs: Long? = null
  private set

 fun setIdleTimeout(timeoutMs: Long) { idleTimeoutMs = timeoutMs.coerceIn(3_000, 30_000) }

 fun listen(nowMs: Long) {
  phase = Phase.LISTENING
  deadlineMs = nowMs + idleTimeoutMs
 }

 fun inactive() {
  phase = Phase.INACTIVE
  deadlineMs = null
 }

 fun partial(hasSpeech: Boolean, nowMs: Long) {
  if (hasSpeech && phase == Phase.LISTENING) {
   phase = Phase.SPEECH
   deadlineMs = null
  } else if (!hasSpeech && phase == Phase.SPEECH) {
   listen(nowMs)
  }
 }

 fun expire(nowMs: Long): Boolean {
  val deadline = deadlineMs ?: return false
  if (phase != Phase.LISTENING || nowMs < deadline) return false
  phase = Phase.STANDBY
  deadlineMs = null
  return true
 }

 fun wake(recognized: String, nowMs: Long): Boolean {
  if (phase != Phase.STANDBY || wakeCommand(recognized) == null) return false
  listen(nowMs)
  return true
 }

 companion object {
  private val wakeWords = setOf("дипсик", "дип сик", "дипсек", "дип сек", "deepseek", "deep seek")
  private val nonWord = Regex("[^\\p{L}\\p{N}]+")
  // Spoken replies should not wake the assistant through its own speaker.
  // Keep the on-screen response unchanged.
  private val nameInSpeech = Regex(
   """(?<![\p{L}\p{N}])(?:дип[^\p{L}\p{N}]*(?:сик|сек)|deep[^\p{L}\p{N}]*seek)(?![\p{L}\p{N}])""",
   RegexOption.IGNORE_CASE
  )
  fun withoutSpokenWakeWord(text: String): String = nameInSpeech.replace(text, "модель")

  private val wakePrefix = Regex("""^\s*(?:дип[\s-]*(?:сик|сек)|deep[\s-]*seek)(?=\s|[,!:])[,!:\s]+(.+)$""", RegexOption.IGNORE_CASE)
  private val actionPrefix = Regex("""^(?:открой|откройте|запусти|зайди|нажми|выбери|найди|поищи|покажи|подсвети|прочитай|построй|введи|включи|выключи|прокрути|запомни|выполни|стоп|останови|перейди|вызови|закажи(?= (?:мне )?такси))(?:\s|$)""", RegexOption.IGNORE_CASE)
  private val visionRequests = setOf("проанализируй экран через нейросеть", "анализ снимка через нейросеть",
   "проанализируй снимок экрана")
  fun requestsVision(text: String) = ScreenCommand.key(text) in visionRequests
  fun editConfirmation(text: String) = ScreenCommand.key(text) in setOf("да измени", "подтверждаю изменение")
  /** Empty = isolated wake; null = no authorization to wake. Never forwards background speech. */
  fun wakeCommand(text: String): String? {
   if (isWakeWord(text)) return ""
   val command = wakePrefix.matchEntire(text)?.groupValues?.get(1)?.trim() ?: return null
   return command.takeIf { it.length in 1..500 && (actionPrefix.containsMatchIn(it) || requestsVision(it) || editConfirmation(it)) }
  }

  fun isWakeWord(text: String): Boolean =
   text.lowercase(Locale.ROOT).replace(nonWord, " ").trim() in wakeWords
 }
}
