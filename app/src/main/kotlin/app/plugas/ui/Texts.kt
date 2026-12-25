// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import app.plugas.Host
import app.plugas.Radio
import app.plugas.core.Category
import app.plugas.core.CheckStep
import app.plugas.core.ComboProblem
import app.plugas.core.DeviceKind
import app.plugas.core.PlugError
import app.plugas.core.Reason
import app.plugas.core.Target
import java.util.Locale

/**
 * Every word the app shows, in both languages next to each other so that neither falls behind. The
 * phone's language decides, or from Android 13 on the one set for this app; anything but Chinese
 * gets English.
 */
object Texts {
    private fun say(zh: String, en: String) = if (Locale.getDefault().language == "zh") zh else en

    const val APP = "PlugAs"
    val UNTESTED get() = say(
        "测试版：代码只在电脑上测试过，还没有在真手机上测试过。先用不重要的电脑和文件试。",
        "Test version: the code has only been tested on a computer, never on a real phone. Try it with a computer and files that don't matter.",
    )
    val UNTESTED_SHORT get() = say("测试版，还没在真手机上测过", "Test version, not yet tried on a real phone")

    // Words used in many places
    val BACK get() = say("返回", "Back")
    val GO_ON get() = say("继续", "Continue")
    val CANCEL get() = say("取消", "Cancel")
    val CLOSE get() = say("知道了", "OK")
    val PLUG get() = say("插上", "Plug in")
    val UNPLUG get() = say("断开并恢复", "Unplug")
    val REFRESH get() = say("刷新", "Refresh")
    val SEND get() = say("发送", "Send")
    fun list(items: List<String>) = items.joinToString(say("、", ", "))
    fun names(kinds: Collection<DeviceKind>) = list(kinds.sorted().map { name(it) })

    // First start
    val ROOT_TITLE get() = say("先给 PlugAs root 权限", "PlugAs needs root")
    val ROOT_BODY get() = say(
        "改 USB 身份要用到 root。点下面的按钮，再在 Magisk、KernelSU 或 APatch 的弹窗里点允许。",
        "Changing what the phone is on USB takes root. Tap the button, then allow it in Magisk, KernelSU or APatch.",
    )
    val ROOT_BUTTON get() = say("授权并开始检测", "Allow and check this phone")
    val ROOT_REFUSED get() = say(
        "没拿到 root 权限，手机的 USB 没有动过。请到 root 管理器里允许 PlugAs，再点一次。",
        "Root was not given, and USB is unchanged. Allow PlugAs in your root manager, then tap again.",
    )
    val CAN_BE get() = say("它能让手机变成", "What it can turn a phone into")

    val ROOT_ASKING get() = say("正在等 root 授权", "Waiting for root")
    val SCANNING get() = say("正在检测这台手机", "Checking this phone")
    val CHECKING get() = say("正在体检，大约 20 秒，先别拔线", "Self-check, about 20 seconds. Keep the cable in")
    val PLUGGING get() = say("正在切换 USB", "Switching USB")
    val UNPLUGGING get() = say("正在恢复 USB", "Giving USB back")

    // Start screen
    val NOW_NORMAL get() = say("现在是普通手机", "Just a phone for now")
    val NOW_NORMAL_HINT get() = say("插上数据线，选一样就变", "Connect the cable and pick one")
    val NOW_NORMAL_AIR get() = say("插线或用蓝牙，选一样就变", "Cable or Bluetooth, pick one")
    val DIAGNOSE get() = say("诊断", "Diagnostics")
    val LAST get() = say("上次用的", "Last used")
    val POPULAR get() = say("常用", "Popular")
    val COMBO get() = say("几样一起插", "Several at once")
    val RESULT get() = say("检测结果", "What works here")
    fun more(category: String) = say("查看$category", "Show $category")

    // What this phone can be
    fun readyCount(n: Int) = say("种现在就能用", if (n == 1) "kind works now" else "kinds work now")
    fun otherCounts(system: Int, planned: Int, no: Int): String {
        val parts = ArrayList<String>()
        if (system > 0) parts.add(say("$system 种安卓自带", "$system built into Android"))
        if (planned > 0) parts.add(say("$planned 种还在做", "$planned in the works"))
        if (no > 0) parts.add(say("$no 种用不了", "$no not possible"))
        return if (parts.isEmpty()) "" else say("另有 ", "Also ") + parts.joinToString(say("，", ", "))
    }
    val SECTION_READY get() = say("能用", "Works")
    val SECTION_SYSTEM get() = say("安卓自带，PlugAs 带你过去", "Built into Android, PlugAs takes you there")
    val SECTION_PLANNED get() = say("手机支持，功能还在做", "Possible here, still being built")
    val SECTION_NO get() = say("这台手机用不了", "Not possible on this phone")
    val PLANNED_SHORT get() = say("还在做", "In the works")
    val NO_SHORT get() = say("这台手机用不了", "Not on this phone")
    val EMPTY_READY get() = say(
        "没有检测到能用的，手机的 USB 没有动过。请把诊断报告发给开发者。",
        "Nothing usable was found, and USB is unchanged. Please send the diagnostic report to the developer.",
    )
    val START get() = say("开始用", "Start")
    val RESCAN get() = say("重新检测", "Check again")
    fun cant(kind: DeviceKind) = say("${name(kind)}：用不了", "${name(kind)}: not possible")
    fun cantBody(r: Reason) = say(
        "${reason(r)}。\n\n这是手机系统内核决定的，换一个带这个驱动的内核才可能支持。",
        "${reason(r)}.\n\nThe phone's kernel decides this. Only another kernel could change it.",
    )
    fun planned(kind: DeviceKind) = say("${name(kind)}：还没做好", "${name(kind)}: not ready yet")
    val PLANNED_BODY get() = say(
        "这台手机的内核带这个驱动，PlugAs 之后的版本会把功能补上。",
        "This phone's kernel has the driver. A later version of PlugAs will use it.",
    )
    val OPEN_SETTINGS get() = say("打开设置", "Open settings")
    val TETHER_BODY get() = say(
        "安卓自带 USB 网络共享，会自动分配地址，比自己模拟更稳。插上数据线，在下一页打开“USB 网络共享”。",
        "Android has USB tethering, which also hands out addresses. Connect the cable and turn on USB tethering on the next page.",
    )
    val WEBCAM_BODY get() = say(
        "安卓 14 起，很多手机自带摄像头模式。插上数据线，在系统的 USB 选项里选“网络摄像头”。\n\n没有这一项，说明厂商没开放；PlugAs 自己的摄像头功能排在后面做。",
        "Many phones have a webcam mode since Android 14. Connect the cable and pick Webcam in the USB settings.\n\nIf it isn't there, the maker left it out. PlugAs will get a webcam of its own later.",
    )

