# PlugAs

把安卓手机变成键盘、鼠标、手柄、U 盘，插上就能用。

[English](README.en.md)

> **全部代码目前都没有在真手机上测试过。**
> 核心部分只在虚拟机的 Linux 内核里跑过，界面只在电脑上画出来看过。请先用不重要的电脑和文件试。
> 哪一项在真机上确认可用，这里才会去掉对应的“未测”。

PlugAs 先检测你的手机能当哪些 USB 设备，再让你一点就变。对方不用装软件，用完一点就恢复。完全开源，没有广告、账号和统计，也没有联网权限。

<p>
<img src="docs/pictures/home.png" width="200" alt="首页，列出这台手机能用的设备">
<img src="docs/pictures/trial.png" width="200" alt="鼠标，第一次用会先试 30 秒">
<img src="docs/pictures/keyboard.png" width="200" alt="键盘">
<img src="docs/pictures/gamepad.png" width="200" alt="手柄">
</p>

图是在电脑上画出来的，数据是示例，不是真机截图。

## 能做什么

打开 App 会自动检测手机的内核支持什么，分成几类：能用、安卓自带、功能还在做、这台手机用不了。用不了的写清原因。点一个就插上，也可以选几样一起插。

| 设备 | 在 App 里怎么用 | 虚拟机 | 真手机 |
| --- | --- | --- | --- |
| 键盘 | 实时打字、快捷键、一次发一段文字 | 通过 | 未测 |
| 鼠标 | 触控板手势、音量和播放键、翻页 | 通过 | 未测 |
| 手柄 | 双摇杆、方向键、12 个按键 | 通过 | 未测 |
| U 盘 | 新建空白 U 盘，或用已有的 .img、.iso | 通过 | 未测 |
| 光驱 | 放 2.2 GB 以内的 ISO，更大的请当 U 盘用 | 通过 | 未测 |
| 串口 | 和电脑互发文字 | 通过 | 未测 |
| MIDI | 多指琴键 | 通过 | 未测 |
| USB 网卡、摄像头 | 带你去打开安卓自带的功能 | 不适用 | 未测 |
| 触摸屏、扫码枪 | 只检测，App 里还不能用；底层代码已经写好 | 触摸屏通过，扫码只用画出来的图测过 | 未测 |
| 声卡、安全密钥、读卡器、打印机 | 只检测，功能还没做 | 部分检测 | 未测 |

“虚拟机通过”是指在 Linux 内核 5.15、6.8 和 7.0 里真的插拔过，电脑那一头也是 Linux，不是 Windows。

## 要求

- 安卓 9 以上，已经 root（Magisk、KernelSU 或 APatch）
- 内核开放 ConfigFS USB 配置
- 一根能传数据的 USB 线

## 怎么装

现在还没有正式版，要自己编译，方法在下面。

谷歌从 2027 年起逐步要求开发者登记，PlugAs 还没有登记。如果手机不让装，可以用 `adb install` 装，或者在开发者选项里允许未验证开发者的应用。

第一次用按这个顺序最稳：

1. 打开 App，允许 root，看检测结果。
2. 用数据线连上电脑，点“开始体检”。它会自动当一次鼠标再断开，看手机原来的 USB 能不能回来。
3. 体检通过了，再点一个设备。第一次会先试 30 秒，不点“正常，继续用”就自动恢复。

## 为什么不容易弄断 USB

- 手机自己的 USB 配置（通常叫 g1）只会断开、再接上，里面的内容从不改动。
- 新设备先完整建好才切换；切换失败会自动退回原来的 USB。
- 第一次用某种设备先试 30 秒，到时间自动恢复。允许写入的 U 盘例外，因为写到一半断开会弄坏文件。
- App 退出、崩溃或被系统杀掉，后台程序会立刻把 USB 还给手机。后台程序自己被杀，还有一个看门进程接手。
- 不写任何开机设置，所有改动都在内存里，重启手机就会恢复。

插着的时候 USB 调试和传文件会暂时断开，断开设备后会回来。

## 不做什么

- 不复制门禁卡、公交卡和银行卡。
- 不做插上就自动执行的攻击脚本。
- 不冒充别的品牌的设备，不帮忙绕过游戏机的限制。

## 编译

不需要 Android SDK、Gradle 或谷歌的服务器，一台 Ubuntu 24.04 就够：

```bash
sudo apt install openjdk-21-jdk-headless maven zip unzip aapt apksigner zipalign dalvik-exchange dexdump
tools/build-apk.sh      # 生成 build/plugas-debug.apk
tools/run-tests.sh      # 单元测试
```

`lab/` 是虚拟机测试：一台虚拟机同时当手机和电脑，真的插拔每一种设备。用法写在 `lab/build-kernel.sh` 和 `lab/run.sh` 开头。

## 反馈问题

App 右上角的“诊断”能生成一份报告，里面没有序列号、账号和文件名。发之前可以自己看一遍，再贴到 Issues 里。

想改代码，先看 [CLAUDE.md](CLAUDE.md) 里不能碰的规则。改完三种测试都要通过。各版本改了什么，见 [CHANGELOG.md](CHANGELOG.md)。

## 许可证和致谢

GPL-3.0，见 [LICENSE](LICENSE)。

做法学自 tejado 的 [USB Gadget Tool](https://github.com/tejado/android-usb-gadget)（GPL-3.0）：用 ConfigFS 新建独立的设备、从内核读取节点编号、让键盘灯走控制通道。PlugAs 的代码是全新写的。键盘布局取自 [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config)（[许可证](docs/licenses/xkeyboard-config.txt)），并和 [kbdlayout.info](https://kbdlayout.info/) 上列出的 Windows 键位核对过。图标来自 Google [Material Symbols](https://github.com/google/material-design-icons)（Apache 2.0）。
