package com.example.aiphoneassistant

internal object ScreenReadRequest {
 private val phrases = setOf(
  "прочитай экран", "прочти экран", "что на экране", "прочитай текст на экране", "прочти текст на экране",
  "что видно на экране", "что сейчас на экране", "какие кнопки на экране", "какие значки на экране",
  "опиши экран", "прочитай что на экране", "прочитай текущий экран", "что написано на экране"
 )
 fun matches(raw: String): Boolean {
  val key = ScreenCommand.key(raw)
   .removePrefix("дипсик ").removePrefix("помощник ").removePrefix("пожалуйста ")
   .removeSuffix(" пожалуйста")
  return key in phrases
 }
}
