package com.calt.focus.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.data.Destination
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated

/**
 * Full 3×4 2D navigation matrix triggered directly by pressing & dragging on the screen's Contour heading.
 * Glide your finger onto any of the 12 tiles and release to jump straight there — or tap any tile.
 */
@Composable
fun NavMatrixOverlay(
    visible: Boolean,
    destinations: List<Destination>,
    currentDestination: Destination,
    hoveredIndex: Int,
    interactiveTap: Boolean,
    iconFor: (Destination) -> ImageVector,
    onGridBounds: (Rect) -> Unit,
    onSelect: (Destination) -> Unit,
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.93f),
        exit = fadeOut() + scaleOut(targetScale = 0.93f),
    ) {
        val activeDest = destinations.getOrNull(hoveredIndex)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .then(
                    if (interactiveTap) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp))
                    .background(SurfaceCard.copy(alpha = 0.97f))
                    .border(
                        width = 1.dp,
                        color = if (activeDest != null) FocusTeal.copy(alpha = 0.55f) else FocusLine,
                        shape = RoundedCornerShape(30.dp),
                    )
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = activeDest?.label?.uppercase() ?: "JUMP TO",
                        color = if (activeDest != null) LimeAccent else MutedText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.6.sp,
                    )
                    Text(
                        text = activeDest?.section?.uppercase() ?: "3 × 4 MATRIX",
                        color = MutedText,
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                    )
                }

                // 3 columns × 4 rows grid — tracks root bounds for pixel-accurate drag-to-select
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coords -> onGridBounds(coords.boundsInRoot()) },
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val cols = 3
                    val rows = (destinations.size + cols - 1) / cols
                    for (r in 0 until rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            for (c in 0 until cols) {
                                val idx = r * cols + c
                                if (idx < destinations.size) {
                                    val dest = destinations[idx]
                                    val isHovered = idx == hoveredIndex
                                    val isCurrent = dest == currentDestination
                                    val scale by animateFloatAsState(
                                        targetValue = if (isHovered) 1.06f else 1.0f,
                                        label = "tile_scale",
                                    )
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(84.dp)
                                            .scale(scale)
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(
                                                when {
                                                    isHovered -> FocusTeal.copy(alpha = 0.28f)
                                                    isCurrent -> SurfaceElevated
                                                    else -> SurfaceElevated.copy(alpha = 0.55f)
                                                },
                                            )
                                            .border(
                                                width = if (isHovered) 1.5.dp else 1.dp,
                                                color = when {
                                                    isHovered -> FocusTeal
                                                    isCurrent -> LimeAccent.copy(alpha = 0.45f)
                                                    else -> FocusLine
                                                },
                                                shape = RoundedCornerShape(20.dp),
                                            )
                                            .then(
                                                if (interactiveTap) {
                                                    Modifier.clickable { onSelect(dest) }
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .padding(horizontal = 6.dp, vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (isHovered) FocusTeal.copy(alpha = 0.32f)
                                                    else Color.Transparent,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = iconFor(dest),
                                                contentDescription = dest.label,
                                                tint = when {
                                                    isHovered -> LimeAccent
                                                    isCurrent -> LimeAccent
                                                    else -> PaperNote
                                                },
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = dest.label,
                                            color = if (isHovered || isCurrent) PaperNote else PaperNote.copy(alpha = 0.85f),
                                            fontSize = 12.sp,
                                            fontWeight = if (isHovered || isCurrent) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                Text(
                    text = if (interactiveTap) "Tap any page · Tap outside to close"
                    else "Glide onto any tile · Release to open",
                    color = MutedText,
                    fontSize = 11.sp,
                )
            }
        }
    }
}
