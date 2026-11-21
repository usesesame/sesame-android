package app.usesesame.android.autofill

import android.text.InputType
import app.usesesame.android.ui.Copy
import app.usesesame.android.vault.FillTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebFillRulesTest {
    private val chromeDigest = "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"
    private val otherDigest = "a".repeat(64)
    private val passwordField = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val textField = InputType.TYPE_CLASS_TEXT

    private class RecordingRule(private val answer: (String, String) -> WebSite?) : WebOriginRule {
        val asked = mutableListOf<Pair<String, String>>()

        override fun normalize(scheme: String, domain: String): WebSite? {
            asked.add(scheme to domain)
            return answer(scheme, domain)
        }
    }

    private val httpsRule = RecordingRule { scheme, domain ->
        if (scheme == "https") WebSite("https://$domain", domain) else null
    }

    private fun requester(packageName: String, digests: List<String>, label: String = "Chrome") =
        RequesterResult.Allowed(Requester(FillTarget(packageName, digests), label))

    private val chrome = requester("com.android.chrome", listOf(chromeDigest))

    private fun field(
        token: Int,
        inputType: Int,
        scheme: String? = "https",
        domain: String? = "northwind.test",
        hints: List<String> = emptyList(),
    ) = FormNode(token, hints, inputType, webScheme = scheme, webDomain = domain)

    private fun form(vararg nodes: FormNode<Int>) = FormParser.parse(nodes.toList())

    private fun ready(decision: FillDecision<Int>) = decision as FillDecision.Ready<Int>

    @Test
    fun aKnownBrowserFillIsTiedToThePageOfThePasswordField() {
        val decision = ready(
            FillRules.decide(
                form(field(1, textField, hints = listOf("username")), field(2, passwordField)),
                chrome,
                httpsRule,
            ),
        )
        assertEquals(1, decision.username)
        assertEquals(2, decision.password)
        assertEquals(WebSite("https://northwind.test", "northwind.test"), decision.requester.site)
        assertEquals("https://northwind.test", decision.requester.target.webOrigin)
        assertEquals("com.android.chrome", decision.requester.target.packageName)
        assertEquals(listOf("https" to "northwind.test"), httpsRule.asked)
    }

    @Test
    fun anAppThatIsNotAKnownBrowserIsTreatedAsAnAppAndItsClaimedDomainIsIgnored() {
        val claims = listOf(
            requester("test.example.phish", listOf(chromeDigest), "Phish"),
            requester("com.android.chrome", listOf(otherDigest), "Fake Chrome"),
            requester("com.android.chrome", listOf(chromeDigest, otherDigest), "Mixed signers"),
            requester("com.android.chrome", emptyList(), "No signer"),
            requester("com.android.chrome.beta", listOf(chromeDigest), "Unlisted channel"),
        )
        for (claim in claims) {
            val rule = RecordingRule { _, _ -> throw AssertionError("asked about a claimed domain") }
            val decision = ready(
                FillRules.decide(form(field(2, passwordField, domain = "bank.example.test")), claim, rule),
            )
            assertNull(decision.requester.site)
            assertNull(decision.requester.target.webOrigin)
            assertTrue(rule.asked.isEmpty())
        }
    }

    @Test
    fun anAppTargetNeverKeepsAWebOrigin() {
        val smuggled = RequesterResult.Allowed(
            Requester(FillTarget("test.example.app", listOf(otherDigest), "https://bank.example.test"), "App"),
        )
        val decision = ready(FillRules.decide(form(field(2, passwordField)), smuggled, httpsRule))
        assertNull(decision.requester.target.webOrigin)
        assertNull(decision.requester.site)
    }

    @Test
    fun aBrowserPageWithNoAddressIsRefused() {
        val decision = FillRules.decide(form(field(2, passwordField, scheme = null, domain = null)), chrome, httpsRule)
        assertEquals(FillDecision.Refused(FillRefusal.UnknownWebsite), decision)
    }

    @Test
    fun aBrowserPageWithNoSchemeIsRefused() {
        val decision = FillRules.decide(form(field(2, passwordField, scheme = null)), chrome, httpsRule)
        assertEquals(FillDecision.Refused(FillRefusal.UnknownWebsite), decision)
        assertTrue(httpsRule.asked.isEmpty())
    }

    @Test
    fun aBrowserPageTheCoreRefusesIsRefused() {
        for (scheme in listOf("http", "ftp", "")) {
            val decision = FillRules.decide(form(field(2, passwordField, scheme = scheme)), chrome, httpsRule)
            assertEquals(scheme, FillDecision.Refused(FillRefusal.UnknownWebsite), decision)
        }
        val empty = FillRules.decide(form(field(2, passwordField, domain = "")), chrome, RecordingRule { _, _ -> null })
        assertEquals(FillDecision.Refused(FillRefusal.UnknownWebsite), empty)
    }

    @Test
    fun aDomainIsPassedToTheCoreExactlyAsTheBrowserGaveIt() {
        val domains = listOf(
            "northwind.test.evil.test",
            "login.northwind.test",
            "192.0.2.10",
            "[2001:db8::1]",
            "nörthwind.test",
            "xn--nrthwind-n4a.test",
            "NorthWind.Test",
        )
        for (domain in domains) {
            val rule = RecordingRule { _, given -> WebSite("https://core-form", given) }
            val decision = ready(FillRules.decide(form(field(2, passwordField, domain = domain)), chrome, rule))
            assertEquals(listOf("https" to domain), rule.asked)
            assertEquals("https://core-form", decision.requester.target.webOrigin)
        }
    }

    @Test
    fun aUsernameInAnotherFrameIsNotFilledAndThePasswordFrameDecidesTheSite() {
        val parsed = form(
            field(1, textField, domain = "northwind.test", hints = listOf("username")),
            field(2, passwordField, domain = "evil.test"),
        )
        val decision = ready(FillRules.decide(parsed, chrome, httpsRule))
        assertNull(decision.username)
        assertEquals(2, decision.password)
        assertEquals("https://evil.test", decision.requester.target.webOrigin)
    }

    @Test
    fun aUsernameInTheSameFrameIsChosenOverOneInAnotherFrame() {
        val parsed = form(
            field(1, textField, domain = "evil.test", hints = listOf("username")),
            field(3, textField, domain = "northwind.test"),
            field(2, passwordField, domain = "northwind.test"),
        )
        assertEquals(FormParseResult.Found(3, 2, WebPage("https", "northwind.test")), parsed)
    }

    @Test
    fun theSameDomainUnderAnotherSchemeIsAnotherFrame() {
        val parsed = form(
            field(1, textField, scheme = "http", hints = listOf("username")),
            field(2, passwordField, scheme = "https"),
        )
        assertEquals(FormParseResult.Found(null, 2, WebPage("https", "northwind.test")), parsed)
    }

    @Test
    fun theFocusedPasswordFieldPicksTheFrame() {
        val parsed = form(
            FormNode(1, inputType = passwordField, webScheme = "https", webDomain = "northwind.test"),
            FormNode(2, inputType = passwordField, isFocused = true, webScheme = "https", webDomain = "evil.test"),
        )
        assertEquals(FormParseResult.Found(null, 2, WebPage("https", "evil.test")), parsed)
    }

    @Test
    fun nativeFieldsHaveNoPage() {
        val parsed = form(field(1, textField, scheme = null, domain = null), field(2, passwordField, scheme = null, domain = null))
        assertEquals(FormParseResult.Found(1, 2, null), parsed)
    }

    @Test
    fun formAndRequesterRefusalsComeFirst() {
        assertEquals(
            FillDecision.Refused(FillRefusal.NoPasswordField),
            FillRules.decide(form(field(1, textField)), chrome, httpsRule),
        )
        assertEquals(
            FillDecision.Refused(FillRefusal.TooComplex),
            FillRules.decide(FormParseResult.TooComplex, chrome, httpsRule),
        )
        assertEquals(
            FillDecision.Refused(FillRefusal.UnsafeRequester(RefusalReason.OwnPackage)),
            FillRules.decide(form(field(2, passwordField)), RequesterResult.Refused(RefusalReason.OwnPackage), httpsRule),
        )
        assertTrue(httpsRule.asked.isEmpty())
    }

    @Test
    fun aChildDocumentInheritsItsParentUnlessItNamesItsOwn() {
        val page = WebDocument.NONE.child("https", "northwind.test")
        assertEquals(WebDocument("https", "northwind.test"), page)
        assertEquals(page, page.child(null, null))
        assertEquals(page, page.child("https", null))
        assertEquals(WebDocument("https", "evil.test"), page.child("https", "evil.test"))
        assertEquals(WebDocument(null, "evil.test"), page.child(null, "evil.test"))
        assertEquals(WebDocument("https", ""), page.child("https", ""))
        assertEquals(WebDocument.NONE, WebDocument.NONE.child("https", null))
    }

    @Test
    fun anOverlongDomainOrSchemeIsEmptiedSoTheCoreRefusesIt() {
        val long = "a".repeat(FormLimits.MAX_TEXT_LENGTH + 1)
        assertEquals(WebDocument("https", ""), WebDocument.NONE.child("https", long))
        assertEquals(WebDocument("", "northwind.test"), WebDocument.NONE.child(long, "northwind.test"))
        val edge = "a".repeat(FormLimits.MAX_TEXT_LENGTH)
        assertEquals(WebDocument("https", edge), WebDocument.NONE.child("https", edge))
    }

    @Test
    fun onlyTheListedSignerMakesChromeABrowser() {
        assertTrue(KnownBrowsers.isBrowser(FillTarget("com.android.chrome", listOf(chromeDigest))))
        assertFalse(KnownBrowsers.isBrowser(FillTarget("com.android.chrome", listOf(otherDigest))))
        assertFalse(KnownBrowsers.isBrowser(FillTarget("com.android.chrome", listOf(chromeDigest.uppercase()))))
        assertFalse(KnownBrowsers.isBrowser(FillTarget("test.example.app", listOf(chromeDigest))))
        assertEquals(setOf("com.android.chrome"), KnownBrowsers.SIGNERS.keys)
    }

    @Test
    fun theFillScreensNameTheSiteForABrowserAndThePackageForAnApp() {
        val web = Requester(
            FillTarget("com.android.chrome", listOf(chromeDigest), "https://northwind.test"),
            "Chrome",
            WebSite("https://northwind.test", "northwind.test"),
        )
        assertEquals("northwind.test", Copy.fillName(web))
        assertEquals("https://northwind.test in Chrome", Copy.fillDetail(web))
        assertEquals("Fill in northwind.test", Copy.fillTitle(Copy.fillName(web)))
        assertEquals("Sesame has no login saved for northwind.test.", Copy.noLoginForSite("northwind.test"))
        val app = Requester(FillTarget("test.example.app", listOf(otherDigest)), "Example")
        assertEquals("Example", Copy.fillName(app))
        assertEquals("test.example.app", Copy.fillDetail(app))
    }

    @Test
    fun theWebsiteRefusalIsAPlainSentence() {
        val message = Copy.refusalMessage(FillRefusal.UnknownWebsite)
        assertTrue(message.endsWith("."))
        assertFalse(message.contains("("))
        assertFalse(message.contains(" - "))
    }
}
