package com.example.aiphoneassistant

fun main() {
 val expected = listOf("Стоп", "а останови диалог", "Ну, пожалуйста, закончи диалог!",
  "Заверши разговор, пожалуйста", "так стоп", "ОСТАНОВИ ДИАЛОГ")
 val rejected = listOf("не останавливай диалог", "не стоп", "а останови диалог и открой карты",
  "скажи стоп", "кнопка стоп", "если скажу стоп", "стоп музыка", "пожалуйста, не останавливай диалог")
 expected.forEach { check(DialogueControls.isStop(it)) { "not accepted: $it" } }
 rejected.forEach { check(!DialogueControls.isStop(it)) { "incorrectly accepted: $it" } }
 println("Dialogue control checks passed (${expected.size + rejected.size} cases)")
}
