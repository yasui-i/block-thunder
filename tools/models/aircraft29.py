"""Reproject the two supplied paint kits and fit Eagle and Sukhoi store adapters."""
from pathlib import Path
from zipfile import ZipFile
import sys,json,io,math
import numpy as np
from PIL import Image,ImageDraw,ImageOps,ImageFont
from su30sm2 import ROOT,JET,TEX,MODELS,ASSETS,bones,model,shell,generate
from gear import clips

ORDER={'north':(3,2,1,0),'south':(6,7,4,5),'east':(7,3,0,4),'west':(2,6,5,1),'up':(7,6,2,3),'down':(0,1,5,4)}
CORNERS=np.array([(0,0,0),(1,0,0),(1,1,0),(0,1,0),(0,0,1),(1,0,1),(1,1,1),(0,1,1)])
def points(c):
    coords=np.array(c['origin'])+np.array(c['size'])*CORNERS
    if 'rotation' not in c:return coords
    a,b,g=np.radians(c['rotation'])*[-1,1,-1]
    co,si=math.cos,math.sin
    rot=np.array([[co(g),-si(g),0],[si(g),co(g),0],[0,0,1]])@np.array(
        [[co(b),0,si(b)],[0,1,0],[-si(b),0,co(b)]])@np.array([[1,0,0],[0,co(a),-si(a)],[0,si(a),co(a)]])
    return (coords-c['pivot'])@rot.T+c['pivot']

def cube(x,y,z,dx,dy,dz,color=0,tilt=0):
    uv={k:dict(uv=[602+6*color,644],uv_size=[3,3]) for k in ORDER}
    return dict(origin=[x-dx/2,y-dy/2,z-dz/2],size=[dx,dy,dz],uv=uv,pivot=[x,y,z],rotation=[0,0,tilt])

def decals(atlas):
    for i,color in enumerate(('#777f89','#949faa','#c2c9ce','#4e555f','#e3e8e9')):
        atlas.paste(color,(601+6*i,643,606+6*i,648))

def rails(data,su):
    def node(name):
        b=dict(name=name,pivot=[0,0,0],cubes=[])
        bones(data).append(b)
        return b['cubes']
    if su:
        b=node('doubleBelly')
        # Keep the original centre shoe against the fuselage. Two staggered
        # arms hang below it. BedrockMesh mirrors this airframe's X axis.
        for z in (4.816,66.112):
            b.append(cube(0,27.84,z,3.1,4.62,30))
            b.append(cube(0,25.85,z,3.52,1.16,28,3))
            for s in (-1,1):
                rail=z-s*3.456
                b.append(cube(s*5.28,24.35,rail,2.24,1.74,34,2))
                b.append(cube(s*5.28,23.37,rail,1.34,.62,31,0))
                for dz in (-8,8):
                    b.append(cube(s*2.72,25.68,rail+dz,6.35,1.6,3.4,1,s*17))
                    b.append(cube(s*5.28,23.96,rail+dz,2.42,2.18,3.5,1))
                    b.append(cube(s*5.28,22.94,rail+dz,1.38,.53,2.9,3))
        return
    for s,key in ((-1,'L'),(1,'R')):
        rack=node('rack'+key)
        # The four intake stores sit flush on the bare nacelles.
        # Only the outboard stations have visible launch rails.
        lower=node('lower'+key)
        for x,y,z,group in [(47,26,17,rack),(47,17,20,lower),(74,26,44,rack)]:
            d=7.5 if y==26 and x==47 else 5.2
            # Main and secondary yokes intersect the same central spine.
            # Extend the root aft under the swept leading edge of the wing.
            top=30.2 if group is lower else 36.85
            bot=y+3.15
            group.append(cube(s*x,(bot+top)/2,z+3,2.98,top-bot,27,1))
            group.append(cube(s*x,top-.88,z+7,3.42,1.88,29))
            group.append(cube(s*x,bot+.6,z,3.37,1.54,27,3))
            for j in (-1,1):
                rx=s*x+j*d
                group.append(cube(rx,y+2.25,z,2.12,1.44,35.2,2))
                group.append(cube(rx,y+1.57,z,1.13,.62,32.7,0))
                for f in (-1,1):
                    group.append(cube(s*x+j*d/2,y+3.75,z+8*f,d+1.52,1.6,3.53,1,j*19))
                    group.append(cube(rx,y+2.07,z+8*f,2.31,2.27,3.48,1))


