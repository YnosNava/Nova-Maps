import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Le cœur : itinéraires, guidage, transports. Du Kotlin pur, sans Android, réutilisable pour le futur site.
plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
}
