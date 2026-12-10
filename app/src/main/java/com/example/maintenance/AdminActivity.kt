package com.example.maintenance

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreTime
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.core.EnrollmentManager
import com.example.core.EnrollmentResult
import com.example.core.ExtensionStatus
import com.example.core.MdmeuStore
import com.example.core.MdmeuUiState
import com.example.core.PinAuthManager
import com.example.core.PolicyGuardManager
import com.example.core.PolicyManager
import com.example.core.PrivateDnsMode
import com.example.core.ReportWorker
import com.example.kiosk.ManagedScreenCaptureService
import com.example.sync.DeviceSyncService
import com.example.ui.components.PinPadScreen
import com.example.ui.components.QrSimulationScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MdmeuTheme
import com.example.ui.theme.PgAccent
import com.example.ui.theme.PgAccentSoft
import com.example.ui.theme.PgDanger
import com.example.ui.theme.PgLine
import com.example.ui.theme.PgOk
import com.example.ui.theme.PgOkSoft
import com.example.ui.theme.PgOnAccent
import com.example.ui.theme.PgOnAccentMuted
import com.example.ui.theme.PgOnAccentTile
import com.example.ui.theme.PgSurface
import com.example.ui.theme.PgWarn
import com.example.ui.theme.PgWarnSoft
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AdminTab(val label: String, val icon: ImageVector) {
    POLICIES("Políticas", Icons.Rounded.Policy),
    BLACKLIST("Blacklist", Icons.Rounded.Block),
    DNS("DNS", Icons.Rounded.Dns),
    REQUESTS("Solicitudes", Icons.Rounded.MoreTime),
    SYSTEM("Sistema", Icons.Rounded.Settings)
}

class AdminActivity : ComponentActivity() {

    private lateinit var policy: PolicyManager
    private lateinit var pinAuthManager: PinAuthManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        enableEdgeToEdge()

        policy = PolicyManager(this)
        pinAuthManager = PinAuthManager(this)
        MdmeuStore.ensureInitialized(this)

