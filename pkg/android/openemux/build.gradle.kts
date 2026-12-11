import java.util.Properties

// OpenEmux Mobile: a native Android frontend (Kotlin + Compose) on top of
// the RetroArch engine. The RetroArch Java glue and the prebuilt native
// library come straight from the phoenix project next door; only the
// launcher and the in-game menu are ours.
plugins {
    id("com.android.application") version "9.1.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20"
}

/** `-Plookbook`: build and run the design lookbook's captures (src/lookbook, issue 1246). */
val lookbook = providers.gradleProperty("lookbook").isPresent

val retroarchAndroid = file("..")

// ScreenScraper developer credential, from the untracked local.properties.
val localProps = Properties().apply {
    file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun localProp(key: String) = "\"" + localProps.getProperty(key, "") + "\""

val openemuxVersion = providers.gradleProperty("openemuxVersion").get()

// Release signing: a properties file outside the repository (storeFile, storePassword,
// keyAlias, keyPassword), named by openemux.signing in local.properties or
// ~/.gradle/gradle.properties. Without it, release builds fall back to the debug key.
val signingProps = (localProps.getProperty("openemux.signing") ?: providers.gradleProperty("openemux.signing").orNull)
    ?.let { file(it) }?.takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    // The RetroArch Java sources import com.retroarch.R / BuildConfig.
    namespace = "com.retroarch"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.openemux.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = openemuxVersion.split('.').map(String::toInt).let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }
        versionName = openemuxVersion
        buildConfigField("boolean", "PLAY_STORE_BUILD", "false")
        buildConfigField("boolean", "META_QUEST_BUILD", "false")
        buildConfigField("String", "SS_DEVID", localProp("screenscraper.devid"))
        buildConfigField("String", "SS_DEVPASSWORD", localProp("screenscraper.devpassword"))
        resValue("string", "app_name", "OpenEmux")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    sourceSets {
        // The design lookbook's captures (issue 1246) build only with -Plookbook: Robolectric's native runtime is a
        // 165 MB download the ordinary unit test run (and CI) does not need.
        if (lookbook) {
            getByName("test") {
                java.directories += listOf("src/lookbook/java")
                kotlin.directories += listOf("src/lookbook/java")
                resources.directories += listOf("src/lookbook/resources")
            }
        }
        getByName("main") {
            java.directories += listOf(
                "$retroarchAndroid/phoenix/src",
                "$retroarchAndroid/phoenix-common/src",
                "$retroarchAndroid/play-core-stub",
                "$retroarchAndroid/../../libretro-common/vfs/saf/src",
            )
            res.directories += listOf(
                "$retroarchAndroid/phoenix/res",
            )
            // libretroarch-activity.so, built with ndk-build in phoenix-common.
            // The libretro cores are not shipped: the first-run setup downloads them.
            jniLibs.directories += listOf(
                "$retroarchAndroid/phoenix-common/libs",
            )
            // The dump list (issue 1279): the desktop's identity.db.zip, kept in git (src/main/assets is ignored).
            assets.directories += listOf("src/main/dumplist")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    // Findings that predate CI (many in RetroArch's Java glue) are in the baseline;
    // only new ones fail lintDebug. `./gradlew updateLintBaseline` regenerates it.
    lint {
        baseline = file("lint-baseline.xml")
        // The baseline was written by lintDebug and names files through debug-only path
        // variables, which lintVitalRelease cannot resolve: every release build failed.
        // CI runs lintDebug against the baseline; release builds skip the vital pass.
        checkReleaseBuilds = false
    }

    // The JVM tests call android.util.Log; the stub answers instead of throwing.
    // The lookbook captures (src/lookbook, only with -Plookbook, issue 1246) render Compose under Robolectric: they
    // need the merged resources (fonts, strings) and write their PNGs and manifest.json under build/outputs/lookbook,
    // emptied when the test task starts so the manifest lists only what this run captured.
    testOptions {
        unitTests.isReturnDefaultValues = true
        if (lookbook) {
            unitTests.isIncludeAndroidResources = true
            val lookbookOut = layout.buildDirectory.dir("outputs/lookbook").get().asFile
            unitTests.all {
                it.systemProperty("lookbook.out", lookbookOut.path)
                it.doFirst { lookbookOut.deleteRecursively() }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (signingProps != null) create("release") {
            storeFile = file(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        getByName("debug") {
            // Phones and the pipeline's emulator.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        getByName("release") {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug").also {
                logger.warn("openemux.signing is not set: the release APK is signed with the debug key.")
            }
            // Shrunk and optimised (issue 916); the JNI surface the engine calls by name is kept by proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Phones only: the x86_64 engine is for the emulator. `-PopenemuxAbis=all` adds it, to test a release build there.
            ndk { abiFilters += if (providers.gradleProperty("openemuxAbis").orNull == "all") listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a") }
        }
    }
}

// Rom holds a java.io.File, which the compiler would call unstable: the tiles could never skip (issue 919).
// `-PcomposeReports=true` writes the compiler's reports and metrics under build/compose_compiler.
composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_compiler_config.conf"))
    if (providers.gradleProperty("composeReports").orNull == "true") {
        reportsDestination = layout.buildDirectory.dir("compose_compiler")
        metricsDestination = layout.buildDirectory.dir("compose_compiler")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.window:window:1.4.0")
    // Installs the baseline profile (src/main/baseline-prof.txt) on first run (issue 916).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // Share nearby: the QR code of this device's address (encoding only; Apache-2.0, pure Java).
    implementation("com.google.zxing:core:3.5.3")
    // Play together's QR scanner (issue 1355): the camera preview and its frames, decoded with zxing above. CameraX is
    // AndroidX (Apache-2.0, Google Maven) and needs no Google Play services, unlike ML Kit.
    val camerax = "1.4.2"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    testImplementation("junit:junit:4.13.2")
    // android.jar's org.json is a stub on the JVM: the archive tests need the real one.
    testImplementation("org.json:json:20240303")
    // Share nearby: P-256 test certificates for the loopback TLS tests (test-only, MIT).
    testImplementation("org.bouncycastle:bcpkix-jdk18on:1.79")
    // The dump check's SQL against synthetic lists on the JVM (issue 1279; test-only, Apache-2.0).
    testImplementation("org.xerial:sqlite-jdbc:3.47.1.0")
    // The design lookbook's component captures (issue 1246): Compose rendered on the JVM, no emulator. Test-only:
    // Robolectric (MIT), Roborazzi (Apache-2.0) used for recording only (no compare, no Gradle plugin), and the
    // Compose UI test rule (Apache-2.0).
    // Only with -Plookbook (see sourceSets).
    if (lookbook) {
        testImplementation("org.robolectric:robolectric:4.18.1")
        testImplementation("io.github.takahirom.roborazzi:roborazzi:1.81.0")
        testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.81.0")
        testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.81.0")
        testImplementation(composeBom)
        testImplementation("androidx.compose.ui:ui-test-junit4")
        testImplementation("androidx.test.ext:junit:1.2.1")
    }
    // Share nearby: the instrumented discovery test reads the multicast lock on a device.
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    // Compose UI tests of single composables on a device (issue 1076: the pause sheet's header); Apache-2.0, test-only.
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
