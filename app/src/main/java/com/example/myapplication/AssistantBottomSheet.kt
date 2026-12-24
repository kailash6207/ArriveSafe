package com.example.myapplication

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantBottomSheet(
    viewModel: ArriveSafeViewModel,
    onVoiceClick: () -> Unit,
    onStartGeminiLiveClick: () -> Unit,
    onPickContactClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var inputText by remember { mutableStateOf("") }
    var showLiveAccount by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var testSmsRecipients by remember { mutableStateOf<List<String>?>(null) }
    var selectedTestRecipient by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(viewModel.assistantMessages.lastOrNull()?.id) {
        if (viewModel.assistantMessages.isNotEmpty()) {
            listState.animateScrollToItem(viewModel.assistantMessages.lastIndex)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "ArriveSafe Assistant",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Row {
                    IconButton(onClick = { showLiveAccount = !showLiveAccount }) {
                        Icon(
                            Icons.Default.AccountCircle,
                            contentDescription = "Live voice account",
                            tint = if (viewModel.isLiveSignedIn) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { viewModel.toggleVoiceReply() }) {
                        Icon(
                            if (viewModel.voiceReplyEnabled) Icons.AutoMirrored.Filled.VolumeUp
                            else Icons.AutoMirrored.Filled.VolumeOff,
                            contentDescription = "Toggle Voice Replies"
                        )
                    }
                    IconButton(onClick = { viewModel.clearAssistantChat() }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "Clear Chat")
                    }
                }
            }

            // Gemini Live Full-Duplex Voice Bar
            val liveState = viewModel.liveConnectionState
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = when (liveState) {
                    LiveConnectionState.CONNECTED -> Color(0xFFE8F5E9)
                    LiveConnectionState.ERROR -> MaterialTheme.colorScheme.errorContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = if (liveState == LiveConnectionState.CONNECTED) Color(0xFF2E7D32)
                            else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = viewModel.liveStatusMessage ?: if (viewModel.liveBackendConfigured) "Live voice" else "Live voice server not configured",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (liveState == LiveConnectionState.ERROR) MaterialTheme.colorScheme.onErrorContainer
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (liveState == LiveConnectionState.CONNECTED) {
                            IconButton(
                                onClick = { viewModel.toggleGeminiLiveMute() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    if (viewModel.isLiveMicMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                    contentDescription = "Mute Live Mic",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            FilledTonalButton(
                                onClick = { viewModel.stopGeminiLive() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer
                                )
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("End", style = MaterialTheme.typography.labelMedium)
                            }
                        } else if (liveState == LiveConnectionState.CONNECTING) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            FilledTonalButton(
                                onClick = {
                                    if (!viewModel.isLiveSignedIn) {
                                        showLiveAccount = true
                                    } else {
                                        onStartGeminiLiveClick()
                                    }
                                },
                                enabled = viewModel.liveBackendConfigured &&
                                    (!viewModel.isLiveSignedIn || viewModel.isLiveVoiceAllowed),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(if (viewModel.isLiveSignedIn) "Start Live" else "Sign In", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showLiveAccount && viewModel.liveBackendConfigured) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (viewModel.isLiveSignedIn) {
                            Text("Live audio and chat are processed by the Live voice server and Google.")
                            if (viewModel.isCloudChatAvailable) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("AI chat · share recent messages with Gemini", modifier = Modifier.weight(1f))
                                    Switch(checked = viewModel.useCloudChat, onCheckedChange = viewModel::setCloudChat)
                                }
                            }
                            TextButton(onClick = { viewModel.signOutOfLive() }) { Text("Sign out") }
                        } else {
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text("Username") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password") },
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    viewModel.signInToLive(username, password)
                                    password = ""
                                },
                                enabled = !viewModel.isLiveSigningIn && username.isNotBlank() && password.isNotEmpty()
                            ) {
                                Text(if (viewModel.isLiveSigningIn) "Signing in…" else "Sign in")
                            }
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // Messages List
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(viewModel.assistantMessages, key = { it.id }) { msg ->
                    ChatBubble(
                        message = msg,
                        onPlacePicked = { place ->
                            viewModel.selectPlace(place)
                            viewModel.sendAssistantMessage("check status", fromVoice = false)
                        },
                        onContactPicked = { (name, number) ->
                            viewModel.confirmAssistantContactPick(name, number)
                        },
                        onActionClick = { actionKey ->
                            when (actionKey) {
                                "pick_contact" -> onPickContactClick()
                                "send_test_sms" -> {
                                    val recipients = viewModel.getRecipientNumbers().distinct()
                                    testSmsRecipients = recipients
                                    selectedTestRecipient = recipients.singleOrNull()
                                }
                                else -> viewModel.triggerAssistantAction(actionKey)
                            }
                        }
                    )
                }
                if (viewModel.isAssistantBusy) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(4.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("Thinking...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // Quick Suggestion Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val quickPrompts = listOf(
                    "Where am I?",
                    "Check GPS",
                    "Start monitoring",
                    "Stop monitoring",
                    "Send test SMS"
                )
                quickPrompts.forEach { prompt ->
                    AssistChip(
                        onClick = { viewModel.sendAssistantMessage(prompt, fromVoice = false) },
                        label = { Text(prompt, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }

            // Input Row with Mic + Send
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Ask or say command...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (inputText.isNotBlank()) {
                                val txt = inputText
                                inputText = ""
                                viewModel.sendAssistantMessage(txt, fromVoice = false)
                            }
                        }
                    ),
                    trailingIcon = {
                        IconButton(onClick = onVoiceClick) {
                            Icon(
                                Icons.Default.Mic,
                                contentDescription = "Voice Command",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                )
                FilledIconButton(
                    onClick = {
                        if (inputText.isNotBlank()) {
                            val txt = inputText
                            inputText = ""
                            viewModel.sendAssistantMessage(txt, fromVoice = false)
                        }
                    },
                    enabled = inputText.isNotBlank() && !viewModel.isAssistantBusy
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }
    testSmsRecipients?.let { recipients ->
        AlertDialog(
            onDismissRequest = { testSmsRecipients = null },
            title = { Text("Send a test SMS?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (recipients.isEmpty()) {
                        Text("Add a contact in ArriveSafe first.")
                    } else {
                        Text("Choose one contact. They’ll get a message clearly marked as a test.")
                        recipients.forEach { recipient ->
                            val selected = recipient == selectedTestRecipient
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectable(selected, role = Role.RadioButton) { selectedTestRecipient = recipient }
                                    .heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = selected, onClick = null)
                                Spacer(Modifier.width(12.dp))
                                Text(recipient)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = selectedTestRecipient != null,
                    onClick = {
                        val recipient = selectedTestRecipient ?: return@TextButton
                        selectedTestRecipient = null
                        testSmsRecipients = null
                        viewModel.sendTestSms(recipient)
                    }
                ) { Text("Send Test SMS") }
            },
            dismissButton = {
                TextButton(onClick = { testSmsRecipients = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ChatBubble(
    message: AssistantMessage,
    onPlacePicked: (PlaceResult) -> Unit,
    onContactPicked: (Pair<String, String>) -> Unit,
    onActionClick: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 14.dp,
                topEnd = 14.dp,
                bottomStart = if (message.isUser) 14.dp else 4.dp,
                bottomEnd = if (message.isUser) 4.dp else 14.dp
            ),
            color = if (message.isUser) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (message.isUser) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (message.contacts.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        message.contacts.forEach { (name, number) ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onContactPicked(name to number) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Person,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "$name ($number)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                if (message.places.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        message.places.forEach { place ->
                            val dist = place.distanceMetersFromUser?.let { d ->
                                if (d >= 1000f) String.format(java.util.Locale.US, " • %.1f km", d / 1000f)
                                else " • ${d.toInt()} m"
                            } ?: ""
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPlacePicked(place) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Place,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${place.name}$dist",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (place.address.isNotEmpty()) {
                                            Text(
                                                text = place.address,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                message.action?.let { act ->
                    FilledTonalButton(
                        onClick = { onActionClick(act.actionKey) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(act.label, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
