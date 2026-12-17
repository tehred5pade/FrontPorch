package io.tehred5pade.frontporch.auto

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.info.Speed
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * Tracks the current vehicle speed and GPS position.
 *
 * Uses only platform APIs: the car's speed sensor when a [CarContext] is available, otherwise
 * Android's [LocationManager]. No Google Play services dependency is required.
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
    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            lastLat = location.latitude
            lastLon = location.longitude
            if (!hasCarSensorSpeed && location.hasSpeed()) {
                hasSpeedReading = true
                currentSpeedMph = (location.speed * 2.23694f).roundToInt()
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
            }.onFailure { error ->
                // No car sensor on this host (common for phone-projection hosts
                // without vehicle data) — GPS fallback below still applies.
                Log.w("CarSpeedTracker", "Car speed sensor unavailable", error)
            }
        }

        // 2. Run GPS/network updates only if location permission is granted.
        if (hasLocationPermission) {
            runCatching {
                val provider = if (ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    LocationManager.GPS_PROVIDER
                } else {
                    LocationManager.NETWORK_PROVIDER
                }
                locationManager?.requestLocationUpdates(
                    provider,
                    1_000L,
                    0f,
                    locationListener,
                    Looper.getMainLooper()
                )
            }.onFailure { error ->
                Log.w("CarSpeedTracker", "GPS location updates unavailable", error)
            }
        }
    }

    fun stop() {
        runCatching { locationManager?.removeUpdates(locationListener) }
    }
}
