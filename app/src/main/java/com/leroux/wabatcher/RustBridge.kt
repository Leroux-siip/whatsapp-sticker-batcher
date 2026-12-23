package com.leroux.wabatcher

object RustBridge {
    init { System.loadLibrary("rust_core") }
    external fun processBatch(
        inputPaths: Array<String>,
        outputDir: String,
        topText: String,
        bottomText: String,
        cropSquare: Boolean,
        startIndex: Int
    ): Int
}
