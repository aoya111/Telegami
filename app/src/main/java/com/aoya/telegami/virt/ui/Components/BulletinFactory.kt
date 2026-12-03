package com.aoya.telegami.virt.ui.components

import com.aoya.telegami.Telegami
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.condition.type.VagueType
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver

class BulletinFactory(
    private val instance: Any,
) {
    private val objPath = OBJ_PATH

    companion object {
        private const val OBJ_PATH = "org.telegram.ui.Components.BulletinFactory"

        fun createSaveToGalleryBulletin(
            ctx: Any,
            video: Boolean,
            arg3: Any?,
        ): Bulletin {
            val factory = (Telegami.loadClass(resolver.get(OBJ_PATH)) as Class<Any>).resolve()
            val name = resolver.getMethod(OBJ_PATH, "createSaveToGalleryBulletin")
            val twoArgs =
                runCatching {
                    factory.firstMethod {
                        this.name = name
                        parameters(VagueType, Boolean::class.javaPrimitiveType!!)
                    }
                }.getOrNull()
            val method =
                twoArgs
                    ?: factory.firstMethod {
                        this.name = name
                        parameters(VagueType, Boolean::class.javaPrimitiveType!!, VagueType)
                    }
            val result =
                if (twoArgs != null) {
                    method.invoke(ctx, video)
                } else {
                    method.invoke(ctx, video, arg3)
                }
            return Bulletin(result!!)
        }
    }
}
