package com.example.myapplication.features.notification

/** Collection paths for notification records and their delivery queue in Firestore. */
internal const val SYSTEM_NOTIFICATIONS = "notifications/system/items"
internal const val PENDING_NOTIFICATION_DRAWS = "notifications/system/pendingDraws"
internal const val WAITLIST_NOTIFICATIONS = "notifications/waitlist/items"
internal const val MESSAGE_NOTIFICATIONS = "notifications/messages/items"

// Dashboard previews and Android tray tags persist these IDs across schema changes.
internal const val MESSAGE_NOTIFICATION_ID_PREFIX = "messageNotifications/"
