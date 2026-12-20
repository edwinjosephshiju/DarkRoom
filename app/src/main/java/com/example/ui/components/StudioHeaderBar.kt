package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.model.ExecutionBackend
import com.example.ui.StudioTab
import com.example.ui.theme.FigmaBlue
import com.example.ui.theme.GpuAmber
import com.example.ui.theme.NpuEmerald
import com.example.ui.theme.StudioBorderStrong
import com.example.ui.theme.StudioCardBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary

@Composable
fun StudioHeaderBar(
  activeTab: StudioTab,
  backend: ExecutionBackend,
  anyNpuModelReady: Boolean,
  onSelectTab: (StudioTab) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .background(StudioSurface)
        .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.weight(1f),
      ) {
        Image(
          painter = painterResource(R.drawable.ic_figpin_foreground_1797581086287),
          contentDescription = "DarkRoom Logo",
          modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)),
        )
        Column {
          Text(
            text = "DarkRoom",
            style = MaterialTheme.typography.titleMedium,
            color = StudioTextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "Snapdragon NPU Layer Studio",
            style = MaterialTheme.typography.bodySmall,
            color = StudioTextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      val badgeColor =
        when {
          backend == ExecutionBackend.QNN_NPU && anyNpuModelReady -> NpuEmerald
          backend == ExecutionBackend.QNN_GPU -> GpuAmber
          backend == ExecutionBackend.QNN_NPU -> FigmaBlue
          else -> StudioTextSecondary
        }
      Surface(
        color = StudioSurfaceElevated,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
        modifier =
          Modifier.clickable(role = Role.Button) { onSelectTab(StudioTab.ENGINE) }
            .testTag("hardware_status_pill"),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(badgeColor))
          Text(
            text = backend.shortBadge,
            style = MaterialTheme.typography.labelSmall,
            color = StudioTextPrimary,
          )
        }
      }
    }

    // Figma-styled 3-Tab Switcher
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(Color(0xFF111115))
          .border(1.dp, StudioCardBorder, RoundedCornerShape(10.dp))
          .padding(4.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      StudioTab.entries.forEach { tab ->
        val selected = tab == activeTab
        val icon =
          when (tab) {
            StudioTab.WORKSPACE -> Icons.Filled.Layers
            StudioTab.CANVAS -> Icons.Filled.Brush
            StudioTab.ENGINE -> Icons.Filled.Terminal
          }
        Surface(
          modifier =
            Modifier.weight(1f)
              .height(48.dp)
              .clip(RoundedCornerShape(8.dp))
              .clickable(role = Role.Tab) { onSelectTab(tab) }
              .testTag("tab_${tab.name.lowercase()}"),
          color = if (selected) FigmaBlue else Color.Transparent,
          shape = RoundedCornerShape(8.dp),
          border = if (selected) null else BorderStroke(0.dp, Color.Transparent),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = icon,
              contentDescription = tab.title,
              tint = if (selected) Color.White else StudioTextSecondary,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = tab.title,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              color = if (selected) Color.White else StudioTextSecondary,
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}
