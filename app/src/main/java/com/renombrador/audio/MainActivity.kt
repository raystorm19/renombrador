package com.renombrador.audio

import android.app.Activity
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer

class MainActivity : Activity() {
    private class Item(val file: File, val query: String, var newName: String? = null, var sure: Boolean = false)

    private val idRegex = Regex("^[A-Za-z0-9_-]{11}$")
    private val exts = setOf("m4a", "mp3", "opus", "webm", "ogg", "aac", "wav", "flac")
    private val items = mutableListOf<Item>()
    private val boxes = mutableListOf<CheckBox>()
    private var mode = 1
    private lateinit var status: TextView
    private lateinit var listBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32) }
        val b1 = Button(this).apply { text = "1A. Buscar archivos con ID (YouTube)" }
        val b2 = Button(this).apply { text = "1B. Buscar canciones sin artista" }
        val b3 = Button(this).apply { text = "2. Buscar nombres en internet" }
        val b4 = Button(this).apply { text = "3. Renombrar las marcadas" }
        status = TextView(this).apply { text = "Listo."; setPadding(0, 16, 0, 16) }
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(b1); root.addView(b2); root.addView(b3); root.addView(b4); root.addView(status)
        root.addView(ScrollView(this).apply { addView(listBox) })
        setContentView(root)
        b1.setOnClickListener { scan(1) }
        b2.setOnClickListener { scan(2) }
        b3.setOnClickListener { fetchNames() }
        b4.setOnClickListener { renameAll() }
    }

    private fun hasAccess(): Boolean {
        if (Build.VERSION.SDK_INT >= 30) {
            if (Environment.isExternalStorageManager()) return true
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            status.text = "Activa \"Permitir acceso a todos los archivos\" y vuelve a tocar el botón."
            return false
        }
        requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        return checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun matches(m: Int, f: File): Boolean {
        val n = f.nameWithoutExtension
        return if (m == 1) idRegex.matches(n)
        else f.extension.lowercase() == "m4a" && !n.contains(" - ") && !idRegex.matches(n)
    }

    private fun scan(m: Int) {
        if (!hasAccess()) return
        mode = m
        status.text = "Buscando archivos..."
        Thread {
            val found = Environment.getExternalStorageDirectory().walkTopDown()
                .onEnter { it.name != "Android" && !it.name.startsWith(".") }
                .filter { f -> f.isFile && f.extension.lowercase() in exts && matches(m, f) }
                .map { Item(it, it.nameWithoutExtension) }.toList()
            items.clear(); items.addAll(found)
            runOnUiThread { status.text = "Encontrados: ${items.size}. Ahora toca \"2. Buscar nombres en internet\"."; render() }
        }.start()
    }

    private fun fetchNames() {
        if (items.isEmpty()) { status.text = "Primero busca archivos (1A o 1B)."; return }
        val m = mode
        Thread {
            for ((i, item) in items.withIndex()) {
                runOnUiThread { status.text = "Buscando ${i + 1}/${items.size}..." }
                try {
                    if (m == 1) {
                        item.newName = lookup(item.query); item.sure = item.newName != null
                    } else {
                        val r = findArtist(item.file)
                        if (r != null) { item.newName = r.first; item.sure = r.second }
                    }
                } catch (e: Exception) { }
            }
            runOnUiThread {
                status.text = "Con nombre: ${items.count { it.newName != null }}/${items.size}. Revisa las casillas y toca Renombrar."
                render()
            }
        }.start()
    }

    private fun lookup(id: String): String? {
        val u = URL("https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=$id")
        val c = u.openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 10000
        if (c.responseCode != 200) return null
        val json = JSONObject(c.inputStream.bufferedReader().readText())
        val title = json.optString("title")
        if (title.isBlank()) return null
        val t = title
            .replace(Regex("(?i)[\\(\\[][^\\)\\]]*(official|video|audio|lyrics|letra|visualizer|4k|hd)[^\\)\\]]*[\\)\\]]"), "")
            .replace(Regex("\\s+"), " ").trim()
        if (t.contains(" - ")) return t
        val artist = json.optString("author_name")
            .replace(Regex("(?i)\\s*-\\s*topic$"), "")
            .replace(Regex("(?i)\\s*vevo$"), "")
            .trim()
        return if (artist.isBlank()) t else "$artist - $t"
    }

    private fun norm(s: String) =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim()

    private fun httpGet(url: String): String? {
        for (attempt in 0..1) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 10000
            if (c.responseCode == 200) return c.inputStream.bufferedReader().readText()
            Thread.sleep(6000)
        }
        return null
    }

    // Devuelve (nuevo nombre, ¿coincidencia exacta?)
    private fun findArtist(f: File): Pair<String, Boolean>? {
        val title = f.nameWithoutExtension
        try {
            val r = MediaMetadataRetriever()
            r.setDataSource(f.absolutePath)
            val a = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            r.release()
            if (!a.isNullOrBlank()) return Pair("$a - $title", true)
        } catch (e: Exception) { }
        val term = title.replace(Regex("\\s*\\(\\d+\\)$"), "")
        val url = "https://itunes.apple.com/search?media=music&entity=song&limit=5&term=" + URLEncoder.encode(term, "UTF-8")
        val text = httpGet(url)
        Thread.sleep(2500)
        if (text == null) return null
        val arr = JSONObject(text).optJSONArray("results") ?: return null
        if (arr.length() == 0) return null
        var pick = 0
        var exact = false
        for (i in 0 until arr.length()) {
            if (norm(arr.getJSONObject(i).optString("trackName")) == norm(term)) { pick = i; exact = true; break }
        }
        val artist = arr.getJSONObject(pick).optString("artistName")
        if (artist.isBlank()) return null
        return Pair("$artist - $title", exact)
    }

    private fun clean(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().take(120)

    private fun renameAll() {
        var ok = 0
        val paths = mutableListOf<String>()
        for ((i, item) in items.withIndex()) {
            if (i >= boxes.size || !boxes[i].isChecked) continue
            val t = item.newName?.let { x -> clean(x) }
            if (t.isNullOrBlank()) continue
            val dir = item.file.parentFile ?: continue
            var dest = File(dir, "$t.${item.file.extension}")
            var n = 2
            while (dest.exists()) { dest = File(dir, "$t ($n).${item.file.extension}"); n++ }
            val old = item.file.absolutePath
            if (item.file.renameTo(dest)) { ok++; paths.add(dest.absolutePath); paths.add(old) }
        }
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(this, paths.toTypedArray(), null, null)
        status.text = "Renombrados: $ok"
        items.clear(); render()
    }

    private fun render() {
        listBox.removeAllViews()
        boxes.clear()
        for (item in items) {
            val cb = CheckBox(this).apply {
                text = "${item.file.name}\n→ ${item.newName ?: "(sin resultado)"}"
                isChecked = item.newName != null && item.sure
                isEnabled = item.newName != null
            }
            boxes.add(cb)
            listBox.addView(cb)
        }
    }
}
