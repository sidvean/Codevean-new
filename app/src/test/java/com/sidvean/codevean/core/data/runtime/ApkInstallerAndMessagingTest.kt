package com.sidvean.codevean.core.data.runtime

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.messaging.RemoteMessage
import com.sidvean.codevean.MainActivity
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ApkInstallerAndMessagingTest {

    private lateinit var app: Application
    private lateinit var updatesDir: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        clearFileProviderCache()
        updatesDir = File(app.cacheDir, "updates").apply { mkdirs() }
        // Drain any pre-existing launched activities
        val shadowApp = shadowOf(app)
        while (shadowApp.nextStartedActivity != null) {
            // drain
        }
    }

    @After
    fun tearDown() {
        updatesDir.listFiles()?.forEach { it.delete() }
        clearFileProviderCache()
    }

    private fun clearFileProviderCache() {
        runCatching {
            val cacheField = FileProvider::class.java.getDeclaredField("sCache")
            cacheField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @Test
    fun apkInstaller_rejectsMissingEmptyAndNonApkFiles() {
        val missing = File(updatesDir, "missing.apk")
        assertTrue(ApkInstaller.installApk(app, missing) is ApkInstallResult.Error)

        val dir = File(updatesDir, "folder.apk").apply { mkdirs() }
        assertTrue(ApkInstaller.installApk(app, dir) is ApkInstallResult.Error)

        val emptyApk = File(updatesDir, "empty.apk").apply { writeBytes(ByteArray(0)) }
        assertTrue(ApkInstaller.installApk(app, emptyApk) is ApkInstallResult.Error)

        val wrongExt = File(updatesDir, "notes.txt").apply { writeText("hello") }
        assertTrue(ApkInstaller.installApk(app, wrongExt) is ApkInstallResult.Error)
        assertTrue(ApkInstaller.shareApk(app, wrongExt).isFailure)
        assertNull(ApkInstaller.inspectApkMetadata(app, wrongExt))
    }

    @Test
    fun apkInstaller_installApk_opensUnknownSourcesSettingsWhenInstallPermissionDenied() {
        val apk = File(updatesDir, "codevean-debug.apk").apply {
            writeBytes("PK\u0003\u0004dummy_apk".toByteArray())
        }
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)

        val result = ApkInstaller.installApk(app, apk)
        assertEquals(ApkInstallResult.PermissionSettingsOpened, result)

        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, started!!.action)
        assertEquals("package:${app.packageName}", started.dataString)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun apkInstaller_returnsErrorWithoutSettingsLoopWhenDirectInstallPermissionOmitted() {
        val apk = File(updatesDir, "codevean-play.apk").apply {
            writeBytes("PK\u0003\u0004dummy_apk".toByteArray())
        }
        val pkgInfo = shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
        val originalPermissions = pkgInfo.requestedPermissions
        try {
            pkgInfo.requestedPermissions = arrayOf(Manifest.permission.INTERNET)
            assertFalse(ApkInstaller.isDirectApkInstallSupported(app))
            assertFalse(ApkInstaller.canRequestPackageInstalls(app))

            val result = ApkInstaller.installApk(app, apk)
            assertTrue(result is ApkInstallResult.Error)
            assertNull(shadowOf(app).nextStartedActivity)
        } finally {
            pkgInfo.requestedPermissions = originalPermissions
        }
    }

    @Test
    fun apkInstaller_installAndShare_grantReadPermissionForFileProviderContentUri() {
        val apk = File(updatesDir, "app-debug.apk").apply {
            writeBytes("PK\u0003\u0004dummy_apk_payload".toByteArray())
        }
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)

        val installResult = ApkInstaller.installApk(app, apk)
        assertEquals(ApkInstallResult.LaunchedInstaller, installResult)

        val installIntent = shadowOf(app).nextStartedActivity
        assertNotNull(installIntent)
        assertEquals(Intent.ACTION_VIEW, installIntent!!.action)
        assertEquals("application/vnd.android.package-archive", installIntent.type)
        assertTrue((installIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertEquals("content", installIntent.data?.scheme)
        assertEquals("${app.packageName}.fileprovider", installIntent.data?.authority)

        // Corrupt/synthetic archive yields null safely without throwing
        assertNull(ApkInstaller.inspectApkMetadata(app, apk))

        // shareApk wraps ACTION_SEND inside chooser with read grant and content:// URI
        val shareResult = ApkInstaller.shareApk(app, apk)
        assertTrue(shareResult.isSuccess)
        val chooserIntent = shadowOf(app).nextStartedActivity
        assertNotNull(chooserIntent)
        assertEquals(Intent.ACTION_CHOOSER, chooserIntent!!.action)
        assertTrue((chooserIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        @Suppress("DEPRECATION")
        val targetIntent = chooserIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(targetIntent)
        assertEquals(Intent.ACTION_SEND, targetIntent!!.action)
        assertTrue((targetIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        @Suppress("DEPRECATION")
        val streamUri = targetIntent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
        assertEquals("content", streamUri?.scheme)
        assertEquals("${app.packageName}.fileprovider", streamUri?.authority)
    }

    @Test
    fun messagingService_onMessageReceived_routesJobPayloadAndGuardsPermission() {
        val service = Robolectric.buildService(CodeveanMessagingService::class.java)
            .create()
            .get()
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Denied permission: skips cleanly without posting
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val suppressedMsg = RemoteMessage.Builder("0@gcm.googleapis.com")
            .addData("jobId", "job_suppressed")
            .addData("title", "Build Lab")
            .addData("status", "done")
            .build()
        service.onMessageReceived(suppressedMsg)
        assertTrue(shadowOf(nm).allNotifications.isEmpty())

        // Granted permission: creates channel, formats status badge, attaches job extra
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val validMsg = RemoteMessage.Builder("0@gcm.googleapis.com")
            .addData("jobId", "job_42")
            .addData("title", "Refactor Parser")
            .addData("status", "needs_approval")
            .addData("resultSummary", "Ready to apply 2 file edits.")
            .build()
        service.onMessageReceived(validMsg)

        val channel = nm.getNotificationChannel(CodeveanMessagingService.CHANNEL_ID_BACKGROUND_JOBS)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)

        val posted = shadowOf(nm).allNotifications
        assertEquals(1, posted.size)
        val notif = posted.single()
        assertEquals(
            "Refactor Parser · Needs Approval",
            notif.extras.getCharSequence("android.title")?.toString()
        )
        assertEquals(
            "Ready to apply 2 file edits.",
            notif.extras.getCharSequence("android.text")?.toString()
        )
        val launchIntent = shadowOf(notif.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, launchIntent.component?.className)
        assertEquals("job_42", launchIntent.getStringExtra(CodeveanMessagingService.EXTRA_BACKGROUND_JOB_ID))
    }

    @Test
    fun messagingService_handlesMalformedPayloadsAndWorkflowNotificationsSafely() {
        val service = Robolectric.buildService(CodeveanMessagingService::class.java)
            .create()
            .get()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Malformed / blank payload falls back to default title & summary without throwing
        val malformedMsg = RemoteMessage.Builder("0@gcm.googleapis.com")
            .addData("job_id", "   ")
            .addData("title", "   ")
            .addData("status", "custom_queued_state")
            .addData("summary", "")
            .build()
        service.onMessageReceived(malformedMsg)

        val jobNotif = shadowOf(nm).allNotifications.single()
        val title = jobNotif.extras.getCharSequence("android.title")?.toString().orEmpty()
        assertTrue(title.contains("Custom queued state"))
        assertFalse(shadowOf(jobNotif.contentIntent).savedIntent.hasExtra(CodeveanMessagingService.EXTRA_BACKGROUND_JOB_ID))

        // Workflow failure notification includes failedStepHint and EXTRA_WORKFLOW_RUN_ID
        nm.cancelAll()
        val postedWorkflow = CodeveanMessagingService.showWorkflowStatusNotification(
            context = app,
            runId = 987654L,
            workflowName = "Android CI",
            status = "completed",
            conclusion = "failure",
            branch = "main",
            runNumber = 19,
            failedStepHint = "compileDebugKotlin"
        )
        assertTrue(postedWorkflow)
        val workflowNotif = shadowOf(nm).allNotifications.single()
        assertEquals(
            "Build failed · Android CI",
            workflowNotif.extras.getCharSequence("android.title")?.toString()
        )
        assertTrue(
            workflowNotif.extras.getCharSequence("android.text")?.toString().orEmpty()
                .contains("compileDebugKotlin")
        )
        assertEquals(
            987654L,
            shadowOf(workflowNotif.contentIntent).savedIntent
                .getLongExtra(CodeveanMessagingService.EXTRA_WORKFLOW_RUN_ID, -1L)
        )
    }
}
