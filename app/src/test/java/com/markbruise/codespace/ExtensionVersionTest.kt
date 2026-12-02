package com.markbruise.codespace

import org.junit.Assert.assertEquals
import org.junit.Test

class ExtensionVersionTest {
    @Test
    fun comparesNumericPartsRatherThanText() {
        assertEquals(1, compareExtensionVersions("0.1.10", "0.1.9"))
        assertEquals(-1, compareExtensionVersions("1.2.3", "1.10.0"))
        assertEquals(0, compareExtensionVersions("2.4.0", "2.4.0"))
    }
}
