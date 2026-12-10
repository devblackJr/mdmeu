package com.example.kiosk

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreTime
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.BlacklistAction
import com.example.core.ChatSender
import com.example.core.ExtensionStatus
import com.example.core.ManagedAppRule
import com.example.core.MdmeuStore
import com.example.core.MdmeuUiState
import com.example.core.PinAuthManager
import com.example.core.PolicyManager
import com.example.core.PrivateDnsMode
import com.example.core.ReportWorker
import com.example.core.TimeLimitWorker
import com.example.maintenance.AdminActivity
import com.example.ui.components.AppIconImage
import com.example.ui.components.ChatScreen
import com.example.ui.components.PinPadScreen
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.MdmeuTheme
import com.example.ui.theme.PgAccent
import com.example.ui.theme.PgAccentSoft
import com.example.ui.theme.PgDanger
import com.example.ui.theme.PgDangerSoft
import com.example.ui.theme.PgLine
import com.example.ui.theme.PgOk
import com.example.ui.theme.PgOkSoft
import com.example.ui.theme.PgOnAccent
import com.example.ui.theme.PgOnAccentMuted
import com.example.ui.theme.PgOnAccentTile
import com.example.ui.theme.PgSurface
import com.example.ui.theme.PgWarn
import com.example.ui.theme.PgWarnSoft

private enum class KioskScreenMode {
    HOME,
    CHAT,
    PIN_AUTH_ADMIN,
    PIN_SETUP_ADMIN,
    PIN_UNLOCK_DEVICE
}

class KioskActivity : ComponentActivity() {

    private lateinit var policy: PolicyManager
    private lateinit var pinAuthManager: PinAuthManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // FLAG_SECURE para bloquear capturas de pantalla y ocultar vistas previas en Aplicaciones Recientes
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        enableEdgeToEdge()

        policy = PolicyManager(this)
        pinAuthManager = PinAuthManager(this)
        MdmeuStore.ensureInitialized(this)

        if (policy.isOwner()) {
            policy.applyBaseline()
            ReportWorker.schedule(this)
            TimeLimitWorker.schedule(this)
            TimeLimitWorker.runNow(this)
        }

        val blockedNotice = intent?.getStringExtra(EXTRA_BLOCKED_PACKAGE)

