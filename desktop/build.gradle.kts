import org.jetbrains.compose.desktop.application.dsl.TargetFormat
plugins { kotlin("jvm"); kotlin("plugin.compose"); kotlin("plugin.serialization"); id("org.jetbrains.compose") }
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.drewnoakes:metadata-extractor:2.19.0")
    testImplementation(kotlin("test"))
}
tasks.test { testLogging { showStandardStreams = true } }
compose.desktop.application {
    mainClass = "kite.desktop.MainKt"
    jvmArgs("-Xmx2g")
    nativeDistributions {
        targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
        packageName = "Kite"; packageVersion = "1.0.0"
        description = "Plan drone maps and build 3D models"; vendor = "Kite"
        modules("java.net.http", "jdk.httpserver", "jdk.crypto.ec", "jdk.unsupported", "java.naming")
        macOS { bundleID = "com.bethelfairbanks.kite.desktop"; iconFile.set(project.file("icons/kite.icns")) }
        windows { menu = true; shortcut = true; perUserInstall = true; upgradeUuid = "6c1f0c1e-7f0e-4c0f-9a56-0f2d6a4e7b11"; iconFile.set(project.file("icons/kite.ico")) }
        linux { packageName = "kite-desktop"; iconFile.set(project.file("icons/kite.png")) }
    }
}
