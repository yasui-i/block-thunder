"""Recover HUD lettering from the supplied 1440p recordings. No scenery or fixed ammunition counts."""

from pathlib import Path
import argparse, subprocess
import imageio_ffmpeg
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = Path(__file__).resolve().parents[2]
DEST = ROOT / "local-assets/assets/block_thunder/textures/gui"
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("video")
parser.add_argument("video2")
parser.add_argument("cannon")
parser.add_argument("alert")
parser.add_argument("negative", help="1440p negative-G reference, 13.57.18.73")
parser.add_argument("positive", help="1440p positive-G reference, 13.57.40.74")
parser.add_argument("stall", help="1440p critical-speed message, 13.53.08.72")
args = parser.parse_args()
atlas = Image.new("RGBA", (1024, 784), (255, 255, 255, 0))


def sample(t, box, second=False):
    x, y, w, h = box
    cmd = [
        imageio_ffmpeg.get_ffmpeg_exe(),
        "-loglevel",
        "error",
        "-ss",
        str(t),
        "-i",
        second if isinstance(second,str) else args.video2 if second else args.video,
        "-vf",
        f"crop={w}:{h}:{x}:{y}",
        "-frames:v",
        "1",
        "-pix_fmt",
        "rgb24",
        "-f",
        "rawvideo",
        "pipe:1",
    ]
    return (
        np.frombuffer(subprocess.check_output(cmd), dtype="uint8")
        .reshape(h, w, 3)
        .astype(float)
    )


def byte(x):
    return np.clip(x + 0.5, 0, 255).astype("uint8")


def plate(mat, fg=255, edge=1, alpha=112):
    mask = Image.fromarray(byte(mat * 255))
    if edge == 0:
        # Keep the ink color at zero alpha too, so linear sampling cannot darken edges.
        result = Image.new("RGBA", mask.size, (fg, fg, fg, 0))
        result.putalpha(mask)
        return result
    shadow = mask.filter(ImageFilter.MaxFilter(2 * edge + 1)).filter(
        ImageFilter.GaussianBlur(0.45 * edge)
    )
    base = Image.new("RGBA", mask.size, (18, 17, 24, 0))
    base.putalpha(shadow.point(lambda a: a * alpha / 255))
    text = Image.new("RGBA", mask.size, (fg, fg, fg, 255))
    text.putalpha(mask)
    return Image.alpha_composite(base, text)


def white(f, reference=255, edge=1, alpha=112):
    # Remove video noise and only retain lighter text above the local background.
    channel = f[:, :, 1]
    bg = np.median(np.vstack([channel[:3], channel[-3:]]), axis=0)
    excess = channel - bg
    excess[channel < np.maximum(bg + 9, reference * 0.55)] = 0
    m = np.maximum(0, (excess - 6) / np.maximum(20, reference - bg - 6))
    return plate(m, 255 if edge == 0 else reference, edge, alpha)


def add(tile, x, y):
    atlas.paste(tile, (x, y))


# Estimate foreground opacity from two occurrences on different skies.
box = (1140, 158, 280, 62)
f = sample(49.55, box)
g = sample(14.8, box)


def sky(a):
    bg = np.median(np.hstack([a[:, :18, :], a[:, -18:, :]]), axis=1)
    return bg[:, None, :]


bg = sky(f)
a = 1 - np.median((g - f) / (sky(g) - bg), axis=2, keepdims=True)
a = np.clip((a - 0.08) / 0.92, 0, 1)
a[np.abs(f - bg).max(axis=2) < 18] = 0
a[np.maximum(f[:, :, 0], g[:, :, 0]) < 126] = 0
a[f[:, :, 1] > 219] = 1
color = (f - bg * (1 - a)) / np.maximum(a, 0.001)
color[a[:, :, 0] < 0.02] = [255, 90, 45]
destroyed = Image.fromarray(byte(np.concatenate([color, a * 255], axis=2)))
add(destroyed, 0, 0)
# Same 1440p baseline, sampling and draw scale as the center kill message.
# Composite the recorded red strokes over the HUD, discarding both skies.
stall = np.median([sample(t, (1024,158,512,62), args.stall) for t in (24,26,27)], axis=0)
chroma = stall[:,:,0] - stall[:,:,1]
luma = stall @ [0.2126, 0.7152, 0.0722]
mask = np.clip((chroma-20)/116,0,1) * np.clip((luma-26)/50,0,1)
mask[:10] = mask[52:] = 0
add(plate(mask,255,2,185),0,720)
hit = sample(54.4, box)[:, 92:188]
add(white(hit, 255, 2, 125), 288, 0)
# Store the graphic prefix and suffix but replace the filmed missile variant with live loadout data.
message = sample(32.6, (710, 1190, 360, 40))
prefix = white(message[:, :133], edge=0)
chinese = white(message[:, 133:191], edge=0)
suffix = white(message[:, 221:350], edge=0)


