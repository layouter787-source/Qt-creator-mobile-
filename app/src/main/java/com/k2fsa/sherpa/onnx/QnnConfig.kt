// Copiado de sherpa-onnx v2.0.4 (Apache License 2.0), github.com/k2-fsa/sherpa-onnx
package com.k2fsa.sherpa.onnx

data class QnnConfig(
    var backendLib: String = "",
    var contextBinary: String = "",
    var systemLib: String = "",
    var htpPerfMode: Boolean = false,
)
