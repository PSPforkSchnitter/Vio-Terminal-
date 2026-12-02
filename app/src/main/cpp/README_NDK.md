# Vio Terminal Native PTY (NDK / JNI) Build Instructions

The cloud build container in this workspace does not include the Android NDK (`ndk-bundle`), CMake, or a C cross-compiler (`clang`/`aarch64-linux-gnu-gcc`), so `libvio_pty.so` cannot be compiled inside the container.

Full NDK C99 + JNI sources are provided under `app/src/main/cpp/`:
- `vio_pty.c` (`forkpty()`, `TIOCSWINSZ` resize, process-group `kill(-pid, sig)` for `SIGINT`/`SIGTERM`, `read`/`write`/`close`, `waitpid`)
- `CMakeLists.txt`

## How to Enable Native PTY Compilation Locally

1. Install **NDK (Side by side)** and **CMake 3.22.1+** in Android Studio SDK Manager (or set `ANDROID_NDK_HOME`).
2. Either set `ANDROID_NDK_HOME` in your environment or pass `-PenableNativePty=true` to Gradle:
   ```bash
   ./gradlew assembleDebug -PenableNativePty=true
   ```
3. `app/build.gradle.kts` automatically attaches `src/main/cpp/CMakeLists.txt` when NDK is present or `-PenableNativePty=true` is specified, packaging `libvio_pty.so` for `arm64-v8a`, `armeabi-v7a`, and `x86_64` into APK `jniLibs/`.
4. At runtime, `NativePtyBridge.isAvailable` loads `System.loadLibrary("vio_pty")` and `TerminalSessionManager` upgrades from `ProcessBuilder` pipes to real kernel PTY sessions automatically.
