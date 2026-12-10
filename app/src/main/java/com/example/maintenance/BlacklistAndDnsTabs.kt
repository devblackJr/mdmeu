package com.example.maintenance

import android.content.Intent
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.BlacklistAction
import com.example.core.ManagedAppRule
import com.example.core.MdmeuStore
import com.example.core.MdmeuUiState
import com.example.core.PolicyManager
import com.example.core.PrivateDnsMode
import com.example.ui.components.AppIconImage
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PgAccent
import com.example.ui.theme.PgAccentSoft
import com.example.ui.theme.PgDanger
import com.example.ui.theme.PgDangerSoft
import com.example.ui.theme.PgLine
import com.example.ui.theme.PgOk
import com.example.ui.theme.PgOkSoft
import com.example.ui.theme.PgOnAccent
import com.example.ui.theme.PgOnAccentMuted
import com.example.ui.theme.PgSurface
import com.example.ui.theme.PgWarn
import com.example.ui.theme.PgWarnSoft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DnsPreset(
    val name: String,
    val host: String,
    val tag: String,
    val description: String
)

private val dnsPresets = listOf(
    DnsPreset(
        name = "Cloudflare Security",
        host = "security.cloudflare-dns.com",
        tag = "Malware",
        description = "Bloquea dominios maliciosos y phishing."
    ),
    DnsPreset(
        name = "Cloudflare Family",
        host = "family.cloudflare-dns.com",
        tag = "Familiar",
        description = "Bloquea malware y contenido para adultos."
    ),
    DnsPreset(
        name = "Quad9 Seguridad",
        host = "dns.quad9.net",
        tag = "Privacidad",
        description = "Filtrado de amenazas y alta privacidad."
    ),
    DnsPreset(
        name = "AdGuard DNS",
        host = "dns.adguard-dns.com",
        tag = "Sin anuncios",
        description = "Bloquea rastreadores y publicidad global."
    ),
    DnsPreset(
        name = "AdGuard Family",
        host = "family.adguard-dns.com",
        tag = "Familiar + Ads",
        description = "Bloquea anuncios, rastreadores y contenido adulto."
    ),
    DnsPreset(
        name = "CleanBrowsing Family",
        host = "family-filter-dns.cleanbrowsing.org",
        tag = "Control Parental",
        description = "Filtro estricto escolar y familiar (SafeSearch)."
    ),
    DnsPreset(
        name = "Google Public DNS",
        host = "dns.google",
        tag = "Estándar",
        description = "Resolución DoT rápida sin filtrado."
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlacklistTab(
    state: MdmeuUiState,
    policy: PolicyManager
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var manualPkgInput by remember { mutableStateOf("") }
    var filterIndex by remember { mutableIntStateOf(0) } // 0=Todas, 1=Blacklist, 2=Suspendidas, 3=Ocultas, 4=Quiosco

    val suspendedCount = state.managedApps.count { it.blacklistAction == BlacklistAction.SUSPEND }
    val hiddenCount = state.managedApps.count { it.blacklistAction == BlacklistAction.HIDE }
    val totalBlacklisted = suspendedCount + hiddenCount + state.manualBlacklistPackages.size

    val filtered = remember(state.managedApps, query, filterIndex) {
        state.managedApps.filter { app ->
            val matchesQuery = query.isBlank() ||
                app.label.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            val matchesFilter = when (filterIndex) {
                1 -> app.isBlocked
                2 -> app.blacklistAction == BlacklistAction.SUSPEND
                3 -> app.blacklistAction == BlacklistAction.HIDE
                4 -> app.isAllowedInKiosk
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = PgDanger),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF9E1C13), Color(0xFF6B100A))
                            )
                        )
                        .padding(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "App Blacklist",
                                style = MaterialTheme.typography.titleLarge,
                                color = PgOnAccent
                            )
                            Text(
                                text = "$totalBlacklisted bloqueadas · $suspendedCount suspendidas · $hiddenCount ocultas",
                                style = MaterialTheme.typography.bodySmall,
                                color = PgOnAccentMuted
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Block,
                            contentDescription = null,
                            tint = PgOnAccent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Suspender bloquea la ejecución mostrando aviso; Ocultar desaparece la app del sistema vía Device Owner.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PgOnAccentMuted
                    )
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, PgLine),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Añadir paquete a Blacklist manualmente", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = manualPkgInput,
                            onValueChange = { manualPkgInput = it },
                            placeholder = { Text("com.ejemplo.app") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("manual_blacklist_input")
                        )
                        Button(
                            onClick = {
                                val pkg = manualPkgInput.trim()
                                if (pkg.contains(".")) {
                                    MdmeuStore.addManualBlacklistPackage(context, pkg)
                                    policy.syncPackagePolicies()
                                    manualPkgInput = ""
                                    Toast.makeText(context, "Añadida a Blacklist: $pkg", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "Ingresa un Package ID válido", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier
                                .height(54.dp)
                                .testTag("add_manual_blacklist_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Añadir")
                        }
                    }

                    if (state.manualBlacklistPackages.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            state.manualBlacklistPackages.forEach { pkg ->
                                InputChip(
                                    selected = true,
                                    onClick = {
                                        MdmeuStore.removeManualBlacklistPackage(context, pkg)
                                        policy.syncPackagePolicies()
                                    },
                                    label = {
                                        Text(
                                            text = pkg,
                                            fontFamily = JetBrainsMonoFamily,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Quitar",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Buscar app instalada o package…") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_apps_search")
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val labels = listOf("Todas", "En Blacklist", "Suspendidas", "Ocultas", "En Quiosco")
                    items(labels.size) { idx ->
                        FilterChip(
                            selected = filterIndex == idx,
                            onClick = { filterIndex = idx },
                            label = { Text(labels[idx]) }
                        )
                    }
                }
            }
        }

        items(filtered, key = { it.packageName }) { app ->
            BlacklistAppRuleCard(
                app = app,
                onBlacklistActionChange = { action ->
                    MdmeuStore.setAppBlacklistAction(context, app.packageName, action)
                    policy.syncPackagePolicies()
                },
                onToggleKiosk = { allowed ->
                    MdmeuStore.toggleAppAllowedInKiosk(context, app.packageName, allowed)
                    policy.syncPackagePolicies()
                },
                onSetLimit = { mins ->
                    MdmeuStore.setAppDailyLimit(context, app.packageName, mins)
                }
            )
        }
    }
}

@Composable
private fun BlacklistAppRuleCard(
    app: ManagedAppRule,
    onBlacklistActionChange: (BlacklistAction) -> Unit,
    onToggleKiosk: (Boolean) -> Unit,
    onSetLimit: (Int) -> Unit
) {
    val borderColor = if (app.isBlocked) PgDanger.copy(alpha = 0.35f) else PgLine
    Card(
        colors = CardDefaults.cardColors(containerColor = PgSurface),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconImage(packageName = app.packageName, contentDescription = app.label, size = 42.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = app.packageName,
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (app.blacklistAction == BlacklistAction.NONE) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Quiosco", style = MaterialTheme.typography.labelSmall)
                        Spacer(modifier = Modifier.width(6.dp))
                        Switch(checked = app.isAllowedInKiosk, onCheckedChange = onToggleKiosk)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val options = listOf(
                    BlacklistAction.NONE to "Normal",
                    BlacklistAction.SUSPEND to "Suspender",
                    BlacklistAction.HIDE to "Ocultar"
                )
                options.forEachIndexed { idx, (action, title) ->
                    SegmentedButton(
                        selected = app.blacklistAction == action,
                        onClick = { onBlacklistActionChange(action) },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = options.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = if (action == BlacklistAction.NONE) PgAccentSoft else PgDangerSoft,
                            activeContentColor = if (action == BlacklistAction.NONE) PgAccent else PgDanger
                        )
                    ) {
                        Text(title, maxLines = 1)
                    }
                }
            }

            if (app.blacklistAction == BlacklistAction.NONE) {
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val limits = listOf(0 to "Sin límite", 15 to "15m", 30 to "30m", 60 to "60m", 120 to "120m")
                    items(limits) { (mins, text) ->
                        FilterChip(
                            selected = app.dailyLimitMinutes == mins,
                            onClick = { onSetLimit(mins) },
                            label = { Text(text) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PrivateDnsTab(
    state: MdmeuUiState,
    policy: PolicyManager
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedMode by remember(state.privateDnsMode) { mutableStateOf(state.privateDnsMode) }
    var hostInput by remember(state.privateDnsHost) {
        mutableStateOf(state.privateDnsHost.ifBlank { "security.cloudflare-dns.com" })
    }
    var isApplying by remember { mutableStateOf(false) }
    var feedbackMsg by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val lockDnsRestriction = state.restrictions.find {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && it.key == UserManager.DISALLOW_CONFIG_PRIVATE_DNS
    }

    fun applyDnsNow(mode: PrivateDnsMode, host: String) {
        isApplying = true
        feedbackMsg = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                policy.applyPrivateDns(mode, host)
            }
            isApplying = false
            feedbackMsg = result
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = PgAccent),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF0A58CA), Color(0xFF063278))
                            )
                        )
                        .padding(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DNS Privado (DoT)",
                                style = MaterialTheme.typography.titleLarge,
                                color = PgOnAccent
                            )
                            Text(
                                text = state.privateDnsStatusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = PgOnAccentMuted
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Dns,
                            contentDescription = null,
                            tint = PgOnAccent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Cifra las consultas DNS mediante TLS (puerto 853) y aplica filtrado de malware, rastreadores o control parental en todo el dispositivo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = PgOnAccentMuted
                    )
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, PgLine),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Modo de DNS Privado", style = MaterialTheme.typography.titleMedium)

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = selectedMode == PrivateDnsMode.OPPORTUNISTIC,
                            onClick = { selectedMode = PrivateDnsMode.OPPORTUNISTIC },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            modifier = Modifier.testTag("dns_mode_opportunistic")
                        ) {
                            Text("Automático (DoT)")
                        }
                        SegmentedButton(
                            selected = selectedMode == PrivateDnsMode.SPECIFIED_HOST,
                            onClick = { selectedMode = PrivateDnsMode.SPECIFIED_HOST },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            modifier = Modifier.testTag("dns_mode_strict")
                        ) {
                            Text("Host Estricto")
                        }
                    }

                    if (selectedMode == PrivateDnsMode.SPECIFIED_HOST) {
                        OutlinedTextField(
                            value = hostInput,
                            onValueChange = { hostInput = it },
                            label = { Text("Nombre de host del proveedor DoT") },
                            placeholder = { Text("ej. dns.quad9.net") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("dns_host_input")
                        )
                    } else {
                        Text(
                            text = "En modo automático, Android intenta usar DNS-over-TLS cuando la red actual lo soporta.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { applyDnsNow(selectedMode, hostInput) },
                        enabled = !isApplying,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("apply_private_dns_button")
                    ) {
                        if (isApplying) {
                            CircularProgressIndicator(
                                color = PgOnAccent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Verificando servidor TLS…")
                        } else {
                            Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Aplicar DNS Privado")
                        }
                    }

                    if (feedbackMsg != null) {
                        val (ok, msg) = feedbackMsg!!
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

        item {
            var vpnPkgInput by remember(state.alwaysOnVpnPackage) { mutableStateOf(state.alwaysOnVpnPackage) }
            var vpnLockdown by remember(state.alwaysOnVpnLockdown) { mutableStateOf(state.alwaysOnVpnLockdown) }
            var vpnFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, PgLine),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("VPN Always-On", style = MaterialTheme.typography.titleMedium)
                        }
                        Surface(
                            color = if (state.vpnActive) PgOkSoft else PgAccentSoft,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = if (state.vpnActive) "VPN Activa" else "Inactiva",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.vpnActive) PgOk else PgAccent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = vpnPkgInput,
                        onValueChange = { vpnPkgInput = it },
                        label = { Text("Paquete de aplicación VPN") },
                        placeholder = { Text("ej. com.wireguard.android") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Modo Lockdown (bloquear sin VPN)",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = vpnLockdown, onCheckedChange = { vpnLockdown = it })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vpnFeedback = policy.applyAlwaysOnVpn(vpnPkgInput, vpnLockdown) },
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Text("Aplicar VPN")
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                            },
                            modifier = Modifier.weight(1f).height(48.dp)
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

        if (lockDnsRestriction != null) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = PgSurface),
                    border = BorderStroke(1.dp, PgLine),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = PgAccent,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(lockDnsRestriction.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = lockDnsRestriction.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = lockDnsRestriction.enabled,
                            onCheckedChange = { enabled ->
                                policy.setUserRestriction(lockDnsRestriction.key, enabled)
                            }
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Perfiles Recomendados (1 toque)", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                        }
                    }
                ) {
                    Text("Ajustes Red")
                }
            }
        }

        items(dnsPresets, key = { it.host }) { preset ->
            val isActive = state.privateDnsMode == PrivateDnsMode.SPECIFIED_HOST &&
                state.privateDnsHost.equals(preset.host, ignoreCase = true)
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, if (isActive) PgAccent else PgLine),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        selectedMode = PrivateDnsMode.SPECIFIED_HOST
                        hostInput = preset.host
                        applyDnsNow(PrivateDnsMode.SPECIFIED_HOST, preset.host)
                    }
                    .testTag("dns_preset_${preset.host}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(preset.name, style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(color = PgAccentSoft, shape = RoundedCornerShape(999.dp)) {
                                Text(
                                    text = preset.tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PgAccent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = preset.host,
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = PgAccent
                        )
                        Text(
                            text = preset.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isActive) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Activo",
                            tint = PgOk
                        )
                    }
                }
            }
        }
    }
}
