package com.example

import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import com.example.core.data.security.PackageCertificateDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PackageCertificateDiagnosticsTest {

    @Test
    fun `uses legacy package flags before Android P and signing certificates afterward`() {
        assertEquals(
            PackageManager.GET_SIGNATURES,
            PackageCertificateDiagnostics.packageInfoFlags(Build.VERSION_CODES.O)
        )
        assertEquals(
            PackageManager.GET_SIGNING_CERTIFICATES,
            PackageCertificateDiagnostics.packageInfoFlags(Build.VERSION_CODES.P)
        )
        assertTrue(
            PackageCertificateDiagnostics.usesTypedPackageInfoFlags(
                Build.VERSION_CODES.TIRAMISU
            )
        )
        assertTrue(PackageCertificateDiagnostics.usesTypedPackageInfoFlags(34))
        assertEquals(false, PackageCertificateDiagnostics.usesTypedPackageInfoFlags(32))
    }

    @Test
    fun `selects legacy signatures before Android P`() {
        val legacy = arrayOf(Signature(byteArrayOf(1)))
        val modern = arrayOf(Signature(byteArrayOf(2)))

        assertEquals(
            legacy.toList(),
            PackageCertificateDiagnostics.selectSignatures(
                apiLevel = Build.VERSION_CODES.O,
                legacySignatures = legacy,
                hasMultipleSigners = true,
                currentSigners = modern,
                signingHistory = modern
            )
        )
    }

    @Test
    fun `uses only current signers when package has multiple signers`() {
        val current = arrayOf(Signature(byteArrayOf(1)), Signature(byteArrayOf(2)))
        val history = arrayOf(Signature(byteArrayOf(3)))

        assertEquals(
            current.toList(),
            PackageCertificateDiagnostics.selectSignatures(
                apiLevel = Build.VERSION_CODES.P,
                legacySignatures = null,
                hasMultipleSigners = true,
                currentSigners = current,
                signingHistory = history
            )
        )
    }

    @Test
    fun `uses signing history for a single signer`() {
        val current = arrayOf(Signature(byteArrayOf(1)))
        val history = arrayOf(Signature(byteArrayOf(2)), Signature(byteArrayOf(1)))

        assertEquals(
            history.toList(),
            PackageCertificateDiagnostics.selectSignatures(
                apiLevel = Build.VERSION_CODES.P,
                legacySignatures = null,
                hasMultipleSigners = false,
                currentSigners = current,
                signingHistory = history
            )
        )
    }

    @Test
    fun `formats both fingerprints as deterministic colon separated uppercase hex`() {
        val sha1 = PackageCertificateDiagnostics.fingerprint("SHA-1", byteArrayOf(1))
        val sha256 = PackageCertificateDiagnostics.fingerprint("SHA-256", byteArrayOf(1))

        assertEquals("BF:8B:45:30:D8:D2:46:DD:74:AC:53:A1:34:71:BB:A1:79:41:DF:F7", sha1)
        assertEquals(
            "4B:F5:12:2F:34:45:54:C5:3B:DE:2E:BB:8C:D2:B7:E3:D1:60:0A:D6:31:C3:85:A5:D7:CC:E2:3C:77:85:45:9A",
            sha256
        )
        assertTrue(sha1 == sha1.uppercase())
    }

    @Test
    fun `fingerprints multiple signers in deterministic order`() {
        val first = Signature(byteArrayOf(1))
        val second = Signature(byteArrayOf(2))

        assertEquals(
            PackageCertificateDiagnostics.fingerprintsFor(listOf(first, second)),
            PackageCertificateDiagnostics.fingerprintsFor(listOf(second, first))
        )
    }
}
