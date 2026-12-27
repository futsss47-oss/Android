package com.example.aiphoneassistant

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

internal object VisibleScreen {
 data class Snapshot(val pkg: String, val windowId: Int, val bounds: Rect, val labels: List<String>, val buttons: List<Rect>, val wideButtons: Boolean = false)
 data class Hit(val icon: VisualIconMatcher.Icon, val bounds: Rect)

 private val validationLabels = setOf("оплата", "оплатить", "купить", "заказать", "оформить заказ", "отправить", "удалить", "подтвердить")
 private fun labels(node: AccessibilityNodeInfo) = listOfNotNull(node.text,node.contentDescription)
  .map { it.toString().trim() }.filter { it.isNotBlank() }

 private fun nameInDescendants(node: AccessibilityNodeInfo, depth: Int = 0): Boolean {
  if (depth > 5 || node.childCount > 12 || node.isPassword || node.isEditable || node.isCheckable || labels(node).isNotEmpty()) return true
  for (i in 0 until node.childCount) {
   val child = node.getChild(i) ?: continue
   try { if (nameInDescendants(child,depth+1)) return true } finally { child.recycle() }
  }
  return false
 }

 private fun candidate(node: AccessibilityNodeInfo, pkg: String, density: Float, wide: Boolean): Rect? {
  if (!node.isVisibleToUser || !node.isEnabled || !node.isClickable ||
   node.packageName?.toString() != pkg || !node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } ||
   nameInDescendants(node)) return null
  if (wide && node.className?.toString()?.let { it.endsWith("Button") || it.endsWith("TextView") } != true)
   return null
  val r = Rect().apply { node.getBoundsInScreen(this) }
  val minimum = (24*density).toInt().coerceAtLeast(12)
  val maximum = (84*density).toInt().coerceAtMost(220)
  if (wide) {
   val maxWidth = (280*density).toInt().coerceAtMost(720)
   return r.takeIf { it.width() in minimum..maxWidth && it.height() in minimum..maximum }
  }
  return r.takeIf { it.width() in minimum..maximum && it.height() in minimum..maximum &&
   maxOf(it.width(),it.height()) <= minOf(it.width(),it.height())*1.5 }
 }

 private fun frame(root: AccessibilityNodeInfo): Rect {
  val win = root.window
  if (win != null) try {
   val bounds = Rect().apply { win.getBoundsInScreen(this) }
   if (!bounds.isEmpty) return bounds
  } finally { win.recycle() }
  return Rect().apply { root.getBoundsInScreen(this) }
 }

 fun snapshot(service: PhoneAccessibilityService, wide: Boolean = false): Snapshot? {
  val root = service.rootInActiveWindow ?: return null
  return try {
   val pkg = root.packageName?.toString() ?: return null
   val windowId = root.windowId
   val bounds = frame(root)
   val text = linkedSetOf<String>()
   val buttons = mutableListOf<Rect>()
   var visited = 0
   var incomplete = false
   var sensitive = false
   fun walk(node: AccessibilityNodeInfo, depth: Int) {
    if (!node.isVisibleToUser || node.packageName?.toString() != pkg || node.windowId != windowId) return
    if (++visited > 500 || depth > 30) { incomplete = true; return }
    if (node.isPassword) { sensitive = true; return }
    val parts = labels(node)
    if (parts.any { ScreenCommand.key(it) in validationLabels }) sensitive = true
    for (label in parts) {
     if (text.size >= 24) break
     text += label.take(100)
    }
    candidate(node,pkg,service.resources.displayMetrics.density,wide)?.let {
     if (bounds.contains(it)) buttons += it
    }
    for (i in 0 until node.childCount) {
     if (incomplete) break
     val child = node.getChild(i) ?: continue
     try { walk(child,depth+1) } finally { child.recycle() }
    }
   }
   walk(root,0)
   val safe = !sensitive && !incomplete && buttons.size <= 32 &&
    pkg !in setOf("android","com.android.systemui","com.android.settings","com.android.permissioncontroller")
   Snapshot(pkg,windowId,bounds,text.toList(),if (safe) buttons else emptyList(),wide)
  } finally { root.recycle() }
 }

 fun isSameForeground(service: PhoneAccessibilityService,snapshot: Snapshot): Boolean {
  val root = service.rootInActiveWindow ?: return false
  return try {
   root.windowId == snapshot.windowId && root.packageName?.toString() == snapshot.pkg && frame(root) == snapshot.bounds
  } finally { root.recycle() }
 }

 fun findIcons(image: Bitmap,snapshot: Snapshot): List<Hit> {
  if (image.width != snapshot.bounds.width() || image.height != snapshot.bounds.height()) return emptyList()
  return snapshot.buttons.mapNotNull { bounds ->
   val rect = Rect(bounds).apply { offset(-snapshot.bounds.left,-snapshot.bounds.top) }
   val w = rect.width()
   val h = rect.height()
   val pixels = IntArray(w*h)
   image.getPixels(pixels,0,w,rect.left,rect.top,w,h)
   VisualIconMatcher.detect(pixels,w,h)?.let { Hit(it,bounds) }
  }
 }

 fun describe(labels: List<String>, ocr: String, icons: List<String>): String {
  val output = linkedMapOf<String,String>()
  fun put(raw: String) {
   val line = raw.trim()
   val key = ScreenCommand.key(line)
   if (key.isNotBlank()) output.putIfAbsent(key,line)
  }
  icons.forEach { put("Значок: $it") }
  val text = labels.flatMap(String::lines).map(String::trim).filter(String::isNotBlank)
  var labelChars = 0
  for (line in text) {
   if (labelChars + line.length > 350) break
   put(line)
   labelChars += line.length + 1
  }
  ocr.lineSequence().filter { line ->
   val key = ScreenCommand.key(line)
   output.keys.none { it == key || (key.length >= 5 && " $key " in " $it ") }
  }.forEach(::put)
  return output.values.joinToString("\n").take(650).ifBlank { "На экране не нашёл читаемого текста или знакомых значков." }
 }

 fun tryClick(service: PhoneAccessibilityService,expected: Snapshot,bounds: Rect,
  beforeClick: () -> Boolean = { true }): Boolean
   = dispatchClick(service, expected, bounds, beforeClick) == NavigationDispatch.DISPATCHED

 fun dispatchClick(service: PhoneAccessibilityService, expected: Snapshot, bounds: Rect,
  beforeClick: () -> Boolean): NavigationDispatch {
  val refused = NavigationDispatch.NOT_DISPATCHED
  if (!isSameForeground(service,expected)) return refused
  val root = service.rootInActiveWindow ?: return refused
  val matches = mutableListOf<AccessibilityNodeInfo>()
  var visited = 0
  var incomplete = false
  fun walk(node: AccessibilityNodeInfo,depth: Int) {
   if (!node.isVisibleToUser || node.windowId != expected.windowId || node.packageName?.toString() != expected.pkg) return
   if (++visited > 500 || depth > 30) { incomplete = true; return }
   if (candidate(node,expected.pkg,service.resources.displayMetrics.density,expected.wideButtons)==bounds) matches += AccessibilityNodeInfo.obtain(node)
   for (i in 0 until node.childCount) {
    if (incomplete || matches.size > 1) break
    val child = node.getChild(i) ?: continue
    try { walk(child,depth+1) } finally { child.recycle() }
   }
  }
  return try {
   walk(root,0)
   val match = matches.singleOrNull()
   if (incomplete || match == null || !match.refresh() ||
    candidate(match,expected.pkg,service.resources.displayMetrics.density,expected.wideButtons) != bounds || !beforeClick()) refused
   else LocalScreenState.dispatchClick(match)
  } finally { matches.forEach { it.recycle() }; root.recycle() }
 }
}
