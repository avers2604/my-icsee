package myicsee.onnxreview

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import myicsee.app.camera.LocalPersonOverlay
import myicsee.core.DetectionOverlayTransform
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import myicsee.core.PersonState

/** Draw the actual view into a synthetic transparent canvas; no camera/Activity/surface. */
internal object OverlayProbe {
    fun run(instrumentation: Instrumentation) {
        lateinit var overlay: LocalPersonOverlay
        val mapping = DetectionOverlayTransform(NormalizedBox(0f, .1f, 1f, .9f), 0, false)
        val present = PersonObservation(PersonState.PRESENT, NormalizedBox(.25f, .25f, .75f, .75f))
        val unavailable = PersonObservation(PersonState.UNAVAILABLE)
        fun draw(visible: Boolean) {
            val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
            try {
                overlay.draw(Canvas(bitmap))
                check((bitmap.getPixel(80, 36) ushr 24 != 0) == visible)
                check(bitmap.getPixel(80, 60) == 0)
                check(bitmap.getPixel(0, 0) == 0)
            } finally {
                bitmap.recycle()
            }
        }
        fun submit(epoch: Long, observation: PersonObservation) {
            check(overlay.submit(epoch, SystemClock.elapsedRealtime(), observation))
            instrumentation.waitForIdleSync()
        }
        instrumentation.runOnMainSync {
            overlay = LocalPersonOverlay(instrumentation.targetContext)
            overlay.layout(0, 0, 160, 120)
            overlay.start(1)
            overlay.geometry(mapping)
            draw(false)
        }
        try {
            // Instrumentation thread is not the main/UI thread.
            submit(1, present)
            instrumentation.runOnMainSync { draw(true) }
            SystemClock.sleep(550)
            instrumentation.runOnMainSync { draw(false) }
            submit(1, present)
            SystemClock.sleep(10)
            instrumentation.runOnMainSync {
                draw(true)
                // Queue while the main thread is occupied, then retire before the drain can run.
                check(overlay.submit(1, SystemClock.elapsedRealtime(), present))
                overlay.start(2)
                overlay.geometry(mapping)
                draw(false)
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { draw(false) }
            check(!overlay.submit(1, SystemClock.elapsedRealtime(), present))
            submit(2, present)
            instrumentation.runOnMainSync { draw(true) }
            SystemClock.sleep(10) // distinct monotonic receipt
            submit(2, unavailable)
            instrumentation.runOnMainSync {
                draw(false)
                overlay.stop()
            }
            check(!overlay.submit(2, SystemClock.elapsedRealtime(), present))
            instrumentation.runOnMainSync { draw(false) }
        } finally {
            instrumentation.runOnMainSync { overlay.stop() }
        }
    }
}
