package me.capcom.smsgateway.modules.receiver

import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.Telephony
import androidx.core.content.ContextCompat
import me.capcom.smsgateway.modules.logs.LogsService
import me.capcom.smsgateway.modules.logs.db.LogEntry
import me.capcom.smsgateway.modules.receiver.data.InboxMessage
import me.capcom.smsgateway.modules.receiver.data.SentMessage
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.Date

/**
 * Fallback SMS ingest for carriers / device configurations where the
 * `SMS_RECEIVED` broadcast is intercepted upstream (e.g. Verizon on Pixel
 * routes inbound SMS through a vendor CarrierMessagingService and the
 * broadcast is never delivered — but the row still lands in
 * `content://sms/inbox`).
 *
 * Watches the inbox content provider, picks up rows with `_id` above a
 * high-water mark, and feeds them through `ReceiverService.process`.
 * Mirrors `MmsContentObserver`.
 *
 * Also scans the sent box, with its own high-water mark, and feeds its
 * rows through `ReceiverService.processDeviceSent`. This scan runs whether
 * or not the inbox fallback is enabled.
 */
class SmsContentObserver : KoinComponent {
    private val context: Context by inject()
    private val storage: StateStorage by inject()
    private val receiverSvc: ReceiverService by inject()
    private val logsService: LogsService by inject()

    private var handlerThread: HandlerThread? = null
    private var observer: ContentObserver? = null
    private var inboxEnabled = false

