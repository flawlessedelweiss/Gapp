package com.gapp.proxy.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gapp.proxy.core.model.DnsMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onOpenLogs: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        uri?.let(viewModel::exportBackupTo)
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let(viewModel::importBackupFrom)
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(text = "Settings") })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(modifier = Modifier.height(4.dp))
            DnsSection(state = state, viewModel = viewModel)
            FragmentSection(state = state, viewModel = viewModel)
            NetworkSection(state = state, viewModel = viewModel)
            CoreSection(state = state, viewModel = viewModel, onOpenLogs = onOpenLogs)
            BackupSection(
                onExport = { exportBackupLauncher.launch("gapp-backup.json") },
                onImport = { importBackupLauncher.launch(arrayOf("application/json")) },
            )
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DnsSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    SectionCard(title = "Network & DNS") {
        Text(
            text = "DNS mode",
            style = MaterialTheme.typography.titleSmall,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            DnsMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = state.settings.dnsMode == mode,
                    onClick = { viewModel.setDnsMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = DnsMode.entries.size,
                    ),
                ) {
                    Text(text = mode.label())
                }
            }
        }
        DebouncedTextField(
            label = "Remote DNS (DoH URL or IP)",
            value = state.settings.remoteDns,
            onCommit = viewModel::setRemoteDns,
        )
        DebouncedTextField(
            label = "Direct DNS (IPv4)",
            value = state.settings.directDns,
            onCommit = viewModel::setDirectDns,
        )
        SwitchRow(
            title = "Enable IPv6",
            subtitle = "Allow IPv6 routing and addresses in the tunnel",
            checked = state.settings.ipv6Enabled,
            onCheckedChange = viewModel::setIpv6Enabled,
        )
        SwitchRow(
            title = "Enable sniffing",
            subtitle = "Detect protocol and destination from traffic",
            checked = state.settings.sniffingEnabled,
            onCheckedChange = viewModel::setSniffingEnabled,
        )
    }
}

@Composable
private fun FragmentSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    SectionCard(title = "TLS Fragment") {
        SwitchRow(
            title = "Enable fragmentation",
            subtitle = "Split TLS ClientHello to bypass DPI",
            checked = state.settings.fragmentEnabled,
            onCheckedChange = viewModel::setFragmentEnabled,
        )
        if (state.settings.fragmentEnabled) {
            DebouncedTextField(
                label = "Packets (tlshello or 1-3)",
                value = state.settings.fragmentPackets,
                onCommit = viewModel::setFragmentPackets,
            )
            DebouncedTextField(
                label = "Length (e.g. 10-20)",
                value = state.settings.fragmentLength,
                onCommit = viewModel::setFragmentLength,
            )
            DebouncedTextField(
                label = "Interval (e.g. 10-20)",
                value = state.settings.fragmentInterval,
                onCommit = viewModel::setFragmentInterval,
            )
        }
    }
}

@Composable
private fun NetworkSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    SectionCard(title = "Tunnel & Ping") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DebouncedTextField(
                label = "MTU",
                value = state.settings.vpnMtu.toString(),
                keyboardType = KeyboardType.Number,
                onCommit = viewModel::setVpnMtu,
                modifier = Modifier.weight(1f),
            )
            DebouncedTextField(
                label = "Mixed port",
                value = state.settings.mixedInboundPort.toString(),
                keyboardType = KeyboardType.Number,
                onCommit = viewModel::setMixedInboundPort,
                modifier = Modifier.weight(1f),
            )
        }
        DebouncedTextField(
            label = "Ping URL",
            value = state.settings.pingUrl,
            onCommit = viewModel::setPingUrl,
        )
        SwitchRow(
            title = "Auto-refresh subscriptions",
            subtitle = "Refresh auto-enabled subscriptions on schedule",
            checked = state.settings.autoRefreshSubs,
            onCheckedChange = viewModel::setAutoRefreshSubs,
        )
    }
}

@Composable
private fun CoreSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onOpenLogs: () -> Unit,
) {
    SectionCard(title = "Xray Core") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Core version",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = state.coreVersion.ifBlank { "unknown" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Geo assets",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Download the latest geoip.dat / geosite.dat from Loyalsoldier/v2ray-rules-dat",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Button(
                onClick = viewModel::updateGeoFiles,
                enabled = !state.isUpdatingGeo,
            ) {
                if (state.isUpdatingGeo) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Update")
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Live logs",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Stream Xray core log lines",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Button(onClick = onOpenLogs) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Article,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "View")
            }
        }
    }
}

@Composable
private fun BackupSection(
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    SectionCard(title = "Backup") {
        Text(
            text = "Export all subscriptions, nodes, routing rules and settings to a JSON file, or restore from a previously exported backup.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onExport, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Default.FileDownload,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Export")
            }
            OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Default.FileUpload,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Import")
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebouncedTextField(
    label: String,
    value: String,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    var draft by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        label = { Text(text = label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(
            onDone = {
                if (draft != value) onCommit(draft)
            },
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

private fun DnsMode.label(): String = when (this) {
    DnsMode.DOH -> "DoH"
    DnsMode.UDP -> "UDP"
    DnsMode.FAKEDNS -> "FakeDNS"
}