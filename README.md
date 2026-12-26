<p align="center"><img src="docs/pictures/banner.png" alt="PlugAs：让手机顶替电脑缺的那一样，键盘、U 盘、摄像头、副屏，电脑上不用装东西"></p>

<p align="center">
<a href="../../actions"><img src="../../actions/workflows/build.yml/badge.svg" alt="自动编译的结果"></a>
<br><b>简体中文</b> · <a href="README.en.md">English</a>
</p>

# PlugAs

**电脑缺什么，安卓手机就当什么。** 插根数据线，或者走蓝牙，手机就变成键盘、U 盘、摄像头、副屏等 20 多种设备。用完点一下，又是普通手机。

免费、开源，没有广告，不要账号，也没有联网权限。

> [!WARNING]
> **内核 4.19 或更老的手机先别装。** 有一台安卓 13、内核 4.19 的手机装了测试版之后反复自己重启，原因还没查清。已经装了的：先拔掉数据线，卸载 PlugAs，再重启一次手机。内核版本在手机的“设置 → 我的设备 → 全部参数”里能看到。

> [!IMPORTANT]
> **现在是测试版。** 只有无线副屏在一台真手机上成功过，其余的只在虚拟机里，或者对着假扮的设备试过。请先用不重要的手机、电脑和文件试。

## 能当什么

| | |
| --- | --- |
| 🔵 **操控** | 键盘、鼠标、触摸屏、手柄、扫码枪、手写板、方向盘、旋钮、电视遥控器 |
| 🟠 **存储** | U 盘、光驱（都能给电脑装系统）、NFC 名片和网址 |
| 🔴 **影音** | 摄像头、Windows 无线副屏、Linux 插线副屏、音箱和麦克风 |
| 🟣 **音乐** | MIDI 琴键 |
| 🟢 **开发** | 串口、GPS 接收器、打印机（收成 PDF）、光线和方向感应、蓝牙信标、USB 网卡 |
| 🟡 **安全** | 登录用的安全密钥、读卡器（不读银行卡） |

每一种怎么用、测到哪了，见[设备一览](docs/DEVICES.md)。

<p align="center">
<img src="docs/pictures/screen.png" width="24%" alt="无线副屏：照着三步做，电脑按 Win + K 就能连">
<img src="docs/pictures/drive.png" width="24%" alt="用手机里的镜像当 U 盘">
<img src="docs/pictures/gamepad.png" width="24%" alt="手柄：双摇杆、方向键和 12 个按键">
<img src="docs/pictures/bluetooth.png" width="24%" alt="走蓝牙，选要连的电脑、平板或电视">
</p>
<p align="center"><img src="docs/pictures/board.png" width="97%" alt="手机横过来，是一整块电脑键盘"></p>

<sub>图是在电脑上画出来的 App 界面，里面的数据是示例。</sub>

## 我的手机能用吗

都要安卓 9 以上。

| 你的手机 | 能用什么 |
| --- | --- |
| **没有 root** | 走蓝牙：键盘、鼠标、手柄、扫码枪、旋钮。不用连线：NFC 名片和安全密钥（手机要有 NFC）、电视遥控器（要有红外头）、蓝牙信标 |
| **已经 root** | 上面这些，再加所有插线的设备。手机的内核也要支持，App 会自己检测，不能用的写明原因 |
| **已经 root，安卓 13 以上** | 再加 Windows 无线副屏 |

插线为什么要 root：手机在电脑上是什么设备由安卓系统决定，普通 App 改不了。

## 怎么开始

还没有正式版。想先试的话：

1. **装上：** 在 [Actions](../../actions) 页打开最新一次成功的编译，下载底部的 `plugas-debug-apk`（要登录 GitHub），或者自己[编译](#编译)。
2. **检测：** 打开 App，看这台手机能当哪些设备。要插线就先点一次“检测 USB”。
3. **用：** 选一样，点“插上”。第一次只试 30 秒，不点“继续用”就自动恢复。

副屏、蓝牙和安全密钥各有几步要注意，见[使用说明](docs/GUIDE.md)。

## 测到哪了

| 在哪试的 | 结果 |
| --- | --- |
| **真手机** | 只有一台，安卓 13、内核 4.19，装的是早期测试版。连 Windows 当无线副屏成功，画面和声音都通。插线的设备用不了，蓝牙没开起来，手机还反复重启。之后的版本还没上过真手机 |
| **虚拟机** | Linux 内核 5.15、6.8、7.0。插线的设备在三个内核上都通过；另外试过从手机开机装系统、连打 1 万键、U 盘弹出 100 次、拔插 20 次 |
| **没试过** | Mac；除无线副屏以外的 Windows；真的蓝牙连接、NFC、红外、摄像头和感应器 |

## 会不会弄坏手机的 USB

- **不改你手机原来的设置。** 只是先断开，用完再接上。
- **没把握就不碰。** 内核证明不了容得下新设备，就完全不动 USB，点同意也不行。
- **出错自动还原。** App 崩溃、被关掉或者切换失败，后台会把 USB 还给手机。
- **重启就复原。** 不写任何开机设置。

虚拟机里能弄坏的都故意弄坏试过，每一种情况列在[保护清单](docs/PROTECTION.md)里。用到哪些权限，见[使用说明](docs/GUIDE.md#它会用到哪些权限)。

## 不做什么

不复制门禁卡、公交卡和银行卡；不做插上就自动执行的攻击脚本；不冒充别的品牌，也不帮忙绕过游戏机的限制。

## 编译

不需要 Android SDK 和 Gradle，一台 Ubuntu 24.04 就够：

```bash
sudo apt install openjdk-21-jdk-headless maven zip unzip aapt apksigner zipalign dalvik-exchange dexdump
tools/build-apk.sh      # 生成 build/plugas-debug.apk
tools/run-tests.sh      # 单元测试
```

同样的代码、工具和签名，每次编出来都一个字节不差。`lab/` 是虚拟机测试，真的插拔每一种设备，用法写在 `lab/run.sh` 开头。

## 反馈和参与

- **遇到问题：** App 右上角的虫子图标能生成一份报告，里面没有序列号、账号和文件名。自己看一遍，再贴到 [Issues](../../issues)。
- **想改代码：** 先看 [CLAUDE.md](CLAUDE.md) 里不能碰的规则。
- **改过什么：** 见[版本说明](CHANGELOG.md)。

## 许可证和致谢

GPL-3.0，见 [LICENSE](LICENSE)。

做法学自 tejado 的 [USB Gadget Tool](https://github.com/tejado/android-usb-gadget)（GPL-3.0）：用 ConfigFS 新建独立的设备、从内核读取节点编号、让键盘灯走控制通道。PlugAs 的代码是全新写的。键盘布局取自 [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config)（[许可证](docs/licenses/xkeyboard-config.txt)），并和 [kbdlayout.info](https://kbdlayout.info/) 上列出的 Windows 键位核对过。遥控码取自 [Flipper Zero 的固件](https://github.com/flipperdevices/flipperzero-firmware)（GPL-3.0），三星和 LG 的菜单键取自 Home Assistant 的 [infrared-protocols](https://github.com/home-assistant-libs/infrared-protocols)（MIT）。图标来自 Google [Material Symbols](https://github.com/google/material-design-icons)（Apache 2.0）。
