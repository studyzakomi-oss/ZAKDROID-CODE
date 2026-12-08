package tech.zakomi.zakdroid.runtime

import tech.zakomi.zakdroid.core.workspace.StoragePaths

/**
 * Builds the POSIX sh scripts for Build and Run.
 *
 * Build runs without a terminal (its output is parsed into Problems) and prints
 * `@@zd <step>` markers; the host times each step by when the marker arrives (the guest's
 * /proc/uptime is not readable on every device). Run only starts the program in a
 * terminal and prints the exit code and execution time.
 *
 * Every process start under PRoot is slow (ptrace), so the scripts use shell builtins:
 * time comes from `read < /proc/uptime` and `$(( ))`. Only where /proc/uptime cannot be
 * read does the footer fall back to `date` (whole seconds).
 */
object RunScript {
    /** Compiler flags. AddressSanitizer is deliberately absent: it is poorly supported on musl. */
    val C_FLAGS = listOf("-g", "-Wall", "-Wextra", "-std=c17")
    val CPP_FLAGS = listOf("-g", "-Wall", "-Wextra", "-std=c++20")

    const val MARKER = "@@zd "

    /** Build outputs of all files, inside the runtime home so they survive restarts. */
    const val GUEST_BUILD_ROOT = StoragePaths.GUEST_HOME + "/.zakdroid/build"

    fun compiler(language: RunLanguage): String? = when (language) {
        RunLanguage.C -> "clang"
        RunLanguage.Cpp -> "clang++"
        RunLanguage.Python -> null
    }

    fun flags(language: RunLanguage): List<String> = when (language) {
        RunLanguage.C -> C_FLAGS
        RunLanguage.Cpp -> CPP_FLAGS
        RunLanguage.Python -> emptyList()
    }

    private fun libs(language: RunLanguage): String = if (language == RunLanguage.C) " -lm" else ""

    /** Guest directory holding the object file, binary and cache key of [target]. */
    fun outputDir(target: RunTarget): String =
        "$GUEST_BUILD_ROOT/" + Integer.toHexString(target.guestFile.hashCode())

    /** Guest path of the program built from [target]; null for Python. */
    fun binary(target: RunTarget): String? = compiler(target.language)?.let {
        outputDir(target) + "/" + target.fileName.substringBeforeLast('.').ifEmpty { "a.out" }
    }

    /** Compiles and links (C/C++) or syntax-checks (Python) [target]. Runs nothing. */
    fun buildScript(target: RunTarget): String {
        val src = quote(target.guestFile)
        val mark = { step: String -> "echo \"$MARKER$step\"" }
        val body = when (target.language) {
            RunLanguage.Python -> """
                |PYTHONPYCACHEPREFIX=/tmp/zakdroid-pycache python3 -m py_compile $src || exit ${'$'}?
                |${mark("compiled")}
                """.trimMargin()
            RunLanguage.C, RunLanguage.Cpp -> {
                val compiler = compiler(target.language)
                val flags = flags(target.language).joinToString(" ")
                val dir = outputDir(target)
                val obj = quote("$dir/main.o")
                val out = quote(binary(target)!!)
                // The app's unbuffered-stdout object, compiled once per version (see UnbufferedStdout).
                val support = if (target.unbufferedStdout) quote(UnbufferedStdout.guestObject) else null
                val supportStep = support?.let {
                    "[ -f $it ] || clang -O2 -c -o $it ${quote(UnbufferedStdout.guestSource)} || exit ${'$'}?\n"
                }.orEmpty()
                """
                |[ -d ${quote(dir)} ] || mkdir -p ${quote(dir)} || exit 1
                |$compiler $flags -c -o $obj $src || exit ${'$'}?
                |${mark("compiled")}
                |$supportStep$compiler -o $out $obj${support?.let { " $it" }.orEmpty()}${libs(target.language)} || exit ${'$'}?
                |${mark("linked")}
                """.trimMargin()
            }
        }
        return mark("start") + "\n" + body + "\n"
    }

    /**
     * Starts the program (built by [buildScript] for C/C++) and prints exit code and time.
     * Just before the program starts, [timingFile] is created (a builtin): the host times the start by it.
     */
    fun runScript(target: RunTarget, timingFile: String): String {
        val name = quote(target.fileName)
        val command = when (target.language) {
            RunLanguage.Python -> "python3 -u ${quote(target.guestFile)}"
            RunLanguage.C, RunLanguage.Cpp -> quote(binary(target)!!)
        }
        return """
            |now() {
            |  if read _u _x 2>/dev/null < /proc/uptime; then _c=${'$'}(( ${'$'}{_u%.*} * 100 + 1${'$'}{_u#*.} - 100 ))
            |  else _c=${'$'}(( ${'$'}(date +%s) * 100 )); fi
            |}
            |footer() {
            |  if [ "${'$'}1" -eq 0 ]; then color=32; else color=31; fi
            |  printf '\n\033[1;%sm■ %s exited with code %d · %s s\033[0m\n' "${'$'}color" $name "${'$'}1" "${'$'}2"
            |}
            |now
            |t0=${'$'}_c
            |: > ${quote(timingFile)} 2>/dev/null
            |$command
            |status=${'$'}?
            |now
            |d=${'$'}(( _c - t0 ))
            |footer "${'$'}status" "${'$'}(( d / 100 )).${'$'}(( d / 10 % 10 ))${'$'}(( d % 10 ))"
            |exit "${'$'}status"
            |""".trimMargin()
    }

    /** Single-quotes [value] for POSIX sh. */
    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
