pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "kite"
include(":core")
// The iPhone build only needs the shared code, so it can skip the Android SDK.
if (System.getenv("KITE_CORE_ONLY") == null) include(":android")
