package com.example.aiphoneassistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import java.util.Locale

class PhoneActions(private val context: Context) {
 private val packageManager get() = context.packageManager
 private fun startActivity(intent: Intent) {
  if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  context.startActivity(intent)
 }
 fun openNamedTarget(raw: String): Boolean {
  ScreenCommand.parse(raw)?.let {
   navigateTo(it)
   return true
  }
  val match = Regex("""^(?:открой|открыть|запусти)\s+(?:(приложение|сайт)\s+)?(.+)$""", RegexOption.IGNORE_CASE).matchEntire(raw.trim()) ?: return false
  val name = match.groupValues[2].trim().trimEnd('.', '!', '?').lowercase(Locale.ROOT)
  if (match.groupValues[1].lowercase(Locale.ROOT) == "сайт") {
   val domain = when (name.replace(" ", "")) {
    "чатгпт", "чатджипити", "chatgpt" -> "chatgpt.com"
    else -> name
   }
   if (!android.util.Patterns.DOMAIN_NAME.matcher(domain).matches()) throw IllegalArgumentException("Назовите домен сайта")
   openUrl("https://" + domain)
   return true
  }
  return openApp(name)
 }

 private val memory = AssistantMemory(context)

 internal data class InstalledApp(val label: String, val component: ComponentName, val appLabel: String = label)

 // Compatibility with names already understood by older versions. New names are data on the phone.
 private val legacyAliases = mapOf(
  "телега" to "org.telegram.messenger", "телегу" to "org.telegram.messenger",
  "телеграм" to "org.telegram.messenger", "telegram" to "org.telegram.messenger",
  "ютьюб" to "com.google.android.youtube", "ютуб" to "com.google.android.youtube",
  "ютубчик" to "com.google.android.youtube", "телеграмм" to "org.telegram.messenger",
  "два гис" to "ru.dublgis.dgismobile", "дубль гис" to "ru.dublgis.dgismobile",
  "yandex maps" to "ru.yandex.yandexmaps", "google maps" to "com.google.android.apps.maps",
  "яндекс карты" to "ru.yandex.yandexmaps", "гугл карты" to "com.google.android.apps.maps",
  "яндекс го" to "ru.yandex.taxi", "яндекс гоу" to "ru.yandex.taxi", "youtube" to "com.google.android.youtube",
  "2 гис" to "ru.dublgis.dgismobile", "2гис" to "ru.dublgis.dgismobile",
  "2gis" to "ru.dublgis.dgismobile", "яндекс такси" to "ru.yandex.taxi"
 )

 internal fun installedApps(): List<InstalledApp> {
  val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
  // Read a fresh launcher snapshot for each request. Do not retain an install-time catalogue.
  val titles = mutableMapOf<String,String>()
  val visible = packageManager.queryIntentActivities(launcher, 0).mapNotNull { item ->
   val info = item.activityInfo ?: return@mapNotNull null
   if (!info.enabled || !info.exported || !info.applicationInfo.enabled) return@mapNotNull null
   val appName = titles.getOrPut(info.packageName) {
    runCatching { info.applicationInfo.loadLabel(packageManager).toString().trim() }.getOrDefault("")
   }
   val label = runCatching { item.loadLabel(packageManager).toString().trim() }.getOrDefault("")
   InstalledApp(label.ifBlank { appName.ifBlank { info.packageName } },
    ComponentName(info.packageName, info.name), appName)
  }
  val visiblePackages = visible.mapTo(mutableSetOf()) { it.component.packageName }
  // Recover a saved launcher if its class changed, even when it isn't in the general query.
  val saved = memory.entries(MemoryKind.APPS).values.map { it.substringBefore('/') }
  val fallback = (saved + listOf(TripAppIdentity.PACKAGE, "ru.yandex.taxi", "ru.yandex.yandexmaps", "ru.ozon.app.android", "com.wildberries.ru")).distinct()
  val extras = fallback.filterNot { it in visiblePackages }.mapNotNull { pkg ->
   runCatching {
    val component = packageManager.getLaunchIntentForPackage(pkg)?.component ?: return@runCatching null
    if (component.packageName != pkg) return@runCatching null
    val info = packageManager.getActivityInfo(component, 0)
    if (!info.enabled || !info.exported || !info.applicationInfo.enabled) return@runCatching null
    InstalledApp(info.loadLabel(packageManager).toString(), component, info.applicationInfo.loadLabel(packageManager).toString())
   }.getOrNull()
  }
  return (visible + extras).distinctBy { it.component }.sortedBy { it.label.lowercase(Locale.ROOT) }
 }

 internal fun availableApps(apps: List<InstalledApp> = installedApps()) = apps.filter {
  val pkg = it.component.packageName
  pkg != context.packageName && !pkg.contains("permissioncontroller") && it.label.isNotBlank()
 }

 private fun directory(apps: List<InstalledApp>): AppDirectory {
  val saved = memory.entries(MemoryKind.APPS)
  val packages = apps.mapTo(mutableSetOf()) { it.component.packageName }
  return AppDirectory(apps, saved, legacyAliases) { name ->
   fun only(pkg: String) = listOfNotNull(canonicalApp(apps, pkg))
   val shop = PlannedShopIdentity.packageForName(name)
   when {
    shop != null -> only(shop)
    TripAppIdentity.name(name) -> only(TripAppIdentity.PACKAGE)
    HappAppIdentity.kind(name) == HappAppIdentity.NameKind.OTHER -> null
    else -> when (val decision = HappAppIdentity.decide(name, saved[spokenKey(name)], packages)) {
     is HappAppIdentity.Decision.Open -> only(decision.packageName)
     else -> emptyList()
    }
   }
  }
 }

