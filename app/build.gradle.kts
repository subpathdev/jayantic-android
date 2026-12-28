import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The home gateway's and the call service's addresses come from local.properties (git-ignored),
// never from the repo. Without them the app builds and says "not configured" (CI builds that way).
val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

fun localString(name: String): String {
    val value = local.getProperty(name, "").trim()
    require(value.none { it == '"' || it == '\\' }) { "$name must not contain quotes or backslashes" }
    return "\"$value\""
}

android {
    namespace = "de.subpath.jayantic"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "de.subpath.jayantic"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        buildConfigField("String", "GATEWAY_URL", localString("jayantic.gatewayUrl"))
        buildConfigField("String", "CALL_URL", localString("jayantic.callUrl"))

        // AppAuth's RedirectUriReceiverActivity claims this scheme (de.subpath.jayantic:/oauth2redirect).
        manifestPlaceholders["appAuthRedirectScheme"] = "de.subpath.jayantic"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.car.app)
    implementation(libs.androidx.car.app.projected)
    implementation(libs.androidx.core.telecom)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.appauth)
    implementation(libs.androidx.browser)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}
