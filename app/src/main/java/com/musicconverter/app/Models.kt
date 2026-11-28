package com.musicconverter.app

data class Song(
    val title: String,
    val artist: String,
    val url: String
)

enum class SongStatus(val label: String) {
    PENDING("Pending"),
    CONVERTING("Converting"),
    COMPLETED("Completed"),
    SKIPPED("Skipped"),
    FAILED("Failed")
}

data class SongItem(
    val song: Song,
    val status: SongStatus = SongStatus.PENDING,
    /** Short reason shown under a failed song. */
    val error: String? = null
)

enum class Phase { IDLE, EXTRACTING, CONVERTING, UPDATING }

data class Summary(
    val total: Int,
    val completed: Int,
    val failed: Int,
    val skipped: Int,
    val stopped: Boolean
)

data class DialogInfo(
    val title: String,
    val message: String
)

data class UiState(
    val songs: List<SongItem> = emptyList(),
    val phase: Phase = Phase.IDLE,
    val statusText: String = "Ready",
    val statusIsError: Boolean = false,
    val progressLabel: String = "Waiting for playlist...",
    /** Number of songs fully handled so far (completed, skipped or failed). */
    val doneCount: Int = 0,
    /** 1-based index of the song currently being converted. */
    val currentIndex: Int = 0,
    /** 0..100 download progress of the song currently being converted. */
    val currentSongProgress: Float = 0f,
    val summary: Summary? = null,
    val dialog: DialogInfo? = null
) {
    val busy: Boolean get() = phase != Phase.IDLE
}