 internal fun voiceCatalog(origin: VoiceScreenWindow?, command: String, alternatives: List<String> = emptyList()): VoiceCatalog {
  val installed = availableApps().filter { it.component.packageName != "com.android.settings" }
  if (ScreenCommand.isDictationOnly(command))
   return VoiceAppShortlist.create(installed, origin?.packageName, emptyList(), emptyMap())
  val directory = directory(installed)
  val scores = mutableMapOf<String, Int>()
  val preferred = mutableMapOf<String, ComponentName>()
  fun rank(packageName: String, score: Int) { scores[packageName] = maxOf(scores[packageName] ?: 0, score) }
  val utterances = (listOf(command) + alternatives).distinct().take(3).mapIndexed { index, text ->
   val penalty = index * 7
   val names = listOfNotNull(
    runCatching { ScreenCommand.parse(text, allowCurrent = true)?.app }.getOrNull(),
    ScreenCommand.launchTarget(text)?.split(compoundAction, limit = 2)?.firstOrNull()?.trim()
   ).filter(String::isNotBlank).toSet()
   for (name in names) {
    val match = directory.resolve(name)
    match.matches.forEachIndexed { order, app ->
     if (match.automatic) preferred.putIfAbsent(app.component.packageName, app.component)
     rank(app.component.packageName, (if (match.automatic) 124 else 92) - penalty - order.coerceAtMost(25))
    }
   }
   PlannedShopIdentity.explicitPackage(text)?.let { rank(it, 120 - penalty) }
   TripAppIdentity.explicitPackage(text)?.let { rank(it, 125 - penalty) }
   ScreenCommand.namedMap(text)?.let { rank(it, 120 - penalty) }
   val key = ScreenCommand.key(text)
   if (ScreenCommand.taxiAddress(text) != null || " $key ".contains(" такси ")) {
    runCatching { taxiApp(installed).component.packageName }.getOrNull()?.let { rank(it, 100 - penalty) }
   }
   val genericMaps = names.any { ScreenCommand.key(it) in setOf("карты", "карту", "навигатор", "navigation", "maps") }
   if (genericMaps || " $key ".contains(" маршрут ")) installed.filter { ScreenCommand.isMapPackage(it.component.packageName) }
    .forEach { rank(it.component.packageName, 38 - penalty) }
   if (VpnCommands.parse(text) != null) VpnCommands.happPackages.forEach { rank(it, 100 - penalty) }
   VoiceAppShortlist.Utterance(text)
  }
  val candidates = installed.filter { preferred[it.component.packageName]?.let { id -> id == it.component } != false }
  return VoiceAppShortlist.create(candidates, origin?.packageName, utterances, scores)
 }

 internal sealed interface SpecialAppLaunch {
  data object Unhandled : SpecialAppLaunch
  data class Open(val plan: VoicePlan) : SpecialAppLaunch
  data class Message(val text: String) : SpecialAppLaunch
 }

 private fun specialAppDecision(name: String, apps: List<InstalledApp>) =
  HappAppIdentity.decide(name, memory.get(MemoryKind.APPS, name), apps.map { it.component.packageName }.toSet())

 private fun canonicalApp(apps: List<InstalledApp>, pkg: String): InstalledApp? {
  val matches = apps.filter { it.component.packageName == pkg }
  if (matches.size <= 1) return matches.firstOrNull()
  val primary = packageManager.getLaunchIntentForPackage(pkg)?.component
  return matches.firstOrNull { it.component == primary } ?: matches.first()
 }

 private fun specialAppResult(name: String, alternatives: List<String> = emptyList()): SpecialAppLaunch {
  if (HappAppIdentity.kind(name) == HappAppIdentity.NameKind.OTHER) return SpecialAppLaunch.Unhandled
  val apps = installedApps()
  val decision = specialAppDecision(name, apps)
  fun open(pkg: String): SpecialAppLaunch {
   val app = canonicalApp(apps, pkg) ?: return SpecialAppLaunch.Message("Приложение больше недоступно для запуска.")
   return SpecialAppLaunch.Open(VoicePlan("open_app", app, "", "", ""))
  }
  return when (decision) {
   is HappAppIdentity.Decision.Open -> open(decision.packageName)
   HappAppIdentity.Decision.MissingHapp -> SpecialAppLaunch.Message("Нужный Happ не найден среди установленных приложений. Другой Хаб не открываю.")
   HappAppIdentity.Decision.MissingGamingHub -> SpecialAppLaunch.Message("Samsung Gaming Hub не найден среди установленных приложений.")
   HappAppIdentity.Decision.ClarifyHappEdition ->
    SpecialAppLaunch.Message("Установлены две версии Happ. Скажи «открой Хапп из Гугл Плей» или «открой Хапп с Гитхаба».")
   HappAppIdentity.Decision.ClarifyHub -> {
    val heardHapp = alternatives.mapNotNull(ScreenCommand::launchTarget).any {
     HappAppIdentity.kind(it) in setOf(HappAppIdentity.NameKind.HAPP, HappAppIdentity.NameKind.HAPP_PLAY, HappAppIdentity.NameKind.HAPP_GITHUB)
    }
    val message = if (heardHapp) "Распознавание предложило «Хаб» и «Хапп». Если нужен Happ, скажи «открой Хапп»."
     else "Уточни: «открой Хапп» для Happ или «открой Гейминг Хаб» для Samsung Gaming Hub."
    SpecialAppLaunch.Message(message)
   }
   HappAppIdentity.Decision.Unhandled -> SpecialAppLaunch.Unhandled
  }
 }

 /** Strict checks are local; ambiguous aliases are never sent to the generic model resolver. */
 internal fun specialAppLaunch(text: String, alternatives: List<String> = emptyList()): SpecialAppLaunch {
  val name = ScreenCommand.launchTarget(text) ?: return SpecialAppLaunch.Unhandled
  if (TripAppIdentity.name(name)) {
   val official = canonicalApp(installedApps(), TripAppIdentity.PACKAGE)
   return if (official != null) SpecialAppLaunch.Open(VoicePlan("open_app", official, "", "", ""))
    else SpecialAppLaunch.Message("Android не показал точку запуска официального Trip.com. Проверь приложение вручную.")
  }
  val alternativeNames = alternatives.mapNotNull(ScreenCommand::launchTarget)
  if (alternativeNames.isNotEmpty() && HappAppIdentity.conflictingAlternatives(listOf(name) + alternativeNames,
   installedApps().map { it.component.packageName }.toSet()))
   return SpecialAppLaunch.Message("Распознавание предложило Happ и Gaming Hub. Назови нужное приложение ещё раз.")
  return specialAppResult(name, alternatives)
 }

 private val compoundAction = Regex(
  """(?:\s*[,;]\s*|\s+(?:и|затем|потом)\s+)(?:(?:и|затем|потом)\s+)?(?:открой|нажми|выбери|включи|выключи|отключи|подключи|введи|покажи|перейди)(?=\s|$)""",
  RegexOption.IGNORE_CASE
 )

