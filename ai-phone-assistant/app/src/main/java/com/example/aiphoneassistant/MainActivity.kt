package com.example.aiphoneassistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.*
import kotlin.concurrent.thread

class MainActivity : Activity() {
 private lateinit var command: EditText
 private lateinit var result: TextView
 private lateinit var dialogue: Button
 private lateinit var sessionLabel: TextView
 private lateinit var draft: Button
 private val speechRequest = 100
 private val aiSpeechRequest = 101
 private var aiBusy = false
 private var listening = false
 private var visible = false
 private var requestId = 0
 private val actions by lazy { PhoneActions(this) }
 private val memory by lazy { AssistantMemory(this) }

 private val pageColor = Color.rgb(12, 19, 28)
 private val surfaceColor = Color.rgb(22, 33, 47)
 private val inputColor = Color.rgb(16, 25, 36)
 private val strokeColor = Color.rgb(51, 69, 89)
 private val textColor = Color.rgb(238, 245, 253)
 private val mutedColor = Color.rgb(179, 197, 216)
 private val accentColor = Color.rgb(128, 229, 198)
 private val dangerColor = Color.rgb(255, 164, 174)

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val root = LinearLayout(this).apply {
   orientation = LinearLayout.VERTICAL
   setPadding(dp(20), dp(24), dp(20), dp(24))
   isFocusableInTouchMode = true
   setBackgroundColor(pageColor)
  }

  root.addView(label("AI PHONE ASSISTANT", 12f, accentColor, true).apply { letterSpacing = 0.12f })
  root.addView(label("Помощник", 34f, textColor, true), spaced(top = 5))
  root.addView(label("Голосовые команды и управление телефоном", 15f), spaced(top = 4, bottom = 22))

  val voice = card()
  root.addView(voice, spaced(bottom = 14))
  val header = LinearLayout(this).apply {
   orientation = LinearLayout.HORIZONTAL
   gravity = Gravity.CENTER_VERTICAL
  }
  header.addView(label("Голосовой диалог", 19f, textColor, true), LinearLayout.LayoutParams(0, -2, 1f))
  sessionLabel = label("ВЫКЛ.", 11f, mutedColor, true).apply {
   gravity = Gravity.CENTER
   setPadding(dp(9), dp(4), dp(9), dp(4))
  }
  header.addView(sessionLabel)
  voice.addView(header)
  voice.addView(label("Нажми «Начать», затем говори в обычном темпе.", 14f), spaced(top = 7))
  dialogue = actionButton("Начать диалог", primary = true) { toggleDialogue() }
  voice.addView(dialogue, spaced(top = 14))

  val transcript = card()
  root.addView(transcript, spaced(bottom = 14))
  transcript.addView(label("Что происходит", 17f, textColor, true))
  result = label("Начни диалог или введи команду.", 15f).apply {
   accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
   setTextIsSelectable(true)
   setLineSpacing(dp(2).toFloat(), 1f)
  }
  transcript.addView(result, spaced(top = 8))
  draft = actionButton("Проверить черновик Telegram") { confirmDraft() }.apply { visibility = View.GONE }
  transcript.addView(draft, spaced(top = 12))

  val manual = card()
  root.addView(manual, spaced(bottom = 14))
  manual.addView(label("Разовая команда", 19f, textColor, true))
  command = EditText(this).apply {
   hint = "Например: открой Сверхурочные"
   minLines = 2
   gravity = Gravity.TOP or Gravity.START
   inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
   setTextColor(this@MainActivity.textColor)
   setHintTextColor(mutedColor)
   textSize = 16f
   background = rounded(inputColor, 14, strokeColor)
   setPadding(dp(14), dp(12), dp(14), dp(12))
  }
  command.setText(savedInstanceState?.getString("command"))
  manual.addView(command, spaced(top = 12))
  manual.addView(actionButton("Выполнить через DeepSeek", primary = true) { askDeepSeek() }, spaced(top = 10))
  manual.addView(actionButton("Выполнить без ИИ") { runCommand(command.text.toString()) }, spaced(top = 7))
  manual.addView(actionButton("Диктовать текст") { recognizeSpeech(speechRequest) }, spaced(top = 7))

