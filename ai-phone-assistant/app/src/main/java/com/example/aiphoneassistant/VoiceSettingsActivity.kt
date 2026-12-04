package com.example.aiphoneassistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

class VoiceSettingsActivity : Activity() {
 private val main = Handler(Looper.getMainLooper())
 private val prefs by lazy { RussianVoice.settings(this) }
 private data class EngineOption(val name: String?, val label: String)

 private var engine: TextToSpeech? = null
 private var loadingGeneration = 0
 private var engineChoices = listOf(EngineOption(null, "Системный движок"))
 private var voices = emptyList<Voice>()
 private var requestedEngine: String? = null
 private var engineListReady = false
 private var returnFromVoiceInstall = false
 private lateinit var enginePicker: Spinner
 private lateinit var voicePicker: Spinner
 private lateinit var status: TextView
 private lateinit var preview: Button
 private lateinit var save: Button

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val content = LinearLayout(this).apply {
   orientation = LinearLayout.VERTICAL
   setPadding(dp(24), dp(28), dp(24), dp(24))
  }
  fun label(value: String, size: Float, top: Int = 0) = TextView(this).apply {
   text = value
   textSize = size
   setPadding(0, dp(top), 0, dp(8))
   content.addView(this)
  }
  fun button(value: String, onClick: () -> Unit) = Button(this).apply {
   text = value
   isAllCaps = false
   setOnClickListener { onClick() }
   content.addView(this)
  }
  label("Русский голос", 28f)
  label("Голос для ответов помощника. Распознавание твоей речи не меняется.", 16f)
  label("Установленные движки, например RHVoice или sherpa-onnx, появятся в списке ниже.", 14f)
  label("Движок синтеза", 17f, 12)
  enginePicker = Spinner(this).also { content.addView(it) }
  label("Голос", 17f, 12)
  voicePicker = Spinner(this).also { content.addView(it) }
  status = label("Ищу установленные голоса…", 15f, 12)
  preview = button("Послушать пример") { previewVoice() }.also { it.isEnabled = false }
  save = button("Сохранить голос") { saveVoice() }.also { it.isEnabled = false }
  button("Скачать голос в выбранном движке") { installVoice() }
  button("Назад") { finish() }
  setContentView(ScrollView(this).apply { addView(content) })
  voicePicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
   override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
    updateSelection()
   }
   override fun onNothingSelected(parent: AdapterView<*>?) = Unit
  }
  enginePicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
   override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
    val item = engineChoices.getOrNull(position) ?: return
    if (engineListReady && item.name != requestedEngine) loadEngine(item.name)
   }
   override fun onNothingSelected(parent: AdapterView<*>?) = Unit
  }
  loadEngine(prefs.getString(RussianVoice.ENGINE, null))
 }

 override fun onResume() {
  super.onResume()
  if (returnFromVoiceInstall) {
   returnFromVoiceInstall = false
   loadEngine(requestedEngine)
  }
 }

 override fun onStop() {
  engine?.stop()
  super.onStop()
 }

 private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

 private fun setChoices(spinner: Spinner, labels: List<String>) {
  spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
   setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
  }
 }

 private fun loadEngine(packageName: String?) {
  requestedEngine = packageName
  val generation = ++loadingGeneration
  engine?.shutdown()
  engine = null
  voices = emptyList()
  setChoices(voicePicker, listOf("Загрузка…"))
  status.text = "Ищу установленные голоса…"
  preview.isEnabled = false
  save.isEnabled = false
  val onInit = TextToSpeech.OnInitListener { result ->
   main.post {
    if (generation == loadingGeneration && !isDestroyed) finishLoading(result)
   }
  }
  engine = if (packageName == null) TextToSpeech(this, onInit) else TextToSpeech(this, onInit, packageName)
 }

 private fun finishLoading(result: Int) {
  val tts = engine ?: return
  if (!engineListReady) {
   engineListReady = true
   engineChoices = listOf(EngineOption(null, "Системный движок")) +
    tts.engines.orEmpty().map { EngineOption(it.name, it.label) }.sortedBy { it.label }
   setChoices(enginePicker, engineChoices.map { it.label })
   val engineIndex = engineChoices.indexOfFirst { it.name == requestedEngine }
   if (engineIndex < 0) { enginePicker.setSelection(0); loadEngine(null); return }
   enginePicker.setSelection(engineIndex)
  }
  voices = if (result == TextToSpeech.SUCCESS) RussianVoice.installedRussianVoices(tts) else emptyList()
  if (voices.isEmpty()) {
   setChoices(voicePicker, listOf("Нет установленного русского голоса"))
   status.text = "Выбери другой движок или скачай в нём русский голос. Пока ответы будут показаны текстом."
   return
  }
  setChoices(voicePicker, voices.map { voice ->
   "${voice.name} · ${if (voice.isNetworkConnectionRequired) "через интернет" else "офлайн"}"
  })
  val savedVoice = prefs.getString(RussianVoice.NAME, null)
   .takeIf { prefs.getString(RussianVoice.ENGINE, null) == requestedEngine }
  val voiceIndex = voices.indexOfFirst { it.name == savedVoice }.coerceAtLeast(0)
  voicePicker.setSelection(voiceIndex)
  updateSelection()
 }

 private fun selectedVoice(): Voice? = voices.getOrNull(voicePicker.selectedItemPosition)

 private fun updateSelection() {
  val voice = selectedVoice() ?: return
  status.text = if (voice.isNetworkConnectionRequired) {
   "Сетевой голос: текст озвучки будет отправляться в выбранный движок."
  } else "Офлайн-голос: для озвучки не нужен интернет."
  preview.isEnabled = true
  save.isEnabled = true
 }

 private fun previewVoice() {
  if (DialogueService.instance != null) {
   status.text = "Останови голосовой диалог перед прослушиванием примера."
   return
  }
  val tts = engine ?: return
  val chosen = selectedVoice() ?: return
  if (RussianVoice.select(tts, chosen.name)?.name != chosen.name) {
   status.text = "Не удалось включить выбранный русский голос."
   return
  }
  val generation = loadingGeneration
  tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
   override fun onStart(id: String) = Unit
   override fun onDone(id: String) { main.post { if (generation == loadingGeneration) updateSelection() } }
   @Deprecated("Legacy TTS error callback")
   override fun onError(id: String) {
    main.post {
     if (generation == loadingGeneration) status.text = "Синтезатор не смог озвучить пример."
    }
   }
  })
  status.text = "Воспроизвожу пример…"
  if (tts.speak(RussianVoice.SAMPLE, TextToSpeech.QUEUE_FLUSH, null, "voice-preview") != TextToSpeech.SUCCESS) {
   status.text = "Синтезатор не смог озвучить пример."
  }
 }

 private fun saveVoice() {
  val tts = engine ?: return
  val chosen = selectedVoice() ?: return
  if (RussianVoice.select(tts, chosen.name)?.name != chosen.name) {
   status.text = "Не удалось включить выбранный русский голос."
   return
  }
  prefs.edit().putString(RussianVoice.ENGINE, requestedEngine).putString(RussianVoice.NAME, chosen.name).apply()
  finish()
 }

 private fun installVoice() {
  val install = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
   requestedEngine?.let { setPackage(it) }
  }
  returnFromVoiceInstall = runCatching { startActivity(install) }.isSuccess
  if (!returnFromVoiceInstall) status.text = "Открой настройки выбранного движка Android и скачай русский голос."
 }

 override fun onDestroy() {
  loadingGeneration++
  main.removeCallbacksAndMessages(null)
  engine?.stop()
  engine?.shutdown()
  super.onDestroy()
 }
}
