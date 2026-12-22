package com.espitman.sdm.data

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class ProtectedBackupTest {
    @Test fun authenticatedRoundTrip() {
        val plain = DownloadBackupCodec.encode(emptyList(),null,123)
        val secret = "sample-رمز-123"
        val encrypted = ProtectedBackup.seal(plain,secret)
        assertTrue(ProtectedBackup.encrypted(encrypted))
        assertFalse(ProtectedBackup.encrypted(plain))
        assertNotEquals(encrypted,ProtectedBackup.seal(plain,secret))
        assertEquals(plain,ProtectedBackup.open(encrypted,secret))
        assertThrows(IllegalArgumentException::class.java) { ProtectedBackup.open(encrypted,"wrong password") }
        val tampered = encrypted.replaceRange(80,81,if(encrypted[80]=='A') "B" else "A")
        assertThrows(IllegalArgumentException::class.java) { ProtectedBackup.open(tampered,secret) }
        assertThrows(IllegalArgumentException::class.java) { ProtectedBackup.open(encrypted.dropLast(4),secret) }
        assertThrows(IllegalArgumentException::class.java) { ProtectedBackup.validate("password","different") }
    }

    @Test fun onlyRequestingSessionCanCollectBeforeTimeout() {
        var time=10L
        val approvals=BackupApproval { time }
        val request=BackupApproval.Request("A","Chrome",true) { JSONObject() }
        val token=approvals.begin(request).getString("approval")
        assertThrows(IllegalArgumentException::class.java) { approvals.status("B",token) }
        approvals.finish(request,JSONObject().put("done",true))
        assertTrue(approvals.status("A",token).getBoolean("done"))
        time+=120001
        assertThrows(IllegalArgumentException::class.java) { approvals.status("A",token) }
    }
}
