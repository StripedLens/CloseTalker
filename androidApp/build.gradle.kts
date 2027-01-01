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
    compileSdk = 35

    defaultConfig {
        applicationId = "com.closetalker.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-foundation"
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
            isMinifyEnabled = false
            isShrinkResources = false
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

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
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

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