 /** For compound screen requests the model may choose actions, but not a conflicting app identity. */
 internal fun validateSpecialAppTarget(text: String, plan: VoicePlan): VoicePlan {
  val direct = ScreenCommand.launchTarget(text)
  val name = runCatching { ScreenCommand.parse(text, allowCurrent = true)?.app }
   .getOrNull()?.takeIf(String::isNotBlank)
   ?: direct?.takeIf { HappAppIdentity.kind(it) != HappAppIdentity.NameKind.OTHER }
   ?: direct?.split(compoundAction, limit = 2)?.firstOrNull()?.trim()
   ?: return plan
  val result = specialAppResult(name)
  if (plan.action == "reply") return plan
  if (result is SpecialAppLaunch.Message) throw IllegalArgumentException(result.text)
  if (result is SpecialAppLaunch.Open)
   require(result.plan.app?.component?.packageName == plan.app?.component?.packageName &&
    plan.action in setOf("open_app", "click", "fill", "sequence")) {
    "В команде названо другое приложение. Ничего не открываю."
   }
  return plan
 }

 internal fun rememberedLaunch(text: String): VoicePlan? {
  if (TripAppIdentity.explicitPackage(text) != null || PlannedShopIdentity.explicitPackage(text) != null) return null
  val alias = ScreenCommand.launchTarget(text) ?: return null
  when (val result = specialAppResult(alias)) {
   is SpecialAppLaunch.Open -> return result.plan
   is SpecialAppLaunch.Message -> return null
   SpecialAppLaunch.Unhandled -> Unit
  }
  val component = memory.get(MemoryKind.APPS, alias) ?: return null
  val installed = directory(installedApps()).savedTarget(component) ?: return null
  return VoicePlan("open_app", installed, "", "", "")
 }

 private fun rememberedPlace(name: String): String {
  val key = spokenKey(name)
  val alias = if (key == "домой") "дом" else if (key == "на работу") "работа" else name
  return memory.get(MemoryKind.PLACES, alias) ?: TravelSpeech.address(name).also {
   CommandLog.add("Адрес · число преобразовано="+(it!=name))
  }
 }

 internal fun mapApps(): List<InstalledApp> = installedApps()
  .filter { ScreenCommand.isMapPackage(it.component.packageName) }.distinctBy { it.component.packageName }

 internal data class LocalWorkflow(val steps: List<WorkflowParser.Step>, val apps: Map<Int, InstalledApp>, val error: String? = null, val goal: ShopGoal? = null)

 /** Resolve the complete explicit recipe before any activity starts. Stored aliases are local only. */
 internal fun localWorkflow(raw: String): LocalWorkflow? {
  val named = Regex("""^(выполни сценарий|запусти сценарий|покажи)\s+(.+)$""", RegexOption.IGNORE_CASE)
   .matchEntire(raw.trim())
  val saved = named?.let { memory.get(MemoryKind.WORKFLOWS, it.groupValues[2]) }
  if (named != null && !named.groupValues[1].equals("покажи", true) && saved == null)
   return LocalWorkflow(emptyList(), emptyMap(), "Нет такого сценария. Проверь название в памяти помощника.")
  val recipe = saved ?: raw
  val shopping = CommandExpectations.shopSearch(recipe)
  val goal = shopping?.let { ShopGoal.parse(it.query) }
  val parsed = WorkflowParser.parse(recipe) ?: if(shopping!=null && goal!=null) {
   listOf(WorkflowParser.Step("open", shopping.app), WorkflowParser.Step("click", "поиск"), WorkflowParser.Step("find_search", goal.query))
  } else if (saved != null) {
   return LocalWorkflow(emptyList(), emptyMap(), "Сохранённый сценарий не прошёл проверку. Ничего не выполнял.")
  } else return null
  val apps = mutableMapOf<Int, InstalledApp>()
  val available = directory(availableApps())
  for ((index, step) in parsed.withIndex()) {
   if (step.action != "open") continue
   val app = available.exact(step.value).singleOrNull()
   if (app == null)
    return LocalWorkflow(parsed, emptyMap(), "Уточни название «${step.value}» в памяти помощника. Сценарий не запускался.")
   if (DropdownCommand.blockedPackage(app.component.packageName))
    return LocalWorkflow(parsed, emptyMap(), "Для этого приложения сценарии недоступны. Ничего не открывал.")
   apps[index] = app
  }
  return LocalWorkflow(parsed, apps, goal=goal)
 }

