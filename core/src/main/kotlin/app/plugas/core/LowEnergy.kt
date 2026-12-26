// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

/**
 * The same keyboard, mouse and gamepad for Bluetooth Low Energy, where a device is a table that the other
 * end reads and listens to. It is for phones that don't let apps be an ordinary Bluetooth keyboard.
 *
 * Everything in it can be reached over an encrypted connection only, so nobody types or listens
 * without having been paired, and pairing is confirmed on the phone.
 */
object LowEnergy {
    /** One line of the table. The numbers of [uuid] are the ones that Bluetooth gave out. */
    class Entry(
        val uuid: Int,
        val value: ByteArray = ByteArray(0),
        /** The other end can ask to be told when it changes. */
        val told: Boolean = false,
        val written: Boolean = false,
        /** Which report this is, and whether it goes to the computer or comes from there. */
        val report: Int = 0,
        val inward: Boolean = true,
    )

    class Service(val uuid: Int, val entries: List<Entry>)

    const val HID = 0x1812
    const val REPORT = 0x2A4D
    const val BATTERY_LEVEL = 0x2A19

    /** Says what the other end wants to be told. */
    const val SUBSCRIPTION = 0x2902

    /** Says which report an entry is. */
    const val REPORT_REFERENCE = 0x2908

    /** No single value may be longer. */
    const val LONGEST = 512

    /** As version 1.11 of the HID standard, for no country, and to be found again by itself. */
    private val INFORMATION = byteArrayOf(0x11, 0x01, 0, 0x02)

    /** The same numbers as over USB. */
    private val PRODUCT = byteArrayOf(0x02, 0x6B, 0x1D, 0x04, 0x01, 0x00, 0x08)

    fun services(battery: Int): List<Service> = listOf(
        Service(
            HID,
            listOf(
                Entry(0x2A4A, INFORMATION),
                Entry(0x2A4B, WirelessHid.DESCRIPTOR),
                // Only one language is spoken here, and this says which.
                Entry(0x2A4E, byteArrayOf(1), written = true),
                Entry(0x2A4C, written = true),
            ) + WirelessHid.released(WirelessHid.kinds).distinctBy { it.id }.map { Entry(REPORT, it.data, told = true, report = it.id) } +
                Entry(REPORT, byteArrayOf(0), written = true, report = WirelessHid.KEYBOARD_ID, inward = false),
        ),
        Service(0x180F, listOf(Entry(BATTERY_LEVEL, byteArrayOf(battery.coerceIn(0, 100).toByte()), told = true))),
        Service(0x180A, listOf(Entry(0x2A50, PRODUCT))),
    )

    /** What is left of [value] from [offset] on, or null if there is no such place. */
    fun from(value: ByteArray, offset: Int): ByteArray? = if (offset in 0..value.size) value.copyOfRange(offset, value.size) else null
}
