package kr.personal.cardrelay

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

internal class RelayStore(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("relay", Context.MODE_PRIVATE)
    fun config() = Config(
        recipient = prefs.getString("recipient", "").orEmpty(),
        sender = prefs.getString("sender", "").orEmpty(),
        approvals = prefs.getBoolean("approvals", true),
        cancellations = prefs.getBoolean("cancellations", true),
        sim = prefs.getInt("sim", -1),
        enabled = prefs.getBoolean("enabled", false),
        secondSender = prefs.getString("secondSender", "").orEmpty(),
        cardApp = prefs.getString("cardApp", "").orEmpty(),
    )

    fun save(value: Config): Boolean = synchronized(lock) {
        if (!value.valid()) return false
        prefs.edit().putString("recipient", value.recipient).putString("sender", value.sender)
            .putString("secondSender", value.secondSender).putString("cardApp", value.cardApp)
            .putBoolean("approvals", value.approvals).putBoolean("cancellations", value.cancellations)
            .putInt("sim", value.sim).putBoolean("enabled", value.enabled).commit()
    }

    fun stop(): Boolean = synchronized(lock) { prefs.edit().putBoolean("enabled", false).commit() }

    // Reserve before the modem call. A crash between the two must never cause an automatic retry.
    // fingerprint·blocker 중 하나라도 최근 기록돼 있으면 보내지 않는다. event는 다른 경로의 blocker로 쓰인다.
    fun begin(kind: String, fingerprint: String? = null, event: String? = null, blocker: String? = null,
              summary: String? = null): String? {
        val now = System.currentTimeMillis()
        val edit = prefs.edit()
        val marks = listOfNotNull(fingerprint, event)
        if (marks.isNotEmpty()) {
            val seen = prefs.all.filterKeys { it.startsWith("seen.") }
            if (listOfNotNull(fingerprint, blocker).any { seenRecently(seen["seen.$it"] as? Long, now) }) return null
            val active = seen.entries.filter { seenRecently(it.value as? Long, now) }
            for ((oldKey, value) in seen) if (!seenRecently(value as? Long, now)) edit.remove(oldKey)
            for (old in active.sortedBy { it.value as Long }.take((active.size + marks.size - 512).coerceAtLeast(0))) edit.remove(old.key)
            for (mark in marks) edit.putLong("seen.$mark", now)
        }
        val id = UUID.randomUUID().toString()
        summary?.let { edit.putString("$kind.summary", it) }
        edit.putString("$kind.id", id).putLong("$kind.time", now).putString("$kind.state", "결과 대기")
        return if (edit.commit()) id else null
    }

    fun finish(kind: String, id: String, state: String) = synchronized(lock) {
        if (prefs.getString("$kind.id", null) == id) {
            prefs.edit().putString("$kind.state", state).putLong("$kind.time", System.currentTimeMillis()).commit()
        }
    }

    fun testText() = testMessage(prefs.getString("$AUTO.summary", null))

    companion object {
        val lock = Any()
    }
}

// 마지막 자동 전달 요약을 실제 결제로 오해하지 않도록 [테스트]를 붙인다.
internal fun testMessage(summary: String?) = summary?.let { "[테스트] $it" } ?: "카드 알림 전달 테스트입니다."

internal fun seenRecently(timestamp: Long?, now: Long) =
    timestamp != null && timestamp >= now - 7L * 24 * 60 * 60 * 1000
