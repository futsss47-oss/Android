package com.example.aiphoneassistant

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import java.security.MessageDigest

/** Only the in-process ticket for the current review can return an observation. */
internal class AgentReview(
 val frame:Rect,
 val slots:List<Rect>,
 private val needsCheck:List<Boolean>,
 objective:String,
 private val current:()->Boolean,
 private val complete:(CloudObservation?)->Unit
) {
 private var closed=false
 var onCancel:(()->Unit)?=null
 private var signatures:List<ByteArray> = emptyList()
 val question:String = buildString {
  append("Цель «"+objective.take(80)+"». Выбери один видимый элемент для следующего перехода. ")
  append("В controls верни только номер вроде B2 или [] при сомнении. ")
  append("Центры в % от левого верхнего угла: ")
  append(slots.mapIndexed { i,r -> "B"+(i+1)+"="+((r.centerX()-frame.left)*100/frame.width())+","+((r.centerY()-frame.top)*100/frame.height()) }.joinToString(" "))
 }
 fun active()=!closed && current()
 fun cancel() {
  if(closed)return
  closed=true
  onCancel?.invoke()
  onCancel=null
 }
 fun decode(report:ScreenVisionReport):CloudObservation? =
  if(active()) CloudObservation.parse(report.controls,report.uncertain,slots.size) else null
 fun needsReview(observation:CloudObservation)=needsCheck[observation.index]
 fun deliver(observation:CloudObservation?){
  if(!active())return
  closed=true
  onCancel=null
  complete(observation)
 }
 private fun signature(image:Bitmap,slot:Rect):ByteArray {
  require(image.width==frame.width() && image.height==frame.height() && frame.contains(slot))
  val row=IntArray(slot.width())
  val hash=MessageDigest.getInstance("SHA-256")
  for(y in slot.top until slot.bottom){
   image.getPixels(row,0,row.size,slot.left-frame.left,y-frame.top,row.size,1)
   for(pixel in row){
    hash.update((pixel shr 16).toByte())
    hash.update((pixel shr 8).toByte())
    hash.update(pixel.toByte())
   }
  }
  return hash.digest()
 }
 fun remember(image:Bitmap){signatures=slots.map { signature(image,it) }}
 fun matches(image:Bitmap,index:Int)=signatures[index].contentEquals(signature(image,slots[index]))
}

/** Review temporarily owns the foreground. Require the exact original Android window,
 * tree and chosen pixels again, not just another Activity with the same package name. */
internal class AgentVision(
 private val service:PhoneAccessibilityService,
 private val handler:Handler,
 private val current:()->Boolean,
 private val finish:(String)->Unit,
 private val log:(String)->Unit
) {
 private var active:AgentReview?=null
 fun cancel(){active?.cancel();active=null}
 fun start(before:LocalScreenTree,planner:AgentPlanner,resume:(LocalScreenTree,LocalControl?,VisibleScreen.Snapshot?,Rect)->Unit){
  val icons=VisibleScreen.snapshot(service)
  val wide=VisibleScreen.snapshot(service,true)
  val named=before.agentControls.filter { planner.available(before.fingerprint,it.path) }
   .sortedByDescending { planner.rank(ScreenOption(it.path,it.label,it.navigation)) }
  val anonymous=listOfNotNull(icons,wide).flatMap { it.buttons }.distinct()
   .filter { planner.available(before.fingerprint,it.toShortString()) }
  val slots=(named.take(8).map { it.bounds }+anonymous+named.drop(8).map { it.bounds })
   .distinct().filter { r->named.count { it.bounds==r }<=1 }.take(14)
  if(slots.isEmpty() || !current()){
   finish("Нет доступных кнопок, которые можно безопасно перепроверить.");return
  }
  val needsCheck=slots.map { rect ->
   val control=named.singleOrNull { it.bounds==rect }
   control==null || !control.navigation || named.count { ControlText.key(it.label)==ControlText.key(control.label) }>1
  }
  lateinit var review:AgentReview
  review=AgentReview(before.frame,slots,needsCheck,planner.aim,current) { answer ->
   if(answer==null){log("review_no_selection");finish("Облачный анализ завершён без выбора кнопки.");return@AgentReview}
   log("review_observation_"+answer.index)
   val until=SystemClock.elapsedRealtime()+5000
   fun restore(){
    if(!current() || active!==review)return
    val pkg=service.foregroundWindow()?.packageName
    if((pkg==null || pkg==service.packageName) && SystemClock.elapsedRealtime()<until){
     handler.postDelayed(::restore,200);return
    }
    val tree=LocalScreenState.capture(service)
    if(tree==null || !NavigationTransition.safe(tree,before.stamp.window.packageName) ||
     tree.stamp.window!=before.stamp.window || tree.frame!=before.frame ||
     tree.fingerprint!=before.fingerprint || tree.agentControls!=before.agentControls || service.guideOnly()){
     log("review_stale");finish("После просмотра экран изменился. Ничего не нажимал.");return
    }
    val bounds=slots[answer.index]
    val control=named.singleOrNull { it.bounds==bounds }
    val visual=listOfNotNull(icons,wide).firstOrNull { it.buttons.count { b->b==bounds }==1 }
    if(control==null && visual==null){finish("Кнопка не подтверждена.");return}
    ScreenOcr.capture(service,tree.stamp.window.windowId,current,
     work={review.matches(it,answer.index)},
     failed={finish("Не удалось повторно проверить изображение кнопки.")},
     done={same->
      val fresh=LocalScreenState.capture(service)
      if(!same || fresh==null || !LocalScreenState.sameActionable(tree,fresh) ||
       active!==review || service.guideOnly() || !current()){
       log("review_pixels_changed");finish("Кнопка изменилась. Действие отменено.")
      }else{
       active=null
       log("review_verified")
       resume(fresh,control,visual,bounds)
      }
     })
   }
   handler.postDelayed(::restore,550)
  }
  active=review
  log("review_requested")
  VisionCapture.request(service,before.stamp,current,review){message->
   if(current() && active===review){log("capture_failed");finish(message)}
  }
 }
}