    fun start(inboxEnabled: Boolean) {
        if (observer != null) {
            return
        }

        if (!canReadSms()) {
            logsService.insert(
                LogEntry.Priority.WARN,
                MODULE_NAME,
                "SMS observer not started because READ_SMS is not granted",
            )
            return
        }

        this.inboxEnabled = inboxEnabled

        // Initialize high-water marks to current max IDs so existing rows
        // are not re-processed on first start.
        if (inboxEnabled && storage.smsLastProcessedID == 0L) {
            storage.smsLastProcessedID = queryMaxSmsId(Telephony.Sms.Inbox.CONTENT_URI) ?: 0
        }
        if (storage.smsSentLastProcessedID == null) {
            storage.smsSentLastProcessedID = queryMaxSmsId(Telephony.Sms.Sent.CONTENT_URI)
        }

        val thread = HandlerThread("SmsContentObserver").apply { start() }
        handlerThread = thread
        val handler = Handler(thread.looper)

        val obs = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                super.onChange(selfChange)
                processNewMessages()
            }
        }
        observer = obs

        // Observe the parent sms:// URI with notifyForDescendants=true so
        // we catch inserts into the inbox regardless of which internal URI
        // the system provider notifies under.
        context.contentResolver.registerContentObserver(
            Uri.parse("content://sms"),
            true,
            obs,
        )

        // Catch up rows that arrived while the app process was stopped or before
        // READ_SMS was granted. ContentObserver callbacks are edge-triggered, so
        // already-inserted SMS rows would otherwise remain pending forever.
        handler.post { processNewMessages() }
    }

    fun stop() {
        observer?.let { context.contentResolver.unregisterContentObserver(it) }
        observer = null
        handlerThread?.quitSafely()
        handlerThread = null
    }

    private fun queryMaxSmsId(uri: Uri): Long? {
        if (!canReadSms()) return null

        val cursor = try {
            context.contentResolver.query(
                uri,
                arrayOf(Telephony.Sms._ID),
                null, null,
                Telephony.Sms._ID + " DESC LIMIT 1",
            )
        } catch (e: SecurityException) {
            logsService.insert(
                LogEntry.Priority.WARN,
                MODULE_NAME,
                "Unable to initialize SMS high-water mark because provider access was denied",
                mapOf("uri" to uri.toString(), "error" to (e.message ?: e.toString())),
            )
            return null
        } ?: return null

        return cursor.use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0
        }
    }

    private fun processNewMessages() {
        if (!canReadSms()) {
            logsService.insert(
                LogEntry.Priority.WARN,
                MODULE_NAME,
                "Skipping SMS processing because READ_SMS is not granted",
            )
            return
        }

        if (inboxEnabled) {
            processInbox()
        }
        processSent()
    }

    private fun processInbox() {
        val mark = storage.smsLastProcessedID

        val projection = mutableListOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.DATE_SENT,
            Telephony.Sms.BODY,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            projection += Telephony.Sms.SUBSCRIPTION_ID
        }

        val cursor = try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection.toTypedArray(),
                Telephony.Sms._ID + " > ?",
                arrayOf(mark.toString()),
                Telephony.Sms._ID + " ASC",
            )
        } catch (e: SecurityException) {
            logsService.insert(
                LogEntry.Priority.WARN,
                MODULE_NAME,
                "Skipping SMS inbox processing because provider access was denied",
                mapOf("error" to (e.message ?: e.toString())),
            )
            return
        } ?: return

        cursor.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val address = c.getString(1) ?: ""
                val date = Date(c.getLong(2))
                val body = c.getString(3) ?: ""
                val subId = if (projection.size > 4) {
                    c.getInt(4).takeIf { it >= 0 }
                } else {
                    null
                }

                try {
                    receiverSvc.process(
                        context,
                        InboxMessage.Text(body, address, date, subId),
                        true,
                    )
                } catch (e: Exception) {
                    logsService.insert(
                        LogEntry.Priority.ERROR,
                        MODULE_NAME,
                        "Failed processing inbox SMS (id=$id)",
                        mapOf("smsId" to id, "error" to (e.message ?: e.toString())),
                    )
                }
                storage.smsLastProcessedID = id
            }
        }
    }

    /**
     * Reads the inbox and sent rows above the mark. An app that is not the
     * default SMS app can read only those two types, so a row still in the
     * outbox is invisible until it is sent, possibly after the mark has
     * passed its `_id`. Each `_id` the mark passes without reading is kept
     * as a gap and read again on every scan, so that row is still handed on
     * once it reaches the sent box.
     */
    private fun processSent() {
        val mark = storage.smsSentLastProcessedID ?: return
        val gaps = storage.smsSentGapIDs

        val projection = mutableListOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.DATE,
            Telephony.Sms.BODY,
            Telephony.Sms.CREATOR,
            Telephony.Sms.TYPE,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            projection += Telephony.Sms.SUBSCRIPTION_ID
        }

        var ids = "${Telephony.Sms._ID} > $mark"
        if (gaps.isNotEmpty()) {
            ids += " OR ${Telephony.Sms._ID} IN (${gaps.joinToString(",")})"
        }
        val types = "${Telephony.Sms.MESSAGE_TYPE_INBOX},${Telephony.Sms.MESSAGE_TYPE_SENT}"

        val cursor = try {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection.toTypedArray(),
                "${Telephony.Sms.TYPE} IN ($types) AND ($ids)",
                null,
                Telephony.Sms._ID + " ASC",
            )
        } catch (e: SecurityException) {
            logsService.insert(
                LogEntry.Priority.WARN,
                MODULE_NAME,
                "Skipping SMS sent box processing because provider access was denied",
                mapOf("error" to (e.message ?: e.toString())),
            )
            return
        } ?: return

        val read = mutableSetOf<Long>()
        var top = mark
        cursor.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)

                if (c.getInt(5) == Telephony.Sms.MESSAGE_TYPE_SENT) {
                    val message = SentMessage(
                        id = id,
                        address = c.getString(1) ?: "",
                        body = c.getString(3) ?: "",
                        date = Date(c.getLong(2)),
                        subscriptionId = if (projection.size > 6) {
                            c.getInt(6).takeIf { it >= 0 }
                        } else {
                            null
                        },
                        creator = c.getString(4),
                    )

                    try {
                        receiverSvc.processDeviceSent(context, message)
                    } catch (e: Exception) {
                        logsService.insert(
                            LogEntry.Priority.ERROR,
                            MODULE_NAME,
                            "Failed processing sent SMS (id=$id)",
                            mapOf("smsId" to id, "error" to (e.message ?: e.toString())),
                        )
                    }
                }

                read += id
                top = maxOf(top, id)
                storage.smsSentGapIDs = sentGaps(mark, gaps, read, top)
                storage.smsSentLastProcessedID = top
            }
        }
    }

    private fun canReadSms(): Boolean = ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.READ_SMS,
    ) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "SmsContentObserver"
    }
}

private const val SENT_GAP_WINDOW = 1_000L

/**
 * The `_id`s at or below [top] still to be read again: the earlier [gaps]
 * and the ids between [mark] and [top], less those [read] in this scan.
 * Only the last [SENT_GAP_WINDOW] ids are kept, so a deleted row is
 * eventually forgotten.
 */
internal fun sentGaps(mark: Long, gaps: Set<Long>, read: Set<Long>, top: Long): Set<Long> {
    val floor = top - SENT_GAP_WINDOW
    val passed = maxOf(mark, floor) + 1..top
    return (gaps.filter { it > floor } + passed).toSet() - read
}
