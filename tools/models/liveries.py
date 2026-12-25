"""Fit user-supplied J-10C, J-15T and J-16 paint kits to the Dragonrise UVs."""
import io, sys, json
from pathlib import Path
from zipfile import ZipFile
import numpy as np
from PIL import Image, ImageOps
from su30sm2 import combiner_fork
from aircraft29 import ROOT, TEX, MODELS, bones, model, flag, tandem_coaming
from airframe_paint import tint
from j16_intake import apply_intake

FILES={'j10c':'j_10c_c.dds','j15t':'j_15t_c.dds','j16':'j16c.dds'}
def read(name,path):
    if path.suffix.lower()=='.zip':
        with ZipFile(path) as z:
            path=io.BytesIO(z.read(next(p for p in z.namelist() if p.lower().endswith(FILES[name]))))
    return Image.open(path).convert('RGB').resize((4096,4096),Image.Resampling.LANCZOS)

def extract(ref,box,method,angle=0):
    image=ref.crop(tuple(round(c*4) for c in box))
    a=np.array(image).astype(float)
    light=a.mean(axis=-1)
    mask={'grey':(light-121)/32,'light':(light-144)/19,'dark':(94-light)/21,
          'navy':(144-light)/42,'color':(a.max(-1)-a.min(-1)-28)/50}[method]
    image.putalpha(Image.fromarray((mask.clip(0,1)*255).astype('uint8')))
    if angle:image=image.rotate(angle,resample=Image.Resampling.BICUBIC,expand=True)
    image=image.crop(image.getbbox())
    if method in ('dark','navy'):
        from scipy import ndimage
        alpha=np.array(image.getchannel('A'))
        components,_=ndimage.label(alpha>115)
        keep=np.flatnonzero(np.bincount(components.ravel())>80)
        mask=ndimage.binary_dilation(np.isin(components,keep[keep!=0]))
        # Keep the original alpha on the edges of each letter or insignia.
        alpha[~mask]=0
        image.putalpha(Image.fromarray(alpha))
    return image

def swatch(ref,box):
    # Pick an actual texel, never a mean of a seam and a painted panel.
    crop=ref.crop(tuple(round(i*4) for i in box))
    return np.array(max(crop.getcolors(crop.width*crop.height))[1])

def j10_ink(ref,box,angle=0):
    panel=swatch(ref,(420,42,500,130))
    label=ref.crop((805*4,696*4,877*4,717*4))
    ink=np.array(max((count,rgb) for count,rgb in label.getcolors(label.width*label.height)
                     if rgb[0]>panel[0]+25)[1])
    image=ref.crop(tuple(v*4 for v in box))
    alpha=((np.array(image).astype(float)-panel).mean(-1)/(ink-panel).mean()).clip(0,1)
    alpha=np.where(alpha<.42,0,np.minimum(1,alpha*1.14))
    image=Image.new('RGB',image.size,tuple(ink))
    image.putalpha(Image.fromarray(np.rint(alpha*255).astype('uint8')))
    if angle:image=image.rotate(angle,expand=True)
    return image.crop(image.getbbox())

def carrier_gun_ports(atlas):
    # The exhaust ports are painted onto the shoulder, separately from
    # the barrel mesh. Opposite shoulders have reversed longitudinal UVs.
    port=(88,160,106,170)
    starboard=(38,116,56,126)
    stencil=ImageOps.mirror(atlas.crop(port))
    atlas.paste(ImageOps.mirror(atlas.crop(starboard)),port)
    atlas.paste(stencil,starboard)