def project(c,side,atlas,fn):
    # Recover model coordinates at the centre of every texel. Keep the original
    # alpha masks (a number of outline parts are cut out in the Dragonrise atlas).
    face=c['uv'][side]
    u,v=face['uv'];du,dv=face['uv_size']
    w,h=int(abs(du)),int(abs(dv))
    if w==0 or h==0:return
    order=np.roll(ORDER[side],-face.get('uv_rotation',0)//90)
    a,b,_,d=points(c)[order]
    yy,xx=np.mgrid[0:h,0:w]
    pos=a+(xx[...,None]+.5)/w*(b-a)+(yy[...,None]+.5)/h*(d-a)
    ix,iy=(u+np.sign(du)*(xx+.5)).astype(int),(v+np.sign(dv)*(yy+.5)).astype(int)
    current=atlas[iy,ix,:3].astype(float)
    color=fn(*pos.transpose(2,0,1),current)
    atlas[iy,ix,:3]=np.clip(color,0,255).astype('uint8')

def sample(ref,x,y):
    return ref[np.clip(y*4,0,4095).astype(int),np.clip(x*4,0,4095).astype(int)].astype(float)
def blend(tint,base,f):
    a=np.clip(f,0,1)[...,None]
    return base+(tint-base)*a

def tandem_coaming(image):
    # The window paint is also sampled along the edges of cockpit parts.
    # Restrict replacement to the legacy swatch and preserve the blue camouflage.
    scale=image.width//1024
    region=np.array(image.crop((0,0,260*scale,205*scale)))
    region[(region==[170,214,228,255]).all(axis=2)]=[77,77,81,255]
    image.paste(Image.fromarray(region),(0,0))
    # Cockpit 9 has a one-texel cyan strip across the nose of the coaming.
    # Complete the 17x4 instrument hood with the colour of its other 16 columns.
    image.paste((52,54,52,255),(62*scale,8*scale,63*scale,12*scale))
    # Cockpit 12, 14, 26, 29 use small islands outside the window region.
    for x,y,w in [(598,524,1),(591,591,4),(592,5,4),(592,526,1)]:
        for v in range(y*scale,(y+1)*scale):
            for u in range(x*scale,(x+w)*scale):
                if image.getpixel((u,v))==(170,214,228,255):
                    image.putpixel((u,v),(52,54,52,255))

def su_coaming(image):
    tandem_coaming(image)
    # Body 16 and Cockpit 27 inherited part of the belly colour during
    # reprojection. Copy the opposite sill and end caps, keeping the seams.
    image.paste(ImageOps.mirror(image.crop((175,584,184,586))),(239,17))
    image.paste(image.crop((296,175,297,177)),(211,60))
    image.paste(ImageOps.mirror(image.crop((243,175,246,176))),(271,60))
    for rect in ((71,55,81,58),(161,27,171,30)):
        image.paste((52,54,52,255),rect)

def su_fin_uv(data):
    # Use the unused atlas above the inlet panels. A single original texel
    # spans an entire fastening on the swept strip, producing a jagged seam.
    remap=[]
    for b in bones(data):
        if b['name'] not in ('VFL','VFL2'):continue
        tail=int(b['name']=='VFL2')
        for i,c in enumerate(b['cubes'][:2]):
            for side in ('east','west'):
                face=c['uv'][side]
                inner=(side=='east')!=(tail==1)
                if i==0:x,y,k=650+(tail*2+int(inner))*59,56,4
                elif inner:x,y,k=765,120+tail*155,2
                else:x,y,k=650+tail*58,120,4
                u,v=face['uv']
                w,h=face['uv_size']
                remap.append((u,v,w,h,x,y,k))
                face.update(uv=[x,y],uv_size=[k*w,k*h])
    return remap

def su_fins(data,ref,atlas,remap):
    for u,v,w,h,x,y,k in remap:
        mask=atlas[v:v+h,u:u+w,3]
        atlas[y:y+k*h,x:x+k*w,3]=mask.repeat(k,0).repeat(k,1)

    # The two islands meet along the swept leading edge. Their root-to-tip
    # axes run in opposite directions. Use the same mapping on the overlapping
    # nose strip, tip shell and rudder so the cap seam crosses them continuously.
    for b in bones(data):
        if b['name'] not in ('VFL','VFL2','VFflapL','VFflapL2'):continue
        for c in b.get('cubes',[]):
            for side in c['uv']:
                def paint(x,y,z,old):
                    inner=((x>0)&(side=='east'))|((x<0)&(side=='west'))
                    t=((y-37)/61.5).clip(0,1)
                    d=(z-57.622-(y-40.368)*.8391).clip(0,64)
                    v=np.where(inner,30+724*t,794-702*t)
                    u=np.where(inner,741-.64*v-d*10,785-.65*v+d*10)
                    val=sample(ref,(2450+u)/4,(710+v)/4)
                    # Keep neighbouring islands and the separately mapped
                    # star and lettering out of the base paint.
                    cap=np.where(inner,v>660-.128*(u-116),v<222-.128*(u-632))
                    strip=inner & (v>139) & (v<390-.54*d*10) & (d<5.7)
                    white=cap|strip
                    dark=(val[...,0]>45)&(val[...,0]<98)&(np.ptp(val,axis=-1)<28)
                    dark &= ~((~inner)&(u>450)&(u<738)&(v>574)&(v<656))
                    pale=(val[...,0]>150)&(np.ptp(val,axis=-1)<32)
                    return np.where(white[...,None],np.where(pale[...,None],val,[220,225,230]),
                        np.where(dark[...,None],.28*val+.72*np.array([71,75,82]),[71,75,82]))
                project(c,side,atlas,paint)
    # Rectify the oblique kit lettering and insignia before putting them on
    # the two high-resolution decal planes. Preserve the transparent surround.
    y,x=np.mgrid[:55,:285]
    ink=ref[710+618+((y-27)*.76-(x-142)*.136).astype(int),2450+454+x]
    alpha=np.clip((ink[...,0].astype(float)-76)*5,0,255).astype('uint8')
    atlas[887:942,716:1001,:3]=np.maximum(ink,[168,163,153])
    atlas[887:942,716:1001,3]=alpha
    emblem=Image.fromarray(ref[710+245:710+391,2450+620:2450+766]).rotate(-7,Image.Resampling.BICUBIC)
    star=np.array(emblem.resize((100,100),Image.Resampling.LANCZOS))
    mask=(star[...,0]>109)|(star[...,2].astype(float)-star[...,0]>44)
    mask[90:,86:]=False
    atlas[668:768,800:900,:3]=star
    atlas[668:768,800:900,3]=mask*255

def su_skin(data,ref,inside,remap):
    atlas=Image.open(TEX/('su30sm2'+inside+'.png')).convert('RGBA')
    decals(atlas)
    from airframe_paint import tint
    a=np.array(tint('su30sm2',atlas,Image.fromarray(ref),data))
    su_fins(data,ref,a,remap)
    result=Image.fromarray(a)
    paint_nose(result,ref)
    from su_belly import apply_belly
    apply_belly(result)
    su_coaming(result)
    return result

def paint_nose(result,ref):
    # Work on the full resolution island. Reconstruct the entire two access
    # panels between the original joints, including the curved radome seam.
    from PIL import ImageFilter
    orig=Image.fromarray(ref[1776:2140,620:1660])
    y,x=np.mgrid[:364,:1040]
    sep=217-.00375*(y-182)**2
    smooth=lambda a:np.clip(a*.25+.5,0,1)
    base=np.array(orig,dtype=float)
    # Continue the existing dark blue sweep to the edges of the image.
    panel=blend(np.array([106,150,180]),np.array([153,171,188]),smooth(x-sep))
    panel=blend(np.array([157,196,218]),panel,smooth(x-431-y*1.04))
    panel=blend(np.array([151,170,190]),panel,smooth(y-339-.65*(x-357)))
    plate=Image.fromarray(panel.astype('uint8'))
    d=ImageDraw.Draw(plate,'RGBA')
    def line(coords,strength=104):
        d.line([(x+1,y+2) for x,y in coords],(196,215,225,52),width=2)
        d.line(coords,(40,61,79,strength),width=2)
    line([(int(sep[j,0]),j) for j in range(6,359)],127)
    for s in (-1,1):
        at=lambda t:round(182+s*t)
        for h in [111,159]:
            line([(181,at(h)),(461,at(h))])
        for u in (181,236,353,469):
            line([(u,at(112)),(u,at(159))])
        # Recessed service points on each side of the central fairing.
        d.rounded_rectangle((177,min(at(88),at(100)),192,max(at(88),at(100))),radius=3,
                            fill=(132,155,171,85),outline=(75,95,111,150),width=2)
    d.rounded_rectangle((283,137,397,229),radius=9,outline=(59,81,104,151),width=2)
    plate=np.asarray(plate.filter(ImageFilter.GaussianBlur(1.2)),dtype=float)
    # Feather into the surrounding skin, retaining the original latch.
    mask=Image.new('L',orig.size)
    d=ImageDraw.Draw(mask)
    for s in (-1,1):
        d.polygon([(x,182+s*y) for x,y in [(100,0),(125,68),(178,112),(222,148),
            (325,149),(383,153),(429,202),(467,207),(466,149),(424,63),(345,29),
            (319,24),(303,0)]],255)
    weight=np.asarray(mask.filter(ImageFilter.GaussianBlur(6.2)))/255.
    cleaned=blend(plate,base,weight)
    chin=Image.fromarray(cleaned.clip(0,255).astype('uint8'))
    result.paste(chin.resize((370,157),Image.Resampling.LANCZOS),(652,476))
    # Repaint the strip of the cockpit sill which crossed the eye and the
    # top of the serial. Apply the numerals after reflection on both sides.
    port=Image.new('RGB',(244,116),'#454c57')
    port.paste(Image.fromarray(ref[518:819,1624:2700]).resize((244,90),Image.Resampling.LANCZOS),(0,8))
    pixels=np.array(port)
    yy,xx=np.mgrid[:116,:244]
    clear=((yy<29+(xx-53)*.050)&(xx>52))|((xx>=158)&(yy<74))
    clean=np.array([71,75,82])
    pixels[clear]=clean
    pixels[(yy>=72)&(xx<81)]=[94,109,129]
    pixels[((yy>=74)&(xx>=158))|(yy>=97)]=[137,178,206]
    port=Image.fromarray(pixels)
    d=ImageDraw.Draw(port)
    d.line((54,25,222,33),'#3a414c')
    for x in (151,164,211):
        d.line((x,34,x-1,73),'#3b434f')
    digits=Image.new('RGBA',(168,152))
    ImageDraw.Draw(digits).text((83,76),'82',font=ImageFont.truetype('arialbd.ttf',152),
        anchor='mm',fill='#284caa',stroke_width=5,stroke_fill='#c7d5e5')
    digits=digits.resize((38,38),Image.Resampling.LANCZOS)
    for side in (0,1):
        nose=port.copy() if side else ImageOps.mirror(port)
        nose.paste(digits,(168 if side else 38,34),digits)
        result.paste(nose,(454,644+side*131))

def chin(data):
    body=next(b for b in bones(data) if b['name']=='body')['poly_mesh']
    for i,face in enumerate(body['polys']):
        if i<20:continue
        sector=(i-20)%36
        if sector in (7,8,9,15,19,25,29):
            for t in face:
                x,y,z=body['positions'][t[0]]
                side=int(i>=56)
                pos=np.clip((z+122.3)*3.2,0,241)
                u=455+(241-pos if side else pos)
                v=644+side*131+np.clip(56-(y-40-.074*(z+122))*5.2,1,113)
                t[2]=len(body['uvs'])
                body['uvs'].append([u/1024,1-v/1024])
        if sector not in (5,6,16,17,26,27):continue
        for k in face:
            x,y,z=body['positions'][k[0]]
            u=653+np.clip((z+122.3)*4.84,0,367)
            v=554+np.clip(x*6.2,-77,77)
            k[2]=len(body['uvs'])
            body['uvs'].append([round(u/1024,7),round(1-v/1024,7)])

def panel_face(node,vertices,out,uv):
    mesh=node['poly_mesh']
    a,b,c=map(np.array,vertices[:3])
    n=np.cross(b-a,c-a)
    if np.dot(n,out)<0:
        n=-n
        vertices=[vertices[0],*vertices[:0:-1]]
    assert np.linalg.norm(n)>1e-6
    ni=len(mesh['normals'])
    mesh['normals'].append((n/np.linalg.norm(n)).round(6).tolist())
    poly=[]
    # Both sides of a thin, twisted panel must share the same diagonal.
    for point in (vertices[0],*vertices[:0:-1]):
        k=len(mesh['positions'])
        mesh['positions'].append([round(float(t),5) for t in point])
        u,v=uv(*point)
        t=len(mesh['uvs'])
        mesh['uvs'].append([round(u/1024,8),round(1-v/1024,8)])
        poly.append([k,ni,t])
    mesh['polys'].append(poly)

def sukhoi_bay(data):
    parts={b['name']:b for b in bones(data)}
    body=parts['body']
    m=body['poly_mesh']
    # Share the original skin coordinates at both ends of each replaced panel.
    rows=[]
    for k,i,j in ((37,1,2),(37,0,3),(47,1,0)):
        p=[m['positions'][t[0]] for t in m['polys'][k]]
        rows.append((p[i],p[j]))
    m['polys']=[p for i,p in enumerate(m['polys']) if i not in (37,47,73,83)]
    door=parts['qjljcg']
    door.pop('rotation',None)
    door.pop('cubes',None)
    parts['group10'].pop('cubes',None)
    door['poly_mesh']=shell('door',(0,0,0))['poly_mesh']
    well=shell('noseWell',(0,35,-69))
    bones(data).append(well)
    skin=lambda x,y,z:(653+(z+122.3)*4.84,554+x*6.2)
    steel=lambda x,y,z:(621.5,645)
    rim=lambda x,y,z:(609,645)
    edge=5.4
    def ring(index,fraction,sign):
        outer,mid=np.array(rows[index])*(1-fraction)+np.array(rows[index+1])*fraction
        shoulder=mid+(outer-mid)*(edge/outer[0])
        return [tuple(p*[sign,1,1]) for p in (mid,shoulder,outer)]
    def offset(p,h):return (p[0],p[1]+h,p[2])
    for sign in (-1,1):
        path=[ring(i,t,sign) for i,t in ((0,0),(0,.335),(0,.49),(0,.87),(1,0),
                                          (1,.27),(1,.57),(1,.82),(1,.93),(1,1))]
        for i,((a,b,c),(d,e,f)) in enumerate(zip(path,path[1:])):
            panel_face(body,[b,c,f,e],(0,-1,0),skin)
            if i in (0,len(path)-2):
                panel_face(body,[a,b,e,d],(0,-1,0),skin)
                continue
            panel_face(door,[a,b,e,d],(0,-1,0),skin)
            panel_face(door,[offset(p,.24) for p in (a,b,e,d)],(0,1,0),rim)
            panel_face(door,[b,e,offset(e,.24),offset(b,.24)],(sign,0,0),steel)
            ceiling=lambda p:(p[0],40.6,p[2])
            panel_face(well,[b,e,ceiling(e),ceiling(b)],(-sign,0,0),steel)
            panel_face(well,[ceiling(p) for p in (a,b,e,d)],(0,-1,0),steel)
            if i not in (1,len(path)-3):continue
            if i==1:lo,hi,normal=a,b,1
            else:lo,hi,normal=d,e,-1
            panel_face(well,[lo,hi,ceiling(hi),ceiling(lo)],(0,0,normal),steel)
            panel_face(door,[lo,hi,offset(hi,.24),offset(lo,.24)],(0,0,-normal),rim)
        # Low-profile stiffeners on the inside surface of the moving door.
        for index,t in ((0,.49),(0,.87),(1,.27),(1,.57),(1,.82)):
            a,b,_=ring(index,t,sign)
            d,e,_=ring(index,t+.028,sign)
            panel_face(door,[offset(p,.30) for p in (a,b,e,d)],(0,1,0),steel)
    well['cubes']=[cube(x,39.99,-69.6,.36,1.3,39,1) for x in (-4.94,4.94)]
    for sign in (-1,1):
        for z in (-87.5,-78,-68,-58,-51):
            well['cubes'].append(cube(sign*5.23,36.65,z,.35,7.7,.5,0))
    well['cubes']+=[cube(0,37.05,-54.58,2.7,7.4,2.8,0),cube(0,33.63,-54.58,8.1,1.25,1.55,1)]

# The F-15E uses the conformal tank as the outside of the intake duct.
# Section coordinates are in Bedrock units. The lower edge follows inletL
# cubes 32, 60 and 58, the upper return runs into the swept wing fillet.
# Rows run from inside the floor, around the chine and up to the roof.
EAGLE_DUCT = [
    # z       floor         chine         side low      side high     shoulder      root          inner roof
    (-30.6, (22.7,22.0), (23.1,21.64), (24.60,21.70), (24.60,38.1), (24.70,39.9), (24.72,40.4), (23.5,40.7)),
    (-22.8, (22.1,20.5), (22.9,20.20), (24.63,20.93), (24.63,38.0), (24.71,39.4), (25.03,40.4), (23.5,41.0)),
    ( -9.7, (22.1,19.6), (23.8,19.24), (24.31,20.37), (24.31,37.7), (24.86,39.1), (26.18,40.1), (23.5,41.1)),
    ( -6.7, (22.2,19.6), (23.73,19.21),(24.23,20.05), (24.23,36.8), (25.20,38.7), (26.65,40.1), (23.5,41.1)),
    ( -3.0, (22.0,19.6), (23.59,19.21),(24.05,20.68), (24.05,35.2), (25.70,37.3), (28.90,39.2), (23.5,41.1)),
    (  4.0, (21.7,19.6), (23.31,19.20),(23.91,21.20), (23.91,33.8), (26.34,35.8), (30.32,38.7), (23.5,41.1)),
    ( 13.0, (21.4,19.6), (22.96,19.20),(23.67,21.45), (23.67,33.0), (26.32,35.4), (31.70,37.3), (23.5,41.0)),
    ( 33.0, (20.6,19.6), (22.18,19.19),(23.16,21.73), (23.16,32.5), (26.50,35.1), (31.80,36.8), (23.5,40.0)),
    ( 56.0, (19.7,19.6), (21.27,19.18),(22.52,21.87), (22.52,31.7), (26.77,34.0), (31.80,35.9), (23.5,38.9)),
    ( 63.6, (19.4,19.6), (20.98,19.17),(22.32,21.95), (22.32,30.6), (26.90,32.8), (31.80,35.4), (23.5,38.4)),
    ( 74.2, (19.0,19.6), (20.56,19.17),(22.10,22.10), (22.10,28.1), (26.50,30.1), (31.10,33.3), (23.5,37.5)),
    ( 83.7, (18.5,19.6), (20.19,19.16),(21.92,22.22), (21.92,27.1), (25.90,29.2), (30.50,32.3), (20.0,35.3)),
    ( 93.4, (18.0,20.8), (19.03,20.31),(21.48,23.21), (21.48,26.6), (24.74,28.7), (29.40,31.8), (20.0,34.9)),
    (109.0, (17.0,22.6), (18.04,22.21),(20.76,24.47), (20.76,26.9), (23.93,29.4), (28.20,32.5), (19.7,33.8)),
    (120.0, (16.5,24.0), (17.37,23.57),(19.37,25.45), (20.40,27.7), (21.50,29.2), (24.00,31.4), (19.4,32.4)),
    (121.6, (16.4,24.2), (17.19,23.79),(18.77,25.64), (19.71,27.7), (20.80,29.2), (21.12,30.5), (19.3,32.2)),
]

def eagle_ducts(data):
    # The permanent skin belongs to the inlet, never to the optional tank.
    wall=shell('inletSkin',(0,24.9,19))
    wall['parent']='inlet'
    mesh=wall['poly_mesh']
    for sign in (-1,1):
        stride=len(EAGLE_DUCT[0])-1
        for i,(z,*row) in enumerate(EAGLE_DUCT):
            for j,(x,y) in enumerate(row):
                idx=len(mesh['positions'])
                mesh['positions'].append([sign*x,y,z])
                # Two independent strips in the unused part of the 2K atlas.
                u=24+(z+32)*6.0
                v=(1172 if sign<0 else 1334)+(43-y)*6.0
                mesh['uvs'].append([round(u/2048,8),round(1-v/2048,8)])
                if not i or not j:continue
                # Split the twisted quads explicitly, with outward normals on
                # both sides. BedrockMesh reverses each triangle when baking.
                a,b,c,d=idx-stride-1,idx-stride,idx,idx-1
                for tri in ((a,b,c),(a,c,d)):
                    if sign>0:tri=tri[::-1]
                    p,q,r=(np.array(mesh['positions'][n]) for n in tri)
                    normal=np.cross(r-p,q-p)
                    ni=len(mesh['normals'])
                    mesh['normals'].append((normal/np.linalg.norm(normal)).round(6).tolist())
                    mesh['polys'].append([[n,ni,n] for n in tri])
    bones(data).append(wall)
    fillet=shell('inletFairing',(0,36,-22))
    fillet['parent']='inlet'
    bones(data).append(fillet)
    for sign in (-1,1):
        rings=[]
        for z,x,y,root in ((-40.65,27.84,36.10,25.03),(-37,28.56,36.32,24.95),
                (-31.08,29.81,36.49,24.74),(-22.8,30.73,36.53,24.55),
                (-9.7,32.20,36.51,24.22),(-2.43,33.01,36.52,23.98)):
            rings.append([(sign*xx,yy,z) for xx,yy in
                          ((root-.35,34.7),(root+.12,34.87),(x-.72,y-.37),(x,y),(x-.75,y+1.3),(root-.35,38.5))])
        def colour(x,y,z):
            return (851,392) if y<35 else (882,392)
        for a,b in zip(rings,rings[1:]):
            for j,n in enumerate(((0,-1,0),(sign,-2,0),(sign,-1,0),(sign,0,0),(0,1,0),(-sign,0,0))):
                k=(j+1)%6
                panel_face(fillet,[a[j],a[k],b[k],b[j]],n,colour)
        for ring,n in ((rings[0],-1),(rings[-1],1)):
            for i in (1,2,3,4):
                panel_face(fillet,[ring[0],ring[i],ring[i+1]],(0,0,n),colour)

def duct_paint(atlas,ref):
    # Sample uninterrupted panels from the two halves of the 53 WG kit.
    # Project by Z/Y across the whole strip so the seams meet at each bend.
    py,px=np.mgrid[0:154,0:944]
    z=(px-8)/6-32
    y=43-(py-4)/6
    for port,offset in ((True,1168),(False,1330)):
        u=(2450-(z+31)*10.3).clip(855,2470).astype(int)
        v=(2818+(35-y)*10+np.maximum(0,1300-u)*.18).clip(2760,2980).astype(int)
        rgb=ref[v if port else 6144-v,u].astype(float)
        # Remove the unrelated access hatches from the donor panel under
        # the insignia. Feather in the adjacent section of the same paint.
        edge=np.minimum(np.minimum(px-179,255-px),np.minimum(py-49,133-py))
        rgb=blend(np.roll(rgb,-95,axis=1),rgb,edge/10)
        # Carry the inlet lip's blue upper edge onto the fillet.
        blue=np.array([102,124,141])+(rgb[...,0:1]-142).clip(-12,8)*.48
        tint=blend(blue,rgb,np.clip((y-28)/10,0,1)*np.clip((18-z)/24,0,1))
        tint=blend(tint,np.array([130,133,135]),np.clip((z+6)/6,0,1)+np.clip((y-29)/10,0,1))
        strip=Image.fromarray(tint.clip(0,255).astype('uint8'))
        if port:
            badge=Image.fromarray(ref[2648:2758,2212:2322])
        else:
            badge=Image.fromarray(ref[3382:3494,2212:2324]).rotate(180)
        # Key only the exterior grey connected to the crop's edges. Preserve
        # grey details inside the artwork, then downsample with alpha.
        diff=np.max(np.abs(np.asarray(badge,dtype=float)-[142,146,149]),axis=-1)
        mask=Image.fromarray(np.where(diff<24,128,255).astype("uint8")).copy()
        ImageDraw.floodfill(mask,(0,0),0)
        badge.putalpha(mask.point(lambda x:255 if x else 0))
        if not port:badge=ImageOps.mirror(badge)
        atlas.paste(badge.resize((124,140),Image.Resampling.LANCZOS),(1230 if port else 1376,868))
        badge=badge.resize((41,41),Image.Resampling.LANCZOS)
        strip.paste(badge,(128,57),badge)
        atlas.paste(strip,(16,offset))

def eagle_brake(out,ref):
    # Match the dorsal projection in eagle_skin at every point on the lid.
    # The kit maps its vent inserts separately. Fill that cutout with painted
    # grey skin from just aft of the vent, keeping the rivets and weathering.
    j,i=np.mgrid[24:490,1412:1628]
    x=(i+.5-1520)/10
    z=-6.5+(j+.5-32)*math.cos(math.radians(6.4))/10
    u=546-(z+56)*2.74
    v=345+x*2.44
    top=sample(ref,u,v)
    grey=sample(ref,u-113,345+x*1.52)
    # Match the grey spine at the hinge and the weathered engine covers
    # at the rear. Leave the blue lobes on the shoulders of the fuselage.
    grey+=np.array([148.,152.,156.])-np.median(grey,axis=(0,1))
    grey-=np.clip((z-6)/30,0,1)[...,None]*11
    fill=np.clip((u-303)/11,0,1)*np.clip((27-np.abs(v-345))/3,0,1)
    fill=np.maximum(fill,((top[...,0]<75)|(top[...,0]>188)|(top[...,0]>top[...,2]+8)))
    paint=blend(grey,top,fill)
    paint=np.where(((paint[...,2]-paint[...,0])>15)[...,None],grey,paint)
    out.paste(Image.fromarray(paint.clip(0,255).astype('uint8')),(1412,24))

def eagle_skin(data,image,ref):
    # Project the kit by model position. All adjacent wing pieces use the
    # same transform even where Dragonrise assigned rotated UV rectangles.
    a=np.array(image.convert('RGBA').resize((2048,2048),Image.Resampling.NEAREST))
    base=np.array([148.,152.,156.])
    blue=np.array([101.,126.,149.])
    def panel(u,v):
        p=sample(ref,u,v)
        bad=(p[...,0]<75)|(p[...,0]>188)|(p[...,2]<94)|(p[...,0]>p[...,2]+8)
        return np.where(bad[...,None],base,p)
    for b in bones(data):
        k=b['name']
        wing=k in ('wingL','wingR','group','group16','group17','group18')
        fin=k in ('VFL','VFR','group19','group20')
        tail=k in ('flapL','flapR')
        if not (wing or fin or tail or k in ('body','baoxingfuel','inletL','inletR')):continue
        for i,c in enumerate(b.get('cubes',[])):
            if not isinstance(c.get('uv'),dict):continue
            scaled={**c,'uv':{s:{**f,'uv':[v*2 for v in f['uv']],'uv_size':[v*2 for v in f['uv_size']]} for s,f in c['uv'].items()}}
            for side,f in scaled['uv'].items():
                if f['uv'][0]>1140 or f['uv'][1]>1160:continue
                def grey(x,y,z,old):
                    span=np.abs(x)
                    if wing:
                        u=(466-2.67*(z+3)).clip(210,475)
                        v=(243-2.52*(span-25)).clip(43,243)
                        value=panel(u,np.where(x<0,v,692-v)) if side!='down' else panel(731-(z+5)*1.7,730+(span-24)*1.38)
                        if side=='down':value=np.where((value[...,0]<112)[...,None],base,value)
                    elif fin:
                        # Outer fin has a slim diagonal of blue behind the OT
                        # markings. Inner fins have the broad swept band.
                        outer=(side=='west' and x.mean()>0) or (side=='east' and x.mean()<0)
                        if outer:
                            value=blend(blue,base,1.1-np.abs(z-109-(y-47)*.24)*.112)
                        else:
                            value=panel((879-3.9*(z-87)).clip(692,878),(711-2.28*(y-31)).clip(594,703))
                    elif tail:
                        u=(842-3.56*(span-28)).clip(690,837)
                        v=(746+3.8*(z-108)).clip(752,938)
                        value=panel(u,v) if side!='down' else base
                    else:
                        u=(546-(z+56)*2.74).clip(147,547)
                        v=345+x*2.44
                        top=panel(u,v.clip(280,411))
                        # The cut-outs in the kit are occupied by vents on
                        # its donor mesh. Continue the surrounding grey here.
                        top=np.where(((u>329)&(np.abs(v-345)<24))[...,None],base,top)
                        bottom=panel(u.clip(255,545),768+x*1.64)
                        value=blend(top,bottom,(y-29)/8)
                        value=np.where(((z>84)&(span>6))[...,None],old,value)
                    delta=(old[...,0:1]-109).clip(-16,7)
                    return np.where((old[...,0:1]<65),old,value+delta*.45)
                project(scaled,side,a,grey)
    out=Image.fromarray(a)
    def paint(rect,col):
        out.paste(col,tuple(i*2 for i in rect))
    for i,color in enumerate(('#777f89','#949faa','#c2c9ce','#4e555f','#e3e8e9')):
        paint((601+6*i,643,606+6*i,648),color)
    for y in (390,432):paint((102,y-1,107,y+3),'#dde0e2')
    def patch(x,y,rect,sz):
        im=Image.fromarray(ref[rect[1]:rect[3],rect[0]:rect[2]]).resize(tuple(i*2 for i in sz),Image.Resampling.LANCZOS)
        rgb=np.array(im).astype(float)
        mx=rgb.max(axis=-1);mn=rgb.min(axis=-1)
        ink=(mx<89)|(mn>192)
        if x==616 or y==434:ink|=mx-mn>71
        im.putalpha(Image.fromarray(ink.astype('uint8')*255))
        out.paste(im,(2*x,2*y))
    patch(616,314,(352,191,475,311),(72,72))
    patch(693,313,(406,329,598,467),(113,81))
    patch(811,315,(475,530,712,615),(149,54))
    patch(615,398,(259,157,453,188),(166,26))
    paint((840,382,864,402),'#8d939b')
    paint((870,382,895,402),'#667d93')
    for mirror in (0,1):
        nose=Image.fromarray(ref[1526:1803,2790:3920]).resize((788,188),Image.Resampling.LANCZOS)
        if mirror:nose=ImageOps.mirror(nose)
        out.paste(nose,(1236,1024+mirror*198))
    duct_paint(out,ref)
    eagle_brake(out,ref)
    clean_eagle_canopy(out)
    return out

def clean_eagle_canopy(image):
    # Two UV islands on the Eagle's windows. Keep opaque bows and seals,
    # clearing only the hand-painted pairs of square white reflections.
    for left,top,right,bottom in [(528,0,666,72),(634,194,740,216)]:
        for x in range(left,right):
            for y in range(top,bottom):
                if image.getpixel((x,y))==(255,255,255,255):
                    image.putpixel((x,y),(0,0,0,0))

def flag(b,x,y,z,w,h,region,side):
    u,v,du,dv=region
    face='west' if side>0 else 'east'
    # Signed extents keep the lettering normal on both outer faces.
    b.append(dict(origin=[x,y,z],size=[0,h,w],uv={face:dict(uv=[u+du,v],uv_size=[-du,dv])}))

def eagle(data):
    keep=[]
    for b in bones(data):
        k=b['name']
        if k=='Obb' or b.get('parent')=='Obb' or k.startswith('dummy') or k in ('bone2','bone3','NacellePos'):continue
        if k=='VFL':b['cubes'][4]['uv']={}
        if k=='inletR':
            for side,face in b['cubes'][1]['uv'].items():
                if side!='north':face.update(uv=[620,644],uv_size=[3,3])
        if k=='wingL':
            for i in (3,4,9):b['cubes'][i]['uv']={}
        if k=='guajia':
            b['cubes']=[b['cubes'][i] for i in (0,1,4)]
        if 'poly_mesh' in b:
            m=b['poly_mesh'];m['normals']=[]
            for q in m['polys']:
                a,c,d=[np.array(m['positions'][t[0]]) for t in q[:3]]
                n=np.cross(d-a,c-a)
                n=n/max(1e-9,np.linalg.norm(n))
                ix=len(m['normals']);m['normals'].append(n.round(6).tolist())
                for t in q:
                    t[1]=ix
                    if k!='body' or ix in (21,34,35,45,67,80,81,90):continue
                    x,y,z=m['positions'][t[0]]
                    if (a[2]+c[2]+d[2])/3<-109:
                        u,v=851,392
                    else:
                        # The uploaded kit has nose pointing to the right.
                        u=620+np.clip((-z-30)*4.74,0,388)
                        if ix>=46:u=1629-u
                        v=512+(99 if ix>=46 else 0)+np.clip((50-y)*2.7,2,84)
                    t[2]=len(m['uvs']);m['uvs'].append([u/1024,1-v/1024])
            if k=='body':
                # The sloped exterior shell crosses the instrument faces. Keep
                # it intact for observers, but omit these panels from seat view.
                rim={21,34,35,44,45,67,80,81,90,91}
                cover={**m,'polys':[q for i,q in enumerate(m['polys']) if i in rim]}
                keep.append(dict(name='eagleCoaming',parent=k,pivot=b['pivot'],poly_mesh=cover))
                m['polys']=[q for i,q in enumerate(m['polys']) if i not in rim]
        keep.append(b)
    geo=data['minecraft:geometry'][0]
    geo['description']['identifier']='geometry.f15ex'
    geo['bones']=keep
    marking=dict(name='tailMarkings',pivot=[0,0,0],cubes=[])
    keep.append(marking)
    # Frame the combiner in front of the first seat. The screen itself is
    # collimated by CockpitHud and remains transparent to the outside.
    fork=dict(name='eagleHUD',pivot=[0,48.3,-87.5],cubes=[])
    keep.append(fork)
    eagle_fork(fork)
    for s in (-1,1):
        for y,z,w,h,uv in [(75,122.3,6.4,6.4,(616,314,72,72)),(60,112.5,13.6,9.8,(693,313,113,81)),
                           (47,106,17,6.1,(811,315,149,54)),(83.5,121.9,13.4,2.4,(615,398,166,26))]:
            flag(marking['cubes'],s*29.05,y,z,w,h,uv,s)
        badge=dict(name='badge'+str(s),pivot=[0,0,0],cubes=[])
        flag(badge['cubes'],s*32.94,27.3,-11.6,6.1,6.9,(615 if s<0 else 688,434,62,70),s)
        next(b for b in keep if b['name']=='baoxingfuel')['cubes'].extend(badge['cubes'])
    for s,k in ((-1,'L'),(1,'R'),(0,'C')):
        tank=shell('tank'+k,(47*s,15,20))
        tank['cubes']=[cube(47*s,25,20,2.96,9.1,23,1)] if s else [cube(0,16,25,1.8,2.4,25,1)]
        mesh=tank['poly_mesh']
        axis=47*s
        y=15 if s else 9
        z=20 if s else 25
        profile=[(-43,.1),(-40,2.65),(-32,5.4),(-24,6.45),(20,6.45),(32,4.6),(39,2.5),(44,.3)]
        for j,((a,ra),(b,rb)) in enumerate(zip(profile,profile[1:])):
            for i in range(12):
                angle=(i+.5)*math.pi/6
                normal=np.array([math.cos(angle),math.sin(angle),(ra-rb)/(b-a)])
                idx=len(mesh['normals'])
                mesh['normals'].append((normal/np.linalg.norm(normal)).round(5).tolist())
                poly=[]
                for deg,depth,r in [(i,a,ra),(i,b,rb),(i+1,b,rb),(i+1,a,ra)]:
                    th=deg*math.pi/6
                    n=len(mesh['positions']);poly.append([n,idx,n])
                    mesh['positions'].append([round(axis+r*math.cos(th),5),round(y+r*math.sin(th),5),z+depth])
                    mesh['uvs'].append([(851 if j!=4 else 852)/1024,1-392/1024])
                mesh['polys'].append(poly)
        keep.append(tank)
    eagle_ducts(data)
    rails(data,False)

def eagle_fork(fork):
    # The open scissor stays pivot on this foot.
    fork['cubes']=[cube(0,47.87,-87.2,4.47,.22,.27,3)]

def load_kit(archive,key):
    with ZipFile(archive) as z:
        file=next(n for n in z.namelist() if n.endswith('/'+key+'_c.dds'))
        im=Image.open(io.BytesIO(z.read(file))).convert('RGB')
        return np.array(im.resize((4096,4096),Image.Resampling.LANCZOS))

def build(dragon,su,us):
    generate()
    data=model('su30sm2')
    chin(data)
    sukhoi_bay(data)
    rails(data,True)
    remap=su_fin_uv(data)
    for suffix in ('','_inside'):
        su_skin(data,su,suffix,remap).save(TEX/('su30sm2'+suffix+'.png'))
    def save(name,data):
        (MODELS/(name+'.json')).write_text(json.dumps(data,separators=(',',':')),encoding='utf8')
    save('su30sm2',data)
    with ZipFile(dragon) as z:
        path='assets/dragonrise_reforge/'
        jet=json.loads(z.read(path+'models/bedrock/vehicle/f15e.geo.json'))
        tex=Image.open(io.BytesIO(z.read(path+'textures/entity/f15e.png')))
        eagle(jet)
        skin=eagle_skin(jet,tex,us)
        for suffix in ('','_inside'):
            skin.save(TEX/('f15ex'+suffix+'.png'))
        save('f15ex',jet)
        gear=clips(z,'f15e')
        (JET/'gear_clips/f15ex.json').write_text(json.dumps(gear,indent=2)+'\n',encoding='utf8')
if __name__=='__main__':
    build(sys.argv[1],load_kit(sys.argv[2],'su_30sm2'),load_kit(sys.argv[3],'f_15ex'))

