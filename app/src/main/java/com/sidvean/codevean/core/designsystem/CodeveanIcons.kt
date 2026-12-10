package com.sidvean.codevean.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Crisp custom vector icons tailored to Codevean's Carbon + Red Dot iconography.
 */
object CodeveanIcons {

    /**
     * Minimal Git branch / repository fork icon matching Projects Hub and Clone sheet.
     */
    val GitBranch: ImageVector by lazy {
        ImageVector.Builder(
            name = "CodeveanGitBranch",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Vertical trunk line
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 8.5f)
                lineTo(7f, 15.5f)
            }
            // Branch curve from top-right node into trunk
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(17f, 8.5f)
                curveTo(17f, 12.2f, 14f, 13f, 7f, 13f)
            }
            // Top-left node circle
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f
            ) {
                moveTo(7f, 4f)
                arcTo(2.25f, 2.25f, 0f, isMoreThanHalf = true, isPositiveArc = false, 7f, 8.5f)
                arcTo(2.25f, 2.25f, 0f, isMoreThanHalf = true, isPositiveArc = false, 7f, 4f)
                close()
            }
            // Bottom-left node circle
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f
            ) {
                moveTo(7f, 15.5f)
                arcTo(2.25f, 2.25f, 0f, isMoreThanHalf = true, isPositiveArc = false, 7f, 20f)
                arcTo(2.25f, 2.25f, 0f, isMoreThanHalf = true, isPositiveArc = false, 7f, 15.5f)
                close()
            }
            // Top-right node circle
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f
            ) {
                moveTo(17f, 4f)
                arcTo(2.25f, 2.25f, 0f, isMoreThanHalf = true, isPositiveArc = false, 17f, 8.5f)
                arcTo(2.25f, 2.25f, 0f, isMoreThanHalf = true, isPositiveArc = false, 17f, 4f)
                close()
            }
        }.build()
    }

    /**
     * Official GitHub Invertocat mark for GitHub authentication and account connection buttons.
     */
    val GitHubMark: ImageVector by lazy {
        ImageVector.Builder(
            name = "CodeveanGitHubMark",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            group(
                scaleX = 0.86f,
                scaleY = 0.86f,
                pivotX = 12f,
                pivotY = 12f
            ) {
                path(fill = SolidColor(Color.White)) {
                    moveTo(12f, 0.297f)
                    curveToRelative(-6.63f, 0f, -12f, 5.373f, -12f, 12f)
                    curveToRelative(0f, 5.303f, 3.438f, 9.8f, 8.205f, 11.385f)
                    curveToRelative(0.6f, 0.113f, 0.82f, -0.258f, 0.82f, -0.577f)
                    curveToRelative(0f, -0.285f, -0.01f, -1.04f, -0.015f, -2.04f)
                    curveToRelative(-3.338f, 0.724f, -4.042f, -1.61f, -4.042f, -1.61f)
                    curveTo(4.422f, 18.07f, 3.633f, 17.7f, 3.633f, 17.7f)
                    curveToRelative(-1.087f, -0.744f, 0.084f, -0.729f, 0.084f, -0.729f)
                    curveToRelative(1.205f, 0.084f, 1.838f, 1.236f, 1.838f, 1.236f)
                    curveToRelative(1.07f, 1.835f, 2.809f, 1.305f, 3.495f, 0.998f)
                    curveToRelative(0.108f, -0.776f, 0.417f, -1.305f, 0.76f, -1.605f)
                    curveToRelative(-2.665f, -0.3f, -5.466f, -1.332f, -5.466f, -5.93f)
                    curveToRelative(0f, -1.31f, 0.465f, -2.38f, 1.235f, -3.22f)
                    curveToRelative(-0.135f, -0.303f, -0.54f, -1.523f, 0.105f, -3.176f)
                    curveToRelative(0f, 0f, 1.005f, -0.322f, 3.3f, 1.23f)
                    curveToRelative(0.96f, -0.267f, 1.98f, -0.399f, 3f, -0.405f)
                    curveToRelative(1.02f, 0.006f, 2.04f, 0.138f, 3f, 0.405f)
                    curveToRelative(2.28f, -1.552f, 3.285f, -1.23f, 3.285f, -1.23f)
                    curveToRelative(0.645f, 1.653f, 0.24f, 2.873f, 0.12f, 3.176f)
                    curveToRelative(0.765f, 0.84f, 1.23f, 1.91f, 1.23f, 3.22f)
                    curveToRelative(0f, 4.61f, -2.805f, 5.625f, -5.475f, 5.92f)
                    curveToRelative(0.42f, 0.36f, 0.81f, 1.096f, 0.81f, 2.22f)
                    curveToRelative(0f, 1.606f, -0.015f, 2.896f, -0.015f, 3.286f)
                    curveToRelative(0f, 0.315f, 0.21f, 0.69f, 0.825f, 0.57f)
                    curveTo(20.565f, 22.092f, 24f, 17.592f, 24f, 12.297f)
                    curveToRelative(0f, -6.627f, -5.373f, -12f, -12f, -12f)
                    close()
                }
            }
        }.build()
    }

    /**
     * Split hexagonal frame with central core dot — canonical Core AI icon matching the nav bar
     * (`ic_core_hex.xml`).
     */
    val CoreHex: ImageVector by lazy {
        ImageVector.Builder(
            name = "CodeveanCoreHex",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Upper-left split hexagonal frame
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 1.8f)
                lineTo(3.2f, 6.9f)
                lineTo(3.2f, 15.6f)
                lineTo(5.2f, 13.6f)
                lineTo(5.2f, 8.1f)
                lineTo(12f, 4.1f)
                lineTo(16.9f, 7.0f)
                lineTo(18.9f, 5.0f)
                close()
            }
            // Lower-right split hexagonal frame
            path(fill = SolidColor(Color.White)) {
                moveTo(20.8f, 8.4f)
                lineTo(18.8f, 10.4f)
                lineTo(18.8f, 15.9f)
                lineTo(12f, 19.9f)
                lineTo(7.1f, 17.0f)
                lineTo(5.1f, 19.0f)
                lineTo(12f, 22.2f)
                lineTo(20.8f, 17.1f)
                close()
            }
            // Central core circle
            path(fill = SolidColor(Color.White)) {
                moveTo(8.8f, 12f)
                arcToRelative(
                    a = 3.2f,
                    b = 3.2f,
                    theta = 0f,
                    isMoreThanHalf = true,
                    isPositiveArc = false,
                    dx1 = 6.4f,
                    dy1 = 0f
                )
                arcToRelative(
                    a = 3.2f,
                    b = 3.2f,
                    theta = 0f,
                    isMoreThanHalf = true,
                    isPositiveArc = false,
                    dx1 = -6.4f,
                    dy1 = 0f
                )
                close()
            }
        }.build()
    }

    /**
     * Alias to [CoreHex] so all Core AI buttons, rows, and empty states render the exact same
     * split-hexagon Core icon used in the navigation bar.
     */
    val CoreSparkle: ImageVector
        get() = CoreHex

    /**
     * Sharp code brackets with slash (</>) used for Weave tab and recent project rows.
     */
    val CodeSlash: ImageVector by lazy {
        ImageVector.Builder(
            name = "CodeveanCodeSlash",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Left bracket <
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(8f, 8f)
                lineTo(3.5f, 12f)
                lineTo(8f, 16f)
            }
            // Right bracket >
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(16f, 8f)
                lineTo(20.5f, 12f)
                lineTo(16f, 16f)
            }
            // Center slash /
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(14f, 6.5f)
                lineTo(10f, 17.5f)
            }
        }.build()
    }
}
