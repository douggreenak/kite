import java.util.Properties
plugins { id("com.android.application"); kotlin("android"); kotlin("plugin.compose") }

val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load) }

android {
    namespace = "kite.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.douggreenak.kite"
        minSdk = 26
        targetSdk = 34 // the newest Android that DJI's final V4 SDK was adapted for
        versionCode = 9
        versionName = "1.3.0"
    }
    // Release builds are signed only where the key is available. See docs/development.md.
    val keystore = System.getenv("KITE_KEYSTORE")
    if (keystore != null) signingConfigs.create("release") { storeFile = file(keystore); storePassword = System.getenv("KITE_KEYSTORE_PASS"); keyAlias = "kite"; keyPassword = System.getenv("KITE_KEYSTORE_PASS") }
    buildTypes { release { signingConfig = signingConfigs.findByName("release") } }
    flavorDimensions += "drone"
    productFlavors {
        create("dji") {
            // The key never goes in the repository. Set djiKey in local.properties, or DJI_KEY_ANDROID.
            manifestPlaceholders["djiKey"] = local.getProperty("djiKey") ?: System.getenv("DJI_KEY_ANDROID") ?: ""
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
        create("demo") { applicationIdSuffix = ".demo"; versionNameSuffix = "-demo" }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // DJI's libraries check themselves and fail if stripped.
            keepDebugSymbols += "**/*.so"
        }
        resources.excludes += listOf("META-INF/rxjava.properties", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module")
    }
    defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("org.maplibre.gl:android-sdk:12.3.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    "djiImplementation"("com.dji:dji-sdk:4.18") { exclude(module = "library-anti-distortion") }
    "djiCompileOnly"("com.dji:dji-sdk-provided:4.18")
    "djiImplementation"("androidx.appcompat:appcompat:1.7.1")
    "djiImplementation"("androidx.constraintlayout:constraintlayout:2.2.1")
    "djiImplementation"("androidx.multidex:multidex:2.0.1")
}
