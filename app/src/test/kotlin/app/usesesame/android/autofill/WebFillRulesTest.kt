package app.usesesame.android.autofill

import android.text.InputType
import app.usesesame.android.ui.Copy
import app.usesesame.android.vault.FillTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
    fun anEmailFirstPageIsTiedToTheSiteOfItsUsernameField() {
        val decision = ready(
            FillRules.decide(form(field(1, textField, hints = listOf("username"))), chrome, httpsRule),
        )
        assertEquals(1, decision.username)
        assertNull(decision.password)
        assertEquals("https://northwind.test", decision.requester.target.webOrigin)
    }

    private val noPage = field(2, passwordField, scheme = null, domain = null)

    private fun refusedWithoutAskingAboutTheDomain(claim: RequesterResult, parsed: FormParseResult<Int>): FillDecision<Int> {
        val rule = RecordingRule { _, _ -> throw AssertionError("asked about a claimed domain") }
        val decision = FillRules.decide(parsed, claim, rule)
        assertTrue(rule.asked.isEmpty())
        return decision
    }

    @Test
    fun anUnlistedBrowserShowingAnHttpPageIsRefusedAsNotABrowser() {
        val decision = refusedWithoutAskingAboutTheDomain(
            requester("test.example.browser", listOf(otherDigest), "Example Browser"),
            form(field(2, passwordField, scheme = "http", domain = "northwind-login.example.test")),
        )
        assertEquals(FillDecision.Refused(FillRefusal.NotARecognisedBrowser), decision)
    }

    @Test
    fun anAppThatShowsWebContentIsRefusedAsNotABrowser() {
        val claims = listOf(
            requester("test.example.messenger", listOf(otherDigest), "Messenger"),
            requester("test.example.phish", listOf(chromeDigest), "Phish"),
            requester("com.android.chrome.beta", listOf(chromeDigest), "Unlisted channel"),
        )
        for (claim in claims) {
            val decision = refusedWithoutAskingAboutTheDomain(
                claim,
                form(field(2, passwordField, domain = "bank.example.test")),
            )
            assertEquals(FillDecision.Refused(FillRefusal.NotARecognisedBrowser), decision)
        }
    }

    @Test
    fun aWebDomainOnAnyNodeMakesAnAppRequestWebContent() {
        val parsed = form(
            field(1, textField, domain = "bank.example.test"),
            field(2, passwordField, scheme = null, domain = null),
        )
        assertEquals(FormParseResult.Found(null, 2, null, true), parsed)
        val decision = refusedWithoutAskingAboutTheDomain(
            requester("test.example.messenger", listOf(otherDigest), "Messenger"),
            parsed,
        )
        assertEquals(FillDecision.Refused(FillRefusal.NotARecognisedBrowser), decision)
    }

    @Test
    fun aNativeAppRequestWithNoWebDomainIsStillFilledAsAnApp() {
        val rule = RecordingRule { _, _ -> throw AssertionError("asked about a domain") }
        val decision = ready(
            FillRules.decide(
                form(field(1, textField, scheme = null, domain = null, hints = listOf("username")), noPage),
                requester("test.example.app", listOf(otherDigest), "Example"),
                rule,
            ),
        )
        assertEquals(1, decision.username)
        assertEquals(2, decision.password)
        assertNull(decision.requester.site)
        assertNull(decision.requester.target.webOrigin)
    }

    @Test
    fun theNotABrowserRefusalIsAPlainSentenceThatSaysSo() {
        val message = Copy.refusalMessage(FillRefusal.NotARecognisedBrowser)
        assertTrue(message.startsWith("Sesame doesn't recognise this browser"))
        assertTrue(message.endsWith("."))
        assertFalse(message.contains("("))
        assertFalse(message.contains(" - "))
    }

    @Test
    fun anAppWithAClaimedDomainOnAnyOtherSignerIsNotTreatedAsABrowser() {
        val claims = listOf(
            requester("test.example.phish", listOf(chromeDigest), "Phish"),
            requester("test.example.app", listOf(chromeDigest, otherDigest), "Mixed signers"),
            requester("test.example.app", emptyList(), "No signer"),
        )
        for (claim in claims) {
            val decision = refusedWithoutAskingAboutTheDomain(claim, form(field(2, passwordField)))
            assertEquals(FillDecision.Refused(FillRefusal.NotARecognisedBrowser), decision)
        }
    }

    @Test
    fun anAppTargetNeverKeepsAWebOrigin() {
        val smuggled = RequesterResult.Allowed(
            Requester(FillTarget("test.example.app", listOf(otherDigest), "https://bank.example.test"), "App"),
        )
        val decision = ready(FillRules.decide(form(noPage), smuggled, httpsRule))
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
    fun anUnlistedAppWithHtmlInputNodesButNoWebDomainIsRefusedAsNotABrowser() {
        val parsed = FormParser.parse(
            listOf(FormNode(2, inputType = 0, htmlInputType = "password", webScheme = null, webDomain = null)),
        )
        val unlisted = requester("test.example.browser", listOf(otherDigest), "Example Browser")
        assertEquals(
            FillDecision.Refused(FillRefusal.NotARecognisedBrowser),
            FillRules.decide(parsed, unlisted, httpsRule),
        )
        val tagged = FormParser.parse(
            listOf(FormNode(2, inputType = passwordField, hasHtmlInfo = true)),
        )
        assertEquals(
            FillDecision.Refused(FillRefusal.NotARecognisedBrowser),
            FillRules.decide(tagged, unlisted, httpsRule),
        )
        assertTrue(httpsRule.asked.isEmpty())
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
    }

    private fun googleList(): Map<String, Set<String>> {
        val text = File("../scripts/privileged-browsers/google-privileged-apps.json").readText()
        val entries = text.split("\"package_name\"").drop(1)
        val userdebug = debugSigners().map { (_, digest) -> digest }.toSet()
        return entries.mapNotNull { entry ->
            val name = Regex("\\s*:\\s*\"([^\"]+)\"").find(entry)!!.groupValues[1]
            val digests = signatures(entry)
                .filter { (build, _) -> build == "release" }
                .map { (_, digest) -> digest }
                .filter { it !in userdebug }
                .toSet()
            if (digests.isEmpty()) null else name to digests
        }.toMap()
    }

    private fun signatures(entry: String): List<Pair<String, String>> =
        Regex("\"build\"\\s*:\\s*\"([a-z]+)\"\\s*,\\s*\"cert_fingerprint_sha256\"\\s*:\\s*\"([0-9A-F:]+)\"")
            .findAll(entry)
            .map { it.groupValues[1] to it.groupValues[2].replace(":", "").lowercase() }
            .toList()

    private fun debugSigners(): List<Pair<String, String>> {
        val text = File("../scripts/privileged-browsers/google-privileged-apps.json").readText()
        return text.split("\"package_name\"").drop(1).flatMap { entry ->
            val name = Regex("\\s*:\\s*\"([^\"]+)\"").find(entry)!!.groupValues[1]
            signatures(entry).filter { (build, _) -> build != "release" }.map { (_, digest) -> name to digest }
        }
    }

    @Test
    fun aDebugSignerFromTheGoogleListNeverMakesAnAppABrowser() {
        val debug = debugSigners()
        assertEquals(20, debug.size)
        for ((name, digest) in debug) {
            assertFalse(name, KnownBrowsers.isBrowser(FillTarget(name, listOf(digest))))
        }
        assertFalse(
            KnownBrowsers.isBrowser(
                FillTarget(
                    "com.sec.android.app.sbrowser",
                    listOf("c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8"),
                ),
            ),
        )
    }

    @Test
    fun noFingerprintTheGoogleListCallsUserdebugIsTrustedForAnyPackage() {
        val userdebug = debugSigners().map { (_, digest) -> digest }.toSet()
        val trusted = KnownBrowsers.SIGNERS.flatMap { (name, digests) -> digests.map { name to it } }
        val overlap = trusted.filter { (_, digest) -> digest in userdebug }
        assertTrue("trusted although the list calls the same fingerprint userdebug: $overlap", overlap.isEmpty())
        val gmsFingerprint = "1975b2f17177bc89a5dff31f9e64a6cae281a53dc1d1d59b1d147fe1c82afa00"
        assertFalse(KnownBrowsers.isBrowser(FillTarget("com.google.android.gms", listOf(gmsFingerprint))))
        assertTrue("com.google.android.gms" in KnownBrowsers.SIGNERS)
    }

    @Test
    fun noTrustedFingerprintIsAPublicAospKey() {
        val publicKeys = setOf(
            "c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8",
            "a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc",
            "28bbfe4a7b97e74681dc55c2fbb6ccb8d6c74963733f6af6ae74d8c3a6e879fd",
            "465983f7791f2abeb43ea2cbdc7f21a8260b72bc08a55c839fc1a43bc741a81e",
            "e1dbadce60dc080d15b58a014b0dcf9400e24de23fa00b287a5a982bfebda2ee",
            "a6ccc500ff0e7421200eb66a7fe174ef1b00e52ca91727070cbedf061ff76c35",
            "ce7b2b47ae2b7552c8f92cc29124279883041fb623a5f194a82c9bf15d492aa0",
            "fae9122a8721d6e2a196d2224dffcf773c9127e2bb956cbddb40b009192ffdfd",
            "abf21f9e2af1d881cc673fddcefa6ed9c269a437bd64b279cf45844cfd589126",
        )
        val overlap = KnownBrowsers.SIGNERS.filterValues { digests -> digests.any { it in publicKeys } }
        assertTrue("signed with a key whose private half is in the AOSP tree: ${overlap.keys}", overlap.isEmpty())
    }

    @Test
    fun theKnownBrowsersAreTheCheckedInGoogleList() {
        val list = googleList()
        assertEquals(66, list.size)
        assertEquals(77, list.values.sumOf { it.size })
        assertEquals(list, KnownBrowsers.SIGNERS)
        assertTrue(list.values.all { it.isNotEmpty() })
    }

    @Test
    fun everyListedBrowserIsRecognisedOnlyWithListedSigners() {
        for ((name, digests) in googleList()) {
            for (digest in digests) {
                assertTrue(name, KnownBrowsers.isBrowser(FillTarget(name, listOf(digest))))
            }
            assertTrue(name, KnownBrowsers.isBrowser(FillTarget(name, digests.sorted())))
            assertFalse(name, KnownBrowsers.isBrowser(FillTarget(name, listOf(otherDigest))))
            assertFalse(name, KnownBrowsers.isBrowser(FillTarget(name, digests.sorted() + otherDigest)))
            assertFalse(name, KnownBrowsers.isBrowser(FillTarget(name, emptyList())))
            assertFalse(name, KnownBrowsers.isBrowser(FillTarget(name + "x", digests.sorted())))
        }
    }

    @Test
    fun theBrowsersOfTheMainEnginesAreListed() {
        for (name in listOf(
            "com.android.chrome",
            "com.chrome.beta",
            "org.mozilla.firefox",
            "org.mozilla.fenix",
            "com.microsoft.emmx",
            "com.brave.browser",
            "com.sec.android.app.sbrowser",
            "com.opera.browser",
            "com.vivaldi.browser",
            "com.duckduckgo.mobile.android",
        )) {
            assertTrue(name, name in KnownBrowsers.SIGNERS)
        }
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
        assertEquals("Sesame has no login saved for northwind.test.", Copy.noLoginToFill("northwind.test", emptyList()))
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

    @Test
    fun aListedBrowserPackageWithAnotherSignerIsRefusedAndNotFilledAsAnApp() {
        val claims = listOf(
            requester("com.android.chrome", listOf(otherDigest), "Chrome"),
            requester("com.android.chrome", listOf(chromeDigest, otherDigest), "Chrome"),
            requester("com.android.chrome", emptyList(), "Chrome"),
            requester("org.mozilla.firefox", listOf(otherDigest), "Firefox"),
            requester("com.brave.browser", listOf(chromeDigest), "Brave"),
        )
        val pages = listOf(
            form(field(2, passwordField, domain = "northwind.test")),
            form(noPage),
        )
        for (claim in claims) {
            for (parsed in pages) {
                val decision = refusedWithoutAskingAboutTheDomain(claim, parsed)
                assertEquals(FillDecision.Refused(FillRefusal.BrowserSignerNotListed), decision)
            }
        }
    }

    @Test
    fun aBrowserStandingNamesWhetherItsPackageAndSignersAreListed() {
        assertEquals(
            BrowserStanding.Recognised,
            KnownBrowsers.standing(FillTarget("com.android.chrome", listOf(chromeDigest))),
        )
        assertEquals(
            BrowserStanding.ListedWithAnotherSigner,
            KnownBrowsers.standing(FillTarget("com.android.chrome", listOf(otherDigest))),
        )
        assertEquals(
            BrowserStanding.ListedWithAnotherSigner,
            KnownBrowsers.standing(FillTarget("com.android.chrome", emptyList())),
        )
        assertEquals(
            BrowserStanding.NotListed,
            KnownBrowsers.standing(FillTarget("test.example.app", listOf(chromeDigest))),
        )
    }

    @Test
    fun theUnverifiedBrowserRefusalIsAPlainSentence() {
        val message = Copy.refusalMessage(FillRefusal.BrowserSignerNotListed)
        assertTrue(message.endsWith("."))
        assertFalse(message.contains("("))
        assertFalse(message.contains(" - "))
    }

    @Test
    fun theSiteShownOnScreenCarriesNoDirectionControlOrLineSeparator() {
        val web = Requester(
            FillTarget("com.android.chrome", listOf(chromeDigest), "https://northwind.test"),
            "Chrome",
            WebSite("https://north\u202ewind.test\u2028", "north\u202ewind.\u2066test\u2029"),
        )
        assertEquals("northwind.test", Copy.fillName(web))
        assertEquals("https://northwind.test in Chrome", Copy.fillDetail(web))
        assertEquals("Sesame has no login saved for northwind.test.", Copy.noLoginToFill("north\u202ewind.test\u2028", emptyList()))
    }
}
