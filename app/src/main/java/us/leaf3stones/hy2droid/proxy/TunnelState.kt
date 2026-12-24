package us.leaf3stones.hy2droid.proxy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import us.leaf3stones.hy2droid.data.CoreProblem
import us.leaf3stones.hy2droid.data.ProxyCredentials

/** The lifecycle state of the system VPN tunnel. */
sealed interface TunnelState {
    /** No tunnel is up. */
    data object Idle : TunnelState

    /** The tunnel is being brought up. */
    data object Connecting : TunnelState

    /** The tunnel is up and proxying traffic. */
    data object Connected : TunnelState

    /** The tunnel is being torn down. */
    data object Disconnecting : TunnelState

    /** The tunnel failed with a user-facing [message]. */
    data class Error(val message: String) : TunnelState
}

/**
 * True while the tunnel is up or moving between states. Shared by the home
 * screen, the Quick Settings tile and the delete guard so they cannot drift
 * apart on what counts as "connected".
 */
val TunnelState.isActive: Boolean
    get() = this is TunnelState.Connected || this is TunnelState.Connecting ||
        this is TunnelState.Disconnecting

/**
 * True when [profileId] is the profile the tunnel is (or is about to be) built
 * for. Deleting that entry would leave a running connection whose id no longer
 * resolves to a profile, so the UI refuses the delete until the user
 * disconnects.
 */
fun isProfileInUse(profileId: String, activeProfileId: String?, state: TunnelState): Boolean =
    state.isActive && activeProfileId == profileId

/** Throttled traffic counters (bytes) for the current session. */
data class TunnelStats(val tx: Long = 0, val rx: Long = 0)

/**
 * A single process-wide source of truth for tunnel state and stats, written by
 * [Hysteria2VpnService] and observed by the UI. Using a shared [StateFlow] (as
 * opposed to the old static observer set) means activity re-creation never leaks
 * observers and the UI always reflects the latest state.
 */
object TunnelStatus {
    private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    private val _stats = MutableStateFlow(TunnelStats())
    val stats: StateFlow<TunnelStats> = _stats.asStateFlow()

    /**
     * Id of the profile the current tunnel was built for, or `null` when no
     * tunnel is up. The list keeps its own selection, so the UI needs this to
     * tell "selected" apart from "actually in use".
     */
    private val _activeProfileId = MutableStateFlow<String?>(null)
    val activeProfileId: StateFlow<String?> = _activeProfileId.asStateFlow()

    /**
     * Set when the system brought the tunnel back on its own, which means
     * always-on VPN is enabled. Reading `always_on_vpn_app` is forbidden from
     * Android 12 (SecurityException), so this is detected behaviourally: a
     * system-initiated start right after a user-initiated stop.
     */
    private val _restartedBySystem = MutableStateFlow(false)
    val restartedBySystem: StateFlow<Boolean> = _restartedBySystem.asStateFlow()

    /**
     * Credentials for the current run's loopback SOCKS5/HTTP listeners. Kept
     * here so the in-app tunnel probe uses them; cleared when the tunnel stops.
     */
    private val _proxyAuth = MutableStateFlow<ProxyCredentials?>(null)
    internal val proxyAuth: StateFlow<ProxyCredentials?> = _proxyAuth.asStateFlow()

    internal fun setProxyAuth(value: ProxyCredentials?) {
        _proxyAuth.value = value
    }

    internal fun setState(state: TunnelState) {
        _state.value = state
    }

    internal fun setRestartedBySystem(value: Boolean) {
        _restartedBySystem.value = value
    }

    private val _problem = MutableStateFlow<CoreProblem?>(null)

    /**
     * The probable cause of a failure the core's log named, or null.
     *
     * Kept out of [state] on purpose: the tunnel can be "Connected" while the
     * core keeps failing to reach the server, which is exactly the case users
     * describe as "it is slow".
     */
    val problem: StateFlow<CoreProblem?> = _problem.asStateFlow()

    internal fun setProblem(problem: CoreProblem?) {
        _problem.value = problem
    }

    internal fun setActiveProfile(id: String?) {
        _activeProfileId.value = id
    }

    internal fun setStats(tx: Long, rx: Long) {
        _stats.value = TunnelStats(tx = tx, rx = rx)
    }

    internal fun resetStats() {
        _stats.value = TunnelStats()
    }
}
