"""Restore the 0.1.44 lower paint without reverting the later fin and cockpit UVs."""
import io
import json
import sys
from zipfile import ZipFile

import numpy as np
from PIL import Image

from airframe_paint import FACES, box_faces
from aircraft29 import ORDER, ROOT, TEX, bones, points, project, su_coaming

LAYER = ROOT / 'local-art/su30sm2-belly.png'


def lower_faces(data):
    mask = np.zeros((1024, 1024, 3), dtype=np.uint8)
    kinds = {key: i for i, group in enumerate(FACES['j16']) for key in group.split()}
    for bone in bones(data):
        name = bone['name']
        kind = kinds.get(name)
        if kind not in (0, 1, 3):
            continue
        for i, cube in enumerate(bone.get('cubes', [])):
            if name in ('wingL', 'wingL2') and i == 2 or name == 'body' and i in (65, 66, 155):
                continue
            pts = points(cube)
            for side, face in box_faces(cube, bone.get('mirror', False)).items():
                if not face.get('uv_size') or max(face['uv']) >= 640:
                    continue
                p, q, _, d = pts[list(ORDER[side])]
                n = np.cross(q-p, d-p)
                vertical = n[1] / max(np.linalg.norm(n), 1e-9)

                def select(x, y, z, old):
                    if kind == 1:
                        lower = vertical < -.42 if abs(vertical) > .42 else y < pts[:, 1].mean()
                    elif kind == 3:
                        lower = True
                    else:
                        # Carry the original nacelle colours all the way to the wing root.
                        lower = y < (35.8 if name.startswith('inlet') else 34)
                    return np.where(np.asarray(lower)[..., None], 255, old)

                project(dict(cube, uv={side: face}), side, mask, select)
    selected = mask[:, :, 0] > 0
    selected[640:, :] = False
    selected[:, 640:] = False
    # Dedicated lower nose island shared by the opening front wheel doors.
    selected[476:633, 652:1022] = True
    return selected


def extract(archive):
    with ZipFile(archive) as source:
        def read(suffix):
            path = 'assets/block_thunder/textures/jet/su30sm2' + suffix + '.png'
            return np.array(Image.open(io.BytesIO(source.read(path))).convert('RGBA'))
        original, inside = read(''), read('_inside')
        data = json.loads(source.read('assets/block_thunder/models/jet/su30sm2.json'))
    selected = lower_faces(data) & (original[:, :, 3] > 0)
    assert np.array_equal(original[selected], inside[selected]), 'cockpit texels in lower skin'
    layer = np.zeros_like(original)
    layer[selected, :3] = original[selected, :3]
    layer[selected, 3] = 255
    LAYER.parent.mkdir(exist_ok=True)
    Image.fromarray(layer).save(LAYER, optimize=True)
    print('Shared lower texels:', selected.sum())


def apply_belly(image):
    with Image.open(LAYER) as layer:
        alpha = image.getchannel('A')
        image.paste(layer, (0, 0), layer.getchannel('A'))
        image.putalpha(alpha)


if __name__ == '__main__':
    extract(sys.argv[1])
    if '--extract-only' in sys.argv:
        sys.exit(0)
    for suffix in ('', '_inside'):
        dest = TEX / ('su30sm2' + suffix + '.png')
        image = Image.open(dest).convert('RGBA')
        apply_belly(image)
        su_coaming(image)
        image.save(dest)
