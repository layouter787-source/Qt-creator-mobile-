package com.amatchstudio.code.ide

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Os símbolos das linguagens, desenhados para o AMATCH Studio Code numa grelha de 24. Não são os logótipos
 * oficiais: cada um conta uma ideia da linguagem com formas simples, que se leem a 18 dp.
 */
internal object LanguageIcons {
    private class Layer(val path: String, val color: Color, val stroke: Float)

    private fun fill(color: Long, path: String) = Layer(path, Color(color), 0f)
    private fun line(color: Long, width: Float, path: String) = Layer(path, Color(color), width)

    private fun icon(name: String, vararg layers: Layer): Lazy<ImageVector> = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            layers.forEach { layer ->
                val brush = SolidColor(layer.color)
                if (layer.stroke == 0f) addPath(addPathNodes(layer.path), fill = brush)
                else addPath(
                    addPathNodes(layer.path), stroke = brush, strokeLineWidth = layer.stroke,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
    }

    /** Fita dobrada: uma haste e duas abas que se cruzam. */
    val kotlin by icon("kotlin",
        fill(0xFF8F6BFF, "M4,3.5C4,2.7 4.7,2 5.5,2H8.5V22H5.5C4.7,22 4,21.3 4,20.5Z"),
        fill(0xFFFF7A59, "M15.2,2H20.6C21.4,2 21.8,2.9 21.3,3.5L13,13L8.5,12.2V10Z"),
        fill(0xFFD85BD6, "M8.5,10L13,9.6L21.3,20.5C21.8,21.1 21.4,22 20.6,22H16.2C15.7,22 15.3,21.8 15,21.4L8.5,12.8Z"),
    )

    /** Chávena com vapor. */
    val java by icon("java",
        line(0xFFFF8A4C, 1.8f, "M8.5,2.5C7,4 10,5.5 8.5,7.5"),
        line(0xFFFFB45C, 1.8f, "M12.8,2.5C11.3,4 14.3,5.5 12.8,7.5"),
        line(0xFF5BA0E0, 2f, "M17,11.5H18.2C22,11.5 22,17 17.6,16.8"),
        fill(0xFF5BA0E0, "M4,10H17.5V15C17.5,17.8 15.3,19.5 12.8,19.5H8.7C6.2,19.5 4,17.8 4,15Z"),
        line(0xFF3F78B8, 1.8f, "M3.5,22H18"),
    )

    /** Bloco hexagonal de três faces com o operador de incremento. */
    val cpp by icon("cpp",
        fill(0xFF6CB6F5, "M12,1.5L21,6.7L12,12L3,6.7Z"),
        fill(0xFF3C82CC, "M3,6.7L12,12V22.5L3,17.3Z"),
        fill(0xFF2A62A6, "M21,6.7L12,12V22.5L21,17.3Z"),
        line(0xFFFFFFFF, 1.9f, "M5.4,12H10.6M8,9.4V14.6M13.4,12H18.6M16,9.4V14.6"),
    )

    /** O mesmo bloco só em contorno: a interface sem a implementação. */
    val cppHeader by icon("cppHeader",
        line(0xFF6CB6F5, 1.7f, "M12,2.3L20.4,7.1V16.9L12,21.7L3.6,16.9V7.1Z"),
        line(0xFF6CB6F5, 1.8f, "M6.4,12H10.4M8.4,10V14M13.6,12H17.6M15.6,10V14"),
    )

    /** Anel aberto à volta do núcleo: perto da máquina. */
    val c by icon("c",
        line(0xFF5B93D6, 3.6f, "M18.6,6.2A8.6,8.6 0,1 0,18.6 17.8"),
        fill(0xFF9CC5F2, "M10,9.2H14.6C15.1,9.2 15.4,9.5 15.4,10V14C15.4,14.5 15.1,14.8 14.6,14.8H10C9.5,14.8 9.2,14.5 9.2,14V10C9.2,9.5 9.5,9.2 10,9.2Z"),
    )
    val cHeader by icon("cHeader",
        line(0xFF7FAFE6, 1.7f, "M18.6,6.2A8.6,8.6 0,1 0,18.6 17.8"),
        line(0xFF7FAFE6, 1.7f, "M9.6,9.6H14.8V14.4H9.6Z"),
    )

    val xml by icon("xml",
        line(0xFF58B8FF, 2.2f, "M7.5,6.5L2.5,12L7.5,17.5"),
        line(0xFF58B8FF, 2.2f, "M16.5,6.5L21.5,12L16.5,17.5"),
        line(0xFFFF9E6B, 2.2f, "M13.6,4.5L10.4,19.5"),
    )

    /** Janela do navegador com uma etiqueta. */
    val html by icon("html",
        fill(0xFFE8622F, "M4.5,3H19.5C20.9,3 22,4.1 22,5.5V8.2H2V5.5C2,4.1 3.1,3 4.5,3Z"),
        fill(0xFF5A2C22, "M2,8.2H22V18.5C22,19.9 20.9,21 19.5,21H4.5C3.1,21 2,19.9 2,18.5Z"),
        line(0xFFFFB08A, 1.8f, "M9.5,11.5L6.5,14.6L9.5,17.7M14.5,11.5L17.5,14.6L14.5,17.7"),
    )

    /** Gota de tinta. */
    val css by icon("css",
        fill(0xFF4C8DFF, "M12,1.8C12,1.8 4.5,9.8 4.5,14.8A7.5,7.5 0,0 0,12 22.3Z"),
        fill(0xFF8FC0FF, "M12,1.8C12,1.8 19.5,9.8 19.5,14.8A7.5,7.5 0,0 1,12 22.3Z"),
    )

    /** Raio: corre logo, sem compilar. */
    val javascript by icon("javascript",
        fill(0xFFFFD23F, "M5.5,2H18.5C20.4,2 22,3.6 22,5.5V18.5C22,20.4 20.4,22 18.5,22H5.5C3.6,22 2,20.4 2,18.5V5.5C2,3.6 3.6,2 5.5,2Z"),
        fill(0xFF3A2E00, "M13.6,4.8L6.8,13.4H11.2L10.2,19.2L17.2,10.4H12.7Z"),
    )

    /** O mesmo raio com a verificação de tipos. */
    val typescript by icon("typescript",
        fill(0xFF3B82E0, "M5.5,2H18.5C20.4,2 22,3.6 22,5.5V18.5C22,20.4 20.4,22 18.5,22H5.5C3.6,22 2,20.4 2,18.5V5.5C2,3.6 3.6,2 5.5,2Z"),
        fill(0xFFFFFFFF, "M10.8,4.5L5,12.2H8.7L7.9,17.2L13.8,9.6H10Z"),
        line(0xFFBFE0FF, 2f, "M12.4,16.4L14.6,18.6L19,13.6"),
    )

    /** Serpente em S. */
    val python by icon("python",
        line(0xFF4E9BE0, 4f, "M17.2,5.2H9A3.4,3.4 0,0 0,9 12H12"),
        line(0xFFFFD24D, 4f, "M12,12H15A3.4,3.4 0,0 1,15 18.8H6"),
        fill(0xFF0C1220, "M17.2,4.2A1,1 0,1 1,17.2 6.2A1,1 0,1 1,17.2 4.2Z"),
    )

    /** Roda dentada. */
    val rust by icon("rust",
        line(0xFFE08A5B, 3f, "M12,5.6A6.4,6.4 0,1 1,12 18.4A6.4,6.4 0,1 1,12 5.6Z"),
        line(0xFFE08A5B, 2.6f, "M12,2.2V4M12,20V21.8M2.2,12H4M20,12H21.8M5.1,5.1L6.3,6.3M17.7,17.7L18.9,18.9M18.9,5.1L17.7,6.3M6.3,17.7L5.1,18.9"),
        fill(0xFFFFC29E, "M12,10A2,2 0,1 1,12 14A2,2 0,1 1,12 10Z"),
    )

    /** Seta com rasto de velocidade. */
    val go by icon("go",
        line(0xFF7DE3F4, 2f, "M2,8H7M3.5,12H8M2,16H7"),
        fill(0xFF2EB9D6, "M11,4.6C11,3.7 12,3.2 12.7,3.8L21.4,11.1C22,11.6 22,12.4 21.4,12.9L12.7,20.2C12,20.8 11,20.3 11,19.4Z"),
    )

    /** Cilindro de dados. */
    val sql by icon("sql",
        fill(0xFF4B7FD0, "M3.5,5.5V18.5C3.5,20.6 7.3,22 12,22C16.7,22 20.5,20.6 20.5,18.5V5.5Z"),
        fill(0xFF9CC2FF, "M12,2C16.7,2 20.5,3.5 20.5,5.5C20.5,7.5 16.7,9 12,9C7.3,9 3.5,7.5 3.5,5.5C3.5,3.5 7.3,2 12,2Z"),
        line(0xFFC9DEFF, 1.5f, "M4.2,12.2C5.4,13.6 8.4,14.4 12,14.4C15.6,14.4 18.6,13.6 19.8,12.2M4.2,16.6C5.4,18 8.4,18.8 12,18.8C15.6,18.8 18.6,18 19.8,16.6"),
    )

    /** Blocos empilhados: a montagem do projeto. */
    val gradle by icon("gradle",
        fill(0xFF8FE07A, "M8.8,3H15.2C15.9,3 16.4,3.5 16.4,4.2V9.4C16.4,10.1 15.9,10.6 15.2,10.6H8.8C8.1,10.6 7.6,10.1 7.6,9.4V4.2C7.6,3.5 8.1,3 8.8,3Z"),
        fill(0xFF4FAE52, "M3.4,12.4H9.8C10.5,12.4 11,12.9 11,13.6V19.8C11,20.5 10.5,21 9.8,21H3.4C2.7,21 2.2,20.5 2.2,19.8V13.6C2.2,12.9 2.7,12.4 3.4,12.4Z"),
        fill(0xFF2F8A4A, "M14.2,12.4H20.6C21.3,12.4 21.8,12.9 21.8,13.6V19.8C21.8,20.5 21.3,21 20.6,21H14.2C13.5,21 13,20.5 13,19.8V13.6C13,12.9 13.5,12.4 14.2,12.4Z"),
    )

    /** Três alvos ligados. */
    val cmake by icon("cmake",
        line(0xFF7384A3, 1.8f, "M12,5.5L5,18.5H19Z"),
        fill(0xFF58B8FF, "M12,2A3.4,3.4 0,1 1,12 8.8A3.4,3.4 0,1 1,12 2Z"),
        fill(0xFFFF6F85, "M5,15A3.4,3.4 0,1 1,5 21.8A3.4,3.4 0,1 1,5 15Z"),
        fill(0xFF3FD6A2, "M19,15A3.4,3.4 0,1 1,19 21.8A3.4,3.4 0,1 1,19 15Z"),
    )

    /** Martelo. */
    val make by icon("make",
        line(0xFFB98556, 3f, "M12.6,9.6L4,20"),
        fill(0xFFFFD27A, "M8.4,4.6L13.2,2.4C16,2.4 18.6,4.4 21.6,8.4L18.4,11.6L16.4,10L14.2,12L9.6,8.2L11,6.6Z"),
    )

    /** Contentores num casco. */
    val docker by icon("docker",
        fill(0xFF7CC4FF, "M4,8.8H8V12.4H4ZM9,8.8H13V12.4H9ZM14,8.8H18V12.4H14ZM9,4.2H13V7.8H9Z"),
        fill(0xFF2F87D8, "M1.8,13.8H22.2C21.6,18 18.6,20.6 13.4,20.6H9.6C5,20.6 2.2,18 1.8,13.8Z"),
    )

    /** Lista com níveis. */
    val yaml by icon("yaml",
        fill(0xFFFF6F85, "M3,3.6H7V7.6H3ZM7,10H11V14H7ZM7,16.4H11V20.4H7Z"),
        line(0xFFFFB3BE, 2.2f, "M10.5,5.6H20.5M14.5,12H20.5M14.5,18.4H20.5"),
    )

    /** Tabela de valores. */
    val toml by icon("toml",
        line(0xFFD08A4E, 2.2f, "M7,3H3.5V21H7M17,3H20.5V21H17"),
        line(0xFFFFC79A, 2.2f, "M8.5,8H15.5M8.5,12H13M8.5,16H15.5"),
    )

    /** Reguladores. */
    val config by icon("config",
        line(0xFF7F8FAE, 2f, "M3,6H21M3,12H21M3,18H21"),
        fill(0xFFDCE4F2, "M8,3.4A2.6,2.6 0,1 1,8 8.6A2.6,2.6 0,1 1,8 3.4ZM16,9.4A2.6,2.6 0,1 1,16 14.6A2.6,2.6 0,1 1,16 9.4ZM10,15.4A2.6,2.6 0,1 1,10 20.6A2.6,2.6 0,1 1,10 15.4Z"),
    )

    /** Escudo. */
    val shield by icon("shield",
        fill(0xFF56B6C2, "M12,1.8L20.5,5V11.4C20.5,16.6 17,20.6 12,22.4Z"),
        fill(0xFF2F8391, "M12,1.8L3.5,5V11.4C3.5,16.6 7,20.6 12,22.4Z"),
        line(0xFFFFFFFF, 2f, "M8.2,12L11,14.8L16,9.4"),
    )

    /** Dois processos que falam. */
    val aidl by icon("aidl",
        fill(0xFF3DDC84, "M3.4,3H8.6C9.4,3 10,3.6 10,4.4V9.6C10,10.4 9.4,11 8.6,11H3.4C2.6,11 2,10.4 2,9.6V4.4C2,3.6 2.6,3 3.4,3Z"),
        fill(0xFF1F9E5C, "M15.4,13H20.6C21.4,13 22,13.6 22,14.4V19.6C22,20.4 21.4,21 20.6,21H15.4C14.6,21 14,20.4 14,19.6V14.4C14,13.6 14.6,13 15.4,13Z"),
        line(0xFFA9F0C8, 1.9f, "M13,6.5H16C17.5,6.5 18.3,7.4 18.3,9.5M16.4,8L18.3,10L20.2,8M11,17.5H8C6.5,17.5 5.7,16.6 5.7,14.5M3.8,16L5.7,14L7.6,16"),
    )

    /** Texto com título. */
    val markdown by icon("markdown",
        fill(0xFF22406B, "M5,2H19C20.1,2 21,2.9 21,4V20C21,21.1 20.1,22 19,22H5C3.9,22 3,21.1 3,20V4C3,2.9 3.9,2 5,2Z"),
        line(0xFF8FC0FF, 3f, "M7.2,7H13.5"),
        line(0xFF6C9BD1, 1.8f, "M7,12H17M7,15.2H17M7,18.4H13"),
    )
}
