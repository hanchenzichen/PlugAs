// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import app.plugas.core.CheckStep
import app.plugas.core.ComboProblem
import app.plugas.core.DeviceKind
import app.plugas.core.PlugError
import app.plugas.core.Reason

/** Every word the app shows, in one place, so that other languages can be added later. */
object Texts {
    const val APP = "PlugAs"
    const val UNTESTED = "测试版：代码只在虚拟机里跑过，还没有在真手机上测试过。建议先用不重要的电脑和文件试。"

    const val ROOT_TITLE = "先给 PlugAs root 权限"
    const val ROOT_BODY = "改 USB 身份要用到 root。点下面的按钮，再在 Magisk、KernelSU 或 APatch 的弹窗里点允许。"
    const val ROOT_BUTTON = "授权并开始检测"
    const val ROOT_REFUSED = "没拿到 root 权限。请到 root 管理器里允许 PlugAs，再点一次。"
    const val ROOT_ASKING = "正在等 root 授权"
    const val SCANNING = "正在检测这台手机能变成什么"
    const val CHECKING = "正在体检，大约 20 秒，先别拔线"
    const val PLUGGING = "正在切换 USB"
    const val UNPLUGGING = "正在恢复 USB"

    const val NOW_NORMAL = "现在是普通手机"
    const val NOW_NORMAL_HINT = "选一个，手机插到电脑上就会变成它。"
    const val COMBO = "组合"
    const val COMBO_HINT = "点选几样，一起插上去。"
    const val COMBO_CANCEL = "取消"
    const val PLUG = "插上"
    const val UNPLUG = "断开并恢复"
    const val RESCAN = "重新检测"
    const val DIAGNOSE = "诊断"

    const val SECTION_READY = "能用"
    const val SECTION_SYSTEM = "安卓自带，PlugAs 带你过去"
    const val SECTION_PLANNED = "手机支持，功能还在做"
    const val SECTION_NO = "这台手机用不了"
    const val EMPTY_READY = "没有检测到能用的。点右上角的“诊断”，把报告发给开发者。"

    const val WARN_TITLE = "插上之前"
    const val WARN_BODY = "手机变成别的设备时，USB 调试和传文件会先断开。点“断开并恢复”就会回来，实在不行，重启手机一定会恢复。\n\n第一次用某种设备时先试 30 秒，不点“正常，继续用”就自动恢复。\n\n如果正在传文件，先等它传完。"
    const val WARN_AGAIN = "以后不再提示"
    const val CANCEL = "取消"
    const val CLOSE = "知道了"

    const val STATE_READY = "电脑已经认出来了"
    const val STATE_WAITING = "等电脑连接，请插上数据线"
    const val STATE_NEGOTIATING = "电脑正在识别"
    const val STATE_SUSPENDED = "电脑休眠了，或者停用了这个设备"
    const val STATE_UNKNOWN = "这台手机不报告连接状态，直接试就行"
    const val STALLED = "电脑没有在接收，刚才的输入已经丢弃。"

    const val TRIAL_KEEP = "正常，继续用"
    fun trial(seconds: Long) = "先试一下，$seconds 秒后自动恢复手机的 USB"
    const val TRIAL_OVER = "30 秒到了，已经自动恢复手机原来的 USB。想一直用，再插一次，点“$TRIAL_KEEP”。"

    const val CHECK_TITLE = "一键体检"
    const val CHECK_BODY = "自动当一次鼠标再断开，看手机原来的 USB 能不能回来。先用数据线连上电脑，大约 20 秒。"
    const val CHECK_BUTTON = "开始体检"
    const val CHECK_NONE = "这台手机没有能用来体检的设备。"
    const val CHECK_GOOD = "体检通过，手机原来的 USB 能回来。"
    const val CHECK_NO_COMPUTER = "手机的 USB 能还原，但没等到电脑。插好数据线再体检一次，结果更准。"
    const val CHECK_BAD = "体检没通过。先别用 PlugAs，把诊断报告发给开发者。USB 不正常的话，重启手机就会恢复。"

    fun step(s: CheckStep) = when (s) {
        CheckStep.BEFORE -> "记下手机原来的 USB"
        CheckStep.PLUG -> "插上设备"
        CheckStep.COMPUTER -> "电脑认出设备"
        CheckStep.INPUT -> "发送输入"
        CheckStep.UNPLUG -> "断开设备"
        CheckStep.BACK -> "手机原来的 USB 回来"
    }

    const val EJECT_TITLE = "在电脑上弹出了吗？"
    const val EJECT_BODY = "这个 U 盘允许电脑写入。没弹出就断开，里面的文件可能损坏。先在电脑上点“安全删除”或“弹出”，再回来断开。"
    const val EJECT_DONE = "弹出了，断开"

    const val FEEDBACK_TITLE = "刚才好用吗？"
    const val FEEDBACK_BODY = "你的回答只记在这台手机上，会写进诊断报告，方便知道哪些功能在真机上可用。"
    const val FEEDBACK_GOOD = "好用"
    const val FEEDBACK_BAD = "有问题"
    const val FEEDBACK_SKIP = "没试"
    const val CONFIRMED = "你确认过好用"
    const val NOT_CONFIRMED = "未经真机验证"
    const val REPORTED_BAD = "你反馈过有问题"

    const val NOTIFICATION_CHANNEL = "USB 模拟中"
    const val NOTIFICATION_TITLE = "手机正在当别的 USB 设备"
    const val NOTIFICATION_TEXT = "用完点“断开并恢复”，USB 调试和传文件就会回来。"

