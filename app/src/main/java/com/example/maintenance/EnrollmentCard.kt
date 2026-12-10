package com.example.maintenance

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.EnrollmentManager
import com.example.core.EnrollmentResult
import com.example.core.MdmeuUiState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PgAccent
import com.example.ui.theme.PgAccentSoft
import com.example.ui.theme.PgDanger
import com.example.ui.theme.PgLine
import com.example.ui.theme.PgOk
import com.example.ui.theme.PgOkSoft
import com.example.ui.theme.PgOnAccent
import com.example.ui.theme.PgSurface
import com.example.ui.theme.PgWarn
import com.example.ui.theme.PgWarnSoft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun EnrollmentCard(state: MdmeuUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enrollmentManager = remember { EnrollmentManager(context) }

    val record = state.enrollment
    var serverUrlInput by remember(record?.serverUrl) {
        mutableStateOf(record?.serverUrl ?: "")
    }
    var tokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var isEnrolling by remember { mutableStateOf(false) }
    var resultBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var showPolicyDialog by remember { mutableStateOf(false) }
    var showReenrollForm by remember(record) { mutableStateOf(record == null) }

    Card(
        colors = CardDefaults.cardColors(containerColor = PgSurface),
        border = BorderStroke(1.dp, if (record != null) PgOk.copy(alpha = 0.35f) else PgLine),
        shape = RoundedCornerShape(18.dp),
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
                        imageVector = if (record != null) Icons.Rounded.CloudDone else Icons.Rounded.CloudQueue,
                        contentDescription = null,
                        tint = if (record != null) PgOk else PgAccent,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Enrolamiento de Servidor", style = MaterialTheme.typography.titleMedium)
                }
                Surface(
                    color = if (record != null) PgOkSoft else PgAccentSoft,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EnhancedEncryption,
                            contentDescription = null,
                            tint = if (record != null) PgOk else PgAccent,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (record != null) "AES-256-GCM" else "Sin vincular",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (record != null) PgOk else PgAccent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (record != null && !showReenrollForm) {
                Surface(
                    color = PgAccentSoft,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Device ID: ${record.deviceId}",
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = PgAccent,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Servidor: ${record.serverUrl}",
                            fontFamily = JetBrainsMonoFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Política guardada: Revisión ${record.policyRevision} · Usos token: ${record.tokenUsageCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (record.tokenConsumed) {
                                "Tipo de token: Un solo uso heredado (consumido)"
                            } else {
                                "Tipo de token: Configuración permanente (reutilizable)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (record.tokenConsumed) PgWarn else PgOk
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showPolicyDialog = true },
                        modifier = Modifier.weight(1f).testTag("view_stored_policy_button")
                    ) {
                        Text("Ver Política")
                    }
                    OutlinedButton(
                        onClick = {
                            val ok = enrollmentManager.applyStoredPolicyIfPresent()
                            Toast.makeText(
                                context,
                                if (ok) "Última política válida reaplicada" else "Sin política válida guardada",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Reaplicar")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { showReenrollForm = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Re-enrolar con token")
                    }
                    TextButton(
                        onClick = {
                            enrollmentManager.clearEnrollment()
                            resultBanner = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = PgDanger,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Desvincular", color = PgDanger)
                    }
                }
            }

            if (showReenrollForm) {
                Text(
                    text = "Envía POST /api/v1/device/enroll para validar el token, recibir la credencial única y guardar la política (rev. 1+) en la bóveda cifrada.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = serverUrlInput,
                    onValueChange = { serverUrlInput = it },
                    label = { Text("URL del servidor MDM") },
                    placeholder = { Text("https://mdm.tu-dominio.com") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("enroll_server_url_input")
                )

                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = { Text("Token de configuración") },
                    placeholder = { Text("Token permanente o de un solo uso") },
                    singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(
                                imageVector = if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Mostrar u ocultar token"
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("enroll_token_input")
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (record != null) {
                        OutlinedButton(
                            onClick = { showReenrollForm = false },
                            modifier = Modifier.weight(0.7f).height(50.dp)
                        ) {
                            Text("Cancelar")
                        }
                    }
                    Button(
                        onClick = {
                            isEnrolling = true
                            resultBanner = null
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    enrollmentManager.enrollDevice(serverUrlInput, tokenInput)
                                }
                                isEnrolling = false
                                when (res) {
                                    is EnrollmentResult.Success -> {
                                        resultBanner = true to res.message
                                        tokenInput = ""
                                        showReenrollForm = false
                                    }
                                    is EnrollmentResult.Failure -> {
                                        resultBanner = false to res.message
                                    }
                                }
                            }
                        },
                        enabled = !isEnrolling,
                        modifier = Modifier
                            .weight(1.3f)
                            .height(50.dp)
                            .testTag("enroll_submit_button")
                    ) {
                        if (isEnrolling) {
                            CircularProgressIndicator(
                                color = PgOnAccent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Validando token…")
                        } else {
                            Text("Enrolar Dispositivo")
                        }
                    }
                }
            }

            if (resultBanner != null) {
                val (ok, msg) = resultBanner!!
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

    if (showPolicyDialog && record != null) {
        AlertDialog(
            onDismissRequest = { showPolicyDialog = false },
            title = { Text("Última política válida (Rev. ${record.policyRevision})") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = record.lastValidPolicyJson,
                        fontFamily = JetBrainsMonoFamily,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showPolicyDialog = false }) {
                    Text("Cerrar")
                }
            }
        )
    }
}
