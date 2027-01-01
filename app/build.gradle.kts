import java.security.MessageDigest

plugins {
    // Kotlin comes with the Android plugin since version 9.
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Our own build of VLC, for films Media3 cannot play. It is not in git, and without it the app is built without VLC.
// See docs/DEVELOPING.md.
val vlc = rootProject.file(providers.gradleProperty("showtime.vlc").getOrElse("app/libs/libvlc.aar"))
val withVlc = vlc.isFile
check(withVlc || !providers.gradleProperty("showtime.vlc").isPresent) { "showtime.vlc: there is no file $vlc" }

android {
    namespace = "app.showtime"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.showtime"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0-test"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets["main"].kotlin.directories += if (withVlc) "src/vlc/kotlin" else "src/noVlc/kotlin"

    if (withVlc) {
        // The licence of VLC and of the libraries inside it.
        sourceSets["main"].assets.directories += "src/vlc/assets"
        // VLC is large, so each kind of processor gets an APK of its own.
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "armeabi-v7a", "x86_64")
                isUniversalApk = false
            }
        }
        // Scripts for internet sites, and tables for sound around the head. VLC itself never opens them.
        androidResources {
            ignoreAssetsPatterns += listOf("lua", "hrtfs")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        abortOnError = true
        checkDependencies = false
        // New library versions come out every week; that must not turn a green build red.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "2g"
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                it.systemProperty("roborazzi.test.record", "true")
                // Where the screenshot harness finds the design and leaves its pictures.
                it.systemProperty("showtime.design", rootProject.file("design").path)
                it.systemProperty("showtime.screens", layout.buildDirectory.dir("screens").get().asFile.path)
                it.inputs.dir(rootProject.file("design"))
                it.outputs.dir(layout.buildDirectory.dir("screens"))
                it.testLogging.showStandardStreams = false
            }
        }
    }

    packaging {
        resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1")
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.documentfile)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.datastore)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.bundles.media3)
    if (withVlc) implementation(files(vlc))

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.media3.test.utils)
    testImplementation(libs.media3.test.utils.robolectric)
    debugImplementation(libs.compose.ui.test.manifest)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.compose.ui.test.junit4)
}

// libVLC 3.7.8 from Maven has GPL code in it. It may be compiled against, but never ends up in an APK.
if (withVlc) {
    val file = vlc
    val fromMaven = setOf("ee3392ee90b8dc36bee683191aed1c77a250e8329b8688630d05f8f9486ed726")
    tasks.matching { Regex("package(Debug|Release)(Bundle)?").matches(it.name) }.configureEach {
        doFirst {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 20)
                while (true) digest.update(buffer, 0, input.read(buffer).takeIf { it >= 0 } ?: break)
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } !in fromMaven) {
                "$file is libVLC from Maven, which has GPL code in it. Use our own build: see docs/DEVELOPING.md."
            }
        }
    }
}
