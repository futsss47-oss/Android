package com.example.aiphoneassistant

import com.example.aiphoneassistant.PhoneActions.InstalledApp

internal fun List<InstalledApp>.nameIndex() = AppNameIndex(map {
 AppNameIndex.Entry(it, it.label, it.appLabel, it.component.packageName)
})

/** All paths resolve a name against the same snapshot. The caller supplies existing
 * identity restrictions for integrations such as VPN and shopping. */
internal class AppDirectory(
 val apps: List<InstalledApp>,
 private val saved: Map<String, String>,
 private val legacy: Map<String, String>,
 private val restricted: (String) -> List<InstalledApp>?
) {
 private val index by lazy { apps.nameIndex() }
 private val byComponent = apps.associateBy { it.component.flattenToString() }
 private val byPackage = apps.groupBy { it.component.packageName }

 fun savedTarget(component: String): InstalledApp? = byComponent[component]
  ?: byPackage[component.substringBefore('/')]?.singleOrNull()

 private fun legacyKey(key: String) = when (key) {
  "сверхурочных" -> "сверхурочные"
  "телеграме", "телеграмме", "телеге" -> "телеграм"
  "ютубе", "ютьюбе" -> "ютуб"
  "яндекс картах" -> "яндекс карты"
  "гугл картах" -> "гугл карты"
  else -> key
 }

 private fun binding(key: String) = saved[key] ?: saved[legacyKey(key)]

 fun exact(raw: String): List<InstalledApp> {
  val key = spokenKey(raw)
  if (key.isEmpty()) return emptyList()
  restricted(raw)?.let { return it }
  binding(key)?.let { return listOfNotNull(savedTarget(it)) }
  index.exact(raw).takeIf { it.isNotEmpty() }?.let { return it }
  val old = legacyKey(key)
  if (old != key) index.exact(old).takeIf { it.isNotEmpty() }?.let { return it }
  return legacy[old]?.let { byPackage[it] }.orEmpty()
 }

 fun resolve(name: String, alternatives: List<String> = emptyList()): PhoneActions.LaunchLookup {
  val primary = exact(name)
  val key = spokenKey(name)
  val stale = primary.isEmpty() && binding(key) != null
  if (primary.isEmpty() && (stale || restricted(name) != null))
   return PhoneActions.LaunchLookup(name, emptyList(), false, stale)
  val other = alternatives.distinct().take(2)
  val exact = (primary + other.flatMap(::exact)).distinctBy { it.component }
  if (exact.isNotEmpty()) return PhoneActions.LaunchLookup(name, exact, primary.size == 1 && exact.size == 1)
  val variants = listOf(name) + other.filter { restricted(it) == null && binding(spokenKey(it)) == null }
  val matches = index.suggestions(variants).filter {
   it.component.packageName !in VpnCommands.happPackages && it.component.packageName != HappAppIdentity.GAMING_HUB
  }
  return PhoneActions.LaunchLookup(name, matches, false)
 }
}
