package app.pistio.core

import app.pistio.core.social.QuickCode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The server accepts exactly the codes the apps can send (server/messages.js: CODES, and TEXT for typed ones). */
class QuickCodesServerTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "server/messages.js").isFile }

    @Test
    fun serverKnowsEveryCode() {
        val js = File(root, "server/messages.js").readText()
        val list = Regex("""export const CODES = \[([^\]]*)]""").find(js)!!.groupValues[1]
        val server = Regex("""'([a-z_]+)'""").findAll(list).map { it.groupValues[1] }.toList()
        val typed = Regex("export const TEXT = '([a-z_]+)'").find(js)!!.groupValues[1]
        assertEquals(QuickCode.entries.map { it.wire }, server + typed)
    }
}
