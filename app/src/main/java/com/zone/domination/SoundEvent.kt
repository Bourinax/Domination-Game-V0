package com.zone.domination

enum class SyncRole {
    IDLE, MASTER, SPEAKER
}

enum class SoundEvent(val wireName: String, val resIds: List<Int>) {
    BEEP("beep", listOf(R.raw.pair_beep)),
    START("start", listOf(R.raw.game_start_v1)),
    CAPTURE_ELF("capture_elf", listOf(R.raw.elves_victory_cry, R.raw.elves_capture)),
    CAPTURE_ORC("capture_orc", listOf(R.raw.orcs_victory_cry, R.raw.orcs_capture)),
    VICTORY_ELF("victory_elf", listOf(R.raw.elves_victory, R.raw.elves_victory_cry)),
    VICTORY_ORC("victory_orc", listOf(R.raw.orcs_victory, R.raw.orcs_victory_cry)),
    RESET("reset", listOf(R.raw.pair_beep));

    companion object {
        fun fromWire(name: String): SoundEvent? = values().firstOrNull { it.wireName == name }
    }
}
