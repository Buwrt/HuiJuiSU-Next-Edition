package com.huijui.sunext.edition.core.utils

import org.junit.Assert.*
import org.junit.Test

class DiagnosticRedactorTest {
    @Test fun masksQuotedAndQueryCredentials() {
        val source = "access_token=first-secret&next=1 password=\"secret with spaces\" api_key='third-secret'"
        val safe = DiagnosticRedactor.redact(source)
        listOf("first-secret", "secret with spaces", "third-secret").forEach { assertFalse(safe.contains(it)) }
        assertTrue(safe.contains("next=1"))
    }

    @Test fun masksEntireAuthenticationHeadersAndBearerTokens() {
        val source = "Authorization: Bearer access-secret\nCookie: session=abc; account=private\nmessage: Bearer inline-secret\nnext: visible"
        val safe = DiagnosticRedactor.redact(source)
        listOf("access-secret", "session=abc", "account=private", "inline-secret").forEach { assertFalse(safe.contains(it)) }
        assertTrue(safe.contains("next: visible"))
    }

    @Test fun masksJsonSecretsWithEscapedQuotes() {
        val safe = DiagnosticRedactor.redact("""{"api_key":"prefix\"suffix","message":"keep me"}""")
        assertFalse(safe.contains("prefix"))
        assertFalse(safe.contains("suffix"))
        assertTrue(safe.contains("keep me"))
    }

    @Test fun masksCommonPersonalPathsUrisAndEmail() {
        val safe = DiagnosticRedactor.redact("""owner@example.com /storage/emulated/0/Pictures/private.jpg content://provider/private/42 /home/alice/report C:\Users\Alice\report""")
        listOf("owner@example.com", "private.jpg", "provider/private", "alice", "Alice").forEach { assertFalse(safe.contains(it)) }
    }

    @Test fun masksPrivateKeysAndLegacyPemFragments() {
        val body = "A".repeat(64)
        val source = "before\n-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\nafter"
        val safe = DiagnosticRedactor.redact(source)
        assertFalse(safe.contains(body))
        assertTrue(safe.contains("before"))
        assertTrue(safe.contains("after"))
        assertFalse(DiagnosticRedactor.redact("$body\r\n").contains(body))
    }

    @Test fun masksDeviceIdentifiers() {
        val safe = DiagnosticRedactor.redact("android_id=123456789abcdef serial: ABC123 imei=123456789012345")
        listOf("123456789abcdef", "ABC123", "123456789012345").forEach { assertFalse(safe.contains(it)) }
    }

    @Test fun preservesUsefulStackFramesAndVersionInformation() {
        val source = "Android: 17 (API 37)\njava.lang.IllegalStateException: failed\n at com.huijui.Example.run(Example.kt:42)"
        assertEquals(source, DiagnosticRedactor.redact(source))
    }

    @Test fun redactionIsIdempotent() {
        val once = DiagnosticRedactor.redact("password=secret contact=user@example.com Authorization: Bearer abc")
        assertEquals(once, DiagnosticRedactor.redact(once))
    }
}
