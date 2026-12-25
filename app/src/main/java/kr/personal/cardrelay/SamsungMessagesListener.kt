package kr.personal.cardrelay

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors

private const val SAMSUNG_MESSAGES = "com.samsung.android.messaging"

internal fun Context.samsungNotificationAccess(): Boolean =
    Build.VERSION.SDK_INT >= 30 && getSystemService(NotificationManager::class.java)
        ?.isNotificationListenerAccessGranted(ComponentName(this, SamsungMessagesListener::class.java)) == true

class SamsungMessagesListener : NotificationListenerService() {
    override fun onListenerConnected() {
        RelayStore(applicationContext).startNotificationWatch()
    }

    @Suppress("DEPRECATION")
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (Build.VERSION.SDK_INT < 30 || sbn.packageName != SAMSUNG_MESSAGES || sbn.user != Process.myUserHandle()) return
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val context = applicationContext
        executor.execute {
            try {
                val info = context.packageManager.getApplicationInfo(SAMSUNG_MESSAGES, 0)
                if (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) return@execute
                if (!RelayStore(context).config().enabled) return@execute
                val extras = notification.extras ?: return@execute
                if (extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return@execute
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val conversation = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty()
                if (PaymentSms.sensitive(title) || PaymentSms.sensitive(conversation)) return@execute

                val messages = Notification.MessagingStyle.Message
                    .getMessagesFromBundleArray(extras.getParcelableArray(Notification.EXTRA_MESSAGES))
                val latest = messages.maxByOrNull { it.timestamp } ?: return@execute
                if (latest.dataUri != null || latest.dataMimeType != null) return@execute
                val sender = latest.senderPerson?.uri ?: return@execute
                val body = latest.text?.toString() ?: return@execute
                SmsRelay(context).incomingSamsungNotification(sender, latest.timestamp, body)
            } catch (_: PackageManager.NameNotFoundException) {
                // Samsung Messages is not installed for this user.
            } catch (_: RuntimeException) {
                // Invalid or unavailable notification data. Do not log message contents.
            }
        }
    }

    companion object { private val executor = Executors.newSingleThreadExecutor() }
}
