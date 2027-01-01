package myicsee.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import myicsee.core.DvripAttemptGuard
import myicsee.core.DvripAttemptGuard.State
import myicsee.core.DvripAttemptGuard.Status

private const val STORE = "control_denials_v1"
private const val REVIEW_MS = 86_400_000L
private const val SECOND_MS = 1_000L
private const val SUCCESS = 100
private const val MAX_RECORDS = 128

/**
 * Both control transports share one reservation. Keep only a host tag, response code and clocks
 * across process death. Reading status or editing a profile never changes a deadline.
 */
internal class ControlAttemptGuard(
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val wall: () -> Long = System::currentTimeMillis,
    private val boot: (Context) -> Int = {
        runCatching { Settings.Global.getInt(it.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)
    },
) {
    private val live = DvripAttemptGuard(elapsed)
    private fun store(context: Context) = context.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    private fun tag(host: String) = PtzCalibration.tag(STORE, host)

    @Synchronized
    fun status(context: Context, host: String): Status {
        val current = live.status(host)
        if (current.state != State.READY) return current
        val past = history(context, host) ?: return current
        return if (past.remainingSeconds > 0) past else current
    }

    @Synchronized
    fun needsReview(context: Context, host: String): Boolean =
        live.status(host).state == State.DENIED || history(context, host) != null

    @Synchronized
    fun begin(context: Context, host: String): Boolean =
        status(context, host).state == State.READY && live.begin(host)

    /** Call only from the accepted session after matching its login to the saved profile. */
    @SuppressLint("ApplySharedPref")
    @Synchronized
    fun confirmSaved(context: Context, host: String) {
        if (live.status(host).state != State.ACTIVE) return
        val prefs = store(context)
        val key = tag(host)
        if (prefs.contains(key)) prefs.edit().remove(key).commit()
    }

    @SuppressLint("ApplySharedPref")
    @Synchronized
    fun finish(context: Context, host: String, code: Int?) {
        val at = elapsed()
        live.finish(host, code)
        // Timeouts and successful one-off logins cannot clear a warning for the saved login.
        if (code == null || code == SUCCESS) return
        val prefs = store(context)
        val key = tag(host)
        val duration = live.status(host).remainingSeconds * SECOND_MS
        val now = Clock(at, wall(), boot(context))
        val edit = prefs.edit()
        val previous = prefs.all.mapNotNull { (name, value) ->
            if (name == key) return@mapNotNull null
            val record = parse(value as? String, now)
            if (record == null) edit.remove(name)
            record?.let { name to it }
        }
        // Prefer dropping old review-only hints. Never evict a running lockout.
        if (previous.size >= MAX_RECORDS) {
            previous.filter { it.second.age >= it.second.duration }.maxByOrNull { it.second.age }?.let {
                edit.remove(it.first)
            }
        }
        edit.putString(key, "${now.boot}:${now.elapsed}:${now.wall}:$duration:$code").commit()
    }

    private class Clock(val elapsed: Long, val wall: Long, val boot: Int)

    private class Record(val age: Long, val duration: Long, val code: Int)

    private fun parse(raw: String?, now: Clock): Record? {
        val parts = raw?.split(':', limit = 6) ?: return null
        if (parts.size != 5) return null
        val previousBoot = parts[0].toIntOrNull() ?: return null
        val at = parts[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val date = parts[2].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val duration = parts[3].toLongOrNull()?.takeIf { it in 1..REVIEW_MS } ?: return null
        val code = parts[4].toIntOrNull() ?: return null
        val age = when {
            // Wall clock adjustments during the same boot must not shorten or reset the lockout.
            now.boot >= 0 && now.boot == previousBoot && now.elapsed >= at -> now.elapsed - at
            // After a reboot, the denial must be at least as old as the current uptime.
            now.elapsed < at || (previousBoot >= 0 && now.boot >= 0) -> maxOf(now.elapsed, now.wall - date)
            // BOOT_COUNT may be unavailable on some phones.
            else -> maxOf(now.elapsed - at, now.wall - date)
        }
        return if (age >= REVIEW_MS) null else Record(age, duration, code)
    }

    private fun history(context: Context, host: String): Status? {
        val raw = store(context).getString(tag(host), null) ?: return null
        val record = parse(raw, Clock(elapsed(), wall(), boot(context))) ?: return null
        val wait = (record.duration - record.age).coerceAtLeast(0)
        return Status(State.DENIED, ((wait + SECOND_MS - 1) / SECOND_MS).toInt(), record.code)
    }
}
