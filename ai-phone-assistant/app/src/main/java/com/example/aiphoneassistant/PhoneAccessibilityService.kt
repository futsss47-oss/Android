package com.example.aiphoneassistant

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class PhoneAccessibilityService : AccessibilityService() {
 companion object {
  @Volatile var instance: PhoneAccessibilityService? = null
   private set
 }
 private val assistantOverlay by lazy { AssistantOverlay(this) }
 internal fun updateAssistantOverlay(message:String,active:Boolean) =
  assistantOverlay.update(message,active && getSharedPreferences("assistant_controls",MODE_PRIVATE).getBoolean("overlay_enabled",false))
 internal fun highlightControl(bounds:android.graphics.Rect) = assistantOverlay.highlight(bounds)
 internal fun guideOnly() = getSharedPreferences("assistant_controls", MODE_PRIVATE).getBoolean("guide_only", false)
 internal fun navigationBusy() = adaptive != null || recorder != null
 override fun onServiceConnected() { super.onServiceConnected(); instance = this }
 private var adaptive:AdaptiveNavigation?=null
 internal fun startAdaptive(app:PhoneActions.InstalledApp,goal:String,allowLocalVision:Boolean,allowPlanner:Boolean,learnedRoute:LearnedRoute?=null):Boolean{
  if(instance !== this || navigationBusy() || DialogueService.instance!=null || app.component.packageName == packageName)return false
  if(!assistantOverlay.recordStatus("Навигация · ${app.label}",{adaptive?.cancel()},{adaptive?.cancel()},task=true))return false
  val parsed=NavigationTask.parse(goal)
  val dynamic=if((allowPlanner || parsed==null) && learnedRoute==null && !guideOnly() && parsed?.active?.find==null &&
   (parsed==null || parsed.steps.size==1)) AgentGoal.navigation(app.label,parsed?.active?.button ?: goal) else null
  val offer = if(learnedRoute == null && dynamic==null) LearnedRouteIntegration.beginLesson(this,app.component.packageName)
   else { LearnedRouteIntegration.invalidate(); null }
  val task=AdaptiveNavigation(this,app,goal,allowLocalVision,
   {status->assistantOverlay.recordStatus(status,{adaptive?.cancel()},{adaptive?.cancel()},task=true)},
   {summary->
    adaptive=null;assistantOverlay.hideRecording()
    MainActivity.adaptiveSummary=summary + if (LearnedRouteIntegration.review(this) != null)
     "\nВ течение пяти минут можно сохранить маршрут: «Изученные маршруты»." else ""
    android.widget.Toast.makeText(this,summary.take(180),android.widget.Toast.LENGTH_LONG).show()
   },allowPlanner = allowPlanner,onGoalReached = offer,learnedRoute = learnedRoute,agentGoal=dynamic)
  adaptive=task;task.start();return true
 }
 internal fun startSearch(app:PhoneActions.InstalledApp,goal:AgentGoal,current:()->Boolean,allowPlanner:Boolean=false,done:(String)->Unit) {
  if(!current() || instance!==this || navigationBusy() || guideOnly() || !PhoneActions(this).stillInstalled(app)){
   done("Проверь приложение, режим подсказок и текущую задачу.");return
  }
  fun status(text:String)=assistantOverlay.recordStatus(text,{adaptive?.cancel()},{adaptive?.cancel()},task=true)
  if(!status("Задача · "+app.label)){done("Недоступна кнопка остановки.");return}
  val session=AdaptiveNavigation(this,app,goal.destination,true,{status(it)},{
   adaptive=null
   assistantOverlay.hideRecording()
   if(current()) done(it)
  },allowPlanner,agentGoal=goal,ownerCurrent=current)
  adaptive=session
  session.start()
 }
 internal fun cancelNavigation(){adaptive?.cancel()}
 internal fun verifyTransition(label:String,open:()->Unit,cancel:()->Unit):Boolean{
  assistantOverlay.hideRecording()
  return assistantOverlay.recordStatus("Проверь действие «"+label.take(48)+"»",open,cancel,verify=true)
 }
 internal fun hideReviewOffer(){assistantOverlay.hideRecording()}
 internal fun offerVision(open:()->Unit,cancel:()->Unit):Boolean{
  assistantOverlay.hideRecording()
  return assistantOverlay.recordStatus("Локально элемент не найден. Подготовить снимок для проверки перед отправкой?",open,cancel,review=true)
 }
 private var recorder:WorkflowRecorder?=null
 private val recordDeadline=Runnable{finishRecording(true)}
 internal fun startRecording(name:String,app:PhoneActions.InstalledApp):Boolean {
  if(navigationBusy() || DialogueService.instance!=null || DropdownCommand.blockedPackage(app.component.packageName) ||
   app.component.packageName==packageName)return false
  val next=WorkflowRecorder(name,app)
  recorder=next
  if(!assistantOverlay.recordStatus("● Запись сценария: 0 шагов",{finishRecording(true)},{finishRecording(false)})){
   recorder=null;return false
  }
  handler.postDelayed(recordDeadline,90_000)
  return runCatching {PhoneActions(this).launchApp(app);true}.getOrElse {finishRecording(false);false}
 }
 private fun finishRecording(review:Boolean){
  val session=recorder?:return
  recorder=null;handler.removeCallbacks(recordDeadline);assistantOverlay.hideRecording()
  if(!review)return
  RecordingReview.offer(session.recipe())
  val intent=android.content.Intent(this,MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
  runCatching{startActivity(intent)}
 }
 private var observedWindow: VoiceScreenWindow? = null
 private var screenRevision = 0L
 private var appRevision = 0L
 private fun observeWindow(window: VoiceScreenWindow) {
  val previous = observedWindow
  if (previous != window) {
   screenRevision++
   if (previous != null && previous.packageName != window.packageName) appRevision++
   observedWindow = window
  }
 }
 override fun onAccessibilityEvent(event: AccessibilityEvent?) {
  if (event == null) return
  if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) screenRevision++
  recorder?.let { active ->
   // An event from any other package never contributes to the recipe.
   if(event.eventType==AccessibilityEvent.TYPE_VIEW_CLICKED && event.packageName?.toString()==active.appPackage && !DropdownCommand.blockedPackage(active.appPackage)) {
    val tree=LocalScreenState.capture(this)
    if(tree!=null && tree.stamp.window.packageName==active.appPackage && !tree.privateText && !tree.adOrModal){
     val count=active.count
     active.observe(event)
     if(active.count!=count)assistantOverlay.recordStatus("● Запись сценария: ${active.count} шагов",{finishRecording(true)},{finishRecording(false)})
    }
   }
   if(active.expired)finishRecording(true)
  }
  foregroundWindow()?.let(::observeWindow)
 }
 internal fun screenStamp(): LocalScreenStamp? {
  val window = foregroundWindow() ?: return null
  observeWindow(window)
  return LocalScreenStamp(window, screenRevision, appRevision)
 }
 override fun onInterrupt() { cancelClick(); adaptive?.cancel(); finishRecording(false); assistantOverlay.hide() }
 override fun onDestroy() { cancelClick(); adaptive?.cancel(); finishRecording(false); assistantOverlay.hide(); if (instance === this) instance = null; super.onDestroy() }
 private val handler = android.os.Handler(android.os.Looper.getMainLooper())
 private var pendingClick: Runnable? = null
 private var pendingDraftField: AccessibilityNodeInfo? = null

 fun cancelClick() {
  pendingClick?.let { handler.removeCallbacks(it) }
  pendingClick = null
  pendingDraftField?.recycle()
  pendingDraftField = null
 }

 private fun AccessibilityNodeInfo.voiceWindow() = packageName?.toString()?.let { VoiceScreenWindow(it, windowId) }

 internal fun foregroundWindow(): VoiceScreenWindow? {
  val root = rootInActiveWindow ?: return null
  return try { root.voiceWindow() } finally { root.recycle() }
 }

 fun foregroundPackage(): String? = foregroundWindow()?.packageName

 fun isForeground(targetPackage: String): Boolean = foregroundPackage() == targetPackage

 internal fun clickAfterLaunch(targetPackage: String, label: String, callback: ((String) -> Unit)? = null, onStep: ((Boolean, String) -> Unit)? = null,
  isCurrent: () -> Boolean = { true }, requiredWindow: VoiceScreenWindow? = null,
  beforeVerifiedClick: (() -> Boolean)? = null) {
  require(ScreenCommand.isNavigationLabel(label)) { "Это действие нужно выполнить вручную." }
  cancelClick()
  val expected = LocalScreenState.navigationKey(targetPackage, label)
  val firstOption = DropdownCommand.isFirst(expected)
  val addressOption = TaxiAddressMatch.isAddressCommand(label) ||
   (targetPackage in addressApps && TaxiAddressMatch.isAddressLabel(label))
  val visualIcon = if (firstOption || addressOption) null else VisualIconMatcher.fromCommand(expected)
  val started = android.os.SystemClock.elapsedRealtime()
  val deadline = started + if (addressOption || firstOption) 7000 else 5000
  var verifiedAttempt = false
  fun preClick(): Boolean {
   if (beforeVerifiedClick == null) return true
   if (verifiedAttempt || !beforeVerifiedClick()) return false
   verifiedAttempt = true // Even an unconfirmed Android click must not be repeated.
   return true
  }
  fun finish(message: String, clicked: Boolean = false) {
   cancelClick()
   notifyUser(message)
   callback?.invoke(message)
   onStep?.invoke(clicked, message)
  }
  val click = object : Runnable {
   var targetSeen = false
   var dismissedOffer = false
   var visualChecked = false
   var suggestionFingerprint: List<String>? = null
   var suggestionOcrAttempted = false
   var suggestionOcrPending = false
   override fun run() {
    if (!isCurrent()) { cancelClick(); return }
    val root = rootInActiveWindow
    if (requiredWindow != null && root?.voiceWindow() != requiredWindow) {
     root?.recycle()
     finish(VoiceScreenGuard.CHANGED)
     return
    }
    if (root != null) {
     try {
      val active = root.packageName?.toString()
      if (targetSeen && active != targetPackage) {
       finish("Переход отменён: активное приложение сменилось.")
       return
      }
      if (active == targetPackage) {
       targetSeen = true
       if (firstOption || addressOption) {
        val query = if (addressOption) label else focusedAddressQuery(root, targetPackage)
        if (suggestionOcrPending) return
        val step = this
        val current = { pendingClick === step && isCurrent() && android.os.SystemClock.elapsedRealtime() < deadline }
        val onVisual: ((Boolean?) -> Unit)? = if (query != null && !suggestionOcrAttempted &&
         android.os.SystemClock.elapsedRealtime() >= started + 1250) { result ->
         suggestionOcrPending = false
         if (pendingClick === step && isCurrent()) {
          if (result == true) finish("Нажал точную подсказку адреса. Проверь результат на экране.", clicked = true)
          else if (result == false) finish("Не удалось нажать точную подсказку. Выбери адрес вручную.")
          else handler.postDelayed(step, 200)
         }
        } else null
        val (fingerprint, clicked) = if (query != null) {
         chooseTaxiSuggestion(root, targetPackage, query, destinationFields.toSet() + ScreenCommand.taxiDestinationFields,
          suggestionFingerprint, current, onVisual, deadline, requirePopup = targetPackage !in addressApps)
        } else chooseFirstDropdownOption(root, targetPackage, suggestionFingerprint, current)
        if (fingerprint === visualSuggestionPending) {
         suggestionOcrAttempted = true
         suggestionOcrPending = true
         return
        }
        suggestionFingerprint = fingerprint
        if (clicked != null) {
         val result = if (clicked) {
          if (query == null) "Выбрал первый вариант из списка." else "Нажал точную подсказку адреса. Проверь результат на экране."
         } else "Не удалось нажать безопасный вариант. Выбери его вручную."
         finish(result, clicked)
         return
        }
       } else when (findAndClick(root, targetPackage, expected, ::preClick)) {
        ClickResult.CLICKED -> { finish("Нажал «$label».", clicked = true); return }
        ClickResult.AMBIGUOUS -> { finish("Найдено несколько элементов «$label». Нажми нужный вручную."); return }
        ClickResult.NOT_READY -> {
         if (verifiedAttempt) {
          finish("Android не подтвердил нажатие поиска. Не повторяю и не ввожу текст.")
          return
         }
         if (beforeVerifiedClick == null && requiredWindow == null && !dismissedOffer)
          dismissedOffer = dismissOffer(root, targetPackage)
        }
       }
       if (visualIcon != null && visualIcon.clickable && !visualChecked &&
        android.os.Build.VERSION.SDK_INT >= 34 && android.os.SystemClock.elapsedRealtime() >= started + 1250) {
        visualChecked = true
        val snapshot = VisibleScreen.snapshot(this@PhoneAccessibilityService)
        if (snapshot != null && snapshot.pkg == targetPackage && snapshot.buttons.isNotEmpty()) {
         val step = this
         val current = { pendingClick === step && isCurrent() }
         fun keepLooking() { if (current()) handler.postDelayed(step,200) }
         ScreenOcr.capture(this@PhoneAccessibilityService,snapshot.windowId,current,
          work = { image -> VisibleScreen.findIcons(image,snapshot).filter { it.icon == visualIcon } },
          failed = ::keepLooking,
          done = { hits ->
           if (hits.size > 1) finish("Вижу несколько значков «$label». Нажми нужный вручную.")
           else if (hits.size != 1) keepLooking()
           else handler.postDelayed({
            if (current() && android.os.SystemClock.elapsedRealtime() >= deadline) keepLooking()
            else if (current()) {
             val fresh = VisibleScreen.snapshot(this@PhoneAccessibilityService)
             if (fresh != snapshot) keepLooking()
             else ScreenOcr.capture(this@PhoneAccessibilityService,snapshot.windowId,current,
              work = { image -> VisibleScreen.findIcons(image,snapshot).filter { it.icon == visualIcon } },
              failed = ::keepLooking,
              done = { again ->
               if (android.os.SystemClock.elapsedRealtime() < deadline && again == hits &&
                VisibleScreen.snapshot(this@PhoneAccessibilityService) == snapshot &&
                VisibleScreen.tryClick(this@PhoneAccessibilityService,snapshot,hits.single().bounds, ::preClick))
                finish("Нажал значок «$label».", clicked = true)
               else if (verifiedAttempt) finish("Android не подтвердил нажатие поиска. Не повторяю и не ввожу текст.")
               else keepLooking()
              })
            }
           },420)
          })
         return
        }
       }
      }
     } finally { root.recycle() }
    }
    if (android.os.SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this, 200)
    else finish(when {
     firstOption -> "Не нашёл открытый список с доступными безопасными вариантами. Выбери нужный вручную."
     addressOption -> "Не нашёл точную подсказку адреса в открытом поиске. Выбери нужный адрес вручную."
     else -> "На экране не нашёл доступную кнопку «$label»."
    })
   }
  }
  pendingClick = click
  handler.postDelayed(click, 250)
 }

 private val visualSuggestionPending = listOf("<visual address selection pending>")
 private val addressApps = setOf("ru.yandex.taxi", "ru.yandex.yandexmaps", "ru.dublgis.dgismobile", "com.google.android.apps.maps")
 private val taxiSearchFields = setOf("поиск адреса", "введите адрес", "найти адрес или место", "поиск")
 private val destinationFields = listOf("куда", "куда едем", "куда поедем", "адрес назначения", "введите адрес назначения")

 internal fun fillAfterLaunch(targetPackage: String, labels: List<String>, value: String,
  callback: (String) -> Unit, mapRoute: Boolean = false, taxi: Boolean = false,
  isCurrent: () -> Boolean = { true }, requiredWindow: VoiceScreenWindow? = null,
  onDraftDeferred: ((VoiceScreenWindow) -> Unit)? = null, onlyWriteDraft: Boolean = false,
  afterSearch: SearchTransition? = null, submitShopSearch:Boolean=false,
  onSearchSubmitted:(()->Unit)?=null) {
  if (!isCurrent()) return
  require(labels.isNotEmpty() && labels.all(ScreenCommand::isDraftField) && value.length <= 500 && (taxi || value.isNotBlank()))
  cancelClick()
  val keys = labels.map { LocalScreenState.navigationKey(targetPackage, it) }.toSet()
  require(!submitShopSearch || (afterSearch!=null && targetPackage in setOf("ru.ozon.app.android","com.wildberries.ru") &&
   keys==setOf("поиск") && android.os.Build.VERSION.SDK_INT>=30)) { "Автопоиск недоступен. Введи запрос вручную." }
  val destinationKeys = if (taxi) keys + ScreenCommand.taxiDestinationFields else keys
  val started = android.os.SystemClock.elapsedRealtime()
  val deadline = started + if (mapRoute || taxi) 9500 else 6000
  val isDestination = taxi || keys == destinationFields.toSet()
  val trackDeferred = afterSearch == null && onDraftDeferred != null && !onlyWriteDraft && !taxi && !mapRoute && !isDestination &&
   keys.size == 1 && !DropdownCommand.blockedPackage(targetPackage)
  val unconfirmed = "Не смог подтвердить введённый текст. Проверь поле на экране. Ничего не отправил."
  fun draftStillShown(root: AccessibilityNodeInfo): Boolean {
   val field = pendingDraftField ?: return false
   return root.packageName?.toString() == targetPackage && field.windowId == root.windowId &&
    field.refresh() && field.packageName?.toString() == targetPackage &&
    field.isVisibleToUser && field.isEditable && field.isEnabled && !field.isPassword &&
    !field.isShowingHintText && field.text?.toString() == value
  }
  fun draftStillShown(): Boolean {
   val root = rootInActiveWindow ?: return false
   return try { draftStillShown(root) } finally { root.recycle() }
  }
  fun finish(message: String) {
   cancelClick()
   if (!isCurrent()) return
   notifyUser(message)
   callback(message)
  }
  val task = object : Runnable {
   var targetSeen = false
   var dismissedOffer = false
   var priorSearchField: LocalEditable? = null
   var destinationOpened = false
   var routeOpened = false
   var taxiOpened = false
   var destinationFilled = false
   var checkedScreenshot = false
   var visualDestinationWindow: Int? = null
   var typedDestinationWindow: Int? = null
   var lastTaxiSuggestion: List<String>? = null
   var taxiSuggestionClickedAt: Long? = null
   var genericFilledAt: Long? = null
   var searchSubmitted: LocalScreenTree? = null
   var submissionTime = 0L
   var genericCanChoose = false
   var genericFingerprint: List<String>? = null
   var addressOcrAttempted = false
   var addressOcrPending = false
   fun findAddress(root: AccessibilityNodeInfo): Boolean? {
    if (addressOcrPending) return null
    val job = this
    val current = {
     pendingClick === job && isCurrent() && android.os.SystemClock.elapsedRealtime() < deadline && draftStillShown()
    }
    val onVisual: ((Boolean?) -> Unit)? = if (!addressOcrAttempted &&
      android.os.SystemClock.elapsedRealtime() >= started + 1300) { result ->
     addressOcrPending = false
     if (pendingClick === job && isCurrent()) {
      if (result == false) finish("Не удалось выбрать адрес автоматически. Нажми нужную подсказку вручную.")
      else {
       if (result == true) taxiSuggestionClickedAt = android.os.SystemClock.elapsedRealtime()
       handler.postDelayed(job, 200)
      }
     }
    } else null
    val (fingerprint, clicked) = chooseTaxiSuggestion(
     root, targetPackage, value, destinationKeys, lastTaxiSuggestion, current, onVisual, deadline
    )
    if (fingerprint === visualSuggestionPending) {
     addressOcrAttempted = true
     addressOcrPending = true
    } else lastTaxiSuggestion = fingerprint
    return clicked
   }
   override fun run() {
    if (pendingClick !== this) return
    if (!isCurrent()) { cancelClick(); return }
    val root = rootInActiveWindow
    if (requiredWindow != null && root?.voiceWindow() != requiredWindow) {
     root?.recycle()
     finish(VoiceScreenGuard.CHANGED)
     return
    }
    if (root != null) {
     try {
      val pkg = root.packageName?.toString()
      if (pkg == targetPackage) {
       targetSeen = true
       val submitted = searchSubmitted
       if(submitted!=null) {
        val fresh=LocalScreenState.capture(this@PhoneAccessibilityService)
        if(fresh!=null && fresh.stamp.window.packageName==targetPackage &&
         fresh.stamp.appRevision==submitted.stamp.appRevision && !fresh.privateText && !fresh.adOrModal &&
         fresh.fingerprint!=submitted.fingerprint && fresh.labels.any { ScreenCommand.key(it).contains(ScreenCommand.key(value)) }) {
         cancelClick()
         if(isCurrent()) { if(onSearchSubmitted!=null)onSearchSubmitted() else callback("Поиск передан, экран изменился.") }
         return
        }
        if(android.os.SystemClock.elapsedRealtime()>=submissionTime+4_000) {
         finish("Поиск передан, но результаты не подтвердились. Повторять не буду.");return
        }
        handler.postDelayed(this,200);return
       }
       val draftFilledAt = genericFilledAt
       if (draftFilledAt != null) {
        if (!draftStillShown(root)) { finish(unconfirmed); return }
        if (android.os.SystemClock.elapsedRealtime() >= draftFilledAt + 1400) {
         if(submitShopSearch) {
          val field=pendingDraftField
          val fresh=LocalScreenState.capture(this@PhoneAccessibilityService)
          val action=android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
          if(field==null || fresh==null || fresh.privateText || fresh.adOrModal || !draftStillShown(root) ||
           !field.isFocused || field.actionList.none { it.id==action }) {
           finish("Запрос введён. Не могу подтвердить кнопку поиска, нажми её вручную.");return
          }
          if(!field.performAction(action)){finish("Android не подтвердил запуск поиска. Запрос не повторяю.");return}
          searchSubmitted=fresh;submissionTime=android.os.SystemClock.elapsedRealtime()
          handler.postDelayed(this,200);return
         }
         finish(if (isDestination) "Ввёл адрес назначения. Проверь подсказку и подтверди поездку сам."
          else "Ввёл текст в поле «${labels.first()}». Ничего не отправил.")
         return
        }
        if (!genericCanChoose) { handler.postDelayed(this, 200); return }
        val current = { pendingClick === this && isCurrent() && draftStillShown() }
        val (fingerprint, clicked) = if (TaxiAddressMatch.isAddressCommand(value)) {
         if (countDropdowns(root, targetPackage) != 1) null to null
         else chooseTaxiSuggestion(root, targetPackage, value, keys, genericFingerprint, current, requirePopup = true)
        } else chooseFirstDropdownOption(root, targetPackage, genericFingerprint, current, value)
        genericFingerprint = fingerprint
        if (clicked != null) {
         finish(if (clicked) "Ввёл текст и выбрал подсказку. Проверь результат. Ничего не отправил."
          else "Ввёл текст. Подсказку выбери вручную.")
         return
        }
        handler.postDelayed(this, 200)
        return
       }
       if (taxi && !taxiOpened && !destinationOpened) {
        when (findAndClick(root, targetPackage, "такси")) {
         ClickResult.CLICKED -> {
          taxiOpened = true
          if (value.isBlank()) finish("Открыл «Такси». Куда едем?")
          else handler.postDelayed(this, 250)
          return
         }
         ClickResult.AMBIGUOUS -> { finish("Нашёл несколько элементов «Такси». Открой раздел вручную."); return }
         ClickResult.NOT_READY -> Unit
        }
       }
       val alt = if (destinationOpened && taxi) destinationKeys + taxiSearchFields
        else if (destinationOpened) destinationKeys + setOf("поиск адреса", "введите адрес") else destinationKeys
       if (destinationFilled) {
        if (taxiSuggestionClickedAt == null && !draftStillShown(root)) {
         finish(unconfirmed)
         return
        }
        if (taxi && targetPackage == "ru.yandex.taxi") {
         val selectedAt = taxiSuggestionClickedAt
         if (selectedAt != null) {
          if (hasTaxiRoutePreview(root, targetPackage, value)) {
           finish("Адрес назначения выбран. Проверь маршрут в Яндекс Go. Заказ не отправлен.")
           return
          }
          if (android.os.SystemClock.elapsedRealtime() >= selectedAt + 1200) {
           finish("Нажал точную подсказку. Проверь адрес назначения в Яндекс Go. Заказ не отправлен.")
           return
          }
         } else if (typedDestinationWindow == root.windowId) {
          val clicked = findAddress(root)
          if (addressOcrPending) return
          if (clicked == false) {
           finish("Не удалось выбрать адрес автоматически. Нажми нужную подсказку вручную.")
           return
          }
          if (clicked == true) taxiSuggestionClickedAt = android.os.SystemClock.elapsedRealtime()
         }
         if (taxiSuggestionClickedAt != null || android.os.SystemClock.elapsedRealtime() < deadline) {
          handler.postDelayed(this, 250)
         } else finish("Ввёл адрес. Выбери нужный вариант на экране.")
         return
        }
        if (mapRoute && TaxiAddressMatch.isAddressLabel(value)) {
         if (typedDestinationWindow == root.windowId) {
          if (taxiSuggestionClickedAt != null) {
           finish("Нажал точную подсказку адреса. Проверь маршрут на экране.")
           return
          }
          val clicked = findAddress(root)
          if (addressOcrPending) return
          if (clicked != null) {
           finish(if (clicked) "Нажал точную подсказку адреса. Проверь маршрут на экране."
            else "Ввёл адрес. Выбери подсказку вручную.")
           return
          }
         }
         if (android.os.SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this, 250)
         else finish("Ввёл адрес. Выбери нужный вариант на экране.")
         return
        }
        when (findAndClick(root, targetPackage, ScreenCommand.key(value))) {
         ClickResult.CLICKED -> { finish("Выбрал адрес в Яндекс Картах. Проверь маршрут на экране."); return }
         ClickResult.AMBIGUOUS -> { finish("Ввёл адрес. Выбери нужный вариант на экране."); return }
         ClickResult.NOT_READY -> Unit
        }
       } else if (value.isNotBlank()) {
        var fieldAfterSearch: LocalEditable? = null
        if (afterSearch != null) {
         val fresh = LocalScreenState.capture(this@PhoneAccessibilityService)
         if (fresh != null && (fresh.stamp.appRevision != afterSearch.initial.stamp.appRevision ||
          fresh.adOrModal || fresh.privateText)) {
          finish("После поиска экран сменился или открылось постороннее окно. Текст не ввожу.")
          return
         }
         fieldAfterSearch = fresh?.let { afterSearch.select(it, keys.single()) }
         if (fieldAfterSearch == null || priorSearchField != fieldAfterSearch) {
          priorSearchField = fieldAfterSearch
          if (android.os.SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this, 200)
          else finish("После нажатия не появилось подтверждённое поле поиска. Текст не ввёл.")
          return
         }
        }
        val noPreviousDropdown = afterSearch == null && !onlyWriteDraft && !taxi && !mapRoute && !isDestination && !DropdownCommand.blockedPackage(targetPackage) &&
         countDropdowns(root, targetPackage) == 0
        when (setDraft(root, targetPackage, alt, value, taxi && destinationOpened, taxi,
         onlyWriteDraft || afterSearch != null, fieldAfterSearch) { field ->
         pendingDraftField?.recycle()
         pendingDraftField = AccessibilityNodeInfo.obtain(field)
        }) {
        DraftDispatch.ACCEPTED -> {
         if (mapRoute || taxi) {
          destinationFilled = true
          typedDestinationWindow = root.windowId
          handler.postDelayed(this, 250)
          return
         }
         genericFilledAt = android.os.SystemClock.elapsedRealtime()
         genericCanChoose = noPreviousDropdown
         handler.postDelayed(this, 250)
         return
        }
        DraftDispatch.AMBIGUOUS -> { finish("Нашёл несколько подходящих полей. Выбери нужное вручную."); return }
        DraftDispatch.UNVERIFIED -> { finish(unconfirmed); return }
        DraftDispatch.ALREADY_ENTERED -> { finish("Этот текст уже введён. Ничего не менял."); return }
        DraftDispatch.OTHER_DRAFT -> { finish("В поле уже есть другой текст. Оставил его без изменений."); return }
        DraftDispatch.NO_FIELD -> Unit
        }
       }
       if (taxi && value.isNotBlank() && !destinationFilled && !checkedScreenshot &&
        android.os.Build.VERSION.SDK_INT >= 34 && android.os.SystemClock.elapsedRealtime() - started >= 4500) {
        checkedScreenshot = true
        val expectedWindow = root.windowId
        val running = this
        try {
         ScreenOcr.read(this@PhoneAccessibilityService, { pendingClick === running && isCurrent() }) { text ->
          val words = ScreenCommand.key(text)
          if (ScreenCommand.taxiDestinationFields.any { words.contains(it) }) visualDestinationWindow = expectedWindow
         }
        } catch (_: Exception) {
         // The existing accessibility search can still complete when capture is unavailable.
        }
       }
       if (afterSearch == null && !trackDeferred && !onlyWriteDraft && requiredWindow == null && !destinationFilled && !dismissedOffer && dismissOffer(root, targetPackage)) {
        dismissedOffer = true
        handler.postDelayed(this, 250)
        return
       }
       if (!destinationFilled && isDestination && !destinationOpened) {
        for (label in destinationKeys) {
         when (findAndClick(root, targetPackage, label)) {
          ClickResult.CLICKED -> {
           destinationOpened = true
           if (value.isBlank()) { finish("Открыл выбор адреса. Куда едем?"); return }
           break
          }
          ClickResult.AMBIGUOUS -> { finish("Не могу однозначно выбрать поле «Куда»."); return }
          ClickResult.NOT_READY -> Unit
         }
        }
       }
       if (mapRoute && !destinationFilled && !destinationOpened && !routeOpened) {
        for (label in listOf("маршруты", "маршрут", "построить маршрут")) {
         when (findAndClick(root, targetPackage, label)) {
          ClickResult.CLICKED -> { routeOpened = true; break }
          ClickResult.AMBIGUOUS -> { finish("Не могу однозначно выбрать кнопку маршрутов."); return }
          ClickResult.NOT_READY -> Unit
         }
        }
       }
      } else if (targetSeen) {
       finish("Ввод отменён: приложение на экране сменилось.")
       return
      }
     } finally { root.recycle() }
    }
    if (android.os.SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this, 200)
    else if (taxiSuggestionClickedAt != null) finish("Нажал точную подсказку. Проверь адрес назначения в Яндекс Go. Заказ не отправлен.")
    else if (destinationFilled || genericFilledAt != null) finish(unconfirmed)
    else if (afterSearch != null) finish("После нажатия не появилось подтверждённое поле поиска. Текст не ввёл.")
    else if (visualDestinationWindow != null) finish("Вижу поле назначения, но Android не разрешил ввести в него адрес.")
    else {
     val window = foregroundWindow()
     val canDefer = trackDeferred && targetSeen && window?.packageName == targetPackage &&
      (requiredWindow == null || requiredWindow == window) && hasDraftAnchor(window, labels.single())
     if (canDefer && window != null) {
      onDraftDeferred?.invoke(window)
      finish("Поле «${labels.first()}» пока недоступно, текст не вводил. Когда поле станет доступно, скажи «Продолжи».")
     } else finish("Не нашёл подходящее поле «${labels.first()}». Текст не введён.")
    }
   }
  }
  pendingClick = task
  handler.postDelayed(task, 250)
 }

 private fun focusedAddressQuery(tree: AccessibilityNodeInfo, pkg: String): String? {
  val focused = tree.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
  return try {
   if (focused.packageName?.toString() != pkg || !focused.isVisibleToUser || !focused.isEditable || focused.isPassword)
    return null
   val value = focused.text?.toString().orEmpty()
   value.takeIf {
    TaxiAddressMatch.isAddressCommand(it) || (pkg in addressApps && TaxiAddressMatch.isAddressLabel(it))
   }
  } finally { focused.recycle() }
 }

 private fun countDropdowns(tree: AccessibilityNodeInfo, pkg: String): Int? {
  var visited = 0
  var count = 0
  var blocked = false
  fun walk(node: AccessibilityNodeInfo, depth: Int) {
   if (blocked || !node.isVisibleToUser || node.packageName?.toString() != pkg) return
   if (++visited > 500 || depth > 30) { blocked = true; return }
   if (listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).flatMap(String::lines)
     .any(DropdownCommand::blockingText)) { blocked = true; return }
   if (DropdownCommand.isPopup(node.className?.toString(), node.contentDescription?.toString())) count++
   for (index in 0 until node.childCount) {
    val child = node.getChild(index) ?: continue
    try { walk(child, depth + 1) } finally { child.recycle() }
   }
  }
  walk(tree, 0)
  return count.takeUnless { blocked }
 }

 /** Require a real popup, not arbitrary RecyclerView/feed buttons. Read and re-check every live row. */
 private fun chooseFirstDropdownOption(root: AccessibilityNodeInfo, pkg: String, previous: List<String>?,
  isCurrent: () -> Boolean, filledValue: String? = null): Pair<List<String>?, Boolean?> {
  data class Row(val node: AccessibilityNodeInfo, val bounds: android.graphics.Rect, val labels: List<String>)
  fun rowsIn(tree: AccessibilityNodeInfo, rows: MutableList<Row>): Boolean {
   if (countDropdowns(tree, pkg) != 1) return false
   if (filledValue != null) {
    val focused = tree.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
    val hasValue = try {
     focused.packageName?.toString() == pkg && focused.windowId == tree.windowId && focused.isEditable &&
      !focused.isPassword && focused.isVisibleToUser && !focused.isShowingHintText &&
      ScreenCommand.key(focused.text?.toString().orEmpty()) == ScreenCommand.key(filledValue)
    } finally { focused.recycle() }
    if (!hasValue) return false
   }
   var seen = 0
   var incomplete = false
   fun walk(node: AccessibilityNodeInfo, inPopup: Boolean, depth: Int) {
    if (incomplete || !node.isVisibleToUser || node.packageName?.toString() != pkg) return
    if (++seen > 500 || depth > 30) { incomplete = true; return }
    val popup = DropdownCommand.isPopup(node.className?.toString(), node.contentDescription?.toString())
    if (inPopup && !popup && node.isEnabled && !node.isEditable && !node.isPassword &&
     node.isClickable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } &&
     (node.collectionItemInfo != null || DropdownCommand.isSelectionItem(node.className?.toString()))) {
     val labels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).flatMap(String::lines)
      .map(String::trim).filter(String::isNotBlank).distinct()
     // Keep the visual order even for unlabeled or unsafe rows. Never turn second into first.
     val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
     if (!bounds.isEmpty) rows += Row(AccessibilityNodeInfo.obtain(node), bounds, labels)
     return
    }
    for (index in 0 until node.childCount) {
     val child = node.getChild(index) ?: continue
     try { walk(child, inPopup || popup, depth + 1) } finally { child.recycle() }
    }
   }
   walk(tree, false, 0)
   return !incomplete
  }
  fun first(rows: List<Row>): Row? {
   val sorted = rows.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
   val row = sorted.firstOrNull() ?: return null
   if (sorted.count { it.bounds == row.bounds } != 1) return null
   return row
  }
  fun fingerprint(row: Row): List<String> = row.labels + row.bounds.flattenToString()
  val rows = mutableListOf<Row>()
  val freshRows = mutableListOf<Row>()
  try {
   if (!isCurrent() || DropdownCommand.blockedPackage(pkg) || !rowsIn(root, rows)) return null to null
   val row = first(rows) ?: return null to null
   if (!DropdownCommand.selectableLabels(row.labels)) return null to null
   val signature = fingerprint(row)
   if (signature != previous) return signature to null
   val freshRoot = rootInActiveWindow ?: return null to null
   try {
    if (freshRoot.packageName?.toString() != pkg || freshRoot.windowId != root.windowId ||
     !rowsIn(freshRoot, freshRows)) return null to null
    val fresh = first(freshRows) ?: return null to null
    if (!DropdownCommand.selectableLabels(fresh.labels)) return null to null
    if (fresh.node != row.node || fingerprint(fresh) != signature || !isCurrent()) return null to null
    return signature to fresh.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   } finally { freshRoot.recycle() }
  } finally { rows.forEach { it.node.recycle() }; freshRows.forEach { it.node.recycle() } }
 }

 /** An address must be in a visible clickable suggestion row within the still-open destination search. */
 private fun chooseTaxiSuggestion(root: AccessibilityNodeInfo, pkg: String, query: String, destinationKeys: Set<String>,
  previous: List<String>?, isCurrent: () -> Boolean = { true },
  onVisual: ((Boolean?) -> Unit)? = null, visualDeadline: Long? = null,
  requirePopup: Boolean = false): Pair<List<String>?, Boolean?> {
  data class Row(val node: AccessibilityNodeInfo, val labels: List<String>)
  val originalWindowId = root.windowId
  fun nodeCouldBeSuggestion(node: AccessibilityNodeInfo): Boolean =
   node.collectionItemInfo != null || DropdownCommand.isSelectionItem(node.className?.toString())
  fun eligible(node: AccessibilityNodeInfo): Boolean =
   node.packageName?.toString() == pkg && node.windowId == originalWindowId &&
    node.isVisibleToUser && node.isEnabled && !node.isEditable && !node.isPassword
  fun labelsFor(row: AccessibilityNodeInfo): List<String>? {
   val labels = mutableListOf<String>()
   var count = 0
   fun walk(node: AccessibilityNodeInfo, depth: Int): Boolean {
    if (!node.isVisibleToUser) return true
    if (++count > 28 || depth > 5 || !eligible(node)) return false
    // An auxiliary clickable icon is not the row label. Skip its subtree, so a group
    // of entire rows also cannot impersonate a single suggestion.
    if (depth > 0 && node.isClickable) return true
    val current = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
     .flatMap(String::lines).map(String::trim).filter(String::isNotBlank)
    if (current.any { !ScreenCommand.isNavigationLabel(it) }) return false
    labels += current
    for (i in 0 until node.childCount) {
     val child = node.getChild(i) ?: continue
     try { if (!walk(child, depth + 1)) return false } finally { child.recycle() }
    }
    return true
   }
   if (!row.isClickable || !row.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } || !walk(row, 0)) return null
   return labels.distinct().sorted().takeIf {
    it.any(TaxiAddressMatch::isAddressLabel) ||
     (nodeCouldBeSuggestion(row) && it.isEmpty())
   }
  }
  fun collect(tree: AccessibilityNodeInfo, rows: MutableList<Row>): Boolean {
   if (requirePopup && countDropdowns(tree, pkg) != 1) return false
   val focused = tree.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
   val destinationFocused = try {
    if (focused.packageName?.toString() != pkg || focused.windowId != tree.windowId ||
     !focused.isVisibleToUser || !focused.isEditable || !focused.isFocused || focused.isPassword || !focused.isEnabled) return false
    val labeledBy = focused.labeledBy
    val labels = try { listOfNotNull(focused.hintText, focused.contentDescription, labeledBy?.text)
      .map { ScreenCommand.key(it.toString()) }
    } finally { labeledBy?.recycle() }
    if (labels.any { it.startsWith("откуда") || it.contains("посадки") || it.contains("подачи") }) return false
    val text = focused.text?.toString().orEmpty()
    TaxiAddressMatch.isSameSearchText(query, text) &&
     (labels.isEmpty() || labels.any { it in destinationKeys || it in taxiSearchFields } ||
      ScreenCommand.key(text) == ScreenCommand.key(query))
   } finally { focused.recycle() }
   if (!destinationFocused) return false
   var seen = 0
   var incomplete = false
   var checkoutVisible = false
   fun walk(node: AccessibilityNodeInfo, depth: Int) {
    if (incomplete || !node.isVisibleToUser || node.packageName?.toString() != pkg) return
    if (++seen > 500 || depth > 30) { incomplete = true; return }
    val keys = listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).flatMap(String::lines)
     .map(ScreenCommand::key)
    if (keys.any(DropdownCommand::blockingText)) checkoutVisible = true
    if (eligible(node) && node.isClickable) {
     val labels = labelsFor(node)
     if (labels != null) {
      rows += Row(AccessibilityNodeInfo.obtain(node), labels)
     }
    }
    for (i in 0 until node.childCount) {
     val child = node.getChild(i) ?: continue
     try { walk(child, depth + 1) } finally { child.recycle() }
    }
   }
   walk(tree, 0)
   return !incomplete && !checkoutVisible
  }
  fun matched(rows: List<Row>): Row? {
   val ordered = rows.mapNotNull { row ->
    val bounds = android.graphics.Rect().also(row.node::getBoundsInScreen)
    if (bounds.isEmpty) null else row to bounds
   }.sortedWith(compareBy({ it.second.top }, { it.second.left }))
   val index = TaxiAddressMatch.firstExactRow(query, ordered.map { it.first.labels }) ?: return null
   val result = ordered[index]
   if (ordered.count { it.second == result.second } != 1) return null
   return result.first
  }
  fun visualRows(rows: List<Row>): List<ScreenOcr.TaxiRow> =
   rows.mapNotNull { row ->
    val bounds = android.graphics.Rect().also(row.node::getBoundsInScreen)
    if (bounds.isEmpty) null else ScreenOcr.TaxiRow(bounds, row.labels)
   }.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
  val rows = mutableListOf<Row>()
  val freshRows = mutableListOf<Row>()
  try {
   if (!isCurrent() || DropdownCommand.blockedPackage(pkg) || !collect(root, rows)) return null to null
   val row = matched(rows)
   if (row == null) {
    if (onVisual == null || android.os.Build.VERSION.SDK_INT < 34 || pkg != "ru.yandex.taxi") return null to null
    val projection = visualRows(rows)
    // Only try OCR for blank collection items in an already verified address picker,
    // alongside address-labelled rows. OCR never creates a tappable coordinate.
    if (projection.size !in 2..8 || projection.none { it.labels.isEmpty() } ||
     projection.none { it.labels.any(TaxiAddressMatch::isAddressLabel) }) return null to null
    val windowId = root.windowId
    var visualDone = false
    val current = { !visualDone && isCurrent() }
    fun finishVisual(result: Boolean?) {
     if (visualDone) return
     visualDone = true
     onVisual(result)
    }
    // Capture helpers may suppress an expired callback. Always unblock the caller.
    val remaining = visualDeadline?.minus(android.os.SystemClock.elapsedRealtime()) ?: 3200L
    handler.postDelayed({ finishVisual(null) }, remaining.coerceIn(0, 3200))
    handler.post {
     if (!current()) { finishVisual(null); return@post }
     ScreenOcr.findTaxiRow(this, pkg, windowId, query, projection, current) { bounds ->
      if (bounds == null || !current()) { finishVisual(null); return@findTaxiRow }
      val currentRoot = rootInActiveWindow
      val liveRows = mutableListOf<Row>()
      try {
       if (currentRoot == null || currentRoot.packageName?.toString() != pkg || currentRoot.windowId != windowId ||
        !collect(currentRoot, liveRows) || visualRows(liveRows) != projection) {
        finishVisual(null)
        return@findTaxiRow
       }
       val exact = liveRows.singleOrNull { android.graphics.Rect().also(it.node::getBoundsInScreen) == bounds }
       val node = exact?.node
       if (node == null || !node.refresh() || !current() || labelsFor(node) != exact.labels ||
        android.graphics.Rect().also(node::getBoundsInScreen) != bounds) finishVisual(null)
       else finishVisual(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
      } finally { liveRows.forEach { it.node.recycle() }; currentRoot?.recycle() }
     }
    }
    return visualSuggestionPending to null
   }
   val bounds = android.graphics.Rect().also(row.node::getBoundsInScreen)
   val fingerprint = row.labels + bounds.flattenToString()
   if (previous != fingerprint) return fingerprint to null
   val current = rootInActiveWindow
   try {
    if (current == null || current.packageName?.toString() != pkg || current.windowId != root.windowId ||
     !collect(current, freshRows)) return null to null
    val fresh = matched(freshRows) ?: return null to null
    if (fresh.node != row.node || fresh.labels != row.labels ||
     !fresh.node.refresh() || labelsFor(fresh.node) != row.labels ||
     android.graphics.Rect().also(fresh.node::getBoundsInScreen) != bounds || !isCurrent()) return null to null
    return fingerprint to fresh.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   } finally { current?.recycle() }
  } finally { rows.forEach { it.node.recycle() }; freshRows.forEach { it.node.recycle() } }
 }

 /** Only report a verified selection when the same exact address and a route action are visible. */
 private fun hasTaxiRoutePreview(root: AccessibilityNodeInfo, pkg: String, query: String): Boolean {
  var count = 0
  var route = false
  var address = false
  var searching = false
  fun walk(node: AccessibilityNodeInfo, depth: Int) {
   if (++count > 300 || depth > 25 || !node.isVisibleToUser || node.packageName?.toString() != pkg) return
   val labels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
   val keys = labels.map(ScreenCommand::key)
   if (node.isEditable && node.isFocused) searching = true
   if (keys.any { it == "заказать" || it.startsWith("заказать такси") || it == "выбрать способ оплаты" }) route = true
   if (!node.isEditable && TaxiAddressMatch.uniqueRow(query, listOf(labels)) == 0) address = true
   for (i in 0 until node.childCount) {
    val child = node.getChild(i) ?: continue
    try { walk(child, depth + 1) } finally { child.recycle() }
   }
  }
  walk(root, 0)
  return count <= 300 && route && address && !searching
 }

 /** Read-only anchor: exactly one visible editable surface or unavailable EditText with the same safe label. */
 internal fun hasDraftAnchor(window: VoiceScreenWindow?, label: String): Boolean {
  if (window == null || !ScreenCommand.isDraftField(label)) return false
  val root = rootInActiveWindow ?: return false
  val expected = ScreenCommand.key(label)
  var visited = 0
  var matches = 0
  var incomplete = false
  fun scan(node: AccessibilityNodeInfo, depth: Int) {
   if (++visited > 450 || depth > 30) { incomplete = true; return }
   if (matches > 1 || !node.isVisibleToUser ||
    node.packageName?.toString() != window.packageName || node.windowId != window.windowId) return
   if (!node.isPassword && (node.isEditable || node.className?.toString()?.endsWith("EditText") == true)) {
    val linked = node.labeledBy
    try {
     val names = listOfNotNull(node.hintText, node.contentDescription, linked?.text).map { ScreenCommand.key(it.toString()) }
     if (expected in names && names.all(ScreenCommand::isDraftField)) matches++
    } finally { linked?.recycle() }
   }
   for (i in 0 until node.childCount) {
    if (matches > 1 || visited > 450) break
    val child = node.getChild(i) ?: continue
    try { scan(child, depth + 1) } finally { child.recycle() }
   }
  }
  return try {
   if (root.voiceWindow() != window) false
   else { scan(root, 0); !incomplete && matches == 1 }
  } finally { root.recycle() }
 }

 private enum class DraftDispatch { ACCEPTED, AMBIGUOUS, NO_FIELD, UNVERIFIED, ALREADY_ENTERED, OTHER_DRAFT }

 private fun setDraft(root: AccessibilityNodeInfo, targetPackage: String, labels: Set<String>, value: String,
  allowFocused: Boolean, taxi: Boolean, onlyEmpty: Boolean, expectedSearchField: LocalEditable?,
  onAccepted: (AccessibilityNodeInfo) -> Unit): DraftDispatch {
  val matches = mutableListOf<AccessibilityNodeInfo>()
  var visited = 0
  var incomplete = false
  fun collect(node: AccessibilityNodeInfo, depth: Int) {
   if (matches.size > 1 || incomplete || !node.isVisibleToUser ||
    node.packageName?.toString() != targetPackage) return
   if (++visited > 500 || depth > 30) { incomplete = true; return }
   val labeledBy = node.labeledBy
   val names = try { listOf(node.hintText, node.contentDescription, labeledBy?.text,
    node.text?.takeIf { taxi && ScreenCommand.key(it.toString()) in ScreenCommand.taxiDestinationFields }).mapNotNull {
    it?.toString()?.takeIf(String::isNotBlank)
   } } finally { labeledBy?.recycle() }
   if (node.isEditable && !node.isPassword && node.isEnabled &&
    (node.inputType and android.text.InputType.TYPE_MASK_CLASS) in setOf(android.text.InputType.TYPE_NULL, android.text.InputType.TYPE_CLASS_TEXT) &&
    node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT } &&
    (names.any { LocalScreenState.navigationKey(targetPackage, it) in labels } || (allowFocused && node.isFocused && names.isEmpty())) &&
    names.all(ScreenCommand::isDraftField) && (!taxi || names.none {
     ScreenCommand.key(it) in setOf("точка посадки", "откуда", "адрес подачи", "место посадки")
    })
   ) matches.add(AccessibilityNodeInfo.obtain(node))
   for (i in 0 until node.childCount) {
    if (matches.size > 1 || incomplete) break
    val child = node.getChild(i) ?: continue
    try { collect(child, depth + 1) } finally { child.recycle() }
   }
  }
  try {
   collect(root, 0)
   if (matches.size > 1 || incomplete) return DraftDispatch.AMBIGUOUS
   val field = matches.singleOrNull() ?: return DraftDispatch.NO_FIELD
   val foreground = rootInActiveWindow
   try {
    if (foreground == null || foreground.packageName?.toString() != targetPackage ||
     foreground.windowId != root.windowId || !field.refresh() || !field.isEditable ||
     field.isPassword || !field.isVisibleToUser || !field.isEnabled) return DraftDispatch.NO_FIELD
    if (expectedSearchField != null) {
     val liveBounds = android.graphics.Rect().apply(field::getBoundsInScreen)
     if (LocalScreenState.id(field) != expectedSearchField.id || liveBounds != expectedSearchField.bounds ||
      LocalScreenState.fieldNames(field) != expectedSearchField.hint || !field.isFocused) return DraftDispatch.NO_FIELD
    }
    // For a resumed operation, leave any text the user entered after the original pause intact.
    val existing = if (!field.isShowingHintText) field.text?.toString().orEmpty() else ""
    if (onlyEmpty && existing.isNotEmpty())
     return if (existing == value) DraftDispatch.ALREADY_ENTERED else DraftDispatch.OTHER_DRAFT
    val args = android.os.Bundle().apply {
     putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
    }
    // A failed/unknown Android acknowledgement is still an attempted dispatch. Never retry it.
    val accepted = runCatching { field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
    if (!accepted) return DraftDispatch.UNVERIFIED
    onAccepted(field)
    return DraftDispatch.ACCEPTED
   } finally { foreground?.recycle() }
  } finally { matches.forEach { it.recycle() } }
 }

 private fun dismissOffer(root: AccessibilityNodeInfo, pkg: String): Boolean {
  var visited = 0
  fun dismiss(node: AccessibilityNodeInfo, depth: Int): Boolean {
   if (++visited > 300 || depth > 20 || !node.isVisibleToUser || node.packageName?.toString() != pkg) return false
   val pane = if (android.os.Build.VERSION.SDK_INT >= 28) node.paneTitle?.toString().orEmpty() else ""
   val label = listOf(node.text, node.contentDescription, pane).joinToString(" ") { it?.toString().orEmpty() }
   if (Regex("реклам|акци|спецпредлож|промо").containsMatchIn(ScreenCommand.key(label))) {
    for (name in listOf("закрыть рекламу", "закрыть предложение", "закрыть", "пропустить", "позже")) {
     when (findAndClick(node, pkg, name)) {
      ClickResult.CLICKED -> return true
      ClickResult.AMBIGUOUS -> return false
      ClickResult.NOT_READY -> Unit
     }
    }
   }
   for (index in 0 until node.childCount) {
    if (visited >= 300) break
    val child = node.getChild(index) ?: continue
    try { if (dismiss(child, depth + 1)) return true } finally { child.recycle() }
   }
   return false
  }
  return dismiss(root, 0)
 }

 private enum class ClickResult { CLICKED, AMBIGUOUS, NOT_READY }

 /** Traverse only the foreground application's visible node tree. Never export its contents. */
 private fun findAndClick(root: AccessibilityNodeInfo, targetPackage: String, label: String,
  beforeClick: () -> Boolean = { true }): ClickResult {
  fun scan(tree: AccessibilityNodeInfo, matches: MutableList<AccessibilityNodeInfo>): Boolean {
   var visited = 0
   var incomplete = false
   fun collect(node: AccessibilityNodeInfo, depth: Int) {
     if (matches.size >= 2 || !node.isVisibleToUser) return
     if (++visited > 500 || depth > 30) { incomplete = true; return }
     if (node.packageName?.toString() != targetPackage) return
     val named = !node.isPassword && !node.isEditable && listOf(node.text, node.contentDescription).any {
      it != null && LocalScreenState.navigationKey(targetPackage, it.toString()) == label
     }
     if (named) {
      var button: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
      var levels = 0
      while (button != null && !button.isClickable && levels++ < 4) {
       val parent = button.parent
       button.recycle()
       button = parent
      }
      if (button != null) {
       if (button.isClickable && button.isEnabled && button.isVisibleToUser && !button.isEditable &&
        !button.isPassword && button.packageName?.toString() == targetPackage &&
        listOfNotNull(button.text, button.contentDescription).all {
         it.isBlank() || ScreenCommand.isNavigationLabel(it.toString())
        } && matches.none { it == button }) matches.add(button)
       else button.recycle()
      }
     }
     for (i in 0 until node.childCount) {
      if (matches.size >= 2 || incomplete) break
      val child = node.getChild(i) ?: continue
      try { collect(child, depth + 1) } finally { child.recycle() }
     }
    }
   collect(tree, 0)
   return !incomplete && matches.size <= 1
  }
  val matches = mutableListOf<AccessibilityNodeInfo>()
  val freshMatches = mutableListOf<AccessibilityNodeInfo>()
  try {
   if (!scan(root, matches)) return ClickResult.AMBIGUOUS
   val button = matches.singleOrNull() ?: return ClickResult.NOT_READY
   // A recycled list item can retain its node ID but gain a different label. Re-match on the live tree.
   val foreground = rootInActiveWindow
   try {
    if (foreground == null || foreground.packageName?.toString() != targetPackage || foreground.windowId != root.windowId) return ClickResult.NOT_READY
    if (!scan(foreground, freshMatches)) return ClickResult.AMBIGUOUS
    val current = freshMatches.singleOrNull() ?: return ClickResult.NOT_READY
    if (current != button || !beforeClick()) return ClickResult.NOT_READY
    return if (runCatching { current.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false))
     ClickResult.CLICKED else ClickResult.NOT_READY
   } finally { foreground?.recycle() }
  } finally { matches.forEach { it.recycle() }; freshMatches.forEach { it.recycle() } }
 }

 private fun notifyUser(message: String) {
  android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
 }
 fun goBack() { performGlobalAction(GLOBAL_ACTION_BACK) }
 fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }
 /** Read at most three screens of result cards. The card must contain product, exact ₽ price and rating together. */
 internal fun collectShopResults(pkg:String,goal:ShopGoal,isCurrent:()->Boolean,progress:(String)->Unit,done:(String)->Unit){
  if(pkg !in setOf("ru.ozon.app.android","com.wildberries.ru")){done("Не поддерживаемый магазин.");return}
  val found=linkedMapOf<String,ShopCard>()
  var screens=0
  fun finish(){
   if(!isCurrent())return
   if(found.isEmpty())done("Не удалось подтвердить подходящие карточки по видимым цене и рейтингу. Проверь результаты на экране.")
   else done("Подтверждённые видимые карточки (не весь каталог):\n"+found.values.take(3).joinToString("\n"){ "${it.title}: ${it.price} ₽, рейтинг ${it.rating}" })
  }
  fun scan(){
   if(!isCurrent())return
   val screen=LocalScreenState.capture(this)
   val root=rootInActiveWindow
   if(screen==null || root==null || screen.stamp.window.packageName!=pkg || screen.privateText || screen.adOrModal){root?.recycle();finish();return}
   progress("Проверяю видимые карточки: экран ${screens+1} из 3")
   try{
    var visited=0
    data class CardLabels(val labels:Set<String>,val complete:Boolean)
    fun walk(node:AccessibilityNodeInfo,depth:Int):CardLabels{
     if(++visited>600 || depth>25)return CardLabels(emptySet(),false)
     if(!node.isVisibleToUser || node.isPassword || node.packageName?.toString()!=pkg || node.windowId!=root.windowId)
      return CardLabels(emptySet(),true)
     val labels=linkedSetOf<String>()
     var complete=true
     listOfNotNull(node.text,node.contentDescription).map{it.toString().trim()}.filter(String::isNotBlank).forEach{
      if(it.length>180)complete=false else labels.add(it)
     }
     for(i in 0 until node.childCount){
      val child=node.getChild(i)
      if(child==null){complete=false;continue}
      val result=try{walk(child,depth+1)}finally{child.recycle()}
      if(!result.complete)complete=false
      if(labels.size<=10)labels.addAll(result.labels.take(11))
      if(labels.size>10)complete=false
     }
     val bounds=android.graphics.Rect().apply(node::getBoundsInScreen)
     // Do not combine siblings, truncated feeds, or unrelated window labels.
     if(complete && !node.isEditable && (node.isClickable||node.collectionItemInfo!=null) &&
      !bounds.isEmpty && screen.frame.contains(bounds)) {
      ShopCard.fromLabels(labels.toList())?.takeIf(goal::matches)?.let{card->
       if(found.size<20)found.putIfAbsent(card.title+"|"+card.price,card)
      }
     }
     return CardLabels(labels.take(11).toSet(),complete)
    }
    walk(root,0)
   }finally{root.recycle()}
   screens++
   if(found.size>=3 || screens>=3){finish();return}
   scrollVerified(true,screen.stamp.window,isCurrent){moved,_->if(moved)scan()else finish()}
  }
  scan()
 }

 /** Scroll only one unambiguous visible container, then verify changed screen. No repeat on unknown result. */
 internal fun scrollVerified(down: Boolean, window: VoiceScreenWindow, isCurrent: () -> Boolean,
  callback: (Boolean,String) -> Unit) = scrollActionVerified(
   if(down)AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,window,isCurrent,callback)
 internal fun scrollActionVerified(action:Int, window:VoiceScreenWindow,isCurrent:()->Boolean,callback:(Boolean,String)->Unit){
  require(action in setOf(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
   AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id,AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id))
  cancelClick()
  val before = LocalScreenState.capture(this)
  if (before == null || before.stamp.window != window || before.privateText || before.adOrModal) {
   callback(false,"Экран не подтверждён для прокрутки."); return
  }
  val root = rootInActiveWindow ?: run { callback(false,"Экран недоступен.");return }
  val nodes = mutableListOf<AccessibilityNodeInfo>()
  var seen = 0
  fun collect(node: AccessibilityNodeInfo, depth: Int) {
   if (++seen > 500 || depth > 30 || nodes.size > 1 || !node.isVisibleToUser ||
    node.packageName?.toString() != window.packageName || node.windowId != window.windowId) return
   if(node.isScrollable && node.isEnabled && node.actionList.any { it.id == action }) nodes.add(AccessibilityNodeInfo.obtain(node))
   for(i in 0 until node.childCount) { val c=node.getChild(i)?:continue;try{collect(c,depth+1)}finally{c.recycle()} }
  }
  val dispatched = try {
   collect(root,0)
   val node=nodes.singleOrNull()
   seen<=500 && node!=null && isCurrent() && foregroundWindow()==window && node.refresh() &&
    node.isVisibleToUser && node.isEnabled && node.performAction(action)
  } finally {root.recycle();nodes.forEach { it.recycle() }}
  if(!dispatched){callback(false,"Нет одного подходящего прокручиваемого элемента или Android отклонил действие.");return}
  val deadline=android.os.SystemClock.elapsedRealtime()+2_500
  val poll=object:Runnable {
   override fun run() {
    if(pendingClick!==this || !isCurrent()){cancelClick();return}
    val current=LocalScreenState.capture(this@PhoneAccessibilityService)
    if(foregroundWindow()!=window || current?.privateText==true || current?.adOrModal==true) {
     cancelClick();callback(false,"Окно изменилось; прокрутка не подтверждена.");return
    }
    if(current!=null && current.fingerprint!=before.fingerprint && current.stamp.screenRevision>before.stamp.screenRevision) {
     cancelClick();callback(true,"Прокрутка подтверждена");return
    }
    if(android.os.SystemClock.elapsedRealtime()>=deadline) {cancelClick();callback(false,"Изменение не подтверждено. Повторять не буду.");return}
    handler.postDelayed(this,200)
   }
  }
  pendingClick=poll;handler.postDelayed(poll,200)
 }

 fun scroll(down: Boolean) {
  val root = rootInActiveWindow ?: throw IllegalStateException("Экран недоступен")
  val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
  try {
   if (!scrollNode(root, action)) throw IllegalStateException("Не найден прокручиваемый элемент")
  } finally { root.recycle() }
 }
 private fun scrollNode(node: AccessibilityNodeInfo, action: Int): Boolean {
  if (node.isScrollable && node.performAction(action)) return true
  for (i in 0 until node.childCount) {
   val child = node.getChild(i) ?: continue
   try { if (scrollNode(child, action)) return true }
   finally { child.recycle() }
  }
  return false
 }
}
