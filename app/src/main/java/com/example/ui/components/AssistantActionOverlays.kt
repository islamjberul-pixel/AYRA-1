package com.example.ui.components

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.action.ActionOutcome
import com.example.action.ContactMatch
import com.example.action.PendingSensitiveAction
import com.example.session.MissingPermissionPrompt
import com.example.session.SPECIAL_PERMISSION_ACCESSIBILITY
import com.example.session.SPECIAL_PERMISSION_MEDIA_PROJECTION
import com.example.session.SPECIAL_PERMISSION_OVERLAY
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraGraphiteBright
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantActionOverlays(
    pendingDisambiguation: ActionOutcome.NeedsDisambiguation?,
    pendingConfirmation: PendingSensitiveAction?,
    missingPermissionPrompt: MissingPermissionPrompt?,
    browserSearchUrl: String?,
    onSelectDisambiguatedContact: (ContactMatch) -> Unit,
    onDismissDisambiguation: () -> Unit,
    onConfirmAction: () -> Unit,
    onCancelAction: () -> Unit,
    onDismissPermissionPrompt: () -> Unit,
    onOpenBrowserUrl: (String) -> Unit,
    onDismissBrowserOffer: () -> Unit,
    onMicPermissionGranted: (() -> Unit)? = null,
    onRequestAccessibilityPermission: (() -> Unit)? = null,
    onRequestScreenCapturePermission: (() -> Unit)? = null,
    onRequestOverlayPermission: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onDismissPermissionPrompt()
        if (granted) onMicPermissionGranted?.invoke()
    }

    val multiLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        onDismissPermissionPrompt()
    }

    val singleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onDismissPermissionPrompt()
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // Contact Disambiguation
        AnimatedVisibility(visible = pendingDisambiguation != null) {
            pendingDisambiguation?.let { disambig ->
                AyraGlassCard(
                    cornerRadius = 18.dp,
                    borderColor = AyraCyanHighlight,
                    containerColor = AyraGraphiteBright,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .testTag("contact_disambiguation_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "\"${disambig.query}\"-এর কন্টাক্ট বাছাই করুন",
                            style = MaterialTheme.typography.titleMedium,
                            color = AyraCyanHighlight
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            disambig.matches.forEachIndexed { idx, contact ->
                                OutlinedButton(
                                    onClick = { onSelectDisambiguatedContact(contact) },
                                    modifier = Modifier.testTag("disambiguate_contact_$idx")
                                ) {
                                    Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("${contact.displayName} (${contact.phoneNumber})")
                                }
                            }
                        }
                        TextButton(
                            onClick = onDismissDisambiguation,
                            modifier = Modifier.testTag("cancel_disambiguation_button")
                        ) {
                            Text("বাতিল")
                        }
                    }
                }
            }
        }

        // Sensitive Action Confirmation
        AnimatedVisibility(visible = pendingConfirmation != null) {
            pendingConfirmation?.let { pending ->
                AyraGlassCard(
                    cornerRadius = 18.dp,
                    borderColor = AyraMetallicPurple,
                    containerColor = AyraGraphiteBright,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .testTag("action_confirmation_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = pending.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = AyraMetallicPurple
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = pending.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onConfirmAction,
                                colors = ButtonDefaults.buttonColors(containerColor = AyraMetallicPurple),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("confirm_action_button")
                            ) {
                                Text("নিশ্চিত করুন")
                            }
                            OutlinedButton(
                                onClick = onCancelAction,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("cancel_action_button")
                            ) {
                                Text("বাতিল")
                            }
                        }
                    }
                }
            }
        }

        // Missing Permission Prompt
        AnimatedVisibility(visible = missingPermissionPrompt != null) {
            missingPermissionPrompt?.let { prompt ->
                AyraGlassCard(
                    cornerRadius = 18.dp,
                    borderColor = AyraWarning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .testTag("missing_permission_card")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "অনুমতি প্রয়োজন",
                                style = MaterialTheme.typography.labelLarge,
                                color = AyraWarning
                            )
                            Text(
                                text = prompt.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                when (prompt.permission) {
                                    SPECIAL_PERMISSION_ACCESSIBILITY -> {
                                        onDismissPermissionPrompt()
                                        onRequestAccessibilityPermission?.invoke()
                                    }
                                    SPECIAL_PERMISSION_MEDIA_PROJECTION -> {
                                        onDismissPermissionPrompt()
                                        onRequestScreenCapturePermission?.invoke()
                                    }
                                    SPECIAL_PERMISSION_OVERLAY -> {
                                        onDismissPermissionPrompt()
                                        onRequestOverlayPermission?.invoke()
                                    }
                                    Manifest.permission.RECORD_AUDIO ->
                                        micLauncher.launch(prompt.permission)
                                    Manifest.permission.ACCESS_FINE_LOCATION ->
                                        multiLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION
                                            )
                                        )
                                    else ->
                                        singleLauncher.launch(prompt.permission)
                                }
                            },
                            modifier = Modifier.testTag("grant_inline_permission_button")
                        ) {
                            Text("অনুমতি দিন")
                        }
                        IconButton(onClick = onDismissPermissionPrompt) {
                            Icon(Icons.Filled.Close, contentDescription = "বন্ধ করুন")
                        }
                    }
                }
            }
        }

        // Browser Fallback Card
        AnimatedVisibility(visible = browserSearchUrl != null) {
            browserSearchUrl?.let { url ->
                AyraGlassCard(
                    cornerRadius = 16.dp,
                    borderColor = AyraSapphireBlue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ব্রাউজারে সার্চ খুলতে চান?",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { onOpenBrowserUrl(url) }) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("ব্রাউজারে খুলুন")
                        }
                        IconButton(onClick = onDismissBrowserOffer) {
                            Icon(Icons.Filled.Close, contentDescription = "বন্ধ করুন")
                        }
                    }
                }
            }
        }
    }
}
