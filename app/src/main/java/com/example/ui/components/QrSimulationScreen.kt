package com.example.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.EnrollmentManager
import com.example.core.QrEnrollmentPayload
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PgAccent
import com.example.ui.theme.PgAccentSoft
import com.example.ui.theme.PgDanger
import com.example.ui.theme.PgDangerSoft
import com.example.ui.theme.PgLine
import com.example.ui.theme.PgOk
import com.example.ui.theme.PgOkSoft
import com.example.ui.theme.PgOnAccent
import com.example.ui.theme.PgSurface
import com.example.ui.theme.PgWarn
import com.example.ui.theme.PgWarnSoft
import org.json.JSONObject

private const val EXPECTED_ADMIN_COMPONENT =
    "com.mdmeu.agent/com.mdmeu.agent.admin.mdmeuDeviceAdminReceiver"

private data class QrTemplatePreset(
    val id: String,
    val label: String,
    val content: String
)

private data class QrJsonAnalysis(
    val payload: QrEnrollmentPayload?,
    val isValidJsonObject: Boolean,
    val jsonError: String?,
    val adminComponent: String,
    val componentMatchesExpected: Boolean,
    val downloadLocation: String,
    val hasChecksum: Boolean,
    val leaveSystemAppsEnabled: Boolean?,
    val detectedFormatLabel: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrSimulationScreen(
    onSimulateQrDetected: (String) -> Unit,
    onCancel: () -> Unit
) {
    BackHandler { onCancel() }

    val context = LocalContext.current
    val enrollmentManager = remember { EnrollmentManager(context) }

    val presets = remember {
        listOf(
            QrTemplatePreset(
                id = "dpc_full",
                label = "JSON DPC Completo",
                content = buildDefaultProvisioningQrJson()
            ),
            QrTemplatePreset(
                id = "direct_json",
                label = "JSON Token Simple",
                content = JSONObject().apply {
                    put("server_url", EnrollmentManager.DEFAULT_SERVER_URL)
                    put("enrollment_token", "REEMPLAZA_CON_TU_TOKEN")
                }.toString(2)
            ),
            QrTemplatePreset(
                id = "uri_scheme",
                label = "URI mdmeu://",
                content = "mdmeu://enroll?server=${EnrollmentManager.DEFAULT_SERVER_URL}&token=REEMPLAZA_CON_TU_TOKEN"
            )
        )
    }

    var selectedPresetId by remember { mutableStateOf("dpc_full") }
    var rawInput by remember { mutableStateOf(presets.first().content) }
    var showZoomedQr by remember { mutableStateOf(false) }

    val analysis = remember(rawInput) {
        analyzeQrInput(rawInput, enrollmentManager)
    }

    val qrBitmap by produceState<Bitmap?>(initialValue = null, key1 = rawInput) {
        value = withContext(Dispatchers.Default) {
            generateQrBitmap(rawInput.trim(), 680)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PgSurface),
                title = {
                    Column {
                        Text(
                            text = "Simulación QR de Prueba",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Prueba el flujo QR con el JSON del servidor",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("qr_sim_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Volver"
                        )
                    }
                },
                actions = {
                    Surface(
                        color = PgWarnSoft,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Science,
                                contentDescription = null,
                                tint = PgWarn,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "PRUEBA",
                                style = MaterialTheme.typography.labelSmall,
                                color = PgWarn,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = PgSurface,
                tonalElevation = 4.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, PgLine)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Button(
                        onClick = { onSimulateQrDetected(rawInput.trim()) },
                        enabled = analysis.payload != null,
                        colors = ButtonDefaults.buttonColors(containerColor = PgAccent),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp)
                            .align(Alignment.Center)
                            .height(52.dp)
                            .testTag("qr_sim_submit_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Simular Lectura QR y Enrolar")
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    color = PgWarnSoft,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, PgWarn.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Science,
                            contentDescription = "Indicador de modo simulación",
                            tint = PgWarn,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Vista de prueba: pega o edita el JSON generado por tu servidor. Al simular la lectura, la app ejecutará el enrolamiento real por QR y activará ADB siempre.",
                            style = MaterialTheme.typography.bodySmall,
                            color = PgWarn
                        )
                    }
                }
            }

            item {
                QrVisualPreviewCard(
                    qrBitmap = qrBitmap,
                    onZoomQr = { showZoomedQr = true }
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Plantillas rápidas de prueba",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(presets, key = { it.id }) { preset ->
                            FilterChip(
                                selected = selectedPresetId == preset.id,
                                onClick = {
                                    selectedPresetId = preset.id
                                    rawInput = preset.content
                                },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("qr_sim_preset_${preset.id}")
                            )
                        }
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
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCode2,
                                    contentDescription = null,
                                    tint = PgAccent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Contenido QR / JSON",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                    if (!clipText.isNullOrBlank()) {
                                        selectedPresetId = ""
                                        rawInput = clipText
                                    } else {
                                        Toast.makeText(context, "Portapapeles vacío", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("qr_sim_paste_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Pegar", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    val pretty = runCatching { JSONObject(rawInput.trim()).toString(2) }.getOrNull()
                                    if (pretty != null) {
                                        rawInput = pretty
                                    } else {
                                        Toast.makeText(context, "El texto actual no es un JSON válido", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("qr_sim_format_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoFixHigh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Formatear", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    selectedPresetId = ""
                                    rawInput = ""
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("qr_sim_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Limpiar", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        OutlinedTextField(
                            value = rawInput,
                            onValueChange = {
                                selectedPresetId = ""
                                rawInput = it
                            },
                            label = { Text("JSON de aprovisionamiento o payload QR") },
                            placeholder = { Text("{ \"android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE\": ... }") },
                            textStyle = TextStyle(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            ),
                            minLines = 10,
                            maxLines = 18,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("qr_sim_json_input")
                        )
                    }
                }
            }

            item {
                QrAnalysisPreviewCard(analysis = analysis)
            }
        }
    }

    if (showZoomedQr && qrBitmap != null) {
        AlertDialog(
            onDismissRequest = { showZoomedQr = false },
            title = { Text("Código QR de Aprovisionamiento") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qrBitmap!!.asImageBitmap(),
                            contentDescription = "Código QR ampliado",
                            filterQuality = FilterQuality.None,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Text(
                        text = "Escanea este código QR o usa \"Simular Lectura QR y Enrolar\" para probar el payload actual.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showZoomedQr = false }) {
                    Text("Cerrar")
                }
            }
        )
    }
}

@Composable
private fun QrVisualPreviewCard(
    qrBitmap: Bitmap?,
    onZoomQr: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PgSurface),
        border = BorderStroke(1.dp, PgLine),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = null,
                        tint = PgAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Código QR Generado",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                if (qrBitmap != null) {
                    TextButton(
                        onClick = onZoomQr,
                        modifier = Modifier.testTag("qr_sim_zoom_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ZoomIn,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Ampliar")
                    }
                }
            }

            if (qrBitmap != null) {
                Box(
                    modifier = Modifier
                        .size(220.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .clickable(onClick = onZoomQr)
                        .padding(10.dp)
                        .testTag("qr_sim_generated_image"),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "Código QR generado del JSON de aprovisionamiento",
                        filterQuality = FilterQuality.None,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Text(
                    text = "Toca el código QR para ampliarlo. Se actualiza en tiempo real con el JSON.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = "Ingresa un JSON o texto válido para generar la imagen del código QR.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun QrAnalysisPreviewCard(analysis: QrJsonAnalysis) {
    val isReady = analysis.payload != null
    val statusBg = if (isReady) PgOkSoft else PgDangerSoft
    val statusColor = if (isReady) PgOk else PgDanger
    val statusIcon = if (isReady) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline
    val statusTitle = if (isReady) {
        "Payload QR válido · Listo para simular"
    } else {
        analysis.jsonError ?: "No se detectó un token de enrolamiento válido"
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PgSurface),
        border = BorderStroke(1.dp, if (isReady) PgOk.copy(alpha = 0.35f) else PgDanger.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = statusBg,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = statusTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            AnalysisDetailRow(
                label = "Formato detectado",
                value = analysis.detectedFormatLabel
            )

            AnalysisDetailRow(
                label = "Token de enrolamiento",
                value = analysis.payload?.let {
                    "${maskToken(it.token)} (${it.token.length} car.)"
                } ?: "Faltante o menor a 4 caracteres"
            )

            if (analysis.adminComponent.isNotBlank()) {
                AnalysisDetailRow(
                    label = "Componente Device Admin",
                    value = if (analysis.componentMatchesExpected) {
                        "${analysis.adminComponent} (Coincide)"
                    } else {
                        "${analysis.adminComponent} (Esperado: $EXPECTED_ADMIN_COMPONENT)"
                    },
                    highlightWarn = !analysis.componentMatchesExpected
                )
            }

            if (analysis.downloadLocation.isNotBlank()) {
                AnalysisDetailRow(
                    label = "Ubicación APK en QR",
                    value = analysis.downloadLocation
                )
            }

            if (analysis.isValidJsonObject) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = if (analysis.hasChecksum) PgOkSoft else PgAccentSoft,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = if (analysis.hasChecksum) "Checksum incluido" else "Sin checksum APK",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (analysis.hasChecksum) PgOk else PgAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    if (analysis.leaveSystemAppsEnabled != null) {
                        Surface(
                            color = PgAccentSoft,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "Apps sistema: ${if (analysis.leaveSystemAppsEnabled) "Sí" else "No"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = PgAccent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalysisDetailRow(
    label: String,
    value: String,
    highlightWarn: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFamily,
            style = MaterialTheme.typography.bodySmall,
            color = if (highlightWarn) PgWarn else MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun analyzeQrInput(rawInput: String, enrollmentManager: EnrollmentManager): QrJsonAnalysis {
    val trimmed = rawInput.trim()
    val payload = enrollmentManager.parseQrPayload(trimmed)
    val looksLikeJson = trimmed.startsWith("{")
    var jsonError: String? = null
    val jsonObj = if (looksLikeJson) {
        runCatching { JSONObject(trimmed) }.onFailure {
            jsonError = "JSON con sintaxis inválida: ${it.localizedMessage ?: "revisa llaves y comillas"}"
        }.getOrNull()
    } else {
        null
    }

    val adminComponent = jsonObj
        ?.optString("android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME")
        .orEmpty()
    val downloadLocation = jsonObj
        ?.optString("android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION")
        .orEmpty()
    val checksum = jsonObj
        ?.optString("android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM")
        .orEmpty()
    val signatureChecksum = jsonObj
        ?.optString("android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM")
        .orEmpty()
    val leaveSystemApps = if (jsonObj?.has("android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED") == true) {
        jsonObj.optBoolean("android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED", true)
    } else {
        null
    }

    val formatLabel = when {
        payload?.isProvisioningDpcQr == true -> "QR Aprovisionamiento Android Enterprise (DPC)"
        jsonObj != null -> "JSON de enrolamiento directo"
        trimmed.contains("://") -> "URI de enrolamiento"
        trimmed.isNotBlank() -> "Token directo"
        else -> "Vacío"
    }

    return QrJsonAnalysis(
        payload = payload,
        isValidJsonObject = jsonObj != null,
        jsonError = jsonError,
        adminComponent = adminComponent,
        componentMatchesExpected = adminComponent == EXPECTED_ADMIN_COMPONENT,
        downloadLocation = downloadLocation,
        hasChecksum = checksum.isNotBlank() || signatureChecksum.isNotBlank(),
        leaveSystemAppsEnabled = leaveSystemApps,
        detectedFormatLabel = formatLabel
    )
}

private fun maskToken(token: String): String {
    val clean = token.trim()
    return if (clean.length <= 4) {
        "••••"
    } else {
        "••••${clean.takeLast(4)}"
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? {
    if (content.isBlank()) return null
    return runCatching {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 2
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
            }
        }
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }.getOrNull()
}

private fun buildDefaultProvisioningQrJson(): String {
    val extrasBundle = JSONObject().apply {
        put("com.mdmeu.agent.ENROLL_TOKEN", "REEMPLAZA_CON_TU_TOKEN")
        put("com.mdmeu.agent.SERVER_URL", EnrollmentManager.DEFAULT_SERVER_URL)
    }
    return JSONObject().apply {
        put("android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME", EXPECTED_ADMIN_COMPONENT)
        put(
            "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION",
            "${EnrollmentManager.DEFAULT_SERVER_URL}/downloads/app-debug.apk"
        )
        put("android.app.extra.PROVISIONING_SKIP_ENCRYPTION", true)
        put("android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED", true)
        put("android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE", extrasBundle)
        put(
            "android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM",
            "REEMPLAZA_CON_SIGNATURE_CHECKSUM_SHA256"
        )
    }.toString(2)
}
