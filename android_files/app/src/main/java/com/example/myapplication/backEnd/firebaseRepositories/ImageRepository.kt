package com.example.myapplication.backEnd.firebaseRepositories

import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Firebase
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storage

/**
 * Uploads and deletes profile images in Cloud Storage.
 */
class ImageRepository(private val storage: FirebaseStorage = Firebase.storage) {

    private val profileImages = storage.reference.child("profileImages")

    /**
     * Uploads an image and returns its public download URL.
     *
     * @param imageId Name for the stored file, e.g. the user's device ID.
     * @param localUri The picked image on this device.
     * @return Task with the download URL as a string.
     */
    fun uploadImage(imageId: String, localUri: Uri): Task<String> {
        val ref = profileImages.child("$imageId.jpg")
        return ref.putFile(localUri)
            .continueWithTask { upload ->
                if (!upload.isSuccessful) throw upload.exception!!
                ref.downloadUrl
            }
            .continueWith { it.result.toString() }
    }

    /**
     * Deletes a stored image. Succeeds if the file is already gone.
     */
    fun deleteImage(imageId: String): Task<Void> =
        profileImages.child("$imageId.jpg").delete()
            .continueWithTask { task ->
                val e = task.exception
                if (e is StorageException && e.errorCode == StorageException.ERROR_OBJECT_NOT_FOUND) Tasks.forResult(null)
                else task
            }
}