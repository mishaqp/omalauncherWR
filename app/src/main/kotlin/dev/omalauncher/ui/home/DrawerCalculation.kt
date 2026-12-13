package dev.omalauncher.ui.home

import java.math.BigInteger
import java.math.RoundingMode

private const val MAX_QUERY_LENGTH = 128
private const val MAX_OPERATIONS = 32
private const val MAX_DEPTH = 12
private const val MAX_DIGITS = 16
private const val MAX_BITS = 128

internal fun drawerCalculation(query: String): String? {
    if (query.length !in 3..MAX_QUERY_LENGTH || query.any { it !in "0123456789.,+-−*/×÷() " }) return null
    if ('-' in query && " - " !in query && query.all { it in "0123456789-() " } &&
        query.count { it in '0'..'9' } in 6..15
    ) return null
    val input = query.replace('×', '*').replace('÷', '/').replace('−', '-').replace(',', '.')
    return DrawerExpression(input).calculate()
}

private class DrawerExpression(private val input: String) {
    private var cursor = 0
    private var operations = 0

    fun calculate(): String? {
        val result = expression(0) ?: return null
        if (cursor != input.length || operations == 0) return null
        val decimal = result.n.toBigDecimal().divide(result.d.toBigDecimal(), MAX_DIGITS, RoundingMode.HALF_EVEN)
        if (decimal.signum() == 0 && result.n.signum() != 0) return null
        return decimal.stripTrailingZeros().toPlainString()
    }

    private fun peek(): Char? {
        while (input.getOrNull(cursor) == ' ') cursor++
        return input.getOrNull(cursor)
    }

    private fun expression(depth: Int, minimum: Int = 1): Fraction? {
        var left = operand(depth) ?: return null
        while (true) {
            val op = peek() ?: return left
            val priority = when (op) {
                '+', '-' -> 1
                '*', '/' -> 2
                else -> return left
            }
            if (priority < minimum) return left
            if (++operations > MAX_OPERATIONS) return null
            cursor++
            val right = expression(depth, priority + 1) ?: return null
            left = left.applyOperator(op, right) ?: return null
        }
    }

    private fun operand(depth: Int): Fraction? {
        val negative = peek() == '-'
        if (negative) cursor++
        val value = if (peek() == '(') {
            if (depth >= MAX_DEPTH) return null
            cursor++
            val nested = expression(depth + 1) ?: return null
            if (peek() != ')') return null
            cursor++
            nested
        } else {
            number() ?: return null
        }
        return if (negative) Fraction(-value.n, value.d) else value
    }

    private fun number(): Fraction? {
        val start = cursor
        while (cursor < input.length && input[cursor] in '0'..'9') cursor++
        if (input.getOrNull(cursor) == '.') {
            cursor++
            if (cursor == input.length || input[cursor] !in '0'..'9') return null
            while (cursor < input.length && input[cursor] in '0'..'9') cursor++
        }
        val text = input.substring(start, cursor)
        if (text.isEmpty() || text.count { it != '.' } > MAX_DIGITS) return null
        val value = text.toBigDecimal()
        return Fraction(value.unscaledValue(), BigInteger.TEN.pow(value.scale()))
    }
}

private class Fraction(val n: BigInteger, val d: BigInteger) {
    fun applyOperator(op: Char, other: Fraction): Fraction? {
        val (numerator, denominator) = when (op) {
            '+' -> (n * other.d + d * other.n) to d * other.d
            '-' -> (n * other.d - d * other.n) to d * other.d
            '*' -> n * other.n to d * other.d
            '/' -> n * other.d to d * other.n
            else -> return null
        }
        if (denominator.signum() == 0) return null
        val divisor = numerator.gcd(denominator)
        val reduced = Fraction(numerator / divisor, denominator / divisor)
        return reduced.takeIf { it.n.abs().bitLength() <= MAX_BITS && it.d.abs().bitLength() <= MAX_BITS }
    }
}
