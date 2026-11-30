package com.pttconnect.app.ui

import android.content.Intent
import android.provider.Settings as AndroidSettings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.NetworkCell
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import com.pttconnect.app.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pttconnect.app.data.Backend
import com.pttconnect.app.data.Channel
import com.pttconnect.app.data.RosterEntry
import com.pttconnect.app.data.friendlyError
import com.pttconnect.app.net.NetType
import com.pttconnect.app.ptt.ConnState
import com.pttconnect.app.ptt.PttEngine
import com.pttconnect.app.ptt.PttSource
import com.pttconnect.app.ptt.TxState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PttScreen(
    engine: PttEngine,
    backend: Backend,
    chat: com.pttconnect.app.data.ChatRepository,
    emergency: com.pttconnect.app.ptt.EmergencyManager,
    onChat: () -> Unit,
    onChannels: () -> Unit,
    onSettings: () -> Unit,
    onEnterChannel: (Channel) -> Unit,
) {
    val s by engine.state.collectAsState()
    val ctx = LocalContext.current
    val view = LocalView.current
    var showMembers by remember { mutableStateOf(false) }
    val unread by chat.unread.collectAsState()
    val alerts by emergency.alerts.collectAsState()
    val sosSending by emergency.sending.collectAsState()
    val sosMsg by emergency.message.collectAsState()

    LaunchedEffect(Unit) {
        engine.effects.collect { if (it == "granted") view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
    }

    // Countdown while transmitting
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.tx) { while (s.tx == TxState.TRANSMITTING) { now = System.currentTimeMillis(); delay(250) } }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // ---- status bar
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.brand_logo), "Infinity H Group", Modifier.size(34.dp))
            Spacer(Modifier.width(8.dp))
            NetChip(s.network)
            Spacer(Modifier.width(8.dp))
            ConnChip(s.conn)
            Spacer(Modifier.weight(1f))
            if (s.channel != null) IconButton(onClick = { showMembers = true }) {
                Icon(Icons.Filled.Group, "Members", tint = Pal.muted)
            }
            IconButton(onClick = { ctx.startActivity(Intent(AndroidSettings.ACTION_BLUETOOTH_SETTINGS)) }) {
                Icon(Icons.Filled.Bluetooth, "Bluetooth", tint = Pal.muted)
            }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings", tint = Pal.muted) }
        }

        // ---- emergency banner(s)
        alerts.forEach { a -> EmergencyBanner(a, mine = emergency.isMine(a), onSilence = { emergency.silence(a) },
            onCancel = { emergency.cancelMine(a) }) }
        sosMsg?.let { Text(it, color = Pal.amber, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }

        // ---- channel switcher
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { engine.nextChannel(-1) }, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Filled.ChevronLeft, "Previous channel", tint = Pal.text, modifier = Modifier.size(40.dp))
            }
            Column(Modifier.weight(1f).clickable(onClick = onChannels), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.channel?.name ?: "No channel", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Pal.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text("tap for all channels", fontSize = 12.sp, color = Pal.muted)
            }
            IconButton(onClick = { engine.nextChannel(1) }, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Filled.ChevronRight, "Next channel", tint = Pal.text, modifier = Modifier.size(40.dp))
            }
        }

        // ---- online users
        Row(
            Modifier.padding(top = 6.dp).clip(RoundedCornerShape(20.dp)).clickable { showMembers = true }
                .background(Pal.panel).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Group, null, tint = Pal.green, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            val others = s.participants
            Text(
                if (others.isEmpty()) "Only you online" else "${others.size + 1} online: " + others.take(3).joinToString() + if (others.size > 3) "…" else "",
                color = Pal.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        // ---- speaker / transmission status
        val (statusText, statusColor) = when {
            s.phoneCall -> "📞 On a phone call – PTT paused" to Pal.amber
            s.tx == TxState.TRANSMITTING -> {
                val left = ((s.txEndsAtMs ?: now) - now).coerceAtLeast(0) / 1000
                "YOU ARE TALKING · ${left}s left" to Pal.red
            }
            s.tx == TxState.REQUESTING -> "Requesting channel…" to Pal.amber
            s.tx == TxState.BUSY -> "Channel busy${s.remoteSpeaker?.let { " – $it is talking" } ?: ""}" to Pal.amber
            s.tx == TxState.DENIED -> "Listen only" to Pal.amber
            s.remoteSpeaker != null -> "${s.remoteSpeaker} is talking" to Pal.blue
            s.conn == ConnState.CONNECTED -> (if (s.canTalk) "Ready – hold to talk" else "Listen only") to Pal.green
            s.conn == ConnState.ERROR -> (s.message ?: "Connection problem") to Pal.red
            else -> "Connecting…" to Pal.amber
        }
        Spacer(Modifier.height(18.dp))
        Text(statusText, color = statusColor, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().height(56.dp))

        // ---- mic / speaker indicators
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Indicator(if (s.micOpen) Icons.Filled.Mic else Icons.Filled.MicOff, if (s.micOpen) "Mic ON" else "Mic off", if (s.micOpen) Pal.red else Pal.muted)
            Indicator(Icons.Filled.VolumeUp, if (s.remoteSpeaker != null) "Receiving" else "Speaker idle", if (s.remoteSpeaker != null) Pal.blue else Pal.muted)
        }

        Spacer(Modifier.weight(1f))
        PttButton(s.tx, s.remoteSpeaker != null, enabled = s.conn == ConnState.CONNECTED,
            onDown = { engine.pttDown(PttSource.SCREEN) }, onUp = { engine.pttUp(PttSource.SCREEN) })
        Spacer(Modifier.weight(1f))
        s.message?.takeIf { s.conn == ConnState.CONNECTED }?.let { Text(it, color = Pal.amber, fontSize = 13.sp) }
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SosButton(sending = sosSending, onTrigger = { emergency.raise() })
            Text("Volume Down = talk", color = Pal.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Box {
                IconButton(onClick = onChat, enabled = s.channel != null, modifier = Modifier.size(64.dp).clip(CircleShape).background(Pal.panel)) {
                    Icon(Icons.Filled.Chat, "Messages", tint = Pal.text, modifier = Modifier.size(30.dp))
                }
                if (unread > 0) Text(if (unread > 99) "99+" else "$unread", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).clip(CircleShape).background(Pal.red).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }

    if (showMembers && s.channel != null) MembersSheet(s.channel!!, backend, onDismiss = { showMembers = false }, onDirectCall = { ch ->
        showMembers = false; onEnterChannel(ch)
    }, engine = engine, onGone = { id -> showMembers = false; engine.channelGone(id); onChannels() })
}

/**
 * The PTT button is the Infinity H emblem (the H with its ribbon). It sinks in while you press / transmit.
 * A coloured halo around the badge shows the state: green ready, amber waiting/busy, red talking, blue receiving.
 */
@Composable
private fun PttButton(tx: TxState, receiving: Boolean, enabled: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    var fingerDown by remember { mutableStateOf(false) }
    val pressed = fingerDown || tx == TxState.REQUESTING || tx == TxState.TRANSMITTING
    val halo by animateColorAsState(
        when {
            !enabled -> Pal.line
            tx == TxState.TRANSMITTING -> Pal.red
            tx == TxState.REQUESTING || tx == TxState.BUSY || tx == TxState.DENIED -> Pal.amber
            receiving -> Pal.blue
            else -> Pal.green
        }, label = "halo",
    )
    val hScale by animateFloatAsState(if (pressed) 0.88f else 1f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 900f), label = "hScale")
    val hDrop by animateFloatAsState(if (pressed) 1f else 0f, label = "hDrop")
    val density = androidx.compose.ui.platform.LocalDensity.current

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(272.dp).clip(CircleShape).background(halo.copy(alpha = if (pressed) 0.30f else 0.16f))
                .border(5.dp, halo, CircleShape)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        fingerDown = true
                        onDown()
                        try { waitForUpOrCancellation() } finally { fingerDown = false; onUp() }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // The H emblem – sinks in while you press / transmit
            Image(painterResource(R.drawable.ptt_h), contentDescription = "Push to talk",
                modifier = Modifier.size(250.dp).graphicsLayer {
                    scaleX = hScale; scaleY = hScale
                    translationY = with(density) { (6.dp * hDrop).toPx() }
                    alpha = if (enabled) 1f else 0.45f
                })
        }
        Spacer(Modifier.height(10.dp))
        Text(
            when (tx) { TxState.TRANSMITTING -> "TALKING"; TxState.REQUESTING -> "…"; TxState.BUSY -> "BUSY"; TxState.DENIED -> "LISTEN ONLY"; else -> if (receiving) "RECEIVING" else "HOLD TO TALK" },
            color = halo, fontWeight = FontWeight.Bold, fontSize = 16.sp,
        )
    }
}

