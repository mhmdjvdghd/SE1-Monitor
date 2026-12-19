package ir.se1.monitor.wear.tile

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.VERTICAL_ALIGN_CENTER
import androidx.wear.protolayout.ResourceBuilders.Resources
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import ir.se1.monitor.shared.MetricsFormat
import ir.se1.monitor.wear.MainActivity
import ir.se1.monitor.wear.metrics.MetricsSnapshot
import ir.se1.monitor.wear.metrics.WatchMetricsStore
import ir.se1.monitor.wear.sync.WatchSyncRequester

/**
 * Wear OS Tile for SE1 Monitor.
 *
 * Reads the same cached Data Layer payload as the watch face complication providers. The watch
 * still has no API credentials or network access: when the tile is viewed with stale/missing data,
 * it sends a debounced sync request to the phone companion.
 */
class Se1TileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<Tile> {
        val snapshot = WatchMetricsStore.load(this)
        WatchSyncRequester.maybeRequestSync(this, snapshot)
        val layout = buildSe1TileLayout(this, requestParams.deviceConfiguration, snapshot)
        val tile = Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(FRESHNESS_INTERVAL_MS)
            .setTileTimeline(Timeline.fromLayoutElement(layout))
            .build()
        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest
    ): ListenableFuture<Resources> =
        Futures.immediateFuture(Resources.Builder().setVersion(RESOURCES_VERSION).build())

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val FRESHNESS_INTERVAL_MS = 30_000L
    }
}

private object TilePalette {
    const val CYAN = 0xFF1FE0D0.toInt()
    const val GREEN = 0xFF2EE6A6.toInt()
    const val AMBER = 0xFFFFC857.toInt()
    const val RED = 0xFFFF5C5C.toInt()
    const val TEXT = 0xFFE6F2F5.toInt()
    const val MUTED = 0xFF8FA6AD.toInt()
    const val BG = 0xFF070A0C.toInt()
    const val SURFACE = 0xFF10161A.toInt()
    const val SURFACE_2 = 0xFF151E23.toInt()
    const val OUTLINE = 0xFF24343C.toInt()
    const val ON_PRIMARY = 0xFF001614.toInt()
}

private fun se1ColorScheme(): ColorScheme = ColorScheme(
    primary = TilePalette.CYAN.argb,
    primaryDim = TilePalette.SURFACE_2.argb,
    primaryContainer = TilePalette.SURFACE_2.argb,
    onPrimary = TilePalette.ON_PRIMARY.argb,
    onPrimaryContainer = TilePalette.CYAN.argb,
    secondary = TilePalette.GREEN.argb,
    secondaryDim = TilePalette.SURFACE_2.argb,
    secondaryContainer = TilePalette.SURFACE_2.argb,
    onSecondary = TilePalette.ON_PRIMARY.argb,
    onSecondaryContainer = TilePalette.GREEN.argb,
    tertiary = TilePalette.GREEN.argb,
    tertiaryDim = TilePalette.SURFACE_2.argb,
    tertiaryContainer = TilePalette.SURFACE_2.argb,
    onTertiary = TilePalette.ON_PRIMARY.argb,
    onTertiaryContainer = TilePalette.GREEN.argb,
    surfaceContainerLow = TilePalette.SURFACE.argb,
    surfaceContainer = TilePalette.SURFACE.argb,
    surfaceContainerHigh = TilePalette.SURFACE_2.argb,
    onSurface = TilePalette.TEXT.argb,
    onSurfaceVariant = TilePalette.MUTED.argb,
    outline = TilePalette.OUTLINE.argb,
    outlineVariant = TilePalette.OUTLINE.argb,
    background = TilePalette.BG.argb,
    onBackground = TilePalette.TEXT.argb,
    error = TilePalette.RED.argb,
    errorDim = TilePalette.RED.argb,
    errorContainer = TilePalette.SURFACE_2.argb,
    onError = TilePalette.ON_PRIMARY.argb,
    onErrorContainer = TilePalette.RED.argb,
)

private fun launchAppAction(context: Context): ActionBuilders.Action =
    ActionBuilders.LaunchAction.Builder()
        .setAndroidActivity(
            ActionBuilders.AndroidActivity.Builder()
                .setPackageName(context.packageName)
                .setClassName(MainActivity::class.java.name)
                .build()
        )
        .build()

