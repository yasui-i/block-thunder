"""Extract just the J-16 ducts from the local 0.1.44 paint, including both grilles."""
import io
import json
import sys
from zipfile import ZipFile

import numpy as np
from PIL import Image

from aircraft29 import ROOT, bones, project
from airframe_paint import J16_ENGINE_START, box_faces

LAYER = ROOT / 'local-art/j16-intake.png'


def intake_mask(data):
    # The 2048 paint uses a 1024 UV grid. Both mirrored grille decals belong
    # to inletL2, and some duct faces continue onto the aft titanium covers.
    selected = np.zeros((2048, 2048, 3), dtype=np.uint8)

    def forward(x, y, z, old):
        return np.where((z < J16_ENGINE_START)[..., None], 255, old)

    for bone in bones(data):
        if bone['name'] not in ('inletL', 'inletL2'):
            continue
        for cube in bone['cubes']:
            for side, face in box_faces(cube, bone.get('mirror', False)).items():
                uv = dict(face, uv=[2*v for v in face['uv']], uv_size=[2*v for v in face['uv_size']])
                project(dict(cube, uv={side: uv}), side, selected, forward)
    return selected[..., 0] > 0


def extract(archive):
    with ZipFile(archive) as source:
        if b'Implementation-Version: 0.1.44' not in source.read('META-INF/MANIFEST.MF').splitlines():
            raise ValueError('Use Block Thunder 0.1.44 as the J-16 intake source')

        def read(suffix):
            name = 'assets/block_thunder/textures/jet/j16_paint' + suffix + '.png'
            return np.array(Image.open(io.BytesIO(source.read(name))).convert('RGBA'))
        data = json.loads(source.read('assets/block_thunder/models/jet/j16_paint.json'))
        original, inside = read(''), read('_inside')
    selected = intake_mask(data) & (original[..., 3] > 0)
    if selected.sum() != 182938 or not np.array_equal(original[selected], inside[selected]):
        raise ValueError('Expected the 0.1.44 J-16 intake layout on both skins')
    original[~selected] = 0
    LAYER.parent.mkdir(exist_ok=True)
    Image.fromarray(original).save(LAYER, optimize=True)
    print('J-16 intake texels:', selected.sum())


def apply_intake(image):
    with Image.open(LAYER) as layer:
        image.paste(layer, (0, 0), layer.getchannel('A'))


if __name__ == '__main__':
    extract(sys.argv[1])
