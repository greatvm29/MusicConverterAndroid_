package com.musicconverter.app

import android.content.Context
import android.net.Uri
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Wraps yt-dlp + FFmpeg (bundled via youtubedl-android).
 *
 *  - extractPlaylist()  ==  playlist.py   (extract_playlist)
 *  - downloadMp3()      ==  website.py    (submit_song)
 */
object Engine {

    private const val TAG = "Engine"
    private const val PREFS = "engine"
    private const val KEY_LAST_UPDATE = "last_update"
    private const val UPDATE_INTERVAL_MS = 24L * 60 * 60 * 1000

    private val mutex = Mutex()
    @Volatile private var ready = false

    /** Initialise yt-dlp/Python/FFmpeg (first run unpacks them, which takes a few seconds). */
    suspend fun ensureReady(context: Context) {
        if (ready) return
        mutex.withLock {
            if (!ready) {
                val app = context.applicationContext
                withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().init(app)
                    FFmpeg.getInstance().init(app)
                    autoUpdateIfStale(app)
                }
                ready = true
            }
        }
    }

    /** YouTube changes often; keep yt-dlp fresh. Best effort, at most once a day. */
    private fun autoUpdateIfStale(app: Context) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_UPDATE, 0L)
        if (System.currentTimeMillis() - last < UPDATE_INTERVAL_MS) return
        try {
            YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
            prefs.edit().putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply()
        } catch (e: Exception) {
            Log.w(TAG, "yt-dlp auto-update failed (continuing with bundled version)", e)
        }
    }

    /** Manual "Update yt-dlp" action. Returns a human readable result. */
    suspend fun updateNow(context: Context): String {
        ensureReady(context)
        val app = context.applicationContext
        return withContext(Dispatchers.IO) {
            val status = YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply()
            "yt-dlp update result: $status"
        }
    }

    fun cancelProcess(processId: String) {
        try {
            YoutubeDL.getInstance().destroyProcessById(processId)
        } catch (e: Exception) {
            Log.w(TAG, "Could not destroy process $processId", e)
        }
    }

    // ---------------------------------------------------------------------
    // playlist.py
    // ---------------------------------------------------------------------

    suspend fun extractPlaylist(url: String, processId: String): List<Song> =
        withContext(Dispatchers.IO) {
            val request = YoutubeDLRequest(url).apply {
                addOption("--flat-playlist")
                addOption("--dump-json")      // one JSON object per line, one line per entry
                addOption("--ignore-errors")
                addOption("--no-warnings")
            }

            val response = YoutubeDL.getInstance().execute(request, processId)

            val songs = mutableListOf<Song>()
            val seenIds = HashSet<String>()

            response.out.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("{") }
                .forEach { line ->
                    val entry = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach

                    val id = entry.str("id") ?: return@forEach
                    val title = entry.str("title") ?: "Unknown"
                    if (title == "[Private video]" || title == "[Deleted video]") return@forEach

                    val artist = (entry.str("artist")
                        ?: entry.str("channel")
                        ?: entry.str("uploader")
                        ?: "Unknown").removeSuffix(" - Topic")

                    if (seenIds.add(id)) {
                        songs.add(Song(title, artist, "https://www.youtube.com/watch?v=$id"))
                    }
                }

            songs
        }

    // ---------------------------------------------------------------------
    // website.py
    // ---------------------------------------------------------------------

    /**
     * Downloads the best audio stream and converts it to a 192k MP3 in the app's
     * scratch folder. Returns the resulting file.
     */
    suspend fun downloadMp3(
        context: Context,
        song: Song,
        processId: String,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = Storage.workDir(context)
        val id = videoId(song.url)
        val output = File(dir, "$id.mp3")
        if (output.exists()) output.delete()

        val request = YoutubeDLRequest(song.url).apply {
            addOption("-f", "bestaudio/best")
            addOption("-x")
            addOption("--audio-format", "mp3")
            addOption("--audio-quality", "192K")
            addOption("--no-playlist")
            addOption("-o", File(dir, "$id.%(ext)s").absolutePath)
        }

        YoutubeDL.getInstance().execute(request, processId) { progress, _, _ ->
            onProgress(progress.coerceIn(0f, 100f))
        }

        if (!output.isFile) throw IllegalStateException("MP3 not created: $id")
        output
    }

    private fun videoId(url: String): String =
        Uri.parse(url).getQueryParameter("v")
            ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "song" }

    /** JSON null / missing / blank -> null (org.json would otherwise give "null"). */
    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() }
}
