package dev.omalauncher.eta

internal const val ETA_CONSOLE_ANSWER_LIMIT = 256 * 1024
internal const val ETA_CONSOLE_OUTPUT_LIMIT = "output_limit"

internal interface EtaConsoleProtocol {
    val progressSequence: Long
    val promptSent: Boolean
    val prepared: Boolean
    fun open(resume: String?, cwd: String, instructions: String, inheritApprovalOnResume: Boolean = false, fullAccess: Boolean = false)
    fun read(line: String): List<EtaLocalCodexEvent>
    fun turn(prompt: String, attachments: List<EtaAttachment>, model: String? = null, effort: EtaReasoningEffort? = null)
    fun steer(receiptId: String, text: String): Boolean
    fun answer(id: String, allow: Boolean): Boolean
    fun answerQuestion(id: String, answers: Map<Int, String>?): Boolean = false
    fun interrupt()
    fun listModels() {}
    fun openOptions(cwd: String, model: String?)
    fun configuredTurn(prompt: String, attachments: List<EtaAttachment>, settings: EtaConsoleSettings) {
        check(settings.isEmpty)
        turn(prompt, attachments)
    }
}
