package com.example.aiphoneassistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

/** A separate test APK with deterministic state markers, never shipped in the assistant. */
class ReplayFixtureActivity : Activity() {
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  render()
 }
 override fun onNewIntent(intent: Intent) {
  super.onNewIntent(intent)
  setIntent(intent)
  render()
 }
 private fun render() {
  val mode = intent.getStringExtra("mode") ?: "unique"
  val surface = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 16) }
  val result = TextView(this).apply { text = "RESULT=none" }
  surface.addView(result)
  fun report(value: String) {
   result.text = "RESULT=$value"
   val file = FileOutputStream(File(filesDir, "replay-result.txt"))
   try { file.write("$mode:$value".toByteArray(StandardCharsets.UTF_8)) }
   finally { file.close() }
  }
  fun button(label: String, key: String) {
   surface.addView(Button(this).apply { text = label; setOnClickListener { report(key) } })
  }
  when (mode) {
   "unique", "wrong" -> button("Поиск", "primary")
   "duplicate" -> { button("Поиск", "primary"); button("Поиск", "secondary") }
   "fill" -> surface.addView(EditText(this).apply {
    hint = "Поиск"
    setSingleLine()
    showSoftInputOnFocus = false
    addTextChangedListener(object : TextWatcher {
     override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
     override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
     override fun afterTextChanged(s: Editable?) { report(s.toString()) }
    })
   })
   "safe_list", "blocked_first", "blank_first" -> {
    val popup = LinearLayout(this).apply {
     orientation = LinearLayout.VERTICAL
     contentDescription = "Выпадающий список"
     importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }
    val first = when (mode) { "blocked_first" -> "Отправить"; "blank_first" -> ""; else -> "Озон" }
    for (i in 0..1) {
     val label = if (i == 0) first else "Wildberries"
     popup.addView(RadioButton(this).apply {
      text = label
      importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
      setOnClickListener { report(if (i == 0) "first" else "second") }
     })
    }
    surface.addView(popup)
   }
  }
  setContentView(surface)
  report("none")
 }
}