 internal fun executeWorkflow(workflow: LocalWorkflow, isCurrent: () -> Boolean,
  progress: (String) -> Unit, done: (String) -> Unit) {
  workflow.error?.let { done(it); return }
  val service = PhoneAccessibilityService.instance
  if (service == null) { done("Включи службу управления экраном. Ничего не выполнял."); return }
  val handler = android.os.Handler(android.os.Looper.getMainLooper())
  var activeApp: InstalledApp? = null
  var search: SearchTransition? = null
  var finished = false
  val reports = mutableListOf<String>()
  fun current() = !finished && isCurrent() && PhoneAccessibilityService.instance === service
  fun stop(message: String) {
   if (finished || !isCurrent()) return
   finished = true
   service.cancelClick()
   done((reports + message).joinToString("\n"))
  }
  fun waitFor(maxMs: Long, check: () -> Boolean, yes: () -> Unit, no: () -> Unit) {
   val until = android.os.SystemClock.elapsedRealtime() + maxMs
   val poll = object: Runnable {
    override fun run() {
     if (!current()) { if (isCurrent()) stop("Служба управления отключилась. Сценарий остановлен."); return }
     if (check()) yes()
     else if (android.os.SystemClock.elapsedRealtime() >= until) no()
     else handler.postDelayed(this,200)
    }
   }
   handler.post(poll)
  }
  fun step(index: Int) {
   if (!current()) { if (isCurrent()) stop("Служба управления отключилась. Сценарий остановлен."); return }
   if (index >= workflow.steps.size) { stop("Сценарий завершён. Покупки и сообщения не подтверждал."); return }
   val item = workflow.steps[index]
   CommandLog.add("Шаг "+(index+1)+" · "+item.action)
   progress("Шаг ${index+1}/${workflow.steps.size}: ${item.value.ifBlank { item.action }}")
   fun fail(message: String) {
    CommandLog.outcome(message,true)
    stop("Шаг ${index+1} остановлен: $message")
   }
   try {
    when (item.action) {
     "open" -> {
      val app = workflow.apps[index] ?: return fail("Приложение не определено")
      search = null
      if (!stillInstalled(app)) return fail("Приложение удалено")
      if (!service.isForeground(app.component.packageName)) PhoneActions(service).launchApp(app)
      waitFor(6_000,{ service.isForeground(app.component.packageName) },{
       activeApp = app; reports += "${index+1}. Открыто: ${app.label}"; step(index+1)
      },{ fail("Открытие не подтверждено") })
     }
     "click" -> {
      val pkg = activeApp?.component?.packageName ?: return fail("Нет активного приложения")
      val before = service.foregroundWindow()?.takeIf { it.packageName == pkg } ?: return fail("Окно изменилось")
      if(context.getSharedPreferences("assistant_controls",Context.MODE_PRIVATE).getBoolean("guide_only",false)){
       val tree=LocalScreenState.capture(service)
       val key=LocalScreenState.navigationKey(pkg,item.value)
       val match=tree?.controls?.singleOrNull{LocalScreenState.navigationKey(pkg,it.label)==key}
       if(tree==null || tree.stamp.window!=before || tree.privateText || tree.adOrModal || tree.actionSensitive || match==null)
        return fail("Не нашёл одну безопасную кнопку для подсказки.")
       if(!service.highlightControl(match.bounds)) return fail("Не удалось показать рамку. Ничего не нажимал.")
       return stop("Нужная кнопка «${item.value}» выделена. Я её не нажимал.")
      }
      var proof: LocalScreenTree? = null
      val next = workflow.steps.getOrNull(index+1)
      val searchNext = next?.action in setOf("fill_search","find_search")
      search = null
      service.clickAfterLaunch(pkg,item.value,onStep = { success,message ->
       if (!current()) return@clickAfterLaunch
       val initial = proof
       if (!success || initial == null) {
        val tree=LocalScreenState.capture(service)
        CommandLog.add("Экран · кнопок="+tree?.controls?.size+" полей="+tree?.edits?.size+" элементов="+tree?.items?.size+" окно поверх="+tree?.adOrModal+" приватный="+tree?.privateText)
        if(!success && initial==null && message.startsWith("На экране не нашёл") &&
           pkg=="ru.ozon.app.android" && next?.action=="find_search" && index+2==workflow.steps.size &&
           workflow.goal?.maxPrice==null && workflow.goal?.minRating==null &&
           tree!=null && tree.stamp.window==before && !tree.privateText && !tree.adOrModal && !tree.actionSensitive &&
           !service.guideOnly() && service.foregroundWindow()==before && current()){
         val link=Uri.parse("https://www.ozon.ru/search/").buildUpon().appendQueryParameter("text",next.value).build()
         val sent=runCatching { PhoneActions(service).startActivity(Intent(Intent.ACTION_VIEW,link).setPackage(pkg)) }.isSuccess
         CommandLog.add("OZON · кнопка не найдена, ссылка поиска передана="+sent)
         if(sent){stop("Передал запрос в OZON. Проверь результаты.");return@clickAfterLaunch}
        }
        fail(message); return@clickAfterLaunch
       }
       waitFor(3_000, {
        val fresh = LocalScreenState.capture(service)
        fresh != null && fresh.stamp.window.packageName == pkg &&
         fresh.stamp.appRevision == initial.stamp.appRevision && !fresh.privateText && !fresh.adOrModal &&
         (fresh.fingerprint != initial.fingerprint || fresh.stamp.window != initial.stamp.window) &&
         (!searchNext || search?.select(fresh,LocalScreenState.navigationKey(pkg,"поиск")) != null)
       },{ reports += "${index+1}. Переход «${item.value}» подтверждён"; step(index+1) },
        { fail("Нажатие передано, но изменение экрана не подтверждено; не повторяю") })
      },isCurrent = ::current,requiredWindow = before,beforeVerifiedClick = {
       val captured = LocalScreenState.capture(service)
       if (captured == null || captured.stamp.window != before || captured.privateText || captured.adOrModal) false
       else {
        proof = captured
        if(searchNext) {
         val key=LocalScreenState.navigationKey(pkg,"поиск")
         search=SearchTransition(captured,captured.edits.filter { key in it.hint }.map { it.id }.toSet())
        }
        true
       }
      })
     }
     "scroll_down","scroll_up" -> {
      val window = service.foregroundWindow()?.takeIf { it.packageName == activeApp?.component?.packageName }
       ?: return fail("Окно изменилось")
      service.scrollVerified(item.action == "scroll_down",window,::current) { ok,msg ->
       if(ok){reports += "${index+1}. $msg"; step(index+1)} else fail(msg)
      }
     }
     "fill_search","find_search" -> {
      val pkg = activeApp?.component?.packageName ?: return fail("Нет активного приложения")
      val transition = search ?: return fail("Поле поиска не подтверждено")
      if (!service.isForeground(pkg)) return fail("Приложение сменилось")
      service.fillAfterLaunch(pkg,listOf("поиск"),item.value,{ result -> stop("${index+1}. $result") },
       isCurrent=::current,afterSearch=transition,submitShopSearch=item.action=="find_search",
       onSearchSubmitted=if(item.action=="find_search" && workflow.goal!=null) {
        { reports += "${index+1}. Поиск отправлен, изменение окна подтверждено."
         service.collectShopResults(pkg,workflow.goal,::current,{message->if(current())progress(message)}) { stop(it) }
        }
       } else null)
     }
     else -> fail("Неизвестный шаг")
    }
   } catch (e: Exception) { fail("Android не подтвердил действие") }
  }
  step(0)
 }

 internal fun mapSearchPlan(app: InstalledApp, value: String) = VoicePlan(
  "sequence", app, "", "", "", listOf(VoiceStep("map_search", "", value))
 )

 /** Scope screen commands to the window at the start of the request, not the model's choice after HTTP. */
 internal fun bindVoiceToScreen(text: String, plan: VoicePlan, origin: VoiceScreenWindow?): VoicePlan {
  val screen = runCatching { ScreenCommand.parse(text, allowCurrent = true) }.getOrNull()
  if (plan.action == "open_app" && screen?.app == "")
   return VoicePlan("reply", null, "", "", "Назови кнопку на экране или явно попроси открыть приложение.")
  if (plan.action in setOf("back", "home", "scroll_up", "scroll_down"))
   return plan.copy(screenGuard = VoiceScreenGuard(origin, null))
  if (plan.action !in setOf("click", "fill", "sequence")) return plan
  val selected = plan.app?.component?.packageName
  // Reuse the decoder's strict shop identity rules for explicit search phrasing ("найди ... на Wildberries").
  if (PlannedShopIdentity.explicitlyTargets(text, selected) ||
   (selected == TripAppIdentity.PACKAGE && TripAppIdentity.explicitPackage(text) == selected)) return plan
  val explicitName = screen?.app?.takeIf(String::isNotBlank)
   ?: ScreenCommand.launchTarget(text)?.split(compoundAction, limit = 2)?.firstOrNull()?.trim()
  val namedPackages = explicitName?.let { name ->
   PlannedShopIdentity.explicitPackage("Открой $name")?.let(::setOf)
    ?: ScreenCommand.namedMap(name)?.let(::setOf)
    ?: appMatches(name).map { it.component.packageName }.toSet()
  }
  if (selected != null && namedPackages?.size == 1 && selected in namedPackages) return plan
  return plan.copy(screenGuard = VoiceScreenGuard(origin, selected))
 }

