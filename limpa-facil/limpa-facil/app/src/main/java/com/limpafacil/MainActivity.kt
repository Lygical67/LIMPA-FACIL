package com.limpafacil

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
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

    private class Entry(val file: File?, val text: String, var checked: Boolean, val group: Int)

    private var onHome = true

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun fmt(bytes: Long): String = Formatter.formatFileSize(this, bytes)
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    override fun onResume() {
        super.onResume()
        if (onHome) showHome()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!onHome) showHome() else super.onBackPressed()
    }

    // ---------- helpers de interface ----------

    private fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun tv(s: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun screen(title: String, home: Boolean = false, build: (LinearLayout) -> Unit) {
        onHome = home
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        root.addView(tv(title, 24f, true))
        if (!home) root.addView(btn("← Voltar") { showHome() })
        build(root)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun openIntent(i: Intent) {
        try {
            startActivity(i)
        } catch (e: Exception) {
            toast("Esta tela não existe neste celular.")
        }
    }

    private fun go(action: String) = openIntent(Intent(action))

    private fun appDialog(label: String, pkg: String) {
        AlertDialog.Builder(this)
            .setTitle(label)
            .setItems(arrayOf("Informações (limpar cache, parar)", "Desinstalar")) { _, which ->
                if (which == 0) openIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
                else openIntent(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ---------- dados do aparelho ----------

    private fun batteryIntent() = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    private fun batteryTemp(): Double =
        (batteryIntent()?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0

    private fun batteryLines(): List<String> {
        val b = batteryIntent() ?: return listOf("Bateria indisponível")
        val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
        val volt = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val status = when (b.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "carregando"
            BatteryManager.BATTERY_STATUS_FULL -> "cheia"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "descarregando"
            else -> "normal"
        }
        val health = when (b.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "boa"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "superaquecida"
            BatteryManager.BATTERY_HEALTH_DEAD -> "ruim"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "sobretensão"
            BatteryManager.BATTERY_HEALTH_COLD -> "fria"
            else -> "desconhecida"
        }
        return listOf(
            "Nível: $level% ($status)",
            "Temperatura: ${"%.1f".format(temp)} °C",
            "Tensão: $volt mV",
            "Saúde da bateria: $health"
        )
    }

    private fun memInfo(): ActivityManager.MemoryInfo {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi
    }

    private fun statusText(): String {
        val stat = StatFs(Environment.getDataDirectory().path)
        val mi = memInfo()
        return "Armazenamento livre: ${fmt(stat.availableBytes)} de ${fmt(stat.totalBytes)}\n" +
            "RAM livre: ${fmt(mi.availMem)} de ${fmt(mi.totalMem)}\n" +
            batteryLines()[0]
    }

    // ---------- permissões ----------

    private fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun ensureStorage(): Boolean {
        if (hasStorageAccess()) return true
        toast("Dê a permissão de acesso aos arquivos e toque de novo.")
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                go(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
        return false
    }

    // ---------- tela inicial ----------

    private fun showHome() {
        screen("Limpa Fácil", true) { box ->
            box.addView(tv(statusText()))
            box.addView(btn("Limpeza: inúteis e pastas vazias") { cleanScreen() })
            box.addView(btn("Fotos e arquivos repetidos") { duplicatesScreen() })
            box.addView(btn("Apps pesados") { heavyAppsScreen() })
            box.addView(btn("Verificação de risco e apps suspeitos") { suspiciousScreen() })
            box.addView(btn("Bateria") { batteryScreen() })
            box.addView(btn("Diagnóstico de travamentos") { diagnosticScreen() })
            box.addView(btn("Configurações que gastam RAM") { settingsScreen() })
            val on = Monitor.isOn(this)
            box.addView(
                btn(if (on) "Segundo plano: LIGADO (toque para desligar)" else "Ligar monitoramento em segundo plano") {
                    toggleMonitor(on)
                }
            )
            box.addView(btn("Limpar cache deste app") { clearOwnCache() })
            box.addView(
                tv(
                    "O Android não permite que um app apague o cache ou os dados de outros apps. " +
                        "Este app só mexe nos próprios arquivos e nos arquivos que você marcar.",
                    12f
                )
            )
        }
    }

    private fun toggleMonitor(on: Boolean) {
        if (on) {
            Monitor.stop(this)
            toast("Monitoramento desligado.")
        } else {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
            Monitor.start(this)
            toast("Ligado. O Android roda a verificação a cada 15 minutos ou mais.")
        }
        showHome()
    }

    private fun clearOwnCache() {
        var freed = 0L
        for (d in listOfNotNull(cacheDir, externalCacheDir)) {
            freed += dirSize(d)
            d.listFiles()?.forEach { it.deleteRecursively() }
        }
        toast("Cache deste app limpo: ${fmt(freed)} liberados.")
        showHome()
    }

    private fun dirSize(f: File): Long {
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    // ---------- limpeza de arquivos ----------

    private fun cleanScreen() {
        if (!ensureStorage()) return
        fileScreen("Limpeza", "APKs antigos, arquivos temporários, arquivos grandes e pastas vazias. Arquivos grandes vêm desmarcados.") {
            val root = Environment.getExternalStorageDirectory()
            val out = mutableListOf<Entry>()
            for (j in Scanner.junkFiles(root)) {
                out.add(Entry(j.file, "${j.file.name}\n${j.kind} • ${fmt(j.file.length())}\n${j.file.parent}", j.checked, -1))
            }
            for (d in Scanner.emptyFolders(root)) {
                out.add(Entry(d, "Pasta vazia\n${d.path}", true, -1))
            }
            out
        }
    }

    private fun duplicatesScreen() {
        if (!ensureStorage()) return
        fileScreen("Repetidos", "Arquivos idênticos (fotos, vídeos, documentos). O mais antigo de cada grupo vem marcado para ficar. Sempre sobra uma cópia.") {
            val groups = Scanner.findDuplicates(Environment.getExternalStorageDirectory())
            val out = mutableListOf<Entry>()
            groups.forEachIndexed { gi, g ->
                out.add(Entry(null, "${g.size} cópias • ${fmt(g[0].length())} cada", false, gi))
                g.forEachIndexed { i, f ->
                    val tag = if (i == 0) "  (mais antigo: manter)" else ""
                    out.add(Entry(f, "${f.name}$tag\n${f.parent}", i != 0, gi))
                }
            }
            out
        }
    }

    private fun fileScreen(title: String, intro: String, loader: () -> List<Entry>) {
        screen(title) { box ->
            box.addView(tv(intro, 13f))
            val status = tv("Procurando... pode demorar alguns minutos.")
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val del = btn("Apagar selecionados") { }
            del.isEnabled = false
            box.addView(status)
            box.addView(list)
            box.addView(del)
            thread {
                val entries = try { loader() } catch (e: Exception) { emptyList() }
                runOnUiThread { renderEntries(entries, status, list, del) { fileScreen(title, intro, loader) } }
            }
        }
    }

    private fun renderEntries(entries: List<Entry>, status: TextView, list: LinearLayout, del: Button, retry: () -> Unit) {
        list.removeAllViews()
        val files = entries.filter { it.file != null }
        if (files.isEmpty()) {
            status.text = "Nada encontrado. Seu celular está limpo."
            del.isEnabled = false
            return
        }
        fun refresh() {
            val sel = files.filter { it.checked }
            val size = sel.sumOf { if (it.file!!.isFile) it.file.length() else 0L }
            status.text = "${files.size} itens. Selecionados: ${sel.size} (${fmt(size)})"
            del.isEnabled = sel.isNotEmpty()
        }
        for (e in entries) {
            if (e.file == null) {
                list.addView(tv(e.text, 14f, true).apply { setPadding(0, dp(12), 0, 0) })
                continue
            }
            list.addView(CheckBox(this).apply {
                text = e.text
                textSize = 13f
                isChecked = e.checked
                setOnCheckedChangeListener { _, c ->
                    e.checked = c
                    refresh()
                }
            })
        }
        del.setOnClickListener { confirmDelete(files, retry) }
        refresh()
    }

    private fun confirmDelete(files: List<Entry>, retry: () -> Unit) {
        val groups = files.filter { it.group >= 0 }.groupBy { it.group }
        for ((_, g) in groups) {
            if (g.all { it.checked }) g.first().checked = false
        }
        val sel = files.filter { it.checked }
        if (sel.isEmpty()) return
        val size = sel.sumOf { if (it.file!!.isFile) it.file.length() else 0L }
        AlertDialog.Builder(this)
            .setTitle("Apagar ${sel.size} itens?")
            .setMessage("Isso libera ${fmt(size)} e não dá para desfazer.")
            .setPositiveButton("Apagar") { _, _ ->
                thread {
                    var freed = 0L
                    var n = 0
                    for (e in sel) {
                        val f = e.file!!
                        val len = if (f.isFile) f.length() else 0L
                        if (f.delete()) {
                            freed += len
                            n++
                        }
                    }
                    runOnUiThread {
                        toast("$n itens apagados: ${fmt(freed)} liberados.")
                        retry()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- apps ----------

    private fun heavyAppsScreen() {
        screen("Apps pesados") { box ->
            if (!Scanner.hasUsageAccess(this)) {
                box.addView(tv("Para ver o tamanho real (app + dados + cache) e o tempo de uso, libere o acesso ao uso. Sem isso mostro só o tamanho do APK.", 13f))
                box.addView(btn("Liberar acesso ao uso") { go(Settings.ACTION_USAGE_ACCESS_SETTINGS) })
            }
            val status = tv("Carregando...")
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            box.addView(status)
            box.addView(list)
            thread {
                val apps = Scanner.listApps(this).filter { !it.system }.sortedByDescending { it.size }.take(30)
                val times = Scanner.screenTime(this).toMap()
                runOnUiThread {
                    status.text = "Os 30 maiores apps instalados. Toque para abrir as informações ou desinstalar."
                    for (a in apps) {
                        val min = (times[a.pkg] ?: 0L) / 60000
                        val use = if (times.isEmpty()) "" else " • uso 24h: $min min"
                        list.addView(btn("${a.label}\n${fmt(a.size)}$use") { appDialog(a.label, a.pkg) })
                    }
                }
            }
        }
    }

    private fun suspiciousScreen() {
        screen("Risco e apps suspeitos") { box ->
            box.addView(
                tv(
                    "Isto NÃO é um antivírus. Aqui eu só aponto sinais de risco: apps de fora de lojas conhecidas, " +
                        "permissões sensíveis, acessibilidade ou administrador ativos e apps novos.",
                    13f
                )
            )
            val status = tv("Analisando...")
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            box.addView(status)
            box.addView(list)
            thread {
                val apps = Scanner.listApps(this).filter { !it.system }
                val week = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
                val risky = apps.filter { it.score >= 2 }.sortedByDescending { it.score }
                val recent = apps.filter { it.installedAt >= week && it.score < 2 }.sortedByDescending { it.installedAt }
                runOnUiThread {
                    status.text = "${risky.size} com sinais de risco. ${recent.size} instalados nos últimos 7 dias."
                    list.addView(tv("Com sinais de risco", 16f, true))
                    for (a in risky) {
                        list.addView(btn("${a.label}\n${a.reasons.joinToString("; ")}") { appDialog(a.label, a.pkg) })
                    }
                    list.addView(tv("Instalados nos últimos 7 dias", 16f, true))
                    for (a in recent) {
                        list.addView(btn(a.label) { appDialog(a.label, a.pkg) })
                    }
                }
            }
        }
    }

    // ---------- bateria ----------

    private fun batteryScreen() {
        screen("Bateria") { box ->
            for (l in batteryLines()) box.addView(tv(l))
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            box.addView(tv("Economia de bateria: ${if (pm.isPowerSaveMode) "ligada" else "desligada"}"))
            box.addView(btn("Uso de bateria por app (sistema)") { go(Intent.ACTION_POWER_USAGE_SUMMARY) })
            box.addView(btn("Modo economia de bateria") { go(Settings.ACTION_BATTERY_SAVER_SETTINGS) })
            box.addView(btn("Otimização de bateria dos apps") { go(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) })
            box.addView(tv("Apps que mais ficaram na tela nas últimas 24h", 16f, true))
            val times = Scanner.screenTime(this).take(10)
            if (times.isEmpty()) {
                box.addView(tv("Libere o acesso ao uso para ver isto.", 13f))
                box.addView(btn("Liberar acesso ao uso") { go(Settings.ACTION_USAGE_ACCESS_SETTINGS) })
            } else {
                for ((p, t) in times) box.addView(tv("${Scanner.labelOf(this, p)}: ${t / 60000} min", 14f))
            }
            box.addView(tv("O Android não informa a porcentagem de bateria gasta por cada app a outros apps.", 12f))
        }
    }

    // ---------- diagnóstico ----------

    private fun diagnosticScreen() {
        screen("Diagnóstico de travamentos") { box ->
            val checks = mutableListOf<Pair<Boolean, String>>()

            val stat = StatFs(Environment.getDataDirectory().path)
            val freePct = stat.availableBytes * 100 / stat.totalBytes
            checks.add(Pair(freePct >= 10, "Armazenamento livre: $freePct%" + if (freePct < 10) " (pouco espaço deixa o celular lento)" else ""))

            val mi = memInfo()
            val ramPct = mi.availMem * 100 / mi.totalMem
            checks.add(Pair(!mi.lowMemory && ramPct >= 15, "RAM livre: $ramPct%" + if (mi.lowMemory || ramPct < 15) " (pouca memória)" else ""))

            val t = batteryTemp()
            checks.add(Pair(t < 40.0, "Temperatura da bateria: ${"%.1f".format(t)} °C" + if (t >= 40.0) " (quente demais, o celular reduz a velocidade)" else ""))

            if (Build.VERSION.SDK_INT >= 29) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val th = pm.currentThermalStatus
                checks.add(Pair(th < PowerManager.THERMAL_STATUS_MODERATE, "Estado térmico do aparelho: nível $th" + if (th >= PowerManager.THERMAL_STATUS_MODERATE) " (esquentando)" else ""))
            }

            val anim = try { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) } catch (e: Exception) { 1f }
            checks.add(Pair(anim <= 1f, "Velocidade das animações: ${anim}x" + if (anim > 1f) " (animações lentas)" else ""))

            val sync = ContentResolver.getMasterSyncAutomatically()
            checks.add(Pair(!sync, "Sincronização automática: ${if (sync) "ligada (gasta RAM e bateria em segundo plano)" else "desligada"}"))

            for ((ok, text) in checks) box.addView(tv((if (ok) "✔ " else "⚠ ") + text, 14f))

            val bad = checks.count { !it.first }
            box.addView(tv(if (bad == 0) "Nada fora do normal." else "$bad ponto(s) de atenção acima.", 16f, true))
            box.addView(tv("Limite do Android: um app não consegue ver travamentos ou erros de outros apps, só do próprio aparelho como acima.", 12f))
            box.addView(btn("Apps pesados") { heavyAppsScreen() })
            box.addView(btn("Configurações que gastam RAM") { settingsScreen() })
        }
    }

    // ---------- configurações ----------

    private fun settingsScreen() {
        screen("Configurações que gastam RAM") { box ->
            val sync = ContentResolver.getMasterSyncAutomatically()
            box.addView(tv("Sincronização automática: ${if (sync) "ligada" else "desligada"}"))
            box.addView(
                btn(if (sync) "Desligar sincronização automática" else "Ligar sincronização automática") {
                    try {
                        ContentResolver.setMasterSyncAutomatically(!sync)
                    } catch (e: Exception) {
                        toast("Não foi possível mudar.")
                    }
                    settingsScreen()
                }
            )
            val anim = try { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) } catch (e: Exception) { 1f }
            box.addView(tv("Animações: ${anim}x. Em Opções do desenvolvedor, reduza para 0,5x ou desligue.", 14f))
            box.addView(btn("Opções do desenvolvedor") { go(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) })
            box.addView(tv("Atalhos (o Android não deixa apps desligarem isto sozinhos):", 14f, true))
            box.addView(btn("Localização / GPS") { go(Settings.ACTION_LOCATION_SOURCE_SETTINGS) })
            box.addView(btn("Bluetooth") { go(Settings.ACTION_BLUETOOTH_SETTINGS) })
            box.addView(btn("Wi-Fi") { go(Settings.ACTION_WIFI_SETTINGS) })
            box.addView(btn("Uso de dados / economia de dados") { go(Settings.ACTION_DATA_USAGE_SETTINGS) })
            box.addView(btn("Lista de apps (parar ou desativar)") { go(Settings.ACTION_APPLICATION_SETTINGS) })
            box.addView(btn("Armazenamento e cache por app") { go(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) })
            box.addView(tv("Apps que prometem \"liberar RAM\" fechando tudo costumam piorar: o Android já gerencia a memória sozinho.", 12f))
        }
    }
}
