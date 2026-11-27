package cord.kasane.music.diagnostics

import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds `diagnostics-<epochMs>.zip`: `manifest.json`, every file under `logs/` and
 * `crashes/` (`.json` pending and `.sent`), plus `settings-redacted.json` when a settings
 * file is supplied. All text content passes through [Redactor]; non-text artifacts are
 * never included (logs/crashes/settings are text by construction).
 */
object DiagnosticsBundle {
    private val json = Json { prettyPrint = true }

    fun export(
        dest: File,
        info: DiagnosticsInfo,
        logsDir: File,
        crashesDir: File,
        settingsFile: File? = null,
    ): File {
        val entries = mutableListOf<String>()
        dest.parentFile?.mkdirs()
        ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            fun putText(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(Redactor.redact(text).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                entries += name
            }
            fun putFile(prefix: String, f: File) {
                if (f.isFile) putText("$prefix/${f.name}", f.readText())
            }

            logsDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }
                ?.sortedBy { it.name }?.forEach { putFile("logs", it) }
            crashesDir.listFiles { f -> f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".sent")) }
                ?.sortedBy { it.name }?.forEach { putFile("crashes", it) }
            settingsFile?.takeIf { it.isFile }?.let { putText("settings-redacted.json", it.readText()) }

            putText("manifest.json", json.encodeToString(
                BundleManifest.serializer(),
                BundleManifest(createdMs = System.currentTimeMillis(), app = info, entries = entries),
            ))
        }
        return dest
    }
}
