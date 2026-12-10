package com.example.aiphoneassistant

import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.util.concurrent.Executors

/** All native handles live on one worker, including disposal. Audio never becomes a file or a request. */
internal class GigaAmSpeech(private val files: GigaAmFiles) {
 private val executor = Executors.newSingleThreadExecutor { Thread(it, "gigaam-local-asr") }
 private val main = Handler(Looper.getMainLooper())
 @Volatile var ready = false
  private set
 private var closed = false
 private var engine: OfflineRecognizer? = null

 fun prepare(done: (Boolean) -> Unit) {
  if (closed) return
  executor.execute {
   val success = runCatching {
    val config = OfflineRecognizerConfig(
     featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 64),
     modelConfig = OfflineModelConfig(
      nemo = OfflineNemoEncDecCtcModelConfig(model = files.model.absolutePath),
      tokens = files.tokens.absolutePath, provider = "cpu", numThreads = 3
     ),
     decodingMethod = "greedy_search"
    )
    engine = OfflineRecognizer(config = config)
   }.isSuccess
   main.post { if (!closed) { ready = success; done(success) } }
  }
 }

 fun decode(pcm: ShortArray, done: (String?) -> Unit) {
  if (closed || !ready) { done(null); return }
  executor.execute {
   val text = runCatching {
    val recognizer = requireNotNull(engine)
    val stream = recognizer.createStream()
    try {
     stream.acceptWaveform(FloatArray(pcm.size) { pcm[it] / 32768f }, 16_000)
     recognizer.decode(stream)
     recognizer.getResult(stream).text.trim().take(500)
    } finally { stream.release() }
   }.getOrNull()?.takeIf(String::isNotBlank)
   main.post { if (!closed) done(text) }
  }
 }

 fun close() {
  if (closed) return
  closed = true
  ready = false
  executor.execute { runCatching { engine?.release() }; engine = null }
  executor.shutdown()
 }
}
