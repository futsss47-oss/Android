package com.example.aiphoneassistant

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.concurrent.thread

/** One user-selected app. DeepSeek sees the goal and a bounded list of filtered labels only with explicit opt-in.
 * Only a separate, reviewed vision request can transmit a screenshot.
 */
internal class AdaptiveNavigation(
 private val service: PhoneAccessibilityService,
 private val app: PhoneActions.InstalledApp,
 private val goal: String,
 private val allowLocalVision: Boolean,
 private val progress: (String) -> Unit,
 private val done: (String) -> Unit,
 private val allowPlanner: Boolean,
 private val planForReplay: ((String, DialogueRequest) -> VoicePlan)? = null,
 private val onGoalReached: ((List<String>) -> Unit)? = null,
 private val learnedRoute: LearnedRoute? = null,
 agentGoal:AgentGoal?=null,
 private val ownerCurrent:()->Boolean={true}
) {
 private data class VisionProof(val icons: VisibleScreen.Snapshot, val text: VisibleScreen.Snapshot,
  val hits: List<ScreenOcr.NavigationHit>)
 private data class Target(val label: String, val named: LocalControl? = null, val visual: ScreenOcr.NavigationHit? = null){
  val option=ScreenOption(named?.path ?: checkNotNull(visual).bounds.toShortString(),label,named?.navigation==true)
 }
 private val pkg = app.component.packageName
 private val task = if(agentGoal==null) NavigationTask.parse(goal) else null
 private val destination get() = task?.active?.button
 private val search get() = task?.active?.find
 private var pages = 0
 private val seenPages = mutableSetOf<List<SearchItem>>()
 private val startedInGuideMode = service.guideOnly()
 private val main = Handler(Looper.getMainLooper())
 private val agent:AgentSearch?=agentGoal?.let { AgentSearch(service,pkg,it,main,::current,::finish) }
 private var live = true
 private var request: DialogueRequest? = null
 private val visited = mutableSetOf<String>()
 private val reports = mutableListOf<String>()
 private var replans = 0
 private var requests = 0
 private val sessionVersion=PlannerSession()
 private val budget:Long=if(agentGoal==null) 75_000L else 180_000L
 private val deadline = SystemClock.elapsedRealtime() + budget
 private fun current() = live && ownerCurrent() && PhoneAccessibilityService.instance === service && SystemClock.elapsedRealtime() < deadline
 private fun checkRoute(): Boolean {
  val route = learnedRoute ?: return true
  if (route.packageName == pkg && !allowPlanner && goal == route.steps.joinToString(" → ") &&
   LearnedRouteIntegration.canReplay(service,route)) return true
  finish("Маршрут удалён, изменён или версия приложения больше не совпадает. Повтор остановлен.")
  return false
 }
 fun cancel() { finish("Задача остановлена. Автоповтора нет.") }
 private fun finish(message: String) {
  if (!live) return
  live = false
  agent?.close(message)
  request?.cancel()?.let { c -> thread(name = "cancel-adaptive") { c.disconnect() } }
  request = null
  main.removeCallbacksAndMessages(null)
  val remaining = if (task != null && task.steps.size > 1 && !message.startsWith("Переход завершён") && !message.startsWith("Выделил совпадение")) listOf("Остановка · " + task.status) else emptyList()
  done((reports + remaining + message).joinToString("\n"))
 }
 fun start() {
  if (!current()) {finish("Задача устарела.");return}
  if(!checkRoute()) return
  agent?.log("start")
  if (!ScreenCommand.isNavigationLabel(goal) || goal.length !in 3..240) {
   finish("Цель требует ручного действия или уточнения."); return
  }
  if (agent==null && task == null && NavigationTask.compound(goal)) { finish("Не удалось разобрать весь маршрут. Ничего не открывал."); return }
  if (agent==null && !allowPlanner && destination == null && search == null) {
   finish("Для локального перехода назови одну кнопку навигации."); return
  }
  if (pkg == service.packageName || DropdownCommand.blockedPackage(pkg)) { finish("Это приложение не допускает автономную навигацию."); return }
  main.postDelayed({ finish("Лимит времени достигнут.") },budget)
  runCatching { if (!service.isForeground(pkg)) PhoneActions(service).launchApp(app) }.onFailure {
   finish("Не удалось открыть приложение."); return
  }
  val until = SystemClock.elapsedRealtime() + 6_000
  main.post(object : Runnable {
   override fun run() {
    if (!current()) { finish("Служба недоступна."); return }
    if (service.isForeground(pkg)) {
     if (allowLocalVision && Build.VERSION.SDK_INT >= 34) {
      // Accessibility layout can arrive before the new activity's pixels reach the compositor.
      // Delay only this first observation; package, frame and node evidence are acquired afterwards.
      main.postDelayed({ observe() },450)
     } else observe()
    } else if (SystemClock.elapsedRealtime() < until) main.postDelayed(this,200)
    else finish("Открытие приложения не подтверждено.")
   }
  })
 }

 private fun observe(expected: LocalScreenTree? = null) {
  if (!current()) { finish("Служба отключилась или истёк лимит."); return }
  if (!checkRoute()) return
  val limit=reports.size >= NavigationRecovery.MAX_TRANSITIONS || requests >= NavigationRecovery.MAX_REQUESTS
  if (limit && agent==null) {
   finish("Лимит переходов или запросов. Проверь текущий экран."); return
  }
  val before = LocalScreenState.capture(service)
  if (before == null || !NavigationTransition.safe(before, pkg) || (expected != null && !LocalScreenState.sameActionable(expected,before))) {
   finish("Экран изменился, содержит чувствительные элементы или недоступен. Действия остановлены."); return
  }
  agent?.let { session ->
   session.log("observe",before)
   if(before.fingerprint in visited){finish("Экран уже встречался. Останавливаюсь.");return}
   if(service.guideOnly() || startedInGuideMode) { finish("В режиме подсказок ввод отключён.");return }
   if(session.handle(before,verifyOnly=limit)) return
   if(limit){finish("Лимит переходов или запросов. Проверь текущий экран.");return}
   if(before.agentControls.any { session.planner.matches(it.label) }){
    visited.add(before.fingerprint)
    plan(before,null);return
   }
  }
  if (!visited.add(before.fingerprint)) { finish("Экран уже встречался. Не повторяю переход."); return }
  if(agent==null) task?.let { progress(it.status) }
  search?.let { findItem(before, it); return }
  if (allowLocalVision && Build.VERSION.SDK_INT >= 34) {
   agent?.log("ocr_icons")
   progress("Проверяю кнопки на телефоне")
   scan(before,
    failed = {
     // Protected or unobservable pixels are not authorization for a different action.
     agent?.log("vision_unavailable")
     finish("Снимок окна недоступен или небезопасен. Нажатия не было.")
    },
    changed = { recover(before) },
    success = { proof -> plan(before,proof) })
  } else plan(before,null)
 }

 private fun findItem(before: LocalScreenTree, query:String) {
  val ranked = before.items.groupBy { ElementSearch.score(query,it.names,it.id) }
  val best = ranked.keys.maxOrNull() ?: 0
  if (best > 0) {
   val hit = ranked[best]?.singleOrNull()
   if (hit == null) { finish("Есть несколько совпадений. Выбери вручную."); return }
   val fresh = LocalScreenState.capture(service)
   if (fresh == null || !LocalScreenState.sameActionable(before,fresh) || fresh.items != before.items)
    finish("Экран изменился, подсветка отменена.")
   else if (service.highlightControl(hit.bounds)) finish("Выделил совпадение для «$query». Ничего не нажимал.")
   else finish("Не удалось показать рамку.")
   return
  }
  scrollToNext(before)
 }

 private fun scrollToNext(before:LocalScreenTree) {
  if (startedInGuideMode || service.guideOnly()) { finish("В режиме подсказок не прокручиваю."); return }
  if (pages >= 4 || before.forward != 1 || !seenPages.add(before.items)) {
   finish("Поиск остановлен. Дальше нет однозначной прокрутки, список повторился или достигнут лимит."); return
  }
  val fresh = LocalScreenState.capture(service)
  if (fresh == null || !LocalScreenState.sameActionable(before,fresh) || fresh.forward != 1) {
   recover(before); return
  }
  agent?.markScroll()
  pages++
  progress("Поиск · прокрутка $pages из 4")
  service.scrollVerified(true, before.stamp.window, ::current) { ok, _ ->
   if (!current()) return@scrollVerified
   if (!ok) { finish("Прокрутка не подтверждена. Не повторяю."); return@scrollVerified }
   NavigationTransition.observe(service,main,before,::current,::finish, scrolling = true) { observe(it) }
  }
 }

 private fun scan(before: LocalScreenTree, failed: () -> Unit, changed: () -> Unit,
  success: (VisionProof) -> Unit) {
  if (!current()) return
  if (LocalScreenState.capture(service)?.let { LocalScreenState.sameActionable(before,it) } != true) {
   changed(); return
  }
  val icons = VisibleScreen.snapshot(service)
  val text = VisibleScreen.snapshot(service,wide = true)
  if (icons == null || text == null || icons.pkg != pkg || text.pkg != pkg ||
   icons.windowId != before.stamp.window.windowId || text.windowId != icons.windowId ||
   icons.bounds != before.frame || text.bounds != icons.bounds) { failed(); return }
  if (icons.buttons.isEmpty() && text.buttons.isEmpty()) {
   success(VisionProof(icons,text,emptyList())); return
  }
  ScreenOcr.capture(service,icons.windowId,::current,
   work = { image -> ScreenOcr.navigationHits(service,image,icons,text,dynamic=agent!=null) },
   failed = { if (current()) failed() },
   done = { hits ->
    val after = LocalScreenState.capture(service)
    if (after == null || !LocalScreenState.sameActionable(before,after)) changed()
    else if (hits == null || VisibleScreen.snapshot(service) != icons || VisibleScreen.snapshot(service,wide = true) != text) failed()
    else success(VisionProof(icons,text,hits))
   })
 }

 private fun key(raw: String) = NavigationGoal.controlKey(LocalScreenState.navigationKey(pkg,raw))

 private fun plan(before: LocalScreenTree, proof: VisionProof?) {
  if (!current()) return
  if(agent!=null && service.guideOnly()){finish("Режим подсказок. Действия остановлены.");return}
  val named = (if(agent==null) before.controls else before.agentControls).map { Target(it.label,named = it) }
  val visual = proof?.hits.orEmpty().map { Target(it.label,visual = it) }
  if(agent!=null){
   val planner=agent.planner
   val candidates=named+visual
   val decision=planner.decide(before.fingerprint,candidates.map { it.option },agent.preferMenu())
   val chosen=decision.chosen
   if(chosen!=null && planner.matches(chosen.label)){
    val target=candidates.single { it.option==chosen }
    dispatch(before,proof,target)
    return
   }
   val model=service.getSharedPreferences("ai_proxy",Context.MODE_PRIVATE)
   val configured=planForReplay!=null || (!model.getString("url","").isNullOrBlank() && !model.getString("token","").isNullOrBlank())
   if(allowPlanner && configured && !decision.ambiguous){
    val menu=PlanningMenu.create(planner.aim,decision.remaining.filter { candidate->
     candidates.none { it.option.id==candidate.id && it.visual!=null }
    })
    if(menu.options.isNotEmpty()){
     val selected=menu.options.map { item->candidates.single { it.option==item } }
     requestStep(before,proof,selected,planner.aim,"",menu)
     return
    }
   }
   if(chosen!=null){
    val target=candidates.single { it.option==chosen }
    chooseIntermediate(before,proof,target)
    return
   }
   val ambiguous=decision.ambiguous
   if(!ambiguous && before.forward==1 && pages<4 && before.items !in seenPages){
    scrollToNext(before);return
   }
   if(!allowLocalVision){finish("Нет однозначного перехода. Анализ снимка отключён.");return}
   agent.log(if(ambiguous)"ambiguous_local" else "local_exhausted")
   agent.offerReview(before,::resumeVision)
   return
  }
  val choices = (named + visual).groupBy { key(it.label) }
  // Prefer an exact local destination even if a model is available. Do not select
  // a different button to work around an ambiguous destination.
  val destination = this.destination
  if (destination != null) {
   if (destination == "Поиск" && before.edits.any { it.focused && it.hint.any(LocalScreenState::isSearchLabel) }) {
    finish("Поле поиска уже в фокусе. Ничего не нажимал."); return
   }
   val matches = choices[key(destination)].orEmpty()
   if (matches.size > 1) { finish("Несколько кнопок «$destination». Выбери нужную вручную."); return }
   if (matches.size == 1) {
    progress("Проверяю «$destination» на телефоне")
    dispatch(before, proof, matches.single())
    return
   }
  }
  if (learnedRoute == null && destination != null && before.forward == 1 && pages < 4 && !service.guideOnly() && !startedInGuideMode) {
   scrollToNext(before); return
  }
  if (!allowPlanner) {
   finish("Кнопка «$destination» недоступна на этом экране. DeepSeek не вызывался."); return
  }
  val unique = choices.values.mapNotNull { it.singleOrNull() }
   .filter { it.label.length <= 40 }.take(8)
  if (unique.isEmpty()) { finish("Однозначных безопасных кнопок нет. Проверь экран."); return }
  val aim = destination ?: goal
  val past = task?.history?.joinToString(" → ").orEmpty()
  requestStep(before,proof,unique,aim,past)
 }

 private fun chooseIntermediate(before:LocalScreenTree,proof:VisionProof?,target:Target){
  val item=target.option
  if(item.navigation || item.key in setOf("поиск","меню","каталог","настройки","оформление")){
   dispatch(before,proof,target)
   return
  }
  // An inferred, unclassified action can have side effects. Confirmation is single use.
  var pending=true
  agent?.log("verify_intermediate")
  val shown=service.verifyTransition(item.label,{
   if(pending && current()){
    pending=false
    service.hideReviewOffer()
    val fresh=LocalScreenState.capture(service)
    if(fresh==null || !LocalScreenState.sameActionable(before,fresh) || service.guideOnly())
     finish("Экран изменился, действие отменено.")
    else{
     progress("Продолжаю переход")
     dispatch(before,proof,target)
    }
   }
  },{if(pending){pending=false;cancel()}})
  if(!shown) finish("Не удалось показать подтверждение. Ничего не нажимал.")
 }

 private fun requestStep(before:LocalScreenTree,proof:VisionProof?,unique:List<Target>,aim:String,past:String,menu:PlanningMenu?=null){
  agent?.log("planner_request")
  val prompt = menu?.prompt ?: ("Цель: $aim. Уже пройдено: $past. На текущем экране видимы только разрешённые кнопки навигации: " +
   unique.joinToString(" | ") { it.label } + ". Выбери одну следующую кнопку или уточни. Не сочиняй результат.").take(500)
  val prefs = service.getSharedPreferences("ai_proxy",Context.MODE_PRIVATE)
  val url = prefs.getString("url","").orEmpty()
  val token = prefs.getString("token","").orEmpty()
  if (planForReplay == null && (url.isBlank() || token.isBlank())) { finish("DeepSeek не настроен. Нажатия не было."); return }
  val call = DialogueRequest(if(menu!=null && url.trim().trimEnd('/').equals("https://ai-phone-assistant.futsss47.workers.dev",true))sessionVersion else null)
  request = call
  requests++
  progress("Автономная навигация · шаг ${reports.size+1}/5")
  thread(name = "adaptive-next-step") {
   val result = runCatching { planForReplay?.invoke(prompt,call) ?:
    DeepSeekClient.plan(url,token,prompt,emptyList(),VoiceCatalog(listOf(app),0),call) }
   main.post {
    if (!current() || request !== call) return@post
    request = null
    sessionVersion.version?.let { agent?.log("planner_version_$it") }
    val plan = result.getOrElse {
     agent?.log("planner_error")
     finish("Модель не предложила допустимый шаг: " + PlanDiagnostics.failure(it)); return@post
    }
    if(agent!=null){
     val fresh=LocalScreenState.capture(service)
     if(fresh==null || !LocalScreenState.sameActionable(before,fresh)){
      agent.log("planner_screen_changed");recover(before);return@post
     }
    }
    if(plan.action=="reply" && agent!=null && allowLocalVision){
     agent.log("planner_unsure")
     agent.offerReview(before,::resumeVision)
     return@post
    }
    if (plan.action != "click" || plan.app?.component != app.component) {
     agent?.log("planner_refused")
     finish("Допустимый следующий переход не подтверждён. Нажатия не было."); return@post
    }
    val target = if(menu==null) unique.singleOrNull { key(it.label) == key(plan.target) }
     else menu.resolve(plan.target)?.let { option->unique.singleOrNull { it.option==option } }
    if (target == null) { finish("Модель не выбрала единственную предложенную кнопку. Нажатия не было."); return@post }
    agent?.log("planner_validated")
    if(agent!=null) chooseIntermediate(before,proof,target) else dispatch(before, proof, target)
   }
  }
 }

 private fun guide(before: LocalScreenTree, bounds: android.graphics.Rect, label: String): Boolean {
  if (!startedInGuideMode && !service.guideOnly()) return false
  if (LocalScreenState.capture(service)?.let { LocalScreenState.sameActionable(before, it) } != true)
   finish("Экран изменился. Подсказка отменена.")
  else if (service.highlightControl(bounds)) finish("Выделил «$label». Ничего не нажимал.")
  else finish("Не удалось показать рамку. Ничего не нажимал.")
  return true
 }

 private fun resumeVision(tree:LocalScreenTree,named:LocalControl?,visual:VisibleScreen.Snapshot?,bounds:android.graphics.Rect){
  val session=agent ?: return
  if(!current() || service.guideOnly()){
   finish("Подсказка устарела. Ничего не нажимал.");return
  }
  progress("Элемент перепроверен. Продолжаю")
  if(named!=null){
   dispatch(tree,null,Target(named.label,named=named));return
  }
  if(visual==null || !session.attempt(tree,bounds.toShortString(),"")){
   finish("Не удалось подтвердить новую кнопку.");return
  }
  val result=runCatching {
   VisibleScreen.dispatchClick(service,visual,bounds){
    current() && !service.guideOnly() &&
     LocalScreenState.capture(service)?.let { LocalScreenState.sameActionable(tree,it) }==true
   }
  }.getOrDefault(NavigationDispatch.UNCERTAIN)
  handleDispatch(tree,"",result)
 }

 private fun dispatch(before: LocalScreenTree, proof: VisionProof?, target: Target) {
  if (!current() || !checkRoute()) return
  if(agent!=null && service.guideOnly()){finish("Включён режим подсказок.");return}
  if(agent?.attempt(before,target.option.id,target.label)==false){finish("Путь уже проверен. Не повторяю действие.");return}
  val control = target.named
  val hit = target.visual
  if (control != null) {
   if (guide(before, control.bounds, target.label)) return
   val dispatch = runCatching { LocalScreenState.dispatchNamed(service,before,control,agent!=null) }
    .getOrDefault(NavigationDispatch.UNCERTAIN)
   handleDispatch(before,target.label,dispatch)
  } else if (hit != null && proof != null) {
   // Android limits the frequency of accessibility screenshots. Even a very fast planner
   // must take a genuinely new frame, not reuse pixels or treat a throttled capture as proof.
   main.postDelayed({
    if (!current()) return@postDelayed
    scan(before,
    failed = { finish("Не удалось повторно подтвердить значок или текст. Нажатия не было.") },
    changed = { recover(before) },
    success = { again ->
     if (again != proof) { finish("Положение или вид кнопки изменились. Нажатия не было."); return@scan }
     if (guide(before, hit.bounds, target.label)) return@scan
     val boundsProof = if (hit.wide) proof.text else proof.icons
     val dispatch = runCatching {
      VisibleScreen.dispatchClick(service,boundsProof,hit.bounds) {
       current() && checkRoute() && LocalScreenState.capture(service)?.let { LocalScreenState.sameActionable(before,it) } == true
      }
     }.getOrDefault(NavigationDispatch.UNCERTAIN)
     handleDispatch(before,target.label,dispatch)
    })
   }, 400)
  } else finish("Доказательство выбранной кнопки потеряно. Нажатия не было.")
 }

 private fun handleDispatch(before: LocalScreenTree,label: String,dispatch: NavigationDispatch) = when (dispatch) {
  NavigationDispatch.NOT_DISPATCHED -> {
   val fresh=LocalScreenState.capture(service)
   if(agent!=null && fresh!=null && current() && LocalScreenState.sameActionable(before,fresh) &&
      replans<NavigationRecovery.MAX_REPLANS){
    // No action reached Android. Exclude the rejected candidate and plan again on the same screen.
    replans++
    agent.log("replan_excluding_rejected",fresh)
    main.post { if(current()) plan(fresh,null) }
   } else recover(before)
  }
  NavigationDispatch.DISPATCHED -> waitForChange(before,label)
  NavigationDispatch.UNCERTAIN -> finish("Android не подтвердил нажатие. Повторять или продолжать опасно.")
 }

 // This path is reachable only before any action could have been dispatched for this step.
 private fun recover(before: LocalScreenTree) {
  if (!current()) return
  val first = LocalScreenState.capture(service)
  if (first == null || !NavigationRecovery.canReplan(NavigationDispatch.NOT_DISPATCHED,replans,
   NavigationTransition.sameWindow(before,first),before.fingerprint,first.fingerprint,visited)) {
   finish("Проверка кнопки не прошла. Безопасного нового экрана нет; ничего не повторяю."); return
  }
  agent?.log("replan")
  replans++
  progress("Экран изменился. Перепроверяю перед новым планом")
  main.postDelayed({
   if (!current()) return@postDelayed
   val again = LocalScreenState.capture(service)
   if (again == null || !LocalScreenState.sameActionable(first,again) || !NavigationTransition.sameWindow(before,again)) {
    finish("Экран продолжает меняться. Нажатия не было.")
   } else observe(again)
  },350)
 }

 private fun waitForChange(before: LocalScreenTree, label: String) {
  agent?.log("dispatched")
  if(agent?.clicked(label,before)==true) return
  NavigationTransition.observe(service, main, before, ::current, ::finish,withinApp=agent!=null) { after ->
   reports += if(agent==null) "${reports.size+1}. Переход по кнопке «$label» подтверждён" else "Шаг ${reports.size+1} · экран изменился"
   // This is the last action requested. Never plan another click after it,
   // even at the step limit or if the new screen has other allowed buttons.
   if(agent!=null){observe(after);return@observe}
   val reached = task?.verified(if (key(label) == "поиск") "Поиск" else label) == true
   seenPages.clear()
   if (reached) {
    if (!checkRoute()) return@observe
    // Deliver typed evidence only after every requested transition was observed.
    // No OK path for partial, guide-only, ambiguous or timed-out actions.
    // The durable format is click-only. Never offer an incomplete route if reaching
    // this goal also required a scroll (pages is monotonic for the entire task).
    if (learnedRoute == null && pages == 0) task?.history?.toList()?.let { onGoalReached?.invoke(it) }
    val note = if (onGoalReached != null && pages > 0)
     " Этот маршрут не предложен для сохранения: потребовалась прокрутка, её повтор пока не поддерживается." else ""
    finish("Переход завершён. Больше ничего не нажимаю." + note)
   } else observe(after)
  }
 }
}
