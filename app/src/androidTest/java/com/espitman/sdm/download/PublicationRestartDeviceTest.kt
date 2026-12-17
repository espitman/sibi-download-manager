package com.espitman.sdm.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PublicationRestartDeviceTest {
    @Test fun receivedUnknownLengthFileSurvivesReopeningDatabase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val key = "publication-test-${UUID.randomUUID()}"
        checkPublicationRestart(context, key, true)
        checkPublicationRestart(context, key, false)
    }
}
