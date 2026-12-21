package com.espitman.sdm.domain

import org.json.JSONObject

internal object PanelControl {
    const val MIN_PORT = 1024
    const val MAX_PORT = 65535
    const val PORT_ERROR = "Choose a port from 1024 to 65535"

    fun port(text: String): Int? = text.takeIf { it.length in 1..5 && it.all(Char::isDigit) }
        ?.toIntOrNull()?.takeIf { it in MIN_PORT..MAX_PORT }

    data class Change(val action: String, val port: Int, val previousAddress: String, val address: String)

    fun prepare(input: JSONObject, running: Boolean, currentPort: Int, currentAddress: String?,
        checkAvailable: (String, Int) -> Unit): Change {
        require(input.opt("confirmed") == true) { "Confirm the panel change first" }
        require(running && currentAddress != null && input.opt("expectedPort")?.toString() == currentPort.toString()) {
            "Panel settings changed on your phone. Refresh and try again"
        }
        val action = input.getString("action")
        require(action == "port" || action == "stop") { "Unknown panel action" }
        val next = if (action == "stop") currentPort else requireNotNull(port(input.optString("port"))) { PORT_ERROR }
        val host = requireNotNull(java.net.URI(currentAddress).host)
        if (next != currentPort) checkAvailable(host, next)
        return Change(action, next, currentAddress, "http://$host:$next")
    }
}
