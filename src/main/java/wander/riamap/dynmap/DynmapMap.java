package wander.riamap.dynmap;

import java.util.Locale;

/**
 * A single Dynmap map layer (RIA uses the top-down {@code flat} map).
 *
 * <p>Tile addressing was derived from RIA's LiveAtlas front-end and verified against the live
 * server:
 * <pre>
 *   px = worldToMap[0] * x          (e.g. 4 px per block)
 *   py = worldToMap[5] * z          (e.g. -4 px per block)
 *   tileX = floor(px / (128 * 2^level))
 *   i = tileX &lt;&lt; level, n = tileY &lt;&lt; level
 *   url = tiles/{world}/{prefix}/{i&gt;&gt;5}_{n&gt;&gt;5}/{zoomPrefix}{i}_{n}.{format}
 * </pre>
 */
public final class DynmapMap {
    public static final int BASE_TILE_SIZE = 128;

    private final String name;
    private final String prefix;
    private final String title;
    private final String imageFormat;
    private final int tileScale;
    private final double scale;
    private final int zoomOut;
    private final int zoomIn;
    private final double[] worldToMap;

    public DynmapMap(String name, String prefix, String title, String imageFormat,
                     int tileScale, double scale, int zoomOut, int zoomIn, double[] worldToMap) {
        this.name = name;
        this.prefix = prefix == null ? "" : prefix;
        this.title = title == null ? name : title;
        this.imageFormat = normalizeFormat(imageFormat);
        this.tileScale = Math.max(0, tileScale);
        this.scale = scale;
        this.zoomOut = Math.max(0, zoomOut);
        this.zoomIn = Math.max(0, zoomIn);
        this.worldToMap = worldToMap == null || worldToMap.length < 9
                ? new double[]{1, 0, 0, 0, 0, -1, 0, 0, 0}
                : worldToMap.clone();
    }

    public String name() {
        return name;
    }

    public String prefix() {
        return prefix;
    }

    public String title() {
        return title;
    }

    public String imageFormat() {
        return imageFormat;
    }

    public int tileScale() {
        return tileScale;
    }

    public double scale() {
        return scale;
    }

    public int maxLevel() {
        return zoomOut;
    }

    public int tileSize() {
        return BASE_TILE_SIZE << tileScale;
    }

    public double pixelsPerBlock() {
        return Math.abs(worldToMap[0]);
    }

    public boolean isTopDown() {
        double ppb = pixelsPerBlock();
        if (ppb < 1.0e-9) {
            return false;
        }
        return Math.abs(worldToMap[1]) < ppb * 1.0e-6
                && Math.abs(worldToMap[3]) < ppb * 1.0e-6
                && Math.abs(worldToMap[4]) < ppb * 1.0e-6
                && Math.abs(worldToMap[5]) > 1.0e-9;
    }

    /** Picks the tile level whose resolution is closest to the requested screen scale. */
    public int levelForPixelsPerBlock(double pixelsPerBlock) {
        if (!(pixelsPerBlock > 0) || !Double.isFinite(pixelsPerBlock)) {
            return 0;
        }
        double ratio = pixelsPerBlock() / pixelsPerBlock;
        int level = (int) Math.floor(Math.log(ratio) / Math.log(2.0));
        return Math.max(0, Math.min(maxLevel(), level));
    }

    public double pixelsPerBlock(int level) {
        return pixelsPerBlock() / (double) (1 << level);
    }

    /** Size of one tile in blocks at the given level. */
    public double tileWorldSize(int level) {
        double ppb = pixelsPerBlock(level);
        return ppb <= 0 ? 0 : tileSize() / ppb;
    }

    public int tileIndex(double blockX, int level) {
        double px = worldToMap[0] * blockX;
        return floorTile(px, level);
    }

    public int tileIndexZ(double blockZ, int level) {
        // LiveAtlas flat tiles place world Z=0 at the tile bottom for level 0 and at
        // 1/2, 1/4, 1/8 ... of the left edge for deeper levels. The top edge is always Z=32.
        double tileWorld = tileWorldSize(level);
        if (!(tileWorld > 0)) {
            return 0;
        }
        // LiveAtlas names tile rows with Z increasing upwards: the tile below 0,0 is
        // 0,-1. Convert the southwards world Z into that inverted row index.
        int row = (int) Math.floor((blockZ + 32.0 - 1.0e-6) / tileWorld);
        return -row;
    }

    private int floorTile(double pixel, int level) {
        double footprint = tileSize() * (double) (1 << level);
        return (int) Math.floor(pixel / footprint);
    }

    /** World-space X of the left edge of the tile (may be the max edge if the axis is flipped). */
    public double tileMinX(int tileX, int level) {
        return applyAxis(worldToMap[0], tileX, level, true);
    }

    public double tileMaxX(int tileX, int level) {
        return applyAxis(worldToMap[0], tileX, level, false);
    }

    public double tileMinZ(int tileY, int level) {
        return -32.0 - tileY * tileWorldSize(level);
    }

    public double tileMaxZ(int tileY, int level) {
        return tileMinZ(tileY, level) + tileWorldSize(level);
    }

    private double applyAxis(double pixelsPerBlock, int tile, int level, boolean min) {
        double footprint = tileSize() * (double) (1 << level);
        double pixel0 = tile * footprint;
        double pixel1 = pixel0 + footprint;
        double a = pixel0 / pixelsPerBlock;
        double b = pixel1 / pixelsPerBlock;
        return min ? Math.min(a, b) : Math.max(a, b);
    }

    public String tileName(int tileX, int tileY, int level) {
        int i = tileX << level;
        int n = tileY << level;
        String folderX = Integer.toString(i >> 5);
        String folderY = Integer.toString(n >> 5);
        String zoomPrefix = level == 0 ? "" : "z".repeat(level) + "_";
        String fileName = zoomPrefix + i + "_" + n + "." + imageFormat;
        return (prefix.isEmpty() ? "" : prefix + "/") + folderX + "_" + folderY + "/" + fileName;
    }

    private static String normalizeFormat(String format) {
        if (format == null || format.isBlank()) {
            return "png";
        }
        String value = format.toLowerCase(Locale.ROOT);
        if (value.equals("jpeg")) {
            return "jpg";
        }
        if (!value.equals("png") && !value.equals("jpg")) {
            return "png";
        }
        return value;
    }
}
