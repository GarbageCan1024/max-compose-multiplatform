package dev.garbage.max.cmp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MaxAdUnitIdsTest {
    @Test fun singlePlatformIdsValidateOnlyTheRequestedPlatform() {
        val androidOnly = MaxAdUnitIds(android = "android-unit")
        val iosOnly = MaxAdUnitIds(ios = "ios-unit")
        assertEquals("android-unit", androidOnly.requireAndroid())
        assertEquals("ios-unit", iosOnly.requireIos())
        assertTrue(assertFailsWith<IllegalArgumentException> { androidOnly.requireIos() }.message.orEmpty().contains("ios ="))
        assertTrue(assertFailsWith<IllegalArgumentException> { iosOnly.requireAndroid() }.message.orEmpty().contains("android ="))
    }

    @Test fun missingAndWhitespaceIdsAreRejectedAtUseWithoutFallback() {
        for (blank in listOf("", " \t\n")) {
            val ids = MaxAdUnitIds(android = blank, ios = "valid-ios")
            assertEquals("valid-ios", ids.requireIos())
            assertFailsWith<IllegalArgumentException> { ids.requireAndroid() }
            val reverse = MaxAdUnitIds(android = "valid-android", ios = blank)
            assertEquals("valid-android", reverse.requireAndroid())
            assertFailsWith<IllegalArgumentException> { reverse.requireIos() }
        }
        val deferred = MaxAdUnitIds()
        assertFailsWith<IllegalArgumentException> { deferred.requireAndroid() }
        assertFailsWith<IllegalArgumentException> { deferred.requireIos() }
    }

    @Test fun existingDualPlatformConstructionCopyAndDestructuringStayCompatible() {
        val ids = MaxAdUnitIds("android", "ios")
        val (android, ios) = ids
        assertEquals("android", android)
        assertEquals("ios", ios)
        assertEquals(MaxAdUnitIds(android = android, ios = ios), ids)
        assertEquals("ios", ids.copy(android = "replacement").requireIos())
        assertEquals("android", ids.copy(ios = "replacement").requireAndroid())
        assertEquals("android", ids.copy(ios = "").requireAndroid())
    }

    @Test fun fullScreenPoolIgnoresMissingOrRepeatedIdsOnTheOtherPlatform() {
        validateFullScreenPoolUnits(listOf(MaxAdUnitIds(android = "a"), MaxAdUnitIds(android = "b")), MaxAdUnitIds::requireAndroid)
        validateFullScreenPoolUnits(listOf(MaxAdUnitIds(ios = "a"), MaxAdUnitIds(ios = "b")), MaxAdUnitIds::requireIos)
        validateFullScreenPoolUnits(listOf(MaxAdUnitIds("a", "same"), MaxAdUnitIds("b", "same")), MaxAdUnitIds::requireAndroid)
        validateFullScreenPoolUnits(listOf(MaxAdUnitIds("same", "a"), MaxAdUnitIds("same", "b")), MaxAdUnitIds::requireIos)
    }

    @Test fun fullScreenPoolRejectsCurrentPlatformDuplicatesAndMissingEntries() {
        for (resolve in listOf(MaxAdUnitIds::requireAndroid, MaxAdUnitIds::requireIos)) {
            assertFailsWith<IllegalArgumentException> {
                validateFullScreenPoolUnits(listOf(MaxAdUnitIds("same", "same"), MaxAdUnitIds("same", "same")), resolve)
            }
            assertFailsWith<IllegalArgumentException> {
                validateFullScreenPoolUnits(listOf(MaxAdUnitIds("a", "a"), MaxAdUnitIds()), resolve)
            }
        }
    }
}
