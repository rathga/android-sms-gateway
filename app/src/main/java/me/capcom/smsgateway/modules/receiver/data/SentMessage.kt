package me.capcom.smsgateway.modules.receiver.data

import java.util.Date

/**
 * A row read from the SMS sent box. `creator` is the package of the app
 * that wrote the row.
 */
class SentMessage(
    val id: Long,
    val address: String,
    val body: String,
    val date: Date,
    val subscriptionId: Int?,
    val creator: String?,
)
