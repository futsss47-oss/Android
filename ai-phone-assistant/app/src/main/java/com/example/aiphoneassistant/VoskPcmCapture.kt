package com.example.aiphoneassistant

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.vosk.Recognizer
import java.io.IOException
import kotlin.concurrent.thread

/** One microphone. Vosk owns endpointing/wake; only active command segments can be copied to GigaAM. */
internal class VoskPcmCapture @SuppressLint("MissingPermission") constructor(
 private val vosk: Recognizer,
 private val allowCommandAudio: () -> Boolean
) {
 private val sampleRate = 16_000
 private val block = 3200
 private val recorder = AudioRecord(
  MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, AudioFormat.CHANNEL_IN_MONO,
  AudioFormat.ENCODING_PCM_16BIT,
  maxOf(block * 4, AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT))
 )
 private val main = Handler(Looper.getMainLooper())
 @Volatile private var capture: Thread? = null
 @Volatile private var paused = false

 init {
  if (recorder.state != AudioRecord.STATE_INITIALIZED) {
   recorder.release()
   throw IOException("Не удалось открыть микрофон")
  }
 }

 fun start(onResult: (String, ShortArray?) -> Unit, onPartial: (String) -> Unit, onFailure: (Exception) -> Unit) {
  check(capture == null)
  paused = false
  val worker = thread(start = false, name = "vosk-gigaam-mic") {
   val owner = Thread.currentThread()
   val pcm = CommandPcmBuffer()
   val chunk = ShortArray(block)
   try {
    if (capture !== owner) return@thread
    recorder.startRecording()
    check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Не удалось запустить микрофон" }
    while (capture === owner && !owner.isInterrupted) {
     val n = recorder.read(chunk, 0, chunk.size)
     if (capture !== owner) break
     if (n < 0) throw IOException("Ошибка чтения микрофона: $n")
     if (n == 0) continue
     if (paused) { pcm.clear(); continue }
     val keep = allowCommandAudio()
     if (keep) pcm.push(chunk, n) else pcm.clear()
     if (vosk.acceptWaveForm(chunk, n)) {
      val hypothesis = vosk.result
      val samples = if (keep && allowCommandAudio()) pcm.take() else null
      pcm.clear()
      main.post { if (capture === owner && !paused) onResult(hypothesis, samples) }
     } else {
      val partial = vosk.partialResult
      main.post { if (capture === owner && !paused) onPartial(partial) }
     }
    }
   } catch (e: Exception) {
    main.post { if (capture === owner) onFailure(e) }
   } finally {
    runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
   }
  }
  capture = worker
  worker.start()
 }

 fun setPause(value: Boolean) { paused = value }

 fun cancel() {
  val worker = capture ?: return
  capture = null
  worker.interrupt()
  runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
  try { worker.join() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
 }

 fun shutdown() { cancel(); recorder.release() }
}
