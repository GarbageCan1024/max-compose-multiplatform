package dev.garbage.max.cmp

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

public data class MaxAppOpenPolicy(
    public val minimumBackground: Duration = 30.seconds,
    public val cooldown: Duration = 2.minutes,
    public val loadingWindow: Duration = 2.seconds,
) {
    init {
        require(listOf(minimumBackground, cooldown, loadingWindow).all { it.isFinite() && !it.isNegative() })
    }
}

public sealed interface MaxAppOpenReturn {
    public data object NoBackgroundSession : MaxAppOpenReturn
    public data object AwayTooShort : MaxAppOpenReturn
    public data object ReturnedFromAdClick : MaxAppOpenReturn
    public data object Blocked : MaxAppOpenReturn
    public data object SdkNotReady : MaxAppOpenReturn
    public data object AnotherAdShowing : MaxAppOpenReturn
    public data object NoAdLoaded : MaxAppOpenReturn
    public data class CoolingDown(public val remaining: Duration) : MaxAppOpenReturn
    public data class Attempted(public val showResult: MaxShowResult) : MaxAppOpenReturn
}

/** One settled foreground return, correlated with the placement and the measured time away. */
public data class MaxAppOpenReturnReport(
    public val placementId: String,
    public val awayFor: Duration?,
    public val outcome: MaxAppOpenReturn,
    public val initialization: MaxInitializationState,
)

public data class MaxAppOpenLifecycleOptions(
    public val preloadOnStart: Boolean = true,
    public val reloadOnReturn: Boolean = true,
    public val showOnColdStart: Boolean = false,
)

/** Main-thread admission and process click sequence, injectable without a MAX SDK instance. */
public interface MaxAppOpenEnvironment {
    public val dispatcher: kotlinx.coroutines.CoroutineDispatcher
    public val foreground: Flow<Boolean>
    public val initialization: MaxInitializationState
    public val requestPermission: kotlinx.coroutines.flow.StateFlow<Boolean>
    public val anotherAdShowing: Boolean
    /** Increment synchronously for every ad click, regardless of format or placement. */
    public val clickSequence: Long
    public fun markNow(): TimeMark = TimeSource.Monotonic.markNow()
}