/** Hold for 2 seconds to send an emergency (prevents accidental alarms). */
@Composable
private fun SosButton(sending: Boolean, onTrigger: () -> Unit) {
    var holding by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(if (holding) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(if (holding) 2000 else 150), label = "sos",
        finishedListener = { v -> if (v >= 1f && holding) { holding = false; onTrigger() } })
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(64.dp)
        .pointerInput(sending) {
            if (sending) return@pointerInput
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false); holding = true
                try { waitForUpOrCancellation() } finally { holding = false }
            }
        }) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(Pal.red.copy(alpha = if (holding) 1f else 0.85f)))
        androidx.compose.material3.CircularProgressIndicator(progress = { if (sending) 1f else progress },
            modifier = Modifier.size(64.dp), color = Color.White, strokeWidth = 4.dp, trackColor = Color.Transparent)
        Text(if (sending) "…" else "SOS", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
    }
}

@Composable
private fun EmergencyBanner(a: com.pttconnect.app.data.Alert, mine: Boolean, onSilence: () -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val ago = com.pttconnect.app.data.minutesAgo(a.createdAt)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Pal.red).padding(12.dp)) {
        Text(if (mine) "🚨 YOUR EMERGENCY IS ACTIVE" else "🚨 EMERGENCY – ${a.userName ?: "Someone"}",
            color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        Text("${if (ago < 1) "just now" else "$ago min ago"} · ${if (a.status == "acknowledged") "help is aware" else "waiting for response"}",
            color = Color.White, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            if (a.lat != null && a.lng != null) TextButton(onClick = {
                val uri = android.net.Uri.parse("geo:${a.lat},${a.lng}?q=${a.lat},${a.lng}(${android.net.Uri.encode(a.userName ?: "Emergency")})")
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            }) { Text("Show on map", color = Color.White, fontWeight = FontWeight.Bold) }
            if (mine) TextButton(onClick = onCancel) { Text("Cancel (false alarm)", color = Color.White, fontWeight = FontWeight.Bold) }
            else TextButton(onClick = onSilence) { Text("Silence alarm", color = Color.White, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun NetChip(n: NetType) {
    val (icon, color) = when (n) {
        NetType.WIFI -> Icons.Filled.Wifi to Pal.green
        NetType.CELLULAR, NetType.OTHER -> Icons.Filled.NetworkCell to Pal.green
        NetType.NONE -> Icons.Filled.WifiOff to Pal.red
    }
    Indicator(icon, n.label, color)
}

@Composable
private fun ConnChip(c: ConnState) {
    val (t, col) = when (c) {
        ConnState.CONNECTED -> "Connected" to Pal.green
        ConnState.CONNECTING -> "Connecting" to Pal.amber
        ConnState.RECONNECTING -> "Reconnecting" to Pal.amber
        ConnState.ERROR -> "Error" to Pal.red
        ConnState.IDLE -> "Idle" to Pal.muted
    }
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Pal.panel).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(col)); Spacer(Modifier.width(6.dp)); Text(t, color = Pal.text, fontSize = 13.sp)
    }
}

@Composable
private fun Indicator(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color) {
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Pal.panel).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(text, color = Pal.text, fontSize = 13.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MembersSheet(channel: Channel, backend: Backend, engine: PttEngine, onDismiss: () -> Unit, onDirectCall: (Channel) -> Unit, onGone: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var roster by remember { mutableStateOf<List<RosterEntry>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<RosterEntry?>(null) }
    var confirmGone by remember { mutableStateOf(false) }
    fun load() = scope.launch { try { roster = backend.roster(channel.id) } catch (e: Exception) { err = friendlyError(e) } }
    LaunchedEffect(channel.id) { load() }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Pal.panel) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Members of ${channel.name}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Pal.text, modifier = Modifier.weight(1f))
                if (channel.canManage && channel.kind == "private") TextButton(onClick = { showAdd = true }) { Text("Add") }
            }
            err?.let { Text(it, color = Pal.red) }
            roster.forEach { m ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (m.online) Pal.green else Pal.line))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name, color = Pal.text)
                        Text(m.role + if (!m.canTalk) " · listen only" else "", color = Pal.muted, fontSize = 12.sp)
                    }
                    if (channel.kind != "direct") TextButton(onClick = {
                        scope.launch {
                            try {
                                val id = backend.openDirectCall(m.userId)
                                engine.loadChannels().firstOrNull { it.id == id }?.let(onDirectCall)
                            } catch (e: Exception) { err = friendlyError(e) }
                        }
                    }) { Text("Call") }
                    if (channel.canManage && m.role != "owner") TextButton(onClick = { confirmRemove = m }) { Text("Remove", color = Pal.red) }
                }
            }
            Spacer(Modifier.height(12.dp))
            val owner = channel.myRole == "owner"
            val what = if (channel.kind == "direct") "private call" else if (channel.kind == "private") "group" else "channel"
            TextButton(onClick = { confirmGone = true }, modifier = Modifier.fillMaxWidth()) {
                Text(if (owner) "Delete this $what" else "Leave this $what", color = Pal.red, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    confirmRemove?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${m.name}?") },
            text = { Text("${m.name} is removed from \"${channel.name}\" and disconnected right away.") },
            confirmButton = { TextButton(onClick = {
                confirmRemove = null
                scope.launch { try { backend.removeMember(channel.id, m.userId); load() } catch (e: Exception) { err = friendlyError(e) } }
            }) { Text("Remove", color = Pal.red) } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
    if (confirmGone) {
        val owner = channel.myRole == "owner"
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmGone = false },
            title = { Text(if (owner) "Delete \"${channel.name}\"?" else "Leave \"${channel.name}\"?") },
            text = { Text(if (owner) "It is deleted for everyone and all members are disconnected. This can't be undone."
                          else "You will be removed from this channel.") },
            confirmButton = { TextButton(onClick = {
                confirmGone = false
                scope.launch {
                    try { if (owner) backend.deleteChannel(channel.id) else backend.leaveChannel(channel.id); onGone(channel.id) }
                    catch (e: Exception) { err = friendlyError(e) }
                }
            }) { Text(if (owner) "Delete" else "Leave", color = Pal.red) } },
            dismissButton = { TextButton(onClick = { confirmGone = false }) { Text("Cancel") } },
        )
    }
    if (showAdd) UserPickerDialog(backend, "Add member", "Add", onDismiss = { showAdd = false }) { u ->
        scope.launch { try { backend.addMember(channel.id, u.userId); showAdd = false; load() } catch (e: Exception) { err = friendlyError(e) } }
    }
}