def build(frame,ref):
    data=model(frame)
    geo=data['minecraft:geometry'][0]
    geo['description']['identifier']='geometry.'+frame+'_paint'
    by={b['name']:b for b in bones(data)}
    decals=[]
    def decal(image,x,y,w,h):
        decals.append((image,x,y,w,h))
        return (x,y,w,h)
    if frame=='j16':
        badge=extract(ref,(752,252,804,281),'grey',-7)
        decal(badge,730,669,240,100)
        dark=Image.new('RGB',badge.size,(83,83,84))
        dark.putalpha(badge.getchannel('A'))
        decal(dark,730,772,240,100)
        for key in ('wingL','wingL2'):
            by[key]['cubes'][2]['uv']['down']['uv'][1]=872
        digits=decal(extract(ref,(742,322,789,345),'dark',-7),720,878,268,76)
        body=by['body']['cubes']
        body[66]['uv']={}
        for s in (-1,1):
            # The loader mirrors the entire J-16 into starboard-positive space.
            flag(body,s*35.43,47.5,78,19,6.2,digits,s)
            face=list(body[-1]['uv'].values())[0]
            face.update(uv=list(digits[:2]),uv_size=list(digits[2:]))
    elif frame=='j10c':
        by['l']['cubes'][2]['uv']['down']['uv']=[705,446]
        badge=j10_ink(ref,(503,134,550,229),-90)
        decal(badge,756,580,233,99)
        for i in (3,4):
            f=by['l']['cubes'][i]['uv']['up']
            f['uv']=[989,580]
            f['uv_size']=[-233,99]
            by['l']['cubes'][i]['uv']['down']=dict(uv=[756,679],uv_size=[233,-99],uv_rotation=180)
        serial=j10_ink(ref,(801,693,881,720))
        serial.resize((288,78),Image.Resampling.LANCZOS).save(ROOT/'src/main/resources/assets/block_thunder/textures/jet/j10c_serial.png')
    else:
        for k in ('leftinlet','rightinlet'):
            by[k]['cubes'][-1]['uv']={}
        star=extract(ref,(756,260,814,286),'color',-7)
        wing_star=extract(ref,(232,831,270,889),'color',-63.5)
        decal(wing_star.rotate(90,expand=True),892,102,50,109)
        insignia=decal(star,704,272,190,76)
        fin_number=extract(ref,(806,240,833,258),'navy',-7)
        finno=decal(fin_number,710,360,130,80)
        shark=decal(extract(ref,(758,294,802.5,350),'navy'),706,460,180,194)
        red=Image.new('RGB',(128,17),'#970f0d')
        red.paste('#efa71d',(0,11,128,17))
        stripe=decal(red,705,668,150,16)
        # Rectify the flag's slight skew in the kit before mapping to the
        # sloping side panel. This keeps the grey sheet out of its corners.
        ensign=ref.transform((108,88),Image.Transform.QUAD,
            (1858,599,1858,687,1965,695,1965,606),Image.Resampling.BICUBIC)
        warning=extract(ref,(555,157,569,170),'color')
        # Limit the ink to the number, excluding the surrounding panel seams.
        nose_number=fin_number.crop((8,10,95,71))
        # The flag spans 108 px on the 4096 sheet. Register all centres to
        # the ribbon at mid-height, then convert along the fuselage (10 px/unit).
        def offset_from_band(kit_x):
            return round((kit_x-2160)*87/108)
        flag_centre=-offset_from_band(1912)-42  # aft panel seam to band
        number_centre=50+offset_from_band(2401)
        warning_centre=50+offset_from_band(2247)
        for s,label,mark in ((1,'Left',2),(-1,'Right',16)):
            fin=by[label+'TailPlane2']['cubes']
            fin[mark]['uv']={};fin[17]['uv']={}
            flag(fin,s*29.98,59.4,88,19.5,7.6,insignia,s)
            flag(fin,s*30.01,66.8,102,7.6,4.9,finno,s)
            flag(fin,s*30.01,40,87.8,16.9,18.3,shark,s)
            flag(fin,s*27.9,68.8,98,16.2,1.8,stripe,-s)
            wing=by[label+'Wing']['cubes']
            # In the No.100 kit the wing panel runs from row 757 to
            # 973. Its 59-pixel insignia is centred at row 860. Do not
            # stretch it to fill the original 40.8-unit decal polygon.
            span=77.1
            centre=26.33+span*(860-757)/(973-757)
            length=span*59/216
            width=length*wing_star.height/wing_star.width
            badge=wing[3 if s>0 else 2]
            badge.update(origin=[s*centre-width/2,28.04,61.8-length/2],
                         size=[width,31.61-28.04,length],pivot=[s*centre,31.61,61.8],
                         rotation=[0,-s*115.5,0])
            # Mirror placement across the spine, not the lettering.
            badge['uv']['up'].update(uv=[892,211] if s>0 else [942,102],
                                     uv_size=[50,-109] if s>0 else [-50,109])
            badge['uv']['down']=dict(uv=[942,211] if s>0 else [892,102],
                                     uv_size=[-50,-109] if s>0 else [50,109])
            wing.append(dict(origin=[s*93-4.2,31.66,78.5],size=[8.4,0,5.4],uv={'up':dict(uv=[840,360],uv_size=[-130,80],uv_rotation=180)}))
        # Preserve the Dragonrise ribbon across the cockpit rail, cheeks
        # and canard roots. Expand the four original UV islands by integer
        # factors to fit the No.100 artwork without shifting the stripe.
        panels=[]
        for i,side,y in [(40,'north',866),(42,'north',929),(57,'up',700),(59,'up',765)]:
            f=by['mainbody']['cubes'][i]['uv'][side]
            u,v=f['uv']
            w,h=f['uv_size']
            size=(w*10,h*(12 if side=='north' else 10))
            panels.append((i,(u*2,v*2,(u+w)*2,(v+h)*2),size,y*2))
            f.update(uv=[708,y],uv_size=[size[0]//2,size[1]//2])
    for suffix in ('','_inside'):
        out=tint(frame,Image.open(TEX/(frame+suffix+'.png')),ref,data)
        if frame=='j15t':
            carrier_gun_ports(out)
            for i,source,size,y in panels:
                panel=out.crop(source).resize(size,Image.Resampling.NEAREST)
                # The sloping panels reverse U and the aft cheeks reverse V.
                # Allow for the canard fairing overlapping both lower edges.
                if i in (40,42):
                    for mark,centre,top,width,height in [(nose_number,number_centre,11,92,56),
                                                         (warning,warning_centre,11,43,35)]:
                        x=(centre if i==40 else size[0]-centre)-width//2
                        tile=ImageOps.mirror(mark).resize((width,height),Image.Resampling.LANCZOS)
                        panel.paste(tile,(x,top),tile.getchannel('A'))
                else:
                    x=(flag_centre if i==59 else size[0]-flag_centre)-34
                    tile=ImageOps.flip(ensign).resize((68,50),Image.Resampling.LANCZOS)
                    panel.paste(tile,(x,57))
                out.paste(panel,(1416,y))
        if frame=='j16':out.paste((0,0,0,0),(1430,1320,1992,1546))
        if frame=='j10c':out.paste((0,0,0,0),(1500,1150,1990,1410))
        for im,x,y,w,h in decals:
            out.paste(im.resize((w*2,h*2),Image.Resampling.LANCZOS),(x*2,y*2))
        if frame=='j16':
            apply_intake(out)
            # Cyan glints also occur on the coaming outside the main window mesh.
            # Only neutralize their original texels, preserving the avionics below.
            neutralize_j16(out)
        out.save(TEX/(frame+'_paint'+suffix+'.png'))
    if frame in ('j16','j15t'):combiner_fork(data,frame=='j15t')
    if frame=='j10c':j10_fork(data)
    (MODELS/(frame+'_paint.json')).write_text(json.dumps(data,separators=(',',':')),encoding='utf8')

def j10_fork(data):
    # Stop the old side walls at the projector, below the new aperture.
    tower=next(b for b in bones(data) if b['name']=='hud')['cubes'][0]
    tower['uv'].pop('up')
    tower['size'][1]=5.98

def neutralize_j16(out):
    tandem_coaming(out)
    # Two low-visibility escape markings on each side of the cockpit.
    for x,y in [(206,8),(256,16),(258,116),(306,106)]:
        for v in range(y,y+6):
            for u in range(x,x+6):
                r,g,b,a=out.getpixel((u,v))
                if min(r,g,b)>180 and a==255:
                    out.putpixel((u,v),(141,142,148,255) if r>208 else (125,126,132,255))

if __name__=='__main__':
    if len(sys.argv)!=4:sys.exit('liveries.py J10C.zip J15T.zip J16.zip')
    for frame,path in zip(FILES,sys.argv[1:]):
        build(frame,read(frame,Path(path)))

