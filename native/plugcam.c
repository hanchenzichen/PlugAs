// SPDX-License-Identifier: GPL-3.0-only
/*
 * The part of the webcam that Kotlin can't do: answers the computer's questions about the picture and
 * hands finished JPEG pictures to the kernel's UVC function. The calls for that take structures, and
 * Android offers no way to make them from Kotlin.
 *
 * Usage: plugcam /dev/videoN <number of the streaming interface> <width>x<height>x<frames a second>...
 * The sizes have to be the ones of the gadget, in the same order.
 *
 * Reads pictures from its input: four bytes of length, highest first, then the JPEG. Writes a line to
 * its output for everything that happens: "ready", "start <width> <height> <frames a second>", "stop".
 * It ends when its input does. It opens no other file and starts nothing.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <linux/usb/ch9.h>
#include <linux/usb/g_uvc.h>
#include <linux/usb/video.h>
#include <linux/videodev2.h>
#include "kernel.h"

#define SIZES 8
#define BUFFERS 4
/* Bytes in one packet, as in Webcam.kt. The computer reserves room on the cable by this number. */
#define PACKET 1024
/* The computer's version of this structure has 26 bytes (UVC 1.0) or 34 (1.1). The kernel cuts to what it asked for. */
#define CONTROL_LENGTH 34
#define CONTROL_SHORTEST 26

struct size { unsigned width, height, fps; };

static struct size sizes[SIZES];
static int count;
static int video;
static unsigned streaming_interface;

static struct uvc_streaming_control probe, commit;
/* Which of the two the next data from the computer is for: 0 if for neither. */
static int expected;

static struct { void *at; unsigned length; int busy; } buffers[BUFFERS];
static int buffer_count, streaming;

/* The picture that is arriving, and the last one that is complete. */
static unsigned char *incoming, *ready;
static unsigned capacity, wanted, have, ready_length;
static unsigned char head[4];
static unsigned head_length;

static void fail(const char *what)
{
	fprintf(stderr, "plugcam: %s: error %d\n", what, errno);
	exit(1);
}

static void say(const char *line) { if (write(1, line, strlen(line)) < 0) exit(0); }

static unsigned picture_limit(const struct size *s) { return s->width * s->height * 2; }

/* Every answer names a size that exists, whatever the computer asked for. */
static void fill(struct uvc_streaming_control *c, int frame)
{
	if (frame < 1) frame = 1;
	if (frame > count) frame = count;
	memset(c, 0, sizeof(*c));
	c->bmHint = 1;
	c->bFormatIndex = 1;
	c->bFrameIndex = frame;
	c->dwFrameInterval = 10000000 / sizes[frame - 1].fps;
	c->dwMaxVideoFrameSize = picture_limit(&sizes[frame - 1]);
	c->dwMaxPayloadTransferSize = PACKET;
	/* The rest is new in 1.1: a clock, and that every picture has its number and its end marked. */
	c->dwClockFrequency = 48000000;
	c->bmFramingInfo = 3;
	c->bPreferedVersion = c->bMinVersion = c->bMaxVersion = 1;
}

/*
 * The kernel used to pass on the number of the interface that the computer asked. Newer ones put a 1
 * there for the pictures' interface, whatever its number is. In an older one 1 may be the camera's
 * other interface, so once the real number was seen, only that counts.
 */
static int is_ours(unsigned index)
{
	static int numbered;

	if (index == streaming_interface) { numbered = 1; return 1; }
	return index == 1 && !numbered;
}

static void answer(const struct usb_ctrlrequest *r)
{
	struct uvc_request_data out;
	unsigned selector = r->wValue >> 8;
	struct uvc_streaming_control *c = selector == UVC_VS_PROBE_CONTROL ? &probe : selector == UVC_VS_COMMIT_CONTROL ? &commit : 0;

	memset(&out, 0, sizeof(out));
	/* A negative length says "no" to the computer. */
	out.length = -1;
	expected = 0;
	if ((r->bRequestType & USB_RECIP_MASK) == USB_RECIP_INTERFACE && is_ours(r->wIndex) && c) {
		out.length = CONTROL_LENGTH;
		switch (r->bRequest) {
		case UVC_SET_CUR:
			expected = selector;
			break;
		case UVC_GET_CUR:
			memcpy(out.data, c, CONTROL_LENGTH);
			break;
		case UVC_GET_MIN:
		case UVC_GET_DEF:
			fill((struct uvc_streaming_control *)out.data, 1);
			break;
		case UVC_GET_MAX:
			fill((struct uvc_streaming_control *)out.data, count);
			break;
		case UVC_GET_RES:
			break;
		case UVC_GET_LEN:
			out.length = 2;
			out.data[0] = CONTROL_LENGTH;
			break;
		case UVC_GET_INFO:
			/* Can be read and written. */
			out.length = 1;
			out.data[0] = 3;
			break;
		default:
			out.length = -1;
		}
	}
	/* An error here means that the computer gave up on the question already. */
	ioctl(video, UVCIOC_SEND_RESPONSE, &out);
}

