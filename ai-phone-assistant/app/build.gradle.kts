import java.net.URI
import java.security.MessageDigest

plugins {
 id("com.android.application")
 id("org.jetbrains.kotlin.android")
}

val releaseKeystore = providers.environmentVariable("ASSISTANT_KEYSTORE_PATH").orNull

android {
 namespace = "com.example.aiphoneassistant"
 compileSdk = 35
 defaultConfig {
  applicationId = "com.example.aiphoneassistant"
  minSdk = 26
  targetSdk = 35
  versionCode = 17
  versionName = "0.9.5"
 }
 if (releaseKeystore != null) {
  val releaseSigning = signingConfigs.create("release") {
   storeFile = file(releaseKeystore)
   storePassword = providers.environmentVariable("ASSISTANT_KEYSTORE_PASSWORD").get()
   keyAlias = providers.environmentVariable("ASSISTANT_KEY_ALIAS").get()
   keyPassword = providers.environmentVariable("ASSISTANT_KEY_PASSWORD").get()
  }
  buildTypes.getByName("release").signingConfig = releaseSigning
 }
 compileOptions {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
 }
 kotlinOptions { jvmTarget = "17" }
}

dependencies {
 implementation("com.alphacephei:vosk-android:0.3.47")
 implementation("net.java.dev.jna:jna:5.13.0@aar")
}

val modelDirectory = layout.buildDirectory.dir("generated/voice-assets")
val prepareSpeechModel by tasks.registering {
 val version = "vosk-model-small-ru-0.22"
 outputs.dir(modelDirectory)
 val localArchive = providers.gradleProperty("speechModelArchive").orNull?.let { file(it) }
 inputs.property("model", version)
 if (localArchive != null) inputs.file(localArchive)
 doLast {
  val archive = temporaryDir.resolve("$version.zip")
  if (localArchive != null) localArchive.copyTo(archive, overwrite = true)
  else URI("https://alphacephei.com/vosk/models/$version.zip").toURL().openConnection().apply {
   connectTimeout = 15000
   readTimeout = 60000
  }.getInputStream().use { source -> archive.outputStream().use { source.copyTo(it) } }
  val digest = MessageDigest.getInstance("SHA-256")
  archive.inputStream().use { input ->
   val buffer = ByteArray(8192)
   var read = input.read(buffer)
   while (read != -1) {
    digest.update(buffer, 0, read)
    read = input.read(buffer)
   }
  }
  check(digest.digest().joinToString("") { "%02x".format(it) } ==
   "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4") { "Russian speech model checksum mismatch" }
  copy {
   from(zipTree(archive))
   into(modelDirectory)
  }
  val model = modelDirectory.get().asFile.resolve(version)
  check(model.resolve("am/final.mdl").isFile) { "Russian speech model is incomplete" }
  model.resolve("uuid").writeText(version)
  archive.delete()
 }
}
android.sourceSets["main"].assets.srcDir(modelDirectory)
tasks.named("preBuild").configure { dependsOn(prepareSpeechModel) }
