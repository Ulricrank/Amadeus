package com.amadeus.kurisu.core.tools

import kotlin.math.*

/**
 * 100% Offline, Deterministic Math Expression Evaluator in Pure Kotlin.
 * Evaluates standard arithmetic, trigonometry, logarithms, powers, and constants
 * using a recursive-descent parser.
 */
object DeterministicCalculator {

    sealed class Result {
        data class Success(val value: Double, val formatted: String) : Result()
        data class Error(val message: String) : Result()
    }

    fun evaluate(expression: String): Result {
        if (expression.isBlank()) {
            return Result.Error("Espressione vuota")
        }

        return try {
            val sanitized = expression
                .replace("×", "*")
                .replace("÷", "/")
                .replace("−", "-")
                .replace(",", ".")
                .replace(" ", "")

            val parser = Parser(sanitized)
            val value = parser.parse()
            Result.Success(value, formatResult(value))
        } catch (e: Exception) {
            Result.Error(e.message ?: "Errore di calcolo")
        }
    }

    private fun formatResult(value: Double): String {
        return if (value.isNaN()) {
            "Indefinito (NaN)"
        } else if (value.isInfinite()) {
            if (value > 0) "Infinito positivo (∞)" else "Infinito negativo (-∞)"
        } else if (value == floor(value) && !value.isInfinite() && abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            String.format(java.util.Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
        }
    }

    private class Parser(private val src: String) {
        private var pos = 0
        private val len = src.length

        fun parse(): Double {
            val result = parseExpression()
            if (pos < len) {
                throw IllegalArgumentException("Carattere inatteso: '${src[pos]}' alla posizione $pos")
            }
            return result
        }

        // Expression: Term (('+' | '-') Term)*
        private fun parseExpression(): Double {
            var x = parseTerm()
            while (pos < len) {
                val ch = src[pos]
                if (ch == '+' || ch == '-') {
                    pos++
                    val y = parseTerm()
                    x = if (ch == '+') x + y else x - y
                } else {
                    break
                }
            }
            return x
        }

        // Term: Factor (('*' | '/' | '%') Factor)*
        private fun parseTerm(): Double {
            var x = parseFactor()
            while (pos < len) {
                val ch = src[pos]
                if (ch == '*' || ch == '/' || ch == '%') {
                    pos++
                    val y = parseFactor()
                    x = when (ch) {
                        '*' -> x * y
                        '/' -> {
                            if (y == 0.0) throw ArithmeticException("Divisione per zero")
                            x / y
                        }
                        '%' -> x % y
                        else -> x
                    }
                } else {
                    break
                }
            }
            return x
        }

        // Factor: Primary ('^' Factor)?
        private fun parseFactor(): Double {
            var x = parsePrimary()
            if (pos < len && src[pos] == '^') {
                pos++
                val exponent = parseFactor() // Right-associative
                x = x.pow(exponent)
            }
            return x
        }

        // Primary: Number | Identifier | '(' Expression ')' | unary '+' | unary '-'
        private fun parsePrimary(): Double {
            if (pos >= len) {
                throw IllegalArgumentException("Fine inattesa dell'espressione")
            }

            val ch = src[pos]
            if (ch == '+') {
                pos++
                return parsePrimary()
            }
            if (ch == '-') {
                pos++
                return -parsePrimary()
            }
            if (ch == '(') {
                pos++
                val x = parseExpression()
                if (pos >= len || src[pos] != ')') {
                    throw IllegalArgumentException("Parentesi chiusa mancante")
                }
                pos++
                return x
            }

            if (ch.isDigit() || ch == '.') {
                val start = pos
                while (pos < len && (src[pos].isDigit() || src[pos] == '.')) {
                    pos++
                }
                return src.substring(start, pos).toDouble()
            }

            if (ch.isLetter()) {
                val start = pos
                while (pos < len && src[pos].isLetter()) {
                    pos++
                }
                val name = src.substring(start, pos).lowercase()

                // Check constants
                when (name) {
                    "pi" -> return PI
                    "e" -> return E
                }

                // Check function call: name '(' Expression ')'
                if (pos < len && src[pos] == '(') {
                    pos++
                    val arg = parseExpression()
                    if (pos >= len || src[pos] != ')') {
                        throw IllegalArgumentException("Parentesi chiusa mancante per la funzione $name")
                    }
                    pos++

                    return when (name) {
                        "sqrt" -> {
                            if (arg < 0) throw ArithmeticException("Radice quadrata di numero negativo")
                            sqrt(arg)
                        }
                        "cbrt" -> cbrt(arg)
                        "sin" -> sin(arg)
                        "cos" -> cos(arg)
                        "tan" -> tan(arg)
                        "asin" -> asin(arg)
                        "acos" -> acos(arg)
                        "atan" -> atan(arg)
                        "sinh" -> sinh(arg)
                        "cosh" -> cosh(arg)
                        "tanh" -> tanh(arg)
                        "log", "log10" -> log10(arg)
                        "ln" -> ln(arg)
                        "exp" -> exp(arg)
                        "abs" -> abs(arg)
                        "round" -> round(arg)
                        "floor" -> floor(arg)
                        "ceil" -> ceil(arg)
                        "fact" -> factorial(arg)
                        else -> throw IllegalArgumentException("Funzione non riconosciuta: $name")
                    }
                }

                throw IllegalArgumentException("Identificatore non valido: $name")
            }

            throw IllegalArgumentException("Carattere non valido: '$ch' alla posizione $pos")
        }

        private fun factorial(n: Double): Double {
            if (n < 0 || n != floor(n) || n > 170) {
                throw ArithmeticException("Fattoriale non valido per: $n")
            }
            var res = 1.0
            for (i in 2..n.toLong()) {
                res *= i
            }
            return res
        }
    }
}
