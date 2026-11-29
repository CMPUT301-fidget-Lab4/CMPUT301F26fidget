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
 */
class CampsiteRepository(private val db: FirebaseFirestore = Firebase.firestore,
                         sharedLotteryRepository: LotteryRepository? = null) {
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

    private fun refreshExposedCopies() {
        val revision = readRelationsRevision()
        if (revision != exposedRevision) {
            exposedCampsites = _campsites.toList()
            exposedCampsitesMap = _campsitesMap.toMap()
            exposedRevision = revision
        }
    }

    val campsites: List<Campsite>
        get() {
            refreshExposedCopies()
            return exposedCampsites
        }

    val campsitesMap: Map<String, Campsite>
        get() {
            refreshExposedCopies()
            return exposedCampsitesMap
        }

    var bookingSchedules by mutableStateOf(BookingScheduleRepository.Catalog())
        private set
    private val scheduleRepository = BookingScheduleRepository(db)
    private val lotteryRepository = sharedLotteryRepository ?: LotteryRepository(db, campsiteLookup = { _campsitesMap[it] })
    private val lotteryCollectionListener = lotteryRepository.observeLotteries { populateCollections() }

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

    fun close() {
        closed = true
        scheduleGeneration++
        scheduleListener?.remove()
        campsiteListener.remove()
        lotteryCollectionListener.remove()
        lotteryRepository.close()
    }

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
            if (error != null) {
                return@addSnapshotListener
            }

            _campsites.clear()
            _campsitesMap.clear()

            snapshot?.documents?.forEach { document ->
                val campsite = document.toObject(Campsite::class.java)
                if (campsite != null) {
                    _campsites.add(campsite)
                    _campsitesMap[document.id] = campsite
                }
            }

            campsitesRevision++   // campsites changed: make the exposed copies refresh
            lotteryRepository.refreshReferences()
            populateCollections()
        }
    }

    fun addCampsite(campsite: Campsite): Boolean {
        if (campsite.name.isBlank()) {
            return false   // the name is the document id, so it can't be empty
        }
        campsiteRef.document(campsite.name).set(campsite)
        return true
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
     * @param photo A new encoded photo, or null to keep the current one.
     * @return Task that fails if the details are invalid or the campsite no longer exists.
     */
    fun updateCampsiteDetails(
        campsiteName: String,
        location: CampsiteLocation,
        description: String,
        occupancy: Int,
        tags: String,
        termsAndConditions: String? = null,
        photo: String? = null
    ): Task<Void> {
        if (campsiteName.isBlank() || '/' in campsiteName || occupancy < 1) {
            return Tasks.forException(IllegalArgumentException("Set a valid campsite and a positive occupancy."))
        }
        val document = campsiteRef.document(campsiteName)
        val changes = mapOf(
            "location" to location,
            "description" to description,
            "occupancy" to occupancy,
            "tags" to tags
        ) + (termsAndConditions?.let { mapOf("termsAndConditions" to it) } ?: emptyMap()) +
                (photo?.let { mapOf("photo" to it) } ?: emptyMap())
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

    fun deleteCampsite(campsite: Campsite){
        campsiteRef.document(campsite.name).delete()
    }

    fun deleteCampsitesByOwner(ownerID: String) {
        campsitesMap.values.filter { it.ownerID == ownerID }
            .forEach(::deleteCampsite)
    }

    /**
     * Finds a loaded campsite by name, without contacting Firestore.
     *
     * @param campsiteName The campsite's name, which is also its document ID.
     * @return The campsite, or null if none has that name.
     */
    fun findCampsite(campsiteName : String) : Campsite? = campsitesMap[campsiteName]

    /**
     * Checks if any campsite in the list is already in a lottery.
     *
     * @param names the campsite names to check
     * @return true if at least one of them is in a lottery, false if none are
     */
    fun anyInLottery(names: List<String>): Boolean {
        for (name in names) {
            if (!campsiteExists(name)) {
                return true   // doesn't exist
            }
            if (isInLottery(name)) {
                return true   // already in a lottery
            }
        }
        return false
    }
    /**
     * Checks if a campsite is already in a lottery.
     *
     * This looks at the inLottery flag of the campsites already loaded from
     * Firestore, it does not make a new request to the database.
     *
     * @param campsiteName the name of the campsite, which is also its document id
     * @return true if the campsite exists and is in a lottery, false if it is not
     * in a lottery or does not exist
     */
    fun isInLottery(campsiteName: String): Boolean {
        val campsite = findCampsite(campsiteName)
        if (campsite == null) {
            return false
        }
        return campsite.inLottery
    }
}