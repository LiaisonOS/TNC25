package com.liaisonos.tnc25

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * TNC25 control panel: start/stop the TNC (foreground service with the
 * KISS/TCP server on 127.0.0.1:8001), pick the speed, watch the frames.
 * Audio is internal loopback until phase 4 (DigiRig Lite).
 */
class MainActivity : ComponentActivity() {

    private val accent = Color(0xFFA3E635)   // Mesh25 neon lime
    private val bg = Color(0xFF14161A)       // Mesh25 deep dark
    private val dim = Color(0xFF8A9099)      // Mesh25 dim text

    private val askNotif =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val askMic =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startTnc()
            else TncService.start(this)        // no mic -> TNC runs in loopback
        }

    companion object {
        private const val ACTION_USB = "com.liaisonos.tnc25.USB_PERMISSION"
    }

    /** USB grant lands here; either way, start the TNC (it falls back to loopback). */
    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == ACTION_USB) TncService.start(this@MainActivity)
        }
    }

    /** Start the TNC, collecting mic + USB permissions first when needed. */
    private fun startTnc() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
            return                       // continues in askMic after the dialog
        }
        val dev = Cm108Ptt.findDevice(this)
        val um = getSystemService(Context.USB_SERVICE) as UsbManager
        if (dev != null && !um.hasPermission(dev)) {
            val pi = PendingIntent.getBroadcast(
                this, 0, Intent(ACTION_USB).setPackage(packageName),
                PendingIntent.FLAG_MUTABLE
            )
            um.requestPermission(dev, pi)
            return                       // continues in usbReceiver after the dialog
        }
        TncService.start(this)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbReceiver, IntentFilter(ACTION_USB), RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbReceiver, IntentFilter(ACTION_USB))
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = accent, background = bg)) {
                Screen()
            }
        }
    }

    @Composable
    private fun Screen() {
        val running by Tnc.running.collectAsState()
        val clients by Tnc.clients.collectAsState()
        val baud by Tnc.baud.collectAsState()
        val log by Tnc.log.collectAsState()
        val audioMode by Tnc.audioMode.collectAsState()
        val rxLevel by Tnc.rxLevel.collectAsState()
        val listState = rememberLazyListState()

        Column(Modifier.fillMaxSize().background(bg).padding(16.dp)) {
            Text("TNC25", color = accent, fontSize = 26.sp)
            Text(
                if (running) "KISS 127.0.0.1:${Tnc.PORT}  -  $baud bd  -  " +
                             "$clients client${if (clients == 1) "" else "s"}  -  $audioMode"
                else "stopped",
                color = if (running) Color(0xFF4ADE80) else dim,
                fontSize = 13.sp
            )
            if (running && audioMode.startsWith("USB")) {
                Spacer(Modifier.height(6.dp))
                // RX audio level: the direwolf-console-style meter for setting
                // the radio's volume into the DigiRig.
                Row(Modifier.fillMaxWidth().height(8.dp).background(Color(0xFF22262C))) {
                    Spacer(
                        Modifier.fillMaxWidth(rxLevel / 100f).height(8.dp).background(
                            if (rxLevel > 90) Color(0xFFEF4444) else accent
                        )
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(300, 1200, 9600).forEach { b ->
                    FilterChip(
                        selected = baud == b,
                        onClick = { Tnc.setBaud(b) },
                        label = { Text("$b") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent,
                            selectedLabelColor = Color.Black
                        )
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (running) TncService.stop(this@MainActivity)
                        else startTnc()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (running) Color(0xFF7F1D1D) else accent,
                        contentColor = if (running) Color.White else Color.Black
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (running) "Stop TNC" else "Start TNC")
                }
                OutlinedButton(
                    onClick = { Tnc.selfTest() },
                    enabled = !running,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Self-test", color = if (running) dim else accent)
                }
            }
            Spacer(Modifier.height(12.dp))

            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(log) { line ->
                    Text(
                        line,
                        color = when {
                            line.startsWith("TX") -> accent
                            line.startsWith("RX") -> Color(0xFF4ADE80)
                            else -> Color(0xFFDBE0E6)
                        },
                        fontSize = 12.sp, fontFamily = FontFamily.Monospace
                    )
                }
            }
            LaunchedEffect(log.size) {
                if (log.isNotEmpty()) listState.animateScrollToItem(log.size - 1)
            }
        }
    }
}
