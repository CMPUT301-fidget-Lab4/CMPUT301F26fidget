package com.example.myapplication.profile

import com.example.myapplication.features.profile.ProfileDeletionPlan
import org.junit.Assert.*
import org.junit.Test

/** Cleanup outcome invariants, independent of Firestore or Compose. */
class ProfileDeletionInvariantsTest {
    /** The plan deletes only the target profile when a legacy or complete schedule belongs to someone else. */
    @Test fun deletingUnrelatedUserDoesNotNormalizeLegacyOrCompleteSchedules() {
        val legacy = mapOf<String, Any?>("lotteryId" to "unrelated", "ownerId" to "someone", "campsiteIds" to listOf("camp"))
        val complete = legacy + mapOf("bookings" to emptyList<Any>(), "campsitePeriods" to emptyMap<String, Any>())
        val docs = mapOf("bookingSchedules/legacy" to legacy, "bookingSchedules/complete" to complete)
        val original = docs.mapValues { it.value.toMap() }
        val plan = ProfileDeletionPlan.build("deleted", docs).changes
        assertEquals(mapOf<String, Map<String, Any?>?>("users/deleted" to null), plan)
        assertEquals(original, docs)
    }

    /** Deleting a creator clears outdated creator IDs without changing surviving campsite owners or mutating the input. */
    @Test fun deletingCreatorScrubsTheirIdFromSurvivingCurrentAndHistoricalCopies() {
        val base = mapOf<String, Any?>("ownerId" to "survivor", "campsiteIds" to listOf("camp"), "isPrimary" to true,
            "waitlist" to emptyList<String>(), "winners" to emptyList<String>(), "createdById" to "deleted")
        val docs = mapOf("campsites/camp" to mapOf("ownerID" to "survivor"),
            "campsites/camp/lottery/current" to (base + ("id" to "current")),
            "campsites/camp/lottery/history_old" to (base + ("id" to "old")))
        val before = docs.mapValues { it.value.toMap() }
        val plan = ProfileDeletionPlan.build("deleted", docs).changes
        listOf("current", "history_old").forEach { copy ->
            val path = "campsites/camp/lottery/$copy"
            assertTrue("Creator cleanup must be explicitly planned for $path", plan.containsKey(path))
            val fields = plan.getValue(path)!!
            assertEquals("", fields["createdById"])
            assertEquals("survivor", (docs.getValue(path) + fields)["ownerId"])
            assertEquals(emptyList<String>(), (docs.getValue(path) + fields)["waitlist"])
        }
        assertEquals(before, docs)
    }

    @Test fun unrelatedCreatorIsPreservedAndTheDeletedEntrantsHistoryIsRemoved() {
        val lottery = mapOf<String, Any?>("id" to "lot", "ownerId" to "survivor", "createdById" to "unrelated",
            "campsiteIds" to listOf("camp"), "isPrimary" to true, "waitlist" to listOf("other"), "winners" to emptyList<String>())
        val docs = linkedMapOf("campsites/camp" to mapOf<String, Any?>("ownerID" to "survivor"), "campsites/camp/lottery/current" to lottery)
        listOf("DECLINED", "CANCELLED", "REJECTED").forEach { status ->
            docs["reservations/$status"] = mapOf("entrantId" to "deleted", "ownerId" to "survivor", "lotteryId" to "lot", "status" to status,
                "cancellationReason" to "existing-reason", "updatedAt" to 10L)
        }
        val plan = ProfileDeletionPlan.build("deleted", docs).changes
        assertFalse(plan.containsKey("campsites/camp/lottery/current"))
        listOf("DECLINED", "CANCELLED", "REJECTED").forEach { status ->
            assertNull(plan.getValue("reservations/$status"))
        }
    }

    /** Every tested reservation state is removed along with its own messages and notices. */
    @Test fun invitationsAndReservationsAreDeletedAndOnlyRelatedCommunicationsRemoved() {
        val docs = linkedMapOf<String, Map<String, Any?>>()
        listOf("INVITED", "RESERVED").forEach { status -> docs["reservations/$status"] = mapOf("entrantId" to "deleted", "status" to status) }
        docs["messages/from"] = mapOf("senderId" to "deleted", "recipientId" to "other")
        docs["messages/to"] = mapOf("senderId" to "other", "recipientId" to "deleted")
        docs["messages/unrelated"] = mapOf("senderId" to "one", "recipientId" to "two")
        docs["notifications/system/items/related"] = mapOf("userId" to "deleted")
        docs["notifications/system/items/unrelated"] = mapOf("userId" to "other")
        val plan = ProfileDeletionPlan.build("deleted", docs).changes
        listOf("INVITED", "RESERVED").forEach { status ->
            assertNull(plan.getValue("reservations/$status"))
        }
        listOf("messages/from", "messages/to", "notifications/system/items/related").forEach { assertTrue(plan.containsKey(it)); assertNull(plan[it]) }
        assertFalse(plan.containsKey("messages/unrelated"))
        assertFalse(plan.containsKey("notifications/system/items/unrelated"))
    }
    /** Sparse and orphan records outside the affected relationships are left untouched. */
    @Test fun unrelatedSparseAndOrphanLotteryCopiesAreNotNormalizedOrDeleted() {
        val docs = mapOf(
            "campsites/camp" to mapOf<String, Any?>("ownerID" to "survivor"),
            "campsites/camp/lottery/current" to mapOf("id" to "sparse", "ownerId" to "survivor", "campsiteIds" to listOf("camp")),
            "campsites/camp/lottery/history_orphan" to mapOf("id" to "orphan", "ownerId" to "survivor", "campsiteIds" to emptyList<String>()))
        val plan = ProfileDeletionPlan.build("deleted", docs).changes
        assertEquals(mapOf<String, Map<String, Any?>?>("users/deleted" to null), plan)
    }

