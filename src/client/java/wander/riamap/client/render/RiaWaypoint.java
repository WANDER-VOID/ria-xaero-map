package wander.riamap.client.render;

import wander.riamap.dynmap.DynmapShape;
import xaero.common.minimap.waypoints.Waypoint;

/**
 * A Dynmap point exposed as a native Xaero waypoint. Xaero then handles scaling, culling,
 * labels and hover/click exactly like a normal waypoint.
 */
public final class RiaWaypoint extends Waypoint {
    private final String layerId;
    private final String pageTitle;
    private final String iconName;

    public RiaWaypoint(DynmapShape.Point point, String layerId, String symbol, int color) {
        super((int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z()),
                displayName(point), symbol, color);
        this.layerId = layerId;
        this.pageTitle = point.label();
        this.iconName = point.icon();
        setTemporary(true);
        setPurpose(xaero.hud.minimap.waypoint.WaypointPurpose.NORMAL);
    }

    private static String displayName(DynmapShape.Point point) {
        String label = point.label();
        return label == null || label.isBlank() ? point.id() : label;
    }

    public String layerId() {
        return layerId;
    }

    @Override
    public boolean isGlobal() {
        // RIA markers are world landmarks, not local waypoints; render them at every map zoom.
        return true;
    }

    public String pageTitle() {
        return pageTitle;
    }

    public String icon() {
        return iconName;
    }

    /** Called when the underlying marker positions are refreshed. */
    public void update(DynmapShape.Point point) {
        setX((int) Math.floor(point.x()));
        setY((int) Math.floor(point.y()));
        setZ((int) Math.floor(point.z()));
    }

    public static String symbolFor(String layerId) {
        return switch (layerId) {
            case "Tori" -> "居";
            case "monthly_builds" -> "建";
            case "SRailTransitsStations" -> "站";
            case "RailTransitsStations" -> "铁";
            case "TransferTransitsStations" -> "换";
            case "markers" -> "点";
            default -> "•";
        };
    }

    public static int colorFor(String layerId) {
        return switch (layerId) {
            case "Tori" -> 0xB85450;
            case "monthly_builds" -> 0xE0A040;
            case "SRailTransitsStations" -> 0x4A90D9;
            case "RailTransitsStations" -> 0x66B2B2;
            case "TransferTransitsStations" -> 0x9B7FD4;
            case "markers" -> 0xF0F0F0;
            default -> 0xC8C8C8;
        };
    }
}
