package com.sidvean.codevean.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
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
     * Four-point geometric hollow sparkle icon used for the Core AI tab and assistant accents.
     */
    val CoreSparkle: ImageVector by lazy {
        ImageVector.Builder(
            name = "CodeveanCoreSparkle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                quadTo(12.6f, 11.4f, 21f, 12f)
                quadTo(12.6f, 12.6f, 12f, 21f)
                quadTo(11.4f, 12.6f, 3f, 12f)
                quadTo(11.4f, 11.4f, 12f, 3f)
                close()
            }
        }.build()
    }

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
