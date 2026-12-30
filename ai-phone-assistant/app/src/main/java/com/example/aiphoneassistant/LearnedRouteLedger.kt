package com.example.aiphoneassistant

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.CRC32

/** Contains only catalog labels, not the initiating goal, screenshots, accessibility text or coordinates. */
internal data class LearnedRoute(
 val id: String,
 val packageName: String,
 val packageVersion: Long,
 val steps: List<String>,
 val revision: Int,
 val updatedAtMillis: Long
)

/** A single-process, bounded private ledger. File presence with a valid header is the opt-in.
 * A torn/invalid/oversize file is never partially accepted. Explicit re-enabling resets a bad file.
 * A disabled store retains no route or opt-in document. CRC is for accidental corruption only. */
internal class LearnedRouteLedger(
 private val directory: File,
 private val now: () -> Long = System::currentTimeMillis,
 private val packageAllowed: (String) -> Boolean = { true }
) {
 private val file = File(directory, "routes.v1")
 private val staging = File(directory, "routes.tmp")

 companion object {
  private val lock = Any() // same process includes service + management activity
  private const val MAGIC = 0x4C525431 // LRT1
  private const val MAX_BYTES = 16_384
  const val MAX_ROUTES = 24
  const val MAX_PER_PACKAGE = 8
  const val MAX_STEPS = 5
  // Wire IDs must not change in v1. The executor revalidates the live control on every use.
  private val labels = listOf("Поиск", "Настройки", "Фильтры", "Сортировка", "Каталог", "Меню")
  private val pkgPattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
 }

 private fun validPackage(name: String) = name.length in 3..200 && pkgPattern.matches(name) && packageAllowed(name)
 private fun crc(bytes: ByteArray, length: Int): Long = CRC32().apply { update(bytes, 0, length) }.value
 private fun discardStaging() { Files.deleteIfExists(staging.toPath()) }

 // null = disabled or corrupt. Empty list = enabled and empty.
 private fun read(): List<LearnedRoute>? {
  discardStaging() // Crash before atomic commit: never resurrect a staged save or leave private data behind.
  if (!file.isFile) return null
  val data = FileInputStream(file).use { stream ->
   val length = stream.channel.size()
   require(length in 13L..MAX_BYTES.toLong())
   val b = ByteArray(length.toInt())
   DataInputStream(stream).readFully(b)
   require(stream.read() == -1)
   b
  }
  val n = data.size - 8
  val storedCrc = DataInputStream(ByteArrayInputStream(data, n, 8)).readLong()
  require(crc(data, n) == storedCrc)
  return DataInputStream(ByteArrayInputStream(data, 0, n)).use { input ->
   require(input.readInt() == MAGIC)
   val count = input.readUnsignedByte()
   require(count <= MAX_ROUTES)
   val result = ArrayList<LearnedRoute>(count)
   repeat(count) {
    val id = UUID(input.readLong(), input.readLong()).toString()
    val pkg = input.readUTF()
    val version = input.readLong()
    val revision = input.readInt()
    val time = input.readLong()
    val stepCount = input.readUnsignedByte()
    require(validPackage(pkg) && version > 0 && revision > 0 && time > 0 && stepCount in 1..MAX_STEPS)
    val steps = List(stepCount) { labels[input.readUnsignedByte()] }
    require(result.none { it.id == id || (it.packageName == pkg && it.packageVersion == version && it.steps == steps) })
    require(result.count { it.packageName == pkg } < MAX_PER_PACKAGE)
    result += LearnedRoute(id, pkg, version, steps, revision, time)
   }
   require(input.read() == -1)
   result
  }
 }
 private fun safeRead(): List<LearnedRoute>? = try { read() } catch (_: Exception) { null }

 private fun write(routes: List<LearnedRoute>) {
  require(routes.size <= MAX_ROUTES)
  if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Storage unavailable")
  val buffer = ByteArrayOutputStream()
  val out = DataOutputStream(buffer)
  out.writeInt(MAGIC)
  out.writeByte(routes.size)
  routes.forEach { route ->
   val uuid = UUID.fromString(route.id)
   out.writeLong(uuid.mostSignificantBits); out.writeLong(uuid.leastSignificantBits)
   out.writeUTF(route.packageName); out.writeLong(route.packageVersion); out.writeInt(route.revision)
   out.writeLong(route.updatedAtMillis); out.writeByte(route.steps.size)
   route.steps.forEach { label -> out.writeByte(labels.indexOf(label).also { require(it >= 0) }) }
  }
  val body = buffer.toByteArray()
  out.writeLong(crc(body, body.size))
  val data = buffer.toByteArray()
  require(data.size <= MAX_BYTES)
  try {
   FileOutputStream(staging).use { it.write(data); it.fd.sync() }
   Files.move(staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
  } finally { discardStaging() }
 }

 fun isEnabled(): Boolean = synchronized(lock) { safeRead() != null }
 fun setEnabled(enabled: Boolean): Boolean = synchronized(lock) {
  try {
   if (enabled) {
    if (safeRead() == null) write(emptyList())
   } else {
    discardStaging()
    Files.deleteIfExists(file.toPath())
   }
   true
  } catch (_: Exception) { false }
 }
 fun all(): List<LearnedRoute> = synchronized(lock) { safeRead().orEmpty() }
 fun list(packageName: String, packageVersion: Long): List<LearnedRoute> =
  if (!validPackage(packageName) || packageVersion <= 0) emptyList()
  else all().filter { it.packageName == packageName && it.packageVersion == packageVersion }

 fun saveConfirmed(packageName: String, packageVersion: Long, confirmedSteps: List<String>,
                   goalReached: Boolean, userApproved: Boolean): LearnedRoute? =
  if(goalReached && userApproved) commit(packageName,packageVersion,confirmedSteps) else null

 fun learnVerified(packageName:String, packageVersion:Long, steps:List<String>):LearnedRoute? =
  if(steps==listOf("Поиск") || steps==listOf("Меню","Поиск")) commit(packageName,packageVersion,steps) else null

 private fun commit(packageName:String,packageVersion:Long,confirmedSteps:List<String>):LearnedRoute? = synchronized(lock) {
  if (!validPackage(packageName) || packageVersion <= 0 ||
   confirmedSteps.size !in 1..MAX_STEPS) return@synchronized null
  val steps = confirmedSteps.toList()
  if (steps.any { it !in labels }) return@synchronized null
  try {
   val records = safeRead()?.toMutableList() ?: return@synchronized null
   val previous = records.find { it.packageName == packageName && it.packageVersion == packageVersion && it.steps == steps }
   val time = now().coerceAtLeast(previous?.updatedAtMillis ?: 1L)
   val revision = ((previous?.revision ?: 0).toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
   val result = LearnedRoute(previous?.id ?: UUID.randomUUID().toString(), packageName, packageVersion, steps, revision, time)
   records.remove(previous)
   // Commit order is LRU order, independent of clock changes.
   if (records.count { it.packageName == packageName } >= MAX_PER_PACKAGE) {
    records.removeAt(records.indexOfLast { it.packageName == packageName })
   }
   records.add(0, result)
   write(records.take(MAX_ROUTES))
   result
  } catch (_: Exception) { null }
 }
 fun delete(id: String): Boolean = synchronized(lock) {
  try {
   val routes = safeRead() ?: return@synchronized false
   val kept = routes.filterNot { it.id == id }
   if (kept.size == routes.size) return@synchronized false
   write(kept); true
  } catch (_: Exception) { false }
 }
 fun clear(): Boolean = synchronized(lock) {
  try {
   if (safeRead() != null) write(emptyList())
   else { discardStaging(); Files.deleteIfExists(file.toPath()) }
   true
  } catch (_: Exception) { false }
 }
}
