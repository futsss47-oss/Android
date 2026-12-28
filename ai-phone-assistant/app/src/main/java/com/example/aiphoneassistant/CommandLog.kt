package com.example.aiphoneassistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.widget.*

/** Only controlled events and counts. No screen text, speech, model responses or credentials. */
internal object CommandLog {
 private val rows=java.util.ArrayDeque<String>()
 private var turn=0
 @Synchronized fun begin(giga:Boolean, alternatives:Int) {
  turn++
  add("Голос "+(if(giga)"GigaAM" else "Vosk")+" · вариантов "+alternatives)
 }
 @Synchronized fun add(event:String) {
  if(rows.size>=100)rows.removeFirst()
  rows.addLast(java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.ROOT).format(java.util.Date())+" #"+turn+" "+event)
 }
 @Synchronized fun report()="AI Phone Assistant 0.17.2 · Android "+android.os.Build.VERSION.RELEASE+"\n"+rows.joinToString("\n")
 fun outcome(message:String,failed:Boolean=false) {
  val status=when {
   "не наш" in message.lowercase() -> "элемент не найден"
   "несколько" in message.lowercase() -> "несколько совпадений"
   "изменил" in message.lowercase() -> "экран изменился"
   "вовремя" in message -> "таймаут"
   failed || "не удалось" in message.lowercase() -> "остановка"
   else -> "получен ответ исполнителя"
  }
  add(status)
 }
 fun show(a:Activity) {
  val content=report()
  val view=TextView(a).apply { text=content;setTextIsSelectable(true);setPadding(24,16,24,16) }
  val scroll=ScrollView(a).apply { addView(view) }
  AlertDialog.Builder(a).setTitle("Журнал команд").setMessage("Последние 100 событий в памяти процесса. Без фраз, адресов и снимков. Проверь перед отправкой.")
   .setView(scroll).setPositiveButton("Поделиться"){_,_->
    a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,content),"Отправить журнал"))
   }.setNegativeButton("Закрыть",null).setNeutralButton("Очистить"){_,_-> synchronized(this){rows.clear();turn=0} }.show()
  scroll.post { scroll.fullScroll(android.view.View.FOCUS_DOWN) }
 }
}
