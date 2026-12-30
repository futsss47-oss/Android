package com.example.aiphoneassistant

import android.os.Handler
import android.os.SystemClock

/** Observe an already-dispatched click. This monitor has no way to issue an action. */
internal object NavigationTransition {
 fun safe(tree: LocalScreenTree, pkg: String) = tree.stamp.window.packageName == pkg &&
  !tree.privateText && !tree.adOrModal && !tree.actionSensitive

 fun sameWindow(before: LocalScreenTree, after: LocalScreenTree?) = after != null &&
  safe(after, before.stamp.window.packageName) && after.stamp.window == before.stamp.window &&
  after.stamp.appRevision == before.stamp.appRevision && after.frame == before.frame

 // A timer, a recycled view ID or an unrelated text change isn't a new navigation state.
 private fun moved(before: LocalScreenTree, after: LocalScreenTree) =
  before.fingerprint != after.fingerprint && (
   before.shownButtons != after.shownButtons ||
   before.controls.map { it.label to it.bounds } != after.controls.map { it.label to it.bounds } ||
   before.edits.map { it.hint to it.bounds } != after.edits.map { it.hint to it.bounds })

 fun observe(service: PhoneAccessibilityService, handler: Handler, before: LocalScreenTree,
  current: () -> Boolean, stopped: (String) -> Unit, scrolling:Boolean = false, withinApp:Boolean=false, confirmed: (LocalScreenTree) -> Unit) {
  val until = SystemClock.elapsedRealtime() + 4_000
  var previous: LocalScreenTree? = null
  handler.postDelayed(object : Runnable {
   override fun run() {
    if (!current()) return
    val after = LocalScreenState.capture(service)
    val newActivity=withinApp && !scrolling && after!=null && safe(after,before.stamp.window.packageName) &&
     after.stamp.window!=before.stamp.window && after.stamp.appRevision==before.stamp.appRevision &&
     after.frame==before.frame
    if (after == null || (!sameWindow(before, after) && !newActivity)) {
     stopped("После нажатия окно изменилось или недоступно. Дальше не перехожу.")
     return
    }
    if ((if (scrolling) before.items != after.items else moved(before, after) || (withinApp && before.agentControls!=after.agentControls)) && previous?.let { LocalScreenState.sameActionable(it, after) &&
      it.items == after.items && it.controls == after.controls && it.edits == after.edits } == true) {
     if (current()) confirmed(after)
     return
    }
    previous = after
    if (SystemClock.elapsedRealtime() >= until) {
     stopped(if (scrolling) "Список не изменился. Останавливаюсь." else "Нажатие передано, но изменение экрана не подтвердилось. Не повторяю.")
     return
    }
    handler.postDelayed(this, 200)
   }
  }, 250)
 }
}
