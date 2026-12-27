package com.example.aiphoneassistant

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class RecognitionSettingsActivity : Activity() {
 private val main = Handler(Looper.getMainLooper())
 private lateinit var status: TextView
 private lateinit var action: Button
 private val refresh = object : Runnable {
  override fun run() {
   showStatus()
   main.postDelayed(this, 350)
  }
 }

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val dp = (20 * resources.displayMetrics.density).toInt()
  val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp, dp, dp, dp) }
  fun label(value: String, size: Float) = TextView(this).apply {
   text = value
   textSize = size
   setPadding(0, 0, 0, dp / 2)
   layout.addView(this)
  }
  label("Распознавание речи", 26f)
  label("GigaAM v4 распознаёт команды на телефоне. Аудио не отправляется. Vosk отвечает за слово «Дипсик» и остаётся запасным.", 16f)
  label("После смены модели начни новый диалог.", 15f)
  val controls = getSharedPreferences("assistant_controls", MODE_PRIVATE)
  label("Ожидание после тишины", 18f)
  val seconds = listOf(3, 5, 10, 15, 30)
  val waitChoice = android.widget.Spinner(this).apply {
   adapter = android.widget.ArrayAdapter(this@RecognitionSettingsActivity, android.R.layout.simple_spinner_dropdown_item, seconds.map { "$it сек" })
   setSelection(seconds.indexOf(controls.getInt("idle_seconds", 5)).coerceAtLeast(0))
   onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
     controls.edit().putInt("idle_seconds", seconds[position]).apply()
    }
    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
   }
  }
  layout.addView(waitChoice)
  layout.addView(android.widget.Switch(this).apply {
   text="Плавающая панель во время голосового диалога"
   isChecked=controls.getBoolean("overlay_enabled",false)
   setOnCheckedChangeListener { _,enabled -> controls.edit().putBoolean("overlay_enabled",enabled).apply() }
  })
  layout.addView(android.widget.Switch(this).apply {
   text="Режим подсказок: выделять кнопку вместо нажатия"
   isChecked=controls.getBoolean("guide_only",false)
   setOnCheckedChangeListener { _,enabled -> controls.edit().putBoolean("guide_only",enabled).apply() }
  })
  label("Можно сказать «Дипсик, открой Озон» одной фразой. Во время выполнения — «Стоп».", 15f)
  status = label("", 16f)
  action = Button(this).apply { isAllCaps = false; setOnClickListener { toggle() }; layout.addView(this) }
  layout.addView(Button(this).apply { text = "Назад"; isAllCaps = false; setOnClickListener { finish() } })
  setContentView(ScrollView(this).apply { addView(layout) })
  showStatus()
 }

 override fun onResume() { super.onResume(); main.removeCallbacks(refresh); refresh.run() }
 override fun onPause() { main.removeCallbacks(refresh); super.onPause() }

 private fun showStatus() {
  val progress = GigaAmModels.progress
  val installed = GigaAmModels.files(this) != null
  val enabled = GigaAmModels.enabled(this)
  val supported = GigaAmModels.supported()
  action.isEnabled = supported && (progress != null || DialogueService.instance == null)
  status.text = when {
   !supported -> "GigaAM недоступна на этой архитектуре. Используется Vosk."
   progress != null -> if (progress < 99) "Скачиваю модель: $progress%" else "Проверяю файл модели…"
   DialogueService.instance != null -> "Сначала останови текущий голосовой диалог."
   installed && enabled -> "Для команд выбрана GigaAM v4."
   installed -> "Активен Vosk. Модель GigaAM уже скачана."
   else -> GigaAmModels.failure ?: "Активен Vosk. Для GigaAM нужно скачать около 242 МБ."
  }
  action.text = when {
   progress != null -> "Отменить загрузку"
   installed && enabled -> "Вернуться на Vosk"
   installed -> "Включить GigaAM v4"
   else -> "Скачать GigaAM v4"
  }
 }

 private fun toggle() {
  when {
   GigaAmModels.progress != null -> GigaAmModels.cancel()
   DialogueService.instance != null -> Unit
   GigaAmModels.files(this) != null -> GigaAmModels.setEnabled(this, !GigaAmModels.enabled(this))
   else -> AlertDialog.Builder(this).setTitle("Скачать около 242 МБ?")
    .setMessage("Лучше по Wi-Fi. После проверки модель включится. Для распознавания интернет больше не нужен.")
    .setNegativeButton("Не сейчас", null).setPositiveButton("Скачать") { _, _ -> GigaAmModels.begin(this); showStatus() }
    .show()
  }
  showStatus()
 }
}
