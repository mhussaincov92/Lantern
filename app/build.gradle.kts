import java.io.File
import java.util.Properties

plugins {
 id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing properties can live outside the checkout. Relative storeFile paths
// are resolved beside the selected properties file, not inside the repository.
val signingPropertiesPath =
    providers.gradleProperty("lanternSigningProperties").orNull
        ?: System.getenv("LANTERN_SIGNING_PROPERTIES")
val signingPropertiesFile = signingPropertiesPath
    ?.takeIf { it.isNotBlank() }
    ?.let { rootProject.file(it) }
    ?: rootProject.file("keystore.properties")
val signingProperties = Properties().apply {
    if (signingPropertiesFile.isFile) {
        signingPropertiesFile.inputStream().use { load(it) }
    }
}
val configuredKeystorePath = signingProperties.getProperty("storeFile", "release.keystore")
val releaseKeystoreFile = File(configuredKeystorePath).let { configured ->
    if (configured.isAbsolute) configured else File(signingPropertiesFile.absoluteFile.parentFile, configured.path)
}

// Debug builds are a separate installable app (Lantern Dev). CI supplies a
// persistent keystore through LANTERN_DEV_SIGNING_PROPERTIES. Local developer
// builds may use Gradle's normal local debug keystore when it is not configured.
val devSigningPropertiesPath =
    providers.gradleProperty("lanternDevSigningProperties").orNull
        ?: System.getenv("LANTERN_DEV_SIGNING_PROPERTIES")
val devSigningPropertiesFile = devSigningPropertiesPath
    ?.takeIf { it.isNotBlank() }
    ?.let { rootProject.file(it) }
    ?: rootProject.file("lantern-dev-signing.properties")
val devSigningProperties = Properties().apply {
    if (devSigningPropertiesFile.isFile) {
        devSigningPropertiesFile.inputStream().use { load(it) }
    }
}
val configuredDevKeystorePath = devSigningProperties.getProperty("storeFile", "lantern-dev-signing.keystore")
val devKeystoreFile = File(configuredDevKeystorePath).let { configured ->
    if (configured.isAbsolute) configured else File(devSigningPropertiesFile.absoluteFile.parentFile, configured.path)
}

android {
 namespace="com.localchat.app"; compileSdk=36
 defaultConfig {
  applicationId = "com.localchat.app"
  minSdk = 26
  targetSdk = 35
  versionCode = 6
  versionName = "1.4.0"
  testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
 }
 signingConfigs {
  create("release") {
   storeFile = releaseKeystoreFile
   storePassword = signingProperties.getProperty("storePassword")
   keyAlias = signingProperties.getProperty("keyAlias", "localchatrelease")
   keyPassword = signingProperties.getProperty("keyPassword")
  }
  create("lanternDev") {
   storeFile = devKeystoreFile
   storePassword = devSigningProperties.getProperty("storePassword", "")
   keyAlias = devSigningProperties.getProperty("keyAlias", "lantern-dev")
   keyPassword = devSigningProperties.getProperty("keyPassword", "")
  }
 }
 buildTypes {
  getByName("debug") {
   applicationIdSuffix = ".dev"
   versionNameSuffix = "-dev"
   if (devSigningPropertiesFile.isFile) {
    signingConfig = signingConfigs.getByName("lanternDev")
   }
  }
  getByName("release") {
   isMinifyEnabled = true
   isShrinkResources = true
   signingConfig = signingConfigs.getByName("release")
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
  }
 }
 buildFeatures { compose=true; buildConfig=true }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget="17" }
 testOptions { unitTests.isIncludeAndroidResources = true }
}

tasks.register("verifyReleaseSigningMaterial") {
 doLast {
  check(signingPropertiesFile.isFile) {
   "Release signing properties were not found. Set -PlanternSigningProperties or LANTERN_SIGNING_PROPERTIES."
  }
  val requiredKeys = listOf("storePassword", "keyAlias", "keyPassword")
  val missingKeys = requiredKeys.filter { signingProperties.getProperty(it).isNullOrBlank() }
  check(missingKeys.isEmpty()) {
   "Release signing properties are missing: ${missingKeys.joinToString(", ")}."
  }
  check(releaseKeystoreFile.isFile) {
   "Release keystore file was not found at ${releaseKeystoreFile.absolutePath}."
  }
  logger.lifecycle("Release signing properties and keystore file are present. Alias: ${signingProperties.getProperty("keyAlias")}.")
 }
}

tasks.register("verifyDevSigningMaterial") {
 doLast {
  check(devSigningPropertiesFile.isFile) {
   "Persistent Lantern Dev signing properties were not found. Run scripts/setup-lantern-dev-signing.ps1 and configure the GitHub Actions secrets."
  }
  val requiredKeys = listOf("storePassword", "keyAlias", "keyPassword")
  val missingKeys = requiredKeys.filter { devSigningProperties.getProperty(it).isNullOrBlank() }
  check(missingKeys.isEmpty()) {
   "Lantern Dev signing properties are missing: ${missingKeys.joinToString(", ")}."
  }
  check(devKeystoreFile.isFile) {
   "Lantern Dev keystore was not found at ${devKeystoreFile.absolutePath}."
  }
  logger.lifecycle("Persistent Lantern Dev signing material is present. Alias: ${devSigningProperties.getProperty("keyAlias")}.")
 }
}

dependencies {
 implementation(platform("androidx.compose:compose-bom:2024.12.01"))
 implementation("androidx.activity:activity-compose:1.10.0")
 implementation("androidx.compose.ui:ui"); implementation("androidx.compose.ui:ui-tooling-preview")
 implementation("androidx.compose.foundation:foundation"); implementation("androidx.compose.material3:material3")
 implementation("androidx.compose.material:material-icons-extended")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
 implementation("androidx.core:core-ktx:1.15.0")
 implementation("com.squareup.okhttp3:okhttp:4.12.0")
 implementation("androidx.camera:camera-camera2:1.4.1")
 implementation("androidx.camera:camera-lifecycle:1.4.1")
 implementation("androidx.camera:camera-view:1.4.1")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.robolectric:robolectric:4.14.1")
 androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
 androidTestImplementation("androidx.test.ext:junit:1.2.1")
 androidTestImplementation("androidx.test:runner:1.6.2")
 androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
 androidTestImplementation("androidx.test:core:1.6.1")
 androidTestImplementation("androidx.compose.ui:ui-test-junit4")
 debugImplementation("androidx.compose.ui:ui-test-manifest")
}
