// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import app.plugas.Host
import app.plugas.Radio
import app.plugas.Way
import app.plugas.core.Brand
import app.plugas.core.RemoteKey
import app.plugas.core.print.IppServer
import app.plugas.core.Category
import app.plugas.core.CheckStep
import app.plugas.core.ComboProblem
import app.plugas.core.DeviceKind
import app.plugas.core.PlugError
import app.plugas.core.Reason
import app.plugas.core.Target
import java.util.Locale
import kotlin.math.abs

/**
 * Every word the app shows, in both languages next to each other so that neither falls behind. The
 * phone's language decides, or from Android 13 on the one set for this app; anything but Chinese
 * gets English.
 */
object Texts {
    private fun say(zh: String, en: String) = if (Locale.getDefault().language == "zh") zh else en

    const val APP = "PlugAs"
    val UNTESTED get() = say(
        "测试版，大部分还没在真手机上测过。先用不重要的电脑和文件试。",
        "Test version, mostly not tried on real phones yet. Use a computer and files that don't matter.",
    )
    val UNTESTED_SHORT get() = say("测试版，大部分还没在真手机上测过", "Test version, mostly not tried on real phones yet")

    // Words used in many places
    val BACK get() = say("返回", "Back")
    val GO_ON get() = say("继续", "Continue")
    val CANCEL get() = say("取消", "Cancel")
    val CLOSE get() = say("知道了", "OK")
    val PLUG get() = say("插上", "Plug in")
    val UNPLUG get() = say("断开", "Unplug")
    val REFRESH get() = say("刷新", "Refresh")
    val SEND get() = say("发送", "Send")
    val OPEN get() = say("打开", "Open")
    fun list(items: List<String>) = items.joinToString(say("、", ", "))
    fun names(kinds: Collection<DeviceKind>) = list(kinds.sorted().map { name(it) })

    // First start
    val ROOT_TITLE get() = say("用 USB 要先给 root", "USB takes root")
    val ROOT_BODY get() = say("只用来换 USB 身份和打开副屏，断开或重启就复原。", "Only to change what the phone is on USB, and for the second screen. Unplugging or a restart undoes it.")
    val ROOT_BUTTON get() = say("授权并检测", "Allow and check")
    val ROOT_REFUSED get() = say(
        "没拿到 root，USB 没有动过。到 root 管理器里允许 PlugAs，再点一次。",
        "No root, and USB is unchanged. Allow PlugAs in your root manager, then tap again.",
    )

    val ROOT_ASKING get() = say("正在等 root 授权", "Waiting for root")
    val SCANNING get() = say("正在检测这台手机", "Checking this phone")
    val CHECKING get() = say("正在体检，先别拔线", "Self-check. Keep the cable in")
    fun opening(way: Way) = when (way) {
        Way.USB -> say("正在切换 USB", "Switching USB")
        Way.BLUETOOTH -> say("正在打开蓝牙键鼠", "Getting Bluetooth ready")
        Way.DIRECT -> say("正在打开副屏", "Opening the second screen")
        Way.NFC -> say("正在打开 NFC", "Getting NFC ready")
    }
    fun closing(way: Way) = when (way) {
        Way.USB -> say("正在恢复 USB", "Giving USB back")
        Way.BLUETOOTH -> say("正在断开蓝牙", "Disconnecting Bluetooth")
        Way.DIRECT -> say("正在关掉副屏", "Closing the second screen")
        Way.NFC -> say("正在停止", "Stopping")
    }

    // Start screen
    val NOW_NORMAL get() = say("现在是普通手机", "Just a phone for now")
    val DIAGNOSE get() = say("诊断", "Diagnostics")
    val LAST get() = say("上次用的", "Last used")
    val POPULAR get() = say("常用", "Popular")
    val COMBO get() = say("几样一起插", "Several at once")
    val RESULT get() = say("检测结果", "What works here")
    fun more(category: String) = say("查看$category", "Show $category")

    // What this phone can be
    fun readyCount(n: Int) = say("种现在就能用", if (n == 1) "kind works now" else "kinds work now")
    fun otherCounts(maybe: Int, system: Int, planned: Int, no: Int, untried: Boolean): String {
        val parts = ArrayList<String>()
        if (maybe > 0) parts.add(say("$maybe 种可以试", "$maybe to try"))
        if (system > 0) parts.add(say("$system 种安卓自带", "$system built into Android"))
        if (planned > 0) parts.add(say("$planned 种还在做", "$planned in the works"))
        if (no > 0) parts.add(if (untried) say("$no 种待检测", "$no to check") else say("$no 种用不了", "$no not possible"))
        return if (parts.isEmpty()) "" else say("另有 ", "Also ") + parts.joinToString(say("，", ", "))
    }
    val SECTION_READY get() = say("能用", "Works")
    val SECTION_MAYBE get() = say("可以试", "Worth a try")
    val SECTION_SYSTEM get() = say("安卓自带", "Built into Android")
    val SECTION_PLANNED get() = say("还在做", "In the works")
    val SECTION_NO get() = say("这台手机用不了", "Not on this phone")
    val SECTION_UNTRIED get() = say("检测 USB 后才知道", "Check USB to find out")
    val PLANNED_SHORT get() = say("还在做", "In the works")
    val NO_SHORT get() = say("用不了", "Not here")
    val UNTRIED_SHORT get() = say("待检测", "Not checked")
    val EMPTY_READY get() = say(
        "没有检测到能用的，USB 没有动过。请把诊断报告发给开发者。",
        "Nothing usable was found, and USB is unchanged. Please send the diagnostic report.",
    )
    val START get() = say("开始用", "Start")
    val RESCAN get() = say("重新检测", "Check again")
    fun cant(kind: DeviceKind) = say("${name(kind)}：用不了", "${name(kind)}: not possible")
    fun cantBody(r: Reason) = when (r) {
        Reason.USB_ONE_ONLY -> say(
            "没法确认这台手机容得下第二个 USB 设备。容不下的手机硬加一个，再插线就会重启，所以 PlugAs 不碰它的 USB。\n\n副屏和蓝牙不受影响。",
            "Nothing proves that this phone has room for a second USB device. Phones without room restart at the next cable once a second one was tried. So PlugAs leaves its USB alone.\n\nThe second screen and Bluetooth are not affected.",
        )
        Reason.USB_RESTARTED -> USB_RESTARTED_BODY
        Reason.OLD_ANDROID, Reason.BEFORE_ANDROID_11, Reason.NO_NFC, Reason.NO_DIRECT, Reason.USB_UNTRIED -> say("${reason(r)}。", "${reason(r)}.")
        else -> say("${reason(r)}，这是手机厂商定的，App 改不了。", "${reason(r)}. That is up to the maker, and no app can change it.")
    }

    // Before USB is touched for the first time
    val USB_TRY_TITLE get() = say("检测 USB", "Check USB")
    val USB_TRY_SHORT get() = say("U 盘、摄像头这些要先检测一次", "Needed once for the USB drive, the webcam and more")
    val USB_TRY_BODY get() = say(
        "先拔掉数据线。\n\nPlugAs 会试着在手机里加一个 USB 设备，马上再去掉。有些老手机不让加，检测完要重启一次才能再插线。",
        "Pull the cable first.\n\nPlugAs adds a USB device to the phone for a moment. Some older phones refuse, and then have to be restarted before a cable goes in again.",
    )
    val USB_TRY_BUTTON get() = say("线拔了，检测", "Cable is out, check")
    val USB_AGAIN get() = say("再试一次", "Try again")
    val USB_RESTART_TITLE get() = say("先别插数据线", "Don't connect a cable yet")
    val USB_RESTART_BODY get() = say(
        "先重启一次手机。这台手机不让加 USB 设备，被拒绝后再插线，手机可能会自己重启。以后不会再试。",
        "Restart the phone first. It refused a USB device, and after that a cable may make it restart by itself. This won't be tried again.",
    )
    val USB_RESTARTED_BODY get() = say(
        "上次用过 USB 之后，手机自己重启了，所以 USB 先停用。副屏和蓝牙照常能用。",
        "The phone restarted by itself after USB was used, so USB is off for now. The second screen and Bluetooth still work.",
    )
    fun planned(kind: DeviceKind) = say("${name(kind)}：还没做好", "${name(kind)}: not ready yet")
    val PLANNED_BODY get() = say("这台手机的内核支持，之后的版本会补上。", "This phone's kernel can do it. A later version will use it.")
    val OPEN_SETTINGS get() = say("打开设置", "Open settings")
    val TETHER_BODY get() = say(
        "安卓自带，比模拟的更稳。插上线，打开“USB 网络共享”。",
        "Built into Android, and steadier than an emulated one. Connect the cable and turn on USB tethering.",
    )
    val WEBCAM_BODY get() = say(
        "安卓 14 起很多手机自带。插上线，在 USB 选项里选“网络摄像头”。没有这一项就是厂商没开放。",
        "Many phones have it since Android 14. Connect the cable and pick Webcam in the USB settings. If it isn't there, the maker left it out.",
    )

