package myicsee.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import myicsee.app.camera.CameraPreviewActivity
import myicsee.app.camera.CameraSetupPort
import myicsee.app.camera.CloudProvider
import myicsee.app.camera.CloudRouter
import myicsee.app.camera.HomeVpn
import myicsee.app.camera.SavedCamera
import myicsee.app.camera.SdkEntry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Use invalid vault keys to prove auto-start reaches both separate failures without network I/O. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-rRU-w360dp-h740dp-normal-long-night-xhdpi")
class HomeScreenAndroidTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun seedCameras() {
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
    }

    private fun awaitBoth() {
        rule.waitUntil(10000) { rule.onAllNodesWithText("Нет видео").fetchSemanticsNodes().size == 2 }
        rule.onNodeWithText("Гараж").assertIsDisplayed()
        rule.onNodeWithText("Балкон").assertIsDisplayed()
        for (oldMode in listOf("Эфир", "Снимки", "Вместе", "Обе камеры · 60 с")) {
            rule.onNodeWithText(oldMode).assertDoesNotExist()
        }
        // The narrow layout used an icon-only button for the separate wall.
        rule.onNodeWithContentDescription("Смотреть две камеры").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(R.string.unreadable, rule.activity.board["a"]?.error)
            assertEquals(R.string.unreadable, rule.activity.board["b"]?.error)
        }
    }

    @Test
    fun legacyStillsPreferenceCannotRestoreTheRemovedView() {
        rule.runOnIdle {
            rule.activity.getSharedPreferences("home_modes", 0).edit().putBoolean("live_start", false).apply()
        }
        rule.activityRule.scenario.recreate()
        seedCameras()
        awaitBoth()
        rule.onNodeWithText("Настройки").performClick()
        rule.onNodeWithText("Оформление").assertIsDisplayed()
        rule.onNodeWithText("При запуске приложения").assertDoesNotExist()
        rule.onNodeWithText("Снимки").assertDoesNotExist()
        rule.onNodeWithText("Обновление снимков").assertDoesNotExist()
        rule.onNodeWithText("Камеры").performClick()
        awaitBoth()
    }

    @Test
    fun searchFreesTheHiddenStreamAndClearingRestoresIt() {
        seedCameras()
        awaitBoth()
        val search = rule.onNodeWithContentDescription("Поиск по названию или адресу")
        search.performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Балк")
        rule.onNodeWithText("Гараж").assertDoesNotExist()
        rule.onNodeWithText("Балкон").assertIsDisplayed()
        rule.runOnIdle {
            assertNull(rule.activity.board["a"])
            assertNotNull(rule.activity.board["b"])
        }
        search.performClick()
        awaitBoth()
    }

    @Test
    fun oneLiveListKeepsControlsAndReleasesStreamsWhenHidden() {
        seedCameras()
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

    @Test
    fun aSingleTapOnTheTitleStillOpensOnlyTheRequestedLivePlayer() {
        seedCameras()
        awaitBoth()
        rule.onNodeWithText("Балкон").performClick()
        rule.runOnIdle {
            val host = shadowOf(rule.activity)
            val next = checkNotNull(host.nextStartedActivity)
            assertEquals(CameraPreviewActivity::class.java.name, next.component?.className)
            assertEquals("b", next.getStringExtra(CameraPreviewActivity.EXTRA_ID))
            assertNull(host.nextStartedActivity)
        }
    }

    @Test
    fun holdingTitleOpensTheMatchingMenuWithoutLaunchingAPlayer() {
        seedCameras()
        awaitBoth()
        rule.onNodeWithText("Гараж").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithText("Закрепить первой").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals("a", ViewModelProvider(rule.activity)[HomeViewModel::class.java].firstCamera)
            assertNull(shadowOf(rule.activity).nextStartedActivity)
        }
    }

    @Test
    fun cameraMenuOpensTheLocalControlsOrLinkEditorExactlyOnce() {
        seedCameras()
        awaitBoth()
        rule.onNodeWithContentDescription("Действия с камерой «Гараж»").performClick()
        val local = SdkEntry.enabled && !CloudProvider.AVAILABLE
        val sdk = "Настройки камеры"
        val editor = "Камера Xiongmai"
        rule.onNodeWithText(if (local) editor else sdk).assertDoesNotExist()
        rule.onNodeWithText(if (local) sdk else editor).performClick()
        rule.runOnIdle {
            val host = rule.activity
            val next = checkNotNull(shadowOf(host).nextStartedActivity)
            val target = if (local) "myicsee.app.camera.SdkCameraActivity" else CloudSettingsActivity::class.java.name
            assertEquals(target, next.component?.className)
            assertEquals("a", next.getStringExtra(CloudRouter.ID))
            assertFalse(next.getBooleanExtra("sdk_remote", false))
            assertFalse(next.extras?.keySet().orEmpty().any { it !in setOf(CloudRouter.ID, "sdk_remote", "camera_command") })
            host.openCardScreen { fail("A second tap must not open another player") }
            assertNull(shadowOf(host).nextStartedActivity)
        }
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        awaitBoth()
        rule.runOnIdle {
            var attempts = 0
            rule.activity.openCardScreen { attempts++ }
            assertEquals(1, attempts)
        }
    }

    @Test
    fun xmControlsRespectThePinnedVpn() {
        if (!SdkEntry.enabled || CloudProvider.AVAILABLE) return
        seedCameras()
        awaitBoth()
        rule.runOnIdle {
            HomeVpn.settings(rule.activity).edit().putBoolean("b", true).apply()
        }
        rule.onNodeWithContentDescription("Действия с камерой «Балкон»").performClick()
        rule.onNodeWithText("Настройки камеры").performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.xm25_vpn)).assertIsDisplayed()
        rule.runOnIdle {
            assertTrue(HomeVpn.selected(rule.activity, "b"))
            assertNull(shadowOf(rule.activity).nextStartedActivity)
        }
        rule.onNodeWithText(rule.activity.getString(R.string.cancel)).performClick()
        awaitBoth()
    }
}
