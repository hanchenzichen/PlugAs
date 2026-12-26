// SPDX-License-Identifier: GPL-3.0-only
/*
 * The wire of the wireless screen. The app has no right to use a network, and root must not read what a
 * stranger sends. So this program opens the two connections to the one computer, gives up every right
 * it has, and from then on only carries bytes that it doesn't look at.
 *
 * Usage: plugscreen <name of the Wi-Fi Direct interface> <address of the computer, or - to look it up>
 *                   <port at the computer> <our port for the picture>
 *
 *        plugscreen <interface> <address> <port> back <last words, as hexadecimal numbers>
 *                   The way back for fingers: carries input to the computer, and nothing it says to anybody.
 *                   When the input ends, for whatever reason, the last words are sent, so that no finger stays down.
 *
 * It never waits for a connection from outside: it calls the computer, and for the picture it takes
 * packets from that one address on that one interface. Input goes to the computer as it is. Output
 * comes in blocks: a letter, three bytes of length, highest first, and the content. "C" is the address
 * when connected, "T" is what the computer said, "P" one packet of the picture, "E" why it ended.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/syscall.h>
#include <sys/ioctl.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/in.h>
#include <linux/prctl.h>
#include <linux/resource.h>
#include <linux/seccomp.h>
#include <linux/socket.h>
#include "kernel.h"

/* Android's "nobody": owns nothing and may do nothing. */
#define NOBODY 9999
#define PATIENCE_MILLIS 30000
#define LARGEST_PACKET 2048

#ifndef AF_INET
#define AF_INET 2
#endif
#define SOL_SOCKET_ 1
#define SO_RCVBUF_ 8
#define SO_RCVBUFFORCE_ 33
#define SO_BINDTODEVICE_ 25
#define SO_ERROR_ 4
#define STREAM 1
#define DATAGRAM 2
#define DONTWAIT 0x40
#define TCP_NODELAY_ 1

static unsigned char out[64 * 1024];
static unsigned filled;

static long check(long r) { if (r < 0) { errno = -r; return -1; } return r; }

static void flush(void)
{
	unsigned done = 0;

	while (done < filled) {
		int n = write(1, out + done, filled - done);
		if (n < 0 && errno == EINTR) continue;
		/* Nobody listens any more. */
		if (n <= 0) exit(0);
		done += n;
	}
	filled = 0;
}

static unsigned char *room(unsigned length)
{
	if (filled + 4 + length > sizeof(out)) flush();
	return out + filled + 4;
}

static void put(char kind, unsigned length)
{
	out[filled] = kind;
	out[filled + 1] = length >> 16;
	out[filled + 2] = length >> 8;
	out[filled + 3] = length;
	filled += 4 + length;
}

static void end(const char *why)
{
	unsigned length = strlen(why);

	memcpy(room(length), why, length);
	put('E', length);
	flush();
	exit(1);
}

static long option(int fd, int level, int name, const void *value, unsigned size)
{
	return check(my_syscall5(__NR_setsockopt, fd, level, name, value, size));
}

/* "192.168.49.7" as a number in network order, or 0. */
static uint32_t address(const char *s)
{
	uint32_t a = 0;

	for (int part = 0; part < 4; part++) {
		unsigned v = 0, digits = 0;
		while (*s >= '0' && *s <= '9' && digits < 3) { v = v * 10 + *s++ - '0'; digits++; }
		if (!digits || v > 255) return 0;
		if (part < 3 && *s++ != '.') return 0;
		a |= v << 8 * part;
	}
	return a;
}

/* The kernel's list of neighbours: who has spoken to us on this interface. */
static uint32_t neighbour(const char *interface)
{
	static char text[16384];
	int fd = open("/proc/net/arp", O_RDONLY), size = 0, n;
	uint32_t found = 0;

	if (fd < 0) return 0;
	while (size < (int)sizeof(text) - 1 && (n = read(fd, text + size, sizeof(text) - 1 - size)) > 0) size += n;
	close(fd);
	text[size] = 0;
	/* A head line, then: address, type, flags, hardware address, mask, interface. */
	for (char *p = strchr(text, '\n'); p && *p;) {
		char *field[6];
		int count = 0;

		p++;
		while (*p && *p != '\n') {
			if (*p == ' ') { *p++ = 0; continue; }
			if (count < 6) field[count++] = p;
			while (*p && *p != ' ' && *p != '\n') p++;
		}
		if (!*p) break;
		*p = 0;
		if (count == 6 && !strcmp(field[5], interface) && strcmp(field[2], "0x0")) {
			/* Two at once: better none than the wrong one. */
			if (found) return 0;
			found = address(field[0]);
		}
		*p = '\n';
	}
	return found;
}

