"""Create the two aircraft marks without changing either original wordmark."""
from zipfile import ZipFile, ZIP_DEFLATED

from PIL import Image, ImageDraw, ImageFont, ImageColor

from block_thunder_logo import ROOT, WIDTH, HEIGHT, INK, LOCK_INK, artwork

ASSETS = ROOT / 'logo-assets'
OUT = ASSETS / 'cutout'
PALETTE = {'black': '#000000', 'green': '#39f66e', 'ice': LOCK_INK}
# Half profiles drawn from the mod's top views. Omit underwing stores and
# probes, opening the tail gaps and canard roots for smaller reproductions.
PROFILES = {
    'j10c': [
        (0, 0), (4.4, 11), (6.5, 28), (21, 41), (21, 45.5),
        (7, 41.5), (7, 45), (40, 76.5), (40, 82.5),
        (9, 86), (6, 100), (0, 100),
    ],
    'j16': [
        (0, 0), (4.3, 11), (6, 25), (12.5, 44.5), (42.5, 68),
        (42.5, 76), (14, 71), (14, 75), (28.5, 88),
        (28.5, 93), (15.5, 90.5), (13, 87), (12, 93),
        (6, 93), (4, 86), (1.5, 98), (0, 100),
    ],
}
NAMES = {'j10c': 'J-10C', 'j16': 'J-16'}
S = 2
CX, CY = 611, 143.5
LENGTH = 136


def aircraft(key):
    half = PROFILES[key]
    outline = half + [(-x, y) for x, y in half[-2:0:-1]]
    return [(round(CX + x * LENGTH / 100, 3),
             round(CY - 3.5 + (y - 50) * LENGTH / 100, 3)) for x, y in outline]


def path(shape):
    return ' '.join('M' + 'L'.join(f'{x:g},{y:g}' for x, y in loop) + 'Z'
                    for loop in shape)


def svg(key, color):
    (_, letters), (_, accents) = artwork()
    parts = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {WIDTH} {HEIGHT}" '
             f'width="{WIDTH*S}" height="{HEIGHT*S}" role="img" aria-labelledby="title">',
             f'  <title id="title">Block Thunder · {NAMES[key]}</title>']
    # The aircraft is the counter of the O. The fill rule makes it transparent.
    letters[2][1] = aircraft(key)
    for name, fill, shapes in (('type', INK, letters), ('lock', color, accents[:-1])):
        parts.append(f'  <g id="{name}" fill="{fill}" fill-rule="evenodd">')
        parts.extend(f'    <path d="{path(shape)}"/>' for shape in shapes)
        parts.append('  </g>')
    return '\n'.join(parts + ['</svg>', ''])


def png(original, key, color):
    # Preserve the supplied lettering and the four corner alpha masks exactly.
    result = original.copy()
    if color != LOCK_INK:
        # Replace the accent only, keeping the tips of L and K intact.
        ink = ImageColor.getrgb(LOCK_INK)[0]
        mask = result.getchannel('R').point(lambda v: 255 if v == ink else 0)
        tint = Image.new('RGBA', result.size, color)
        tint.putalpha(result.getchannel('A'))
        result.paste(tint, (0, 0), mask)
    # Only rasterize the new icon, at 12x resolution with exact mirror symmetry.
    factor = 12
    left, top, w, h = (round(CX*S)-128, round(CY*S)-150, 256, 300)
    alpha = Image.new('L', (w*factor, h*factor), 255)
    ImageDraw.Draw(alpha).polygon([(round((x*S-left)*factor-.5), round((y*S-top)*factor-.5))
                                   for x, y in aircraft(key)], fill=0)
    alpha = alpha.resize((w, h), Image.Resampling.LANCZOS)
    alpha = Image.blend(alpha, alpha.transpose(Image.Transpose.FLIP_LEFT_RIGHT), .5)
    counter = Image.new('RGBA', (w, h), INK)
    counter.putalpha(alpha)
    counter.paste((0, 0, 0, 0), mask=alpha.point(lambda a: 255 if a == 0 else 0))
    result.paste(counter, (left, top))
    return result


def build():
    OUT.mkdir(exist_ok=True)
    source = Image.open(ASSETS / 'block-thunder.png').convert('RGBA')
    assert source.size == (WIDTH*S, HEIGHT*S)
    exports = []
    for key in PROFILES:
        for tone, color in PALETTE.items():
            stem = OUT / f'block-thunder-{key}-{tone}'
            stem.with_suffix('.svg').write_text(svg(key, color), encoding='utf-8')
            png(source, key, color).save(stem.with_suffix('.png'), optimize=True)
            exports.extend(stem.with_suffix(ext) for ext in ('.png', '.svg'))
    return exports

def comparison():
    # A single ground tone for all six samples so the three colors can be compared.
    board = Image.new('RGB', (1664, 1144), '#111a27')
    draw = ImageDraw.Draw(board)
    def font(name, size):
        return ImageFont.truetype(name + '.ttf', size)
    big = font('bahnschrift', 58)
    mono = font('consolab', 23)

    for col, key in enumerate(PROFILES):
        x = 32 + 803*col
        img = Image.open(OUT / f'block-thunder-{key}-ice.png')
        zoom = img.crop((1043, 109, 1401, 465)).resize((214, 213), Image.Resampling.LANCZOS)
        board.paste(zoom, (x+564, 24), zoom)
        draw.text((x+30, 82), f'{"AB"[col]}    /    BLOCK THUNDER', fill=LOCK_INK, font=mono, anchor='ls')
        draw.text((x+27, 160), NAMES[key], fill=INK, font=big, anchor='ls')
        for row, (tone, color) in enumerate(PALETTE.items()):
            y = 258 + row*287
            draw.rectangle((x, y, x+796, y+280), fill='#4b6280')
            logo = Image.open(OUT / f'block-thunder-{key}-{tone}.png')
            logo = logo.resize((628, 234), Image.Resampling.LANCZOS)
            board.paste(logo, (x+136, y+18), logo)
            draw.text((x+29, y+128), f'{"AB"[col]}{row+1}', fill=INK, font=mono, anchor='ls')
            draw.rectangle((x+30, y+143, x+67, y+148), fill=color)
    dest = OUT/'comparison.png'
    board.save(dest, optimize=True)
    return dest


if __name__ == '__main__':
    exports = build()
    exports.append(comparison())
    with ZipFile(ASSETS / 'block-thunder-cutout.zip', 'w', compression=ZIP_DEFLATED) as archive:
        for item in exports:
            archive.write(item, item.name)

