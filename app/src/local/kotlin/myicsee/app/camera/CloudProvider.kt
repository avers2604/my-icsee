package myicsee.app.camera

internal object CloudProvider {
    const val AVAILABLE = false

    @Suppress("FunctionOnlyReturningConstant") // Same factory contract as the optional XM source set.
    fun create(): CloudPlayback? = null
}
