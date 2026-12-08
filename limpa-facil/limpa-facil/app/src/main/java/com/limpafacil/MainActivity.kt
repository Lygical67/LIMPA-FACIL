package com.limpafacil

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private class Item(val file: File, val kind: String, var checked: Boolean)

    private lateinit var infoText: TextView
    private lateinit var totalText: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var deleteBtn: Button
    private val items = mutableListOf<Item>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun fmt(bytes: Long): String = Formatter.formatFileSize(this, bytes)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "Limpa Fácil"
            textSize = 26f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        infoText = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(8), 0, dp(12))
        }
        root.addView(infoText)

        root.addView(btn("Limpar cache do app") { clearOwnCache() })
        root.addView(btn("Procurar arquivos inúteis") { startScan() })

        totalText = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(12), 0, dp(4))
        }
        root.addView(totalText)

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)

        deleteBtn = btn("Apagar selecionados") { confirmDelete() }
        deleteBtn.isEnabled = false
        root.addView(deleteBtn)

        root.addView(TextView(this).apply {
            text = "Atalhos do Android"
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(24), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "O Android não deixa um app limpar o cache dos outros apps sozinho. " +
                "Abra o armazenamento, toque no app e em \"Limpar cache\"."
            textSize = 13f
            setPadding(0, 0, 0, dp(8))
        })
        root.addView(btn("Armazenamento e cache por app") { openSettings(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) })
        root.addView(btn("Lista de apps (parar / desativar)") { openSettings(Settings.ACTION_APPLICATION_SETTINGS) })
        root.addView(btn("Otimização de bateria") { openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) })
        root.addView(btn("Opções do desenvolvedor (animações)") { openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        updateInfo()
    }

    private fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun updateInfo() {
        val stat = StatFs(Environment.getDataDirectory().path)
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        infoText.text = "Armazenamento livre: ${fmt(stat.availableBytes)} de ${fmt(stat.totalBytes)}\n" +
            "RAM livre: ${fmt(mi.availMem)} de ${fmt(mi.totalMem)}"
    }

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (e: Exception) {
            toast("Esta tela não existe neste celular.")
        }
    }

    private fun dirSize(f: File): Long {
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    private fun clearOwnCache() {
        var freed = 0L
        val dirs = listOfNotNull(cacheDir, externalCacheDir)
        for (d in dirs) {
            freed += dirSize(d)
            d.listFiles()?.forEach { it.deleteRecursively() }
        }
        toast("Cache do app limpo: ${fmt(freed)} liberados.")
        updateInfo()
    }

    private fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                openSettings(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            }
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                1
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (hasStorageAccess()) startScan()
    }

    private fun startScan() {
        if (!hasStorageAccess()) {
            toast("Dê a permissão de acesso aos arquivos e toque em \"Procurar\" de novo.")
            requestStorageAccess()
            return
        }
        totalText.text = "Procurando..."
        listBox.removeAllViews()
        deleteBtn.isEnabled = false
        thread {
            val found = scanFiles()
            runOnUiThread { showResults(found) }
        }
    }

    private fun scanFiles(): List<Item> {
        val root = Environment.getExternalStorageDirectory()
        val result = mutableListOf<Item>()
        val tempExt = setOf("tmp", "temp", "log", "bak", "cache", "crdownload", "part")
        try {
            root.walkTopDown()
                .onEnter { !(it.parentFile == root && it.name == "Android") }
                .onFail { _, _ -> }
                .filter { it.isFile }
                .forEach { f ->
                    val ext = f.extension.lowercase()
                    when {
                        ext == "apk" -> result.add(Item(f, "APK antigo", true))
                        ext in tempExt || f.name.startsWith(".thumbdata") ->
                            result.add(Item(f, "Temporário", true))
                        f.length() >= 100L * 1024 * 1024 -> result.add(Item(f, "Arquivo grande", false))
                    }
                }
        } catch (e: Exception) {
            // ignora pastas que não puderam ser lidas
        }
        return result.sortedByDescending { it.file.length() }.take(200)
    }

    private fun showResults(found: List<Item>) {
        items.clear()
        items.addAll(found)
        listBox.removeAllViews()
        if (items.isEmpty()) {
            totalText.text = "Nada encontrado. Seu celular está limpo."
            deleteBtn.isEnabled = false
            return
        }
        for (item in items) {
            listBox.addView(CheckBox(this).apply {
                text = "${item.file.name}\n${item.kind} • ${fmt(item.file.length())}\n${item.file.parent}"
                textSize = 13f
                isChecked = item.checked
                setOnCheckedChangeListener { _, c ->
                    item.checked = c
                    updateTotal()
                }
            })
        }
        updateTotal()
    }

    private fun selected() = items.filter { it.checked }

    private fun updateTotal() {
        val sel = selected()
        val size = sel.sumOf { it.file.length() }
        totalText.text = "${items.size} arquivos encontrados. Selecionados: ${sel.size} (${fmt(size)})\n" +
            "Arquivos grandes vêm desmarcados: confira antes de marcar."
        deleteBtn.isEnabled = sel.isNotEmpty()
    }

    private fun confirmDelete() {
        val sel = selected()
        if (sel.isEmpty()) return
        val size = sel.sumOf { it.file.length() }
        AlertDialog.Builder(this)
            .setTitle("Apagar ${sel.size} arquivos?")
            .setMessage("Isso libera ${fmt(size)} e não dá para desfazer.")
            .setPositiveButton("Apagar") { _, _ ->
                var freed = 0L
                var count = 0
                for (it in sel) {
                    val len = it.file.length()
                    if (it.file.delete()) {
                        freed += len
                        count++
                    }
                }
                toast("$count arquivos apagados: ${fmt(freed)} liberados.")
                startScan()
                updateInfo()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
