package com.example.aiphoneassistant

import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

internal data class GigaAmFiles(val model: File, val tokens: File)

internal object GigaAmModels {
 const val SIZE = 242080937L
 private const val TOKENS_SIZE = 843L
 private const val REVISION = "d39e2a200f596315acef7003d246b65a73e9a327"
 private const val BASE = "https://huggingface.co/ai-babai/gigaam-v4-onnx/resolve/$REVISION/ctc-e2e/"
 private const val MODEL_HASH = "0f61ec8ca69517cb68e24531c5000053b80ab84cf7071cc294571edfae493462"
 private const val TOKENS_HASH = "c6a37fab667d53c37e66835c90083808daa116c3993c5e93ce518b5a3896de6e"
 private const val READY = "verified-v4"
 private val cancelled = AtomicBoolean(false)
 @Volatile private var conn: HttpsURLConnection? = null
 @Volatile var progress: Int? = null
  private set
 @Volatile var failure: String? = null
  private set

 private fun folder(context: Context) = File(context.noBackupFilesDir, "gigaam-v4-ctc-int8")
 private fun prefs(context: Context) = context.getSharedPreferences("speech_recognition", Context.MODE_PRIVATE)
 fun supported(): Boolean = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "x86_64" }
 fun files(context: Context): GigaAmFiles? {
  val dir = folder(context)
  val model = File(dir, "model.int8.onnx")
  val tokens = File(dir, "tokens.txt")
  return if (File(dir, READY).isFile && model.length() == SIZE && tokens.length() == TOKENS_SIZE)
   GigaAmFiles(model, tokens) else null
 }
 fun enabled(context: Context): Boolean = prefs(context).getBoolean("gigaam", false)
 fun setEnabled(context: Context, enabled: Boolean) { prefs(context).edit().putBoolean("gigaam", enabled).apply() }

 @Synchronized fun begin(context: Context) {
  val app = context.applicationContext
  if (progress != null || !supported() || files(app) != null) return
  failure = null
  cancelled.set(false)
  progress = 0
  thread(name = "download-gigaam-model") {
   val target = folder(app)
   val temp = File(target.parentFile, "${target.name}.download")
   try {
    check(temp.parentFile!!.usableSpace > SIZE + 32 * 1024 * 1024) { "Не хватает места: освободи не менее 275 МБ." }
    temp.deleteRecursively()
    check(temp.mkdirs()) { "Не удалось создать папку модели." }
    fetch("model.int8.onnx", File(temp, "model.int8.onnx"), SIZE, MODEL_HASH, true)
    fetch("tokens.txt", File(temp, "tokens.txt"), TOKENS_SIZE, TOKENS_HASH, false)
    check(!cancelled.get()) { "Загрузка отменена." }
    File(temp, READY).writeText(REVISION)
    if (target.exists()) target.deleteRecursively()
    check(temp.renameTo(target)) { "Не удалось сохранить модель." }
    setEnabled(app, true)
   } catch (e: Exception) {
    failure = if (cancelled.get()) "Загрузка отменена." else if (e is IllegalStateException) e.message
     else "Не удалось скачать модель. Проверь интернет и повтори."
   } finally {
    temp.deleteRecursively()
    progress = null
   }
  }
 }

 fun cancel() {
  cancelled.set(true)
  val active = conn
  if (active != null) thread(name = "cancel-gigaam-download") { active.disconnect() }
 }

 private fun fetch(name: String, target: File, expectedSize: Long, expectedHash: String, track: Boolean) {
  val connection = URI(BASE + name).toURL().openConnection() as HttpsURLConnection
  connection.connectTimeout = 20_000
  connection.readTimeout = 25_000
  conn = connection
  try {
   check(!cancelled.get()) { "Загрузка отменена." }
   if (connection.responseCode !in 200..299) throw IOException("Ошибка загрузки")
   val advertised = connection.contentLengthLong
   if (advertised >= 0L && advertised != expectedSize) throw IOException("Неверный размер модели")
   val digest = MessageDigest.getInstance("SHA-256")
   var size = 0L
   connection.inputStream.use { input -> target.outputStream().use { output ->
    val buffer = ByteArray(128 * 1024)
    while (!cancelled.get()) {
     val n = input.read(buffer)
     if (n < 0) break
     size += n
     if (size > expectedSize) throw IOException("Неверный размер модели")
     digest.update(buffer, 0, n)
     output.write(buffer, 0, n)
     if (track) progress = (size * 100L / expectedSize).toInt().coerceAtMost(99)
    }
   } }
   check(!cancelled.get()) { "Загрузка отменена." }
   check(size == expectedSize && digest.digest().joinToString("") { "%02x".format(it) } == expectedHash) {
    "Файл модели повреждён. Повтори загрузку."
   }
  } finally { conn = null; connection.disconnect() }
 }
}