 internal fun executeVoice(plan: VoicePlan, isCurrent: () -> Boolean = { true },
  onDraftDeferred: ((VoicePlan, VoiceScreenWindow) -> Unit)? = null, onlyWriteDraft: Boolean = false,
  callback: (String) -> Unit) {
  if (!isCurrent()) return
  require(!onlyWriteDraft || plan.action == "fill") { "Продолжение допускает только оставшийся ввод." }
  val accessibility = PhoneAccessibilityService.instance
  val guard = plan.screenGuard
  if (guard != null && !guard.allows(accessibility?.foregroundWindow())) {
   callback(VoiceScreenGuard.CHANGED)
   return
  }
  val selected = plan.app
  if (selected != null) require(installedApps().any { it.component == selected.component }) {
   "Приложение «${selected.label}» больше не установлено."
  }
  fun startScreen(app: InstalledApp): PhoneAccessibilityService {
   val service = requireService(accessibility)
   if (guard != null) require(guard.allows(service.foregroundWindow())) { VoiceScreenGuard.CHANGED }
   else if (!service.isForeground(app.component.packageName)) PhoneActions(service).launchApp(app)
   return service
  }
  fun checkpoint(app: InstalledApp, target: String, value: String): ((VoiceScreenWindow) -> Unit)? =
   onDraftDeferred?.let { record -> { window ->
    val remaining = VoicePlan("fill", app, target, value, "", screenGuard = VoiceScreenGuard(window, app.component.packageName))
    record(remaining, window)
   } }
  when (plan.action) {
   "sequence" -> {
    val app = requireNotNull(selected)
    val pkg = app.component.packageName
    var armedSearch: Pair<Int, SearchTransition>? = null
    fun runStep(index: Int, previous: String) {
     if (!isCurrent()) return
     val step = plan.steps.getOrNull(index)
     if (step == null) { callback(previous); return }
     try {
      when (step.action) {
       // The next operation opens its target itself, avoiding an extra launch.
       "open_app" -> runStep(index + 1, previous)
       "click" -> {
        val service = if (index <= 1 && (index == 0 || plan.steps[0].action == "open_app")) startScreen(app)
         else requireService(accessibility)
        val fill = plan.steps.getOrNull(index + 1)?.takeIf { it.action == "fill" }
        val precededBySearch = fill != null && (LocalScreenState.isSearchLabel(step.target) ||
         VisualIconMatcher.fromCommand(ScreenCommand.key(step.target)) == VisualIconMatcher.Icon.SEARCH)
        if (precededBySearch && !LocalScreenState.isSearchLabel(checkNotNull(fill).target)) {
         callback("Назови поле поиска. В другое поле после поиска текст не ввожу.")
         return
        }
        val captureSearch: (() -> Boolean)? = if (precededBySearch && fill != null) { {
         val tree = LocalScreenState.capture(service)
         if (tree == null || tree.stamp.window.packageName != pkg || tree.adOrModal || tree.privateText) false
         else {
          val fieldLabel = LocalScreenState.navigationKey(pkg, fill.target)
          val existing = tree.edits.filter { fieldLabel in it.hint }.map { it.id }.toSet()
          armedSearch = (index + 1) to SearchTransition(tree, existing)
          true
         }
        } } else null
        service.clickAfterLaunch(pkg, step.target, onStep = { success, message ->
         if (success && (!precededBySearch || armedSearch != null)) runStep(index + 1, message)
         else callback(message)
        }, isCurrent = isCurrent,
         requiredWindow = guard?.origin?.takeIf { index == 0 || (index == 1 && plan.steps[0].action == "open_app") },
         beforeVerifiedClick = captureSearch)
       }
       "fill" -> {
        require(index == plan.steps.lastIndex && ScreenCommand.isDraftField(step.target))
        val service = if (index == 1 && plan.steps[0].action == "open_app") startScreen(app)
         else requireService(accessibility)
        val afterSearch = armedSearch?.takeIf { it.first == index }?.second
        service.fillAfterLaunch(pkg, listOf(step.target), step.value, callback, isCurrent = isCurrent,
         requiredWindow = guard?.origin?.takeIf { index == 1 && plan.steps[0].action == "open_app" },
         onDraftDeferred = if (afterSearch == null) checkpoint(app, step.target, step.value) else null,
         afterSearch = afterSearch)
       }
       "map_search" -> {
        require(guard == null) { "Назови приложение карт, чтобы открыть поиск." }
        val query = rememberedPlace(step.value)
        val link = when (pkg) {
         "ru.dublgis.dgismobile" -> Uri.Builder().scheme("dgis").authority("2gis.ru")
          .appendPath("search").appendPath(query).build()
         "com.google.android.apps.maps" -> Uri.parse("https://www.google.com/maps/search/").buildUpon()
          .appendQueryParameter("api", "1").appendQueryParameter("query", query).build()
         "ru.yandex.yandexmaps" -> Uri.parse("https://yandex.ru/maps/").buildUpon()
          .appendQueryParameter("text", query).build()
         else -> throw IllegalArgumentException("Для этого приложения поиск не поддерживается.")
        }
        val launcher = if (context is android.app.Activity) this else PhoneActions(requireService(accessibility))
        try {
         launcher.startActivity(Intent(Intent.ACTION_VIEW, link).setPackage(pkg))
         runStep(index + 1, "Передал запрос «$query» в ${app.label}.")
        } catch (error: android.content.ActivityNotFoundException) {
         if (pkg != "ru.yandex.yandexmaps") throw error
         launcher.startActivity(Intent(Intent.ACTION_VIEW, link))
         runStep(index + 1, "Открыл поиск «$query» на сайте Яндекс Карт.")
        }
       }
      }
     } catch (error: Exception) {
      callback("Цепочка остановлена на шаге ${index + 1}. ${error.message.orEmpty()}")
     }
    }
    runStep(0, "")
   }
   "open_app" -> {
    val app = requireNotNull(selected)
    val launcher = if (context is android.app.Activity) this else PhoneActions(requireService(accessibility))
    launcher.launchApp(app)
    callback("Открываю «${app.label}».")
   }
   "trip_open" -> {
    val app = requireNotNull(selected)
    require(app.component.packageName == TripAppIdentity.PACKAGE)
    val launcher = if (context is android.app.Activity) this else PhoneActions(requireService(accessibility))
    launcher.launchApp(app)
    callback("Отправил запрос на открытие Trip.com. Поиск по городу «${plan.value}» не выполнен: введи город в приложении. Ничего не бронировал.")
   }
   "click" -> {
    val app = requireNotNull(selected)
    require(ScreenCommand.isNavigationLabel(plan.target)) { "Эту кнопку нужно нажать вручную." }
    startScreen(app).clickAfterLaunch(app.component.packageName, plan.target, callback, isCurrent = isCurrent,
     requiredWindow = guard?.origin)
   }
   "fill" -> {
    val app = requireNotNull(selected)
    require(ScreenCommand.isDraftField(plan.target)) { "Это поле нужно заполнить вручную." }
    startScreen(app).fillAfterLaunch(app.component.packageName, listOf(plan.target), plan.value, callback, isCurrent = isCurrent,
     requiredWindow = guard?.origin, onDraftDeferred = checkpoint(app, plan.target, plan.value), onlyWriteDraft = onlyWriteDraft)
   }
   "taxi" -> {
    val app = selected ?: taxiApp()
    require(plan.value.isNotBlank() || app.component.packageName == "ru.yandex.taxi") { "Назови адрес назначения." }
    val service = startScreen(app)
    service.fillAfterLaunch(app.component.packageName,
     listOf("Куда", "Куда едем", "Куда поедем", "Адрес назначения", "Введите адрес назначения"), rememberedPlace(plan.value), callback, taxi = app.component.packageName == "ru.yandex.taxi", isCurrent = isCurrent)
   }
   "route" -> {
    val app = requireNotNull(selected)
    val pkg = app.component.packageName
    if (pkg == "ru.yandex.yandexmaps" && plan.target.isBlank()) {
     startScreen(app).fillAfterLaunch(pkg,
      listOf("Куда", "Куда едем", "Куда поедем", "Адрес назначения", "Введите адрес назначения"),
      rememberedPlace(plan.value), callback, mapRoute = true, isCurrent = isCurrent)
     return
    }
    val link = when (pkg) {
     "ru.yandex.yandexmaps" -> throw IllegalArgumentException(
      "Пока умею открывать маршрут от текущего местоположения. Отдельный адрес отправления введи в Яндекс Картах.")
     "com.google.android.apps.maps" -> Uri.parse("https://www.google.com/maps/dir/").buildUpon()
      .appendQueryParameter("api","1").appendQueryParameter("destination", rememberedPlace(plan.value)).apply {
       if (plan.target.isNotBlank()) appendQueryParameter("origin", rememberedPlace(plan.target))
      }.build()
     else -> throw IllegalArgumentException("Построение маршрута в «${app.label}» пока не поддерживается.")
    }
    val launcher = if (context is android.app.Activity) this else PhoneActions(requireService(accessibility))
    launcher.startActivity(Intent(Intent.ACTION_VIEW, link).setPackage(pkg))
    callback("Передал адрес в «${app.label}». Проверь маршрут на экране.")
   }
   "reply" -> callback(plan.reply)
   "scroll_up","scroll_down" -> {
    val service = requireService(accessibility)
    val window = service.foregroundWindow() ?: return callback("Экран недоступен")
    service.scrollVerified(plan.action == "scroll_down", window, isCurrent) { _, message -> callback(message) }
   }
   "back","home" -> {
    executeAi(AiAction(plan.action,""))
    callback(AiAction(plan.action,"").describe())
   }
   else -> error("Недопустимое действие")
  }
 }