    // Several at once
    val COMBO_HINT get() = say("点选几样，一起插到电脑上", "Pick a few and plug them in together")
    val COMBO_OK get() = say("可以一起用", "These go together")

    // Cable or Bluetooth
    fun wayTitle(kind: DeviceKind) = say("${name(kind)}：怎么连？", "${name(kind)}: cable or Bluetooth?")
    val WAY_BODY get() = say(
        "USB 线最快，开机画面里也能用。蓝牙不用线，平板、电视和别的手机也能连。",
        "The cable is fastest and works in the start-up screens too. Bluetooth takes no cable and also reaches tablets, TVs and other phones.",
    )
    val WAY_USB get() = say("USB 线", "USB cable")
    val WAY_BLUETOOTH get() = say("蓝牙", "Bluetooth")
    val OVER_BLUETOOTH get() = say("走蓝牙", "Over Bluetooth")
    val BT_FREE_TITLE get() = say("没有 root 也能用", "No root needed")
    val BT_FREE_BODY get() = say(
        "这几样走蓝牙就行，电脑、平板、电视和别的手机都能连。",
        "These work over Bluetooth, with computers, tablets, TVs and other phones.",
    )
    val BT_PERMISSION_TITLE get() = say("需要蓝牙权限", "Bluetooth permission")
    val BT_PERMISSION_BODY get() = say(
        "系统把它叫“附近的设备”。PlugAs 只用它让别的设备找到这部手机，不会搜索周围，也不会用来定位。",
        "Android calls it “Nearby devices”. PlugAs only uses it to be found by other devices. It never searches around you or looks up where you are.",
    )
    fun radio(r: Radio) = when (r) {
        Radio.UNKNOWN -> say("蓝牙键鼠：还没检查", "Bluetooth keyboard: not checked yet")
        Radio.NONE -> say("这台设备没有蓝牙", "This device has no Bluetooth")
        Radio.OFF -> say("蓝牙键鼠：蓝牙没开，打开后才能检查", "Bluetooth keyboard: Bluetooth is off, so there is no telling")
        Radio.CLOSED -> say("蓝牙键鼠：厂商没有开放", "Bluetooth keyboard: left out by the maker")
        Radio.OPEN -> say("蓝牙键鼠：这台手机开放了，不用 root", "Bluetooth keyboard: possible here, without root")
    }
    val CONNECTING_BLUETOOTH get() = say("正在打开蓝牙键鼠", "Getting Bluetooth ready")
    val CLOSING_BLUETOOTH get() = say("正在断开蓝牙", "Disconnecting Bluetooth")
    val BT_WAITING get() = say("还没连上，选一台设备", "Not connected. Pick a device")
    val BT_CALLING get() = say("正在连接", "Connecting")
    fun connected(name: String) = say("已连上 $name", "Connected to $name")
    val BT_STALLED get() = say("对方没有收到，刚才的输入已经丢弃。", "The other end isn't listening. The last input was dropped.")
    val CONNECT get() = say("连接", "Connect")
    val DISCONNECT get() = say("断开", "Disconnect")
    val HOSTS_KNOWN get() = say("配过对的设备", "Paired devices")
    val HOSTS_NONE get() = say("还没有配过对的电脑、平板或电视。", "No computer, tablet or TV is paired yet.")
    val HOST_NEW get() = say("连一台新设备", "Connect a new device")
    fun hostSteps(phone: String) = listOf(
        say("点下面的按钮，让别人在 2 分钟内能找到这部手机。", "Tap the button below, so that others can find this phone for 2 minutes."),
        if (phone.isEmpty()) say("在对方的蓝牙设置里找到这部手机，点它。", "Find this phone in the other device's Bluetooth settings and tap it.")
        else say("在对方的蓝牙设置里点“$phone”。", "Tap “$phone” in the other device's Bluetooth settings."),
        say("两边的数字一样，再点配对。", "If both show the same number, agree to pair."),
    )
    val HOST_FIND_ME get() = say("让别人找到这部手机", "Let others find this phone")
    val HOST_AGAIN get() = say(
        "以前就配过对、却当不了键盘？两边都删掉这条配对，回到这里重新配一次。",
        "Paired before, but it isn't a keyboard there? Remove the pairing on both sides, then pair again from here.",
    )
    fun host(type: Host.Type) = when (type) {
        Host.Type.COMPUTER -> say("电脑", "Computer")
        Host.Type.PHONE -> say("手机或平板", "Phone or tablet")
        Host.Type.SCREEN -> say("电视或音视频设备", "TV or the like")
        Host.Type.OTHER -> say("其他设备", "Other device")
    }

