package com.example.myapplication.profile

import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.features.profile.JoinedLottery
import com.example.myapplication.features.profile.User
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.util.CustomClassMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** Checks field-level Firestore profile updates and legacy profile-image decoding. */
class ProfileUpdateTest {
    /** A contact edit writes only changed form fields, leaving stored membership and concurrent image changes intact. */
    @Test
    fun `editing contact details preserves membership and concurrent profile image changes`() {
        val before = User(
            userType = "admin", name = "Before", email = "before@example.com", phoneNumber = "1234",
            deviceID = "profile", campsiteIds = listOf("pine"),
            joinedLotteries = listOf(JoinedLottery("weekend", "cedar")), profileImage = "b2xk"
        )
        val afterForm = before.copy(
            name = "After", email = "after@example.com", phoneNumber = "5678", lotteryAlertsEnabled = false
        )
        val fixture = ProfileWriteFixture()

        val persisted = fixture.repository.updateUser(afterForm, before)

        assertSame(fixture.write, persisted)
        verify(fixture.profile).update(mapOf(
            "name" to "After",
            "email" to "after@example.com",
            "phoneNumber" to "5678",
            "lotteryAlertsEnabled" to false
        ))
        verify(fixture.profile, never()).set(any(User::class.java))
    }

    /** An omitted legacy field decodes as empty, and removing a saved image issues a Firestore field deletion. */
    @Test
    fun `a legacy profile can add replace and remove its image`() {
        val fixture = ProfileWriteFixture()
        `when`(fixture.profile.id).thenReturn("profile")
        val legacy = CustomClassMapper.convertToCustomClass(
            mapOf("name" to "Entrant", "userType" to "entrant"), User::class.java, fixture.profile
        )
        assertEquals("", legacy.profileImage)

        val added = legacy.copy(profileImage = "Zmlyc3Q=")
        val replaced = added.copy(profileImage = "c2Vjb25k")
        val removed = replaced.copy(name = "Updated entrant", profileImage = "")

        val reloaded = CustomClassMapper.convertToCustomClass(
            mapOf("name" to "Entrant", "userType" to "entrant", "profileImage" to replaced.profileImage),
            User::class.java,
            fixture.profile
        )
        assertEquals(replaced, reloaded)

        assertSame(fixture.write, fixture.repository.updateUser(added, legacy))
        assertSame(fixture.write, fixture.repository.updateUser(replaced, added))
        assertSame(fixture.write, fixture.repository.updateUser(removed, replaced))

        verify(fixture.profile).update(mapOf("profileImage" to added.profileImage))
        verify(fixture.profile).update(mapOf("profileImage" to replaced.profileImage))
        verify(fixture.profile).update(mapOf("name" to removed.name, "profileImage" to FieldValue.delete()))
    }

    /** Captures partial profile updates and owns the task returned to the caller. */
    private class ProfileWriteFixture {
        val profile = mock(DocumentReference::class.java)
        @Suppress("UNCHECKED_CAST")
        val write = mock(Task::class.java) as Task<Void>

        val repository: UserRepository

        init {
            val firestore = mock(FirebaseFirestore::class.java)
            val profiles = mock(CollectionReference::class.java)
            `when`(firestore.collection("users")).thenReturn(profiles)
            `when`(profiles.document("profile")).thenReturn(profile)
            `when`(profile.update(anyMap<String, Any?>())).thenReturn(write)
            val listener = mock(ListenerRegistration::class.java)
            `when`(profiles.addSnapshotListener(eq(MetadataChanges.INCLUDE), any<EventListener<QuerySnapshot>>()))
                .thenReturn(listener)
            repository = UserRepository("profile", firestore)
        }
    }
}
