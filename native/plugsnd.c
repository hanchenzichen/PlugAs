// SPDX-License-Identifier: GPL-3.0-only
/*
 * The part of the sound card that Kotlin can't do: when the phone is a USB sound card, its kernel shows
 * the other end as a sound card of its own, and that wants to be talked to in structures.
 *
 * Usage: plugsnd <number of the card> <rate of the speaker> <its channels> <rate of the microphone> <its channels>
 * They have to be the ones of the gadget. All sound is in signed 16 bit numbers, lowest byte first.
 *
 * Reads the microphone's sound from its input as it is. Writes blocks to its output: a letter, three
 * bytes of length, highest first, and the content. "S" is sound from the computer. "T" is a line of
 * text: "ready", "speaker on", "speaker off", "microphone on", "microphone off", and while the
 * microphone is on "level <how many samples wait for the computer>" ten times a second.
 * It ends when its input does. It opens nothing but the two device nodes and starts nothing.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <linux/types.h>
#include <sound/asound.h>
#include "kernel.h"

/* Looks after both directions this often. */
#define STEP_MILLIS 5
/* Nothing for so long means that no program on the computer uses it any more. */
#define QUIET_MILLIS 400
/* How much sound the kernel keeps in each direction. */
#define BUFFER_MILLIS 340
/* The microphone's sound starts so far ahead of the computer that a hiccup of the app is not heard. */
#define AHEAD_MILLIS 40

struct stream { int fd; unsigned rate, width, buffer; int on; long long last; };

static struct stream speaker, microphone;
static unsigned char block[4 + 16384];

static void fail(const char *what)
{
	fprintf(stderr, "plugsnd: %s: error %d\n", what, errno);
	exit(1);
}

/* Sends what stands behind the first four bytes of the block. */
static void send(char kind, unsigned length)
{
	unsigned done = 0;

	block[0] = kind;
	block[1] = length >> 16;
	block[2] = length >> 8;
	block[3] = length;
	while (done < length + 4) {
		int n = write(1, block + done, length + 4 - done);
		if (n < 0 && errno == EINTR) continue;
		if (n <= 0) exit(0);
		done += n;
	}
}

static void say(const char *line)
{
	unsigned length = strlen(line);

	memcpy(block + 4, line, length);
	send('T', length);
}

static struct snd_interval *interval(struct snd_pcm_hw_params *p, int which)
{
	return &p->intervals[which - SNDRV_PCM_HW_PARAM_FIRST_INTERVAL];
}

static void only(struct snd_pcm_hw_params *p, int which, unsigned value)
{
	struct snd_mask *m = &p->masks[which - SNDRV_PCM_HW_PARAM_FIRST_MASK];

	memset(m, 0, sizeof(*m));
	m->bits[value / 32] = 1u << value % 32;
}

static void open_stream(struct stream *s, int card, char direction, unsigned rate, unsigned channels)
{
	struct snd_pcm_hw_params h;
	struct snd_pcm_sw_params w;
	char path[40];

	snprintf(path, sizeof(path), "/dev/snd/pcmC%dD0%c", card, direction);
	s->fd = open(path, O_RDWR | O_NONBLOCK);
	if (s->fd < 0) fail(path);
	s->rate = rate;
	s->width = channels * 2;

	memset(&h, 0, sizeof(h));
	for (unsigned i = 0; i < sizeof(h.masks) / sizeof(h.masks[0]); i++) memset(&h.masks[i], 0xff, sizeof(h.masks[i]));
	for (unsigned i = 0; i < sizeof(h.intervals) / sizeof(h.intervals[0]); i++) h.intervals[i].max = ~0u;
	h.rmask = ~0u;
	only(&h, SNDRV_PCM_HW_PARAM_ACCESS, SNDRV_PCM_ACCESS_RW_INTERLEAVED);
	only(&h, SNDRV_PCM_HW_PARAM_FORMAT, SNDRV_PCM_FORMAT_S16_LE);
	interval(&h, SNDRV_PCM_HW_PARAM_CHANNELS)->min = interval(&h, SNDRV_PCM_HW_PARAM_CHANNELS)->max = channels;
	interval(&h, SNDRV_PCM_HW_PARAM_RATE)->min = interval(&h, SNDRV_PCM_HW_PARAM_RATE)->max = rate;
	/*
	 * As large as the kernel gives, up to this. It has to be asked for as good as exactly: left to
	 * itself the kernel takes the smallest steps, and as it allows only four of them, hardly any room.
	 */
	for (unsigned most = rate * BUFFER_MILLIS / 1000;; most = most * 7 / 8) {
		struct snd_pcm_hw_params t = h;

		if (most < rate / 50) fail("room");
		interval(&t, SNDRV_PCM_HW_PARAM_BUFFER_SIZE)->min = most * 7 / 8;
		interval(&t, SNDRV_PCM_HW_PARAM_BUFFER_SIZE)->max = most;
		if (ioctl(s->fd, SNDRV_PCM_IOCTL_HW_PARAMS, &t) < 0) continue;
		h = t;
		break;
	}
	s->buffer = interval(&h, SNDRV_PCM_HW_PARAM_BUFFER_SIZE)->min;

	memset(&w, 0, sizeof(w));
	w.period_step = 1;
	w.avail_min = 1;
	w.start_threshold = ~0u >> 1;
	/* The microphone goes on whatever we do, with silence where we wrote nothing. */
	w.boundary = s->buffer;
	while (w.boundary * 2 <= (~0ul >> 1) - s->buffer) w.boundary *= 2;
	w.stop_threshold = direction == 'p' ? w.boundary : s->buffer;
	if (direction == 'p') w.silence_size = w.boundary;
	if (ioctl(s->fd, SNDRV_PCM_IOCTL_SW_PARAMS, &w) < 0) fail("start rules");
	if (ioctl(s->fd, SNDRV_PCM_IOCTL_PREPARE, 0) < 0) fail("prepare");
}

