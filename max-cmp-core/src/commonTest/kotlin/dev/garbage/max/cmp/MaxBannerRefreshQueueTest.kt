package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MaxBannerRefreshQueueTest {
    @Test
    fun coalescesBusyRefreshesUntilCurrentRequestFinishesAndBannerIsVisible() {
        val queue = MaxBannerRefreshQueue()
        queue.started()
        queue.enqueue()
        queue.enqueue()
        assertFalse(queue.takeIfVisible(true))
        queue.finished()
        assertFalse(queue.takeIfVisible(false))
        assertTrue(queue.takeIfVisible(true))
        assertFalse(queue.takeIfVisible(true))
    }
}
