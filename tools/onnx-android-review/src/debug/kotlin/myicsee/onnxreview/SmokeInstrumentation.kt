package myicsee.onnxreview

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.Activity
import android.app.Instrumentation
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest

/** Debug-only, isolated instrumentation. No external model, camera, or network. */
class SmokeInstrumentation : Instrumentation() {
    private var detector = false
    private var decoder = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        detector = arguments?.getString("detector") == "true"
        decoder = arguments?.getString("decoder") == "true"
        start()
    }

    override fun onStart() {
        val report = Bundle()
        val code = try {
            check(Build.VERSION.SDK_INT == 30)
            @Suppress("DEPRECATION")
            val installed = targetContext.packageManager.getPackageInfo(
                targetContext.packageName,
                PackageManager.GET_PERMISSIONS or PackageManager.GET_PROVIDERS or
                    PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_ACTIVITIES
            )
            check(installed.requestedPermissions.isNullOrEmpty())
            check(installed.providers.isNullOrEmpty())
            check(installed.services.isNullOrEmpty())
            check(installed.receivers.isNullOrEmpty())
            check(installed.activities.isNullOrEmpty())
            val model = targetContext.assets.open("smoke.onnx").use { it.readBytes() }
            check(model.size == 129)
            val digest = MessageDigest.getInstance("SHA-256").digest(model)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            check(digest == "1aa1ac6facf7d1cdc06bb9ebf4469b623f20c7913d394de71a38eb18f7042ccc")
            val env = OrtEnvironment.getEnvironment()
            env.setTelemetry(false)
            check(env.version == "1.32.0")
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(1)
                options.setInterOpNumThreads(1)
                options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
                env.createSession(model, options).use { session ->
                    check(session.inputNames == setOf("x", "y"))
                    check(session.outputNames == setOf("z"))
                    repeat(3) {
                        runCase(session, env, floatArrayOf(-2f, 0f, 1.5f, 4f),
                            floatArrayOf(1f, 2f, -2f, -1f), floatArrayOf(0f, 2f, 0f, 3f))
                        runCase(session, env, floatArrayOf(3f, -1f, 0f, .5f),
                            floatArrayOf(-1f, -2f, 0f, .5f), floatArrayOf(2f, 0f, 0f, 1f))
                    }
                }
            }
            check(!decoder || detector)
            if (detector) DetectorProbe.run(targetContext, env, report, decoder)
            if (decoder) {
                OverlayProbe.run(this)
                report.putString("overlay", "PASS")
            }
            report.putString("permissions", "NONE")
            report.putString("components", "NONE")
            report.putString("telemetry", "DISABLED")
            report.putString("smoke", "PASS")
            report.putString("runtime", env.version)
            report.putString("cases", "6")
            Activity.RESULT_OK
        } catch (failure: Throwable) {
            report.putString("smoke", "FAIL")
            report.putString("error", failure.javaClass.name)
            Activity.RESULT_CANCELED
        }
        finish(code, report)
    }

    private fun direct(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(values)
            rewind()
        }

    private fun runCase(session: OrtSession, env: OrtEnvironment, x: FloatArray, y: FloatArray, expected: FloatArray) {
        val shape = longArrayOf(1, 4)
        OnnxTensor.createTensor(env, direct(x), shape).use { a ->
            OnnxTensor.createTensor(env, direct(y), shape).use { b ->
                session.run(mapOf("x" to a, "y" to b)).use { result ->
                    val output = result.get("z").orElseThrow() as OnnxTensor
                    check(output.info.type == OnnxJavaType.FLOAT && output.info.shape.contentEquals(shape))
                    val values = checkNotNull(output.floatBuffer)
                    check(values.remaining() == 4)
                    check(FloatArray(4).also { values.get(it) }.contentEquals(expected))
                }
            }
        }
    }
}
