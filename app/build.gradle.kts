import java.io.StringReader
import java.util.Properties

val releaseKeystoreText = providers.fileContents(rootProject.layout.projectDirectory.file("keystore.properties"))
    .asText
    .orNull
val releaseKeystore = Properties().apply {
    if (!releaseKeystoreText.isNullOrBlank()) {
        load(StringReader(releaseKeystoreText))
    }
}
val ciKeystorePath = providers.environmentVariable("STET_UPLOAD_KEYSTORE_PATH").orNull
val ciStorePassword = providers.environmentVariable("STET_UPLOAD_STORE_PASSWORD").orNull
val ciKeyAlias = providers.environmentVariable("STET_UPLOAD_KEY_ALIAS").orNull
val ciKeyPassword = providers.environmentVariable("STET_UPLOAD_KEY_PASSWORD").orNull
val ciSigningValues = listOf(
    ciKeystorePath,
    ciStorePassword,
    ciKeyAlias,
    ciKeyPassword,
)
val hasCiSigning = ciSigningValues.all { !it.isNullOrBlank() }
check(ciSigningValues.all { it.isNullOrBlank() } || hasCiSigning) {
    "CI signing requires all four STET_UPLOAD_* environment variables."
}
val releaseVersionCode = providers.gradleProperty("releaseVersionCode").orNull?.let {
    requireNotNull(it.toIntOrNull()) { "releaseVersionCode must be an integer." }
}
val releaseVersionName = providers.gradleProperty("releaseVersionName").orNull?.also {
    require(it.isNotBlank()) { "releaseVersionName must not be blank." }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.gradle.play.publisher)
}

android {
    namespace = "it.rfmariano.stet"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "it.rfmariano.stet"
        minSdk = 26
        targetSdk = 36
        versionCode = releaseVersionCode ?: 1
        versionName = releaseVersionName ?: "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasCiSigning) {
                signingConfig = signingConfigs.create("ciRelease") {
                    storeFile = rootProject.file(requireNotNull(ciKeystorePath))
                    storePassword = requireNotNull(ciStorePassword)
                    keyAlias = requireNotNull(ciKeyAlias)
                    keyPassword = requireNotNull(ciKeyPassword)
                }
            } else if (!releaseKeystoreText.isNullOrBlank()) {
                signingConfig = signingConfigs.create("release") {
                    storeFile = rootProject.file(releaseKeystore.getProperty("storeFile"))
                    storePassword = releaseKeystore.getProperty("storePassword")
                    keyAlias = releaseKeystore.getProperty("keyAlias")
                    keyPassword = releaseKeystore.getProperty("keyPassword")
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = false
        buildConfig = true
        shaders = false
    }

    androidResources {
        noCompress += "fcfg"
        localeFilters += listOf("en", "it", "es")
    }

    bundle {
        language {
            enableSplit = false
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        ignoreTestSources = true
    }
}

kotlin {
    jvmToolchain(21)
}

play {
    useApplicationDefaultCredentials.set(true)
    track.set("internal")
    releaseStatus.set(com.github.triplet.gradle.androidpublisher.ReleaseStatus.COMPLETED)
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)

    implementation(libs.kotlinx.serialization.json)

    implementation(libs.coil.compose)
    implementation(libs.okhttp)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
}
