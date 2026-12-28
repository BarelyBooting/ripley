package com.barelybooting.rip.rip2

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Writes the engine's picture of each .rip file as a PNG, to compare with other programs. As a test run:
 * main(<file or folder>, <folder for the pictures>, extras for the mode with extras), from the IDE or a scratch test.
 */
object Rip2Png {
    fun draw(bytes: ByteArray, extras: Boolean = false): Rip2Engine {
        var now = 0L
        val e = Rip2Engine(extras = extras, clock = { now })
        e.feed(bytes)
        while (e.nextWakeMillis() >= 0) {
            now = maxOf(now + 1, e.nextWakeMillis())
            e.tick(now)
        }
        return e
    }

    fun write(e: Rip2Engine, to: File) {
        val px = IntArray(e.width * e.height).also(e::snapshot)
        val image = BufferedImage(e.width, e.height, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, e.width, e.height, px, 0, e.width)
        to.parentFile?.mkdirs()
        ImageIO.write(image, "png", to)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val from = File(args[0])
        val files = if (from.isDirectory) from.listFiles { f -> f.extension.equals("rip", true) }!!.sorted() else listOf(from)
        for (f in files) write(draw(f.readBytes(), args.getOrNull(2) == "extras"), File(args[1], f.nameWithoutExtension + ".png"))
    }
}