def latin(name, size=24):
    font = ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf", size)
    m = Image.new("L", (int(font.getlength(name)) + 5, 40))
    ImageDraw.Draw(m).text((1, 28), name, fill=255, font=font, anchor="ls")
    return plate(np.array(m) / 255, edge=0)


for i, label in enumerate(("120", "12", "9", "10")):
    row = 64 + i * 40
    add(prefix, 0, row)
    x = 133
    if i % 2:
        add(chinese, x, row)
        x += 57
    else:
        label = "AIM-" + label
    number = latin(label)
    add(number, x, row)
    add(suffix, x + number.width - 1, row)
for i, label in enumerate(("12A", "8B")):
    row = 144 + 40 * i
    add(prefix, 620, row)
    add(chinese, 753, row)
    number = latin(label)
    add(number, 810, row)
    add(suffix, 809 + number.width, row)
# Labels, numeric cells and side indicators from the telemetric panel.
p = sample(31.1, (0, 12, 650, 364))
q = sample(1.5, (0, 12, 650, 364))
v = sample(32.5, (0, 12, 650, 364))
for row, y in enumerate((43, 73, 103, 133, 163, 193, 240)):
    add(white(p[y - 15 : y + 15, 8:176], 232, 0, 0), 0, 230 + row * 32)
add(white(sample(26.8, (136, 238, 88, 30)), 232, 0, 0), 534, 262)


def glyph(f, x, y, w=15):
    # Isolate the bright core of each closely spaced glyph.
    channel = f[y - 15 : y + 15, x : x + w, 1]
    bg = np.median(np.hstack((channel[:2].ravel(), channel[-1:].ravel())))
    ink = np.where(channel > max(bg + 9, 125), (channel-bg-6)/max(20,226-bg), 0)
    return plate(np.pad(ink, ((4, 4), (4, 4))), 255, 0, 0)


# Monospaced value column begins at x262. Read per-digit masks, never the filmed reload field.
cells = [
    (p, 292, 135),
    (p, 262, 75),
    (p, 277, 105),
    (q, 277, 75),
    (p, 277, 165),
    (p, 307, 195),
    (p, 292, 105),
    (p, 292, 165),
    (p, 307, 105),
    (p, 307, 75),
    (p, 277, 135),
    (p, 277, 242),
    (p, 337, 75),
    (p, 352, 75),
    (p, 382, 75),
    (q, 322, 212),
    (q, 367, 212),
    (p, 487, 240),
]
cells.append((p, 532, 238))  # A from PL-12A, aligned with the baseline of 120.
for i, (f, x, y) in enumerate(cells):
    add(glyph(f, x, y), 192 + i * 32, 374)
for i, (f, x, y) in enumerate(
    ((q, 337, 212), (p, 382, 242), (p, 337, 165), (v, 457, 242), (v, 484, 242))
):
    add(glyph(f, x, y, 27), 192 + i * 40, 418)


def typeset(label, w, h, face, sz, fg=255, edge=0, opacity=0):
    m = Image.new("L", (w * 3, h * 3))
    font = ImageFont.truetype("C:/Windows/Fonts/" + face, sz * 3)
    rect = font.getbbox(label)
    pos = ((w * 3 - rect[2] - rect[0]) / 2, (h * 3 - rect[3] - rect[1]) / 2)
    ImageDraw.Draw(m).text(pos, label, fill=255, font=font)
    return plate(
        np.array(m.resize((w, h), Image.Resampling.LANCZOS)) / 255, fg, edge, opacity
    )