 internal fun tripHotelPlan(raw: String): VoicePlan? {
  if (!TripAppIdentity.explicitHotel(raw)) return null
  if (ScreenCommand.isShanghaiHotelRequest(raw)) return VoicePlan("shanghai_hotels", null, "", "", "")
  val city = TripAppIdentity.destination(raw)
  if (city == null) return VoicePlan("reply", null, "", "", "В каком городе искать отель в Trip.com?")
  val selected = canonicalApp(installedApps(), TripAppIdentity.PACKAGE)
   ?: return VoicePlan("reply", null, "", "", "Android не показал точку запуска официального Trip.com. Открой его вручную; ничего не бронировал.")
  return VoicePlan("trip_open", selected, "", city, "")
 }

 internal fun openShanghaiHotels(): String {
  val link = Uri.parse("https://ru.trip.com/hotels/shanghai-hotels-list-2/")
  val open = Intent(Intent.ACTION_VIEW, link)
  val launcher = if (context is android.app.Activity) this else PhoneActions(requireService(PhoneAccessibilityService.instance))
  return try {
   launcher.startActivity(Intent(open).setPackage(TripAppIdentity.PACKAGE))
   "Передал Trip.com ссылку на список отелей Шанхая. Результаты не проверял и ничего не бронировал."
  } catch (_: android.content.ActivityNotFoundException) {
   val app = canonicalApp(installedApps(), TripAppIdentity.PACKAGE)
    ?: return "Android не показал точку запуска официального Trip.com. Браузер не открывал."
   launcher.launchApp(app)
   "Отправил запрос на открытие Trip.com. Прямой вход в отели Шанхая не поддержан на этом устройстве; выбери город вручную."
  }
 }

 internal fun stillInstalled(app: InstalledApp): Boolean = installedApps().any { it.component == app.component }

 internal fun explicitYandexGo(): InstalledApp? = canonicalApp(installedApps(), "ru.yandex.taxi")

 internal fun savedLabels(): Map<String, String> {
  val catalog = directory(availableApps())
  return memory.entries(MemoryKind.APPS).mapValues { (_, id) ->
   catalog.savedTarget(id)?.label ?: "ярлык недоступен (" + id.substringBefore('/') + ")"
  }
 }

