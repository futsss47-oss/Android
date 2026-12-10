package com.example.aiphoneassistant

/** One utterance. Keep the start of long commands; if clipped, use Vosk instead of partial GigaAM. */
internal class CommandPcmBuffer(private val capacity: Int = 16_000 * 18, private val minimum: Int = 3200) {
 private val buffer = ShortArray(capacity)
 private var size = 0
 private var clipped = false
 fun clear() { size = 0; clipped = false }
 fun push(source: ShortArray, n: Int) {
  require(n in 0..source.size)
  if (clipped || n > buffer.size - size) { clipped = true; return }
  source.copyInto(buffer, size, 0, n)
  size += n
 }
 fun take(): ShortArray? = if (!clipped && size >= minimum) buffer.copyOf(size) else null
}
