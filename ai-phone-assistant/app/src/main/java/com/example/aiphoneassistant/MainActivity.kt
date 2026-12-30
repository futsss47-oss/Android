package com.example.aiphoneassistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import android.widget.*
import kotlin.concurrent.thread

class MainActivity : Activity() {
 companion object {
  internal var adaptiveSummary:String?=null
 }
 private lateinit var command: EditText
 private lateinit var result: TextView
 private lateinit var dialogue: Button
 private lateinit var sessionLabel: TextView
 private lateinit var draft: Button
 private val speechRequest = 100
 private val compareSpeechRequest = 102
 private var comparedVosk = ""
 private val aiSpeechRequest = 101
 private var aiBusy = false
 private var listening = false
 private var visible = false
 private var requestId = 0
 private val actions by lazy { PhoneActions(this) }
 private val memory by lazy { AssistantMemory(this) }
 private val vpn by lazy { VpnController(this) }
 private var deviceRequestId = 0
 private var deviceBusy = false

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  // Preserve an existing installation's opt-out. Initialize once on a clean install.
  val agentPrefs=getSharedPreferences("agent_setup",MODE_PRIVATE)
  if(!agentPrefs.contains("initialized")){
   val info=packageManager.getPackageInfo(packageName,0)
   val routes=LearnedRouteStore(this)
   if(info.firstInstallTime==info.lastUpdateTime && !routes.isEnabled()) routes.setEnabled(true)
   agentPrefs.edit().putBoolean("initialized",true).apply()
  }
  // Use platform views and the normal content area; no custom window or system-bar initialization.
  val root = LinearLayout(this).apply {
   orientation = LinearLayout.VERTICAL
   setPadding(dp(20), dp(24), dp(20), dp(24))
   isFocusableInTouchMode = true
   setBackgroundColor(Color.rgb(245, 247, 250))
  }
  fun heading(title: String, size: Float, top: Int = 0) {
   root.addView(TextView(this).apply {
    text = title
    textSize = size
    setTextColor(Color.rgb(24, 42, 59))
    setTypeface(null, Typeface.BOLD)
    setPadding(0, dp(top), 0, dp(5))
   })
  }
  fun addButton(label: String, onClick: () -> Unit) {
   root.addView(Button(this).apply {
    text = label
    isAllCaps = false
    setOnClickListener { onClick() }
   })
  }
  heading("AI Phone Assistant", 27f)
  heading("Голосовой диалог", 18f, 16)
  sessionLabel = TextView(this).apply { textSize = 14f }
  root.addView(sessionLabel)
  dialogue = Button(this).apply {
   isAllCaps = false
   setOnClickListener { toggleDialogue() }
  }
  root.addView(dialogue)
  result = TextView(this).apply {
   text = "Начни диалог или введи команду."
   setPadding(0, dp(10), 0, dp(10))
   accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
  }
  root.addView(result)
  draft = Button(this).apply {
   text = "Проверить черновик Telegram"
   visibility = View.GONE
   setOnClickListener { confirmDraft() }
  }
  root.addView(draft)
  heading("Разовая команда", 18f, 16)
  command = EditText(this).apply {
   hint = "Найди свечи в приложении …"
   minLines = 2
   setText(savedInstanceState?.getString("command"))
  }
  root.addView(command)
  root.addView(TextView(this).apply {
   text = "DeepSeek получает текст команды и названия приложений. Скриншоты не отправляются."
  })
  addButton("Выполнить через DeepSeek") { askDeepSeek() }
  addButton("Проверить план DeepSeek без действий") { previewDeepSeek() }
  addButton("Выполнить без ИИ") { runCommand(command.text.toString()) }
  addButton("Диктовать текст") { recognizeSpeech(speechRequest) }
  addButton("Сравнить распознавание") {
   comparedVosk = DialogueService.lastVosk
   if (DialogueService.instance != null) result.text = "Останови диалог, чтобы посмотреть сравнение."
   else if (comparedVosk.isBlank()) result.text = "Сначала произнеси фразу в голосовом диалоге и останови его кнопкой."
   else if (DialogueService.lastGiga.isNotBlank()) {
    result.text = "Одна запись:\nVosk: $comparedVosk\nGigaAM: ${DialogueService.lastGiga}"
   } else recognizeSpeech(compareSpeechRequest)
  }
  heading("Навигация и сценарии", 18f, 16)
  addButton("Экспорт последней задачи агента · JSON") {
   if(AgentReport.latest==null) result.text="Сначала заверши задачу агента."
   else startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
    addCategory(Intent.CATEGORY_OPENABLE)
    type="application/json"
    putExtra(Intent.EXTRA_TITLE,"assistant-search.json")
   },180)
  }
  addButton("Автономная навигация") { launchAdaptive() }
  root.addView(TextView(this).apply {
   text="Проверенные пути к поиску запоминаются на телефоне, если включена память маршрутов. Запросы и снимки в маршрут не входят."
  })
  addButton("Изученные маршруты") { LearnedRouteDialogs(this, ::selectLearnedRoute).show() }
  addButton("Обучить сценарию") { recordWorkflow() }
  root.addView(TextView(this).apply {
   text = "В диалоге скажи «Подсвети фильтры» или «Нажми поиск». Для запуска сохранённого сценария введи «Выполни сценарий …» и нажми «Выполнить без ИИ»."
  })
  heading("Настройки", 18f, 16)
  addButton("Распознавание речи") { startActivity(Intent(this, RecognitionSettingsActivity::class.java)) }
  addButton("Русский голос") { startActivity(Intent(this, VoiceSettingsActivity::class.java)) }
  addButton("Память помощника") { startActivity(Intent(this, MemoryActivity::class.java)) }
  root.addView(TextView(this).apply {
   text = "Чтобы дать приложению своё имя, открой его и скажи в диалоге «Запомни это приложение как мой блокнот». Потом скажи «Открой мой блокнот»."
  })
  addButton("Автомобильный режим") { startActivity(Intent(this, CarModeActivity::class.java)) }
  addButton("Анализ экрана") { startActivity(Intent(this, VisionReviewActivity::class.java)) }
  root.addView(TextView(this).apply{text="Для внешнего анализа одного снимка открой нужное приложение и скажи «Проанализируй экран через нейросеть». Сначала будет локальный просмотр и отдельное согласие."})
  root.addView(CheckBox(this).apply {
   text="Разрешить DeepSeek выбирать промежуточный шаг в диалоге и командах с ИИ. Модель получит цель перехода, имя приложения и короткие подписи кнопок. Они могут содержать личные данные."
   val preferences=getSharedPreferences("assistant_controls",MODE_PRIVATE)
   isChecked=preferences.getBoolean("dynamic_planner",false)
   setOnCheckedChangeListener { _,enabled->preferences.edit().putBoolean("dynamic_planner",enabled).apply() }
  })
  addButton("Подключение DeepSeek") { startActivity(Intent(this, ConnectionSettingsActivity::class.java)) }
  addButton("Доступ к управлению экраном") {
   startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
  }
  setContentView(ScrollView(this).apply { addView(root) })
  root.requestFocus()
  listening = savedInstanceState?.getBoolean("listening") ?: false
  getSharedPreferences("voice_mode", MODE_PRIVATE).edit().remove("background_enabled").apply()
  refreshDialogue()
  openWidgetCommand(intent)
  reviewRecording()
  if(intent.getBooleanExtra("show_car",false)){intent.removeExtra("show_car");result.text="Автомобильный режим. Нажми «Начать диалог»."}
 }

 private fun selectLearnedRoute(route: LearnedRoute) {
  val service = PhoneAccessibilityService.instance
  if (service == null || service.navigationBusy() || aiBusy || listening || deviceBusy || DialogueService.instance != null) {
   result.text = "Для повтора включи управление экраном и закончи другие команды."; return
  }
  if (!LearnedRouteIntegration.canReplay(this,route)) {
   result.text = "Приложение или маршрут изменились. Пройди маршрут заново."; return
  }
  val apps = actions.installedApps().filter { it.component.packageName == route.packageName }
  fun confirm(app:PhoneActions.InstalledApp) {
   val vision = CheckBox(this).apply {
    text = "Искать надписи и значки локально на телефоне (Android 14+)"
    isChecked = false; isEnabled = Build.VERSION.SDK_INT >= 34
   }
   AlertDialog.Builder(this).setTitle("Повторить в приложении "+app.label+"?")
    .setMessage(route.steps.joinToString(" → ")+"\n\nБез DeepSeek, ввода данных и скрытых повторов. Пропавшая или неоднозначная кнопка остановит повтор.")
    .setView(vision).setNegativeButton("Отмена",null).setPositiveButton("Повторить"){_,_->
     if (deviceBusy || aiBusy || listening || !LearnedRouteIntegration.canReplay(this,route) || !actions.stillInstalled(app) ||
      !service.startAdaptive(app,route.steps.joinToString(" → "),vision.isChecked,false,route))
      result.text = "Маршрут не запущен. Проверь приложение, версию и доступ."
    }.show()
  }
  when (apps.size) {
   0 -> result.text = "В текущем профиле нет доступного ярлыка приложения."
   1 -> confirm(apps.single())
   else -> AppPicker.show(this,"Выбери ярлык для повтора",apps,pick=::confirm)
  }
 }

 private fun launchAdaptive() {
  val service = PhoneAccessibilityService.instance
  if (service == null) { result.text = "Включи управление экраном."; return }
  if (DialogueService.instance != null || aiBusy || deviceBusy || listening || service.navigationBusy()) {
   result.text = "Сначала закончи текущую задачу или диалог."; return
  }
  val goal = EditText(this).apply {
   hint = "Меню → Каталог → Фильтры"
   maxLines = 3
   val typed = command.text.toString().trim()
   if (NavigationTask.parse(typed) != null) setText(typed)
  }
  AlertDialog.Builder(this).setTitle("Куда перейти?")
   .setMessage("Можно задать маршрут до пяти этапов, например «Меню → Каталог → Фильтры». Для подсветки в конце введи «Найди кнопку Мои документы». Назови раздел так, как он подписан в приложении. Можно указать цель своими словами, например «Где история просмотров». С DeepSeek помощник будет выбирать следующий переход по текущему экрану.")
   .setView(goal).setNegativeButton("Отмена", null)
   .setPositiveButton("Выбрать приложение") { _, _ ->
    val raw = goal.text.toString().trim()
    if (raw.length !in 3..240 || !ScreenCommand.isNavigationLabel(raw) || (NavigationTask.compound(raw) && NavigationTask.parse(raw) == null)) {
     result.text = "Проверь все этапы маршрута. До пяти этапов и 240 символов."; return@setPositiveButton
    }
    val apps = actions.installedApps().filter {
     it.component.packageName != packageName && !DropdownCommand.blockedPackage(it.component.packageName)
    }
    AppPicker.show(this, "Выбери одно приложение", apps) { app -> confirmNavigation(service, app, raw) }
   }.show()
 }

 private fun confirmNavigation(service: PhoneAccessibilityService, app: PhoneActions.InstalledApp, raw: String) {
  val task = NavigationTask.parse(raw)
  val search = task?.active?.find
  val destination = task?.active?.button
  val vision = CheckBox(this).apply {
   text = "Искать значки и надписи на снимках окна (Android 14+). Облачный анализ одного снимка требует отдельного согласия."
   isChecked = false
   isEnabled = Build.VERSION.SDK_INT >= 34
  }
  val details = if (search != null) "Ищу «$search» в приложении "+app.label+". До четырёх прокруток вниз. Только подсветка, без нажатий и передачи данных." else buildString {
   append("«$raw» в ${app.label}\n\n")
   if (service.guideOnly()) append("Включены подсказки. Помощник только выделит кнопку.\n\n")
   if (destination != null) append("«Только на телефоне» выполняет маршрут по порядку без модели. До четырёх прокруток вниз за задачу.\n\n")
   append("«С DeepSeek» разрешает передать модели цель, название приложения и короткие подписи доступных кнопок, если нужен промежуточный шаг. Среди них могут быть личные данные. До пяти переходов в одном приложении, без отправки сообщений, ввода данных и покупок.")
  }
  fun begin(allowPlanner: Boolean) {
   if (deviceBusy || aiBusy || listening || !actions.stillInstalled(app) ||
    !service.startAdaptive(app, raw, vision.isChecked, allowPlanner)) {
    result.text = "Не удалось начать. Проверь приложение, текущие задачи и доступ к управлению экраном."
   }
  }
  val dialog = AlertDialog.Builder(this).setTitle("Навигация").setMessage(details)
   .setView(vision).setNegativeButton("Отмена", null)
  if (search != null) {
   vision.visibility = View.GONE
   dialog.setPositiveButton("Найти на телефоне") { _, _ -> begin(false) }
  } else if (destination != null || (!service.guideOnly() && AgentGoal.navigation(app.label,raw)!=null)) {
   dialog.setPositiveButton("Только на телефоне") { _, _ -> begin(false) }
   dialog.setNeutralButton("С DeepSeek") { _, _ -> begin(true) }
  } else dialog.setPositiveButton("С DeepSeek") { _, _ -> begin(true) }
  dialog.show()
 }

 private fun recordWorkflow(){
  val service=PhoneAccessibilityService.instance
  if(service==null){result.text="Включи управление экраном.";return}
  if(DialogueService.instance!=null || aiBusy || deviceBusy){result.text="Останови текущую команду или диалог.";return}
  val name=EditText(this).apply{hint="Название сценария";maxLines=1}
  AlertDialog.Builder(this).setTitle("Записать навигацию").setMessage(
   "Помощник запомнит только безопасные названия нажатых кнопок одного приложения, не текст полей и не снимки. Запись видна на экране, до 90 секунд. Перед сохранением покажет список."
  ).setView(name).setNegativeButton("Отмена",null).setPositiveButton("Выбрать приложение"){_,_->
   val raw=name.text.toString().trim()
   if(raw.length !in 1..100){result.text="Назови сценарий (до 100 символов).";return@setPositiveButton}
   val apps=actions.installedApps().filter{it.component.packageName!=packageName && !DropdownCommand.blockedPackage(it.component.packageName)}
   AppPicker.show(this, "Где записывать?", apps) { app ->
    if (!actions.stillInstalled(app) || !service.startRecording(raw, app)) result.text = "Не удалось начать запись. Проверь разрешения."
   }
  }.show()
 }
 private fun reviewRecording(){
  val (empty,proposal)=RecordingReview.take()
  if(empty){result.text="Нет безопасных шагов для сохранения.";return}
  val (name,recipe)=proposal?:return
  if(name.length !in 1..100 || WorkflowParser.parse(recipe)==null)return
  AlertDialog.Builder(this).setTitle("Сохранить «$name»?")
   .setMessage(recipe.replace("; ","\n"))
   .setNegativeButton("Не сохранять",null)
   .setPositiveButton("Сохранить"){_,_->memory.save(MemoryKind.WORKFLOWS,name,recipe);result.text="Сценарий сохранён. Скажи «Выполни сценарий $name»."}.show()
 }
 private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

 override fun onResume() {
  super.onResume()
  visible = true
  DialogueService.observer = ::refreshDialogue
  refreshDialogue()
  adaptiveSummary?.let{result.text=it;adaptiveSummary=null}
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
  dialogue.text = if (service != null) "Остановить диалог" else "Начать диалог"
  val mode = DialogueService.recognitionModelStatus
  sessionLabel.text = if (service == null) "Микрофон выключен"
   else if (mode.isBlank()) "Микрофон активен" else "Микрофон активен · $mode"
  val status = DialogueService.lastStatus
  if (status.isNotEmpty()) {
   val heard = DialogueService.lastRecognized
   val planning = DialogueService.lastPlanningStatus
   result.text = if (heard.isBlank()) status else "Ты: $heard\n" +
    (if (planning.isNotBlank()) "$planning\n" else "") + status
  }
  val proposal = service?.pending
  draft.visibility = if (proposal?.action == "telegram_draft") android.view.View.VISIBLE else android.view.View.GONE
  if (visible && service != null) service.takePlan()?.let { service.executePlan(actions, it) }
 }

 private fun confirmDraft() {
  val service = DialogueService.instance ?: return
  val proposal = service.pending ?: return
  if (proposal.action != "telegram_draft") return
  showDraft(proposal, isCurrent = { DialogueService.instance === service && service.pending === proposal }) {
   if (DialogueService.instance === service && service.pending === proposal) {
    service.takeAction()
    service.actionResponse("Черновик передан в Telegram")
   }
  }
 }

 private fun showDraft(proposal: AiAction, isCurrent: () -> Boolean = { true }, done: () -> Unit) {
  val recipient = (memory.get(MemoryKind.CONTACTS, proposal.argument) ?: proposal.argument).trim()
  if (!recipient.startsWith("@")) {
   result.text = "Сохрани @username для «${proposal.argument}» в разделе «Память»."
   return
  }
  AlertDialog.Builder(this).setTitle("Черновик для $recipient")
   .setMessage(proposal.reply)
   .setPositiveButton("Открыть в Telegram") { _, _ ->
    if (!isCurrent()) return@setPositiveButton
    try {
     actions.openTelegramDraft(recipient.removePrefix("@"), proposal.reply)
     done()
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
  if (listening || aiBusy || deviceBusy || PhoneAccessibilityService.instance?.navigationBusy()==true) return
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
  reviewRecording()
  if(intent.getBooleanExtra("show_car",false)){intent.removeExtra("show_car");result.text="Автомобильный режим. Нажми «Начать диалог»."}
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

 private fun previewDeepSeek() {
  if (aiBusy || deviceBusy || listening) return
  if (DialogueService.instance != null) {
   result.text = "Останови голосовой диалог, чтобы проверить введённый текст отдельно."
   return
  }
  val text = command.text.toString().trim()
  if (text.isEmpty() || text.length > 500) {
   result.text = "Не отправлено: введи команду длиной от 1 до 500 символов."
   return
  }
  val request = ++requestId
  val initial = PhoneAccessibilityService.instance?.foregroundWindow()
  val prefs = getSharedPreferences("ai_proxy", MODE_PRIVATE)
  val url = prefs.getString("url", "").orEmpty()
  val token = prefs.getString("token", "").orEmpty()
  val sent = java.util.concurrent.atomic.AtomicBoolean(false)
  aiBusy = true
  result.text = "Текст: $text\nПроверяю план без действий…"
  thread(name = "dry-run-deepseek") {
   val answer = runCatching {
    val catalog = if (ScreenReadRequest.allowsRemoteClassification(text)) VoiceCatalog(emptyList(), null)
     else actions.voiceCatalog(initial, text)
    actions.validateSpecialAppTarget(text, DeepSeekClient.plan(url, token, text, emptyList(), catalog,
     afterSending = { sent.set(true) }))
   }
   runOnUiThread {
    if (isFinishing || isDestroyed || request != requestId) return@runOnUiThread
    aiBusy = false
    val phase = if (sent.get()) "Текст передан Worker DeepSeek." else "Текст не передан Worker."
    result.text = "Текст: $text\n$phase\n" + answer.fold(PlanDiagnostics::describe) { error ->
     "План не получен или отклонён: ${PlanDiagnostics.failure(error)}"
    } + "\nПроверка: ничего не выполнено."
   }
  }
 }

 private fun askDeepSeek() {
  if (aiBusy || deviceBusy) return
  val text = command.text.toString().trim()
  if (text.isBlank()) { result.text = "Сначала введите команду"; return }
  if (text.length > 500) { result.text = "Не отправлено: команда длиннее 500 символов."; return }
  actions.tripHotelPlan(text)?.let { local ->
   val message = runCatching {
    when (local.action) {
     "shanghai_hotels" -> actions.openShanghaiHotels()
     "reply" -> local.reply
     else -> { actions.executeVoice(local) { result.text = "Локально: $it" }; null }
    }
   }.getOrElse { "Не удалось открыть Trip.com. ${it.message.orEmpty()}" }
   if (message != null) result.text = "Локально: $message"
   return
  }
  if (runDeviceCommand(text, allowLocalVpn = false)) return
  if (runAgentSearch(text,withPlanner=true) || runLocalWorkflow(text)) return
  if (runLocalLaunch(text)) return
  val mapQuery = ScreenCommand.mapQuery(text)
  if (mapQuery != null) {
   val named = ScreenCommand.namedMap(text)
   val maps = actions.mapApps().filter { named == null || it.component.packageName == named }
   fun open(app: PhoneActions.InstalledApp) {
    actions.executeVoice(actions.mapSearchPlan(app, mapQuery)) { message -> result.text = message }
   }
   when (maps.size) {
    0 -> result.text = "Указанное приложение карт не установлено."
    1 -> open(maps.single())
    else -> AlertDialog.Builder(this).setTitle("Где искать «$mapQuery»?")
     .setItems(maps.map { it.label }.toTypedArray()) { _, index -> open(maps[index]) }.show()
   }
   return
  }
  val request = ++requestId
  val prefs = getSharedPreferences("ai_proxy", MODE_PRIVATE)
  val url = prefs.getString("url", "").orEmpty()
  val token = prefs.getString("token", "").orEmpty()
  aiBusy = true
  result.text = "DeepSeek обрабатывает команду…"
  val commandScreen = PhoneAccessibilityService.instance?.screenStamp()
  val commandWindow = commandScreen?.window
  val readMode = ScreenReadRequest.classifyFallback(text)
  thread {
   val proposal = runCatching {
    if (ScreenReadRequest.allowsRemoteClassification(text)) return@runCatching runCatching {
     DeepSeekClient.plan(url, token, text, emptyList(), VoiceCatalog(emptyList(), null))
      .takeIf { it.action == "read_screen" }
    }.getOrNull() ?: readMode?.let { VoicePlan("read_screen", null, it.wire, "", "") }
     ?: VoicePlan("reply", null, "", "", "Уточни, что прочитать на экране.")
    val plan = actions.rememberedLaunch(text)?.takeIf { CommandExpectations.required(text) == null } ?:
     DeepSeekClient.plan(url, token, text, emptyList(), actions.voiceCatalog(commandWindow, text))
    actions.bindVoiceToScreen(text, actions.validateSpecialAppTarget(text, plan), commandWindow)
   }
   runOnUiThread {
    if (isFinishing || isDestroyed || request != requestId) return@runOnUiThread
    aiBusy = false
    try {
     val plan = proposal.getOrThrow()
     if (plan.action in setOf("vpn_enable", "vpn_disable", "vpn_legacy")) {
      val source = when (plan.action) {
       "vpn_legacy" -> "Сервер не поддерживает команды VPN. Выполняю на телефоне."
       else -> "DeepSeek распознал команду VPN."
      }
      check(runDeviceCommand(text, vpnSource = source))
     } else if (plan.action == "read_screen") {
      val service = PhoneAccessibilityService.instance
      val mode = ScreenReadRequest.restrictMode(text, ScreenReadMode.fromWire(plan.target), readMode)
      if (service == null || mode == null) result.text = "Чтение экрана недоступно."
      else LocalScreenReader.read(service, commandScreen, mode, { !isDestroyed && request == requestId }) { summary, _ ->
       if (!isDestroyed && request == requestId) result.text = summary
      }
     } else if (plan.action == "telegram_draft") {
      showDraft(plan.draft()) { result.text = "Черновик передан в Telegram. Сообщение не отправлено." }
     } else {
      val summary = PlanDiagnostics.describe(plan)
      if (plan.action == "reply") result.text = "Ты: $text\nDeepSeek: $summary"
      else actions.executeVoice(plan) { reply ->
       if (!isDestroyed) result.text = "Ты: $text\nПлан DeepSeek:\n$summary\nРезультат: $reply"
      }
     }
    } catch (error: Exception) { result.text = "Ты: $text\nНе удалось выполнить. ${error.message.orEmpty()}" }
   }
  }
 }

 private fun recognizeSpeech(requestCode: Int) {
  if (DialogueService.instance != null) { result.text = "Сначала заверши голосовой диалог."; return }
  if (listening || aiBusy || deviceBusy) return
  try {
   val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
    putExtra(RecognizerIntent.EXTRA_PROMPT, if (requestCode == compareSpeechRequest) "Повтори ту же фразу" else "Скажите команду")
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
  if(requestCode==180){
   val uri=data?.data
   val report=AgentReport.latest
   if(resultCode==RESULT_OK && uri!=null && report!=null) {
    result.text=runCatching {
     checkNotNull(contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(report) }
     "Журнал задачи сохранён без снимков и текста запроса."
    }.getOrDefault("Не удалось сохранить журнал.")
   }
   return
  }
  if (requestCode != speechRequest && requestCode != aiSpeechRequest && requestCode != compareSpeechRequest) return
  listening = false
  if (resultCode == RESULT_OK) {
   val phrase = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
   command.setText(phrase)
   if (requestCode == compareSpeechRequest) result.text = "Vosk: $comparedVosk\nСистемная диктовка: $phrase"
   if (requestCode == aiSpeechRequest) askDeepSeek()
  }
 }

 private fun runDeviceCommand(raw: String, allowLocalVpn: Boolean = true, vpnSource: String? = null): Boolean {
  val vpnRequest = (if (allowLocalVpn) VpnCommands.parse(raw) else null) ?: vpn.followUp(raw)
  val settingsRequest = if (vpnRequest == null) SystemSettingsCommand.parse(raw) else null
  val closeRequest = if (vpnRequest == null && settingsRequest == null) AppCloseCommand.parse(raw) else null
  val readRequest = vpnRequest == null && settingsRequest == null && closeRequest == null && ScreenReadRequest.matches(raw)
  val dropdownRequest = vpnRequest == null && settingsRequest == null && closeRequest == null && !readRequest &&
   DropdownCommand.isFirstUtterance(raw)
  if (vpnRequest == null) vpn.cancel()
  if (vpnRequest == null && settingsRequest == null && closeRequest == null && !readRequest && !dropdownRequest) return false
  if (DialogueService.instance != null) {
   result.text = "Произнеси эту команду в активном голосовом диалоге или сначала останови его."
   return true
  }
  val generation = ++deviceRequestId
  deviceBusy = true
  val current = { !isFinishing && !isDestroyed && generation == deviceRequestId }
  fun complete(message: String) {
   if (!current()) return
   deviceRequestId++
   deviceBusy = false
   result.text = message
  }
  try {
   when {
    vpnRequest != null -> {
     result.text = vpnSource ?: "Проверяю VPN…"
     vpn.run(vpnRequest, current) { complete(if (vpnSource == null) it else "$vpnSource\n$it") }
    }
    settingsRequest != null -> SystemSettingsAccess.open(this, settingsRequest, current, ::complete)
    closeRequest != null -> AppClose.execute(this, closeRequest, isCurrent = current, callback = ::complete)
    dropdownRequest -> {
     val service = PhoneAccessibilityService.instance
     val app = service?.foregroundPackage()
     if (service == null || app == null || app == packageName)
      complete("Открой выпадающий список в нужном приложении и скажи «Выбери первый вариант» в голосовом диалоге.")
     else service.clickAfterLaunch(app, "первый вариант", ::complete, isCurrent = current)
    }
    else -> {
     val service = PhoneAccessibilityService.instance
     if (service == null) complete("Включи доступ к управлению экраном.")
     else if (service.foregroundPackage() == packageName) {
      complete("Открой нужное приложение и скажи «Прочитай экран» в голосовом диалоге.")
     } else LocalScreenReader.read(service, service.screenStamp(),
      ScreenReadRequest.classifyFallback(raw) ?: ScreenReadMode.CONTENT, current) { summary, _ -> complete(summary) }
    }
   }
  } catch (_: Exception) { complete("Android не разрешил выполнить команду.") }
  return true
 }

 override fun onDestroy() {
  deviceRequestId++
  if(deviceBusy) PhoneAccessibilityService.instance?.cancelNavigation()
  vpn.cancel()
  super.onDestroy()
 }

 private fun runScreenNavigation(raw: String): Boolean {
  val taxi = ScreenCommand.taxiAddress(raw)
  if (taxi != null) {
   result.text = actions.openTaxi(taxi)
   return true
  }
  val target = ScreenCommand.parse(raw) ?: return false
  result.text = "Ищу «${target.label}» в «${target.app}»…"
  actions.navigateTo(target) { message -> if (!isDestroyed) result.text = message }
  return true
 }

 private fun runAgentSearch(raw:String,withPlanner:Boolean=false):Boolean {
  val goal=AgentGoal.parse(raw) ?: return false
  if(ScreenCommand.mapQuery(raw)!=null || !actions.useAgent(raw,goal)) return false
  val service=PhoneAccessibilityService.instance
  if(service==null || DialogueService.instance!=null || service.navigationBusy()){
   result.text="Проверь службу специальных возможностей и останови текущую задачу.";return true
  }
  val lookup=actions.agentLookup(goal)
  fun start(app:PhoneActions.InstalledApp){
   if(deviceBusy || aiBusy || DialogueService.instance!=null || service.navigationBusy()) return
   val id=++deviceRequestId
   deviceBusy=true
   result.text="Проверяю экран в приложении «"+app.label+"»…"
   service.startSearch(app,goal,{!isDestroyed && !isFinishing && id==deviceRequestId},allowPlanner=withPlanner && getSharedPreferences("assistant_controls",MODE_PRIVATE).getBoolean("dynamic_planner",false)){
    deviceBusy=false
    result.text=it
    Toast.makeText(this,it.take(150),Toast.LENGTH_LONG).show()
   }
  }
  when {
   lookup.automatic -> start(lookup.matches.single())
   lookup.matches.isEmpty() -> result.text="Не нашёл приложение. Уточни название или сохрани его в памяти приложений."
   else -> AlertDialog.Builder(this).setTitle("Где искать?").setItems(
    lookup.matches.map { it.label+" · "+it.component.packageName }.toTypedArray()
   ){_,index->
    val selected=lookup.matches[index]
    AlertDialog.Builder(this).setTitle("Запомнить выбор приложения?")
     .setMessage("«"+goal.app+"» — "+selected.label)
     .setPositiveButton("Запомнить"){_,_->
      val error=actions.rememberApp(goal.app,selected)
      if(error!=null) result.text=error else start(selected)
     }.setNegativeButton("Только сейчас"){_,_->start(selected)}.show()
   }.setNegativeButton("Отмена",null).show()
  }
  return true
 }

 private fun runLocalWorkflow(text: String): Boolean {
  val workflow = actions.localWorkflow(text) ?: return false
  if (DialogueService.instance != null || PhoneAccessibilityService.instance?.navigationBusy() == true) {
   result.text = "Сначала закончи текущую задачу или диалог."
   return true
  }
  val id = ++deviceRequestId
  val handler = android.os.Handler(android.os.Looper.getMainLooper())
  fun current() = !isFinishing && !isDestroyed && id == deviceRequestId && deviceBusy
  val deadline = Runnable {
   if (current()) {
    deviceRequestId++
    deviceBusy = false
    PhoneAccessibilityService.instance?.cancelClick()
    result.text = "Время выполнения сценария истекло."
   }
  }
  deviceBusy = true
  result.text = "Проверяю сценарий на телефоне…"
  handler.postDelayed(deadline, 60_000)
  actions.executeWorkflow(workflow, ::current, { if (current()) result.text = it }) { message ->
   handler.removeCallbacks(deadline)
   if (current()) { deviceBusy = false; result.text = message }
  }
  return true
 }

 private fun runLocalLaunch(text: String): Boolean {
  if (ScreenCommand.launchTarget(text) == null || CommandExpectations.required(text) != null) return false
  fun open(app: PhoneActions.InstalledApp) {
   try {
    actions.executeVoice(VoicePlan("open_app", app, "", "", "")) { result.text = it }
   } catch (e: Exception) { result.text = "Не удалось открыть «${app.label}». ${e.message.orEmpty()}" }
  }
  when (val special = actions.specialAppLaunch(text)) {
   PhoneActions.SpecialAppLaunch.Unhandled -> Unit
   is PhoneActions.SpecialAppLaunch.Open -> { open(requireNotNull(special.plan.app)); return true }
   is PhoneActions.SpecialAppLaunch.Message -> { result.text = special.text; return true }
  }
  val lookup = actions.lookupLaunch(text) ?: return false
  if (lookup.automatic) {
   open(lookup.matches.single())
   return true
  }
  if (lookup.matches.isEmpty() && PlannedShopIdentity.packageForName(lookup.name) != null) {
   result.text = lookup.message
   return true
  }
  result.text = if (lookup.matches.isEmpty()) "Выбери ярлык для «${lookup.name}»." else "Выбери подходящий ярлык."
  AppPicker.show(this, "Что открыть для «${lookup.name}»?", actions.availableApps(), lookup.matches) { app ->
   AlertDialog.Builder(this).setTitle(app.label)
    .setMessage("Открывать это приложение по названию «${lookup.name}»?")
    .setPositiveButton("Запомнить и открыть") { _, _ ->
     val reason = actions.rememberApp(lookup.name, app, replace = lookup.stale)
     if (reason == null) open(app) else result.text = reason
    }.setNegativeButton("Только открыть") { _, _ -> open(app) }
    .setNeutralButton("Отмена", null).show()
  }
  return true
 }

 private fun runCommand(raw: String) {
  if (deviceBusy || aiBusy) return
  try {
   if (runDeviceCommand(raw)) return
   if (runAgentSearch(raw) || runLocalWorkflow(raw)) return
   if (runScreenNavigation(raw)) return
   if (runLocalLaunch(raw)) return
   if (!actions.openNamedTarget(raw)) actions.execute(raw)
   result.text = "Команда: $raw"
  } catch (error: Exception) { result.text = "Не удалось выполнить. ${error.message.orEmpty()}" }
 }
}
