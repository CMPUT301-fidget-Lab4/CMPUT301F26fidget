package com.example.myapplication.features.notification

/** Collection paths for notification records and their delivery queue in Firestore.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 *
 * US 01.03.01 & 01.03.02 (notified when I win or lose the campsite lottery) | major role
 * US 02.10.01 & 02.10.02 (owner sends and views waitlist notifications) | major role
 * US 03.08.01 (admin reviews logs of all notifications) | major role
 * US 01.14.01 & 02.12.01 (message alerts for reservation messages) | major role
 *
 */
internal const val SYSTEM_NOTIFICATIONS = "notifications/system/items"
internal const val PENDING_NOTIFICATION_DRAWS = "notifications/system/pendingDraws"
internal const val WAITLIST_NOTIFICATIONS = "notifications/waitlist/items"
internal const val MESSAGE_NOTIFICATIONS = "notifications/messages/items"

// Dashboard previews and Android tray tags persist these IDs across schema changes.
internal const val MESSAGE_NOTIFICATION_ID_PREFIX = "messageNotifications/"
