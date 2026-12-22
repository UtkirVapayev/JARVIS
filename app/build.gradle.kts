plugins {
    id("com.android.application")
}

android {
    namespace = "uz.jarvis.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "uz.jarvis.shaxsiy"
        minSdk = 30
        targetSdk = 36
        versionCode = providers.gradleProperty("build").orNull?.toInt() ?: 1
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        versionName = "0.4.$versionCode"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            // Imzo bu yerda qo'yilmaydi: yig'ish jarayoni imzo kalitini ko'rmaydi (.github/workflows/apk.yml).
            isMinifyEnabled = false
        }
    }

    packaging {
        // APK kichikroq bo'ladi, yuklab olish osonroq.
        jniLibs.useLegacyPackaging = true
    }

    lint {
        abortOnError = true
        disable += setOf("SetTextI18n", "HardcodedText")
    }
}

dependencies {
    implementation(project(":core"))
    // Yagona tashqi kutubxona: chaqiruv so'zi va ovoz izini telefonning o'zida hisoblash uchun (Microsoft, MIT).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.27.0")
}
