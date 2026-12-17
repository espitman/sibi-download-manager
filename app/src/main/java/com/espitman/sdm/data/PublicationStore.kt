package com.espitman.sdm.data

import com.espitman.sdm.domain.Download
import com.espitman.sdm.domain.Publication

interface PublicationStore {
    suspend fun savePublication(id: String, step: Publication): Download
    suspend fun completePublication(id: String, step: Publication, now: Long): Download
}
