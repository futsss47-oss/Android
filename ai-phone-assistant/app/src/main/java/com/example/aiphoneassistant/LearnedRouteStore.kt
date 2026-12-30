package com.example.aiphoneassistant

import android.content.Context
import android.os.Build
import java.io.File

/** Local only: noBackupFilesDir is excluded from Android Auto Backup. The app runs in one process. */
internal class LearnedRouteStore(context: Context) {
 private val app = context.applicationContext
 private val ledger = LearnedRouteLedger(File(app.noBackupFilesDir, "learned-routes"),
  packageAllowed = { it != app.packageName && !DropdownCommand.blockedPackage(it) })
 fun isEnabled() = ledger.isEnabled()
 fun setEnabled(enabled: Boolean) = ledger.setEnabled(enabled)
 fun all() = ledger.all()
 fun clear() = ledger.clear()
 fun delete(id: String) = ledger.delete(id)

 @Suppress("DEPRECATION")
 private fun installedVersion(pkg: String): Long? = try {
  val info = app.packageManager.getPackageInfo(pkg, 0)
  if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
 } catch (_: Exception) { null }

 fun list(packageName: String, packageVersion: Long): List<LearnedRoute> =
  if (packageVersion > 0 && installedVersion(packageName) == packageVersion) ledger.list(packageName,packageVersion)
  else emptyList()

 fun learnVerified(pkg:String,version:Long,steps:List<String>):LearnedRoute? =
  if(installedVersion(pkg)==version) ledger.learnVerified(pkg,version,steps) else null

 fun saveConfirmed(packageName: String, packageVersion: Long, confirmedSteps: List<String>,
  goalReached: Boolean, userApproved: Boolean): LearnedRoute? =
  if (goalReached && userApproved && installedVersion(packageName) == packageVersion)
   ledger.saveConfirmed(packageName,packageVersion,confirmedSteps,goalReached,userApproved) else null
}
