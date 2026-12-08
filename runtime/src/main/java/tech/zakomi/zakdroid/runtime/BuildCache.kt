package tech.zakomi.zakdroid.runtime

import java.io.File
import java.security.MessageDigest

/**
 * Decides whether a build can be skipped. The key is a SHA-256 of the compiler, its flags,
 * the toolchain version, the source file and every local header it includes (`#include "…"`,
 * followed recursively). A build is current when the binary exists and the key stored next
 * to it after the last successful build is the same.
 */
object BuildCache {
    private val LOCAL_INCLUDE = Regex("""^\s*#\s*include\s*"([^"]+)"""", RegexOption.MULTILINE)
    private const val MAX_FILES = 64

    fun key(toolchain: String, compiler: String, flags: List<String>, source: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(text: String) {
            digest.update(text.toByteArray())
            digest.update(0)
        }
        add(toolchain)
        add(compiler)
        flags.forEach(::add)
        val seen = LinkedHashSet<String>()
        val queue = ArrayDeque(listOf(source))
        while (queue.isNotEmpty() && seen.size < MAX_FILES) {
            val file = queue.removeFirst()
            val path = runCatching { file.canonicalPath }.getOrDefault(file.path)
            if (!seen.add(path)) continue
            add(file.name)
            if (!file.isFile) {
                add("<missing>")
                continue
            }
            val bytes = file.readBytes()
            digest.update(bytes)
            digest.update(0)
            if (compiler == "python3") continue
            LOCAL_INCLUDE.findAll(String(bytes)).forEach { queue.addLast(File(file.parentFile, it.groupValues[1])) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** True if [binary] (null: no binary, e.g. a Python check) was built from the same inputs. */
    fun isCurrent(stamp: File, binary: File?, key: String): Boolean =
        (binary == null || binary.isFile) && stamp.isFile && runCatching { stamp.readText() }.getOrNull() == key

    fun record(stamp: File, key: String) {
        stamp.parentFile?.mkdirs()
        stamp.writeText(key)
    }

    fun invalidate(stamp: File) {
        stamp.delete()
    }
}