        setContent {
            MdmeuTheme {
                val state by MdmeuStore.state.collectAsStateWithLifecycle()
                var currentTab by remember { mutableIntStateOf(0) }
                var showChangePin by remember { mutableStateOf(false) }
                var showQrSimulator by remember { mutableStateOf(false) }
                val enrollmentManager = remember { EnrollmentManager(this) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { grants ->
                    val grantedCount = grants.values.count { it }
                    MdmeuStore.addAudit(
                        this,
                        "Permisos",
                        "Permisos concedidos: $grantedCount/${grants.size}",
                        grantedCount > 0
                    )
                    MdmeuStore.refreshDeviceStatus(this)
                }

                when {
                    showChangePin -> {
                        PinPadScreen(
                            isSetupMode = true,
                            pinAuthManager = pinAuthManager,
                            onAuthenticated = {
                                showChangePin = false
                                MdmeuStore.addAudit(this, "Seguridad", "PIN de administrador actualizado", true)
                                Toast.makeText(this, "PIN actualizado", Toast.LENGTH_SHORT).show()
                            },
                            onCancel = { showChangePin = false }
                        )
                    }
                    showQrSimulator -> {
                        QrSimulationScreen(
                            onSimulateQrDetected = { rawQr ->
                                showQrSimulator = false
                                val parsed = enrollmentManager.parseQrPayload(rawQr)
                                if (parsed == null) {
                                    Toast.makeText(
                                        this,
                                        "QR inválido o sin token de enrolamiento.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } else {
                                    Toast.makeText(this, "Simulando enrolamiento QR…", Toast.LENGTH_SHORT).show()
                                    lifecycleScope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            enrollmentManager.enrollDevice(
                                                rawServerUrl = parsed.serverUrl,
                                                rawToken = parsed.token,
                                                isQrEnrollment = true
                                            )
                                        }
                                        val msg = when (res) {
                                            is EnrollmentResult.Success -> res.message
                                            is EnrollmentResult.Failure -> res.message
                                        }
                                        Toast.makeText(this@AdminActivity, msg, Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            onCancel = { showQrSimulator = false }
                        )
                    }
                    else -> {
                        AdminConsoleScaffold(
                            state = state,
                            policy = policy,
                            selectedTab = AdminTab.entries[currentTab],
                            onSelectTab = { currentTab = it.ordinal },
                            onBackToKiosk = { finish() },
                            onOpenChangePin = { showChangePin = true },
                            onOpenQrSimulator = { showQrSimulator = true },
                            onRequestPermissions = {
                                val perms = buildList {
                                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                permissionLauncher.launch(perms)
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MdmeuStore.refreshDeviceStatus(this)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminConsoleScaffold(
    state: MdmeuUiState,
    policy: PolicyManager,
    selectedTab: AdminTab,
    onSelectTab: (AdminTab) -> Unit,
    onBackToKiosk: () -> Unit,
    onOpenChangePin: () -> Unit,
    onOpenQrSimulator: () -> Unit,
    onRequestPermissions: () -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = PgSurface),
                    title = {
                        Column {
                            Text("MDMEU", style = MaterialTheme.typography.titleLarge)
                            Text(
                                text = state.enrollment?.let {
                                    "Device Owner · Enrolado (Rev. ${it.policyRevision})"
                                } ?: "Device Owner · Sin enrolar",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.enrollment != null) PgOk else PgWarn
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onBackToKiosk,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("admin_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Volver al inicio"
                            )
                        }
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = PgSurface) {
                        AdminTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = selectedTab == tab,
                                onClick = { onSelectTab(tab) },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = {
                                    Text(
                                        text = tab.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("admin_tab_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = PgSurface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .navigationBarsPadding()
                    ) {
                        AdminTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = selectedTab == tab,
                                onClick = { onSelectTab(tab) },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (selectedTab) {
                        AdminTab.POLICIES -> PoliciesTab(
                            state = state,
                            policy = policy,
                            onJumpToTab = onSelectTab,
                            onOpenQrSimulator = onOpenQrSimulator
                        )
                        AdminTab.BLACKLIST -> BlacklistTab(state = state, policy = policy)
                        AdminTab.DNS -> PrivateDnsTab(state = state, policy = policy)
                        AdminTab.REQUESTS -> RequestsTab(state = state)
                        AdminTab.SYSTEM -> SystemAndAuditTab(
                            state = state,
                            onRequestPermissions = onRequestPermissions,
                            onOpenChangePin = onOpenChangePin
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PoliciesTab(
    state: MdmeuUiState,
    policy: PolicyManager,
    onJumpToTab: (AdminTab) -> Unit,
    onOpenQrSimulator: () -> Unit
) {
    val context = LocalContext.current
    var lockReasonInput by remember { mutableStateOf("Bloqueo administrativo activo") }
    val adbCommand = remember { policy.adbProvisionCommand() }
    val activeRules = state.restrictions.count { it.enabled }
    val blacklistedCount = state.managedApps.count { it.isBlocked } + state.manualBlacklistPackages.size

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
                        .background(Brush.linearGradient(listOf(Color(0xFF0A58CA), Color(0xFF063278))))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Resumen de Seguridad",
                        style = MaterialTheme.typography.titleLarge,
                        color = PgOnAccent
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SummaryChipTile(
                            title = "Reglas",
                            value = "$activeRules/${state.restrictions.size}",
                            modifier = Modifier.weight(1f),
                            onClick = {}
                        )
                        SummaryChipTile(
                            title = "Blacklist",
                            value = "$blacklistedCount apps",
                            modifier = Modifier.weight(1f),
                            onClick = { onJumpToTab(AdminTab.BLACKLIST) }
                        )
                        SummaryChipTile(
                            title = "DNS DoT",
                            value = if (state.privateDnsMode == PrivateDnsMode.SPECIFIED_HOST) "Estricto" else "Auto",
                            modifier = Modifier.weight(1f),
                            onClick = { onJumpToTab(AdminTab.DNS) }
                        )
                    }
                }
            }
        }

        item {
            EnrollmentCard(
                state = state,
                onOpenQrSimulator = onOpenQrSimulator
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, PgLine),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Estado Device Owner", style = MaterialTheme.typography.titleMedium)
                        Surface(
                            color = if (state.isDeviceOwner) PgOkSoft else PgWarnSoft,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = if (state.isDeviceOwner) "Aprovisionado" else "Pendiente",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.isDeviceOwner) PgOk else PgWarn,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Comando de aprovisionamiento ADB (dispositivo sin cuentas):",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        color = PgAccentSoft,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = adbCommand,
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = PgAccent,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("adb_dpm", adbCommand))
                                Toast.makeText(context, "Comando ADB copiado", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f).testTag("copy_adb_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copiar ADB")
                        }
                        Button(
                            onClick = {
                                val ok = policy.applyBaseline()
                                Toast.makeText(
                                    context,
                                    if (ok) "Política base aplicada" else "Requiere Device Owner activo",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            modifier = Modifier.weight(1f).testTag("apply_baseline_button")
                        ) {
                            Text("Aplicar Base")
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, PgLine),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Bloqueo Inmediato del Equipo", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = lockReasonInput,
                        onValueChange = { lockReasonInput = it },
                        label = { Text("Mensaje en pantalla bloqueada") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            if (state.isDeviceLocked) {
                                policy.unlockDevice()
                            } else {
                                policy.lockDeviceNow(lockReasonInput)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isDeviceLocked) PgOk else PgDanger
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("toggle_device_lock_button")
                    ) {
                        Icon(
                            imageVector = if (state.isDeviceLocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (state.isDeviceLocked) "Desbloquear Dispositivo" else "Bloquear Dispositivo Ahora")
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, PgLine),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Quiosco y Hardware", style = MaterialTheme.typography.titleMedium)
                    PolicyToggleRow(
                        title = "Modo Quiosco (LockTask)",
                        subtitle = "Restringe el inicio a las aplicaciones permitidas en el lanzador.",
                        checked = state.kioskModeEnabled,
                        onCheckedChange = { policy.setKioskMode(null, it) }
                    )
                    PolicyToggleRow(
                        title = "Deshabilitar cámara",
                        subtitle = "Bloquea el acceso a las cámaras del dispositivo vía DPM.",
                        checked = state.cameraDisabled,
                        onCheckedChange = { policy.setCameraDisabled(it) }
                    )
                    PolicyToggleRow(
                        title = "Bloquear capturas de pantalla",
                        subtitle = "Impide capturas y grabación de pantalla en todo el sistema.",
                        checked = state.screenCaptureDisabled,
                        onCheckedChange = { policy.setScreenCaptureDisabled(it) }
                    )
                    PolicyToggleRow(
                        title = "ADB activo siempre (QR)",
                        subtitle = "Mantiene activa la depuración USB tras aprovisionar o enrolar por QR.",
                        checked = state.adbAlwaysActive,
                        onCheckedChange = { policy.enableAdbAlwaysActive(it) }
                    )
                    PolicyToggleRow(
                        title = "Auto-eliminar apps instaladoras / políticas",
                        subtitle = "Detecta y desinstala apps no autorizadas que intenten instalar APKs o configurar políticas.",
                        checked = state.autoRemovePolicyApps,
                        onCheckedChange = { enabled ->
                            MdmeuStore.setAutoRemovePolicyAppsEnabled(context, enabled)
                            if (enabled) {
                                PolicyGuardManager(context).scanAndRemoveThreats()
                            }
                        }
                    )
                }
            }
        }

        item {
            Text(
                text = "Restricciones de Usuario (DevicePolicyManager)",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(state.restrictions, key = { it.key }) { item ->
            Card(
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, PgLine),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(modifier = Modifier.padding(14.dp)) {
                    PolicyToggleRow(
                        title = item.title,
                        subtitle = item.description,
                        checked = item.enabled,
                        onCheckedChange = { enabled ->
                            policy.setUserRestriction(item.key, enabled)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryChipTile(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = PgOnAccentTile,
        shape = RoundedCornerShape(14.dp),
        onClick = onClick,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = PgOnAccentMuted
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = PgOnAccent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PolicyToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun RequestsTab(
    state: MdmeuUiState
) {
    val context = LocalContext.current
    val pending = state.extensionRequests.filter { it.status == ExtensionStatus.PENDING }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        item {
            Text(
                text = "Solicitudes de Tiempo Pendientes (${pending.size})",
                style = MaterialTheme.typography.titleMedium
            )
        }

        if (pending.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = PgSurface),
                    border = BorderStroke(1.dp, PgLine),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No hay solicitudes pendientes de revisión.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            items(pending, key = { it.id }) { req ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = PgSurface),
                    border = BorderStroke(1.dp, PgLine),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "${req.appLabel} · +${req.requestedMinutes} min",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = req.reason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { MdmeuStore.resolveTimeExtension(context, req.id, false) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = PgDanger)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Denegar", color = PgDanger)
                            }
                            Button(
                                onClick = { MdmeuStore.resolveTimeExtension(context, req.id, true) },
                                colors = ButtonDefaults.buttonColors(containerColor = PgOk),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Aprobar")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SystemAndAuditTab(
    state: MdmeuUiState,
    onRequestPermissions: () -> Unit,
    onOpenChangePin: () -> Unit
) {
    val context = LocalContext.current
    val fmt = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PgSurface),
                border = BorderStroke(1.dp, PgLine),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Servicios y Telemetría", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Batería: ${state.batteryPercent}% · Red: ${state.networkStatus}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Sincronización: ${if (state.syncServiceRunning) "Activa" else "Detenida"} · Accesibilidad: ${if (state.accessibilityEnabled) "Conectada" else "Inactiva"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val intent = Intent(context, DeviceSyncService::class.java)
                                if (state.syncServiceRunning) {
                                    intent.action = DeviceSyncService.ACTION_STOP
                                    context.startService(intent)
                                } else {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        context.startForegroundService(intent)
                                    } else {
                                        context.startService(intent)
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("toggle_sync_service_button")
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (state.syncServiceRunning) "Detener Sync" else "Iniciar Sync")
                        }
                        OutlinedButton(
                            onClick = {
                                ReportWorker.runNow(context)
                                Toast.makeText(context, "Reporte generado", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Reportar ahora")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRequestPermissions,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Permisos")
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                context.startActivity(intent)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Accesibilidad")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val svc = ManagedScreenCaptureService.instance
                                if (svc == null) {
                                    Toast.makeText(context, "Activa Accesibilidad para mdmeu primero", Toast.LENGTH_SHORT).show()
                                } else {
                                    svc.requestManagedCapture { _, msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Captura gestionada")
                        }
                        OutlinedButton(
                            onClick = onOpenChangePin,
                            modifier = Modifier.weight(1f).testTag("change_pin_button")
                        ) {
                            Icon(Icons.Rounded.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Cambiar PIN")
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Registro de Auditoría (${state.auditLogs.size})",
                style = MaterialTheme.typography.titleMedium
            )
        }

        if (state.auditLogs.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = PgSurface),
                    border = BorderStroke(1.dp, PgLine),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Aún no hay eventos registrados.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(state.auditLogs, key = { it.id }) { evt ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = PgSurface),
                    border = BorderStroke(1.dp, PgLine),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = if (evt.isSuccess) PgOkSoft else PgWarnSoft,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = evt.category,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (evt.isSuccess) PgOk else PgWarn,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = evt.message, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = fmt.format(Date(evt.timestampMs)),
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
