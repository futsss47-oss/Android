package com.example.aiphoneassistant

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast

/** App-local route management. Selecting a stored route never initiates a click. */
internal class LearnedRouteDialogs(private val activity:Activity,
 private val launch:(LearnedRoute)->Unit) {
 private val store=LearnedRouteStore(activity)
 @Suppress("DEPRECATION")
 private fun appName(pkg:String) = runCatching {
  val manager=activity.packageManager
  val label=manager.getApplicationLabel(manager.getApplicationInfo(pkg,0)).toString()
   .replace(Regex("""[\p{Cc}\p{Cf}]""")," ").trim().take(60)
  label.takeUnless { it.isBlank() || it==pkg }
 }.getOrNull()
 private fun tell(message:String) = Toast.makeText(activity,message,Toast.LENGTH_LONG).show()
 fun show() {
  val enabled=store.isEnabled()
  val receipt=LearnedRouteIntegration.review(activity)
  val rows=if(enabled) store.all() else emptyList()
  val options=mutableListOf<Pair<String,()->Unit>>()
  if (receipt!=null) options += "Сохранить последний успешный маршрут…" to { review(receipt) }
  val names=rows.map { it.packageName }.distinct().associateWith(::appName)
  val versions=names.keys.associateWith { LearnedRouteIntegration.version(activity,it) }
  rows.forEach { route ->
   val name=names[route.packageName] ?: route.packageName
   val state=when(versions[route.packageName]) {
    null -> " · недоступно"
    route.packageVersion -> ""
    else -> " · версия изменилась"
   }
   options += "$name$state\n${route.steps.joinToString(" → ")}" to { details(route) }
  }
  if(enabled && rows.isNotEmpty()) options += "Удалить все маршруты…" to {
   confirm("Удалить все маршруты?","Сохранённые маршруты нельзя будет восстановить.","Удалить") {
    LearnedRouteIntegration.invalidate()
    tell(if(store.clear()) "Маршруты удалены." else "Не удалось удалить маршруты.")
   }
  }
  options += (if(enabled) "Выключить память и удалить маршруты…" else "Включить память маршрутов…") to {
   confirm(if(enabled) "Выключить память?" else "Запоминать успешные маршруты?",
    if(enabled) "Все сохранённые маршруты будут удалены." else
     "После успешной навигации вернись сюда в течение пяти минут и нажми «Сохранить». Записываются только приложение, версия и названия подтверждённых переходов. Без записи экрана и без отправки в сеть.",
    if(enabled) "Выключить и удалить" else "Включить") {
     LearnedRouteIntegration.invalidate()
     if(!store.setEnabled(!enabled)) tell("Не удалось изменить настройку памяти.")
     show()
    }
  }
  AlertDialog.Builder(activity).setTitle("Изученные маршруты · "+if(enabled) "память включена" else "память выключена")
   .setItems(options.map{it.first}.toTypedArray()){_,index->options[index].second.invoke()}
   .setNegativeButton("Закрыть",null).show()
 }
 private fun confirm(title:String,message:String,action:String,yes:()->Unit) {
  AlertDialog.Builder(activity).setTitle(title).setMessage(message).setNegativeButton("Отмена",null)
   .setPositiveButton(action){_,_->yes()}.show()
 }
 private fun review(r:LearnedRouteIntegration.Receipt) {
  confirm("Сохранить подтверждённые переходы?",r.packageName+" · код версии "+r.version+"\n\n"+r.steps.joinToString(" → "),"Сохранить") {
   tell(if(LearnedRouteIntegration.saveAfterReview(activity,r)) "Маршрут сохранён на телефоне." else "Маршрут устарел или память отключена.")
  }
 }
 private fun details(route:LearnedRoute) {
  val ok=LearnedRouteIntegration.canReplay(activity,route)
  val dialog=AlertDialog.Builder(activity).setTitle("Сохранённый маршрут")
   .setMessage(route.packageName+" · код версии "+route.packageVersion+"\n\n"+route.steps.joinToString(" → ")+"\n\n"+
    if(ok) "Только локальные переходы: сначала проверю приложение и каждую кнопку. Если кнопка пропала или неоднозначна, остановлюсь."
    else "Версия приложения изменилась или оно недоступно. Запуск запрещён; пройди и сохрани маршрут заново.")
   .setNegativeButton("Закрыть",null)
   .setNeutralButton("Удалить…"){_,_->confirm("Удалить этот маршрут?",route.steps.joinToString(" → "),"Удалить") {
    tell(if(store.delete(route.id)) "Маршрут удалён." else "Не удалось удалить маршрут.")
   }}
  if (ok) dialog.setPositiveButton("Выбрать для повтора"){_,_->launch(route)}
  dialog.show()
 }
}
