package com.aoya.telegami.virt.messenger

import com.highcapable.kavaref.KavaRef.Companion.asResolver
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver

class FileLoadOperation(
    private val instance: Any,
) {
    private val objPath = "org.telegram.messenger.FileLoadOperation"

    private val fieldDownloadChunkSizeBig by lazy {
        instance
            .asResolver()
            .firstField {
                name = resolver.getField(objPath, "downloadChunkSizeBig")
            }
    }
    private val fieldMaxDownloadRequests by lazy {
        instance
            .asResolver()
            .firstField {
                name = resolver.getField(objPath, "maxDownloadRequests")
            }
    }
    private val fieldMaxDownloadRequestsBig by lazy {
        instance
            .asResolver()
            .firstField {
                name = resolver.getField(objPath, "maxDownloadRequestsBig")
            }
    }
    private val fieldMaxCdnParts by lazy {
        instance
            .asResolver()
            .firstField {
                name = resolver.getField(objPath, "maxCdnParts")
            }
    }

    var downloadChunkSizeBig: Int
        get() = getInt(fieldDownloadChunkSizeBig)
        set(value) = setInt(fieldDownloadChunkSizeBig, value)

    var maxDownloadRequests: Int
        get() = getInt(fieldMaxDownloadRequests)
        set(value) = setInt(fieldMaxDownloadRequests, value)

    var maxDownloadRequestsBig: Int
        get() = getInt(fieldMaxDownloadRequestsBig)
        set(value) = setInt(fieldMaxDownloadRequestsBig, value)

    var maxCdnParts: Int
        get() = getInt(fieldMaxCdnParts)
        set(value) = setInt(fieldMaxCdnParts, value)

    // 13.4.x stores the request counts as byte/short, reflection rejects an Int.
    private fun getInt(field: com.highcapable.kavaref.resolver.FieldResolver<*>): Int =
        when (field.self.type) {
            Byte::class.javaPrimitiveType -> (field.get() as Byte).toInt()
            Short::class.javaPrimitiveType -> (field.get() as Short).toInt()
            else -> field.get() as Int
        }

    private fun setInt(
        field: com.highcapable.kavaref.resolver.FieldResolver<*>,
        value: Int,
    ) {
        when (field.self.type) {
            Byte::class.javaPrimitiveType -> field.set(value.toByte())
            Short::class.javaPrimitiveType -> field.set(value.toShort())
            else -> field.set(value)
        }
    }
}
