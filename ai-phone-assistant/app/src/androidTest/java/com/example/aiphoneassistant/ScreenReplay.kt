package com.example.aiphoneassistant

import android.app.Instrumentation
import android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Exercise the real service against a different package, with observable results and no network. */
internal object ScreenReplay {
 fun run(test: Instrumentation): String {
  val ui = test.getUiAutomation(FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  val fixture = test.context.packageName
  val target = test.targetContext.packageName
  fun onShell(command: String): String =
   ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command)).bufferedReader().use { it.readText() }

  fun marker(): String {
   val file = onShell("run-as $fixture cat files/replay-result.txt").trim()
   if (file.isNotBlank()) return file
   val root = ui.rootInActiveWindow ?: return ""
   try {
    if (root.packageName?.toString() != fixture) return ""
    val matches = root.findAccessibilityNodeInfosByText("RESULT=")
    try { return matches.firstNotNullOfOrNull { it.text?.toString()?.takeIf { value -> value.startsWith("RESULT=") }?.removePrefix("RESULT=") }.orEmpty() }
    finally { matches.forEach { it.recycle() } }
   } finally { root.recycle() }
  }
  fun hasFixtureForeground(): Boolean = PhoneAccessibilityService.instance?.isForeground(fixture) == true
  fun report(mode: String) {
   test.sendStatus(0, android.os.Bundle().apply { putString("stream", "UI_CASE_OK: $mode\n") })
  }
  fun waitFor(attempts: Int = 100, predicate: () -> Boolean): Boolean {
   repeat(attempts) { if (predicate()) return true; SystemClock.sleep(120) }
   return false
  }
  fun launch(mode: String) {
   onShell("run-as $fixture rm -f files/replay-result.txt")
   val output = onShell("am start -W -f 0x30000000 -n $fixture/com.example.aiphoneassistant.ReplayFixtureActivity --es mode $mode")
   check(!output.contains("Error")) { "Fixture did not start: $mode" }
   check(waitFor { marker() == "$mode:none" && hasFixtureForeground() }) {
    val top = onShell("dumpsys activity activities").lineSequence().filter { it.contains("topResumedActivity") }
     .take(3).joinToString(" ")
    "Missing initial fixture state: $mode, marker=${marker()}, top=$top, launch=${output.trim()}"
   }
  }
  // Starting instrumentation may force-stop the target and its already enabled service.
  // Bring the target back to foreground, then change the test-only setting to trigger a fresh bind.
  onShell("am start -W -n $target/com.example.aiphoneassistant.MainActivity")
  onShell("settings put secure accessibility_enabled 0")
  onShell("settings delete secure enabled_accessibility_services")
  SystemClock.sleep(900)
  onShell("settings put secure enabled_accessibility_services $target/.PhoneAccessibilityService")
  onShell("settings put secure accessibility_enabled 1")
  check(waitFor(250) { PhoneAccessibilityService.instance != null }) {
   val detail = onShell("dumpsys accessibility").lineSequence()
    .filter { it.contains("Bound services", true) || it.contains("Enabled services", true) || it.contains("Binding services", true) }
    .take(6).joinToString(" ")
   "Accessibility service not connected for $target. $detail"
  }
  val outcomes = mutableListOf<String>()
  fun click(mode: String, label: String, expected: String, clickExpected: Boolean, pkg: String = fixture) {
   launch(mode)
   val done = CountDownLatch(1)
   var clicked = false
   test.runOnMainSync {
    checkNotNull(PhoneAccessibilityService.instance).clickAfterLaunch(pkg, label, onStep = { success, _ ->
     clicked = success
     done.countDown()
    })
   }
   check(done.await(10, TimeUnit.SECONDS)) { "Click callback timed out: $mode" }
   check(clicked == clickExpected && waitFor { marker() == "$mode:$expected" }) { "Unexpected $mode: clicked=$clicked, marker=${marker()}" }
   outcomes += mode
   report(mode)
  }
  click("unique", "Поиск", "primary", true)
  click("duplicate", "Поиск", "none", false)
  click("safe_list", "первый вариант", "first", true)
  click("blocked_first", "первый вариант", "none", false)
  click("blank_first", "первый вариант", "none", false)
  click("wrong", "Поиск", "none", false, pkg = "org.example.foreign_fixture")
  fun verifyFill(mode: String, actual: String, verified: Boolean) {
   launch(mode)
   val done = CountDownLatch(1)
   var reply = ""
   test.runOnMainSync {
    checkNotNull(PhoneAccessibilityService.instance).fillAfterLaunch(fixture, listOf("Поиск"), "Вологодская 11",
     callback = { reply = it; done.countDown() })
   }
   check(done.await(10, TimeUnit.SECONDS) && waitFor { marker() == "$mode:$actual" }) {
    "Unexpected actual text in $mode: ${marker()}"
   }
   check(if (verified) reply.startsWith("Ввёл текст") else reply.startsWith("Не смог подтвердить")) {
    "Wrong success claim in $mode; actual '$actual', reply '$reply'"
   }
   outcomes += mode
   report(mode)
  }
  verifyFill("fill", "Вологодская 11", verified = true)
  verifyFill("fill_truncated", "Волого", verified = false)
  verifyFill("fill_rollback", "", verified = false)
  val actions = PhoneActions(test.targetContext)
  val settings = "com.android.settings"
  fun dispatch(response: String, command: String, changeScreen: Boolean): String {
   launch("unique")
   val original = checkNotNull(PhoneAccessibilityService.instance?.foregroundWindow())
   val catalog = actions.voiceCatalog(original, command)
   val fixtureId = catalog.apps.indexOfFirst { it.component.packageName == fixture }
   check(fixtureId >= 0) { "Replay fixture launcher is not visible to the production catalog" }
   if (changeScreen) {
    onShell("am start -W -a android.settings.SETTINGS")
    check(waitFor { PhoneAccessibilityService.instance?.isForeground(settings) == true }) {
     "Android Settings did not become the visible screen"
    }
   }
   val decoded = DeepSeekClient.decodePlan(JSONObject(response.replace("FIXTURE", fixtureId.toString())), command, catalog)
   val plan = actions.bindVoiceToScreen(command, decoded, original)
   val finished = CountDownLatch(1)
   var reply = ""
   test.runOnMainSync { actions.executeVoice(plan) { reply = it; finished.countDown() } }
   check(finished.await(9, TimeUnit.SECONDS)) { "Voice dispatch did not complete for $command" }
   return reply
  }
  val proposedClick = """{"protocol":2,"action":"click","app_id":FIXTURE,"target":"Поиск"}"""
  check(dispatch(proposedClick, "Нажми Поиск", changeScreen = true) == VoiceScreenGuard.CHANGED)
  check(PhoneAccessibilityService.instance?.isForeground(settings) == true && marker() == "unique:none") {
   "A delayed contextual click pulled the fixture back or clicked its button"
  }
  outcomes += "late_context_click"
  report("late_context_click")
  for (kind in listOf("back", "scroll_down")) {
   check(dispatch("""{"protocol":2,"action":"$kind"}""", "Действие на текущем экране", changeScreen = true) == VoiceScreenGuard.CHANGED)
   check(PhoneAccessibilityService.instance?.isForeground(settings) == true)
   outcomes += "late_$kind"
   report("late_$kind")
  }
  check(dispatch(proposedClick, "Нажми Поиск", changeScreen = false).startsWith("Нажал"))
  check(waitFor { marker() == "unique:primary" })
  outcomes += "stable_context_click"
  report("stable_context_click")
  check(dispatch(proposedClick, "Открой Replay QA и нажми Поиск", changeScreen = true).startsWith("Нажал"))
  check(waitFor { hasFixtureForeground() && marker() == "unique:primary" })
  outcomes += "explicit_target_click"
  report("explicit_target_click")

