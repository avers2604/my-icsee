package myicsee.core

private const val DECIMAL_BASE = 10
private const val HEX_DIGITS = 4

/** Strict, bounded JSON-object syntax for DVRIP response preflight; no type coercion. */
object DvripJsonGuard {
    const val MAX_CHARS = 32768
    private const val MAX_DEPTH = 20
    private const val MAX_CONTAINERS = 512

    @JvmStatic fun valid(text: String): Boolean {
        if (text.length > MAX_CHARS) return false
        return try {
            Parser(text).root()
            true
        } catch (_: Invalid) {
            false
        }
    }

    private class Invalid : RuntimeException()

    private open class Cursor(
        protected val text: String,
    ) {
        protected var pos = 0

        protected fun fail(): Nothing = throw Invalid()

        protected fun peek(): Char? = text.getOrNull(pos)

        protected fun take(): Char = peek()?.also { pos++ } ?: fail()

        protected fun accept(c: Char): Boolean =
            if (peek() == c) {
                pos++
                true
            } else {
                false
            }

        protected fun expect(c: Char) {
            if (!accept(c)) fail()
        }

        protected fun space() {
            while (true) {
                when (peek()) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }
    }

    private open class Tokens(
        text: String,
    ) : Cursor(text) {
        protected fun literal(word: String) {
            for (c in word) expect(c)
        }

        private fun digit() = peek()?.let { it in '0'..'9' } == true

        private fun digits() {
            if (!digit()) fail()
            while (digit()) pos++
        }

        protected fun number() {
            accept('-')
            if (!accept('0')) digits()
            if (accept('.')) digits()
            if (accept('e') || accept('E')) {
                if (!accept('+')) accept('-')
                digits()
            }
        }

        protected fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = take()
                if (c == '"') break
                if (c < ' ') fail()
                if (c != '\\') {
                    out.append(c)
                } else {
                    out.append(escape())
                }
            }
            return checkedString(out)
        }

        private fun escape(): Char =
            when (val e = take()) {
                '"', '\\', '/' -> e
                'b' -> '\b'
                'f' -> '\u000c'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> unicode()
                else -> fail()
            }

        private fun checkedString(out: StringBuilder): String {
            var i = 0
            while (i < out.length) {
                val c = out[i++]
                if (c.isHighSurrogate()) {
                    if (i >= out.length || !out[i++].isLowSurrogate()) fail()
                } else if (c.isLowSurrogate()) {
                    fail()
                }
            }
            return out.toString()
        }

        private fun unicode(): Char {
            var value = 0
            repeat(HEX_DIGITS) {
                val c = take()
                val hex =
                    when (c) {
                        in '0'..'9' -> c - '0'
                        in 'a'..'f' -> c - 'a' + DECIMAL_BASE
                        in 'A'..'F' -> c - 'A' + DECIMAL_BASE
                        else -> fail()
                    }
                value = (value shl HEX_DIGITS) or hex
            }
            return value.toChar()
        }
    }

    private class Parser(
        text: String,
    ) : Tokens(text) {
        private var containers = 0

        fun root() {
            space()
            obj(1)
            space()
            if (pos != text.length) fail()
        }

        private fun container(depth: Int) {
            if (depth > MAX_DEPTH || ++containers > MAX_CONTAINERS) fail()
        }

        private fun obj(depth: Int) {
            container(depth)
            expect('{')
            space()
            if (accept('}')) return
            val keys = HashSet<String>()
            while (true) {
                val key = string()
                if (!keys.add(key)) fail()
                space()
                expect(':')
                space()
                value(depth + 1)
                space()
                if (accept('}')) return
                expect(',')
                space()
            }
        }

        private fun array(depth: Int) {
            container(depth)
            expect('[')
            space()
            if (accept(']')) return
            while (true) {
                value(depth + 1)
                space()
                if (accept(']')) return
                expect(',')
                space()
            }
        }

        private fun value(depth: Int) {
            when (peek()) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                '-', in '0'..'9' -> number()
                else -> fail()
            }
        }
    }
}