private fun buildSe1TileLayout(
    context: Context,
    deviceParameters: DeviceParameters,
    snapshot: MetricsSnapshot,
): LayoutElement {
    val now = System.currentTimeMillis()
    val state = snapshot.state(now)
    val statusColor = when (state) {
        MetricsSnapshot.ServerState.ONLINE -> TilePalette.GREEN
        MetricsSnapshot.ServerState.STALE -> TilePalette.AMBER
        MetricsSnapshot.ServerState.OFFLINE -> TilePalette.RED
        MetricsSnapshot.ServerState.NO_DATA -> TilePalette.MUTED
    }
    val launchAction = launchAppAction(context)
    val titleText = "${snapshot.serverName.ifBlank { "Server" }} MONITOR"

    return materialScope(
        context = context,
        deviceConfiguration = deviceParameters,
        allowDynamicTheme = false,
        defaultColorScheme = se1ColorScheme(),
    ) {
        primaryLayout(
            titleSlot = {
                text(
                    text = titleText.layoutString,
                    color = TilePalette.CYAN.argb,
                )
            },
            mainSlot = {
                val column = LayoutElementBuilders.Column.Builder()
                    .setWidth(expand())
                    .setHeight(expand())
                    .setHorizontalAlignment(HORIZONTAL_ALIGN_CENTER)

                column.addContent(
                    text(
                        text = "\u25CF ${state.wireText}".layoutString,
                        color = statusColor.argb,
                        typography = Typography.LABEL_LARGE,
                        maxLines = 1,
                    )
                )

                if (snapshot.hasMetrics) {
                    val leftColumn = LayoutElementBuilders.Column.Builder()
                        .setWidth(expand())
                        .setHorizontalAlignment(HORIZONTAL_ALIGN_CENTER)
                        .addContent(
                            text(
                                text = "CPU ${MetricsFormat.formatPercent(snapshot.cpuPercent)}".layoutString,
                                color = TilePalette.TEXT.argb,
                                typography = Typography.BODY_SMALL,
                                maxLines = 1,
                            )
                        )
                        .addContent(
                            text(
                                text = "RAM ${MetricsFormat.formatPercent(snapshot.ramPercent)}".layoutString,
                                color = TilePalette.TEXT.argb,
                                typography = Typography.BODY_SMALL,
                                maxLines = 1,
                            )
                        )
                        .addContent(
                            text(
                                text = "DSK ${MetricsFormat.formatPercent(snapshot.diskPercent)}".layoutString,
                                color = TilePalette.TEXT.argb,
                                typography = Typography.BODY_SMALL,
                                maxLines = 1,
                            )
                        )
                        .build()

                    val rightColumn = LayoutElementBuilders.Column.Builder()
                        .setWidth(expand())
                        .setHorizontalAlignment(HORIZONTAL_ALIGN_CENTER)
                        .addContent(
                            text(
                                text = "NET".layoutString,
                                color = TilePalette.MUTED.argb,
                                typography = Typography.BODY_EXTRA_SMALL,
                                maxLines = 1,
                            )
                        )
                        .addContent(
                            text(
                                text = "\u2191${MetricsFormat.formatSpeed(snapshot.uploadBytesPerSec)}/s".layoutString,
                                color = TilePalette.CYAN.argb,
                                typography = Typography.BODY_EXTRA_SMALL,
                                maxLines = 1,
                            )
                        )
                        .addContent(
                            text(
                                text = "\u2193${MetricsFormat.formatSpeed(snapshot.downloadBytesPerSec)}/s".layoutString,
                                color = TilePalette.GREEN.argb,
                                typography = Typography.BODY_EXTRA_SMALL,
                                maxLines = 1,
                            )
                        )
                        .build()

                    column.addContent(
                        LayoutElementBuilders.Row.Builder()
                            .setWidth(expand())
                            .setVerticalAlignment(VERTICAL_ALIGN_CENTER)
                            .addContent(leftColumn)
                            .addContent(rightColumn)
                            .build()
                    )
                    column.addContent(
                        text(
                            text = "UP ${MetricsFormat.formatUptime(snapshot.uptimeSeconds)}  \u00B7  SYNC ${MetricsFormat.formatSyncClock(snapshot.lastSyncMs, now)}".layoutString,
                            color = TilePalette.MUTED.argb,
                            typography = Typography.BODY_EXTRA_SMALL,
                            maxLines = 1,
                            alignment = LayoutElementBuilders.TEXT_ALIGN_CENTER,
                        )
                    )
                } else {
                    column.addContent(
                        text(
                            text = "Open the phone app to configure the server".layoutString,
                            color = TilePalette.MUTED.argb,
                            typography = Typography.BODY_SMALL,
                            maxLines = 2,
                        )
                    )
                }

                column.build()
            },
            bottomSlot = {
                textEdgeButton(
                    onClick = clickable(action = launchAction),
                    labelContent = { text("OPEN APP".layoutString) },
                )
            },
            onClick = clickable(action = launchAction),
        )
    }
}
