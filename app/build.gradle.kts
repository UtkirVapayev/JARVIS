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
        versionName = "0.3.$versionCode"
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

    lint {
        abortOnError = true
        disable += setOf("SetTextI18n", "HardcodedText")
    }
}

dependencies {
    // Tashqi kutubxona qo'shilmaydi: har biri ishonchni kengaytiradi.
    implementation(project(":core"))
}
