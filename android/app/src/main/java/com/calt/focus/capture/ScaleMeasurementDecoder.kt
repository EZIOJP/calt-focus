package com.calt.focus.capture

/** Bluetooth SIG Weight Measurement (2A9D) and Body Composition Measurement (2A9C). */
internal object ScaleMeasurementDecoder {
    data class Measurement(val kilograms: Double?, val metrics: Map<String, Double>)

    private fun word(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun Int.has(bit: Int) = this and (1 shl bit) != 0

    fun weight(bytes: ByteArray): Measurement? {
        if (bytes.size < 3) return null
        val flags = bytes[0].toInt() and 0xff
        val raw = word(bytes, 1)
        if (flags and 0xf0 != 0 || raw == 0 || raw == 0xffff) return null
        val kg = raw * massScale(flags)
        val extras = 3 + (if (flags.has(1)) 7 else 0) + (if (flags.has(2)) 1 else 0)
        if (bytes.size != extras + (if (flags.has(3)) 4 else 0)) return null
        val metrics = mutableMapOf<String, Double>()
        if (flags.has(3)) {
            val bmi = word(bytes, extras)
            val height = word(bytes, extras + 2)
            if (bmi in 1..65534) metrics["bmi"] = bmi * 0.1
            if (height in 1..65534) metrics["height_m"] = height * heightScale(flags)
        }
        return Measurement(kg, metrics)
    }

    private val fields = listOf(
        "basal_metabolism_kj", "muscle_percent", "muscle_kg", "fat_free_kg",
        "soft_lean_kg", "body_water_kg", "impedance_ohm", "weight_kg", "height_m",
    )

    private data class Part(
        val flags: Int,
        val fat: Int,
        val fields: Map<String, Double>,
    ) {
        fun toMeasurement() = Measurement(
            fields["weight_kg"],
            fields.filterKeys { it != "weight_kg" } + ("body_fat_percent" to fat * 0.1),
        )
    }

    private fun bodyPart(bytes: ByteArray): Part? {
        if (bytes.size < 4) return null
        val flags = word(bytes, 0)
        val fat = word(bytes, 2)
        if (flags and 0xe000 != 0 || fat > 1000) return null
        var offset = 4 + (if (flags.has(1)) 7 else 0) + (if (flags.has(2)) 1 else 0)
        val present = fields.filterIndexed { index, _ -> flags.has(index + 3) }
        if (bytes.size != offset + present.size * 2) return null
        val values = buildMap {
            for (name in present) {
                val raw = word(bytes, offset)
                offset += 2
                if (raw == 0xffff || (name == "muscle_percent" && raw > 1000)) continue
                val scale = when (name) {
                    "basal_metabolism_kj" -> 1.0
                    "height_m" -> heightScale(flags)
                    "muscle_percent", "impedance_ohm" -> 0.1
                    else -> massScale(flags)
                }
                if (name != "weight_kg" || raw > 0) put(name, raw * scale)
            }
        }
        return Part(flags, fat, values)
    }

    /** The standard split transmission has two consecutive indications with the same fat value. */
    class BodyComposition {
        private var first: Part? = null

        fun accept(bytes: ByteArray): Measurement? {
            val part = bodyPart(bytes)
            if (part == null) {
                first = null
                return null
            }
            if (!part.flags.has(12)) {
                first = null
                return part.toMeasurement()
            }
            val previous = first
            if (previous != null && previous.fat == part.fat &&
                previous.flags.has(0) == part.flags.has(0) &&
                !part.flags.has(1) && !part.flags.has(2) &&
                (previous.flags and part.flags and 0x0ff8) == 0
            ) {
                first = null
                return part.copy(fields = previous.fields + part.fields).toMeasurement()
            }
            first = part
            return null
        }
    }

    private fun massScale(flags: Int) = if (flags.has(0)) 0.01 * 0.45359237 else 0.005
    private fun heightScale(flags: Int) = if (flags.has(0)) 0.1 * 0.0254 else 0.001
}
