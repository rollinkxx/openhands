package dev.openhands.mobile

/** An opaque sRGB colour, 0..255 per channel. */
class Rgb(val r: Int, val g: Int, val b: Int) {
    /** Masks each channel, so a page value such as `rgb(300, 0, 0)` still yields a valid colour. */
    fun toArgb(): Int = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}

/**
 * Turns the page's surface colour into a header colour and a readable text colour.
 *
 * Contrast follows WCAG 2.1: each channel is linearised with
 * `c/255 <= 0.03928 ? c/12.92 : ((c/255 + 0.055)/1.055)^2.4`, luminance is
 * `0.2126R + 0.7152G + 0.0722B`, and the ratio is `(Lmax + 0.05) / (Lmin + 0.05)`.
 *
 * Text is pure white or pure black. For any surface one of the two reaches at least 4.58:1, because
 * the two ratios are equal at luminance 0.1791 where both are 4.58; a near-black such as #111111
 * would dip to 4.35:1 there.
 *
 * The parser is hand written on purpose: `Regex` and the collection helpers of the standard library
 * would add several kilobytes to the release dex for a few hundred bytes of parsing.
 */
object SurfacePalette {

    val LIGHT_TEXT = Rgb(255, 255, 255)
    val DARK_TEXT = Rgb(0, 0, 0)

    /** Parses the channels of `rgb()`, `rgba()`, `#rgb` and `#rrggbb`. */
    fun parse(css: String?): Rgb? {
        val value = css ?: return null
        if (value.length == 0) return null
        if (value[0] == '#') return parseHex(value)
        val numbers = numbers(value) ?: return null
        return Rgb(numbers[0].toInt(), numbers[1].toInt(), numbers[2].toInt())
    }

    /** Parses the page value and flattens any transparency onto [fallback]. */
    fun resolve(css: String?, fallback: Rgb): Rgb {
        val value = css ?: return fallback
        if (value.length == 0) return fallback
        if (value[0] == '#') return parseHex(value) ?: fallback
        val numbers = numbers(value) ?: return fallback
        val a = if (numbers[3].isNaN()) 1f else numbers[3].toFloat().coerceIn(0f, 1f)
        if (a >= 0.999f) return Rgb(numbers[0].toInt(), numbers[1].toInt(), numbers[2].toInt())
        fun mix(f: Double, b: Int) = Math.round(f * a + b * (1f - a)).toInt().coerceIn(0, 255)
        return Rgb(mix(numbers[0], fallback.r), mix(numbers[1], fallback.g), mix(numbers[2], fallback.b))
    }

    fun luminance(color: Rgb): Double {
        fun channel(value: Int): Double {
            val c = value.coerceIn(0, 255) / 255.0
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(color.r) + 0.7152 * channel(color.g) + 0.0722 * channel(color.b)
    }

    fun contrast(a: Rgb, b: Rgb): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /**
     * White on dark surfaces, black on light ones. The two ratios cross at luminance 0.1791, where
     * both reach 4.58:1, so picking by that threshold is the same as picking the better ratio.
     */
    fun textColorFor(surface: Rgb): Rgb =
        if (luminance(surface) <= 0.1791) LIGHT_TEXT else DARK_TEXT

    /**
     * Nudges the surface by 4% so the header separates from the content. The shift always moves
     * away from [text]: a dark surface gets darker under white text, a light one gets lighter under
     * black text, so the 4.5:1 floor can only improve.
     */
    fun shiftForSeparation(surface: Rgb, text: Rgb): Rgb {
        val factor = if (text.r == 255) 0.96 else 1.04
        return Rgb(
            (surface.r * factor).toInt().coerceIn(0, 255),
            (surface.g * factor).toInt().coerceIn(0, 255),
            (surface.b * factor).toInt().coerceIn(0, 255),
        )
    }

    private fun parseHex(value: String): Rgb? {
        val count = value.length - 1
        if (count != 3 && count != 6) return null
        val digits = IntArray(count)
        for (index in 0 until count) {
            val digit = Character.digit(value[index + 1], 16)
            if (digit < 0) return null
            digits[index] = digit
        }
        return if (count == 3) {
            Rgb(digits[0] * 17, digits[1] * 17, digits[2] * 17)
        } else {
            Rgb(digits[0] * 16 + digits[1], digits[2] * 16 + digits[3], digits[4] * 16 + digits[5])
        }
    }

    /**
     * Reads the three colour channels plus the alpha out of `rgb(...)` or `rgba(...)`, and pads the
     * rest with NaN. Returns null when the value holds fewer than three channels, which is every
     * other CSS colour.
     *
     * Both alpha syntaxes are supported: the legacy comma form `rgba(0, 0, 0, 0.5)` and the modern
     * slash form `rgb(0 0 0 / 50%)`, where a percentage is divided by 100.
     */
    private fun numbers(value: String): DoubleArray? {
        val open = value.indexOf('(')
        if (open < 0) return null
        val close = value.indexOf(')', open + 1)
        val inner = if (close > open) value.substring(open + 1, close) else value.substring(open + 1)
        val slash = inner.indexOf('/')
        val colorPart = if (slash >= 0) inner.substring(0, slash) else inner

        val out = doubleArrayOf(Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        var count = 0
        var index = 0
        while (index < colorPart.length && count < 3) {
            val c = colorPart[index]
            if (c.isDigit() || c == '.' || c == '-') {
                val start = index
                while (index < colorPart.length &&
                    (colorPart[index].isDigit() || colorPart[index] == '.' || colorPart[index] == '-')
                ) {
                    index++
                }
                out[count] = java.lang.Double.parseDouble(colorPart.substring(start, index))
                count++
            } else {
                index++
            }
        }
        if (count < 3) return null

        if (slash >= 0) {
            out[3] = alpha(inner.substring(slash + 1))
        } else {
            // The legacy comma form carries the alpha as a fourth channel.
            while (index < colorPart.length) {
                val c = colorPart[index]
                if (c.isDigit() || c == '.' || c == '-') {
                    val start = index
                    while (index < colorPart.length &&
                        (colorPart[index].isDigit() || colorPart[index] == '.' || colorPart[index] == '-')
                    ) {
                        index++
                    }
                    out[3] = java.lang.Double.parseDouble(colorPart.substring(start, index))
                    break
                }
                index++
            }
        }
        return out
    }

    /** Reads the alpha after the slash, dividing a percentage such as `50%` by 100. */
    private fun alpha(part: String): Double {
        var index = 0
        while (index < part.length && !(part[index].isDigit() || part[index] == '.' || part[index] == '-')) {
            index++
        }
        val start = index
        while (index < part.length &&
            (part[index].isDigit() || part[index] == '.' || part[index] == '-')
        ) {
            index++
        }
        if (start == index) return Double.NaN
        val number = java.lang.Double.parseDouble(part.substring(start, index))
        return if (part.indexOf('%', index) >= 0) number / 100.0 else number
    }
}