  val settings = card()
  root.addView(settings)
  settings.addView(label("Настройки", 19f, textColor, true))
  settings.addView(actionButton("Русский голос") { startActivity(Intent(this, VoiceSettingsActivity::class.java)) }, spaced(top = 12))
  settings.addView(actionButton("Память помощника") { startActivity(Intent(this, MemoryActivity::class.java)) }, spaced(top = 7))
  settings.addView(actionButton("Подключение DeepSeek") { startActivity(Intent(this, ConnectionSettingsActivity::class.java)) }, spaced(top = 7))
  settings.addView(actionButton("Доступ к управлению экраном") {
   startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
  }, spaced(top = 7))

  val scroll = ScrollView(this).apply {
   isFillViewport = true
   setBackgroundColor(pageColor)
   addView(root)
  }
  window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
  if (Build.VERSION.SDK_INT >= 30) {
   window.setDecorFitsSystemWindows(false)
   window.insetsController?.setSystemBarsAppearance(
    0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
     android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
   )
   scroll.setOnApplyWindowInsetsListener { view, insets ->
    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
    val ime = insets.getInsets(WindowInsets.Type.ime())
    view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
    insets
   }
  } else {
   window.statusBarColor = pageColor
   window.navigationBarColor = pageColor
   @Suppress("DEPRECATION")
   window.decorView.systemUiVisibility = 0
  }
  setContentView(scroll)
  root.requestFocus()
  listening = savedInstanceState?.getBoolean("listening") ?: false
  getSharedPreferences("voice_mode", MODE_PRIVATE).edit().remove("background_enabled").apply()
  refreshDialogue()
  openWidgetCommand(intent)
 }

 private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

 private fun spaced(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
  topMargin = dp(top)
  bottomMargin = dp(bottom)
 }

 private fun rounded(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
  setColor(fill)
  cornerRadius = dp(radius).toFloat()
  stroke?.let { setStroke(dp(1), it) }
 }

 private fun label(value: String, size: Float, color: Int = mutedColor, bold: Boolean = false) =
  TextView(this).apply {
   text = value
   textSize = size
   setTextColor(color)
   if (bold) setTypeface(typeface, Typeface.BOLD)
  }

 private fun card() = LinearLayout(this).apply {
  orientation = LinearLayout.VERTICAL
  background = rounded(surfaceColor, 19, strokeColor)
  setPadding(dp(16), dp(15), dp(16), dp(16))
 }

 private fun actionButton(title: String, primary: Boolean = false, listener: () -> Unit) =
  Button(this).apply {
   text = title
   textSize = 15f
   isAllCaps = false
   letterSpacing = 0f
   minimumHeight = dp(48)
   minHeight = dp(48)
   elevation = 0f
   stateListAnimator = null
   setPadding(dp(14), dp(8), dp(14), dp(8))
   styleButton(this, if (primary) accentColor else null)
   setOnClickListener { listener() }
  }

 private fun styleButton(button: Button, fill: Int?) {
  button.setTextColor(if (fill == null) textColor else pageColor)
  button.backgroundTintList = null
  button.background = RippleDrawable(
   ColorStateList.valueOf(if (fill == null) 0x28FFFFFF else 0x28000000),
   rounded(fill ?: inputColor, 13, if (fill == null) strokeColor else null),
   null
  )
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
  val active = service != null
  val title = if (active) "Остановить диалог" else "Начать диалог"
  if (dialogue.text != title) {
   dialogue.text = title
   styleButton(dialogue, if (active) dangerColor else accentColor)
  }
  sessionLabel.text = if (active) "АКТИВЕН" else "ВЫКЛ."
  sessionLabel.setTextColor(if (active) accentColor else mutedColor)
  sessionLabel.background = rounded(inputColor, 11, strokeColor)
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
   if (runScreenNavigation(text)) return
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

 private fun runScreenNavigation(raw: String): Boolean {
  val target = ScreenCommand.parse(raw) ?: return false
  result.text = "Ищу «${target.label}» в «${target.app}»…"
  actions.navigateTo(target) { message -> if (!isDestroyed) result.text = message }
  return true
 }

 private fun runCommand(raw: String) {
  try {
   if (runScreenNavigation(raw)) return
   if (!actions.openNamedTarget(raw)) actions.execute(raw)
   result.text = "Команда: $raw"
  } catch (error: Exception) { result.text = "Не удалось выполнить. ${error.message.orEmpty()}" }
 }
}
