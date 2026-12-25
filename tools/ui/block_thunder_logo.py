"""Render the Block Thunder wordmark as transparent SVG and PNG."""

from pathlib import Path

from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parents[2]
WIDTH, HEIGHT = 1200, 448
INK = '#f7f9fb'
LOCK_INK = '#6fe6dc'

# Letterforms use a shared 100 × 100 grid.
LETTERS = {
    'B': (
        [(0,0),(77,0),(97,14),(97,41),(83,49),(100,59),(100,85),(80,100),(0,100)],
        [(22,19),(68,19),(76,25),(76,36),(68,41),(22,41)],
        [(22,58),(71,58),(78,63),(78,75),(70,81),(22,81)],
    ),
    'L': ([(0,0),(23,0),(23,80),(100,80),(100,100),(0,100)],),
    'O': (
        [(16,0),(84,0),(100,16),(100,84),(84,100),(16,100),(0,84),(0,16)],
        [(30,20),(70,20),(77,27),(77,73),(70,80),(30,80),(23,73),(23,27)],
    ),
    'C': ([(18,0),(82,0),(100,15),(100,32),(77,32),(77,24),(71,19),(28,19),(23,24),(23,76),
           (28,81),(71,81),(77,76),(77,68),(100,68),(100,85),(82,100),(18,100),(0,86),(0,14)],),
    'K': ([(0,0),(23,0),(23,40),(37,40),(74,0),(100,0),(57,48),(100,100),(72,100),(37,60),
           (23,60),(23,100),(0,100)],),
    'T': ([(0,0),(100,0),(100,19),(61,19),(61,100),(39,100),(39,19),(0,19)],),
    'H': ([(0,0),(22,0),(22,40),(78,40),(78,0),(100,0),(100,100),(78,100),(78,60),(22,60),
           (22,100),(0,100)],),
    'U': ([(0,0),(22,0),(22,75),(29,81),(71,81),(78,75),(78,0),(100,0),(100,85),
           (82,100),(18,100),(0,85)],),
    'N': ([(0,0),(22,0),(78,65),(78,0),(100,0),(100,100),(78,100),(22,35),(22,100),(0,100)],),
    'D': (
        [(0,0),(80,0),(100,16),(100,84),(80,100),(0,100)],
        [(22,19),(71,19),(78,25),(78,75),(71,81),(22,81)],
    ),
    'E': ([(0,0),(100,0),(100,19),(22,19),(22,40),(85,40),(85,59),(22,59),(22,81),
           (100,81),(100,100),(0,100)],),
    'R': (
        [(0,0),(81,0),(99,15),(99,49),(81,64),(74,64),(100,100),(73,100),(46,64),(22,64),
         (22,100),(0,100)],
        [(22,19),(71,19),(77,24),(77,40),(71,45),(22,45)],
    ),
}

def fit(shape, x, y, w, h):
    return [[(round(x+u*w/100,2),round(y+v*h/100,2)) for u,v in contour] for contour in shape]


def word(text, x, y, height, gaps, widths):
    shapes = []
    for letter, width, gap in zip(text, widths, (*gaps, 0), strict=True):
        shapes.append(fit(LETTERS[letter], x, y, width, height))
        x += width+gap
    return shapes


def artwork():
    block = word('BLOCK', 136, 58, 171, (48,21,21,21), (164,156,172,156,168))
    thunder = word('THUNDER', 16, 278, 154, (21,)*6, (148,148,148,152,148,142,154))
    # The B falls just outside the four corners. The O doubles as the aiming mark.
    corner = [(0,0),(47,0),(47,8),(8,8),(8,36),(0,36)]
    accents = [[[(x+dx*u,y+dy*v) for u,v in corner]]
               for y,dy in ((32,1),(255,-1)) for x,dx in ((324,1),(1087,-1))]
    cx,cy = 611,143.5
    accents.append([[(cx-10,cy-10),(cx+10,cy-10),(cx+10,cy+10),(cx-10,cy+10)]])
    return [(INK,block+thunder),(LOCK_INK,accents)]


def build(output):
    layers = artwork()
    svg = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {WIDTH} {HEIGHT}" role="img" aria-labelledby="title">',
           '  <title id="title">Block Thunder</title>']
    for color, shapes in layers:
        svg.append(f'  <g fill="{color}" fill-rule="evenodd">')
        for shape in shapes:
            paths = ' '.join('M'+'L'.join(f'{x:g},{y:g}' for x,y in contour)+'Z' for contour in shape)
            svg.append(f'    <path d="{paths}"/>')
        svg.append('  </g>')
    svg += ['</svg>', '']
    output.mkdir(parents=True,exist_ok=True)
    (output/'block-thunder.svg').write_text('\n'.join(svg),encoding='utf-8')

    scale = 4
    png = Image.new('RGBA',(WIDTH*2,HEIGHT*2))
    for color, shapes in layers:
        mask = Image.new('L',(WIDTH*scale,HEIGHT*scale))
        draw = ImageDraw.Draw(mask)
        for outer,*holes in shapes:
            for contour, fill in [(outer,255),*((hole,0) for hole in holes)]:
                draw.polygon([(round(x*scale),round(y*scale)) for x,y in contour],fill=fill)
        layer = Image.new('RGBA',png.size,color)
        layer.putalpha(mask.resize(png.size,Image.Resampling.LANCZOS))
        png.alpha_composite(layer)
    png.save(output/'block-thunder.png',optimize=True)


if __name__ == '__main__':
    build(ROOT/'logo-assets')
