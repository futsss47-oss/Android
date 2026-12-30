package com.example.aiphoneassistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.util.concurrent.Executors

internal object ScreenOcr {
 private val background = Executors.newSingleThreadExecutor()
 private val verifiedAddressApps = setOf(
  "ru.yandex.taxi", "ru.yandex.yandexmaps", "ru.dublgis.dgismobile", "com.google.android.apps.maps"
 )

 fun read(service: PhoneAccessibilityService, isCurrent: () -> Boolean, done: (String) -> Unit) {
  val snapshot = VisibleScreen.snapshot(service)
  if (snapshot == null) { done("Активное окно недоступно."); return }
  if (Build.VERSION.SDK_INT < 34) {
   done(snapshot.labels.joinToString("\n").ifBlank { "Android не передаёт подписи. Чтение изображения доступно с Android 14." })
   return
  }
  capture(service, snapshot.windowId, isCurrent,
   work = { image ->
    val text = runCatching { recognize(service, image) }.getOrDefault("")
    val icons = VisibleScreen.findIcons(image,snapshot).map { it.icon.label }.distinct()
    VisibleScreen.describe(snapshot.labels, text, icons)
   },
   failed = {
    val labels = snapshot.labels.joinToString("\n")
    done(if (labels.isBlank()) "Android не предоставил изображение окна, и доступных подписей нет."
     else "Доступные подписи:\n$labels\nИзображение окна недоступно.")
   },
   done = { result -> if (VisibleScreen.isSameForeground(service,snapshot)) done(result)
    else done("Экран сменился до окончания чтения.") })
 }

