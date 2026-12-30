package com.example.aiphoneassistant

import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** User-enabled, local-only accessibility overlay. Not a remote input stream. */
internal class AssistantOverlay(private val service: PhoneAccessibilityService) {
 private val wm = service.getSystemService(WindowManager::class.java)
 private var panel: LinearLayout? = null
 private var text: TextView? = null
 private var mark: View? = null
 private var recordingPanel:LinearLayout?=null
 private var recordingStatus:TextView?=null
 private val handler=android.os.Handler(android.os.Looper.getMainLooper())
 private var generation=0
 private fun dp(value:Int)=(value*service.resources.displayMetrics.density+0.5f).toInt()
 private fun background(color:Int,border:Int)=GradientDrawable().apply {
  setColor(color);setStroke(dp(1),border);cornerRadius=dp(12).toFloat()
 }
 fun update(message:String,visible:Boolean) {
  if(!visible){hide();return}
  val manager=wm?:return
  if(panel==null){
   val body=LinearLayout(service).apply {
    orientation=LinearLayout.VERTICAL
    setPadding(dp(6),dp(4),dp(6),dp(4))
    background=background(Color.rgb(25,41,43),Color.rgb(110,205,177))
   }
   text=TextView(service).apply {
    textSize=12f;maxLines=3;setTextColor(Color.WHITE)
    contentDescription="Статус помощника"
   }
   body.addView(text)
   val row=LinearLayout(service)
   fun action(label:String,click:()->Unit) {
    row.addView(Button(service).apply { text=label;textSize=12f;isAllCaps=false;minHeight=0;minimumHeight=0
     setPadding(dp(6),dp(3),dp(6),dp(3));setOnClickListener{click()} },
     LinearLayout.LayoutParams(0,dp(36),1f))
   }
   action("Пауза"){DialogueService.instance?.pauseCurrent()}
   action("Стоп"){DialogueService.instance?.stopFromOverlay()}
   body.addView(row)
   val params=WindowManager.LayoutParams(dp(210),WindowManager.LayoutParams.WRAP_CONTENT,
    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
    PixelFormat.TRANSLUCENT).apply { gravity=Gravity.TOP or Gravity.END;x=dp(8);y=dp(60);title="AI Phone Assistant controls" }
   if(runCatching { manager.addView(body,params) }.isFailure){text=null;return}
   panel=body
  }
  text?.text=message.lineSequence().firstOrNull().orEmpty().take(100)
 }
 fun recordStatus(label:String,onFinish:()->Unit,onCancel:()->Unit,task:Boolean=false,review:Boolean=false,verify:Boolean=false):Boolean{
  val manager=wm?:return false
  if(recordingPanel==null){
   val body=LinearLayout(service).apply{
    orientation=LinearLayout.VERTICAL;setPadding(dp(6),dp(4),dp(6),dp(4))
    background=background(Color.rgb(48,33,27),Color.rgb(255,188,109))
   }
   recordingStatus=TextView(service).apply{textSize=12f;maxLines=3;setTextColor(Color.WHITE)}
   body.addView(recordingStatus)
   val row=LinearLayout(service)
   fun action(label:String,callback:()->Unit){row.addView(Button(service).apply{
    text=label;textSize=12f;isAllCaps=false;minHeight=0;setOnClickListener{callback()}
   },LinearLayout.LayoutParams(0,dp(40),1f))}
   if(verify){action("Нажать",onFinish);action("Отмена",onCancel)}
   else if(review){action("Просмотр",onFinish);action("Отмена",onCancel)}
   else if(task)action("Остановить",onCancel)
   else {action("Завершить",onFinish);action("Отмена",onCancel)}
   body.addView(row)
   val params=WindowManager.LayoutParams(dp(220),WindowManager.LayoutParams.WRAP_CONTENT,
    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
    PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.END;x=dp(8);y=dp(60);title="AI Phone Assistant recording"}
   if(runCatching{manager.addView(body,params)}.isFailure)return false
   recordingPanel=body
  }
  recordingStatus?.text=label.take(100)
  return true
 }
 fun hideRecording(){recordingPanel?.let{runCatching{wm?.removeViewImmediate(it)}};recordingPanel=null;recordingStatus=null}
 fun highlight(bounds:Rect):Boolean {
  clearMark()
  val manager=wm?:return false
  if(bounds.isEmpty)return false
  val marker=View(service).apply { background=background(Color.TRANSPARENT,Color.rgb(115,255,190)) }
  val params=WindowManager.LayoutParams(bounds.width(),bounds.height(),WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
   WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
   PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.LEFT;x=bounds.left;y=bounds.top;title="AI Phone Assistant highlight"}
  if(runCatching{manager.addView(marker,params)}.isSuccess) {
   mark=marker;val token=++generation
   handler.postDelayed({if(token==generation)clearMark()},4_000)
   return true
  }
  return false
 }
 fun clearMark(){generation++;mark?.let{runCatching{wm?.removeViewImmediate(it)}};mark=null}
 fun hide(){clearMark();panel?.let {runCatching {wm?.removeViewImmediate(it)}};panel=null;text=null}
}
