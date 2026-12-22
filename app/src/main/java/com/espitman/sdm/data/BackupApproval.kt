package com.espitman.sdm.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.UUID

/** Browser gets only a short-lived handle. Passwords never enter the HTTP layer. */
internal class BackupApproval(private val now: () -> Long = System::currentTimeMillis) {
    class Request(val owner: String, val browser: String, val export: Boolean,
                  val operation: suspend (String) -> JSONObject) {
        val token = UUID.randomUUID().toString()
    }
    private val pending = MutableStateFlow<Request?>(null)
    val requests = pending.asStateFlow()
    private var expires = 0L
    private var completed: JSONObject? = null
    private var owner = ""
    private var token = ""

    @Synchronized fun begin(request: Request): JSONObject {
        require(pending.value == null || expires <= now()) { "Another backup is waiting for confirmation" }
        expires = now() + 120_000
        completed = null
        token = request.token
        owner = request.owner
        pending.value = request
        return status(owner, token)
    }

    @Synchronized fun status(id: String, key: String): JSONObject {
        require(key == token && id == owner && expires > now()) { "Backup approval expired or cancelled" }
        return completed ?: JSONObject().put("approval", token).put("message", "Open SDM and enter the backup password on your phone.")
    }

    @Synchronized fun finish(request: Request, result: JSONObject?) {
        if (pending.value !== request) return
        completed = result
        if (result == null) expires = 0
        pending.value = null
    }

    @Synchronized fun expire(approved: Set<String>) {
        if (owner !in approved || expires <= now()) {
            pending.value = null
            expires = 0
            completed = null
        }
    }
}
