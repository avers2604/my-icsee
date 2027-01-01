package myicsee.app.camera

import myicsee.app.R

/** Passive check. Does not contact the vendor or initiate a login. */
internal enum class RemoteReadiness(val text: Int) {
    DISABLED(R.string.cloud_disabled),
    VPN(R.string.cloud_pinned),
    MISSING(R.string.p2p29_saved),
    NO_CONSENT(R.string.p2p29_consent),
    LOCAL(R.string.p2p29_local),
    OFFLINE(R.string.p2p29_offline),
    READY(R.string.p2p29_ready);

    companion object {
        fun evaluate(integrated: Boolean, vpn: Boolean, stored: CloudLink?, entered: CloudLink?,
                     local: Boolean, internet: Boolean): RemoteReadiness = when {
            !integrated -> DISABLED
            vpn -> VPN
            stored == null || entered == null || entered.serial != stored.serial ||
                entered.channel != stored.channel || entered.auto != stored.auto -> MISSING
            !stored.auto -> NO_CONSENT
            local -> LOCAL
            !internet -> OFFLINE
            else -> READY
        }
    }
}
