package com.hermes.mobile.data.bots

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.pow

/**
 * Deterministik, güvenli aritmetik ve yüzde hesaplayıcı (Open Bot `calc` aracı).
 *
 * Kabuk veya dinamik kod yürütmesi kullanmaz; salt özyinelemeli ifade ayrıştırıcısı ile
 * `+ - * / ^ ( )` ve `%` işlemlerini hatasız hesaplar.
 */
internal object OpenBotMath {
    private val MC = MathContext(12, RoundingMode.HALF_UP)

    fun eval(rawExpression: String): String {
        val expr = rawExpression.trim().replace(",", ".")
        if (expr.isBlank() || expr.length > 200) throw IllegalArgumentException("Geçersiz matematik ifadesi.")
        val parser = Parser(expr)
        val result = parser.parseExpression()
        parser.expectEnd()
        val stripped = result.stripTrailingZeros()
        return if (stripped.scale() <= 0) stripped.toPlainString()
        else stripped.setScale(minOf(stripped.scale(), 6), RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    private class Parser(private val s: String) {
        private var pos = 0

        private fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun expectEnd() {
            skipWs()
            if (pos != s.length) throw IllegalArgumentException("Beklenmeyen karakter: '${s[pos]}'")
        }

        fun parseExpression(): BigDecimal {
            var left = parseTerm()
            while (true) {
                skipWs()
                if (pos >= s.length) break
                val op = s[pos]
                if (op != '+' && op != '-') break
                pos++
                val right = parseTerm()
                left = if (op == '+') left.add(right, MC) else left.subtract(right, MC)
            }
            return left
        }

        private fun parseTerm(): BigDecimal {
            var left = parsePower()
            while (true) {
                skipWs()
                if (pos >= s.length) break
                val op = s[pos]
                if (op != '*' && op != '/') break
                pos++
                val right = parsePower()
                left = if (op == '*') left.multiply(right, MC)
                else {
                    if (right.compareTo(BigDecimal.ZERO) == 0) throw ArithmeticException("Sıfıra bölme.")
                    left.divide(right, MC)
                }
            }
            return left
        }

        private fun parsePower(): BigDecimal {
            var base = parseUnary()
            skipWs()
            if (pos < s.length && s[pos] == '^') {
                pos++
                val exp = parsePower()
                val res = base.toDouble().pow(exp.toDouble())
                if (!res.isFinite()) throw ArithmeticException("Taşma hatası.")
                base = BigDecimal.valueOf(res)
            }
            return base
        }

        private fun parseUnary(): BigDecimal {
            skipWs()
            if (pos < s.length && s[pos] == '+') { pos++; return parseUnary() }
            if (pos < s.length && s[pos] == '-') { pos++; return parseUnary().negate() }
            return parsePostfix()
        }

        private fun parsePostfix(): BigDecimal {
            var value = parsePrimary()
            skipWs()
            if (pos < s.length && s[pos] == '%') {
                pos++
                value = value.divide(BigDecimal(100), MC)
            }
            return value
        }

        private fun parsePrimary(): BigDecimal {
            skipWs()
            if (pos >= s.length) throw IllegalArgumentException("Eksik ifade.")
            if (s[pos] == '(') {
                pos++
                val inner = parseExpression()
                skipWs()
                if (pos >= s.length || s[pos] != ')') throw IllegalArgumentException("Kapanmamış parantez.")
                pos++
                return inner
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (pos == start) throw IllegalArgumentException("Sayı beklendi: '${s.substring(pos).take(12)}'")
            return BigDecimal(s.substring(start, pos))
        }
    }
}
