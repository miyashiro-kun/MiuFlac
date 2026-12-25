pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\.(?i)teamnewpipe.*") } }
    }
}
rootProject.name = "MiuFlac"
include(":app")
