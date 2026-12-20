package com.espitman.sdm.download

enum class ValidatedTransport {
    NONE,
    WIFI,
    ETHERNET,
    CELLULAR,
    OTHER,
}

data class ValidatedConnectivity(
    val transport: ValidatedTransport,
    val roaming: Boolean = false,
) {
    val isValidated: Boolean get() = transport != ValidatedTransport.NONE

    companion object {
        val Offline = ValidatedConnectivity(ValidatedTransport.NONE)
    }
}

data class NetworkCapabilityFlags(
    val hasInternet: Boolean,
    val validated: Boolean,
    val hasWifi: Boolean,
    val hasEthernet: Boolean,
    val hasCellular: Boolean,
    val hasOtherTransport: Boolean = false,
    val roaming: Boolean = false,
)

object ValidatedConnectivityClassifier {
    fun classify(flags: NetworkCapabilityFlags): ValidatedConnectivity {
        if (!flags.hasInternet || !flags.validated) return ValidatedConnectivity.Offline
        val transport = when {
            flags.hasWifi -> ValidatedTransport.WIFI
            flags.hasEthernet -> ValidatedTransport.ETHERNET
            flags.hasCellular -> ValidatedTransport.CELLULAR
            flags.hasOtherTransport -> ValidatedTransport.OTHER
            else -> return ValidatedConnectivity.Offline
        }
        return ValidatedConnectivity(transport, transport == ValidatedTransport.CELLULAR && flags.roaming)
    }
}

object WifiOnlyPolicy {
    fun allowsTransfers(wifiOnly: Boolean, connectivity: ValidatedConnectivity, allowRoaming: Boolean = false): Boolean {
        if (!connectivity.isValidated || (connectivity.roaming && !allowRoaming)) return false
        if (!wifiOnly) return true
        return connectivity.transport == ValidatedTransport.WIFI ||
            connectivity.transport == ValidatedTransport.ETHERNET
    }
}
