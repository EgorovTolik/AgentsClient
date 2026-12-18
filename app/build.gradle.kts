plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Локальные дефолты подключения (gitignored local.properties в корне):
//   default.server.url=http://192.168.0.11:3000
//   default.server.token=<authToken сервера>
// Секрет живёт только на машине разработчика и НЕ попадает ни в код, ни в git.
val localProps: Map<String, String> = run {
    val f = rootProject.file("local.properties")
    if (!f.exists()) emptyMap() else f.readLines()
        .filter { it.contains('=') && !it.startsWith("#") }
        .mapNotNull { line ->
            val i = line.indexOf('=')
            line.substring(0, i).trim() to line.substring(i + 1).trim()
        }.toMap()
}

android {
    namespace = "soft.eac.agentsclient"
    compileSdk {
        // Compose BOM 2026.02 (ui-tooling 1.13) требует минимум 37.1
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "soft.eac.agentsclient"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField(
            "String",
            "DEFAULT_SERVER_TOKEN",
            "\"${localProps["default.server.token"] ?: ""}\"",
        )
        // Адрес сервера по умолчанию для prefill connect-экрана; фоллбэк — константа
        // AppSettingsRepository.DEFAULT_SERVER_URL (общий LAN-дефолт владельца).
        buildConfigField(
            "String",
            "DEFAULT_SERVER_URL",
            "\"${localProps["default.server.url"] ?: "http://192.168.0.11:3000"}\"",
        )
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.markdown.renderer)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.markdown.renderer.code)
    implementation(libs.markdown.renderer.coil3)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}