---
layout: home
hero:
  name: MAX CMP
  text: 面向 KMP 的 AppLovin MAX SDK
  tagline: 通过 Kotlin／Compose Multiplatform 共享 API，在 Android 与 iOS 中接入广告。
  actions:
    - theme: brand
      text: 开始接入
      link: /zh/guide/installation
    - theme: alt
      text: Native 自定义布局
      link: /zh/guide/native-layouts
features:
  - title: 一套共享 API
    details: 在 commonMain 中管理 Banner、插屏、激励、App Open 和 Native 广告位。
  - title: 先同意，再请求广告
    details: UMP 启动门控、隐私选项、显式 ATT 操作，以及独立的 MAX／UMP 测试配置。
  - title: 宿主控制展示时机
    details: 可取消预加载、Native 信息流调度、中介诊断与收入回调。
---

当前 SDK 与 iOS Gradle 插件版本：**{{ sdkVersion }}**。

本 SDK **仅面向 Kotlin Multiplatform 项目**。在共享模块的 `commonMain` 中引入，由 Android 与 iOS 宿主接入该模块。Native 素材绑定、点击与曝光跟踪仍由 MAX 原生视图负责。

从[引入依赖](./guide/installation)开始，完成 [Android](./guide/android) 与 [iOS／SPM](./guide/ios)配置，再[统一初始化](./guide/initialization)。编译器与原生 SDK 版本见[兼容版本](./guide/compatibility)，真机验收要求见 [MAX 能力与限制](./guide/limitations)。
