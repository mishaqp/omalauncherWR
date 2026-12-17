package dev.omalauncher.eta

private val programs = setOf(
    "ls", "cat", "pwd", "whoami", "du", "df", "free", "top", "uname", "date", "id", "echo", "printf",
    "git", "grep", "rg", "awk", "sed", "find", "head", "tail", "mkdir", "cp", "mv", "rm", "touch", "chmod",
    "python", "python3", "node", "npm", "npx", "yarn", "pnpm", "pacman", "cargo", "go", "curl", "wget",
    "make", "gcc", "rustc", "gradle", "./gradlew", "bash", "sh", "omalauncher", "owl-check",
)

private val visibleArguments = setOf(
    "status", "log", "branch", "diff", "show", "version", "check", "test", "build", "run", "dev", "install",
    "--short", "--stat", "--help", "--version", "-h", "-la", "-l", "-a", "-al", "-v", "-n", "-sh",
)

internal fun etaStepCommand(value: String?): String? {
    val command = value?.trim().orEmpty()
    if (command.isEmpty() || command.length > 16384) return null
    val executable = command.takeWhile { !it.isWhitespace() }
    if (executable !in programs) return null
    val args = command.drop(executable.length).trimStart()
    if (args.isEmpty()) return executable
    if (args.any(Char::isISOControl)) return "$executable …"
    val tokens = args.split(' ').filter(String::isNotEmpty)
    val words = tokens.take(3).takeWhile { it in visibleArguments }
    return (listOf(executable) + words).joinToString(" ") + if (words.size < tokens.size) " …" else ""
}
