package com.example.aiphoneassistant

import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

/** Opt-in, short-lived recording of named navigation taps in one chosen app.
 * No screenshots, typed text, notification text, coordinates, or network activity.
 * A recipe is merely proposed until the user reviews and explicitly saves it.
 */
internal object RecordingReview {
 private var proposed:Pair<String,String>?=null
 private var empty=false
 fun offer(value:Pair<String,String>?){proposed=value;empty=value==null}
 fun take():Pair<Boolean,Pair<String,String>?> {
  val value=empty to proposed;empty=false;proposed=null;return value
 }
}
internal class WorkflowRecorder(
 private val name:String,private val app:PhoneActions.InstalledApp,
 private val now:()->Long=SystemClock::elapsedRealtime
) {
 private val expires=now()+90_000
 private val labels=mutableListOf<String>()
 val count get()=labels.size
 val expired get()=now()>=expires || labels.size>=10
 val appPackage get()=app.component.packageName
 fun observe(event:AccessibilityEvent) {
  if(expired || event.eventType!=AccessibilityEvent.TYPE_VIEW_CLICKED || event.packageName?.toString()!=appPackage)return
  val node=event.source?:return
  try{
   if(node.packageName?.toString()!=appPackage || !node.isVisibleToUser || node.isEditable || node.isPassword ||
     !node.isEnabled || !node.isClickable || node.isCheckable)return
   // Only the clicked semantic label, not event text or the rest of the screen.
   val candidates=listOfNotNull(node.text,node.contentDescription).map{it.toString().trim()}.distinct()
   val label=candidates.singleOrNull()?.takeIf(::safeRecordedLabel)?:return
   if(labels.lastOrNull()!=label)labels.add(label)
  }finally{node.recycle()}
 }
 fun recipe():Pair<String,String>? {
  if(labels.isEmpty())return null
  val command=(listOf("Открой "+app.component.packageName) + labels.map{"нажми "+it}).joinToString("; ")
  return if(WorkflowParser.parse(command)!=null) name to command else null
 }
 companion object {
  fun safeRecordedLabel(label:String):Boolean {
   val key=ScreenCommand.key(label)
   if(key in setOf("зарплата","начисления","табель","расчетный листок"))return true
   return label.length in 2..60 && label.matches(Regex("""[\p{L}\s-]+""")) &&
    ScreenCommand.isNavigationLabel(label) && !DropdownCommand.blockingText(label) &&
    !Regex("""(?:парол|секрет|сумм|баланс|зарплат|номер|телефон|адрес|контакт|сообщен|счет|карт[аы]|почт|код|профил|аккаунт|авторизац)""",RegexOption.IGNORE_CASE).containsMatchIn(key)
  }
 }
}
