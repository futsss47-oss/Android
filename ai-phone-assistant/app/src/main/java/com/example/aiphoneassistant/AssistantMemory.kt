package com.example.aiphoneassistant

import android.content.Context
import org.json.JSONObject
import java.util.Locale

internal fun spokenKey(text: String): String =
 text.lowercase(Locale.ROOT).replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

internal enum class MemoryKind(val title: String, val hint: String) {
 APPS("Приложения", "телега"),
 CONTACTS("Контакты", "жена"),
 PLACES("Места", "дом"),
 PREFERENCES("Предпочтения", "мой автомобиль"),
 WORKFLOWS("Сценарии", "проверка зарплаты")
}

internal class AssistantMemory(context: Context) {
 private val preferences = context.getSharedPreferences("assistant_memory", Context.MODE_PRIVATE)

 fun entries(kind: MemoryKind): Map<String, String> {
  val values = JSONObject(preferences.getString(kind.name, "{}") ?: "{}")
  return values.keys().asSequence().associateWith { values.getString(it) }.toSortedMap()
 }

 fun get(kind: MemoryKind, alias: String) = entries(kind)[spokenKey(alias)]

 fun save(kind: MemoryKind, alias: String, value: String?) {
  val name = spokenKey(alias)
  require(name.isNotEmpty() && name.length <= 100) { "Введите название (до 100 символов)" }
  require(value == null || value.length <= 500) { "Значение слишком длинное" }
  val values = JSONObject(entries(kind))
  if (value == null) values.remove(name) else values.put(name, value)
  preferences.edit().putString(kind.name, values.toString()).apply()
 }
}
