import org.jetbrains.compose.desktop.application.dsl.TargetFormat
plugins { kotlin("jvm"); kotlin("plugin.compose"); kotlin("plugin.serialization"); id("org.jetbrains.compose") }
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.github.oshi:oshi-core:6.6.5") // processor, memory, disk, network and graphics card readings
    implementation("com.drewnoakes:metadata-extractor:2.19.0")
    testImplementation(kotlin("test"))
}
tasks.test { testLogging { showStandardStreams = true } }
// A build machine makes a second, higher one to test that Splatter can update itself.
val splatterVersion = findProperty("splatterVersion") as String? ?: "1.3.0"
compose.desktop.application {
    mainClass = "kite.desktop.MainKt"
    jvmArgs("-XX:MaxRAMPercentage=45") // a large model needs room for its pictures
    nativeDistributions {
        // Made by get-engine.sh. Without it the app still runs, but cannot build models or splats by itself.
        appResourcesRootDir.set(layout.buildDirectory.dir("engine"))
        targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
        packageName = "Splatter"; packageVersion = splatterVersion
        description = "Turn photos into Gaussian splats, 3D models and maps"; vendor = "Splatter"
        modules("java.net.http", "jdk.httpserver", "jdk.crypto.ec", "jdk.unsupported", "jdk.management", "java.naming", "java.management")
        macOS { bundleID = "com.bethelfairbanks.splatter"; minimumSystemVersion = if (System.getProperty("os.arch") == "aarch64") "15.0" else "13.0"; iconFile.set(project.file("icons/splatter.icns")) }
        // The same upgrade code as when the app was called Kite, so installing Splatter replaces it. Raise packageVersion for each release.
        windows { menu = true; menuGroup = "Splatter"; shortcut = true; perUserInstall = true; upgradeUuid = "6c1f0c1e-7f0e-4c0f-9a56-0f2d6a4e7b11"; iconFile.set(project.file("icons/splatter.ico")) }
        linux { packageName = "splatter"; shortcut = true; menuGroup = "Graphics"; appCategory = "graphics"; iconFile.set(project.file("icons/splatter.png")) }
    }
}

// Packaging drops the permission to run from the built-in tools on Linux and Mac, so put it back before the installer is made.
tasks.matching { it.name == "createDistributable" }.configureEach {
    val from = layout.buildDirectory.dir("engine/common"); val apps = layout.buildDirectory.dir("compose/binaries/main/app")
    doLast { apps.get().asFile.walkTopDown().filter { it.isDirectory && it.name == "resources" && File(it, "engine").isDirectory }.toList().forEach { to ->
        from.get().asFile.walkTopDown().filter { it.isFile && it.canExecute() }.forEach { File(to, it.relativeTo(from.get().asFile).path).setExecutable(true, false) } } }
}
// The Linux installer is otherwise put together separately, which would lose it again.
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().matching { it.name == "packageDeb" }.configureEach {
    dependsOn("createDistributable"); appImage.set(layout.buildDirectory.dir("compose/binaries/main/app/Splatter"))
}
