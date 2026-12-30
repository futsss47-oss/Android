package com.example.aiphoneassistant

import android.app.Instrumentation
import android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real window capture -> same Activity and consent dialog as the voice command. No external API or keys. */
internal object VisionReviewReplay {
 fun run(test:Instrumentation, launch:(String)->Unit) {
  // No network: the pixels under a suggested button must survive the round trip.
  val bitmap=android.graphics.Bitmap.createBitmap(32,32,android.graphics.Bitmap.Config.ARGB_8888)
  try {
   val slot=android.graphics.Rect(4,4,24,24)
   var accepted=0
   val review=AgentReview(android.graphics.Rect(0,0,32,32),listOf(slot),listOf(true),"поиск",{true}) { if(it!=null) accepted++ }
   review.remember(bitmap)
   check(review.matches(bitmap,0))
   bitmap.setPixel(8,8,android.graphics.Color.RED)
   check(!review.matches(bitmap,0))
   val observation=CloudObservation(0)
   check(review.needsReview(observation))
   review.deliver(observation)
   review.deliver(observation)
   check(accepted==1)
   val stopped=AgentReview(android.graphics.Rect(0,0,32,32),listOf(slot),listOf(false),"поиск",{true}) { error("cancelled review resumed") }
   stopped.cancel()
   stopped.deliver(observation)
  } finally { bitmap.recycle() }
  val ui=test.getUiAutomation(FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  launch("unique")
  val service=checkNotNull(PhoneAccessibilityService.instance)
  test.runOnMainSync {
   var rejected=""
   val stamp=checkNotNull(service.screenStamp())
   VisionCapture.request(service,stamp.copy(screenRevision=stamp.screenRevision-1),{true}){ rejected=it }
   check(rejected.contains("Ничего не отправлено")) {"Stale window did not stop capture"}
  }
  val monitor=test.addMonitor(VisionReviewActivity::class.java.name,null,false)
  var activity:VisionReviewActivity?=null
  try {
   val ready=CountDownLatch(1)
   var msg=""
   test.runOnMainSync { VisionCapture.request(service,service.screenStamp(),{true}){msg=it;ready.countDown()} }
   check(ready.await(7,TimeUnit.SECONDS) && msg.contains("подготовлен")) {"Synthetic window not captured: $msg"}
   val review=checkNotNull(test.waitForMonitorWithTimeout(monitor,7000) as? VisionReviewActivity){"Review did not open"}
   activity=review
   test.waitForIdleSync()
   fun form()=review.findViewById<View>(android.R.id.content)
   test.runOnMainSync {
    check(review.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)
    check(form().findViewWithTag<ImageView>("vision_preview")?.drawable!=null){"No decoded preview"}
    val proxy=form().findViewWithTag<android.widget.CheckBox>("vision_proxy")
    proxy.isChecked=true
    check(form().findViewWithTag<EditText>("vision_key").visibility==android.view.View.GONE)
    proxy.isChecked=false
    check(form().findViewWithTag<EditText>("vision_key").visibility==android.view.View.VISIBLE)
    form().findViewWithTag<EditText>("vision_endpoint").setText("https://vision.invalid/v1/chat/completions")
    form().findViewWithTag<EditText>("vision_model").setText("fixture-model")
    form().findViewWithTag<EditText>("vision_key").setText("synthetic-nonsecret")
    form().findViewWithTag<EditText>("vision_question").setText("Прочитай таблицу")
    check(form().findViewWithTag<Button>("vision_send").performClick())
   }
   var closed=false
   for(i in 0 until 40){
    val root=ui.rootInActiveWindow
    if(root!=null) try {
     val messages=root.findAccessibilityNodeInfosByText("https://vision.invalid/v1/chat/completions")
     val no=root.findAccessibilityNodeInfosByText("Не отправлять")
     try {
      val correct=messages.any{it.text?.contains("fixture-model")==true&&it.text?.contains("Прочитай таблицу")==true}
      val cancel=no.singleOrNull { it.isClickable }
      if(correct && cancel?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true){closed=true;break}
     } finally {messages.forEach {it.recycle()};no.forEach {it.recycle()}}
    } finally {root.recycle()}
    SystemClock.sleep(120)
   }
   check(closed) {"Review did not require a separate endpoint/model/question confirmation"}
   test.waitForIdleSync()
   test.runOnMainSync {
    check(form().findViewWithTag<Button>("vision_send")?.isEnabled==true &&
     form().findViewWithTag<ImageView>("vision_preview")?.drawable!=null){"Negative confirmation consumed frame"}
   }
  } finally { test.removeMonitor(monitor); activity?.let{a->test.runOnMainSync{a.finish()}} }
  test.waitForIdleSync()
  val next=test.startActivitySync(android.content.Intent(test.targetContext,VisionReviewActivity::class.java)
   .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as VisionReviewActivity
  try { test.runOnMainSync {
   val content=next.findViewById<View>(android.R.id.content)
   check(content.findViewWithTag<ImageView>("vision_preview")==null &&
    content.findViewWithTag<EditText>("vision_key")==null){"Reopening restored frame or credential form"}
   check(next.getSharedPreferences("vision_provider",0).all.values.none {it=="synthetic-nonsecret"}){"Key persisted"}
  } } finally {test.runOnMainSync{next.finish()}}
 }
}
