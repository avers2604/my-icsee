package myicsee.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import myicsee.app.camera.CameraSetupPort
import myicsee.app.camera.SavedCamera
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Use invalid vault keys to prove auto-start reaches both separate failures without network I/O. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-rRU-w360dp-h740dp-normal-long-night-xhdpi")
class HomeScreenAndroidTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun pausedHomeSurvivesTabsAndRecreation() {
        rule.waitUntil(15000) { rule.onAllNodesWithText("Добавить камеру").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { rule.activity.liveHome = false }
        rule.onNodeWithText("События").performClick()
        rule.onNodeWithText("Камеры").performClick()
        rule.runOnIdle { assertFalse(rule.activity.liveHome) }
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        rule.runOnIdle {
            assertFalse(rule.activity.liveHome)
            assertTrue(rule.activity.getSharedPreferences("home_modes", 0).getBoolean("live_start", true))
        }
    }

    @Test
    fun liveByDefaultAndOneTapPauseResume() {
        rule.waitUntil(10000) {
            rule.onAllNodesWithText("Добавить камеру").fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnIdle {
            val model = ViewModelProvider(rule.activity)[HomeViewModel::class.java]
            // Simulate saved vault metadata on every read, including the refresh on returning to Home.
            val original = ReflectionHelpers.getField<CameraSetupPort>(model.setup, "repository")
            val fixture = object : CameraSetupPort by original {
                override suspend fun saved() = listOf(
                    SavedCamera("a", "Гараж", "192.168.10.1", false),
                    SavedCamera("b", "Балкон", "192.168.10.2", true),
                )
            }
            ReflectionHelpers.setField(model.setup, "repository", fixture)
            val operation = checkNotNull(model.beginOperation())
            try {
                runBlocking { model.setup.refreshSaved(operation) }
            } finally {
                model.finishOperation(operation)
            }
        }
        fun awaitBoth() {
            rule.waitUntil(10000) { rule.onAllNodesWithText("Нет видео").fetchSemanticsNodes().size == 2 }
            rule.onNodeWithText("Гараж").assertIsDisplayed()
            rule.onNodeWithText("Балкон").assertIsDisplayed()
            rule.onNodeWithText("Обе камеры · 60 с").assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(R.string.unreadable, rule.activity.board["a"]?.error)
                assertEquals(R.string.unreadable, rule.activity.board["b"]?.error)
            }
        }
        awaitBoth()
        rule.onNodeWithContentDescription("Архив камеры «Гараж»").assertIsDisplayed()
        rule.onNodeWithContentDescription("Поворот камеры «Гараж»").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Подсветка камеры «Гараж»").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Подключение камеры «Гараж»").performClick()
        rule.onNodeWithText("Подключение").assertIsDisplayed()
        rule.onNodeWithText("Автовыбор сети").performClick()
        rule.onNodeWithText("Доверяю обеим сетям").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Обновить состояние сети").performClick()
        rule.onNodeWithText(rule.activity.getString(android.R.string.cancel)).performClick()
        awaitBoth()
        rule.onNodeWithContentDescription("Объектив 1 · переключить на 2").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(1, rule.activity.board["b"]?.source?.lens) }
        awaitBoth()
        rule.onNodeWithContentDescription("Действия с камерой «Балкон»").performClick()
        rule.onNodeWithText("Закрепить первой").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals("b", ViewModelProvider(rule.activity)[HomeViewModel::class.java].firstCamera)
        }
        rule.onNodeWithContentDescription("Закреплена").assertIsDisplayed()
        rule.onNodeWithContentDescription("Приостановить эфир на главной").performClick()
        rule.runOnIdle {
            assertNull(rule.activity.board["a"])
            assertNull(rule.activity.board["b"])
        }
        rule.onNodeWithContentDescription("Включить эфир на главной").performClick()
        awaitBoth()
        rule.onNodeWithText("События").performClick()
        rule.runOnIdle {
            assertNull(rule.activity.board["a"])
            assertNull(rule.activity.board["b"])
        }
        rule.onNodeWithText("Камеры").performClick()
        awaitBoth()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.runOnIdle {
            assertNull(rule.activity.board["a"])
            assertNull(rule.activity.board["b"])
        }
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        awaitBoth()
    }
}