    // Before plugging in
    val WARN_TITLE get() = say("插上之前", "Before you plug in")
    val WARN_BODY get() = say(
        "手机变成别的设备时，USB 调试和传文件会先断开。点“断开并恢复”就会回来，实在不行，重启手机一定会恢复。\n\n第一次用某种设备时先试 30 秒，不点“正常，继续用”就自动恢复。\n\n如果正在传文件，先等它传完。",
        "While the phone is another device, USB debugging and file transfer are off. Unplug brings them back, and a restart always does.\n\nThe first time you use a device it is a 30-second trial: unless you tap “Works, keep it”, the phone goes back by itself.\n\nIf files are being copied, let that finish first.",
    )
    val WARN_AGAIN get() = say("以后不再提示", "Don't show this again")

    // While plugged in
    val STATE_READY get() = say("电脑已经认出来了", "The computer found it")
    val STATE_WAITING get() = say("等电脑连接，请插上数据线", "Waiting. Connect the cable")
    val STATE_NEGOTIATING get() = say("电脑正在识别", "The computer is looking at it")
    val STATE_SUSPENDED get() = say("电脑休眠了，或者停用了这个设备", "The computer sleeps, or turned it off")
    val STATE_UNKNOWN get() = say("这台手机不报告连接状态，直接试就行", "This phone doesn't report the connection. Just try it")
    val STALLED get() = say("电脑没有在接收，刚才的输入已经丢弃。", "The computer isn't listening. The last input was dropped.")

    val TRIAL_KEEP get() = say("正常，继续用", "Works, keep it")
    fun trial(seconds: Long) = say("先试一下，$seconds 秒后自动恢复", "Trial: back to normal in $seconds s")
    val TRIAL_OVER get() = say(
        "30 秒到了，已经自动恢复手机原来的 USB。想一直用，再插一次，点“$TRIAL_KEEP”。",
        "The 30 seconds are over and the phone's own USB is back. To keep it, plug in again and tap “$TRIAL_KEEP”.",
    )

    // Self-check
    val CHECK_TITLE get() = say("一键体检", "Self-check")
    val CHECK_BODY get() = say(
        "自动当一次鼠标再断开，看手机原来的 USB 能不能回来。先用数据线连上电脑，大约 20 秒。",
        "Becomes a mouse for a moment and goes back, to see whether the phone's own USB returns. Connect a computer first. About 20 seconds.",
    )
    val CHECK_BUTTON get() = say("开始体检", "Start the check")
    val CHECK_NONE get() = say("这台手机没有能用来体检的设备。", "This phone has no device the check could use.")
    val CHECK_GOOD get() = say("体检通过，手机原来的 USB 能回来。", "Passed. The phone's own USB comes back.")
    val CHECK_NO_COMPUTER get() = say(
        "手机的 USB 能还原，但没等到电脑。插好数据线再体检一次，结果更准。",
        "USB comes back, but no computer answered. Connect one and check again for a better answer.",
    )
    val CHECK_BAD get() = say(
        "体检没通过。先别用 PlugAs，把诊断报告发给开发者。USB 不正常的话，重启手机就会恢复。",
        "The check failed. Don't use PlugAs yet, and send the diagnostic report to the developer. If USB misbehaves, a restart fixes it.",
    )
    fun step(s: CheckStep) = when (s) {
        CheckStep.BEFORE -> say("记下手机原来的 USB", "Note the phone's own USB")
        CheckStep.PLUG -> say("插上设备", "Plug the device in")
        CheckStep.COMPUTER -> say("电脑认出设备", "The computer finds it")
        CheckStep.INPUT -> say("发送输入", "Send input")
        CheckStep.UNPLUG -> say("断开设备", "Unplug the device")
        CheckStep.BACK -> say("手机原来的 USB 回来", "The phone's own USB is back")
    }

    // After a restart in the middle of something
    fun crashed(kinds: List<DeviceKind>) = if (kinds.isEmpty()) say(
        "上次检测到一半，手机重启了，相关的检测先跳过了。",
        "The phone restarted during the last check, so that part is skipped now.",
    ) else say(
        "上次当“${names(kinds)}”的时候，手机重启了。如果不是你自己重启的，先别再用它，把诊断报告发给开发者。",
        "The phone restarted while it was: ${names(kinds)}. If that wasn't you, leave it alone and send the diagnostic report to the developer.",
    )
    val CRASH_BUTTON get() = say("知道了，重新检测", "OK, check again")