    // Several at once
    val COMBO_OK get() = say("可以一起用", "These go together")

    // Cable or Bluetooth
    val WAY_USB get() = say("USB 线", "USB cable")
    val WAY_BLUETOOTH get() = say("蓝牙", "Bluetooth")
    val OVER_BLUETOOTH get() = say("走蓝牙", "Over Bluetooth")
    val BT_UNTRIED get() = say("走蓝牙，还没试过", "Over Bluetooth, not tried yet")
    val BT_FAILED get() = say("走蓝牙，上次没开起来", "Over Bluetooth, didn't start last time")
    val BT_FREE_TITLE get() = say("没有 root 也能用", "No root needed")
    val BT_PERMISSION_TITLE get() = say("需要蓝牙权限", "Bluetooth permission")
    val BT_PERMISSION_BODY get() = say(
        "系统叫它“附近的设备”。只用来让别的设备找到这部手机，不搜索、不定位。",
        "Android calls it “Nearby devices”. It only lets others find this phone: no searching, no location.",
    )
    /** [tried] is true if it worked before, false if it was refused, null if nobody has tried. */
    fun radio(r: Radio, tried: Boolean?) = when (r) {
        Radio.UNKNOWN -> say("蓝牙键鼠：还没检查", "Bluetooth keyboard: not checked yet")
        Radio.NONE -> say("这台设备没有蓝牙", "This device has no Bluetooth")
        Radio.OFF -> say("蓝牙键鼠：蓝牙没开，打开后才能检查", "Bluetooth keyboard: Bluetooth is off, so there is no telling")
        Radio.CLOSED -> say("蓝牙键鼠：厂商没有开放", "Bluetooth keyboard: left out by the maker")
        Radio.LOW -> say("蓝牙键鼠：厂商没有开放，可以用低功耗蓝牙代替", "Bluetooth keyboard: left out by the maker, Bluetooth Low Energy can stand in")
        Radio.OPEN -> when (tried) {
            true -> say("蓝牙键鼠：能用，不用 root", "Bluetooth keyboard: works, without root")
            false -> say("蓝牙键鼠：上次系统没让用", "Bluetooth keyboard: refused last time")
            null -> say("蓝牙键鼠：系统里有，还没试过", "Bluetooth keyboard: the phone has it, not tried yet")
        }
    }
    val BT_WAITING get() = say("选一台设备", "Pick a device")
    val BT_CALLING get() = say("正在连接", "Connecting")
    fun connected(name: String) = say("已连上 $name", "Connected to $name")
    val BT_STALLED get() = say("对方没收到，刚才的输入已丢弃", "The other end isn't listening, input dropped")
    val CONNECT get() = say("连接", "Connect")
    val DISCONNECT get() = say("断开", "Disconnect")
    val HOSTS_KNOWN get() = say("配过对的设备", "Paired devices")
    val HOSTS_NONE get() = say("还没有", "None yet")
    val HOST_NEW get() = say("连一台新设备", "Connect a new device")
    fun hostHint(phone: String) =
        if (phone.isEmpty()) say("点按钮，再到对方的蓝牙里点这部手机", "Tap the button, then pick this phone in the other device's Bluetooth")
        else say("点按钮，再到对方的蓝牙里点“$phone”", "Tap the button, then pick “$phone” in the other device's Bluetooth")
    val HOST_HELP get() = say("连不上？", "Can't connect?")
    val HOST_HELP_BODY get() = say(
        "手机只能被找到 2 分钟，过了再点一次按钮。两边数字一样，再点配对。\n\n以前配过对、却当不了键盘：两边都删掉配对，回这里重配。",
        "Others can find the phone for 2 minutes, then tap the button again. Agree to pair only if both show the same number.\n\nPaired before, but it isn't a keyboard there: remove the pairing on both sides and pair again from here.",
    )
    val LOW_WAITING get() = say("等对方来连", "Waiting for the other device")
    val LOW_TITLE get() = say("在对方那里添加", "Add it over there")
    fun lowSteps(phone: String) = say(
        "1. 在对方的蓝牙设置里添加新设备\n2. 点“${phone.ifEmpty { "这部手机" }}”\n3. 两边都点配对",
        "1. Add a new device in its Bluetooth settings\n2. Pick “${phone.ifEmpty { "this phone" }}”\n3. Agree to pair on both",
    )
    val LOW_NOTE get() = say(
        "这台手机不让 App 当普通的蓝牙键盘，所以改用低功耗蓝牙。以前配过对的，也要在对方那里删掉再重新添加。这种方式还没在真手机上试过。",
        "This phone lets no app be an ordinary Bluetooth keyboard, so this is Bluetooth Low Energy. If it was paired before, remove it over there and add it again. Not tried on a real phone yet.",
    )
    val HOST_FIND_ME get() = say("让对方找到我", "Let others find me")
    fun host(type: Host.Type) = when (type) {
        Host.Type.COMPUTER -> say("电脑", "Computer")
        Host.Type.PHONE -> say("手机或平板", "Phone or tablet")
        Host.Type.SCREEN -> say("电视或音视频设备", "TV or the like")
        Host.Type.OTHER -> say("其他设备", "Other device")
    }

    // Before plugging in
    val WARN_TITLE get() = say("插上之前", "Before you plug in")
    val WARN_BODY get() = say(
        "插着时，USB 调试和传文件会断开。用完点“断开”就回来，重启手机也一定会恢复。正在传文件就先等等。\n\n第一次用先试 30 秒，到时间自动恢复，好用就点“$TRIAL_KEEP”。",
        "While plugged in, USB debugging and file transfer are off. Unplug brings them back, and so does a restart. If files are being copied, wait.\n\nThe first time is a 30-second trial that ends by itself, unless you tap “$TRIAL_KEEP”.",
    )
    val WARN_AGAIN get() = say("不再提示", "Don't show again")

    // While plugged in
    val STATE_READY get() = say("电脑已认出", "The computer found it")
    val STATE_WAITING get() = say("等电脑，请插上数据线", "Connect the cable")
    val STATE_NEGOTIATING get() = say("电脑正在识别", "The computer is looking at it")
    val STATE_SUSPENDED get() = say("电脑休眠了，或停用了它", "The computer sleeps, or turned it off")
    val STATE_UNKNOWN get() = say("手机不报告状态，直接试", "State unknown, just try it")
    val STALLED get() = say("电脑没在接收，刚才的输入已丢弃", "The computer isn't listening, input dropped")

    val TRIAL_KEEP get() = say("继续用", "Keep it")
    fun trial(seconds: Long) = say("试用，$seconds 秒后自动恢复", "Trial, back to normal in $seconds s")
    val TRIAL_OVER get() = say(
        "30 秒到了，USB 已自动恢复。想一直用，再插一次，点“$TRIAL_KEEP”。",
        "The 30 seconds are over and the phone's own USB is back. Plug in again and tap “$TRIAL_KEEP” to stay.",
    )

