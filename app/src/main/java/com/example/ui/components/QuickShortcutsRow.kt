package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircleFilled
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.MediaCategory
import com.example.model.SamplePreset
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElectricRed
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MusicBlue
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.SnapYellow
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmOrange

private data class ShortcutStyle(
    val icon: ImageVector,
    val gradient: List<Color>
)

private fun shortcutStyleFor(category: MediaCategory): ShortcutStyle = when (category) {
    MediaCategory.ALL -> ShortcutStyle(Icons.Rounded.Explore, listOf(SnapYellow, WarmOrange))
    MediaCategory.VIDEO -> ShortcutStyle(Icons.Rounded.PlayCircleFilled, listOf(ElectricRed, WarmOrange))
    MediaCategory.MUSIC -> ShortcutStyle(Icons.Rounded.MusicNote, listOf(MusicBlue, Color(0xFF2563EB)))
    MediaCategory.TRENDING -> ShortcutStyle(Icons.Rounded.LocalFireDepartment, listOf(WarmOrange, ElectricRed))
    MediaCategory.SHORTS -> ShortcutStyle(Icons.Rounded.Bolt, listOf(NeonPurple, Color(0xFFEC4899)))
    MediaCategory.LIVE -> ShortcutStyle(Icons.Rounded.Sensors, listOf(EmeraldSuccess, Color(0xFF059669)))
    MediaCategory.BOOKMARKS -> ShortcutStyle(Icons.Rounded.Bookmark, listOf(SnapYellow, Color(0xFFF59E0B)))
}

@Composable
fun QuickShortcutsAndPresets(
    selectedCategory: MediaCategory,
    samplePresets: List<SamplePreset>,
    onCategorySelected: (MediaCategory) -> Unit,
    onPresetClicked: (SamplePreset) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        // Circular Colorful Snaptube Category Shortcuts
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(MediaCategory.entries, key = { it.name }) { category ->
                val style = shortcutStyleFor(category)
                val isSelected = category == selectedCategory
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onCategorySelected(category) }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("shortcut_${category.name.lowercase()}")
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(style.gradient))
                            .then(
                                if (isSelected) {
                                    Modifier.border(2.5.dp, TextPrimary, CircleShape)
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = style.icon,
                            contentDescription = category.label,
                            tint = Color.White,
                            modifier = Modifier.size(25.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = category.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSelected) SnapYellow else TextSecondary,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Instant One-Click Sample Links Row for Fast Testing
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                Text(
                    text = "Quick Links:",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(end = 2.dp)
                )
            }
            items(samplePresets, key = { it.id }) { preset ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(CharcoalSurface)
                        .border(1.dp, SubtleBorder, RoundedCornerShape(20.dp))
                        .clickable { onPresetClicked(preset) }
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                        .testTag("sample_preset_${preset.id}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = "Sample link",
                        tint = SnapYellow,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