static void take(const struct uvc_request_data *in)
{
	const struct uvc_streaming_control *asked = (const struct uvc_streaming_control *)in->data;

	if (!expected || in->length < CONTROL_SHORTEST) return;
	fill(expected == UVC_VS_PROBE_CONTROL ? &probe : &commit, asked->bFrameIndex);
	expected = 0;
}

static const char *path;

/* Opens the camera's node and asks for everything that happens there. */
static void open_video(void)
{
	static const unsigned kinds[] = { UVC_EVENT_CONNECT, UVC_EVENT_DISCONNECT, UVC_EVENT_STREAMON, UVC_EVENT_STREAMOFF, UVC_EVENT_DATA, UVC_EVENT_SETUP };

	video = open(path, O_RDWR | O_NONBLOCK);
	if (video < 0) fail("open");
	/* The last one lets the gadget connect, so everything else is ready by then. */
	for (unsigned i = 0; i < sizeof(kinds) / sizeof(kinds[0]); i++) {
		struct v4l2_event_subscription s;
		memset(&s, 0, sizeof(s));
		s.type = kinds[i];
		if (ioctl(video, VIDIOC_SUBSCRIBE_EVENT, &s) < 0) fail("subscribe");
	}
}

/*
 * The computer is gone, or we are about to go. Telling the output to stop would make kernels from 6.x
 * on answer a question that nobody asked, and complain. Closing the node ends everything just as well.
 */
static void leave(void)
{
	if (!streaming) return;
	for (int i = 0; i < buffer_count; i++) munmap(buffers[i].at, buffers[i].length);
	buffer_count = streaming = 0;
	close(video);
	say("stop\n");
}

static void stop(void)
{
	int type = V4L2_BUF_TYPE_VIDEO_OUTPUT;
	struct v4l2_requestbuffers none;

	if (!streaming) return;
	ioctl(video, VIDIOC_STREAMOFF, &type);
	for (int i = 0; i < buffer_count; i++) munmap(buffers[i].at, buffers[i].length);
	memset(&none, 0, sizeof(none));
	none.type = type;
	none.memory = V4L2_MEMORY_MMAP;
	ioctl(video, VIDIOC_REQBUFS, &none);
	buffer_count = streaming = 0;
	say("stop\n");
}

static void show(void)
{
	struct v4l2_buffer b;
	int i;

	if (!streaming || !ready_length) return;
	for (i = 0; i < buffer_count && buffers[i].busy; i++);
	/* The computer is behind. The next picture is newer anyway. */
	if (i == buffer_count) return;
	if (ready_length <= buffers[i].length) {
		memcpy(buffers[i].at, ready, ready_length);
		memset(&b, 0, sizeof(b));
		b.index = i;
		b.type = V4L2_BUF_TYPE_VIDEO_OUTPUT;
		b.memory = V4L2_MEMORY_MMAP;
		b.bytesused = ready_length;
		/* Older kernels answer with 1 if the output had run dry. That is no error either. */
		if (ioctl(video, VIDIOC_QBUF, &b) >= 0) buffers[i].busy = 1;
	}
	ready_length = 0;
}

static void start(void)
{
	const struct size *s = &sizes[commit.bFrameIndex - 1];
	struct v4l2_format f;
	struct v4l2_requestbuffers q;
	int type = V4L2_BUF_TYPE_VIDEO_OUTPUT;
	char line[64];

	stop();
	memset(&f, 0, sizeof(f));
	f.type = type;
	f.fmt.pix.width = s->width;
	f.fmt.pix.height = s->height;
	f.fmt.pix.pixelformat = V4L2_PIX_FMT_MJPEG;
	f.fmt.pix.sizeimage = picture_limit(s);
	f.fmt.pix.field = V4L2_FIELD_NONE;
	if (ioctl(video, VIDIOC_S_FMT, &f) < 0) fail("format");
	memset(&q, 0, sizeof(q));
	q.count = BUFFERS;
	q.type = type;
	q.memory = V4L2_MEMORY_MMAP;
	/* Unlike others, this driver answers with the number of buffers. */
	if (ioctl(video, VIDIOC_REQBUFS, &q) < 0 || q.count < 1) fail("buffers");
	buffer_count = q.count < BUFFERS ? q.count : BUFFERS;
	for (int i = 0; i < buffer_count; i++) {
		struct v4l2_buffer b;
		memset(&b, 0, sizeof(b));
		b.index = i;
		b.type = type;
		b.memory = V4L2_MEMORY_MMAP;
		if (ioctl(video, VIDIOC_QUERYBUF, &b) < 0) fail("buffer");
		buffers[i].at = mmap(0, b.length, PROT_READ | PROT_WRITE, MAP_SHARED, video, b.m.offset);
		if (buffers[i].at == MAP_FAILED) fail("memory");
		buffers[i].length = b.length;
		buffers[i].busy = 0;
	}
	streaming = 1;
	/* The computer waits for this, so it comes before the first picture. */
	if (ioctl(video, VIDIOC_STREAMON, &type) < 0) fail("start");
	snprintf(line, sizeof(line), "start %u %u %u\n", s->width, s->height, s->fps);
	say(line);
}