    // Self-check
    val CHECK_TITLE get() = say("一键体检", "Self-check")
    val CHECK_BODY get() = say(
        "当一次鼠标再断开，看手机的 USB 能不能回来。先用线连上电脑，大约 20 秒。",
        "Becomes a mouse and goes back, to see whether the phone's USB returns. Connect a computer first. About 20 seconds.",
    )
    val CHECK_BUTTON get() = say("开始", "Start")
    val CHECK_NONE get() = say("这台手机没有能用来体检的设备。", "This phone has no device the check could use.")
    val CHECK_GOOD get() = say("体检通过，手机原来的 USB 能回来。", "Passed. The phone's own USB comes back.")
    val CHECK_NO_COMPUTER get() = say("USB 能还原，但没等到电脑。插好线再来一次更准。", "USB comes back, but no computer answered. Connect one and try again.")
    val CHECK_BAD get() = say(
        "没通过。先别用 PlugAs，把诊断报告发给开发者。USB 不正常就重启手机。",
        "Failed. Don't use PlugAs yet, and send the diagnostic report. If USB misbehaves, restart the phone.",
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
    val EJECT_TITLE get() = say("电脑上弹出了吗？", "Ejected on the computer?")
    val EJECT_BODY get() = say("没弹出就断开，U 盘里的文件可能损坏。", "Unplugging before that can damage files on the drive.")
    val EJECT_DONE get() = say("弹出了，断开", "Ejected, unplug")
    fun leaveTitle(kinds: Collection<DeviceKind>) = say("退出${names(kinds)}？", "Leave ${names(kinds)}?")
    val LEAVE_BODY get() = say("手机会恢复原来的 USB。", "The phone gets its own USB back.")
    val LEAVE_SCREEN get() = say("电脑上的副屏会断开。", "The computer loses this screen.")
    val LEAVE_AIR get() = say("蓝牙会断开。", "Bluetooth disconnects.")
    val LEAVE_DRIVE get() = say("先在电脑上弹出 U 盘，不然里面的文件可能损坏。", "Eject the drive on the computer first, or its files can be damaged.")
    val LEAVE get() = say("退出", "Leave")
    val EJECT_LEAVE get() = say("弹出了，退出", "Ejected, leave")
    val STAY get() = say("继续用", "Stay")
    val PICK_CD get() = say("放哪张光盘", "Which disc")
    val PICK_DISK get() = say("用哪个 U 盘", "Which drive")
    val IMAGES_LOADING get() = say("正在找镜像文件", "Looking for images")
    val IMAGES_CREATING get() = say("正在新建，大的要等一会儿", "Creating it. Large ones take a while")
    val IMAGE_NEW get() = say("新建空白 U 盘", "New empty drive")
    val IMAGE_SIZE get() = say("新建多大的 U 盘？", "How big?")
    val IMAGE_SIZE_BODY get() = say("占用同样大的手机空间。", "It takes the same space on the phone.")
    fun imageName(gigabytes: Long) = say("U盘-${gigabytes}GB", "USB-${gigabytes}GB")
    val IMAGES_NONE get() = say("还没有镜像", "No images yet")
    fun imagesHint(types: String) = say("把 $types 放进“下载”或“PlugAs”文件夹", "Put $types files into Download or PlugAs")
    val CD_TYPES = ".iso"
    val DISK_TYPES get() = say(".img 或 .iso", ".img or .iso")
    val WRITABLE get() = say("允许电脑写入", "Computer may write")
    val CD_TOO_BIG get() = say("超过 2.2 GB，当光驱会被截断。改用“U 盘”。", "Over 2.2 GB a disc is cut off. Use it as a USB drive.")
    val DISK_WRITABLE get() = say("电脑可读写", "Read and write")
    val DISK_READ_ONLY get() = say("电脑只能读", "Read only")
    val DISK_END_WRITABLE get() = say(
        "先在电脑上弹出，再断开。\n插着时别在手机上动这个文件。",
        "Eject on the computer, then unplug.\nLeave the file alone on the phone until then.",
    )

    // Feedback
    val FEEDBACK_TITLE get() = say("刚才好用吗？", "Did it work?")
    val FEEDBACK_BODY get() = say("只记在这台手机上，写进诊断报告。", "Kept on this phone, for the diagnostic report.")
    val FEEDBACK_GOOD get() = say("好用", "It worked")
    val FEEDBACK_BAD get() = say("有问题", "Something was wrong")
    val FEEDBACK_SKIP get() = say("没试", "Didn't try")
    val CONFIRMED get() = say("你确认过好用", "You confirmed it works")
    val NOT_CONFIRMED get() = say("未经真机验证", "Not proven on a real phone")
    val REPORTED_BAD get() = say("你反馈过有问题", "You reported a problem")

    // Notification
    val NOTIFICATION_CHANNEL get() = say("正在当别的设备", "Phone is another device")
    fun notificationTitle(way: Way) = when (way) {
        Way.USB -> say("手机正在当别的 USB 设备", "The phone is another USB device")
        Way.BLUETOOTH -> say("手机正在当蓝牙键鼠", "The phone is a Bluetooth device")
        Way.DIRECT -> say("手机正在当副屏", "The phone is a second screen")
        Way.NFC -> say("等人来碰", "Waiting for a touch")
    }
    val NOTIFICATION_WIRELESS_TEXT get() = say("用完点“断开”", "Tap Disconnect when you're done")
    val NOTIFICATION_TEXT get() = say("用完点“断开”，USB 调试和传文件就回来", "Unplug to get USB debugging and file transfer back")

    // Keyboard
    val TYPE_HERE get() = say("打什么，电脑就出什么", "Type here, it appears there")
    val TYPING get() = say("打字", "Typing")
    val TYPE_LONG get() = say("写好一段再发", "Write it all, then send it")
    val TYPE_SEND get() = say("发送", "Send")
    val SHORTCUTS get() = say("Windows 快捷键", "Windows shortcuts")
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
    val NO_CHINESE get() = say("打不出中文；电脑要切到英文输入。", "The computer has to use the layout chosen above.")
    fun skipped(characters: String) = say("这些字符打不出来，已跳过：$characters", "Skipped, no key for: $characters")
    fun tooLong(limit: Int) = say("一次最多打 $limit 个按键，请分几次发。", "At most $limit keys at once. Please send it in parts.")
    val LAYOUT get() = say("键盘布局", "Keyboard layout")
    val LAYOUT_BODY get() = say("和电脑里设的一样，国内一般是 English (US)。", "Pick what is set on the computer.")
    val TARGET get() = say("电脑系统", "Computer's system")
    fun target(t: Target) = when (t) {
        Target.ANY -> say("不确定", "Not sure")
        Target.WINDOWS -> "Windows"
        Target.LINUX -> say("Linux 或安卓", "Linux or Android")
    }
    val DELAY get() = say("测延迟", "Measure delay")
    val DELAY_RUNNING get() = say("正在测，几秒钟", "Measuring, a few seconds")
    val DELAY_NONE get() = say(
        "对方不回应大小写灯，量不出来。手机、电视和游戏机一般都这样。",
        "No answer from the Caps Lock light, so nothing to measure. Phones, TVs and consoles are like that.",
    )
    fun delay(usual: String, most: String, n: Int) = say(
        "一般 $usual 毫秒，95% 在 $most 毫秒以内。\n\n量法：按 $n 次大小写键，等电脑把灯点亮，来回计时。单程比这更短。",
        "Usually $usual ms, 95% within $most ms.\n\nMeasured there and back: $n presses of Caps Lock, each until the computer switched the light. One way is shorter.",
    )

    // A whole keyboard
    val BOARD get() = say("整块键盘", "Full keyboard")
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
    val TOUCH_HINT get() = say("点哪里，电脑就点哪里", "Tap here, it taps there")
    val PEN_HINT get() = say("在这里画", "Draw here")
    val PEN_FLOAT get() = say("悬停", "Hover")
    val PEN_BUTTON get() = say("侧键", "Button")
    val PEN_ERASER get() = say("橡皮", "Eraser")
    val PEN_SHAPE get() = say("保持 16:9", "Keep 16:9")
    val PEN_FORCE get() = say("手指的力度", "How hard a finger presses")
    val PEN_FORCE_BODY get() = say("手机量不出手指用了多大力，所以按固定的力度算。手写笔用它自己的压感。", "Phones can't feel how hard a finger presses, so it always presses this hard. A pen uses its own pressure.")
    val WHEEL_GAS get() = say("油门", "Gas")
    val WHEEL_BRAKE get() = say("刹车", "Brake")
    val WHEEL_UP get() = say("升挡", "Gear +")
    val WHEEL_DOWN get() = say("降挡", "Gear −")
    val WHEEL_HAND get() = say("手刹", "Handbrake")
    val WHEEL_TILT get() = say("转手机来转向", "Steer with the phone")
    val WHEEL_TILT_BODY get() = say("像握方向盘那样竖着拿，左右转。换个姿势后点“回正”。", "Hold the phone up like a wheel and turn it. Tap “$WHEEL_CENTER” after changing how you sit.")
    val WHEEL_CENTER get() = say("回正", "Centre")
    val WHEEL_FULL get() = say("转多少算打满", "Full lock at")
    val WHEEL_FULL_BODY get() = say("角度越小越灵敏。", "The smaller, the quicker.")
    val PAD_TILT get() = say("体感瞄准", "Aim with the phone")
    val PAD_TILT_BODY get() = say("转动手机就是推右摇杆。换个姿势后点右下角的“回正”。", "Moving the phone moves the right stick. Tap “$WHEEL_CENTER” in the lower right corner after changing how you sit.")
    val DIAL_VOLUME get() = say("音量", "Volume")
    val DIAL_SCROLL get() = say("滚动", "Scroll")
    val DIAL_WINDOWS get() = say("转盘菜单", "Wheel menu")
    val DIAL_VOLUME_NOTE get() = say("按中间静音", "Press the middle to mute")
    val DIAL_SCROLL_NOTE get() = say("按中间是鼠标中键", "The middle is the middle mouse button")
    val DIAL_WINDOWS_NOTE get() = say("按住中间打开 Windows 的转盘菜单，只有 Windows 10 以上认，未测", "Hold the middle for the wheel menu of Windows. Windows 10 and newer only, not tried")
    val GPS_ASK get() = say("需要位置权限", "Needs your location")
    val GPS_ASK_BODY get() = say("位置只通过这根线告诉这台电脑，离开这个页面就停。", "It goes through this cable to this computer only, and stops when you leave this page.")
    val GPS_ROUGH get() = say("需要精确位置", "Needs the precise location")
    val GPS_ROUGH_BODY get() = say("现在只允许了大概位置，卫星定位用不了。", "Only the approximate location is allowed, and the satellites need the precise one.")
    val GPS_ALLOW get() = say("去允许", "Allow")
    val GPS_OFF get() = say("手机的定位关着", "Location is off on this phone")
    val GPS_NONE get() = say("这台手机没有卫星定位", "This phone has no satellite receiver")
    val GPS_SEARCHING get() = say("正在找卫星", "Looking for satellites")
    val GPS_NOTE get() = say("电脑上多出一个串口，在地图软件里选它。Windows 自带的地图认不认，没试过。", "The computer gets a serial port. Pick it in your map software. The maps that come with Windows were not tried.")
    fun gpsSearching(n: Int) = if (n > 0) say("已经用上 $n 颗", "$n in use so far") else say("到窗边或室外会快很多", "Much quicker at a window or outside")
    fun gpsFound(metres: Int?, n: Int) = listOfNotNull(metres?.let { say("误差约 $it 米", "within $it m") }, if (n > 0) say("$n 颗卫星", "$n satellites") else null).joinToString(say("，", ", "))
    val JUST_NOW get() = say("刚刚", "Just now")
    val PRINTS get() = say("收到的打印件", "Printed pages")
    val SENSE_LIGHT get() = say("光线", "Light")
    val SENSE_MOTION get() = say("左右、上下、前后", "Across, along, through")
    val SENSE_NONE get() = say("还没有读数", "Nothing yet")
    val SENSE_HOW get() = say("Windows 可以拿它调亮度、转屏幕，要看电脑支不支持。", "Windows can use it for brightness and rotation, if the computer allows it.")
    fun lux(value: Float) = if (value < 10) "%.1f lx".format(Locale.ROOT, value) else "%.0f lx".format(Locale.ROOT, value)
    fun pull(v: FloatArray) = v.joinToString("  ") { "%.2f".format(Locale.ROOT, if (abs(it) < 0.005f) 0f else it) } + " g"

    fun cardState(on: Boolean, there: Boolean, read: Boolean, refused: Boolean) = when {
        !on -> NFC_OFF_TITLE
        refused -> say("银行卡不给电脑读", "Not for bank cards")
        read -> say("电脑在读这张卡", "The computer is reading it")
        there -> say("卡在这里", "Here is a card")
        else -> say("把卡贴在手机背面", "Hold a card to the back")
    }
    val CARD_HOW get() = say("电脑上照常用你的读卡软件", "Use your usual program on the computer")
    val CARD_STAY get() = say("用完再拿开", "Leave it there until you are done")
    val CARD_BANK get() = say("电脑想读里面的付款信息，PlugAs 没有给。", "The computer asked for its payment data, and PlugAs said no.")
    val CARD_ONLY_READS get() = say("只读能感应的卡，插芯片的不行。离开这一页就不读了。", "Only for contactless cards. Leaving this page stops it.")

    val PRINT_IDLE get() = say("等电脑打印", "Waiting for a page")
    val PRINT_HOW get() = say("在电脑上打印，打印机选 PlugAs", "Print on the computer and pick the printer PlugAs")
    val PRINT_COMING get() = say("正在收", "Coming in")
    val PRINT_PLACE get() = say("只有 PlugAs 能看到这份 PDF，删掉 App 它也会没。想留着就存一份到手机里。", "Only PlugAs can see this PDF, and it goes when the app is removed. Save a copy to keep it.")
    val PRINT_OPEN get() = say("打开", "Open")
    val PRINT_KEEP get() = say("存到手机里", "Save a copy")
    val PRINT_SHARE get() = say("分享", "Share")
    val PRINT_DELETE get() = say("删除", "Delete")
    val PRINT_NONE get() = say("没有打印件了", "Nothing here any more")
    val PRINT_NO_READER get() = say("手机里没有能看 PDF 的 App。可以先存到手机里，或者分享出去。", "No app on this phone opens a PDF. Save a copy or share it.")
    val PRINT_NOT_KEPT get() = say("没能存下来", "Could not save it")
    fun printFailure(why: IppServer.Failure) = when (why) {
        IppServer.Failure.NO_SPACE -> say("手机快没地方了，这份没收下", "The phone is nearly full, so the last one was not kept")
        IppServer.Failure.NOT_UNDERSTOOD -> say("上一份没收全，或者格式不认识", "The last one was cut short or of an unknown kind")
        IppServer.Failure.CANCELLED -> say("电脑取消了", "Cancelled on the computer")
    }
    val WAY_ALONE get() = say("手机自己就行", "The phone alone")
    val REMOTE_WHOSE get() = say("电视是什么牌子？", "Whose television is it?")
    val REMOTE_NOTE get() = say("把手机顶上的红外头对着电视。没有反应就换下一个，遥控码不一定全。", "Point the lamp at the top of the phone at the set. If nothing happens, go on to the next one. Not every set is covered.")
    val REMOTE_CHANNEL get() = say("频道", "Channel")
    val REMOTE_BEFORE get() = say("上一个", "Back")
    val REMOTE_OTHER get() = say("没反应就换", "Next one")
    val REMOTE_FAILED get() = say("红外头没能发出去", "The infrared lamp could not send")
    fun remoteTry(n: Int, all: Int) = say("第 $n 种，共 $all 种", "Kind $n of $all")
    fun brand(b: Brand) = when (b) {
        Brand.SAMSUNG -> say("三星", "Samsung")
        Brand.LG -> "LG"
        Brand.SONY -> say("索尼", "Sony")
        Brand.PANASONIC -> say("松下", "Panasonic")
        Brand.PHILIPS -> say("飞利浦", "Philips")
        Brand.HISENSE -> say("海信", "Hisense")
        Brand.TOSHIBA -> say("东芝", "Toshiba")
        Brand.TCL -> "TCL"
        Brand.ANY -> say("别的牌子，或者不知道", "Another one, or no idea")
    }
    fun key(k: RemoteKey) = when (k) {
        RemoteKey.POWER -> say("电源", "Power")
        RemoteKey.LOUDER -> say("音量加", "Louder")
        RemoteKey.QUIETER -> say("音量减", "Quieter")
        RemoteKey.MUTE -> say("静音", "Mute")
        RemoteKey.NEXT -> say("下一频道", "Next channel")
        RemoteKey.PREVIOUS -> say("上一频道", "Previous channel")
        RemoteKey.UP -> say("上", "Up")
        RemoteKey.DOWN -> say("下", "Down")
        RemoteKey.LEFT -> say("左", "Left")
        RemoteKey.RIGHT -> say("右", "Right")
        RemoteKey.OK -> say("确定", "OK")
        RemoteKey.BACK -> say("返回", "Back")
        RemoteKey.HOME -> say("主页", "Home")
        RemoteKey.SOURCE -> say("信号源", "Input")
    }
    val BEACON_PLACE get() = say("位置编号", "Place number")
    val BEACON_LINK get() = say("网址", "Link")
    val BEACON_ON get() = say("正在广播", "Calling out")
    val BEACON_STOP get() = say("停止", "Stop")
    val BEACON_NOTE get() = say("附近带蓝牙的设备都能收到，对方要用扫描信标的 App 看。离开这个页面就停。位置编号用的是 iBeacon 格式，网址用的是 Eddystone 格式。", "Every device with Bluetooth nearby can hear it, with an app that looks for beacons. It stops when you leave this page. Place numbers go out as iBeacon, links as Eddystone.")
    val BEACON_BAD_PLACE get() = say("编号要 32 位，只有 0 到 9 和 a 到 f", "The number takes 32 digits from 0 to 9 and a to f")
    val BEACON_BAD_NUMBER get() = say("Major 和 Minor 要在 0 到 65535 之间", "Major and Minor go from 0 to 65535")
    val BEACON_BAD_LINK get() = say("网址不对，或者太长。去掉开头的 https:// 后大约 17 个字符以内", "Not a link, or too long. About 17 characters fit after https://")
    val BEACON_FAILED get() = say("蓝牙没能广播", "Bluetooth could not call out")
    val TOUCH_NOTE get() = say("Windows 可能只认一指，未测", "Windows may see one finger only, not tried")
    val TOUCH_SHAPE get() = say("比例", "Shape")
    val TOUCH_FILL get() = say("铺满", "Fill")

    // Gamepad
    val PAD_SELECT get() = say("选择", "Select")
    val PAD_START get() = say("开始", "Start")

    // Scanner
    val CAMERA_BODY get() = say("画面只在手机上识别，不保存。", "Pictures are read on the phone only, never kept.")
    val CAMERA_ALLOW get() = say("允许用摄像头", "Allow the camera")
    val CAMERA_FAILED get() = say("摄像头打不开，可能被别的 App 占用。", "The camera didn't open. Another app may be using it.")
    val CAMERA_RETRY get() = say("再试一次", "Try again")
    val LIGHT get() = say("照明灯", "Light")
    val SCAN_HINT get() = say("对准条码或二维码", "Point at a code")
    val SCAN_ENTER get() = say("扫完按回车", "Then press Enter")
    val SCAN_TOO_LONG get() = say("内容太长，没有打过去", "Too long, not typed")
    fun scanSkipped(characters: String) = say("少打了这些：$characters", "Left out: $characters")

    // Webcam
    val WEBCAM_WHY get() = say("电脑上有程序在用时，画面才会传过去。", "Pictures go to the computer only while a program there uses the camera.")
    val WEBCAM_IDLE get() = say("在电脑的软件里选 PlugAs 或 UVC Camera", "In the computer's program, pick PlugAs or UVC Camera")
    fun webcamWatched(height: Int, upright: Boolean) =
        say("电脑正在用 · ${height}p" + if (upright) "，横过来画面更大" else "", "In use · ${height}p" + if (upright) ". Larger with the phone on its side" else "")
    val WEBCAM_HIDDEN get() = say("电脑看到的是“摄像头已关”", "The computer sees “Camera off”")
    val WEBCAM_COVER get() = say("摄像头已关", "Camera off")
    val WEBCAM_HIDE get() = say("关画面", "Hide")
    val WEBCAM_SHOW get() = say("开画面", "Show")
    val WEBCAM_SWITCH get() = say("换前后摄像头", "Front or back camera")
    val WEBCAM_ZOOM get() = say("放大", "Zoom")

    // Sound card
    val WAY_NFC get() = say("碰一碰", "Touch")
    val OVER_NFC get() = say("碰一碰，不用 root", "By touch, no root needed")
    val KEY_WAYS get() = say("电脑用 USB 线。带 NFC 的手机或读卡器，碰一碰就行。", "A computer takes the cable. A phone or a reader with NFC takes a touch.")
    val NFC_OFF_TITLE get() = say("先打开 NFC", "Turn on NFC first")
    val STOP get() = say("停止", "Stop")
    val LEAVE_TOUCH get() = say("别人再碰就没反应了。", "Touching does nothing after that.")
    val TOUCH_WAITING get() = say("等人来碰", "Waiting for a touch")
    val TOUCHED get() = say("碰上了，先别拿开", "Touching, hold still")
    val TAG_LINK get() = say("网址", "Link")
    val TAG_CARD get() = say("名片", "Card")
    val TAG_LINK_HINT get() = say("网址或电话，例如 example.com", "A link or number, like example.com")
    val TAG_NAME get() = say("名字", "Name")
    val TAG_PHONE get() = say("电话", "Phone")
    val TAG_MAIL get() = say("邮箱", "Email")
    val TAG_WORK get() = say("公司", "Company")
    val TAG_SITE get() = say("主页", "Website")
    val TAG_ONLY get() = say("只给出你写在这里的，不会读通讯录。", "Only what you write here is given away. Your contacts are never read.")
    val TAG_IPHONE get() = say("iPhone 不认名片，只会打开主页，没写主页就拨电话或写邮件。", "An iPhone knows no cards. It opens the website, or else calls or writes.")
    val TAG_START get() = say("开始", "Start")
    val TAG_BAD get() = say("这里不对", "Something is wrong here")
    val TAG_EMPTY get() = say("先写点什么", "Write something first")
    val TAG_HOLD get() = say("让对方亮屏，两台手机背靠背", "The other phone's screen on, back to back")
    fun tagGiven(n: Int) = if (n == 1) say("已经给出去了", "Given away") else say("已经给出去 $n 次", "Given away $n times")
    val KEY_TOUCH_HOW get() = say("在对方那里选“安全密钥”，再把两台设备贴在一起，按完指纹再拿开。", "Pick a security key there, hold the two together, and keep them so until after the finger.")
    val KEY_IDLE get() = say("等电脑来问", "Waiting for the computer")
    val KEY_HOW get() = say("在网站的安全设置里添加“安全密钥”，以后用它登录。", "Add a security key in a website's security settings, then sign in with it.")
    val KEY_ONLY_HERE get() = say(
        "只存在这台手机里，没有备份。换手机、卸载 App 或关掉锁屏密码，它们就没了。每个账号请另留一种登录方式。",
        "They exist on this phone only, without a backup. A new phone, removing the app or turning off the screen lock ends them. Keep another way to sign in for every account.",
    )
    val KEY_KEEP_ANOTHER get() = say("只存在这台手机里，没有备份。请给这个账号另留一种登录方式。", "It exists on this phone only, without a backup. Keep another way to sign in to this account.")
    val KEY_LIST get() = say("存着的登录", "Kept sign-ins")
    val KEY_DEAD get() = say("用不了了：锁屏密码关过", "No longer works: the screen lock was off")
    val KEY_REFUSE get() = say("不是我", "Not me")
    val KEY_NOT_YOU get() = say("网址不对，或者不是你在登录，就点“不是我”。", "If the address is wrong or this isn't you, tap Not me.")
    val KEY_DELETE get() = say("删除", "Delete")
    fun keyDelete(site: String) = say("删除 $site 的登录？", "Delete the sign-in for $site?")
    val KEY_DELETE_BODY get() = say("删掉就找不回来。先到网站上去掉这把密钥，或者确认还有别的登录方式。", "It can't be brought back. First remove this key on the website, or make sure you have another way in.")
    fun keyAsk(why: app.plugas.KeySafe.Why) = when (why) {
        app.plugas.KeySafe.Why.MAKE -> say("要在手机里存一个登录", "Wants to keep a sign-in here")
        app.plugas.KeySafe.Why.USE -> say("要登录", "Wants to sign in")
        app.plugas.KeySafe.Why.SELECT -> say("电脑想用这台手机", "The computer wants to use this phone")
        app.plugas.KeySafe.Why.ALREADY -> say("这里已经存过了", "Already kept here")
        app.plugas.KeySafe.Why.NOTHING -> say("手机里没有它的登录", "No sign-in for this here")
    }
    fun keyGo(why: app.plugas.KeySafe.Why) = when (why) {
        app.plugas.KeySafe.Why.MAKE -> say("存下来", "Keep it")
        app.plugas.KeySafe.Why.USE -> say("登录", "Sign in")
        app.plugas.KeySafe.Why.SELECT -> say("用这台", "Use this one")
        app.plugas.KeySafe.Why.ALREADY, app.plugas.KeySafe.Why.NOTHING -> say("知道了", "OK")
    }
    val KEY_WHICH get() = say("用哪个账号？", "Which account?")
    val KEY_NO_NAME get() = say("没有名字的账号", "An account without a name")
    val KEY_CHANNEL get() = say("电脑要登录", "Sign-in requests")
    val KEY_LOCK_TITLE get() = say("先给手机设锁屏密码", "Set a screen lock first")
    val KEY_LOCK_BODY get() = say("每次登录都要用指纹或锁屏密码确认是你。没有锁屏，谁拿到手机都能登录你的账号。", "Every sign-in is confirmed with your fingerprint or screen lock. Without one, whoever has the phone could get into your accounts.")
    val SOUND_SPEAKER get() = say("音箱", "Loudspeaker")
    val SOUND_SPEAKER_IDLE get() = say("在电脑的声音输出里选 PlugAs 或 Source/Sink", "Pick PlugAs or Source/Sink as the computer's sound output")
    val SOUND_PLAYING get() = say("正在放电脑的声音", "Playing the computer's sound")
    val SOUND_MUTED get() = say("手机不出声", "Silent on the phone")
    val SOUND_MUTE get() = say("静音", "Mute")
    val SOUND_UNMUTE get() = say("出声", "Unmute")
    val SOUND_MICROPHONE get() = say("麦克风", "Microphone")
    val SOUND_MIC_WHY get() = say("电脑上有程序在录音时，声音才会传过去。", "Sound goes to the computer only while a program there records.")
    val SOUND_MIC_ALLOW get() = say("允许用麦克风", "Allow the microphone")
    val SOUND_MIC_IDLE get() = say("在电脑的声音输入里也选它", "Pick the same as the computer's sound input")
    val SOUND_MIC_ON get() = say("电脑正在听，离开 App 就停", "The computer is listening. It ends when you leave the app")
    val SOUND_MIC_OFF get() = say("电脑听不到", "The computer hears nothing")
    val SOUND_MIC_FAILED get() = say("麦克风打不开，可能别的 App 在用", "The microphone won't open. Another app may be using it")
    val SOUND_MIC_CLOSE get() = say("关麦克风", "Turn off")
    val SOUND_MIC_OPEN get() = say("开麦克风", "Turn on")

    // Second screen
    val WIFI_PERMISSION_TITLE get() = say("需要附近设备权限", "Nearby devices permission")
    val WIFI_PERMISSION_BODY get() = say(
        "用来让电脑直接连上这部手机。不搜索、不定位，也不连互联网。",
        "So that the computer can connect straight to this phone. No searching, no location, no internet.",
    )
    val SCREEN_WAITING get() = say("等电脑连过来", "Waiting for the computer")
    val SCREEN_ASKING get() = say("有电脑想连", "A computer wants to connect")
    val SCREEN_SHOWING get() = say("正在显示电脑的画面", "Showing the computer's picture")
    val SCREEN_STEP_KEYS get() = say("电脑上按 Win + K", "Press Win + K on the computer")
    val SCREEN_STEP_KEYS_NOTE get() = say("两边都要打开 Wi-Fi，不用连同一个", "Wi-Fi on at both ends, any network or none")
    fun screenStepPick(phone: String) = if (phone.isEmpty()) say("在列表里点这部手机", "Pick this phone in the list") else say("在列表里点“$phone”", "Pick “$phone” in the list")
    val SCREEN_STEP_AGREE get() = say("回到手机上点允许", "Agree on the phone")
    val SCREEN_MODES get() = say("扩展还是镜像？", "Extend or mirror?")
    val SCREEN_MODES_BODY get() = say("连上后，在电脑上按 Win + P 选。这个由电脑决定，手机上改不了。", "Once connected, press Win + P on the computer. It is up to the computer, not to the phone.")
    val SCREEN_MODE_LIST get() = listOf(
        say("扩展", "Extend") to say("手机是第二块屏，窗口可以拖过来", "The phone is a second screen, and windows can be dragged over"),
        say("复制", "Duplicate") to say("就是镜像，手机和电脑显示一样的", "A mirror: both show the same"),
        say("仅第二屏幕", "Second screen only") to say("只有手机亮，电脑屏幕关掉", "Only the phone, the computer's own screen is off"),
        say("仅电脑屏幕", "PC screen only") to say("手机上先不显示", "Nothing on the phone for now"),
    )
    fun screenTouch(on: Boolean) = if (on) say("触屏操作电脑：开", "Touch the computer: on") else say("触屏操作电脑：关", "Touch the computer: off")
    val SCREEN_TOUCH_ON get() = say("触屏开了，点边上的小条出按钮", "Touch is on. Tap the small bar at the edge for the buttons")
    val SCREEN_TOUCH_OFF get() = say("触屏关了，点画面出按钮", "Touch is off. Tap the picture for the buttons")
    val SCREEN_TOUCH_NONE get() = say("电脑没接受触屏", "The computer takes no touch")
    val SCREEN_TOUCH_BODY get() = say(
        "连接前要先打开“触屏操作电脑”。\n\n电脑上按 Win + K，在这部手机下面勾上“允许输入”的那一项，再连一次。\n\n还没在真机上试过，有的电脑可能不支持。",
        "Turn on “Touch the computer” before you connect.\n\nOn the computer press Win + K, tick the box under this phone that allows input from this display, then connect again.\n\nNot tried on a real phone yet. Some computers may not support it.",
    )
    val SCREEN_HANDLE get() = say("显示按钮", "Show the buttons")
    val SCREEN_WIDE get() = say("横屏", "Sideways")
    val SCREEN_TALL get() = say("竖屏", "Upright")
    val SCREEN_TURN_PICTURE get() = say("转画面", "Turn the picture")
    val SCREEN_UPRIGHT get() = say("画面横着？电脑上也要改一下", "Lying on its side? Change it on the computer too")
    val SCREEN_UPRIGHT_BODY get() = say(
        "电脑上打开 设置 > 系统 > 屏幕，选中手机这块屏，把“显示方向”改成“纵向”。\n\n画面倒了，就点“转画面”。这一条还没在真机上试过。",
        "On the computer open Settings > System > Display, pick the phone's screen and set the display orientation to Portrait.\n\nUpside down? Tap “Turn the picture”. Not tried on a real phone yet.",
    )
    fun screenFit(f: ScreenFit) = when (f) {
        ScreenFit.WHOLE -> say("完整", "Whole")
        ScreenFit.STRETCH -> say("拉伸", "Stretch")
        ScreenFit.CROP -> say("铺满", "Fill")
    }
    fun screenFitSaid(f: ScreenFit) = when (f) {
        ScreenFit.WHOLE -> say("完整显示，两边可能有黑边", "All of it, maybe with black bars")
        ScreenFit.STRETCH -> say("拉伸铺满，画面会稍微变形", "Stretched to the edges, slightly out of shape")
        ScreenFit.CROP -> say("放大铺满，边上会裁掉一点", "Enlarged to the edges, a little is cut off")
    }
    val SCREEN_HELP get() = say("电脑上找不到？", "Not in the list?")
    val SCREEN_HELP_BODY get() = say(
        "先确认电脑的 Wi-Fi 开着。还找不到，就换一种方式让电脑找。\n\n列表里有却连不上，多半是电脑的显卡或无线网卡不支持无线显示。",
        "Check that Wi-Fi is on at the computer. If the phone still isn't there, let the computer find it another way.\n\nListed but it won't connect: the computer's graphics or Wi-Fi probably can't do wireless displays.",
    )
    val SCREEN_OTHER_WAY get() = say("换一种方式", "Try the other way")
    val SCREEN_SEARCHABLE get() = say("已换成另一种方式，在电脑上重新按 Win + K", "Other way in use. Press Win + K again")
    fun screenGuest(name: String) = if (name.isEmpty()) say("一台电脑想用这块屏", "A computer wants this screen") else say("“$name”想用这块屏", "“$name” wants this screen")
    val SCREEN_GUEST_BODY get() = say("不是你的电脑就拒绝。", "Refuse if it isn't yours.")
    val SCREEN_ALLOW get() = say("允许", "Allow")
    val SCREEN_REFUSE get() = say("拒绝", "Refuse")
    val DISPLAY_WAITING get() = say("等电脑送画面过来", "Waiting for the computer's picture")
    val DISPLAY_HOW get() = say("用线连上 Linux 电脑，在它的显示设置里会多出一块屏幕。", "With the cable in a Linux computer, one more screen turns up in its display settings.")
    val DISPLAY_LINUX get() = say("电脑要用 5.13 以上的内核，并带着 gud 驱动，多数发行版都有。Windows 和 Mac 不认得，Windows 请用“$SCREEN_NAME”。", "The computer needs Linux 5.13 or newer with the gud driver, which most distributions have. Windows and Mac don't know it; for Windows use “$SCREEN_NAME”.")
    val DISPLAY_NO_TOUCH get() = say("这次插上时没带触摸屏，多半是手机的位置不够。画面不受影响。", "No touch screen came with it this time, probably because the phone has no room for one. The picture is not affected.")
    private val SCREEN_NAME get() = name(DeviceKind.SCREEN)
    fun displayTurned(tall: Boolean) = if (tall) say("电脑的显示设置里也要选一个竖的分辨率，比如第一个高大于宽的。", "Pick an upright size in the computer's display settings too, one that is taller than wide.")
        else say("电脑的显示设置里也要选一个横的分辨率。", "Pick a wide size in the computer's display settings too.")
    val SCREEN_TAP get() = say("电脑的画面，点一下显示按钮", "The computer's picture. Tap for the buttons")

    // Serial and MIDI
    val SERIAL_INPUT get() = say("发给电脑的文字", "Text for the computer")
    val SERIAL_HINT get() = say("电脑上打开 COM 口，波特率随意。", "Open the COM port on the computer, at any speed.")
    val MIDI_HINT get() = say("编曲软件里，MIDI 输入选 PlugAs。", "Pick PlugAs as MIDI input in your music software.")
    val OCTAVE_DOWN get() = say("低八度", "Lower")
    val OCTAVE_UP get() = say("高八度", "Higher")
    fun octave(n: Int) = say("C$n 起", "From C$n")

    // Diagnostics
    val RECOVER_TITLE get() = say("USB 不正常？", "USB trouble?")
    val RECOVER_BODY get() = say("点了还不行就重启手机，重启一定恢复。", "If this doesn't help, restart the phone. That always does.")
    val RECOVER_SHORT get() = say("USB 不正常？点这里恢复", "USB trouble? Restore it")
    val RECOVER_BUTTON get() = say("恢复手机的 USB", "Restore the phone's USB")
    val RECOVERED get() = say("已经恢复成手机原来的 USB。", "The phone's own USB is back.")
    val REPORT_TITLE get() = say("诊断报告", "Diagnostic report")
    val REPORT_BODY get() = say("不含序列号、账号和文件名。", "No serial number, account or file names in it.")
    val REPORT_SHOW get() = say("看内容", "Read it")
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
    val TAGLINE get() = say("手机一插，就是键盘、鼠标、U 盘", "Your phone as a keyboard, a mouse, a USB drive")
    val INTRO get() = say(
        "电脑缺什么，手机就当什么。插根数据线，或者用蓝牙，电脑上不用装任何东西。",
        "Whatever the computer is missing, the phone can be. It takes a cable or Bluetooth, and nothing to install on the computer.",
    )
    val WHY_ROOT get() = say(
        "为什么要 root：手机插在电脑上是什么设备，由安卓系统决定，普通 App 改不了。PlugAs 用 root 做这件事，还有打开副屏时告诉系统的 Wi-Fi“这是一块屏幕”。断开或重启就恢复原样。走蓝牙不需要 root。",
        "Why root: Android decides what the phone is on USB, and normal apps can't change it. PlugAs uses root for that, and to tell the phone's Wi-Fi that it is a second screen. Unplugging or a restart undoes it. Bluetooth needs no root.",
    )
    val ABOUT_USES get() = say("能帮你做什么", "What it is good for")
    val ABOUT_USE_LIST get() = listOf(
        DeviceKind.KEYBOARD to say("键盘坏了，或者躺着操控电脑", "The keyboard broke, or the sofa is more comfortable"),
        DeviceKind.DISK to say("手边没有 U 盘，也能给电脑装系统", "Install a system without a USB stick at hand"),
        DeviceKind.SCANNER to say("盘点、记快递，扫到就进表格", "Stock and parcels go straight into a table"),
        DeviceKind.SCREEN to say("电脑多一块屏，不用接线", "One more screen for the computer, without a cable"),
        DeviceKind.MOUSE to say("遥控器找不到了，手机走蓝牙操控电视", "The remote is gone: steer the TV over Bluetooth"),
        DeviceKind.GAMEPAD to say("朋友来了，手机就是第二个手柄", "A second gamepad when a friend drops by"),
    )
    val ABOUT_HOW get() = say("怎么用", "How to use it")
    val ABOUT_STEPS get() = listOf(
        say("用数据线把手机连到电脑，线要能传数据，不能只会充电。", "Connect the phone to the computer with a cable that carries data, not only power."),
        say("在首页选一样，点“插上”。第一次会先试 30 秒，好用就点“$TRIAL_KEEP”。", "Pick something on the start screen and plug it in. The first time is a 30-second trial: tap “$TRIAL_KEEP” if it works."),
        say("键盘、鼠标、手柄、扫码枪和旋钮也能走蓝牙：选“$WAY_BLUETOOTH”，再挑要连的设备。", "Keyboard, mouse, gamepad, scanner and knob also work over Bluetooth: pick “$WAY_BLUETOOTH”, then the device."),
        say("用完点“$UNPLUG”，手机就回到平常的样子。", "Tap “$UNPLUG” when you're done, and the phone is just a phone again."),
    )
    val ABOUT_SAFE get() = say("放心用", "Good to know")
    val ABOUT_SAFE_BODY get() = say(
        "没有联网权限，不会自己往外发任何东西；副屏会用到本机无线直连，不连互联网；蓝牙不搜索周围，配对要两边都同意；位置只在当 GPS 接收器时才问，只告诉线那头的电脑。没有广告，也不要账号。手机自己的 USB 设置只断开、不改动。",
        "No internet permission, so nothing is sent by itself. The second screen uses this phone's direct Wi-Fi, not the internet. Bluetooth never searches around you, and both sides agree to pair. Your location is asked for only as a GPS receiver, and only the computer at the cable gets it. No ads and no account. The phone's own USB set-up is disconnected, never changed.",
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

    fun name(k: DeviceKind) = when (k) {
        DeviceKind.KEYBOARD -> say("键盘", "Keyboard")
        DeviceKind.MOUSE -> say("鼠标", "Mouse")
        DeviceKind.GAMEPAD -> say("手柄", "Gamepad")
        DeviceKind.TOUCHSCREEN -> say("触摸屏", "Touch")
        DeviceKind.SCANNER -> say("扫码枪", "Scanner")
        DeviceKind.PEN -> say("手写板", "Drawing tablet")
        DeviceKind.WHEEL -> say("方向盘", "Wheel")
        DeviceKind.DIAL -> say("旋钮", "Knob")
        DeviceKind.GPS -> say("GPS 接收器", "GPS receiver")
        DeviceKind.REMOTE -> say("遥控器", "Remote")
        DeviceKind.BEACON -> say("蓝牙信标", "Beacon")
        DeviceKind.DISK -> say("U 盘", "USB drive")
        DeviceKind.CDROM -> say("光驱", "CD drive")
        DeviceKind.SERIAL -> say("串口", "Serial port")
        DeviceKind.NETWORK -> say("网卡", "Network")
        DeviceKind.MIDI -> say("MIDI 琴键", "MIDI keys")
        DeviceKind.SCREEN -> say("副屏", "Second screen")
        DeviceKind.DISPLAY -> say("Linux 副屏", "Linux screen")
        DeviceKind.SOUND_CARD -> say("音箱和麦克风", "Sound card")
        DeviceKind.WEBCAM -> say("摄像头", "Webcam")
        DeviceKind.SECURITY_KEY -> say("安全密钥", "Security key")
        DeviceKind.NFC_TAG -> say("NFC 标签", "NFC tag")
        DeviceKind.SMART_CARD -> say("读卡器", "Card reader")
        DeviceKind.SENSORS -> say("光线和方向", "Light and motion")
        DeviceKind.PRINTER -> say("打印机", "Printer")
    }

    /** Empty where the name and the sign say it all. */
    fun describe(k: DeviceKind) = when (k) {
        DeviceKind.TOUCHSCREEN -> say("点哪里，电脑就点哪里", "Tap here, it taps there")
        DeviceKind.SCANNER -> say("扫码直接打进电脑", "Codes go to the computer")
        DeviceKind.PEN -> say("手写笔有压感，手指也能画", "Pens with pressure, fingers too")
        DeviceKind.WHEEL -> say("转手机就是打方向", "Turn the phone to steer")
        DeviceKind.DIAL -> say("转一转，调音量或滚动", "Turn it for volume or scrolling")
        DeviceKind.GPS -> say("把手机的位置给电脑的地图软件", "The phone's position for maps on the computer")
        DeviceKind.REMOTE -> say("用红外头遥控电视", "Television sets, by infrared")
        DeviceKind.BEACON -> say("不停广播一个位置编号或网址", "Calls out a place number or a link")
        DeviceKind.DISK -> say("用手机里的镜像", "From an image on the phone")
        DeviceKind.CDROM -> say("放 ISO，装系统", "An ISO, to install systems")
        DeviceKind.SCREEN -> say("走 Wi-Fi，电脑按 Win+K", "Over Wi-Fi, Win+K on the computer")
        DeviceKind.DISPLAY -> say("走 USB 线，只有 Linux 电脑认得", "Over the cable, for Linux computers only")
        DeviceKind.SERIAL -> say("调试用，互发文字", "Text both ways, for debugging")
        DeviceKind.NETWORK -> say("把手机的网络分给电脑", "The phone's internet for the computer")
        DeviceKind.MIDI -> say("在编曲软件里弹琴", "Play in your music software")
        DeviceKind.SECURITY_KEY -> say("登录网站时按手机上的指纹", "Sign in to websites with the phone's fingerprint")
        DeviceKind.NFC_TAG -> say("碰一下，名片或网址就过去", "A touch gives your card or a link")
        DeviceKind.SMART_CARD -> say("卡贴手机，电脑来读", "The computer reads a card held to the phone")
        DeviceKind.SENSORS -> say("电脑用手机感应明暗和拿法", "The computer feels light and tilt through the phone")
        DeviceKind.PRINTER -> say("电脑打印出来是手机里的 PDF", "What the computer prints becomes a PDF here")
        else -> ""
    }

    fun reason(r: Reason) = when (r) {
        Reason.NONE -> ""
        Reason.NO_ROOT -> say("没有 root 权限", "No root")
        Reason.NO_CONFIGFS -> say("系统内核没开放 USB 配置", "The kernel doesn't allow USB changes")
        Reason.NO_CONTROLLER -> say("没找到 USB 控制器", "No USB controller found")
        Reason.DRIVER_MISSING -> say("系统内核里没有这个驱动", "The kernel lacks this driver")
        Reason.HID_SLOTS_FULL -> say("4 个键鼠类名额被别的程序占满了", "Other programs use all 4 input slots")
        Reason.PROBE_CRASHED -> say("上次检测它时手机重启了，已跳过", "The phone restarted while testing it, so it is skipped")
        Reason.USB_UNTRIED -> say("还没检测 USB", "USB not checked yet")
        Reason.USB_ONE_ONLY -> say("这台手机的 USB 用不了", "USB can't be used on this phone")
        Reason.USB_RESTARTED -> say("USB 先停用了", "USB is off for now")
        Reason.NO_DIRECT -> say("这台设备没有 Wi-Fi 直连", "This device has no Wi-Fi Direct")
        Reason.OLD_ANDROID -> say("要安卓 13 以上", "Takes Android 13 or newer")
        Reason.NO_INFRARED -> say("这台手机没有红外头", "This phone has no infrared lamp")
        Reason.NO_LOW_ENERGY -> say("这台设备没有低功耗蓝牙", "This device has no Bluetooth Low Energy")
        Reason.NO_SENSORS -> say("这台设备没有这些传感器", "This device has no such sensors")
        Reason.NO_NFC -> say("这台设备没有 NFC", "This device has no NFC")
        Reason.BEFORE_ANDROID_11 -> say("要安卓 11 以上", "Takes Android 11 or newer")
        Reason.PROBE_FAILED -> say("检测时内核报错，不确定能不能用", "The kernel reported an error, so it may not work")
    }

    fun problem(p: ComboProblem) = when (p) {
        ComboProblem.NOTHING_SELECTED -> say("还没有选", "Nothing picked yet")
        ComboProblem.NOT_BUILT_IN -> say("有的功能还没做好", "One of them isn't ready yet")
        ComboProblem.NOT_SUPPORTED -> say("有的这台手机不支持", "One of them isn't possible here")
        ComboProblem.TWO_DISKS -> say("U 盘和光驱只能选一个", "Pick either the drive or the disc")
        ComboProblem.PRINTER_ALONE -> say("打印机要单独插", "The printer goes alone")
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
            "系统说另一个 App 正在当蓝牙键鼠。先关掉它，再把蓝牙关开一次。",
            "The system says that another app is a Bluetooth keyboard now. Close it, then turn Bluetooth off and on.",
        )
        PlugError.BLUETOOTH_REFUSED -> say(
            "系统没让这台手机当蓝牙键鼠，试了 3 次，原因还不清楚。\n\n把蓝牙关掉再打开，再试一次。还不行就把诊断报告发来。",
            "The system didn't let this phone be a Bluetooth keyboard, three times in a row. The reason isn't known yet.\n\nTurn Bluetooth off and on and try again. If that doesn't help, please send the diagnostic report.",
        )
        PlugError.USB_CLOSED -> say("USB 没有动过。这台手机还不能用 USB。", "USB is unchanged. It can't be used on this phone yet.")
        PlugError.BLUETOOTH_LOST -> say("蓝牙断了：蓝牙被关掉，或者别的 App 接手了。", "Bluetooth ended: it was turned off, or another app took over.")
        PlugError.WIFI_OFF -> say("Wi-Fi 没有打开。打开就行，不用连上网络。", "Wi-Fi is off. It only has to be on, not connected.")
        PlugError.WIFI_DENIED -> say("没有“附近的设备”权限。请在系统设置里允许 PlugAs 使用。", "“Nearby devices” isn't allowed. Let PlugAs use it in the settings.")
        PlugError.WIFI_BUSY -> say("别的 App 正在用 Wi-Fi 直连，先关掉它，例如投屏或互传。", "Another app is using Wi-Fi Direct. Close it first, for example casting or file sharing.")
        PlugError.WIFI_FAILED -> say("Wi-Fi 直连打不开。关掉热点，把 Wi-Fi 关开一次再试。", "Wi-Fi Direct didn't start. Turn the hotspot off, and Wi-Fi off and on, then try again.")
        PlugError.SCREEN_REFUSED -> say("这台手机的系统不让当无线显示器。Wi-Fi 没有变化。把诊断报告发来能帮上忙。", "This phone's system refuses to be a wireless display. Wi-Fi is unchanged. A diagnostic report would help.")
        PlugError.NFC_OFF -> say("NFC 没有打开。", "NFC is off.")
        PlugError.SCREEN_LOST -> say("副屏断了：Wi-Fi 被关掉，或者后台程序被系统关了。", "The second screen ended: Wi-Fi was turned off, or the system closed the helper.")
        PlugError.SCREEN_NO_PICTURE -> say("这台手机放不出电脑发来的画面。把诊断报告发来能帮上忙。", "This phone can't show what the computer sends. A diagnostic report would help.")
        PlugError.SCREEN_AWAY -> say("离开副屏超过 1 分钟，已经断开。", "The second screen was out of sight for a minute, so it was closed.")
        PlugError.NO_SPACE -> say("手机空间不够，至少要留 1 GB。", "Not enough space. 1 GB has to stay free.")
        PlugError.TAKEN_OVER -> say("手机系统或别的程序抢走了 USB，已经恢复。", "The phone or another app took USB over. It is back to normal.")
        PlugError.LEFT_ALONE -> say("线拔掉 10 分钟了，已经自动恢复手机的 USB。", "The cable has been out for 10 minutes, so the phone's own USB is back.")
        PlugError.RESTORED_LATE -> say("手机的 USB 刚刚恢复好了。", "The phone's own USB is back now.")
        PlugError.NO_PROGRAM -> say("安装包里缺一个小程序。请重新安装 PlugAs。", "A part of the app is missing. Please install PlugAs again.")
        PlugError.SOUND_ENDED -> say("声音在这台手机上开不起来，USB 已经恢复。把诊断报告发来能帮上忙。", "The sound card does not start on this phone. USB is back to normal. A diagnostic report would help.")
        PlugError.CAMERA_ENDED -> say("摄像头在这台手机上开不起来，USB 已经恢复。把诊断报告发来能帮上忙。", "The camera does not start on this phone. USB is back to normal. A diagnostic report would help.")
        PlugError.HELPER_LOST -> say("后台程序被系统关了，手机的 USB 已经恢复。", "The helper was closed by the system. The phone's own USB is back.")
        PlugError.INTERNAL -> say("出错了。USB 会自动恢复，如果没有，请重启手机。", "Something went wrong. USB comes back by itself; if not, restart the phone.")
    }
}
