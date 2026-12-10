package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.AiProviderDiagnostics
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.ProviderHealthStatus
import com.example.ai.ProviderUiDiagnostics
import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.AyraSettings
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGraphiteElevated
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraVioletDeep
import com.example.ui.theme.AyraWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiAiRoutingCard(
    settings: AyraSettings,
    aiDiagnostics: AiProviderDiagnostics,
    onUpdateAiRoutingMode: (AiRoutingMode) -> Unit,
    onUpdatePrimaryAiProvider: (AiProviderType) -> Unit,
    onUpdateFallbackAiProvider: (AiProviderType?) -> Unit,
    onMoveManualPriority: (AiProviderType, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    AyraGlassCard(
        cornerRadius = 20.dp,
        borderColor = AyraCyanHighlight.copy(alpha = 0.55f),
        modifier = modifier.testTag("ai_routing_mode_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = AyraCyanHighlight)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "স্মার্ট Multi-AI অটো-সুইচ ও রাউটিং",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Text(
                text = "কোনো AI প্রোভাইডারে 429/কোটা শেষ, সার্ভার ত্রুটি, টাইমআউট বা নেটওয়ার্ক সমস্যা হলে AYRA কোনো টেক্সট/কথা পুনরাবৃত্তি না করেই স্বয়ংক্রিয়ভাবে পরবর্তী সুস্থ AI-এ সুইচ করবে।",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = "রাউটিং মোড",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AiRoutingMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.aiRoutingMode == mode,
                        onClick = { onUpdateAiRoutingMode(mode) },
                        label = { Text(mode.label) },
                        modifier = Modifier.testTag("routing_mode_${mode.name.lowercase()}")
                    )
                }
            }

            if (settings.aiRoutingMode == AiRoutingMode.MANUAL) {
                HorizontalDivider(color = AyraGlassBorder)
                Text(
                    text = "ম্যানুয়াল Priority ক্রম (উপর থেকে নিচে চেষ্টা করবে):",
                    style = MaterialTheme.typography.labelLarge,
                    color = AyraCyanHighlight
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val order = settings.manualPriorityOrder
                    order.forEachIndexed { idx, provider ->
                        val isEnabled = settings.isProviderEnabled(provider)
                        Surface(
                            color = AyraGraphiteElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isEnabled) AyraGlassBorder else AyraGlassBorder.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${idx + 1}. ${provider.label}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (isEnabled) "চালু" else "বন্ধ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isEnabled) AyraSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                                IconButton(
                                    onClick = { onMoveManualPriority(provider, true) },
                                    enabled = idx > 0,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("priority_up_${provider.name.lowercase()}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ArrowUpward,
                                        contentDescription = "${provider.label} উপরে তুলুন",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onMoveManualPriority(provider, false) },
                                    enabled = idx < order.lastIndex,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("priority_down_${provider.name.lowercase()}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ArrowDownward,
                                        contentDescription = "${provider.label} নিচে নামান",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = AyraGlassBorder)

            Text(
                text = "প্রাথমিক AI প্রোভাইডার",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AiProviderType.entries.forEach { provider ->
                    FilterChip(
                        selected = settings.primaryAiProvider == provider,
                        onClick = { onUpdatePrimaryAiProvider(provider) },
                        label = { Text(provider.label) },
                        modifier = Modifier.testTag("primary_provider_${provider.name.lowercase()}")
                    )
                }
            }

            Text(
                text = "ব্যাকআপ (Failover) প্রোভাইডার",
                style = MaterialTheme.typography.labelLarge
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = settings.fallbackAiProvider == null,
                    onClick = { onUpdateFallbackAiProvider(null) },
                    label = { Text("বন্ধ") },
                    modifier = Modifier.testTag("fallback_provider_none")
                )
                AiProviderType.entries.forEach { provider ->
                    FilterChip(
                        selected = settings.fallbackAiProvider == provider,
                        onClick = { onUpdateFallbackAiProvider(provider) },
                        label = { Text(provider.label) },
                        modifier = Modifier.testTag("fallback_provider_${provider.name.lowercase()}")
                    )
                }
            }

            if (!aiDiagnostics.failoverNotice.isNullOrBlank()) {
                Surface(
                    color = AyraWarning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AyraWarning.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_failover_notice_banner")
                ) {
                    Text(
                        text = aiDiagnostics.failoverNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = AyraWarning,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DedicatedProviderApiCard(
    provider: AiProviderType,
    settings: AyraSettings,
    aiDiagnostics: AiProviderDiagnostics,
    maskedSavedKey: String,
    placeholderHint: String,
    onToggleEnabled: (Boolean) -> Unit,
    onSaveKeyOnly: (String) -> Unit,
    onConnectOrTest: (String) -> Unit,
    onDetectModels: () -> Unit,
    onSelectModel: (String) -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uriHandler = LocalUriHandler.current
    val tagPrefix = "provider_${provider.name.lowercase()}"
    val resolved = remember(provider, settings, aiDiagnostics) {
        resolveProviderUiState(provider, settings, aiDiagnostics)
    }

    var apiKeyInput by remember(provider) { mutableStateOf("") }
    var keyVisible by remember(provider) { mutableStateOf(false) }
    var modelDraft by remember(provider, resolved.selectedModel) {
        mutableStateOf(resolved.selectedModel)
    }
    var showOpenRouterPicker by remember(provider) { mutableStateOf(false) }

    val isEnabled = settings.isProviderEnabled(provider)
    val isConnected = resolved.health is ProviderHealthStatus.Connected
    val isChecking = resolved.health is ProviderHealthStatus.Checking
    val isError = resolved.health is ProviderHealthStatus.Failed

    val statusBadgeColor = when {
        isConnected -> AyraSuccess
        isError -> AyraError
        isChecking -> AyraCyanHighlight
        resolved.health is ProviderHealthStatus.Ready -> AyraWarning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val statusText = when (val h = resolved.health) {
        is ProviderHealthStatus.Connected -> h.detail
        is ProviderHealthStatus.Failed -> "ব্যর্থ: ${h.error}"
        ProviderHealthStatus.Checking -> "সংযোগ ও মডেল যাচাই চলছে..."
        ProviderHealthStatus.Ready -> "API Key সংরক্ষিত — পরীক্ষা করুন"
        ProviderHealthStatus.Unconfigured -> "সংযুক্ত নয়"
    }

    Surface(
        color = AyraGraphiteElevated.copy(alpha = 0.72f),
        border = BorderStroke(
            1.dp,
            when {
                isConnected -> AyraSuccess.copy(alpha = 0.45f)
                isError -> AyraError.copy(alpha = 0.45f)
                else -> AyraGlassBorder
            }
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: Provider title + Masked key + Enable/Disable Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.SmartToy,
                    contentDescription = null,
                    tint = if (isConnected) AyraSuccess else AyraCyanHighlight,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = provider.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (maskedSavedKey.isNotBlank()) {
                        Text(
                            text = "সংরক্ষিত: $maskedSavedKey",
                            style = MaterialTheme.typography.labelSmall,
                            color = AyraCyanHighlight
                        )
                    } else {
                        Text(
                            text = provider.officialBaseUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Switch(
                    checked = isEnabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("${tagPrefix}_enabled_switch")
                )
            }

            // Status Pill + Quality/Reliability/Cooldown
            Surface(
                color = statusBadgeColor.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, statusBadgeColor.copy(alpha = 0.4f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${tagPrefix}_status_badge")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isConnected) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = AyraSuccess,
                            modifier = Modifier.size(16.dp)
                        )
                    } else if (isError) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = AyraError,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusBadgeColor,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Usage/Credits + Quality/Reliability + Cooldown Info
            val nowMs = System.currentTimeMillis()
            val cooldownSec = ((resolved.cooldownUntilMs - nowMs) / 1000L).coerceAtLeast(0L)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "কোটা / ক্রেডিট: ${resolved.usageOrCredits}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("${tagPrefix}_usage_text")
                )
                Text(
                    text = buildString {
                        append("Quality: ${resolved.qualityScore} • Reliability: ${resolved.reliabilityScore}%")
                        if (resolved.avgLatencyMs > 0L) {
                            append(" • ${resolved.avgLatencyMs}ms")
                        }
                        if (cooldownSec > 0L) {
                            append(" • কুলডাউন: ${cooldownSec}s")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (cooldownSec > 0L) AyraWarning else AyraMetallicPurple
                )
                if (!resolved.lastError.isNullOrBlank()) {
                    Text(
                        text = "শেষ ত্রুটি: ${resolved.lastError}",
                        style = MaterialTheme.typography.bodySmall,
                        color = AyraError,
                        modifier = Modifier.testTag("${tagPrefix}_last_error")
                    )
                }
            }

            // API Key Input Box (Show/Hide)
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { apiKeyInput = it },
                label = { Text(placeholderHint) },
                singleLine = true,
                visualTransformation = if (keyVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    IconButton(
                        onClick = { keyVisible = !keyVisible },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("${tagPrefix}_toggle_visibility")
                    ) {
                        Icon(
                            imageVector = if (keyVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (keyVisible) "API Key লুকান" else "API Key দেখুন"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${tagPrefix}_api_input")
            )

            // Official API Key Link directly beneath API Key box
            if (provider.apiKeyDocsUrl.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable(role = Role.Button) {
                            runCatching { uriHandler.openUri(provider.apiKeyDocsUrl) }
                        }
                        .padding(vertical = 4.dp)
                        .testTag("${tagPrefix}_get_key_link"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Key,
                        contentDescription = null,
                        tint = AyraCyanHighlight,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Get ${provider.label} API Key: ${provider.apiKeyDocsUrl}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            textDecoration = TextDecoration.Underline
                        ),
                        color = AyraCyanHighlight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "${provider.label} API Key পেজ খুলুন",
                        tint = AyraCyanHighlight,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            // Save Key + Connect/Test + Detect Models + Disconnect buttons
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        val trimmed = apiKeyInput.trim()
                        if (trimmed.isNotBlank()) {
                            onSaveKeyOnly(trimmed)
                            apiKeyInput = ""
                        }
                    },
                    enabled = !isChecking && apiKeyInput.trim().length >= 8,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${tagPrefix}_save_key_button")
                ) {
                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save Key")
                }

                val canTestOrConnect = !isChecking && (apiKeyInput.isNotBlank() || maskedSavedKey.isNotBlank())
                Button(
                    onClick = {
                        val trimmed = apiKeyInput.trim()
                        onConnectOrTest(trimmed)
                        if (trimmed.isNotBlank()) {
                            apiKeyInput = ""
                        }
                    },
                    enabled = canTestOrConnect,
                    colors = ButtonDefaults.buttonColors(containerColor = AyraSapphireBlue),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${tagPrefix}_test_button")
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        when {
                            isChecking -> "যাচাই হচ্ছে..."
                            apiKeyInput.isNotBlank() -> "Connect"
                            else -> "Test Connection"
                        }
                    )
                }

                OutlinedButton(
                    onClick = onDetectModels,
                    enabled = !isChecking && maskedSavedKey.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${tagPrefix}_detect_models_button")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Detect Models")
                }

                if (maskedSavedKey.isNotBlank() || isConnected) {
                    OutlinedButton(
                        onClick = {
                            apiKeyInput = ""
                            onDisconnect()
                        },
                        enabled = !isChecking,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("${tagPrefix}_disconnect_button")
                    ) {
                        Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Disconnect")
                    }
                }
            }

            // Compact Selected Model + Modal Dialog for OpenRouter (NO huge inline list)
            if (provider == AiProviderType.OPENROUTER) {
                Surface(
                    color = AyraGraphiteElevated,
                    border = BorderStroke(1.dp, AyraCyanHighlight.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Default Model Name",
                                style = MaterialTheme.typography.labelSmall,
                                color = AyraCyanHighlight
                            )
                            Text(
                                text = resolved.selectedModel.ifBlank { "সংযুক্ত নয় (প্রথমে Connect করুন)" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("provider_openrouter_default_model_text")
                            )
                        }
                        Button(
                            onClick = { showOpenRouterPicker = true },
                            colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("provider_openrouter_change_model_button")
                        ) {
                            Text("Change Model")
                        }
                    }
                }
                if (showOpenRouterPicker) {
                    OpenRouterModelPickerDialog(
                        title = "Primary OpenRouter মডেল নির্বাচন",
                        currentModelId = resolved.selectedModel,
                        modelInfos = aiDiagnostics.openRouterModelInfos,
                        fallbackModelIds = resolved.availableModels,
                        paidSwitchApproved = settings.openRouterPaidSwitchApproved,
                        hasPositiveBalance = aiDiagnostics.openRouterHasPositiveBalance,
                        onRefreshModels = onDetectModels,
                        onSelectModel = { modelId, _ ->
                            modelDraft = modelId
                            onSelectModel(modelId)
                        },
                        onDismiss = { showOpenRouterPicker = false }
                    )
                }
            } else {
                // Available Model Chips for non-OpenRouter providers
                if (resolved.availableModels.isNotEmpty()) {
                    Text(
                        text = "নির্বাচিত ও উপলব্ধ মডেল (${resolved.availableModels.size}টি):",
                        style = MaterialTheme.typography.labelMedium
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        resolved.availableModels.take(8).forEachIndexed { idx, modelId ->
                            val toolCapable = OpenAiCompatibleProviderClient.isModelToolCapable(provider, modelId)
                            val isFree = OpenAiCompatibleProviderClient.isFreeTierModel(provider, modelId)
                            val badgeSuffix = buildString {
                                if (isFree) append(" • :free")
                                append(if (toolCapable) " • Tools✓" else " • Chat")
                            }
                            FilterChip(
                                selected = resolved.selectedModel == modelId,
                                onClick = {
                                    modelDraft = modelId
                                    onSelectModel(modelId)
                                },
                                label = {
                                    Text(
                                        text = "$modelId$badgeSuffix",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("${tagPrefix}_model_chip_$idx")
                            )
                        }
                    }
                }

                // Custom / Direct Model ID Entry
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = modelDraft,
                        onValueChange = { modelDraft = it },
                        label = { Text("${provider.label} Model ID") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("${tagPrefix}_model_input")
                    )
                    Button(
                        onClick = { onSelectModel(modelDraft.trim()) },
                        enabled = modelDraft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("${tagPrefix}_set_model_button")
                    ) {
                        Text("সেট")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupOpenRouterApiCard(
    settings: AyraSettings,
    aiDiagnostics: AiProviderDiagnostics,
    maskedSavedKey: String,
    onToggleEnabled: (Boolean) -> Unit,
    onSaveKeyOnly: (String) -> Unit,
    onConnectOrTest: (String) -> Unit,
    onDetectModels: () -> Unit,
    onSelectModel: (modelId: String, approvePaidSwitch: Boolean) -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uriHandler = LocalUriHandler.current
    var apiKeyInput by remember { mutableStateOf("") }
    var keyVisible by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }

    val health = aiDiagnostics.openRouterBackupHealth
    val selectedModel = aiDiagnostics.openRouterBackupSelectedModel
        .ifBlank { settings.openRouterBackupKeyModelId }
    val availableModels = aiDiagnostics.openRouterBackupAvailableModels
        .ifEmpty { settings.openRouterBackupKeyAvailableModels }

    val isConnected = health is ProviderHealthStatus.Connected
    val isChecking = health is ProviderHealthStatus.Checking
    val isError = health is ProviderHealthStatus.Failed

    val statusColor = when {
        isConnected -> AyraSuccess
        isError -> AyraError
        isChecking -> AyraCyanHighlight
        health is ProviderHealthStatus.Ready -> AyraWarning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusText = when (health) {
        is ProviderHealthStatus.Connected -> health.detail
        is ProviderHealthStatus.Failed -> "ব্যর্থ: ${health.error}"
        ProviderHealthStatus.Checking -> "Backup OpenRouter যাচাই চলছে..."
        ProviderHealthStatus.Ready -> "API Key সংরক্ষিত — পরীক্ষা করুন"
        ProviderHealthStatus.Unconfigured -> "সংযুক্ত নয় (Primary AI ব্যর্থ হলে স্বয়ংক্রিয়ভাবে কাজ করবে)"
    }

    Surface(
        color = AyraGraphiteElevated.copy(alpha = 0.72f),
        border = BorderStroke(
            1.dp,
            when {
                isConnected -> AyraSuccess.copy(alpha = 0.45f)
                isError -> AyraError.copy(alpha = 0.45f)
                else -> AyraMetallicPurple.copy(alpha = 0.45f)
            }
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("backup_openrouter_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.SmartToy,
                    contentDescription = null,
                    tint = if (isConnected) AyraSuccess else AyraMetallicPurple,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "1B. Backup OpenRouter AI (AI 2)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (maskedSavedKey.isNotBlank()) "সংরক্ষিত: $maskedSavedKey" else "স্বতন্ত্র ২য় OpenRouter API Key",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (maskedSavedKey.isNotBlank()) AyraCyanHighlight else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.openRouterBackupKeyEnabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("backup_openrouter_enabled_switch")
                )
            }

            Surface(
                color = statusColor.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }

            Text(
                text = "কোটা / ক্রেডিট: ${aiDiagnostics.openRouterBackupUsageOrCredits}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { apiKeyInput = it },
                label = { Text("sk-or-... (Backup OpenRouter API Key)") },
                singleLine = true,
                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(
                        onClick = { keyVisible = !keyVisible },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("backup_openrouter_toggle_visibility")
                    ) {
                        Icon(
                            imageVector = if (keyVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (keyVisible) "API Key লুকান" else "API Key দেখুন"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("backup_openrouter_api_input")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(role = Role.Button) {
                        runCatching { uriHandler.openUri(AiProviderType.OPENROUTER.apiKeyDocsUrl) }
                    }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Filled.Key, contentDescription = null, tint = AyraCyanHighlight, modifier = Modifier.size(15.dp))
                Text(
                    text = "Get Backup OpenRouter API Key: ${AiProviderType.OPENROUTER.apiKeyDocsUrl}",
                    style = MaterialTheme.typography.labelMedium.copy(textDecoration = TextDecoration.Underline),
                    color = AyraCyanHighlight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = AyraCyanHighlight, modifier = Modifier.size(15.dp))
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        val trimmed = apiKeyInput.trim()
                        if (trimmed.isNotBlank()) {
                            onSaveKeyOnly(trimmed)
                            apiKeyInput = ""
                        }
                    },
                    enabled = !isChecking && apiKeyInput.trim().length >= 8,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("backup_openrouter_save_key_button")
                ) {
                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save Key")
                }

                val canTestOrConnect = !isChecking && (apiKeyInput.isNotBlank() || maskedSavedKey.isNotBlank())
                Button(
                    onClick = {
                        val trimmed = apiKeyInput.trim()
                        onConnectOrTest(trimmed)
                        if (trimmed.isNotBlank()) apiKeyInput = ""
                    },
                    enabled = canTestOrConnect,
                    colors = ButtonDefaults.buttonColors(containerColor = AyraMetallicPurple),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("backup_openrouter_test_button")
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        when {
                            isChecking -> "যাচাই হচ্ছে..."
                            apiKeyInput.isNotBlank() -> "Connect"
                            else -> "Test Connection"
                        }
                    )
                }

                if (maskedSavedKey.isNotBlank() || isConnected) {
                    OutlinedButton(
                        onClick = {
                            apiKeyInput = ""
                            onDisconnect()
                        },
                        enabled = !isChecking,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("backup_openrouter_disconnect_button")
                    ) {
                        Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Disconnect")
                    }
                }
            }

            Surface(
                color = AyraGraphiteElevated,
                border = BorderStroke(1.dp, AyraMetallicPurple.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Default Model Name",
                            style = MaterialTheme.typography.labelSmall,
                            color = AyraMetallicPurple
                        )
                        Text(
                            text = selectedModel.ifBlank { "সংযুক্ত নয়" },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("backup_openrouter_default_model_text")
                        )
                    }
                    Button(
                        onClick = { showModelPicker = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("backup_openrouter_change_model_button")
                    ) {
                        Text("Change Model")
                    }
                }
            }

            if (showModelPicker) {
                OpenRouterModelPickerDialog(
                    title = "Backup OpenRouter মডেল নির্বাচন",
                    currentModelId = selectedModel,
                    modelInfos = aiDiagnostics.openRouterBackupModelInfos,
                    fallbackModelIds = availableModels,
                    paidSwitchApproved = settings.openRouterBackupKeyPaidSwitchApproved,
                    hasPositiveBalance = aiDiagnostics.openRouterBackupHasPositiveBalance,
                    onRefreshModels = onDetectModels,
                    onSelectModel = onSelectModel,
                    onDismiss = { showModelPicker = false }
                )
            }
        }
    }
}

private fun resolveProviderUiState(
    provider: AiProviderType,
    settings: AyraSettings,
    diag: AiProviderDiagnostics
): ProviderUiDiagnostics {
    val base = diag.providerStatuses[provider]
    return when (provider) {
        AiProviderType.GEMINI -> {
            val models = diag.detectedGeminiModels.map { it.id }
                .ifEmpty { settings.geminiAvailableModels }
            ProviderUiDiagnostics(
                provider = provider,
                health = diag.geminiHealth,
                selectedModel = diag.geminiDetectedModel.ifBlank { settings.geminiModelId },
                availableModels = models,
                lastTestedAt = diag.geminiLastTestedAt ?: base?.lastTestedAt,
                lastError = diag.geminiLastError ?: base?.lastError,
                usageOrCredits = base?.usageOrCredits ?: OpenAiCompatibleProviderClient.NO_QUOTA_INFO_BN,
                cooldownUntilMs = base?.cooldownUntilMs ?: 0L,
                qualityScore = base?.qualityScore ?: 92,
                reliabilityScore = base?.reliabilityScore ?: 90,
                avgLatencyMs = base?.avgLatencyMs ?: 0L
            )
        }
        AiProviderType.GROQ -> {
            val models = diag.detectedGroqModels.ifEmpty { settings.groqAvailableModels }
            ProviderUiDiagnostics(
                provider = provider,
                health = diag.groqHealth,
                selectedModel = diag.groqDetectedModel.ifBlank { settings.groqModelId },
                availableModels = models,
                lastTestedAt = diag.groqLastTestedAt ?: base?.lastTestedAt,
                lastError = diag.groqLastError ?: base?.lastError,
                usageOrCredits = base?.usageOrCredits ?: OpenAiCompatibleProviderClient.NO_QUOTA_INFO_BN,
                cooldownUntilMs = base?.cooldownUntilMs ?: 0L,
                qualityScore = base?.qualityScore ?: 84,
                reliabilityScore = base?.reliabilityScore ?: 95,
                avgLatencyMs = base?.avgLatencyMs ?: 0L
            )
        }
        else -> {
            val fallbackModels = settings.availableModelsFor(provider)
            val fallbackModelId = settings.effectiveModelIdFor(provider)
            base?.copy(
                selectedModel = base.selectedModel.ifBlank { fallbackModelId },
                availableModels = base.availableModels.ifEmpty { fallbackModels }
            ) ?: ProviderUiDiagnostics(
                provider = provider,
                selectedModel = fallbackModelId,
                availableModels = fallbackModels
            )
        }
    }
}
