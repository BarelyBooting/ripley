package com.barelybooting.rip.protocol

import java.io.IOException
import java.io.InputStream

/** The protocols a person can start by hand. ZMODEM is not here: it announces itself (ZmodemStart). */
enum class ManualProtocol { XMODEM, XMODEM_1K, YMODEM }

/** Why a transfer stopped. The words for each are in TransferText. */
enum class TransferFault {
    CANCELLED_HERE, CANCELLED_BY_BOARD, CONNECTION_LOST, NO_ANSWER, TOO_MANY_ERRORS, TOO_LARGE, SIZE_MISMATCH,
    ENDED_EARLY, STORAGE, UNREADABLE, REFUSED_BY_BOARD, COMMAND_REFUSED, PROTOCOL, WRONG_PROTOCOL,
}

/**
 * A file the board offers. [rawName] is the board's text and is never used as a name; see TransferName. [stamp] is the
 * modification time as the board wrote it, only ever compared; [bytesLeft] counts this file and those after it.
 */
class OfferedFile(
    val rawName: ByteArray,
    val size: Long?,
    val filesAfter: Int,
    val stamp: String = "",
    val bytesLeft: Long? = null,
)

/** One file to send. [open] gives it from its first byte and may be called again to go back. */
class UploadFile(val name: String, val size: Long?, val open: () -> InputStream)

/** What a receiving engine reports. It never opens, names or places a file. */
interface ReceiveHost {
    fun offered(file: OfferedFile)

    /** XMODEM only: the first block of the one, nameless file is here. */
    fun begun() {}

    /** The answer to [ZmodemReceiver.checkPrefix]: the board's CRC-32, or null when it gave none. */
    fun prefixChecked(crc: Long?) {}

    @Throws(IOException::class)
    fun write(buf: ByteArray, len: Int)

    /** The current file is whole. False when it could not be stored. */
    fun fileDone(): Boolean

    /** The board has no more files. */
    fun sessionDone()
    fun failed(fault: TransferFault)
}

/** What a sending engine reports. */
interface SendHost {
    /** File [index] of the batch is now the current one. */
    fun fileStarted(index: Int) {}

    /** Blocks handed out but not yet written are out of date: the board asked for another position. */
    fun dropBlocks()

    /** The board has the whole current file. */
    fun fileDone()

    /** The board did not want the current file. */
    fun fileSkipped() {}

    /** The closing handshake is done. */
    fun sessionDone()
    fun failed(fault: TransferFault)
}

/** Bytes in through [accept], time through [tick]; the caller holds one lock around every call. */
internal interface ReceiveEngine {
    val received: Long
    fun start(now: Long)

    /** Takes bytes from [from] on. Returns the index after the last one used: past the end of the session, none are. */
    fun accept(bytes: ByteArray, from: Int, now: Long): Int
    fun acceptFile(now: Long)
    fun skipFile(now: Long)
    fun tick(now: Long)
}

internal interface SendEngine {
    /** Bytes of the current file the board has confirmed, and where in the file this session began. */
    val confirmed: Long
    val startedAt: Long
    fun accept(bytes: ByteArray, from: Int, now: Long): Int
    fun tick(now: Long)

    /** The next piece for the wire, or null when there is nothing to send now. */
    fun nextBlock(now: Long): ByteArray?

    /** Lets go of the file. Safe to call again. */
    fun close()
}
