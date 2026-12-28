package com.example.aiphoneassistant

import android.app.Instrumentation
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
  fun waitFor(predicate:()->Boolean) { repeat(450){ if(predicate())return;SystemClock.sleep(120) };error("Service start/stop timed out") }
  var failure:Throwable?=null
  fun ui(block:()->Unit) {
   test.runOnMainSync { try {block()} catch(t:Throwable){ failure=t } }
   failure?.let { throw it }
  }
  fun json(text:String)=JSONObject().put("text",text).toString()
  fun part(text:String)=JSONObject().put("partial",text).toString()
  val prefs=ctx.getSharedPreferences("ai_proxy",Context.MODE_PRIVATE)
  check(prefs.getString("url","").isNullOrBlank() && prefs.getString("token","").isNullOrBlank()) {
   "This replay is only for a fresh offline emulator"
  }
  val activity=test.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  // Use the ordinary on-screen service toggle, not a headless mic start.
  fun button(v:android.view.View):android.widget.Button? {
   if(v is android.widget.Button && v.text.toString()=="Начать диалог")return v
   if(v is android.view.ViewGroup) for(i in 0 until v.childCount) { button(v.getChildAt(i))?.let{return it} }
   return null
  }
  try {
   ui { checkNotNull(button(activity.window.decorView)).performClick() }
   waitFor { DialogueService.instance != null && DialogueService.recognitionModelStatus.isNotEmpty() &&
    field("recognitionGeneration").getInt(DialogueService.instance) > 0 }
   val service=checkNotNull(DialogueService.instance)
   val machine=field("turns").get(service) as DialogueTurnMachine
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
    listener().onResult(json("стоп"))
   }
   waitFor { DialogueService.instance==null }
   return "echo, partial, amendment, stale, overlap, uncertain, stop"
  } finally {
   ui {
    ctx.stopService(Intent(ctx,DialogueService::class.java))
    activity.finish()
   }
  }
 }
}
