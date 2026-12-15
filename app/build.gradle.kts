plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 版本號由 GitHub Actions 的編譯次數決定(-PbuildNumber=...),App 依此判斷有沒有新版
val buildNumber = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 0

android {
    namespace = "com.cck.vrweb"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.cck.vrweb"
        minSdk = 26
        targetSdk = 34
        versionCode = 100 + buildNumber
        // 定版標籤(v1.0 等)編譯時用 -PversionLabel 指定版本名稱
        versionName = (project.findProperty("versionLabel") as String?) ?: "2.0.$buildNumber"
        // 離線語音的原生程式只放手機用的兩種(64 / 32 位元 ARM),App 不會太大
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    // 固定簽章:每次編譯出來的 APK 簽章相同,新版可直接安裝覆蓋舊版(不用先解除安裝)
    signingConfigs {
        getByName("debug") {
            storeFile = file("vrweb.keystore")
            storePassword = "vrwebplayer"
            keyAlias = "vrweb"
            keyPassword = "vrwebplayer"
        }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    // 原生程式(離線語音)壓縮後放進 APK,下載比較小(預設不壓縮,APK 會變成約 65MB)
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // 測試失敗時在編譯紀錄印出完整錯誤位置
        unitTests.all {
            // Robolectric 測試時自己下載 Android 模擬環境:改從 Google 的 Maven Central 鏡像站(Maven Central 常回 429)
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("robolectric.dependency.repo.id", "google-mirror")
            it.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showStackTraces = true
            }
        }
    }
}

dependencies {
    // 網頁不附上 App 名稱標頭(X-Requested-With)
    implementation("androidx.webkit:webkit:1.8.0")
    // 小慧的離線聲音:sherpa-onnx(k2-fsa,Apache 2.0)。AAR 由 GitHub Actions 編譯前下載到 app/libs(不放進 git)
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    // 只用在啟動測試(不會打包進 App)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
}
