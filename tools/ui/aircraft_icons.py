"""Build inventory sprites from the production renderer's transparent captures."""
from pathlib import Path
import math
import random
import sys
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[2]
TEXTURES = ROOT / 'src/main/resources/assets/block_thunder/textures'
CONTAINERS = ROOT / 'local-assets/assets/superbwarfare/textures/vehicle_icon/container'
COUNTRY = dict(j10c='cn', j16='cn', j15t='cn', su30sm2='ru', f15ex='us',
               rafale='fr', typhoon='de', f16c='us')
HEADER_COUNTRIES = ('cn', 'ru', 'us', 'fr', 'de')
HEADER_FLAG_SIZE = (162, 18)


def flag(country):
    # Draw at 4x for the small stars and the thin border.
    im=Image.new('RGBA',(176,120),'#253038')
    d=ImageDraw.Draw(im)
    def star(x,y,r,a=-math.pi/2):
        pts=[]
        for n in range(10):
            t=a+n*math.pi/5
            radius=r if n%2==0 else r*.382
            pts.append((x+radius*math.cos(t),y+radius*math.sin(t)))
        d.polygon(pts,fill='#ffde00')
    if country=='cn':
        d.rectangle((5,5,170,114),fill='#de2910')
        star(34,34,19)
        for x,y in ((61,16),(72,28),(72,45),(61,56)):
            star(x,y,7,math.atan2(34-y,34-x))
    elif country=='us':
        d.rectangle((5,5,170,114),fill='white')
        for i in range(0,13,2):
            d.rectangle((5,5+110*i//13,170,4+110*(i+1)//13),fill='#b31942')
        d.rectangle((5,5,77,63),fill='#153565')
        for j in range(9):
            for i in range(6-j%2):
                x,y=11+12*i+6*(j%2),10+j*6
                d.ellipse((x-2,y-2,x+2,y+2),fill='#ffffff')
    else:
        colors={'ru':('white','#0039a6','#d52b1e'),'fr':('#002495','white','#ed2939'),
                'de':('#101010','#dd0000','#ffce00')}[country]
        for i,col in enumerate(colors):
            box=(5+i*55,5,5+(i+1)*55,114) if country=='fr' else (5,5+i*36,170,6+(i+1)*36)
            d.rectangle(box,fill=col)
    return im.resize((44,30),Image.Resampling.LANCZOS)


def header_flag(country):
    # Fill the nine-slot row while keeping stars round and bands pixel-aligned.
    w,h=HEADER_FLAG_SIZE
    im=Image.new('RGBA',(w,h),'#de2910')
    d=ImageDraw.Draw(im)
    if country=='cn':
        canton=flag('cn').crop((2,2,22,16))
        im.paste(canton,(2,1))
    elif country=='us':
        for n in range(13):
            d.rectangle((0,round(n*h/13),w-1,round((n+1)*h/13)-1),fill='#b31942' if n%2==0 else 'white')
        d.rectangle((0,0,35,round(7*h/13)-1),fill='#153565')
        for y in range(9):
            for x in range(6-y%2):
                d.point((2+6*x+3*(y%2),y+1),fill='white')
    else:
        colors={'ru':('white','#0039a6','#d52b1e'),'fr':('#002495','white','#ed2939'),
                'de':('#101010','#dd0000','#ffce00')}[country]
        for i,col in enumerate(colors):
            box=(i*w//3,0,(i+1)*w//3-1,h-1) if country=='fr' else (0,i*h//3,w-1,(i+1)*h//3-1)
            d.rectangle(box,fill=col)
    return im


def header():
    im=Image.new('RGB',(162,18),'#202225')
    d=ImageDraw.Draw(im)
    rand=random.Random(45)
    for y in range(1,17):
        base=(57,58,62) if y<7 else (104,78,49)
        for x in range(1,161,3):
            level=rand.randint(-10,10)+(10 if y in (1,8) else -17 if y in (6,12,16) else 0)
            d.line((x,y,min(x+2,160),y),fill=tuple(k+level for k in base))
    d.rectangle((146,3,159,14),fill='#262524',outline='#706454')
    d.rectangle((147,4,158,13),fill='#47464a')
    im.save(TEXTURES/'gui/catalog.png')
    flag_width, flag_height = HEADER_FLAG_SIZE
    atlas = Image.new('RGBA', (flag_width*len(HEADER_COUNTRIES), flag_height))
    for i, country in enumerate(HEADER_COUNTRIES):
        atlas.alpha_composite(header_flag(country), (i*flag_width, 0))
    atlas.save(TEXTURES/'gui/catalog_flags.png', optimize=True)


def build(source):
    header()
    preview=Image.new('RGB',(4*176,2*165),'#c6c6c6')
    draw=ImageDraw.Draw(preview)
    font=ImageFont.truetype('arialbd.ttf',16)
    for i,(frame,country) in enumerate(COUNTRY.items()):
        capture=Image.open(source/(frame+'.png')).convert('RGBA')
        bounds=capture.getchannel('A').point(lambda v:255 if v>40 else 0).getbbox()
        assert bounds and bounds[0]>0 and bounds[2]<capture.width, (frame,bounds)
        jet=capture.crop(bounds)
        jet.thumbnail((122,92),Image.Resampling.LANCZOS)
        sprite=Image.new('RGBA',(128,128))
        xy=((128-jet.width)//2,32+(92-jet.height)//2)
        silhouette=jet.getchannel('A').filter(ImageFilter.MaxFilter(3))
        sprite.paste((25,32,40,205),xy,silhouette)
        sprite.alpha_composite(jet,xy)
        sprite.alpha_composite(flag(country),(2,1))
        for group in (TEXTURES/'item',CONTAINERS):
            group.mkdir(exist_ok=True,parents=True)
            sprite.save(group/(frame+'.png'),optimize=True)
        x,y=(i%4)*176,(i//4)*165
        draw.rectangle((x+5,y+5,x+170,y+159),fill='#909090',outline='#777777')
        preview.paste(sprite,(x+24,y+10),sprite)
        draw.text((x+88,y+146),frame.upper(),font=font,anchor='mm',fill='white')
    preview.save(source/'inventory-preview.png')


if __name__=='__main__':
    if sys.argv[1:]==['--headers-only']:
        header()
    else:
        build(Path(sys.argv[1]) if len(sys.argv)>1 else ROOT/'.study/jeticons')
