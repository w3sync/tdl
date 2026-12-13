package com.tdl.android.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

@Composable
fun AccountScreen(vm: TdlViewModel) {
    val scrollState = rememberScrollState()
    var loginTab by remember { mutableIntStateOf(0) } // 0 = Phone, 1 = QR

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Telegram Account",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = { vm.refreshAuthStatus() }) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
            }
        }

        // Current Account Card
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Namespace: ${vm.settings.namespace}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                if (vm.authLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Checking session...")
                    }
                } else if (vm.authStatus.loggedIn && vm.authStatus.user != null) {
                    val u = vm.authStatus.user!!
                    Text(
                        listOf(u.firstName, u.lastName).filter { it.isNotBlank() }.joinToString(" ")
                            .ifBlank { u.username.ifBlank { "User ${u.id}" } },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    if (u.username.isNotBlank()) {
                        Text("@${u.username}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("ID: ${u.id} • Phone: ${u.phone}", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(onClick = { vm.logout() }) {
                        Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Log Out")
                    }
                } else {
                    Text("Not logged in", style = MaterialTheme.typography.titleMedium)
                    if (vm.authStatus.error.isNotBlank()) {
                        Text(
                            vm.authStatus.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Login Section
        if (!vm.authStatus.loggedIn) {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TabRow(selectedTabIndex = loginTab) {
                        Tab(selected = loginTab == 0, onClick = { loginTab = 0 }, text = { Text("Phone & Code") })
                        Tab(selected = loginTab == 1, onClick = { loginTab = 1 }, text = { Text("QR Code") })
                    }

                    val sess = vm.authSession
                    if (loginTab == 0) {
                        OutlinedTextField(
                            value = vm.phoneInput,
                            onValueChange = { vm.phoneInput = it },
                            label = { Text("Phone Number") },
                            placeholder = { Text("+12345678900") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { vm.startCodeLogin() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Send Login Code")
                        }

                        if (sess != null && sess.mode == "code") {
                            when (sess.state) {
                                "need_code" -> {
                                    OutlinedTextField(
                                        value = vm.codeInput,
                                        onValueChange = { vm.codeInput = it },
                                        label = { Text("Verification Code") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Button(onClick = { vm.submitCode() }, modifier = Modifier.fillMaxWidth()) {
                                        Text("Verify Code")
                                    }
                                }
                                "need_password" -> {
                                    OutlinedTextField(
                                        value = vm.passwordInput,
                                        onValueChange = { vm.passwordInput = it },
                                        label = { Text("2FA Password") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Button(onClick = { vm.submitPassword() }, modifier = Modifier.fillMaxWidth()) {
                                        Text("Submit 2FA Password")
                                    }
                                }
                                "starting" -> CircularProgressIndicator()
                                "error" -> Text(sess.error, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    } else {
                        Button(
                            onClick = { vm.startQrLogin() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.QrCode, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Generate QR Code")
                        }

                        if (sess != null && sess.mode == "qr") {
                            when (sess.state) {
                                "waiting_scan" -> {
                                    val bmp = remember(sess.qrUrl) { generateQrBitmap(sess.qrUrl, 512) }
                                    bmp?.let {
                                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                            Image(
                                                bitmap = it.asImageBitmap(),
                                                contentDescription = "Telegram QR Login",
                                                modifier = Modifier.size(220.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        "Scan in Telegram -> Settings -> Devices -> Link Desktop Device",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                "need_password" -> {
                                    OutlinedTextField(
                                        value = vm.passwordInput,
                                        onValueChange = { vm.passwordInput = it },
                                        label = { Text("2FA Password") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Button(onClick = { vm.submitPassword() }, modifier = Modifier.fillMaxWidth()) {
                                        Text("Submit 2FA Password")
                                    }
                                }
                                "starting" -> CircularProgressIndicator()
                                "error" -> Text(sess.error, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    vm.authMessage?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun generateQrBitmap(content: String, size: Int): Bitmap? {
    if (content.isBlank()) return null
    return runCatching {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        bmp
    }.getOrNull()
}
