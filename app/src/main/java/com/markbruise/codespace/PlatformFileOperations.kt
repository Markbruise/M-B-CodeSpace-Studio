package com.markbruise.codespace

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException

/**
 * File operations backed by Android's POSIX APIs (available from API 21).
 * Keeps project writes atomic without java.nio.file, which is API 26+.
 */
internal object PlatformFileOperations {
    fun isSymbolicLink(file: File): Boolean =
        try {
            OsConstants.S_ISLNK(Os.lstat(file.absolutePath).st_mode)
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.ENOENT || error.errno == OsConstants.ENOTDIR) {
                false
            } else {
                throw IOException("Could not inspect " + file.name + ".", error)
            }
        }

    fun move(source: File, destination: File, replaceExisting: Boolean = false) {
        if (!source.exists() && !isSymbolicLink(source)) {
            throw IOException("The source file is no longer available.")
        }
        if (!replaceExisting && (destination.exists() || isSymbolicLink(destination))) {
            throw IOException("The destination already exists.")
        }
        try {
            Os.rename(source.absolutePath, destination.absolutePath)
        } catch (error: ErrnoException) {
            throw IOException("Could not safely move " + source.name + ".", error)
        }
    }
}
