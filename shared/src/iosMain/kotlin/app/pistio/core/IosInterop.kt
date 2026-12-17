package app.pistio.core

import app.pistio.core.importing.ImportFile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.posix.memcpy

/** Bridges Foundation types for the Swift app without copying byte by byte. */
@OptIn(ExperimentalForeignApi::class)
object IosInterop {
    fun importFile(name: String, data: NSData): ImportFile = ImportFile(name, data.toByteArray())

    fun bytes(data: NSData): ByteArray = data.toByteArray()

    private fun NSData.toByteArray(): ByteArray {
        val size = length.toInt()
        val out = ByteArray(size)
        if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
        return out
    }
}
