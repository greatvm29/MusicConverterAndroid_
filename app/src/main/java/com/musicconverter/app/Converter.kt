package com.musicconverter.app

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Application-wide state + orchestration. This is the Android equivalent of
 * ui.py's worker threads and converter.py's process_playlist().
 *
 * It lives outside any Activity so a conversion keeps running (inside
 * ConversionService) when the screen is off or the app is in the background.
 */
object Converter {

    private const val TAG = "Converter"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var job: Job? = null
    @Volatile private var currentProcessId: String? = null
    private var initialized = false

    // ---------------------------------------------------------------------
    // Startup
    // ---------------------------------------------------------------------

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext

        scope.launch {
            val saved = Storage.loadPlaylist(app)
            if (saved.isNotEmpty()) {
                _state.update { s ->
                    s.copy(
                        songs = saved.map { SongItem(it) },
                        progressLabel = "${saved.size} songs loaded.",
                        statusText = "Playlist ready."
                    )
                }
            }
            // Warm up yt-dlp/ffmpeg so the first extraction is quick.
            try {
                Engine.ensureReady(app)
            } catch (e: Exception) {
                Log.e(TAG, "Engine init failed", e)
            }
        }
    }

    // ---------------------------------------------------------------------
    // Playlist extraction   (ui.py: extract / extract_worker)
    // ---------------------------------------------------------------------

    fun extract(context: Context, rawUrl: String) {
        if (_state.value.busy) return
        val app = context.applicationContext
        val url = rawUrl.trim()

        if (url.isEmpty()) {
            showDialog("Missing URL", "Please enter a YouTube playlist URL.")
            return
        }

        _state.update { s ->
            s.copy(
                phase = Phase.EXTRACTING,
                songs = emptyList(),
                doneCount = 0,
                currentIndex = 0,
                currentSongProgress = 0f,
                summary = null,
                statusText = "Extracting playlist...",
                statusIsError = false,
                progressLabel = "Connecting to YouTube..."
            )
        }

        job = scope.launch {
            val processId = "extract"
            currentProcessId = processId
            try {
                Engine.ensureReady(app)
                val songs = Engine.extractPlaylist(url, processId)

                if (songs.isEmpty()) {
                    _state.update { s ->
                        s.copy(
                            phase = Phase.IDLE,
                            statusText = "No songs found.",
                            progressLabel = "Waiting for playlist...",
                            dialog = DialogInfo("Empty Playlist", "No songs could be extracted.")
                        )
                    }
                } else {
                    Storage.savePlaylist(app, songs)
                    _state.update { s ->
                        s.copy(
                            phase = Phase.IDLE,
                            songs = songs.map { SongItem(it) },
                            progressLabel = "${songs.size} songs extracted.",
                            statusText = "Playlist ready.",
                            statusIsError = false
                        )
                    }
                }
            } catch (e: CancellationException) {
                _state.update { s ->
                    s.copy(phase = Phase.IDLE, statusText = "Cancelled.", progressLabel = "Waiting for playlist...")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Extraction failed", e)
                fail(e)
            } finally {
                currentProcessId = null
            }
        }
    }

    // ---------------------------------------------------------------------
    // Conversion   (ui.py: convert / convert_worker, converter.py: process_playlist)
    // ---------------------------------------------------------------------

    /**
     * Starts converting. Sets the CONVERTING phase synchronously so callers
     * (the foreground service) can immediately observe it.
     */
    fun convert(context: Context) {
        val current = _state.value
        if (current.busy || current.songs.isEmpty()) return
        val app = context.applicationContext
        val songs = current.songs.map { it.song }

        _state.update { s ->
            s.copy(
                phase = Phase.CONVERTING,
                songs = s.songs.map { item -> item.copy(status = SongStatus.PENDING, error = null) },
                doneCount = 0,
                currentIndex = 0,
                currentSongProgress = 0f,
                summary = null,
                statusText = "Converting...",
                statusIsError = false,
                progressLabel = "Starting conversion..."
            )
        }

        job = scope.launch { runConversion(app, songs) }
    }

    private suspend fun runConversion(app: Context, songs: List<Song>) {
        var completed = 0
        var failed = 0
        var skipped = 0
        var cancelled = false
        var fatal: Exception? = null
        val total = songs.size

        try {
            Engine.ensureReady(app)
            Storage.clearWorkDir(app)
            val processed = Storage.loadProcessed(app).toMutableSet()

            for ((i, song) in songs.withIndex()) {
                coroutineContext.ensureActive()
                val index = i + 1

                if (song.url in processed) {
                    skipped++
                    setStatus(i, SongStatus.SKIPPED, done = index)
                    continue
                }

                _state.update { s ->
                    s.copy(
                        currentIndex = index,
                        currentSongProgress = 0f,
                        progressLabel = "[$index/$total] Converting: ${song.title}"
                    )
                }
                setStatus(i, SongStatus.CONVERTING)

                try {
                    val processId = "convert-$index"
                    currentProcessId = processId

                    val mp3 = Engine.downloadMp3(app, song, processId) { percent ->
                        _state.update { s -> s.copy(currentSongProgress = percent) }
                    }
                    MusicLibrary.save(app, mp3, song)

                    Storage.markProcessed(app, song)
                    processed.add(song.url)
                    completed++
                    setStatus(i, SongStatus.COMPLETED, done = index)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Killing the yt-dlp process on Stop surfaces as an exception here.
                    coroutineContext.ensureActive()
                    Log.e(TAG, "Failed: ${song.title} (${song.url})", e)
                    failed++
                    setStatus(i, SongStatus.FAILED, done = index, error = Engine.summarizeError(e))
                } finally {
                    currentProcessId = null
                }

                delay(1000)
            }
        } catch (e: CancellationException) {
            cancelled = true
        } catch (e: Exception) {
            Log.e(TAG, "Conversion aborted", e)
            fatal = e
        }

        val error = fatal
        _state.update { s ->
            s.copy(
                phase = Phase.IDLE,
                songs = s.songs.map { item ->
                    if (item.status == SongStatus.CONVERTING) item.copy(status = SongStatus.PENDING) else item
                },
                currentSongProgress = 0f,
                doneCount = if (!cancelled && error == null) total else s.doneCount,
                progressLabel = when {
                    error != null -> "Conversion could not start."
                    cancelled -> "Stopped."
                    else -> "Conversion finished!"
                },
                statusText = when {
                    error != null -> "An error occurred."
                    cancelled -> "Stopped. Run again to resume - finished songs are skipped."
                    else -> "All tasks completed."
                },
                statusIsError = error != null,
                summary = if (error == null) Summary(total, completed, failed, skipped, cancelled) else null,
                dialog = if (error != null) DialogInfo("Error", error.message ?: error.toString()) else s.dialog
            )
        }
    }

    fun cancel() {
        job?.cancel()
        currentProcessId?.let { Engine.cancelProcess(it) }
    }

    // ---------------------------------------------------------------------
    // Misc actions
    // ---------------------------------------------------------------------

    fun updateEngine(context: Context) {
        if (_state.value.busy) return
        val app = context.applicationContext
        _state.update { s ->
            s.copy(phase = Phase.UPDATING, statusText = "Updating yt-dlp...", statusIsError = false)
        }
        job = scope.launch {
            try {
                val result = Engine.updateNow(app)
                _state.update { s ->
                    s.copy(
                        phase = Phase.IDLE,
                        statusText = "Ready",
                        dialog = DialogInfo("Update yt-dlp", result)
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Update failed", e)
                fail(e)
            }
        }
    }

    /** ui.py: clear() - clears the screen and the saved playlist, keeps conversion history. */
    fun clear(context: Context) {
        if (_state.value.busy) return
        val app = context.applicationContext
        _state.update { s ->
            s.copy(
                songs = emptyList(),
                doneCount = 0,
                currentIndex = 0,
                currentSongProgress = 0f,
                summary = null,
                progressLabel = "Waiting for playlist...",
                statusText = "Ready",
                statusIsError = false
            )
        }
        scope.launch { Storage.clearPlaylist(app) }
    }

    /** reset.py: forget the saved playlist and which songs were already converted. */
    fun resetHistory(context: Context) {
        if (_state.value.busy) return
        val app = context.applicationContext
        Storage.clearPlaylist(app)
        Storage.clearProcessed(app)
        _state.update { s ->
            s.copy(
                songs = emptyList(),
                doneCount = 0,
                summary = null,
                progressLabel = "Waiting for playlist...",
                statusText = "Ready",
                statusIsError = false,
                dialog = DialogInfo(
                    "History cleared",
                    "The saved playlist and the list of converted songs were reset. " +
                        "MP3 files already in Music/${MusicLibrary.FOLDER_NAME} were not touched."
                )
            )
        }
    }

    fun dismissDialog() = _state.update { s -> s.copy(dialog = null) }
    fun dismissSummary() = _state.update { s -> s.copy(summary = null) }

    private fun showDialog(title: String, message: String) =
        _state.update { s -> s.copy(dialog = DialogInfo(title, message)) }

    private fun fail(e: Exception) =
        _state.update { s ->
            s.copy(
                phase = Phase.IDLE,
                statusText = "An error occurred.",
                statusIsError = true,
                progressLabel = "Waiting for playlist...",
                dialog = DialogInfo("Error", e.message ?: e.toString())
            )
        }

    private fun setStatus(index: Int, status: SongStatus, done: Int? = null, error: String? = null) =
        _state.update { s ->
            val list = s.songs.toMutableList()
            if (index in list.indices) list[index] = list[index].copy(status = status, error = error)
            s.copy(songs = list, doneCount = done ?: s.doneCount)
        }
}
