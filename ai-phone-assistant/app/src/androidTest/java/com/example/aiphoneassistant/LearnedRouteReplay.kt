package com.example.aiphoneassistant

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button

/** Runs in the disposable test install. The originating transitions and replay hit real fixture
 * nodes. Clicks in the management dialogs below are testing explicit user choices, not app actions. */
internal object LearnedRouteReplay {
 fun verify(test:Instrumentation, ui:UiAutomation, app:PhoneActions.InstalledApp, launch:(String)->Unit,
  marker:()->String) {
  val context=test.targetContext
  val store=LearnedRouteStore(context)
  val service=checkNotNull(PhoneAccessibilityService.instance)
  val pkg=app.component.packageName
  fun phase(label:String) { test.sendStatus(0,Bundle().apply { putString("stream","ROUTE_PHASE: $label\n") }) }
  val mainThread=Handler(Looper.getMainLooper())
  // Don't let a wedged main thread turn a test assertion into a suite-wide timeout.
  fun <T> onMain(what:String,action:()->T):T {
   val ready=CountDownLatch(1)
   val result=AtomicReference<Result<T>?>()
   check(mainThread.post { try { result.set(runCatching(action)) } finally { ready.countDown() } })
   check(ready.await(5,TimeUnit.SECONDS)) { "Main thread did not finish: $what" }
   return checkNotNull(result.get()).getOrThrow()
  }
  phase("initialize memory")
  check(store.setEnabled(false) && store.setEnabled(true))
  fun await(what:String,predicate:()->Boolean) {
   phase("wait: "+what)
   val until=SystemClock.elapsedRealtime()+12_000
   while (!predicate()) {
    check(SystemClock.elapsedRealtime()<until) { "Learned route: "+what+"; marker="+marker()+"; status="+MainActivity.adaptiveSummary }
    SystemClock.sleep(120)
   }
  }
  fun run(mode:String,goal:String,route:LearnedRoute?=null,expected:String) {
   phase("fixture: "+mode+"; expected="+expected)
   launch(mode)
   onMain("start "+mode) {
    MainActivity.adaptiveSummary=null
    check(service.startAdaptive(app,goal,false,false,route))
   }
   await("completion for "+mode) { onMain("read result "+mode) { MainActivity.adaptiveSummary != null } }
   check(marker()=="$mode:$expected") { "Learned route marker "+marker() }
  }
  fun tapText(label:String) {
   await("management control "+label) {
    val root=ui.rootInActiveWindow ?: return@await false
    try {
     if (root.packageName?.toString()!=context.packageName) return@await false
     val nodes=root.findAccessibilityNodeInfosByText(label)
     try {
      val match=nodes.singleOrNull { it.text?.toString().equals(label,ignoreCase=true) ||
       (label=="Сохранить последний успешный маршрут" && it.text?.toString()?.startsWith(label)==true) } ?: return@await false
      var cursor:AccessibilityNodeInfo?=AccessibilityNodeInfo.obtain(match)
      try {
       repeat(5) {
        val n=cursor ?: return@await false
        if(n.isClickable && n.isEnabled) return@await n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        cursor=n.parent; n.recycle()
       }
       false
      } finally { cursor?.recycle() }
     } finally { nodes.forEach{it.recycle()} }
    } finally {root.recycle()}
   }
  }
  try {
   // Local navigation reached step 1, but step 2 is absent. No partial success receipt.
   run("task_stop","Меню → Каталог",expected="clicks=1")
   check(LearnedRouteIntegration.review(context)==null && store.all().isEmpty())
   run("learned_scroll","Фильтры",expected="clicks=1")
   check(MainActivity.adaptiveSummary?.contains("потребовалась прокрутка")==true)
   check(LearnedRouteIntegration.review(context)==null && store.all().isEmpty())
   run("task_chain","Меню → Фильтры",expected="clicks=2")
   val receipt=checkNotNull(LearnedRouteIntegration.review(context))
   check(receipt.steps==listOf("Меню","Фильтры") && store.all().isEmpty())
   // MainActivity was already launched earlier in ScreenReplay. Android may return
   // START_TASK_TO_FRONT and reuse it. startActivitySync waits for an activity *creation*
   // notification and can never return in that case. Observe the actual resume instead.
   phase("return to management: launch")
   val application=context.applicationContext as Application
   val resumed=AtomicReference<MainActivity?>()
   val ready=CountDownLatch(1)
   val observer=object : Application.ActivityLifecycleCallbacks {
    override fun onActivityResumed(activity:Activity) {
     if(activity is MainActivity) { resumed.set(activity); ready.countDown() }
    }
    override fun onActivityCreated(activity:Activity,state:Bundle?) {}
    override fun onActivityStarted(activity:Activity) {}
    override fun onActivityPaused(activity:Activity) {}
    override fun onActivityStopped(activity:Activity) {}
    override fun onActivitySaveInstanceState(activity:Activity,state:Bundle) {}
    override fun onActivityDestroyed(activity:Activity) {}
   }
   application.registerActivityLifecycleCallbacks(observer)
   val main=try {
    onMain("foreground management") {
     context.startActivity(Intent(context,MainActivity::class.java).addFlags(
      Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
    phase("return to management: await resume")
    check(ready.await(8,TimeUnit.SECONDS)) { "Existing or new MainActivity did not resume in 8 seconds" }
    checkNotNull(resumed.get())
   } finally { application.unregisterActivityLifecycleCallbacks(observer) }
   phase("management resumed; open native route menu")
   fun entry(view:View):Button? {
    if(view is Button && view.text.toString()=="Изученные маршруты") return view
    if(view is ViewGroup) for(i in 0 until view.childCount) entry(view.getChildAt(i))?.let{return it}
    return null
   }
   onMain("open route management") { check(checkNotNull(entry(main.window.decorView)).performClick()) }
   tapText("Сохранить последний успешный маршрут")
   check(store.all().isEmpty())
   tapText("Сохранить")
   await("explicit durable save") { store.all().size==1 }
   val saved=LearnedRouteStore(context).list(pkg,receipt.version).single()
   check(saved.steps==receipt.steps && LearnedRouteIntegration.review(context)==null)
   check(!LearnedRouteIntegration.canReplay(context,saved.copy(packageVersion=saved.packageVersion+1)))
   run("task_chain",saved.steps.joinToString(" → "),saved,"clicks=2")
   check(MainActivity.adaptiveSummary?.contains("Переход завершён")==true)
   val refreshed=checkNotNull(store.saveConfirmed(pkg,receipt.version,saved.steps,true,true))
   check(saved.id==refreshed.id && saved.revision!=refreshed.revision)
   run("task_chain",saved.steps.joinToString(" → "),saved,"none")
   check(MainActivity.adaptiveSummary?.contains("Повтор остановлен")==true)
   // Even if ACTION_CLICK reports false, the view may already have processed it:
   // exactly one attempted click, no retry and no new learning.
   val uncertain=checkNotNull(store.saveConfirmed(pkg,receipt.version,listOf("Поиск"),true,true))
   run("adaptive_uncertain","Поиск",uncertain,"clicks=1")
   check(MainActivity.adaptiveSummary?.contains("не подтвердил нажатие")==true)
   check(LearnedRouteIntegration.review(context)==null && store.list(pkg,receipt.version).contains(uncertain))
   check(store.delete(refreshed.id))
   run("task_chain",refreshed.steps.joinToString(" → "),refreshed,"none")
   check(MainActivity.adaptiveSummary?.contains("Повтор остановлен")==true)
  } finally { phase("cleanup"); LearnedRouteIntegration.invalidate(); check(store.setEnabled(false)) }
 }
}
