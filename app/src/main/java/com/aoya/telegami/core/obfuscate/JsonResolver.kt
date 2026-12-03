package com.aoya.telegami.core.obfuscate

import com.aoya.telegami.Telegami
import com.aoya.telegami.core.ModuleAssets
import com.aoya.telegami.util.logd
import com.aoya.telegami.util.logw
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class MappingEntry(
    val obfuscated: String,
    val hint: String? = null,
)

@Serializable
data class ClassMapping(
    val obfuscated: String,
    val hint: String? = null,
    val methods: Map<String, MappingEntry> = emptyMap(),
    val fields: Map<String, MappingEntry> = emptyMap(),
)

@Serializable
data class ObfuscationMappings(
    val variant: String,
    @SerialName("package_name")
    val packageName: String,
    val version: String? = null,
    val updated: String? = null,
    val mappings: Map<String, ClassMapping> = emptyMap(),
)

class JsonResolver(
    private val mappings: ObfuscationMappings,
) : Resolver {
    override fun get(className: String): String = mappings.mappings[className]?.obfuscated ?: className

    override fun getMethod(
        className: String,
        methodName: String,
    ): String =
        mappings.mappings[className]
            ?.methods
            ?.get(methodName)
            ?.obfuscated ?: methodName

    override fun getField(
        className: String,
        fieldName: String,
    ): String =
        mappings.mappings[className]
            ?.fields
            ?.get(fieldName)
            ?.obfuscated ?: fieldName

    companion object {
        private val json =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
            }

        fun fromModuleAssets(
            modulePath: String,
            variantName: String,
        ): JsonResolver {
            val jsonString =
                ModuleAssets.open(modulePath, "obfuscation_mappings/${variantName.lowercase()}.json")
                    .bufferedReader()
                    .use { it.readText() }

            val mappings = json.decodeFromString<ObfuscationMappings>(jsonString)
            warnIfVersionMismatch(mappings)
            logd("Loaded $variantName (${mappings.mappings.size} classes)")
            return JsonResolver(mappings)
        }

        /**
         * A mapping built for another client version still resolves names, but
         * they may now point at unrelated members. Say so instead of hooking
         * blindly.
         */
        private fun warnIfVersionMismatch(mappings: ObfuscationMappings) {
            val expected = mappings.version ?: return
            val actual =
                runCatching {
                    @Suppress("DEPRECATION")
                    Telegami.context.packageManager.getPackageInfo(Telegami.packageName, 0).versionName
                }.getOrNull()
            if (actual != null && actual != expected) {
                logw(
                    "Obfuscation mapping (${mappings.variant}) targets $expected but the host is $actual; " +
                        "hooks may resolve the wrong members",
                )
            }
        }
    }
}
