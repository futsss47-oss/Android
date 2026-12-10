package com.example.aiphoneassistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.util.concurrent.Executors

internal object ScreenOcr {
 private val background = Executors.newSingleThreadExecutor()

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

 private fun recognize(context: Context, image: Bitmap): String {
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
   tess.getUTF8Text().orEmpty().trim().take(650)
  } finally { tess.recycle() }
 }
}