# The supplied footage has no isolated "重创" sample. Keep the exact recorded
# suffix and the same 37 px character spacing as the central kill message.
prefix_mask = typeset("重创", 86, 62, "msyh.ttc", 38).getchannel("A")
mask = np.zeros((62, 172))
mask[:, 4:90] = np.array(prefix_mask)/255
tail = np.asarray(destroyed).astype(float)[:, 177:258]
mask[:, 86:167] = np.maximum(mask[:, 86:167],
    np.clip((tail[:, :, 1]-97)/152, 0, 1) * tail[:, :, 3]/255)
add(plate(mask, 255, 2, 125), 550, 0)
add(typeset("弹药拦截数",206,62,"msyh.ttc",38,255,2,125),736,0)

for i, (ch, advance) in enumerate((("I", 9), ("M", 21), ("%", 21), ("B", 15))):
    add(typeset(ch, advance+8, 38, "segoeui.ttf", 26), 192 + (19 + i) * 32, 374)
add(typeset("加力", 60, 30, "msyh.ttc", 26), 464, 262)
# High-G line uses the recorded warning mask and variable digits for the lower simulated loads.
red = sample(56.7, (1170, 158, 220, 62))
overload = (red[:, 40:120, 0] - red[:, 40:120, 1] - 12) / 153
overload[52:] = 0
overload = plate(overload, 255, 2, 185)
add(overload, 196, 306)
warning = sample(3.0,(1170,158,220,62),args.alert)
add(plate((warning[:,:,0]-warning[:,:,1]-12)/153,255,2,185),736,568)
# The first five positive values never display an overload warning. Use
# their strip for the reference's limit prefix, impaired control and 11G.
for u, x, width, times in ((290,1162,156,(8.75,8.83,9.45)),
                            (452,1234,82,(11.25,11.5,11.6)),
                            (542,1320,70,(8.73,8.75,8.83))):
    rgb = np.median([sample(t,(x,158,width,62),args.positive) for t in times],axis=0)
    chroma = rgb[:,:,0] - rgb[:,:,1]
    luma = rgb @ [0.2126, 0.7152, 0.0722]
    mask = np.clip((chroma - 15) / 112,0,1) * np.clip((luma - 12) / 46,0,1)
    mask[:10] = mask[51:] = 0
    add(plate(mask,255,2,185),u,306)
for n in range(5,11):
    add(
        typeset(str(n) + "G", 74 if n == 10 else 60, 62, "segoeui.ttf", 35, 255, 2, 185), 290 + n * 66, 306
    )
# Keep the minus, digit and G together at their recorded baseline. Only the
# two signed values the aircraft can report below the warning threshold are needed.
for index, times in enumerate(((6.75, 7.75, 8.25), (9.35, 9.60, 9.80))):
    samples = [sample(t, (1288, 158, 60, 62), args.negative) for t in times]
    rgb = np.median(samples, axis=0)
    # Chroma is subsampled in the recording. Luminance restores the thin strokes
    # and keeps the dark drop shadow from becoming part of the red lettering.
    red = rgb[:, :, 0] - rgb[:, :, 1]
    luma = rgb @ [0.2126, 0.7152, 0.0722]
    mask = np.clip((red - 22) / 112, 0, 1) * np.clip((luma - 29) / 49, 0, 1)
    mask[:14] = mask[49:] = 0
    add(plate(mask, 255, 2, 185), 850 + index * 66, 234)
# Recordings confirm four messages. Rebuild clean masks to exclude moving scenery.
for i,text in enumerate(("开启","正在搜寻目标","关闭","正在追踪")):
    tile=typeset("导引头："+text,280,40,"msyh.ttc",24,255)
    box=tile.getbbox()
    add(tile.crop((box[0],0,box[2],40)),432,64+40*i if i!=3 else 588)
