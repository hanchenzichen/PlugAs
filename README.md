# PlugAs

**让手机插上电脑，就变成键盘、鼠标、U 盘和更多设备。**

电脑缺什么，手机就当什么。插根数据线就行，电脑上不用装任何东西，用完点一下，手机就回到平常的样子。

[English](README.en.md)

<p>
<img src="docs/pictures/home.png" width="200" alt="首页，六类设备各一个颜色">
<img src="docs/pictures/mouse.png" width="200" alt="鼠标和键盘一起用">
<img src="docs/pictures/result.png" width="200" alt="检测结果：这台手机能当哪些设备">
<img src="docs/pictures/drive.png" width="200" alt="选一个镜像当 U 盘">
</p>
<p><img src="docs/pictures/board.png" width="620" alt="横过来是一整块电脑键盘"></p>

> **还是测试版：全部代码目前都没有在真手机上测试过。**
> 核心部分只在虚拟机的 Linux 内核里跑过，界面只在电脑上画出来看过，上面的图也是这样来的，数据是示例。请先用不重要的电脑和文件试。

## 能帮你做什么

- **键盘坏了，或者躺着操控电脑：** 手机当键盘和触控板，横过来是一整块电脑键盘，按住 Fn 再按空格就换到鼠标。
- **手边没有 U 盘：** 用手机里的 ISO 或 IMG 给电脑装系统，也能新建一个空白 U 盘拷文件。
- **盘点、记快递：** 扫到二维码或条码，内容直接打进电脑的表格。
- **朋友来了缺个手柄：** 手机就是第二个手柄。
- **编曲、调试：** 当 MIDI 琴键，或者当串口和电脑互发文字。

## 适合谁

手机已经 root 的人。手机插在电脑上是什么设备，由安卓系统决定，普通 App 改不了，所以必须有 root。PlugAs 只用它做这一件事，断开或重启就恢复原样。

没有广告，不要账号，也没有联网权限，不会自己往外发任何东西。摄像头权限只有打开扫码枪时才会问。

## 怎么开始

要准备的：安卓 9 以上、已经 root（Magisk、KernelSU 或 APatch）的手机，和一根能传数据的线。内核也要支持，这一点 App 会自己检测。

1. **装上：** 现在还没有正式版。可以在本仓库的 [Actions](../../actions) 页打开最新一次成功的编译，在页面底部下载 `plugas-debug-apk`（要登录 GitHub），也可以按下面的方法自己编译。这种安装包每次签名都不同，换新的之前要先卸载旧的。
2. **检测：** 打开 App，允许 root，它会告诉你这台手机能当哪些设备，不能的写明原因。
3. **体检：** 连上电脑，点“开始体检”。它会自动当一次鼠标再断开，看手机原来的 USB 能不能回来。
4. **用：** 选一样，点“插上”。第一次会先试 30 秒，不点“正常，继续用”就自动恢复。

谷歌从 2027 年起逐步要求开发者登记，PlugAs 还没有登记。如果手机不让装，可以用 `adb install`，或者在开发者选项里允许未验证开发者的应用。

## 能当哪些设备

| 设备 | 在 App 里怎么用 | 虚拟机 | 真手机 |
| --- | --- | --- | --- |
| 键盘 | 实时打字、整块键盘、快捷键、31 种布局 | 通过 | 未测 |
| 鼠标 | 触控板手势、滚动条、三个键、音量和播放键 | 通过 | 未测 |
| 触摸屏 | 手指点哪里，电脑就点哪里，最多 5 指 | 通过 | 未测 |
| 手柄 | 双摇杆、方向键、12 个按键 | 通过 | 未测 |
| 扫码枪 | 用摄像头扫二维码、商品码和快递码 | 打字通过，识别只用画出来的图测过，摄像头没测 | 未测 |
| U 盘 | 新建空白 U 盘，或用已有的 .img、.iso | 通过 | 未测 |
| 光驱 | 放 2.2 GB 以内的 ISO，更大的请当 U 盘用 | 通过 | 未测 |
| MIDI | 多指琴键 | 通过 | 未测 |
| 串口 | 和电脑互发文字 | 通过 | 未测 |
| USB 网卡、摄像头 | 带你去打开安卓自带的功能 | 不适用 | 未测 |
| 声卡、安全密钥、读卡器、打印机 | 只检测，功能还没做 | 部分检测 | 未测 |

“虚拟机通过”是指在 Linux 内核 5.15、6.8 和 7.0 里真的插拔过，电脑那一头也是 Linux，不是 Windows。哪一项在真机上确认可用，这里才会去掉“未测”。

几样可以一起插，操控类最多同时 4 种。界面有中文和英文，跟着手机的语言走。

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

App 右上角的虫子图标是“诊断”，能生成一份报告，里面没有序列号、账号和文件名。发之前可以自己看一遍，再贴到 [Issues](../../issues) 里。

想改代码，先看 [CLAUDE.md](CLAUDE.md) 里不能碰的规则。改完三种测试都要通过。各版本改了什么，见 [CHANGELOG.md](CHANGELOG.md)。

## 许可证和致谢

GPL-3.0，见 [LICENSE](LICENSE)。

做法学自 tejado 的 [USB Gadget Tool](https://github.com/tejado/android-usb-gadget)（GPL-3.0）：用 ConfigFS 新建独立的设备、从内核读取节点编号、让键盘灯走控制通道。PlugAs 的代码是全新写的。键盘布局取自 [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config)（[许可证](docs/licenses/xkeyboard-config.txt)），并和 [kbdlayout.info](https://kbdlayout.info/) 上列出的 Windows 键位核对过。图标来自 Google [Material Symbols](https://github.com/google/material-design-icons)（Apache 2.0）。
