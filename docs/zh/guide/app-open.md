# App Open

```kotlin
val controller = MaxAds.fullScreen(MaxFormat.AppOpen, startupPlacement)
val coordinator = MaxAppOpenCoordinator(controller)
coordinator.start(appScope, MaxAppOpenLifecycleOptions(showOnColdStart = true)) {
    startupOverlayIsVisible()
}
```

在应用级协程中启动协调器。广告展示期间即使应用切到后台，也要保留协调器和控制器，直到收到展示结果。默认通过 Android Activity 生命周期回调或 iOS 通知判断前台状态。也可以传入自定义前台 Flow，该事件流结束时，协调器会停止监听请求许可的变化。

- 每次展示都需要宿主回调批准。设置 `showOnColdStart = true` 可允许冷启动展示。
- 默认开启 `preloadOnStart`。如果隐私表单清空了开屏缓存，恢复请求许可后，协调器会在前台补载。补载本身不会弹出广告，也不会再次触发冷启动展示。
- 在不宜打断的流程中使用 `setBlocked`。
- 当 `reloadOnReturn = true` 时，热启动广告正常关闭后可以补载。展示期间调用 `cancelPreload()` 会阻止本次补载。展示失败或展示超时也会跳过补载，宿主随后可手动预加载。若内置控制器同时开启 `reloadAfterDisplay`，正常关闭后只补载一次，并沿用当前请求的适配器参数。
- 注入控制器时，通过 `MaxAppOpenEnvironment` 提供实时的 `requestPermission` 和 `anotherAdShowing`。手动冷启动会在加载前和展示前检查这两个状态。调用 `showAtColdStart` 会消耗本次冷启动机会，请等到获得请求许可后再调用。
- 点击抑制默认关闭。调用 `setSkipAfterAdClick(true)` 后，开启期间发生的广告点击会让应用在下次从后台返回时跳过一次展示。可通过 `returnReports` 查看广告位、离开时长与判断结果。
- 若 `start()` 在返回前被取消，本次启动不会留下前台监听。使用内置控制器时，取消等待 `evaluateReturn` 的协程不会中断已展示的广告。冷却时间从原生关闭回调开始计算，展示失败不会触发冷却。
- 所有者结束时，在 `finally` 中调用 `coordinator.stop()` 和 `controller.close()`，协程取消后也可完成清理。
