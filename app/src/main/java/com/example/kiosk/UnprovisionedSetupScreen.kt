package com.example.kiosk

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.MdmeuUiState
import com.example.core.PolicyManager
import com.example.core.PrivateDnsMode
import com.example.maintenance.EnrollmentCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PgAccent
import com.example.ui.theme.PgAccentSoft
import com.example.ui.theme.PgLine
import com.example.ui.theme.PgOk
import com.example.ui.theme.PgOkSoft
import com.example.ui.theme.PgOnAccent
import com.example.ui.theme.PgOnAccentMuted
import com.example.ui.theme.PgOnAccentTile
import com.example.ui.theme.PgSurface
import com.example.ui.theme.PgWarn
import com.example.ui.theme.PgWarnSoft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun UnprovisionedSetupScreen(
    state: MdmeuUiState,
    policy: PolicyManager,
    qrStatusBanner: Pair<Boolean, String>?,
    isEnrollingQr: Boolean,
    onOpenQrScanner: () -> Unit,
    onOpenQrSimulator: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedDnsMode by remember(state.privateDnsMode) { mutableStateOf(state.privateDnsMode) }
    var dnsHostInput by remember(state.privateDnsHost) {
        mutableStateOf(state.privateDnsHost.ifBlank { "security.cloudflare-dns.com" })
    }
    var isApplyingDns by remember { mutableStateOf(false) }
    var dnsFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var vpnPackageInput by remember(state.alwaysOnVpnPackage) {
        mutableStateOf(state.alwaysOnVpnPackage)
    }
    var vpnLockdown by remember(state.alwaysOnVpnLockdown) {
        mutableStateOf(state.alwaysOnVpnLockdown)
    }
    var vpnFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val quickDnsPresets = remember {
        listOf(
            "Cloudflare" to "security.cloudflare-dns.com",
            "Quad9" to "dns.quad9.net",
            "AdGuard" to "dns.adguard-dns.com"
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                BrandEnrollmentHeroCard(state = state)
            }

            // QR Scanner trigger card
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PgSurface),
                    border = BorderStroke(1.dp, PgLine),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.QrCodeScanner,
                                contentDescription = null,
                                tint = PgAccent,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Enrolamiento por QR",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = "Escanea el código QR para vincular el dispositivo automáticamente y dejar ADB activo siempre.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onOpenQrScanner,
                            enabled = !isEnrollingQr,
                            colors = ButtonDefaults.buttonColors(containerColor = PgAccent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("open_qr_scanner_button")
                        ) {
                            if (isEnrollingQr) {
                                CircularProgressIndicator(
                                    color = PgOnAccent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Procesando QR…")
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.QrCodeScanner,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Abrir Scan de QR")
                            }
                        }
                        OutlinedButton(
                            onClick = onOpenQrSimulator,
                            enabled = !isEnrollingQr,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_qr_simulator_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Science,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Ver y Simular QR (JSON)")
                        }
                        if (qrStatusBanner != null) {
                            val (ok, msg) = qrStatusBanner
                            Surface(
                                color = if (ok) PgOkSoft else PgWarnSoft,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ok) PgOk else PgWarn,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Token enrollment card
            item {
                EnrollmentCard(state = state)
            }

            // Private DNS configuration
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PgSurface),
                    border = BorderStroke(1.dp, PgLine),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Dns,
                                    contentDescription = null,
                                    tint = PgAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("DNS Privado (DoT)", style = MaterialTheme.typography.titleMedium)
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                                    }
                                },
                                modifier = Modifier.testTag("unprovisioned_network_settings_button")
                            ) {
                                Text("Ajustes Red")
                            }
                        }

                        Text(
                            text = "Estado: ${state.privateDnsStatusText}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            SegmentedButton(
                                selected = selectedDnsMode == PrivateDnsMode.OPPORTUNISTIC,
                                onClick = { selectedDnsMode = PrivateDnsMode.OPPORTUNISTIC },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                            ) {
                                Text("Automático")
                            }
                            SegmentedButton(
                                selected = selectedDnsMode == PrivateDnsMode.SPECIFIED_HOST,
                                onClick = { selectedDnsMode = PrivateDnsMode.SPECIFIED_HOST },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                            ) {
                                Text("Host Estricto")
                            }
                        }

                        if (selectedDnsMode == PrivateDnsMode.SPECIFIED_HOST) {
                            OutlinedTextField(
                                value = dnsHostInput,
                                onValueChange = { dnsHostInput = it },
                                label = { Text("Servidor DNS Privado (DoT)") },
                                placeholder = { Text("ej. dns.quad9.net") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("unprovisioned_dns_host_input")
                            )

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(quickDnsPresets) { (label, host) ->
                                    FilterChip(
                                        selected = dnsHostInput.equals(host, ignoreCase = true),
                                        onClick = { dnsHostInput = host },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = {
                                isApplyingDns = true
                                dnsFeedback = null
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        policy.applyPrivateDns(selectedDnsMode, dnsHostInput)
                                    }
                                    isApplyingDns = false
                                    dnsFeedback = res
                                }
                            },
                            enabled = !isApplyingDns,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("unprovisioned_apply_dns_button")
                        ) {
                            if (isApplyingDns) {
                                CircularProgressIndicator(
                                    color = PgOnAccent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Guardando…")
                            } else {
                                Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Guardar DNS Privado")
                            }
                        }

                        if (dnsFeedback != null) {
                            val (ok, msg) = dnsFeedback!!
                            Surface(
                                color = if (ok) PgOkSoft else PgWarnSoft,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ok) PgOk else PgWarn,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }

            // VPN Configuration card
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PgSurface),
                    border = BorderStroke(1.dp, PgLine),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.VpnKey,
                                    contentDescription = null,
                                    tint = PgAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Configuración VPN", style = MaterialTheme.typography.titleMedium)
                            }
                            Surface(
                                color = if (state.vpnActive) PgOkSoft else PgAccentSoft,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = if (state.vpnActive) "VPN Activa" else "Inactiva",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.vpnActive) PgOk else PgAccent,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = vpnPackageInput,
                            onValueChange = { vpnPackageInput = it },
                            label = { Text("Paquete VPN Always-On (opcional)") },
                            placeholder = { Text("ej. com.wireguard.android") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("unprovisioned_vpn_package_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Bloquear tráfico fuera de VPN (Lockdown)",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Switch(
                                checked = vpnLockdown,
                                onCheckedChange = { vpnLockdown = it }
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    vpnFeedback = policy.applyAlwaysOnVpn(vpnPackageInput, vpnLockdown)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("unprovisioned_save_vpn_button")
                            ) {
                                Text("Guardar VPN")
                            }
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("open_vpn_settings_button")
                            ) {
                                Text("Ajustes VPN")
                            }
                        }

                        if (vpnFeedback != null) {
                            val (ok, msg) = vpnFeedback!!
                            Surface(
                                color = if (ok) PgOkSoft else PgWarnSoft,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ok) PgOk else PgWarn,
                                    modifier = Modifier.padding(12.dp)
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
private fun BrandEnrollmentHeroCard(state: MdmeuUiState) {
    val enrolled = state.enrollment != null
    val enrollLabel = state.enrollment?.let { "Enrolado · Rev. ${it.policyRevision}" } ?: "Sin enrolar"
    val pillBg = if (enrolled) PgOkSoft else PgWarnSoft
    val dotColor = if (enrolled) PgOk else PgWarn
    val pillText = if (enrolled) PgOk else PgWarn

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = PgAccent),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF0A58CA), Color(0xFF063278), Color(0xFF052459))
                    )
                )
                .drawBehind {
                    val center = Offset(size.width * 0.92f, size.height * 0.18f)
                    drawCircle(
                        color = Color.White.copy(alpha = 0.06f),
                        radius = size.minDimension * 0.62f,
                        center = center,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.05f),
                        radius = size.minDimension * 0.28f,
                        center = center
                    )
                }
                .padding(20.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = pillBg,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = enrollLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = pillText,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = PgOnAccentTile,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "Sin DO",
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = PgOnAccent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Escudo MDMEU",
                            tint = PgOnAccent,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "MDMEU",
                    style = MaterialTheme.typography.headlineMedium,
                    color = PgOnAccent,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Device Owner",
                    style = MaterialTheme.typography.titleSmall,
                    color = PgOnAccentMuted
                )

                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = PgOnAccentTile,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${Build.MANUFACTURER} ${Build.MODEL}",
                            style = MaterialTheme.typography.labelMedium,
                            color = PgOnAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Android ${Build.VERSION.RELEASE} · ${state.batteryPercent}%",
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = PgOnAccentMuted
                        )
                    }
                }
            }
        }
    }
}
