package dev.garbage.max.cmp

import platform.UIKit.UIViewController
import platform.darwin.NSObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class IosMaxPresenterTest {
    @Test fun ambiguousActiveWindowsDoNotPickAnArbitraryPresenter() {
        val first = UIViewController()
        val second = UIViewController()
        assertNull(resolveIosPresenter(emptyList()))
        assertNull(resolveIosPresenter(listOf(null)))
        assertSame(first, resolveIosPresenter(listOf(first)))
        assertNull(resolveIosPresenter(listOf(first, second)))
        assertNull(resolveIosPresenter(listOf(second, first)))
        assertSame(second, resolveIosPresenter(listOf(second)))
    }

    @Test fun adReviewIdentifiersFollowTheOriginalNativeObject() {
        val ids = IosAdReviewIds()
        val first = NSObject()
        val next = NSObject()
        assertNull(ids[first])
        ids.record("new", next)
        ids.record("late", first)
        ids.record(" ", first)
        assertEquals("late", ids[first])
        assertEquals("new", ids[next])
        ids.record("updated", first)
        assertEquals("updated", ids[first])
    }
}