    /** Terminal reservations at the removed site are deleted, and a surviving invitation keeps its status and gains the new owner. */
    @Test fun removedCampsiteDeletesItsReservationsAndPreservesOtherCampsitesReservations() {
        val shared = mapOf<String, Any?>("id" to "lot", "ownerId" to "deleted", "createdById" to "someone",
            "campsiteIds" to listOf("gone", "kept"), "waitlist" to emptyList<String>(), "winners" to listOf("entrant"))
        val docs = linkedMapOf<String, Map<String, Any?>>(
            "campsites/gone" to mapOf("ownerID" to "deleted"),
            "campsites/kept" to mapOf("ownerID" to "survivor"),
            "campsites/gone/lottery/current" to (shared + ("isPrimary" to true)),
            "campsites/kept/lottery/current" to (shared + ("isPrimary" to false)))
        listOf("CANCELLED", "REJECTED").forEach { status -> docs["reservations/$status"] = mapOf(
            "lotteryId" to "lot", "ownerId" to "deleted", "entrantId" to "entrant", "campsiteId" to "gone", "status" to status,
            "bookingStart" to "2035-01-01T00:00", "bookingEnd" to "2035-01-02T00:00", "updatedAt" to 10L) }
        docs["reservations/unaffected"] = mapOf("lotteryId" to "lot", "ownerId" to "deleted", "entrantId" to "other", "campsiteId" to "kept", "status" to "INVITED")
        docs["reservations/unrelated-terminal"] = mapOf("lotteryId" to "unrelated", "ownerId" to "elsewhere", "entrantId" to "other", "campsiteId" to "unrelated", "status" to "REJECTED", "cancellationReason" to "existing")
        val plan = ProfileDeletionPlan.build("deleted", docs).changes
        listOf("CANCELLED", "REJECTED").forEach { status ->
            assertNull(plan.getValue("reservations/$status"))
        }
        val unaffected = docs.getValue("reservations/unaffected") + plan.getValue("reservations/unaffected")!!
        assertEquals("INVITED", unaffected["status"])
        assertFalse(unaffected.containsKey("cancellationReason"))
        assertEquals("survivor", unaffected["ownerId"])
        assertFalse(plan.containsKey("reservations/unrelated-terminal"))
    }

    /** Cleanup removes feedback connected through either author or campsite and recomputes retained ratings. */
    @Test fun deletingProfileRemovesItsFeedbackAndFeedbackOnItsCampsites() {
        val docs = mapOf(
            "users/deleted" to mapOf("name" to "Former owner"),
            "campsites/gone" to mapOf("ownerID" to "deleted", "ratingTotal" to 3L, "ratingCount" to 1L),
            "campsites/kept" to mapOf("ownerID" to "survivor", "ratingTotal" to 9L, "ratingCount" to 2L, "rating" to 4.5),
            "ratings/kept_deleted" to mapOf("campsiteId" to "kept", "entrantId" to "deleted", "stars" to 5L),
            "ratings/kept_other" to mapOf("campsiteId" to "kept", "entrantId" to "other", "stars" to 4L),
            "ratings/gone_other" to mapOf("campsiteId" to "gone", "entrantId" to "other", "stars" to 3L),
            "reviews/kept_deleted" to mapOf("campsiteId" to "kept", "entrantId" to "deleted"),
            "reviews/kept_other" to mapOf("campsiteId" to "kept", "entrantId" to "other"),
            "reviews/gone_other" to mapOf("campsiteId" to "gone", "entrantId" to "other")
        )

        val plan = ProfileDeletionPlan.build("deleted", docs).changes

        listOf("ratings/kept_deleted", "ratings/gone_other", "reviews/kept_deleted", "reviews/gone_other")
            .forEach { assertNull(plan.getValue(it)) }
        assertFalse(plan.containsKey("ratings/kept_other"))
        assertFalse(plan.containsKey("reviews/kept_other"))
        assertEquals(mapOf("ratingTotal" to 4L, "ratingCount" to 1L, "rating" to 4.0), plan["campsites/kept"])
    }

    /** The plan also resolves an older anonymized reservation associated with the recreated profile’s ID. */
    @Test fun deletingARecreatedProfileRemovesPreviouslyAnonymizedReservations() {
        val docs = mapOf(
            "users/returning" to mapOf("name" to "New profile"),
            "reservations/draw_returning" to mapOf(
                "lotteryId" to "draw", "entrantId" to "", "ownerId" to "owner",
                "status" to "CANCELLED", "cancellationReason" to "PROFILE_DELETED"
            ),
            "reservations/draw_other" to mapOf(
                "lotteryId" to "draw", "entrantId" to "other", "ownerId" to "owner", "status" to "RESERVED"
            ),
            "messages/old-conversation" to mapOf(
                "reservationId" to "draw_returning", "senderId" to "owner", "recipientId" to "other"
            )
        )

        val cleanup = ProfileDeletionPlan.build("returning", docs)

        assertEquals(setOf("draw_returning"), cleanup.removedReservationIds)
        assertNull(cleanup.changes.getValue("reservations/draw_returning"))
        assertNull(cleanup.changes.getValue("messages/old-conversation"))
        assertFalse(cleanup.changes.containsKey("reservations/draw_other"))
        assertTrue(cleanup.notices.isEmpty())
    }
}
