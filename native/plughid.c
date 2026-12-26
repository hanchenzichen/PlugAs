// SPDX-License-Identifier: GPL-3.0-only
/*
 * Leaves answers with the kernel for a computer that asks a keyboard, a touch screen or another such
 * device for a report instead of waiting for one. Kernels since Linux 6.12 want them in a structure, which
 * Kotlin can't hand over. Without an answer they keep the computer waiting for 2.5 seconds, and unplugging
 * in the middle of that can bring the phone down: the kernel then gives memory back that is still in use.
 *
 * Usage: plughid <device node> <number of the report> <its bytes in hex> [<number> <bytes>]...
 * Ends with 3 on older kernels, which answer with zeros by themselves. It opens nothing but the node.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <asm/ioctl.h>

/* From linux/usb/g_hid.h of Linux 6.12, which older headers don't have. */
struct answer { uint8_t report, ask_first; uint16_t length; uint8_t data[64], padding[4]; };
#define LEAVE_ANSWER _IOW('g', 0x42, struct answer)

static int digit(char c)
{
	if (c >= '0' && c <= '9') return c - '0';
	if (c >= 'a' && c <= 'f') return c - 'a' + 10;
	return -1;
}

int main(int argc, char **argv)
{
	int fd, i;

	if (argc < 4 || argc % 2) return 2;
	fd = open(argv[1], O_RDWR | O_NONBLOCK);
	if (fd < 0) { fprintf(stderr, "open: error %d\n", errno); return 1; }
	for (i = 2; i < argc; i += 2) {
		struct answer a;
		const char *hex = argv[i + 1];

		memset(&a, 0, sizeof(a));
		a.report = atoi(argv[i]);
		while (hex[0] && hex[1] && a.length < sizeof(a.data)) {
			int high = digit(hex[0]), low = digit(hex[1]);
			if (high < 0 || low < 0) return 2;
			a.data[a.length++] = high << 4 | low;
			hex += 2;
		}
		if (*hex || !a.length) return 2;
		if (ioctl(fd, LEAVE_ANSWER, &a) < 0) {
			if (errno == ENOTTY) return 3;
			fprintf(stderr, "answer %d: error %d\n", a.report, errno);
			return 1;
		}
	}
	return 0;
}
