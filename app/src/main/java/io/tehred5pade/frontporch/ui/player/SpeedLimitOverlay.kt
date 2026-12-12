package io.tehred5pade.frontporch.ui.player

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.tehred5pade.frontporch.auto.CarSpeedTracker
import io.tehred5pade.frontporch.auto.OsmSpeedLimitRepository
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

private val SpeedingRed = Color(0xFFFF5252)
private val SignRed = Color(0xFFD32F2F)

/**
 * Floating speed / speed-limit readout intended to sit on top of any player surface.
 *
 * Speed comes from the vehicle sensor when available, otherwise GPS. The OSM speed
 * limit is looked up for the current position and cached/throttled by
 * [OsmSpeedLimitRepository]. Nothing is rendered until a real speed sample arrives.
 */
@Composable
fun SpeedLimitOverlay(
    visible: Boolean,
    okHttpClient: OkHttpClient,
    modifier: Modifier = Modifier
) {
    if (!visible) return

    val appContext = LocalContext.current.applicationContext

    val hasPermission = remember(appContext) {
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    if (!hasPermission) return

    val tracker = remember(appContext) { CarSpeedTracker(appContext) }
    val speedLimitRepository = remember(okHttpClient) { OsmSpeedLimitRepository(okHttpClient) }

    var speedMph by remember { mutableIntStateOf(0) }
    var hasSpeed by remember { mutableStateOf(false) }
    var limitMph by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(tracker, speedLimitRepository) {
        tracker.start {}
        try {
            while (true) {
                speedMph = tracker.currentSpeedMph
                hasSpeed = tracker.hasSpeedReading
                if (tracker.lastLat != 0.0 || tracker.lastLon != 0.0) {
                    speedLimitRepository.getSpeedLimitMph(tracker.lastLat, tracker.lastLon)
                        ?.let { limitMph = it }
                }
                delay(1_000L)
            }
        } finally {
            tracker.stop()
        }
    }

    if (!hasSpeed) return

    val limit = limitMph
    val speeding = limit != null && speedMph > limit + 5
    val speedColor = if (speeding) SpeedingRed else Color.White

    Surface(
        color = Color.Black.copy(alpha = 0.66f),
        contentColor = Color.White,
        shape = RoundedCornerShape(percent = 50),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            // Speed-limit sign (white disc with red ring), mirroring a road sign.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .background(Color.White, CircleShape)
                    .border(3.dp, SignRed, CircleShape)
            ) {
                Text(
                    text = limit?.toString() ?: "--",
                    color = Color.Black,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = speedMph.toString(),
                    color = speedColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    maxLines = 1
                )
                Text(
                    text = "MPH",
                    color = speedColor.copy(alpha = 0.78f),
                    fontWeight = FontWeight.Medium,
                    fontSize = 9.sp,
                    maxLines = 1
                )
            }
        }
    }
}
