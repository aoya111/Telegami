package com.aoya.telegami.core.obfuscate

import com.aoya.telegami.util.loge
import com.aoya.telegami.util.logw

object ResolverManager {
    private lateinit var resolver: Resolver

    private val packageToVariant =
        mapOf(
            "it.octogram.android" to "octogram",
            "org.telegram.messenger" to "telegram",
            "tw.nekomimi.nekogram" to "nekogram",
            "uz.unnarsx.cherrygram" to "cherrygram",
        )

    fun init(
        packageName: String,
        modulePath: String,
    ) {
        resolver =
            try {
                val variantName = packageToVariant[packageName]
                if (variantName != null) {
                    JsonResolver.fromModuleAssets(modulePath, variantName)
                } else {
                    logw("Unknown package $packageName")
                    Default
                }
            } catch (e: Exception) {
                loge("Telegami: Failed to load mappings", e)
                Default
            }
    }

    fun get(className: String): String = resolver.get(className)

    fun getMethod(
        className: String,
        methodName: String,
    ): String = resolver.getMethod(className, methodName)

    fun getField(
        className: String,
        fieldName: String,
    ): String = resolver.getField(className, fieldName)

    /**
     * Name of R8's merged-class discriminator. Mappings that predate the
     * entry fall back to the name R8 used for these classes.
     */
    fun classIdField(className: String): String {
        val mapped = getField(className, "\$r8\$classId")
        return if (mapped == "\$r8\$classId") "a" else mapped
    }
}
