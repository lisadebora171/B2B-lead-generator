package com.example.engine

import com.example.data.ALL_TABLE_COLUMNS
import com.example.data.BusinessRecord
import com.example.data.ExportResultInfo
import com.example.data.TableColumnDef
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure Kotlin Multi-Format Export Engine (XLSX, CSV, TXT, JSON).
 *
 * Generates 100% spec-compliant Microsoft Excel OOXML (.xlsx) workbooks
 * directly via ZipOutputStream with:
 * - Styled dark navy header row (bold white text)
 * - Alternating subtle zebra row striping & thin slate borders
 * - Auto-calculated column widths
 * - Frozen top header row & auto-filter across all columns
 * - Zero heavy Apache POI dependency bloat (~18 MB saved from APK!)
 */
object ExportEngine {

    private val colByKey = ALL_TABLE_COLUMNS.associateBy { it.key }

    fun exportToStream(
        output: OutputStream,
        records: List<BusinessRecord>,
        format: String,
        selectedColumnKeys: List<String>
    ): ExportResultInfo {
        val cols = selectedColumnKeys.mapNotNull { colByKey[it] }.ifEmpty { ALL_TABLE_COLUMNS }
        val fmt = format.trim().uppercase()
        val counting = CountingOutputStream(output)

        when (fmt) {
            "XLSX" -> writeXlsx(counting, records, cols)
            "CSV" -> writeCsv(counting, records, cols)
            "TXT" -> writeTxt(counting, records, cols)
            "JSON" -> writeJson(counting, records, cols)
            else -> throw IllegalArgumentException("Unsupported export format: $format")
        }
        counting.flush()

        return ExportResultInfo(
            format = fmt,
            recordCount = records.size,
            columnCount = cols.size,
            fileSizeBytes = counting.bytesWritten
        )
    }

    private fun writeCsv(out: OutputStream, records: List<BusinessRecord>, cols: List<TableColumnDef>) {
        // UTF-8 BOM for seamless Excel opening
        out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        val w = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        w.write(cols.joinToString(",") { csvEscape(it.label) })
        w.write("\r\n")
        for (rec in records) {
            w.write(cols.joinToString(",") { csvEscape(rec.valueForColumn(it.key)) })
            w.write("\r\n")
        }
        w.flush()
    }

    private fun csvEscape(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        val escaped = value.replace("\"", "\"\"")
        return if (needsQuotes) "\"$escaped\"" else escaped
    }

    private fun writeTxt(out: OutputStream, records: List<BusinessRecord>, cols: List<TableColumnDef>) {
        val w = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        w.write("B2B DATA COLLECTOR PRO — EXPORT REPORT\n")
        w.write("Generated: ${utcNowIso()} | Total Records: ${records.size}\n")
        w.write("=".repeat(64) + "\n\n")
        records.forEachIndexed { idx, rec ->
            w.write("[${idx + 1}] ${rec.valueForColumn("business_name")}\n")
            for (col in cols) {
                if (col.key == "business_name") continue
                w.write("  ${col.label}: ${rec.valueForColumn(col.key)}\n")
            }
            w.write("-".repeat(48) + "\n")
        }
        w.flush()
    }

    private fun writeJson(out: OutputStream, records: List<BusinessRecord>, cols: List<TableColumnDef>) {
        val root = JSONObject().apply {
            put("application", "B2B Data Collector Pro")
            put("exported_at", utcNowIso())
            put("record_count", records.size)
            put("columns", JSONArray().apply { cols.forEach { put(it.label) } })
            put(
                "records",
                JSONArray().apply {
                    for (rec in records) {
                        val obj = JSONObject()
                        for (col in cols) obj.put(col.key, rec.valueForColumn(col.key))
                        obj.put("quality_score", rec.qualityScore)
                        obj.put("extraction_timestamp", rec.extractionTimestamp)
                        obj.put(
                            "provenance",
                            runCatching { JSONObject(rec.provenanceJson) }.getOrElse { JSONObject() }
                        )
                        put(obj)
                    }
                }
            )
        }
        val w = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        w.write(root.toString(2))
        w.flush()
    }

