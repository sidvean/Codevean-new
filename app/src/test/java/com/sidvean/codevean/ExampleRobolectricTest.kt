package com.sidvean.codevean

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val candidates = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml")
        )
        val stringsFile = candidates.firstOrNull { it.exists() }
        assertTrue("strings.xml should exist", stringsFile != null)
        val xml = stringsFile!!.readText()
        val appName = Regex("""<string\s+name="app_name">([^<]+)</string>""")
            .find(xml)
            ?.groupValues
            ?.get(1)
        assertEquals("Codevean", appName)
    }
}