static void events(void)
{
	struct v4l2_event e;

	for (;;) {
		memset(&e, 0, sizeof(e));
		if (ioctl(video, VIDIOC_DQEVENT, &e) < 0) return;
		struct uvc_event *u = (struct uvc_event *)&e.u.data;
		switch (e.type) {
		case UVC_EVENT_SETUP: answer(&u->req); break;
		case UVC_EVENT_DATA: take(&u->data); break;
		case UVC_EVENT_STREAMON: start(); break;
		case UVC_EVENT_STREAMOFF: stop(); break;
		case UVC_EVENT_DISCONNECT:
			if (!streaming) break;
			leave();
			open_video();
			return;
		}
	}
}

static void reclaim(void)
{
	struct v4l2_buffer b;

	for (;;) {
		memset(&b, 0, sizeof(b));
		b.type = V4L2_BUF_TYPE_VIDEO_OUTPUT;
		b.memory = V4L2_MEMORY_MMAP;
		if (ioctl(video, VIDIOC_DQBUF, &b) < 0) return;
		if (b.index < BUFFERS) buffers[b.index].busy = 0;
	}
}

/* Takes what is there and no more, because the computer's questions can't wait for a slow camera. */
static void pictures(void)
{
	int n;

	if (head_length < 4) {
		n = read(0, head + head_length, 4 - head_length);
		if (n <= 0) goto end;
		head_length += n;
		if (head_length < 4) return;
		wanted = (unsigned)head[0] << 24 | head[1] << 16 | head[2] << 8 | head[3];
		have = 0;
		/* Whoever sends this has lost count, and there is no way to find the next picture. */
		if (!wanted || wanted > capacity) { say("bad picture\n"); exit(1); }
		return;
	}
	n = read(0, incoming + have, wanted - have);
	if (n <= 0) goto end;
	have += n;
	if (have < wanted) return;
	unsigned char *swap = ready;
	ready = incoming;
	incoming = swap;
	ready_length = wanted;
	head_length = 0;
	show();
	return;
end:
	if (n < 0 && (errno == EAGAIN || errno == EINTR)) return;
	leave();
	exit(0);
}

/* A plain number and what stands after it, or 0. */
static unsigned number(const char **at)
{
	unsigned v = 0;

	while (**at >= '0' && **at <= '9' && v < 100000) v = v * 10 + *(*at)++ - '0';
	if (**at) (*at)++;
	return v;
}

int main(int argc, char **argv)
{
	struct pollfd p[2];

	if (argc < 4 || argc > 3 + SIZES) return 2;
	streaming_interface = atoi(argv[2]);
	for (int i = 3; i < argc; i++) {
		const char *at = argv[i];
		struct size *s = &sizes[count];
		s->width = number(&at);
		s->height = number(&at);
		s->fps = number(&at);
		if (!s->width || !s->height || !s->fps || s->width > 4096 || s->height > 4096) return 2;
		if (picture_limit(s) > capacity) capacity = picture_limit(s);
		count++;
	}
	incoming = malloc(capacity);
	ready = malloc(capacity);
	if (!incoming || !ready) fail("memory");
	fill(&probe, 1);
	fill(&commit, 1);

	path = argv[1];
	open_video();
	say("ready\n");
	for (;;) {
		p[0].fd = 0;
		p[0].events = POLLIN;
		p[1].fd = video;
		/* Without waiting buffers the kernel would call the output ready all the time. */
		int waiting = 0;
		for (int i = 0; i < buffer_count; i++) waiting |= buffers[i].busy;
		p[1].events = POLLPRI | (waiting ? POLLOUT : 0);
		p[0].revents = p[1].revents = 0;
		if (wait_for(p, 2, -1) < 0) {
			if (errno == EINTR) continue;
			fail("wait");
		}
		/* The camera was taken out of the gadget. Nothing comes from here any more. */
		if (p[1].revents & POLLHUP) return 1;
		if (p[1].revents & POLLPRI) events();
		if (waiting && streaming) reclaim();
		if (p[0].revents) pictures();
	}
}
