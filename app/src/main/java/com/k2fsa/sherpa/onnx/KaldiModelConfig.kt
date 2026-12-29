// Copiado de sherpa-onnx v2.0.4 (Apache License 2.0), github.com/k2-fsa/sherpa-onnx
package com.k2fsa.sherpa.onnx

/**
 * An exported Vosk ONNX model directory. No separate tokens file is needed.
 * On Android, copy the directory to the filesystem and create the recognizer
 * without an AssetManager.
 */
data class KaldiModelConfig(
    var modelDir: String = "",
)
