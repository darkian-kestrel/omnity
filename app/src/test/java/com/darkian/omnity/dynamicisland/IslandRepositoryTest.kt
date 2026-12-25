package com.darkian.omnity.dynamicisland

import com.darkian.omnity.dynamicisland.core.IslandActivity
import com.darkian.omnity.dynamicisland.core.IslandRepository
import com.darkian.omnity.dynamicisland.core.Kind
import com.darkian.omnity.dynamicisland.core.PeekDedupe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The shared activity state both styles draw from: publishing, updating in place,
 * removing, and clearing everything when the island is turned off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class IslandRepositoryTest {

    private fun activity(
        id: String,
        title: String = "Song",
        hash: Int = 1,
        updatedAt: Long = 1_000L,
        peek: Boolean = false,
    ) = IslandActivity(
        id = id, kind = Kind.MEDIA, packageName = "com.example.music", title = title,
        contentHash = hash, updatedAt = updatedAt, peek = peek,
    )

    @Test fun publishUpdateRemoveAndClear() {
        IslandRepository.clear()
        IslandRepository.upsert(activity("media"))
        assertEquals("Song", IslandRepository.get("media")?.title)
        IslandRepository.upsert(activity("media", title = "Next song", hash = 2, updatedAt = 2_000L))
        assertEquals("Next song", IslandRepository.get("media")?.title)
        // An in-place update keeps its place: a re-post doesn't become the newest activity.
        assertEquals(1_000L, IslandRepository.get("media")?.updatedAt)

        IslandRepository.upsert(activity("n:1", title = "Hello", hash = 3))
        assertEquals(2, IslandRepository.activities.value.size)
        IslandRepository.removeWhere { it.id.startsWith("n:") }
        assertNull(IslandRepository.get("n:1"))
        assertEquals("Next song", IslandRepository.get("media")?.title)

        IslandRepository.clear()
        assertTrue(IslandRepository.activities.value.isEmpty())
        assertNull(IslandRepository.get("media"))
    }

    @Test fun fixingYourOwnActivityDoesNotStealTheFront() {
        // A changed, non-peeking update keeps the older timestamp, so priority order is stable.
        IslandRepository.clear()
        IslandRepository.upsert(activity("media", updatedAt = 1_000L))
        IslandRepository.upsert(activity("msg", title = "Hi", hash = 9, updatedAt = 5_000L, peek = true))
        IslandRepository.upsert(activity("media", title = "Changed", hash = 7, updatedAt = 9_000L))
        assertEquals(1_000L, IslandRepository.get("media")?.updatedAt)
        assertEquals(5_000L, IslandRepository.get("msg")?.updatedAt)
    }

    @Test fun peekSignaturesIgnoreCaseAndSpaces() {
        assertEquals(
            PeekDedupe.signature("com.example", "  Hello ", "World"),
            PeekDedupe.signature("com.example", "hello", "world  "),
        )
        assertNotEquals(
            PeekDedupe.signature("com.example", "hello", "world"),
            PeekDedupe.signature("com.example", "hello", "there"),
        )
    }
}
