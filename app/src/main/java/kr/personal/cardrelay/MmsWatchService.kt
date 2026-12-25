package kr.personal.cardrelay

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.BaseColumns
import android.provider.Telephony
import android.provider.Telephony.BaseMmsColumns
import android.provider.Telephony.Mms.Addr
import android.provider.Telephony.Mms.Part
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.concurrent.Executors
import java.util.concurrent.Future

private const val MMS_JOB = 141
// M-Retrieve.conf is the downloaded MMS. M-Notification.ind has no message body.
private const val RETRIEVE_CONF = 132
private const val FROM = 137
private const val RECENT_SECONDS = 24 * 60 * 60L

internal fun Context.syncMmsWatch(replace: Boolean = false): Unit = synchronized(RelayStore.lock) {
    val scheduler = getSystemService(JobScheduler::class.java) ?: return
    val store = RelayStore(this)
    if (!store.config().enabled || !granted(Manifest.permission.READ_SMS)) {
        if (store.mmsSince() != 0L) store.startMmsWatch(0)
        if (!replace) scheduler.cancel(MMS_JOB)
        return
    }
    if (store.mmsSince() == 0L && !store.startMmsWatch(System.currentTimeMillis())) return
    if (!replace && scheduler.getPendingJob(MMS_JOB) != null) return
    val job = JobInfo.Builder(MMS_JOB, ComponentName(this, MmsWatchService::class.java))
        .addTriggerContentUri(JobInfo.TriggerContentUri(Telephony.Mms.CONTENT_URI,
            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
        .addTriggerContentUri(JobInfo.TriggerContentUri(Telephony.MmsSms.CONTENT_URI,
            JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
        .setTriggerContentUpdateDelay(1500)
        .setTriggerContentMaxDelay(5000)
        .build()
    scheduler.schedule(job)
}

class MmsBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) context.syncMmsWatch()
    }
}

class MmsWatchService : JobService() {
    private val main = Handler(Looper.getMainLooper())
    private var running: JobParameters? = null
    private var task: Future<*>? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = params
        task = executor.submit {
            try {
                readNewMms()
            } catch (_: RuntimeException) {
                // Provider or permission may disappear. Never log message data.
            } finally {
                main.post {
                    if (running === params) {
                        running = null
                        task = null
                        syncMmsWatch(replace = true)
                        jobFinished(params, false)
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (running === params) {
            running = null
            task?.cancel(true)
            task = null
        }
        return granted(Manifest.permission.READ_SMS) && RelayStore(this).config().enabled
    }

    private fun readNewMms() {
        val store = RelayStore(this)
        val config = store.config()
        val since = store.mmsSince()
        if (!config.enabled || !config.valid() || since <= 0 || !granted(Manifest.permission.READ_SMS)) return

        val now = System.currentTimeMillis() / 1000
        val cutoff = maxOf(since / 1000, now - RECENT_SECONDS)
        val relay = SmsRelay(this)
        contentResolver.query(Telephony.Mms.Inbox.CONTENT_URI, arrayOf(BaseColumns._ID, BaseMmsColumns.DATE),
            "${BaseMmsColumns.MESSAGE_TYPE} = ? AND ${BaseMmsColumns.DATE} > ? AND ${BaseMmsColumns.DATE} <= ?",
            arrayOf(RETRIEVE_CONF.toString(), cutoff.toString(), now.toString()), BaseMmsColumns.DATE)?.use { messages ->
            while (messages.moveToNext() && !Thread.currentThread().isInterrupted) {
                val id = messages.getLong(0)
                val stamp = messages.getLong(1) * 1000L
                val uri = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id)
                val sender = origin(uri) ?: continue
                if (sender != config.sender && sender != config.secondSender) continue
                val title = subject(uri) ?: continue
                if (PaymentSms.sensitive(title)) continue
                val body = body(uri) ?: continue
                relay.incomingMms(id, Segment(sender, stamp, body), title, since)
            }
        }
    }

    private fun origin(uri: Uri): String? = contentResolver.query(
        uri.buildUpon().appendPath("addr").build(), arrayOf(Addr.ADDRESS), "${Addr.TYPE} = ?",
        arrayOf(FROM.toString()), null
    )?.use {
        if (!it.moveToFirst()) return null
        val address = it.getString(0)?.removeSuffix("/TYPE=PLMN") ?: return null
        if (it.moveToNext()) return null
        phone(address)
    }

    private fun subject(uri: Uri): String? = contentResolver.query(uri,
        arrayOf(BaseMmsColumns.SUBJECT, BaseMmsColumns.SUBJECT_CHARSET), null, null, null)?.use {
        if (!it.moveToFirst()) return null
        decodeMmsSubject(it.getString(0).orEmpty(), it.getInt(1))
    }

    private fun body(uri: Uri): String? = contentResolver.query(
        uri.buildUpon().appendPath("part").build(), arrayOf(Part.CONTENT_TYPE, Part.TEXT), null, null,
        "${Part.SEQ}, ${BaseColumns._ID}"
    )?.use {
        val parts = mutableListOf<String>()
        while (it.moveToNext()) {
            when (it.getString(0)) {
                "application/smil" -> Unit
                "text/plain" -> parts.add(it.getString(1) ?: return null)
                else -> return null
            }
            if (parts.size > 10 || parts.sumOf(String::length) > 512) return null
        }
        parts.joinToString("\n").takeIf { it.isNotBlank() }
    }

    companion object { private val executor = Executors.newSingleThreadExecutor() }
}

internal fun decodeMmsSubject(value: String, charset: Int): String? {
    if (value.length > 128) return null
    // MMS providers may store encoded subject bytes in a Latin-1 string.
    if (value.all { it.code < 128 } || value.any { it.code > 255 }) return value
    val encoding = when (charset) {
        0, 106 -> Charsets.UTF_8
        38 -> Charset.forName("EUC-KR")
        4 -> Charsets.ISO_8859_1
        else -> return null
    }
    return try {
        encoding.newDecoder().decode(ByteBuffer.wrap(value.toByteArray(Charsets.ISO_8859_1))).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
