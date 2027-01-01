import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
     // alias(libs.plugins.google.gms.google.services)
    // alias(libs.plugins.google.gms.google.services)
}

val liveBackendUrl = providers.gradleProperty("arriveSafeBackendUrl").orElse("")
val liveBackendPins = providers.gradleProperty("arriveSafeBackendPins").orElse("")
val photonUrl = providers.gradleProperty("arriveSafePhotonUrl").orElse("").get().trimEnd('/')
val routingUrl = providers.gradleProperty("arriveSafeRoutingUrl").orElse("").get().trimEnd('/')

fun validateMapOrigin(value: String, property: String) {
    if (value.isEmpty()) return
    val uri = URI(value)
    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
        uri.rawPath.isEmpty() && uri.query == null && uri.fragment == null
    ) { "$property must be an HTTPS origin without credentials, path, query, or fragment." }
}

validateMapOrigin(photonUrl, "arriveSafePhotonUrl")
validateMapOrigin(routingUrl, "arriveSafeRoutingUrl")

android {
    namespace = "com.example.myapplication"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.example.myapplication"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        val backendUrl = liveBackendUrl.get()
        if (backendUrl.isNotEmpty()) {
            val uri = URI(backendUrl)
            require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
                uri.query == null && uri.fragment == null && uri.path in listOf("", "/")) {
                "arriveSafeBackendUrl must be an HTTPS origin without credentials, path, query or fragment."
            }
        }
        val pins = liveBackendPins.get()
        require(pins.isEmpty() || (backendUrl.isNotEmpty() && pins.split(",").let { values ->
            values.distinct().size >= 2 && values.all { it.matches(Regex("""sha256/[A-Za-z0-9+/]{43}=""")) }
        })) { "arriveSafeBackendPins requires an HTTPS backend and at least two distinct SHA-256 SPKI pins." }
        buildConfigField("String", "LIVE_BACKEND_URL", "\"${backendUrl.trimEnd('/')}\"")
        buildConfigField("String", "LIVE_BACKEND_PINS", "\"$pins\"")
        buildConfigField("String", "PHOTON_URL", "\"$photonUrl\"")
        buildConfigField("String", "ROUTING_URL", "\"$routingUrl\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            buildConfigField("String", "PHOTON_URL", "\"${photonUrl.ifEmpty { "https://photon.komoot.io" }}\"")
            buildConfigField("String", "ROUTING_URL", "\"${routingUrl.ifEmpty { "https://routing.openstreetmap.de" }}\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    testOptions {
        unitTests.all {
            it.maxHeapSize = "192m"
            it.jvmArgs("-XX:+UseSerialGC")
            it.maxParallelForks = 1
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.play.services.location)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0")
    testImplementation(libs.junit)
    testImplementation("org.json:json:20090211")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
