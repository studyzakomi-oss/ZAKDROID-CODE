package tech.zakomi.zakdroid.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BuildCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun key(source: File, flags: List<String> = RunScript.C_FLAGS, compiler: String = "clang") =
        BuildCache.key("3.24", compiler, flags, source)

    @Test
    fun `same inputs give the same key and source, flags, compiler or toolchain change it`() {
        val src = tmp.newFile("main.c").apply { writeText("int main(void){return 0;}") }
        val k = key(src)
        assertEquals(k, key(src))
        assertNotEquals(k, key(src, flags = listOf("-O2")))
        assertNotEquals(k, key(src, compiler = "clang++"))
        assertNotEquals(k, BuildCache.key("3.25", "clang", RunScript.C_FLAGS, src))
        src.writeText("int main(void){return 1;}")
        assertNotEquals(k, key(src))
    }

    @Test
    fun `a change in an included local header invalidates the build`() {
        val dir = tmp.newFolder("p")
        val src = File(dir, "main.c").apply { writeText("#include \"util.h\"\n#include <stdio.h>\nint main(void){return f();}") }
        val header = File(dir, "util.h").apply { writeText("#include \"inner.h\"\nint f(void);") }
        val inner = File(dir, "inner.h").apply { writeText("#define A 1") }
        val k = key(src)
        inner.writeText("#define A 2")
        val k2 = key(src)
        assertNotEquals(k, k2)
        header.delete()
        assertNotEquals(k2, key(src))
    }

    @Test
    fun `include cycles terminate`() {
        val dir = tmp.newFolder("c")
        File(dir, "a.h").writeText("#include \"b.h\"")
        File(dir, "b.h").writeText("#include \"a.h\"")
        val src = File(dir, "main.c").apply { writeText("#include \"a.h\"") }
        assertEquals(key(src), key(src))
    }

    @Test
    fun `current only with the binary and the same recorded key`() {
        val src = tmp.newFile("x.c").apply { writeText("int main(void){return 0;}") }
        val stamp = File(tmp.root, "out/x.c.key")
        val binary = File(tmp.root, "out/x")
        val k = key(src)
        assertFalse(BuildCache.isCurrent(stamp, binary, k))
        BuildCache.record(stamp, k)
        assertFalse("no binary yet", BuildCache.isCurrent(stamp, binary, k))
        binary.writeText("ELF")
        assertTrue(BuildCache.isCurrent(stamp, binary, k))
        assertFalse(BuildCache.isCurrent(stamp, binary, k + "0"))
        assertTrue("Python checks have no binary", BuildCache.isCurrent(stamp, null, k))
        BuildCache.invalidate(stamp)
        assertFalse(BuildCache.isCurrent(stamp, binary, k))
    }

    @Test
    fun `binaries built before the unbuffered-stdout object get a new key`() {
        val src = tmp.newFile("prompt.c").apply { writeText("int main(void){return 0;}") }
        val target = RunTarget(RunLanguage.C, "prompt.c", "/home/user/prompt.c", "/home/user")
        val before = key(src)
        val now = key(src, flags = RunScript.C_FLAGS + UnbufferedStdout.cacheTag(target))
        assertNotEquals(before, now)
        assertNotEquals(now, key(src, flags = RunScript.C_FLAGS + UnbufferedStdout.cacheTag(target.copy(unbufferedStdout = false))))
    }
}
