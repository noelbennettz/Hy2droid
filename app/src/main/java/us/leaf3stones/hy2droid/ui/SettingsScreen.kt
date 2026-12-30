package us.leaf3stones.hy2droid.ui

import android.net.InetAddresses
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import us.leaf3stones.hy2droid.R
import us.leaf3stones.hy2droid.data.DiagnosticsExporter
import us.leaf3stones.hy2droid.data.LanRanges
import us.leaf3stones.hy2droid.data.SettingsStore
import us.leaf3stones.hy2droid.data.SplitRouting
import us.leaf3stones.hy2droid.proxy.BenchResult
import us.leaf3stones.hy2droid.proxy.BenchStep
import us.leaf3stones.hy2droid.proxy.TunnelProbe
import us.leaf3stones.hy2droid.proxy.TunnelState

/** Returns true when [value] is a numeric IPv4 or IPv6 address. */
private fun isValidIp(value: String): Boolean {
    val trimmed = value.trim()
    if (trimmed.isEmpty()) return false
    return try {
        InetAddresses.isNumericAddress(trimmed)
    } catch (_: Exception) {
        false
    }
}

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onOpenSplitTunnel: () -> Unit,
    onOpenBlockRules: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    val dynamicColor by viewModel.dynamicColor.collectAsState()
    val showServerAddress by viewModel.showServerAddress.collectAsState()
    val showTraffic by viewModel.showTraffic.collectAsState()
    val dnsEnabled by viewModel.customDnsEnabled.collectAsState()
    val dns1 by viewModel.customDnsServer.collectAsState()
    val dns2 by viewModel.customDnsServer2.collectAsState()
    val bypassLan by viewModel.bypassLan.collectAsState()
    val splitEnabled by viewModel.splitRoutingEnabled.collectAsState()
    val splitList by viewModel.splitList.collectAsState()
    var splitListDialogOpen by remember { mutableStateOf(false) }
    val autoTestLatency by viewModel.autoTestLatency.collectAsState()
    val disablePmtud by viewModel.disablePathMtuDiscovery.collectAsState()
    val mtu by viewModel.mtu.collectAsState()
    val tcpBufferKb by viewModel.tcpBufferKb.collectAsState()
    val fakeIcmp by viewModel.fakeIcmp.collectAsState()
    val tunnelState by viewModel.tunnelState.collectAsState()
    val active = tunnelState is TunnelState.Connected || tunnelState is TunnelState.Connecting
    var mtuDialogOpen by remember { mutableStateOf(false) }
    var tcpBufferDialogOpen by remember { mutableStateOf(false) }
    var tunnelTestOpen by remember { mutableStateOf(false) }
    // Collapsed by default and remembered only for this screen: the
    // expanded flag is not a preference, so it is never written to the store.
    var advancedSection by rememberSaveable(stateSaver = AdvancedSectionState.Saver) {
        mutableStateOf(AdvancedSectionState.collapsed)
    }

    // SAF: the user picks where the zip goes, so there is no storage permission
    // to ask for and no FileProvider to declare.
    val context = LocalContext.current
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportDiagnostics(uri) { ok ->
                Toast.makeText(
                    context,
                    if (ok) R.string.export_success else R.string.export_failed,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    var dns1Text by remember { mutableStateOf(dns1) }
    var dns2Text by remember { mutableStateOf(dns2) }
    // The ViewModel's flows start with their defaults and emit the stored values
    // a moment later. Keep the fields in sync with every actual change: with a
    // one-shot "initialised" latch, that first emission was ignored and Save
    // wrote the default (9.9.9.9) over the user's stored resolver.
    LaunchedEffect(dns1, dns2) {
        dns1Text = dns1
        dns2Text = dns2
    }

    // Option A: only turn the custom-DNS switch off when leaving with an
    // invalid / unsaved configuration; a valid saved config persists.
    val enabledState = rememberUpdatedState(dnsEnabled)
    val dns1State = rememberUpdatedState(dns1Text)
    val dns2State = rememberUpdatedState(dns2Text)
    DisposableEffect(Unit) {
        onDispose {
            if (enabledState.value) {
                val ok1 = isValidIp(dns1State.value)
                val ok2 = dns2State.value.isBlank() || isValidIp(dns2State.value)
                if (!(ok1 && ok2)) {
                    viewModel.setCustomDnsEnabled(false)
                }
            }
        }
    }

    val dns1Valid = isValidIp(dns1Text)
    val dns2Valid = dns2Text.isBlank() || isValidIp(dns2Text)
    val dnsSavable = dns1Valid && dns2Valid

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        HyScreenHeader(stringResource(R.string.settings_title), onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            HySectionHeader(stringResource(R.string.settings_section_appearance))
            HyGroup {
                HySwitchRow(
                    title = stringResource(R.string.settings_dynamic_color),
                    subtitle = null,
                    checked = dynamicColor,
                    testTag = "settings-row-dynamic-color",
                    onChange = viewModel::setDynamicColor,
                )
                HyRowDivider()
                HySwitchRow(
                    title = stringResource(R.string.settings_show_address),
                    subtitle = stringResource(R.string.settings_show_address_summary),
                    checked = showServerAddress,
                    onChange = viewModel::setShowServerAddress,
                )
                HyRowDivider()
                HySwitchRow(
                    title = stringResource(R.string.settings_show_traffic),
                    subtitle = stringResource(R.string.settings_show_traffic_summary),
                    checked = showTraffic,
                    onChange = viewModel::setShowTraffic,
                )
            }

            HySectionHeader(stringResource(R.string.settings_section_network))
            // Everything below is read when the interface is created, so while a
            // tunnel is up the switches look applied but are not.
            if (active) {
                HyNote(
                    text = stringResource(R.string.block_applies_hint),
                    modifier = Modifier.padding(horizontal = 0.dp, vertical = 0.dp),
                )
            }
            HyGroup {
                HyNavRow(
                    title = stringResource(R.string.split_tunnel_title),
                    subtitle = stringResource(R.string.split_tunnel_summary),
                    onClick = onOpenSplitTunnel,
                )
                HyRowDivider()
                HyNavRow(
                    title = stringResource(R.string.settings_blocked_traffic),
                    subtitle = stringResource(R.string.settings_blocked_traffic_summary),
                    onClick = onOpenBlockRules,
                )
                HyRowDivider()
                // `excludeRoute()` (a true bypass) only exists from Android 13; on
                // older releases the row stays visible but disabled, so the
                // feature is discoverable instead of silently missing.
                val lanSupported = Build.VERSION.SDK_INT >= LanRanges.MIN_API
                HySwitchRow(
                    title = stringResource(R.string.settings_bypass_lan),
                    subtitle = if (lanSupported) {
                        stringResource(R.string.settings_bypass_lan_summary)
                    } else {
                        stringResource(R.string.settings_requires_android_13)
                    },
                    checked = lanSupported && bypassLan,
                    enabled = lanSupported,
                    onChange = viewModel::setBypassLan,
                )
                HyRowDivider()
                HySwitchRow(
                    title = stringResource(R.string.settings_split_routing),
                    subtitle = stringResource(R.string.settings_split_routing_summary),
                    checked = splitEnabled,
                    testTag = "settings-row-split-routing",
                    onChange = viewModel::setSplitRoutingEnabled,
                )
                if (splitEnabled) {
                    HyRowDivider()
                    HyValueRow(
                        title = stringResource(R.string.settings_split_list),
                        valueText = stringResource(splitListLabelRes(splitList)),
                        onClick = { splitListDialogOpen = true },
                    )
                }
                HyRowDivider()
                HyValueRow(
                    title = stringResource(R.string.settings_mtu),
                    valueText = "$mtu",
                    subtitle = stringResource(R.string.settings_mtu_summary, mtu),
                    onClick = { mtuDialogOpen = true },
                )
                HyRowDivider()
                AdvancedRow(
                    title = stringResource(R.string.settings_advanced),
                    subtitle = stringResource(R.string.settings_advanced_summary),
                    expanded = advancedSection.isExpanded,
                    onClick = { advancedSection = advancedSection.toggled() },
                )
                if (advancedSection.isExpanded) {
                    HyRowDivider()
                    HyValueRow(
                        title = stringResource(R.string.settings_tcp_buffer),
                        valueText = stringResource(R.string.settings_tcp_buffer_option, tcpBufferKb),
                        subtitle = stringResource(R.string.settings_tcp_buffer_summary, tcpBufferKb),
                        onClick = { tcpBufferDialogOpen = true },
                    )
                    HyRowDivider()
                    HySwitchRow(
                        title = stringResource(R.string.settings_disable_pmtud),
                        subtitle = stringResource(R.string.settings_disable_pmtud_summary),
                        checked = disablePmtud,
                        onChange = viewModel::setDisablePathMtuDiscovery,
                    )
                    HyRowDivider()
                    HySwitchRow(
                        title = stringResource(R.string.settings_fake_icmp),
                        subtitle = stringResource(R.string.settings_fake_icmp_summary),
                        checked = fakeIcmp,
                        onChange = viewModel::setFakeIcmp,
                    )
                    HyRowDivider()
                    HySwitchRow(
                        title = stringResource(R.string.settings_custom_dns),
                        subtitle = stringResource(
                            R.string.settings_custom_dns_summary,
                            SettingsStore.DEFAULT_DNS_PRIMARY,
                            SettingsStore.DEFAULT_DNS_SECONDARY,
                        ),
                        checked = dnsEnabled,
                        onChange = viewModel::setCustomDnsEnabled,
                    )
                    if (dnsEnabled) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            DnsServerField(
                                value = dns1Text,
                                onValueChange = { dns1Text = it.trim() },
                                labelRes = R.string.settings_dns_primary,
                                valid = dns1Valid,
                            )
                            Spacer(Modifier.height(8.dp))
                            DnsServerField(
                                value = dns2Text,
                                onValueChange = { dns2Text = it.trim() },
                                labelRes = R.string.settings_dns_secondary,
                                valid = dns2Valid,
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    viewModel.setCustomDnsServer(dns1Text)
                                    viewModel.setCustomDnsServer2(dns2Text)
                                    viewModel.setCustomDnsEnabled(true)
                                },
                                enabled = dnsSavable,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.action_save), fontSize = 13.sp)
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        HyRowDivider()
                    }
                    HySwitchRow(
                        title = stringResource(R.string.settings_auto_test_latency),
                        subtitle = stringResource(R.string.settings_auto_test_latency_summary),
                        checked = autoTestLatency,
                        onChange = viewModel::setAutoTestLatency,
                    )
                }
            }

            HySectionHeader(stringResource(R.string.settings_section_diagnostics))
            HyGroup {
                HyNavRow(
                    title = stringResource(R.string.settings_test_tunnel),
                    subtitle = stringResource(R.string.settings_test_tunnel_summary),
                    onClick = { tunnelTestOpen = true },
                )
                HyRowDivider()
                HyNavRow(
                    title = stringResource(R.string.settings_export_logs),
                    subtitle = stringResource(R.string.settings_export_logs_summary),
                    onClick = {
                        try {
                            exportLauncher.launch(DiagnosticsExporter.suggestedFileName())
                        } catch (_: Exception) {
                            // No document provider on this build: tell the user instead
                            // of letting ActivityNotFoundException kill the app.
                            Toast.makeText(context, R.string.export_failed, Toast.LENGTH_LONG).show()
                        }
                    },
                )
            }

            HySectionHeader(stringResource(R.string.settings_section_about))
            HyGroup {
                HyNavRow(
                    title = stringResource(R.string.about_title),
                    subtitle = stringResource(R.string.about_summary),
                    onClick = onOpenAbout,
                )
                HyRowDivider()
                HyNavRow(
                    title = stringResource(R.string.settings_licenses),
                    subtitle = stringResource(R.string.settings_licenses_summary),
                    onClick = onOpenLicenses,
                )
            }
            Spacer(Modifier.height(24.dp))
      }
    }
    }

    if (tunnelTestOpen) {
        TunnelTestDialog(
            connected = active,
            onDismiss = { tunnelTestOpen = false },
        )
    }

    if (splitListDialogOpen) {
        AlertDialog(
            onDismissRequest = { splitListDialogOpen = false },
            title = { Text(stringResource(R.string.settings_split_list)) },
            text = {
                Column {
                    SplitRouting.LISTS.forEach { id ->
                        Text(
                            text = stringResource(splitListLabelRes(id)),
                            fontSize = 14.sp,
                            color = if (id == splitList) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setSplitList(id)
                                    splitListDialogOpen = false
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { splitListDialogOpen = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (tcpBufferDialogOpen) {
        AlertDialog(
            onDismissRequest = { tcpBufferDialogOpen = false },
            title = { Text(stringResource(R.string.settings_tcp_buffer)) },
            text = {
                Column {
                    SettingsStore.TCP_BUFFER_CHOICES_KB.forEach { kb ->
                        Text(
                            text = stringResource(R.string.settings_tcp_buffer_option, kb),
                            fontSize = 14.sp,
                            color = if (kb == tcpBufferKb) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setTcpBufferKb(kb)
                                    tcpBufferDialogOpen = false
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { tcpBufferDialogOpen = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (mtuDialogOpen) {
        var mtuText by remember { mutableStateOf(mtu.toString()) }
        val parsed = mtuText.trim().toIntOrNull()
        val mtuValid = parsed != null && parsed in SettingsStore.MIN_MTU..SettingsStore.MAX_MTU
        AlertDialog(
            onDismissRequest = { mtuDialogOpen = false },
            title = { Text(stringResource(R.string.settings_mtu)) },
            text = {
                OutlinedTextField(
                    value = mtuText,
                    onValueChange = { mtuText = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.settings_mtu), fontSize = 13.sp) },
                    singleLine = true,
                    isError = !mtuValid,
                    supportingText = { Text(stringResource(R.string.settings_mtu_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        parsed?.let(viewModel::setMtu)
                        mtuDialogOpen = false
                    },
                    enabled = mtuValid,
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { mtuDialogOpen = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun AdvancedRow(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings-row-advanced")
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, lineHeight = 20.sp)
            Text(subtitle, fontSize = 11.5.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            if (expanded) HyIcons.ChevronUp else HyIcons.ChevronDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Runs [TunnelProbe] against the live tunnel and lists each step.
 *
 * Steps appear as they finish, so a slow one is visible instead of the dialog
 * sitting silent for seconds; a failed step keeps its error text.
 */
@Composable
private fun TunnelTestDialog(connected: Boolean, onDismiss: () -> Unit) {
    var results by remember { mutableStateOf<List<BenchResult>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun runProbe() {
        if (!connected || running) return
        results = emptyList()
        running = true
        scope.launch {
            try {
                TunnelProbe().run { step -> results = results + step }
            } finally {
                // A cancellation or an unexpected exception must not leave the
                // dialog showing "running" with the button disabled forever.
                running = false
            }
        }
    }

    LaunchedEffect(Unit) { runProbe() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_test_tunnel)) },
        text = {
            Column {
                if (!connected) {
                    Text(stringResource(R.string.test_tunnel_offline))
                } else {
                    if (running) {
                        Text(stringResource(R.string.test_tunnel_running))
                        Spacer(Modifier.height(8.dp))
                    }
                    BenchStep.values().forEach { step ->
                        val result = results.firstOrNull { it.step == step } ?: return@forEach
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(stepLabel(step)),
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = result.value,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (result.ok) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                        val detail = result.detail
                        if (!result.ok && detail != null) {
                            Text(
                                text = detail,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (connected) {
                TextButton(onClick = { runProbe() }, enabled = !running) {
                    Text(stringResource(R.string.test_tunnel_run))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@StringRes
private fun stepLabel(step: BenchStep): Int = when (step) {
    BenchStep.Name -> R.string.test_tunnel_name
    BenchStep.ConnectCold -> R.string.test_tunnel_cold
    BenchStep.ConnectWarm -> R.string.test_tunnel_warm
    BenchStep.Ttfb -> R.string.test_tunnel_ttfb
    BenchStep.Throughput -> R.string.test_tunnel_speed
    BenchStep.Direct -> R.string.test_tunnel_direct
}

/** One DNS server input; the primary and the secondary differ only in the label. */
@Composable
private fun DnsServerField(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes labelRes: Int,
    valid: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(labelRes), fontSize = 13.sp) },
        singleLine = true,
        isError = !valid,
        supportingText = {
            if (!valid) Text(stringResource(R.string.settings_dns_invalid))
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Display name of a split-routing direct list ID. */
@StringRes
private fun splitListLabelRes(id: String): Int = when (id) {
    "china" -> R.string.split_list_china
    "iran" -> R.string.split_list_iran
    "russia" -> R.string.split_list_russia
    else -> R.string.split_list_none
}
