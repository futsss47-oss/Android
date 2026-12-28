package com.example.aiphoneassistant

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.example.aiphoneassistant.PhoneActions.InstalledApp

/** Suggestions are a sort order, never a filter on the user's manual choice. */
internal object AppPicker {
 fun show(activity: Activity, title: String, apps: List<InstalledApp>,
  suggestions: List<InstalledApp> = emptyList(), pick: (InstalledApp) -> Unit) {
  val current = apps.associateBy { it.component }
  val ranked = (suggestions.mapNotNull { current[it.component] } + apps).distinctBy { it.component }
  val grouped = ranked.groupingBy { it.component.packageName }.eachCount()
  val index = ranked.nameIndex()
  val content = LinearLayout(activity).apply {
   orientation = LinearLayout.VERTICAL
   val pad = (16 * resources.displayMetrics.density).toInt()
   setPadding(pad, 0, pad, 0)
  }
  val input = EditText(activity).apply {
   hint = "Название или часть имени пакета"
   setSingleLine()
  }
  val status = TextView(activity)
  val list = ListView(activity)
  content.addView(input)
  content.addView(status)
  content.addView(list, LinearLayout.LayoutParams(-1, (activity.resources.displayMetrics.heightPixels * 0.46).toInt()))
  val dialog = AlertDialog.Builder(activity).setTitle(title).setView(content)
   .setNegativeButton("Отмена", null).create()
  fun render(query: String) {
   val rows = if (query.isBlank()) ranked else index.suggestions(listOf(query), typing = true)
   status.text = when {
    ranked.isEmpty() -> "Android не показал доступных ярлыков в этом профиле."
    rows.isEmpty() -> "Совпадений нет. Очисти поиск, чтобы увидеть все ярлыки."
    query.isNotBlank() -> "Найдено " + rows.size + " из " + ranked.size
    suggestions.isNotEmpty() -> "Сначала похожие. Всего ярлыков — " + ranked.size
    else -> "Все доступные ярлыки — " + ranked.size
   }
   list.adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_1,
    rows.map { app ->
     val source = if (grouped[app.component.packageName] == 1) app.component.packageName
      else app.component.flattenToShortString()
     app.label + "\n" + source
    })
   list.setOnItemClickListener { _, _, position, _ ->
    val selected = rows.getOrNull(position) ?: return@setOnItemClickListener
    dialog.dismiss()
    pick(selected)
   }
  }
  input.addTextChangedListener(object : TextWatcher {
   override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
   override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
   override fun afterTextChanged(s: Editable?) = render(s.toString().trim())
  })
  render("")
  dialog.show()
 }
}
