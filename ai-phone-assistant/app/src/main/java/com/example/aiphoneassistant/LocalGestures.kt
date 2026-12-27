package com.example.aiphoneassistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo

/** Local map movements and exact semantic long-press. No coordinate click, root, or remote gesture stream. */
internal object LocalGestures {
 fun run(service:PhoneAccessibilityService,command:GestureCommand,expected:VoiceScreenWindow?,current:()->Boolean,done:(String)->Unit){
  if(expected==null||service.foregroundWindow()!=expected||DropdownCommand.blockedPackage(expected.packageName)){
   done("Экран изменился или недоступен. Ничего не выполнял.");return
  }
  val before=LocalScreenState.capture(service)
  if(before==null||before.stamp.window!=expected||before.privateText||before.adOrModal){
   done("Не подтверждён безопасный экран.");return
  }
  when(command.action){
   "scroll_left","scroll_right"->{
    val a=if(command.action=="scroll_left")AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
    service.scrollActionVerified(a,expected,current){_,message->done(message)}
   }
   "long_click"->{
    if(before.actionSensitive||!ScreenCommand.isNavigationLabel(command.label)||DropdownCommand.blockingText(command.label)){
     done("Долгое нажатие на этот экран не выполняю.");return
    }
    val root=service.rootInActiveWindow?:run{done("Экран недоступен.");return}
    val list=mutableListOf<AccessibilityNodeInfo>();var seen=0
    fun walk(node:AccessibilityNodeInfo,depth:Int){
     if(++seen>400||depth>25||list.size>1||!node.isVisibleToUser||node.packageName?.toString()!=expected.packageName||node.windowId!=expected.windowId)return
     if(node.isEnabled&&node.isLongClickable&&!node.isEditable&&!node.isPassword&&!node.isCheckable&&
      listOfNotNull(node.text,node.contentDescription).any{ScreenCommand.key(it.toString())==ScreenCommand.key(command.label)}&&
      node.actionList.any{it.id==AccessibilityNodeInfo.ACTION_LONG_CLICK})list.add(AccessibilityNodeInfo.obtain(node))
     for(i in 0 until node.childCount){val child=node.getChild(i)?:continue;try{walk(child,depth+1)}finally{child.recycle()}}
    }
    val ok=try{walk(root,0); val node=list.singleOrNull()
     seen<=400&&node!=null&&current()&&service.screenStamp()==before.stamp&&node.refresh()&&node.isVisibleToUser&&node.isEnabled&&node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
    }finally{root.recycle();list.forEach{it.recycle()}}
    done(if(ok)"Долгое нажатие передано. Действие в открытом меню выбери сам." else "Один подходящий элемент не найден или действие не подтверждено.")
   }
   else->{
    if(!ScreenCommand.isMapPackage(expected.packageName)||before.actionSensitive){
     done("Перетаскивание и масштабирование разрешены только на открытой карте.");return
    }
    val root=service.rootInActiveWindow?:run{done("Карта недоступна.");return}
    val surfaces=mutableListOf<android.graphics.Rect>();var visited=0
    fun mapArea(node:AccessibilityNodeInfo,depth:Int){
     if(++visited>400||depth>25||surfaces.size>1||!node.isVisibleToUser||node.packageName?.toString()!=expected.packageName)return
     val label=ScreenCommand.key(node.contentDescription?.toString().orEmpty())
     val name=node.className?.toString().orEmpty().lowercase(java.util.Locale.ROOT)
     val bounds=android.graphics.Rect().apply(node::getBoundsInScreen)
     if(!node.isEditable&&!node.isPassword&&(name.contains("mapview")||label in setOf("карта","map"))&&
      before.frame.contains(bounds)&&bounds.width()>before.frame.width()*0.5&&bounds.height()>before.frame.height()*0.5)surfaces.add(bounds)
     for(i in 0 until node.childCount){val c=node.getChild(i)?:continue;try{mapArea(c,depth+1)}finally{c.recycle()}}
    }
    try{mapArea(root,0)}finally{root.recycle()}
    val f=surfaces.singleOrNull()
    if(f==null||visited>400||f.width()<200||f.height()<200||!current()||service.screenStamp()!=before.stamp){done("Область карты не подтверждена.");return}
    val x=f.exactCenterX();val y=f.exactCenterY();val w=f.width().toFloat();val h=f.height().toFloat()
    fun path(x1:Float,y1:Float,x2:Float,y2:Float)=Path().apply{moveTo(x1,y1);lineTo(x2,y2)}
    val builder=GestureDescription.Builder()
    if(command.action.startsWith("zoom")){
     val near=w*0.08f;val far=w*0.23f
     val start=if(command.action=="zoom_in")near else far
     val end=if(command.action=="zoom_in")far else near
     builder.addStroke(GestureDescription.StrokeDescription(path(x-start,y,x-end,y),0,350))
     builder.addStroke(GestureDescription.StrokeDescription(path(x+start,y,x+end,y),0,350))
    }else{
     val dx=when(command.action){"pan_left"->-w*0.22f;"pan_right"->w*0.22f;else->0f}
     val dy=when(command.action){"pan_up"->-h*0.20f;"pan_down"->h*0.20f;else->0f}
     if(dx==0f&&dy==0f){done("Неизвестный жест.");return}
     builder.addStroke(GestureDescription.StrokeDescription(path(x,y,x+dx,y+dy),0,350))
    }
    val accepted=service.dispatchGesture(builder.build(),object:AccessibilityService.GestureResultCallback(){
     override fun onCompleted(gesture:GestureDescription?){
      if(!current())return
      val until=SystemClock.elapsedRealtime()+2_000;val handler=Handler(Looper.getMainLooper())
      val poll=object:Runnable{
       override fun run(){
        if(!current())return
        val next=LocalScreenState.capture(service)
        if(service.foregroundWindow()!=expected){done("После жеста окно изменилось; результат не подтверждён.");return}
        if(next!=null&&!next.privateText&&!next.adOrModal&&next.fingerprint!=before.fingerprint){
         done("Жест выполнен, экран изменился.");return
        }
        if(SystemClock.elapsedRealtime()>=until){done("Android выполнил жест, но изменение карты не подтверждено.");return}
        handler.postDelayed(this,200)
       }
      };handler.postDelayed(poll,200)
     }
     override fun onCancelled(gesture:GestureDescription?){if(current())done("Android отменил жест.")}
    },null)
    if(!accepted)done("Android не принял жест.")
   }
  }
 }
}
