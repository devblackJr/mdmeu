package com.example.core

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Tasks
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object TelemetryCollector {

    @SuppressLint("HardwareIds")
    fun readDeviceSerial(context: Context): String {
        val serial = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Build.getSerial()
            } else {
                @Suppress("DEPRECATION")
                Build.SERIAL
            }
        }.getOrNull()?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }

        if (!serial.isNullOrBlank()) return serial

        return runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
    }

    fun readBatteryStatus(context: Context): Pair<Int, Boolean> {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val levelFromIntent = intent?.let {
            val rawLevel = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (rawLevel >= 0 && scale > 0) (rawLevel * 100) / scale else -1
        } ?: -1

        val bmCap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val level = when {
            bmCap in 0..100 -> bmCap
            levelFromIntent in 0..100 -> levelFromIntent
            else -> 100
        }

        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = bm?.isCharging == true ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        return level to isCharging
    }

    fun readVolumePercent(context: Context): Int {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0
        val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return ((current * 100) / max).coerceIn(0, 100)
    }

    fun readBrightnessLevel(context: Context): Int {
        return runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        }.getOrDefault(128).coerceIn(0, 255)
    }

    fun buildMetricsJson(
        context: Context,
        isDeviceOwner: Boolean,
        isForegroundSession: Boolean,
        isContinuousTracking: Boolean
    ): JSONObject {
        val appCtx = context.applicationContext
        return JSONObject().apply {
            put("serial", readDeviceSerial(appCtx))
            put("storage", readStorageMetrics())
            put("memory", readMemoryMetrics(appCtx))
            put("uptime_ms", SystemClock.elapsedRealtime())
            put("display", readDisplayMetrics(appCtx))
            put("installed_apps", readInstalledAppsSummary(appCtx))
            put("wifi", readWifiMetrics(appCtx))
            put("device_owner", isDeviceOwner)
            put("location", buildLocationBlock(appCtx, isForegroundSession, isContinuousTracking))
        }
    }

    private fun readStorageMetrics(): JSONObject {
        return runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.blockCountLong * stat.blockSizeLong
            val available = stat.availableBlocksLong * stat.blockSizeLong
            JSONObject().apply {
                put("total_bytes", total)
                put("available_bytes", available)
                put("used_bytes", (total - available).coerceAtLeast(0L))
            }
        }.getOrDefault(JSONObject())
    }

    private fun readMemoryMetrics(context: Context): JSONObject {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        return JSONObject().apply {
            put("total_bytes", info.totalMem)
            put("available_bytes", info.availMem)
            put("low_memory", info.lowMemory)
        }
    }

    private fun readDisplayMetrics(context: Context): JSONObject {
        val dm = context.resources.displayMetrics
        return JSONObject().apply {
            put("width_px", dm.widthPixels)
            put("height_px", dm.heightPixels)
            put("density_dpi", dm.densityDpi)
            put("density", dm.density.toDouble())
        }
    }

    private fun readInstalledAppsSummary(context: Context): JSONArray {
        val arr = JSONArray()
        val pm = context.packageManager
        val packages = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }
        }.getOrDefault(emptyList())

        for (pkg in packages) {
            val appInfo = pkg.applicationInfo ?: continue
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSystem && pkg.packageName != context.packageName) continue
            val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(pkg.packageName)
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkg.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkg.versionCode.toLong()
            }
            arr.put(JSONObject().apply {
                put("package_name", pkg.packageName)
                put("label", label)
                put("version_name", pkg.versionName ?: "")
                put("version_code", versionCode)
                put("is_system", isSystem)
            })
        }
        return arr
    }

    @SuppressLint("MissingPermission")
    private fun readWifiMetrics(context: Context): JSONObject {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val isWifiConnected = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

        var wifiInfo: WifiInfo? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wifiInfo = caps?.transportInfo as? WifiInfo
        }
        if (wifiInfo == null) {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            wifiInfo = runCatching { wm?.connectionInfo }.getOrNull()
        }

        val rawSsid = wifiInfo?.ssid?.trim('"') ?: ""
        val cleanSsid = if (rawSsid == "<unknown ssid>") "" else rawSsid

        return JSONObject().apply {
            put("connected", isWifiConnected)
            put("ssid", cleanSsid)
            put("rssi", wifiInfo?.rssi ?: -127)
            put("link_speed_mbps", wifiInfo?.linkSpeed ?: -1)
            put("frequency_mhz", wifiInfo?.frequency ?: -1)
        }
    }

    @SuppressLint("MissingPermission")
    fun buildLocationBlock(
        context: Context,
        isForegroundSession: Boolean,
        isContinuousTracking: Boolean
    ): JSONObject {
        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val backgroundGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            fineGranted || coarseGranted
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val gpsEnabled = runCatching { lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true }.getOrDefault(false)
        val networkEnabled = runCatching { lm?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true }.getOrDefault(false)
        val passiveEnabled = runCatching { lm?.isProviderEnabled(LocationManager.PASSIVE_PROVIDER) == true }.getOrDefault(false)
        val locationModeEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { lm?.isLocationEnabled == true }.getOrDefault(gpsEnabled || networkEnabled)
        } else {
            gpsEnabled || networkEnabled
        }

        val gmsStatus = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        }.getOrDefault(ConnectionResult.SERVICE_MISSING)
        val playServicesAvailable = gmsStatus == ConnectionResult.SUCCESS

        var bestLocation: Location? = null
        var errorMsg: String? = null

        if (!fineGranted && !coarseGranted) {
            errorMsg = "Permiso de ubicación no concedido"
        } else {
            if (playServicesAvailable) {
                bestLocation = runCatching {
                    val fused = LocationServices.getFusedLocationProviderClient(context)
                    val last = Tasks.await(fused.lastLocation, 2, TimeUnit.SECONDS)
                    if (last != null) {
                        last
                    } else {
                        val priority = if (fineGranted) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
                        Tasks.await(fused.getCurrentLocation(priority, null), 4, TimeUnit.SECONDS)
                    }
                }.getOrNull()
            }

            if (bestLocation == null && lm != null) {
                val providers = listOfNotNull(
                    if (fineGranted && gpsEnabled) LocationManager.GPS_PROVIDER else null,
                    if (networkEnabled) LocationManager.NETWORK_PROVIDER else null,
                    if (passiveEnabled) LocationManager.PASSIVE_PROVIDER else null
                )
                for (p in providers) {
                    val candidate = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
                    if (bestLocation == null || candidate.time > bestLocation.time) {
                        bestLocation = candidate
                    }
                }
            }

            if (bestLocation == null) {
                errorMsg = if (!locationModeEnabled) {
                    "Servicios de ubicación desactivados en ajustes"
                } else {
                    "Sin fijación GPS/Red disponible aún"
                }
            }
        }

        return JSONObject().apply {
            put("permissions", JSONObject().apply {
                put("fine_location", fineGranted)
                put("coarse_location", coarseGranted)
                put("background_location", backgroundGranted)
            })
            if (bestLocation != null) {
                put("latitude", bestLocation.latitude)
                put("longitude", bestLocation.longitude)
                put("accuracy", bestLocation.accuracy.toDouble())
                put("altitude", bestLocation.altitude)
                put("speed", bestLocation.speed.toDouble())
                put("bearing", bestLocation.bearing.toDouble())
                put("provider", bestLocation.provider ?: "unknown")
                put("timestamp_ms", bestLocation.time)
                put("error", JSONObject.NULL)
            } else {
                put("latitude", JSONObject.NULL)
                put("longitude", JSONObject.NULL)
                put("accuracy", JSONObject.NULL)
                put("altitude", JSONObject.NULL)
                put("speed", JSONObject.NULL)
                put("bearing", JSONObject.NULL)
                put("provider", JSONObject.NULL)
                put("timestamp_ms", JSONObject.NULL)
                put("error", errorMsg)
            }
            put("providers", JSONObject().apply {
                put("gps_enabled", gpsEnabled)
                put("network_enabled", networkEnabled)
                put("passive_enabled", passiveEnabled)
                put("fused_available", playServicesAvailable)
            })
            put("strategy", if (playServicesAvailable) "fused_and_location_manager" else "location_manager_only")
            put("play_services_status", if (playServicesAvailable) "available" else "unavailable($gmsStatus)")
            put("settings", JSONObject().apply {
                put("location_mode_enabled", locationModeEnabled)
            })
            put("foreground_session", isForegroundSession)
            put("continuous_tracking", isContinuousTracking)
        }
    }
}
