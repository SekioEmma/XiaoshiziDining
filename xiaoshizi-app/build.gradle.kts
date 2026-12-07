import com.android.build.api.dsl.LibraryExtension
import groovy.json.JsonOutput
import java.net.URI
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose)
}

val backendUrl = providers.gradleProperty("xiaoshiziBackendBaseUrl").orNull.orEmpty().trim()
val shrinkDebug = providers.gradleProperty("xiaoshiziShrinkDebug").map(String::toBoolean).orElse(false)
val emulatorBackendUrl = "http://10.0.2.2:8081"
val localBackendHosts = setOf("10.0.2.2", "127.0.0.1", "localhost")

if (backendUrl.isNotEmpty()) {
    val endpoint = runCatching { URI(backendUrl) }.getOrNull()
    val host = endpoint?.host
    require(
        endpoint != null && host != null &&
            (endpoint.scheme == "https" || (endpoint.scheme == "http" && host in localBackendHosts)) &&
            endpoint.rawUserInfo == null && endpoint.rawQuery == null && endpoint.rawFragment == null &&
            endpoint.rawPath.orEmpty() in setOf("", "/"),
    ) {
        "xiaoshiziBackendBaseUrl must be an HTTPS origin or a debug-only local HTTP origin."
    }
}

android {
    namespace = "com.upcpocket.xiaoshizi"
    compileSdk = 36

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = "com.upcpocket.xiaoshizi"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            if (shrinkDebug.get()) {
                isDebuggable = false
                isMinifyEnabled = true
                isShrinkResources = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            }
            buildConfigField("String", "BACKEND_BASE_URL", JsonOutput.toJson(backendUrl.ifEmpty { emulatorBackendUrl }))
        }
        release {
            val httpsUrl = backendUrl.takeIf { it.startsWith("https://") }.orEmpty()
            buildConfigField("String", "BACKEND_BASE_URL", JsonOutput.toJson(httpsUrl))
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

subprojects {
    pluginManager.withPlugin("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileSdk = 36
            defaultConfig.minSdk = 31
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions.unitTests.isIncludeAndroidResources = true
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.plugin.compose") {
        extensions.configure<LibraryExtension> {
            buildFeatures.compose = true
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.android") {
        extensions.configure<KotlinAndroidProjectExtension> {
            compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
        }
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:xiaoshizi-auth"))
    implementation(project(":feature:foodreview"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
}
