package io.github.charlesmmorais.ronco.report

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import io.github.charlesmmorais.ronco.obd.Insight
import io.github.charlesmmorais.ronco.obd.Reading
import io.github.charlesmmorais.ronco.obd.VehicleInfo
import io.github.charlesmmorais.ronco.session.DiagnosticSnapshot
import io.github.charlesmmorais.ronco.session.SessionManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Relatório A4 para levar à oficina: códigos explicados, freeze frame, monitores e dados ao vivo. */
object PdfReport {
    private const val W = 595; private const val H = 842; private const val M = 40

    fun build(context: Context, session: SessionManager, info: VehicleInfo?, diag: DiagnosticSnapshot, live: Map<String, Reading>, insights: List<Insight>): File {
        val doc = PdfDocument()
        val title = Paint().apply { textSize = 18f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val h2 = Paint().apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; color = Color.rgb(200, 90, 20); isAntiAlias = true }
        val body = Paint().apply { textSize = 10f; isAntiAlias = true }
        val small = Paint().apply { textSize = 8.5f; color = Color.DKGRAY; isAntiAlias = true }
        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
        var y = M.toFloat()

        fun newPageIfNeeded(need: Float) {
            if (y + need < H - M) return
            doc.finishPage(page); pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create()); y = M.toFloat()
        }
        fun wrap(text: String, p: Paint, indent: Float = 0f) {
            val maxW = W - 2 * M - indent
            var line = ""
            for (word in text.split(' ')) {
                val t = if (line.isEmpty()) word else "$line $word"
                if (p.measureText(t) > maxW && line.isNotEmpty()) {
                    newPageIfNeeded(p.textSize + 4); page.canvas.drawText(line, M + indent, y, p); y += p.textSize + 4; line = word
                } else line = t
            }
            if (line.isNotEmpty()) { newPageIfNeeded(p.textSize + 4); page.canvas.drawText(line, M + indent, y, p); y += p.textSize + 4 }
        }
        fun section(name: String) { y += 8; newPageIfNeeded(40f); page.canvas.drawText(name, M.toFloat(), y, h2); y += 18 }

        val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR"))
        page.canvas.drawText("Relatório de diagnóstico — Ronco", M.toFloat(), y + 10, title); y += 34
        wrap("Gerado em ${fmt.format(Date())} · ${session.profile.displayName}", body)
        info?.let { wrap("VIN: ${it.vin ?: "não informado"} · Protocolo: ${it.protocol} · Adaptador: ${it.elmVersion} · ECUs: ${it.ecus.joinToString()}", small) }
        diag.readAt?.let { wrap("Códigos lidos em ${fmt.format(Date(it))}", small) }

        section("Códigos de falha")
        if (diag.dtcs.isEmpty()) wrap("Nenhum código de falha registrado.", body)
        for (d in diag.dtcs) {
            val i = session.describe(d)
            newPageIfNeeded(60f)
            page.canvas.drawText("${d.code}  ·  ${d.kind.label}  ·  gravidade ${i.severityLabel.lowercase()}  ·  ECU ${d.ecu}", M.toFloat(), y, h2.apply { textSize = 11f }); y += 15
            wrap(i.description, body, 8f)
            if (i.causes.isNotEmpty()) wrap("Causas comuns: ${i.causes.joinToString("; ")}", small, 8f)
            i.brandNote?.let { wrap(it, small, 8f) }
            wrap(i.canDrive, small, 8f)
            y += 4
        }
        h2.textSize = 13f

        diag.freezeFrame?.let { ff ->
            section("Freeze frame (momento em que ${ff.triggerDtc} foi gravado)")
            ff.readings.forEach { wrap("${it.name}: ${"%.1f".format(it.value)} ${it.unit}", body, 8f) }
        }
        diag.monitors?.let { m ->
            section("Monitores de prontidão")
            wrap("Luz de injeção: ${if (m.milOn) "ACESA" else "apagada"} · ${m.dtcCount} código(s) · ${if (m.readyForInspection) "pronto para inspeção" else "monitores incompletos"}", body)
            m.monitors.filter { it.supported }.forEach { wrap("${if (it.complete) "✓" else "✗"} ${it.name} — ${if (it.complete) "completo" else "incompleto"}", body, 8f) }
        }
        if (insights.isNotEmpty()) {
            section("Alertas do app")
            insights.forEach { wrap("${it.severity.label}: ${it.title}. ${it.detail}", body, 8f) }
        }
        if (live.isNotEmpty()) {
            section("Dados ao vivo no momento do relatório")
            live.values.sortedBy { it.name }.forEach { wrap("${it.name}: ${"%.2f".format(it.value)} ${it.unit}", body, 8f) }
        }
        y += 10
        wrap("Este relatório foi gerado a partir das informações OBD2 do veículo e não substitui a avaliação de um profissional.", small)
        doc.finishPage(page)

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val file = File(dir, "ronco-diagnostico-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Relatório de diagnóstico do carro")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Enviar relatório").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
