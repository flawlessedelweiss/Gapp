@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.gapp.proxy.ui.routing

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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gapp.proxy.core.model.InstalledAppInfo

@Composable
fun AppPickerScreen(
    viewModel: RoutingViewModel = hiltViewModel(),
    onBack: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.loadInstalledApps()
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeMessage()
    }

    val visibleApps = remember(
        state.installedApps,
        state.appSearchQuery,
        state.showSystemApps,
    ) {
        val query = state.appSearchQuery.trim()
        state.installedApps.filter { app ->
            (state.showSystemApps || !app.isSystemApp) &&
                (
                    query.isEmpty() ||
                        app.label.contains(query, ignoreCase = true) ||
                        app.packageName.contains(query, ignoreCase = true)
                    )
        }
    }
    val selectedApps = remember(visibleApps, state.splitTunnelPackages) {
        visibleApps.filter { it.packageName in state.splitTunnelPackages }
    }
    val otherApps = remember(visibleApps, state.splitTunnelPackages) {
        visibleApps.filter { it.packageName !in state.splitTunnelPackages }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = "Split Tunnel Apps") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::loadInstalledApps,
                        enabled = !state.isLoadingApps,
                    ) {
                        if (state.isLoadingApps) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reload installed apps",
                            )
                        }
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
            OutlinedTextField(
                value = state.appSearchQuery,
                onValueChange = viewModel::updateAppSearchQuery,
                placeholder = { Text(text = "Search apps or packages") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = {
                    if (state.appSearchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateAppSearchQuery("") }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear search",
                            )
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Show system apps",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "${appCountLabel(state.selectedAppCount)} · ${
                            if (state.showSystemApps) {
                                "System apps included"
                            } else {
                                "System apps hidden"
                            }
                        }",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = state.showSystemApps,
                    onCheckedChange = viewModel::setShowSystemApps,
                )
            }
            if (state.isLoadingApps) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
            }
            when {
                state.isLoadingApps && state.installedApps.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Loading installed apps...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                visibleApps.isEmpty() -> {
                    AppPickerEmptyState(
                        state = state,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        if (selectedApps.isNotEmpty()) {
                            item(key = "header_selected") {
                                AppSectionHeader(
                                    title = "Selected",
                                    count = selectedApps.size,
                                )
                            }
                            items(
                                items = selectedApps,
                                key = { "selected_${it.packageName}" },
                            ) { app ->
                                AppRow(
                                    app = app,
                                    selected = true,
                                    onToggleSelected = viewModel::toggleAppSelected,
                                )
                            }
                        }
                        if (otherApps.isNotEmpty()) {
                            item(key = "header_other") {
                                AppSectionHeader(
                                    title = if (selectedApps.isNotEmpty()) {
                                        "Other apps"
                                    } else {
                                        "All apps"
                                    },
                                    count = otherApps.size,
                                )
                            }
                            items(
                                items = otherApps,
                                key = { "other_${it.packageName}" },
                            ) { app ->
                                AppRow(
                                    app = app,
                                    selected = false,
                                    onToggleSelected = viewModel::toggleAppSelected,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppSectionHeader(
    title: String,
    count: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AppRow(
    app: InstalledAppInfo,
    selected: Boolean,
    onToggleSelected: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = selected,
                role = Role.Checkbox,
                onValueChange = { onToggleSelected(app.packageName) },
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = selected,
            onCheckedChange = null,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (app.isSystemApp) {
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    text = "System",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun AppPickerEmptyState(
    state: RoutingUiState,
    modifier: Modifier = Modifier,
) {
    val message = when {
        state.installedApps.isEmpty() -> "No installed apps found"
        state.appSearchQuery.isNotBlank() ->
            "No apps match \"${state.appSearchQuery.trim()}\""
        !state.showSystemApps ->
            "No user apps found. Turn on Show system apps to include system packages."
        else -> "No installed apps found"
    }
    Box(
        modifier = modifier.padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun appCountLabel(count: Int): String =
    "$count app${if (count == 1) "" else "s"} selected"
