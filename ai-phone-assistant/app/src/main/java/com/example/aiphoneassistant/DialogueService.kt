package com.example.aiphoneassistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import kotlin.concurrent.thread

class DialogueService : Service() {
 companion object {
  internal const val START = "com.example.aiphoneassistant.START_DIALOGUE"
  internal const val STOP = "com.example.aiphoneassistant.STOP_DIALOGUE"
  internal var instance: DialogueService? = null
   private set
  internal var observer: (() -> Unit)? = null
  internal var lastRecognized = ""
   private set
  internal var lastPlanningStatus = ""
   private set
  internal var lastVosk = ""
   private set
  internal var lastGiga = ""
   private set
  internal var recognitionModelStatus = ""
   private set
  internal var lastStatus = ""
   private set
 }

 private val main = Handler(Looper.getMainLooper())
 private val history = mutableListOf<DialogueTurn>()
 private val vpn by lazy { VpnController(this) }
 private var model: Model? = null
 private var recognizer: Recognizer? = null
 private var speech: SpeechService? = null
 private var enhancedCapture: VoskPcmCapture? = null
 private var giga: GigaAmSpeech? = null
 private var refinementInFlight = false
 @Volatile private var captureCommandPcm = false
 private fun pauseCapture() { speech?.setPause(true); enhancedCapture?.setPause(true) }
 private var tts: TextToSpeech? = null
 private var ttsReady = false
 private var voiceError = ""
 private var voiceGeneration = 0
 private val voiceSettings by lazy { RussianVoice.settings(this) }
 private val voiceSettingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
  main.removeCallbacks(reloadVoice)
  main.post(reloadVoice)
 }
 private val reloadVoice = Runnable { if (active) initializeTts() }
 private var busy = false
 private val standby = DialogueStandby()
 private val standbyStatus = "Режим ожидания. Скажи «Дипсик» или «Дипсик, открой Озон»"
 private var statusBeforeStandby = ""
 private val standbyTimer = Runnable {
  if (active && !busy && standby.expire(SystemClock.uptimeMillis())) {
   captureCommandPcm = false
   statusBeforeStandby = lastStatus.removeSuffix("\nСлушаю").takeUnless { it == "Слушаю" }.orEmpty()
   update(listeningStatus(statusBeforeStandby, standbyStatus))
  }
 }

 private fun listeningStatus(previous: String, current: String): String =
  if (previous.isBlank()) current else "$previous\n$current"

 private fun scheduleStandby() {
  main.removeCallbacks(standbyTimer)
  standby.deadlineMs?.let { main.postAtTime(standbyTimer, it) }
 }

 private fun armStandby() {
  captureCommandPcm = true
  standby.setIdleTimeout(getSharedPreferences("assistant_controls", MODE_PRIVATE).getInt("idle_seconds", 5) * 1000L)
  standby.listen(SystemClock.uptimeMillis())
  scheduleStandby()
 }

 private fun suspendStandby() {
  captureCommandPcm = false
  standby.inactive()
  scheduleStandby()
 }

 private fun handlePartial(hypothesis: String?) {
  if (!active || busy || standby.phase == DialogueStandby.Phase.STANDBY) return
  val partial = runCatching { JSONObject(hypothesis ?: "{}").optString("partial") }.getOrDefault("")
  val before = standby.deadlineMs
  standby.partial(partial.isNotBlank(), SystemClock.uptimeMillis())
  if (before != standby.deadlineMs) scheduleStandby()
 }
 private var activeRequest: DialogueRequest? = null
 private val requestDeadline = Runnable {
  if (activeRequest != null) {
   cancelRequest()
   speak("DeepSeek не ответил вовремя. Повтори команду.")
  }
 }
 private var actionGeneration = 0
 // Only a short-lived text goal is amendable; no audio, OCR or screen data in this state.
 private val turns = DialogueTurnMachine()
 private var turn: DialogueTurnMachine.Turn? = null
 private var changedTurn = false
 private var sentDeviceAction = false
 private var partialBarge = false
 private var overlapConfirmation: DialogueTurnMachine.Turn? = null
 private val partialTimeout = Runnable {
  if (active && partialBarge) {
   partialBarge = false
   turns.clear(); turn = null
   update("Действие остановлено. Не расслышал поправку; назови задачу заново.")
   resumeListening()
  }
 }

 private fun abandonWork() {
  actionGeneration++
  refinementInFlight = false
  cancelRequest()
  PhoneAccessibilityService.instance?.cancelClick()
  vpn.cancel()
  pending = null; pendingPlan = null; pendingText = ""
  appChoice = null; mapChoice = null; recentAddress = null
  deferredDraft.clear(); screenButtons.clear(); tripCity.clear()
  history.clear()
  overlapConfirmation = null
  waitingForSpeech = null // revoke completion listener before stop()
  tts?.stop()
 }

 private fun hearPartialControl(raw: String) {
  if (!active || partialBarge || (!busy && !refinementInFlight) || DialogueAudioGate.directed(raw) == null) return
  partialBarge = true
  turns.freeze()
  abandonWork()
  busy = true
  main.removeCallbacks(partialTimeout)
  main.postDelayed(partialTimeout,12_000)
  update("Приостановил. Слушаю поправку.")
 }

 /** Return true when this final utterance was a local control. No partial can start a plan. */
 private fun hearFinalControl(raw: String, duringPlayback: Boolean, stamp: LocalScreenStamp?): Boolean {
  val directed = DialogueAudioGate.directed(raw)
  val interrupting = duringPlayback || busy || refinementInFlight || partialBarge
  if (interrupting && directed == null) {
   if (!partialBarge) return false
   // The recognizer withdrew its original wake/stop hypothesis. The partial can only cancel.
   partialBarge = false
   main.removeCallbacks(partialTimeout)
   turns.clear(); turn = null
   update("Действие остановлено. Не расслышал обращение. Назови задачу заново.")
   if (duringPlayback) resumeAfterQuietGap() else resumeListening()
   return true
  }
  val classified = turns.classify(directed ?: raw)
  // “Дипсик, найди …” is a complete replacement even without “новая задача”.
  // The turn machine still rejects unsupported goals and already dispatched actions.
  val input = if (interrupting && classified == DialogueTurnMachine.Input.Other && !directed.isNullOrEmpty())
   DialogueTurnMachine.Input.Replace(directed) else classified
  if (input == DialogueTurnMachine.Input.Other && !partialBarge && directed?.isEmpty() != true) return false
  val isolatedWake = directed?.isEmpty() == true
  val wasLatched = partialBarge
  partialBarge = false; main.removeCallbacks(partialTimeout)
  if (!isolatedWake && (input == DialogueTurnMachine.Input.Stop || DialogueControls.isStop(raw))) {
   turns.clear(); finish("Диалог завершён"); return true
  }
  if (isolatedWake || input == DialogueTurnMachine.Input.Other) {
   // A changing partial is not an executable instruction. Preserve an amendable goal only
   // on a deliberate isolated wake; never replay anything from an abandoned operation.
   if (!wasLatched) turns.freeze()
   abandonWork()
   if (!isolatedWake) { turns.clear(); turn = null }
   update("Приостановил. Скажи уточнение или новую задачу.")
   if (duringPlayback) resumeAfterQuietGap() else resumeListening()
   return true
  }
  val unsafe = sentDeviceAction
  val answer = turns.interrupt(input)
  abandonWork()
  if (unsafe || answer !is DialogueTurnMachine.Decision.Ready) {
   turns.clear(); turn = null
   update(if (unsafe) "Предыдущее действие могло выполниться. Не повторяю. Проверь экран и назови новую задачу."
    else (answer as? DialogueTurnMachine.Decision.Clarify)?.message ?: "Уточни новую задачу.")
   if (duringPlayback) resumeAfterQuietGap() else resumeListening()
   return true
  }
  turn = answer.turn
  if (duringPlayback) {
   // Speaker echo may mix into the suffix. Show the candidate but never act on it
   // until the user confirms in a different capture generation after a quiet interval.
   overlapConfirmation = answer.turn
   speak("Новая задача «${answer.turn.goal}». Если верно, после моего ответа скажи два слова подряд. Первое — «да», второе — «измени».",localOnly=true)
  } else launchCorrection(answer.turn,stamp)
  return true
 }

 private fun resumeAfterQuietGap() {
  val generation = ++recognitionGeneration
  pauseCapture()
  main.postDelayed({ if (active && recognitionGeneration == generation) resumeListening() },420)
 }

 private fun launchCorrection(next: DialogueTurnMachine.Turn, stamp: LocalScreenStamp?) {
  if (!turns.isCurrent(next)) { update("Время уточнения истекло. Назови задачу заново."); resumeListening(); return }
  // Old ASR packets may still be queued. Reset before admitting the new full goal.
  resumeListening()
  if (active) handleRecognized(listOf(next.goal),null,false,stamp,prepared=next)
 }

 private fun reserveDeviceDispatch(): Boolean {
  val ticket = turn
  if (ticket != null && !turns.markDispatched(ticket)) {
   speak("Задача устарела или действие уже было передано. Не повторяю.",localOnly=true)
   return false
  }
  sentDeviceAction = true
  return true
 }

 private fun cancelRequest() {
  val request = activeRequest ?: return
  activeRequest = null
  main.removeCallbacks(requestDeadline)
  request.cancel()?.let { connection ->
   thread(name = "cancel-dialogue-request") { connection.disconnect() }
  }
 }
 private var utterance = 0
 private var waitingForSpeech: String? = null
 private var pendingText = ""
 private data class SpokenChoice(val query: String?, val apps: List<PhoneActions.InstalledApp>, val scope: VoiceTurnScope,
  val launchName: String? = null)
 private data class SpokenAddress(val plan: VoicePlan, val scope: VoiceTurnScope)
 private var mapChoice: SpokenChoice? = null
 private var appChoice: SpokenChoice? = null
 private var recentAddress: SpokenAddress? = null
 private data class DeferredDraft(val remaining: VoicePlan, val scope: VoiceTurnScope)
 private val deferredDraft = VoiceOneShot<DeferredDraft>()
 private val tripCity = VoiceOneShot<VoiceTurnScope>()
 private val screenButtons = VoiceOneShot<ScreenButtonOffer>()
 internal var pendingPlan: VoicePlan? = null
  private set
 private var active = false
 private var sessionGeneration = 0
 internal var pending: AiAction? = null
  private set

 override fun onBind(intent: Intent?) = null

 override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
  if (intent?.action == STOP) {
   finish("Диалог завершён")
  } else if (intent?.action == START && !active) {
   if (PhoneAccessibilityService.instance?.navigationBusy() == true) {
    finish("Заверши навигацию или запись сценария перед началом диалога.")
    return START_NOT_STICKY
   }
   val session = ++sessionGeneration
   lastRecognized = ""
   lastPlanningStatus = ""
   lastVosk = ""
   lastGiga = ""
   recognitionModelStatus = ""
   history.clear()
   try {
    val manager = requireNotNull(getSystemService(NotificationManager::class.java))
    manager.createNotificationChannel(NotificationChannel(
     "voice_dialogue", "Голосовой диалог", NotificationManager.IMPORTANCE_LOW
    ))
    startForeground(64, notification("Загружаю распознавание"))
    active = true
    instance = this
    update("Загружаю распознавание")
    voiceSettings.registerOnSharedPreferenceChangeListener(voiceSettingsListener)
    initializeTts()
    StorageService.unpack(this, "vosk-model-small-ru-0.22", "ru-speech",
     { loaded -> if (active && session == sessionGeneration) startRecognition(loaded) else loaded.close() },
     { if (active && session == sessionGeneration) finish("Ошибка загрузки распознавания: ${it.message}") })
   } catch (error: Exception) {
    finish("Не удалось начать диалог: ${error.message}")
   }
  }
  return START_NOT_STICKY
 }

 private fun notification(message: String): Notification {
  val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
  val open = PendingIntent.getActivity(this, 0,
   Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
  val stop = PendingIntent.getService(this, 1, Intent(this, DialogueService::class.java).setAction(STOP), flags)
  return Notification.Builder(this, "voice_dialogue")
   .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Голосовой диалог")
   .setContentText(message).setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true)
   .addAction(android.R.drawable.ic_delete, "Стоп", stop).build()
 }

 private fun startRecognition(loaded: Model) {
  if (!active) { loaded.close(); return }
  model = loaded
  try {
   val engine = Recognizer(loaded, 16000f)
   recognizer = engine
   engine.setMaxAlternatives(3)
   val files = if (GigaAmModels.supported() && GigaAmModels.enabled(this)) GigaAmModels.files(this) else null
   if (files == null) {
    speech = SpeechService(engine, 16000f)
    recognitionModelStatus = "Vosk"
   } else {
    val session = sessionGeneration
    val refine = GigaAmSpeech(files)
    enhancedCapture = VoskPcmCapture(engine) { captureCommandPcm }
    giga = refine
    recognitionModelStatus = "Vosk, пока загружается GigaAM v4"
    refine.prepare { ready ->
     if (active && sessionGeneration == session && giga === refine) {
      recognitionModelStatus = if (ready) "GigaAM v4" else "Vosk: не удалось запустить GigaAM"
      observer?.invoke()
     }
    }
   }
   restartRecognition()
   armStandby()
   update("Слушаю. Чтобы перебить ответ, скажи «Стой». Например: «Стой, давай до двух тысяч и только бескаркасные».")
  } catch (error: Exception) {
   finish("Микрофон недоступен: ${error.message}")
  }
 }

 private var recognitionGeneration = 0

 // SpeechService posts results to the main looper. Give each capture mode a new listener
 // so that a result queued by the previous mode cannot become a command after playback.
 private fun restartRecognition(wakeForUtterance: String? = null) {
  val capture = speech
  val enhanced = enhancedCapture
  if (capture == null && enhanced == null) return
  val session = sessionGeneration
  val captureGeneration = ++recognitionGeneration
  capture?.cancel()
  enhanced?.cancel()
  recognizer?.reset()
  val listener = listenerFor(session,captureGeneration,wakeForUtterance)
  if (enhanced == null) {
   check(capture?.startListening(listener) == true) { "Не удалось запустить захват звука" }
  } else enhanced.start(
   onResult = { hypothesis, pcm ->
    if (wakeForUtterance != null) listener.onResult(hypothesis)
    else if (active && session == sessionGeneration && captureGeneration == recognitionGeneration)
     refineRecognition(hypothesis, pcm, session, captureGeneration)
   },
   onPartial = listener::onPartialResult,
   onFailure = listener::onError
  )
 }

 // The recognizer gets an immutable generation-bound listener. An obsolete listener cannot
 // accept a command, even if Android posts a late result after TTS stop, timeout or restart.
 private fun listenerFor(session:Int,captureGeneration:Int,wakeForUtterance:String?):RecognitionListener {
  fun current(): Boolean = active && session == sessionGeneration && captureGeneration == recognitionGeneration
  val bridge = DialogueAsrBridge(::current,wakeForUtterance != null,
   { waitingForSpeech == wakeForUtterance || partialBarge },
   ::hearPartialControl,{ raw -> if (!partialBarge) handlePartial(raw) },
   { best -> hearFinalControl(best,true,PhoneAccessibilityService.instance?.screenStamp()) },::handleRecognition,
   interrupted = { partialBarge })
  return object : RecognitionListener {
   override fun onResult(hypothesis: String?) =
    bridge.final(hypothesis, if (wakeForUtterance != null) recognizedTexts(hypothesis).firstOrNull() else null)
   override fun onError(exception: Exception?) {
    if (current()) finish("Распознавание остановлено: ${exception?.message.orEmpty()}")
   }
   override fun onPartialResult(hypothesis: String?) {
    if (!current()) return
    val part = runCatching { JSONObject(hypothesis ?: "{}").optString("partial") }.getOrDefault("")
    bridge.partial(hypothesis,part)
   }
   override fun onFinalResult(hypothesis: String?) {}
   override fun onTimeout() {
    if (current()) finish("Распознавание остановлено")
   }
  }
 }

 private fun initializeTts() {
  val generation = ++voiceGeneration
  val chosenEngine = voiceSettings.getString(RussianVoice.ENGINE, null)
  val chosenVoice = voiceSettings.getString(RussianVoice.NAME, null)
  ttsReady = false
  voiceError = ""
  tts?.stop()
  tts?.shutdown()
  if (waitingForSpeech != null) {
   waitingForSpeech = null
   discardOverlap()
   resumeAfterQuietGap()
  }
  val onInit = TextToSpeech.OnInitListener { status ->
   main.post {
    if (!active || generation != voiceGeneration) return@post
    val engine = tts ?: return@post
    ttsReady = status == TextToSpeech.SUCCESS && RussianVoice.select(engine, chosenVoice) != null
    if (!ttsReady) {
     voiceError = if (chosenVoice == null) "Нет доступного русского голоса."
      else "Выбранный голос «$chosenVoice» недоступен. Проверь движок и подключение."
     update("$lastStatus\n$voiceError")
     return@post
    }
    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
     override fun onStart(id: String) {}
     override fun onDone(id: String) { main.post { resumeAfterSpeech(id) } }
     @Deprecated("Legacy TTS error callback")
     override fun onError(id: String) { main.post { voiceFailed(id) } }
     override fun onStop(id: String, interrupted: Boolean) {
      main.post {
       // A flushed or interrupted readback is not a successful consent challenge.
       if (active && id == waitingForSpeech && overlapConfirmation != null) voiceFailed(id)
       else resumeAfterSpeech(id)
      }
     }
    })
   }
  }
  tts = if (chosenEngine == null) TextToSpeech(this, onInit) else TextToSpeech(this, onInit, chosenEngine)
 }

 private fun recognizedTexts(hypothesis: String?): List<String> = runCatching {
   val result = JSONObject(hypothesis ?: "{}")
   val candidates = result.optJSONArray("alternatives")
   (listOf(result.optString("text")) + (0 until (candidates?.length() ?: 0).coerceAtMost(3)).mapNotNull { index ->
    candidates?.optJSONObject(index)?.optString("text")
   }).map(String::trim).filter(String::isNotEmpty).distinct().take(3)
 }.getOrDefault(emptyList())

 private fun handleRecognition(hypothesis: String?) = refineRecognition(hypothesis, null, sessionGeneration, recognitionGeneration)

 private fun controlWord(text: String): Boolean =
  DialogueStandby.isWakeWord(text) || DialogueControls.isStop(text)

 private fun refineRecognition(hypothesis: String?, pcm: ShortArray?, session: Int, captureGeneration: Int) {
  if (!active) return
  val vosk = recognizedTexts(hypothesis)
  val first = vosk.firstOrNull()
  // Ignore normal background speech while busy. Only an explicit local interrupt can supersede work.
  if (busy) {
   if (waitingForSpeech == null && (first != null || partialBarge)) {
    if (DialogueControls.isStop(first.orEmpty())) finish("Диалог завершён")
    else hearFinalControl(first.orEmpty(),false,PhoneAccessibilityService.instance?.screenStamp())
   }
   return
  }
  if (refinementInFlight) {
   // Native decoding may be superseded, but never execute two recognition alternatives.
   if (first != null) {
    if (DialogueControls.isStop(first)) finish("Диалог завершён")
    else hearFinalControl(first,false,PhoneAccessibilityService.instance?.screenStamp())
   }
   return
  }
  // Bind context before the optional, asynchronous native speech decode.
  val commandScreen = if (first != null && standby.phase != DialogueStandby.Phase.STANDBY && !controlWord(first))
   PhoneAccessibilityService.instance?.screenStamp() else null
  val engine = giga
  if (pcm == null || engine?.ready != true || first == null ||
   standby.phase == DialogueStandby.Phase.STANDBY || controlWord(first)) {
   handleRecognized(vosk, null, false, commandScreen)
   return
  }
  refinementInFlight = true
  suspendStandby()
  update("GigaAM v4 распознаёт команду…")
  fun done(text: String?) {
   if (!active || !refinementInFlight || session != sessionGeneration || captureGeneration != recognitionGeneration) return
   refinementInFlight = false
   armStandby()
   handleRecognized(vosk, text, true, commandScreen)
  }
  val timeout = Runnable {
   if (active && refinementInFlight && session == sessionGeneration && captureGeneration == recognitionGeneration) {
    // Don't queue a second utterance behind a slow native decode.
    engine.close()
    if (giga === engine) giga = null
    done(null)
   }
  }
  main.postDelayed(timeout, 4_000)
  engine.decode(pcm) { text ->
   main.removeCallbacks(timeout)
   done(text)
  }
 }

 private fun handleRecognized(vosk: List<String>, gigaText: String?, triedGiga: Boolean,
  commandScreen: LocalScreenStamp?, wakeOptions: List<String> = emptyList(), prepared: DialogueTurnMachine.Turn? = null) {
  if (!active || busy) return
  val commandWindow = commandScreen?.window
  val first = vosk.firstOrNull()
  val raw = gigaText ?: first
  val inStandby = standby.phase == DialogueStandby.Phase.STANDBY
  val wake = raw?.let(DialogueStandby::wakeCommand)
  if (inStandby) {
   // Unrelated standby speech never reaches history or a network request.
   if (wake == null || !standby.wake(raw.orEmpty(), SystemClock.uptimeMillis())) return
   captureCommandPcm = true
   scheduleStandby()
   update(listeningStatus(statusBeforeStandby, "Слушаю"))
   statusBeforeStandby = ""
   if (wake.isEmpty()) return
   // Only the explicit command suffix and the window observed at wake time are used.
   val launchOptions = vosk.drop(1).mapNotNull(DialogueStandby::wakeCommand)
    .filter { it.isNotBlank() && ScreenCommand.launchTarget(it) != null }
   handleRecognized(listOf(wake), null, false, PhoneAccessibilityService.instance?.screenStamp(), launchOptions)
   return
  }
  val text = wake?.takeIf(String::isNotEmpty) ?: raw
  val recognized = (listOfNotNull(text) + vosk.map { DialogueStandby.wakeCommand(it)?.takeIf(String::isNotEmpty) ?: it }).distinct().take(3)
  if (text == null) {
   standby.partial(false, SystemClock.uptimeMillis())
   scheduleStandby()
   return
  }
  if (DialogueStandby.isWakeWord(text)) {
   if (triedGiga) resumeListening() else armStandby()
   return
  }
  lastVosk = first.orEmpty().take(500)
  lastGiga = gigaText.orEmpty().take(500)
  lastRecognized = text
  CommandLog.begin(gigaText!=null,recognized.size)
  lastPlanningStatus = "Обработка на телефоне. DeepSeek ещё не вызван."
  if (triedGiga) recognitionModelStatus = if (gigaText == null) "Vosk: GigaAM не ответила" else "GigaAM v4"
  if (DialogueControls.isStop(text)) {
   finish("Диалог завершён")
   return
  }
  if (prepared == null) {
   val confirmation = overlapConfirmation
   if (confirmation != null) {
    overlapConfirmation = null
    if (DialogueAudioGate.confirm(text) && turns.isCurrent(confirmation)) {
     launchCorrection(confirmation,commandScreen)
    } else {
     turns.clear(); turn = null
     update("Изменение не подтверждено. Назови задачу заново."); resumeListening()
    }
    return
   }
   if (DialogueStandby.editConfirmation(text)) {
    update("Нет ожидающего изменения. Ничего не выполняю.")
    resumeListening()
    return
   }
   // While already listening, existing address/house follow-ups and wake+new commands keep their handlers.
   val freshRequest = (turns.current() == null || sentDeviceAction) && Regex(
    """^давай[ ,]+(?:найди|поищи|покажи|сравни|открой|прочитай|расскажи|объясни|посмотри)\s+""", RegexOption.IGNORE_CASE
   ).containsMatchIn(text)
   if (!freshRequest && !VoiceFollowUp.isCorrectionIntent(text) && turns.classify(text) != DialogueTurnMachine.Input.Other &&
    hearFinalControl(text,false,commandScreen)) return
   turn = turns.begin(text)
   changedTurn = false
  } else {
   if (!turns.isCurrent(prepared)) return
   turn = prepared
   changedTurn = true
  }
  sentDeviceAction = false
  pending = null
  pendingPlan = null
  busy = true
  suspendStandby()
  val askedMaps = mapChoice.also { mapChoice = null }
  val askedApps = appChoice.also { appChoice = null }
  if (spokenKey(text).removePrefix("пожалуйста ").startsWith("запомни это приложение")) {
   vpn.cancel()
   tripCity.clear()
   screenButtons.clear()
   deferredDraft.clear()
   recentAddress = null
   val name = VoiceFollowUp.appAlias(text)
   val reply = if (name == null) "Скажи «Запомни это приложение как мой блокнот»."
    else PhoneActions(this).rememberVisible(name, commandWindow)
   lastPlanningStatus = "Название проверено на телефоне."
   speak(reply, localOnly = true)
   return
  }
  CarMode.mediaKey(text)?.let { speak(CarMode.media(this,it),localOnly=true);return }
  if(CarMode.active(this) && ScreenCommand.key(text) in setOf("прочитай сообщения","прочитай входящие сообщения")){
   val messages=CarNotifications.take();speak(if(messages.isEmpty())"Нет новых доступных сообщений." else messages.joinToString(". "),localOnly=true);return
  }
  if(DialogueStandby.requestsVision(text)){
   val service=PhoneAccessibilityService.instance
   if(service==null)speak("Управление экраном недоступно.",localOnly=true)
   else runDeviceCommand("Получаю локальный снимок…",localOnly=true){current,done->VisionCapture.request(service,commandScreen,current,done)}
   return
  }
  GestureCommand.parse(text)?.let { gesture ->
   val service=PhoneAccessibilityService.instance
   if(service==null)speak("Управление экраном недоступно.",localOnly=true)
   else runDeviceCommand("Проверяю жест…"){current,done->LocalGestures.run(service,gesture,commandWindow,current,done)}
   return
  }
  val actions = PhoneActions(this)
  val lastAddress = recentAddress.also { recentAddress = null }
  val interrupted = deferredDraft.take()
  val offeredButtons = screenButtons.take()
  if (ElementSearch.requested(text)) {
   vpn.cancel()
   tripCity.clear()
   lastPlanningStatus = "Ищу кнопку на телефоне. DeepSeek не вызывался."
   val service = PhoneAccessibilityService.instance
   val query = ElementSearch.query(text)
   if (query == null) {
    speak("Назови одну кнопку, например «Найди кнопку Мои документы».", localOnly = true)
   } else if (service == null || commandScreen == null) {
    speak("Нет доступа к окну. Проверь службу управления экраном.", localOnly = true)
   } else runDeviceCommand("Ищу «$query»…", timeoutMs = 30_000L, localOnly = true) { current, done ->
    LocalScreenReader.find(service, commandScreen, query, current, ::update, done)
   }
   return
  }
  val direct = NavigationGoal.voice(text)
  if (direct != null || ScreenCommand.key(text).startsWith("подсвети ")) {
   vpn.cancel()
   tripCity.clear()
   lastPlanningStatus = "Локальная навигация. DeepSeek не вызывался."
   val service = PhoneAccessibilityService.instance
   if (direct == null) {
    speak("Можно подсветить поиск, фильтры, сортировку, меню, каталог или настройки.", localOnly = true)
   } else if (service == null || commandScreen == null) {
    speak("Нет доступа к текущему окну. Проверь службу управления экраном.", localOnly = true)
   } else runDeviceCommand("Проверяю кнопку «${direct.label}»…", localOnly = true) { current, done ->
    LocalScreenReader.byName(service, commandScreen, direct, current, done)
   }
   return
  }
  val screenOrdinal = ScreenReadRequest.screenOrdinal(text)
  if (offeredButtons != null && screenOrdinal != null) {
   vpn.cancel()
   val service = PhoneAccessibilityService.instance
   if (service == null) speak("Экран недоступен. Спроси о кнопках ещё раз.")
   else runDeviceCommand("Проверяю выбранную кнопку…") { current, done ->
    LocalScreenReader.choose(service, offeredButtons, commandScreen, screenOrdinal, current, done)
   }
   return
  }
  if (ScreenReadRequest.isExplicitOrdinalClick(text)) {
   vpn.cancel()
   speak("Сначала спроси, какие кнопки есть на этом экране.")
   return
  }
  fun actualWindow() = PhoneAccessibilityService.instance?.foregroundWindow()
  fun live(scope: VoiceTurnScope) = scope.allows(commandWindow, actualWindow(), SystemClock.uptimeMillis())
  fun openChoiceScope() = VoiceTurnScope(actualWindow(), SystemClock.uptimeMillis() + VoiceTurnScope.TTL)
  val lastTripQuestion = tripCity.take()
  val namedCity = if (lastTripQuestion != null && live(lastTripQuestion)) TripAppIdentity.cityAnswer(text) else null
  if (namedCity != null) {
   val next = actions.tripHotelPlan("Найди отель в $namedCity на Trip.com")
   if (next != null) {
    vpn.cancel()
    propose(text, next)
    return
   }
  }
  if (VoiceFollowUp.continuation(text)) {
   vpn.cancel()
   val plan = interrupted?.remaining
   val service = PhoneAccessibilityService.instance
   if (interrupted == null || plan == null || service == null || !live(interrupted.scope) ||
    !service.hasDraftAnchor(interrupted.scope.window, plan.target)) {
    respond(text, "Нет доступного незавершённого ввода на этом экране. Повтори команду.")
   } else {
    pendingText = text
    executePlan(actions, plan, continueDraft = true)
   }
   return
  }
  if (VoiceFollowUp.isCorrectionIntent(text)) {
   vpn.cancel()
   if (lastAddress == null || !live(lastAddress.scope)) {
    respond(text, "Нет открытого недавнего маршрута для поправки. Назови приложение и адрес целиком.")
    return
   }
   val previous = lastAddress.plan
   val corrected = when (val correction = VoiceFollowUp.addressChange(text)) {
    is VoiceFollowUp.AddressChange.House -> VoiceFollowUp.editHouse(previous.value, correction.value)?.let { previous.copy(value = it) }
    VoiceFollowUp.AddressChange.ToYandexGo -> if (previous.action == "route" && previous.target.isBlank())
     actions.explicitYandexGo()?.let { VoicePlan("taxi", it, "", previous.value, "") }
    else null
    null -> null
   }
   if (corrected == null) {
    respond(text, "Не получилось однозначно перенести поправку. Назови приложение и адрес целиком.")
   } else {
    // This path only prepares a map route or fills the destination; it never places an order.
    propose(text, corrected, trustedAddress = true)
   }
   return
  }
  val remember = VoiceFollowUp.rememberOption(text)
  if (remember != null && askedApps?.launchName == null) {
   vpn.cancel()
   speak("Нет актуального списка приложений. Повтори команду открытия.", localOnly = true)
   return
  }
  val option = remember ?: VoiceFollowUp.ordinal(text)
  val pendingChoice = if (remember != null) askedApps else askedMaps ?: askedApps
  if (pendingChoice != null && (option != null || pendingChoice.apps.any { spokenKey(it.label) == spokenKey(text) })) {
   vpn.cancel()
   val named = pendingChoice.apps.singleOrNull { spokenKey(it.label) == spokenKey(text) }
   val selected = if (option == null) named else pendingChoice.apps.getOrNull(option)
   if (live(pendingChoice.scope) && selected != null && actions.stillInstalled(selected)) {
    if (remember != null) {
     val name = checkNotNull(pendingChoice.launchName)
     val reason = actions.rememberApp(name, selected) { live(pendingChoice.scope) }
     if (reason != null) {
      speak(reason, localOnly = true)
      return
     }
     lastPlanningStatus = "Запомнил «$name» для «${selected.label}»."
    }
    if (!live(pendingChoice.scope)) {
     speak("Экран изменился, ничего не открываю.", localOnly = true)
     return
    }
    val plan = pendingChoice.query?.let { actions.mapSearchPlan(selected, it) }
     ?: VoicePlan("open_app", selected, "", "", "")
    propose(text, plan)
   } else respond(text, "Этот список уже недоступен. Повтори исходную команду, чтобы я предложил варианты заново.")
   return
  }
  val vpnRequest = vpn.voiceFollowUp(text, commandWindow, actualWindow())
  if (vpnRequest != null) {
   runDeviceCommand("Проверяю VPN…") { current, done ->
    vpn.run(vpnRequest, current, done)
   }
   return
  }
  if (option != null && !DropdownCommand.isFirstUtterance(text)) {
   vpn.cancel()
   respond(text, "Сейчас нет актуального списка вариантов. Повтори исходную команду.")
   return
  }
  val settingsRequest = SystemSettingsCommand.parse(text)
  if (settingsRequest != null) {
   vpn.cancel()
   appChoice = null
   mapChoice = null
   runDeviceCommand("Открываю настройки телефона…") { current, done ->
    SystemSettingsAccess.open(this, settingsRequest, current, done)
   }
   return
  }
  val closeRequest = AppCloseCommand.parse(text)
  if (closeRequest != null) {
   vpn.cancel()
   appChoice = null
   mapChoice = null
   runDeviceCommand("Проверяю активное приложение…") { current, done ->
    AppClose.execute(this, closeRequest, isCurrent = current, callback = done)
   }
   return
  }
  vpn.cancel()
  val readMode = ScreenReadRequest.classifyFallback(text)
  if (ScreenReadRequest.allowsRemoteClassification(text)) {
   if (readMode != null && ScreenReadRequest.matches(text)) readScreenLocal(commandScreen, readMode)
   else classifyScreenRead(text, commandScreen, readMode)
   return
  }
  actions.travelPlan(text)?.let { plan ->
   if(plan.action=="reply") speak(plan.reply,localOnly=true)
   else propose(text,plan,trustedAddress=plan.action=="taxi")
   return
  }
  val mapQuery = ScreenCommand.mapQuery(text)
  if (mapQuery != null) {
   val named = ScreenCommand.namedMap(text)
   val maps = actions.mapApps().filter { named == null || it.component.packageName == named }
   when (maps.size) {
    0 -> speak("Указанное приложение карт не установлено.")
    1 -> propose(text, actions.mapSearchPlan(maps.single(), mapQuery))
    else -> {
     mapChoice = SpokenChoice(mapQuery, maps, openChoiceScope())
     val options = maps.mapIndexed { index, app -> "${index + 1}: ${app.label}" }.joinToString(", ")
     speak("Где искать «$mapQuery»? $options.")
    }
   }
   return
  }
  val previousQuestion = history.lastOrNull()?.takeIf { it.role == "assistant" }?.content
  val previousRequest = history.getOrNull(history.lastIndex - 1)?.takeIf { it.role == "user" }?.content
  val resolved = if (previousQuestion != null && previousRequest != null)
   ScreenCommand.clarifyChoice(text, previousRequest, previousQuestion) else null
  actions.tripHotelPlan(text)?.let { local ->
   if (local.action == "reply" && TripAppIdentity.destination(text) == null)
    tripCity.offer(openChoiceScope())
   propose(text, local)
   return
  }
  val teach = Regex("""^Запомни сценарий\s+(.+?)\s*:\s*(.+)$""", RegexOption.IGNORE_CASE).matchEntire(resolved ?: text)
  if(teach!=null) {
   val name=teach.groupValues[1].trim();val recipe=teach.groupValues[2].trim()
   if(name.length in 1..100 && WorkflowParser.parse(recipe)!=null) {
    AssistantMemory(this).save(MemoryKind.WORKFLOWS,name,recipe)
    speak("Сценарий «$name» сохранён на телефоне. Скажи «Выполни сценарий $name».",localOnly=true)
   } else speak("Не сохранил: нужен явно названный безопасный сценарий.",localOnly=true)
   return
  }
  actions.localWorkflow(resolved ?: text)?.let { workflow ->
   if (changedTurn && !DialogueAmendedPlan.allowedWorkflow(text,workflow)) {
    speak("Не запускаю такой сценарий по поправке. Скажи команду отдельно.",localOnly=true)
    return
   }
   lastPlanningStatus = "Локальный проверяемый план. DeepSeek не вызывался."
   runDeviceCommand("Выполняю локальный сценарий…", timeoutMs = 60_000L) { current, done ->
    actions.executeWorkflow(workflow, current, { progress -> if (current()) update(progress) }, done)
   }
   return
  }
  val requiredSteps = CommandExpectations.required(resolved ?: text)
  val special = if (requiredSteps == null) actions.specialAppLaunch(resolved ?: text,
   if (resolved == null) recognized.drop(1) else emptyList()) else PhoneActions.SpecialAppLaunch.Unhandled
  when (val app = special) {
   PhoneActions.SpecialAppLaunch.Unhandled -> Unit
   is PhoneActions.SpecialAppLaunch.Open -> { propose(text, app.plan); return }
   is PhoneActions.SpecialAppLaunch.Message -> { respond(text, app.text); return }
  }
  if (requiredSteps == null) {
   val lookup = actions.lookupLaunch(resolved ?: text, if (resolved == null) recognized.drop(1) + wakeOptions else emptyList())
   if (lookup != null) {
    lastPlanningStatus = "Ищу приложение на телефоне. DeepSeek не вызывался."
    val options = lookup.matches.take(3)
    when {
     lookup.automatic -> propose(text, VoicePlan("open_app", options.single(), "", "", ""))
     options.isEmpty() -> speak(lookup.message, localOnly = true)
     else -> {
      val scope = openChoiceScope()
      if (scope.window == null) {
       speak("Для выбора голосом включи управление экраном или введи команду в помощнике.", localOnly = true)
       return
      }
      appChoice = SpokenChoice(null, options, scope, lookup.name)
      val labels = options.mapIndexed { index, app ->
       val source = when {
        options.count { spokenKey(it.label) == spokenKey(app.label) } == 1 -> ""
        app.component.packageName.startsWith("com.samsung.") -> " Samsung"
        app.component.packageName.startsWith("com.google.") -> " Google"
        else -> " " + app.component.packageName
       }
       "${index + 1}. ${app.label}$source"
      }.joinToString(", ")
      speak("Я услышал «${lookup.name}». $labels. Скажи номер. Чтобы сохранить выбор, добавь «и запомни».", localOnly = true)
     }
    }
    return
   }
  }
  if (DropdownCommand.isFirstUtterance(text)) {
   val service = PhoneAccessibilityService.instance
   val application = commandWindow?.packageName
   if (service == null || application == null || application == packageName || service.foregroundWindow() != commandWindow) {
    speak("Открой выпадающий список в нужном приложении и скажи «Выбери первый вариант».")
   } else runDeviceCommand("Смотрю выпадающий список…") { current, done ->
    service.clickAfterLaunch(application, "первый вариант", done, isCurrent = current, requiredWindow = commandWindow)
   }
   return
  }
  if ((resolved ?: text).length > 500) {
   lastPlanningStatus = "Не отправлено: больше 500 символов."
   speak("Сократи команду. Ничего не выполнял.")
   return
  }
  lastPlanningStatus = "Подготовил текст для отправки."
  update("DeepSeek разбирает команду…")
  val prefs = getSharedPreferences("ai_proxy", MODE_PRIVATE)
  val url = prefs.getString("url", "").orEmpty()
  val token = prefs.getString("token", "").orEmpty()
  val context = history.toList()
  val request = DialogueRequest()
  val requestTurn = turn
  activeRequest = request
  main.postDelayed(requestDeadline, 30_000)
  thread(name = "dialogue-request") {
   val result = runCatching {
    val catalog = actions.voiceCatalog(commandWindow, resolved ?: text, if (resolved == null) recognized.drop(1) else emptyList())
    val plan = DeepSeekClient.plan(url, token, resolved ?: text, context, catalog, request,
     alternatives = if (resolved == null) recognized.drop(1) else emptyList(), afterSending = {
      main.post {
       if (active && activeRequest === request) {
        lastPlanningStatus = "Текст передан Worker DeepSeek."
        update(lastStatus)
       }
      }
     })
    actions.bindVoiceToScreen(text, actions.validateSpecialAppTarget(resolved ?: text, plan), commandWindow)
   }
   main.post {
    if (!active || activeRequest !== request) return@post
    activeRequest = null
    main.removeCallbacks(requestDeadline)
    if (requestTurn != null && !turns.isCurrent(requestTurn)) {
     speak("Задача уже изменилась или истекла. Старый план не выполняю.",localOnly=true)
     return@post
    }
    result.fold({ propose(text, it, fromModel = true) }, {
     speak("План DeepSeek не получен или отклонён. ${PlanDiagnostics.failure(it)}")
    })
   }
  }
 }

 /** Send only this spoken request, never app names, history, OCR or screen contents. */
 private fun classifyScreenRead(text: String, source: LocalScreenStamp?, fallback: ScreenReadMode?) {
  fun apply(mode: ScreenReadMode?) {
   if (mode == null) speak("Уточни, что прочитать: например, «Прочитай экран» или «Какие кнопки на экране?»")
   else readScreenLocal(source, mode)
  }
  val prefs = getSharedPreferences("ai_proxy", MODE_PRIVATE)
  val url = prefs.getString("url", "").orEmpty()
  val token = prefs.getString("token", "").orEmpty()
  if (url.isBlank() || token.isBlank()) { apply(fallback); return }
  val request = DialogueRequest()
  activeRequest = request
  update("Уточняю команду чтения экрана…")
  val limit = Runnable {
   if (active && activeRequest === request) {
    cancelRequest()
    apply(fallback)
   }
  }
  main.postDelayed(limit, 4_500L)
  thread(name = "screen-intent") {
   val classified = runCatching {
    DeepSeekClient.plan(url, token, text, emptyList(), VoiceCatalog(emptyList(), null), request, afterSending = {
     main.post {
      if (active && activeRequest === request) {
       lastPlanningStatus = "Фраза передана Worker; данные экрана остаются на телефоне."
       update(lastStatus)
      }
     }
    })
     .takeIf { it.action == "read_screen" }?.target?.let(ScreenReadMode::fromWire)
   }.getOrNull()
   main.post {
    if (!active || activeRequest !== request) return@post
    activeRequest = null
    main.removeCallbacks(limit)
    apply(ScreenReadRequest.restrictMode(text, classified, fallback))
   }
  }
 }

 private fun readScreenLocal(source: LocalScreenStamp?, mode: ScreenReadMode) {
  val service = PhoneAccessibilityService.instance
  if (service == null) { speak("Включи доступ к управлению экраном."); return }
  val generation = ++actionGeneration
  val current = { active && generation == actionGeneration }
  val timer = Runnable {
   if (current()) {
    actionGeneration++
    speak("Чтение экрана не завершилось вовремя.")
   }
  }
  update("Считываю активный экран…")
  main.postDelayed(timer, 10_000L)
  try {
   LocalScreenReader.read(service, source, mode, current) { result, offer ->
    if (current()) {
     main.removeCallbacks(timer)
     actionGeneration++
     if (offer != null) screenButtons.offer(offer)
     // Do not call respond(): screen text must never enter remote conversation history.
     speak(result, localOnly = true)
    }
   }
  } catch (_: Exception) {
   main.removeCallbacks(timer)
   actionGeneration++
   speak("Android не предоставил данные текущего окна.")
  }
 }

 private fun runDeviceCommand(progress: String, timeoutMs: Long = 20_000L, localOnly: Boolean = false,
  action: (isCurrent: () -> Boolean, done: (String) -> Unit) -> Unit) {
  val generation = ++actionGeneration
  val current = { active && generation == actionGeneration }
  val timer = Runnable {
   if (current()) {
    actionGeneration++
    vpn.cancel()
    PhoneAccessibilityService.instance?.cancelClick()
    speak("Не удалось подтвердить результат вовремя.", localOnly)
   }
  }
  update(progress)
  main.postDelayed(timer, timeoutMs)
  fun complete(message: String) {
   if (!current()) return
   main.removeCallbacks(timer)
   actionGeneration++
   // Device status and installed VPN choices stay out of DeepSeek's dialogue history.
   speak(message, localOnly)
  }
  if (!reserveDeviceDispatch()) { main.removeCallbacks(timer); return }
  try { action(current, ::complete) }
  catch (_: Exception) { complete("Android не разрешил выполнить команду.") }
 }

 private fun propose(text: String, plan: VoicePlan, trustedAddress: Boolean = false, fromModel: Boolean = false) {
  val kind=plan.action.takeIf { it in setOf("taxi","open_app","route","sequence","reply","clarify") } ?: "other"
  CommandLog.add((if(fromModel)"DeepSeek" else "Локально")+" · "+kind)
  lastPlanningStatus = if (fromModel) "Worker DeepSeek: ответ получен.\n${PlanDiagnostics.describe(plan)}"
   else "Локальная обработка: DeepSeek не вызывался."
  if (changedTurn && !DialogueAmendedPlan.allowed(plan)) {
   speak("Для изменённой задачи такой шаг не выполняю. Назови безопасную команду.",localOnly=true)
   return
  }
  pendingText = text
  when (plan.action) {
   "vpn_enable", "vpn_disable", "vpn_legacy" -> {
    val command = VpnCommands.parse(text)
    if (command == null) { speak("Не удалось подтвердить команду VPN."); return }
    val source = when (plan.action) {
     "vpn_legacy" -> "Сервер не поддерживает VPN-команды. Выполняю явную команду на телефоне."
     else -> "DeepSeek: " + (if (command.enable) "включить VPN" else "выключить VPN") +
      (plan.app?.label?.let { " через $it" } ?: "") + "."
    }
    runDeviceCommand(source) { current, done -> vpn.run(command, current) { done("$source\n$it") } }
   }
   "reply" -> respond(text, plan.reply)
   "telegram_draft" -> {
    pending = plan.draft()
    respond(text, "Подготовил черновик для «${plan.target}». Проверь его в помощнике.")
   }
   else -> {
    if (PhoneAccessibilityService.instance != null) {
     executePlan(PhoneActions(this), plan, trustedAddress)
    } else {
     pendingPlan = plan
     update(if (fromModel) "Выполняю команду DeepSeek…" else "Готовлю запуск на телефоне…")
     if (pendingPlan != null) speak("Открой помощник через уведомление, чтобы продолжить.")
    }
   }
  }
 }

 internal fun takePlan(): VoicePlan? = pendingPlan.also { pendingPlan = null }
 internal fun takeAction(): AiAction? = pending.also { pending = null }

 internal fun executePlan(actions: PhoneActions, plan: VoicePlan, trustedAddress: Boolean = false, continueDraft: Boolean = false) {
  if (!active) return
  val generation = ++actionGeneration
  val text = pendingText
  if (!reserveDeviceDispatch()) return
  busy = true
  suspendStandby()
  val deadline = Runnable {
   if (active && generation == actionGeneration) {
    actionGeneration++
    PhoneAccessibilityService.instance?.cancelClick()
    respond(text, "Команда не завершилась вовремя.")
   }
  }
  fun complete(message: String) {
   if (!active || generation != actionGeneration) return
   actionGeneration++
   main.removeCallbacks(deadline)
   CommandLog.outcome(message)
   if (plan.action in setOf("route", "taxi") && (trustedAddress || VoiceFollowUp.addressInCommand(text, plan.value))) {
    val window = PhoneAccessibilityService.instance?.foregroundWindow()
    val expectedPackage = plan.app?.component?.packageName ?: "ru.yandex.taxi"
    if (window?.packageName == expectedPackage)
     recentAddress = SpokenAddress(plan, VoiceTurnScope(window, SystemClock.uptimeMillis() + VoiceTurnScope.TTL))
   }
   if (plan.action == "open_app") {
    val name = if (VoiceFollowUp.rememberOption(text) != null) "Выбор сохранён. " else ""
    speak(name + message, localOnly = true)
   } else respond(text, message)
  }
  main.postDelayed(deadline, if (plan.action == "sequence") 15_000L else 12_000L)
  try {
   if (plan.action == "shanghai_hotels") complete(actions.openShanghaiHotels())
   else actions.executeVoice(plan, { active && generation == actionGeneration },
    onDraftDeferred = if (continueDraft) null else { remaining, window ->
     if (active && generation == actionGeneration)
      deferredDraft.offer(DeferredDraft(remaining, VoiceTurnScope(window, SystemClock.uptimeMillis() + VoiceTurnScope.TTL)))
    }, onlyWriteDraft = continueDraft, callback = ::complete)
  }
  catch (error: Exception) { complete("Не удалось выполнить. ${error.message.orEmpty()}") }
 }

 internal fun actionResponse(message: String) {
  if (!active) return
  respond(pendingText, message)
 }

 private fun respond(text: String, reply: String) {
  history += DialogueTurn("user", text)
  history += DialogueTurn("assistant", reply.take(500))
  while (history.size > 8) history.removeAt(0)
  speak(reply)
 }

 private fun speak(message: String, localOnly: Boolean = false) {
  busy = true
  suspendStandby()
  pauseCapture()
  update(message)
  val engine = tts
  if (ttsReady && engine != null && (!localOnly || engine.voice?.isNetworkConnectionRequired == false)) {
   val spoken = DialogueAudioGate.spoken(RussianVoice.spokenText(message))
   if (spoken.isEmpty()) { resumeListening(); return }
   val id = (++utterance).toString()
   waitingForSpeech = id
   try {
    restartRecognition(wakeForUtterance = id)
   } catch (error: Exception) {
    finish("Микрофон недоступен: ${error.message}")
    return
   }
   if (runCatching { engine.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, id) }.getOrNull() == TextToSpeech.SUCCESS) {
    main.postDelayed({
     if (waitingForSpeech == id) { engine.stop(); voiceFailed(id) }
    }, 40000)
    return
   }
   voiceFailed(id)
   return
  }
  update("$message\n" + if (localOnly) "Для озвучки экрана выбери офлайн-голос." else
   voiceError.ifBlank { "Озвучка недоступна. Проверь русский голос в настройках." })
  if (overlapConfirmation != null) resumeAfterQuietGap() else resumeListening()
 }

 private fun discardOverlap() {
  if (overlapConfirmation != null) {
   overlapConfirmation = null; turn = null; turns.clear()
  }
 }

 private fun voiceFailed(id: String) {
  if (!active || id != waitingForSpeech) return
  val cancelledEdit = overlapConfirmation != null
  discardOverlap()
  waitingForSpeech = null
  tts?.stop()
  val voice = tts?.voice
  val details = if (voice?.isNetworkConnectionRequired == true) {
   "Сетевой голос «${voice.name}» не ответил. Проверь интернет или выбери офлайн-голос."
  } else "Не удалось озвучить ответ. Проверь русский голос в настройках."
  update(if (cancelledEdit) "$details Изменение не выполнено. Назови задачу заново." else "$lastStatus\n$details")
  resumeAfterQuietGap()
 }

 private fun resumeAfterSpeech(id: String) {
  if (active && id == waitingForSpeech) { waitingForSpeech = null; resumeAfterQuietGap() }
 }

 private fun resumeListening() {
  waitingForSpeech = null
  if (!active) return
  try {
   // Discard any audio/queued results from the TTS capture before accepting commands.
   restartRecognition()
  } catch (error: Exception) {
   finish("Микрофон недоступен: ${error.message}")
   return
  }
  busy = false
  if (speech != null || enhancedCapture != null) armStandby()
  if (!lastStatus.endsWith("\nСлушаю")) update("$lastStatus\nСлушаю")
 }

 internal fun notifyCarMessage(){
  main.post{
   if(active && !busy && CarMode.active(this) && standby.phase==DialogueStandby.Phase.STANDBY){
    val messages=CarNotifications.take()
    if(messages.isNotEmpty())speak(messages.joinToString(". "),localOnly=true)
   }
  }
 }
 internal fun pauseCurrent() {
  if (!active) return
  val wasSpeaking = waitingForSpeech != null
  partialBarge = false; main.removeCallbacks(partialTimeout)
  turns.clear(); turn = null
  abandonWork()
  update("Действие остановлено. Скажи новую команду.")
  if (wasSpeaking) resumeAfterQuietGap() else resumeListening()
 }
 internal fun stopFromOverlay() = finish("Диалог завершён")
 private fun update(message: String) {
  lastStatus = message
  PhoneAccessibilityService.instance?.updateAssistantOverlay(message,active)
  if (active) {
   val notificationText = when {
    standby.phase == DialogueStandby.Phase.STANDBY -> standbyStatus
    pending != null -> "Откройте помощник, чтобы продолжить"
    else -> "Диалог активен"
   }
   getSystemService(NotificationManager::class.java)?.notify(64, notification(notificationText))
  }
  observer?.invoke()
 }

 private fun finish(message: String) {
  releaseSession()
  update(message)
  stopSelf()
 }

 private fun releaseSession() {
  if (active) {
   PhoneAccessibilityService.instance?.cancelClick()
   vpn.cancel()
  }
  active = false
  turns.clear(); turn = null; partialBarge = false; overlapConfirmation = null; sentDeviceAction = false; changedTurn = false
  VisionCapture.clear()
  PhoneAccessibilityService.instance?.updateAssistantOverlay("",false)
  busy = false
  suspendStandby()
  statusBeforeStandby = ""
  pending = null
  pendingPlan = null
  waitingForSpeech = null
  appChoice = null
  mapChoice = null
  recentAddress = null
  deferredDraft.clear()
  tripCity.clear()
  screenButtons.clear()
  actionGeneration++
  recognitionGeneration++
  refinementInFlight = false
  sessionGeneration++
  cancelRequest()
  if (instance === this) instance = null
  voiceGeneration++
  voiceSettings.unregisterOnSharedPreferenceChangeListener(voiceSettingsListener)
  main.removeCallbacksAndMessages(null)
  speech?.let { it.cancel(); it.shutdown() }
  enhancedCapture?.shutdown()
  enhancedCapture = null
  giga?.close()
  giga = null
  recognizer?.close()
  model?.close()
  tts?.stop()
  tts?.shutdown()
  speech = null
  recognizer = null
  model = null
  tts = null
  ttsReady = false
  stopForeground(STOP_FOREGROUND_REMOVE)
 }

 override fun onDestroy() {
  releaseSession()
  observer?.invoke()
  super.onDestroy()
 }
}