static void begin(struct stream *s)
{
	if (ioctl(s->fd, SNDRV_PCM_IOCTL_START, 0) < 0) fail("start");
}

static void set(struct stream *s, int on, const char *line)
{
	if (s->on == on) return;
	s->on = on;
	say(line);
}

/* Passes on what the computer plays. */
static void listen(void)
{
	for (;;) {
		struct snd_xferi x;

		x.result = 0;
		x.buf = block + 4;
		x.frames = (sizeof(block) - 4) / speaker.width;
		if (ioctl(speaker.fd, SNDRV_PCM_IOCTL_READI_FRAMES, &x) < 0) {
			if (errno == EAGAIN || errno == EINTR) break;
			/* The app took nothing for so long that the kernel's room ran out. */
			if (errno != EPIPE || ioctl(speaker.fd, SNDRV_PCM_IOCTL_PREPARE, 0) < 0) fail("read");
			fprintf(stderr, "plugsnd: sound left out\n");
			begin(&speaker);
			break;
		}
		if (x.result <= 0) break;
		speaker.last = now();
		send('S', x.result * speaker.width);
	}
	if (now() - speaker.last > QUIET_MILLIS) set(&speaker, 0, "speaker off");
	else if (speaker.last) set(&speaker, 1, "speaker on");
}

/* How many samples wait for the computer. Below zero if it is ahead of us. */
static long waiting(void)
{
	snd_pcm_sframes_t delay = 0;

	if (ioctl(microphone.fd, SNDRV_PCM_IOCTL_DELAY, &delay) < 0) fail("position");
	return delay;
}

static unsigned char voice[8192];
static unsigned voice_length;
/* Where the computer was in our sound when we last looked. */
static long seen;

/* Takes back what the computer has not fetched, or the next program that records would hear it. */
static void forget(void)
{
	snd_pcm_uframes_t back = waiting() > 0 ? waiting() : 0;
	unsigned left;

	if (!back || ioctl(microphone.fd, SNDRV_PCM_IOCTL_REWIND, &back) < 0) return;
	left = back;
	memset(voice, 0, sizeof(voice));
	voice_length = 0;
	while (left) {
		struct snd_xferi x = { .buf = voice, .frames = sizeof(voice) / microphone.width };

		if (x.frames > left) x.frames = left;
		if (ioctl(microphone.fd, SNDRV_PCM_IOCTL_WRITEI_FRAMES, &x) < 0 || x.result <= 0) break;
		left -= x.result;
	}
	back -= left;
	ioctl(microphone.fd, SNDRV_PCM_IOCTL_REWIND, &back);
}

/* Notices whether the computer records, and keeps the place where we write just ahead of it. */
static void watch(void)
{
	static long long told;
	long at = waiting();
	long long t = now();

	if (at != seen) {
		microphone.last = t;
		set(&microphone, 1, "microphone on");
	} else if (microphone.on && t - microphone.last > QUIET_MILLIS) {
		set(&microphone, 0, "microphone off");
		forget();
		at = waiting();
	}
	if (at < 0) {
		snd_pcm_uframes_t skip = -at;
		ioctl(microphone.fd, SNDRV_PCM_IOCTL_FORWARD, &skip);
		at = waiting();
	}
	seen = at;
	if (microphone.on && t - told >= 100) {
		char line[32];
		told = t;
		snprintf(line, sizeof(line), "level %d", (int)at);
		say(line);
	}
}

static void talk(void)
{
	struct snd_xferi x;
	int n = read(0, voice + voice_length, sizeof(voice) - voice_length);
	long at;

	if (n <= 0) {
		if (n < 0 && (errno == EAGAIN || errno == EINTR)) return;
		exit(0);
	}
	voice_length += n;
	/* Nobody records any more, or it is far too much: old sound is worth nothing. */
	at = waiting();
	if (!microphone.on || at > (long)microphone.buffer * 3 / 4) { voice_length %= microphone.width; return; }
	if (at <= 0) {
		snd_pcm_uframes_t skip = microphone.rate * AHEAD_MILLIS / 1000 - at;
		ioctl(microphone.fd, SNDRV_PCM_IOCTL_FORWARD, &skip);
	}
	x.result = 0;
	x.buf = voice;
	x.frames = voice_length / microphone.width;
	if (!x.frames) return;
	if (ioctl(microphone.fd, SNDRV_PCM_IOCTL_WRITEI_FRAMES, &x) < 0) {
		if (errno != EAGAIN && errno != EINTR) fail("write");
		x.result = 0;
	}
	voice_length -= x.result * microphone.width;
	memmove(voice, voice + x.result * microphone.width, voice_length);
	seen = waiting();
}

int main(int argc, char **argv)
{
	int card;

	if (argc != 6) return 2;
	card = atoi(argv[1]);
	open_stream(&speaker, card, 'c', atoi(argv[2]), atoi(argv[3]));
	open_stream(&microphone, card, 'p', atoi(argv[4]), atoi(argv[5]));
	begin(&speaker);
	begin(&microphone);
	seen = waiting();
	fprintf(stderr, "plugsnd: room for %u and %u samples\n", speaker.buffer, microphone.buffer);
	say("ready");
	for (;;) {
		struct pollfd p = { .fd = 0, .events = POLLIN };

		if (wait_for(&p, 1, STEP_MILLIS) < 0 && errno != EINTR) fail("wait");
		listen();
		watch();
		if (p.revents) talk();
	}
}
