import java.util.Base64

// Kunci tanda tangan TETAP proyek (app/keystore.b64, teks Base64 agar bisa
// ikut snapshot unggahan). Sebelumnya release memakai kunci debug dari
// cache workflow; cache berubah/kedaluwarsa membuat tanda tangan berubah
// dan Android menolak update ("conflict with another package"). Dengan
// kunci tetap ini update menimpa langsung. CATATAN KEAMANAN: repo ini
// privat sejak awal; siapa pun yang bisa membacanya bisa menandatangani
// APK sebagai aplikasi ini — jangan jadikan repo publik.
val keystoreFile = layout.buildDirectory.file("music-youplus.jks").get().asFile
keystoreFile.parentFile.mkdirs()
keystoreFile.writeBytes(
    Base64.getMimeDecoder().decode(file("keystore.b64").readText())
)

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.ksp)
}

android {
    namespace = "com.github.musicyou"

    compileSdk {
        version = release(version = 37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.github.musicyou"
        minSdk = 24
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0) + 100
        versionName = "1.1.3-plus.1"
    }

    splits {
        abi {
            reset()
            isUniversalApk = true
        }
    }

    signingConfigs {
        create("release") {
            storeFile = keystoreFile
            storePassword = "music-youplus"
            keyAlias = "musicyouplus"
            keyPassword = "music-youplus"
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }

        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    sourceSets.all {
        kotlin.directories.add("src/$name/kotlin")
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.activity)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.material3)
    implementation(libs.compose.navigation)
    implementation(libs.compose.shimmer)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.util)
    implementation(libs.core.splashscreen)
    implementation(libs.lazy.column.scrollbar)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.material.motion.compose)
    implementation(libs.media)
    implementation(libs.media3.exoplayer)
    implementation(libs.reorderable)
    implementation(libs.room)
    implementation(libs.swipe)
    ksp(libs.room.compiler)
    implementation(projects.github)
    implementation(projects.innertube)
    implementation(projects.kugou)
    coreLibraryDesugaring(libs.desugaring)
}