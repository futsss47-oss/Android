package com.example.aiphoneassistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.*
import kotlin.concurrent.thread

class MainActivity : Activity() {
 private lateinit var command: EditText
 private lateinit var result: TextView
 private lateinit var dialogue: Button
 private lateinit var draft: Button
 private val speechRequest = 100
 private val aiSpeechRequest = 101
 private var aiBusy = false
 private var listening = false
 private var visible = false
 private var requestId = 0
 private val actions by lazy { PhoneActions(this) }
 private val memory by lazy { AssistantMemory(this) }

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val root = LinearLayout(this).apply {
   orientation = LinearLayout.VERTICAL
   setPadding(36, 48, 36, 24)
   setBackgroundColor(Color.rgb(245, 247, 250))
  }
  root.addView(TextView(this).apply { text = "AI Phone Assistant"; textSize = 24f })
  dialogue = Button(this).apply { setOnClickListener { toggleDialogue() } }
  root.addView(dialogue)
  result = TextView(this).apply {
   text = "Начни диалог или введи команду."
   setPadding(0, 16, 0, 16)
  }
  root.addView(result)
  draft = Button(this).apply {
   text = "Проверить черновик Telegram"
   visibility = android.view.View.GONE
   setOnClickListener { confirmDraft() }
  }
  root.addView(draft)
  command = EditText(this).apply { hint = "Введите команду"; minLines = 2 }
  command.setText(savedInstanceState?.getString("command"))
  root.addView(command)
  fun addButton(label: String, onClick: () -> Unit) {
   root.addView(Button(this).apply { text = label; setOnClickListener { onClick() } })
  }
  addButton("Выполнить команду") { runCommand(command.text.toString()) }
  addButton("Выполнить через DeepSeek") { askDeepSeek() }
  addButton("Диктовать текст") { recognizeSpeech(speechRequest) }
  addButton("Память") { startActivity(Intent(this, MemoryActivity::class.java)) }
  addButton("Настройки") { startActivity(Intent(this, ConnectionSettingsActivity::class.java)) }
  setContentView(ScrollView(this).apply { addView(root) })
  listening = savedInstanceState?.getBoolean("listening") ?: false
  getSharedPreferences("voice_mode", MODE_PRIVATE).edit().remove("background_enabled").apply()
  refreshDialogue()
  openWidgetCommand(intent)
 }

 override fun onResume() {
  super.onResume()
  visible = true
  DialogueService.observer = ::refreshDialogue
  refreshDialogue()
 }

 override fun onPause() {
  visible = false
  DialogueService.observer = null
  requestId++
  aiBusy = false
  super.onPause()
 }

 private fun refreshDialogue() {
  val service = DialogueService.instance
  dialogue.text = if (service != null) "Стоп" else "Начать голосовой диалог"
  if (DialogueService.lastStatus.isNotEmpty()) result.text = DialogueService.lastStatus
  val proposal = service?.pending
  draft.visibility = if (proposal?.action == "telegram_draft") android.view.View.VISIBLE else android.view.View.GONE
  if (visible && service != null && proposal != null && proposal.action != "telegram_draft") {
   val action = service.takeAction() ?: return
   val message = try {
    actions.executeAi(action)
    when (action.action) {
     "open_app" -> "Приложение: ${action.argument}"
     else -> action.describe()
    }
   } catch (error: Exception) {
    "Не удалось выполнить. ${error.message.orEmpty()}"
   }
   service.actionResponse(message)
  }
 }

 private fun confirmDraft() {
  val service = DialogueService.instance ?: return
  val proposal = service.pending ?: return
  if (proposal.action != "telegram_draft") return
  val recipient = (memory.get(MemoryKind.CONTACTS, proposal.argument) ?: proposal.argument).trim()
  if (!recipient.startsWith("@")) {
   result.text = "Сохрани @username для «${proposal.argument}» в разделе «Память»."
   return
  }
  AlertDialog.Builder(this).setTitle("Черновик для $recipient")
   .setMessage(proposal.reply)
   .setPositiveButton("Открыть в Telegram") { _, _ ->
    if (DialogueService.instance !== service || service.pending !== proposal) return@setPositiveButton
    try {
     actions.openTelegramDraft(recipient.removePrefix("@"), proposal.reply)
     service.takeAction()
     service.actionResponse("Черновик передан в Telegram")
    } catch (error: Exception) {
     result.text = error.message ?: "Не удалось открыть Telegram"
    }
   }
   .setNegativeButton("Назад", null).show()
 }

 private fun toggleDialogue() {
  if (DialogueService.instance != null) {
   startService(Intent(this, DialogueService::class.java).setAction(DialogueService.STOP))
   return
  }
  if (listening || aiBusy) return
  val permissions = mutableListOf<String>()
  if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
   permissions.add(Manifest.permission.RECORD_AUDIO)
  if (Build.VERSION.SDK_INT >= 33 &&
   checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
   permissions.add(Manifest.permission.POST_NOTIFICATIONS)
  if (permissions.isEmpty()) startDialogue()
  else requestPermissions(permissions.toTypedArray(), 201)
 }

 private fun startDialogue() {
  try {
   startForegroundService(Intent(this, DialogueService::class.java).setAction(DialogueService.START))
  } catch (error: Exception) {
   result.text = "Не удалось начать голосовой диалог. ${error.message.orEmpty()}"
  }
 }

 override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
  super.onRequestPermissionsResult(code, permissions, results)
  if (code != 201) return
  if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startDialogue()
  else result.text = "Для голосового диалога нужен доступ к микрофону."
 }

 override fun onNewIntent(intent: Intent) {
  super.onNewIntent(intent)
  openWidgetCommand(intent)
 }

 override fun onSaveInstanceState(outState: Bundle) {
  super.onSaveInstanceState(outState)
  outState.putString("command", command.text.toString())
  outState.putBoolean("listening", listening)
 }

 private fun openWidgetCommand(intent: Intent) {
  if (!intent.getBooleanExtra("voice_widget", false)) return
  intent.removeExtra("voice_widget")
  recognizeSpeech(aiSpeechRequest)
 }

 private fun askDeepSeek() {
  if (aiBusy) return
  val text = command.text.toString().trim()
  if (text.isBlank()) { result.text = "Сначала введите команду"; return }
  try {
   if (actions.openNamedTarget(text)) { result.text = "Команда: $text"; return }
  } catch (error: Exception) { result.text = error.message; return }
  val request = ++requestId
  val prefs = getSharedPreferences("ai_proxy", MODE_PRIVATE)
  val url = prefs.getString("url", "").orEmpty()
  val token = prefs.getString("token", "").orEmpty()
  aiBusy = true
  result.text = "DeepSeek обрабатывает команду…"
  thread {
   val proposal = runCatching { DeepSeekClient.parse(url, token, text) }
   runOnUiThread {
    if (isFinishing || isDestroyed || request != requestId) return@runOnUiThread
    aiBusy = false
    result.text = try {
     val action = proposal.getOrThrow()
     if (action.action == "unknown") "Не удалось распознать команду"
     else {
      actions.executeAi(action)
      action.describe()
     }
    } catch (error: Exception) { "Не удалось выполнить. ${error.message.orEmpty()}" }
   }
  }
 }

 private fun recognizeSpeech(requestCode: Int) {
  if (DialogueService.instance != null) { result.text = "Сначала заверши голосовой диалог."; return }
  if (listening || aiBusy) return
  try {
   val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
    putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажите команду")
   }
   startActivityForResult(speech, requestCode)
   listening = true
  } catch (error: ActivityNotFoundException) {
   result.text = "На телефоне нет доступного сервиса диктовки."
  }
 }

 @Deprecated("Legacy speech recognition callback")
 override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
  super.onActivityResult(requestCode, resultCode, data)
  if (requestCode != speechRequest && requestCode != aiSpeechRequest) return
  listening = false
  if (resultCode == RESULT_OK) {
   val phrase = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
   command.setText(phrase)
   if (requestCode == aiSpeechRequest) askDeepSeek()
  }
 }

 private fun runCommand(raw: String) {
  try {
   if (!actions.openNamedTarget(raw)) actions.execute(raw)
   result.text = "Команда: $raw"
  } catch (error: Exception) { result.text = "Не удалось выполнить. ${error.message.orEmpty()}" }
 }
}
