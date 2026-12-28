package com.example.aiphoneassistant

/** Local-only lexical barge-in. Never forwards unaddressed playback audio as a command.
 * During playback all reserved cue words are removed from the synthesized audio. Only the
 * best final ASR hypothesis after a cue may propose an edit; overlapping edits require a
 * second explicit confirmation captured after playback stops and the recognizer resets.
 */
internal object DialogueAudioGate {
 private val wake = Regex("""^(?:дип[ -]?(?:сик|сек)|deep[ -]?seek)(?=$|[^\p{L}\p{N}])""",RegexOption.IGNORE_CASE)
 private val stopCue = Regex("""^(?:стой|стоп)(?=$|[^\p{L}\p{N}])""",RegexOption.IGNORE_CASE)
 private val spokenStop = Regex("""(?<![\p{L}\p{N}])(?:стой|стоп)(?![\p{L}\p{N}])""",RegexOption.IGNORE_CASE)
 private val spokenConfirmation = Regex("""(?<![\p{L}\p{N}])(?:да[^\p{L}\p{N}]+измени|подтверждаю[^\p{L}\p{N}]+изменение)(?![\p{L}\p{N}])""",RegexOption.IGNORE_CASE)
 fun spoken(text:String) = spokenConfirmation.replace(
  spokenStop.replace(DialogueStandby.withoutSpokenWakeWord(text),"пауза"),"фразу подтверждения с экрана")
 // null = not addressed; empty string = wake only; preserve full utterance for classifier.
 fun directed(raw:String):String? {
  val text=raw.trim()
  // An overlong addressed phrase may revoke pending work, never execute a truncated suffix.
  if(text.length>500)return if(wake.containsMatchIn(text)||stopCue.containsMatchIn(text)) "" else null
  wake.find(text)?.let { return text.substring(it.range.last+1).trimStart { c -> !c.isLetterOrDigit() } }
  return text.takeIf { stopCue.containsMatchIn(it) }
 }
 fun confirm(raw:String) = '?' !in raw && DialogueStandby.editConfirmation(raw)
}

/** Per-capture listener routing shared by the real Vosk/GigaAM microphone and replay.
 * Closures read current generation at delivery, not when a callback was posted.
 */
internal class DialogueAsrBridge(
 private val current: ()->Boolean, private val playback: Boolean,
 private val playbackOwnsCapture: ()->Boolean,
 private val partialControl: (String)->Unit, private val partialSpeech: (String?)->Unit,
 private val finalControl: (String)->Unit, private val finalSpeech: (String?)->Unit,
 private val interrupted: () -> Boolean = { false }
) {
 fun partial(raw: String?, localText: String) {
  if (!current() || (playback && !playbackOwnsCapture())) return
  partialControl(localText)
  if (!playback) partialSpeech(raw)
 }
 fun final(raw: String?, best: String?) {
  if (!current()) return
  if (!playback) finalSpeech(raw)
  // Once a partial has stopped playback, pass a withdrawn cue to the cancellation
  // path immediately. Never interpret the undirected suffix as a new command.
  else if (playbackOwnsCapture() && (interrupted() || (best != null && DialogueAudioGate.directed(best) != null)))
   finalControl(best.orEmpty())
 }
}
