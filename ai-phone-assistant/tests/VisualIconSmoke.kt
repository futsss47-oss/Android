package com.example.aiphoneassistant

import kotlin.math.*

fun main() {
 val n = 52
 fun fixture(invert: Boolean = false, shape: (Double,Double)->Boolean) = IntArray(n*n) { i ->
  val x=i%n+0.5-6
  val y=i/n+0.5-6
  val ink=shape(x,y)
  if (ink xor invert) 0xff222222.toInt() else 0xfffafafa.toInt()
 }
 fun segment(x: Double, y: Double, a: Double, b: Double, c: Double, d: Double): Double {
  val f=((x-a)*(c-a)+(y-b)*(d-b))/((c-a)*(c-a)+(d-b)*(d-b))
  return hypot(x-a-f.coerceIn(0.0,1.0)*(c-a),y-b-f.coerceIn(0.0,1.0)*(d-b))
 }
 fun search(x:Double,y:Double)=abs(hypot(x-17.0,y-17.0)-8.5)<=1.2 || segment(x,y,23.0,23.0,31.5,31.5)<=1.1
 fun close(x:Double,y:Double)=min(segment(x,y,9.5,9.5,30.5,30.5),segment(x,y,9.5,30.5,30.5,9.5)) <= 1.4
 fun gear(x:Double,y:Double):Boolean {
  val dx=x-20.0; val dy=y-20.0; val r=hypot(dx,dy)
  return r>=4.95 && r <= if(cos(atan2(dy,dx)*8)>0.36) 12.8 else 10.0
 }
 fun detect(a: IntArray) = VisualIconMatcher.detect(a,n,n)
 val searchId = VisualIconMatcher.Icon.SEARCH
 val closeId = VisualIconMatcher.Icon.CLOSE
 val gearId = VisualIconMatcher.Icon.SETTINGS
 check(detect(fixture(shape=::search))==searchId) {"search"}
 check(detect(fixture(true,::search))==searchId) {"white icon on a dark theme"}
 check(detect(fixture(shape=::close))==closeId) {"close"}
 check(detect(fixture(shape=::gear))==gearId) {"settings"}
 check(detect(fixture { x,y -> abs(hypot(x-20,y-20)-8.5)<1.35 })==null) {"plain circle not search"}
 check(detect(fixture { x,y -> (abs(x-20)<1.4 && y in 9.0..31.0) || (abs(y-20)<1.4 && x in 9.0..31.0) })==null) {"plus not close"}
 check(detect(fixture { _,_ -> false })==null) {"blank"}
 check(detect(fixture { x,y -> x in 9.0..30.0 && y in 9.0..30.0 })==null) {"square"}
 check(VisualIconMatcher.fromCommand("крестик")==null)
 check(VisualIconMatcher.fromCommand("лупу")==searchId)
 check(VisualIconMatcher.fromCommand("шестеренку")==gearId)
 check(VisualIconMatcher.fromCommand("отправить")==null)
 // Common look-alikes are not assigned to a known action.
 check(detect(fixture { x,y -> abs(x-20)<1.2 && y in 9.0..31.0 ||
  abs(y-20)<1.3 && x in 10.0..24.0 })==null) {"incomplete plus"}
 check(detect(fixture { x,y -> y in 10.0..30.0 && x in 10.0..30.0 &&
  listOf(11.0,20.0,29.0).any { abs(y-it)<1.4 } })==null) {"menu"}
 check(detect(fixture { x,y ->
  val dx=x-20; val dy=y-20
  val star=cos((atan2(dy,dx)-Math.PI/2)*6)>0.25
  hypot(dx,dy) in 5.0..(if (star) 13.0 else 7.5)
 })==null) {"hollow six-point star, not a gear"}
 println("15 visual glyph checks passed")
}
