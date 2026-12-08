package tech.zakomi.zakdroid.runtime

enum class RunLanguage { C, Cpp, Python }

/** A single file to build (if needed) and run inside the Linux runtime. Paths are guest paths. */
data class RunTarget(
    val language: RunLanguage,
    val fileName: String,
    val guestFile: String,
    val guestWorkDir: String,
    /**
     * C/C++: link [UnbufferedStdout] into the program so stdout is unbuffered. musl (Alpine) does
     * not flush a line-buffered stdout before reading stdin, so `printf("Enter: ")` followed by
     * `scanf` would show nothing until the program ends. Setting "Show output immediately".
     */
    val unbufferedStdout: Boolean = true,
)
