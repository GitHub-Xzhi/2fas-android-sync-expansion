// 与上游 6.1.0 保持同一工具链，避免 Kotlin/Compose 产物在宿主进程中出现二进制不兼容。
// Kotlin Gradle Plugin 挂到 buildscript classpath，与上游构建方式一致（AGP 9 内置 Kotlin 支持）。
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    }
}

plugins {
    id("com.android.application") version "9.4.1" apply false
    id("com.android.library") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.20" apply false
}

tasks.register("clean", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}
