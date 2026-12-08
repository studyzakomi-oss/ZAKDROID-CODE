package tech.zakomi.zakdroid.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunScriptTest {

    private fun target(language: RunLanguage, name: String) =
        RunTarget(language, name, "/home/user/projects/demo/$name", "/home/user/projects/demo")

    @Test
    fun `C build compiles and links with clang, debug and warning flags and no sanitizer`() {
        val script = RunScript.buildScript(target(RunLanguage.C, "main.c"))
        assertTrue(script.contains("clang -g -Wall -Wextra -std=c17 -c -o "))
        assertTrue(script.contains(" '/home/user/projects/demo/main.c' || exit"))
        assertTrue(script.contains("/main' '"))
        assertTrue(script.contains("main.o' '${UnbufferedStdout.guestObject}' -lm || exit"))
        assertFalse(script.contains("sanitize"))
    }

    @Test
    fun `C++ build uses clang++ with C++20`() {
        val script = RunScript.buildScript(target(RunLanguage.Cpp, "main.cpp"))
        assertTrue(script.contains("clang++ -g -Wall -Wextra -std=c++20 -c -o "))
        assertFalse(script.contains("-lm"))
    }

    @Test
    fun `build prints a marker per step and never starts the program`() {
        val script = RunScript.buildScript(target(RunLanguage.C, "main.c"))
        listOf("start", "compiled", "linked").forEach { assertTrue(script.contains("echo \"${RunScript.MARKER}$it\"")) }
        assertFalse(script.contains("exited with code"))
        // Timed on the host by when each marker arrives: no clock reads, no helper processes.
        listOf("/proc/uptime", "date ", "cut ", "awk ").forEach { assertFalse("build uses $it", script.contains(it)) }
    }

    @Test
    fun `Python build is a py_compile syntax check that keeps the project free of pycache`() {
        val script = RunScript.buildScript(target(RunLanguage.Python, "main.py"))
        assertTrue(script.contains("PYTHONPYCACHEPREFIX=/tmp/zakdroid-pycache python3 -m py_compile '/home/user/projects/demo/main.py'"))
        assertFalse(script.contains("clang"))
    }

    @Test
    fun `Python runs unbuffered and C runs the built binary`() {
        assertTrue(RunScript.runScript(target(RunLanguage.Python, "main.py"), "/t").contains("python3 -u '/home/user/projects/demo/main.py'"))
        val c = target(RunLanguage.C, "main.c")
        assertTrue(RunScript.runScript(c, "/t").contains("\n" + RunScript.quote(RunScript.binary(c)!!) + "\n"))
        assertFalse(RunScript.runScript(c, "/t").contains("clang"))
    }

    @Test
    fun `run script prints exit code and time and starts no helper processes`() {
        RunLanguage.entries.forEach { language ->
            val script = RunScript.runScript(target(language, "x.${language.name.lowercase()}"), "/home/user/.zakdroid/timing/run-1")
            assertTrue(script.contains("exited with code %d · %s s"))
            assertTrue(script.contains("footer \"\$status\""))
            assertTrue(script.contains(": > '/home/user/.zakdroid/timing/run-1'"))
            listOf("cut ", "awk ", "\$(now", "\$(since").forEach { assertFalse("$language uses $it", script.contains(it)) }
            // The clock is the /proc/uptime builtin read; `date` only where that file cannot be read.
            assertTrue(script.contains("if read _u _x 2>/dev/null < /proc/uptime; then"))
            assertTrue(script.indexOf("date +%s") > script.indexOf("else"))
        }
    }

    @Test
    fun `binaries live in the persistent build folder, one folder per source file`() {
        val a = RunScript.binary(target(RunLanguage.C, "main.c"))!!
        val b = RunScript.binary(RunTarget(RunLanguage.C, "main.c", "/home/user/projects/other/main.c", "/home/user/projects/other"))!!
        assertTrue(a.startsWith("/home/user/.zakdroid/build/"))
        assertTrue(a.endsWith("/main"))
        assertFalse(a == b)
        assertEquals(null, RunScript.binary(target(RunLanguage.Python, "main.py")))
    }

    @Test
    fun `quote escapes single quotes for sh`() {
        assertEquals("'it'\\''s here'", RunScript.quote("it's here"))
        assertEquals("'a b'", RunScript.quote("a b"))
    }

    @Test
    fun `C and C++ link the app's unbuffered-stdout object, compiled once`() {
        for ((language, name, compiler) in listOf(Triple(RunLanguage.C, "main.c", "clang"), Triple(RunLanguage.Cpp, "main.cpp", "clang++"))) {
            val target = target(language, name)
            val script = RunScript.buildScript(target)
            val obj = RunScript.quote(UnbufferedStdout.guestObject)
            assertTrue(script.contains("[ -f $obj ] || clang -O2 -c -o $obj ${RunScript.quote(UnbufferedStdout.guestSource)} || exit"))
            assertTrue(script.contains("$compiler -o ${RunScript.quote(RunScript.binary(target)!!)} ${RunScript.quote(RunScript.outputDir(target) + "/main.o")} $obj"))
            // The user's file is compiled as it is: no -include or -D of ours.
            assertFalse(script.contains("-include"))
        }
    }

    @Test
    fun `the setting off builds without the object, Python never gets it`() {
        val off = target(RunLanguage.C, "main.c").copy(unbufferedStdout = false)
        assertFalse(RunScript.buildScript(off).contains("zd_unbuffered"))
        assertFalse(RunScript.buildScript(target(RunLanguage.Python, "main.py")).contains("zd_unbuffered"))
    }

    @Test
    fun `the unbuffered object makes stdout unbuffered before main`() {
        assertTrue(UnbufferedStdout.SOURCE.contains("__attribute__((constructor(101))) static void zd_init(void)"))
        assertTrue(UnbufferedStdout.SOURCE.contains("setvbuf(stdout, NULL, _IONBF, 0);"))
        assertTrue(UnbufferedStdout.guestSource.endsWith("zd_unbuffered-${UnbufferedStdout.VERSION}.c"))
        assertEquals(12, UnbufferedStdout.VERSION.length)
    }

    @Test
    fun `the cache tag differs with the setting, so old binaries are rebuilt once`() {
        val on = target(RunLanguage.C, "main.c")
        val off = on.copy(unbufferedStdout = false)
        assertTrue(UnbufferedStdout.cacheTag(on).contains(UnbufferedStdout.VERSION))
        assertFalse(UnbufferedStdout.cacheTag(on) == UnbufferedStdout.cacheTag(off))
    }
}