    // Drives
    val EJECT_TITLE get() = say("在电脑上弹出了吗？", "Ejected on the computer?")
    val EJECT_BODY get() = say(
        "这个 U 盘允许电脑写入。没弹出就断开，里面的文件可能损坏。先在电脑上点“安全删除”或“弹出”，再回来断开。",
        "The computer may write to this drive. Pulling it early can damage files. Eject it on the computer first.",
    )
    val EJECT_DONE get() = say("弹出了，断开", "Ejected, unplug")
    val PICK_CD get() = say("放哪张光盘", "Which disc")
    val PICK_DISK get() = say("用哪个 U 盘", "Which drive")
    val IMAGES_LOADING get() = say("正在找镜像文件", "Looking for images")
    val IMAGES_CREATING get() = say("正在新建，大的要等一会儿", "Creating it. Large ones take a while")
    val IMAGE_NEW get() = say("新建空白 U 盘", "New empty drive")
    val IMAGE_SIZE get() = say("新建多大的 U 盘？", "How big?")
    val IMAGE_SIZE_BODY get() = say("会占用同样大的手机空间。", "It takes the same space on the phone.")
    fun imageName(gigabytes: Long) = say("U盘-${gigabytes}GB", "USB-${gigabytes}GB")
    val IMAGES_NONE get() = say("还没有镜像", "No images yet")
    fun imagesHint(types: String) = say(
        "把 $types 文件放进手机的“下载”或“PlugAs”文件夹，再点刷新。",
        "Put $types files into the phone's Download or PlugAs folder, then refresh.",
    )
    val CD_TYPES = ".iso"
    val DISK_TYPES get() = say(".img 或 .iso", ".img or .iso")
    val WRITABLE get() = say("允许电脑写入", "Computer may write")
    val CD_TOO_BIG get() = say(
        "超过 2.2 GB，当光驱会被截断。返回选“U 盘”，多数系统安装镜像也能用。",
        "Over 2.2 GB a disc would be cut off. Go back and use it as a USB drive, which works for most installers.",
    )
    val DISK_WRITABLE get() = say("电脑可以读写", "The computer can read and write")
    val DISK_READ_ONLY get() = say("电脑只能读", "The computer can only read")
    val DISK_END get() = say("用完怎么拔", "When you're done")
    val DISK_END_WRITABLE get() = say(
        "先在电脑上弹出（安全删除）U 盘，再点右上角“断开并恢复”。直接断开可能弄坏里面的文件。\n\n插着的时候，不要在手机上打开、移动或删除这个镜像。",
        "Eject the drive on the computer, then tap Unplug at the top. Unplugging first can damage files.\n\nDon't open, move or delete the image on the phone while it is plugged in.",
    )
    val DISK_END_READ_ONLY get() = say(
        "电脑只是读取，不会改动镜像，用完直接点右上角“断开并恢复”。",
        "The computer only reads and can't change the image. Just tap Unplug at the top.",
    )

    // Feedback
    val FEEDBACK_TITLE get() = say("刚才好用吗？", "Did it work?")
    val FEEDBACK_BODY get() = say(
        "你的回答只记在这台手机上，会写进诊断报告，方便知道哪些功能在真机上可用。",
        "Your answer stays on this phone and goes into the diagnostic report, to show what works on real phones.",
    )
    val FEEDBACK_GOOD get() = say("好用", "It worked")
    val FEEDBACK_BAD get() = say("有问题", "Something was wrong")
    val FEEDBACK_SKIP get() = say("没试", "Didn't try")
    val CONFIRMED get() = say("你确认过好用", "You confirmed it works")
    val NOT_CONFIRMED get() = say("未经真机验证", "Not proven on a real phone")
    val REPORTED_BAD get() = say("你反馈过有问题", "You reported a problem")

    // Notification
    val NOTIFICATION_CHANNEL get() = say("正在当别的设备", "Phone is another device")
    val NOTIFICATION_TITLE get() = say("手机正在当别的 USB 设备", "The phone is another USB device")
    val NOTIFICATION_BLUETOOTH_TITLE get() = say("手机正在当蓝牙键鼠", "The phone is a Bluetooth device")
    val NOTIFICATION_BLUETOOTH_TEXT get() = say("用完点“断开”，手机就不再是键盘和鼠标。", "Tap Disconnect when you're done.")
    val NOTIFICATION_TEXT get() = say(
        "用完点“断开并恢复”，USB 调试和传文件就会回来。", "Tap Unplug to get USB debugging and file transfer back.",
    )

