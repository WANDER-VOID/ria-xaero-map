package wander.riamap.render;

/** Maps world block coordinates to GUI coordinates using Xaero's world-map camera. */
public record WorldView(double centerX, double centerZ, double scale, int width, int height) {
    public WorldView {
        if (!Double.isFinite(centerX) || !Double.isFinite(centerZ) || !(scale > 0)
                || width <= 0 || height <= 0) {
            throw new IllegalArgumentException("invalid world view");
        }
    }

    public double screenX(double worldX) {
        return (worldX - centerX) * scale + width / 2.0;
    }

    public double screenY(double worldZ) {
        return (worldZ - centerZ) * scale + height / 2.0;
    }

    public double worldX(double screenX) {
        return (screenX - width / 2.0) / scale + centerX;
    }

    public double worldZ(double screenY) {
        return (screenY - height / 2.0) / scale + centerZ;
    }

    public double minWorldX() {
        return centerX - width / (2.0 * scale);
    }

    public double maxWorldX() {
        return centerX + width / (2.0 * scale);
    }

    public double minWorldZ() {
        return centerZ - height / (2.0 * scale);
    }

    public double maxWorldZ() {
        return centerZ + height / (2.0 * scale);
    }
}
