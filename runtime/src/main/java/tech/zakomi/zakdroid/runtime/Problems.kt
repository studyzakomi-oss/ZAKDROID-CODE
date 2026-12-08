package tech.zakomi.zakdroid.runtime

enum class ProblemSeverity { Error, Warning }

/**
 * One compiler or syntax-check message. [guestFile] is the path inside the Linux runtime,
 * or null for messages without a location (e.g. the linker). [line] and [column] are 1-based; 0 = unknown.
 */
data class Problem(
    val guestFile: String?,
    val line: Int,
    val column: Int,
    val severity: ProblemSeverity,
    val message: String,
)

/** Turns clang/gcc/ld and Python (py_compile) output into [Problem]s. Notes and summaries are dropped. */
object DiagnosticParser {
    // main.c:4:5: error: use of undeclared identifier 'x'   (column is optional for gcc/ld)
    private val COMPILER = Regex("""^(.+?):(\d+):(?:(\d+):)?\s*(fatal error|error|warning):\s*(.+)$""")

    // main.c:(.text+0x14): undefined reference to `foo'
    private val UNDEFINED = Regex("""^(?:.*?:\s*)?([^\s:]+?):\(\.[^)]*\):\s*(undefined reference to .+)$""")

    // ld.lld: error: undefined symbol: foo  /  clang: error: linker command failed ...
    private val TOOL = Regex("""^(?:\S*/)?(?:ld(?:\.\w+)?|collect2|clang(?:\+\+)?|gcc|g\+\+|cc1\w*):\s*(?:fatal )?error:\s*(.+)$""")

    private val PY_LOCATION = Regex("""^\s*File "(.+)", line (\d+)""")
    private val PY_ERROR = Regex("""^(?:Sorry: )?([A-Za-z_]*(?:Error|Warning)):\s*(.*)$""")
    private val PY_OLD_LOCATION = Regex("""\((.+), line (\d+)\)\s*$""")

    fun parse(output: String): List<Problem> {
        val problems = ArrayList<Problem>()
        var linkerFailed: Problem? = null
        var pyFile: String? = null
        var pyLine = 0
        var pyColumn = 0
        var pyCode: String? = null
        for (raw in output.lineSequence()) {
            val line = raw.trimEnd()
            COMPILER.matchEntire(line)?.let { m ->
                val severity = if (m.groupValues[4] == "warning") ProblemSeverity.Warning else ProblemSeverity.Error
                problems += Problem(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull() ?: 0, severity, m.groupValues[5])
                return@let
            } ?: UNDEFINED.matchEntire(line)?.let { m ->
                problems += Problem(m.groupValues[1].takeIf { '/' in it || '.' in it }, 0, 0, ProblemSeverity.Error, m.groupValues[2])
            } ?: TOOL.matchEntire(line)?.let { m ->
                val problem = Problem(null, 0, 0, ProblemSeverity.Error, m.groupValues[1])
                if (m.groupValues[1].startsWith("linker command failed")) linkerFailed = problem else problems += problem
            } ?: PY_LOCATION.find(line)?.let { m ->
                pyFile = m.groupValues[1]
                pyLine = m.groupValues[2].toInt()
                pyColumn = 0
                pyCode = null
            } ?: PY_ERROR.matchEntire(line.trim())?.let { m ->
                var file = pyFile
                var at = pyLine
                var message = m.groupValues[2]
                // Older Pythons: "Sorry: IndentationError: unexpected indent (main.py, line 3)"
                if (file == null) PY_OLD_LOCATION.find(message)?.let { loc ->
                    file = loc.groupValues[1]
                    at = loc.groupValues[2].toInt()
                    message = message.substring(0, loc.range.first).trimEnd()
                }
                if (file != null) {
                    val severity = if (m.groupValues[1].endsWith("Warning")) ProblemSeverity.Warning else ProblemSeverity.Error
                    problems += Problem(file, at, pyColumn, severity, "${m.groupValues[1]}: $message")
                }
                pyFile = null
            } ?: run {
                // Python: the code line, then a caret line pointing at the column.
                if (pyFile != null) {
                    val code = pyCode
                    if (code == null) {
                        pyCode = line
                    } else if (line.trim().startsWith("^")) {
                        val codeIndent = code.length - code.trimStart().length
                        pyColumn = (line.indexOf('^') - codeIndent + 1).coerceAtLeast(1)
                    }
                }
            }
        }
        if (problems.none { it.severity == ProblemSeverity.Error }) linkerFailed?.let { problems += it }
        return problems.distinct()
    }
}
