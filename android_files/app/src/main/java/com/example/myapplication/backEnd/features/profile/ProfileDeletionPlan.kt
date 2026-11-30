package com.example.myapplication.features.profile

import com.example.myapplication.features.feedback.RatingTotals
import com.example.myapplication.features.notification.PENDING_NOTIFICATION_DRAWS
import com.example.myapplication.features.notification.SYSTEM_NOTIFICATIONS

/**
 * Calculates Firestore cleanup for a deleted profile from supplied document data.
 *
 * [com.example.myapplication.data.firebase.UserRepository] discovers related records, rereads them
 * in its transaction, and applies the resulting changes and surviving profiles' inbox notices.
 */
internal object ProfileDeletionPlan {
    /**
     * Identifies the transaction's initial read scope.
     *
     * @property paths Candidate document paths, including related records that may have changed since discovery.
     * @property structuralLotteryPaths Lottery copies whose membership and structure must still match discovery.
     */
    data class Discovery(val paths: Set<String>, val structuralLotteryPaths: Set<String>)

    /**
     * The changes to persist and the IDs needed for follow-up discovery.
     *
     * @property changes Updated fields keyed by document path. A `null` value requests deletion.
     * @property notices A combined message per recipient, subject to a live profile check before sending.
     * @property removedCampsiteIds The deleted profile's campsite IDs.
     * @property removedLotteryIds Draws that lose their last campsite and affected orphan schedules.
     * @property removedReservationIds Invitations and reservations removed by the plan.
     */
    data class Cleanup(
        val changes: Map<String, Map<String, Any?>?>,
        val notices: Map<String, String>,
        val removedCampsiteIds: Set<String>,
        val removedLotteryIds: Set<String>,
        val removedReservationIds: Set<String>
    )

    /** Describes the remaining campsite order, primary campsite, and owner for an affected shared draw. */
    private data class LotteryChange(
        val campsiteIds: List<String>,
        val removedCampsiteIds: List<String>,
        val primaryCampsiteId: String?,
        val ownerId: String
    )

    /** Includes the changed records and other documents that cleanup depends on. */
    fun discover(userId: String, docs: Map<String, Map<String, Any?>>): Discovery {
        val cleanup = build(userId, docs)
        val changes = cleanup.changes
        val changedLotteryIds = changes.keys.filter { it.isLotteryPath() }
            .mapNotNullTo(mutableSetOf()) { docs[it]?.get("id") as? String }
        val lotteryCopies = docs.filter { (path, data) ->
            path.isLotteryPath() && data["id"] in changedLotteryIds
        }
        val campsitePaths = lotteryCopies.flatMap { (path, data) ->
            (data.ids("campsiteIds") + path.split('/')[1]).filter { it.isDocumentId() }
                .map { "campsites/$it" }
        }
        val structuralIds = lotteryCopies.filter { (path, _) ->
            changes.containsKey(path) &&
                (changes[path] == null || changes.getValue(path).orEmpty().keys.any {
                    it == "campsiteIds" || it == "ownerId" || it == "isPrimary"
                })
        }.values.mapNotNullTo(mutableSetOf()) { it.id("id") }
        val structuralCopies = lotteryCopies.filterValues { it.id("id") in structuralIds }
        val affectedMembers = structuralCopies.values.flatMap { lottery ->
            lottery.ids("waitlist") + lottery.ids("winners")
        }.filter { it.isDocumentId() }.map { "users/$it" }
        val possibleInvitations = structuralCopies.values.flatMap { lottery ->
            val id = lottery.id("id") ?: return@flatMap emptyList()
            lottery.ids("winners").filter { it.isDocumentId() }.map { "reservations/${id}_$it" }
        }
        val affectedReservations = docs.filter { (path, data) ->
            path.startsWith("reservations/") &&
                (path in changes || data["entrantId"] == userId || data["ownerId"] == userId ||
                    data["campsiteId"] in cleanup.removedCampsiteIds || data["lotteryId"] in structuralIds)
        }
        // An invitation can become a booking after discovery. Reread its schedule as well.
        val relatedScheduleIds = affectedReservations.values.mapNotNull { it.id("lotteryId") } +
            structuralIds + cleanup.removedLotteryIds
        val schedulePaths = relatedScheduleIds.map { "bookingSchedules/$it" } +
            docs.keys.filter { path ->
                path.startsWith("bookingSchedules/") && docs[path]?.id("lotteryId") in relatedScheduleIds
            }
        val pending = docs.keys.filter { it.substringBeforeLast('/') == PENDING_NOTIFICATION_DRAWS } +
            (structuralIds + cleanup.removedLotteryIds).map { "$PENDING_NOTIFICATION_DRAWS/$it" }
        val noticeProfiles = cleanup.notices.keys.map { "users/$it" }
        val ratedCampsites = changes.keys.filter { it.startsWith("ratings/") }
            .mapNotNull { docs[it]?.id("campsiteId") }.map { "campsites/$it" }
        val paths = changes.keys + lotteryCopies.keys + campsitePaths + affectedMembers + affectedReservations.keys +
            possibleInvitations + schedulePaths + pending + noticeProfiles + ratedCampsites
        return Discovery(paths, structuralCopies.keys)
    }

