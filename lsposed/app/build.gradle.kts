import java.io.FileInputStream
import java.util.Properties

// LSPosed 模块 App：com.twofasapp.syncxhook。
// 既安装为普通 App（配置界面 + 配置共享 Provider），也由 LSPosed 注入官方 2FAS 进程执行 Hook。
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// 签名材料与主仓库 syncx 构建共用一套：lsposed/config/config.properties + 对应 jks（已 gitignore）。
val signingPropertiesFile = rootProject.file("config/config.properties")
val signingProperties = Properties()
if (signingPropertiesFile.isFile) {
    val input = FileInputStream(signingPropertiesFile)
    signingProperties.load(input)
    input.close()
}
val hasSigning = signingProperties.isNotEmpty()

android {
    namespace = "com.twofasapp.syncxhook"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.twofasapp.syncxhook"
        minSdk = 28
        targetSdk = 34
        versionCode = 1
        versionName = "6.1.0"
    }

    signingConfigs {
        create("release") {
            if (hasSigning) {
                storeFile = rootProject.file(
                    "config/${signingProperties.getProperty("releaseUpload.storeFile", "release_upload.jks")}",
                )
                storePassword = signingProperties.getProperty("releaseUpload.storePassword")
                keyAlias = signingProperties.getProperty("releaseUpload.keyAlias")
                keyPassword = signingProperties.getProperty("releaseUpload.keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            if (hasSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(project(":syncx-core"))
    implementation(project(":hoststubs"))

    // Xposed API 由 LSPosed 在宿主进程中提供，模块 App 进程不使用。
    compileOnly("de.robv.android.xposed:api:82")
    // Koin 只在 Hook 装配路径使用，运行时复用宿主进程的 Koin。
    compileOnly("io.insert-koin:koin-android:4.2.2")

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("io.ktor:ktor-client-core:3.6.0")
    implementation("io.ktor:ktor-client-okhttp:3.6.0")
    implementation("com.jakewharton.timber:timber:5.0.1")
    implementation("androidx.security:security-crypto:1.1.0")
}
