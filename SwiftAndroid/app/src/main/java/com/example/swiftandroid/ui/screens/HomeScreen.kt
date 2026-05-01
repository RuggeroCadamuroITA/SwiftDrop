package com.example.swiftandroid.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.swiftandroid.ui.theme.*
import com.example.swiftandroid.viewmodel.Channel
import com.example.swiftandroid.viewmodel.IncomingRequest
import com.example.swiftandroid.viewmodel.MainViewModel
import com.example.swiftandroid.viewmodel.Peer
import com.example.swiftandroid.viewmodel.TransferDirection
import com.example.swiftandroid.viewmodel.TransferState

@Composable
fun HomeScreen(vm: MainViewModel) {
    val peers         by vm.peers.collectAsState()
    val selectedPeer  by vm.selectedPeer.collectAsState()
    val channel       by vm.channel.collectAsState()
    val transfer      by vm.transfer.collectAsState()
    val incoming      by vm.incoming.collectAsState()
    val log           by vm.log.collectAsState()
    val selectedFiles by vm.selectedFiles.collectAsState()
    val btAvailable   by vm.btAvailable.collectAsState()

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> -> vm.setSelectedFiles(uris) }

    incoming?.let { req ->
        IncomingDialog(
            filename  = req.filename,
            fileSize  = req.fileSize,
            fromId    = req.fromId,
            onAccept  = vm::acceptIncoming,
            onDecline = vm::declineIncoming
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        TopBar()
        ChannelSelector(channel, btAvailable, vm::setChannel)

        Text(
            text       = "DISPOSITIVI",
            color      = TextMuted,
            fontSize   = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier   = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )

        val filtered = peers.filter { it.channel == channel }

        if (filtered.isEmpty()) {
            EmptyPeers(channel)
            Spacer(Modifier.weight(1f))
        } else {
            LazyColumn(
                modifier            = Modifier.weight(1f),
                contentPadding      = PaddingValues(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filtered, key = { it.id }) { peer ->
                    PeerCard(
                        peer       = peer,
                        isSelected = peer.id == selectedPeer?.id,
                        onClick    = { vm.selectPeer(peer) }
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = transfer.isActive || transfer.isComplete,
            enter   = fadeIn(),
            exit    = fadeOut()
        ) {
            TransferProgressCard(
                filename  = transfer.filename,
                progress  = transfer.progress,
                speed     = transfer.speedLabel,
                direction = transfer.direction,
                modifier  = Modifier.padding(12.dp)
            )
        }

        SendPanel(
            selectedFiles  = selectedFiles,
            selectedPeer   = selectedPeer,
            transferActive = transfer.isActive,
            onPickFiles    = { filePicker.launch(arrayOf("*/*")) },
            onSend         = vm::sendFiles,
            modifier       = Modifier.padding(12.dp)
        )

        if (log.isNotEmpty()) {
            LogPanel(
                entries  = log.take(4),
                modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)
            )
        }
    }
}

@Composable
private fun TopBar() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelDark)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("⚡", fontSize = 22.sp)
        Spacer(Modifier.width(8.dp))
        Text("SwiftAndroid", color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Success))
        Spacer(Modifier.width(6.dp))
        Text("Online", color = TextMuted, fontSize = 12.sp)
    }
}

@Composable
private fun ChannelSelector(current: Channel, btAvailable: Boolean, onSelect: (Channel) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ChannelChip("🌐  WiFi / LAN", current == Channel.LAN,    Modifier.weight(1f)) { onSelect(Channel.LAN) }
        ChannelChip("🔵  Bluetooth",  current == Channel.BLUETOOTH, Modifier.weight(1f), btAvailable) { onSelect(Channel.BLUETOOTH) }
    }
}

