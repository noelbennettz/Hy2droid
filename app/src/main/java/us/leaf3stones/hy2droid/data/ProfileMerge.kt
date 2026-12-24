package us.leaf3stones.hy2droid.data

/**
 * Rules for folding an imported profile (deep link, QR code, editor paste) into
 * the stored list. Pure Kotlin so the behaviour is unit-testable.
 *
 * Re-importing the same share link used to append a second, identical node — and
 * after a device migration, where the secrets are gone, it appended a *broken*
 * node next to the old one. Matching on the node identity instead updates the
 * existing entry.
 */
object ProfileMerge {

    /**
     * True when both profiles point at the same account on the same node.
     *
     * Host and port alone are not enough: a provider can run several accounts on
     * one server, and importing the second account's link must add a profile
     * instead of overwriting the first one's password. A blank auth on either
     * side still matches, so a link without a secret fills in (or keeps) the
     * stored one.
     */
    fun sameNode(existing: Profile, incoming: Profile): Boolean =
        existing.port == incoming.port &&
            Profile.normalizeServer(existing.server)
                .equals(Profile.normalizeServer(incoming.server), ignoreCase = true) &&
            (existing.auth.isBlank() || incoming.auth.isBlank() || existing.auth == incoming.auth)

    /**
     * Fold [incoming] into [existing]: the id (and therefore the position and the
     * selection) is kept, and a blank field in the link never erases a stored
     * value — a bare `hysteria2://@host:port` re-import must not wipe the password.
     */
    fun merge(existing: Profile, incoming: Profile): Profile {
        // A link without a secret only names a host and port; it does not prove
        // it belongs to the stored account. Such a link may update the label,
        // but must not overwrite TLS/obfuscation settings or rates: another app
        // can send one to any profile whose host and port it knows.
        val unauthenticated = incoming.auth.isBlank()
        return incoming.copy(
            id = existing.id,
            name = incoming.name.ifBlank { existing.name },
            auth = incoming.auth.ifBlank { existing.auth },
            sni = if (unauthenticated) existing.sni else incoming.sni.ifBlank { existing.sni },
            obfsPassword = if (unauthenticated) {
                existing.obfsPassword
            } else {
                incoming.obfsPassword.ifBlank { existing.obfsPassword }
            },
            // Importing a link must never weaken an existing profile's
            // certificate check. A brand-new profile still takes the link's
            // insecure flag; turning it on for an existing one is the editor's
            // explicit choice.
            insecure = existing.insecure,
            fastOpen = existing.fastOpen,
            brutal = if (unauthenticated) existing.brutal else incoming.brutal || existing.brutal,
            txMbps = if (unauthenticated) {
                existing.txMbps
            } else if (incoming.txMbps > 0) {
                incoming.txMbps
            } else {
                existing.txMbps
            },
            rxMbps = if (unauthenticated) {
                existing.rxMbps
            } else if (incoming.rxMbps > 0) {
                incoming.rxMbps
            } else {
                existing.rxMbps
            },
        )
    }

    /** The profile to store for [incoming] given the [existing] list. */
    fun resolve(existing: List<Profile>, incoming: Profile): Profile =
        existing.firstOrNull { sameNode(it, incoming) }
            ?.let { merge(it, incoming) }
            ?: incoming
}
