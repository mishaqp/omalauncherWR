package dev.omalauncher.eta

internal interface EtaConsoleProtocol {
    fun open(resume: String?, cwd: String, instructions: String, inheritApprovalOnResume: Boolean = false, fullAccess: Boolean = false)
    fun read(line: String): List<EtaLocalCodexEvent>
    fun turn(prompt: String, attachments: List<EtaAttachment>, model: String? = null, effort: EtaReasoningEffort? = null)
    fun steer(receiptId: String, text: String): Boolean
    fun answer(id: String, allow: Boolean): Boolean
    fun interrupt()
    fun listModels() {}
}
