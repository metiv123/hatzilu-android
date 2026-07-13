package com.matzuka.app.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioFrameBufferTest {
    @Test fun `emits ordered overlapping window`() {
        val buffer = AudioFrameBuffer(capacity = 4, stride = 2)
        assertNull(buffer.append(shortArrayOf(1, 2)))
        assertArrayEquals(shortArrayOf(1, 2, 3, 4), buffer.append(shortArrayOf(3, 4)))
        assertArrayEquals(shortArrayOf(3, 4, 5, 6), buffer.append(shortArrayOf(5, 6)))
    }
}
