import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The signing key lives outside the repository. Without it a release is signed with the debug key,
// which Google Play refuses and which cannot update an installed copy.
val signing = Properties().apply {
    val path = System.getenv("SIMA_KEYSTORE") ?: "${System.getProperty("user.home")}/dev/keys/sima-release.properties"
    file(path).takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.blacktree.sima"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "app.blacktree.sima"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = (findProperty("simaVersionCode") as String?)?.toInt() ?: 8 // Override only to test the update notice.
        versionName = "0.1.7"
        buildConfigField("String", "MAPS_URL", "\"https://blacktree.app/sima/maps/\"")
        buildConfigField("int", "BASE_MAP_VERSION", "20261221")
        // -PsimaStore=play: the Google Play build. Play updates the app itself, so it never looks for a newer file.
        buildConfigField("boolean", "PLAY", (providers.gradleProperty("simaStore").orNull == "play").toString())
        androidResources.localeFilters += listOf("en", "el")
        // Phones are ARM; the emulator is x86_64. -PsimaAbi=x86_64 builds for testing.
        // The Play bundle also carries x86_64 for Chromebooks; Play gives each phone only its own part.
        val abis = providers.gradleProperty("simaAbi").orNull
            ?: if (providers.gradleProperty("simaStore").orNull == "play") "arm64-v8a,armeabi-v7a,x86_64" else "arm64-v8a,armeabi-v7a"
        ndk { abiFilters += abis.split(",") }
    }

    buildFeatures { compose = true; buildConfig = true }

    signingConfigs {
        if (signing.getProperty("storeFile") != null) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging.resources.excludes += listOf("org/bouncycastle/pqc/**", "META-INF/versions/9/OSGI-INF/**")
    lint { abortOnError = true; checkReleaseBuilds = false }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.coroutines.android)
    implementation(libs.maplibre)
}
