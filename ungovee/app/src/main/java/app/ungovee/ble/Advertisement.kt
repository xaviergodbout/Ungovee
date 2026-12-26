package app.ungovee.ble

/** What a Govee light says about itself while it waits for a connection. */
data class Advertisement(
    val model: String,
    val encrypted: Boolean,
    /** Protocol revision such as "2.1", or null when the broadcast has none. */
    val pact: String?,
    /** On or off, for models that broadcast it. */
    val isOn: Boolean?,
) {
    companion object {
        private val BRANDS = listOf("ihoment_", "Govee_", "Minger_", "GBK_")

        /**
         * @param name the broadcast name
         * @param manufacturerData company id to payload, as Android reports it
         */
        fun parse(name: String?, manufacturerData: Map<Int, ByteArray>): Advertisement? {
            val model = name?.let(::modelFromName)
            // The company id holds flags in its low byte; 88 EC marks a Govee broadcast.
            val govee = manufacturerData.entries.firstOrNull { (id, data) ->
                id shr 8 == 0x88 && data.isNotEmpty() && data[0].toInt() and 0xFF == 0xEC
            }
            if (model == null) return null
            val flags = govee?.key?.and(0xFF) ?: 0
            val data = govee?.value ?: ByteArray(0)
            fun at(i: Int) = data[i].toInt() and 0xFF
            val hasPact = flags and 0x0F >= 1 && data.size >= 4
            return Advertisement(
                model = model,
                encrypted = hasPact && flags and 0x40 != 0,
                pact = if (hasPact) "${at(1) shl 8 or at(2)}.${at(3)}" else null,
                isOn = if (flags in 2..0x7F && data.size >= 5) at(4) == 1 else null,
            )
        }

        private val BARE_NAME = Regex("H[0-9A-F]{4}_[0-9A-F]{4}")

        fun modelFromName(name: String): String? {
            if (BARE_NAME.matches(name)) return name.substringBefore('_')
            if (BRANDS.any { it in name }) {
                return name.split('_').getOrNull(1)?.uppercase()?.takeIf { it.length >= 4 }
            }
            if (name.startsWith("GVH") || name.startsWith("GVR")) {
                val end = name.indexOf('_')
                return if (end > 2) name.substring(2, end).uppercase()
                else name.takeIf { it.length >= 11 }?.substring(2, 7)?.uppercase()
            }
            if (name.startsWith("GV") && name.length >= 10) return "H" + name.substring(2, 6).uppercase()
            return null
        }

        /** Govee also sells sensors, plugs, fans, heaters and kettles, which this app cannot control. */
        fun looksLikeLight(model: String) =
            !model.startsWith("H5") && !model.startsWith("H71") && !model.startsWith("H81")
    }
}
