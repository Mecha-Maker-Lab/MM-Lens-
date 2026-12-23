import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

// الأسرار والمعرّفات من البيئة أو من ملف .env (لا يُرفع إلى git)
val dotEnv: Map<String, String> = rootProject.file(".env").takeIf { it.exists() }?.let { f ->
    Properties().apply { f.inputStream().use { load(it) } }.entries.associate { (k, v) -> "$k" to "$v".trim() }
} ?: emptyMap()
fun secret(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() } ?: dotEnv[name]?.takeIf { it.isNotBlank() }

android {
    namespace = "com.mmlab.mmlens"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.mmlab.mmlens"
        minSdk = 29
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"
        // معرّفات Google التجريبية الرسمية للإعلانات حتى توضع الحقيقية
        manifestPlaceholders["admobAppId"] = secret("MMLENS_ADMOB_APP_ID") ?: "ca-app-pub-3940256099942544~3347511713"
        buildConfigField("String", "AD_INTERSTITIAL", "\"${secret("MMLENS_ADMOB_INTERSTITIAL_ID") ?: "ca-app-pub-3940256099942544/1033173712"}\"")
        buildConfigField("String", "AD_REWARDED", "\"${secret("MMLENS_ADMOB_REWARDED_ID") ?: "ca-app-pub-3940256099942544/5224354917"}\"")
        // فارغ حتى يُنشأ مشروع Firebase؛ عندها يعمل التحليل بمفتاح المستخدم فقط
        buildConfigField("String", "SERVER_URL", "\"${secret("MMLENS_SERVER_URL").orEmpty()}\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${secret("MMLENS_GOOGLE_WEB_CLIENT_ID").orEmpty()}\"")
    }
    signingConfigs {
        create("release") {
            secret("MMLENS_KEYSTORE_PATH")?.let(::file)?.takeIf { it.exists() }?.let {
                storeFile = it
                storePassword = secret("MMLENS_KEYSTORE_PASSWORD")
                keyAlias = secret("MMLENS_KEY_ALIAS") ?: "upload"
                keyPassword = secret("MMLENS_KEY_PASSWORD") ?: secret("MMLENS_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.getByName("release").takeIf { it.storeFile != null }?.let { signingConfig = it }
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    androidResources { localeFilters += setOf("ar", "en"); noCompress += "tflite" }
    bundle { language { enableSplit = false } }
    // نسخة APK خفيفة للهواتف الحديثة، ونسخة شاملة
    splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a", "x86_64"); isUniversalApk = false } }
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(project(":domain"))
    implementation(platform(libs.compose.bom))
    testImplementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.core.ktx)
    implementation(libs.appcompat)
    implementation(libs.activity.compose)
    implementation(libs.splashscreen)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.work.runtime)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.mlkit.text)
    implementation(libs.mlkit.barcode)
    implementation(libs.mlkit.face)
    implementation(libs.arcore)
    implementation(libs.credentials)
    implementation(libs.credentials.play.services)
    implementation(libs.googleid)
    implementation(libs.play.ads)
    implementation(libs.ump)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    debugImplementation(libs.compose.ui.test.manifest)
}

tasks.withType<Test>().configureEach { maxHeapSize = "3g" }
