import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The home gateway's and the call service's addresses come from local.properties (git-ignored) or,
// for releases, from the environment; never from the repo. Without them the app builds and says
// "not configured" (CI builds pull requests that way).
val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

fun env(name: String): String? = providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }

fun localString(name: String, environment: String): String {
    val value = (env(environment) ?: local.getProperty(name, "")).trim()
    require(value.none { it == '"' || it == '\\' }) { "$name must not contain quotes or backslashes" }
    return "\"$value\""
}

// The release pipeline sets JAYANTIC_VERSION; versionCode follows from it, so a newer release
// always installs over an older one. Local builds are "0.0.0-dev" with versionCode 1.
fun versionCodeOf(version: String): Int {
    val match = requireNotNull(Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})""").matchEntire(version)) {
        "JAYANTIC_VERSION must be MAJOR.MINOR.PATCH with parts up to 999, got '$version'"
    }
    val (major, minor, patch) = match.destructured
    val code = major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt()
    require(code > 0) { "JAYANTIC_VERSION must be above 0.0.0" }
    return code
}

val releaseVersion = env("JAYANTIC_VERSION")

// The release key exists only outside the repo (GitHub Actions secrets and its backup). Without
// JAYANTIC_KEYSTORE_FILE the release APK is built unsigned.
val releaseKeystore = env("JAYANTIC_KEYSTORE_FILE")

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
        versionCode = releaseVersion?.let(::versionCodeOf) ?: 1
        versionName = releaseVersion ?: "0.0.0-dev"

        buildConfigField("String", "GATEWAY_URL", localString("jayantic.gatewayUrl", "JAYANTIC_GATEWAY_URL"))
        buildConfigField("String", "CALL_URL", localString("jayantic.callUrl", "JAYANTIC_CALL_URL"))

        // AppAuth's RedirectUriReceiverActivity claims this scheme (de.subpath.jayantic:/oauth2redirect).
        manifestPlaceholders["appAuthRedirectScheme"] = "de.subpath.jayantic"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                val password = requireNotNull(env("JAYANTIC_KEYSTORE_PASSWORD")) {
                    "JAYANTIC_KEYSTORE_PASSWORD is required with JAYANTIC_KEYSTORE_FILE"
                }
                storeFile = file(releaseKeystore)
                storePassword = password
                keyAlias = env("JAYANTIC_KEY_ALIAS") ?: "jayantic"
                // A PKCS12 keystore has one password for the store and the key.
                keyPassword = password
            }
        }
    }

    buildTypes {
        release {
            // No R8: the app is small and open source, and shrinking could break it only at runtime.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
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
