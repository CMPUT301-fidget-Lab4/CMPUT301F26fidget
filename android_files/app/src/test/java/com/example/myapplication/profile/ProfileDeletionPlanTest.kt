package com.example.myapplication.profile

import com.example.myapplication.features.profile.ProfileDeletionPlan
import org.junit.Assert.*
import org.junit.Test

/** Exercises the pure cleanup planner across campsite, lottery, reservation, and notification relationships. */
class ProfileDeletionPlanTest {
    /** Discovery finds linked profiles and both known invitation references, and detects a later membership change. */
    @Test fun discoveryIncludesMembersAndUnbookedInvitationsWhenACampsiteIsRemoved() {
        val input = fixture() + (
            "reservations/invite" to mapOf("lotteryId" to "lot", "ownerId" to "survivor", "status" to "INVITED")
        )
        val discovery = ProfileDeletionPlan.discover("owner", input)
        assertTrue("users/entrant" in discovery.paths)
        assertTrue("reservations/invite" in discovery.paths)
        assertTrue("reservations/lot_entrant" in discovery.paths)

        val path = "campsites/b/lottery/current"
        val newJoin = input + (path to (input.getValue(path) + ("waitlist" to listOf("entrant", "other", "new"))))
        assertTrue(ProfileDeletionPlan.structuralRelationshipsMatch(discovery.structuralLotteryPaths, input, input))
        assertFalse(ProfileDeletionPlan.structuralRelationshipsMatch(discovery.structuralLotteryPaths, input, newJoin))
    }

    private fun lottery(primary: Boolean) = mapOf<String, Any?>("id" to "lot", "ownerId" to "owner",
        "campsiteIds" to listOf("a", "b"), "waitlist" to listOf("entrant", "other"),
        "winners" to listOf("entrant"), "isPrimary" to primary)
    /** Provides the shared lottery and reservations from which owner and entrant cleanup paths are derived. */
    private fun fixture() = mapOf(
        "users/owner" to mapOf("name" to "Owner"),
        "users/entrant" to mapOf("name" to "Entrant"),
        "users/other" to mapOf("joinedLotteries" to listOf(mapOf("lotteryId" to "lot", "campsiteName" to "a"))),
        "campsites/a" to mapOf("ownerID" to "owner"),
        "campsites/b" to mapOf("ownerID" to "survivor"),
        "campsites/a/lottery/current" to lottery(true),
        "campsites/b/lottery/current" to lottery(false),
        "campsites/a/lottery/history_old" to (lottery(true) + mapOf("id" to "old", "campsiteIds" to listOf("a"))),
        "bookingSchedules/lot" to mapOf("lotteryId" to "lot", "ownerId" to "owner", "campsiteIds" to listOf("a", "b"),
            "campsitePeriods" to mapOf("a" to mapOf("start" to "date")),
            "bookings" to listOf(mapOf("entrantId" to "entrant", "campsiteId" to "a"), mapOf("entrantId" to "other", "campsiteId" to "b"))),
        "reservations/r" to mapOf("lotteryId" to "lot", "ownerId" to "owner", "entrantId" to "entrant", "campsiteId" to "a", "status" to "RESERVED"),
        "notifications/system/items/n" to mapOf("userId" to "entrant"),
        "messages/m" to mapOf("senderId" to "entrant", "recipientId" to "owner")
    )
    /** The surviving campsite becomes primary and its bookings remain after the affected campsite and copies are removed. */
    @Test fun ownerDeletionRemovesSubcollectionsAndPromotesSurvivingPrimary() {
        val cleanup = ProfileDeletionPlan.build("owner", fixture())
        val plan = cleanup.changes
        assertTrue(plan.containsKey("users/owner"))
        assertNull(plan["users/owner"])
        assertTrue("Owned campsite must have an explicit deletion entry", plan.containsKey("campsites/a"))
        assertNull(plan["campsites/a"])
        assertTrue(plan.containsKey("campsites/a/lottery/history_old"))
        assertTrue(plan.containsKey("campsites/a/lottery/current"))
        assertNull(plan["campsites/a/lottery/current"])
        val surviving = plan.getValue("campsites/b/lottery/current")!!
        assertEquals(true, surviving["isPrimary"])
        assertEquals(listOf("b"), surviving["campsiteIds"])
        assertEquals("survivor", surviving["ownerId"])
        assertNull(plan.getValue("reservations/r"))
        val schedule = plan.getValue("bookingSchedules/lot")!!
        assertEquals(listOf("b"), schedule["campsiteIds"])
        assertEquals(listOf(mapOf("entrantId" to "other", "campsiteId" to "b")), schedule["bookings"])
        assertFalse(cleanup.notices.getValue("entrant").isBlank())
        assertFalse(cleanup.notices.getValue("other").isBlank())
        assertFalse(cleanup.notices.containsKey("owner"))
    }
    /** Deleting an entrant removes membership and communication data while keeping other entrants’ bookings. */
    @Test fun entrantDeletionRemovesMembershipAcrossCopiesAndReleasesBooking() {
        val plan = ProfileDeletionPlan.build("entrant", fixture()).changes
        listOf("a", "b").forEach {
            val fields = plan.getValue("campsites/$it/lottery/current")!!
            assertEquals(listOf("other"), fields["waitlist"])
            assertEquals(emptyList<String>(), fields["winners"])
        }
        assertNull(plan.getValue("reservations/r"))
        assertEquals(listOf(mapOf("entrantId" to "other", "campsiteId" to "b")),
            plan.getValue("bookingSchedules/lot")!!["bookings"])
        assertTrue(plan.containsKey("messages/m"))
        assertTrue(plan.containsKey("notifications/system/items/n"))
        assertFalse(plan.containsKey("campsites/a"))
    }
    /** Once cleanup is applied, repeating the plan produces no additional related changes or notices. */
    @Test fun deletionIsIdempotentAndPreservesUnrelatedData() {
        val docs = fixture()
        val plan = ProfileDeletionPlan.build("owner", docs).changes
        val after = docs.toMutableMap()
        plan.forEach { (path, fields) -> if (fields == null) after.remove(path) else after[path] = after.getValue(path) + fields }
        val second = ProfileDeletionPlan.build("owner", after)
        assertEquals(mapOf<String, Map<String, Any?>?>("users/owner" to null), second.changes)
        assertTrue(second.notices.isEmpty())
        assertEquals(docs["users/entrant"], after["users/entrant"])
    }

