package com.example.domain.terminal

/**
 * JNI wrapper around `libvio_pty.so` (`app/src/main/cpp/vio_pty.c`).
 *
 * When `libvio_pty.so` is compiled with Android NDK and packaged into `jniLibs/<abi>/`,
 * `isAvailable` becomes `true` and [TerminalSessionManager] allocates real kernel pseudo-terminals
 * (`forkpty`, `TIOCSWINSZ` resize, process-group `SIGINT`/`SIGTERM`, raw byte I/O).
 *
 * When built without NDK (e.g. cloud container lacking `ndk-bundle`), `isAvailable` honestly
 * reports `false` and the terminal falls back to `ProcessBuilder` pipes without faking PTY support.
 */
object NativePtyBridge {
    const val SIGINT = 2
    const val SIGTERM = 15
    const val SIGKILL = 9
    const val SIGHUP = 1

    val loadError: String?
    val isAvailable: Boolean

    init {
        var loaded = false
        var errMsg: String? = null
        try {
            System.loadLibrary("vio_pty")
            loaded = true
        } catch (t: UnsatisfiedLinkError) {
            errMsg = t.message ?: "libvio_pty.so not packaged (NDK build required)"
        } catch (t: Throwable) {
            errMsg = t.message
        }
        isAvailable = loaded
        loadError = errMsg
    }

    data class PtyProcess(
        val pid: Int,
        val masterFd: Int
    )

    fun openPtyProcess(
        executable: String,
        cwd: String,
        args: List<String>,
        envMap: Map<String, String>,
        rows: Int,
        cols: Int
    ): PtyProcess? {
        if (!isAvailable) return null
        val envArray = envMap.entries.map { "${it.key}=${it.value}" }.toTypedArray()
        val pair = nativeCreateSubprocess(
            executablePath = executable,
            cwdPath = cwd,
            argvArray = args.toTypedArray(),
            envpArray = envArray,
            rows = rows,
            cols = cols
        ) ?: return null
        if (pair.size < 2 || pair[0] <= 0 || pair[1] < 0) return null
        return PtyProcess(pid = pair[0], masterFd = pair[1])
    }

    fun resize(masterFd: Int, rows: Int, cols: Int): Boolean {
        if (!isAvailable || masterFd < 0) return false
        return nativeResizePty(masterFd, rows, cols) == 0
    }

    fun read(masterFd: Int, buffer: ByteArray): Int {
        if (!isAvailable || masterFd < 0) return -1
        return nativeReadFd(masterFd, buffer, buffer.size)
    }

    fun write(masterFd: Int, bytes: ByteArray): Int {
        if (!isAvailable || masterFd < 0) return -1
        return nativeWriteFd(masterFd, bytes, bytes.size)
    }

    fun sendSignal(pid: Int, signal: Int): Boolean {
        if (!isAvailable || pid <= 0) return false
        return nativeSendSignal(pid, signal) == 0
    }

    fun waitForExit(pid: Int): Int {
        if (!isAvailable || pid <= 0) return -1
        return nativeWaitForPid(pid)
    }

    fun close(masterFd: Int) {
        if (!isAvailable || masterFd < 0) return
        nativeCloseFd(masterFd)
    }

    private external fun nativeCreateSubprocess(
        executablePath: String,
        cwdPath: String,
        argvArray: Array<String>,
        envpArray: Array<String>,
        rows: Int,
        cols: Int
    ): IntArray?

    private external fun nativeResizePty(masterFd: Int, rows: Int, cols: Int): Int
    private external fun nativeReadFd(fd: Int, buffer: ByteArray, maxLen: Int): Int
    private external fun nativeWriteFd(fd: Int, data: ByteArray, length: Int): Int
    private external fun nativeSendSignal(pid: Int, signalNumber: Int): Int
    private external fun nativeWaitForPid(pid: Int): Int
    private external fun nativeCloseFd(fd: Int)
}
