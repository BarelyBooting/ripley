package com.barelybooting.rip

/**
 * JNI entry points into the RIPlib bridge (app/src/main/cpp/bridge.c).
 *
 * This object stays in the root package on purpose: the JNI symbol names in bridge.c
 * (Java_com_barelybooting_rip_NativeRip_*) encode the class name. Moving it needs a
 * matching change there and a test that the library still loads.
 */
object NativeRip {
    init {
        System.loadLibrary("barelyrip")
    }

    @JvmStatic external fun reset()
    @JvmStatic external fun feed(bytes: ByteArray)
    @JvmStatic external fun tap(x: Int, y: Int)
    @JvmStatic external fun snapshot(pixels: IntArray)
    @JvmStatic external fun drain(): ByteArray?
    @JvmStatic external fun unsupported(): Boolean

    /** Pie-fill rows the deterministic work budget skipped since the last [reset]. Zero for every legitimate stream. */
    @JvmStatic external fun skippedRows(): Long
}
