package com.openminis.app.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import com.openminis.app.data.UsageCost

/** [T-usage-cost] Kart üstü tek satır: "Tahmini maliyet ≈ $X · N fiyatsız model". */
@Composable
internal fun UsageCostLine(usd: Double, unpricedModels: Int, modifier: Modifier = Modifier) {
    Text(
        text = "Tahmini maliyet ≈ " + UsageCost.formatUsd(usd) +
            (if (unpricedModels > 0) " · $unpricedModels fiyatsız model" else ""),
        style = MaterialTheme.typography.bodySmall,
        fontSize = 12.sp,
        modifier = modifier,
    )
}
