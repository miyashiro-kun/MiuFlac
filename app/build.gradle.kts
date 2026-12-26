import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.ian.miuflac"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.ian.miuflac"
        minSdk = 26
        targetSdk = 35
        // set by the GitHub workflows; the fallback is for local builds
        versionCode = System.getenv("VERSION_CODE")?.toInt() ?: 11
        versionName = System.getenv("VERSION_NAME") ?: "1.10"
        buildConfigField("String", "REPO", "\"${System.getenv("GITHUB_REPOSITORY") ?: ""}\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    compileOptions { isCoreLibraryDesugaringEnabled = true; sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    // YouTube links; raise this version when YouTube changes and downloads stop working
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.2")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
}

// downloads the LAME source once and checks it before unpacking
val fetchLame by tasks.registering {
    onlyIf { !file("src/main/cpp/lame-3.100").exists() }
    doLast {
        val part = file("build/lame.tar.gz").apply { parentFile.mkdirs() }
        URI("https://downloads.sourceforge.net/project/lame/lame/3.100/lame-3.100.tar.gz")
            .toURL().openStream().use { i -> part.outputStream().use { i.copyTo(it) } }
        val hash = MessageDigest.getInstance("SHA-256").digest(part.readBytes()).joinToString("") { "%02x".format(it) }
        check(hash == "ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e") { "LAME checksum mismatch: $hash" }
        copy { from(tarTree(resources.gzip(part))); into("src/main/cpp") }
    }
}
tasks.configureEach { if (name == "preBuild" || name.startsWith("configureCMake")) dependsOn(fetchLame) }
