// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.util.concurrent.BlockingQueue
import java.util.concurrent.TimeUnit

/** Presses Caps Lock and waits for its light, which only the computer switches. */
object DelayTest {
    private const val SECONDS = 10L

    /**
     * [lights] gets the time, in nanoseconds, of every change of the light. Typing has to wait while
     * this runs, so it ends after a few seconds whatever happens. Caps Lock ends as it was.
     */
    fun run(presses: Int, lights: BlockingQueue<Long>, send: (ByteArray) -> Unit): Delay {
        val press = KeyboardReport.press(0, Key.CAPS_LOCK)
        val out = ArrayList<Int>()
        val end = System.nanoTime() + SECONDS * 1_000_000_000L
        var pressed = 0
        while (pressed < presses && System.nanoTime() - end < 0) {
            lights.clear()
            val start = System.nanoTime()
            send(press)
            val answer = lights.poll(1, TimeUnit.SECONDS)
            send(KeyboardReport.RELEASE)
            pressed++
            // No light: a phone or a game console, for example. Trying on would tell nothing.
            if (answer == null) break
            out.add(((answer - start) / 1000).toInt())
            // Uneven pauses, so that the presses don't fall into step with the computer's polling.
            Thread.sleep(15L + pressed * 7 % 20)
        }
        if (pressed % 2 == 1) {
            send(press)
            send(KeyboardReport.RELEASE)
        }
        return Delay(out)
    }
}
