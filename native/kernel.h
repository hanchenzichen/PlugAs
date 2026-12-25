/* SPDX-License-Identifier: GPL-3.0-only */
/* Two calls the way that every kernel knows. nolibc takes ones that 32 bit phones before Linux 5.1 don't have. */
#include <poll.h>
#include <time.h>
#include <asm/unistd.h>

static int wait_for(struct pollfd *p, int count, int millis)
{
	long r;
#ifdef __NR_poll
	r = my_syscall3(__NR_poll, p, count, millis);
#else
	struct __kernel_old_timespec t = { millis / 1000, millis % 1000 * 1000000 };

	r = my_syscall5(__NR_ppoll, p, count, millis < 0 ? 0 : &t, 0, 0);
#endif
	if (r < 0) { errno = -r; return -1; }
	return r;
}

/* Milliseconds since some moment. */
static __attribute__((unused)) long long now(void)
{
	struct __kernel_old_timespec t = { 0, 0 };

	my_syscall2(__NR_clock_gettime, 1, &t);
	return t.tv_sec * 1000LL + t.tv_nsec / 1000000;
}
