package com.localchat.app

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedTextImportTest {
    @Test
    fun acceptsDocumentExactlyAtLimit() {
        val source = "abc"
        assertEquals(source, BoundedTextImport.read(ByteArrayInputStream(source.toByteArray()), 3))
    }

    @Test
    fun rejectsDocumentOneByteOverLimit() {
        val error = runCatching {
            BoundedTextImport.read(ByteArrayInputStream("abcd".toByteArray()), 3)
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message.orEmpty().contains("import limit"))
    }

    @Test
    fun acceptsEmptyDocumentWithinPositiveLimit() {
        assertEquals("", BoundedTextImport.read(ByteArrayInputStream(byteArrayOf()), 1))
    }

    @Test
    fun rejectsNonPositiveLimit() {
        val error = runCatching {
            BoundedTextImport.read(ByteArrayInputStream(byteArrayOf()), 0)
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
