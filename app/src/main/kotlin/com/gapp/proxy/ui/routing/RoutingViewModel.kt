package com.gapp.proxy.ui.routing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.CustomRule
import com.gapp.proxy.core.model.InstalledAppInfo
import com.gapp.proxy.core.model.RoutingPreset
import com.gapp.proxy.core.model.RuleMatchType
import com.gapp.proxy.core.model.RuleOutbound
import com.gapp.proxy.core.model.SplitTunnelMode
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.RoutingRepository
import com.gapp.proxy.service.VpnController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.InetAddress
import java.util.Locale
import javax.inject.Inject

data class RoutingUiState(
    val routingPreset: RoutingPreset = RoutingPreset.BYPASS_LAN_AND_COUNTRY,
    val bypassCountryCode: String = "cn",
    val bypassCountryCodeInput: String = "cn",
    val splitTunnelMode: SplitTunnelMode = SplitTunnelMode.ALL,
    val splitTunnelPackages: Set<String> = emptySet(),
    val customRules: List<CustomRule> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val appSearchQuery: String = "",
    val showSystemApps: Boolean = false,
    val isLoadingApps: Boolean = false,
    val message: String? = null,
) {
    val bypassCountryCodeDirty: Boolean
        get() = bypassCountryCodeInput != bypassCountryCode

    val selectedAppCount: Int
        get() = splitTunnelPackages.size
}

private data class RoutingSources(
    val settings: AppSettings,
    val rules: List<CustomRule>,
)