static int call(const char *interface, uint32_t to, int port)
{
	struct sockaddr_in a = { .sin_family = AF_INET, .sin_port = __builtin_bswap16(port), .sin_addr.s_addr = to };
	int fd = check(my_syscall3(__NR_socket, AF_INET, STREAM | O_NONBLOCK, 0)), one = 1, error = 0;
	unsigned size = sizeof(error);
	struct pollfd p = { .fd = fd, .events = POLLOUT };

	if (fd < 0) end("socket");
	if (option(fd, SOL_SOCKET_, SO_BINDTODEVICE_, interface, strlen(interface) + 1) < 0) end("interface");
	option(fd, 6, TCP_NODELAY_, &one, sizeof(one));
	if (check(my_syscall3(__NR_connect, fd, &a, sizeof(a))) < 0 && errno != EINPROGRESS) goto no;
	if (wait_for(&p, 1, 2000) != 1) goto no;
	if (check(my_syscall5(__NR_getsockopt, fd, SOL_SOCKET_, SO_ERROR_, &error, &size)) < 0 || error) goto no;
	return fd;
no:
	close(fd);
	return -1;
}

#define ALLOW(name) BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_##name, 0, 1), BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW)

#if defined(__aarch64__)
#define MACHINE AUDIT_ARCH_AARCH64
#elif defined(__arm__)
#define MACHINE AUDIT_ARCH_ARM
#else
#define MACHINE AUDIT_ARCH_X86_64
#endif

/* From here on the program owns nothing, may open nothing, and can only pass bytes on or end. */
static void give_up_rights(void)
{
	struct sock_filter rules[] = {
		BPF_STMT(BPF_LD | BPF_W | BPF_ABS, __builtin_offsetof(struct seccomp_data, arch)),
		BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, MACHINE, 1, 0),
		BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_KILL),
		BPF_STMT(BPF_LD | BPF_W | BPF_ABS, __builtin_offsetof(struct seccomp_data, nr)),
		ALLOW(read), ALLOW(write), ALLOW(recvfrom), ALLOW(exit), ALLOW(exit_group), ALLOW(ppoll),
#ifdef __NR_poll
		ALLOW(poll),
#endif
		BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_KILL),
	};
	struct sock_fprog program = { sizeof(rules) / sizeof(rules[0]), rules };
	/* The kernel refuses to wait for more connections than may be open. There are more already, so none can be added. */
	struct rlimit none = { 3, 3 };

#ifdef __NR_setresuid32
	if (check(my_syscall2(__NR_setgroups32, 0, 0)) < 0 || check(my_syscall3(__NR_setresgid32, NOBODY, NOBODY, NOBODY)) < 0 ||
	    check(my_syscall3(__NR_setresuid32, NOBODY, NOBODY, NOBODY)) < 0) end("rights: user");
#else
	if (check(my_syscall2(__NR_setgroups, 0, 0)) < 0 || check(my_syscall3(__NR_setresgid, NOBODY, NOBODY, NOBODY)) < 0 ||
	    check(my_syscall3(__NR_setresuid, NOBODY, NOBODY, NOBODY)) < 0) end("rights: user");
#endif
	if (check(my_syscall2(__NR_setrlimit, RLIMIT_NOFILE, &none)) < 0) end("rights: files");
	if (check(my_syscall5(__NR_prctl, PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0)) < 0) end("rights: new ones");
#ifndef WITHOUT_FILTER /* Only for looking at the calls in an emulator, which has no such filter. */
	if (check(my_syscall5(__NR_prctl, PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &program, 0, 0)) < 0) end("rights: calls");
#endif
}

static int digit(char c) { return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : -1; }

/* Only this one direction. What the computer says is read, or it might stop taking anything, and dropped. */
static int way_back(const char *interface, uint32_t to, int port, const char *farewell)
{
	static unsigned char in[4096], ignored[4096], last[256];
	unsigned length = 0, done = 0, words = 0;
	int tcp = to ? call(interface, to, port) : -1, ending = 0;
	struct pollfd p[2];

	if (tcp < 0) end("the computer does not answer");
	for (; words < sizeof(last) && digit(farewell[0]) >= 0 && digit(farewell[1]) >= 0; farewell += 2) last[words++] = digit(farewell[0]) << 4 | digit(farewell[1]);
	give_up_rights();
	memcpy(room(4), &to, 4);
	put('C', 4);
	flush();
	p[0].fd = 0;
	p[1].fd = tcp;
	for (;;) {
		p[0].events = length ? 0 : POLLIN;
		p[1].events = POLLIN | (length ? POLLOUT : 0);
		p[0].revents = p[1].revents = 0;
		if (wait_for(p, 2, -1) < 0) {
			if (errno == EINTR) continue;
			end("waiting");
		}
		if (p[1].revents & (POLLIN | POLLHUP | POLLERR)) {
			int n = read(tcp, ignored, sizeof(ignored));
			if (n == 0 || (n < 0 && errno != EAGAIN && errno != EINTR)) end("closed");
		}
		if (length && p[1].revents & POLLOUT) {
			int n = write(tcp, in + done, length - done);
			if (n > 0) { done += n; if (done == length) length = done = 0; }
			else if (errno != EAGAIN && errno != EINTR) end("connection lost");
		}
		/* The helper is gone and the computer takes nothing: no use in waiting. */
		if (p[0].revents && length) { if (++ending > 100) return 0; struct pollfd t = { .fd = tcp, .events = POLLOUT }; wait_for(&t, 1, 10); continue; }
		if (p[0].revents) {
			int n = read(0, in, sizeof(in));
			if (n == 0) { write(tcp, last, words); return 0; }
			if (n > 0) length = n;
		}
	}
}