    /** A partial result retains its remaining recipients, while a result with no recipients left is removed. */
    @Test fun deletingAnEntrantRemovesTheirPendingResultAndKeepsOtherRecipients() {
        val docs = fixture() + mapOf(
            "notifications/system/pendingDraws/lot" to mapOf("campsiteName" to "a", "remainingEntrantIds" to listOf("entrant", "other"),
                "winnerIds" to listOf("entrant", "other")),
            "notifications/system/pendingDraws/last" to mapOf("campsiteName" to "b", "remainingEntrantIds" to listOf("entrant"),
                "winnerIds" to emptyList<String>()),
            "notifications/system/pendingDraws/unrelated" to mapOf("campsiteName" to "c", "remainingEntrantIds" to listOf("other"),
                "winnerIds" to listOf("other"))
        )

        val plan = ProfileDeletionPlan.build("entrant", docs).changes

        assertEquals(mapOf("remainingEntrantIds" to listOf("other"), "winnerIds" to listOf("other")),
            plan.getValue("notifications/system/pendingDraws/lot"))
        assertNull(plan.getValue("notifications/system/pendingDraws/last"))
        assertFalse(plan.containsKey("notifications/system/pendingDraws/unrelated"))
    }

    /** Removing the final campsite retires the lottery and clears linked membership and reservation data. */
    @Test fun lastCampsiteDeletionRemovesLotteryScheduleAndLinkedRecords() {
        val docs = fixture().toMutableMap()
        docs["campsites/b"] = mapOf("ownerID" to "owner")
        docs["notifications/system/pendingDraws/lot"] = mapOf(
            "remainingEntrantIds" to listOf("entrant", "other"),
            "winnerIds" to listOf("entrant"),
            "campsiteName" to "a"
        )
        docs["notifications/system/items/lot_entrant"] = mapOf("lotteryId" to "lot", "userId" to "entrant", "type" to "WIN")
        docs["messages/booking"] = mapOf("reservationId" to "r", "senderId" to "entrant", "recipientId" to "other")
        val cleanup = ProfileDeletionPlan.build("owner", docs)
        val plan = cleanup.changes
        assertTrue(plan.containsKey("campsites/b/lottery/current"))
        assertNull(plan["campsites/b/lottery/current"])
        listOf("bookingSchedules/lot", "reservations/r", "notifications/system/pendingDraws/lot", "notifications/system/items/lot_entrant",
            "messages/booking").forEach { assertNull(plan.getValue(it)) }
        assertEquals(emptyList<Any>(), plan.getValue("users/other")!!["joinedLotteries"])
        assertEquals(setOf("entrant", "other"), cleanup.notices.keys)
    }
}