  val focus = checkNotNull(PhoneAccessibilityService.instance?.foregroundWindow())
  val fixtureApp = actions.voiceCatalog(focus, "введи Вологодская 11 в поле Поиск").apps.single { it.component.packageName == fixture }
  val initial = VoicePlan("sequence", fixtureApp, "", "", "", listOf(
   VoiceStep("open_app", "", ""), VoiceStep("fill", "Поиск", "Вологодская 11")))
  var reply = ""
  fun verifyDeferred(mode: String, wanted: String, reported: String, outcome: String) {
   launch(mode)
   val original = checkNotNull(PhoneAccessibilityService.instance?.foregroundWindow())
   val stopped = CountDownLatch(1)
   var checkpoint: VoicePlan? = null
   test.runOnMainSync {
    actions.executeVoice(initial, onDraftDeferred = { remaining, _ -> checkpoint = remaining }) {
     reply = it
     stopped.countDown()
    }
   }
   check(stopped.await(10, TimeUnit.SECONDS) && reply.contains("Продолжи") && marker() == "$mode:none") {
    "Draft was not deferred without a write: '${marker()}', '$reply'"
   }
   val remaining = checkNotNull(checkpoint)
   check(remaining.action == "fill" && remaining.steps.isEmpty() && remaining.screenGuard?.origin == original)
   check(PhoneAccessibilityService.instance?.hasDraftAnchor(original, "Поиск") == true)
   SystemClock.sleep(1700)
   val resumed = CountDownLatch(1)
   test.runOnMainSync {
    actions.executeVoice(remaining, onlyWriteDraft = true) { reply = it; resumed.countDown() }
   }
   check(resumed.await(10, TimeUnit.SECONDS) && reply.startsWith(reported) &&
    waitFor { marker() == "$mode:$wanted" }) { "Wrong remaining-write result: '${marker()}', '$reply'" }
   outcomes += outcome
   report(outcome)
  }
  verifyDeferred("fill_deferred", "Вологодская 11", "Ввёл текст", "defer_then_one_write")
  verifyDeferred("fill_deferred_manual", "мой черновик", "В поле уже есть другой текст", "resume_preserves_manual_draft")
  verifyDeferred("fill_deferred_equal", "Вологодская 11", "Этот текст уже введён", "resume_same_text_no_write")

  launch("fill_unverified")
  val uncertain = CountDownLatch(1)
  var savedUnverified = false
  test.runOnMainSync {
   actions.executeVoice(initial.copy(action = "fill", target = "Поиск", value = "Вологодская 11", steps = emptyList()),
    onDraftDeferred = { _, _ -> savedUnverified = true }) { reply = it; uncertain.countDown() }
  }
  check(uncertain.await(9, TimeUnit.SECONDS) && reply.startsWith("Не смог подтвердить") && !savedUnverified &&
   waitFor { marker() == "fill_unverified:attempted:1" }) {
   "An unverified Android ACK was retried, resumed or reported as success: '${marker()}', '$reply'"
  }
  outcomes += "unverified_ack_not_resumable"
  report("unverified_ack_not_resumable")
  return outcomes.joinToString(", ")
 }
}
