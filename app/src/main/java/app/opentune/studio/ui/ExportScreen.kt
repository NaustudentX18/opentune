package app.opentune.studio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ExportScreen() {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Export", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
        Button(onClick = { /* TODO: export WAV */ }) { Text("Export WAV") }
        Button(onClick = { /* TODO: export MP3 */ }) { Text("Export MP3") }
        Button(onClick = { /* TODO: export M4A */ }) { Text("Export M4A") }
    }
}