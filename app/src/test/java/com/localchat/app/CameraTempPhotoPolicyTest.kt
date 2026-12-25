package com.localchat.app

import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class CameraTempPhotoPolicyTest {
    private lateinit var root: File
    private lateinit var outside: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("lantern-camera-cache").toFile()
        outside = Files.createTempDirectory("lantern-camera-outside").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
        outside.deleteRecursively()
    }

    @Test
    fun resolvesUuidNamedPhotoDirectlyInsideCacheDirectory() {
        val file = File(root, "quick_photo_${UUID.randomUUID()}.jpg")

        assertEquals(file.canonicalFile, CameraTempPhotoPolicy.resolveManagedFile(root, file))
    }

    @Test
    fun rejectsOtherFilesInCacheDirectory() {
        val file = File(root, "user-photo.jpg")

        assertNull(CameraTempPhotoPolicy.resolveManagedFile(root, file))
    }

    @Test
    fun rejectsNestedFilesAndFilesOutsideCacheDirectory() {
        val name = "quick_photo_${UUID.randomUUID()}.jpg"
        val nested = File(root, "nested/$name")
        val sibling = File(outside, name)

        assertNull(CameraTempPhotoPolicy.resolveManagedFile(root, nested))
        assertNull(CameraTempPhotoPolicy.resolveManagedFile(root, sibling))
    }

    @Test
    fun rejectsTraversalThatResolvesOutsideCacheDirectory() {
        val name = "quick_photo_${UUID.randomUUID()}.jpg"
        val candidate = File(root, "../${outside.name}/$name")

        assertNull(CameraTempPhotoPolicy.resolveManagedFile(root, candidate))
    }
}
