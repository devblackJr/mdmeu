package com.example.admin

import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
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
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.MdmeuStore
import com.example.ui.theme.MdmeuTheme
import com.example.ui.theme.PgAccentSoft

class GetProvisioningModeActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MdmeuStore.ensureInitialized(this)

        // If launched by Android Setup Wizard during QR/NFC/Zero-Touch provisioning,
        // automatically return PROVISIONING_MODE_FULLY_MANAGED_DEVICE when appropriate.
        val action = intent?.action
        if (action == DevicePolicyManager.ACTION_GET_PROVISIONING_MODE &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        ) {
            val allowedModes = intent.getIntegerArrayListExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES
            )
            val chosenMode = if (allowedModes == null ||
                allowedModes.contains(DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE)
            ) {
                DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE
            } else {
                DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE
            }
            val resultIntent = Intent().apply {
                putExtra(DevicePolicyManager.EXTRA_PROVISIONING_MODE, chosenMode)
            }
            setResult(RESULT_OK, resultIntent)
            MdmeuStore.addAudit(this, "Aprovisionamiento", "Modo seleccionado: Device Owner ($chosenMode)", true)
            finish()
            return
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
                        Surface(
                            color = PgAccentSoft,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.size(72.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AdminPanelSettings,
                                contentDescription = "Modo de aprovisionamiento",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                        Text(
                            text = "Modo de Aprovisionamiento",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Este dispositivo se configurará en modo totalmente gestionado (Device Owner) con mdmeu.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(
                            onClick = {
                                val res = Intent()
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    res.putExtra(
                                        DevicePolicyManager.EXTRA_PROVISIONING_MODE,
                                        DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE
                                    )
                                }
                                setResult(RESULT_OK, res)
                                finish()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("confirm_provisioning_mode_button")
                        ) {
                            Text("Confirmar Device Owner")
                        }
                    }
                }
            }
        }
    }
}