private data class RoutingExtras(
    val bypassCountryCodeInput: String? = null,
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val appSearchQuery: String = "",
    val showSystemApps: Boolean = false,
    val isLoadingApps: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class RoutingViewModel @Inject constructor(
    private val routingRepository: RoutingRepository,
    private val settingsStore: SettingsStore,
    private val vpnController: VpnController,
) : ViewModel() {

    private val extras = MutableStateFlow(RoutingExtras())
    private val rulesMutex = Mutex()

    private val sources = combine(
        settingsStore.settingsFlow,
        routingRepository.observeCustomRules(),
    ) { settings, rules ->
        RoutingSources(settings = settings, rules = rules)
    }

    val uiState: StateFlow<RoutingUiState> = combine(sources, extras) { source, extra ->
        RoutingUiState(
            routingPreset = source.settings.routingPreset,
            bypassCountryCode = source.settings.bypassCountryCode,
            bypassCountryCodeInput = extra.bypassCountryCodeInput
                ?: source.settings.bypassCountryCode,
            splitTunnelMode = source.settings.splitTunnelMode,
            splitTunnelPackages = source.settings.splitTunnelPackages,
            customRules = source.rules,
            installedApps = extra.installedApps,
            appSearchQuery = extra.appSearchQuery,
            showSystemApps = extra.showSystemApps,
            isLoadingApps = extra.isLoadingApps,
            message = extra.message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = RoutingUiState(),
    )

    fun selectPreset(preset: RoutingPreset) {
        updateRoutingSettings { settings ->
            settings.copy(routingPreset = preset)
        }
    }

    fun updateBypassCountryCodeInput(value: String) {
        val sanitized = value
            .filter { it in 'a'..'z' || it in 'A'..'Z' }
            .take(2)
        extras.update { it.copy(bypassCountryCodeInput = sanitized) }
    }

    fun saveBypassCountryCode() {
        val pending = extras.value.bypassCountryCodeInput ?: return
        val normalized = pending.trim().lowercase(Locale.US)
        if (normalized.isNotEmpty() && !COUNTRY_CODE_REGEX.matches(normalized)) {
            postMessage("Enter a two-letter country code (e.g. cn) or leave empty")
            return
        }
        viewModelScope.launch {
            val updateOutcome = runCatching {
                var changed = false
                settingsStore.update { settings ->
                    if (settings.bypassCountryCode == normalized) {
                        changed = false
                        settings
                    } else {
                        changed = true
                        settings.copy(bypassCountryCode = normalized)
                    }
                }
                changed
            }
            updateOutcome.onFailure { error ->
                postMessage(error.message ?: "Failed to save bypass country code")
            }
            if (updateOutcome.isFailure) return@launch
            extras.update { it.copy(bypassCountryCodeInput = null) }
            if (updateOutcome.getOrDefault(false)) {
                reloadIfConnected()
            }
        }
    }

    fun selectSplitTunnelMode(mode: SplitTunnelMode) {
        updateRoutingSettings { settings ->
            settings.copy(splitTunnelMode = mode)
        }
    }

    fun loadInstalledApps() {
        if (extras.value.isLoadingApps) return
        extras.update { it.copy(isLoadingApps = true) }
        viewModelScope.launch {
            val outcome = runCatching {
                routingRepository.getInstalledApps(includeSystemApps = true)
            }
            outcome.onSuccess { apps ->
                extras.update { it.copy(installedApps = apps, isLoadingApps = false) }
            }.onFailure { error ->
                extras.update {
                    it.copy(
                        isLoadingApps = false,
                        message = error.message ?: "Failed to load installed apps",
                    )
                }
            }
        }
    }

    fun updateAppSearchQuery(query: String) {
        extras.update { it.copy(appSearchQuery = query) }
    }

    fun setShowSystemApps(show: Boolean) {
        extras.update { it.copy(showSystemApps = show) }
    }

    fun toggleAppSelected(packageName: String) {
        if (packageName.isBlank()) return
        updateRoutingSettings { settings ->
            val updated = if (packageName in settings.splitTunnelPackages) {
                settings.splitTunnelPackages - packageName
            } else {
                settings.splitTunnelPackages + packageName
            }
            settings.copy(splitTunnelPackages = updated)
        }
    }

    fun saveRule(rule: CustomRule) {
        val normalized = rule.copy(
            name = rule.name.trim(),
            value = normalizeRuleValue(rule.matchType, rule.value),
        )
        val validationError = validateCustomRule(normalized)
        if (validationError != null) {
            postMessage(validationError)
            return
        }
        val successMessage = if (normalized.id == 0L) "Rule added" else "Rule updated"
        viewModelScope.launch {
            val outcome = runCatching {
                rulesMutex.withLock {
                    routingRepository.upsertRule(normalized)
                    vpnController.reloadIfConnected()
                }
            }
            outcome.onSuccess { postMessage(successMessage) }
                .onFailure { error ->
                    postMessage(error.message ?: "Failed to save rule")
                }
        }
    }

    fun toggleRuleEnabled(ruleId: Long, enabled: Boolean) {
        viewModelScope.launch {
            val outcome = runCatching {
                rulesMutex.withLock {
                    val rule = routingRepository.observeCustomRules()
                        .first()
                        .firstOrNull { it.id == ruleId }
                        ?: return@withLock
                    routingRepository.upsertRule(rule.copy(enabled = enabled))
                    vpnController.reloadIfConnected()
                }
            }
            outcome.onFailure { error ->
                postMessage(error.message ?: "Failed to update rule")
            }
        }
    }

    fun deleteRule(ruleId: Long) {
        viewModelScope.launch {
            val outcome = runCatching {
                rulesMutex.withLock {
                    routingRepository.deleteRule(ruleId)
                    vpnController.reloadIfConnected()
                }
            }
            outcome.onSuccess { postMessage("Rule deleted") }
                .onFailure { error ->
                    postMessage(error.message ?: "Failed to delete rule")
                }
        }
    }

    fun moveRuleUp(ruleId: Long) {
        moveRule(ruleId, offset = -1)
    }

    fun moveRuleDown(ruleId: Long) {
        moveRule(ruleId, offset = 1)
    }

    fun consumeMessage() {
        extras.update { it.copy(message = null) }
    }

    private fun moveRule(ruleId: Long, offset: Int) {
        viewModelScope.launch {
            val outcome = runCatching {
                rulesMutex.withLock {
                    val current = routingRepository.observeCustomRules().first()
                    val fromIndex = current.indexOfFirst { it.id == ruleId }
                    if (fromIndex < 0) return@withLock
                    val toIndex = fromIndex + offset
                    if (toIndex !in current.indices) return@withLock
                    val reordered = current.toMutableList()
                    val moved = reordered.removeAt(fromIndex)
                    reordered.add(toIndex, moved)
                    reordered.forEachIndexed { index, rule ->
                        if (rule.priority != index) {
                            routingRepository.upsertRule(rule.copy(priority = index))
                        }
                    }
                    vpnController.reloadIfConnected()
                }
            }
            outcome.onFailure { error ->
                postMessage(error.message ?: "Failed to reorder rules")
            }
        }
    }

    private fun updateRoutingSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val outcome = runCatching {
                var changed = false
                settingsStore.update { current ->
                    val updated = transform(current)
                    changed = updated != current
                    updated
                }
                if (changed) {
                    vpnController.reloadIfConnected()
                }
            }
            outcome.onFailure { error ->
                postMessage(error.message ?: "Failed to update routing settings")
            }
        }
    }

    private suspend fun reloadIfConnected() {
        runCatching { vpnController.reloadIfConnected() }
            .onFailure { error ->
                postMessage(error.message ?: "Failed to reload routing")
            }
    }

    private fun postMessage(message: String) {
        extras.update { it.copy(message = message) }
    }
}

