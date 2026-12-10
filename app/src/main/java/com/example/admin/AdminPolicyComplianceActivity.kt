package com.example.admin

import android.app.admin.DevicePolicyManager
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.core.EncryptedVault
import com.example.core.EnrollmentManager
import com.example.core.EnrollmentResult
import com.example.core.MdmeuStore
import com.example.core.PolicyManager
import com.example.ui.theme.MdmeuTheme
import com.example.ui.theme.PgOk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AdminPolicyComplianceActivity : ComponentActivity() {

    private var isEnrolling by mutableStateOf(false)
    private var enrollmentSummary by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MdmeuStore.ensureInitialized(this)
        val policy = PolicyManager(this)
        if (policy.isOwner()) {
            policy.enableAdbAlwaysActive(true)
        }
        val applied = policy.applyBaseline()

        val extras: PersistableBundle? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE,
                PersistableBundle::class.java
            )
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE)
        }

        val (extraUrl, extraToken) = EnrollmentManager.extractExtrasFromPersistableBundle(extras)

        if (!extraToken.isNullOrBlank() && !EncryptedVault(this).isEnrolled()) {
            isEnrolling = true
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    EnrollmentManager(this@AdminPolicyComplianceActivity).enrollDevice(
                        rawServerUrl = extraUrl,
                        rawToken = extraToken,
                        isQrEnrollment = true
                    )
                }
                isEnrolling = false
                enrollmentSummary = when (res) {
                    is EnrollmentResult.Success -> res.message
                    is EnrollmentResult.Failure -> "Pendiente de conexión: ${res.message}"
                }
            }
        }

        setContent {
            MdmeuTheme {
                Scaffold(containerColor = MaterialTheme.colorScheme.background) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = "Cumplimiento de políticas",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Cumplimiento de Políticas",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = enrollmentSummary
                                ?: "mdmeu ha verificado la configuración de seguridad inicial del dispositivo.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                ComplianceRow("Controlador Device Owner", if (applied) "Verificado" else "Pendiente de activación")
                                ComplianceRow("Política base de permisos", "Auto-concesión gestionada")
                                ComplianceRow("ADB activo siempre", if (policy.isOwner()) "Configurado por QR" else "Pendiente")
                            }
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(
                            onClick = {
                                setResult(RESULT_OK)
                                finish()
                            },
                            enabled = !isEnrolling,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("compliance_continue_button")
                        ) {
                            if (isEnrolling) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Enrolando dispositivo…")
                            } else {
                                Text("Continuar")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComplianceRow(title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = PgOk,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
