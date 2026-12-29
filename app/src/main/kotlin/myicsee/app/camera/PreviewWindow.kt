package myicsee.app.camera

import android.app.Activity
import android.app.PictureInPictureParams
import android.graphics.Rect
import android.os.Build
import android.view.WindowInsets
import android.view.WindowInsetsController
import myicsee.app.R
import myicsee.core.PreviewLayoutPolicy

internal fun Activity.previewSystemBars(
    ui: LivePreviewUi,
    focusMode: Boolean,
    resumed: Boolean,
) {
    val controller = window.insetsController ?: return
    if (PreviewLayoutPolicy.immersive(focusMode, isInPictureInPictureMode, resumed)) {
        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsets.Type.systemBars())
    } else {
        controller.show(WindowInsets.Type.systemBars())
    }
    ui.layout.requestApplyInsets()
}

internal fun Activity.requestPreviewPip(
    ui: LivePreviewUi,
    active: LiveCameraStream,
): Boolean {
    val params = PictureInPictureParams.Builder().setAspectRatio(active.pipRatio())
    val bounds = Rect()
    if (ui.first.videoOutput.getGlobalVisibleRect(bounds)) params.setSourceRectHint(bounds)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.setAutoEnterEnabled(false)
    if (Build.VERSION.SDK_INT >=
        Build.VERSION_CODES.TIRAMISU
    ) {
        params.setTitle(getString(R.string.camera_title))
    }
    return enterPictureInPictureMode(params.build())
}

internal fun LivePreviewUi.bindRegions(
    dual: () -> Boolean,
    selectLens: (Int) -> Unit,
    selectRegion: (FrameRegion) -> Unit,
) {
    wholeSelect.setOnClickListener { selectRegion(first.region.both()) }
    firstSelect.setOnClickListener {
        if (dual()) selectLens(0) else selectRegion(first.region.half(false))
    }
    secondSelect.setOnClickListener {
        if (dual()) selectLens(1) else selectRegion(first.region.half(true))
    }
}

internal fun LivePreviewUi.playbackState(
    secondary: Boolean,
    talking: Boolean,
    live: Boolean,
) {
    if (secondary) {
        secondStatus?.setText(if (live) R.string.second_lens_live else R.string.camera_preview_connecting)
    } else if (!talking) {
        status.setText(if (live) R.string.audio_preview_live else R.string.camera_preview_connecting)
    }
}

internal fun LivePreviewUi.lensFailure(
    secondary: Boolean,
    message: Int,
    started: Boolean,
) {
    if (secondary) {
        val host = layout.context
        secondStatus?.text = host.getString(R.string.second_lens_failed, host.getString(message))
    } else {
        status.setText(message)
    }
    showRetry(started)
}