    private fun writeXlsx(out: OutputStream, records: List<BusinessRecord>, cols: List<TableColumnDef>) {
        val zos = ZipOutputStream(out)

        fun addEntry(name: String, content: String) {
            zos.putNextEntry(ZipEntry(name))
            zos.write(content.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        addEntry(
            "[Content_Types].xml",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""
        )

        addEntry(
            "_rels/.rels",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""
        )

        addEntry(
            "xl/workbook.xml",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="B2B Collected Data" sheetId="1" r:id="rId1"/>
  </sheets>
</workbook>"""
        )

        addEntry(
            "xl/_rels/workbook.xml.rels",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""
        )

        // Styles: 0=default, 1=header(navy bold white), 2=body white, 3=body zebra slate
        addEntry(
            "xl/styles.xml",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="10"/><color rgb="FF0F172A"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
  </fonts>
  <fills count="4">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF0F172A"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFF1F5F9"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color rgb="FFCBD5E1"/></left>
      <right style="thin"><color rgb="FFCBD5E1"/></right>
      <top style="thin"><color rgb="FFCBD5E1"/></top>
      <bottom style="thin"><color rgb="FFCBD5E1"/></bottom>
      <diagonal/>
    </border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="4">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center"/></xf>
    <xf numFmtId="0" fontId="0" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center"/></xf>
  </cellXfs>
</styleSheet>"""
        )

        // Compute column widths safely
        val widths = IntArray(cols.size) { i -> cols[i].label.length + 5 }
        for (rec in records) {
            cols.forEachIndexed { idx, col ->
                val len = rec.valueForColumn(col.key).length + 3
                if (len > widths[idx]) widths[idx] = minOf(48, len)
            }
        }

        val lastColLetter = colIndexToLetter(cols.size)
        val lastRowNum = maxOf(1, records.size + 1)

        zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
        val w = BufferedWriter(OutputStreamWriter(zos, Charsets.UTF_8))
        w.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        w.write("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        w.write("""<sheetViews><sheetView tabSelected="1" workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
        w.write("<cols>")
        widths.forEachIndexed { idx, width ->
            val colNum = idx + 1
            val finalW = maxOf(14, width)
            w.write("""<col min="$colNum" max="$colNum" width="$finalW" customWidth="1"/>""")
        }
        w.write("</cols><sheetData>")

        // Header row (style 1)
        w.write("""<row r="1" ht="24" customHeight="1">""")
        cols.forEachIndexed { cIdx, col ->
            val ref = "${colIndexToLetter(cIdx + 1)}1"
            w.write("""<c r="$ref" t="inlineStr" s="1"><is><t>${xmlEscape(col.label)}</t></is></c>""")
        }
        w.write("</row>")

        // Data rows (style 2 white / style 3 zebra)
        records.forEachIndexed { rIdx, rec ->
            val rowNum = rIdx + 2
            val styleIdx = if (rowNum % 2 == 1) 3 else 2
            w.write("""<row r="$rowNum">""")
            cols.forEachIndexed { cIdx, col ->
                val ref = "${colIndexToLetter(cIdx + 1)}$rowNum"
                val text = xmlEscape(rec.valueForColumn(col.key))
                w.write("""<c r="$ref" t="inlineStr" s="$styleIdx"><is><t>$text</t></is></c>""")
            }
            w.write("</row>")
        }

        w.write("</sheetData>")
        w.write("""<autoFilter ref="A1:$lastColLetter$lastRowNum"/>""")
        w.write("</worksheet>")
        w.flush()
        zos.closeEntry()
        zos.finish()
    }

    private fun colIndexToLetter(oneBased: Int): String {
        var n = oneBased
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    private fun xmlEscape(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                '\t', '\n', '\r' -> sb.append(' ')
                else -> if (ch.code >= 0x20) sb.append(ch)
            }
        }
        return sb.toString()
    }

    private class CountingOutputStream(private val target: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            target.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            target.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = target.flush()
    }
}
