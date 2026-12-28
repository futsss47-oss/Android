package com.example.aiphoneassistant

import android.content.Context
import android.os.Build
import android.os.SystemClock

/** Single-use, short-lived success receipt. Never contains goals, field values, screenshots,
 * coordinates, accessibility IDs or free-form screen labels. Lost on process death by design. */
internal object LearnedRouteIntegration {
 data class Receipt(val packageName:String, val version:Long, val steps:List<String>, val expiresAt:Long)
 private var pending:Receipt? = null
 private var generation = 0L
 fun invalidate() { generation++; pending = null }
 @Suppress("DEPRECATION")
 fun version(context:Context,pkg:String):Long? = runCatching {
  val info = context.packageManager.getPackageInfo(pkg,0)
  if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
 }.getOrNull()?.takeIf { it > 0 }

 fun beginLesson(context:Context,pkg:String):((List<String>)->Unit)? {
  invalidate()
  val session = generation
  val store = LearnedRouteStore(context)
  if (!store.isEnabled() || pkg == context.packageName || DropdownCommand.blockedPackage(pkg)) return null
  val v = version(context,pkg) ?: return null
  return { labels ->
   val canonical = labels.mapNotNull { NavigationVisionLabels.label(NavigationGoal.controlKey(it)) }
   if (session == generation && canonical.size == labels.size && canonical.size in 1..5 &&
    canonical.zipWithNext().none { it.first == it.second } && store.isEnabled() && version(context,pkg) == v)
    pending = Receipt(pkg,v,canonical.toList(),SystemClock.elapsedRealtime()+300_000)
  }
 }
 fun review(context:Context):Receipt? {
  val r = pending ?: return null
  if (SystemClock.elapsedRealtime() >= r.expiresAt || !LearnedRouteStore(context).isEnabled() ||
   version(context,r.packageName) != r.version) { invalidate(); return null }
  return r
 }
 fun saveAfterReview(context:Context,receipt:Receipt):Boolean {
  if (review(context) !== receipt) return false
  invalidate()
  return LearnedRouteStore(context).saveConfirmed(receipt.packageName,receipt.version,receipt.steps,
   goalReached = true,userApproved = true) != null
 }
 fun canReplay(context:Context,route:LearnedRoute):Boolean {
  val pkg=route.packageName
  val store=LearnedRouteStore(context)
  return pkg != context.packageName && !DropdownCommand.blockedPackage(pkg) &&
   version(context,pkg)==route.packageVersion && store.isEnabled() &&
   store.list(pkg,route.packageVersion).any {
    it.id==route.id && it.revision==route.revision && it.steps==route.steps
   }
 }
}
