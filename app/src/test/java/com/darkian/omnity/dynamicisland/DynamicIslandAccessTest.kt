package com.darkian.omnity.dynamicisland

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading Android's enabled-services values: the spelling Settings checks comes back right. */
class DynamicIslandAccessTest {

    private val listener = "com.darkian.omnity/com.darkian.omnity.dynamicisland.service.IslandNotificationListener"
    private val listenerShort = "com.darkian.omnity/.dynamicisland.service.IslandNotificationListener"

    @Test fun nothingEnabledIsNothing() {
        assertFalse(DynamicIslandAccess.flattenedContains(null, listener))
        assertFalse(DynamicIslandAccess.flattenedContains("", listener))
        assertFalse(DynamicIslandAccess.flattenedContains("   ", listener))
    }

    @Test fun bothSpellingsOfOurComponentMatch() {
        assertTrue(DynamicIslandAccess.flattenedContains(listener, listener))
        assertTrue(DynamicIslandAccess.flattenedContains(listenerShort, listener))
        assertTrue(DynamicIslandAccess.flattenedContains(listener, listenerShort))
        assertTrue(DynamicIslandAccess.flattenedContains(listenerShort, listenerShort))
    }

    @Test fun aListMatchesWhenOursIsInIt() {
        val value = "com.example.other/com.example.other.SomeListener:$listenerShort:com.android.systemui/. som"
        assertTrue(DynamicIslandAccess.flattenedContains(value, listener))
    }

    @Test fun otherComponentsDoNotMatch() {
        assertFalse(
            DynamicIslandAccess.flattenedContains(
                "com.darkian.omnity/com.darkian.omnity.dynamicisland.service.IslandAccessibilityService",
                listener,
            ),
        )
        assertFalse(
            DynamicIslandAccess.flattenedContains(
                "com.example.other/com.example.other.dynamicisland.service.IslandNotificationListener",
                listener,
            ),
        )
        assertFalse(DynamicIslandAccess.flattenedContains("garbage", listener))
        assertFalse(DynamicIslandAccess.flattenedContains(listener, "garbage"))
    }
}
