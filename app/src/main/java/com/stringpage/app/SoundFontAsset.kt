@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)

package com.stringpage.app

import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.synth.IAlphaSynth
import java.io.DataInputStream
import java.io.InputStream

internal object SoundFontAsset {
    // AssetManager's AssetInputStream reports the full remaining length for a packaged asset.
    fun read(asset: InputStream): ByteArray = DataInputStream(asset).use { input ->
        val size = input.available()
        require(size > 0) { "内置音色库为空。" }
        val bytes = ByteArray(size)
        input.readFully(bytes)
        check(input.read() == -1) { "内置音色库长度不符。" }
        bytes
    }

    @JvmStatic
    fun load(asset: InputStream, player: IAlphaSynth) {
        player.loadSoundFont(Uint8Array(read(asset).asUByteArray()), false)
    }
}
