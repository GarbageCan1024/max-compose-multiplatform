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
  - title: 按同意状态请求广告
    details: UMP 同意流程、隐私选项、显式 ATT 操作，以及独立的 MAX／UMP 测试配置。
  - title: 宿主控制展示时机
    details: 可取消预加载、Native 信息流调度、中介诊断与收入回调。
---

SDK 版本 **{{ sdkVersion }}**

先[核对兼容版本](./guide/compatibility.md)并[引入依赖](./guide/installation.md)，然后配置 [Android](./guide/android.md) 和 [iOS](./guide/ios.md) 宿主，在 [commonMain 中初始化](./guide/initialization.md)。

可以从 [Banner](./guide/banner.md) 或[全屏广告](./guide/full-screen.md)开始。使用 [Native 自定义布局](./guide/native-layouts.md)时，素材绑定、点击与曝光由 MAX 原生视图负责。
