import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val relayLocal =
    Properties().apply {
        val config = rootProject.file("local.properties")
        if (config.isFile) config.inputStream().use { load(it) }
    }

android {
    namespace = "xyz.her3.enco"
    compileSdk = 37

    defaultConfig {
        applicationId = "xyz.her3.enco"
        minSdk = 30
        targetSdk = 36
        val defaultRelay = relayLocal.getProperty("relayDefaultAddress", "")
        val legacyHost = relayLocal.getProperty("relayLegacyHost", "")
        require(defaultRelay.matches(Regex("[a-zA-Z0-9.:/\\[\\]-]*")))
        require(legacyHost.matches(Regex("[a-zA-Z0-9.-]*")))
        buildConfigField("String", "RELAY_DEFAULT_ADDRESS", "\"$defaultRelay\"")
        buildConfigField("String", "RELAY_LEGACY_HOST", "\"$legacyHost\"")
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":agent-core"))
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.markdown.renderer)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.zxing.scanner)
    implementation(libs.htmlcleaner) {
        exclude(group = "org.jdom", module = "jdom2")
    }
    implementation(libs.pdfbox.android)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.hiddenapibypass)
    implementation(libs.wireless.adb)
    implementation(libs.wireless.adb.certificate)
    implementation(libs.sherpa.onnx) {
        artifact {
            type = "aar"
            extension = "aar"
        }
    }

    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
}
