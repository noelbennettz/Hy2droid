package us.leaf3stones.hy2droid.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.leaf3stones.hy2droid.R
import us.leaf3stones.hy2droid.data.BlockRule

/**
 * Settings → Blocked traffic: flows matching a rule are refused inside the
 * tunnel (TCP gets a reset, UDP is dropped) and never reach the core.
 *
 * The motivating case is QUIC: browsers open UDP/443 first and Hysteria 2
 * cannot accelerate UDP, so QUIC is markedly slower than TCP on poor networks.
 * Blocking it makes them fall back to TCP/TLS.
 */
@Composable
fun BlockRulesScreen(viewModel: MainViewModel, onBack: () -> Unit) {
    val rules by viewModel.blockRules.collectAsState()

    var tcp by remember { mutableStateOf(false) }
    var udp by remember { mutableStateOf(true) }
    var fromText by remember { mutableStateOf("") }
    var toText by remember { mutableStateOf("") }

    val fromPort = fromText.trim()
    val toPort = toText.trim()
    val candidate = BlockRule.fromInput(
        tcp = tcp,
        udp = udp,
        portText = if (toPort.isEmpty()) fromPort else "$fromPort-$toPort",
    )
    val showInvalid = (fromPort.isNotEmpty() || toPort.isNotEmpty()) && candidate == null
    val quicBlocked = rules.any { it.matches(BlockRule.QUIC.portFrom, udp = true) }
    val colors = MaterialTheme.colorScheme

    fun add(rule: BlockRule) {
        if (rules.none { it == rule }) viewModel.setBlockRules(rules + rule)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
            HyScreenHeader(stringResource(R.string.block_title), onBack)
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                HyNote(
                    text = stringResource(R.string.block_hint),
                    modifier = Modifier.padding(horizontal = 0.dp, vertical = 2.dp),
                )
                Spacer(Modifier.height(8.dp))
                if (rules.isEmpty()) {
                    Text(
                        text = stringResource(R.string.block_empty),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                    )
                } else {
                    HyGroup {
                        rules.forEachIndexed { index, rule ->
                            RuleRow(rule = rule, onDelete = { viewModel.setBlockRules(rules - rule) })
                            if (index != rules.lastIndex) HyRowDivider()
                        }
                    }
                }

                HySectionHeader(stringResource(R.string.block_add_rule))
                HyGroup {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = tcp && !udp,
                            onClick = { tcp = true; udp = false },
                            label = { Text(stringResource(R.string.block_proto_tcp), fontSize = 13.sp) },
                        )
                        Spacer(Modifier.width(8.dp))
                        FilterChip(
                            selected = udp && !tcp,
                            onClick = { tcp = false; udp = true },
                            label = { Text(stringResource(R.string.block_proto_udp), fontSize = 13.sp) },
                        )
                        Spacer(Modifier.width(8.dp))
                        FilterChip(
                            selected = tcp && udp,
                            onClick = { tcp = true; udp = true },
                            label = { Text(stringResource(R.string.block_proto_both), fontSize = 13.sp) },
                        )
                    }
                    HyRowDivider()
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        OutlinedTextField(
                            value = fromText,
                            onValueChange = { fromText = it.trim() },
                            label = { Text(stringResource(R.string.block_port_from), fontSize = 13.sp) },
                            singleLine = true,
                            isError = showInvalid,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(
                            value = toText,
                            onValueChange = { toText = it.trim() },
                            label = { Text(stringResource(R.string.block_port_to), fontSize = 13.sp) },
                            singleLine = true,
                            isError = showInvalid,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (showInvalid) {
                        Text(
                            text = stringResource(R.string.block_port_invalid),
                            fontSize = 11.5.sp,
                            color = colors.error,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        )
                    }
                    HyRowDivider()
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                candidate?.let { add(it) }
                                fromText = ""
                                toText = ""
                            },
                            enabled = candidate != null,
                        ) {
                            Text(stringResource(R.string.block_action_add), fontSize = 13.sp)
                        }
                        if (!quicBlocked) {
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = { add(BlockRule.QUIC) }) {
                                Text(stringResource(R.string.block_preset_quic), fontSize = 13.sp)
                            }
                        }
                    }
                }
                HyNote(
                    text = stringResource(R.string.block_applies_hint),
                    modifier = Modifier.padding(top = 14.dp, bottom = 24.dp)
                        .padding(horizontal = 0.dp),
                )
            }
        }
    }
}

@Composable
private fun RuleRow(rule: BlockRule, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${protoLabel(rule)} ${rule.portSpec}",
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = HyIcons.Delete,
                contentDescription = stringResource(R.string.action_delete),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun protoLabel(rule: BlockRule): String = when {
    rule.tcp && rule.udp -> stringResource(R.string.block_proto_both)
    rule.udp -> stringResource(R.string.block_proto_udp)
    else -> stringResource(R.string.block_proto_tcp)
}
