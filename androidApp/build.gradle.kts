import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.composeCompiler)
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun signingProp(propKey: String, envKey: String): String? =
    keystoreProperties.getProperty(propKey)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingProp("storeFile", "CLOSETALKER_KEYSTORE_PATH")
val releaseStorePassword = signingProp("storePassword", "CLOSETALKER_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingProp("keyAlias", "CLOSETALKER_KEY_ALIAS")
val releaseKeyPassword = signingProp("keyPassword", "CLOSETALKER_KEY_PASSWORD")
val resolvedReleaseStoreFile = releaseStoreFile?.let { rootProject.file(it) }
val hasAllReleaseSigningProps = !releaseStoreFile.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()
val hasValidReleaseKeystore = resolvedReleaseStoreFile?.isFile == true
val hasReleaseSigning = hasAllReleaseSigningProps && hasValidReleaseKeystore

val allowUnsignedRelease =
    (providers.gradleProperty("allowUnsignedRelease").orNull?.equals("true", ignoreCase = true) == true) ||
        (System.getenv("CLOSETALKER_ALLOW_UNSIGNED_RELEASE")?.equals("true", ignoreCase = true) == true)

fun versionProp(propKey: String, envKey: String): String? =
    providers.gradleProperty(propKey).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv(envKey)?.trim()?.takeIf { it.isNotEmpty() }

val rawVersionNameOverride = versionProp("versionName", "CLOSETALKER_VERSION_NAME")
val rawVersionCodeOverride = versionProp("versionCode", "CLOSETALKER_VERSION_CODE")

val semverPattern = Regex("^v?(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(?:-[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$")

val resolvedVersionName = rawVersionNameOverride?.let { raw ->
    if (raw.startsWith("v") && semverPattern.matches(raw)) raw.removePrefix("v") else raw
} ?: "0.1.0-foundation"

val resolvedVersionCode = when {
    rawVersionCodeOverride != null -> {
        val parsed = rawVersionCodeOverride.toIntOrNull()
        if (parsed == null || parsed <= 0) {
            throw GradleException(
                "Invalid versionCode '$rawVersionCodeOverride': must be a positive integer.",
            )
        }
        parsed
    }
    rawVersionNameOverride != null -> {
        val match = semverPattern.matchEntire(resolvedVersionName)
            ?: throw GradleException(
                "Cannot derive versionCode from non-semver versionName '$resolvedVersionName'. " +
                    "Use semantic versioning (e.g. 0.1.0 or 1.2.3-rc.1) or pass -PversionCode=<positive-int>.",
            )
        val major = match.groupValues[1].toIntOrNull()
            ?: throw GradleException("Major version out of Int range in '$resolvedVersionName'.")
        val minor = match.groupValues[2].toIntOrNull()
            ?: throw GradleException("Minor version out of Int range in '$resolvedVersionName'.")
        val patch = match.groupValues[3].toIntOrNull()
            ?: throw GradleException("Patch version out of Int range in '$resolvedVersionName'.")
        if (major > 209999 || minor > 99 || patch > 99) {
            throw GradleException(
                "Cannot derive versionCode from '$resolvedVersionName' (requires major <= 209999, minor <= 99, patch <= 99). " +
                    "Pass -PversionCode=<positive-int> explicitly.",
            )
        }
        val derived = major * 10000 + minor * 100 + patch
        if (derived <= 0) {
            throw GradleException(
                "Derived versionCode from '$resolvedVersionName' must be >= 1. " +
                    "Use a version > 0.0.0 or pass -PversionCode=<positive-int> explicitly.",
            )
        }
        derived
    }
    else -> 1
}

val missingReleaseSigningProps = buildList {
    if (releaseStoreFile.isNullOrBlank()) add("storeFile / CLOSETALKER_KEYSTORE_PATH")
    if (releaseStorePassword.isNullOrBlank()) add("storePassword / CLOSETALKER_KEYSTORE_PASSWORD")
    if (releaseKeyAlias.isNullOrBlank()) add("keyAlias / CLOSETALKER_KEY_ALIAS")
    if (releaseKeyPassword.isNullOrBlank()) add("keyPassword / CLOSETALKER_KEY_PASSWORD")
}
val missingReleaseKeystorePath = if (!releaseStoreFile.isNullOrBlank() && !hasValidReleaseKeystore) {
    resolvedReleaseStoreFile?.absolutePath
} else {
    null
}

android {
    namespace = "com.closetalker.android"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.closetalker.android"
        minSdk = 26
        targetSdk = 35
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
    }

    // Produce a self-contained universal APK for offline sideloading (no ABI splits).
    splits {
        abi {
            isEnable = false
        }
    }

    // Omit Google Play dependency metadata block for deterministic offline APKs.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = resolvedReleaseStoreFile!!
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

val verifyReleaseSigningConfig by tasks.registering {
    group = "verification"
    description = "Fails closed when release signing credentials or the keystore file are missing."
    doLast {
        if (!hasReleaseSigning && !allowUnsignedRelease) {
            val details = buildString {
                if (missingReleaseSigningProps.isNotEmpty()) {
                    append("Missing release signing properties: ${missingReleaseSigningProps.joinToString(", ")}. ")
                }
                if (missingReleaseKeystorePath != null) {
                    append("Release keystore file does not exist or is not a regular file: $missingReleaseKeystorePath. ")
                }
            }
            throw GradleException(
                "Release signing is required. $details" +
                    "Configure keystore.properties or CLOSETALKER_KEYSTORE_* environment variables, " +
                    "or explicitly opt in to unsigned release builds with -PallowUnsignedRelease=true " +
                    "or CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true.",
            )
        }
    }
}

tasks.matching { task ->
    task.name in setOf(
        "preReleaseBuild",
        "packageRelease",
        "assembleRelease",
        "bundleRelease",
        "packageReleaseBundle",
    )
}.configureEach {
    dependsOn(verifyReleaseSigningConfig)
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)

    // In-app QR scanner. Both run on the device, without Google Play services.
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