    /** Refuses to apply an outdated deletion plan after the affected lottery graph changes. */
    fun structuralRelationshipsMatch(
        structuralLotteryPaths: Set<String>,
        initial: Map<String, Map<String, Any?>>,
        current: Map<String, Map<String, Any?>>
    ): Boolean = structuralLotteryPaths.all { path ->
        current.containsKey(path) && listOf("id", "ownerId", "campsiteIds", "isPrimary", "waitlist", "winners", "drawn")
            .all { field -> initial[path]?.get(field) == current[path]?.get(field) }
    }

    /** Finds pending results that can receive an invitation or notification while a profile is being removed. */
    fun participatingLotteryIds(userId: String, docs: Map<String, Map<String, Any?>>): Set<String> =
        docs.asSequence()
            .filter { (path, data) ->
                path.isLotteryPath() && (userId in data.ids("waitlist") || userId in data.ids("winners"))
            }
            .mapNotNull { (_, data) -> data.id("id") }
            .toSet()

    /**
     * Plans profile and related document mutations. Shared lotteries keep their surviving copies and
     * assign a remaining primary campsite when needed. Removed stays release their bookings, changed
     * ratings update campsite totals, and related members receive combined inbox notices.
     *
     * @param userId Firestore document ID of the deleted profile.
     * @param docs Current collection of related records, keyed by Firestore document path.
     * @return Field updates, deletions, and notices for the transaction to apply.
     * @throws IllegalArgumentException if [userId] is blank or contains a path separator.
     */
    fun build(userId: String, docs: Map<String, Map<String, Any?>>): Cleanup {
        require(userId.isDocumentId())
        val changes = linkedMapOf<String, Map<String, Any?>?>()
        val notices = linkedMapOf<String, MutableSet<String>>()
        val campsites = docs.filterKeys { it.startsWith("campsites/") && it.count { separator -> separator == '/' } == 1 }
        val removedCampsites = campsites.filterValues { it["ownerID"] == userId }.keys
            .mapTo(mutableSetOf()) { it.substringAfter('/') }
        val lotteries = docs.filterKeys { it.isLotteryPath() }
        val lotteryChanges = findLotteryChanges(userId, campsites, removedCampsites, lotteries)

        val removedLotteries = lotteryChanges.filterValues { it.campsiteIds.isEmpty() }.keys.toMutableSet()
        docs.filterKeys { it.startsWith("bookingSchedules/") }.forEach { (path, schedule) ->
            val lotteryId = schedule.id("lotteryId") ?: path.substringAfter('/')
            val periods = (schedule["campsitePeriods"] as? Map<*, *>)?.keys.orEmpty().filterIsInstance<String>()
            val campsiteIds = schedule.ids("campsiteIds") + periods
            if (lotteryId !in lotteryChanges && lotteries.none { (_, lottery) -> lottery.id("id") == lotteryId } &&
                (schedule["ownerId"] == userId || (campsiteIds.isNotEmpty() && campsiteIds.all { it in removedCampsites }))
            ) {
                removedLotteries += lotteryId
            }
        }

        val lotteryLabels = lotteries.values.groupBy { it.id("id") }.mapValues { (_, copies) ->
            (copies.firstOrNull { it["isPrimary"] == true } ?: copies.first()).ids("campsiteIds").firstOrNull()
        }
        val removedReservations = docs.filter { (path, reservation) ->
            val lotteryId = reservation.id("lotteryId")
            val formerEntrant = lotteryId != null && (reservation["entrantId"] as? String)?.isBlank() == true &&
                path.substringAfter('/') == "${lotteryId}_$userId"
            path.startsWith("reservations/") &&
                (reservation["entrantId"] == userId || formerEntrant || reservation["campsiteId"] in removedCampsites ||
                    reservation["lotteryId"] in removedLotteries ||
                    (reservation["ownerId"] == userId && reservation.id("lotteryId") !in lotteryChanges))
        }.keys.mapTo(mutableSetOf()) { it.substringAfter('/') }

        /** Accumulates distinct notice text for a surviving recipient with a usable profile ID. */
        fun notify(recipientId: String?, message: String) {
            if (recipientId != null && recipientId != userId && recipientId.isDocumentId()) {
                notices.getOrPut(recipientId) { linkedSetOf() }.add(message)
            }
        }

        fun campsiteLabel(campsiteId: String): String =
            (campsites["campsites/$campsiteId"]?.get("name") as? String)?.takeIf { it.isNotBlank() } ?: campsiteId

        fun campsiteRemovedMessage(campsiteId: String, lotteryContinues: Boolean): String {
            val campsite = campsiteLabel(campsiteId)
            return if (lotteryContinues) {
                "The campsite “$campsite” was removed from a lottery you joined. The lottery still has other campsites."
            } else "The campsite “$campsite” is no longer available."
        }

        fun lotteryRemovedMessage(lotteryId: String?): String {
            val label = lotteryLabels[lotteryId]?.let(::campsiteLabel)
            return if (label == null) "A lottery you joined was taken down."
            else "The lottery for “$label” was taken down."
        }

        fun bookingRemovedMessage(campsiteId: String?): String =
            if (campsiteId == null) "An invitation or reservation of yours was removed."
            else "Your reservation at “${campsiteLabel(campsiteId)}” was cancelled."

        // Delete the affected copies and keep the remaining copies consistent.
        lotteries.forEach { (path, lottery) ->
            val lotteryId = lottery.id("id")
            val change = lotteryChanges[lotteryId]
            val campsiteId = path.split('/')[1]
            val removeLottery = lotteryId in removedLotteries
            if (removeLottery || change?.removedCampsiteIds?.isNotEmpty() == true) {
                val messages = if (removeLottery) listOf(lotteryRemovedMessage(lotteryId))
                else change?.removedCampsiteIds.orEmpty().map { campsiteRemovedMessage(it, lotteryContinues = true) }
                (lottery.ids("waitlist") + lottery.ids("winners")).forEach { recipient ->
                    messages.forEach { notify(recipient, it) }
                }
            }

            if (campsiteId in removedCampsites || removeLottery) {
                changes[path] = null
                if (campsiteId !in removedCampsites && path.endsWith("/current") &&
                    campsites["campsites/$campsiteId"]?.get("inLottery") == true
                ) {
                    changes["campsites/$campsiteId"] = mapOf("inLottery" to false)
                }
                return@forEach
            }

            val fields = linkedMapOf<String, Any?>()
            if (change != null) {
                if (change.campsiteIds != lottery.ids("campsiteIds")) fields["campsiteIds"] = change.campsiteIds
                if (change.ownerId != lottery["ownerId"]) fields["ownerId"] = change.ownerId
                val isPrimary = change.primaryCampsiteId == campsiteId
                if (lottery["isPrimary"] != isPrimary) fields["isPrimary"] = isPrimary
            }
            listOf("waitlist", "winners").forEach { field ->
                val members = lottery[field] as? List<*>
                if (members?.contains(userId) == true) fields[field] = members.filterNot { it == userId }
            }
            if (lottery["createdById"] == userId) fields["createdById"] = ""
            if (fields.isNotEmpty()) changes[path] = fields
        }

        val removedRatingStars = mutableMapOf<String, MutableList<Int>>()
        docs.forEach { (path, data) ->
            val documentId = path.substringAfterLast('/')
            val lotteryId = data.id("lotteryId")
            val campsiteId = data.id("campsiteId")
            val lotteryChange = lotteryChanges[lotteryId]
            when (path.substringBeforeLast('/')) {
                "campsites" -> if (documentId in removedCampsites) changes[path] = null
                "bookingSchedules" -> {
                    val scheduleLotteryId = lotteryId ?: documentId
                    val scheduleChange = lotteryChanges[scheduleLotteryId]
                    val removeSchedule = scheduleLotteryId in removedLotteries
                    val fields = linkedMapOf<String, Any?>()
                    val bookings = (data["bookings"] as? List<*>).orEmpty().filterNot { item ->
                        val booking = item as? Map<*, *> ?: return@filterNot false
                        val bookingEntrant = booking.id("entrantId")
                        val bookingCampsite = booking.id("campsiteId")
                        val remove = removeSchedule || bookingEntrant == userId || bookingCampsite in removedCampsites
                        if (remove) {
                            notify(bookingEntrant, bookingRemovedMessage(bookingCampsite))
                            if (bookingEntrant == userId) {
                                val owner = scheduleChange?.ownerId?.takeIf { it.isNotEmpty() } ?: data.id("ownerId")
                                notify(owner, "An entrant’s booking was cancelled because the profile was deleted.")
                            }
                        }
                        remove
                    }
                    if (removeSchedule) {
                        changes[path] = null
                    } else {
                        if (data["bookings"] is List<*> && bookings != data["bookings"]) fields["bookings"] = bookings
                        val campsiteIds = data.ids("campsiteIds")
                        val remainingIds = campsiteIds.filterNot { it in removedCampsites }
                        if (remainingIds != campsiteIds) fields["campsiteIds"] = remainingIds
                        val periods = data["campsitePeriods"] as? Map<*, *>
                        if (periods?.keys?.any { it in removedCampsites } == true) {
                            fields["campsitePeriods"] = periods.filterKeys { it !in removedCampsites }
                        }
                        if (scheduleChange != null && scheduleChange.ownerId != data["ownerId"]) {
                            fields["ownerId"] = scheduleChange.ownerId
                        }
                        if (fields.isNotEmpty()) changes[path] = fields
                    }
                }
                "reservations" -> {
                    val entrant = data.id("entrantId")
                    val owner = lotteryChange?.ownerId?.takeIf { it.isNotEmpty() } ?: data.id("ownerId")
                    if (documentId in removedReservations) {
                        changes[path] = null
                        if (data["status"] == "INVITED" || data["status"] == "RESERVED") {
                            notify(entrant, bookingRemovedMessage(campsiteId))
                            val message = if (entrant == userId) {
                                "An entrant’s booking was cancelled because the profile was deleted."
                            } else {
                                "A booking you managed was cancelled because its campsite or lottery was taken down."
                            }
                            notify(owner, message)
                        }
                    } else if (lotteryChange != null && owner != data["ownerId"]) {
                        changes[path] = mapOf("ownerId" to owner)
                        if (data["status"] == "INVITED" || data["status"] == "RESERVED") {
                            notify(entrant, "A remaining campsite owner is now managing your lottery reservation.")
                        }
                    }
                }
                "users" -> if (documentId != userId) {
                    val fields = linkedMapOf<String, Any?>()
                    val joined = (data["joinedLotteries"] as? List<*>).orEmpty().mapNotNull { item ->
                        val entry = item as? Map<*, *> ?: return@mapNotNull item
                        val joinedLottery = entry.id("lotteryId")
                        val joinedCampsite = entry.id("campsiteName")
                        if (joinedLottery in removedLotteries) {
                            notify(documentId, lotteryRemovedMessage(joinedLottery))
                            null
                        } else if (joinedCampsite != null && joinedCampsite in removedCampsites) {
                            val replacement = lotteryChanges[joinedLottery]?.primaryCampsiteId
                            notify(documentId, campsiteRemovedMessage(joinedCampsite, lotteryContinues = replacement != null))
                            replacement?.let { survivor ->
                                entry.entries.associate { it.key.toString() to it.value } + ("campsiteName" to survivor)
                            }
                        } else item
                    }
                    if (data["joinedLotteries"] is List<*> && joined != data["joinedLotteries"]) fields["joinedLotteries"] = joined
                    val owned = data.ids("campsiteIds")
                    val surviving = owned.filterNot { it in removedCampsites }
                    if (surviving != owned) fields["campsiteIds"] = surviving
                    if (fields.isNotEmpty()) changes[path] = fields
                }
                PENDING_NOTIFICATION_DRAWS -> {
                    val fields = linkedMapOf<String, Any?>()
                    val recipients = data["remainingEntrantIds"] as? List<*>
                    val winners = data["winnerIds"] as? List<*>
                    if (documentId in removedLotteries) {
                        (data.ids("remainingEntrantIds") + data.ids("winnerIds")).forEach {
                            notify(it, lotteryRemovedMessage(documentId))
                        }
                        changes[path] = null
                    } else {
                        if (recipients?.contains(userId) == true) {
                            val remaining = recipients.filterNot { it == userId }
                            if (remaining.isEmpty()) {
                                changes[path] = null
                                return@forEach
                            }
                            fields["remainingEntrantIds"] = remaining
                        }
                        if (winners?.contains(userId) == true) fields["winnerIds"] = winners.filterNot { it == userId }
                        val removedCampsite = data.id("campsiteName")
                        if (removedCampsite != null && removedCampsite in removedCampsites) {
                            val nextCampsite = lotteryChanges[documentId]?.primaryCampsiteId
                            if (nextCampsite != null) fields["campsiteName"] = nextCampsite
                            data.ids("remainingEntrantIds").forEach {
                                notify(it, campsiteRemovedMessage(removedCampsite, lotteryContinues = nextCampsite != null))
                            }
                        }
                        if (fields.isNotEmpty()) changes[path] = fields
                    }
                }
                SYSTEM_NOTIFICATIONS -> {
                    val removedResult = lotteryId in removedLotteries &&
                        (data["type"] == "WIN" || data["type"] == "LOSE")
                    if (removedResult) notify(data.id("userId"), lotteryRemovedMessage(lotteryId))
                    if (removedResult || data["userId"] == userId) changes[path] = null
                }
                "messages" -> if (data["senderId"] == userId || data["recipientId"] == userId ||
                    data.id("reservationId") in removedReservations || campsiteId in removedCampsites || lotteryId in removedLotteries
                ) {
                    changes[path] = null
                }
                "ratings", "reviews" -> if (data["entrantId"] == userId || campsiteId in removedCampsites) {
                    changes[path] = null
                    if (path.startsWith("ratings/") && campsiteId != null && campsiteId !in removedCampsites) {
                        val stars = (data["stars"] as? Number)?.toInt()
                        if (stars != null) removedRatingStars.getOrPut(campsiteId) { mutableListOf() }.add(stars)
                    }
                }
            }
        }

        removedRatingStars.forEach { (campsiteId, stars) ->
            val path = "campsites/$campsiteId"
            val campsite = campsites[path] ?: return@forEach
            val storedTotals = RatingTotals(
                total = (campsite["ratingTotal"] as? Number)?.toLong() ?: 0,
                count = (campsite["ratingCount"] as? Number)?.toLong() ?: 0
            )
            val totals = stars.fold(storedTotals) { current, removed -> current.replace(removed, null) }
            changes[path] = changes[path].orEmpty() + mapOf(
                "rating" to totals.average,
                "ratingTotal" to totals.total,
                "ratingCount" to totals.count
            )
        }
        changes["users/$userId"] = null
        return Cleanup(changes, notices.mapValues { it.value.joinToString(" ") }, removedCampsites, removedLotteries, removedReservations)
    }

