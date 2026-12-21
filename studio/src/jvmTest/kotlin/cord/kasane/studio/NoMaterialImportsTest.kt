package cord.kasane.studio

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Stage 0 gate: Kasane Studio is Compose Foundation only. */
class NoMaterialImportsTest {
    private val forbidden = listOf("androidx.compose.material3", "androidx.compose.material.", "androidx.compose.material.icons", "org.jetbrains.compose.material", "com.materialkolor.Dynamic", "androidx.compose.material3.adaptive")

    private fun sources(): List<File> {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, "src/commonMain").exists()) dir = dir.parentFile
        val root = checkNotNull(dir) { "studio source root not found" }
        return root.resolve("src").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    @Test fun studioSourcesNeverImportMaterial() {
        val offenders = sources().flatMap { f ->
            f.readLines().withIndex().filter { (_, line) -> line.trimStart().startsWith("import ") && forbidden.any { line.contains(it) } }
                .map { "${f.name}:${it.index + 1} ${it.value.trim()}" }
        }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun guardSeesTheSourceTree() {
        assert(sources().size >= 2) { "the guard found no sources, so it would pass vacuously" }
    }
}
