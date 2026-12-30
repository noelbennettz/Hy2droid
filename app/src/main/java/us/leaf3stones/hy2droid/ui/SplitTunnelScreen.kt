package us.leaf3stones.hy2droid.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.leaf3stones.hy2droid.R

private data class AppInfo(val label: String, val packageName: String)

/** Per-app split tunneling: apps toggled on are routed OUTSIDE the VPN. */
@Composable
fun SplitTunnelScreen(viewModel: MainViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val excluded by viewModel.excludedPackages.collectAsState()
    val apps by produceState<List<AppInfo>>(initialValue = emptyList()) {
        value = withContext(Dispatchers.IO) { loadInstalledApps(context) }
    }
    val colors = MaterialTheme.colorScheme

    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            HyScreenHeader(stringResource(R.string.split_tunnel_title), onBack)
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                HyNote(
                    text = stringResource(R.string.split_tunnel_hint),
                    modifier = Modifier.padding(horizontal = 0.dp, vertical = 4.dp),
                )
                // PackageManager only reveals apps with a launcher entry to us
                // (see <queries> in the manifest); saying so is better than an
                // empty list that looks broken.
                HyNote(
                    text = stringResource(R.string.split_tunnel_visibility_hint),
                    modifier = Modifier.padding(start = 0.dp, end = 0.dp, top = 0.dp, bottom = 8.dp),
                )
            }
            if (apps.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.split_tunnel_hint),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            } else {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = hyCardColor(),
                ) {
                    LazyColumn(verticalArrangement = Arrangement.Top) {
                        itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                            val bypass = app.packageName in excluded
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, fontSize = 14.sp, lineHeight = 20.sp)
                                    Text(
                                        text = app.packageName,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = bypass,
                                    onCheckedChange = { checked ->
                                        val newSet = if (checked) {
                                            excluded + app.packageName
                                        } else {
                                            excluded - app.packageName
                                        }
                                        viewModel.setExcluded(newSet)
                                    },
                                    // TalkBack otherwise announces only "on/off".
                                    modifier = Modifier.semantics { contentDescription = app.label },
                                )
                            }
                            if (index != apps.lastIndex) HyRowDivider()
                        }
                    }
                }
            }
        }
    }
}

private fun loadInstalledApps(context: Context): List<AppInfo> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .mapNotNull { ri ->
            val info = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
            val pkg = info.packageName
            if (pkg == context.packageName) return@mapNotNull null
            val label = info.loadLabel(pm).toString().ifBlank { pkg }
            AppInfo(label, pkg)
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}
