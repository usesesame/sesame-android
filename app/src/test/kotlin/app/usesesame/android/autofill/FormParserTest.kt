package app.usesesame.android.autofill

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormParserTest {
    private val textField = InputType.TYPE_CLASS_TEXT
    private val emailField = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    private val passwordField = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

    private fun node(
        token: Int?,
        hints: List<String> = emptyList(),
        inputType: Int = 0,
        html: String? = null,
        focused: Boolean = false,
        children: List<FormNode<Int>> = emptyList(),
    ) = FormNode(token, hints, inputType, html, focused, children)

    private fun found(result: FormParseResult<Int>) = result as FormParseResult.Found<Int>

    @Test
    fun plainLoginFormFindsUsernameAndPassword() {
        val result = FormParser.parse(
            listOf(
                node(1, hints = listOf("username"), inputType = textField),
                node(2, hints = listOf("password"), inputType = passwordField),
            ),
        )
        assertEquals(FormParseResult.Found(1, 2), result)
    }

    @Test
    fun emailAndPasswordFormUsesTheEmailField() {
        val result = FormParser.parse(
            listOf(
                node(1, hints = listOf("emailAddress"), inputType = emailField),
                node(2, inputType = passwordField),
            ),
        )
        assertEquals(FormParseResult.Found(1, 2), result)
    }

    @Test
    fun hintsAloneAreEnoughWithoutInputTypes() {
        val result = FormParser.parse(
            listOf(
                node(5, hints = listOf("USERNAME")),
                node(6, hints = listOf("Password")),
            ),
        )
        assertEquals(FormParseResult.Found(5, 6), result)
    }

    @Test
    fun inputTypesAloneAreEnoughWithoutHints() {
        val result = FormParser.parse(
            listOf(
                node(1, inputType = emailField),
                node(2, inputType = passwordField),
            ),
        )
        assertEquals(FormParseResult.Found(1, 2), result)
    }

    @Test
    fun webAndVisiblePasswordVariationsCountAsPasswords() {
        val web = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        val visible = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        assertEquals(FormParseResult.Found(null, 1), FormParser.parse(listOf(node(1, inputType = web))))
        assertEquals(FormParseResult.Found(null, 1), FormParser.parse(listOf(node(1, inputType = visible))))
    }

    @Test
    fun htmlPasswordTypeCountsAsPassword() {
        val result = FormParser.parse(
            listOf(node(1, html = "email"), node(2, html = "password")),
        )
        assertEquals(FormParseResult.Found(1, 2, hasWebContent = true), result)
    }

    @Test
    fun aNodeWithHtmlInfoCountsAsWebContentWithoutAWebDomain() {
        val tag = FormNode(1, inputType = passwordField, hasHtmlInfo = true)
        assertTrue(found(FormParser.parse(listOf(tag))).hasWebContent)
        assertTrue(found(FormParser.parse(listOf(node(1, inputType = passwordField), node(null, html = "text")))).hasWebContent)
        assertFalse(found(FormParser.parse(listOf(node(1, inputType = passwordField)))).hasWebContent)
    }

    @Test
    fun passwordOnlyFormHasNoUsername() {
        val result = FormParser.parse(listOf(node(9, inputType = passwordField)))
        assertEquals(FormParseResult.Found(null, 9), result)
    }

    @Test
    fun nestedContainersAreSearchedInDocumentOrder() {
        val form = node(
            null,
            children = listOf(
                node(
                    null,
                    children = listOf(
                        node(null, children = listOf(node(1, hints = listOf("username")))),
                    ),
                ),
                node(null, children = listOf(node(2, inputType = passwordField))),
            ),
        )
        assertEquals(FormParseResult.Found(1, 2), FormParser.parse(listOf(form)))
    }

    @Test
    fun formWithoutFieldsHasNoPassword() {
        val result = FormParser.parse(listOf(node(null, children = listOf(node(1, inputType = textField)))))
        assertEquals(FormParseResult.NoPasswordField, result)
    }

    @Test
    fun emptyStructureHasNoPassword() {
        assertEquals(FormParseResult.NoPasswordField, FormParser.parse<Int>(emptyList()))
    }

    @Test
    fun newPasswordHintIsNotFilled() {
        val result = FormParser.parse(
            listOf(node(1, hints = listOf("username")), node(2, hints = listOf("newPassword"), inputType = passwordField)),
        )
        assertEquals(FormParseResult.NoPasswordField, result)
    }

    @Test
    fun focusedPasswordWinsOverEarlierPassword() {
        val result = FormParser.parse(
            listOf(
                node(1, inputType = passwordField),
                node(2, inputType = passwordField, focused = true),
            ),
        )
        assertEquals(2, found(result).password)
    }

    @Test
    fun unrelatedTextFieldFarFromPasswordIsNotTheUsername() {
        val result = FormParser.parse(
            listOf(
                node(1, inputType = textField),
                node(2, inputType = InputType.TYPE_CLASS_NUMBER),
                node(3, inputType = passwordField),
            ),
        )
        assertNull(found(result).username)
    }

    @Test
    fun multilineTextFieldIsNotTheUsername() {
        val multiline = textField or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val result = FormParser.parse(listOf(node(1, inputType = multiline), node(2, inputType = passwordField)))
        assertNull(found(result).username)
    }

    @Test
    fun nodesWithoutAutofillIdsAreNeverReturned() {
        val result = FormParser.parse(
            listOf(node(null, hints = listOf("password"), inputType = passwordField)),
        )
        assertEquals(FormParseResult.NoPasswordField, result)
    }

    @Test
    fun overlongHintsAreIgnored() {
        val long = "p".repeat(FormLimits.MAX_TEXT_LENGTH + 1)
        val result = FormParser.parse(listOf(node(1, hints = listOf("password" + long))))
        assertEquals(FormParseResult.NoPasswordField, result)
    }

    @Test
    fun treeDeeperThanTheLimitIsRefused() {
        var chain = node(1, inputType = passwordField)
        repeat(FormLimits.MAX_DEPTH) { chain = node(null, children = listOf(chain)) }
        assertEquals(FormParseResult.TooComplex, FormParser.parse(listOf(chain)))
    }

    @Test
    fun treeAtTheDepthLimitIsAccepted() {
        var chain = node(1, inputType = passwordField)
        repeat(FormLimits.MAX_DEPTH - 1) { chain = node(null, children = listOf(chain)) }
        assertEquals(FormParseResult.Found(null, 1), FormParser.parse(listOf(chain)))
    }

    @Test
    fun treeWithTooManyNodesIsRefused() {
        val children = List(FormLimits.MAX_NODES) { node(null) }
        assertEquals(FormParseResult.TooComplex, FormParser.parse(listOf(node(null, children = children))))
    }

    @Test
    fun treeAtTheNodeLimitIsAccepted() {
        val children = List(FormLimits.MAX_NODES - 2) { node(null) } + node(1, inputType = passwordField)
        val result = FormParser.parse(listOf(node(null, children = children)))
        assertTrue(result is FormParseResult.Found)
    }

    @Test
    fun aPageThatAsksForTheEmailFirstFillsOnlyTheUsername() {
        val expected = FormParseResult.Found(1, null, null, true)
        assertEquals(expected, FormParser.parse(listOf(node(1, hints = listOf("username"), html = "text"))))
        assertEquals(expected, FormParser.parse(listOf(node(1, html = "email", focused = true))))
    }

    @Test
    fun theFocusedFieldIsTheUsernameWhenThereIsNoPasswordField() {
        val result = FormParser.parse(
            listOf(node(1, hints = listOf("email")), node(2, hints = listOf("username"), focused = true)),
        )
        assertEquals(2, found(result).username)
    }

    @Test
    fun aFieldNotMarkedAsUsernameOrEmailIsNotALogin() {
        val result = FormParser.parse(
            listOf(
                node(1, inputType = textField, focused = true),
                node(2, html = "text"),
                node(3, html = "email"),
            ),
        )
        assertEquals(FormParseResult.NoPasswordField, result)
    }

    @Test
    fun aSignUpPageGetsNoUsername() {
        val result = FormParser.parse(
            listOf(
                node(1, hints = listOf("email"), html = "email", focused = true),
                node(2, hints = listOf("new-password"), html = "password"),
            ),
        )
        assertEquals(FormParseResult.NoPasswordField, result)
    }
}
