package com.example.aiphoneassistant

import kotlin.math.*

/** Deliberately small offline glyph vocabulary. An unfamiliar or ambiguous patch is not actionable. */
internal object VisualIconMatcher {
 enum class Icon(val label: String, val clickable: Boolean) {
  SEARCH("Поиск (лупа)", true), SETTINGS("Настройки (шестерёнка)", true), CLOSE("Крестик", false)
 }

 fun fromCommand(key: String) = when (key) {
  "поиск", "лупа", "лупу", "на лупу", "значок лупы", "значок поиска", "кнопка поиска" -> Icon.SEARCH
  "настройки", "шестеренка", "шестеренку", "на шестеренку", "значок настроек", "значок шестеренки" -> Icon.SETTINGS
  else -> null
 }

 private const val SIZE = 28
 private data class Score(val icon: Icon, val similarity: Double)
 private val prototypes by lazy {
  Icon.entries.associateWith { icon ->
   (if (icon == Icon.SETTINGS) listOf(0.85, 1.15, 1.45, 2.0, 2.2, 2.4) else listOf(0.85, 1.15, 1.45)).map { stroke ->
    val pixels = BooleanArray(40 * 40) { n ->
     val x = n % 40 + 0.5
     val y = n / 40 + 0.5
     when (icon) {
      Icon.SEARCH -> abs(hypot(x - 17, y - 17) - 8.8) <= stroke ||
       segment(x,y,23.3,23.3,32.0,32.0) <= stroke
      Icon.CLOSE -> min(segment(x,y,10.0,10.0,30.0,30.0),segment(x,y,10.0,30.0,30.0,10.0)) <= stroke
      Icon.SETTINGS -> {
       val dx = x - 20
       val dy = y - 20
       val r = hypot(dx,dy)
       val phi = atan2(dy,dx)
       if (stroke < 2.0) {
        val tooth = cos(phi * 8) > 0.34
        r >= (if (stroke < 1.0) 5.8 else 5.0) && r <= if (tooth) 13.0 else 10.1
       } else {
        // Six broad, flat teeth. Model these independently from the thin eight-tooth glyph.
        val angle = (0..5).map { k -> Math.PI/2 + k * Math.PI/3 }.minBy { a ->
         abs(atan2(sin(phi-a),cos(phi-a)))
        }
        val along = dx*cos(angle) + dy*sin(angle)
        val across = abs(dx*sin(angle) - dy*cos(angle))
        r >= 4.9 && (r < 9.6 || (along <= 13 && across <= (4.0+(12-along)*0.40+(stroke-2)*2)))
       }
      }
     }
    }
    normalize(pixels,40,40)!!
   }
  }
 }

 fun detect(argb: IntArray, width: Int, height: Int): Icon? {
  if (width !in 12..220 || height !in 12..220 || argb.size != width * height) return null
  fun light(c: Int) = (((c shr 16 and 255) * 77) + ((c shr 8 and 255) * 150) + ((c and 255) * 29)) shr 8
  val edge = argb.indices.filter { it / width < 2 || it / width >= height-2 ||
   it % width < 2 || it % width >= width-2 }.map { light(argb[it]) }.sorted()
  val bg = edge[edge.size / 2]
  // Text overlays, gradients and video are not a reliable source of icon hits.
  if (edge[edge.size * 9 / 10] - edge[edge.size / 10] > 27) return null
  val lum = argb.map(::light)
  val dark = lum.count { it <= bg - 62 }
  val bright = lum.count { it >= bg + 62 }
  if (min(dark,bright) > max(dark,bright) / 5) return null
  val foreground = BooleanArray(argb.size) { if (dark >= bright) lum[it] <= bg - 62 else lum[it] >= bg + 62 }
  val mask = normalize(foreground,width,height) ?: return null
  val scores = prototypes.map { (icon,masks) -> Score(icon,masks.maxOf { dice(it,mask) }) }.sortedByDescending(Score::similarity)
  val best = scores.first()
  return best.icon.takeIf { best.similarity >= 0.81 && best.similarity - scores[1].similarity >= 0.13 }
 }

 private fun normalize(mask: BooleanArray, width: Int, height: Int): BooleanArray? {
  val points = mask.indices.filter { mask[it] }
  if (points.size < 16) return null
  val l = points.minOf { it % width }
  val r = points.maxOf { it % width }
  val t = points.minOf { it / width }
  val b = points.maxOf { it / width }
  val w = r-l+1
  val h = b-t+1
  if (l < 2 || t < 2 || r >= width-2 || b >= height-2 || min(w,h) < 10 ||
   max(w,h) * 10 > min(w,h) * 13 || points.size.toDouble() / (w*h) !in 0.09..0.72) return null
  return BooleanArray(SIZE * SIZE) { n ->
   val x = min(w-1, ((n % SIZE + 0.5)*w/SIZE).toInt())
   val y = min(h-1, ((n / SIZE + 0.5)*h/SIZE).toInt())
   mask[(t+y)*width+l+x]
  }
 }

 private fun dice(a: BooleanArray,b: BooleanArray): Double {
  val count = a.indices.sumOf { (if (a[it]) 1 else 0) + (if (b[it]) 1 else 0) }
  return 2.0 * a.indices.count { a[it] && b[it] } / count
 }

 private fun segment(x: Double,y: Double,ax: Double,ay: Double,bx: Double,by: Double): Double {
  val dx = bx-ax
  val dy = by-ay
  val f = (((x-ax)*dx+(y-ay)*dy)/(dx*dx+dy*dy)).coerceIn(0.0,1.0)
  return hypot(x-ax-f*dx,y-ay-f*dy)
 }
}
