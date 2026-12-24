import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The release workflow passes the release tag (see .github/workflows/build.yml). The update checker
// compares this version with the tag of the latest release.
val appVersion = providers.gradleProperty("appVersion").orNull?.removePrefix("v")?.ifBlank { null } ?: "1.2"

// 1.2.3 -> 10203
val appVersionCode = appVersion.substringBefore('-').split('.')
    .let { parts -> (0..2).fold(0) { code, i -> code * 100 + (parts.getOrNull(i)?.toIntOrNull() ?: 0) } }

/**
 * Compiles the native parts (src/main/cpp), which other processes than the app run. They are packed as
 * assets: as native libraries of the app they would be left out or not be found there.
 * - The system effect is loaded by the unit's audio service, which is 32-bit whatever the app runs as.
 * - The sound chip reader is a program for the root shell.
 */
abstract class BuildNativeAssets @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: DirectoryProperty

    @get:Internal
    abstract val ndk: DirectoryProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val host = System.getProperty("os.name").lowercase()
        val tag = when {
            host.startsWith("windows") -> "windows-x86_64"
            host.startsWith("mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
        val suffix = if (host.startsWith("windows")) ".exe" else ""
        val clang = ndk.get().file("toolchains/llvm/prebuilt/$tag/bin/clang$suffix").asFile
        fun source(name: String) = sources.get().file(name).asFile.path
        fun output(name: String) = outputDir.get().file(name).asFile.path
        exec.exec {
            commandLine(
                clang.path, "--target=armv7a-linux-androideabi28", "-shared", "-fPIC",
                "-O3", "-ffast-math", "-fno-finite-math-only", "-fvisibility=hidden", "-Wall", "-Wextra",
                "-Wl,--no-undefined", "-Wl,-soname,libfytdeess.so", "-s",
                source("fytdeess.c"), "-o", output("libfytdeess.so"), "-lm"
            )
        }
        exec.exec {
            commandLine(
                clang.path, "--target=aarch64-linux-android28", "-Os", "-Wall", "-Wextra", "-s",
                source("fytdsp.c"), "-o", output("fytdsp")
            )
        }
    }
}

/** Packs the APK of :dudusettings as an asset, which FYT++ installs on request. */
abstract class BundleApk : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val apkDirectory: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun bundle() {
        val apk = apkDirectory.asFileTree.single { it.extension == "apk" }
        apk.copyTo(outputDir.get().file("dudusettings.apk").asFile, overwrite = true)
    }
}

val duduSettings = configurations.dependencyScope("duduSettings")
val duduSettingsApk = configurations.resolvable("duduSettingsApk") {
    extendsFrom(duduSettings.get())
}

android {
    namespace = "de.marcely.fytplusplus"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "de.marcely.fytplusplus"
        minSdk = 28
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        localeFilters += listOf("en", "de", "es", "fr", "it", "ko", "pl", "ru", "tr", "uk", "vi")
    }

    ndkVersion = "27.0.12077973"

    // Release signing: uses keystore.properties in the project root when present
    // (storeFile, storePassword, keyAlias, keyPassword; keep it out of version control),
    // otherwise falls back to the debug key so local release builds keep working.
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
        // Sign debug builds with the release key too, so Run from Android Studio and
        // release APKs can be installed over each other without INSTALL_FAILED_UPDATE_INCOMPATIBLE.
        debug {
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    lint {
        // Lint took longer than any other step of a release build. Run it on demand instead
        // (the build workflow does): gradlew lintDebug
        checkReleaseBuilds = false
    }
    testOptions {
        // Android-dependent tests run on Robolectric (real framework behavior) instead of
        // stubbed android.jar methods silently returning defaults.
        unitTests.isIncludeAndroidResources = true
    }
    buildFeatures {
        compose = true
    }
}

androidComponents {
    val native = tasks.register<BuildNativeAssets>("buildNativeAssets") {
        sources = layout.projectDirectory.dir("src/main/cpp")
        ndk = sdkComponents.ndkDirectory
        ndkVersion = android.ndkVersion
    }
    val settingsApp = tasks.register<BundleApk>("bundleDuduSettings") {
        apkDirectory.from(duduSettingsApk)
    }
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(native, BuildNativeAssets::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(settingsApp, BundleApk::outputDir)
    }
}

dependencies {
    duduSettings(project(mapOf("path" to ":dudusettings", "configuration" to "bundledApk")))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.savedstate)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.libsu.core)
    compileOnly(libs.libxposed.api)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    testImplementation(libs.androidx.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
