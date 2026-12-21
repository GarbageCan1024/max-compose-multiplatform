# 引入依赖 {#installation}

在 KMP 工程中配置仓库并添加依赖：

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

```kotlin
// Your shared module's build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("dev.garbage.max.cmp:max-cmp-compose:{{ sdkVersion }}")
    }
}
```

`max-cmp-compose` 已包含 `max-cmp-core`。不使用 Compose 的 KMP 项目，可在 `commonMain` 中改为依赖 `dev.garbage.max.cmp:max-cmp-core:{{ sdkVersion }}`。

**iOS 首次接入**：已有静态共享 Framework 和 Xcode 直接集成的项目，在工程根目录执行一次以下命令。根据项目替换 Xcode 工程路径和共享模块名。

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Kotlin 会生成 `KotlinMultiplatformLinkedPackage/` 并更新 Xcode 工程。将两者与 SwiftPM 锁文件一并提交。应用和 Kotlin/Native 测试会自动引入 SDK 指定版本的 MAX 和 UMP。请继续完成 [iOS 宿主配置](./ios)，包括 UMP 应用 ID 和按需选择的中介适配器。

源码构建环境与 PR 检查见[贡献指南（英文）](https://github.com/GarbageCan1024/max-compose-multiplatform/blob/master/CONTRIBUTING.md)。
