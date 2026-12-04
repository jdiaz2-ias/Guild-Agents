package com.ompremote.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class LocalReleaseTest {
    private val manifest = """{"versionCode":8,"versionName":"1.7","apk":"OMPRemote-8-debug.apk","size":3,"sha256":"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}"""

    @Test
    fun publishedApkIsCopiedByteForByte() {
        val release = LocalRelease.parse(manifest)
        val output = ByteArrayOutputStream()
        val bytes = "abc".toByteArray()
        release.verifyAndCopy(bytes.inputStream(), output)
        assertArrayEquals(bytes, output.toByteArray())
    }

    @Test
    fun tamperedTruncatedAndOversizedApksAreRejected() {
        val release = LocalRelease.parse(manifest)
        for (bad in listOf("abd", "ab", "abcd")) {
            val output = ByteArrayOutputStream()
            assertThrows(IllegalArgumentException::class.java) {
                release.verifyAndCopy(bad.byteInputStream(), output)
            }
        }
    }

    @Test
    fun manifestCannotSelectAnApkOutsideTheVersionedUpdatePath() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalRelease.parse(manifest.replace("OMPRemote-8-debug.apk", "../OMPRemote-8-debug.apk"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalRelease.parse(manifest.replace("OMPRemote-8-debug.apk", "OMPRemote-7-debug.apk"))
        }
        assertEquals(8L, LocalRelease.parse(manifest).code)
    }
}
