import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.hermes.mobile"
    compileSdk = 36
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.hermes.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 95
        versionName = "10.3.1"
        vectorDrawables { useSupportLibrary = true }
        // Ev ağı / uzak sunucu adresleri repoya yazılmaz. Yerel derlemede proje kökündeki
        // hermes-local.properties (git'e girmez) ya da ~/.gradle/gradle.properties'ten gelir.
        val hermesLocal = Properties().apply {
            val f = rootProject.file("hermes-local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }
        fun hermesDefault(key: String): String =
            (hermesLocal.getProperty(key) ?: providers.gradleProperty(key).getOrElse("")).trim().replace("\"", "")
        buildConfigField("String", "DEFAULT_LAN_URL", "\"${hermesDefault("hermesDefaultLanUrl")}\"")
        buildConfigField("String", "DEFAULT_REMOTE_URL", "\"${hermesDefault("hermesDefaultRemoteUrl")}\"")
        buildConfigField("String", "DEFAULT_LOCAL_LLM_URL", "\"${hermesDefault("hermesDefaultLocalLlmUrl")}\"")
        buildConfigField("String", "DEFAULT_SPARK_URL", "\"${hermesDefault("hermesDefaultSparkUrl")}\"")
        // Proof screens can only be launched externally in an explicit local test build.
        manifestPlaceholders["hermesProofExported"] = providers.gradleProperty("hermesProofScreens").getOrElse("false")

        // ABI seçimi aşağıdaki `splits.abi` bloğunda (arm64 telefon, x86_64 emülatör);
        // sherpa-onnx AAR'ı yalnız bu ikisi için paketlenir.
    }

    // Telefonda kurulu sürümün (com.hermes.mobile.v3) imzasıyla AYNI anahtar:
    // Mac ~/.android/debug.keystore, sertifika SHA-256 c22b2699...d34f.
    // Bu olmadan adb install -r INSTALL_FAILED_UPDATE_INCOMPATIBLE verir.
    signingConfigs {
        create("hermesDebug") {
            storeFile = file("../keystore/hermes-debug.jks")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            // Tek uygulama kilidi (patron kuralı): her zaman yalnızca com.hermes.mobile.v3 kurulur;
            // .denetim / .v4 gibi ikinci bir kopya paket üretilmesi kesinlikle yasaktır.
            val requestedSuffix = providers.gradleProperty("hermesDebugSuffix").orNull?.trim()
            if (!requestedSuffix.isNullOrEmpty() && requestedSuffix != ".v3") {
                throw GradleException("Birden fazla Hermes Mobil paketi yasak: yalnızca '.v3' (com.hermes.mobile.v3) derlenebilir (istenen: $requestedSuffix)")
            }
            applicationIdSuffix = ".v3"
            signingConfig = signingConfigs.getByName("hermesDebug")
            versionNameSuffix = "-preview"
            isMinifyEnabled = false
            // Artemis LAN kapısı (iş #1020): debug'da mevcut davranış — düz
            // http + kimliksiz LAN erişimi serbest.
            buildConfigField("Boolean", "ARTEMIS_STRICT", "false")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Artemis LAN kapısı (iş #1020): release'de yalnız https:// +
            // private/loopback host + zorunlu token; http veya kimliksiz
            // istek çalışma anında reddedilir (ArtemisClient).
            buildConfigField("Boolean", "ARTEMIS_STRICT", "true")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        // ARTEMIS_STRICT bayrakları BuildConfig'e yazılır (AGP 8'de kapalı gelir).
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Conscrypt lowercases Windows using the JVM locale; Turkish produces
        // "wındows" and cannot locate its native library. Keep host tests portable.
        unitTests.all { it.systemProperty("user.language", "en"); it.systemProperty("user.country", "US") }
    }

    // Mimariye göre ayrı APK: telefon (arm64) ~yarı boyut; x86_64 yalnız emülatör için.
    // (Tek evrensel APK 100 MB'ı aşıyordu — GitHub dosya sınırı.)
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }

    lint {
        // Kotlin 2.0.21 + KSP + Room 2.6 + LiteRT 1.4 + Car App 1.7 ikili uyumluluk matrisi bilinçli sabitlenmiştir.
        disable += "GradleDependency"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.4")

    // Canlı görüntü — Gemini Live'a kare akıtmak için
    val cameraX = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")

    // Android Auto — şablon tabanlı araç arayüzü
    // V3 "Hey Jarvis" uyandırma kelimesi — openWakeWord modelleri (TFLite).
    // sherpa-onnx'in kendi onnxruntime'ı ile çakışmasın diye ONNX değil TFLite.
    implementation("com.google.ai.edge.litert:litert:1.4.2")
    implementation("androidx.car.app:app:1.7.0")
    implementation("androidx.car.app:app-projected:1.7.0")
    // User-selected Mola reference's legacy projection SDK; provenance under third_party/mola.
    implementation(files("libs/mola-aauto.aar"))
    // car.app, guava'yı yalnız çalışma zamanına koyup derlemede boş
    // listenablefuture saplamasını dayatıyor; CameraX'in ListenableFuture'ı
    // derlemede bulabilmesi için guava'yı açıkça istiyoruz.
    implementation("com.google.guava:guava:31.1-android")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    // v9 Paket 1B: Google Tink AEAD (AES256-GCM + Android Keystore) — EncryptedSharedPreferences halefi
    implementation("com.google.crypto.tink:tink-android:1.15.0")
    // Yalnız tek seferlik eski cihaz verisi göçü (SecretStore.migrateLegacyEncryptedPrefs) için korunur.
    implementation("androidx.security:security-crypto:1.1.0")

    // v9 Temel Altyapı: Room + FTS yerel bellek (Akış + 2+1 Proje Ağacı) & Coil 3 görsel önbelleği
    val room = "2.6.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")
    val coil = "3.0.4"
    implementation("io.coil-kt.coil3:coil-compose:$coil")
    implementation("io.coil-kt.coil3:coil-network-okhttp:$coil")

    // Shizuku — kabuk (UID 2000) yetkisiyle komut çalıştırma. Erişilebilirlik
    // servisi yerine bu: Android 17 o API'yi otomasyon uygulamalarına kapatıyor.
    val shizuku = "13.1.5"
    implementation("dev.rikka.shizuku:api:$shizuku")
    implementation("dev.rikka.shizuku:provider:$shizuku")

    // Tur-21: yerel (çevrimdışı) TTS motoru — sherpa-onnx 1.13.8 (Apache-2.0).
    // MavenCentral'da POM'u olmadığı için resmî GitHub sürüm AAR'ı depoya
    // alındı (app/libs, sha256 633c24321e06b1fe... — RAPOR'da tam değer).
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))
    // Java JNI bridge uses the existing ORT API 28 runtime; no duplicate native library.
    implementation(files("libs/onnxruntime-java-bridge-1.28.0.aar"))

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Room şemaları sürüm sürüm saklanır; her yeni sürüm için geçiş adımı bu dosyalara göre yazılır.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
