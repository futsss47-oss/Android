pluginManagement {
 repositories {
  google()
  // The GitHub runner can get HTTP 429 from Central. Use the same Maven Central artifacts on its GCS mirror.
  if (System.getenv("GITHUB_ACTIONS") == "true")
   maven("https://maven-central.storage-download.googleapis.com/maven2/")
  else mavenCentral()
  gradlePluginPortal()
 }
}
dependencyResolutionManagement {
 repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
 repositories {
  google()
  if (System.getenv("GITHUB_ACTIONS") == "true")
   maven("https://maven-central.storage-download.googleapis.com/maven2/")
  else mavenCentral()
  maven("https://jitpack.io") { content { includeGroup("cz.adaptech.tesseract4android") } }
 }
}
rootProject.name = "AIPhoneAssistant"
include(":app")