private val COUNTRY_CODE_REGEX = Regex("^[a-z]{2}$")
private val DOMAIN_LABEL_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
private val GEO_CODE_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9_.@-]*$")
private val IPV6_LITERAL_REGEX = Regex("^[0-9A-Fa-f:.]+$")

internal fun validateCustomRule(rule: CustomRule): String? {
    val name = rule.name.trim()
    val value = rule.value.trim()
    if (name.isEmpty()) return "Rule name is required"
    if (name.length > 64) return "Rule name must be 64 characters or fewer"
    if (value.isEmpty()) return "Rule value is required"
    if (value.any { it.isWhitespace() }) return "Rule value cannot contain spaces"
    if (rule.priority < 0) return "Priority must be 0 or greater"
    return when (rule.matchType) {
        RuleMatchType.DOMAIN_SUFFIX,
        RuleMatchType.DOMAIN_FULL,
        -> validateDomain(value)
        RuleMatchType.DOMAIN_KEYWORD -> if (value.length > 253) {
            "Keyword must be 253 characters or fewer"
        } else {
            null
        }
        RuleMatchType.GEOSITE,
        RuleMatchType.GEOIP,
        -> validateGeoCode(value)
        RuleMatchType.IP_CIDR -> validateCidr(value)
    }
}

private fun validateDomain(value: String): String? {
    val host = value.removeSuffix(".")
    if (host.isEmpty() || host.length > 253) {
        return "Enter a valid domain like example.com"
    }
    if (host.startsWith('.') || host.contains("..")) {
        return "Enter a valid domain like example.com"
    }
    if (host.split('.').any { !DOMAIN_LABEL_REGEX.matches(it) }) {
        return "Enter a domain without scheme, port, or path (e.g. example.com)"
    }
    return null
}

private fun validateGeoCode(value: String): String? {
    if (value.length > 128 || !GEO_CODE_REGEX.matches(value)) {
        return "Enter a code only, such as cn or category-ads-all"
    }
    return null
}

private fun validateCidr(value: String): String? {
    val slashIndex = value.indexOf('/')
    if (slashIndex <= 0 || slashIndex != value.lastIndexOf('/')) {
        return "Enter a CIDR range like 10.0.0.0/8"
    }
    val host = value.substring(0, slashIndex)
    val prefix = value.substring(slashIndex + 1).toIntOrNull()
        ?: return "CIDR prefix length must be a number"
    val isIpv6 = host.contains(':')
    if (isIpv6) {
        if (prefix !in 0..128) return "IPv6 prefix length must be between 0 and 128"
        if (!IPV6_LITERAL_REGEX.matches(host)) {
            return "Enter a valid IPv6 CIDR like 2001:db8::/32"
        }
        val address = runCatching { InetAddress.getByName(host) }.getOrNull()
        if (address == null || address.address.size != 16) {
            return "Enter a valid IPv6 CIDR like 2001:db8::/32"
        }
    } else {
        if (prefix !in 0..32) return "IPv4 prefix length must be between 0 and 32"
        val octets = host.split('.')
        if (octets.size != 4) return "Enter a valid IPv4 CIDR like 10.0.0.0/8"
        for (octet in octets) {
            if (octet.isEmpty() || octet.length > 3) {
                return "Enter a valid IPv4 CIDR like 10.0.0.0/8"
            }
            if (octet.length > 1 && octet.startsWith('0')) {
                return "Enter a valid IPv4 CIDR like 10.0.0.0/8"
            }
            val number = octet.toIntOrNull()
            if (number == null || number !in 0..255) {
                return "Enter a valid IPv4 CIDR like 10.0.0.0/8"
            }
        }
    }
    return null
}

internal fun normalizeRuleValue(matchType: RuleMatchType, rawValue: String): String {
    val trimmed = rawValue.trim()
    return when (matchType) {
        RuleMatchType.DOMAIN_SUFFIX,
        RuleMatchType.DOMAIN_FULL,
        -> trimmed.removeSuffix(".")
        else -> trimmed
    }
}