 internal fun launchApp(app: InstalledApp) {
  startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component))
 }

 internal fun appMatches(name: String) = directory(availableApps()).exact(name)

 internal data class LaunchLookup(val name: String, val matches: List<InstalledApp>, val automatic: Boolean,
  val stale: Boolean = false) {
  val message get() = when {
   stale -> "Старый ярлык «$name» недоступен. Проверь привязку в памяти помощника."
   PlannedShopIdentity.packageForName(name) != null -> "Android не показал ярлык магазина «$name» в текущем профиле."
   else -> "Не распознал название «$name». Открой приложение вручную и скажи «Запомни это приложение как $name»."
  }
 }

 // Only a whole, single launch request is eligible. A second transcript never authorises a tap.
 private fun simpleName(text: String, allowConjunction: Boolean = false): String? {
  val name = ScreenCommand.launchTarget(text) ?: return null
  if (name.length !in 1..100 || '?' in text || name.any { it in ",;:" } ||
   CommandExpectations.required(text) != null || ScreenCommand.mapQuery(text) != null ||
   ScreenCommand.taxiAddress(text) != null || SystemSettingsCommand.parse(text) != null) return null
  val key = spokenKey(name)
  if (key.isEmpty() || key.split(' ').any { it in reservedWords && !(allowConjunction && it == "и") }) return null
  return name
 }
 private val reservedWords = setOf("сайт","и","не","потом","затем","нажми","введи","впиши","отправь",
  "найди","поищи","покажи","выбери","перейди","открой","запусти","прокрути","позвони","оплати","закажи",
  "купи","удали","включи","выключи","здесь","тут","маршрут","вкладку","раздел","кнопку")

 internal fun lookupLaunch(text: String, alternatives: List<String> = emptyList(),
  catalog: List<InstalledApp>? = null): LaunchLookup? {
  val name = simpleName(text, allowConjunction = true) ?: return null
  val directory = directory(availableApps(catalog ?: installedApps()))
  // “и” can be part of a launcher title. Only admit the entire installed label.
  // Never fuzzy-match two spoken apps as a single launch or drop the second half.
  fun singleTitle(value: String) = "и" !in spokenKey(value).split(' ') || directory.exact(value).isNotEmpty()
  if (!singleTitle(name)) return null
  val other = alternatives.take(2).mapNotNull { simpleName(it, allowConjunction = true) }.filter {
   singleTitle(it) &&
   HappAppIdentity.kind(it) == HappAppIdentity.NameKind.OTHER && !TripAppIdentity.name(it)
  }
  val result = directory.resolve(name, other)
  if (result.matches.isEmpty() && !result.stale && spokenKey(name) in
   setOf("карты", "карту", "навигатор", "браузер", "поиск", "меню", "vpn", "впн") &&
   !spokenKey(text).contains(" приложение ")) return null
  return result
 }

 /** Return a reason on rejection. Saving never opens, clicks or transmits anything. */
 internal fun rememberApp(name: String, selected: InstalledApp, replace: Boolean = false,
  current: () -> Boolean = { true }): String? {
  val key = spokenKey(name)
  if (key.length !in 1..100 || simpleName("Открой приложение $key")?.let(::spokenKey) != key)
   return "Назови приложение коротко, без других команд."
  val apps = availableApps()
  val app = apps.singleOrNull { it.component == selected.component } ?: return "Ярлык изменился. Выбери приложение заново."
  val pkg = app.component.packageName
  val locked = PlannedShopIdentity.packageForName(key) ?: if (TripAppIdentity.name(key)) TripAppIdentity.PACKAGE else null
  if (locked != null && locked != pkg) return "Это название закреплено за другим приложением. Выбери другое имя."
  if (HappAppIdentity.kind(key) != HappAppIdentity.NameKind.OTHER) {
   val decision = HappAppIdentity.decide(key, app.component.flattenToString(), apps.map { it.component.packageName }.toSet())
   if (decision !is HappAppIdentity.Decision.Open || decision.packageName != pkg) return "Выбери другое короткое название."
  }
  val old = memory.get(MemoryKind.APPS, key)
  if (!replace && old != null && directory(apps).savedTarget(old)?.component != app.component)
   return "Это имя уже сохранено. Изменить его можно в памяти помощника."
  if (!replace && old == null) {
   val known = directory(apps).exact(key)
   if (known.isNotEmpty() && known.none { it.component == app.component })
    return "Так уже называется другое приложение. Выбери другое имя."
  }
  if (!current()) return "Экран изменился. Ничего не запомнил."
  memory.save(MemoryKind.APPS, key, app.component.flattenToString())
  return null
 }

 internal fun rememberVisible(name: String, spokenOn: VoiceScreenWindow?): String {
  val service = PhoneAccessibilityService.instance
  if (service == null || spokenOn == null || spokenOn.packageName == context.packageName ||
   DropdownCommand.blockedPackage(spokenOn.packageName) || spokenOn != service.foregroundWindow())
   return "Открой нужное приложение и повтори команду. Ничего не запомнил."
  val selected = availableApps().singleOrNull { it.component.packageName == spokenOn.packageName }
   ?: return "Не удалось выбрать один ярлык. Добавь название в памяти помощника."
  return rememberApp(name, selected) {
   PhoneAccessibilityService.instance === service && service.foregroundWindow() == spokenOn
  } ?: "Запомнил «$name» для «${selected.label}»."
 }

 internal fun openApp(name: String): Boolean {
  when (val special = specialAppResult(name)) {
   is SpecialAppLaunch.Message -> throw IllegalArgumentException(special.text)
   is SpecialAppLaunch.Open -> {
    launchApp(requireNotNull(special.plan.app))
    return true
   }
   SpecialAppLaunch.Unhandled -> Unit
  }
  val matches = appMatches(name)
  if (matches.size > 1) {
   val activity = context as? android.app.Activity
    ?: throw IllegalArgumentException("Для выбора приложения откройте помощник")
   android.app.AlertDialog.Builder(activity).setTitle("Какое приложение открыть?")
    .setItems(matches.map { "${it.label} · ${it.component.packageName}" }.toTypedArray()) { _, index ->
     val selected = matches[index]
     android.app.AlertDialog.Builder(activity).setTitle("Запомнить «$name»?")
      .setPositiveButton("Запомнить и открыть") { _, _ ->
       memory.save(MemoryKind.APPS, name, selected.component.flattenToString())
       launchApp(selected)
      }.setNegativeButton("Только открыть") { _, _ -> launchApp(selected) }.show()
    }.show()
   return true
  }
  val app = matches.singleOrNull() ?: return false
  launchApp(app)
  return true
 }

 internal fun navigateTo(command: ScreenCommand, callback: ((String) -> Unit)? = null) {
  val service = requireService(PhoneAccessibilityService.instance)
  val targetPackage = if (command.app.isBlank()) {
   val foreground = service.foregroundPackage()
   require(foreground != null && foreground != context.packageName &&
    foreground != "com.android.settings" && !foreground.contains("permissioncontroller") &&
    installedApps().any { it.component.packageName == foreground }) {
    "Открой нужное приложение или назови его в команде."
   }
   foreground
  } else {
   val app = appMatches(command.app).singleOrNull()
    ?: throw IllegalArgumentException("Уточни в памяти помощника, какому ярлыку соответствует «${command.app}».")
   if (!service.isForeground(app.component.packageName)) {
    if (context is android.app.Activity) launchApp(app) else PhoneActions(service).launchApp(app)
   }
   app.component.packageName
  }
  service.clickAfterLaunch(targetPackage, command.label, callback)
 }

 internal fun travelPlan(text:String):VoicePlan? {
  val cab=TravelSpeech.taxi(text)
  val map=TravelSpeech.mapPackage(text)
  if(cab==null && map==null)return null
  val app=if(cab!=null) {
   if(cab.explicit) explicitYandexGo() else runCatching { taxiApp() }.getOrNull()
  } else {
   val maps=mapApps()
   maps.firstOrNull { it.component.packageName==(map?.ifBlank { "ru.yandex.yandexmaps" }) }
    ?: maps.singleOrNull()?.takeIf { map=="" }
  }
  CommandLog.add((if(cab!=null)"Такси" else "Карты")+" · приложение выбрано="+(app!=null))
  if(app==null)return VoicePlan("reply",null,"","",when {
   cab?.explicit==true -> "Android не показал Яндекс Go среди доступных приложений."
   cab!=null -> "Сохрани приложение под именем такси в памяти помощника."
   map=="" -> "Уточни название приложения карт."
   else -> "Android не показал Яндекс Карты среди доступных приложений."
  })
  return if(cab!=null && cab.destination.isNotBlank()) VoicePlan("taxi",app,"",cab.destination,"")
   else VoicePlan("open_app",app,"","","")
 }

 private fun taxiApp(apps: List<InstalledApp> = installedApps()): InstalledApp {
  val selected = listOf("такси", "яндекс такси", "яндекс го", "yandex go")
   .firstNotNullOfOrNull { memory.get(MemoryKind.APPS, it) }
   ?: memory.entries(MemoryKind.APPS).filterKeys { "такси" in it.split(' ') }.values.distinct().singleOrNull()
  val taxi = if (selected != null) apps.singleOrNull { it.component.flattenToString() == selected }
   else apps.filter { it.component.packageName == "ru.yandex.taxi" }.distinctBy { it.component.packageName }.singleOrNull()
  return requireNotNull(taxi) { "В «Память → Приложения» сохрани нужное приложение под именем «такси»." }
 }

 internal fun openTaxi(address: String): String {
  val taxi = taxiApp()
  if (context is android.app.Activity) launchApp(taxi) else PhoneActions(requireService(PhoneAccessibilityService.instance)).launchApp(taxi)
  return if (address.isBlank()) "Открыто «${taxi.label}». Проверь маршрут и подтверди заказ сам."
   else "Открыто «${taxi.label}». Адрес из команды: $address. Выбери точку на маршруте в приложении. Заказ не отправлен."
 }

 internal fun openTelegramDraft(username: String, message: String) {
  require(Regex("^[A-Za-z0-9_]{5,32}$").matches(username)) { "Укажите @username в разделе «Память»" }
  val uri = Uri.Builder().scheme("tg").authority("resolve")
   .appendQueryParameter("domain", username).appendQueryParameter("text", message).build()
  startActivity(Intent(Intent.ACTION_VIEW, uri))
 }

 fun execute(raw: String) {
  val s = raw.trim().lowercase(Locale.ROOT)
  val service = PhoneAccessibilityService.instance
  when {
   s.startsWith("2гис") || s.startsWith("2gis") ->
    openUrl("https://2gis.ru/ufa/search/" + Uri.encode(raw.substringAfter(' ', "Вологодская улица, 11, Уфа")))
   s.startsWith("карты") || s.startsWith("maps") ->
    openUrl("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(raw.substringAfter(' ', "Москва")))
   s.contains("bluetooth") || s.contains("блютуз") -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
   s.contains("wifi") || s.contains("wi-fi") || s.contains("вайфай") -> startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
   s.contains("настройки") -> startActivity(Intent(Settings.ACTION_SETTINGS))
   s == "назад" || s == "вернись назад" -> requireService(service).goBack()
   s == "домой" || s == "на главный экран" -> requireService(service).goHome()
   s == "прокрути вниз" || s == "листай вниз" -> requireService(service).scroll(true)
   s == "прокрути вверх" || s == "листай вверх" -> requireService(service).scroll(false)
   s.startsWith("открыть ") -> {
    require(openApp(raw.trim().substringAfter(' '))) { "Приложение не найдено" }
   }
   else -> throw IllegalArgumentException("Неизвестная команда")
  }
 }
 fun executeAi(proposal: AiAction) {
  when (proposal.action) {
   "open_app" -> require(openApp(proposal.argument)) { "Приложение «${proposal.argument}» не найдено" }
   "open_maps" -> openUrl("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(memory.get(MemoryKind.PLACES, proposal.argument) ?: proposal.argument))
   "open_2gis" -> openUrl("https://2gis.ru/ufa/search/" + Uri.encode(memory.get(MemoryKind.PLACES, proposal.argument) ?: proposal.argument))
   "settings" -> when (proposal.argument) {
    "bluetooth" -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    "wifi" -> startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
    "general" -> startActivity(Intent(Settings.ACTION_SETTINGS))
    else -> throw IllegalArgumentException("Недопустимые настройки")
   }
   "back" -> requireService(PhoneAccessibilityService.instance).goBack()
   "home" -> requireService(PhoneAccessibilityService.instance).goHome()
   "scroll_down" -> requireService(PhoneAccessibilityService.instance).scroll(true)
   "scroll_up" -> requireService(PhoneAccessibilityService.instance).scroll(false)
   else -> throw IllegalArgumentException("Неизвестное действие")
  }
 }
 private fun requireService(service: PhoneAccessibilityService?): PhoneAccessibilityService =
  service ?: throw IllegalStateException("Сначала включите AI Phone Assistant в настройках специальных возможностей")
 private fun openUrl(url: String) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}
