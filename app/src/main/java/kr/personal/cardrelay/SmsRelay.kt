package kr.personal.cardrelay

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import java.util.concurrent.Executors

internal val relayPermissions = arrayOf(
    Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE
)
internal fun Context.granted(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

internal data class Sim(val id: Int, val label: String)

@SuppressLint("MissingPermission")
internal fun Context.activeSims(): List<Sim> {
    if (!granted(Manifest.permission.READ_PHONE_STATE)) return emptyList()
    return try {
        getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty().map {
            Sim(it.subscriptionId, "SIM ${it.simSlotIndex + 1} · ${it.displayName}")
        }
    } catch (_: RuntimeException) {
        emptyList()
    }
}

internal fun dispatch(
    config: Config, permissionsGranted: Boolean, sims: List<Sim>, send: (Int) -> Unit,
): String? {
    if (!config.valid()) return "실패 · 설정 확인 필요"
    if (!permissionsGranted) return "실패 · 권한 필요"
    if (sims.none { it.id == config.sim }) return "실패 · 선택한 SIM 없음"
    return try {
        send(config.sim)
        null // SmsManager reports the actual result asynchronously.
    } catch (_: SecurityException) {
        "실패 · 권한 또는 기기 정책"
    } catch (_: RuntimeException) {
        "실패 · SMS 발송 요청 오류"
    }
}

internal const val AUTO = "auto"
internal const val TEST = "test"
private const val SENT = "kr.personal.cardrelay.SENT"

internal class SmsRelay(private val context: Context) {
    private val store = RelayStore(context)

    fun incoming(parts: List<Segment>): Unit = synchronized(RelayStore.lock) {
        val config = store.config()
        submit(config, AUTO, prepare(config, parts) ?: return)
    }

    fun push(packageName: String, title: String, text: String): Unit = synchronized(RelayStore.lock) {
        val config = store.config()
        submit(config, AUTO, preparePush(config, packageName, title, text) ?: return)
    }

    fun test(confirmed: Config): Unit = synchronized(RelayStore.lock) {
        val config = store.config()
        if (confirmed != config || !config.valid()) return
        send(config, TEST, store.begin(TEST) ?: return, store.testText())
    }

    private fun submit(config: Config, kind: String, outgoing: Outgoing) {
        val id = store.begin(kind, outgoing.key, outgoing.event, outgoing.otherEvent, outgoing.text) ?: return
        send(config, kind, id, outgoing.text)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun send(config: Config, kind: String, id: String, text: String) {
        val allowed = (kind == TEST || context.granted(Manifest.permission.RECEIVE_SMS)) &&
            context.granted(Manifest.permission.SEND_SMS) && context.granted(Manifest.permission.READ_PHONE_STATE)
        val error = dispatch(config, allowed, context.activeSims()) { sim ->
            val manager = if (Build.VERSION.SDK_INT >= 31) {
                requireNotNull(context.getSystemService(SmsManager::class.java)).createForSubscriptionId(sim)
            } else {
                SmsManager.getSmsManagerForSubscriptionId(sim)
            }
            // The summary fits in one Unicode SMS. Fail closed on a stricter carrier limit.
            require(manager.divideMessage(text).size == 1)
            val sent = Intent(context, SentReceiver::class.java).setAction(SENT)
                .setData(Uri.parse("cardrelay://sent/$kind/$id"))
            val callback = PendingIntent.getBroadcast(context, 0, sent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            manager.sendTextMessage(config.recipient, null, text, callback, null)
        }
        if (error != null) store.finish(kind, id, error)
    }
}

class IncomingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val result = goAsync()
        executor.execute {
            try {
                if (!RelayStore(context).config().enabled) return@execute
                val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return@execute
                val parts = messages.map {
                    Segment(it.originatingAddress ?: return@execute, it.timestampMillis, it.messageBody ?: return@execute)
                }
                SmsRelay(context).incoming(parts)
            } catch (_: RuntimeException) {
                // Malformed PDU or unavailable platform service. Never log message data.
            } finally {
                result.finish()
            }
        }
    }

    companion object { private val executor = Executors.newSingleThreadExecutor() }
}

class CardNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: return
        val context = applicationContext
        executor.execute {
            try {
                SmsRelay(context).push(sbn.packageName, title, text)
            } catch (_: RuntimeException) {
                // Never log notification data.
            }
        }
    }

    companion object { private val executor = Executors.newSingleThreadExecutor() }
}

internal fun sentState(code: Int): String = when (code) {
    Activity.RESULT_OK -> "발송 성공"
    SmsManager.RESULT_ERROR_RADIO_OFF -> "실패 · 무선 통신 꺼짐"
    SmsManager.RESULT_ERROR_NO_SERVICE -> "실패 · 서비스 없음"
    SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "실패 · 발송 한도 초과"
    else -> "실패 · 발송 오류 ($code)"
}

class SentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SENT) return
        val path = intent.data?.pathSegments ?: return
        if (path.size != 2 || path[0] !in setOf(AUTO, TEST)) return
        RelayStore(context).finish(path[0], path[1], sentState(resultCode))
    }
}
