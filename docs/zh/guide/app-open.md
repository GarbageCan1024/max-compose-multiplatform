# App Open {#app-open}

```kotlin
val controller = MaxAds.fullScreen(MaxFormat.AppOpen, startupPlacement)
val coordinator = MaxAppOpenCoordinator(controller)
coordinator.start(appScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) {
    startupOverlayIsVisible()
}
// When the host no longer owns this coordinator:
// coordinator.stop()
// controller.close()
```

从协程创建并启动协调器，将协调器／控制器保存在跨前后台切换存活的 Scope 中。默认信号观察已安装的 Android Activity 生命周期或 iOS 通知，也可通过重载传入自定义前台 Flow。每次展示仍需宿主回调批准，冷启动展示需显式开启。

不应打断的流程中调用 `setBlocked`。点击抑制默认关闭，`setSkipAfterAdClick(true)` 将开启期间的点击用于抑制一次真实前台返回。`returnReports` 提供广告位、离开时长和判定结果；关闭前切入后台的展示仍会正确结算。所有者结束时停止观察并关闭控制器。
