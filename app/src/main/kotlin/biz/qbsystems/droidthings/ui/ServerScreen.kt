package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.Connection
import biz.qbsystems.droidthings.CrashReport
import biz.qbsystems.droidthings.FoundServer
import biz.qbsystems.droidthings.R
import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.discoverServers

@Composable
fun ServerScreen(
    address: ServerAddress?, connection: Connection, onConnect: (ServerAddress) -> Unit, modifier: Modifier = Modifier,
    crash: String? = null, onDismissCrash: () -> Unit = {},
) {
    val context = LocalContext.current
    val inspecting = LocalInspectionMode.current
    var found by remember { mutableStateOf(emptyList<FoundServer>()) }
    LaunchedEffect(Unit) { if (!inspecting) discoverServers(context).collect { found = it } }

    var host by rememberSaveable { mutableStateOf(address?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf((address?.port ?: ServerAddress.DEFAULT_PORT).toString()) }
    var tls by rememberSaveable { mutableStateOf(address?.tls ?: true) }
    var secret by rememberSaveable { mutableStateOf(address?.secret.orEmpty()) }
    val portNumber = port.toIntOrNull()?.takeIf { it in 1..65535 }

    Column(
        modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Your Mac", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleLarge)
        Status(connection)
        if (crash != null) CrashCard({ context.startActivity(CrashReport.shareIntent(crash)) }, onDismissCrash)

        if (found.isNotEmpty()) {
            Text("Found on this network", style = MaterialTheme.typography.titleSmall)
            for (server in found) {
                Surface(
                    onClick = {
                        host = server.address.host
                        port = server.address.port.toString()
                        tls = server.address.tls
                        onConnect(server.address.copy(secret = secret))
                    },
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_computer), null)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(server.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${server.address.host}:${server.address.port}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        Text("Address", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                host, { host = it.trim() }, Modifier.weight(1f),
                label = { Text("IP address or name") }, placeholder = { Text("192.168.1.20") },
                singleLine = true, shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            OutlinedTextField(
                port, { text -> port = text.filter(Char::isDigit).take(5) }, Modifier.width(104.dp),
                label = { Text("Port") }, isError = portNumber == null,
                singleLine = true, shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        Row(
            Modifier.fillMaxWidth().toggleable(tls, role = Role.Switch) { tls = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Secure connection (TLS)", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Must match Transport Layer Security in Draw Things.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(tls, null)
        }
        OutlinedTextField(
            secret, { secret = it }, Modifier.fillMaxWidth(),
            label = { Text("Shared secret (optional)") },
            singleLine = true, shape = MaterialTheme.shapes.medium,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(
            onClick = { onConnect(ServerAddress(host, checkNotNull(portNumber), tls, secret)) },
            enabled = host.isNotEmpty() && portNumber != null && connection != Connection.Connecting,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Connect") }

        Text("On the Mac", style = MaterialTheme.typography.titleSmall)
        Text(
            "In Draw Things, open the Advanced settings and turn on API Server. Set the protocol to gRPC, " +
                "the IP to 0.0.0.0, and turn on Model Browsing. Keep Draw Things open and the Mac awake.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun CrashCard(onShare: () -> Unit, onDismiss: () -> Unit) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
) {
    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp)) {
        Text("DroidThings closed unexpectedly", style = MaterialTheme.typography.bodyLarge)
        Text(
            "The report says what went wrong in the app. It has no prompts or images.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row {
            TextButton(onShare) { Text("Share report") }
            TextButton(onDismiss) { Text("Dismiss") }
        }
    }
}

@Composable
private fun Status(connection: Connection) {
    val (text, color) = when (connection) {
        Connection.NotSetUp -> return
        Connection.Connecting -> "Connecting" to MaterialTheme.colorScheme.surfaceContainer
        is Connection.Connected -> {
            val models = connection.info.catalog.models.size
            when {
                !connection.info.modelBrowsing -> "Connected. Model Browsing is off, so the model list is hidden."
                models == 1 -> "Connected. 1 model available."
                else -> "Connected. $models models available."
            } to MaterialTheme.colorScheme.surfaceContainer
        }
        is Connection.Failed -> connection.message to MaterialTheme.colorScheme.errorContainer
    }
    Surface(color = color, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (connection == Connection.Connecting) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