    fun name(k: DeviceKind) = when (k) {
        DeviceKind.KEYBOARD -> "键盘"
        DeviceKind.MOUSE -> "鼠标"
        DeviceKind.GAMEPAD -> "手柄"
        DeviceKind.TOUCHSCREEN -> "触摸屏"
        DeviceKind.SCANNER -> "扫码枪"
        DeviceKind.DISK -> "U 盘"
        DeviceKind.CDROM -> "光驱"
        DeviceKind.SERIAL -> "串口"
        DeviceKind.NETWORK -> "USB 网卡"
        DeviceKind.MIDI -> "MIDI 琴键"
        DeviceKind.SOUND_CARD -> "麦克风和音箱"
        DeviceKind.WEBCAM -> "摄像头"
        DeviceKind.SECURITY_KEY -> "安全密钥"
        DeviceKind.SMART_CARD -> "读卡器"
        DeviceKind.PRINTER -> "打印机"
    }

    fun describe(k: DeviceKind) = when (k) {
        DeviceKind.KEYBOARD -> "打字、快捷键和功能键"
        DeviceKind.MOUSE -> "触控板，加音量和播放键"
        DeviceKind.GAMEPAD -> "双摇杆、方向键和按键"
        DeviceKind.TOUCHSCREEN -> "手指点哪里，电脑就点哪里"
        DeviceKind.SCANNER -> "用摄像头扫码，直接输进电脑"
        DeviceKind.DISK -> "把手机里的镜像当 U 盘"
        DeviceKind.CDROM -> "放 ISO，用来装系统"
        DeviceKind.SERIAL -> "和电脑互发文字，调试用"
        DeviceKind.NETWORK -> "把手机的网络分给电脑"
        DeviceKind.MIDI -> "在编曲软件里弹琴"
        DeviceKind.SOUND_CARD -> "电脑用手机收音和放声"
        DeviceKind.WEBCAM -> "电脑开会时用手机镜头"
        DeviceKind.SECURITY_KEY -> "登录网站时当安全密钥"
        DeviceKind.SMART_CARD -> "当接触式智能卡读卡器"
        DeviceKind.PRINTER -> "接住电脑打印的内容"
    }

    fun reason(r: Reason) = when (r) {
        Reason.NONE -> ""
        Reason.NO_ROOT -> "没有 root 权限"
        Reason.NO_CONFIGFS -> "系统内核没开放 USB 配置"
        Reason.NO_CONTROLLER -> "没找到 USB 控制器"
        Reason.DRIVER_MISSING -> "系统内核里没有这个驱动"
        Reason.HID_SLOTS_FULL -> "4 个键鼠类名额被别的程序占满了"
        Reason.PROBE_CRASHED -> "上次检测它时手机重启了，已跳过"
        Reason.GADGET_REFUSED -> "手机厂商的内核不让新建 USB 设备"
        Reason.PROBE_FAILED -> "检测时内核报错，不确定能不能用"
    }

    fun problem(p: ComboProblem) = when (p) {
        ComboProblem.NOTHING_SELECTED -> "还没有选"
        ComboProblem.NOT_BUILT_IN -> "有的功能还没做好"
        ComboProblem.NOT_SUPPORTED -> "有的这台手机不支持"
        ComboProblem.TWO_DISKS -> "U 盘和光驱只能选一个"
        ComboProblem.HID_SLOTS -> "键盘、鼠标、手柄的名额不够了"
        ComboProblem.ENDPOINTS_MAYBE -> "选得有点多，不一定插得上"
    }

    fun error(e: PlugError) = when (e) {
        PlugError.NO_CONFIGFS -> "这台手机的内核没开放 USB 配置，没法模拟。"
        PlugError.NO_CONTROLLER -> "没找到 USB 控制器。"
        PlugError.ALREADY_PLUGGED -> "已经插着别的设备了，先断开它。"
        PlugError.NOT_PLUGGED -> "现在没有插着设备。"
        PlugError.BAD_REQUEST -> "这个组合用不了。"
        PlugError.BAD_IMAGE -> "这个镜像用不了。文件要放在手机存储里，名字以 .iso 或 .img 结尾，新建时不能和已有的重名。"
        PlugError.CD_SIZE -> "这个文件不能当光驱：要在 0.6 MB 到 2.2 GB 之间，再大会被内核截断。可以改用“U 盘”。"
        PlugError.IMAGE_IN_USE -> "这个镜像正被手机系统使用。"
        PlugError.BUILD_FAILED -> "内核不接受这个设备。USB 没有动过，还是原来的样子。"
        PlugError.SYSTEM_UNBIND_FAILED -> "手机原来的 USB 断不开。USB 还是原来的样子。"
        PlugError.BIND_FAILED -> "插不上去，已经恢复成原来的 USB。可以少选几样再试。"
        PlugError.NODE_MISSING -> "设备插上了但打不开，已经恢复成原来的 USB。"
        PlugError.NODE_STUCK -> "上次的设备还没完全放开。请重启手机再用，避免出问题。"
        PlugError.RESTORE_INCOMPLETE -> "USB 没有完全恢复。先拔掉数据线再点一次恢复，还不行就重启手机，重启一定会恢复。"
        PlugError.NO_SPACE -> "手机空间不够。新建镜像后至少要剩 1 GB。"
        PlugError.INTERNAL -> "出错了。USB 会自动恢复，如果没有，请重启手机。"
    }
}
