package com.mio.usb

/** 用户选中的串口；设备重插后 [key] 会变，按 [label] 找回。 */
internal data class SerialChoice(val key: String, val label: String)

/** 串口页可查看的一项：在线设备，或设备拔出后留下的记录。 */
internal data class SerialEntry(val key: String, val label: String, val online: Boolean, val connected: Boolean)

internal fun serialEntries(devices: List<Pair<String, String>>, connected: Set<String>, records: Collection<String>): List<SerialEntry> =
    devices.map { (key, label) -> SerialEntry(key, label, true, key in connected) } +
        records.filter { label -> devices.none { it.second == label } }.map { SerialEntry("record:$it", it, false, false) }

/** 优先保持用户的选择，其次是已连接的设备。 */
internal fun pickSerial(entries: List<SerialEntry>, choice: SerialChoice?): SerialEntry? =
    entries.find { it.key == choice?.key } ?: entries.find { it.label == choice?.label }
        ?: entries.find { it.connected } ?: entries.firstOrNull()

/** 标签只显示芯片名；同名设备并存时显示完整标识。 */
internal fun SerialEntry.shortName(all: List<SerialEntry>): String {
    fun short(label: String) = label.substringBefore(" · ")
    return if (all.count { short(it.label) == short(label) } > 1) label else short(label)
}
