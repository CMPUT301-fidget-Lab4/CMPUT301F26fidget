package com.example.myapplication.backEnd.featureModels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Purpose: To hold an image.
***/
class Image (imageURIString:  String? = null ) {

    var imageURIString by mutableStateOf(imageURIString)

    fun changeUri(newUri: String) {
        imageURIString = newUri
    }
}