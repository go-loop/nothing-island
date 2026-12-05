package com.nothingisland.app

/**
 * Parsing for what a Bluetooth headset can tell us over the standard Hands-Free Profile.
 *
 * Android has no public "get this headset's battery" call (BluetoothDevice.getBatteryLevel is
 * hidden). The one supported route is the broadcast Android sends when a headset issues a
 * vendor-specific AT command that an app has registered for: BluetoothHeadset
 * .ACTION_VENDOR_SPECIFIC_HEADSET_EVENT. Most headsets that report a battery at all do so with
 * Apple's `+IPHONEACCEV` accessory command, which is documented and widely implemented:
 *
 *   +IPHONEACCEV=<pairs>,<key1>,<value1>,<key2>,<value2>...
 *   key 1 = battery level, value 0..9 (0 = ~10 %, 9 = 100 %)
 *   key 2 = dock state
 *
 * Whether a given headset (including the Sony WH-CH720N) sends it is up to the headset, which is
 * why the island shows a battery figure only when one actually arrives.
 */
internal object HeadphoneParsing {
    const val APPLE_COMPANY_ID = 76
    const val IPHONEACCEV = "+IPHONEACCEV"

    /** The `Object[]` of AT arguments Android delivers: Integers for numbers, Strings otherwise. */
    fun batteryFromIphoneAccev(command: String?, args: List<Any?>?): Int? {
        if (command == null || !command.equals(IPHONEACCEV, ignoreCase = true) || args.isNullOrEmpty()) return null
        val numbers = args.map { asInt(it) ?: return null }
        val pairs = numbers[0]
        if (pairs <= 0 || numbers.size < 1 + pairs * 2) return null
        for (i in 0 until pairs) {
            val key = numbers[1 + i * 2]
            val value = numbers[2 + i * 2]
            if (key == 1) {
                if (value !in 0..9) return null
                return (value + 1) * 10
            }
        }
        return null
    }

    private fun asInt(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> value.toInt()
        is Number -> value.toInt()
        is String -> value.trim().toIntOrNull()
        else -> null
    }

    /** True for Sony's naming, e.g. "WH-CH720N", "WH-1000XM5", "LinkBuds S". Only used to pick a label, never to enable behaviour. */
    fun looksLikeSony(name: String): Boolean {
        val n = name.uppercase()
        return n.startsWith("WH-") || n.startsWith("WF-") || n.startsWith("LINKBUDS") || n.contains("SONY")
    }
}
