package com.musicconverter.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Replaces playlist.csv / processed.csv from the desktop app.
 * Files live in the app's private storage.
 */
object Storage {

    private fun playlistFile(context: Context) = File(context.filesDir, "playlist.json")
    private fun processedFile(context: Context) = File(context.filesDir, "processed.jsonl")

    /** Scratch folder for in-progress downloads (cleared before every conversion run). */
    fun workDir(context: Context): File =
        File(context.cacheDir, "downloads").apply { mkdirs() }

    fun clearWorkDir(context: Context) {
        workDir(context).listFiles()?.forEach { it.delete() }
    }

    // ---- playlist (was playlist.csv) -------------------------------------

    fun savePlaylist(context: Context, songs: List<Song>) {
        val array = JSONArray()
        songs.forEach { song ->
            array.put(
                JSONObject()
                    .put("title", song.title)
                    .put("artist", song.artist)
                    .put("url", song.url)
            )
        }
        playlistFile(context).writeText(array.toString(), Charsets.UTF_8)
    }

    fun loadPlaylist(context: Context): List<Song> {
        val file = playlistFile(context)
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val url = obj.optString("url")
                if (url.isBlank()) null
                else Song(
                    title = obj.optString("title", "Unknown"),
                    artist = obj.optString("artist", "Unknown"),
                    url = url
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun clearPlaylist(context: Context) {
        playlistFile(context).delete()
    }

    // ---- processed history (was processed.csv) ----------------------------

    fun loadProcessed(context: Context): Set<String> {
        val file = processedFile(context)
        if (!file.exists()) return emptySet()
        val urls = HashSet<String>()
        file.forEachLine(Charsets.UTF_8) { line ->
            if (line.isNotBlank()) {
                try {
                    val url = JSONObject(line).optString("url")
                    if (url.isNotBlank()) urls.add(url)
                } catch (e: Exception) {
                    // ignore a corrupt line
                }
            }
        }
        return urls
    }

    fun markProcessed(context: Context, song: Song) {
        val line = JSONObject()
            .put("title", song.title)
            .put("artist", song.artist)
            .put("url", song.url)
            .toString()
        processedFile(context).appendText(line + "\n", Charsets.UTF_8)
    }

    fun clearProcessed(context: Context) {
        processedFile(context).delete()
    }
}
