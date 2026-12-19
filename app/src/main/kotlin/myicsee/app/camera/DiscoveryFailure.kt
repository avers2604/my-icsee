package myicsee.app.camera

import androidx.annotation.StringRes
import java.io.IOException

/** Never expose socket errors or network identifiers to the UI. */
class DiscoveryFailure internal constructor(
    @JvmField @field:StringRes val messageRes: Int,
) : IOException()
