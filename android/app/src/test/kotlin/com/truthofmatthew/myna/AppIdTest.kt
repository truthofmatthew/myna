package com.truthofmatthew.myna

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The installed id is final: another id is another app to Android, so everyone would lose their data and permissions. */
class AppIdTest {
    private val id = "agha.yehoei.myna"
    private val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "android/app/build.gradle.kts").exists() }

    private fun idsIn(path: String, pattern: String) =
        Regex(pattern).findAll(File(repo, path).readText()).map { it.groupValues[1] }.toList()

    @Test
    fun theInstalledIdNeverChanges() {
        val gradle = "android/app/build.gradle.kts"
        assertEquals(listOf(id), idsIn(gradle, """applicationId\s*=\s*"([^"]+)""""))
        assertEquals("no suffix may change it", emptyList<String>(), idsIn(gradle, """(applicationIdSuffix)"""))
    }

    @Test
    fun everythingThatNamesTheInstalledAppUsesIt() {
        val kotlin = "android/app/src/main/kotlin/com/truthofmatthew/myna"
        mapOf(
            "$kotlin/CallAudioHelper.kt" to """Android/data/([\w.]+)/""",
            "$kotlin/Calls.kt" to """appops set ([\w.]+) """,
            "mac/Sources/CallAudio.swift" to """pm path ([\w.]+) """,
            "README.md" to """appops set ([\w.]+) """,
            "docs/PROTOCOL.md" to """Android/data/([\w.]+)/""",
        ).forEach { (path, pattern) -> assertEquals(path, listOf(id), idsIn(path, pattern)) }
    }
}
