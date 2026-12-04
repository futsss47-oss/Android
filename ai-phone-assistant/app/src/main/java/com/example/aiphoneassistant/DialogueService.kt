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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import kotlin.concurrent.thread

class DialogueService : Service(), RecognitionListener {
 companion object {
  internal const val START = "com.example.aiphoneassistant.START_DIALOGUE"
  internal const val STOP = "com.example.aiphoneassistant.STOP_DIALOGUE"
  internal var instance: DialogueService? = null
   private set
  internal var observer: (() -> Unit)? = null
  internal var lastRecognized = ""
   private set
  internal var lastStatus = ""
   private set
 }

 private val main = Handler(Looper.getMainLooper())
 private val history = mutableListOf<DialogueTurn>()
 private var model: Model? = null
 private var recognizer: Recognizer? = null
 private var speech: SpeechService? = null
 private var tts: TextToSpeech? = null
 private var ttsReady = false
 private var voiceGeneration = 0
 private val voiceSettings by lazy { RussianVoice.settings(this) }
 private val voiceSettingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
  main.removeCallbacks(reloadVoice)
  main.post(reloadVoice)
 }
 private val reloadVoice = Runnable { if (active) initializeTts() }
 private var busy = false
 private var utterance = 0
 private var waitingForSpeech: String? = null
 private var pendingText = ""
 private var active = false
 internal var pending: AiAction? = null
  private set

 override fun onBind(intent: Intent?) = null

 override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
  if (intent?.action == STOP) {
   finish("Диалог завершён")
  } else if (intent?.action == START && !active) {
   lastRecognized = ""
   try {
    val manager = getSystemService(NotificationManager::class.java)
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
     ::startRecognition, { finish("Ошибка загрузки распознавания: ${it.message}") })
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
   speech = SpeechService(engine, 16000f).also { it.startListening(this) }
   update("Слушаю")
  } catch (error: Exception) {
   finish("Микрофон недоступен: ${error.message}")
  }
 }

 private fun initializeTts() {
  val generation = ++voiceGeneration
  val chosenEngine = voiceSettings.getString(RussianVoice.ENGINE, null)
  val chosenVoice = voiceSettings.getString(RussianVoice.NAME, null)
  ttsReady = false
  tts?.stop()
  tts?.shutdown()
  if (waitingForSpeech != null) resumeListening()
  val onInit = TextToSpeech.OnInitListener { status ->
   main.post {
    if (!active || generation != voiceGeneration) return@post
    val engine = tts ?: return@post
    ttsReady = status == TextToSpeech.SUCCESS && RussianVoice.select(engine, chosenVoice) != null
    if (!ttsReady) return@post
    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
     override fun onStart(id: String) {}
     override fun onDone(id: String) { main.post { resumeAfterSpeech(id) } }
     @Deprecated("Legacy TTS error callback")
     override fun onError(id: String) { main.post { voiceFailed(id) } }
     override fun onStop(id: String, interrupted: Boolean) { main.post { resumeAfterSpeech(id) } }
    })
   }
  }
  tts = if (chosenEngine == null) TextToSpeech(this, onInit) else TextToSpeech(this, onInit, chosenEngine)
 }

 override fun onResult(hypothesis: String?) {
  if (!active || busy) return
  val text = runCatching { JSONObject(hypothesis ?: "{}").optString("text").trim() }.getOrDefault("")
  if (text.isEmpty()) return
  lastRecognized = text.take(500)
  if (spokenKey(text) in setOf("закончи диалог", "закончи разговор", "закончить диалог",
    "заверши диалог", "останови диалог", "стоп")) {
   finish("Диалог завершён")
   return
  }
  pending = null
  busy = true
  speech?.setPause(true)
  update("Обрабатываю реплику…")
  val taxiAddress = ScreenCommand.taxiAddress(text)
  if (taxiAddress != null) {
   if (PhoneAccessibilityService.instance == null) {
    pending = AiAction("taxi_open_local", taxiAddress)
    update("Открываю приложение такси…")
    if (pending != null) speak("Открой помощник через уведомление, чтобы открыть приложение такси.")
    return
   }
   val message = runCatching { PhoneActions(this).openTaxi(taxiAddress) }
    .getOrElse { it.message ?: "Не удалось открыть приложение такси." }
   speak(message)
   return
  }
  if (handleScreenCommand(text)) return
  val launch = ScreenCommand.launchTarget(text)
  if (launch != null && PhoneActions(this).appMatches(launch).isNotEmpty()) {
   propose(text, AiAction("open_app", launch))
   return
  }
  val preferences = getSharedPreferences("ai_proxy", MODE_PRIVATE)
  val url = preferences.getString("url", "").orEmpty()
  val token = preferences.getString("token", "").orEmpty()
  val context = history.toList()
  thread {
   val result = runCatching { DeepSeekClient.dialogue(url, token, text.take(500), context) }
   main.post {
    if (!active) return@post
    result.fold({ propose(text, it) }, {
     speak("Ошибка DeepSeek. ${it.message.orEmpty()}")
    })
   }
  }
 }

 private fun handleScreenCommand(text: String): Boolean {
  return try {
   val navigation = ScreenCommand.parse(text, allowCurrent = true) ?: return false
   PhoneActions(this).navigateTo(navigation) { message ->
    main.post { if (active) speak(message) }
   }
   true
  } catch (error: Exception) {
   speak(error.message ?: "Не удалось перейти к элементу.")
   true
  }
 }

 private fun propose(text: String, proposal: AiAction) {
  pendingText = text
  when (proposal.action) {
   "reply", "unknown" -> respond(text, proposal.reply.ifBlank { "Уточни, пожалуйста, что нужно сделать." })
   "telegram_draft" -> {
    pending = proposal
    respond(text, "Черновик для «${proposal.argument}»: ${proposal.reply}. Проверь его в помощнике.")
   }
   else -> {
    pending = proposal
    update("Выполняю команду…")
    if (pending != null) speak("Открой помощник через уведомление, чтобы продолжить действие.")
   }
  }
 }

 internal fun takeAction(): AiAction? = pending.also { pending = null }

 internal fun localActionResponse(message: String) { if (active) speak(message) }

 internal fun actionResponse(message: String) {
  if (!active) return
  respond(pendingText, message)
 }

 private fun respond(text: String, reply: String) {
  history += DialogueTurn("user", text)
  history += DialogueTurn("assistant", reply)
  while (history.size > 8) history.removeAt(0)
  speak(reply)
 }

 private fun speak(message: String) {
  busy = true
  speech?.setPause(true)
  update(message)
  val engine = tts
  if (ttsReady && engine != null) {
   val spoken = RussianVoice.spokenText(message)
   if (spoken.isEmpty()) { resumeListening(); return }
   val id = (++utterance).toString()
   waitingForSpeech = id
   if (engine.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS) {
    main.postDelayed({
     if (waitingForSpeech == id) { engine.stop(); resumeAfterSpeech(id) }
    }, 40000)
    return
   }
  }
  update("$message\nОзвучка недоступна. Проверь русский голос в настройках.")
  resumeListening()
 }

 private fun voiceFailed(id: String) {
  if (!active || id != waitingForSpeech) return
  update("$lastStatus\nНе удалось озвучить ответ. Проверь русский голос в настройках.")
  resumeListening()
 }

 private fun resumeAfterSpeech(id: String) {
  if (active && id == waitingForSpeech) resumeListening()
 }

 private fun resumeListening() {
  waitingForSpeech = null
  busy = false
  speech?.reset()
  speech?.setPause(false)
 }

 override fun onPartialResult(hypothesis: String?) {}
 override fun onFinalResult(hypothesis: String?) {}
 override fun onError(exception: Exception?) {
  if (active) finish("Распознавание остановлено: ${exception?.message.orEmpty()}")
 }
 override fun onTimeout() {
  if (active) finish("Распознавание остановлено")
 }

 private fun update(message: String) {
  lastStatus = message
  if (active) {
   val notificationText = if (pending != null) "Откройте помощник, чтобы продолжить" else "Диалог активен"
   getSystemService(NotificationManager::class.java).notify(64, notification(notificationText))
  }
  observer?.invoke()
 }

 private fun finish(message: String) {
  active = false
  if (instance === this) instance = null
  update(message)
  stopSelf()
 }

 override fun onDestroy() {
  active = false
  PhoneAccessibilityService.instance?.cancelClick()
  if (instance === this) instance = null
  voiceGeneration++
  voiceSettings.unregisterOnSharedPreferenceChangeListener(voiceSettingsListener)
  main.removeCallbacksAndMessages(null)
  speech?.let { it.cancel(); it.shutdown() }
  recognizer?.close()
  model?.close()
  tts?.stop()
  tts?.shutdown()
  stopForeground(STOP_FOREGROUND_REMOVE)
  observer?.invoke()
  super.onDestroy()
 }
}
