package com.example.aiphoneassistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

internal object RussianVoice {
 const val PREFS = "russian_voice"
 const val ENGINE = "engine"
 const val NAME = "name"
 const val SAMPLE = "Открываю «Сверхурочные». Переработка за ноябрь: двадцать два часа. Позвоню позже."

 fun settings(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

 fun installedRussianVoices(engine: TextToSpeech): List<Voice> = engine.voices.orEmpty()
  .filter { it.locale.language == "ru" && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
  .sortedWith(compareBy<Voice> { it.isNetworkConnectionRequired }
   .thenByDescending { it.locale.country == "RU" }
   .thenByDescending { it.quality }
   .thenBy { it.latency }
   .thenBy { it.name })

 fun select(engine: TextToSpeech, chosenName: String?): Voice? {
  val voices = installedRussianVoices(engine)
  val selected = voices.firstOrNull { it.name == chosenName }
  // Do not switch to a cloud voice unless the user selects it explicitly.
  return (listOfNotNull(selected) + voices.filterNot { it.isNetworkConnectionRequired }).distinct()
   .firstOrNull { engine.setVoice(it) == TextToSpeech.SUCCESS && engine.voice?.name == it.name &&
    engine.voice?.locale?.language == "ru" }
 }

 fun spokenText(message: String): String = message
  .replace(Regex("\\[([^\\]]+)]\\(https?://[^)]+\\)"), "$1")
  .replace(Regex("https?://\\S+"), "ссылка на экране")
  .replace(Regex("[*_`]+"), "")
  .trim()
}
