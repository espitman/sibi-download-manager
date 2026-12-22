package com.espitman.sdm.torrent

import com.frostwire.jlibtorrent.SettingsPack
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface

/** Explicit addresses avoid Android's restricted native route enumeration. */
internal object TorrentSessionSettings {
    /** libtorrent excludes LAN peers from its global class by default. SDM limits apply to every peer. */
    fun applyRateClassToAllPeers(session: com.frostwire.jlibtorrent.SessionManager) {
        val filter = com.frostwire.jlibtorrent.swig.ip_filter()
        // libtorrent global_peer_class_id is 0: the class mask is 1 << 0.
        filter.add_rule(com.frostwire.jlibtorrent.Address("0.0.0.0").swig(), com.frostwire.jlibtorrent.Address("255.255.255.255").swig(), 1L)
        filter.add_rule(com.frostwire.jlibtorrent.Address("::").swig(), com.frostwire.jlibtorrent.Address("ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff").swig(), 1L)
        session.swig().set_peer_class_filter(filter)
    }
    private fun preferences(context: android.content.Context) = context.getSharedPreferences("torrent-network", 0)

    fun network(context: android.content.Context): TorrentNetwork = preferences(context).let {
        TorrentNetwork(it.getInt("peers", 200), it.getString("encryption", "Enabled") ?: "Enabled")
    }

    fun save(context: android.content.Context, config: TorrentNetwork) {
        check(preferences(context).edit().putInt("peers", config.peers)
            .putString("encryption", config.encryption).commit()) { "Cannot save torrent network settings" }
        TorrentRuntime.configure(config)
    }

    // libtorrent accepts unsolicited connections independently of per-torrent discovery flags.
    fun incoming(allowed: Boolean, pack: SettingsPack = SettingsPack()): SettingsPack =
        pack.setBoolean(com.frostwire.jlibtorrent.swig.settings_pack.bool_types.enable_incoming_tcp.swigValue(), allowed)
            .setBoolean(com.frostwire.jlibtorrent.swig.settings_pack.bool_types.enable_incoming_utp.swigValue(), allowed)

    fun settings(network: TorrentNetwork): SettingsPack {
        val policy = when (network.encryption) {
            "Disabled" -> com.frostwire.jlibtorrent.swig.settings_pack.enc_policy.pe_disabled
            "Forced" -> com.frostwire.jlibtorrent.swig.settings_pack.enc_policy.pe_forced
            else -> com.frostwire.jlibtorrent.swig.settings_pack.enc_policy.pe_enabled
        }
        return SettingsPack().connectionsLimit(network.peers)
            .setInteger(com.frostwire.jlibtorrent.swig.settings_pack.int_types.in_enc_policy.swigValue(), policy.swigValue())
            .setInteger(com.frostwire.jlibtorrent.swig.settings_pack.int_types.out_enc_policy.swigValue(), policy.swigValue())
    }

    fun create(connections: Int) = create(TorrentNetwork(connections))

    fun create(network: TorrentNetwork): SettingsPack {
        val addresses = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp }.flatMap { network ->
                network.inetAddresses.toList().mapNotNull { address ->
                    when {
                        address is Inet4Address -> "${address.hostAddress}:0"
                        address is Inet6Address && !address.isLinkLocalAddress -> "[${address.hostAddress}]:0"
                        else -> null
                    }
                }
            }
        }.getOrDefault(emptyList())
        return settings(network).anonymousMode(true)
            .listenInterfaces((addresses + "127.0.0.1:0").distinct().joinToString(","))
    }
}
