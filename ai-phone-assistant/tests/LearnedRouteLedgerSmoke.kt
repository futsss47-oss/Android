package com.example.aiphoneassistant

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

/** JVM integration through the real file/atomic-move ledger, including a fresh instance after each write. */
fun main() {
 val dir = Files.createTempDirectory("route-ledger-smoke").toFile()
 val file = dir.resolve("routes.v1")
 val stage = dir.resolve("routes.tmp")
 val pkg = "com.example.shop"
 var time = 100L
 fun restart() = LearnedRouteLedger(dir, { time }, { it != "com.android.settings" })
 fun save(steps: List<String> = listOf("Меню", "Каталог"), version: Long = 1L, name: String = pkg,
  reached: Boolean = true, approved: Boolean = true) = restart().saveConfirmed(name, version, steps, reached, approved)
 fun invalid(data: ByteArray) {
  file.writeBytes(data)
  check(!restart().isEnabled() && restart().all().isEmpty() && save() == null)
 }
 val canonical = listOf("Поиск","Настройки","Фильтры","Сортировка","Каталог","Меню")
 try {
  check(!restart().isEnabled() && save() == null && !file.exists())
  check(restart().clear() && !restart().isEnabled())
  check(restart().setEnabled(true) && restart().isEnabled() && restart().all().isEmpty())
  check(save(reached = false) == null && save(approved = false) == null)
  check(save(version = 0) == null && save(name = "../../com.example") == null)
  check(save(name = "com.android.settings") == null)
  for (bad in listOf("Оплатить","Купить","Отправить","123456","my@example.com","Поиск\nПароль","Меню ","Поиск\u0000","Search","ФИО", "a".repeat(4096))) {
   check(save(listOf("Меню", bad)) == null)
  }
  check(save(emptyList()) == null && save(List(6) { "Меню" }) == null)
  val a = checkNotNull(save())
  check(a.revision == 1 && a.updatedAtMillis == 100L && restart().list(pkg,1) == listOf(a))
  check(restart().list(pkg,2).isEmpty() && restart().list("com.other.app",1).isEmpty())
  time = 10L
  val a2 = checkNotNull(save())
  check(a2.id == a.id && a2.revision == 2 && a2.updatedAtMillis == a.updatedAtMillis)
  val b = checkNotNull(save(version = 2))
  check(b.id != a.id && restart().list(pkg,1).single() == a2 && restart().list(pkg,2).single() == b)
  val reverse = checkNotNull(save(steps = listOf("Каталог", "Меню")))
  check(reverse.id != a.id && restart().all().first() == reverse)
  check(restart().delete(a.id) && !restart().delete(a.id) && !restart().delete("../../routes.v1"))
  check(restart().list(pkg,1).none { it.id == a.id })
  check(restart().clear() && restart().isEnabled())
  val last = mutableListOf<String>()
  for (i in 0 until 10) last += checkNotNull(save(listOf(canonical[i / 6],canonical[i % 6]))).id
  check(restart().list(pkg,1).map { it.id } == last.takeLast(8).asReversed())
  for (i in 0 until 31) checkNotNull(save(listOf("Каталог"),name="com.shop.x${i}"))
  check(restart().all().size == 24 && restart().all().first().packageName == "com.shop.x30")
  check(restart().list(pkg,1).isEmpty())
  check(restart().clear() && restart().isEnabled())
  val pool = Executors.newFixedThreadPool(4)
  val gate = CountDownLatch(1)
  try {
   val futures = (0 until 20).map { pool.submit { gate.await(); checkNotNull(save()) } }
   gate.countDown()
   futures.forEach { it.get(30,TimeUnit.SECONDS) }
  } finally { pool.shutdownNow() }
  check(restart().all().single().revision == 20)
  val bytes = file.readBytes()
  // Interrupted commit: read old good record, never accept or keep the staging contents.
  stage.writeBytes(byteArrayOf(99))
  check(restart().all().single().revision == 20 && !stage.exists())
  invalid(bytes.copyOf(bytes.size / 2)); invalid(ByteArray(20_000)); invalid(bytes + byteArrayOf(1))
  invalid(bytes.copyOf().apply { this[0] = 0 })
  fun forged(modify: (ByteArray) -> Unit): ByteArray {
   val body = bytes.copyOfRange(0, bytes.size - 8)
   modify(body)
   val out = ByteArrayOutputStream()
   DataOutputStream(out).use { it.write(body); it.writeLong(CRC32().apply { update(body) }.value) }
   return out.toByteArray()
  }
  invalid(forged { it[it.lastIndex] = 99 }) // unsafe/unknown step token, even with valid CRC
  invalid(forged { it[4] = 127 })          // illegal number of routes
  check(restart().clear() && !file.exists() && !restart().isEnabled())
  check(restart().setEnabled(true))
  save()
  stage.writeBytes(byteArrayOf(99))
  check(restart().setEnabled(false) && !file.exists() && !stage.exists() && save() == null)
  println("LearnedRouteLedger persistence, privacy gates, bounds, concurrency, corruption and deletion: PASS")
 } finally { dir.deleteRecursively() }
}
