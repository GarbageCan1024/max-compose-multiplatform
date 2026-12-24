---
layout: home
hero:
  name: MAX CMP
  text: 面向 KMP 的 AppLovin MAX SDK
  tagline: 在 commonMain 管理 Android 和 iOS 广告，使用 Compose 展示 Banner 和 Native 广告。
  actions:
    - theme: brand
      text: 开始接入
      link: /zh/guide/installation
    - theme: alt
      text: Native 自定义布局
      link: /zh/guide/native-layouts
features:
  - title: 多种广告格式
    details: 支持 Banner、插屏、激励、开屏和 Native 广告。
  - title: 按同意状态请求广告
    details: 通过 UMP 收集同意，按需提供隐私设置入口并申请 iOS 跟踪授权。
  - title: 预加载与广告收入
    details: 按需预加载广告，自行选择展示时机，跟踪每次曝光带来的收入。
---

SDK 版本 **{{ sdkVersion }}**

1. [核对兼容版本](./guide/compatibility.md)，在共享模块中[引入依赖](./guide/installation.md)。
2. 配置 [Android](./guide/android.md) 或 [iOS](./guide/ios.md) 宿主，填写[广告位 ID](./guide/placements.md)。
3. 在[初始化 MAX](./guide/initialization.md) 前配置[隐私同意流程](./guide/consent.md)和 [MAX 测试设备](./guide/consent.md#测试-max-广告)。
4. 展示 [Banner](./guide/banner.md) 或[全屏广告](./guide/full-screen.md)。

没有 MAX SDK Key 时，可以先[离线预览 Native 布局](./guide/native-layouts.md#离线预览)。
