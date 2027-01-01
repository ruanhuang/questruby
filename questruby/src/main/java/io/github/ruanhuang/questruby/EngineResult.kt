package io.github.ruanhuang.questruby

/**
 * Host-facing outcome of running game scripts (docs/ERROR-REPORTING.md).
 * [Reset] and [Exit] are control flow, not failures; [Failure] carries
 * only the script name, error class and message, never script source
 * or a backtrace.
 */
internal sealed class EngineResult {
    data class Success(val value: Long) : EngineResult()
    data class Reset(val scriptName: String) : EngineResult()
    data class Exit(val scriptName: String, val status: Int) : EngineResult()
    data class Failure(
        val scriptName: String,
        val errorClass: String,
        val message: String,
    ) : EngineResult()
    data class Unknown(val diagnostic: String) : EngineResult()
}

/**
 * Maps the native sentinel + structured last-error record (kind,
 * script, class, message joined with unit separators) to a result.
 * A non-sentinel [value] is always [EngineResult.Success]; an absent
 * or malformed record falls back to [EngineResult.Unknown] with the
 * diagnostic text.
 */
internal fun parseEngineResult(
    value: Long,
    record: String,
    diagnostic: String,
): EngineResult {
    if (value != Long.MIN_VALUE) return EngineResult.Success(value)
    val fields = record.split('\u001F')
    if (fields.size != 4) return EngineResult.Unknown(diagnostic)
    val (kind, script, errorClass, message) = fields
    return when (kind) {
        "reset" -> EngineResult.Reset(script)
        "exit" -> EngineResult.Exit(script, message.toIntOrNull() ?: 0)
        "failure" -> EngineResult.Failure(script, errorClass, message)
        else -> EngineResult.Unknown(diagnostic)
    }
}
