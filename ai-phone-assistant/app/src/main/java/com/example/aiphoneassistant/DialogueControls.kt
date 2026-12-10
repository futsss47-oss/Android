package com.example.aiphoneassistant

import java.util.Locale

/** Exact standalone dialogue controls, allowing a single common ASR filler and «пожалуйста». */
internal object DialogueControls {
 private val nonWord = Regex("[^\\p{L}\\p{N}]+")
 private val prefix = Regex("^(?:а |ну |так )?(?:пожалуйста )?")
 private val phrases = setOf("закончи диалог", "закончи разговор", "закончить диалог",
  "заверши диалог", "заверши разговор", "останови диалог", "стоп")

 fun isStop(text: String): Boolean = text.lowercase(Locale.ROOT).replace(nonWord, " ").trim()
  .replaceFirst(prefix, "").removeSuffix(" пожалуйста") in phrases
}
