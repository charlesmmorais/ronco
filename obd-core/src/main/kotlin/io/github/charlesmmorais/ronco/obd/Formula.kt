package io.github.charlesmmorais.ronco.obd

/**
 * Avaliador das fórmulas de PIDs personalizados, no estilo do Torque:
 * letras A..Z são os bytes de dados da resposta (A = primeiro byte depois do eco do pedido).
 * Suporta + - * / % ( ), números decimais/hex (0x1F), deslocamento << >> e & |.
 * Ex.: "((A*256)+B)/4", "A-40", "(A&0x7F)".
 */
class Formula(val text: String) {
    private val ast: Node = Parser(text).parseAll()

    fun evaluate(bytes: IntArray): Double = ast.eval(bytes)

    /** Quantos bytes a fórmula usa (maior letra referenciada). */
    val bytesNeeded: Int = Regex("[A-Z]").findAll(text.uppercase()).maxOfOrNull { it.value[0] - 'A' + 1 } ?: 0

    private sealed interface Node { fun eval(b: IntArray): Double }
    private class Num(val v: Double) : Node { override fun eval(b: IntArray) = v }
    private class Var(val i: Int) : Node {
        override fun eval(b: IntArray): Double =
            if (i < b.size) b[i].toDouble() else throw IllegalArgumentException("A resposta não tem o byte ${'A' + i}")
    }
    private class Neg(val n: Node) : Node { override fun eval(b: IntArray) = -n.eval(b) }
    private class Bin(val op: String, val l: Node, val r: Node) : Node {
        override fun eval(b: IntArray): Double {
            val x = l.eval(b); val y = r.eval(b)
            return when (op) {
                "+" -> x + y; "-" -> x - y; "*" -> x * y
                "/" -> if (y == 0.0) Double.NaN else x / y
                "%" -> x % y
                "<<" -> (x.toLong() shl y.toInt()).toDouble()
                ">>" -> (x.toLong() shr y.toInt()).toDouble()
                "&" -> (x.toLong() and y.toLong()).toDouble()
                "|" -> (x.toLong() or y.toLong()).toDouble()
                else -> error(op)
            }
        }
    }

    private class Parser(src: String) {
        private val s = src.replace(" ", "")
        private var p = 0
        fun parseAll(): Node {
            require(s.isNotEmpty()) { "Fórmula vazia" }
            val n = bitOr()
            require(p == s.length) { "Caractere inesperado na posição ${p + 1}: '${s[p]}'" }
            return n
        }
        private fun peek(t: String) = s.startsWith(t, p)
        private fun bitOr(): Node { var n = bitAnd(); while (peek("|")) { p++; n = Bin("|", n, bitAnd()) }; return n }
        private fun bitAnd(): Node { var n = shift(); while (peek("&")) { p++; n = Bin("&", n, shift()) }; return n }
        private fun shift(): Node {
            var n = add()
            while (peek("<<") || peek(">>")) { val op = s.substring(p, p + 2); p += 2; n = Bin(op, n, add()) }
            return n
        }
        private fun add(): Node {
            var n = mul()
            while (p < s.length && (s[p] == '+' || s[p] == '-')) { val op = s[p++].toString(); n = Bin(op, n, mul()) }
            return n
        }
        private fun mul(): Node {
            var n = unary()
            while (p < s.length && (s[p] == '*' || s[p] == '/' || s[p] == '%')) { val op = s[p++].toString(); n = Bin(op, n, unary()) }
            return n
        }
        private fun unary(): Node = if (peek("-")) { p++; Neg(unary()) } else if (peek("+")) { p++; unary() } else atom()
        private fun atom(): Node {
            require(p < s.length) { "Fórmula incompleta" }
            val c = s[p]
            return when {
                c == '(' -> { p++; val n = bitOr(); require(peek(")")) { "Falta ')'" }; p++; n }
                peek("0x") || peek("0X") -> {
                    p += 2; val st = p
                    while (p < s.length && s[p].isLetterOrDigit()) p++
                    Num(s.substring(st, p).toLong(16).toDouble())
                }
                c.isDigit() || c == '.' -> {
                    val st = p
                    while (p < s.length && (s[p].isDigit() || s[p] == '.')) p++
                    Num(s.substring(st, p).toDouble())
                }
                c.uppercaseChar() in 'A'..'Z' && (p + 1 >= s.length || !s[p + 1].isLetter()) -> { p++; Var(c.uppercaseChar() - 'A') }
                else -> throw IllegalArgumentException("Símbolo inválido na posição ${p + 1}: '$c'")
            }
        }
    }
}
