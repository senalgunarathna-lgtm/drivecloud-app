package com.drivecloud.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import com.drivecloud.app.ui.components.DcButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import com.drivecloud.app.ui.components.DcFilterChip as FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.data.Entry
import com.drivecloud.app.ui.DownloadDest
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Muted
import com.drivecloud.app.ui.theme.OnAccent
import com.drivecloud.app.ui.theme.SurfaceLow

/** Bottom sheet that asks where to save a file before downloading it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DownloadSheet(
    entry: Entry,
    defaultDest: DownloadDest,
    onDismiss: () -> Unit,
    onConfirm: (DownloadDest) -> Unit
) {
    var dest by remember { mutableStateOf(defaultDest) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SurfaceLow,
        contentColor = Bright
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                entry.name,
                style = MaterialTheme.typography.titleLarge,
                color = Bright,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text("${formatSize(entry.size)} · choose where to save", color = Muted, fontSize = 13.sp)

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DownloadDest.entries.forEach { d ->
                    FilterChip(
                        selected = dest == d,
                        onClick = { dest = d },
                        label = { Text(d.label) }
                    )
                }
            }

            Button(
                onClick = { onConfirm(dest) },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent)
            ) {
                Text("Download", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
        }
    }
}