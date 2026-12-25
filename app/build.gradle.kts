import java.net.URI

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
        versionCode = 3
        versionName = "1.2"
    }
    buildFeatures { compose = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
}

// downloads the Apollo model once, so it ships inside the APK
val modelFile = file("src/main/assets/restore.onnx")
val fetchModel by tasks.registering {
    onlyIf { !modelFile.exists() }
    doLast {
        modelFile.parentFile.mkdirs()
        val part = file("build/restore.part").apply { parentFile.mkdirs() }
        URI("https://huggingface.co/aruiki/stemstudio-models/resolve/main/restore/apollo.onnx")
            .toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        check(part.renameTo(modelFile))
    }
}
tasks.named("preBuild") { dependsOn(fetchModel) }
