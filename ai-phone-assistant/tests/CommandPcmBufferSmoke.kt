package com.example.aiphoneassistant

fun main() {
 val b = CommandPcmBuffer(capacity = 8, minimum = 3)
 b.push(shortArrayOf(1, 2), 2)
 check(b.take() == null)
 b.push(shortArrayOf(3, 4, 99), 2)
 check(b.take()!!.contentEquals(shortArrayOf(1, 2, 3, 4)))
 b.push(shortArrayOf(5, 6, 7, 8), 4)
 check(b.take()!!.size == 8)
 b.push(shortArrayOf(9), 1)
 check(b.take() == null)
 b.clear()
 b.push(shortArrayOf(5, 6, 7), 3)
 check(b.take()!!.contentEquals(shortArrayOf(5, 6, 7)))
 b.clear()
 check(b.take() == null)
 println("PCM boundary, minimum/maximum, overflow and reset checks passed")
}
