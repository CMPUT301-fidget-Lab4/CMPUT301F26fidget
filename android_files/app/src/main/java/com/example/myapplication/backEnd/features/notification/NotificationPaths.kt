package com.example.myapplication.features.notification

/** Stores lottery results, reservation changes, and profile cleanup notices. */
internal const val SYSTEM_NOTIFICATIONS = "notifications/system/items"
/** Queue of committed lottery draws whose system notifications still need delivery. */
internal const val PENDING_NOTIFICATION_DRAWS = "notifications/system/pendingDraws"
/** Stores individualized waitlist updates for both recipient inboxes and sender histories. */
internal const val WAITLIST_NOTIFICATIONS = "notifications/waitlist/items"
/** Stores private conversation alerts using the source message document ID. */
internal const val MESSAGE_NOTIFICATIONS = "notifications/messages/items"

/** Stable prefix used by dashboard previews and Android tray tags for message notification IDs. */
internal const val MESSAGE_NOTIFICATION_ID_PREFIX = "messageNotifications/"
