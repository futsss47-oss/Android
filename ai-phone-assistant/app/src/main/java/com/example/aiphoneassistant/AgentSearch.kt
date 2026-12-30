package com.example.aiphoneassistant

import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node
import org.json.JSONArray
import org.json.JSONObject

/** All callbacks run on the navigation handler. Only fixed event identifiers and counts leave memory. */
internal class AgentSearch(
 private val service:PhoneAccessibilityService,
 private val pkg:String,
 private val goal:AgentGoal,
 private val handler:Handler,
 private val current:()->Boolean,
 private val finish:(String)->Unit
) {
 private val start=SystemClock.elapsedRealtime()
 val planner=AgentPlanner(goal)
 private val vision=AgentVision(service,handler,current,finish){log(it)}
 private var reachedSection=false
 private val steps=mutableListOf<String>()
 private val store=LearnedRouteStore(service)
 private val version=LearnedRouteIntegration.version(service,pkg)
 private val learned=version?.takeIf { goal.search }?.let { store.list(pkg,it) }
  ?.firstOrNull { it.steps==listOf("Меню","Поиск") || it.steps==listOf("Поиск") }
 private var origin:LocalScreenStamp?=null
 private val events=JSONArray()
 private var fieldId:LocalNodeId?=null
 private var prior:String?=null
 private var stable=0
 private var deadline=0L
 private var submitted=false
 private var initialLabels=listOf<String>()
 private var scrolled=false
 private val queryKey=ScreenCommand.key(goal.query)
 private var outcome="stopped"
 fun log(code:String,tree:LocalScreenTree?=null) {
  val entry=JSONObject().put("ms",SystemClock.elapsedRealtime()-start).put("event",code)
  if(tree!=null) entry.put("fields",tree.edits.size).put("buttons",tree.shownButtons.size)
   .put("candidates",tree.agentControls.size).put("navigationHints",tree.agentControls.count { it.navigation })
  events.put(entry)
 }
 fun close(message:String){
  vision.cancel()
  if(outcome=="stopped") outcome=when {
   message.startsWith("Задача остановлена") -> "cancelled"
   message.startsWith("Лимит") -> "limit"
   message.startsWith("Несколько") -> "ambiguous"
   message.startsWith("Экран") -> "screen_guard"
   message.startsWith("Android") -> "dispatch_uncertain"
   else -> "not_verified"
  }
  log(outcome)
  AgentReport.latest=JSONObject().put("task",when { goal.objective!=null->"navigation";goal.search->"search";goal.toggle!=null->"setting";else->"draft" }).put("events",events).put("outcome",outcome).toString(2)
 }
 fun markScroll(){ scrolled=true; log("try_scroll") }
 fun attempt(tree:LocalScreenTree,id:String,label:String):Boolean {
  if(!planner.claim(tree.fingerprint,id)) return false
  if(ControlText.key(label)=="меню" && preferMenu()) log("route_hint")
  log(if(planner.matches(label)) "choose_goal" else "choose_intermediate",tree)
  return true
 }
 fun preferMenu()=steps.isEmpty() && learned?.steps?.firstOrNull()=="Меню" &&
  LearnedRouteIntegration.canReplay(service,learned)
 fun clicked(label:String,before:LocalScreenTree):Boolean {
  val key=ControlText.key(label)
  planner.recorded(label)
  // Older on-disk routes support only confirmed search shortcuts. Do not persist UI text.
  steps.add(when(key){"поиск"->"Поиск";"меню"->"Меню";else->""})
  reachedSection=goal.objective!=null && planner.matches(label)
  if(!goal.search || key!="поиск") return false
  begin(before)
  return true
 }
 fun handle(tree:LocalScreenTree,verifyOnly:Boolean=false):Boolean {
  if(goal.objective!=null){
   val heading=tree.headings.any(planner::matches)
   val visible=if(planner.target=="поиск") fields(tree).isNotEmpty()
    else heading || planner.evidence(tree.labels,tree.shownButtons+tree.agentControls.map { it.label })
   if(visible){
    stop(if(heading)"section_verified" else "objective_visible","На экране найдено «"+goal.objective+"».")
    return true
   }
   if(reachedSection){
    stop("section_unknown","Экран изменился, но нужный раздел не подтверждён. Проверь экран.");return true
   }
   return false
  }
  if(verifyOnly)return false
  if(goal.toggle!=null) {
   val target=toggleNode(tree) ?: return false
   if(target.checked==goal.toggle) stop("already_set","Настройка уже в нужном состоянии.")
   else {
    origin=tree.stamp
    log("verify_switch",tree)
    later { changeSwitch(tree,target) }
   }
   return true
  }
  if(fields(tree).isEmpty()) return false
  if(goal.search && steps.isEmpty()) log("direct_field")
  begin(tree)
  return true
 }
 fun offerReview(tree:LocalScreenTree,resume:(LocalScreenTree,LocalControl?,VisibleScreen.Snapshot?,android.graphics.Rect)->Unit){
  if(!planner.review(tree.fingerprint)){
   stop("no_progress","Не осталось новых безопасных переходов. Уточни задачу.");return
  }
  if(Build.VERSION.SDK_INT<34){stop("unavailable","Не нашёл элемент. Анализ текущего окна требует Android 14.");return}
  log("offer_local_preview")
  var pending=true
  val shown=service.offerVision(open={
   if(pending && current()){
    pending=false
    val fresh=LocalScreenState.capture(service)
    if(fresh==null || !LocalScreenState.sameActionable(tree,fresh))
     stop("changed","Экран изменился. Снимок отменён.")
    else {service.hideReviewOffer();vision.start(tree,planner,resume)}
   }
  },cancel={stop("declined","Задача остановлена. Снимок не отправлен.")})
  if(!shown) stop("unavailable","Не удалось открыть запрос на анализ. Ничего не отправлено.")
 }
 private data class Switch(val id:LocalNodeId,val checked:Boolean,val bounds:android.graphics.Rect)
 private fun toggleNode(tree:LocalScreenTree,expected:Switch?=null):Switch? {
  val root=service.rootInActiveWindow ?: return null
  var left=500
  var found:Switch?=null
  fun visit(node:Node,depth:Int){
   if(--left<0 || depth>30) return
   if(node.isVisibleToUser && node.isCheckable && node.isEnabled && node.isClickable &&
    node.windowId==tree.stamp.window.windowId && node.packageName?.toString()==pkg &&
    node.className?.toString()?.substringAfterLast('.') in setOf("Switch","SwitchCompat","SwitchMaterial") &&
    listOfNotNull(node.text,node.contentDescription).map{ScreenCommand.key(it.toString())}.distinct()==listOf(goal.field)){
    val bounds=android.graphics.Rect().apply(node::getBoundsInScreen)
    if(bounds.isEmpty || !tree.frame.contains(bounds) || found!=null){left=-1;return}
    val match=Switch(LocalScreenState.id(node),node.isChecked,bounds)
    if(expected!=null){
     if(expected!=match || !current() || service.guideOnly() || service.screenStamp()!=tree.stamp ||
      !node.refresh() || node.isChecked!=expected.checked || LocalScreenState.id(node)!=expected.id ||
      node.performAction(Node.ACTION_CLICK).not()){left=-1;return}
    }
    found=match
   }
   for(i in 0 until node.childCount){
    if(left<0) return
    val child=node.getChild(i) ?: continue
    try {visit(child,depth+1)} finally {child.recycle()}
   }
  }
  return try {visit(root,0);found?.takeIf{left>=0}} finally {root.recycle()}
 }
 private fun changeSwitch(before:LocalScreenTree,target:Switch){
  val tree=safeTree() ?: return
  if(!LocalScreenState.sameActionable(before,tree) || toggleNode(tree)!=target){
   stop("changed","Переключатель изменился. Ничего не нажимал.");return
  }
  log("toggle_once")
  if(toggleNode(tree,target)==null){stop("unknown","Не удалось подтвердить переключение. Не повторяю.");return}
  deadline=SystemClock.elapsedRealtime()+4000
  fun verify(){
   val fresh=safeTree() ?: return
   val result=toggleNode(fresh)
   if(result?.id==target.id && result.checked==goal.toggle && stable(fresh))
    stop("setting_verified","Проверил состояние переключателя. Настройка изменена.")
   else retry(::verify)
  }
  later(::verify)
 }
 private fun fields(tree:LocalScreenTree)=tree.edits.filter { e->e.enabled && (if(goal.search) e.hint.any(LocalScreenState::isSearchLabel) else e.hint.distinct()==listOf(goal.field)) }
 fun begin(before:LocalScreenTree) {
  origin=before.stamp
  log("verify_field",before)
  deadline=SystemClock.elapsedRealtime()+6000
  later(::focus)
 }
 private fun later(next:()->Unit) {
  handler.postDelayed({
   if(current()) runCatching(next).onFailure { stop("android_error","Android не разрешил проверить экран.") }
  },250)
 }
 private fun stop(code:String,message:String) { outcome=code; finish(message) }
 private fun safeTree():LocalScreenTree? {
  val tree=LocalScreenState.capture(service)
  if(tree==null || !NavigationTransition.safe(tree,pkg) || tree.stamp.appRevision!=origin?.appRevision ||
    service.guideOnly() || !current()){
   stop("screen_changed","Окно изменилось или содержит чувствительные данные. Остановился.")
   return null
  }
  return tree
 }
 private fun retry(next:()->Unit) {
  if(SystemClock.elapsedRealtime()<deadline) later(next)
  else stop("unverified","Не удалось подтвердить результат на экране. Не повторяю действие.")
 }
 private fun stable(tree:LocalScreenTree):Boolean {
  stable=if(prior==tree.fingerprint) stable+1 else 1
  prior=tree.fingerprint
  return stable>=2
 }
 // Reacquire the exact editable, never an arbitrary focused node.
 private fun withField(tree:LocalScreenTree,field:LocalEditable,act:(Node)->Boolean):Boolean {
  val root=service.rootInActiveWindow ?: return false
  var left=500
  fun visit(node:Node,depth:Int):Boolean? {
   if(--left<0 || depth>30) return false
   if(LocalScreenState.id(node)==field.id){
    if(!node.refresh() || !node.isEnabled || !node.isEditable || node.isPassword || !node.isVisibleToUser ||
     node.packageName?.toString()!=pkg || LocalScreenState.id(node)!=field.id ||
     android.graphics.Rect().apply(node::getBoundsInScreen)!=field.bounds ||
     LocalScreenState.fieldNames(node)!=field.hint || service.screenStamp()!=tree.stamp ||
     !current() || service.guideOnly()) return false
    return act(node)
   }
   for(i in 0 until node.childCount){
    val child=node.getChild(i) ?: continue
    val answer=try { visit(child,depth+1) } finally { child.recycle() }
    if(answer!=null) return answer
   }
   return null
  }
  return try { visit(root,0)==true } finally { root.recycle() }
 }
 private var focusSent=false
 private fun focus(){
  val tree=safeTree() ?: return
  val field=fields(tree).singleOrNull()
  if(field==null || !stable(tree)) return retry(::focus)
  if(!field.focused && focusSent) return retry(::focus)
  val ok=withField(tree,field){ node->
   if(!node.isShowingHintText && !node.text.isNullOrBlank()) return@withField false
   if(field.focused!=node.isFocused || node.actionList.none { it.id==Node.ACTION_SET_TEXT }) return@withField false
   val variation=node.inputType and android.text.InputType.TYPE_MASK_VARIATION
   if(variation in setOf(android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
    android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) ||
    node.inputType==(android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD))
    return@withField false
   if(!field.focused){
    focusSent=true
    log("focus",tree)
    node.performAction(Node.ACTION_FOCUS)
   } else {
    if(!node.isFocused || queryKey.isBlank()) return@withField false
    fieldId=field.id
    initialLabels=tree.labels
    log("set_text",tree)
    node.performAction(Node.ACTION_SET_TEXT,Bundle().apply {
     putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,goal.query)
    })
   }
  }
  if(!ok) return stop("field_rejected","Не подтвердил пустое поле поиска. Проверь экран.")
  if(fieldId==null) later(::focus) else { deadline=SystemClock.elapsedRealtime()+5000; later(::verifyInput) }
 }
 private fun verifyInput(){
  val tree=safeTree() ?: return
  val field=fields(tree).singleOrNull { it.id==fieldId && it.focused }
  if(field==null || !stable(tree)) return retry(::verifyInput)
  val ok=withField(tree,field){node->
   if(!node.isFocused || node.text?.toString()!=goal.query || node.isShowingHintText) return@withField false
   log("input_verified",tree)
   if(goal.search && Build.VERSION.SDK_INT>=30){
    val evidence=ResultEvidence.check(tree.labels.map(ScreenCommand::key),queryKey,true,tree.labels!=initialLabels)
    if(evidence!=SearchEvidence.WAIT) return@withField true
    val enter=Node.AccessibilityAction.ACTION_IME_ENTER.id
    if(node.actionList.any{it.id==enter && (it.label.isNullOrBlank() || LocalScreenState.isSearchLabel(it.label.toString()))} && node.inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE==0 &&
       (node.inputType and android.text.InputType.TYPE_MASK_CLASS)==android.text.InputType.TYPE_CLASS_TEXT){
     submitted=true
     log("submit_once")
     return@withField node.performAction(enter)
    }
   }
   true
  }
  if(!ok) return stop("input_uncertain","Не удалось подтвердить ввод или запуск поиска. Не повторяю.")
  if(!goal.search){stop("draft_verified","Проверил введённый текст. Форму не отправлял.");return}
  deadline=SystemClock.elapsedRealtime()+8000
  later(::verifyResults)
 }
 private fun verifyResults(){
  val tree=safeTree() ?: return
  if(!stable(tree)) return retry(::verifyResults)
  val labels=tree.labels.map(ScreenCommand::key)
  val visible=labels.any { it==queryKey || it.endsWith(" $queryKey") }
  val priorLabels=initialLabels.map(ScreenCommand::key)
  val newEvidence=labels.filterNot { it in priorLabels }
  val evidence=ResultEvidence.check(labels,queryKey,visible,newEvidence.isNotEmpty())
  if(evidence==SearchEvidence.RESULTS || evidence==SearchEvidence.EMPTY){
   if(ResultEvidence.check(priorLabels,queryKey,true,true)==evidence) return retry(::verifyResults)
  }
  when(evidence){
   SearchEvidence.WAIT -> {
    if(SystemClock.elapsedRealtime()>=deadline && !submitted)
     stop("manual_submit","Запрос введён. Не вижу подтверждённой выдачи. Проверь поиск вручную.")
    else retry(::verifyResults)
   }
   SearchEvidence.ERROR -> stop("error","Приложение сообщило об ошибке поиска.")
   else -> {
    log("verified",tree)
    if(current() && !scrolled && steps.isNotEmpty() && version!=null && store.isEnabled() &&
       store.learnVerified(pkg,version,steps.toList())!=null) log("route_saved")
    if(evidence==SearchEvidence.EMPTY) stop("empty","Поиск выполнен. Совпадений нет.")
    else stop("results","На экране есть результаты по запросу.")
   }
  }
 }
}

internal object AgentReport {
 var latest:String?=null
}

