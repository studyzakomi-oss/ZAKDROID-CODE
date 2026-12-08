package tech.zakomi.zakdroid.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticParserTest {

    @Test
    fun `clang errors and warnings with file, line and column`() {
        val output = """
            /home/user/p/main.c:4:5: warning: unused variable 'x' [-Wunused-variable]
                int x;
                ^
            /home/user/p/main.c:7:12: error: use of undeclared identifier 'y'
               return y;
                      ^
            /home/user/p/util.h:2:1: note: previous definition is here
            1 warning and 1 error generated.
        """.trimIndent()
        assertEquals(
            listOf(
                Problem("/home/user/p/main.c", 4, 5, ProblemSeverity.Warning, "unused variable 'x' [-Wunused-variable]"),
                Problem("/home/user/p/main.c", 7, 12, ProblemSeverity.Error, "use of undeclared identifier 'y'"),
            ),
            DiagnosticParser.parse(output),
        )
    }

    @Test
    fun `fatal errors and gcc messages without a column`() {
        val problems = DiagnosticParser.parse(
            "/home/user/p/main.c:1:10: fatal error: 'nope.h' file not found\nmain.c:3: error: expected ';'",
        )
        assertEquals(Problem("/home/user/p/main.c", 1, 10, ProblemSeverity.Error, "'nope.h' file not found"), problems[0])
        assertEquals(Problem("main.c", 3, 0, ProblemSeverity.Error, "expected ';'"), problems[1])
    }

    @Test
    fun `linker errors become problems without a line`() {
        val output = """
            /usr/bin/ld: /home/user/.zakdroid/build/1a/main.o: in function `main':
            /home/user/p/main.c:(.text+0x14): undefined reference to `foo'
            clang: error: linker command failed with exit code 1 (use -v to see invocation)
        """.trimIndent()
        assertEquals(
            listOf(Problem("/home/user/p/main.c", 0, 0, ProblemSeverity.Error, "undefined reference to `foo'")),
            DiagnosticParser.parse(output),
        )
        val lld = DiagnosticParser.parse("ld.lld: error: undefined symbol: foo\nclang: error: linker command failed with exit code 1")
        assertEquals(listOf(Problem(null, 0, 0, ProblemSeverity.Error, "undefined symbol: foo")), lld)
    }

    @Test
    fun `a failed link with no other message is still reported`() {
        val problems = DiagnosticParser.parse("clang: error: linker command failed with exit code 1")
        assertEquals(1, problems.size)
        assertTrue(problems[0].message.startsWith("linker command failed"))
    }

    @Test
    fun `Python syntax error from py_compile with caret column`() {
        val output = """
              File "/home/user/p/main.py", line 3
                print("hi"
                     ^
            SyntaxError: '(' was never closed
        """.trimIndent()
        assertEquals(
            listOf(Problem("/home/user/p/main.py", 3, 6, ProblemSeverity.Error, "SyntaxError: '(' was never closed")),
            DiagnosticParser.parse(output),
        )
    }

    @Test
    fun `older Python format with the location at the end`() {
        val problems = DiagnosticParser.parse("Sorry: IndentationError: unexpected indent (main.py, line 2)")
        assertEquals(listOf(Problem("main.py", 2, 0, ProblemSeverity.Error, "IndentationError: unexpected indent")), problems)
    }

    @Test
    fun `clean output has no problems`() {
        assertTrue(DiagnosticParser.parse("").isEmpty())
        assertTrue(DiagnosticParser.parse("Hello\nworld").isEmpty())
    }
}