    // Keyboard
    val TYPE_HERE get() = say("打什么，电脑就出什么", "Type here, it appears there")
    val TYPING get() = say("打字", "Typing")
    val TYPE_LONG get() = say("或者写好一段，一次打过去", "Or write it all, then send it")
    val TYPE_SEND get() = say("打到电脑上", "Type it on the computer")
    val SHORTCUTS get() = say("常用操作（Windows）", "Shortcuts (Windows)")
    val KEY_ENTER get() = say("回车", "Enter")
    val KEY_BACKSPACE get() = say("退格", "Bksp")
    val KEY_PAGE_UP get() = say("上翻", "PgUp")
    val KEY_PAGE_DOWN get() = say("下翻", "PgDn")
    val KEY_PRINT get() = say("截屏", "PrtSc")
    val DO_COPY get() = say("复制", "Copy")
    val DO_PASTE get() = say("粘贴", "Paste")
    val DO_UNDO get() = say("撤销", "Undo")
    val DO_ALL get() = say("全选", "Select all")
    val DO_SAVE get() = say("保存", "Save")
    val DO_DESKTOP get() = say("显示桌面", "Desktop")
    val DO_LOCK get() = say("锁屏", "Lock")
    val DO_RUN get() = say("运行", "Run")
    val DO_SWITCH get() = say("切换窗口", "Switch window")
    val DO_TASKS get() = say("任务管理器", "Task Manager")
    val NO_CHINESE get() = say(
        "USB 键盘只能发按键，打不出中文。电脑要切到英文输入，键盘布局要和上面选的一样。",
        "A USB keyboard sends keys, not letters, so the computer has to use the layout chosen above.",
    )
    fun skipped(characters: String) = say("这些字符打不出来，已跳过：$characters", "Skipped, no key for: $characters")
    fun tooLong(limit: Int) = say("一次最多打 $limit 个按键，请分几次发。", "At most $limit keys at once. Please send it in parts.")
    val LAYOUT get() = say("电脑的键盘布局", "The computer's keyboard layout")
    val LAYOUT_BODY get() = say(
        "国内的电脑一般都是 English (US)。选错了，标点和部分字母会打错。",
        "Pick what is set on the computer, or signs and some letters come out wrong.",
    )
    val TARGET get() = say("电脑的系统", "The computer's system")
    fun target(t: Target) = when (t) {
        Target.ANY -> say("不确定", "Not sure")
        Target.WINDOWS -> "Windows"
        Target.LINUX -> say("Linux 或安卓", "Linux or Android")
    }
    val DELAY get() = say("测延迟", "Measure delay")
    val DELAY_RUNNING get() = say("正在测，几秒钟", "Measuring, a few seconds")
    val DELAY_NONE get() = say(
        "电脑没有回应大小写灯，量不出来。手机、电视和游戏机一般都不回应。",
        "The computer didn't answer with the Caps Lock light, so there is nothing to measure. Phones, TVs and consoles usually don't.",
    )
    fun delay(usual: String, most: String, n: Int) = say(
        "一般 $usual 毫秒，95% 在 $most 毫秒以内。\n\n量法：按 $n 次大小写键，等电脑把灯点亮，来回计时。单程比这更短。",
        "Usually $usual ms, 95% within $most ms.\n\nMeasured there and back: $n presses of Caps Lock, each until the computer switched the light. One way is shorter.",
    )

    // A whole keyboard
    val BOARD get() = say("整块键盘", "Full keyboard")
    val BOARD_OPEN get() = say("横过来，用整块键盘", "Turn for the full keyboard")
    val TURN get() = say("横竖切换", "Turn the screen")
    val FN_SPACE get() = say("Fn + 空格：换鼠标", "Fn + Space: mouse")
    val TO_MOUSE get() = say("换到鼠标", "To the mouse")

    // Mouse
    val PAD get() = say("触控板", "Touchpad")
    val PAD_HINT get() = say("单指移动，双指滚动", "One finger moves, two scroll")
    val PAD_HINT_2 get() = say("轻点是左键，双指轻点是右键", "Tap to click, tap with two for a right click")
    val LEFT get() = say("左键", "Left")
    val RIGHT get() = say("右键", "Right")
    val MIDDLE get() = say("中键", "Middle")
    val SPEED get() = say("指针速度", "Pointer speed")
    val PREVIOUS get() = say("上一首", "Previous track")
    val PLAY get() = say("播放或暂停", "Play or pause")
    val NEXT get() = say("下一首", "Next track")
    val MUTE get() = say("静音", "Mute")
    val QUIETER get() = say("音量减", "Volume down")
    val LOUDER get() = say("音量加", "Volume up")
    val SLIDE_BACK get() = say("上一页", "Back")
    val SLIDE_SHOW get() = say("放映", "Show")
    val SLIDE_NEXT get() = say("下一页", "Next")

    // Touch screen
    val TOUCH_HINT get() = say("这块就是电脑的屏幕，点哪里就点哪里", "This area is the computer's screen")
    val TOUCH_TURN get() = say("横过手机，画面更大", "Turn the phone for more room")
    val TOUCH_NOTE get() = say("Windows 可能只认一根手指，还没试过", "Windows may see one finger only. Not tried yet")
    val TOUCH_SHAPE get() = say("比例", "Shape")
    val TOUCH_FILL get() = say("铺满", "Fill")

    // Gamepad
    val PAD_SELECT get() = say("选择", "Select")
    val PAD_START get() = say("开始", "Start")

    // Scanner
    val CAMERA_BODY get() = say(
        "扫码要用摄像头。画面只在手机上识别，不保存，也不会发出去。",
        "Scanning uses the camera. Pictures are read on the phone only, never kept or sent.",
    )
    val CAMERA_ALLOW get() = say("允许用摄像头", "Allow the camera")
    val CAMERA_FAILED get() = say(
        "摄像头打不开，可能正被别的 App 用着。电脑那边不受影响。",
        "The camera didn't open. Another app may be using it. The computer isn't affected.",
    )
    val CAMERA_RETRY get() = say("再试一次", "Try again")
    val LIGHT get() = say("照明灯", "Light")
    val SCAN_HINT get() = say("对准二维码或条码，扫到就打进电脑", "Point at a code and it is typed on the computer")
    val SCAN_ENTER get() = say("每次扫完按回车", "Press Enter after each code")
    val SCAN_TOO_LONG get() = say("内容太长，没有打过去", "Too long, not typed")
    fun scanSkipped(characters: String) = say("少打了这些：$characters", "Left out: $characters")