/** Coordinates cold and warm App Open opportunities while the host's loading UI is still visible. */
public class MaxAppOpenCoordinator(
    private val controller: MaxFullScreenControl,
    public val placementId: String,
    private val environment: MaxAppOpenEnvironment,
    private val policy: MaxAppOpenPolicy = MaxAppOpenPolicy(),
) {
    public constructor(controller: MaxFullScreenAd, policy: MaxAppOpenPolicy = MaxAppOpenPolicy()) :
        this(controller, controller.placementId, controller.appOpenEnvironment, policy) {
        require(controller.requestedFormat == MaxFormat.AppOpen)
    }

    private val returnEvents = MutableSharedFlow<MaxAppOpenReturn>(extraBufferCapacity = 16)
    public val returns: SharedFlow<MaxAppOpenReturn> = returnEvents.asSharedFlow()
    private val reportEvents = MutableSharedFlow<MaxAppOpenReturnReport>(extraBufferCapacity = 16)
    public val returnReports: SharedFlow<MaxAppOpenReturnReport> = reportEvents.asSharedFlow()
    private var backgroundSince: TimeMark? = null
    private var lastHandledClick: Long = environment.clickSequence
    private var blocked = false
    private var lastDisplay: TimeMark? = null
    private var coldStartAttempted = false
    private var attempting = false
    private var lifecycle: Job? = null
    private var skipAfterClick = false
    private var pendingClick = false

    /** Off by default. Only clicks reported while enabled suppress the next foreground return. */
    public suspend fun setSkipAfterAdClick(enabled: Boolean): Unit = withContext(environment.dispatcher) {
        if (skipAfterClick != enabled) {
            captureClicks()
            skipAfterClick = enabled
        }
    }

    private fun captureClicks() {
        val sequence = environment.clickSequence
        if (skipAfterClick && sequence != lastHandledClick) pendingClick = true
        lastHandledClick = sequence
    }

    /**
     * Observes host foreground changes until [stop] or cancellation of [scope].
     * The host's loading UI still decides whether any warm presentation is eligible.
     */
    public suspend fun start(
        scope: CoroutineScope,
        foreground: Flow<Boolean>,
        preloadOnStart: Boolean = true,
        reloadOnReturn: Boolean = true,
        loadingVisible: () -> Boolean,
    ): Job = start(scope, MaxAppOpenLifecycleOptions(preloadOnStart, reloadOnReturn), foreground, loadingVisible)

    /**
     * Uses process foreground events by default. [loadingVisible] remains the host’s
     * admission check for both cold and warm presentations.
     */
    public suspend fun start(
        scope: CoroutineScope,
        options: MaxAppOpenLifecycleOptions = MaxAppOpenLifecycleOptions(),
        foreground: Flow<Boolean> = environment.foreground,
        loadingVisible: () -> Boolean,
    ): Job = withContext(environment.dispatcher) {
        lifecycle?.cancel()
        backgroundSince = null
        lastHandledClick = environment.clickSequence
        pendingClick = false
        scope.launch(environment.dispatcher) {
            var hasEnteredForeground = false
            var startupPending = options.preloadOnStart || options.showOnColdStart
            var inForeground = false
            foreground.distinctUntilChanged().collectLatest { entered ->
                inForeground = entered
                if (!entered) {
                    if (hasEnteredForeground) onBackground()
                    return@collectLatest
                }

                val returning = hasEnteredForeground
                hasEnteredForeground = true
                if (returning) {
                    // Child of the lifecycle, not of collectLatest's transition handler.
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        evaluateReturn { inForeground && loadingVisible() }
                        if (inForeground && !startupPending && options.reloadOnReturn && environment.requestPermission.value) {
                            controller.load(MaxFullScreenRequest(), MaxLoadOrigin.AppOpenReturn)
                        }
                    }
                }
                if (startupPending) {
                    environment.requestPermission.first { it }
                    val load = async { controller.load(MaxFullScreenRequest(), MaxLoadOrigin.AppOpenStartup) }
                    startupPending = false
                    if (!returning && options.showOnColdStart && !coldStartAttempted) {
                        coldStartAttempted = true
                        val ready = controller.state.value is MaxLoadState.Ready ||
                            withTimeoutOrNull(policy.loadingWindow) { load.await() } is MaxLoadState.Ready
                        if (ready) {
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                showWhileLoading(allowWait = false) { inForeground && loadingVisible() }
                            }
                        }
                    }
                }
            }
        }.also { lifecycle = it }
    }

    public suspend fun stop(): Unit = withContext(environment.dispatcher) {
        lifecycle?.cancel()
        lifecycle = null
        backgroundSince = null
        lastHandledClick = environment.clickSequence
        pendingClick = false
    }

    public suspend fun preload(): MaxLoadState = controller.load()

    public suspend fun onBackground(): Unit = withContext(environment.dispatcher) {
        if (backgroundSince == null) {
            backgroundSince = environment.markNow()
        }
    }

    /** Blocks app-open ads while the host is in a flow that should stay uninterrupted. */
    public suspend fun setBlocked(blocked: Boolean): Unit = withContext(environment.dispatcher) {
        this@MaxAppOpenCoordinator.blocked = blocked
    }

    public suspend fun showAtColdStart(loadingVisible: () -> Boolean): MaxShowResult? =
        withContext(environment.dispatcher) {
            if (coldStartAttempted) return@withContext null
            coldStartAttempted = true
            showWhileLoading(allowWait = true, loadingVisible)
        }

    public suspend fun showOnReturn(loadingVisible: () -> Boolean): MaxShowResult? =
        (evaluateReturn(loadingVisible) as? MaxAppOpenReturn.Attempted)?.showResult

    public suspend fun evaluateReturn(loadingVisible: () -> Boolean): MaxAppOpenReturn =
        withContext(environment.dispatcher) {
            val background = backgroundSince
            val awayFor = background?.elapsedNow()
            captureClicks()
            val clicked = pendingClick && skipAfterClick
            backgroundSince = null
            if (background != null) pendingClick = false
            val remainingCooldown = lastDisplay?.let { policy.cooldown - it.elapsedNow() } ?: Duration.ZERO
            val result = when {
                background == null -> MaxAppOpenReturn.NoBackgroundSession
                checkNotNull(awayFor) < policy.minimumBackground -> MaxAppOpenReturn.AwayTooShort
                clicked -> MaxAppOpenReturn.ReturnedFromAdClick
                blocked || !loadingVisible() -> MaxAppOpenReturn.Blocked
                !environment.requestPermission.value -> MaxAppOpenReturn.SdkNotReady
                attempting || environment.anotherAdShowing -> MaxAppOpenReturn.AnotherAdShowing
                remainingCooldown > Duration.ZERO -> MaxAppOpenReturn.CoolingDown(remainingCooldown)
                controller.state.value !is MaxLoadState.Ready -> MaxAppOpenReturn.NoAdLoaded
                else -> showWhileLoading(allowWait = false, loadingVisible)?.let { MaxAppOpenReturn.Attempted(it) }
                    ?: MaxAppOpenReturn.Blocked
            }
            returnEvents.tryEmit(result)
            reportEvents.tryEmit(MaxAppOpenReturnReport(placementId, awayFor, result, environment.initialization))
            result
        }

    private suspend fun showWhileLoading(allowWait: Boolean, visible: () -> Boolean): MaxShowResult? {
        if (blocked || attempting || !visible() || lastDisplay?.elapsedNow()?.let { it < policy.cooldown } == true) return null
        attempting = true
        try {
            if (allowWait && controller.state.value !is MaxLoadState.Ready) {
                withTimeoutOrNull(policy.loadingWindow) { controller.load(MaxFullScreenRequest(), MaxLoadOrigin.AppOpenStartup) }
            }
            if (blocked || !visible() || controller.state.value !is MaxLoadState.Ready) return null
            return controller.show().also {
                if (it is MaxShowResult.Dismissed) lastDisplay = environment.markNow()
            }
        } finally {
            attempting = false
        }
    }
}
