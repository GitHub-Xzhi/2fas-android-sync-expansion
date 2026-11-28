// SyncX 数据层的独立移植副本：来自 feature/syncx 的纯数据类，只依赖 ktor/coroutines 与宿主类型桩。
// 与主仓库 feature/syncx 保持行为一致；宿主 App 侧由 Hook 装配，模块 App 侧直接实例化使用。
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.twofasapp.syncxhook.syncxcore"
    compileSdk = 37

    defaultConfig {
        minSdk = 28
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
    implementation(project(":hoststubs"))

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("io.ktor:ktor-client-core:3.6.0")
    implementation("io.ktor:ktor-client-okhttp:3.6.0")
    implementation("com.jakewharton.timber:timber:5.0.1")
    // SyncxConfigStore 用 EncryptedSharedPreferences 保存凭据。
    implementation("androidx.security:security-crypto:1.1.0")
}
