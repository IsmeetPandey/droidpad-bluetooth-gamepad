package com.ismeetpandey.droidpad.ui

import android.content.Context
import com.ismeetpandey.droidpad.hid.ControllerProfile

class PrefsStore(context: Context) {

    private val prefs = context.getSharedPreferences("droidpad_prefs", Context.MODE_PRIVATE)

    var profile: ControllerProfile
        get() = ControllerProfile.fromId(prefs.getString("profile", ControllerProfile.UNIVERSAL_XBOX.id))
        set(value) = prefs.edit().putString("profile", value.id).apply()

    var deadzonePercent: Int
        get() = prefs.getInt("deadzone_pct", 12).coerceIn(5, 30)
        set(value) = prefs.edit().putInt("deadzone_pct", value.coerceIn(5, 30)).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(value) = prefs.edit().putBoolean("haptics", value).apply()

    fun deadzoneFraction(): Float = deadzonePercent / 100f
}
