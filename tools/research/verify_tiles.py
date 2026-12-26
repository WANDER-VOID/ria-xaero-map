"""tools/research/verify_tiles.py

Cross-zoom verification of the RIA Dynmap flat-map tile math.

Idea: a zoom-out tile (file-zoom a=2, 1 px per block) rasterises exactly the same
128x128 block area as a 4x4 block of native tiles (a=0, 4 px per block).  If our
block->tile formula is right, downsampling the 4x4 native mosaic by 4 must line
up with the a=2 tile.  We score every candidate shift and report the best one.
A wrong y offset (the suspicious "-1" / "+32 blocks" term) would show up as a
32 px vertical shift at a=2 (32 blocks * 1 px).
"""
import sys
from PIL import Image
import numpy as np

A0 = 'docs/research/samples/tiles/zth-flat-a0-region'
A2 = 'docs/research/samples/tiles/zth-flat-a2/fml_248_-336.jpg'

# native tiles 248..251 x -342..-339  => blocks x 7936..8063, z 10720..10847
xs = [248, 249, 250, 251]
ys = [-342, -341, -340, -339]
mosaic = Image.new('RGB', (4 * 128, 4 * 128))
for i, tx in enumerate(xs):
    for j, ty in enumerate(ys):
        im = Image.open(f'{A0}/{tx}_{ty}.jpg').convert('RGB')
        assert im.size == (128, 128), im.size
        mosaic.paste(im, (i * 128, j * 128))
mosaic.save('docs/research/samples/tiles/verify_a0_mosaic.png')

small = np.asarray(mosaic.resize((128, 128), Image.BOX), dtype=np.float32)
big = np.asarray(Image.open(A2).convert('RGB'), dtype=np.float32)
print('a=0 mosaic', mosaic.size, ' a=2 tile', big.shape, ' a=2 file', A2)

# score shifts of the a=2 tile relative to the downsampled mosaic
def score(dy, dx):
    h, w = 128 - abs(dy), 128 - abs(dx)
    a = big[max(0, dy):max(0, dy) + h, max(0, dx):max(0, dx) + w]
    b = small[max(0, -dy):max(0, -dy) + h, max(0, -dx):max(0, -dx) + w]
    return float(np.abs(a - b).mean())

best = None
for dy in range(-40, 41):
    for dx in range(-40, 41):
        s = score(dy, dx)
        if best is None or s < best[0]:
            best = (s, dy, dx)
print(f'best mean-abs-diff {best[0]:.2f} at shift dy={best[1]} dx={best[2]} (px at a=2 = blocks)')

for dy in (-32, -1, 0, 1, 32):
    print(f'  dy={dy:+3d}: mad={score(dy, 0):.2f}')

# Save a side-by-side for eyeballing
combo = Image.new('RGB', (128 * 3 + 16, 128), (255, 0, 255))
combo.paste(mosaic.resize((128, 128), Image.BOX), (0, 0))
combo.paste(Image.open(A2).convert('RGB'), (128 + 8, 0))
diff = Image.fromarray(np.abs(small - big).clip(0, 255).astype('uint8'))
combo.paste(diff, (2 * 128 + 16, 0))
combo = combo.resize((combo.width * 2, combo.height * 2), Image.NEAREST)
combo.save('docs/research/samples/tiles/verify_side_by_side.png')
print('wrote verify_a0_mosaic.png / verify_side_by_side.png')
