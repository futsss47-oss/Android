package com.example.aiphoneassistant

import java.util.Locale

/** Local gate between the recognizer and command handling. Its clock is injected by the service. */
internal class DialogueStandby(private val idleTimeoutMs: Long = 5_000) {
 enum class Phase { INACTIVE, LISTENING, SPEECH, STANDBY }

 var phase = Phase.INACTIVE
  private set
 var deadlineMs: Long? = null
  private set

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
  if (phase != Phase.STANDBY || !isWakeWord(recognized)) return false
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

  fun isWakeWord(text: String): Boolean =
   text.lowercase(Locale.ROOT).replace(nonWord, " ").trim() in wakeWords
 }
}
