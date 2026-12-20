package com.renombrador.audio

import android.app.Activity
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private class Item(val file: File, val id: String, var title: String? = null)

    private val idRegex = Regex("^[A-Za-z0-9_-]{11}$")
    private val exts = setOf("m4a", "mp3", "opus", "webm", "ogg", "aac", "wav", "flac")
    private val items = mutableListOf<Item>()
    private lateinit var status: TextView
    private lateinit var listView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 48, 32, 32) }
        val b1 = Button(this).apply { text = "1. Buscar archivos" }
        val b2 = Button(this).apply { text = "2. Buscar nombres en internet" }
        val b3 = Button(this).apply { text = "3. Renombrar" }
        status = TextView(this).apply { text = "Listo."; setPadding(0, 16, 0, 16) }
        listView = TextView(this)
        root.addView(b1); root.addView(b2); root.addView(b3); root.addView(status)
        root.addView(ScrollView(this).apply { addView(listView) })
        setContentView(root)
        b1.setOnClickListener { scan() }
        b2.setOnClickListener { fetchTitles() }
        b3.setOnClickListener { renameAll() }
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

    private fun scan() {
        if (!hasAccess()) return
        status.text = "Buscando archivos..."
        Thread {
            val found = Environment.getExternalStorageDirectory().walkTopDown()
                .onEnter { it.name != "Android" && !it.name.startsWith(".") }
                .filter { it.isFile && it.extension.lowercase() in exts && idRegex.matches(it.nameWithoutExtension) }
                .map { Item(it, it.nameWithoutExtension) }.toList()
            items.clear(); items.addAll(found)
            runOnUiThread { status.text = "Encontrados: ${items.size}"; show() }
        }.start()
    }

    private fun fetchTitles() {
        if (items.isEmpty()) { status.text = "Primero busca archivos."; return }
        Thread {
            items.forEachIndexed { i, it ->
                runOnUiThread { status.text = "Buscando ${i + 1}/${items.size}..." }
                it.title = try { lookup(it.id) } catch (e: Exception) { null }
            }
            runOnUiThread { status.text = "Nombres encontrados: ${items.count { it.title != null }}/${items.size}. Revisa y toca Renombrar."; show() }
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

    private fun clean(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().take(120)

    private fun renameAll() {
        var ok = 0
        val paths = mutableListOf<String>()
        for (it in items) {
            val t = it.title?.let { x -> clean(x) }
            if (t.isNullOrBlank()) continue
            val dir = it.file.parentFile ?: continue
            var dest = File(dir, "$t.${it.file.extension}")
            var n = 2
            while (dest.exists()) { dest = File(dir, "$t ($n).${it.file.extension}"); n++ }
            if (it.file.renameTo(dest)) { ok++; paths.add(dest.absolutePath); paths.add(it.file.absolutePath) }
        }
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(this, paths.toTypedArray(), null, null)
        status.text = "Renombrados: $ok"
        items.clear(); show()
    }

    private fun show() {
        listView.text = items.joinToString("\n\n") { "${it.file.name}\n→ ${it.title ?: "(sin nombre aún)"}" }
    }
}
