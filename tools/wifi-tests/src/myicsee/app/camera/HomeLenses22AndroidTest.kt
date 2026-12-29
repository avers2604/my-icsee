package myicsee.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeLenses22AndroidTest {
    private val a = SavedCamera("one", "Hall", "192.168.10.1", true)
    private val b = SavedCamera("two", "Yard", "192.168.10.2", true)
    private val both = listOf(a, b)
    private fun storage() = HomeLenses(RuntimeEnvironment.getApplication())

    @Test
    fun restartKeepsEachLensThroughReorderingAndRenaming() {
        storage().remember(a, 1)
        storage().remember(b, 1)
        storage().remember(b, 0)
        val results = storage().restore(listOf(b, a.copy(name = "Door")))
        assertEquals(mapOf("one" to 1), results)
        storage().remember(a, 4)
        assertEquals(results, storage().restore(both))
        storage().remember(a, 0)
        assertTrue(storage().restore(both).isEmpty())
    }

    @Test
    fun unavailableProfileCannotUseASecondLensButKeepsItsPreference() {
        storage().remember(a, 1)
        val locked = a.copy(host = null, name = null, dualLens = false)
        assertTrue(storage().restore(listOf(locked)).isEmpty())
        assertEquals(mapOf("one" to 1), storage().restore(both))
    }

    @Test
    fun deletedOrSingleLensProfilesDoNotReviveAStaleChoice() {
        storage().remember(a, 1)
        storage().remember(b, 1)
        assertTrue(storage().restore(listOf(b.copy(dualLens = false))).isEmpty())
        assertTrue(storage().restore(both).isEmpty())
        storage().remember(b.copy(dualLens = false), 1)
        assertTrue(storage().restore(both).isEmpty())
    }
}
