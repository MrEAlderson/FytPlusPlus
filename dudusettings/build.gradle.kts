import com.android.build.api.artifact.SingleArtifact
import java.util.Properties

// The "DUDU Settings" shortcut app. FYT++ carries its release APK as an asset and installs it on
// request (see DuduSettingsViewModel).
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "de.marcely.fytplusplus.dudusettings"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    enableKotlin = false

    defaultConfig {
        applicationId = "de.marcely.fytplusplus.dudusettings"
        minSdk = 28
        targetSdk = 37
        // Raise on every change here: FYT++ offers the update to those who have it installed.
        versionCode = 1
        versionName = "1"
    }

    // The same key as FYT++ (see app/build.gradle.kts).
    val keystorePropertiesFile = rootProject.file("keystore.properties")
    if (keystorePropertiesFile.exists()) {
        val keystoreProperties = Properties().apply {
            keystorePropertiesFile.inputStream().use { load(it) }
        }
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    lint {
        checkReleaseBuilds = false
    }
}

// What :app depends on to bundle the APK.
val bundledApk = configurations.consumable("bundledApk")

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        artifacts.add(bundledApk.name, variant.artifacts.get(SingleArtifact.APK))
    }
}
