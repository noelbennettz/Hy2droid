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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.leaf3stones.hy2droid.R
import us.leaf3stones.hy2droid.data.Profile
import java.util.UUID

/** Add/edit form for a single profile. [initial] is null when creating a new one. */
@Composable
fun EditProfileScreen(
    initial: Profile?,
    onSave: (Profile) -> Unit,
    onBack: () -> Unit,
) {
    val profileId = remember { initial?.id ?: UUID.randomUUID().toString() }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var server by remember { mutableStateOf(initial?.server.orEmpty()) }
    var port by remember { mutableStateOf((initial?.port ?: 443).toString()) }
    var auth by remember { mutableStateOf(initial?.auth.orEmpty()) }
    var sni by remember { mutableStateOf(initial?.sni.orEmpty()) }
    var obfs by remember { mutableStateOf(initial?.obfsPassword.orEmpty()) }
    var brutal by remember { mutableStateOf(initial?.brutal ?: false) }
    var tx by remember { mutableStateOf(initial?.txMbps?.takeIf { it > 0 }?.toString().orEmpty()) }
    var rx by remember { mutableStateOf(initial?.rxMbps?.takeIf { it > 0 }?.toString().orEmpty()) }
    var insecure by remember { mutableStateOf(initial?.insecure ?: false) }
    var fastOpen by remember { mutableStateOf(initial?.fastOpen ?: true) }
    val scroll = rememberScrollState()

    // A port outside 1–65535 would only surface as a core error after Connect.
    val portValue = port.toIntOrNull()
    val portValid = portValue != null && portValue in 1..65535
    val valid = server.isNotBlank() && auth.isNotBlank() && portValid

    // The auth and obfs fields are visible here: keep them out of screenshots.
    SecureWindow()

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            HyScreenHeader(
                title = stringResource(if (initial == null) R.string.edit_title_add else R.string.edit_title_edit),
                onBack = onBack,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scroll)
                    .padding(horizontal = 20.dp),
            ) {
                Spacer(Modifier.height(6.dp))
                ProfileField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.field_name),
                )
                ProfileField(
                    value = server,
                    onValueChange = { server = it },
                    label = stringResource(R.string.field_server),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text(stringResource(R.string.field_port), fontSize = 13.sp) },
                    singleLine = true,
                    isError = port.isNotEmpty() && !portValid,
                    supportingText = {
                        if (port.isNotEmpty() && !portValid) {
                            Text(stringResource(R.string.field_port_invalid), fontSize = 11.5.sp)
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = auth,
                    onValueChange = { auth = it },
                    label = { Text(stringResource(R.string.field_auth), fontSize = 13.sp) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
                ProfileField(
                    value = sni,
                    onValueChange = { sni = it },
                    label = stringResource(R.string.field_sni),
                )
                OutlinedTextField(
                    value = obfs,
                    onValueChange = { obfs = it },
                    label = { Text(stringResource(R.string.field_obfs), fontSize = 13.sp) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )

                Spacer(Modifier.height(4.dp))
                HyGroup {
                    HySwitchRow(
                        title = stringResource(R.string.field_brutal),
                        subtitle = null,
                        checked = brutal,
                        onChange = { brutal = it },
                    )
                }
                if (brutal) {
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth()) {
                        ProfileField(
                            value = tx,
                            onValueChange = { tx = it.filter(Char::isDigit) },
                            label = stringResource(R.string.field_tx),
                            modifier = Modifier.weight(1f),
                            numeric = true,
                        )
                        Spacer(Modifier.width(10.dp))
                        ProfileField(
                            value = rx,
                            onValueChange = { rx = it.filter(Char::isDigit) },
                            label = stringResource(R.string.field_rx),
                            modifier = Modifier.weight(1f),
                            numeric = true,
                        )
                    }
                    Text(
                        text = stringResource(R.string.bandwidth_hint),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                } else {
                    // Keep the disabled rate fields visible, as before.
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth()) {
                        ProfileField(
                            value = tx,
                            onValueChange = {},
                            label = stringResource(R.string.field_tx),
                            modifier = Modifier.weight(1f),
                            numeric = true,
                            enabled = false,
                        )
                        Spacer(Modifier.width(10.dp))
                        ProfileField(
                            value = rx,
                            onValueChange = {},
                            label = stringResource(R.string.field_rx),
                            modifier = Modifier.weight(1f),
                            numeric = true,
                            enabled = false,
                        )
                    }
                    Text(
                        text = stringResource(R.string.bandwidth_hint),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }

                Spacer(Modifier.height(10.dp))
                HyGroup {
                    HySwitchRow(
                        title = stringResource(R.string.field_insecure),
                        subtitle = null,
                        checked = insecure,
                        onChange = { insecure = it },
                    )
                    HyRowDivider()
                    HySwitchRow(
                        title = stringResource(R.string.field_fast_open),
                        subtitle = stringResource(R.string.field_fast_open_summary),
                        checked = fastOpen,
                        onChange = { fastOpen = it },
                    )
                }
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = {
                        onSave(
                            Profile(
                                id = profileId,
                                name = name.ifBlank { Profile.normalizeServer(server) },
                                server = Profile.normalizeServer(server),
                                port = portValue ?: 443,
                                auth = auth,
                                sni = sni.trim(),
                                obfsPassword = obfs.trim(),
                                insecure = insecure,
                                brutal = brutal,
                                txMbps = tx.toIntOrNull() ?: 0,
                                rxMbps = rx.toIntOrNull() ?: 0,
                                fastOpen = fastOpen,
                            ),
                        )
                    },
                    enabled = valid,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(stringResource(R.string.action_save))
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ProfileField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 13.sp, lineHeight = 18.sp) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
        ),
        modifier = modifier.fillMaxWidth().padding(bottom = 10.dp),
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}
