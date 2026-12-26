"""tools/research/verify_tiles3.py

Locate the 128x128-block native mosaic (x 7936..8063, z 10720..10847) inside the
zoom-out tiles we fetched for 风满楼, by brute-force correlation.  This tells us
whether the block->tile formula holds at every zoom level, and exposes stale
zoom-out renders (Dynmap renders low zooms lazily).
"""
from PIL import Image
import numpy as np

A0 = 'docs/research/samples/tiles/zth-flat-a0-region'
xs, ys = [248, 249, 250, 251], [-342, -341, -340, -339]
mos = Image.new('RGB', (512, 512))
for i, tx in enumerate(xs):
    for j, ty in enumerate(ys):
        mos.paste(Image.open(f'{A0}/{tx}_{ty}.jpg').convert('RGB'), (i * 128, j * 128))

# per zoom level: tile pixel size in blocks, and expected top-left pixel of the mosaic
levels = {
    1: ('docs/research/samples/tiles/zth-flat-a1/fml_248_-338.jpg', 64, 7936, 10784),
    2: ('docs/research/samples/tiles/zth-flat-a2/fml_248_-336.jpg', 128, 7936, 10720),
    3: ('docs/research/samples/tiles/zth-flat-a3/fml_248_-336.jpg', 256, 7936, 10720),
    4: ('docs/research/samples/tiles/zth-flat-a4/fml_240_-336.jpg', 512, 7680, 10720),
    5: ('docs/research/samples/tiles/zth-flat-a5/fml_224_-320.jpg', 1024, 7168, 10208),
}

for a, (path, span, bx0, bz0) in levels.items():
    pxpb = 128 / span               # pixels per block = 128/tile_blocks
    crop = max(1, int(round(128 * pxpb)))   # mosaic side in target pixels
    ref = np.asarray(mos.resize((crop, crop), Image.BOX), dtype=np.float32)
    big = np.asarray(Image.open(path).convert('RGB'), dtype=np.float32)
    exp_dx = int(round((7936 - bx0) * pxpb))
    exp_dy = int(round((10720 - bz0) * pxpb))
    best = None
    for dy in range(-8, 9):
        for dx in range(-8, 9):
            y0, x0 = exp_dy + dy, exp_dx + dx
            if y0 < 0 or x0 < 0 or y0 + crop > big.shape[0] or x0 + crop > big.shape[1]:
                continue
            s = float(np.abs(big[y0:y0 + crop, x0:x0 + crop] - ref).mean())
            if best is None or s < best[0]:
                best = (s, dy, dx)
    ok = best[1] == 0 and best[2] == 0
    print(f'a={a}: expected offset dy={exp_dy} dx={exp_dx} -> best mad={best[0]:.2f} '
          f'at dy={best[1]:+d} dx={best[2]:+d}  {"OK" if ok else "MISALIGNED"}')
