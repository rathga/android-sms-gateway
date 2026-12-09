package me.capcom.smsgateway.modules.receiver

import me.capcom.smsgateway.modules.settings.KeyValueStorage
import me.capcom.smsgateway.modules.settings.get

class StateStorage(
    private val storage: KeyValueStorage,
) {
    var mmsLastProcessedID: Long
        get() = storage.get<Long>(MMS_LAST_PROCESSED_ID) ?: 0
        set(value) = storage.set(MMS_LAST_PROCESSED_ID, value)

    var smsLastProcessedID: Long
        get() = storage.get<Long>(SMS_LAST_PROCESSED_ID) ?: 0
        set(value) = storage.set(SMS_LAST_PROCESSED_ID, value)

    var smsSentLastProcessedID: Long?
        get() = storage.get<Long>(SMS_SENT_LAST_PROCESSED_ID)
        set(value) = storage.set(SMS_SENT_LAST_PROCESSED_ID, value)

    var smsSentLastProcessedDate: Long?
        get() = storage.get<Long>(SMS_SENT_LAST_PROCESSED_DATE)
        set(value) = storage.set(SMS_SENT_LAST_PROCESSED_DATE, value)

    var smsSentGapIDs: Set<Long>
        get() = storage.get<Set<Long>>(SMS_SENT_GAP_IDS) ?: emptySet()
        set(value) = storage.set(SMS_SENT_GAP_IDS, value)

    companion object {
        private val PREFIX = "state."

        private val MMS_LAST_PROCESSED_ID = PREFIX + "last_processed_id"
        private val SMS_LAST_PROCESSED_ID = PREFIX + "sms_last_processed_id"
        private val SMS_SENT_LAST_PROCESSED_ID = PREFIX + "sms_sent_last_processed_id"
        private val SMS_SENT_LAST_PROCESSED_DATE = PREFIX + "sms_sent_last_processed_date"
        private val SMS_SENT_GAP_IDS = PREFIX + "sms_sent_gap_ids"
    }
}