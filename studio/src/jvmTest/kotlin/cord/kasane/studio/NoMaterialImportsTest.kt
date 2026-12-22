package cord.kasane.studio

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Studio UI must stay free of Material and the retired compatibility package. */
class NoMaterialImportsTest {
    private val forbiddenImports = listOf("androidx.compose.material3", "androidx.compose.material.", "androidx.compose.material.icons", "org.jetbrains.compose.material", "com.materialkolor.Dynamic", "com.materialkolor.PaletteStyle", "cord.kasane.studio.compat")
    private val forbiddenDependencies = listOf("compose.material3:material3", "compose.material:material", "material-icons", "com.materialkolor:material-kolor")

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !(File(dir, "studio/src/commonMain").exists() && File(dir, "shared-ui").exists())) dir = dir.parentFile
        return checkNotNull(dir) { "repository root not found" }
    }

    private fun sources(): List<File> {
        val root = repoRoot()
        return listOf("studio/src", "shared-ui/src", "android/app/src", "desktop-compose/src", "shared/src").flatMap { r ->
            File(root, r).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        }
    }

    @Test fun noSourceImportsMaterialOrStudioCompat() {
        val offenders = sources().flatMap { f ->
            f.readLines().withIndex().filter { (_, line) -> line.trimStart().startsWith("import ") && forbiddenImports.any { line.contains(it) } }
                .map { "${f.relativeTo(repoRoot())}:${it.index + 1} ${it.value.trim()}" }
        }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun noBuildFileDependsOnMaterial() {
        val root = repoRoot()
        val builds = listOf("studio/build.gradle.kts", "shared-ui/build.gradle.kts", "android/app/build.gradle.kts", "desktop-compose/build.gradle.kts", "shared/build.gradle.kts", "android/build.gradle.kts")
        val offenders = builds.map { File(root, it) }.filter { it.exists() }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> !l.trimStart().startsWith("//") && forbiddenDependencies.any { l.contains(it) } }.map { "${f.relativeTo(root)}:${it.index + 1} ${it.value.trim()}" }
        }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun theGuardSeesTheWholeRepository() {
        assert(sources().size > 200) { "the guard found only ${sources().size} sources, so it would pass vacuously" }
    }
}
