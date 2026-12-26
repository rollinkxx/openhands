import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing comes from environment variables (CI) or a gitignored
// keystore.properties (local). A release build without either is a hard error.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        FileInputStream(keystorePropertiesFile).use { load(it) }
    }
}

fun signingValue(envName: String, propertyName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(propertyName)?.takeIf { it.isNotBlank() }

val keystorePath = signingValue("ANDROID_KEYSTORE_PATH", "storeFile")
val signingStorePassword = signingValue("ANDROID_KEYSTORE_PASSWORD", "storePassword")
val keyAliasName = signingValue("ANDROID_KEY_ALIAS", "keyAlias")
val signingKeyPassword = signingValue("ANDROID_KEY_PASSWORD", "keyPassword")
val hasSigning = listOf(keystorePath, signingStorePassword, keyAliasName, signingKeyPassword).all { it != null }
val releaseTaskRequested = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }

val unsignedReleaseMessage =
    "Release signing is not configured. Set ANDROID_KEYSTORE_PATH, ANDROID_KEYSTORE_PASSWORD, " +
        "ANDROID_KEY_ALIAS and ANDROID_KEY_PASSWORD, or provide keystore.properties. " +
        "Unsigned release artifacts are never produced."

if (releaseTaskRequested && !hasSigning) {
    throw GradleException(unsignedReleaseMessage)
}
if (hasSigning && !rootProject.file(keystorePath!!).exists()) {
    throw GradleException("Keystore file not found at $keystorePath; release builds need a signing key.")
}

android {
    namespace = "dev.openhands.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.openhands.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "1.1.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasSigning) {
            create("release") {
                storeFile = rootProject.file(keystorePath!!)
                storePassword = signingStorePassword
                keyAlias = keyAliasName
                keyPassword = signingKeyPassword
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // `./gradlew build` never names a Release task, so guard the release packaging tasks
    // themselves; an unsigned release artifact must be impossible.
    tasks.matching { it.name in setOf("packageRelease", "bundleRelease", "assembleRelease") }.configureEach {
        doFirst {
            if (!hasSigning) throw GradleException(unsignedReleaseMessage)
        }
    }

    testOptions {
        animationsDisabled = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            // Kotlin builtin metadata is only read by kotlin-reflect / scripting.
            excludes += setOf(
                "/kotlin/**",
                "kotlin-tooling-metadata.json",
                "META-INF/*.kotlin_module",
                "META-INF/*.version",
                "META-INF/version-control-info.textproto",
            )
        }
    }

    // Kept at full strength: no checks disabled, no baseline suppression.
    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// The forensic audit unit tests assert the correct behaviour of known bugs, so they fail by
// design. They run only when -PauditTests is passed (the audit workflow does that); the regular
// matrix keeps them out of testDebugUnitTest.
tasks.withType<Test>().configureEach {
    if (!project.hasProperty("auditTests")) {
        filter {
            excludeTestsMatching("dev.openhands.mobile.SurfacePaletteAlphaAuditTest")
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-intents:3.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.4.1")
}
