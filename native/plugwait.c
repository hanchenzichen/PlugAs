// SPDX-License-Identifier: GPL-3.0-only
/*
 * Waits until the kernel has news about a USB device of ours, so that nobody has to wait by reading.
 *
 * Whoever sits in a read of the control file of FunctionFS keeps a lock of the kernel. Taking the device
 * away needs the same lock: both wait for each other, and nothing on the phone can change USB any more.
 * Looking with poll() keeps no lock, and that is what Kotlin can't do.
 *
 * Usage: plugwait <control file>
 * Writes one byte when there is something to read, and looks again after one byte on its input. It ends
 * when its input does. It reads nothing of the device, opens nothing else and starts nothing.
 */
#include <stdio.h>
#include <stdlib.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <poll.h>

int main(int argc, char **argv)
{
	struct pollfd on[2];
	char byte;

	if (argc != 2) return 2;
	on[0].fd = open(argv[1], O_RDONLY | O_NONBLOCK);
	on[0].events = POLLIN;
	on[1].fd = 0;
	on[1].events = POLLIN;
	if (on[0].fd < 0) return 1;
	for (;;) {
		on[0].revents = on[1].revents = 0;
		if (poll(on, 2, -1) < 0) {
			if (errno == EINTR) continue;
			return 1;
		}
		/* Nothing is said here before we have, so this is the end. */
		if (on[1].revents) return 0;
		if (on[0].revents & (POLLERR | POLLHUP | POLLNVAL)) return 1;
		if (!(on[0].revents & POLLIN)) continue;
		if (write(1, "!", 1) != 1 || read(0, &byte, 1) != 1) return 0;
	}
}