@Composable
private fun ChannelChip(label: String, selected: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val bg     = if (selected) Accent else CardDark
    val txtClr = if (selected) BgDark else if (enabled) TextPrimary else TextMuted
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, if (selected) Accent else BorderColor, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = txtClr, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PeerCard(peer: Peer, isSelected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CardDark)
            .border(1.5.dp, if (isSelected) Accent else BorderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (peer.channel == Channel.LAN) "🌐" else "🔵", fontSize = 22.sp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(peer.name, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(peer.id,   color = TextMuted,   fontSize = 11.sp)
        }
        if (isSelected) Icon(Icons.Default.CheckCircle, null, tint = Accent, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun EmptyPeers(channel: Channel) {
    Column(
        modifier            = Modifier.fillMaxWidth().padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(if (channel == Channel.LAN) "📡" else "🔵", fontSize = 48.sp)
        Spacer(Modifier.height(12.dp))
        Text(
            if (channel == Channel.LAN) "Cercando dispositivi in rete…" else "Dispositivi Bluetooth accoppiati",
            color = TextMuted, fontSize = 14.sp
        )
        if (channel == Channel.LAN) Text("Apri SwiftDrop sul PC", color = TextMuted, fontSize = 12.sp)
    }
}

@Composable
private fun TransferProgressCard(filename: String, progress: Float, speed: String, direction: TransferDirection, modifier: Modifier = Modifier) {
    val animProg by animateFloatAsState(targetValue = progress, label = "prog")
    val arrow    = if (direction == TransferDirection.SEND) "↑" else "↓"
    val color    = if (direction == TransferDirection.SEND) Accent else Success

    Card(modifier = modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(arrow, color = color, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.width(8.dp))
                Text(filename, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("${(animProg * 100).toInt()}%", color = color, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress   = { animProg },
                modifier   = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color      = color,
                trackColor = BorderColor,
                strokeCap  = StrokeCap.Round
            )
            Spacer(Modifier.height(4.dp))
            Text(speed, color = TextMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun SendPanel(selectedFiles: List<Uri>, selectedPeer: Peer?, transferActive: Boolean, onPickFiles: () -> Unit, onSend: () -> Unit, modifier: Modifier = Modifier) {
    val canSend = selectedPeer != null && selectedFiles.isNotEmpty() && !transferActive
    Card(modifier = modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Person, null, tint = TextMuted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(selectedPeer?.name ?: "Seleziona un dispositivo ↑", color = if (selectedPeer != null) TextPrimary else TextMuted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick  = onPickFiles,
                    modifier = Modifier.weight(1f),
                    shape    = RoundedCornerShape(10.dp),
                    colors   = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                    border   = androidx.compose.foundation.BorderStroke(1.dp, BorderColor)
                ) {
                    Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (selectedFiles.isEmpty()) "Scegli file" else "${selectedFiles.size} file", fontSize = 13.sp)
                }
                Button(
                    onClick  = onSend,
                    enabled  = canSend,
                    modifier = Modifier.weight(1f),
                    shape    = RoundedCornerShape(10.dp),
                    colors   = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = BgDark, disabledContainerColor = BorderColor, disabledContentColor = TextMuted)
                ) {
                    Text("Invia ⚡", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun LogPanel(entries: List<String>, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = PanelDark), shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.padding(10.dp)) {
            entries.forEach { line ->
                Text(line, color = TextMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun IncomingDialog(filename: String, fileSize: Long, fromId: String, onAccept: () -> Unit, onDecline: () -> Unit) {
    Dialog(onDismissRequest = onDecline) {
        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = CardDark)) {
            Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("📥", fontSize = 40.sp)
                Spacer(Modifier.height(12.dp))
                Text("File in arrivo", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(filename, color = Accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(formatSize(fileSize), color = TextMuted, fontSize = 12.sp)
                Text("da $fromId", color = TextMuted, fontSize = 11.sp)
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onDecline, colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger), border = androidx.compose.foundation.BorderStroke(1.dp, Danger), modifier = Modifier.weight(1f)) { Text("Rifiuta") }
                    Button(onClick = onAccept, colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = BgDark), modifier = Modifier.weight(1f)) { Text("Accetta", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

private fun formatSize(b: Long): String = when {
    b >= 1_073_741_824L -> "%.1f GB".format(b / 1_073_741_824.0)
    b >= 1_048_576L     -> "%.1f MB".format(b / 1_048_576.0)
    b >= 1024L          -> "%.0f KB".format(b / 1024.0)
    else                -> "$b B"
}