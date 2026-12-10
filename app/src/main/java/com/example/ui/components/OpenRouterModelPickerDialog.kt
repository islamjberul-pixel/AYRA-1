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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ai.OpenAiCompatibleProviderClient
import com.example.ai.OpenRouterModelInfo
import com.example.data.repository.AiProviderType
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGraphiteElevated
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraDeepBlack
import com.example.ui.theme.AyraWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OpenRouterModelPickerDialog(
    title: String,
    currentModelId: String,
    modelInfos: List<OpenRouterModelInfo>,
    fallbackModelIds: List<String>,
    paidSwitchApproved: Boolean,
    hasPositiveBalance: Boolean,
    onRefreshModels: () -> Unit,
    onSelectModel: (modelId: String, approvePaidSwitch: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var freeOnlyFilter by remember { mutableStateOf(false) }
    var toolsOnlyFilter by remember { mutableStateOf(false) }
    var manualDraft by remember(currentModelId) { mutableStateOf(currentModelId) }
    var pendingPaidCandidate by remember { mutableStateOf<OpenRouterModelInfo?>(null) }

    val mergedModels = remember(modelInfos, fallbackModelIds) {
        if (modelInfos.isNotEmpty()) {
            modelInfos
        } else {
            fallbackModelIds.map { id ->
                OpenRouterModelInfo(
                    id = id,
                    name = id,
                    isFree = OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, id),
                    contextLength = 0L,
                    supportsToolCalling = OpenAiCompatibleProviderClient.isModelToolCapable(AiProviderType.OPENROUTER, id),
                    supportsStreaming = true,
                    supportsBengaliDetected = false
                )
            }
        }
    }

    val filteredModels = remember(mergedModels, searchQuery, freeOnlyFilter, toolsOnlyFilter) {
        val q = searchQuery.trim().lowercase()
        mergedModels.filter { info ->
            val matchesSearch = q.isBlank() ||
                info.id.lowercase().contains(q) ||
                info.name.lowercase().contains(q)
            val matchesFree = !freeOnlyFilter || info.isFree
            val matchesTools = !toolsOnlyFilter || info.supportsToolCalling
            matchesSearch && matchesFree && matchesTools
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = AyraDeepBlack,
            border = BorderStroke(1.dp, AyraCyanHighlight.copy(alpha = 0.5f)),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 640.dp)
                .testTag("openrouter_model_picker_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AyraCyanHighlight,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onRefreshModels,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("model_picker_refresh_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "মডেল রিফ্রেশ করুন", tint = AyraCyanHighlight)
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("model_picker_close_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "বন্ধ করুন")
                    }
                }

                Text(
                    text = "বর্তমান মডেল: ${currentModelId.ifBlank { "অনির্বাচিত" }}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("মডেল খুঁজুন (যেমন: qwen, llama, gemini, :free)") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("model_picker_search_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = !freeOnlyFilter,
                        onClick = { freeOnlyFilter = false },
                        label = { Text("সব (${mergedModels.size})") },
                        modifier = Modifier.testTag("model_picker_filter_all")
                    )
                    FilterChip(
                        selected = freeOnlyFilter,
                        onClick = { freeOnlyFilter = !freeOnlyFilter },
                        label = { Text("Free (:free)") },
                        modifier = Modifier.testTag("model_picker_filter_free")
                    )
                    FilterChip(
                        selected = toolsOnlyFilter,
                        onClick = { toolsOnlyFilter = !toolsOnlyFilter },
                        label = { Text("Tool Calling") },
                        modifier = Modifier.testTag("model_picker_filter_tools")
                    )
                }

                HorizontalDivider(color = AyraGlassBorder)

                if (filteredModels.isEmpty()) {
                    Text(
                        text = if (mergedModels.isEmpty()) {
                            "কোনো মডেল পাওয়া যায়নি। API Key সংযুক্ত করে Refresh চাপুন অথবা নিচে সরাসরি Model ID লিখুন।"
                        } else {
                            "সার্চ ফিল্টারে কোনো মডেল মেলেনি।"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 160.dp, max = 330.dp)
                            .testTag("model_picker_list")
                    ) {
                        itemsIndexed(filteredModels, key = { _, m -> m.id }) { idx, info ->
                            val isSelected = info.id.equals(currentModelId, ignoreCase = true)
                            val ctxLabel = info.contextLength.takeIf { it >= 1000L }?.let { "${it / 1000L}K ctx" }
                            Surface(
                                color = if (isSelected) AyraSapphireBlue.copy(alpha = 0.22f) else AyraGraphiteElevated,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) AyraCyanHighlight else AyraGlassBorder
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val isSwitchingToPaid = !info.isFree &&
                                            (!paidSwitchApproved || OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, currentModelId))
                                        if (isSwitchingToPaid && !paidSwitchApproved) {
                                            pendingPaidCandidate = info
                                        } else {
                                            onSelectModel(info.id, paidSwitchApproved)
                                            onDismiss()
                                        }
                                    }
                                    .testTag("model_picker_item_$idx")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = info.name.ifBlank { info.id },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = info.id,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            ModelMetadataBadge(
                                                text = if (info.isFree) "FREE" else "PAID",
                                                color = if (info.isFree) AyraSuccess else AyraWarning
                                            )
                                            if (ctxLabel != null) {
                                                ModelMetadataBadge(text = ctxLabel, color = AyraCyanHighlight)
                                            }
                                            if (info.supportsBengaliDetected) {
                                                ModelMetadataBadge(text = "বাংলা সমর্থিত", color = AyraMetallicPurple)
                                            }
                                            ModelMetadataBadge(
                                                text = if (info.supportsToolCalling) "Tools✓" else "Chat Only",
                                                color = if (info.supportsToolCalling) AyraSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = "নির্বাচিত",
                                            tint = AyraCyanHighlight,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Direct manual ID entry fallback inside modal dialog
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = manualDraft,
                        onValueChange = { manualDraft = it },
                        label = { Text("কাস্টম Model ID") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("model_picker_manual_input")
                    )
                    Button(
                        onClick = {
                            val clean = manualDraft.trim()
                            if (clean.isNotBlank()) {
                                val isFreeManual = OpenAiCompatibleProviderClient.isFreeTierModel(AiProviderType.OPENROUTER, clean)
                                if (!isFreeManual && !paidSwitchApproved) {
                                    pendingPaidCandidate = OpenRouterModelInfo(id = clean, name = clean, isFree = false)
                                } else {
                                    onSelectModel(clean, paidSwitchApproved)
                                    onDismiss()
                                }
                            }
                        },
                        enabled = manualDraft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = AyraSapphireBlue),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("model_picker_manual_apply_button")
                    ) {
                        Text("সেট")
                    }
                }
            }
        }
    }

    val paidCandidate = pendingPaidCandidate
    if (paidCandidate != null) {
        AlertDialog(
            onDismissRequest = { pendingPaidCandidate = null },
            title = { Text("Paid মডেলে সুইচ নিশ্চিত করুন") },
            text = {
                val balText = if (hasPositiveBalance) {
                    "অ্যাকাউন্টে ক্রেডিট ব্যালেন্স রয়েছে।"
                } else {
                    "সতর্কতা: অ্যাকাউন্টে পজিটিভ ক্রেডিট ব্যালেন্স পাওয়া যায়নি বা ০ — Paid মডেলে কল ব্যর্থ হতে পারে।"
                }
                Text(
                    "\"${paidCandidate.id}\" একটি Paid মডেল। আপনি কি ফ্রি টিয়ার থেকে Paid মডেলে পরিবর্তন নিশ্চিত করতে চান?\n\n$balText"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingPaidCandidate = null
                        onSelectModel(paidCandidate.id, true)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AyraWarning),
                    modifier = Modifier.testTag("confirm_paid_model_switch_button")
                ) {
                    Text("হ্যাঁ, Paid মডেল ব্যবহার করবো")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { pendingPaidCandidate = null },
                    modifier = Modifier.testTag("cancel_paid_model_switch_button")
                ) {
                    Text("বাতিল")
                }
            }
        )
    }
}

@Composable
private fun ModelMetadataBadge(
    text: String,
    color: androidx.compose.ui.graphics.Color
) {
    Surface(
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
