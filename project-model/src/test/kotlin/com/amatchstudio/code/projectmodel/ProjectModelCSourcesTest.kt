package com.amatchstudio.code.projectmodel

import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectModelCSourcesTest {

    @Test
    fun `reads c sources next to cpp sources`() {
        val yaml = """
            name: Misto
            package: com.exemplo.misto
            version: "1.0.0"
            languages:
              - c
              - cpp
            targets:
              - id: app
                type: android-app
                minSdk: 26
                sources:
                  c:
                    - src/native/util.c
                  cpp:
                    - src/native/main.cpp
                entryPoint: native-activity
        """.trimIndent()

        val sources = ProjectModelLoader.loadFromStream(yaml.byteInputStream()).targets.single().sources

        assertEquals(listOf("src/native/util.c"), sources.c)
        assertEquals(listOf("src/native/main.cpp"), sources.cpp)
    }

    @Test
    fun `languages added later are found in the usual folders`() {
        val declared = TargetSources(cpp = listOf("src/native/*.cpp", "src/native/**/*.cpp"), kotlin = listOf("app/Main.kt"))
        val jvm = declared.withUsualFolders(EntryPoint.KOTLIN_WRAPPER)

        assertEquals(listOf("src/native/*.c", "src/native/**/*.c"), jvm.c)
        assertEquals(true, "src/native/*.cc" in jvm.cpp && "src/java/**/*.java" in jvm.java)
        assertEquals(listOf("app/Main.kt"), jvm.kotlin)

        val native = TargetSources(cpp = listOf("src/native/main.cpp")).withUsualFolders(EntryPoint.NATIVE_ACTIVITY)
        assertEquals(listOf("src/native/main.cpp"), native.cpp)
        assertEquals(true, native.java.isEmpty() && native.kotlin.isEmpty())
    }
}
