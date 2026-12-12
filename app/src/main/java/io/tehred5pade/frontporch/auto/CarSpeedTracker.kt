package io.tehred5pade.frontporch.auto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.info.Speed
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlin.math.roundToInt

/**
 * Tracks the current vehicle speed and GPS position.
 *
 * Works with any [Context]: when a car app [CarContext] is available the vehicle speed
 * sensor is preferred, otherwise speed falls back to the GPS fix. The Compose player
 * overlay uses a normal Activity context, so this can no longer require a CarContext.
 */
class CarSpeedTracker(private val context: Context) {

    @Volatile var currentSpeedMph: Int = 0
        private set

    /** True once at least one real speed sample (car sensor or GPS) has arrived. */
    @Volatile var hasSpeedReading: Boolean = false
        private set

    @Volatile var lastLat: Double = 0.0
        private set

    @Volatile var lastLon: Double = 0.0
        private set

    val hasLocationPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private var hasCarSensorSpeed = false
    private val fusedClient = LocationServices.getFusedLocationProviderClient(context)

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            lastLat = loc.latitude
            lastLon = loc.longitude
            if (!hasCarSensorSpeed && loc.hasSpeed()) {
                hasSpeedReading = true
                currentSpeedMph = (loc.speed * 2.23694f).roundToInt()
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(onSpeedUpdated: () -> Unit) {
        // 1. Try the vehicle speed sensor first (requires com.google.android.gms.permission.CAR_SPEED
        //    and a car app host). A plain Activity context has no car service, so only attempt
        //    this when running inside a car app session.
        val carContext = context as? CarContext
        if (carContext != null) {
            runCatching {
                val carInfo = carContext.getCarService(CarHardwareManager::class.java).carInfo
                carInfo.addSpeedListener(ContextCompat.getMainExecutor(carContext)) { speed: Speed ->
                    val raw = speed.displaySpeedMetersPerSecond
                    if (raw.status == CarValue.STATUS_SUCCESS && raw.value != null) {
                        hasCarSensorSpeed = true
                        hasSpeedReading = true
                        currentSpeedMph = (raw.value!! * 2.23694f).roundToInt()
                        onSpeedUpdated()
                    }
                }
            }
        }

        // 2. Run GPS updates only if location permission is granted
        if (hasLocationPermission) {
            runCatching {
                val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L)
                    .setMinUpdateIntervalMillis(500L)
                    .build()

                fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
            }
        }
    }

    fun stop() {
        runCatching {
            fusedClient.removeLocationUpdates(locationCallback)
        }
    }
}
