// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.app.AlertDialog
import android.view.View
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import app.plugas.Engine
import app.plugas.Phase
import app.plugas.R
import app.plugas.core.DeviceKind
import app.plugas.core.DiskImage
import app.plugas.core.ImageFile
import app.plugas.core.Images
import app.plugas.core.PlugRequest
import java.io.File

/** Chooses or creates the file that becomes the USB drive or the CD. */
class ImageScreen(host: MainActivity, private val kinds: Set<DeviceKind>) : Screen(host) {
    private val cdrom = DeviceKind.CDROM in kinds
    private val list = kit.column()
    override val view: View = with(kit) { ScrollView(host).apply { addView(list); pad(16, 8) } }
    private var creating = false

    init {
        Engine.loadImages()
    }

    override fun refresh() {
        with(kit) {
            list.removeAllViews()
            fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
            add(row(
                iconButton(R.drawable.ic_arrow_back, "返回") { host.show(HomeScreen(host)) },
                text(if (cdrom) "放哪张光盘" else "用哪个 U 盘", 22f, bold = true).at(weighted()),
                gap = 4,
            ), 0)
            val images = Engine.images
            if (images == null || creating || Engine.phase == Phase.PLUGGING) {
                val what = if (creating) "正在新建，大的要等一会儿" else if (images == null) "正在找镜像文件" else Texts.PLUGGING
                add(card(row(ProgressBar(host).at(wrap()), text(what, 16f), gap = 14)), 12)
                return
            }
            val shown = if (cdrom) images.filter { it.path.endsWith(".iso", ignoreCase = true) } else images
            if (!cdrom) {
                add(button("新建空白 U 盘", Kit.Look.MAIN, R.drawable.ic_add) { askSize() }, 12)
            }
            if (shown.isEmpty()) {
                val kind = if (cdrom) ".iso" else ".img 或 .iso"
                add(card(text("还没有镜像", 18f, bold = true),
                    text("把 $kind 文件放进手机的“下载”或“PlugAs”文件夹，再点刷新。", 15f, color.faint)), 12)
            }
            for (image in shown) add(imageCard(image), 10)
            add(button("刷新", Kit.Look.PLAIN) { Engine.loadImages() }, 16)
            add(space(24), 0)
        }
    }

    private fun imageCard(image: ImageFile): View = with(kit) {
        val file = File(image.path)
        val iso = file.extension.equals("iso", ignoreCase = true)
        val own = file.parentFile?.name == Images.FOLDER
        val tooBig = cdrom && image.size > CD_LIMIT
        val writable = Switch(context).apply {
            text = "允许电脑写入"
            textSize = 15f
            setTextColor(color.text)
            isChecked = own && !iso
        }
        val parts = ArrayList<View>()
        parts.add(row(
            icon(if (cdrom) R.drawable.ic_album else R.drawable.ic_hard_drive, color.accent, 28),
            column(text(file.name, 16f, bold = true), text(size(image.size), 13f, color.faint), gap = 2).at(weighted()),
            gap = 14,
        ))
        if (tooBig) parts.add(text("超过 2.3 GB，当光驱会被截断。返回选“U 盘”，多数系统安装镜像也能用。", 13f, color.danger))
        if (!cdrom && !iso) parts.add(writable)
        if (!tooBig) {
            parts.add(button(Texts.PLUG, Kit.Look.SOFT, R.drawable.ic_cable) {
                host.plug(PlugRequest(kinds, DiskImage(image.path, writable = !cdrom && !iso && writable.isChecked)))
            })
        }
        card(*parts.toTypedArray(), gap = 10)
    }

    private fun askSize() {
        val sizes = longArrayOf(1, 4, 8, 16, 32)
        val labels = sizes.map { "$it GB" }.toTypedArray()
        host.open(
            AlertDialog.Builder(host).setTitle("新建多大的 U 盘？会占用同样大的手机空间")
                .setItems(labels) { _, i -> create(sizes[i]) }
                .setNegativeButton(Texts.CANCEL, null)
        )
    }

    private fun create(gigabytes: Long) {
        val taken = Engine.images.orEmpty().map { File(it.path).nameWithoutExtension }.toSet()
        val base = "U盘-${gigabytes}GB"
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
        creating = true
        Engine.createImage(name, gigabytes shl 30) { creating = false }
    }

    companion object {
        /** The kernel's virtual CD holds 256 "minutes"; anything longer is silently cut off. */
        const val CD_LIMIT = (256L * 60 * 75 - 1) * 2048

        fun size(bytes: Long): String = when {
            bytes >= 1L shl 30 -> "%.1f GB".format(bytes / 1073741824.0)
            else -> "%.1f MB".format(bytes / 1048576.0)
        }
    }
}
