package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.PinAuthManager
import com.example.core.PinVerifyResult
import com.example.ui.theme.PgAccent
import com.example.ui.theme.PgAccentSoft
import com.example.ui.theme.PgDanger
import com.example.ui.theme.PgDot
import com.example.ui.theme.PgKeyBg

@Composable
fun PinPadScreen(
    isSetupMode: Boolean,
    pinAuthManager: PinAuthManager,
    onAuthenticated: () -> Unit,
    onCancel: () -> Unit
) {
    BackHandler { onCancel() }

    var enteredPin by remember { mutableStateOf("") }
    var firstStepPin by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val targetLength = 4
    val title = when {
        !isSetupMode -> "PIN de Administrador"
        firstStepPin == null -> "Crear PIN de Administrador"
        else -> "Confirmar PIN"
    }
    val subtitle = when {
        !isSetupMode -> "Ingresa el PIN de 4 dígitos para acceder a la consola MDM."
        firstStepPin == null -> "Elige un PIN numérico de 4 dígitos para proteger las políticas."
        else -> "Vuelve a ingresar el PIN para confirmarlo."
    }

    fun handleDigit(digit: String) {
        if (enteredPin.length >= targetLength) return
        errorMessage = null
        val updated = enteredPin + digit
        enteredPin = updated
        if (updated.length == targetLength) {
            if (isSetupMode) {
                if (firstStepPin == null) {
                    firstStepPin = updated
                    enteredPin = ""
                } else if (firstStepPin == updated) {
                    if (pinAuthManager.configurePin(updated)) {
                        onAuthenticated()
                    } else {
                        errorMessage = "No se pudo guardar el PIN."
                        enteredPin = ""
                        firstStepPin = null
                    }
                } else {
                    errorMessage = "Los PIN no coinciden. Inténtalo de nuevo."
                    enteredPin = ""
                    firstStepPin = null
                }
            } else {
                when (val result = pinAuthManager.verifyPin(updated)) {
                    PinVerifyResult.Success -> onAuthenticated()
                    is PinVerifyResult.Invalid -> {
                        errorMessage = "PIN incorrecto (${result.remainingAttempts} intentos restantes)"
                        enteredPin = ""
                    }
                    is PinVerifyResult.LockedOut -> {
                        errorMessage = "Bloqueado temporalmente (${result.secondsRemaining}s)"
                        enteredPin = ""
                    }
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("pin_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Volver"
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(PgAccentSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = PgAccent,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))
            Text(text = title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 320.dp)
            )

            Spacer(modifier = Modifier.height(28.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(targetLength) { index ->
                    val filled = index < enteredPin.length
                    val dotColor by animateColorAsState(
                        targetValue = if (filled) PgAccent else PgDot,
                        label = "pinDot"
                    )
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = errorMessage ?: " ",
                style = MaterialTheme.typography.bodySmall,
                color = PgDanger,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.weight(1f))

            Column(
                modifier = Modifier.widthIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("", "0", "DEL")
                )
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        row.forEach { key ->
                            when (key) {
                                "" -> Spacer(modifier = Modifier.weight(1f).height(64.dp))
                                "DEL" -> {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(64.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(PgKeyBg)
                                            .clickable {
                                                if (enteredPin.isNotEmpty()) {
                                                    enteredPin = enteredPin.dropLast(1)
                                                }
                                            }
                                            .testTag("pin_key_backspace"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                                            contentDescription = "Borrar dígito",
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                                else -> {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(64.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(PgKeyBg)
                                            .clickable { handleDigit(key) }
                                            .testTag("pin_key_$key"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = key,
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