# 18.51.23.12 at 1440p. The visible ink starts 14 px past the message origin.
for i,text in enumerate(("需要雷达锁定","起落架：放下","起落架：收起","减速板：打开",
                         "减速板：收起","襟翼：起飞档位","襟翼：收起档位")):
    tile=typeset(text,224,40,"msyh.ttc",24)
    box=tile.getbbox()
    add(tile.crop((box[0],0,box[2],40)),256*(i%4)+12,640+40*(i//4))
gun=sample(1.75,(0,328,640,30),args.cannon)
add(white(gun[:,8:190],232,0,0),0,464)
add(white(gun[:,396:636],232,0,0),196,464)
add(typeset("／截获",88,30,"msyh.ttc",26),636,262)
add(typeset("／追踪",88,30,"msyh.ttc",26),730,262)
# Rotary sight stroke, based on InfraredHudMesh's coverage and ink tables.
dist=[0,.75,1,1.25,1.5,1.75,2,2.25,2.5,2.75,3]
offset=abs((np.arange(128)+.5)/64-1)*3
alpha=np.interp(offset,dist,[.95,.95,.939,.902,.826,.653,.41,.199,.047,0,0])
weight=np.interp(offset,dist,[.95,.95,.894,.717,.486,.248,.058,0,0,0,0])
line=np.zeros((4,128,4),float)
line[:,:,:3]=(weight/np.maximum(.001,alpha))[None,:,None]
line[:,:,3]=alpha
add(Image.fromarray(byte(line*255)),400,16)
# Target labels in tintable white, with a dark edge.
for i,name in enumerate(("F-16C","歼-10C","歼-16","导弹","MSL","J-10C","J-16","火箭")):
    add(typeset(name,112,32,"msyh.ttc",22,255,1,100),i*116,514)
# Label IDs 8..12 occupy the unpadded strip to the right of the cannon text.
for i,name in enumerate(("歼-15T","J-15T","苏-30SM2","Su-30SM2","F-15EX")):
    add(typeset(name,112,32,"msyh.ttc",21 if "30" in name else 22,255,1,100),440+i*116,464)
for i,ch in enumerate("0123456789.km"):
    tile=typeset(ch,24,32,"seguisb.ttf",23,255,1,100)
    if ch==".":
        tile=Image.new("RGBA",(24,32))
        tile.paste(typeset(ch,24,18,"seguisb.ttf",23,255,1,100),(0,14))
    add(tile,i*26,550)
# Enemy optical marker from the 1440p recording. Keep shade and outline
# separate so the team tint cannot change the neutral translucent backing.
def missile_diamond():
    y,x=np.mgrid[-16:16:0.125,-16:16:0.125]
    d=np.abs(x+.0625)+np.abs(y+.0625)
    def layer(rgb,opacity,u):
        tile=Image.new("RGBA",(32,32),rgb+(0,))
        tile.putalpha(Image.fromarray(byte(opacity.reshape(32,8,32,8).mean((1,3))*255)))
        add(tile,u,550)
    layer((25,21,30),np.where(d<=9,.57,np.where(d<=14.5,.73,0)),350)
    layer((255,255,255),(d>=9.55)&(d<=12.55),384)

missile_diamond()
for i, label in enumerate(("热焰弹","干扰箔")):
    add(typeset("-",18,30,"segoeui.ttf",26),i*128,588)
    add(typeset(label,84,30,"msyh.ttc",26),i*128+41,588)
DEST.mkdir(exist_ok=True, parents=True)
# Use unselected slots. The border and next-round arrow are drawn live.
area = (816, 1300, 930, 140)
radar = Image.fromarray(byte(sample(36.6, area)))
heat = Image.fromarray(byte(sample(23, area)))
blank = radar.crop((430, 59, 497, 126))
rails = Image.new("RGB", (5 * 67, 67))
for index, (image, x) in enumerate(((heat, 16), (radar, 292))):
    bright = blank.copy()
    bright.paste(image.crop((x + 3, 62, x + 64, 123)), (3, 3))
    dark = Image.blend(blank, bright, 0.18)
    # Spent rails retain the silhouette but lose the quantity in the corner.
    dark.paste(blank.crop((51, 45, 67, 67)), (51, 45))
    rails.paste(bright, (index * 67, 0))
    rails.paste(dark, ((index + 2) * 67, 0))
rails.paste(blank, (4 * 67, 0))
rails.save(DEST / "rails.png")
atlas.save(DEST / "flight_text.png")
(DEST / "flight_text.png.mcmeta").write_text(
    '{"texture":{"blur":true,"clamp":true}}\n', encoding="utf8"
)
