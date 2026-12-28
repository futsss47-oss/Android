package com.example.aiphoneassistant

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Exercises the production JNI worker with a Russian fixture. No microphone or Internet required. */
class GigaAmInstrument : Instrumentation() {
 private var replayDialogue = false
 private var replayScreen = false
 override fun onCreate(arguments: Bundle?) {
  replayDialogue = arguments?.getString("replay") == "dialogue"
  replayScreen = arguments?.getString("replay") == "screen"
  super.onCreate(arguments)
  start()
 }

 override fun onStart() {
  val report = Bundle()
  if (replayDialogue) {
   try {
    val result = DialogueRuntimeReplay.run(this)
    report.putString("stream", "DIALOGUE_RUNTIME_OK: $result\n")
    finish(Activity.RESULT_OK, report)
   } catch (problem: Throwable) {
    report.putString("stream", "DIALOGUE_RUNTIME_FAILED: ${problem.message}\n")
    finish(Activity.RESULT_CANCELED, report)
   }
   return
  }
  if (replayScreen) {
   try {
    report.putString("stream", "UI_REPLAY_OK: ${ScreenReplay.run(this)}\n")
    finish(Activity.RESULT_OK, report)
   } catch (problem: Throwable) {
    report.putString("stream", "UI_REPLAY_FAILED: ${problem.message}\n")
    finish(Activity.RESULT_CANCELED, report)
   }
   return
  }
  val main = Handler(Looper.getMainLooper())
  var worker: GigaAmSpeech? = null
  try {
   val files = checkNotNull(GigaAmModels.files(targetContext)) { "Pinned GigaAM files not installed" }
   check(GigaAmModels.supported())
   val pcm = File(targetContext.filesDir, "gigaam-fixture.pcm").readBytes()
   check(pcm.size in 6400..(16_000 * 18 * 2) && pcm.size % 2 == 0)
   val data = ShortArray(pcm.size / 2)
   ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(data)
   val ready = CountDownLatch(1)
   val decoded = CountDownLatch(1)
   var success = false
   var result: String? = null
   main.post {
    val asr = GigaAmSpeech(files).also { worker = it }
    asr.prepare { ok -> success = ok; ready.countDown() }
   }
   check(ready.await(75, TimeUnit.SECONDS) && success) { "GigaAM failed to initialise on Android" }
   val start = System.nanoTime()
   main.post { worker!!.decode(data) { text -> result = text; decoded.countDown() } }
   check(decoded.await(40, TimeUnit.SECONDS)) { "GigaAM inference timeout" }
   val duration = (System.nanoTime() - start) / 1_000_000L
   val transcript = checkNotNull(result) { "GigaAM empty result" }
   val key = ScreenCommand.key(transcript)
   // The synthetic voice blurs the opening words in some eSpeak versions. Test the route action and house number.
   check(key.contains("маршрут") && Regex("""(?:^| )(?:11|одиннадцать)(?: |$)""").containsMatchIn(key)) { "Unexpected Russian recognition: $transcript" }
   report.putString("stream", "GIGAAM_NATIVE_OK: $transcript (${duration} ms)\n")
   finish(Activity.RESULT_OK, report)
  } catch (problem: Throwable) {
   report.putString("stream", "GIGAAM_NATIVE_FAILED: ${problem.message}\n")
   finish(Activity.RESULT_CANCELED, report)
  } finally { main.post { worker?.close() } }
 }
}
