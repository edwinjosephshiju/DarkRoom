package com.example.canvas

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import com.example.ui.theme.CheckerDark
import com.example.ui.theme.CheckerLight

/**
 * Adreno 740 AGSL RuntimeShader for 120 fps GPU-accelerated transparency checkerboard rendering,
 * with clean Compose Canvas fallback on Android < 13.
 */
private const val CHECKERBOARD_AGSL =
  """
    uniform float2 uCellSize;
    uniform half4 uColorA;
    uniform half4 uColorB;

    half4 main(float2 fragCoord) {
        float2 cell = floor(fragCoord / uCellSize);
        float parity = mod(cell.x + cell.y, 2.0);
        return mix(uColorA, uColorB, half(parity));
    }
  """

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createCheckerShaderBrush(cellPx: Float): ShaderBrush {
  val shader =
    RuntimeShader(CHECKERBOARD_AGSL).apply {
      setFloatUniform("uCellSize", cellPx, cellPx)
      setFloatUniform("uColorA", 0.086f, 0.086f, 0.106f, 1.0f) // #16161B
      setFloatUniform("uColorB", 0.114f, 0.114f, 0.137f, 1.0f) // #1D1D23
    }
  return ShaderBrush(shader)
}

fun Modifier.figPinCheckerboardBackground(cellPx: Float = 24f): Modifier =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    val brush = createCheckerShaderBrush(cellPx)
    this.drawBehind { drawRect(brush = brush) }
  } else {
    this.drawBehind {
      drawRect(color = CheckerDark)
      val cols = (size.width / cellPx).toInt() + 1
      val rows = (size.height / cellPx).toInt() + 1
      for (r in 0 until rows) {
        for (c in 0 until cols) {
          if ((r + c) % 2 == 1) {
            drawRect(
              color = CheckerLight,
              topLeft = Offset(c * cellPx, r * cellPx),
              size = Size(cellPx, cellPx),
            )
          }
        }
      }
    }
  }
