import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Clé de signature, jamais versionnée. Sans elle, la version « release » est signée par la clé de débogage.
val keystore = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "fr.ynosnava.nova"
    compileSdk = 37

    defaultConfig {
        applicationId = "fr.ynosnava.nova"
        minSdk = 29
        targetSdk = 36
        versionCode = project.findProperty("novaVersionCode")?.toString()?.toInt() ?: 1
        versionName = project.findProperty("novaVersionName")?.toString() ?: "0.1.0-dev"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (keystore.getProperty("storeFile") != null) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // L'émulateur demande x86_64 : -PnovaAbi=x86_64.
            ndk { abiFilters += project.findProperty("novaAbi")?.toString() ?: "arm64-v8a" }
        }
        debug { applicationIdSuffix = ".dev"; ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    lint { checkReleaseBuilds = false }
}

tasks.withType<KotlinJvmCompile>().configureEach { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.core.ktx)
    implementation(libs.maplibre)
    implementation(libs.car.app)
    implementation(libs.car.app.projected)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.core)
    androidTestImplementation(libs.test.ext)
}