    // Serial and MIDI
    val SERIAL_INPUT get() = say("发给电脑的文字", "Text for the computer")
    val SERIAL_HINT get() = say(
        "电脑上打开对应的 COM 口就能互发文字，波特率随便选。Windows 在设备管理器的“端口”里能看到编号。",
        "Open the COM port on the computer to exchange text, at any speed. Windows lists it under Ports in Device Manager.",
    )
    val MIDI_HINT get() = say(
        "在电脑的编曲软件里把 MIDI 输入选成 PlugAs。横过手机，琴键更宽。",
        "Pick PlugAs as the MIDI input in your music software. Turn the phone for wider keys.",
    )
    val OCTAVE_DOWN get() = say("低八度", "Lower")
    val OCTAVE_UP get() = say("高八度", "Higher")
    fun octave(n: Int) = say("C$n 起", "From C$n")

    // Diagnostics
    val RECOVER_TITLE get() = say("USB 不正常？", "USB trouble?")
    val RECOVER_BODY get() = say(
        "传文件或 USB 调试没回来时点这里。还不行就重启手机，PlugAs 不留任何开机设置，重启一定会恢复。",
        "Tap here if file transfer or USB debugging didn't come back. If that doesn't help, restart: PlugAs leaves nothing behind, so a restart always does.",
    )
    val RECOVER_SHORT get() = say("USB 不正常？点这里恢复", "USB trouble? Restore it")
    val RECOVER_BUTTON get() = say("恢复手机原来的 USB", "Restore the phone's own USB")
    val RECOVERED get() = say("已经恢复成手机原来的 USB。", "The phone's own USB is back.")
    val REPORT_TITLE get() = say("诊断报告", "Diagnostic report")
    val REPORT_BODY get() = say(
        "发给开发者就能看出问题在哪。里面没有序列号、账号和文件名，发之前可以自己看一遍。",
        "It shows the developer where the trouble is. It holds no serial number, account or file name, and you can read it first.",
    )
    val SHARE get() = say("分享", "Share")
    val COPY get() = say("复制", "Copy")
    val COPIED get() = say("已经复制。", "Copied.")
    val ABOUT_TITLE get() = say("关于 PlugAs", "About PlugAs")
    fun version(v: String) = say("版本 $v", "Version $v")
    val LICENSE_BODY get() = say(
        "PlugAs 是自由软件，按 GPL-3.0 发布。做法学自 tejado 的 USB Gadget Tool，代码是全新写的。图标来自 Google Material Symbols（Apache 2.0），键盘布局来自 xkeyboard-config。",
        "PlugAs is free software under the GPL-3.0. It learned from tejado's USB Gadget Tool; the code is all new. Icons are Google's Material Symbols (Apache 2.0), keyboard layouts come from xkeyboard-config.",
    )

    // About, for people who found the app on their phone and wonder what it is
    val TAGLINE get() = say("让手机插上电脑，就变成键盘、鼠标、U 盘和更多设备。", "Connect your phone and it becomes a keyboard, a mouse, a USB drive and more.")
    val INTRO get() = say(
        "电脑缺什么，手机就当什么。插根数据线，或者用蓝牙，电脑上不用装任何东西。",
        "Whatever the computer is missing, the phone can be. It takes a cable or Bluetooth, and nothing to install on the computer.",
    )
    val WHY_ROOT get() = say(
        "为什么要 root：手机插在电脑上是什么设备，由安卓系统决定，普通 App 改不了。PlugAs 只用 root 做这件事，断开或重启就恢复原样。走蓝牙不需要 root。",
        "Why root: Android decides what the phone is on USB, and normal apps can't change it. PlugAs uses root for that only. Unplugging or a restart undoes it. Bluetooth needs no root.",
    )
    val ABOUT_USES get() = say("能帮你做什么", "What it is good for")
    val ABOUT_USE_LIST get() = listOf(
        DeviceKind.KEYBOARD to say("键盘坏了，或者躺着操控电脑", "The keyboard broke, or the sofa is more comfortable"),
        DeviceKind.DISK to say("手边没有 U 盘，也能给电脑装系统", "Install a system without a USB stick at hand"),
        DeviceKind.SCANNER to say("盘点、记快递，扫到就进表格", "Stock and parcels go straight into a table"),
        DeviceKind.MOUSE to say("遥控器找不到了，手机走蓝牙操控电视", "The remote is gone: steer the TV over Bluetooth"),
        DeviceKind.GAMEPAD to say("朋友来了，手机就是第二个手柄", "A second gamepad when a friend drops by"),
    )
    val ABOUT_HOW get() = say("怎么用", "How to use it")
    val ABOUT_STEPS get() = listOf(
        say("用数据线把手机连到电脑，线要能传数据，不能只会充电。", "Connect the phone to the computer with a cable that carries data, not only power."),
        say("在首页选一样，点“插上”。第一次会先试 30 秒，好用就点“$TRIAL_KEEP”。", "Pick something on the start screen and plug it in. The first time is a 30-second trial: tap “$TRIAL_KEEP” if it works."),
        say("键盘、鼠标、手柄和扫码枪也能走蓝牙：选“$WAY_BLUETOOTH”，再挑要连的设备。", "Keyboard, mouse, gamepad and scanner also work over Bluetooth: pick “$WAY_BLUETOOTH”, then the device."),
        say("用完点“$UNPLUG”，手机就回到平常的样子。", "Tap “$UNPLUG” when you're done, and the phone is just a phone again."),
    )
    val ABOUT_SAFE get() = say("放心用", "Good to know")
    val ABOUT_SAFE_BODY get() = say(
        "没有联网权限，不会自己往外发任何东西；蓝牙不搜索周围，配对要两边都同意。没有广告，也不要账号。手机自己的 USB 设置只断开、不改动。",
        "No internet permission, so nothing is sent by itself. Bluetooth never searches around you, and both sides agree to pair. No ads and no account. The phone's own USB set-up is disconnected, never changed.",
    )
    val ABOUT_LINKS get() = say("联系和参与", "Contact")
    val LINK_REPO get() = say("GitHub 仓库", "GitHub repository")
    val LINK_REPO_BODY get() = say("源代码、使用说明和更新记录", "Source code, guide and changes")
    val LINK_ISSUES get() = say("反馈问题", "Report a problem")
    val LINK_ISSUES_BODY get() = say("在 GitHub 上提，附上诊断报告更快找到原因", "On GitHub. The diagnostic report helps a lot")
    val NO_BROWSER get() = say("没有能打开链接的 App，网址是：", "No app can open the link. The address is:")
    val LICENSE_TITLE get() = say("开源许可", "Licences")

