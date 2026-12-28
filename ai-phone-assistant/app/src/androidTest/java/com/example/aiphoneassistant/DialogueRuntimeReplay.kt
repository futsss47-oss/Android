package com.example.aiphoneassistant

import android.Manifest
import android.app.Instrumentation
import android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import org.json.JSONObject
import org.vosk.android.RecognitionListener

/** Test-only local ASR callbacks in a real running Android Service. No voice data, provider key,
 * network service, target app or transactions. Reflection is limited to this app's own fields
 * and its private listener factory; there is no exported production transcript-injection API.
 */
internal object DialogueRuntimeReplay {
 fun run(test: Instrumentation): String {
  val ctx = test.targetContext
  val chip = DialogueService::class.java
  fun field(name:String)=chip.getDeclaredField(name).apply { isAccessible = true }
  val factory=chip.getDeclaredMethod("listenerFor",Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,String::class.java)
   .apply { isAccessible = true }
  fun waitFor(label:String,limitMs:Long,predicate:()->Boolean) {
   val deadline=SystemClock.elapsedRealtime()+limitMs
   do { if(predicate())return;SystemClock.sleep(120) } while(SystemClock.elapsedRealtime()<deadline)
   error("Timed out: $label. Dialogue status: ${DialogueService.lastStatus.take(200)}")
  }
  val handler=Handler(Looper.getMainLooper())
  fun ui(block:()->Unit) {
   val done=CountDownLatch(1)
   var failure:Throwable?=null
   val step=Runnable { try {block()} catch(t:Throwable){ failure=t } finally {done.countDown()} }
   check(handler.post(step))
   if(!done.await(12,TimeUnit.SECONDS)){handler.removeCallbacks(step);error("Main thread did not complete replay step")}
   failure?.let { throw it }
  }
  fun json(text:String)=JSONObject().put("text",text).toString()
  fun part(text:String)=JSONObject().put("partial",text).toString()
  val prefs=ctx.getSharedPreferences("ai_proxy",Context.MODE_PRIVATE)
  check(prefs.getString("url","").isNullOrBlank() && prefs.getString("token","").isNullOrBlank()) {
   "This replay is only for a fresh offline emulator"
  }
  check(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
   { "Grant microphone permission to the disposable test app before replay" }
  if(Build.VERSION.SDK_INT>=33)check(ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
   { "Grant notification permission to the disposable test app before replay" }
  val automation=test.getUiAutomation(FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  // Instrumentation.startActivitySync waits for onCreate, which task reuse can skip. Request
  // a fresh activity task (preserve app data), then observe the actual visible package/button.
  val launch=ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
   "am start -f 0x10008000 -n ${ctx.packageName}/.MainActivity")).bufferedReader().use {it.readText()}
  check(!launch.contains("Error")) { "MainActivity launch failed: ${launch.take(180)}" }
  try {
   waitFor("Start dialogue button",12_000) {
    val root=automation.rootInActiveWindow ?: return@waitFor false
    try {
     if(root.packageName?.toString()!=ctx.packageName)return@waitFor false
     val hits=root.findAccessibilityNodeInfosByText("Начать диалог")
     try {
      val button=hits.singleOrNull { it.text?.toString()=="Начать диалог" && it.isVisibleToUser && it.isEnabled && it.isClickable }
       ?: return@waitFor false
      // Attempt only once: an unconfirmed dispatch must never toggle the service twice.
      check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Android did not confirm the dialogue toggle" }
      true
     } finally {hits.forEach {it.recycle()}}
    } finally {root.recycle()}
   }
   waitFor("Real microphone service ready",48_000) {
    var ready=false
    ui { val s=DialogueService.instance
     ready=s!=null && DialogueService.recognitionModelStatus.isNotEmpty() && field("recognitionGeneration").getInt(s)>0
    }
    ready
   }
   val service=checkNotNull(DialogueService.instance)
   val machine=field("turns").get(service) as DialogueTurnMachine
   val simple = "Открой Блокнот и нажми Поиск"
   val explicit = PhoneActions.LocalWorkflow(checkNotNull(WorkflowParser.parse(simple)),emptyMap())
   check(DialogueAmendedPlan.allowedWorkflow(simple,explicit))
   check(!DialogueAmendedPlan.allowedWorkflow("Покажи заметки",explicit))
   val other = "Открой Блокнот и нажми Архив"
   check(!DialogueAmendedPlan.allowedWorkflow(other,PhoneActions.LocalWorkflow(checkNotNull(WorkflowParser.parse(other)),emptyMap())))
   fun listener(id:String?=null)=factory.invoke(service,field("sessionGeneration").getInt(service),
    field("recognitionGeneration").getInt(service),id) as RecognitionListener
   val initial="Найди дворники для Honda Jade до 3000 рублей"
   val correction="Стой, давай до 2000 и только бескаркасные"
   fun seed(speaking:Boolean, dispatched:Boolean=false):Pair<DialogueTurnMachine.Turn,DialogueRequest> {
    val ticket=checkNotNull(machine.begin(initial))
    field("turn").set(service,ticket)
    field("ttsReady").setBoolean(service,false) // never speak or use installed voices for this fixture
    field("busy").setBoolean(service,true)
    field("partialBarge").setBoolean(service,false)
    field("sentDeviceAction").setBoolean(service,dispatched)
    if(dispatched)check(machine.markDispatched(ticket))
    field("waitingForSpeech").set(service,if(speaking)"test-playback" else null)
    val request=DialogueRequest()
    field("activeRequest").set(service,request)
    return ticket to request
   }
   ui {
    val (ticket,request)=seed(true)
    val captured=listener("test-playback")
    captured.onResult(json("открой настройки"))
    check(field("activeRequest").get(service)===request && machine.isCurrent(ticket)) { "Playback echo treated as a command" }
    captured.onPartialResult(part("стой"))
    check(field("activeRequest").get(service)==null && !machine.isCurrent(ticket)) { "Partial failed to revoke old work" }
    captured.onResult(json(correction))
    val offered=field("overlapConfirmation").get(service) as? DialogueTurnMachine.Turn
    check(offered!=null && "2000" in offered.goal && "Honda Jade" in offered.goal && "бескаркасные" in offered.goal)
    check(field("activeRequest").get(service)==null) { "Overlap acted without a separate confirmation" }
    captured.onResult(json("стоп"))
    check(DialogueService.instance===service) { "Old capture callback stopped the new turn" }
   }
   SystemClock.sleep(650)
   ui {
    listener().onResult(json("нет"))
    check(field("overlapConfirmation").get(service)==null && machine.current()==null) { "Decline failed" }
    seed(false)
    val changed=listener()
    changed.onPartialResult(part("стой"))
    changed.onResult(json("давай до 1000"))
    check(machine.current()==null && field("activeRequest").get(service)==null &&
     !field("partialBarge").getBoolean(service) && !field("busy").getBoolean(service)) {
     "A withdrawn partial wake word authorized an edit"
    }
    seed(true)
    val withdrawn=listener("test-playback")
    withdrawn.onPartialResult(part("стой"))
    withdrawn.onResult(json("давай до 1800"))
    check(machine.current()==null && field("overlapConfirmation").get(service)==null &&
     !field("partialBarge").getBoolean(service)) { "Withdrawn overlap did not cancel promptly" }
   }
   SystemClock.sleep(650)
   ui {
    seed(true)
    listener("test-playback").onResult(json("Дипсик, найди зимние перчатки"))
    val replacement=field("overlapConfirmation").get(service) as? DialogueTurnMachine.Turn
    check(replacement?.goal=="найди зимние перчатки" && field("activeRequest").get(service)==null) {
     "Wake plus full replacement must be held for confirmation"
    }
   }
   SystemClock.sleep(650)
   ui {
    listener().onResult(json("Да, измени?"))
    check(field("overlapConfirmation").get(service)==null && machine.current()==null)
    seed(true)
    listener("test-playback").onResult(json("Дипсик, найди кнопку Мои документы"))
    check(field("overlapConfirmation").get(service)!=null && field("activeRequest").get(service)==null)
   }
   SystemClock.sleep(650)
   ui {
    listener().onResult(json("Дипсик, да, измени"))
    check(field("overlapConfirmation").get(service)==null &&
     DialogueService.lastRecognized=="найди кнопку Мои документы" &&
     DialogueService.lastPlanningStatus.contains("Ищу кнопку на телефоне") &&
     field("activeRequest").get(service)==null) { "Confirmed replacement did not reach local search" }
    seed(true)
    listener("test-playback").onResult(json(correction))
    val offered=checkNotNull(field("overlapConfirmation").get(service))
    field("waitingForSpeech").set(service,"broken-playback")
    chip.getDeclaredMethod("voiceFailed",String::class.java).apply { isAccessible=true }.invoke(service,"broken-playback")
    check(offered is DialogueTurnMachine.Turn && machine.current()==null &&
     field("overlapConfirmation").get(service)==null) { "Failed readback retained consent" }
    val (old,_)=seed(false)
    val captured=listener()
    captured.onPartialResult(part("стой"))
    check(machine.current()==null && !machine.isCurrent(old))
    captured.onResult(json(correction))
    val current=machine.current()
    check(current!=null && "2000" in current.goal && "Honda Jade" in current.goal && "бескаркасные" in current.goal)
    check(DialogueService.lastRecognized==current.goal) { "Merged full goal did not reach command handling" }
    captured.onResult(json("стоп"))
    check(DialogueService.instance===service) { "Stale listener accepted input" }
    seed(false,dispatched=true)
    listener().onResult(json(correction))
    check(machine.current()==null && field("activeRequest").get(service)==null &&
     DialogueService.lastStatus.contains("Не повторяю")) { "Dispatched action was repeated" }
    listener().onResult(json("Найди кнопку Мои документы"))
    check(DialogueService.lastPlanningStatus.contains("Ищу кнопку на телефоне") && field("activeRequest").get(service)==null)
    listener().onResult(json("Найди кнопку Оплатить"))
    check(DialogueService.lastStatus.contains("Назови одну кнопку") && field("activeRequest").get(service)==null)
    check("Голос" in CommandLog.report() && "Honda Jade" !in CommandLog.report() && "Мои документы" !in CommandLog.report())
    listener().onResult(json("стоп"))
   }
   waitFor("VOICE stop",5_000) { var stopped=false; ui {stopped=DialogueService.instance==null}; stopped }
   return "echo, partial, amendment, stale, overlap, uncertain, stop, withdrawn cue, replacement, local search"
  } finally {
   ui {
    ctx.stopService(Intent(ctx,DialogueService::class.java))
   }
  }
 }
}
