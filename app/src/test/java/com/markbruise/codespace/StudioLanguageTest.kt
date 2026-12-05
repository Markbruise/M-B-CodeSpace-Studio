package com.markbruise.codespace

import org.junit.Assert.assertEquals
import org.junit.Test

class StudioLanguageTest {
    @Test
    fun recognizesTheEightTargetLanguageFamiliesByExtension() {
        assertEquals(StudioFileLanguage.HTML, StudioFileLanguage.fromFileName("index.html"))
        assertEquals(StudioFileLanguage.CSS, StudioFileLanguage.fromFileName("styles.css"))
        assertEquals(StudioFileLanguage.JAVASCRIPT, StudioFileLanguage.fromFileName("app.js"))
        assertEquals(StudioFileLanguage.PYTHON, StudioFileLanguage.fromFileName("main.py"))
        assertEquals(StudioFileLanguage.JAVA, StudioFileLanguage.fromFileName("Main.java"))
        assertEquals(StudioFileLanguage.KOTLIN, StudioFileLanguage.fromFileName("Main.kt"))
        assertEquals(StudioFileLanguage.C, StudioFileLanguage.fromFileName("main.c"))
        assertEquals(StudioFileLanguage.CPP, StudioFileLanguage.fromFileName("main.cpp"))
        assertEquals(StudioFileLanguage.PHP, StudioFileLanguage.fromFileName("index.php"))
    }

    @Test
    fun recognizesCommonHeaderAndCompoundExtensions() {
        assertEquals(StudioFileLanguage.C, StudioFileLanguage.fromFileName("native.h"))
        assertEquals(StudioFileLanguage.CPP, StudioFileLanguage.fromFileName("native.hpp"))
        assertEquals(StudioFileLanguage.PYTHON, StudioFileLanguage.fromFileName("script.pyw"))
        assertEquals(StudioFileLanguage.PLAIN_TEXT, StudioFileLanguage.fromFileName("notes.txt"))
    }
}