    fun name(c: Category) = when (c) {
        Category.CONTROL -> say("操控", "Control")
        Category.STORAGE -> say("存储", "Storage")
        Category.MEDIA -> say("影音", "Media")
        Category.MUSIC -> say("音乐", "Music")
        Category.DEVELOP -> say("开发", "Develop")
        Category.SECURITY -> say("安全", "Security")
    }

    fun describe(c: Category) = when (c) {
        Category.CONTROL -> say("手机当键鼠、手柄和扫码枪", "Keyboard, mouse, gamepad and more")
        Category.STORAGE -> say("把手机里的镜像当 U 盘或光盘", "Images on the phone as drives and discs")
        Category.MEDIA -> say("手机当电脑的镜头和话筒", "The phone's camera and microphone")
        Category.MUSIC -> say("手机当琴键", "The phone as piano keys")
        Category.DEVELOP -> say("调试和联网用", "For debugging and networks")
        Category.SECURITY -> say("登录和读卡", "For sign-ins and cards")
    }

    fun name(k: DeviceKind) = when (k) {
        DeviceKind.KEYBOARD -> say("键盘", "Keyboard")
        DeviceKind.MOUSE -> say("鼠标", "Mouse")
        DeviceKind.GAMEPAD -> say("手柄", "Gamepad")
        DeviceKind.TOUCHSCREEN -> say("触摸屏", "Touch")
        DeviceKind.SCANNER -> say("扫码枪", "Scanner")
        DeviceKind.DISK -> say("U 盘", "USB drive")
        DeviceKind.CDROM -> say("光驱", "CD drive")
        DeviceKind.SERIAL -> say("串口", "Serial port")
        DeviceKind.NETWORK -> say("网卡", "Network")
        DeviceKind.MIDI -> say("MIDI 琴键", "MIDI keys")
        DeviceKind.SOUND_CARD -> say("麦克风和音箱", "Sound card")
        DeviceKind.WEBCAM -> say("摄像头", "Webcam")
        DeviceKind.SECURITY_KEY -> say("安全密钥", "Security key")
        DeviceKind.SMART_CARD -> say("读卡器", "Card reader")
        DeviceKind.PRINTER -> say("打印机", "Printer")
    }

    fun describe(k: DeviceKind) = when (k) {
        DeviceKind.KEYBOARD -> say("打字、快捷键和功能键", "Typing, shortcuts and function keys")
        DeviceKind.MOUSE -> say("触控板，加音量和播放键", "A touchpad with volume and media keys")
        DeviceKind.GAMEPAD -> say("双摇杆、方向键和按键", "Two sticks, a D-pad and buttons")
        DeviceKind.TOUCHSCREEN -> say("手指点哪里，电脑就点哪里", "Touch the computer's screen from here")
        DeviceKind.SCANNER -> say("用摄像头扫码，直接打进电脑", "Codes go from the camera to the computer")
        DeviceKind.DISK -> say("把手机里的镜像当 U 盘", "An image on the phone as a drive")
        DeviceKind.CDROM -> say("放 ISO，用来装系统", "An ISO as a disc, to install systems")
        DeviceKind.SERIAL -> say("和电脑互发文字，调试用", "Text both ways, for debugging")
        DeviceKind.NETWORK -> say("把手机的网络分给电脑", "The phone's internet for the computer")
        DeviceKind.MIDI -> say("在编曲软件里弹琴", "Play in your music software")
        DeviceKind.SOUND_CARD -> say("电脑用手机收音和放声", "The phone as microphone and speaker")
        DeviceKind.WEBCAM -> say("电脑开会时用手机镜头", "The phone's camera for calls")
        DeviceKind.SECURITY_KEY -> say("登录网站时当安全密钥", "Confirms sign-ins on websites")
        DeviceKind.SMART_CARD -> say("当接触式智能卡读卡器", "Reads smart cards")
        DeviceKind.PRINTER -> say("接住电脑打印的内容", "Catches what the computer prints")
    }

