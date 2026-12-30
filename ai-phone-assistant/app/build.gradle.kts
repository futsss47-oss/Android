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
  if (providers.gradleProperty("arm64Only").orNull == "true") ndk.abiFilters.add("arm64-v8a")
  val preview = providers.gradleProperty("parallelPreview").orNull == "true"
  if (preview) applicationIdSuffix = ".preview"
  val title = if (preview) "AI Phone Assistant Preview" else "AI Phone Assistant"
  manifestPlaceholders["assistantTitle"] = title
  manifestPlaceholders["assistantControl"] = "$title — управление экраном"
  manifestPlaceholders["assistantCar"] = "$title — уведомления автомобиля"
  minSdk = 26
  targetSdk = 35
  versionCode = 44
  versionName = "0.18.0"
  testInstrumentationRunner = "com.example.aiphoneassistant.GigaAmInstrument"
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

val sherpaAar = layout.buildDirectory.file("pinned-dependencies/sherpa-onnx-2.0.3.aar")
val prepareSherpa by tasks.registering {
 val expectedDigest = "7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4"
 val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-static-link-onnxruntime-2.0.3.aar"
 val localArchive = providers.gradleProperty("sherpaAar").orNull?.let { file(it) }
 inputs.property("checksum", expectedDigest)
 if (localArchive != null) inputs.file(localArchive)
 outputs.file(sherpaAar)
 doLast {
  val target = sherpaAar.get().asFile
  target.parentFile.mkdirs()
  val temporary = temporaryDir.resolve("sherpa.aar")
  if (localArchive != null) localArchive.copyTo(temporary, overwrite = true)
  else URI(url).toURL().openConnection().apply {
   connectTimeout = 15000
   readTimeout = 60000
  }.getInputStream().use { source -> temporary.outputStream().use { source.copyTo(it) } }
  val digest = MessageDigest.getInstance("SHA-256")
  temporary.inputStream().use { input ->
   val buffer = ByteArray(65536)
   while (true) {
    val n = input.read(buffer)
    if (n < 0) break
    digest.update(buffer, 0, n)
   }
  }
  check(digest.digest().joinToString("") { "%02x".format(it) } == expectedDigest) { "Sherpa Android AAR checksum mismatch" }
  temporary.copyTo(target, overwrite = true)
 }
}
tasks.named("preBuild").configure { dependsOn(prepareSherpa) }

dependencies {
 implementation(files(sherpaAar).builtBy(prepareSherpa))
 implementation("com.alphacephei:vosk-android:0.3.47")
 implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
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

val screenAssets = layout.buildDirectory.dir("generated/screen-assets")
val prepareScreenModel by tasks.registering {
 val expectedDigest = "e16e5e036cce1d9ec2b00063cf8b54472625b9e14d893a169e2b0dedeb4df225"
 inputs.property("checksum", expectedDigest)
 outputs.dir(screenAssets)
 doLast {
  val target = screenAssets.get().file("screen-ocr/rus.traineddata").asFile
  target.parentFile.mkdirs()
  val connection = URI("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/rus.traineddata").toURL().openConnection()
  connection.connectTimeout = 15000
  connection.readTimeout = 45000
  val data = connection.getInputStream().use { it.readBytes() }
  val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
  check(digest == expectedDigest) { "Russian OCR model checksum mismatch" }
  target.writeBytes(data)
 }
}
android.sourceSets["main"].assets.srcDir(screenAssets)
tasks.named("preBuild").configure { dependsOn(prepareScreenModel) }
