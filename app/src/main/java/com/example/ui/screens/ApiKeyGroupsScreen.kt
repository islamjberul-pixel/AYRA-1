package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.ai.AiDepartmentOrchestrator
import com.example.ai.AiProviderDiagnostics
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.OpenRouterModelInfo
import com.example.ai.ProviderHealthStatus
import com.example.data.repository.AiProviderType
import com.example.data.repository.AiRoutingMode
import com.example.data.repository.ApiGroupConfig
import com.example.data.repository.ApiGroupProviderSlot
import com.example.data.repository.AyraSettings
import com.example.security.ApiKeyStore
import com.example.security.SharedAiProvider
import com.example.ui.components.AyraGlassCard
import com.example.ui.components.AyraMidnightBackdrop
import com.example.ui.components.OpenRouterModelPickerDialog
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
fun ApiKeyGroupsScreen(
    settings: AyraSettings,
    aiDiagnostics: AiProviderDiagnostics,
    groupMaskedKeys: Map<Int, Map<SharedAiProvider, String>>,
    onClose: () -> Unit,
    onAddApiGroup: () -> Unit,
    onActivateApiGroup: (Int) -> Unit,
    onToggleGroupProviderEnabled: (Int, SharedAiProvider, Boolean) -> Unit,
    onSaveGroupProviderKeyOnly: (Int, SharedAiProvider, String) -> Unit,
    onConnectGroupProviderApi: (Int, SharedAiProvider, String) -> Unit,
    onTestGroupProviderConnection: (Int, SharedAiProvider) -> Unit,
    onRefreshGroupProviderModels: (Int, SharedAiProvider) -> Unit,
    onSelectGroupProviderModel: (Int, SharedAiProvider, String, Boolean) -> Unit,
    onUpdateGroupOpenRouterPaidSwitchApproved: (Int, Boolean) -> Unit,
    onDisconnectGroupProviderApi: (Int, SharedAiProvider) -> Unit,
    onUpdateAiRoutingMode: (AiRoutingMode) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onClose() }

    val uriHandler = LocalUriHandler.current
    val visibleCount = settings.visibleApiGroupCount.coerceIn(1, ApiKeyStore.MAX_API_GROUPS)
    var selectedGroupId by remember(visibleCount) {
        mutableIntStateOf(settings.activeApiGroupId.coerceIn(1, visibleCount))
    }
    val selectedGroupConfig = settings.groupConfigFor(selectedGroupId)
    val selectedMasks = groupMaskedKeys[selectedGroupId].orEmpty()

    AyraMidnightBackdrop(
        lowEndModeOption = settings.lowEndModeOption,
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("api_key_groups_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "পেছনে যান",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "API KEY SETTINGS",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "সক্রিয়: ${ApiGroupConfig.defaultTitleFor(settings.activeApiGroupId)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = AyraCyanHighlight
                            )
                        }
                    }
                }

                // Security & Architecture Disclosure
                item {
                    AyraGlassCard(
                        cornerRadius = 18.dp,
                        borderColor = AyraCyanHighlight.copy(alpha = 0.45f),
                        modifier = Modifier.testTag("api_key_security_disclosure_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Security, contentDescription = null, tint = AyraCyanHighlight, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "নিরাপদ স্থানীয় API Key ও ডিপার্টমেন্ট架构",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = AyraCyanHighlight
                                )
                            }
                            Text(
                                text = "১. প্রতিটি API KEY বিভাগ (১–৬) সম্পূর্ণ আলাদা। এক বিভাগের Key কখনো অন্য বিভাগে কপি বা মিশ্রিত হয় না।\n" +
                                    "২. সক্রিয় বিভাগের ৩টি শেয়ার্ড প্রোভাইডার (OpenRouter, Gemini, Groq) থেকে Main, Vision, Action, Research, Creator ও System বিভাগগুলো স্বয়ংক্রিয়ভাবে পরিচালিত হয় — ১, ২ বা ৩টি যেকোনো Key সংযুক্ত করলেই কাজ করে।\n" +
                                    "৩. সব Key কেবল এই ডিভাইসে Android Keystore AES-256-GCM এনক্রিপশনে থাকে; কখনোই Firebase বা বাইরে আপলোড হয় না। সরাসরি ক্লায়েন্ট APK থেকে প্রোভাইডার সার্ভারে কল যায়।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Group Cards (1..6)
                item {
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraMetallicPurple.copy(alpha = 0.55f),
                        modifier = Modifier.testTag("api_key_groups_list_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "API KEY বিভাগসমূহ (${visibleCount}/${ApiKeyStore.MAX_API_GROUPS})",
                                style = MaterialTheme.typography.titleMedium
                            )

                            for (gId in 1..visibleCount) {
                                val cfg = settings.groupConfigFor(gId)
                                val masks = groupMaskedKeys[gId].orEmpty()
                                val keyCount = SharedAiProvider.entries.count { !masks[it].isNullOrBlank() }
                                val readyCount = cfg.readyProviderCount()
                                val isActive = settings.activeApiGroupId == gId
                                val isSelected = selectedGroupId == gId

                                Surface(
                                    color = if (isSelected) AyraSapphireBlue.copy(alpha = 0.16f) else AyraGraphiteElevated.copy(alpha = 0.72f),
                                    border = BorderStroke(
                                        width = if (isActive || isSelected) 1.5.dp else 1.dp,
                                        color = when {
                                            isActive -> AyraSuccess
                                            isSelected -> AyraCyanHighlight
                                            else -> AyraGlassBorder
                                        }
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedGroupId = gId }
                                        .testTag("api_group_card_$gId")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = cfg.title,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                if (isActive) {
                                                    Surface(
                                                        color = AyraSuccess.copy(alpha = 0.2f),
                                                        shape = RoundedCornerShape(8.dp)
                                                    ) {
                                                        Text(
                                                            text = "সক্রিয়",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = AyraSuccess,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                text = if (keyCount == 0 && readyCount == 0) {
                                                    "খালি বিভাগ — কোনো API Key যুক্ত নেই"
                                                } else {
                                                    "$keyCount/3 Key সংরক্ষিত • $readyCount/3 প্রোভাইডার প্রস্তুত"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (readyCount > 0) AyraCyanHighlight else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        if (!isActive) {
                                            OutlinedButton(
                                                onClick = {
                                                    selectedGroupId = gId
                                                    onActivateApiGroup(gId)
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("activate_api_group_button_$gId")
                                            ) {
                                                Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("সক্রিয় করুন")
                                            }
                                        } else {
                                            Icon(
                                                imageVector = Icons.Filled.CheckCircle,
                                                contentDescription = "সক্রিয় বিভাগ",
                                                tint = AyraSuccess
                                            )
                                        }
                                    }
                                }
                            }

                            if (visibleCount < ApiKeyStore.MAX_API_GROUPS) {
                                OutlinedButton(
                                    onClick = {
                                        val nextId = (visibleCount + 1).coerceAtMost(ApiKeyStore.MAX_API_GROUPS)
                                        onAddApiGroup()
                                        selectedGroupId = nextId
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("add_api_key_group_button")
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("API KEY বিভাগ যোগ করুন (${visibleCount + 1}/${ApiKeyStore.MAX_API_GROUPS})")
                                }
                            }
                        }
                    }
                }

                // Selected Group Editor (ONLY OpenRouter, Gemini, Groq)
                item {
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraGlassBorder,
                        modifier = Modifier.testTag("api_group_editor_card_$selectedGroupId")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${selectedGroupConfig.title} — প্রোভাইডার সেটআপ",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = if (selectedGroupId == settings.activeApiGroupId) "Active" else "Standby",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selectedGroupId == settings.activeApiGroupId) AyraSuccess else AyraWarning
                                )
                            }

                            SharedAiProvider.entries.forEachIndexed { idx, provider ->
                                if (idx > 0) HorizontalDivider(color = AyraGlassBorder)
                                val slot = selectedGroupConfig.slotFor(provider)
                                val masked = selectedMasks[provider].orEmpty()
                                val liveDiag = if (selectedGroupId == settings.activeApiGroupId) {
                                    aiDiagnostics.providerStatuses[provider.toAiProviderType()]
                                } else null

                                GroupProviderSlotCard(
                                    groupId = selectedGroupId,
                                    provider = provider,
                                    slot = slot,
                                    maskedSavedKey = masked,
                                    liveHealth = liveDiag?.health,
                                    liveError = liveDiag?.lastError,
                                    openRouterModelInfos = if (provider == SharedAiProvider.OPENROUTER && selectedGroupId == settings.activeApiGroupId) {
                                        aiDiagnostics.openRouterModelInfos
                                    } else emptyList(),
                                    openRouterHasPositiveBalance = if (provider == SharedAiProvider.OPENROUTER && selectedGroupId == settings.activeApiGroupId) {
                                        aiDiagnostics.openRouterHasPositiveBalance
                                    } else false,
                                    onOpenDocs = { url -> runCatching { uriHandler.openUri(url) } },
                                    onToggleEnabled = { enabled -> onToggleGroupProviderEnabled(selectedGroupId, provider, enabled) },
                                    onSaveKeyOnly = { key -> onSaveGroupProviderKeyOnly(selectedGroupId, provider, key) },
                                    onConnectOrTest = { key ->
                                        if (key.isNotBlank()) {
                                            onConnectGroupProviderApi(selectedGroupId, provider, key)
                                        } else {
                                            onTestGroupProviderConnection(selectedGroupId, provider)
                                        }
                                    },
                                    onRefreshModels = { onRefreshGroupProviderModels(selectedGroupId, provider) },
                                    onSelectModel = { modelId, paidApproved ->
                                        onSelectGroupProviderModel(selectedGroupId, provider, modelId, paidApproved)
                                    },
                                    onUpdatePaidApproved = { approved ->
                                        onUpdateGroupOpenRouterPaidSwitchApproved(selectedGroupId, approved)
                                    },
                                    onDisconnect = { onDisconnectGroupProviderApi(selectedGroupId, provider) }
                                )
                            }
                        }
                    }
                }

                // AI Routing Mode Control
                item {
                    AyraGlassCard(cornerRadius = 20.dp, borderColor = AyraGlassBorder) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "স্মার্ট AI ডিপার্টমেন্ট রাউটিং",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "বর্তমান সক্রিয় বিভাগ (${selectedGroupConfig.title}): ${aiDiagnostics.activeDepartment.titleEn} (${aiDiagnostics.activeDepartment.titleBn})",
                                style = MaterialTheme.typography.bodySmall,
                                color = AyraCyanHighlight
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AiRoutingMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = settings.aiRoutingMode == mode,
                                        onClick = { onUpdateAiRoutingMode(mode) },
                                        label = { Text(mode.label) },
                                        modifier = Modifier.testTag("routing_mode_${mode.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupProviderSlotCard(
    groupId: Int,
    provider: SharedAiProvider,
    slot: ApiGroupProviderSlot,
    maskedSavedKey: String,
    liveHealth: ProviderHealthStatus?,
    liveError: String?,
    openRouterModelInfos: List<OpenRouterModelInfo>,
    openRouterHasPositiveBalance: Boolean,
    onOpenDocs: (String) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onSaveKeyOnly: (String) -> Unit,
    onConnectOrTest: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectModel: (String, Boolean) -> Unit,
    onUpdatePaidApproved: (Boolean) -> Unit,
    onDisconnect: () -> Unit
) {
    val prefix = "group_${groupId}_${provider.name.lowercase()}"
    var keyDraft by remember(groupId, provider) { mutableStateOf("") }
    var keyVisible by remember(groupId, provider) { mutableStateOf(false) }
    var showOpenRouterPicker by remember { mutableStateOf(false) }
    var showStandardModelDialog by remember { mutableStateOf(false) }

    val isChecking = liveHealth is ProviderHealthStatus.Checking
    val hasKey = maskedSavedKey.isNotBlank()
    val statusText = when {
        !liveError.isNullOrBlank() -> liveError
        isChecking -> "সংযোগ ও মডেল যাচাই চলছে..."
        slot.isReady -> "সংযুক্ত • ${slot.selectedModelId}"
        hasKey && slot.selectedModelId.isBlank() -> "Key সংরক্ষিত — মডেল সনাক্ত করতে 'Save & Detect' চাপুন"
        hasKey -> "প্রস্তুত • ${slot.selectedModelId}"
        else -> "এই স্লটে এখনো কোনো API Key যুক্ত করা হয়নি।"
    }
    val statusColor = when {
        !liveError.isNullOrBlank() -> AyraError
        isChecking -> AyraCyanHighlight
        slot.isReady -> AyraSuccess
        hasKey -> AyraWarning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = provider.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (maskedSavedKey.isNotBlank()) {
                    Text(
                        text = "সংরক্ষিত: $maskedSavedKey",
                        style = MaterialTheme.typography.labelSmall,
                        color = AyraCyanHighlight
                    )
                }
            }
            Switch(
                checked = slot.enabled,
                onCheckedChange = onToggleEnabled,
                enabled = hasKey || slot.enabled,
                modifier = Modifier.testTag("${prefix}_enabled_switch")
            )
        }

        Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = statusColor
        )

        OutlinedTextField(
            value = keyDraft,
            onValueChange = { keyDraft = it },
            label = { Text("${provider.label} API Key") },
            singleLine = true,
            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(
                    onClick = { keyVisible = !keyVisible },
                    modifier = Modifier.testTag("${prefix}_visibility_toggle")
                ) {
                    Icon(
                        imageVector = if (keyVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (keyVisible) "API Key লুকান" else "API Key দেখুন"
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${prefix}_input")
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clickable(role = Role.Button) { onOpenDocs(provider.docsUrl) }
                .padding(vertical = 2.dp)
                .testTag("${prefix}_get_key_link"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Filled.Key, contentDescription = null, tint = AyraCyanHighlight, modifier = Modifier.size(15.dp))
            Text(
                text = "Get API Key: ${provider.docsUrl}",
                style = MaterialTheme.typography.labelMedium.copy(textDecoration = TextDecoration.Underline),
                color = AyraCyanHighlight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = "${provider.label} API Key লিংক",
                tint = AyraCyanHighlight,
                modifier = Modifier.size(15.dp)
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = {
                    val trimmed = keyDraft.trim()
                    if (trimmed.isNotBlank()) {
                        onSaveKeyOnly(trimmed)
                        keyDraft = ""
                    }
                },
                enabled = !isChecking && keyDraft.isNotBlank(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("${prefix}_save_key_button")
            ) {
                Text("Save Key")
            }

            Button(
                onClick = {
                    val trimmed = keyDraft.trim()
                    onConnectOrTest(trimmed)
                    if (trimmed.isNotBlank()) keyDraft = ""
                },
                enabled = !isChecking && (keyDraft.isNotBlank() || hasKey),
                colors = ButtonDefaults.buttonColors(containerColor = AyraSapphireBlue),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("${prefix}_connect_button")
            ) {
                Text(if (keyDraft.isNotBlank()) "Save & Detect" else "Test")
            }

            OutlinedButton(
                onClick = onRefreshModels,
                enabled = !isChecking && hasKey,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("${prefix}_refresh_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Models")
            }

            if (hasKey || slot.connectedMeta) {
                OutlinedButton(
                    onClick = {
                        keyDraft = ""
                        onDisconnect()
                    },
                    enabled = !isChecking,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${prefix}_disconnect_button")
                ) {
                    Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Disconnect")
                }
            }
        }

        if (slot.availableModels.isNotEmpty() || slot.selectedModelId.isNotBlank()) {
            val visionSupported = AiDepartmentOrchestrator.supportsVision(provider.toAiProviderType(), slot.selectedModelId)
            OutlinedButton(
                onClick = {
                    if (provider == SharedAiProvider.OPENROUTER) {
                        showOpenRouterPicker = true
                    } else {
                        showStandardModelDialog = true
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("${prefix}_model_picker_button")
            ) {
                Text(
                    text = "মডেল: ${slot.selectedModelId.ifBlank { "নির্বাচন করুন" }} (${slot.availableModels.size}টি • ${if (visionSupported) "Vision" else "Text"})",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (provider == SharedAiProvider.OPENROUTER && hasKey) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Free ব্যর্থ হলে Paid মডেলে সুইচ অনুমোদন",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = slot.paidSwitchApproved,
                    onCheckedChange = onUpdatePaidApproved,
                    modifier = Modifier.testTag("${prefix}_paid_switch")
                )
            }
        }
    }

    if (showOpenRouterPicker) {
        val infos = openRouterModelInfos.ifEmpty {
            val freeSet = slot.freeModels.toSet()
            slot.availableModels.map { id ->
                OpenRouterModelInfo(
                    id = id,
                    name = id,
                    isFree = id in freeSet || OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, id),
                    supportsToolCalling = OpenAiCompatibleProviderClient.isModelToolCapable(AiProviderType.OPENROUTER, id)
                )
            }
        }
        OpenRouterModelPickerDialog(
            title = "${provider.label} মডেল নির্বাচন (বিভাগ $groupId)",
            currentModelId = slot.selectedModelId,
            modelInfos = infos,
            fallbackModelIds = infos.map { it.id },
            paidSwitchApproved = slot.paidSwitchApproved,
            hasPositiveBalance = openRouterHasPositiveBalance,
            onRefreshModels = onRefreshModels,
            onSelectModel = { chosenId, approvedPaid ->
                onSelectModel(chosenId, approvedPaid)
                showOpenRouterPicker = false
            },
            onDismiss = { showOpenRouterPicker = false }
        )
    }

    if (showStandardModelDialog) {
        AlertDialog(
            onDismissRequest = { showStandardModelDialog = false },
            title = { Text("${provider.label} মডেল তালিকা (বিভাগ $groupId)") },
            text = {
                LazyColumn(
                    modifier = Modifier.height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(slot.availableModels) { modelId ->
                        val selected = modelId == slot.selectedModelId
                        Surface(
                            color = if (selected) AyraSapphireBlue.copy(alpha = 0.25f) else AyraGraphiteElevated,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectModel(modelId, false)
                                    showStandardModelDialog = false
                                }
                        ) {
                            Text(
                                text = modelId,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (selected) AyraCyanHighlight else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showStandardModelDialog = false }) {
                    Text("বন্ধ করুন")
                }
            }
        )
    }
}

private fun SharedAiProvider.toAiProviderType(): AiProviderType = when (this) {
    SharedAiProvider.OPENROUTER -> AiProviderType.OPENROUTER
    SharedAiProvider.GEMINI -> AiProviderType.GEMINI
    SharedAiProvider.GROQ -> AiProviderType.GROQ
}
