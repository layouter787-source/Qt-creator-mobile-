// Copiado de sherpa-onnx v2.0.4 (Apache License 2.0), github.com/k2-fsa/sherpa-onnx
package com.k2fsa.sherpa.onnx

data class HomophoneReplacerConfig(
    var dictDir: String = "", // unused
    var lexicon: String = "",
    var ruleFsts: String = "",
)
