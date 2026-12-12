package com.drivecloud.app.ui.components

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivecloud.app.ui.theme.Accent
import com.drivecloud.app.ui.theme.Bright

/** Floating upload button that fans out into Photos, Videos and Files. */
@Composable
fun UploadFab(raised: Boolean, onUpload: (List<Uri>) -> Unit, onNewFolder: () -> Unit) {
    val bottom by animateDpAsState(
        targetValue = if (raised) 204.dp else 108.dp,
        animationSpec = spring(dampingRatio = 0.8f),
        label = "fabLift"
    )
    var open by remember { mutableStateOf(false) }
    val feel = rememberFeel()

    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        if (it.isNotEmpty()) onUpload(it)
    }
    val videos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        if (it.isNotEmpty()) onUpload(it)
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) onUpload(it)
    }

    BackHandler(enabled = open) { open = false }

    val corner by animateDpAsState(
        targetValue = if (open) 30.dp else 18.dp,
        animationSpec = spring(dampingRatio = 0.6f),
        label = "fabCorner"
    )
    val turn by animateFloatAsState(
        targetValue = if (open) 135f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 300f),
        label = "fabTurn"
    )

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = open, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xB3000000))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { open = false }
            )
        }

        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 20.dp, bottom = bottom),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FabChoice(open, 3, "New folder", Icons.Default.CreateNewFolder) {
                open = false
                onNewFolder()
            }
            FabChoice(open, 2, "Photos", Icons.Default.Image) {
                open = false
                photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            FabChoice(open, 1, "Videos", Icons.Default.Movie) {
                open = false
                videos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            }
            FabChoice(open, 0, "Files", Icons.AutoMirrored.Filled.InsertDriveFile) {
                open = false
                files.launch(arrayOf("*/*"))
            }

            Box(
                Modifier
                    .size(60.dp)
                    .barStyle(RoundedCornerShape(corner))
                    .clickable {
                        feel(Feel.CLICK)
                        open = !open
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = if (open) "Close upload menu" else "Upload",
                    tint = Bright,
                    modifier = Modifier.size(28.dp).graphicsLayer { rotationZ = turn }
                )
            }
        }
    }
}

/** One menu entry. [order] is its distance from the main button, so the nearest appears first. */
@Composable
private fun FabChoice(open: Boolean, order: Int, label: String, icon: ImageVector, onClick: () -> Unit) {
    val delay = motionMs(order * 50)
    val feel = rememberFeel()
    val duration = motionMs(220)
    val corner = TransformOrigin(1f, 1f)
    AnimatedVisibility(
        visible = open,
        enter = fadeIn(tween(duration, delay)) +
            slideInVertically(tween(duration, delay)) { it } +
            scaleIn(tween(duration, delay), initialScale = 0.6f, transformOrigin = corner),
        exit = fadeOut(tween(motionMs(120))) +
            slideOutVertically(tween(motionMs(120))) { it / 2 } +
            scaleOut(tween(motionMs(120)), targetScale = 0.6f, transformOrigin = corner)
    ) {
        Row(
            Modifier
                .barStyle(RoundedCornerShape(50))
                .clickable {
                    feel(Feel.CLICK)
                    onClick()
                }
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp).height(1.dp))
            Text(label, color = Bright, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
