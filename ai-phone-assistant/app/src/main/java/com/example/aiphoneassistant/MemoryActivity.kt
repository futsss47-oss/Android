package com.example.aiphoneassistant

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.*

class MemoryActivity : Activity() {
 private val memory by lazy { AssistantMemory(this) }
 private val actions by lazy { PhoneActions(this) }

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  render()
 }

 private fun render() {
  val content = LinearLayout(this).apply {
   orientation = LinearLayout.VERTICAL
   setPadding(32, 32, 32, 32)
  }
  content.addView(TextView(this).apply { text = "Память помощника"; textSize = 24f })
  val appLabels = actions.savedLabels()
  for (kind in MemoryKind.entries) {
   content.addView(TextView(this).apply { text = kind.title; textSize = 19f })
   if (kind == MemoryKind.APPS) content.addView(Button(this).apply {
    text = "Проверить название"
    isAllCaps = false
    setOnClickListener { checkAppName() }
   })
   for ((alias, value) in memory.entries(kind)) {
    val label = if (kind == MemoryKind.APPS) appLabels[alias] ?: value else value
    content.addView(Button(this).apply {
     text = "$alias → $label"
     setOnClickListener {
      AlertDialog.Builder(this@MemoryActivity).setTitle(alias)
       .setItems(arrayOf("Изменить", "Удалить")) { _, index ->
        if (index == 0) edit(kind, alias, value)
        else { memory.save(kind, alias, null); render() }
       }.show()
     }
    })
   }
   content.addView(Button(this).apply {
    text = "Добавить"
    contentDescription = "Добавить: ${kind.title}"
    setOnClickListener { edit(kind) }
   })
  }
  setContentView(ScrollView(this).apply { addView(content) })
 }

 private fun checkAppName() {
  val input = EditText(this).apply { hint = "Например, Озон"; setSingleLine() }
  AlertDialog.Builder(this).setTitle("Как ты называешь приложение?")
   .setView(input).setNegativeButton("Отмена", null).setPositiveButton("Проверить") { _, _ ->
    val name = input.text.toString().trim()
    val apps = actions.availableApps()
    val match = if (name.isBlank()) null else actions.lookupLaunch("Открой приложение $name", catalog = apps)
    val details = when {
     match == null -> "Введи только название приложения."
     match.matches.isEmpty() -> match.message
     else -> (if (match.automatic) "Точное совпадение" else "Нужен выбор") + "\n\n" +
      match.matches.take(8).joinToString("\n\n") { "${it.label}\n${it.component.packageName}" }
    }
    val info = AlertDialog.Builder(this).setTitle("Доступных ярлыков — ${apps.size}")
     .setMessage(details).setPositiveButton("Закрыть", null)
    if (match != null && !match.automatic) info.setNeutralButton("Выбрать ярлык") { _, _ ->
     AppPicker.show(this, "Запомнить как «$name»", apps, match.matches) { app ->
      val reason = actions.rememberApp(name, app)
      Toast.makeText(this, reason ?: "Сохранено в памяти", Toast.LENGTH_LONG).show()
      render()
     }
    }
    info.show()
   }.show()
 }

 private fun edit(kind: MemoryKind, oldAlias: String? = null, oldValue: String = "") {
  val alias = EditText(this).apply {
   hint = kind.hint
   setText(oldAlias)
   isEnabled = oldAlias == null
  }
  val value = EditText(this).apply {
   hint = when(kind) {
    MemoryKind.PLACES -> "Адрес"
    MemoryKind.PREFERENCES -> "Значение (хранится на телефоне)"
    MemoryKind.WORKFLOWS -> "Открой Сверхурочные; нажми Табель; нажми Декабрь"
    else -> "Имя или @username в Telegram"
   }
   setText(oldValue)
  }
  val fields = LinearLayout(this).apply {
   orientation = LinearLayout.VERTICAL
   setPadding(32, 0, 32, 0)
   addView(alias)
   if (kind != MemoryKind.APPS) addView(value)
  }
  val dialog = AlertDialog.Builder(this).setTitle(kind.title).setView(fields)
   .setNegativeButton("Отмена", null)
   .setPositiveButton(if (kind == MemoryKind.APPS) "Выбрать приложение" else "Сохранить", null)
   .create()
  dialog.setOnShowListener {
   dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
    val key = spokenKey(alias.text.toString())
    if (key.isEmpty()) { alias.error = "Введите название"; return@setOnClickListener }
    if (kind == MemoryKind.APPS) {
     val apps = actions.availableApps()
     val suggested = actions.lookupLaunch("Открой приложение $key", catalog = apps)?.matches.orEmpty()
     AppPicker.show(this, "Ярлык для «$key»", apps, suggested) { app ->
      val reason = actions.rememberApp(key, app, replace = oldAlias != null)
      if (reason != null) alias.error = reason else {
       dialog.dismiss()
       render()
      }
     }
    } else {
     val entry = value.text.toString().trim()
     if (entry.isEmpty()) { value.error = "Введите значение"; return@setOnClickListener }
     if (entry.length > 500) { value.error = "До 500 символов"; return@setOnClickListener }
     if (kind == MemoryKind.WORKFLOWS && WorkflowParser.parse(entry) == null) {
      value.error = "Допустимы явно названные приложения, навигация, прокрутка и поиск."
      return@setOnClickListener
     }
     memory.save(kind, key, entry)
     dialog.dismiss()
     render()
    }
   }
  }
  dialog.show()
 }
}
