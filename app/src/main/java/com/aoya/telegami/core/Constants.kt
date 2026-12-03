package com.aoya.telegami.core

object Constants {
    const val APP_ID = "com.aoya.telegami"
    const val APP_DEBUG_ID = "com.aoya.telegami.debug"

    const val COMPONENT_NAME_DEFAULT = "com.aoya.telegami.MainActivityLauncher"

    const val GITHUB_REPO = "https://github.com/aoya111/Telegami"
    const val TELEGRAM_CHANNEL = "https://t.me/TGamiApp"

    // Only clients that have an obfuscation mapping in assets. XposedInit
    // ignores every other package, so listing them only hides that they are
    // unsupported.
    val SUPPORTED_TELEGRAM_PACKAGES =
        setOf(
            "it.octogram.android",
            "org.telegram.messenger",
            "tw.nekomimi.nekogram",
            "uz.unnarsx.cherrygram",
        )
}
