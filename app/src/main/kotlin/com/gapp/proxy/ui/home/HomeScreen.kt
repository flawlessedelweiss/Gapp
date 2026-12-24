package com.gapp.proxy.ui.home

import android.graphics.Bitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gapp.proxy.R
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.ui.theme.LatencyGood
import com.gapp.proxy.ui.theme.LatencyMedium
import com.gapp.proxy.ui.theme.LatencyPoor
import com.gapp.proxy.ui.theme.LatencyUnknown
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.util.Locale
import android.graphics.Color as AndroidColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel(),
    onOpenQrScanner: () -> Unit = {},
    onToggleConnection: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    var shareNode by remember { mutableStateOf<NodeEntity?>(null) }
    val expandedGroups = remember { mutableStateMapOf<String, Boolean>() }
    val nodeGroups = remember(state.nodes) { groupNodesByRegion(state.nodes) }
    val subscriptionNames = remember(state.subscriptions) {
        state.subscriptions.associate { it.id to it.name }
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.app_name)) },
                actions = {
                    IconButton(
                        onClick = {
                            viewModel.importClipboard(clipboardManager.getText()?.text.orEmpty())
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentPaste,
                            contentDescription = "Import from clipboard",
                        )
                    }
                    IconButton(onClick = onOpenQrScanner) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = "Scan QR code",
                        )
                    }
                    IconButton(
                        onClick = viewModel::pingAllNodes,
                        enabled = !state.isBatchPinging,
                    ) {
                        if (state.isBatchPinging) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = "Batch ping all nodes",
                            )
                        }
                    }
                    IconButton(onClick = viewModel::sortNodesByLatency) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Sort,
                            contentDescription = "Sort by delay",
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            ConnectionHeroCard(
                state = state,
                onToggleConnection = onToggleConnection,
                onPingActiveTunnel = viewModel::pingActiveTunnel,
            )
            SubscriptionFilterRow(
                subscriptions = state.subscriptions,
                selectedSubscriptionId = state.selectedSubscriptionId,
                onSelect = viewModel::selectSubscriptionFilter,
            )
            if (state.nodes.isEmpty()) {
                EmptyNodesState(modifier = Modifier.weight(1f))
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    nodeGroups.forEach { group ->
                        val expanded = expandedGroups[group.key] == true
                        if (group.nodes.size > 1) {
                            val sourceName = if (state.selectedSubscriptionId == null) {
                                group.subscriptionId?.let(subscriptionNames::get) ?: "Manual nodes"
                            } else {
                                null
                            }
                            item(key = "region:${group.key}") {
                                RegionGroupHeader(
                                    title = group.region,
                                    sourceName = sourceName,
                                    nodeCount = group.nodes.size,
                                    bestLatencyMs = fastestNode(group.nodes)?.latencyMs
                                        ?.takeIf { it > 0 },
                                    expanded = expanded,
                                    onSelectFastest = {
                                        fastestNode(group.nodes)?.let { viewModel.selectNode(it.id) }
                                    },
                                    onToggleExpanded = { expandedGroups[group.key] = !expanded },
                                )
                            }
                        }
                        if (group.nodes.size == 1 || expanded) {
                            items(items = group.nodes, key = { it.id }) { node ->
                                NodeCard(
                                    node = node,
                                    selected = state.selectedNodeId == node.id,
                                    onClick = { viewModel.selectNode(node.id) },
                                    onShare = { shareNode = node },
                                    onDelete = { viewModel.deleteNode(node.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    shareNode?.let { node ->
        QrShareDialog(node = node, onDismiss = { shareNode = null })
    }
}

@Composable
private fun RegionGroupHeader(
    title: String,
    sourceName: String?,
    nodeCount: Int,
    bestLatencyMs: Int?,
    expanded: Boolean,
    onSelectFastest: () -> Unit,
    onToggleExpanded: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onSelectFastest)
                    .padding(vertical = 4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                val sourceLabel = sourceName?.let { "$it · " }.orEmpty()
                val actionLabel = bestLatencyMs?.let { "fastest $it ms · tap to select" }
                    ?: "tap to select fastest"
                Text(
                    text = "$sourceLabel$nodeCount nodes · $actionLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onToggleExpanded) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                    contentDescription = if (expanded) "Collapse region" else "Expand region",
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionHeroCard(
    state: HomeUiState,
    onToggleConnection: () -> Unit,
    onPingActiveTunnel: () -> Unit,
) {
    val vpnState = state.vpnState
    val statusText = connectionStatusText(vpnState)
    val statusColor = connectionStatusColor(vpnState)
    val transitioning = vpnState is VpnState.Connecting || vpnState is VpnState.Stopping

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Connection",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = connectionDetailText(vpnState),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = statusColor,
                ) {
                    Text(
                        text = statusText.uppercase(Locale.US),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrafficMetric(
                    label = "↑ Upload",
                    value = formatRate(state.traffic.uplinkBps),
                    modifier = Modifier.weight(1f),
                )
                TrafficMetric(
                    label = "↓ Download",
                    value = formatRate(state.traffic.downlinkBps),
                    modifier = Modifier.weight(1f),
                )
                TrafficMetric(
                    label = "Total",
                    value = formatBytes(
                        state.traffic.totalUplinkBytes + state.traffic.totalDownlinkBytes,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssistChip(
                    onClick = onPingActiveTunnel,
                    modifier = Modifier.weight(1f),
                    label = {
                        Text(
                            text = activePingLabel(state),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        if (state.isActivePingRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
                Button(
                    onClick = onToggleConnection,
                    enabled = !transitioning,
                    modifier = Modifier.height(48.dp),
                ) {
                    if (transitioning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = if (state.isConnected) {
                                Icons.Default.PowerSettingsNew
                            } else {
                                Icons.Default.PlayArrow
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = connectionButtonText(vpnState))
                }
            }
        }
    }
}

@Composable
private fun TrafficMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SubscriptionFilterRow(
    subscriptions: List<SubscriptionEntity>,
    selectedSubscriptionId: Long?,
    onSelect: (Long?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = selectedSubscriptionId == null,
            onClick = { onSelect(null) },
            label = { Text(text = "All") },
        )
        subscriptions.forEach { subscription ->
            FilterChip(
                selected = selectedSubscriptionId == subscription.id,
                onClick = { onSelect(subscription.id) },
                label = {
                    Text(
                        text = subscription.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun NodeCard(
    node: NodeEntity,
    selected: Boolean,
    onClick: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 2.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .width(4.dp)
                    .height(48.dp),
                shape = RoundedCornerShape(50),
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
            ) {}
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = node.protocol.name,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Text(
                        text = node.remark,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = "${node.address}:${node.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            LatencyBadge(latencyMs = node.latencyMs)
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Node actions",
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(text = "Share QR") },
                        leadingIcon = {
                            Icon(imageVector = Icons.Default.Share, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onShare()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(text = "Delete") },
                        leadingIcon = {
                            Icon(imageVector = Icons.Default.Delete, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LatencyBadge(latencyMs: Int?) {
    val label: String
    val color: Color
    when {
        latencyMs == null -> {
            label = "—"
            color = LatencyUnknown
        }
        latencyMs <= 0 -> {
            label = "Timeout"
            color = LatencyPoor
        }
        latencyMs < 100 -> {
            label = "$latencyMs ms"
            color = LatencyGood
        }
        latencyMs < 250 -> {
            label = "$latencyMs ms"
            color = LatencyMedium
        }
        else -> {
            label = "$latencyMs ms"
            color = LatencyPoor
        }
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
    }
}

@Composable
private fun EmptyNodesState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.Inbox,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "No nodes yet",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Import a subscription link or share URI from the clipboard to get started.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QrShareDialog(
    node: NodeEntity,
    onDismiss: () -> Unit,
) {
    val qrCode = remember(node.id, node.rawUri) { generateQrBitmap(node.rawUri, 512) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Share Node") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (qrCode != null) {
                    androidx.compose.foundation.Image(
                        bitmap = qrCode,
                        contentDescription = "QR code for ${node.remark}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(240.dp),
                    )
                } else {
                    Text(
                        text = "Unable to generate QR code for this node.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = node.remark,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = node.rawUri,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "Close")
            }
        },
    )
}

private fun generateQrBitmap(content: String, size: Int): ImageBitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1,
    )
    val matrix = QRCodeWriter().encode(
        content,
        BarcodeFormat.QR_CODE,
        size,
        size,
        hints,
    )
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val offset = y * width
        for (x in 0 until width) {
            pixels[offset + x] = if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    bitmap.asImageBitmap()
}.getOrNull()

private fun connectionStatusText(vpnState: VpnState): String = when (vpnState) {
    is VpnState.Connected -> "Connected"
    is VpnState.Connecting -> "Connecting"
    is VpnState.Stopping -> "Disconnecting"
    is VpnState.Error -> "Error"
    is VpnState.Disconnected -> "Disconnected"
}

@Composable
private fun connectionStatusColor(vpnState: VpnState): Color = when (vpnState) {
    is VpnState.Connected -> MaterialTheme.colorScheme.primary
    is VpnState.Connecting, is VpnState.Stopping -> MaterialTheme.colorScheme.tertiary
    is VpnState.Error -> MaterialTheme.colorScheme.error
    is VpnState.Disconnected -> MaterialTheme.colorScheme.outline
}

private fun connectionDetailText(vpnState: VpnState): String = when (vpnState) {
    is VpnState.Connected -> "Active node: ${vpnState.nodeRemark}"
    is VpnState.Connecting -> "Starting ${vpnState.nodeRemark}"
    is VpnState.Stopping -> "Shutting down tunnel"
    is VpnState.Error -> vpnState.message
    is VpnState.Disconnected -> "Select a node and connect"
}

private fun connectionButtonText(vpnState: VpnState): String = when (vpnState) {
    is VpnState.Connected -> "Disconnect"
    is VpnState.Connecting -> "Connecting"
    is VpnState.Stopping -> "Disconnecting"
    is VpnState.Error, is VpnState.Disconnected -> "Connect"
}

private fun activePingLabel(state: HomeUiState): String = when {
    state.isActivePingRunning -> "Pinging tunnel..."
    state.activePingLatencyMs != null && state.activePingLatencyMs > 0 ->
        "Tunnel ${state.activePingLatencyMs} ms"
    state.activePingLatencyMs != null -> "Tunnel ping failed"
    else -> "Ping active tunnel"
}

private fun formatRate(bytesPerSecond: Long): String = when {
    bytesPerSecond >= 1024L * 1024L -> String.format(
        Locale.US,
        "%.2f MB/s",
        bytesPerSecond / (1024.0 * 1024.0),
    )
    bytesPerSecond >= 1024L -> String.format(
        Locale.US,
        "%.1f KB/s",
        bytesPerSecond / 1024.0,
    )
    else -> "$bytesPerSecond B/s"
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(
        Locale.US,
        "%.2f GB",
        bytes / (1024.0 * 1024.0 * 1024.0),
    )
    bytes >= 1024L * 1024L -> String.format(
        Locale.US,
        "%.1f MB",
        bytes / (1024.0 * 1024.0),
    )
    bytes >= 1024L -> String.format(
        Locale.US,
        "%.1f KB",
        bytes / 1024.0,
    )
    else -> "$bytes B"
}
