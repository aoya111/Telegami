package com.aoya.telegami.hooks

import com.aoya.telegami.service.Config
import com.aoya.telegami.util.findMethod
import io.github.libxposed.api.XposedInterface

object AllowSaveVideos {
    const val STORY_ITEM_HOLDER_CN = "org.telegram.ui.Stories.PeerStoriesView\$StoryItemHolder"

    fun install(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        val method = classLoader.findMethod(STORY_ITEM_HOLDER_CN, "allowScreenshots")
        xposed.hook(method).intercept { chain ->
            if (!Config.isFeatureEnabled("AllowSaveVideos")) {
                return@intercept chain.proceed(chain.args.toTypedArray())
            }
            true
        }
    }
}
