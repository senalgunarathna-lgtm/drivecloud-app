package com.drivecloud.app.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.Spring
import com.drivecloud.app.ui.theme.AppBg
import com.drivecloud.app.ui.theme.Bright
import com.drivecloud.app.ui.theme.Look
import com.drivecloud.app.ui.theme.Muted

/** Segmented pill tabs. The white pill slides to the selected label. */
@Composable
fun PillTabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    val feel = rememberFeel()
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Look.colors.tile)
            .padding(4.dp)
    ) {
        val slot = maxWidth / labels.size
        val pillX by animateDpAsState(
            targetValue = slot * selected,
            animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
            label = "pillTab"
        )
        Box(
            Modifier
                .offset(x = pillX)
                .width(slot)
                .height(38.dp)
                .clip(shape)
                .background(Bright)
        )
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { index, text ->
                Box(
                    Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(shape)
                        .clickable {
                            if (index != selected) feel(Feel.TICK)
                            onSelect(index)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text,
                        color = if (index == selected) AppBg else Muted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
