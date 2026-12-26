"""tools/research/verify_tiles2.py

Two independent alignment probes for the RIA flat-map tile math.

Probe A (origin): native tile (0,-1) covers blocks x 0..31, z 0..31 (4 px/block).
  Under the documented formula, the a=2 tile (0,0) covers x 0..127, z -32..95 at
  1 px/block, so the native tile must land at pixels (0..31, 32..63) of it.
  Test every candidate pixel offset and report the best match.

Probe B (风满楼): same test with the 4x4 native mosaic vs the a=2 tile, but we
  search the offset over a wide window so a constant formula error is visible
  as a specific (dx,dy).
"""
from PIL import Image
import numpy as np

def load(p, size=None):
    im = Image.open(p).convert('RGB')
    if size:
        im = im.resize(size, Image.BOX)
    return np.asarray(im, dtype=np.float32)

def best_shift(small, big, rng=64, label=''):
    """small (h,w,3) is what we expect at offset (0,0) of big."""
    h, w = small.shape[:2]
    H, W = big.shape[:2]
    best = None
    for dy in range(-rng, rng + 1):
        for dx in range(-rng, rng + 1):
            y0, x0 = dy, dx
            if y0 < 0 or x0 < 0 or y0 + h > H or x0 + w > W:
                continue
            a = big[y0:y0 + h, x0:x0 + w]
            s = float(np.abs(a - small).mean())
            if best is None or s < best[0]:
                best = (s, dy, dx)
    print(f'{label}: best mad={best[0]:.2f} at dy={best[1]} dx={best[2]}')
    return best

# ---- Probe A: origin -------------------------------------------------------
a0 = load('docs/research/samples/tiles/zth-flat-a0/origin_0_-1.jpg', (32, 32))  # a=0 -> 1 px/block
a2 = load('docs/research/samples/tiles/zth-flat-a2/origin_0_0.jpg')
best_shift(a0, a2, 96, 'origin: a=0 tile(0,-1) inside a=2 tile(0,0)')
print('  expected dy=32 dx=0')

# ---- Probe B: 风满楼 --------------------------------------------------------
A0 = 'docs/research/samples/tiles/zth-flat-a0-region'
xs, ys = [248, 249, 250, 251], [-342, -341, -340, -339]
mos = Image.new('RGB', (512, 512))
for i, tx in enumerate(xs):
    for j, ty in enumerate(ys):
        mos.paste(Image.open(f'{A0}/{tx}_{ty}.jpg').convert('RGB'), (i * 128, j * 128))
mos4 = np.asarray(mos.resize((128, 128), Image.BOX), dtype=np.float32)
a2f = load('docs/research/samples/tiles/zth-flat-a2/fml_248_-336.jpg')
best_shift(mos4, a2f, 0, 'fml: mosaic(128) vs a=2 tile (no room to shift)')
print('  (only dy=dx=0 is possible here; mad tells alignment)')