int main(int argc, char **argv)
{
	static unsigned char in[4096];
	unsigned in_length = 0;
	int port, udp, tcp = -1, large = 4 << 20;
	uint32_t to;
	long long until = now() + PATIENCE_MILLIS;
	struct pollfd p[3];

	if ((argc != 5 && argc != 6) || strlen(argv[1]) > 15) return 2;
	port = atoi(argv[3]);
	if (argc == 6) return strcmp(argv[4], "back") ? 2 : way_back(argv[1], address(argv[2]), port, argv[5]);
	struct sockaddr_in here = { .sin_family = AF_INET, .sin_port = __builtin_bswap16(atoi(argv[4])) };

	udp = check(my_syscall3(__NR_socket, AF_INET, DATAGRAM, 0));
	if (udp < 0) end("socket");
	if (option(udp, SOL_SOCKET_, SO_BINDTODEVICE_, argv[1], strlen(argv[1]) + 1) < 0) end("interface");
	if (option(udp, SOL_SOCKET_, SO_RCVBUFFORCE_, &large, sizeof(large)) < 0) option(udp, SOL_SOCKET_, SO_RCVBUF_, &large, sizeof(large));
	if (check(my_syscall3(__NR_bind, udp, &here, sizeof(here))) < 0) end("port in use");

	for (;;) {
		struct pollfd quiet = { .fd = 0, .events = 0 };
		to = argv[2][0] == '-' ? neighbour(argv[1]) : address(argv[2]);
		if (to && (tcp = call(argv[1], to, port)) >= 0) break;
		if (now() > until) end(to ? "the computer does not answer" : "the computer has no address");
		/* The app went away meanwhile. */
		if (wait_for(&quiet, 1, 300) > 0) return 0;
	}
	give_up_rights();
	memcpy(room(4), &to, 4);
	put('C', 4);
	flush();

	p[0].fd = 0;
	p[1].fd = tcp;
	p[2].fd = udp;
	p[2].events = POLLIN;
	for (;;) {
		/* One direction must not hold up the other, so what the computer can't take yet waits here. */
		p[0].events = in_length ? 0 : POLLIN;
		p[1].events = POLLIN | (in_length ? POLLOUT : 0);
		p[0].revents = p[1].revents = p[2].revents = 0;
		if (wait_for(p, 3, -1) < 0) {
			if (errno == EINTR) continue;
			end("waiting");
		}
		if (p[2].revents & POLLIN) {
			for (int i = 0; i < 64; i++) {
				struct sockaddr_in from;
				unsigned size = sizeof(from);
				unsigned char *at = room(LARGEST_PACKET);
				int n = check(my_syscall6(__NR_recvfrom, udp, at, LARGEST_PACKET, DONTWAIT, &from, &size));
				if (n <= 0) break;
				if (from.sin_addr.s_addr == to) put('P', n);
			}
		}
		if (p[1].revents & (POLLIN | POLLHUP | POLLERR)) {
			unsigned char *at = room(4096);
			int n = read(tcp, at, 4096);
			if (n > 0) put('T', n);
			else if (n == 0 || (errno != EAGAIN && errno != EINTR)) end(n ? "connection lost" : "closed");
		}
		flush();
		if (in_length && p[1].revents & POLLOUT) {
			int n = write(tcp, in, in_length);
			if (n > 0) { in_length -= n; memmove(in, in + n, in_length); }
			else if (errno != EAGAIN && errno != EINTR) end("connection lost");
		}
		if (p[0].revents) {
			/* The app is gone, and the computer takes nothing. Otherwise the goodbye has been sent just above. */
			if (in_length) return 0;
			int n = read(0, in, sizeof(in));
			if (n == 0) return 0;
			if (n > 0) in_length = n;
		}
	}
}
