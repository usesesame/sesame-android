package app.usesesame.android.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val WRAPPERS = setOf("Components.kt", "FormFields.kt", "FindComponents.kt")
private val FIELD_CALLS = listOf("BasicTextField(", "BasicSecureTextField(", "OutlinedTextField(", "EditText(")
private val MATERIAL_FIELDS = listOf(
    "import androidx.compose.material3.TextField",
    "import androidx.compose.material3.OutlinedTextField",
    "import androidx.compose.material3.SearchBar",
    "import androidx.compose.material3.DockedSearchBar",
)

class TextInputSourceTest {
    private val sources = File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun theSourceTreeIsWhereThisTestExpectsIt() {
        assertTrue("No Kotlin sources found from ${File(".").absolutePath}.", sources.size > 50)
        assertTrue(sources.any { it.name == "SecureWindow.kt" })
    }

    @Test
    fun textFieldsAreBuiltOnlyInsideTheWrappers() {
        val outside = sources.filter { it.name !in WRAPPERS }.flatMap { file ->
            val text = file.readText()
            FIELD_CALLS.filter { text.contains(it) }.map { "${file.name}: $it" } +
                MATERIAL_FIELDS.filter { text.contains(it) }.map { "${file.name}: $it" }
        }
        assertEquals("Text fields built outside the wrappers skip the autofill exclusion.", emptyList<String>(), outside)
    }

    @Test
    fun everyWrappedComposeFieldIsKeptOutsideAutofill() {
        sources.filter { it.name in WRAPPERS }.forEach { file ->
            val text = file.readText()
            val fields = Regex("""BasicTextField\(""").findAll(text).count()
            val excluded = Regex("""\.outsideAutofill\(\)""").findAll(text).count()
            assertEquals("${file.name} has a BasicTextField without outsideAutofill.", fields, excluded)
        }
    }

    @Test
    fun theSecretFieldReportsNoAutofillType() {
        val text = sources.single { it.name == "Components.kt" }.readText()
        assertEquals(1, Regex("""EditText\(context\)""").findAll(text).count())
        assertTrue(
            "The secret EditText no longer reports AUTOFILL_TYPE_NONE.",
            text.contains("object : EditText(context) {\n                        override fun getAutofillType(): Int = View.AUTOFILL_TYPE_NONE"),
        )
    }
}