    fun reason(r: Reason) = when (r) {
        Reason.NONE -> ""
        Reason.NO_ROOT -> say("没有 root 权限", "No root")
        Reason.NO_CONFIGFS -> say("系统内核没开放 USB 配置", "The kernel doesn't allow USB changes")
        Reason.NO_CONTROLLER -> say("没找到 USB 控制器", "No USB controller found")
        Reason.DRIVER_MISSING -> say("系统内核里没有这个驱动", "The kernel lacks this driver")
        Reason.HID_SLOTS_FULL -> say("4 个键鼠类名额被别的程序占满了", "Other programs use all 4 input slots")
        Reason.PROBE_CRASHED -> say("上次检测它时手机重启了，已跳过", "The phone restarted while testing it, so it is skipped")
        Reason.GADGET_REFUSED -> say("手机厂商的内核不让新建 USB 设备", "The maker's kernel refuses new USB devices")
        Reason.PROBE_FAILED -> say("检测时内核报错，不确定能不能用", "The kernel reported an error, so it may not work")
    }

    fun problem(p: ComboProblem) = when (p) {
        ComboProblem.NOTHING_SELECTED -> say("还没有选", "Nothing picked yet")
        ComboProblem.NOT_BUILT_IN -> say("有的功能还没做好", "One of them isn't ready yet")
        ComboProblem.NOT_SUPPORTED -> say("有的这台手机不支持", "One of them isn't possible here")
        ComboProblem.TWO_DISKS -> say("U 盘和光驱只能选一个", "Pick either the drive or the disc")
        ComboProblem.HID_SLOTS -> say("操控类最多同时 4 种，现在不够了", "No more than 4 input devices at once")
        ComboProblem.ENDPOINTS_MAYBE -> say("选得有点多，不一定插得上", "That is a lot, it may not connect")
    }

    fun error(e: PlugError) = when (e) {
        PlugError.NO_CONFIGFS -> say("这台手机的内核没开放 USB 配置，没法模拟。", "This phone's kernel doesn't allow USB changes, so nothing can be emulated.")
        PlugError.NO_CONTROLLER -> say("没找到 USB 控制器。", "No USB controller was found.")
        PlugError.ALREADY_PLUGGED -> say("已经插着别的设备了，先断开它。", "Another device is plugged in. Unplug it first.")
        PlugError.NOT_PLUGGED -> say("现在没有插着设备。", "Nothing is plugged in.")
        PlugError.BAD_REQUEST -> say("这个组合用不了。", "This doesn't work together.")
        PlugError.BAD_IMAGE -> say(
            "这个镜像用不了。文件要放在手机存储里，名字以 .iso 或 .img 结尾，新建时不能和已有的重名。",
            "This image can't be used. It has to be in the phone's storage, end in .iso or .img, and a new one needs a new name.",
        )
        PlugError.CD_SIZE -> say(
            "这个文件不能当光驱：要在 0.6 MB 到 2.2 GB 之间，再大会被内核截断。可以改用“U 盘”。",
            "This file can't be a disc: that takes 0.6 MB to 2.2 GB, and the kernel cuts off the rest. Use it as a USB drive.",
        )
        PlugError.IMAGE_IN_USE -> say("这个镜像正被手机系统使用。", "The phone itself is using this image.")
        PlugError.BUILD_FAILED -> say("内核不接受这个设备。USB 没有动过，还是原来的样子。", "The kernel refused this device. USB is unchanged.")
        PlugError.SYSTEM_UNBIND_FAILED -> say("手机原来的 USB 断不开。USB 还是原来的样子。", "The phone's own USB didn't let go. USB is unchanged.")
        PlugError.BIND_FAILED -> say("插不上去，已经恢复成原来的 USB。可以少选几样再试。", "It didn't connect, and the phone's own USB is back. Try fewer at once.")
        PlugError.NODE_MISSING -> say("设备插上了但打不开，已经恢复成原来的 USB。", "The device couldn't be opened, and the phone's own USB is back.")
        PlugError.NODE_STUCK -> say("上次的设备还没完全放开。请重启手机再用，避免出问题。", "The last device hasn't let go. Please restart the phone first.")
        PlugError.RESTORE_INCOMPLETE -> say(
            "USB 没有完全恢复。先拔掉数据线再点一次恢复，还不行就重启手机，重启一定会恢复。",
            "USB isn't fully back. Pull the cable and restore again. If that fails, a restart always brings it back.",
        )
        PlugError.BLUETOOTH_OFF -> say("蓝牙没有打开。", "Bluetooth is off.")
        PlugError.BLUETOOTH_DENIED -> say("没有蓝牙权限。请在系统设置里允许 PlugAs 使用“附近的设备”。", "Bluetooth isn't allowed. Let PlugAs use “Nearby devices” in the settings.")
        PlugError.BLUETOOTH_CLOSED -> say("这台手机没有开放蓝牙键鼠功能，是厂商去掉的。可以改用 USB 线。", "The maker of this phone left out Bluetooth keyboards. Use the USB cable instead.")
        PlugError.BLUETOOTH_BUSY -> say(
            "蓝牙键鼠功能被占用了。同时只能有一个 App 用它，先关掉别的键鼠 App，再把蓝牙关开一次。",
            "Something else is using this. Only one app at a time can be a Bluetooth keyboard. Close the others, then turn Bluetooth off and on.",
        )
        PlugError.BLUETOOTH_LOST -> say("蓝牙断了：蓝牙被关掉，或者别的 App 接手了。", "Bluetooth ended: it was turned off, or another app took over.")
        PlugError.NO_SPACE -> say("手机空间不够。新建镜像后至少要剩 1 GB。", "Not enough space. 1 GB has to stay free.")
        PlugError.INTERNAL -> say("出错了。USB 会自动恢复，如果没有，请重启手机。", "Something went wrong. USB comes back by itself; if not, restart the phone.")
    }
}
