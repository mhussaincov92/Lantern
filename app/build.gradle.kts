import java.util.Properties
plugins {
 id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose")
}
android {
 namespace="com.localchat.app"; compileSdk=36
 defaultConfig { applicationId="com.localchat.app"; minSdk=26; targetSdk=35; versionCode=6; versionName="1.4.0" }
 signingConfigs { create("release") { val props = Properties(); val propsFile = rootProject.file("keystore.properties"); if (propsFile.exists()) propsFile.inputStream().use { props.load(it) }; storeFile = rootProject.file(props.getProperty("storeFile", "release.keystore")); storePassword = props.getProperty("storePassword"); keyAlias = props.getProperty("keyAlias", "localchatrelease"); keyPassword = props.getProperty("keyPassword") } }
 buildTypes { getByName("release") { isMinifyEnabled = true; isShrinkResources = true; signingConfig = signingConfigs.getByName("release"); proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") } }
 buildFeatures { compose=true; buildConfig=true }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget="17" }
 testOptions { unitTests.isIncludeAndroidResources = true }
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
}
