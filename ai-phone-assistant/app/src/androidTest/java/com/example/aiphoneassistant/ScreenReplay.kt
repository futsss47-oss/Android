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
  // Wait for this app's own window before the first action. A fresh emulator can
  // still show its launcher after am start has already returned successfully.
  fun diagnosticVisible():Boolean {
   val root = ui.rootInActiveWindow ?: return false
   try {
    if (root.packageName?.toString() != target) return false
    val items = root.findAccessibilityNodeInfosByText("Проверить план DeepSeek без действий")
    try { return items.any { it.text?.toString() == "Проверить план DeepSeek без действий" && it.isClickable } }
    finally { items.forEach { it.recycle() } }
   } finally { root.recycle() }
  }
  val mainScreen="am start -W -f 0x30000000 -n $target/com.example.aiphoneassistant.MainActivity"
  onShell(mainScreen)
  if (!waitFor(100,::diagnosticVisible)) {
   // No action has been sent yet. Re-foreground once, without restarting instrumentation.
   onShell(mainScreen)
   check(waitFor(150,::diagnosticVisible)) { "Text-only diagnostic button is not available in MainActivity" }
  }
  check(waitFor {
   val root = ui.rootInActiveWindow ?: return@waitFor false
   try {
    val buttons = root.findAccessibilityNodeInfosByText("Проверить план DeepSeek без действий")
    try {
     buttons.singleOrNull { it.text?.toString() == "Проверить план DeepSeek без действий" }
      ?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
    } finally { buttons.forEach { it.recycle() } }
   } finally { root.recycle() }
  }) { "The real dry-run button could not be tapped" }
  check(waitFor {
   val root = ui.rootInActiveWindow ?: return@waitFor false
   try {
    val results = root.findAccessibilityNodeInfosByText("Не отправлено: введи команду")
    try { root.packageName?.toString() == target && results.any { it.text?.toString()?.contains("Не отправлено") == true } }
    finally { results.forEach { it.recycle() } }
   } finally { root.recycle() }
  }) { "Empty dry-run unexpectedly left MainActivity or failed to report the input check" }
  report("text_only_plan_blank_no_dispatch")
  // The host script restores both settings on exit. Only enable the test service now,
  // after the instrumented app has resumed, so no old binding can survive startup.
  onShell("settings put secure enabled_accessibility_services $target/.PhoneAccessibilityService")
  onShell("settings put secure accessibility_enabled 1")
  check(waitFor(375) { PhoneAccessibilityService.instance != null }) {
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
  // Exercise the same resolver used by voice, typed launch and the read-only app check.
  fun candidate(pkg: String, title: String) = PhoneActions.InstalledApp(title, android.content.ComponentName(pkg, "Launcher"))
  val market = candidate("ru.ozon.app.android", "OZON: товары и билеты")
  val wbApp = candidate("com.wildberries.ru", "Wildberries")
  val calendar = candidate("test.agenda", "Календарь")
  val fake = candidate("test.impostor", "Озон")
  val storeApps = (1..245).map { candidate("test.app$it", "App $it") } +
   listOf(market, wbApp, fake, calendar, candidate("test.bank", "Ozon Банк"),
    candidate("org.telegram.messenger", "Telegram"), candidate("com.google.android.youtube", "YouTube"))
  fun lookup(raw: String, vararg other: String) = checkNotNull(actions.lookupLaunch(raw, other.toList(), storeApps)) { raw }
  for (phrase in listOf("Открой Озон", "Запусти приложение OZON", "Зайди в Озон", "Дипсик, открой мне Озон, пожалуйста", "Открой о зон")) {
   val result = lookup(phrase)
   check(result.automatic && result.matches.single() == market) { "Incorrect market identity: $phrase" }
  }
  check(lookup("Открой ВБ").matches.single() == wbApp)
  check(lookup("Открой Календарь").automatic)
  check(lookup("Открой телегу").matches.single().label == "Telegram")
  check(lookup("Открой ютьюб").matches.single().label == "YouTube")
  report("app_lookup_exact")
  val weak = lookup("Открой звон", "Открой Озон")
  check(!weak.automatic && weak.matches.single() == market)
  val similar = lookup("Открой азон")
  check(!similar.automatic && market in similar.matches)
  val conflict = lookup("Открой Озон", "Открой ВБ")
  check(!conflict.automatic && conflict.matches.toSet() == setOf(market, wbApp))
  val duplicate = checkNotNull(actions.lookupLaunch("Открой Календарь", catalog = storeApps + candidate("test.other", "Календарь")))
  check(duplicate.matches.size == 2 && !duplicate.automatic)
  report("app_lookup_choice")
  check(actions.lookupLaunch("Открой Озон", catalog = storeApps - market)?.matches?.isEmpty() == true)
  for (phrase in listOf("Не открывай Озон", "Открой Озон и нажми Поиск", "Введи Озон", "Открой настройки",
   "Открой Озон и найди чай", "Открой сайт ozon.ru", "Открой Озон и оплати")) {
   check(actions.lookupLaunch(phrase, catalog = storeApps) == null) { "Intercepted: $phrase" }
  }
  report("app_lookup_guard")
  val real = checkNotNull(actions.lookupLaunch("Открой Replay QA"))
  check(real.automatic && real.matches.single().component.packageName == fixture)
  val aliasMemory = AssistantMemory(test.targetContext)
  val testAlias = "тест ярлыка replay qa"
  val priorAlias = aliasMemory.get(MemoryKind.APPS, testAlias)
  try {
   aliasMemory.save(MemoryKind.APPS, testAlias, "$fixture/OldLauncher")
   check(actions.lookupLaunch("Открой $testAlias")?.matches == real.matches)
  } finally { aliasMemory.save(MemoryKind.APPS, testAlias, priorAlias) }
  report("app_lookup_installed")
  fun verifyDirectory() {
   // The package and both labels are generated in the test. No production alias can know them.
   val suffix = SystemClock.elapsedRealtime().toString()
   val newcomer = candidate("test.sputnik$suffix", "VegaTools $suffix").copy(appLabel = "Лабораторный журнал $suffix")
   val list = storeApps + newcomer
   val title = "Открой лабораторный журнал $suffix"
   check(actions.lookupLaunch(title, catalog = storeApps)?.matches?.isEmpty() == true)
   val byTitle = checkNotNull(actions.lookupLaunch(title, catalog = list))
   check(byTitle.automatic && byTitle.matches.single() == newcomer)
   val approximate = checkNotNull(actions.lookupLaunch("Открой Вега тулс $suffix", catalog = list))
   check(!approximate.automatic && newcomer in approximate.matches)
   val byPackage = checkNotNull(actions.lookupLaunch("Запусти sputnik$suffix", catalog = list))
   check(!byPackage.automatic && newcomer in byPackage.matches)
   check(actions.lookupLaunch("Открой неизвестный инструмент $suffix", catalog = list)?.matches?.isEmpty() == true)
   val combined = candidate("test.combined$suffix","Радио и музыка $suffix")
   val compound = checkNotNull(actions.lookupLaunch("Открой радио и музыка $suffix",catalog = list + combined))
   check(compound.automatic && compound.matches.single() == combined)
   check(actions.lookupLaunch("Открой радио и музыка $suffix",catalog = list) == null)
   check(actions.lookupLaunch("Открой Календарь и Telegram",catalog = list) == null)
   check(actions.lookupLaunch("Открой Календарь и нажми Поиск",catalog = list) == null)
   report("app_dynamic_catalog")
   launch("unique")
   val screen = checkNotNull(PhoneAccessibilityService.instance?.foregroundWindow())
   check(screen.packageName == fixture)
   val nick = "мой стенд $suffix"
   val current = real.matches.single()
   try {
    check(actions.rememberApp(nick, current) { false } != null)
    check(actions.rememberApp("Озон", current) != null)
    actions.rememberVisible(nick, screen.copy(windowId = screen.windowId + 1))
    check(aliasMemory.get(MemoryKind.APPS, nick) == null)
    val learned = actions.rememberVisible(nick, screen)
    check(learned.startsWith("Запомнил")) { learned }
    val reopened = PhoneActions(test.targetContext)
    val resolved = checkNotNull(reopened.lookupLaunch("Открой $nick"))
    check(resolved.automatic && resolved.matches.single().component == current.component)
    check(reopened.appMatches(nick).single().component == current.component)
    val chain = checkNotNull(reopened.localWorkflow("Открой $nick; нажми Поиск"))
    check(chain.error == null && chain.apps[0]?.component == current.component)
    check(reopened.voiceCatalog(null, "Открой $nick").apps.firstOrNull()?.component == current.component)
    val stale = checkNotNull(reopened.lookupLaunch("Открой $nick", catalog = list + candidate("test.replacement", nick)))
    check(!stale.automatic && stale.stale && stale.matches.isEmpty())
    check(marker() == "unique:none")
   } finally { aliasMemory.save(MemoryKind.APPS, nick, null) }
   check(actions.lookupLaunch("Открой $nick")?.automatic == false)
   report("app_learn_and_forget")
  }
  verifyDirectory()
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

  fun readOffer(mode: String): Pair<String, ScreenButtonOffer?> {
   launch(mode)
   val service = checkNotNull(PhoneAccessibilityService.instance)
   val complete = CountDownLatch(1)
   var summary = ""
   var offer: ScreenButtonOffer? = null
   val parsed = DeepSeekClient.decodePlan(JSONObject("""{"protocol":2,"action":"read_screen","target":"controls"}"""),
    "Какие кнопки ты видишь?", VoiceCatalog(emptyList(), null))
   test.runOnMainSync {
    LocalScreenReader.read(service, service.screenStamp(), checkNotNull(ScreenReadMode.fromWire(parsed.target)), { true }) { text, buttons ->
     summary = text
     offer = buttons
     complete.countDown()
    }
   }
   check(complete.await(4, TimeUnit.SECONDS)) { "Local button reading did not complete for $mode" }
   return summary to offer
  }
  fun chooseButton(offer: ScreenButtonOffer): String {
   val service = checkNotNull(PhoneAccessibilityService.instance)
   val done = CountDownLatch(1)
   var message = ""
   test.runOnMainSync {
    LocalScreenReader.choose(service, offer, service.screenStamp(),
     checkNotNull(ScreenReadRequest.screenOrdinal("нажми вторую")), { true }) {
     message = it
     done.countDown()
    }
   }
   check(done.await(4, TimeUnit.SECONDS))
   return message
  }
  val (listed, fresh) = readOffer("controls_fresh")
  check(listed.contains("1. Поиск") && listed.contains("2. Поиск") && listed.contains("сверху") && listed.contains("снизу")) { listed }
  check(chooseButton(checkNotNull(fresh)).startsWith("Нажал") && waitFor { marker() == "controls_fresh:lower" })
  outcomes += "read_buttons_pick_second"
  report("read_buttons_pick_second")
  val (_, changed) = readOffer("controls_changed")
  SystemClock.sleep(2200)
  check(!chooseButton(checkNotNull(changed)).startsWith("Нажал") && marker() == "controls_changed:none")
  outcomes += "same_geometry_changed_context_no_click"
  report("same_geometry_changed_context_no_click")
  val (checkout, denied) = readOffer("controls_checkout")
  check(denied == null && checkout.contains("Оплатить") && marker() == "controls_checkout:none")
  outcomes += "checkout_readonly_no_numbered_click"
  report("checkout_readonly_no_numbered_click")

  fun verifySearch(mode: String, expected: String, success: Boolean) {
   launch(mode)
   val finished = CountDownLatch(1)
   var message = ""
   var deferral = false
   val text = "Открой Replay QA, нажми Поиск и введи чай"
   val original = checkNotNull(PhoneAccessibilityService.instance?.foregroundWindow())
   val catalog = actions.voiceCatalog(original, text)
   val id = catalog.apps.indexOf(fixtureApp)
   check(id >= 0)
   val partial = DeepSeekClient.decodePlan(JSONObject("""{"protocol":2,"action":"open_app","app_id":$id}"""), text, catalog)
   check(partial.action == "reply" && partial.diagnostic == "plan_incomplete" && marker() == "$mode:none")
   val decoded = DeepSeekClient.decodePlan(JSONObject("""{"protocol":2,"action":"sequence","app_id":$id,"steps":[
    {"action":"open_app"},{"action":"click","target":"Поиск"},{"action":"fill","target":"Поиск","value":"чай"}]}"""),
    text, catalog)
   check(decoded.steps.map { it.action } == listOf("open_app", "click", "fill"))
   val chain = actions.bindVoiceToScreen(text, decoded, original)
   test.runOnMainSync {
    actions.executeVoice(chain, onDraftDeferred = { _, _ -> deferral = true }) { result ->
     message = result
     finished.countDown()
    }
   }
   check(finished.await(11, TimeUnit.SECONDS) && !deferral && waitFor { marker() == "$mode:$expected" }) {
    "Search sequence had unexpected side-effects in $mode: '${marker()}', reply '$message', deferred $deferral"
   }
   check(message.startsWith("Ввёл") == success) { "Unexpected search result in $mode: $message" }
   outcomes += mode
   report(mode)
  }
  verifySearch("search_old", "clicks=1;writes=0", false)
  verifySearch("search_advert", "clicks=1;writes=0", false)
  verifySearch("search_late", "clicks=1;writes=1;value=чай", true)
  outcomes += "full_text_plan_no_partial_dispatch"
  report("full_text_plan_no_partial_dispatch")
  fun verifyLocalWorkflow(mode:String, expected:String, successful:Boolean) {
   launch(mode)
   val workflow=checkNotNull(actions.localWorkflow("Открой Replay QA; нажми Поиск; введи чай"))
   check(workflow.error==null)
   val completed=CountDownLatch(1)
   var message=""
   test.runOnMainSync {
    actions.executeWorkflow(workflow,{true},{}){message=it;completed.countDown()}
   }
   check(completed.await(12,TimeUnit.SECONDS) && waitFor{marker()=="$mode:$expected"}) {
    "Local workflow unexpected result: ${marker()}, $message"
   }
   check(message.contains("Ввёл текст")==successful) { message }
   outcomes += "local_$mode"
   report("local_$mode")
  }
  verifyLocalWorkflow("search_old","clicks=1;writes=0",false)
  verifyLocalWorkflow("search_advert","clicks=1;writes=0",false)
  verifyLocalWorkflow("search_late","clicks=1;writes=1;value=чай",true)
  fun verifyAdaptive(mode: String, vision: Boolean, expected: String, expectedCalls: Int) {
   launch(mode)
   if (mode == "adaptive_icon") {
    // Accessibility observes layout before the newly launched surface has necessarily committed its pixels.
    // The first proof must test the fixture after a rendered frame, not activity-manager/semantic readiness.
    ui.waitForIdle(350,3000)
    val pixelsDone = CountDownLatch(1)
    var pixelEvidence = "no callback"
    test.runOnMainSync {
     val service = checkNotNull(PhoneAccessibilityService.instance)
     val snapshot = checkNotNull(VisibleScreen.snapshot(service))
     check(snapshot.buttons.size == 1) { "Visual fixture needs one unlabeled actionable button, got ${snapshot.buttons}" }
     val safeTop = (120 * service.resources.displayMetrics.density).toInt()
     check(snapshot.buttons.single().top - snapshot.bounds.top >= safeTop) {
      "Visual fixture intersects top decor: ${snapshot.buttons.single()}"
     }
     ScreenOcr.capture(service,snapshot.windowId,{ true },
      work = { bitmap ->
       val hit = VisibleScreen.findIcons(bitmap,snapshot).singleOrNull()
       if (hit?.icon == VisualIconMatcher.Icon.SEARCH && hit.bounds == snapshot.buttons.single()) "search"
       else {
        val area = snapshot.buttons.single()
        val x = area.left - snapshot.bounds.left
        val y = area.top - snapshot.bounds.top
        val values = if (x >= 0 && y >= 0 && x + area.width() <= bitmap.width && y + area.height() <= bitmap.height)
         IntArray(area.width() * area.height()).also { bitmap.getPixels(it,0,area.width(),x,y,area.width(),area.height()) }
        else intArrayOf()
        // Test-only color marker; inspect only the synthetic fixture and report geometry, not pixels.
        var left = bitmap.width; var top = bitmap.height; var right = -1; var bottom = -1
        val scanY = minOf(200,bitmap.height)
        val scanX = minOf(200,bitmap.width)
        val probe = IntArray(scanX * scanY)
        bitmap.getPixels(probe,0,scanX,0,0,scanX,scanY)
        for (i in probe.indices) {
         val color = probe[i]
         val r = color shr 16 and 255; val g = color shr 8 and 255; val b = color and 255
         if (r in 244..255 && g in 236..248 && b in 214..226) {
          left = minOf(left,i % scanX); right = maxOf(right,i % scanX)
          top = minOf(top,i / scanX); bottom = maxOf(bottom,i / scanX)
         }
        }
        "no SEARCH hit; frame=${snapshot.bounds}, button=$area, bitmap=${bitmap.width}x${bitmap.height}, " +
         "markerPixels=[$left,$top,${right+1},${bottom+1}], " +
         "dark=${values.count { it and 255 < 70 }}, bright=${values.count { it and 255 > 230 }}"
       }
      },
      failed = { pixelEvidence = "Android did not return fixture frame"; pixelsDone.countDown() },
      done = { pixelEvidence = it; pixelsDone.countDown() })
    }
    check(pixelsDone.await(5,TimeUnit.SECONDS) && pixelEvidence == "search") { pixelEvidence }
    SystemClock.sleep(450)
   }
   val outcome = CountDownLatch(1)
   val calls = java.util.concurrent.atomic.AtomicInteger()
   var summary = ""
   var task: AdaptiveNavigation? = null
   val goal = when (mode) {
    "adaptive_replan" -> "Открой раздел сохранённого"
    "task_chain" -> "Меню → Фильтры"
    "task_stop" -> "Открой меню, затем открой каталог"
    "task_find" -> "Меню; Фильтры; Найди кнопку Каталог"
    "find_below" -> "Найди кнопку Мои документы"
    "goal_route", "adaptive_ocr", "goal_missing" -> "Открой фильтры товаров"
    else -> "Открой поиск"
   }
   test.runOnMainSync {
    task = AdaptiveNavigation(checkNotNull(PhoneAccessibilityService.instance),fixtureApp,goal,
     vision,{}, { summary = it; outcome.countDown() }, allowPlanner = !mode.startsWith("task_") && mode !in setOf("goal_missing", "goal_direct"),
     planForReplay = { prompt,_ ->
      val step = calls.incrementAndGet()
      val label = when {
       mode == "adaptive_replan" && step == 1 -> {
        check("Поиск" in prompt)
        check(waitFor(32) { marker() == "$mode:ready" })
        "Поиск"
       }
       mode == "adaptive_replan" && step == 2 -> {
        check("Фильтры" in prompt && "Поиск" !in prompt.substringAfter("навигации:"))
        "Фильтры"
       }
       mode == "goal_route" && step == 1 -> {
        check("Меню" in prompt && "RESULT=" !in prompt)
        "Меню"
       }
       step == 1 -> {
        check("Поиск" in prompt)
        check("RESULT=" !in prompt && "adaptive_icon" !in prompt)
        "Поиск"
       }
       else -> null
      }
      if (label == null) VoicePlan("reply",fixtureApp,"","","")
      else VoicePlan("click",fixtureApp,label,"","")
     })
    checkNotNull(task).start()
   }
   if (!outcome.await(18,TimeUnit.SECONDS)) {
    test.runOnMainSync { task?.cancel() }
    error("Adaptive timeout for $mode, marker=${marker()}")
   }
   check(marker() == "$mode:$expected" && calls.get() == expectedCalls) {
    "Adaptive $mode marker=${marker()}, calls=${calls.get()}, summary=$summary"
   }
   if (mode == "adaptive_uncertain") check(summary.contains("не подтвердил нажатие")) { summary }
   if (mode in setOf("adaptive_icon", "adaptive_ocr", "goal_direct", "goal_route"))
    check("Переход завершён" in summary) { summary }
   if (mode == "task_chain") check("Переход завершён" in summary && "Меню" in summary && "Фильтры" in summary) { summary }
   if (mode == "task_stop") check("Этап 2 из 2" in summary && "Каталог" in summary) { summary }
   if (mode == "task_find" || mode == "find_below") check("Выделил" in summary) { summary }
   if (mode == "goal_missing") check("DeepSeek не вызывался" in summary) { summary }
   if (mode == "goal_ambiguous") check("Несколько кнопок" in summary) { summary }
   outcomes += mode
   report(mode)
  }
  verifyAdaptive("adaptive_replan",false,"clicks=1",3)
  verifyAdaptive("adaptive_uncertain",false,"clicks=1",0)
  verifyAdaptive("adaptive_icon",true,"clicks=1",0)
  verifyAdaptive("adaptive_ocr",true,"clicks=1",0)
  verifyAdaptive("adaptive_icon_duplicates",true,"none",0)
  verifyAdaptive("adaptive_icon_secure",true,"none",0)
  check(NavigationTask.parse("Меню → Оплати → Фильтры") == null)
  check(NavigationTask.parse("Меню → Неизвестный шаг → Фильтры") == null)
  check(NavigationTask.parse("Меню → Поиск → Каталог → Фильтры → Меню → Поиск") == null)
  verifyAdaptive("task_chain",false,"clicks=2",0)
  verifyAdaptive("task_stop",false,"clicks=1",0)
  verifyAdaptive("task_find",false,"clicks=2",0)
  verifyAdaptive("find_below",false,"none",0)
  verifyAdaptive("goal_direct",false,"clicks=1",0)
  verifyAdaptive("goal_route",false,"clicks=2",1)
  verifyAdaptive("goal_missing",false,"none",0)
  verifyAdaptive("goal_ambiguous",false,"none",0)
  launch("unique")
  val pending = CountDownLatch(1)
  val release = CountDownLatch(1)
  val callbackReturned = CountDownLatch(1)
  var cancelledTask: AdaptiveNavigation? = null
  var cancellation = ""
  test.runOnMainSync {
   cancelledTask = AdaptiveNavigation(checkNotNull(PhoneAccessibilityService.instance),fixtureApp,"Открой фильтры",
    false,{}, { cancellation = it },allowPlanner = true,planForReplay = { _,_ ->
     pending.countDown()
     release.await(5,TimeUnit.SECONDS)
     callbackReturned.countDown()
     VoicePlan("click",fixtureApp,"Поиск","","")
    })
   checkNotNull(cancelledTask).start()
  }
  check(pending.await(4,TimeUnit.SECONDS)) { "No pending planner callback to cancel" }
  test.runOnMainSync { checkNotNull(cancelledTask).cancel() }
  release.countDown()
  check(callbackReturned.await(4,TimeUnit.SECONDS))
  SystemClock.sleep(350)
  check(marker() == "unique:none" && cancellation.contains("остановлена")) { "Cancelled task acted: ${marker()}" }
  outcomes += "adaptive_cancel_pending"
  report("adaptive_cancel_pending")
  fun verifyVoice(name: String, mode: String, command: String, expected: String, phrase: String) {
   launch(mode)
   val completed = CountDownLatch(1)
   var message = ""
   test.runOnMainSync {
    val service = checkNotNull(PhoneAccessibilityService.instance)
    val stamp = checkNotNull(service.screenStamp())
    val atSpeech = if (name == "voice_stale") stamp.copy(screenRevision = stamp.screenRevision - 1) else stamp
    LocalScreenReader.byName(service, atSpeech, checkNotNull(NavigationGoal.voice(command)), { true }) {
     message = it
     completed.countDown()
    }
   }
   check(completed.await(7, TimeUnit.SECONDS) && marker() == "$mode:$expected" && phrase in message) {
    "Voice navigation failed in $name: ${marker()}, $message"
   }
   report(name)
   outcomes += name
  }
  verifyVoice("voice_local","goal_direct","Нажми поиск","clicks=1","подтверждён")
  verifyVoice("voice_no_transition","unique","Открой здесь поиск","primary","не подтвердилось")
  verifyVoice("voice_stale","unique","Нажми поиск","none","изменился")
  verifyVoice("voice_duplicate","goal_ambiguous","Нажми поиск","none","несколько")
  verifyVoice("voice_checkout","controls_checkout","Нажми поиск","none","недоступно")
  verifyVoice("voice_guide","unique","Подсвети поиск","none","Выделил")
  fun findButton(name:String, mode:String, query:String, phrase:String) {
   launch(mode)
   val service = checkNotNull(PhoneAccessibilityService.instance)
   val done = CountDownLatch(1)
   var message = ""
   var scrolls = 0
   val parsed = checkNotNull(ElementSearch.query("Найди кнопку $query"))
   test.runOnMainSync {
    val stamp = checkNotNull(service.screenStamp())
    val atSpeech = if (name == "find_voice_stale") stamp.copy(screenRevision = stamp.screenRevision - 1) else stamp
    LocalScreenReader.find(service,atSpeech,parsed,{true},{scrolls++}) { result ->
     message = result
     service.updateAssistantOverlay(result,true)
     done.countDown()
    }
   }
   check(done.await(10,TimeUnit.SECONDS) && marker() == "$mode:none" && phrase in message) {
    "Voice search $name failed: $message, marker=" + marker()
   }
   check(if (mode == "find_below") scrolls in 1..4 else scrolls == 0)
   if (phrase == "Выделил") {
    check(waitFor(15) {
     // Posting a dialogue status with the panel disabled must not remove the highlight.
     var attached = false
     test.runOnMainSync {
      val overlay = service.javaClass.getDeclaredMethod("getAssistantOverlay").apply { isAccessible = true }.invoke(service)
      val markerView = AssistantOverlay::class.java.getDeclaredField("mark").apply { isAccessible = true }.get(overlay)
      attached = (markerView as? android.view.View)?.isAttachedToWindow == true
     }
     attached
    }) { "Highlight hidden by status" }
   }
   test.runOnMainSync { service.updateAssistantOverlay("",false) }
   report(name)
   outcomes += name
  }
  findButton("find_voice_nested","nested_caption","Звук и вибрация","Выделил")
  findButton("find_voice_scroll","find_below","Мои документы","Выделил")
  findButton("find_voice_stale","unique","Поиск","изменился")
  findButton("find_voice_ambiguous","duplicate","Поиск","несколько")
  findButton("find_voice_blocked","controls_checkout","Поиск","недоступно")
  val missing = checkNotNull(actions.localWorkflow("Выполни сценарий Несуществующий сценарий Replay QA"))
  check(missing.steps.isEmpty() && missing.error?.contains("Нет такого сценария") == true)
  report("missing_recipe_local")
  outcomes += "missing_recipe_local"
  VisionReviewReplay.run(test,::launch)
  report("vision_review_no_send")
  outcomes += "vision_review_no_send"
  LearnedRouteReplay.verify(test,ui,fixtureApp,::launch,::marker)
  outcomes += "learned_route_consent_and_replay"
  report("learned_route_consent_and_replay")
  return outcomes.joinToString(", ")
 }
}
