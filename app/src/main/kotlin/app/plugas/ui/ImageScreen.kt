// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.content.res.ColorStateList
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.Phase
import app.plugas.R
import app.plugas.Way
import app.plugas.core.DeviceKind
import app.plugas.core.DiskImage
import app.plugas.core.ImageFile
import app.plugas.core.Images
import app.plugas.core.PlugRequest
import java.io.File

/** Chooses or creates the file that becomes the USB drive or the CD. */
class ImageScreen(host: MainActivity, private val kinds: Set<DeviceKind>) : Screen(host) {
    override val kit = Kit(host, Palette.plain(host.night, Tone.STORAGE))
    private val cdrom = DeviceKind.CDROM in kinds
    private val list = kit.column()
    override val view: View = with(kit) { ScrollView(host).apply { addView(list); isVerticalScrollBarEnabled = false; pad(Kit.EDGE, 12) } }
    private var creating = false

    init {
        Engine.loadImages()
    }

    override fun refresh() {
        with(kit) {
            list.removeAllViews()
            fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
            add(header(if (cdrom) Texts.PICK_CD else Texts.PICK_DISK) { host.goBack() }, 0)
            val images = Engine.images
            if (images == null || creating || Engine.phase == Phase.PLUGGING) {
                val what = if (creating) Texts.IMAGES_CREATING else if (images == null) Texts.IMAGES_LOADING else Texts.opening(Way.USB)
                add(card(row(ProgressBar(host).apply { indeterminateTintList = ColorStateList.valueOf(color.accent) }.at(LinearLayout.LayoutParams(dp(32), dp(32))), text(what, 16f), gap = 14)), 12)
                return
            }
            val shown = if (cdrom) images.filter { it.path.endsWith(".iso", ignoreCase = true) } else images
            if (!cdrom) {
                add(button(Texts.IMAGE_NEW, Kit.Look.MAIN, R.drawable.ic_add) { askSize() }, 12)
            }
            if (shown.isEmpty()) {
                add(card(
                    text(Texts.IMAGES_NONE, 18f, bold = true),
                    text(Texts.imagesHint(if (cdrom) Texts.CD_TYPES else Texts.DISK_TYPES), 15f, color.faint),
                ), 12)
            }
            for (image in shown) add(imageCard(image), 10)
            add(button(Texts.REFRESH, Kit.Look.PLAIN, R.drawable.ic_refresh) { Engine.loadImages() }, 16)
            add(space(24), 0)
        }
    }

    private fun imageCard(image: ImageFile): View = with(kit) {
        val file = File(image.path)
        val iso = file.extension.equals("iso", ignoreCase = true)
        val own = file.parentFile?.name == Images.FOLDER
        val tooBig = cdrom && image.size > Images.CD_SIZES.last
        val writable = switch(Texts.WRITABLE, on = own && !iso)
        val parts = ArrayList<View>()
        parts.add(row(
            chip(if (cdrom) R.drawable.ic_album else R.drawable.ic_hard_drive, color.accent, color.onAccent, 44),
            column(text(file.name, 16f, bold = true), text(size(image.size), 13f, color.faint), gap = 2).at(weighted()),
            gap = 14,
        ))
        if (tooBig) parts.add(text(Texts.CD_TOO_BIG, 13f, color.danger))
        if (!cdrom && !iso) parts.add(writable)
        if (!tooBig) {
            parts.add(button(Texts.PLUG, Kit.Look.SOFT, R.drawable.ic_cable) {
                host.plug(PlugRequest(kinds, DiskImage(image.path, writable = !cdrom && !iso && writable.isChecked)))
            })
        }
        card(*parts.toTypedArray(), gap = 10)
    }

    private fun askSize() = host.choose(
        Texts.IMAGE_SIZE, Texts.IMAGE_SIZE_BODY, listOf(1L, 4L, 8L, 16L, 32L), null, { "$it GB" },
    ) { if (it != null) create(it) }

    private fun create(gigabytes: Long) {
        val taken = Engine.images.orEmpty().map { File(it.path).nameWithoutExtension }.toSet()
        val base = Texts.imageName(gigabytes)
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
        creating = true
        Engine.createImage(name, gigabytes shl 30) { creating = false }
    }

    companion object {
        fun size(bytes: Long): String = when {
            bytes >= 1L shl 30 -> "%.1f GB".format(bytes / 1073741824.0)
            else -> "%.1f MB".format(bytes / 1048576.0)
        }
    }
}
