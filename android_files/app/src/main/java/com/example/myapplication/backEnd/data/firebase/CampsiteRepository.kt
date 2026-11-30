package com.example.myapplication.data.firebase

import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import java.util.Collections
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Loads, saves and deletes campsites in Firestore, and keeps a live list of them.
 *
 * Campsites are stored at `campsites/{name}`. [snapshots] exposes the loaded sites with
 * their latest lotteries and booking schedules from the corresponding listeners.
 *
 * @param sharedLotteryRepository Supplies the same lottery records used by other features.
 * @param onOwnershipSnapshot Receives campsite document IDs grouped by their stored owner
 * after each successful campsite snapshot. [UserRepository] uses these IDs for older profiles.
 */
class CampsiteRepository(
    private val db: FirebaseFirestore = Firebase.firestore,
    sharedLotteryRepository: LotteryRepository? = null,
    onOwnershipSnapshot: (Map<String, List<String>>) -> Unit = {}
) {
    /** The display records and the availability catalog that was used to attach their schedules. */
    data class Snapshot(
        val campsitesMap: Map<String, Campsite> = emptyMap(),
        val bookingSchedules: BookingScheduleRepository.Catalog = BookingScheduleRepository.Catalog()
    )

    private val campsiteRef = db.collection("campsites")
    private val currentSnapshot = MutableStateFlow(Snapshot())
    /** Live listings with the lottery and booking relations used by campsite routes and filters. */
    val snapshots: StateFlow<Snapshot> = currentSnapshot.asStateFlow()

    // The lottery index resolves references to these document objects. Published snapshots
    // hold separate campsite instances so attaching newer relations cannot change an older view.
    @Volatile private var campsiteRecords: Map<String, Campsite> = emptyMap()

    /** The current document records for synchronous lookups. Observe [snapshots] for updates. */
    val campsitesMap: Map<String, Campsite> get() = campsiteRecords
    /** Current listing documents as a list for one-time reads. Observe [snapshots] for changes. */
    val campsites: List<Campsite> get() = campsiteRecords.values.toList()
    /** Latest published availability catalog, including any refresh or cache status. */
    val bookingSchedules: BookingScheduleRepository.Catalog get() = snapshots.value.bookingSchedules

    private val scheduleRepository = BookingScheduleRepository(db)
    private val lotteryRepository = sharedLotteryRepository ?: LotteryRepository(db, campsiteLookup = ::findCampsite)
    private val lotteryCollectionListener = lotteryRepository.observeLotteries { publishSnapshot() }

    /**
     * Attaches the current lottery and schedule relations to the lookup records and publishes new
     * listing instances so later relation refreshes leave previously published instances intact.
     */
    private fun publishSnapshot(catalog: BookingScheduleRepository.Catalog = bookingSchedules) {
        val lotteries = lotteryRepository.allLotteries.values
        val sites = campsiteRecords.mapValues { (id, campsite) ->
            val siteLotteries = lotteries.filter { id in it.campsites }
            val siteSchedules = catalog.byCampsite?.get(id).orEmpty()
            campsite.lotteryCollection = siteLotteries
            campsite.bookingSchedules = siteSchedules
            campsite.copyWithRelations(siteLotteries, siteSchedules)
        }
        currentSnapshot.value = Snapshot(Collections.unmodifiableMap(sites), catalog)
    }

    private var scheduleListener: ListenerRegistration? = null
    private var scheduleGeneration = 0
    private var closed = false
    private val campsiteListener: ListenerRegistration

    /**
     * Stops the campsite and schedule listeners and closes the lottery listener, including when its repository was shared.
     */
    fun close() {
        closed = true
        scheduleGeneration++
        scheduleListener?.remove()
        campsiteListener.remove()
        lotteryCollectionListener.remove()
        lotteryRepository.close()
    }

    /**
     * Restarts the schedule listener while keeping previously loaded availability visible.
     * Callbacks from a replaced listener are ignored.
     */
    fun retryBookingSchedules() {
        if (closed) return
        val generation = ++scheduleGeneration
        scheduleListener?.remove()
        currentSnapshot.update { it.copy(bookingSchedules = it.bookingSchedules.copy(checking = true, error = null)) }
        scheduleListener = scheduleRepository.observeSchedules(
            onError = { error ->
                if (generation == scheduleGeneration) {
                    currentSnapshot.update {
                        it.copy(bookingSchedules = it.bookingSchedules.copy(checking = false, error = error))
                    }
                }
            },
            onChange = { catalog ->
                if (generation == scheduleGeneration) {
                    publishSnapshot(catalog)
                }
            }
        )
    }

    init {
        lotteryRepository.startListening()
        retryBookingSchedules()
        campsiteListener = campsiteRef.addSnapshotListener { snapshot, error ->
            if (closed || error != null || snapshot == null) {
                return@addSnapshotListener
            }

            val records = mutableMapOf<String, Campsite>()
            val campsiteIdsByOwner = mutableMapOf<String, MutableList<String>>()
            snapshot.documents.forEach { document ->
                val campsite = document.toObject(Campsite::class.java)
                if (campsite != null) {
                    records[document.id] = campsite
                    if (campsite.ownerID.isNotBlank()) {
                        campsiteIdsByOwner.getOrPut(campsite.ownerID) { mutableListOf() }.add(document.id)
                    }
                }
            }

            campsiteRecords = Collections.unmodifiableMap(records)
            onOwnershipSnapshot(campsiteIdsByOwner)
            lotteryRepository.refreshReferences()
            publishSnapshot()
        }
    }

    /**
     * Registers a campsite and adds its name to the owner's stored campsite IDs in one transaction.
     * The registration form awaits the returned task before navigating back. An existing listing
     * with the same name or a missing owner profile causes the transaction to fail.
     * Firestore saves [Campsite.tags] as an array.
     */
    fun addCampsite(campsite: Campsite): Task<Void> {
        if (campsite.name.isBlank() || '/' in campsite.name || campsite.ownerID.isBlank() || '/' in campsite.ownerID) {
            return Tasks.forException(IllegalArgumentException("A valid campsite name and owner are required."))
        }
        val site = campsiteRef.document(campsite.name)
        val owner = db.collection("users").document(campsite.ownerID)
        return db.runTransaction { transaction ->
            check(!transaction.get(site).exists()) { "A campsite with that name already exists" }
            transaction.set(site, campsite)
            transaction.update(owner, "campsiteIds", FieldValue.arrayUnion(campsite.name))
            null
        }
    }

    /**
     * Checks if a campsite exists.
     *
     * This looks through the campsites already loaded from Firestore, it does not
     * make a new request to the database.
     *
     * @param campsiteName the name of the campsite, which is also its document id
     * @return true if a campsite with that name exists, false if not
     */
    fun campsiteExists(campsiteName: String): Boolean {
        return findCampsite(campsiteName) != null
    }

    /**
     * Updates a campsite's editable details in one transaction.
     * Reducing occupancy is checked against the campsite's lotteries first.
     *
     * @param campsiteName Document ID of the existing campsite.
     * @param location Replacement address and coordinates.
     * @param description Replacement description.
     * @param occupancy Positive campsite capacity.
     * @param tags Individual keywords to store in the campsite's tags array.
     * @param termsAndConditions Replacement stay policies, or `null` to leave them unchanged.
     * @return Task that fails if the details are invalid or the campsite no longer exists.
     */
    fun updateCampsiteDetails(
        campsiteName: String,
        location: CampsiteLocation,
        description: String,
        occupancy: Int,
        tags: List<String>,
        termsAndConditions: String? = null
    ): Task<Void> {
        if (campsiteName.isBlank() || '/' in campsiteName || occupancy < 1) {
            return Tasks.forException(IllegalArgumentException("Set a valid campsite and a positive occupancy."))
        }
        val document = campsiteRef.document(campsiteName)
        val changes = mapOf(
            "location" to location,
            "description" to description,
            "occupancy" to occupancy,
            "tags" to tags.toList()
        ) + (termsAndConditions?.let { mapOf("termsAndConditions" to it) } ?: emptyMap())
        return db.runTransaction { transaction ->
            val current = transaction.get(document)
            check(current.exists()) { "The campsite no longer exists." }
            if (occupancy < (current.getLong("occupancy") ?: 0L)) {
                lotteryRepository.checkCampsiteOccupancyReduction(transaction, campsiteName, occupancy)
            }
            transaction.update(document, changes)
            null
        }
    }

    /**
     * Replaces a campsite's photo.
     *
     * @param campsiteName The campsite's name, which is also its document ID.
     * @param photo The new photo, encoded as a string.
     * @return `true` after queuing the write, or `false` if the campsite is absent from the local index.
     */
    fun updateCampsitePhoto(campsiteName: String, photo: String): Boolean {
        if (!campsiteExists(campsiteName)) return false
        campsiteRef.document(campsiteName).update("photo", photo)
        return true
    }

    /**
     * Deletes the campsite and removes its ID from the stored owner's profile in one transaction.
     * An already missing campsite succeeds. An ownership change fails the task before either write.
     *
     * @param campsite Listing whose name and known owner identify the record to delete.
     * @return A task that completes after the transaction finishes.
     */
    fun deleteCampsite(campsite: Campsite): Task<Void> {
        if (campsite.name.isBlank() || '/' in campsite.name) {
            return Tasks.forException(IllegalArgumentException("Invalid campsite name."))
        }
        val site = campsiteRef.document(campsite.name)
        return db.runTransaction { transaction ->
            val saved = transaction.get(site)
            if (!saved.exists()) return@runTransaction null
            val ownerId = saved.getString("ownerID").orEmpty()
            check(ownerId == campsite.ownerID) { "The campsite owner has changed." }
            if (ownerId.isNotBlank() && '/' !in ownerId) {
                val owner = db.collection("users").document(ownerId)
                if (transaction.get(owner).exists()) {
                    transaction.update(owner, "campsiteIds", FieldValue.arrayRemove(campsite.name))
                }
            }
            transaction.delete(site)
            null
        }
    }

    /**
     * Finds a loaded campsite by name, without contacting Firestore.
     *
     * @param campsiteName The campsite's name, which is also its document ID.
     * @return The campsite, or null if none has that name.
     */
    fun findCampsite(campsiteName : String) : Campsite? = campsitesMap[campsiteName]
}
