package io.github.eagle10021.stickerlauncher

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sqrt

/** A small arithmetic evaluator for the search bar: + - * / % ^, brackets, sqrt and pi. */
object Calc {
    /** The result as text, or null when the input is not a calculation. */
    fun evaluate(input: String): String? {
        val text = input.replace('×', '*').replace('÷', '/').replace('−', '-').replace("√", "sqrt")
            .replace("π", "pi").replace(",", "").replace(" ", "").lowercase()
        // A bare number or a word is a search, not a calculation.
        if (text.isEmpty() || text.length > 120 || text.toDoubleOrNull() != null) return null
        if (text.none { it.isDigit() } && !text.contains("pi")) return null
        return runCatching {
            val parser = Parser(text)
            val value = parser.expression()
            check(parser.finished && value.isFinite())
            format(value)
        }.getOrNull()
    }

    private fun format(value: Double): String {
        if (value == 0.0) return "0"
        val rounded = BigDecimal(value).round(MathContext(12)).stripTrailingZeros()
        return if (rounded.abs() >= BigDecimal("1e15") || rounded.abs() < BigDecimal("1e-9")) rounded.toString() else rounded.toPlainString()
    }

    private class Parser(private val s: String) {
        private var at = 0
        private var depth = 0
        val finished get() = at == s.length

        private fun eat(c: Char): Boolean = if (at < s.length && s[at] == c) { at++; true } else false

        fun expression(): Double {
            check(++depth < 40)
            var value = term()
            while (true) {
                value = if (eat('+')) value + term() else if (eat('-')) value - term() else break
            }
            depth--
            return value
        }

        private fun term(): Double {
            var value = factor()
            while (true) {
                value = when {
                    eat('*') -> value * factor()
                    eat('/') -> value / factor()
                    // A percent sign followed by a value is a remainder, otherwise a percentage.
                    eat('%') -> if (at < s.length && (s[at].isDigit() || s[at] == '(')) value % factor() else value / 100
                    // "2pi" and "3(4+1)" multiply.
                    at < s.length && (s[at] == '(' || s.startsWith("pi", at) || s.startsWith("sqrt", at)) -> value * factor()
                    else -> break
                }
            }
            return value
        }

        private fun factor(): Double {
            check(++depth < 40)
            val value = when {
                eat('-') -> -factor()
                eat('+') -> factor()
                else -> {
                    val base = primary()
                    if (eat('^')) base.pow(factor()) else base
                }
            }
            depth--
            return value
        }

        private fun primary(): Double {
            if (eat('(')) {
                val value = expression()
                eat(')') // a missing closing bracket is forgiven while typing
                return value
            }
            if (s.startsWith("sqrt", at)) { at += 4; return sqrt(factor()) }
            if (s.startsWith("pi", at)) { at += 2; return PI }
            val start = at
            while (at < s.length && (s[at].isDigit() || s[at] == '.')) at++
            return s.substring(start, at).toDouble()
        }
    }
}
