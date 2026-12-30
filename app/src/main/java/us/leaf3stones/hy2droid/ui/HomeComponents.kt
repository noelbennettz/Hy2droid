package us.leaf3stones.hy2droid.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.leaf3stones.hy2droid.R
import us.leaf3stones.hy2droid.data.CoreProblem
import us.leaf3stones.hy2droid.proxy.TunnelState
import us.leaf3stones.hy2droid.proxy.TunnelStats
import java.util.Locale

/** The status card at the top of the home screen. */
@Composable
fun ConnectionCard(
    state: TunnelState,
    stats: TunnelStats,
    showTraffic: Boolean,
    profileName: String? = null,
    problem: CoreProblem? = null,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = hyCardColor(),
    ) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(statusColor(state)),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = statusLabel(state),
                    fontSize = 26.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.2).sp,
                )
            }

            // Which node is actually up. The list keeps its own selection, so this
            // is the only place that answers "am I on the profile I just tapped?".
            if (profileName != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = profileName,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = colors.onSurfaceVariant,
                )
            }

            if (state is TunnelState.Connected && showTraffic) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "↑ " + formatBytes(stats.tx) + "    ↓ " + formatBytes(stats.rx),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = colors.onSurfaceVariant,
                )
            }

            if (problem != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(problemHint(problem)),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = colors.error,
                )
            }

            if (state is TunnelState.Error) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = state.message,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = colors.error,
                )
            }
        }
    }
}

/** The one-line explanation shown for a [CoreProblem]. */
@Composable
@StringRes
private fun problemHint(problem: CoreProblem): Int = when (problem) {
    CoreProblem.HostNotFound -> R.string.core_hint_host
    CoreProblem.Tls -> R.string.core_hint_tls
    CoreProblem.Auth -> R.string.core_hint_auth
    CoreProblem.Timeout -> R.string.core_hint_timeout
    CoreProblem.Refused -> R.string.core_hint_refused
    CoreProblem.Obfs -> R.string.core_hint_obfs
}

@Composable
private fun statusLabel(state: TunnelState): String = when (state) {
    TunnelState.Idle -> stringResource(R.string.status_idle)
    TunnelState.Connecting -> stringResource(R.string.status_connecting)
    TunnelState.Connected -> stringResource(R.string.status_connected)
    TunnelState.Disconnecting -> stringResource(R.string.status_disconnecting)
    is TunnelState.Error -> stringResource(R.string.status_error)
}

@Composable
private fun statusColor(state: TunnelState): Color = when (state) {
    TunnelState.Connected -> MaterialTheme.colorScheme.primary
    TunnelState.Connecting, TunnelState.Disconnecting -> WarningColor
    is TunnelState.Error -> MaterialTheme.colorScheme.error
    TunnelState.Idle -> MaterialTheme.colorScheme.outline
}

/** Human-readable byte count (B / KB / MB / GB). */
fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    // Explicit locale: a bare String.format() would use the default one silently.
    val locale = Locale.getDefault()
    if (kb < 1024) return String.format(locale, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(locale, "%.1f MB", mb)
    return String.format(locale, "%.2f GB", mb / 1024.0)
}
