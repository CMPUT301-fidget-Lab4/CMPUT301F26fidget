package com.example.myapplication.campsite

import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.util.CustomClassMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.*

/** Exercises the writes in the repository's transaction against the same campsite and profile. */
class CampsiteOwnershipWritesTest {
    private val db = mock(FirebaseFirestore::class.java, RETURNS_DEEP_STUBS)
    private val repository = CampsiteRepository(db, mock(LotteryRepository::class.java, RETURNS_DEEP_STUBS))
    private val transaction = mock(Transaction::class.java, RETURNS_DEEP_STUBS)
    private val campsite = Campsite(name = "Pine", ownerID = "owner", tags = listOf("Forest", "Hiking"))
    private val site = db.collection("campsites").document(campsite.name)
    private val owner = db.collection("users").document(campsite.ownerID)

    init {
        doAnswer { call ->
            try {
                call.getArgument<Transaction.Function<Void>>(0).apply(transaction)
                Tasks.forResult<Void>(null)
            } catch (error: Exception) {
                Tasks.forException<Void>(error)
            }
        }.`when`(db).runTransaction<Void>(any())
    }

    @Test fun registrationCreatesTheSiteAndAddsItsIdInOneTransaction() {
        val addId = mock(FieldValue::class.java)
        mockStatic(FieldValue::class.java).use { fields ->
            fields.`when`<FieldValue> { FieldValue.arrayUnion(campsite.name) }.thenReturn(addId)
            assertTrue(repository.addCampsite(campsite).isSuccessful)
            verify(transaction).set(site, campsite)
            verify(transaction).update(owner, "campsiteIds", addId)
            val savedFields = CustomClassMapper.convertToPlainJavaTypes(campsite) as Map<*, *>
            assertEquals(campsite.tags, savedFields["tags"])
        }
    }

    @Test fun duplicateNameDoesNotOverwriteTheSiteOrAssignItToAnotherOwner() {
        `when`(transaction.get(site).exists()).thenReturn(true)
        clearInvocations(transaction)
        assertTrue(repository.addCampsite(campsite).exception is IllegalStateException)
        verify(transaction).get(site)
        verifyNoMoreInteractions(transaction)
    }

    @Test fun editingWritesTagsAsAnArrayOnTheCampsiteDocument() {
        `when`(transaction.get(site).exists()).thenReturn(true)
        val location = CampsiteLocation("Edmonton")
        val tags = listOf("Lake", "Pet friendly")

        assertTrue(repository.updateCampsiteDetails(campsite.name, location, "Near the lake", 4, tags).isSuccessful)
        verify(transaction).update(site, mapOf(
            "location" to location,
            "description" to "Near the lake",
            "occupancy" to 4,
            "tags" to tags
        ))
    }

    @Test fun deletionRemovesTheSiteAndItsIdInOneTransaction() {
        `when`(transaction.get(site).exists()).thenReturn(true)
        `when`(transaction.get(site).getString("ownerID")).thenReturn(campsite.ownerID)
        `when`(transaction.get(owner).exists()).thenReturn(true)
        val removeId = mock(FieldValue::class.java)
        mockStatic(FieldValue::class.java).use { fields ->
            fields.`when`<FieldValue> { FieldValue.arrayRemove(campsite.name) }.thenReturn(removeId)
            assertTrue(repository.deleteCampsite(campsite).isSuccessful)
            verify(transaction).update(owner, "campsiteIds", removeId)
            verify(transaction).delete(site)
        }
    }

    @Test fun deletionCannotBreakAnActiveCoHostLottery() {
        `when`(transaction.get(site).exists()).thenReturn(true)
        `when`(transaction.get(site).getString("ownerID")).thenReturn(campsite.ownerID)
        val lottery = site.collection("lottery").document("current")
        `when`(transaction.get(lottery).getBoolean("acceptsCoHosts")).thenReturn(true)
        `when`(transaction.get(lottery).getBoolean("drawn")).thenReturn(false)

        assertTrue(repository.deleteCampsite(campsite).exception is IllegalStateException)
        verify(transaction, never()).delete(site)
        verify(transaction, never()).update(eq(owner), eq("campsiteIds"), any())
    }
}
