package us.leaf3stones.hy2droid.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.leaf3stones.hy2droid.BuildConfig
import us.leaf3stones.hy2droid.R
import us.leaf3stones.hy2droid.data.CoreVersion
import us.leaf3stones.hy2droid.data.LicenseEntry
import us.leaf3stones.hy2droid.data.ThirdPartyLicenses

/**
 * Everything that ships inside the APK and belongs to someone else.
 *
 * The dependency half is the build's Licensee report, copied into assets at
 * build time; the native half is written down in [ThirdPartyLicenses] because a
 * `.so` and an exec'd Go binary are invisible to a Gradle licence plugin. Both
 * halves are shipped data: the screen never opens a socket, so it looks the same
 * in a tunnel, behind a captive portal, or in aeroplane mode.
 */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var dependencies by remember { mutableStateOf<List<LicenseEntry>>(emptyList()) }
    var hysteriaVersion by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var texts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(Unit) {
        dependencies = runCatching {
            context.assets.open(ThirdPartyLicenses.DEPENDENCIES_ASSET)
                .bufferedReader().use { ThirdPartyLicenses.parseDependencies(it.readText()) }
        }.getOrDefault(emptyList())
        hysteriaVersion = CoreVersion.probe(context)
        texts = listOf(
            ThirdPartyLicenses.HYSTERIA_LICENSE_ASSET,
            ThirdPartyLicenses.TUN2SOCKS_LICENSE_ASSET,
            ThirdPartyLicenses.DOMAIN_LIST_LICENSE_ASSET,
        ).mapNotNull { asset ->
            runCatching {
                context.assets.open(asset).bufferedReader().use { it.readText() }
            }.getOrNull()?.let { asset to it }
        }.toMap()
    }

    val native = ThirdPartyLicenses.nativeComponents(
        hysteriaVersion = hysteriaVersion,
        tun2socksVersion = BuildConfig.TUN2SOCKS_VERSION,
    )

    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            HyScreenHeader(stringResource(R.string.licenses_title), onBack)
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                HySectionHeader(stringResource(R.string.licenses_section_native))
                Text(
                    text = stringResource(R.string.licenses_section_native_summary),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
                )
                HyGroup {
                    native.forEachIndexed { index, entry ->
                        val asset = entry.licenseTextAsset
                        val open = asset != null && expanded == asset
                        LicenseRow(
                            entry = entry,
                            expandable = asset != null && texts.containsKey(asset),
                            expanded = open,
                            onClick = { expanded = if (open) null else asset },
                        )
                        if (open) {
                            Text(
                                text = texts[asset].orEmpty(),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                            )
                        }
                        if (index != native.lastIndex) HyRowDivider()
                    }
                }

                HySectionHeader(stringResource(R.string.licenses_section_libraries))
                Text(
                    text = stringResource(
                        R.string.licenses_section_libraries_summary,
                        dependencies.size,
                    ),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
                )
                HyGroup {
                    dependencies.forEachIndexed { index, entry ->
                        LicenseRow(entry = entry, expandable = false, expanded = false, onClick = null)
                        if (index != dependencies.lastIndex) HyRowDivider()
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.licenses_native_note),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Same metrics as the other list rows, with the licence on the right. */
@Composable
private fun LicenseRow(
    entry: LicenseEntry,
    expandable: Boolean,
    expanded: Boolean,
    onClick: (() -> Unit)?,
) {
    val rowModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(rowModifier)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.name, fontSize = 14.sp, lineHeight = 20.sp)
            Text(
                text = entry.version,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = entry.license,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (expandable) {
            Icon(
                imageVector = if (expanded) HyIcons.ChevronUp else HyIcons.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp).size(18.dp),
            )
        }
    }
}
