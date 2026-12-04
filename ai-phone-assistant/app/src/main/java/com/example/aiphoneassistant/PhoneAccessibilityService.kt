package com.example.aiphoneassistant

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class PhoneAccessibilityService : AccessibilityService() {
 companion object {
  @Volatile var instance: PhoneAccessibilityService? = null
   private set
 }
 override fun onServiceConnected() { super.onServiceConnected(); instance = this }
 override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
 override fun onInterrupt() { cancelClick() }
 override fun onDestroy() { cancelClick(); if (instance === this) instance = null; super.onDestroy() }
 private val handler = android.os.Handler(android.os.Looper.getMainLooper())
 private var pendingClick: Runnable? = null

 fun cancelClick() {
  pendingClick?.let { handler.removeCallbacks(it) }
  pendingClick = null
 }

 fun foregroundPackage(): String? {
  val root = rootInActiveWindow ?: return null
  return try { root.packageName?.toString() } finally { root.recycle() }
 }

 fun isForeground(targetPackage: String): Boolean = foregroundPackage() == targetPackage

 fun clickAfterLaunch(targetPackage: String, label: String, callback: ((String) -> Unit)? = null) {
  require(ScreenCommand.isNavigationLabel(label)) { "Это действие нужно выполнить вручную." }
  cancelClick()
  val expected = ScreenCommand.key(label)
  val deadline = android.os.SystemClock.elapsedRealtime() + 5000
  fun finish(message: String) {
   cancelClick()
   notifyUser(message)
   callback?.invoke(message)
  }
  val click = object : Runnable {
   var targetSeen = false
   override fun run() {
    val root = rootInActiveWindow
    if (root != null) {
     try {
      val active = root.packageName?.toString()
      if (targetSeen && active != targetPackage) {
       finish("Переход отменён: активное приложение сменилось.")
       return
      }
      if (active == targetPackage) {
       targetSeen = true
       when (findAndClick(root, targetPackage, expected)) {
        ClickResult.CLICKED -> { finish("Нажал «$label»."); return }
        ClickResult.AMBIGUOUS -> { finish("Найдено несколько элементов «$label». Нажми нужный вручную."); return }
        ClickResult.NOT_READY -> Unit
       }
      }
     } finally { root.recycle() }
    }
    if (android.os.SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this, 200)
    else finish("На экране не нашёл доступную кнопку «$label».")
   }
  }
  pendingClick = click
  handler.postDelayed(click, 250)
 }

 private enum class ClickResult { CLICKED, AMBIGUOUS, NOT_READY }

 /** Traverse only the foreground application's visible node tree. Never export its contents. */
 private fun findAndClick(root: AccessibilityNodeInfo, targetPackage: String, label: String): ClickResult {
  val matches = mutableListOf<AccessibilityNodeInfo>()
  var visited = 0
  var incomplete = false
  fun collect(node: AccessibilityNodeInfo, depth: Int) {
   if (matches.size >= 2 || !node.isVisibleToUser) return
   if (++visited > 500 || depth > 30) { incomplete = true; return }
   if (node.packageName?.toString() != targetPackage) return
   val named = !node.isPassword && !node.isEditable && listOf(node.text, node.contentDescription).any {
    it != null && ScreenCommand.key(it.toString()) == label
   }
   if (named) {
    var button: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
    var levels = 0
    while (button != null && !button.isClickable && levels++ < 4) {
     val parent = button.parent
     button.recycle()
     button = parent
    }
    if (button != null) {
     if (button.isClickable && button.isEnabled && button.isVisibleToUser && !button.isEditable &&
      !button.isPassword && button.packageName?.toString() == targetPackage &&
      listOfNotNull(button.text, button.contentDescription).all {
       it.isBlank() || ScreenCommand.isNavigationLabel(it.toString())
      } && matches.none { it == button }) matches.add(button)
     else button.recycle()
    }
   }
   for (i in 0 until node.childCount) {
    if (matches.size >= 2 || incomplete) break
    val child = node.getChild(i) ?: continue
    try { collect(child, depth + 1) } finally { child.recycle() }
   }
  }
  try {
   collect(root, 0)
   if (matches.size > 1 || incomplete) return ClickResult.AMBIGUOUS
   val button = matches.singleOrNull() ?: return ClickResult.NOT_READY
   // Refresh the node just before acting so a stale tree cannot click after a screen change.
   val foreground = rootInActiveWindow
   try {
    if (foreground == null || foreground.packageName?.toString() != targetPackage || foreground.windowId != root.windowId ||
     !button.refresh() || !button.isVisibleToUser || !button.isEnabled) return ClickResult.NOT_READY
    return if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) ClickResult.CLICKED else ClickResult.NOT_READY
   } finally { foreground?.recycle() }
  } finally { matches.forEach { it.recycle() } }
 }

 private fun notifyUser(message: String) {
  android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
 }
 fun goBack() { performGlobalAction(GLOBAL_ACTION_BACK) }
 fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }
 fun scroll(down: Boolean) {
  val root = rootInActiveWindow ?: throw IllegalStateException("Экран недоступен")
  val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
  try {
   if (!scrollNode(root, action)) throw IllegalStateException("Не найден прокручиваемый элемент")
  } finally { root.recycle() }
 }
 private fun scrollNode(node: AccessibilityNodeInfo, action: Int): Boolean {
  if (node.isScrollable && node.performAction(action)) return true
  for (i in 0 until node.childCount) {
   val child = node.getChild(i) ?: continue
   try { if (scrollNode(child, action)) return true }
   finally { child.recycle() }
  }
  return false
 }
}