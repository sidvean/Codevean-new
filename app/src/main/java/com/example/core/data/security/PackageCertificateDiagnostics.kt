package com.example.core.data.security

import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.security.MessageDigest

data class CertificateFingerprint(
    val sha1: String,
    val sha256: String
)

class PackageCertificateDiagnosticException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

object PackageCertificateDiagnostics {

    fun read(
        packageManager: PackageManager,
        packageName: String,
        apiLevel: Int = Build.VERSION.SDK_INT
    ): List<CertificateFingerprint> {
        val packageInfo = try {
            when {
                usesTypedPackageInfoFlags(apiLevel) ->
                    packageManager.getPackageInfo(
                        packageName,
                        PackageManager.PackageInfoFlags.of(packageInfoFlags(apiLevel).toLong())
                    )
                apiLevel >= Build.VERSION_CODES.P ->
                    packageManager.getPackageInfo(
                        packageName,
                        packageInfoFlags(apiLevel)
                    )
                else ->
                    packageManager.getPackageInfo(packageName, packageInfoFlags(apiLevel))
            }
        } catch (error: PackageManager.NameNotFoundException) {
            throw PackageCertificateDiagnosticException(
                "Package signing information is unavailable for this app.",
                error
            )
        } catch (error: SecurityException) {
            throw PackageCertificateDiagnosticException(
                "Android denied access to this app's signing information.",
                error
            )
        } catch (error: RuntimeException) {
            throw PackageCertificateDiagnosticException(
                "Android could not read this app's signing information.",
                error
            )
        }

        val signingInfo = if (apiLevel >= Build.VERSION_CODES.P) packageInfo.signingInfo else null
        val signatures = selectSignatures(
            apiLevel = apiLevel,
            legacySignatures = packageInfo.signatures,
            hasMultipleSigners = signingInfo?.hasMultipleSigners() == true,
            currentSigners = signingInfo?.apkContentsSigners,
            signingHistory = signingInfo?.signingCertificateHistory
        )
        if (signatures.isEmpty()) {
            throw PackageCertificateDiagnosticException(
                "Android returned no signing certificates for this app."
            )
        }

        return fingerprintsFor(signatures)
    }

    internal fun fingerprintsFor(signatures: List<Signature>): List<CertificateFingerprint> =
        signatures
            .map { signature ->
                val certificate = signature.toByteArray()
                CertificateFingerprint(
                    sha1 = fingerprint("SHA-1", certificate),
                    sha256 = fingerprint("SHA-256", certificate)
                )
            }
            .distinctBy { it.sha256 }
            .sortedBy { it.sha256 }

    internal fun selectSignatures(
        apiLevel: Int,
        legacySignatures: Array<Signature>?,
        hasMultipleSigners: Boolean,
        currentSigners: Array<Signature>?,
        signingHistory: Array<Signature>?
    ): List<Signature> {
        val selected = when {
            apiLevel < Build.VERSION_CODES.P -> legacySignatures
            hasMultipleSigners -> currentSigners
            else -> signingHistory?.takeIf { it.isNotEmpty() } ?: currentSigners
        }
        return selected?.toList().orEmpty()
    }

    internal fun packageInfoFlags(apiLevel: Int): Int =
        if (apiLevel >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

    internal fun usesTypedPackageInfoFlags(apiLevel: Int): Boolean =
        apiLevel >= Build.VERSION_CODES.TIRAMISU

    internal fun fingerprint(algorithm: String, certificate: ByteArray): String {
        val digest = MessageDigest.getInstance(algorithm).digest(certificate)
        val hex = "0123456789ABCDEF"
        return digest.joinToString(":") { byte ->
            val value = byte.toInt() and 0xFF
            "${hex[value ushr 4]}${hex[value and 0x0F]}"
        }
    }
}
