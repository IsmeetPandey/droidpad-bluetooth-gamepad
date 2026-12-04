package com.ismeetpandey.droidpad.ui

import android.content.Context
import com.ismeetpandey.droidpad.hid.ControlLayout
import com.ismeetpandey.droidpad.hid.ControllerProfile
import com.ismeetpandey.droidpad.hid.GyroMode
import com.ismeetpandey.droidpad.hid.HidInputMode
import com.ismeetpandey.droidpad.hid.TransportMode
import com.ismeetpandey.droidpad.hid.WifiXInputProtocol

class PrefsStore(context: Context) {

    private val prefs = context.getSharedPreferences("droidpad_prefs", Context.MODE_PRIVATE)

    var profile: ControllerProfile
        get() = ControllerProfile.fromId(prefs.getString("profile", ControllerProfile.UNIVERSAL_XBOX.id))
        set(value) = prefs.edit().putString("profile", value.id).apply()

    var transportMode: TransportMode
        get() = TransportMode.fromId(prefs.getString("transport_mode", TransportMode.BLUETOOTH_HID.id))
        set(value) = prefs.edit().putString("transport_mode", value.id).apply()

    var controlLayout: ControlLayout
        get() = ControlLayout.fromId(prefs.getString("control_layout", ControlLayout.PRO_STANDARD.id))
        set(value) = prefs.edit().putString("control_layout", value.id).apply()

    var gyroMode: GyroMode
        get() = GyroMode.fromId(prefs.getString("gyro_mode", GyroMode.OFF.id))
        set(value) = prefs.edit().putString("gyro_mode", value.id).apply()

    var hidInputMode: HidInputMode
        get() = HidInputMode.fromId(prefs.getString("hid_input_mode", HidInputMode.GAMEPAD.id))
        set(value) = prefs.edit().putString("hid_input_mode", value.id).apply()

    var gyroSensitivityPercent: Int
        get() = prefs.getInt("gyro_sens_pct", 100).coerceIn(50, 200)
        set(value) = prefs.edit().putInt("gyro_sens_pct", value.coerceIn(50, 200)).apply()

    var deadzonePercent: Int
        get() = prefs.getInt("deadzone_pct", 12).coerceIn(5, 30)
        set(value) = prefs.edit().putInt("deadzone_pct", value.coerceIn(5, 30)).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(value) = prefs.edit().putBoolean("haptics", value).apply()

    var floatingSticksEnabled: Boolean
        get() = prefs.getBoolean("floating_sticks", true)
        set(value) = prefs.edit().putBoolean("floating_sticks", value).apply()

    var volumeTriggersEnabled: Boolean
        get() = prefs.getBoolean("volume_triggers", true)
        set(value) = prefs.edit().putBoolean("volume_triggers", value).apply()

    var rumbleEnabled: Boolean
        get() = prefs.getBoolean("rumble_enabled", true)
        set(value) = prefs.edit().putBoolean("rumble_enabled", value).apply()

    var instantLaunchEnabled: Boolean
        get() = prefs.getBoolean("instant_launch", false)
        set(value) = prefs.edit().putBoolean("instant_launch", value).apply()

    var gyroInvertY: Boolean
        get() = prefs.getBoolean("gyro_invert_y", false)
        set(value) = prefs.edit().putBoolean("gyro_invert_y", value).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", true)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    var orientationLocked: Boolean
        get() = prefs.getBoolean("orientation_locked", false)
        set(value) = prefs.edit().putBoolean("orientation_locked", value).apply()

    var lastBtAddress: String?
        get() = prefs.getString("last_bt_addr", null)
        set(value) = prefs.edit().putString("last_bt_addr", value).apply()

    var lastWifiIp: String?
        get() = prefs.getString("last_wifi_ip", null)
        set(value) = prefs.edit().putString("last_wifi_ip", value).apply()

    var lastWifiPort: Int
        get() = prefs.getInt("last_wifi_port", WifiXInputProtocol.DEFAULT_DATA_PORT)
        set(value) = prefs.edit().putInt("last_wifi_port", value.coerceIn(1, 65535)).apply()

    var lastWifiName: String?
        get() = prefs.getString("last_wifi_name", null)
        set(value) = prefs.edit().putString("last_wifi_name", value).apply()

    var spoofControllerNameEnabled: Boolean
        get() = prefs.getBoolean("spoof_bt_name", true)
        set(value) = prefs.edit().putBoolean("spoof_bt_name", value).apply()

    var savedOriginalBtName: String?
        get() = prefs.getString("saved_orig_bt_name", null)
        set(value) = prefs.edit().putString("saved_orig_bt_name", value).apply()

    var autoBestMetadataEnabled: Boolean
        get() = prefs.getBoolean("auto_best_metadata", true)
        set(value) = prefs.edit().putBoolean("auto_best_metadata", value).apply()

    var lastVerifiedBtSpoofName: String?
        get() = prefs.getString("last_verified_bt_name", null)
        set(value) = prefs.edit().putString("last_verified_bt_name", value).apply()

    fun effectiveProfile(): ControllerProfile =
        if (autoBestMetadataEnabled) ControllerProfile.UNIVERSAL_XBOX else profile

    fun deadzoneFraction(): Float = deadzonePercent / 100f
    fun gyroSensitivityFraction(): Float = gyroSensitivityPercent / 100f
}
