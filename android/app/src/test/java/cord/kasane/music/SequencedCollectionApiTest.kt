package cord.kasane.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.util.zip.ZipFile

class SequencedCollectionApiTest {
    @Test fun projectBytecodeAvoidsCollectionMethodsMissingBeforeApi35() {
        val roots = projectClassRoots()
        for (module in listOf("shared", "shared-ui", "app")) assertTrue("$module classes missing from $roots",
            roots.any { "${File.separator}$module${File.separator}" in it.path })
        val offenders = roots.flatMap(::classFiles)
            .flatMap { (name, bytes) -> api35OnlyCalls(bytes).map { "$name -> $it" } }
            .distinct().sorted()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun guardDetectsAJava21ListCall() {
        val bytes = javaClass.getResourceAsStream("/" + Java21ListCall::class.java.name.replace('.', '/') + ".class")!!
            .use { it.readBytes() }
        assertEquals(listOf("java/util/List.removeLast"), api35OnlyCalls(bytes))
    }

    @Suppress("unused")
    private class Java21ListCall {
        fun call(list: MutableList<String>): String = list.removeLast()
    }

    private fun projectClassRoots(): List<File> {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "AGENTS.md").exists()) dir = dir.parentFile
        val repo = (dir ?: error("repository root not found")).canonicalPath + File.separator
        return System.getProperty("java.class.path").split(File.pathSeparator)
            .map { File(it).canonicalFile }
            .filter { it.path.startsWith(repo) && it.exists() && "${File.separator}build${File.separator}" in it.path }
            .filterNot { "UnitTest" in it.path }
            .filter { it.isDirectory || it.name.endsWith(".jar") }
    }

    private fun classFiles(root: File): List<Pair<String, ByteArray>> =
        if (root.isDirectory) root.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }
            .map { it.relativeTo(root).path to it.readBytes() }.toList()
        else ZipFile(root).use { zip ->
            zip.entries().asSequence().filter { it.name.endsWith(".class") }
                .map { entry -> entry.name to zip.getInputStream(entry).use { it.readBytes() } }.toList()
        }

    private fun api35OnlyCalls(bytes: ByteArray): List<String> {
        val input = DataInputStream(bytes.inputStream())
        if (input.readInt() != 0xCAFEBABE.toInt()) return emptyList()
        input.readUnsignedShort(); input.readUnsignedShort()
        val count = input.readUnsignedShort()
        val utf8 = arrayOfNulls<String>(count)
        val className = IntArray(count)
        val memberName = IntArray(count)
        val methodRefs = mutableListOf<Pair<Int, Int>>()
        var i = 1
        while (i < count) {
            when (val tag = input.readUnsignedByte()) {
                1 -> utf8[i] = input.readUTF()
                3, 4 -> input.readInt()
                5, 6 -> { input.readLong(); i++ }
                7 -> className[i] = input.readUnsignedShort()
                8, 16, 19, 20 -> input.readUnsignedShort()
                9, 17, 18 -> input.readInt()
                10, 11 -> methodRefs += input.readUnsignedShort() to input.readUnsignedShort()
                12 -> { memberName[i] = input.readUnsignedShort(); input.readUnsignedShort() }
                15 -> { input.readUnsignedByte(); input.readUnsignedShort() }
                else -> error("unknown constant pool tag $tag")
            }
            i++
        }
        return methodRefs.mapNotNull { (owner, nameAndType) ->
            val ownerName = utf8[className[owner]] ?: return@mapNotNull null
            val name = utf8[memberName[nameAndType]] ?: return@mapNotNull null
            "$ownerName.$name".takeIf { API_35_ONLY[ownerName]?.contains(name) == true }
        }.distinct()
    }

    private companion object {
        val SEQUENCED_COLLECTION = setOf("addFirst", "addLast", "getFirst", "getLast", "removeFirst", "removeLast", "reversed")
        val SEQUENCED_MAP = setOf("putFirst", "putLast", "reversed", "sequencedKeySet", "sequencedValues",
            "sequencedEntrySet", "firstEntry", "lastEntry", "pollFirstEntry", "pollLastEntry")
        val API_35_ONLY: Map<String, Set<String>> =
            listOf("List", "ArrayList", "AbstractList", "Vector", "SequencedCollection", "SequencedSet", "SortedSet",
                "NavigableSet", "TreeSet", "LinkedHashSet").associate { "java/util/$it" to SEQUENCED_COLLECTION } +
                listOf("SequencedMap", "LinkedHashMap", "SortedMap").associate { "java/util/$it" to SEQUENCED_MAP }
    }
}
