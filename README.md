# PlugAs

把 root 过的安卓手机插到电脑上，当成键盘、鼠标、手柄、U 盘、光驱、串口或 MIDI 琴键来用。

> **全部代码目前都没有在真手机上测试过。**
> 核心部分只在虚拟机的 Linux 内核里跑过，界面只在电脑上画出来看过。请先用不重要的电脑和文件试。
> 哪一项在真机上确认可用，这里才会去掉对应的“未测”。
>
> *All code is untested on real devices so far. The core has only run against a Linux kernel in a virtual machine.*

## 能做什么

打开 App 会自动检测这台手机的内核支持什么，把全部设备分成几类：能用、安卓自带、功能还在做、这台手机用不了，用不了的写清原因。点一个就插上，也可以选几样一起插。

| 设备 | 在 App 里怎么用 | 虚拟机 | 真手机 |
| --- | --- | --- | --- |
| 键盘 | 实时打字、快捷键、一次发一段文字 | 通过 | 未测 |
| 鼠标 | 触控板手势、音量和播放键、翻页 | 通过 | 未测 |
| 手柄 | 双摇杆、方向键、12 个按键 | 通过 | 未测 |
| U 盘 | 新建空白 U 盘，或用已有的 .img、.iso | 通过 | 未测 |
| 光驱 | 放 ISO | 通过 | 未测 |
| 串口 | 和电脑互发文字 | 通过 | 未测 |
| MIDI | 多指琴键 | 通过 | 未测 |
| USB 网卡、摄像头 | 带你去打开安卓自带的功能 | 不适用 | 未测 |
| 触摸屏、扫码枪、声卡、安全密钥、读卡器、打印机 | 只检测，功能还没做 | 部分检测 | 未测 |

## 要求

- 安卓 9 以上，已经 root（Magisk、KernelSU 或 APatch）
- 内核开放 ConfigFS USB 配置

## 为什么不容易弄断 USB

- 手机自己的 USB 配置（通常叫 g1）只会断开、再接上，里面的内容从不改动。
- 新设备先完整建好才切换；切换失败会自动退回原来的 USB。
- App 退出、崩溃或被系统杀掉，后台程序会立刻把 USB 还给手机。后台程序自己被杀，还有一个看门进程接手。
- 不写任何开机设置，所有改动都在内存里，重启手机一定恢复。

插着的时候 USB 调试和传文件会暂时断开，断开设备后会回来。App 没有联网权限。

各版本改了什么，见 [CHANGELOG.md](CHANGELOG.md)。

## 编译

不需要 Android SDK、Gradle 或谷歌的服务器，一台 Ubuntu 24.04 就够：

```bash
sudo apt install openjdk-21-jdk-headless maven zip unzip aapt apksigner zipalign dalvik-exchange dexdump
tools/build-apk.sh      # 生成 build/plugas-debug.apk
tools/run-tests.sh      # 单元测试
```

`lab/` 是虚拟机测试：一台虚拟机同时当手机和电脑，真的插拔每一种设备。用法写在 `lab/build-kernel.sh` 和 `lab/run.sh` 开头。

## 反馈问题

App 右上角的“诊断”能生成一份报告，里面没有序列号、账号和文件名。发之前可以自己看一遍。

## 许可证和致谢

GPL-3.0，见 [LICENSE](LICENSE)。

做法学自 tejado 的 [USB Gadget Tool](https://github.com/tejado/android-usb-gadget)（GPL-3.0）：用 ConfigFS 新建独立的设备、从内核读取节点编号、让键盘灯走控制通道。PlugAs 的代码是全新写的。图标来自 Google [Material Symbols](https://github.com/google/material-design-icons)（Apache 2.0）。
