package com.aoya.telegami.core

import android.content.res.AssetManager

object ModuleAssets {
    // One manager per process: creating one per call leaked a native
    // AssetManager on every translation/mapping reload.
    private var manager: AssetManager? = null

    fun open(
        modulePath: String,
        path: String,
    ) = run {
        val assetManager =
            manager ?: run {
                val constructor = AssetManager::class.java.getDeclaredConstructor().apply { isAccessible = true }
                val created = constructor.newInstance()
                AssetManager::class.java.getMethod("addAssetPath", String::class.java).invoke(created, modulePath)
                manager = created
                created
            }
        assetManager.open(path)
    }
}
