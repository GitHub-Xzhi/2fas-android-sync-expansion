pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        // Xposed API 构件历史上发布在 JCenter，官方镜像已下线，这里走阿里云镜像兜底。
        maven { url = uri("https://maven.aliyun.com/repository/jcenter") }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://maven.aliyun.com/repository/jcenter") }
    }
}

rootProject.name = "2fas-syncxhook"

include(":app")
include(":hoststubs")
include(":syncx-core")
