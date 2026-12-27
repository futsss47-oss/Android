package com.example.aiphoneassistant

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.concurrent.thread

/** Bounded observation -> plan -> exact revalidation -> next observation.
 * Only user-selected app and safe navigation labels are sent with the expressly approved goal.
 * No raw nodes, OCR, coordinates, screenshots, inputs, purchases or message sending.
 */
internal class AdaptiveNavigation(
 private val service:PhoneAccessibilityService,
 private val app:PhoneActions.InstalledApp,
 private val goal:String,
 private val progress:(String)->Unit,
 private val done:(String)->Unit
){
 private val main=Handler(Looper.getMainLooper())
 private var live=true
 private var request:DialogueRequest?=null
 private val visited=mutableSetOf<String>()
 private val reports=mutableListOf<String>()
 private val deadline=SystemClock.elapsedRealtime()+75_000
 private fun current()=live && PhoneAccessibilityService.instance===service && SystemClock.elapsedRealtime()<deadline
 fun cancel(){finish("Задача остановлена. Автоповтора нет.")}
 private fun finish(message:String){
  if(!live)return
  live=false
  request?.cancel()?.let{c->thread(name="cancel-adaptive"){c.disconnect()}}
  request=null
  main.removeCallbacksAndMessages(null)
  done((reports+message).joinToString("\n"))
 }
 fun start(){
  if(!ScreenCommand.isNavigationLabel(goal)||goal.length !in 3..240){finish("Цель требует ручного действия или уточнения.");return}
  if(DropdownCommand.blockedPackage(app.component.packageName)){finish("Это приложение не допускает автономную навигацию.");return}
  main.postDelayed({finish("Лимит времени достигнут.")},75_000)
  runCatching{if(!service.isForeground(app.component.packageName))PhoneActions(service).launchApp(app)}.onFailure{
   finish("Не удалось открыть приложение.");return
  }
  waitForWindow()
 }
 private fun waitForWindow(){
  val until=SystemClock.elapsedRealtime()+6_000
  val poll=object:Runnable{
   override fun run(){
    if(!current()){finish("Служба недоступна.");return}
    if(service.isForeground(app.component.packageName))observe()
    else if(SystemClock.elapsedRealtime()<until)main.postDelayed(this,200)
    else finish("Открытие приложения не подтверждено.")
   }
  };main.post(poll)
 }
 private fun observe(){
  if(!current()){finish("Служба отключилась или истёк лимит.");return}
  if(reports.size>=5){finish("Лимит пяти проверенных переходов. Проверь текущий экран.");return}
  val before=LocalScreenState.capture(service)
  if(before==null||before.stamp.window.packageName!=app.component.packageName||before.privateText||before.adOrModal||before.actionSensitive){
   finish("Экран изменился, содержит чувствительные элементы или недоступен. Действия остановлены.");return
  }
  if(!visited.add(before.fingerprint)){finish("Экран уже встречался. Не повторяю переход.");return}
  val unique=before.controls.groupBy { LocalScreenState.navigationKey(app.component.packageName,it.label) }.values.mapNotNull{it.singleOrNull()}.take(12)
  if(unique.isEmpty()){finish("Однозначных безопасных кнопок больше нет. Проверь экран.");return}
  val consentedLabels=unique.map{it.label}.filter{it.length<=40}.take(8)
  if(consentedLabels.isEmpty()){finish("Безопасные названия кнопок недоступны.");return}
  val prompt=("Цель: $goal. На текущем экране видимы только разрешённые кнопки навигации: "+
   consentedLabels.joinToString(" | ")+". Выбери одну следующую кнопку или уточни. Не сочиняй результат.").take(500)
  val prefs=service.getSharedPreferences("ai_proxy",android.content.Context.MODE_PRIVATE)
  val url=prefs.getString("url","").orEmpty();val token=prefs.getString("token","").orEmpty()
  if(url.isBlank()||token.isBlank()){finish("DeepSeek не настроен. Ничего не нажимал на этом шаге.");return}
  val call=DialogueRequest();request=call
  progress("Автономная навигация · шаг ${reports.size+1}/5")
  thread(name="adaptive-next-step"){
   val result=runCatching{DeepSeekClient.plan(url,token,prompt,emptyList(),VoiceCatalog(listOf(app),0),call)}
   main.post{
    if(!current()||request!==call)return@post
    request=null
    val plan=result.getOrElse{finish("Модель не предложила допустимый шаг: "+PlanDiagnostics.failure(it));return@post}
    if(plan.action!="click"||plan.app?.component!=app.component){
     finish("Модель остановила навигацию или предложила неподдерживаемое действие. Экран проверь сам.");return@post
    }
    val key=LocalScreenState.navigationKey(app.component.packageName,plan.target)
    val control=unique.singleOrNull{LocalScreenState.navigationKey(app.component.packageName,it.label)==key && it.label in consentedLabels}
    if(control==null||!LocalScreenState.clickNamed(service,before,control)){
     finish("Следующая кнопка не единственна или экран успел измениться. Ничего не повторяю.");return@post
    }
    waitForChange(before,control.label)
   }
  }
 }
 private fun waitForChange(before:LocalScreenTree,label:String){
  val until=SystemClock.elapsedRealtime()+4_000
  var previous:String?=null
  val poll=object:Runnable{
   override fun run(){
    if(!current()){finish("Задача прекращена.");return}
    val tree=LocalScreenState.capture(service)
    if(tree==null||tree.stamp.window.packageName!=app.component.packageName||tree.stamp.appRevision!=before.stamp.appRevision||tree.privateText||tree.adOrModal||tree.actionSensitive){
     finish("После нажатия нет безопасного подтверждённого окна. Продолжение запрещено.");return
    }
    if(tree.fingerprint!=before.fingerprint && tree.fingerprint==previous){
     reports+="${reports.size+1}. Переход «$label» подтверждён";observe();return
    }
    previous=tree.fingerprint
    if(SystemClock.elapsedRealtime()>=until){finish("Нажатие передано, но изменение экрана не подтвердилось. Не повторяю.");return}
    main.postDelayed(this,200)
   }
  };main.postDelayed(poll,250)
 }
}
