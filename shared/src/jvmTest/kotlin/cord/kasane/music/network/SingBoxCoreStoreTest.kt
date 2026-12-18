package cord.kasane.music.network

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SingBoxCoreStoreTest {

    @Test fun extractsBinaryFromZipArchive() {
        val tmp = Files.createTempDirectory("kasane-sb-zip").toFile()
        try {
            val zipFile = File(tmp, "sing-box.zip")
            val payload = "FAKE-SING-BOX-WINDOWS".toByteArray()
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                zos.putNextEntry(ZipEntry("sing-box-1.14.9-windows-amd64/"))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("sing-box-1.14.9-windows-amd64/sing-box.exe"))
                zos.write(payload)
                zos.closeEntry()
            }
            val dest = File(tmp, "out.exe")
            SingBoxCoreStore.extractFromZip(zipFile, "sing-box.exe", dest)
            assertEquals("FAKE-SING-BOX-WINDOWS", dest.readText())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun extractsBinaryFromUstarTarGzArchive() {
        val tmp = Files.createTempDirectory("kasane-sb-tgz").toFile()
        try {
            val tgzFile = File(tmp, "sing-box.tar.gz")
            val payload = "FAKE-SING-BOX-LINUX-BINARY".toByteArray()
            val readme = "readme-content".toByteArray()
            val tarBytes = ByteArrayOutputStream().apply {
                write(ustarEntry("sing-box-1.14.9-linux-amd64/LICENSE", readme))
                write(ustarEntry("sing-box-1.14.9-linux-amd64/sing-box", payload))
                write(ByteArray(1024))
            }.toByteArray()
            GZIPOutputStream(FileOutputStream(tgzFile)).use { it.write(tarBytes) }

            val dest = File(tmp, "sing-box")
            SingBoxCoreStore.extractFromTarGz(tgzFile, "sing-box", dest)
            assertEquals("FAKE-SING-BOX-LINUX-BINARY", dest.readText())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun missingBinaryInArchiveThrows() {
        val tmp = Files.createTempDirectory("kasane-sb-miss").toFile()
        try {
            val zipFile = File(tmp, "empty.zip")
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                zos.putNextEntry(ZipEntry("other.txt"))
                zos.write("hello".toByteArray())
                zos.closeEntry()
            }
            assertFailsWith<IllegalStateException> {
                SingBoxCoreStore.extractFromZip(zipFile, "sing-box.exe", File(tmp, "out.exe"))
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun ustarEntry(name: String, data: ByteArray): ByteArray {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
        val sizeStr = data.size.toString(8).padStart(11, '0') + "\u0000"
        System.arraycopy(sizeStr.toByteArray(Charsets.US_ASCII), 0, header, 124, 12)
        header[156] = '0'.code.toByte()
        val pad = (512 - (data.size % 512)) % 512
        return ByteArrayOutputStream().apply {
            write(header)
            write(data)
            if (pad > 0) write(ByteArray(pad))
        }.toByteArray()
    }
}
