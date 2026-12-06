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
  if (Build.VERSION.SDK_INT < 34) { done("Чтение окна доступно с Android 14."); return }
  val root = service.rootInActiveWindow
  if (root == null) { done("Активное окно недоступно."); return }
  val windowId = try { root.windowId } finally { root.recycle() }
  service.takeScreenshotOfWindow(windowId, service.mainExecutor,
   object : AccessibilityService.TakeScreenshotCallback {
    override fun onFailure(errorCode: Int) {
     if (isCurrent()) done("Android не разрешил снять активное окно. Код: $errorCode.")
    }

    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
     val buffer = result.hardwareBuffer
     if (!isCurrent()) { buffer.close(); return }
     background.execute {
      val text = runCatching {
       val image = try {
        val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
         ?: error("Изображение окна недоступно.")
        try { hardware.copy(Bitmap.Config.ARGB_8888, false) ?: error("Не удалось прочитать изображение.") }
        finally { hardware.recycle() }
       } finally { buffer.close() }
       try { recognize(service, image) } finally { image.recycle() }
      }.getOrElse { "Не удалось распознать текст окна." }
      service.mainExecutor.execute { if (isCurrent()) done(text) }
     }
    }
   })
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
   val text = tess.getUTF8Text().orEmpty().trim().take(500)
   if (text.isBlank()) "На экране не нашёл читаемого текста." else text
  } finally { tess.recycle() }
 }
}
