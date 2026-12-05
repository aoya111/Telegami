package com.aoya.telegami.hooks

import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.aoya.telegami.Telegami
import com.aoya.telegami.service.Config
import com.aoya.telegami.util.findMethod
import com.aoya.telegami.virt.messenger.LocaleController
import io.github.libxposed.api.XposedInterface
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver

object AllowSaveVideos {
    const val STORY_ITEM_HOLDER_CN = "org.telegram.ui.Stories.PeerStoriesView\$StoryItemHolder"
    const val STORY_MENU_CN = "org.telegram.ui.Stories.PeerStoriesView\$StoryMenu"
    const val STORIES_VIEW_CN = "org.telegram.ui.Stories.PeerStoriesView"
    const val ACTION_MENU_ITEM_CN = "org.telegram.ui.ActionBar.ActionBarMenuItem"
    private const val SAVE_ITEM_TAG = "telegami_story_save"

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
        installStorySaveAction(xposed, classLoader)
    }

    /**
     * The native "save image" item is only added for the story owner. Append
     * the same action for every story, reusing Telegram's own save path.
     */
    private fun installStorySaveAction(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        runCatching {
            val method = classLoader.findMethod(STORY_MENU_CN, "populate", 1)
            xposed.hook(method).intercept { chain ->
                val result = chain.proceed(chain.args.toTypedArray())
                try {
                    if (Config.isFeatureEnabled("AllowSaveVideos")) {
                        (chain.args.getOrNull(0) as? ViewGroup)?.let { layout ->
                            addSaveItem(chain.thisObject, layout)
                        }
                    }
                } catch (throwable: Throwable) {
                    Log.e("Telegami", "Failed to add story save action", throwable)
                }
                result
            }
        }.onFailure {
            Log.w("Telegami", "story save action unavailable: ${it.message}")
        }
    }

    private fun addSaveItem(
        menu: Any?,
        layout: ViewGroup,
    ) {
        if (menu == null || layout.findViewWithTag<View>(SAVE_ITEM_TAG) != null) return
        val menuClass = menu.javaClass
        val viewerName = resolver.getField(STORY_MENU_CN, "viewer")
        val providerName = resolver.getField(STORY_MENU_CN, "resourcesProvider")
        val viewer = field(menuClass, menu, viewerName) ?: return
        val provider = runCatching { field(menuClass, menu, providerName) }.getOrNull()
        val itemClass = Telegami.loadClass(resolver.get(ACTION_MENU_ITEM_CN))
        val addName = resolver.getMethod(ACTION_MENU_ITEM_CN, "addToMenu")
        val addMethod =
            itemClass.declaredMethods.firstOrNull {
                it.name == addName &&
                    java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                    (it.parameterCount == 7 || it.parameterCount == 8)
            } ?: return
        val icon = Telegami.getResource("msg_gallery", "drawable")
        val text =
            LocaleController.getString(
                Telegami.getResource("SaveToGallery", "string"),
                "Save to gallery",
            )
        val item =
            if (addMethod.parameterCount == 8) {
                addMethod.invoke(null, false, false, layout, icon, null, text, false, provider)
            } else {
                addMethod.invoke(null, false, false, layout, icon, text, false, provider)
            } as? View
        if (item == null) return
        item.tag = SAVE_ITEM_TAG
        item.setOnClickListener {
            runCatching {
                val save =
                    viewer.javaClass.getMethod(resolver.getMethod(STORIES_VIEW_CN, "saveCurrentStory"))
                save.invoke(viewer)
            }.onFailure {
                Log.e("Telegami", "Failed to save story", it)
            }
        }
    }

    private fun field(
        clazz: Class<*>,
        target: Any,
        name: String,
    ): Any? {
        var current: Class<*>? = clazz
        while (current != null) {
            try {
                return current.getDeclaredField(name).apply { isAccessible = true }.get(target)
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }
}
