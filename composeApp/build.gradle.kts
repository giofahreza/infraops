plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.android.application)
}

val releaseStorePath = providers.environmentVariable("INFRAOPS_ANDROID_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("INFRAOPS_ANDROID_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("INFRAOPS_ANDROID_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("INFRAOPS_ANDROID_KEY_PASSWORD").orNull
val releaseSigningValues = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
)
val releaseSigningConfigured = releaseSigningValues.all { !it.isNullOrBlank() }
val releaseSigningRequired = providers.gradleProperty("infraops.release.requireSigning").orNull == "true"
val androidAbis = providers.gradleProperty("infraops.android.abis")
    .orNull
    ?.split(',')
    ?.map(String::trim)
    ?.filter(String::isNotBlank)
    ?.takeIf { it.isNotEmpty() }
    ?: listOf("arm64-v8a")

if (releaseSigningValues.any { !it.isNullOrBlank() } && !releaseSigningConfigured) {
    error(
        "Android release signing needs INFRAOPS_ANDROID_KEYSTORE_PATH, " +
            "INFRAOPS_ANDROID_KEYSTORE_PASSWORD, INFRAOPS_ANDROID_KEY_ALIAS, and " +
            "INFRAOPS_ANDROID_KEY_PASSWORD together.",
    )
}
if (releaseSigningRequired && !releaseSigningConfigured) {
    error(
        "This release requires Android signing. Configure INFRAOPS_ANDROID_KEYSTORE_PATH, " +
            "INFRAOPS_ANDROID_KEYSTORE_PASSWORD, INFRAOPS_ANDROID_KEY_ALIAS, and " +
            "INFRAOPS_ANDROID_KEY_PASSWORD.",
    )
}

kotlin {
    androidTarget()
    listOf(iosArm64(), iosSimulatorArm64()).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "InfraOpsApp"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared"))
            implementation(libs.kotlinx.serialization.json)
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
        }
    }
}

android {
    namespace = "dev.infraops.app"
    compileSdk = 36
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "dev.infraops.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 106
        versionName = "0.1.105"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include(*androidAbis.toTypedArray())
            isUniversalApk = false
        }
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(requireNotNull(releaseStorePath))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}
