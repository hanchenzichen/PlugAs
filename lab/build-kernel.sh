#!/bin/bash
# Builds the Linux kernel for the test machine: every USB function, plus a loop-back USB controller.
# Needs: apt install linux-source flex bison bc libelf-dev libssl-dev gcc make
# Usage: lab/build-kernel.sh <empty folder> [linux-source tarball]     Takes about ten minutes.
# Phones run many kernels, so test an old and a new one too: other Ubuntu releases carry their source packages.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
dir=$1; mkdir -p "$dir"
source=$(realpath "${2:-$(ls /usr/src/linux-source-*/linux-source-*.tar.* | tail -1)}"); cd "$dir"
tar xf "$source" --strip-components=1
patch -p1 < "$here/vudc-video.patch"
patch -p1 < "$here/one-gadget.patch"
# Linux 7.0 looks for the controller in a place that nobody fills, and crashes.
sed -i 's/udc = req->udc;/udc = ep_to_vudc(ep);/' drivers/usb/usbip/vudc_dev.c
# The first Linux 7.0 also limits the size of sound packets before it knows the limit, and sends none.
sed -i -e '/packsize\[[01]\] = min(ep->packsize/d' -e 's|^\tep->maxframesize = .*|&\n\tep->packsize[0] = min(ep->packsize[0], ep->maxframesize);\n\tep->packsize[1] = min(ep->packsize[1], ep->maxframesize);|' sound/usb/endpoint.c
make defconfig
on=(USB_GADGET USB_DUMMY_HCD USB_CONFIGFS USB_CONFIGFS_SERIAL USB_CONFIGFS_ACM USB_CONFIGFS_NCM USB_CONFIGFS_ECM
  USB_CONFIGFS_EEM USB_CONFIGFS_RNDIS USB_CONFIGFS_MASS_STORAGE USB_CONFIGFS_F_FS USB_CONFIGFS_F_UAC1 USB_CONFIGFS_F_UAC2
  USB_CONFIGFS_F_MIDI USB_CONFIGFS_F_HID USB_CONFIGFS_F_UVC USB_CONFIGFS_F_PRINTER CONFIGFS_FS USB_ACM USB_STORAGE
  USBIP_CORE USBIP_VHCI_HCD USBIP_VUDC SND_USB_AUDIO SND_RAWMIDI SND_SEQUENCER USB_USBNET USB_NET_CDC_NCM MEDIA_SUPPORT MEDIA_USB_SUPPORT MEDIA_CAMERA_SUPPORT
  USB_VIDEO_CLASS HIDRAW UHID HID_MULTITOUCH INPUT_EVDEV INPUT_JOYDEV NET_9P NET_9P_VIRTIO 9P_FS VIRTIO_PCI ISO9660_FS VFAT_FS BLK_DEV_SR
  INET_DIAG INET_TCP_DIAG IIO IIO_BUFFER IIO_TRIGGER IIO_KFIFO_BUF IIO_TRIGGERED_BUFFER
  HID_SENSOR_HUB HID_SENSOR_IIO_COMMON HID_SENSOR_IIO_TRIGGER HID_SENSOR_ALS HID_SENSOR_ACCEL_3D
  DRM DRM_KMS_HELPER DRM_GUD DRM_FBDEV_EMULATION FB FB_DEVICE)
for o in "${on[@]}"; do ./scripts/config -e "$o"; done
./scripts/config -d DRM_I915 -d DRM_XE -d DRM_AMDGPU -d DRM_RADEON -d DRM_NOUVEAU -d DRM_VIRTIO_GPU -d WLAN -d MODULES -d WERROR -d DEBUG_INFO -e DEBUG_INFO_NONE \
  -d SECURITY_SELINUX --set-str SYSTEM_TRUSTED_KEYS "" --set-str SYSTEM_REVOCATION_KEYS ""
make olddefconfig
make -j"$(nproc)" bzImage
echo "kernel: $dir/arch/x86/boot/bzImage"
