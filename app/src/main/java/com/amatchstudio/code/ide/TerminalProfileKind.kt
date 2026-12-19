package com.amatchstudio.code.ide

/**
 * Runtime profiles supported by the integrated terminal.
 *
 * UBUNTU_USERLAND is an Ubuntu ARM64 root filesystem executed through PRoot.
 * It is not a second kernel, a privileged root process, or a systemd host.
 */
enum class TerminalProfileKind(
    val id: String,
    val label: String,
    val shellLabel: String,
) {
    ANDROID_SHELL("android-sh", "Android Shell", "sh"),
    UBUNTU_USERLAND("ubuntu-userland", "Ubuntu 24.04", "bash"),
}
