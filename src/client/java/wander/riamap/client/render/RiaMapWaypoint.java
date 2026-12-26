package wander.riamap.client.render;

import xaero.map.mods.gui.Waypoint;

/** Map-element wrapper; this is the object Xaero's fullscreen waypoint renderer actually iterates. */
public final class RiaMapWaypoint extends Waypoint {
    private RiaWaypoint source;

    public RiaMapWaypoint(RiaWaypoint source) {
        super(new Object(), false, "RIA", 1.0);
        this.source = source;
    }

    public RiaWaypoint source() {
        return source;
    }

    @Override
    public String getName() {
        return source == null ? "RIA" : source.getName();
    }

    @Override
    public int getX() {
        return source == null ? 0 : source.getX();
    }

    @Override
    public int getY() {
        return source == null ? 64 : source.getY();
    }

    @Override
    public int getZ() {
        return source == null ? 0 : source.getZ();
    }

    @Override
    public String getSymbol() {
        return source == null ? "•" : source.getSymbol();
    }

    @Override
    public int getColor() {
        return source == null ? 0xFFFFFF : source.getColor();
    }

    @Override
    public boolean isGlobal() {
        return true;
    }

    @Override
    public boolean isTemporary() {
        return true;
    }

    @Override
    public boolean isEditable() {
        return false;
    }

    @Override
    public boolean isDisabled() {
        return false;
    }

    @Override
    public xaero.hud.minimap.waypoint.WaypointPurpose getPurpose() {
        return xaero.hud.minimap.waypoint.WaypointPurpose.NORMAL;
    }
}
