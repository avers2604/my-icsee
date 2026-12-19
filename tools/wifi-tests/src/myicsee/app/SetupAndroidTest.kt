package myicsee.app

import android.view.WindowManager
import androidx.compose.runtime.MutableState
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import myicsee.app.camera.CameraSearch
import myicsee.app.camera.Candidate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Isolated UI test. The injected results have no sockets or network handles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-rRU-w360dp-h740dp-normal-long-night-xhdpi")
class SetupAndroidTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun await(text: String) {
        rule.waitUntil(10000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun secure(expected: Boolean) {
        rule.runOnIdle {
            val flags = rule.activity.window.attributes.flags
            assertEquals(expected, flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
    }

    private fun returnToApp() {
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }

    @Test
    fun manualDualModelCreatesLocalVideoAddressWithoutQueryingCamera() {
        await("Добавить камеру")
        rule.onNodeWithText("Добавить камеру").performClick()
        await("Найти камеры")
        rule.onNodeWithText("X3-WQ-B").performScrollTo().performClick()
        rule.onNodeWithText("Локальный IP камеры").performScrollTo().performTextInput("192.168.8.23")
        rule.onNodeWithText("Продолжить").performScrollTo().performClick()
        await("rtsp://192.168.8.23:554/1")
        secure(false)
    }

    @Test
    fun guestAndSearchSurviveStopButPasswordAndApprovalDoNot() {
        val first = Candidate("192.168.8.22", "http://192.168.8.22:8899/onvif/device_service")
        val second = Candidate("192.168.8.23", "")
        await("Добавить камеру")
        rule.onNodeWithText("Добавить камеру").performClick()
        await("Найти камеры")
        rule.runOnIdle {
            val draft = ViewModelProvider(rule.activity)[HomeViewModel::class.java].discovery
            val result = ReflectionHelpers.getField<MutableState<CameraSearch?>>(draft, "result\$delegate")
            result.value = CameraSearch(listOf(first, second), 2, vpn = true, xmSent = true, onvifSent = true)
        }
        val count = rule.activity.getString(R.string.search_counts, 2, 2)
        await(count)
        secure(false)
        returnToApp()
        await(count)
        rule.onNodeWithText(first.host).performScrollTo().performClick()
        await("Вход на камеру")
        val load = rule.onNodeWithText("Получить видеопрофили")
        load.assertIsNotEnabled()
        val approve = rule.activity.getString(R.string.approve_camera)
        rule.onNodeWithText(approve).performScrollTo().performClick()
        load.assertIsEnabled()
        secure(false)
        rule.onNodeWithText("Пароль камеры").performScrollTo().performTextInput("example")
        secure(false)
        returnToApp()
        await(first.service)
        secure(false)
        load.assertIsNotEnabled()
        rule.onNodeWithText(approve).performScrollTo().performClick()
        load.assertIsEnabled()
        rule.onNodeWithText("Сменить адрес").performScrollTo().performClick()
        await(count)
        rule.onNodeWithText(second.host).performScrollTo().performClick()
        await(rule.activity.getString(R.string.xm_port_help))
        rule.onNodeWithText("Продолжить").performScrollTo().performClick()
        await("http://192.168.8.23:8899/onvif/device_service")
        load.assertIsNotEnabled()
    }
}
