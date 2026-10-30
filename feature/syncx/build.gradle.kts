plugins {
    alias(libs.plugins.twofasAndroidLibrary)
    alias(libs.plugins.twofasCompose)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.twofasLint)
}

android {
    // 扩展模块独立命名空间，资源 R 类也归到 feature.syncx 下。
    namespace = "com.twofasapp.feature.syncx"

    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    // 只依赖上游已有模块，不额外引入 AWS SDK。
    implementation(project(":core:common"))
    implementation(project(":core:android"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:locale"))
    implementation(project(":data:cloud"))
    implementation(project(":data:services"))

    implementation(libs.bundles.compose)
    implementation(libs.bundles.viewModel)
    // Ktor 负责 WebDAV/S3 请求，security-crypto 负责保存服务端凭据。
    implementation(libs.kotlinCoroutines)
    implementation(libs.kotlinSerialization)
    implementation(libs.ktorCore)
    implementation(libs.ktorOkhttp)
    implementation(libs.securityCrypto)
    implementation(libs.timber)

    // SigV4 和配置逻辑用 JVM 单测验证。
    testImplementation("junit:junit:4.13.2")
}