 fun <T> capture(service: PhoneAccessibilityService, windowId: Int, isCurrent: () -> Boolean,
  work: (Bitmap) -> T, failed: () -> Unit, done: (T) -> Unit) {
  if (Build.VERSION.SDK_INT < 34) { if (isCurrent()) failed(); return }
  try {
   service.takeScreenshotOfWindow(windowId, service.mainExecutor,
    object : AccessibilityService.TakeScreenshotCallback {
     override fun onFailure(errorCode: Int) {
      if (isCurrent()) failed()
     }
     override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
      val buffer = result.hardwareBuffer
      if (!isCurrent()) { buffer.close(); return }
      background.execute {
       val output = runCatching {
        val image = try {
         val hardware = Bitmap.wrapHardwareBuffer(buffer,result.colorSpace) ?: error("No image")
         try {
          check(hardware.width.toLong() * hardware.height <= 16_000_000)
          hardware.copy(Bitmap.Config.ARGB_8888,false) ?: error("No image")
         } finally { hardware.recycle() }
        } finally { buffer.close() }
        try { work(image) } finally { image.recycle() }
       }
       service.mainExecutor.execute {
        if (isCurrent()) output.fold(done) { failed() }
       }
      }
     }
    })
  } catch (_: Exception) { if (isCurrent()) failed() }
 }

 data class TaxiRow(val bounds: Rect, val labels: List<String> = emptyList())

 /** Returns the identity (bounds) of an existing verified suggestion, never a touch point. */
 fun findTaxiRow(service: PhoneAccessibilityService, packageName: String, windowId: Int, query: String,
  rows: List<TaxiRow>, isCurrent: () -> Boolean, done: (Rect?) -> Unit) {
  if (!isCurrent()) return
  if (packageName !in verifiedAddressApps || Build.VERSION.SDK_INT < 34 || rows.size !in 1..8) {
   done(null); return
  }
  val snapshot = VisibleScreen.snapshot(service)
  if (snapshot == null || snapshot.pkg != packageName || snapshot.windowId != windowId || snapshot.bounds.isEmpty ||
   rows.any { it.bounds.isEmpty || !snapshot.bounds.contains(it.bounds) }) { done(null); return }
  val copies = rows.map { TaxiRow(Rect(it.bounds),it.labels.toList()) }
  val union = Rect(copies.first().bounds)
  copies.drop(1).forEach { union.union(it.bounds) }
  if (union.width().toLong() * union.height() > 2_000_000L) { done(null); return }
  val current = { isCurrent() && VisibleScreen.isSameForeground(service,snapshot) }
  fun scan(reply: (Rect?) -> Unit) = capture(service,windowId,isCurrent,
   work = { image ->
    if (image.width != snapshot.bounds.width() || image.height != snapshot.bounds.height()) null
    else {
     val cut = Bitmap.createBitmap(image,union.left-snapshot.bounds.left,union.top-snapshot.bounds.top,
      union.width(),union.height())
     try {
      val geometry = copies.map { TaxiOcrGeometry.Row(
       TaxiOcrGeometry.Box(it.bounds.left,it.bounds.top,it.bounds.right,it.bounds.bottom),it.labels) }
      val words = recognizeWords(service,cut,union.left,union.top)
      TaxiOcrGeometry.select(query,geometry,words)?.let { copies[it].bounds }
     } finally { if (cut !== image) cut.recycle() }
    }
   },failed = { reply(null) },done = { reply(if (current()) it else null) })
  scan { first ->
   if (first == null) done(null)
   else Handler(Looper.getMainLooper()).postDelayed({
    if (isCurrent()) {
     if (!current() || VisibleScreen.snapshot(service) != snapshot) done(null)
     else scan { second ->
      if (second == first && current() && VisibleScreen.snapshot(service) == snapshot) done(Rect(first))
      else done(null)
     }
    }
   },420)
  }
 }

 data class NavigationHit(val label: String, val bounds: Rect, val wide: Boolean)

 /** Legacy navigation uses fixed names. The agent can match local multi-word captions. */
 fun navigationHits(context: Context, image: Bitmap, icons: VisibleScreen.Snapshot,
  textButtons: VisibleScreen.Snapshot,dynamic:Boolean=false): List<NavigationHit>? {
  if (icons.bounds != textButtons.bounds || image.width != icons.bounds.width() ||
   image.height != icons.bounds.height()) return null
  val words = recognizeWords(context,image,icons.bounds.left,icons.bounds.top,failClosed = true)
  if (words.isNotEmpty() && LocalScreenState.sensitiveScreenshotText(words.joinToString(" ") { it.value }))
   return null
  val iconHits = VisibleScreen.findIcons(image,icons).mapNotNull { hit ->
   if (icons.buttons.count { it == hit.bounds } != 1) return@mapNotNull null
   when (hit.icon) {
    VisualIconMatcher.Icon.SEARCH -> NavigationHit("Поиск",hit.bounds,false)
    VisualIconMatcher.Icon.SETTINGS -> NavigationHit("Настройки",hit.bounds,false)
    else -> null
   }
  }
  val textHits = textButtons.buttons.mapNotNull { rect ->
   if (textButtons.buttons.count { it == rect } != 1) return@mapNotNull null
   val box = TaxiOcrGeometry.Box(rect.left,rect.top,rect.right,rect.bottom)
   val inside = words.filter { box.overlaps(it.box) }
   if(dynamic) {
    if(inside.size !in 1..8 || !inside.all { box.contains(it.box) && it.confidence.isFinite() && it.confidence>=86f })
     return@mapNotNull null
    val caption=inside.joinToString(" "){it.value}
    return@mapNotNull if(ControlText.safe(caption)) NavigationHit(caption,rect,true) else null
   }
   val word = inside.singleOrNull()?.takeIf {
    box.contains(it.box) && it.confidence.isFinite() && it.confidence >= 86f
   } ?: return@mapNotNull null
   NavigationVisionLabels.label(word.value)?.let { NavigationHit(it,rect,true) }
  }
  val hits = (iconHits + textHits).distinctBy { it.label to it.bounds }
  // Conflicting labels or overlapping actionable regions cannot identify a unique node.
  return hits.filter { hit -> hits.none { other -> other != hit && Rect.intersects(other.bounds,hit.bounds) } }
 }

 private fun recognizeWords(context: Context,image: Bitmap,offsetX: Int,offsetY: Int,failClosed: Boolean = false): List<TaxiOcrGeometry.Word> =
  withTess(context,image) { tess ->
   tess.getUTF8Text() // Populate the result iterator.
   val iterator = tess.getResultIterator() ?: return@withTess emptyList()
   val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
   try {
    val words = mutableListOf<TaxiOcrGeometry.Word>()
    iterator.begin()
    do {
     if (words.size >= 192) { check(!failClosed); return@withTess emptyList() }
     val value = iterator.getUTF8Text(level)?.trim().orEmpty()
     if (value.isBlank()) continue
     val box = iterator.getBoundingRect(level) ?: run { check(!failClosed); return@withTess emptyList() }
     if (box.isEmpty || value.length > 100) { check(!failClosed); return@withTess emptyList() }
     words += TaxiOcrGeometry.Word(TaxiOcrGeometry.Box(box.left+offsetX,box.top+offsetY,
      box.right+offsetX,box.bottom+offsetY),value,iterator.confidence(level))
    } while (iterator.next(level))
    words
   } finally { iterator.delete() }
  }

 private fun recognize(context: Context, image: Bitmap): String =
  withTess(context,image) { it.getUTF8Text().orEmpty().trim().take(650) }

 private inline fun <T> withTess(context: Context, image: Bitmap, block: (TessBaseAPI) -> T): T {
  val root = File(context.filesDir, "screen-ocr-v1")
  val data = File(root, "tessdata/rus.traineddata")
  if (!data.isFile) {
   data.parentFile?.mkdirs()
   val partial = File(data.parentFile, "rus.partial")
   context.assets.open("screen-ocr/rus.traineddata").use { input -> partial.outputStream().use { input.copyTo(it) } }
   check(partial.renameTo(data))
  }
  val tess = TessBaseAPI()
  return try {
   check(tess.init(root.absolutePath, "rus"))
   tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
   tess.setImage(image)
   block(tess)
  } finally { tess.recycle() }
 }
}
