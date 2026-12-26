// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

object LetGo {
    /** What tells the computer that nothing is pressed any more. */
    fun of(kind: DeviceKind): List<ByteArray> = when (kind) {
        DeviceKind.KEYBOARD, DeviceKind.SCANNER -> listOf(KeyboardReport.RELEASE)
        DeviceKind.MOUSE -> listOf(MouseReport.of(0), ConsumerKey.RELEASE)
        DeviceKind.GAMEPAD -> listOf(GamepadState().report())
        DeviceKind.TOUCHSCREEN -> listOf(TouchState.RELEASE)
        DeviceKind.PEN -> listOf(PenReport.AWAY, PenReport.NO_KEY)
        DeviceKind.WHEEL -> listOf(WheelState().report())
        DeviceKind.DIAL -> listOf(DialReport.RELEASE, MouseReport.of(0), ConsumerKey.RELEASE)
        DeviceKind.MIDI -> listOf(Midi.ALL_NOTES_OFF)
        else -> emptyList()
    }
}
