plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.emre.ototv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.emre.ototv"
        minSdk = 24
        targetSdk = 34
        versionCode = 10
        versionName = "3.0.0"
    }

    signingConfigs {
        create("fixedDebug") {
            val ks = file("emre_fixed.jks")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "emreototvpassword"
                keyAlias = "emrekey"
                keyPassword = "emreototvpassword"
            }
        }
    }

    buildTypes {
        getByName("debug") {
            val ks = file("emre_fixed.jks")
            if (ks.exists()) {
                signingConfig = signingConfigs.getByName("fixedDebug")
            }
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.media3:media3-datasource:1.4.1")
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
}
