package myicsee.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Always measure the isolated package. Never force-stop or profile myicsee.app.
internal const val TARGET = "myicsee.app.benchmark"

@RunWith(AndroidJUnit4::class)
class HomeBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun coldStartup() =
        rule.measureRepeated(
            packageName = TARGET,
            metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            startupMode = StartupMode.COLD,
            iterations = 10,
            setupBlock = { pressHome() },
        ) {
            // Empty-vault launcher only. No camera selection, discovery, permissions or recordings.
            startActivityAndWait()
        }
}
