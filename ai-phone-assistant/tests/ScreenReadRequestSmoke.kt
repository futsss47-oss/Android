package com.example.aiphoneassistant

fun main() {
 for (text in listOf("Прочитай экран", "Дипсик, что на экране?", "Какие значки на экране?",
   "Какие кнопки на экране?", "Опиши экран, пожалуйста", "Что написано на экране?")) {
  check(ScreenReadRequest.matches(text)) { text }
 }
 for (text in listOf("Не читай экран", "Открой Озон и прочитай экран", "А экран прочитать можешь?",
   "Открой настройки экрана", "Нажми кнопку на экране")) {
  check(!ScreenReadRequest.matches(text)) { text }
 }
 println("11 screen-read routing cases passed.")
}
