import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
    alias(libs.plugins.materialthemebuilder)
}

materialThemeBuilder {
    themes {
        for ((name, color) in listOf(
            "Red" to "F44336",
            "Pink" to "E91E63",
            "Purple" to "9C27B0",
            "DeepPurple" to "673AB7",
            "Indigo" to "3F51B5",
            "Blue" to "2196F3",
            "LightBlue" to "03A9F4",
            "Cyan" to "00BCD4",
            "Teal" to "009688",
            "Green" to "4FAF50",
            "LightGreen" to "8BC3A4",
            "Lime" to "CDDC39",
            "Yellow" to "FFEB3B",
            "Amber" to "FFC107",
            "Orange" to "FF9800",
            "DeepOrange" to "FF5722",
            "Brown" to "795548",
            "BlueGrey" to "607D8F",
            "Sakura" to "FF9CA8"
        )) {
            create("Material$name") {
                lightThemeFormat = "ThemeOverlay.Light.%s"
                darkThemeFormat = "ThemeOverlay.Dark.%s"
                primaryColor = "#$color"
            }
        }
    }
    // Add Material Design 3 color tokens (such as palettePrimary100) in generated theme
    // rikka.material >= 2.0.0 provides such attributes
    generatePalette = false
}

val versionProps =
    Properties().apply {
        rootProject.file("version.properties").inputStream().use { load(it) }
    }

val keystoreFile = rootProject.file("keystore.properties")
val keystoreProps =
    Properties().apply {
        if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) }
    }

val hasReleaseKeystore = keystoreProps.getProperty("storeFile") != null

// Derived so it cannot drift from the version name.
fun derivedVersionCode(
    major: Int,
    minor: Int,
    patch: Int,
) = major * 10000 + minor * 100 + patch

android {
    namespace = "com.aoya.telegami"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.aoya.telegami"
        minSdk = 26
        targetSdk = 35
        versionCode =
            derivedVersionCode(
                versionProps.getProperty("major").toInt(),
                versionProps.getProperty("minor").toInt(),
                versionProps.getProperty("patch").toInt(),
            )
        versionName = versionProps.getProperty("versionName")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile") as String)
                storePassword = keystoreProps.getProperty("storePassword") as String
                keyAlias = keystoreProps.getProperty("keyAlias") as String
                keyPassword = keystoreProps.getProperty("keyPassword") as String
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-DEBUG"
            isDebuggable = true
            isMinifyEnabled = false

            buildConfigField("String", "MODULE_TAG", "\"TelegamiDebug\"")
            buildConfigField("boolean", "ENABLE_LOGS", "true")
        }

        release {
            isDebuggable = false
            isMinifyEnabled = false

            buildConfigField("String", "MODULE_TAG", "\"Telegami\"")
            buildConfigField("boolean", "ENABLE_LOGS", "false")

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        jvmToolchain(21)
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.preference.ktx)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.gson)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation(libs.com.github.bumptech.glide)
    implementation(libs.dev.androidbroadcast.vbpd)

    compileOnly(libs.libxposed.api)
    implementation(libs.libxposed.service)
    implementation(libs.kavaref.core)
    implementation(libs.kavaref.android)

    ksp(libs.room.compiler)
    implementation(libs.room.ktx)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

tasks.register("bumpVersion") {
    val bumpType = project.findProperty("type") ?: "patch"

    doLast {
        val major = versionProps.getProperty("major")!!.toInt()
        val minor = versionProps.getProperty("minor")!!.toInt()
        val patch = versionProps.getProperty("patch")!!.toInt()

        val (newMajor, newMinor, newPatch) =
            when (bumpType) {
                "major" -> Triple(major + 1, 0, 0)
                "minor" -> Triple(major, minor + 1, 0)
                else -> Triple(major, minor, patch + 1)
            }

        val newVersion = "$newMajor.$newMinor.$newPatch"

        val newCode = derivedVersionCode(newMajor, newMinor, newPatch)

        versionProps["major"] = newMajor.toString()
        versionProps["minor"] = newMinor.toString()
        versionProps["patch"] = newPatch.toString()
        versionProps["versionName"] = newVersion
        versionProps["versionCode"] = newCode.toString()

        rootProject.file("version.properties").outputStream().use {
            versionProps.store(it, "Bumped $bumpType → $newVersion")
        }
        println("✅ $bumpType → $newVersion (code: $newCode)")
    }
}
