pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "kite"
include(":core")
// The iPhone build only needs the shared code, so it can skip the Android SDK.
if (System.getenv("KITE_CORE_ONLY") == null) {
    include(":desktop")
    // Building only the computer app does not need the Android SDK either.
    if (System.getenv("KITE_DESKTOP_ONLY") == null) include(":android")
}
