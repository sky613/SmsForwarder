package kr.personal.cardrelay

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import kotlin.math.abs

internal class RelayStore(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("relay", Context.MODE_PRIVATE)
    fun mmsSince() = prefs.getLong("mmsSince", 0)
    fun startMmsWatch(now: Long) = prefs.edit().putLong("mmsSince", now).commit()
    fun notificationSince() = prefs.getLong("notificationSince", 0)
    fun startNotificationWatch() = synchronized(lock) {
        if (config().enabled && notificationSince() == 0L) {
            prefs.edit().putLong("notificationSince", System.currentTimeMillis()).apply()
        }
    }
    fun config() = Config(
        recipient = prefs.getString("recipient", "").orEmpty(),
        sender = prefs.getString("sender", "").orEmpty(),
        approvals = prefs.getBoolean("approvals", true),
        cancellations = prefs.getBoolean("cancellations", true),
        sim = prefs.getInt("sim", -1),
        enabled = prefs.getBoolean("enabled", false),
        secondSender = prefs.getString("secondSender", "").orEmpty(),
        includeCumulative = prefs.getBoolean("includeCumulative", true),
    )

    fun save(value: Config): Boolean = synchronized(lock) {
        if (!value.valid()) return false
        val edit = prefs.edit().putString("recipient", value.recipient).putString("sender", value.sender)
            .putString("secondSender", value.secondSender)
            .putBoolean("approvals", value.approvals).putBoolean("cancellations", value.cancellations)
            .putBoolean("includeCumulative", value.includeCumulative)
            .putInt("sim", value.sim).putBoolean("enabled", value.enabled)
        edit.clearSelfTest()
        if (value.enabled) edit.putLong("notificationSince", System.currentTimeMillis())
        else edit.remove("mmsSince").remove("notificationSince")
        edit.commit()
    }

    fun stop(): Boolean = synchronized(lock) {
        prefs.edit().putBoolean("enabled", false).remove("mmsSince").remove("notificationSince").commit()
    }

    fun selfTest(): SelfTest? {
        val body = prefs.getString("selfTest.confirmedBody", null) ?: return null
        val recipient = prefs.getString("selfTest.recipient", null) ?: return null
        return SelfTest(prefs.getString("selfTest.number", "").orEmpty(), recipient, prefs.getInt("selfTest.sim", -1),
            body, prefs.getLong("selfTest.expiresAt", 0))
    }

    fun armSelfTest(sender: String, recipient: String, sim: Int): SelfTest? = synchronized(lock) {
        val config = config()
        if (config.enabled || recipient != config.recipient || !validRecipient(sender) ||
            !validRecipient(recipient) || sim < 0) return null
        val tag = UUID.randomUUID().toString().replace("-", "").take(10)
            .map { 'A' + it.digitToInt(16) }.joinToString("")
        val sample = SelfTest(sender, recipient, sim, "${SELF_TEST_PREFIX}승인 100원 01/01 00:00 샘플$tag",
            System.currentTimeMillis() + SELF_TEST_DURATION)
        val saved = prefs.edit().clearSelfTest()
            .putString("selfTest.confirmedBody", sample.body).putString("selfTest.number", sender)
            .putString("selfTest.recipient", recipient)
            .putInt("selfTest.sim", sim).putLong("selfTest.expiresAt", sample.expiresAt).commit()
        sample.takeIf { saved }
    }

    fun cancelSelfTest(): Boolean = synchronized(lock) { prefs.edit().clearSelfTest().commit() }

    private fun SharedPreferences.Editor.clearSelfTest() =
        remove("selfTest.body").remove("selfTest.confirmedBody")
            .remove("selfTest.number").remove("selfTest.recipient").remove("selfTest.sim").remove("selfTest.expiresAt")

    // Reserve before the modem call. A crash between the two must never cause an automatic retry.
    fun begin(kind: String, outgoing: Outgoing? = null, consumeSelfTest: Boolean = false): String? {
        val now = System.currentTimeMillis()
        val edit = prefs.edit()
        if (outgoing != null) {
            val key = "seen.${outgoing.key}"
            val marks = prefs.all
            val seen = marks.filterKeys { it.startsWith("seen.") }
            if (seenRecently(seen[key] as? Long, now)) return null
            val active = seen.entries.filter { seenRecently(it.value as? Long, now) }
            for ((oldKey, value) in seen) if (!seenRecently(value as? Long, now)) edit.remove(oldKey)
            if (active.size >= 512) edit.remove(active.minBy { it.value as Long }.key)
            edit.putLong(key, now)
            val transaction = "mirror.${outgoing.transaction}"
            if (isRecentOtherSource(marks[transaction] as? Long ?: 0, outgoing.fromNotification, now)) {
                edit.commit()
                return null
            }
            for ((oldKey, stamp) in marks) {
                if (oldKey.startsWith("mirror.") && now - abs(stamp as? Long ?: 0) > NOTIFICATION_WINDOW) {
                    edit.remove(oldKey)
                }
            }
            // A positive timestamp marks the notification path, a negative timestamp the SMS/MMS path.
            edit.putLong(transaction, if (outgoing.fromNotification) now else -now)
        }
        val id = UUID.randomUUID().toString()
        if (consumeSelfTest) edit.clearSelfTest()
        edit.remove("$AUTO.summary")
        edit.putString("$kind.id", id).putLong("$kind.time", now).putString("$kind.state", "결과 대기")
        return if (edit.commit()) id else null
    }

    fun finish(kind: String, id: String, state: String) = synchronized(lock) {
        if (prefs.getString("$kind.id", null) == id) {
            prefs.edit().putString("$kind.state", state).putLong("$kind.time", System.currentTimeMillis()).commit()
        }
    }

    companion object {
        val lock = Any()
    }
}

internal fun seenRecently(timestamp: Long?, now: Long) =
    timestamp != null && timestamp >= now - 7L * 24 * 60 * 60 * 1000

internal fun isRecentOtherSource(mark: Long, fromNotification: Boolean, now: Long) =
    mark != 0L && (mark > 0) != fromNotification && now - abs(mark) in 0L..NOTIFICATION_WINDOW