    /** Chooses a surviving primary campsite and reevaluates ownership after a primary or owner change. */
    private fun findLotteryChanges(
        userId: String,
        campsites: Map<String, Map<String, Any?>>,
        removedCampsites: Set<String>,
        lotteries: Map<String, Map<String, Any?>>
    ): Map<String, LotteryChange> {
        val changes = linkedMapOf<String, LotteryChange>()
        lotteries.entries.groupBy { it.value.id("id") }.forEach { (lotteryId, copies) ->
            if (lotteryId == null) return@forEach
            val primary = copies.firstOrNull { it.value["isPrimary"] == true } ?: copies.first()
            val originalCampsites = (primary.value.ids("campsiteIds") +
                copies.flatMap { it.value.ids("campsiteIds") }).distinct()
            val copyCampsites = copies.map { it.key.split('/')[1] }
            val lostCampsites = (originalCampsites + copyCampsites)
                .distinct().filter { it in removedCampsites }
            if (lostCampsites.isEmpty() && copies.none { it.value["ownerId"] == userId }) return@forEach

            val survivingCampsites = originalCampsites.filter {
                it in copyCampsites && it !in removedCampsites && "campsites/$it" in campsites
            }
            val previousPrimary = primary.key.split('/')[1]
            val nextPrimary = previousPrimary.takeIf { it in survivingCampsites } ?: survivingCampsites.firstOrNull()
            val previousOwner = primary.value.id("ownerId")
            val nextOwner = if (previousOwner == userId || previousPrimary != nextPrimary) {
                campsites["campsites/$nextPrimary"]?.id("ownerID").orEmpty()
            } else previousOwner.orEmpty()
            changes[lotteryId] = LotteryChange(survivingCampsites, lostCampsites, nextPrimary, nextOwner)
        }
        return changes
    }

    /** Recognizes current or historical document paths under a campsite’s `lottery` subcollection. */
    private fun String.isLotteryPath(): Boolean =
        split('/').let { parts -> parts.size == 4 && parts[0] == "campsites" && parts[2] == "lottery" }

    /** Checks whether this value can be used as one Firestore path segment. */
    private fun String.isDocumentId(): Boolean = isNotBlank() && '/' !in this

    /** Reads a single usable Firestore document ID from a stored map. */
    private fun Map<*, *>.id(key: String): String? = (get(key) as? String)?.takeIf { it.isDocumentId() }

    /** Reads string entries from a stored list, defaulting absent or nonlist fields to an empty list. */
    private fun Map<*, *>.ids(key: String): List<String> = (get(key) as? List<*>).orEmpty().filterIsInstance<String>()
}
