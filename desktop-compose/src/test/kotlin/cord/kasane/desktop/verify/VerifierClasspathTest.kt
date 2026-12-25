package cord.kasane.desktop.verify

import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals

class VerifierClasspathTest {
    @Test fun collapsesPackagedAppJarsToWildcardEvenIfIndividualJarsWereReplaced() {
        val root = createTempDirectory("kasane-cp-test").toFile()
        try {
            val appDir = File(root, "lib/app").apply { mkdirs() }
            val oldA = File(appDir, "desktop-oldhash.jar").path
            val oldB = File(appDir, "studio-jvm-oldhash.jar").path
            val raw = listOf(oldA, oldB).joinToString(File.pathSeparator)
            assertEquals("${appDir.path}${File.separator}*", resolveHelperClasspath(raw))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun leavesMixedDevClasspathUnchanged() {
        val root = createTempDirectory("kasane-dev-cp-test").toFile()
        try {
            val classesDir = File(root, "classes/kotlin/main").apply { mkdirs() }.path
            val jar = File(root, ".gradle/caches/foo.jar").path
            val raw = listOf(classesDir, jar).joinToString(File.pathSeparator)
            assertEquals(raw, resolveHelperClasspath(raw))
        } finally {
            root.deleteRecursively()
        }
    }
}
