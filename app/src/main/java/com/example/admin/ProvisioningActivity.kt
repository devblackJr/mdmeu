package com.example.admin

import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.core.EnrollmentManager
import com.example.core.EnrollmentResult
import com.example.core.MdmeuStore
import com.example.core.PolicyManager
import com.example.core.ReportWorker
import com.example.core.TimeLimitWorker
import com.example.kiosk.KioskActivity
import com.example.ui.theme.MdmeuTheme
import com.example.ui.theme.PgOk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProvisioningActivity : ComponentActivity() {

    private var enrollmentStatusMessage by mutableStateOf<String?>(null)
    private var isEnrolling by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MdmeuStore.ensureInitialized(this)
        val policy = PolicyManager(this)
        if (policy.isOwner()) {
            policy.enableAdbAlwaysActive(true)
            policy.applyBaseline()
            ReportWorker.schedule(this)
            TimeLimitWorker.schedule(this)
        }

        // If QR / Zero-Touch provisioning provided admin extras, auto-enroll with POST /api/v1/device/enroll
        val extras: PersistableBundle? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE,
                PersistableBundle::class.java
            )
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE)
        }
        val extraUrl = (extras?.getString("server_url") ?: extras?.getString("serverUrl"))
            ?.takeIf { it.isNotBlank() } ?: EnrollmentManager.DEFAULT_SERVER_URL
        val extraToken = extras?.getString("enrollment_token")
            ?: extras?.getString("enrollmentToken")
            ?: extras?.getString("token")

        if (!extraToken.isNullOrBlank()) {
            isEnrolling = true
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    EnrollmentManager(this@ProvisioningActivity).enrollDevice(
                        rawServerUrl = extraUrl,
                        rawToken = extraToken,
                        isQrEnrollment = true
                    )
                }
                isEnrolling = false
                enrollmentStatusMessage = when (res) {
                    is EnrollmentResult.Success -> res.message
                    is EnrollmentResult.Failure -> "Enrolamiento automático pendiente: ${res.message}"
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
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (isEnrolling) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "Vinculando dispositivo con el servidor…",
                                style = MaterialTheme.typography.titleMedium
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = "Aprovisionamiento completado",
                                tint = PgOk,
                                modifier = Modifier.size(64.dp)
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            Text(
                                text = "Dispositivo Aprovisionado",
                                style = MaterialTheme.typography.headlineMedium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = enrollmentStatusMessage
                                    ?: "mdmeu ha inicializado el entorno Device Owner y las políticas base están activas.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(28.dp))
                            Button(
                                onClick = {
                                    val kioskIntent = Intent(this@ProvisioningActivity, KioskActivity::class.java).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                    }
                                    startActivity(kioskIntent)
                                    finish()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("finish_provisioning_button")
                            ) {
                                Text("Ir al Inicio Gestionado")
                            }
                        }
                    }
                }
            }
        }
    }
}