        setContent {
            MdmeuTheme {
                val uiState by MdmeuStore.state.collectAsStateWithLifecycle()
                var screenMode by remember { mutableStateOf(KioskScreenMode.HOME) }
                var extensionDialogApp by remember { mutableStateOf<ManagedAppRule?>(null) }
                var showGenericExtensionDialog by remember { mutableStateOf(false) }

                when {
                    uiState.isDeviceLocked && screenMode == KioskScreenMode.CHAT -> {
                        ChatScreen(
                            messages = uiState.chatMessages,
                            isAdminSender = false,
                            onSendMessage = { text ->
                                MdmeuStore.addChatMessage(this, ChatSender.USER, text)
                            },
                            onQuickExtensionRequest = { showGenericExtensionDialog = true },
                            onBack = { screenMode = KioskScreenMode.HOME }
                        )
                    }
                    uiState.isDeviceLocked && screenMode == KioskScreenMode.PIN_UNLOCK_DEVICE -> {
                        PinPadScreen(
                            isSetupMode = !pinAuthManager.isPinConfigured(),
                            pinAuthManager = pinAuthManager,
                            onAuthenticated = {
                                policy.unlockDevice()
                                screenMode = KioskScreenMode.HOME
                            },
                            onCancel = { screenMode = KioskScreenMode.HOME }
                        )
                    }
                    uiState.isDeviceLocked -> {
                        DeviceLockOverlay(
                            reason = uiState.lockReason,
                            onOpenChat = { screenMode = KioskScreenMode.CHAT },
                            onUnlockWithPin = { screenMode = KioskScreenMode.PIN_UNLOCK_DEVICE }
                        )
                    }
                    screenMode == KioskScreenMode.CHAT -> {
                        ChatScreen(
                            messages = uiState.chatMessages,
                            isAdminSender = false,
                            onSendMessage = { text ->
                                MdmeuStore.addChatMessage(this, ChatSender.USER, text)
                            },
                            onQuickExtensionRequest = { showGenericExtensionDialog = true },
                            onBack = { screenMode = KioskScreenMode.HOME }
                        )
                    }
                    screenMode == KioskScreenMode.PIN_AUTH_ADMIN || screenMode == KioskScreenMode.PIN_SETUP_ADMIN -> {
                        PinPadScreen(
                            isSetupMode = screenMode == KioskScreenMode.PIN_SETUP_ADMIN,
                            pinAuthManager = pinAuthManager,
                            onAuthenticated = {
                                MdmeuStore.refreshDeviceStatus(this)
                                screenMode = KioskScreenMode.HOME
                                startActivity(Intent(this, AdminActivity::class.java))
                            },
                            onCancel = { screenMode = KioskScreenMode.HOME }
                        )
                    }
                    else -> {
                        BackHandler(enabled = uiState.kioskModeEnabled) { }

                        KioskHomeScreen(
                            state = uiState,
                            blockedNoticePackage = blockedNotice,
                            onLaunchApp = { rule ->
                                if (rule.isBlocked) {
                                    extensionDialogApp = rule
                                } else {
                                    val launchIntent = packageManager.getLaunchIntentForPackage(rule.packageName)
                                    if (launchIntent != null) {
                                        startActivity(launchIntent)
                                    } else {
                                        Toast.makeText(
                                            this,
                                            "No se pudo abrir ${rule.label}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            onRequestExtension = { showGenericExtensionDialog = true },
                            onOpenChat = { screenMode = KioskScreenMode.CHAT },
                            onOpenAdminSettings = {
                                screenMode = if (pinAuthManager.isPinConfigured()) {
                                    KioskScreenMode.PIN_AUTH_ADMIN
                                } else {
                                    KioskScreenMode.PIN_SETUP_ADMIN
                                }
                            }
                        )
                    }
                }

                if (extensionDialogApp != null) {
                    val target = extensionDialogApp!!
                    ExtensionRequestDialog(
                        appLabel = target.label,
                        onDismiss = { extensionDialogApp = null },
                        onSubmit = { mins, reason ->
                            MdmeuStore.requestTimeExtension(
                                this,
                                target.packageName,
                                target.label,
                                mins,
                                reason
                            )
                            extensionDialogApp = null
                            Toast.makeText(this, "Solicitud enviada al tutor", Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                if (showGenericExtensionDialog) {
                    ExtensionRequestDialog(
                        appLabel = "Uso del dispositivo",
                        onDismiss = { showGenericExtensionDialog = false },
                        onSubmit = { mins, reason ->
                            MdmeuStore.requestTimeExtension(
                                this,
                                packageName,
                                "Dispositivo",
                                mins,
                                reason
                            )
                            showGenericExtensionDialog = false
                            Toast.makeText(this, "Solicitud enviada al tutor", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MdmeuStore.ensureInitialized(this)
        MdmeuStore.refreshDeviceStatus(this)
        if (policy.isOwner() && MdmeuStore.state.value.kioskModeEnabled) {
            policy.setKioskMode(this, true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        MdmeuStore.refreshDeviceStatus(this)
    }

    companion object {
        const val EXTRA_BLOCKED_PACKAGE = "extra_blocked_package"
    }
}

@Composable
private fun KioskHomeScreen(
    state: MdmeuUiState,
    blockedNoticePackage: String?,
    onLaunchApp: (ManagedAppRule) -> Unit,
    onRequestExtension: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenAdminSettings: () -> Unit
) {
    val activeRestrictionsCount = state.restrictions.count { it.enabled }
    val blockedAppsCount = state.managedApps.count { it.isBlocked } + state.manualBlacklistPackages.size
    var showOnlyAllowed by remember { mutableStateOf(false) }

    val visibleApps = remember(state.managedApps, state.kioskModeEnabled, showOnlyAllowed) {
        when {
            state.kioskModeEnabled -> {
                val allowed = state.managedApps.filter { it.isAllowedInKiosk && !it.isBlocked }
                allowed.ifEmpty { state.managedApps.filter { !it.isBlocked }.take(12) }
            }
            showOnlyAllowed -> state.managedApps.filter { it.isAllowedInKiosk && !it.isBlocked }
            else -> state.managedApps.filter { it.blacklistAction != BlacklistAction.HIDE }.take(24)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Surface(
                color = PgSurface,
                tonalElevation = 4.dp,
                shadowElevation = 10.dp,
                border = BorderStroke(1.dp, PgLine)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp)
                            .align(Alignment.CenterHorizontally),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenChat,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("btn_chat_parent"),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, PgLine)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Mensajes",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Button(
                            onClick = onOpenAdminSettings,
                            modifier = Modifier
                                .weight(1.3f)
                                .height(52.dp)
                                .testTag("btn_parent_settings"),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PgAccent)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AdminPanelSettings,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Consola Admin",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                KioskHeroCard(
                    state = state,
                    activeRestrictionsCount = activeRestrictionsCount,
                    blockedAppsCount = blockedAppsCount
                )
            }

            if (!blockedNoticePackage.isNullOrBlank()) {
                item {
                    Surface(
                        color = PgDangerSoft,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, PgDanger.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = PgDanger
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Acceso bloqueado por Blacklist: $blockedNoticePackage.",
                                style = MaterialTheme.typography.bodySmall,
                                color = PgDanger
                            )
                        }
                    }
                }
            }

            item {
                NetworkAndBlacklistStrip(state = state, blockedAppsCount = blockedAppsCount)
            }

            item {
                TimeExtensionsCard(
                    state = state,
                    onRequestExtension = onRequestExtension
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (state.kioskModeEnabled) "Modo Quiosco Activo" else "Lanzador de Aplicaciones",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "${visibleApps.size} visibles · Blacklist aplicada",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!state.kioskModeEnabled) {
                        FilterChip(
                            selected = showOnlyAllowed,
                            onClick = { showOnlyAllowed = !showOnlyAllowed },
                            label = { Text(if (showOnlyAllowed) "Solo Quiosco" else "Todas") }
                        )
                    }
                }
            }

            if (visibleApps.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = PgSurface),
                        border = BorderStroke(1.dp, PgLine),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Sin aplicaciones habilitadas aún",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Abre la Consola Admin para configurar las apps permitidas y la Blacklist.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(visibleApps, key = { it.packageName }) { app ->
                    ManagedAppRowCard(app = app, onClick = { onLaunchApp(app) })
                }
            }
        }
    }
}

@Composable
private fun KioskHeroCard(
    state: MdmeuUiState,
    activeRestrictionsCount: Int,
    blockedAppsCount: Int
) {
    val pillBg: Color
    val dotColor: Color
    val pillTextColor: Color
    val statusLabel: String
    val statusSummary: String

    when {
        state.isDeviceOwner -> {
            pillBg = PgOkSoft
            dotColor = PgOk
            pillTextColor = PgOk
            statusLabel = "Device Owner Activo"
            statusSummary = "Control MDM completo activo · Políticas, Blacklist y DNS Privado en vigor."
        }
        state.isAdminActive -> {
            pillBg = PgWarnSoft
            dotColor = PgWarn
            pillTextColor = PgWarn
            statusLabel = "Administrador Activo"
            statusSummary = "Admin activo. Provisiona Device Owner vía ADB o QR para control completo."
        }
        else -> {
            pillBg = PgAccentSoft
            dotColor = PgAccent
            pillTextColor = PgAccent
            statusLabel = "Modo Vista Previa"
            statusSummary = "Configura políticas, Blacklist y DNS Privado antes o después de aprovisionar."
        }
    }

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
                        color = Color.White.copy(alpha = 0.08f),
                        radius = size.minDimension * 0.42f,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.05f),
                        radius = size.minDimension * 0.24f,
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
                                text = statusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = pillTextColor,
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
                                text = state.enrollment?.let { "Rev.${it.policyRevision}" } ?: "Local",
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = PgOnAccent,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = PgOnAccentTile,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "${state.batteryPercent}%",
                                fontFamily = JetBrainsMonoFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = PgOnAccent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Escudo mdmeu",
                            tint = PgOnAccent,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "mdmeu · Dispositivo Gestionado",
                    style = MaterialTheme.typography.headlineMedium,
                    color = PgOnAccent
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = statusSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = PgOnAccentMuted
                )

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HeroStatTile(
                        label = "Reglas DPM",
                        value = "$activeRestrictionsCount activas",
                        icon = Icons.Rounded.Security,
                        modifier = Modifier.weight(1f)
                    )
                    HeroStatTile(
                        label = "Blacklist",
                        value = "$blockedAppsCount apps",
                        icon = Icons.Rounded.Block,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroStatTile(
    label: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    Surface(
        color = PgOnAccentTile,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = PgOnAccent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = PgOnAccentMuted
                )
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
}

@Composable
private fun NetworkAndBlacklistStrip(
    state: MdmeuUiState,
    blockedAppsCount: Int
) {
    val isStrictDns = state.privateDnsMode == PrivateDnsMode.SPECIFIED_HOST && state.privateDnsHost.isNotBlank()
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PgSurface),
        border = BorderStroke(1.dp, PgLine),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (isStrictDns) PgOkSoft else PgAccentSoft,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Dns,
                        contentDescription = "DNS Privado",
                        tint = if (isStrictDns) PgOk else PgAccent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "DNS Privado (DoT)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (isStrictDns) state.privateDnsHost else "Automático (Oportunista)",
                    fontFamily = if (isStrictDns) JetBrainsMonoFamily else MaterialTheme.typography.titleMedium.fontFamily,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                color = if (blockedAppsCount > 0) PgDangerSoft else PgAccentSoft,
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(
                    text = if (blockedAppsCount > 0) "$blockedAppsCount en Blacklist" else state.networkStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (blockedAppsCount > 0) PgDanger else PgAccent,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun TimeExtensionsCard(
    state: MdmeuUiState,
    onRequestExtension: () -> Unit
) {
    val recentRequests = state.extensionRequests.take(3)
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PgSurface),
        border = BorderStroke(1.dp, PgLine),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Timer,
                        contentDescription = null,
                        tint = PgAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Extensiones de Tiempo",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                TextButton(
                    onClick = onRequestExtension,
                    modifier = Modifier.testTag("request_extension_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreTime,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Pedir +15m")
                }
            }

            AnimatedVisibility(visible = recentRequests.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    recentRequests.forEach { req ->
                        val badgeColor = when (req.status) {
                            ExtensionStatus.PENDING -> PgWarnSoft
                            ExtensionStatus.APPROVED -> PgOkSoft
                            ExtensionStatus.DENIED -> PgDangerSoft
                        }
                        val textColor = when (req.status) {
                            ExtensionStatus.PENDING -> PgWarn
                            ExtensionStatus.APPROVED -> PgOk
                            ExtensionStatus.DENIED -> PgDanger
                        }
                        val statusText = when (req.status) {
                            ExtensionStatus.PENDING -> "Pendiente"
                            ExtensionStatus.APPROVED -> "Aprobada"
                            ExtensionStatus.DENIED -> "Denegada"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${req.appLabel} (+${req.requestedMinutes} min)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = req.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(color = badgeColor, shape = RoundedCornerShape(999.dp)) {
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = textColor,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (recentRequests.isEmpty()) {
                Text(
                    text = "Sin solicitudes activas. Toca \"Pedir +15m\" si necesitas tiempo extra en una app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ManagedAppRowCard(
    app: ManagedAppRule,
    onClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PgSurface),
        border = BorderStroke(1.dp, if (app.isBlocked) PgDanger.copy(alpha = 0.3f) else PgLine),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("app_card_${app.packageName}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconImage(
                packageName = app.packageName,
                contentDescription = app.label,
                size = 44.dp
            )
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
                if (app.dailyLimitMinutes > 0) {
                    Spacer(modifier = Modifier.height(6.dp))
                    val progress = (app.usedMinutesToday.toFloat() / app.dailyLimitMinutes.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = if (progress >= 1f) PgDanger else PgAccent,
                        trackColor = PgAccentSoft
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${app.usedMinutesToday}/${app.dailyLimitMinutes} min hoy",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            when (app.blacklistAction) {
                BlacklistAction.SUSPEND -> {
                    Surface(color = PgDangerSoft, shape = RoundedCornerShape(999.dp)) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Suspendida",
                                tint = PgDanger,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Suspendida",
                                style = MaterialTheme.typography.labelSmall,
                                color = PgDanger
                            )
                        }
                    }
                }
                BlacklistAction.HIDE -> {
                    Surface(color = PgDangerSoft, shape = RoundedCornerShape(999.dp)) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VisibilityOff,
                                contentDescription = "Oculta",
                                tint = PgDanger,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Oculta",
                                style = MaterialTheme.typography.labelSmall,
                                color = PgDanger
                            )
                        }
                    }
                }
                BlacklistAction.NONE -> {
                    if (app.isAllowedInKiosk) {
                        Surface(color = PgOkSoft, shape = RoundedCornerShape(999.dp)) {
                            Text(
                                text = "Quiosco",
                                style = MaterialTheme.typography.labelSmall,
                                color = PgOk,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceLockOverlay(
    reason: String,
    onOpenChat: () -> Unit,
    onUnlockWithPin: () -> Unit
) {
    BackHandler { }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0E1620)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(PgDanger.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "Dispositivo bloqueado",
                    tint = Color.White,
                    modifier = Modifier.size(42.dp)
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "Dispositivo Bloqueado",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = reason.ifBlank { "El administrador MDM ha bloqueado temporalmente el acceso a este dispositivo." },
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.78f)
            )
            Spacer(modifier = Modifier.height(36.dp))
            Button(
                onClick = onUnlockWithPin,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("lock_screen_unlock_button"),
                colors = ButtonDefaults.buttonColors(containerColor = PgAccent)
            ) {
                Icon(imageVector = Icons.Rounded.LockOpen, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Desbloquear con PIN")
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = onOpenChat,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("lock_screen_chat_button"),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
            ) {
                Icon(imageVector = Icons.Rounded.ChatBubbleOutline, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Enviar mensaje al tutor")
            }
        }
    }
}

@Composable
private fun ExtensionRequestDialog(
    appLabel: String,
    onDismiss: () -> Unit,
    onSubmit: (Int, String) -> Unit
) {
    var reason by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Solicitar tiempo adicional") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Se solicitarán +15 minutos para $appLabel al administrador.",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Motivo (opcional)") },
                    placeholder = { Text("Ej. Tarea o consulta") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSubmit(15, reason) }) {
                Text("Enviar solicitud")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}
