@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.gapp.proxy.ui.routing

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gapp.proxy.core.model.CustomRule
import com.gapp.proxy.core.model.RoutingPreset
import com.gapp.proxy.core.model.RuleMatchType
import com.gapp.proxy.core.model.RuleOutbound
import com.gapp.proxy.core.model.SplitTunnelMode

@Composable
fun RoutingScreen(
    viewModel: RoutingViewModel = hiltViewModel(),
    onOpenAppPicker: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showRuleEditor by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<CustomRule?>(null) }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(text = "Routing") })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "routing_preset") {
                RoutingPresetCard(
                    selectedPreset = state.routingPreset,
                    onSelectPreset = viewModel::selectPreset,
                )
            }
            item(key = "bypass_country") {
                BypassCountryCard(
                    state = state,
                    onCountryInputChange = viewModel::updateBypassCountryCodeInput,
                    onSaveCountry = viewModel::saveBypassCountryCode,
                )
            }
            item(key = "split_tunnel") {
                SplitTunnelCard(
                    state = state,
                    onSelectMode = viewModel::selectSplitTunnelMode,
                    onOpenAppPicker = onOpenAppPicker,
                )
            }
            item(key = "custom_rules_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Custom Rules",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Matched from top to bottom before preset bypass rules.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            editingRule = null
                            showRuleEditor = true
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Add Rule")
                    }
                }
            }
            if (state.customRules.isEmpty()) {
                item(key = "custom_rules_empty") {
                    EmptyRulesCard()
                }
            } else {
                itemsIndexed(
                    items = state.customRules,
                    key = { _, rule -> rule.id },
                ) { index, rule ->
                    RuleCard(
                        rule = rule,
                        ruleIndex = index,
                        totalRules = state.customRules.size,
                        onToggleEnabled = { enabled ->
                            viewModel.toggleRuleEnabled(rule.id, enabled)
                        },
                        onMoveUp = { viewModel.moveRuleUp(rule.id) },
                        onMoveDown = { viewModel.moveRuleDown(rule.id) },
                        onEdit = {
                            editingRule = rule
                            showRuleEditor = true
                        },
                        onDelete = { viewModel.deleteRule(rule.id) },
                    )
                }
            }
        }
    }

    if (showRuleEditor) {
        val suggestedPriority = (state.customRules.maxOfOrNull { it.priority } ?: -1) + 1
        RuleEditorDialog(
            initialRule = editingRule,
            suggestedPriority = suggestedPriority,
            onDismiss = {
                showRuleEditor = false
                editingRule = null
            },
            onConfirm = { rule ->
                viewModel.saveRule(rule)
                showRuleEditor = false
                editingRule = null
            },
        )
    }
}

