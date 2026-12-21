# App Open

```kotlin
val controller = MaxAds.fullScreen(MaxFormat.AppOpen, startupPlacement)
val coordinator = MaxAppOpenCoordinator(controller)
coordinator.start(appScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) {
    startupOverlayIsVisible()
}
```

在应用级协程中启动协调器。广告展示期间即使应用切到后台，也要保留协调器和控制器，直到收到展示结果。默认通过 Android Activity 生命周期回调或 iOS 通知判断前台状态，也可以传入自定义前台 Flow。

- 每次展示都需要宿主回调批准。设置 `showOnColdStart = true` 可允许冷启动展示。
- 在不宜打断的流程中使用 `setBlocked`。
- 点击抑制默认关闭。调用 `setSkipAfterAdClick(true)` 后，开启期间发生的广告点击会让应用在下次从后台返回时跳过一次展示。可通过 `returnReports` 查看广告位、离开时长与判断结果。
- 所有者结束时调用 `coordinator.stop()` 和 `controller.close()`。
