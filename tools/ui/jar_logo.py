"""Resize the approved square artwork for the NeoForge mod list."""

from PIL import Image

from block_thunder_logo import ROOT


SIZE = (128, 128)
SOURCE = ROOT / 'logo-assets/block-thunder-jar-source.png'
DESTINATION = ROOT / 'src/main/resources/block_thunder_logo.png'


def render():
    with Image.open(SOURCE) as image:
        if image.width != image.height:
            raise ValueError(f'Expected square artwork, got {image.size}')
        return image.convert('RGBA').resize(SIZE, Image.Resampling.LANCZOS)


if __name__ == '__main__':
    render().save(DESTINATION, optimize=True)