@Composable
private fun RoutingPresetCard(
    selectedPreset: RoutingPreset,
    onSelectPreset: (RoutingPreset) -> Unit,
) {
    val presets = RoutingPreset.entries
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Routing Preset",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(10.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                presets.forEachIndexed { index, preset ->
                    SegmentedButton(
                        selected = selectedPreset == preset,
                        onClick = { onSelectPreset(preset) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = presets.size,
                        ),
                    ) {
                        Text(
                            text = preset.shortLabel(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = selectedPreset.description(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BypassCountryCard(
    state: RoutingUiState,
    onCountryInputChange: (String) -> Unit,
    onSaveCountry: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val enabled = state.routingPreset != RoutingPreset.ALL_PROXY

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Country Bypass",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = state.bypassCountryCodeInput,
                onValueChange = onCountryInputChange,
                enabled = enabled,
                label = { Text(text = "Bypass country code") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Public,
                        contentDescription = null,
                    )
                },
                trailingIcon = {
                    IconButton(
                        onClick = {
                            focusManager.clearFocus()
                            onSaveCountry()
                        },
                        enabled = enabled && state.bypassCountryCodeDirty,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Save bypass country code",
                        )
                    }
                },
                supportingText = {
                    Text(
                        text = if (enabled) {
                            "Two-letter code such as cn. Leave empty to disable country bypass."
                        } else {
                            "Not used with the All Proxy preset."
                        },
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        focusManager.clearFocus()
                        onSaveCountry()
                    },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SplitTunnelCard(
    state: RoutingUiState,
    onSelectMode: (SplitTunnelMode) -> Unit,
    onOpenAppPicker: () -> Unit,
) {
    val modes = SplitTunnelMode.entries
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenAppPicker),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Apps,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Per-App Split Tunnel",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "${state.splitTunnelMode.shortLabel()} · ${appCountLabel(state.selectedAppCount)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Choose apps for split tunneling",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                modes.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = state.splitTunnelMode == mode,
                        onClick = { onSelectMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = modes.size,
                        ),
                    ) {
                        Text(
                            text = mode.shortLabel(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = state.splitTunnelMode.description(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            TextButton(
                onClick = onOpenAppPicker,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
            ) {
                Text(text = "Manage selected apps")
            }
        }
    }
}

@Composable
private fun EmptyRulesCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.List,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "No custom rules",
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Add domain, geosite, or IP rules to route traffic to Proxy, Direct, or Block.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RuleCard(
    rule: CustomRule,
    ruleIndex: Int,
    totalRules: Int,
    onToggleEnabled: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val (outboundContainer, outboundContent) = when (rule.outbound) {
        RuleOutbound.PROXY -> colorScheme.primaryContainer to colorScheme.onPrimaryContainer
        RuleOutbound.DIRECT -> colorScheme.secondaryContainer to colorScheme.onSecondaryContainer
        RuleOutbound.BLOCK -> colorScheme.errorContainer to colorScheme.onErrorContainer
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rule.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (rule.enabled) {
                            colorScheme.onSurface
                        } else {
                            colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = colorScheme.surface,
                        ) {
                            Text(
                                text = rule.matchType.label(),
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = rule.value,
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = outboundContainer,
                ) {
                    Text(
                        text = rule.outbound.label(),
                        style = MaterialTheme.typography.labelSmall,
                        color = outboundContent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Switch(
                    checked = rule.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Priority ${rule.priority}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onMoveUp,
                    enabled = ruleIndex > 0,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowUp,
                        contentDescription = "Move rule up",
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = ruleIndex < totalRules - 1,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Move rule down",
                    )
                }
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit rule",
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete rule",
                        tint = colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun RuleEditorDialog(
    initialRule: CustomRule?,
    suggestedPriority: Int,
    onDismiss: () -> Unit,
    onConfirm: (CustomRule) -> Unit,
) {
    var name by remember { mutableStateOf(initialRule?.name.orEmpty()) }
    var matchType by remember {
        mutableStateOf(initialRule?.matchType ?: RuleMatchType.DOMAIN_SUFFIX)
    }
    var value by remember { mutableStateOf(initialRule?.value.orEmpty()) }
    var outbound by remember {
        mutableStateOf(initialRule?.outbound ?: RuleOutbound.PROXY)
    }
    var enabled by remember { mutableStateOf(initialRule?.enabled ?: true) }
    var priorityText by remember {
        mutableStateOf((initialRule?.priority ?: suggestedPriority).toString())
    }
    var validationError by remember { mutableStateOf<String?>(null) }
    var matchTypeExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = if (initialRule == null) "Add Custom Rule" else "Edit Custom Rule")
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        validationError = null
                    },
                    label = { Text(text = "Rule name") },
                    placeholder = { Text(text = "Block trackers") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Match type",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { matchTypeExpanded = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = matchType.label(),
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Start,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = "Choose match type",
                            )
                        }
                        DropdownMenu(
                            expanded = matchTypeExpanded,
                            onDismissRequest = { matchTypeExpanded = false },
                        ) {
                            RuleMatchType.entries.forEach { type ->
                                DropdownMenuItem(
                                    text = { Text(text = type.label()) },
                                    onClick = {
                                        matchType = type
                                        matchTypeExpanded = false
                                        validationError = null
                                    },
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = value,
                    onValueChange = {
                        value = it
                        validationError = null
                    },
                    label = { Text(text = "Value") },
                    placeholder = { Text(text = matchType.placeholder()) },
                    supportingText = { Text(text = matchType.valueHint()) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Outbound",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val outbounds = RuleOutbound.entries
                        outbounds.forEachIndexed { index, option ->
                            SegmentedButton(
                                selected = outbound == option,
                                onClick = {
                                    outbound = option
                                    validationError = null
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = outbounds.size,
                                ),
                            ) {
                                Text(text = option.label())
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = priorityText,
                        onValueChange = { input ->
                            priorityText = input.filter { it.isDigit() }.take(5)
                            validationError = null
                        },
                        label = { Text(text = "Priority") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Enabled",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Switch(
                            checked = enabled,
                            onCheckedChange = { enabled = it },
                        )
                    }
                }
                validationError?.let { error ->
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val priority = priorityText.toIntOrNull()
                    if (priority == null) {
                        validationError = "Priority must be a whole number"
                        return@TextButton
                    }
                    val candidate = CustomRule(
                        id = initialRule?.id ?: 0L,
                        name = name,
                        matchType = matchType,
                        value = value,
                        outbound = outbound,
                        enabled = enabled,
                        priority = priority,
                    )
                    val error = validateCustomRule(candidate)
                    if (error != null) {
                        validationError = error
                    } else {
                        onConfirm(candidate)
                    }
                },
            ) {
                Text(text = if (initialRule == null) "Add" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "Cancel")
            }
        },
    )
}

private fun appCountLabel(count: Int): String =
    "$count app${if (count == 1) "" else "s"} selected"

private fun RoutingPreset.shortLabel(): String = when (this) {
    RoutingPreset.ALL_PROXY -> "All"
    RoutingPreset.BYPASS_LAN_AND_COUNTRY -> "Bypass"
    RoutingPreset.ADBLOCK -> "Adblock"
}

private fun RoutingPreset.description(): String = when (this) {
    RoutingPreset.ALL_PROXY ->
        "Send all traffic through the selected proxy node."
    RoutingPreset.BYPASS_LAN_AND_COUNTRY ->
        "Proxy all traffic except LAN, the bypass country, and matching custom rules."
    RoutingPreset.ADBLOCK ->
        "Block known ad domains, then bypass LAN and the bypass country for everything else."
}

private fun SplitTunnelMode.shortLabel(): String = when (this) {
    SplitTunnelMode.ALL -> "All Apps"
    SplitTunnelMode.ALLOWLIST -> "Allowlist"
    SplitTunnelMode.DENYLIST -> "Denylist"
}

private fun SplitTunnelMode.description(): String = when (this) {
    SplitTunnelMode.ALL -> "All apps use the VPN. Gapp excludes itself automatically."
    SplitTunnelMode.ALLOWLIST -> "Only the selected apps use the VPN."
    SplitTunnelMode.DENYLIST -> "The selected apps bypass the VPN."
}

private fun RuleMatchType.label(): String = when (this) {
    RuleMatchType.DOMAIN_SUFFIX -> "Domain suffix"
    RuleMatchType.DOMAIN_FULL -> "Exact domain"
    RuleMatchType.DOMAIN_KEYWORD -> "Domain keyword"
    RuleMatchType.GEOSITE -> "Geosite"
    RuleMatchType.IP_CIDR -> "IP CIDR"
    RuleMatchType.GEOIP -> "GeoIP"
}

private fun RuleOutbound.label(): String = when (this) {
    RuleOutbound.PROXY -> "Proxy"
    RuleOutbound.DIRECT -> "Direct"
    RuleOutbound.BLOCK -> "Block"
}

private fun RuleMatchType.placeholder(): String = when (this) {
    RuleMatchType.DOMAIN_SUFFIX -> "example.com"
    RuleMatchType.DOMAIN_FULL -> "www.example.com"
    RuleMatchType.DOMAIN_KEYWORD -> "analytics"
    RuleMatchType.GEOSITE -> "category-ads-all"
    RuleMatchType.IP_CIDR -> "10.0.0.0/8"
    RuleMatchType.GEOIP -> "cn"
}

private fun RuleMatchType.valueHint(): String = when (this) {
    RuleMatchType.DOMAIN_SUFFIX -> "Matches the domain and all of its subdomains."
    RuleMatchType.DOMAIN_FULL -> "Matches only the exact domain."
    RuleMatchType.DOMAIN_KEYWORD -> "Matches domains containing this text."
    RuleMatchType.GEOSITE -> "Geosite code without the geosite: prefix."
    RuleMatchType.IP_CIDR -> "IPv4 or IPv6 CIDR range."
    RuleMatchType.GEOIP -> "GeoIP code without the geoip: prefix."
}
