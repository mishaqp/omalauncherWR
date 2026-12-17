package dev.omalauncher.eta

internal enum class EtaCodeKind { Keyword, Literal, StringValue, Comment, Key, Function }

internal data class EtaCodeSpan(val kind: EtaCodeKind, val start: Int, val end: Int)

private val syntaxKeywords = (
    "abstract and as async await break case catch class const continue data def do else enum except export extends " +
        "final finally fn for from fun function if implements import in interface internal is lambda let local match " +
        "new not object of or override package pass private protected public raise return static struct suspend " +
        "switch throw try type val var void when where while yield " +
        "app widget meta state source persist every onTap onChange " +
        "select insert into update delete join group by order limit asc desc create table values " +
        "echo fi done then elif esac set cd sudo git"
    ).split(' ').toSet()

private val syntaxValues = setOf("true", "false", "null", "none", "undefined", "nil", "this", "self")

internal fun etaCodeSpans(language: String, text: String): List<EtaCodeSpan> {
    val lang = language.lowercase()
    if (text.isEmpty() || text.length > 32_000 || lang in setOf("", "text", "plain", "plaintext", "log")) return emptyList()
    val shell = lang in setOf("sh", "shell", "bash", "zsh", "fish", "console")
    val sql = lang == "sql"
    val hash = shell || lang in setOf("py", "python", "python3", "ruby", "rb", "yaml", "yml", "toml", "ini", "r", "powershell")
    val structured = lang in setOf("json", "jsonc", "yaml", "yml", "toml", "owl")
    val result = ArrayList<EtaCodeSpan>()
    var i = 0
    while (i < text.length && result.size < 1800) {
        val ch = text[i]
        val start = i++
        val next = text.getOrNull(i)
        val kind = when {
            ch == '#' && hash && (start == 0 || !shell || text[start - 1].isWhitespace()) ||
                ch == '/' && next == '/' && !hash && !sql ||
                ch == '-' && next == '-' && sql -> {
                i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                EtaCodeKind.Comment
            }
            ch == '/' && next == '*' && !hash -> {
                i = text.indexOf("*/", i + 1).let { if (it < 0) text.length else it + 2 }
                EtaCodeKind.Comment
            }
            ch == '"' || ch == '\'' || ch == '`' -> {
                while (i < text.length) {
                    val current = text[i++]
                    if (current == ch || (current == '\n' && ch != '`')) break
                    if (current == '\\' && i < text.length) i++
                }
                if (structured && text.getOrNull(i) == ':') EtaCodeKind.Key else EtaCodeKind.StringValue
            }
            ch.isDigit() -> {
                while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '.')) i++
                EtaCodeKind.Literal
            }
            ch.isLetter() || ch == '_' || ch == '$' -> {
                while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                val raw = text.substring(start, i)
                val word = if (sql) raw.lowercase() else raw
                when {
                    text.getOrNull(i) == ':' && structured -> EtaCodeKind.Key
                    word in syntaxKeywords -> EtaCodeKind.Keyword
                    word in syntaxValues || word == "True" || word == "False" || word == "None" -> EtaCodeKind.Literal
                    text.getOrNull(i) == '(' -> EtaCodeKind.Function
                    ch == '$' && shell -> EtaCodeKind.Key
                    else -> continue
                }
            }
            else -> continue
        }
        result += EtaCodeSpan(kind, start, i)
    }
    return result
}
