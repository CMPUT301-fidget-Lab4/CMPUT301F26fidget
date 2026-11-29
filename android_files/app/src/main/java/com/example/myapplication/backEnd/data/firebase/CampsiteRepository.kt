package com.example.myapplication.data.firebase

import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore

/**
 * Loads, saves and deletes campsites in Firestore, and keeps a live list of them.
 *
 * Campsites are stored at campsites/{name}. A snapshot listener keeps [campsites] and
 * [campsitesMap] up to date, and each campsite's lotteries and booking schedules are
 * attached from [LotteryRepository] and [BookingScheduleRepository].
 *
 * Campsite is a plain model, so this repository tells screens about changes: every
 * change bumps a revision counter and hands out new copies of the list and map.
 *
 * Outstanding issues:
 * - This repository still uses Compose state to notify screens; ideally a
 *   controller/ViewModel would own that state.
 * - Campsite names are used as document IDs, so a campsite can't be renamed safely.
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
    private val campsiteRef = db.collection("campsites")

    private val _campsites = mutableStateListOf<Campsite>()

    private val _campsitesMap = mutableStateMapOf<String, Campsite>()


    /** Changes whenever campsites or their attached lotteries/schedules change. */
    private var campsitesRevision by mutableStateOf(0)

    /** Reading the revision makes screens that read campsites redraw when it changes. */
    private fun readRelationsRevision(): Int = campsitesRevision

    // Copies handed to screens; replaced whenever the revision changes.
    private var exposedRevision = -1
    private var exposedCampsites: List<Campsite> = emptyList()
    private var exposedCampsitesMap: Map<String, Campsite> = emptyMap()

    /** Rebuilds the list and document-ID lookup once per revision, including changes to attached lotteries and schedules. */
    private fun refreshExposedCopies() {
        val revision = readRelationsRevision()
        if (revision != exposedRevision) {
            exposedCampsites = _campsites.toList()
            exposedCampsitesMap = _campsitesMap.toMap()
            exposedRevision = revision
        }
    }

    /** Latest list of loaded campsites with their attached lotteries and booking schedules. */
    val campsites: List<Campsite>
        get() {
            refreshExposedCopies()
            return exposedCampsites
        }

    /** Latest campsite records keyed by Firestore document ID for details and ownership lookups. */
    val campsitesMap: Map<String, Campsite>
        get() {
            refreshExposedCopies()
            return exposedCampsitesMap
        }

    /** Most recent availability catalog, including the loading or error state shown by the campsite list. */
    var bookingSchedules by mutableStateOf(BookingScheduleRepository.Catalog())
        private set
    private val scheduleRepository = BookingScheduleRepository(db)
    private val lotteryRepository = sharedLotteryRepository ?: LotteryRepository(db, campsiteLookup = { _campsitesMap[it] })
    private val lotteryCollectionListener = lotteryRepository.observeLotteries { populateCollections() }

    /** Attaches the matching lotteries and booking schedules to each loaded campsite and advances the revision. */
    private fun populateCollections() {
        _campsitesMap.forEach { (id, campsite) ->
            campsite.lotteryCollection = lotteryRepository.allLotteries.values.filter { id in it.campsites }
            campsite.bookingSchedules = bookingSchedules.byCampsite?.get(id).orEmpty()
        }
        campsitesRevision++
    }

    private var scheduleListener: ListenerRegistration? = null
    private var scheduleGeneration = 0
    private var closed = false
    private val campsiteListener: ListenerRegistration

    /** Releases the campsite, lottery and schedule listeners when the owning activity is destroyed. */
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
        bookingSchedules = bookingSchedules.copy(checking = true, error = null)
        scheduleListener = scheduleRepository.observeSchedules(
            onError = { error ->
                if (generation == scheduleGeneration) {
                    bookingSchedules = bookingSchedules.copy(checking = false, error = error)
                }
            },
            onChange = { catalog ->
                if (generation == scheduleGeneration) {
                    bookingSchedules = catalog
                    populateCollections()
                }
            }
        )
    }

    init {
        lotteryRepository.startListening()
        retryBookingSchedules()
        campsiteListener = campsiteRef.addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) {
                return@addSnapshotListener
            }

            _campsites.clear()
            _campsitesMap.clear()

            val campsiteIdsByOwner = mutableMapOf<String, MutableList<String>>()
            snapshot.documents.forEach { document ->
                val campsite = document.toObject(Campsite::class.java)
                if (campsite != null) {
                    _campsites.add(campsite)
                    _campsitesMap[document.id] = campsite
                    if (campsite.ownerID.isNotBlank()) {
                        campsiteIdsByOwner.getOrPut(campsite.ownerID) { mutableListOf() }.add(document.id)
                    }
                }
            }

            campsitesRevision++   // campsites changed: make the exposed copies refresh
            onOwnershipSnapshot(campsiteIdsByOwner)
            lotteryRepository.refreshReferences()
            populateCollections()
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
     * @param tags Individual keywords to store in the campsite's tags array.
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
     * @return true if the update was sent, false if the campsite does not exist.
     */
    fun updateCampsitePhoto(campsiteName: String, photo: String): Boolean {
        if (!campsiteExists(campsiteName)) return false
        campsiteRef.document(campsiteName).update("photo", photo)
        return true
    }

    /**
     * Deletes the campsite and removes its ID from the stored owner's profile in one transaction.
     * An already missing campsite succeeds. An ownership change fails the task before either write.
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
