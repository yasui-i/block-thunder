"""Build the original low-poly game stores in tail-origin Bedrock coordinates."""
from pathlib import Path
import math, json
from PIL import Image, ImageDraw, ImageFont
import numpy as np

ROOT=Path(__file__).resolve().parents[2]/'local-assets/assets/block_thunder'
# Length, body radius, nose profile, fin outlines. Distances in model pixels.
SHAPES={
 'pl12a':(59,1.57,[(0,.06),(1.5,.46),(5,1.12),(8.3,1.45),(11,1.57)],
          [(45,[(36.5,1.41),(41.1,4.32),(42.45,4.32),(41.55,1.41)]),
           (45,[(52.4,1.4),(56.9,4.09),(58.25,4.09),(57.5,1.4)])]),
 'pl8b':(47,1.28,[(0,.18),(.3,.68),(1.1,1),(2.2,1.17),(4.5,1.28)],
         [(45,[(4.4,1.1),(7.8,3.34),(8,1.1)]),
          (45,[(7.95,1.13),(10,3.78),(11.25,3.55),(12.4,1.13)]),
          (45,[(33.2,1.17),(39.3,5.95),(44.6,5.95),(46.4,1.17)])]),
 'pl10':(48,1.26,[(0,.11),(.25,.59),(.82,.95),(1.58,1.23),(3,1.26)],
         [(45,[(10.6,1.11),(18.6,2.12),(38.6,2.12),(39.5,1.11)]),
          (45,[(40,1.13),(44.3,4.05),(46.6,4.05),(47.55,1.13)])]),
 'r77_1':(58,1.6,[(0,.08),(2,.66),(6,1.36),(10,1.6)],
          [(45,[(34.3,1.46),(34.95,3.31),(43.85,3.31),(44.35,1.46)])]),
 'r74m':(47,1.30,[(0,.09),(.28,.55),(.86,.91),(1.7,1.11),(3.4,1.26),(5.4,1.30)],
          [(45,[(3.9,1.1),(6.4,2.60),(7.1,2.6),(7.4,1.13)]),
           (45,[(8.1,1.16),(11.1,3.57),(12.7,3.57),(13.4,1.16)]),
           (0,[(13.5,1.19),(17,1.88),(25.8,1.19)]),
           (45,[(33.8,1.14),(39.9,5.23),(44.7,5.23),(45.7,1.14)])]),
 'r74m2':(47,1.32,[(0,.13),(.32,.64),(.83,.97),(1.65,1.1),(3.6,1.26),(6,1.32)],
          [(45,[(4,1.14),(6.6,2.72),(7.6,2.72),(7.8,1.17)]),
           (45,[(8,1.22),(11.7,3.65),(13,3.65),(13.7,1.22)]),
           (0,[(13.1,1.2),(17,2),(26,1.2)]),(45,[(34,1.16),(39.5,5.3),(45,5.3),(45.5,1.16)])]),
 'aim120d':(58,1.44,[(0,.065),(2,.54),(7,1.26),(11,1.44)],
          [(45,[(24,1.26),(31,3.99),(34.8,3.99),(36,1.26)]),
           (45,[(48,1.26),(52.6,4.25),(56.8,4.25),(57.2,1.26)])]),
 'aim9x':(48,1.06,[(0,.13),(.26,.52),(.77,.77),(1.8,.94),(4,1.06)],
          [(45,[(5,.98),(7.7,2.57),(8.8,2.57),(9,.98)]),
           (45,[(40,.96),(44.1,3.08),(47.3,3.08),(47.7,.96)])])}
# Separate nose shells, wing roots and aft sections for the French stores.
SHAPES['mica_ir']=(50,1.30,[(0,.59),(.17,.68),(.32,.73),(2.4,1.04),(4.9,1.27),(5.3,1.30)],[
    (45,[(19.0,1.22),(22.5,2.58),(40.4,2.58),(41.4,1.22)]),
    (45,[(43.7,1.22),(46.3,4.12),(48.6,4.12),(48.25,1.22)])])
SHAPES['mica_em']=(50,1.30,[(0,.1),(.45,.41),(1.6,.77),(3.3,1.09),(5.6,1.28),(6,1.30)],[
    (45,[(18.6,1.21),(22.3,2.6),(40.15,2.6),(41.5,1.21)]),
    (45,[(43.6,1.23),(46.35,4.1),(48.6,4.1),(48.15,1.23)])])
SHAPES['iris_t']=(47,1.04,[(0,.07),(.27,.61),(.83,.9),(2.1,1.04)],[
    (45,[(11.7,.92),(16.8,2.23),(33,2.23),(34.6,.92)]),
    (45,[(39.6,.95),(42.6,3.68),(45.7,3.68),(46.4,.95)])])
SHAPES['aim120c5']=SHAPES['aim120d']
SHAPES['aim120b']=(58,1.44,SHAPES['aim120d'][2],[
    (45,[(23.9,1.26),(31.6,5.05),(35.2,5.05),(36,1.26)]),
    (45,[(48,1.26),(53.4,5.12),(56.8,5.12),(57.2,1.26)])])
SHAPES['aim9m']=(47,1.04,[(0,.22),(.35,.63),(1.2,.8),(3.1,1.04)],[
    (45,[(3.6,.95),(6,2.35),(6.5,2.9),(8.3,3.1),(8.9,.95)]),
    (45,[(37.4,.95),(41.1,4.99),(46.1,4.99),(46.45,.95)])])
SHAPES['magic2']=(44,1.23,[(0,.43),(.19,.78),(.61,1.04),(1.27,1.19),(1.8,1.21),(6.2,1.23)],[
    (45,[(5.8,1.1),(7.65,3.46),(9.46,3.46),(9.75,1.1)]),
    (45,[(10.2,1.12),(10.7,3.46),(14.15,3.46),(13.18,1.12)]),
    # Split into two spars to keep the notch in each trailing edge open.
    (45,[(34.7,1.12),(36.62,3.47),(39.26,3.47),(41.72,1.12)]),
    (45,[(36.62,3.47),(38.24,5.54),(41.2,5.54),(39.26,3.47)])])
def store(key):
    length,r,profile,fins=SHAPES[key]
    ir=key in ('magic2','aim9m','mica_ir','iris_t','aim9x','r74m2','r74m','pl10','pl8b')
    tex=Image.new('RGB',(256,128),'#e3e2dc' if key.startswith('r') else '#e2e5e5' if key.startswith('pl') else '#abb3b8')
    d=ImageDraw.Draw(tex)
    def band(a,b,col):d.rectangle([int(a*4),0,int(b*4),95],col)
    band(0,5 if ir else 10,'#414747' if ir else '#f7f5ee')
    if ir:
        band(0,1.1,'#10191c');band(1.2,1.55,'#bbc3ca')
        band(2,2.3,'#969b9e');band(4,4.4,'#c9c7c0')
    for s in (10,15,length*.52,length-12,length-7):
        band(s,s+.14,'#656b6d');band(s+.25,s+.35,'#f4f3ee')
    band(14,14.8,'#d4a331')
    band(length*.62,length*.62+.72,'#855843')
    band(length-1.6,length-1,'#919191');band(length-.84,length,'#43484a')
    if key in ('r77_1','pl12a','r74m2','r74m'):
        # These skins use nearly unbroken light grey panels and narrow joints.
        band(0,length,'#dbdddb' if key!='r74m2' else '#deddd5')
        band(0,10,'#e4e5e2')
        if key=='r74m':
            band(0,1.22,'#714d37');band(1.35,1.79,'#8a8782');band(4,4.25,'#888e90')
        if key=='r74m2':
            band(0,1.40,'#ac7432')
            band(1.5,1.65,'#656668')
        for s in (10.6,15,17.6,29,length-10,length-2):
            band(s,s+.11,'#969798')
            for j in range(2,95,7):d.point((int(4*s)-1,j),'#6e6e6e')
        band(length-.8,length,'#797d7e')
    if key.startswith('pl') and key!='pl12a':
        band(0,1.18,'#152430' if ir else '#f9f8ee')
        if ir:band(2,4.8,'#283235' if key=='pl8b' else '#555c60')
        else:band(10,10.8,'#838b92')
        band(12.5,13.1,'#386889')
        for u in (17,23,29,length-4):
            for v in range(6,84,14):d.rectangle((4*u,v,4*u+2,v+1),'#747b7f')
    french=key in ('mica_em','mica_ir','magic2')
    if french:
        band(0,length,'#d0d3d5' if key=='magic2' else '#bec4ca')
        if key=='magic2':
            band(0,1.1,'#101117');band(1.2,2.6,'#474b56');band(2.7,6.25,'#90959b')
            band(19.4,21,'#858990');band(21.25,21.6,'#cca331');band(22,22.85,'#dba925')
            band(26.4,27.1,'#74543b')
            joints=(6.25,14.7,18.8,23,31.5,32.15,37.2,40.5)
        else:
            if key=='mica_ir':
                band(0,.32,'#171a20');band(.35,5.32,'#676c76')
            else:
                band(0,6,'#e9e7dc');band(6,6.34,'#8d9399')
            band(10.75,11.18,'#424850');band(13.32,13.65,'#d6a22f')
            band(14.5,14.85,'#616872');band(15.0,15.6,'#674636')
            joints=(7.75,8.25,15.8,30,41.25,44.25,48.75)
        for u in joints:
            band(u,u+.06,'#888f94')
            for j in range(3,88,5):d.point((int(4*u)-1,j),'#555b5f')
        band(length-.5,length,'#595f67')
    for y in (9,51):
        d.text((65,y),dict(aim120b='AIM-120B',aim9m='AIM-9M',magic2='R.550',mica_em='MICA EM',mica_ir='MICA IR',iris_t='IRIS-T',aim120c5='AIM-120C-5',pl12a='PL-12A',pl8b='PL-8B',pl10='PL-10',r77_1='P-77-1',r74m2='P-74M2',r74m='P-74M',aim120d='AIM-120D',aim9x='AIM-9X')[key],font=ImageFont.truetype('arialbd.ttf',7),fill='#383b42')
        for x in range(110 if key=="aim120c5" else 98,128,7):
            for i in [0,2,4]:d.line((x,y+i,x+4,y+i),'#777b7c')
        d.line((66,y+11,4*length-14,y+11),'#787c82')
    for i,c in enumerate(['#43484a','#8b9297','#e1e4e6','#a2aab1','#222528','#646b6d','#d5d9df','#59291d']):
        d.rectangle((32*i,97,32*i+31,127),c)
    mesh={k:[] for k in ('normals','positions','polys','uvs')}
    mesh['normalized_uvs']=True
    def face(pts,out,paint=0):
        pts=np.array(pts)
        a,b,c=pts[:3]
        n=np.cross(b-a,c-a);n/=np.linalg.norm(n)
        uv=paint if isinstance(paint,list) else [(16+paint*32,110)]*len(pts)
        if np.dot(n,out)<0:n=-n;pts=pts[::-1];uv=uv[::-1]
        ix=len(mesh['normals']);mesh['normals'].append(n.round(5).tolist())
        poly=[]
        for p,(u,v) in zip(pts[::-1],uv[::-1]):
            idx=len(mesh['positions']);poly.append([idx,ix,idx])
            mesh['positions'].append(p.round(5).tolist());mesh['uvs'].append([round(u/256,6),round(1-v/128,6)])
        mesh['polys'].append(poly)
    def xyz(i,r,z):
        a=i*math.pi/6
        return (r*math.cos(a),r*math.sin(a),z-length)
    rings=profile+[(length-2,r),(length-.6,.93*r),(length,.86*r)]
    for i in range(12):
        for (z,rad),(w,rad2) in zip(rings,rings[1:]):
            face([xyz(i,rad,z),xyz(i+1,rad,z),xyz(i+1,rad2,w),xyz(i,rad2,w)],xyz(i+.5,1,length),
                 [(4*z,i*7+2),(4*z,i*7+9),(4*w,i*7+9),(4*w,i*7+2)])
        for z,rad,sign,col in [(0,profile[0][1],-1,4 if ir else 2),(length,r*.65,1,7 if key=='r77_1' else 4)]:
            face([xyz(i,rad,z),xyz(i+1,rad,z),xyz(i,0,z)],(0,0,sign),col)
        face([xyz(i,.86*r,length),xyz(i+1,.86*r,length),xyz(i+1,.65*r,length),xyz(i,.65*r,length)],(0,0,1),1)
    def blade(poly,angle,color,thickness=.14):
        a=math.radians(angle)
        radial=np.array([math.cos(a),math.sin(a),0]);side=np.array([-radial[1],radial[0],0])
        sheet=[radial*h+np.array([0,0,z-length]) for z,h in poly]
        for s in (-1,1):face([v+s*side*thickness*.5 for v in sheet],s*side,color)
        avg=np.mean(sheet,axis=0)
        for a,b in zip(sheet,sheet[1:]+sheet[:1]):
            f=side*thickness*.5
            face([a+f,b+f,b-f,a-f],(a+b)*.5-avg,1)
    for axis,shape in fins:
        for a in range(axis,360,90):
            blade(shape,a,2 if key.startswith(('r','pl')) or key=='magic2' else (6 if french else 0 if ir else 3))
            if key in ('mica_ir','mica_em') and shape[0][0]>40:
                blade([(44.2,1.2),(45.4,1.78),(47.3,1.78),(48.1,1.2)],a,3,.35)
                blade([(46.65,3.98),(46.82,4.34),(47.72,4.34),(47.89,3.98)],a,3,.21)
            if key=='magic2' and shape[0][0]==34.7:
                blade([(35.8,1.1),(37.2,1.73),(39.8,1.73),(41.3,1.1)],a,3,.42)
            if key=='pl8b' and shape[0][0]>30:
                blade([(42,5.1),(42.3,5.97),(44.8,5.97),(45,5.1)],a,5,.22)
            if key=='pl10' and shape[0][0]>39:
                blade([(43.1,1.22),(44.5,1.88),(46.35,1.88),(47,1.22)],a,1,.32)
    if key=='mica_ir':
        # Recessed optical window with a metallic lip, square inner sensor and front rails.
        for i in range(12):
            face([xyz(i,.59,0),xyz(i+1,.59,0),xyz(i+1,.5,-.06),xyz(i,.5,-.06)],(0,0,-1),1)
        for w,z,col in [(.295,-.02,5),(.188,-.035,4),(.072,-.04,3)]:
            face([(x*w,y*w,z-length) for x,y in ((1,1),(1,-1),(-1,-1),(-1,1))],(0,0,-1),col)
    for a in [0,180]:
        if french:
            if key=='mica_ir':blade([(5,1.2),(5.4,1.4),(7.4,1.4),(7.8,1.2)],a,1,.14)
            if key!='magic2':blade([(8.3,1.22),(8.5,1.46),(10.4,1.46),(10.67,1.22)],a,3,.38)
            continue
        if key in ('r77_1','pl12a'):
            blade([(22,r-.08),(22.8,r+.18),(length-2.6,r+.18),(length-2,r-.08)],a,6,.56)
        else:blade([(16,r-.06),(17,r+.13),(length-3,r+.13),(length-2,r-.06)],a,6,.35)
    if key=='r77_1':
        # Open lattice: actual gaps, broad face normal to flight, four independent frames.
        for angle in range(45,360,90):
            rad=math.radians(angle)
            u=np.array([math.cos(rad),math.sin(rad),0]);v=np.array([-u[1],u[0],0]);w=np.array([0.,0.,1.])
            def spar(x,y,dx,dy,paint):
                center=u*x+v*y-w*1.95
                a,b,c=u*dx*.5,v*dy*.5,w*.55
                for normal,h,k in [(a,b,c),(b,a,c),(c,a,b)]:
                    for sign in (-1,1):
                        o=center+normal*sign
                        face([o+h+k,o-h+k,o-h-k,o+h-k],normal*sign,paint)
            for i in range(6):spar(1.46+i*.598,0,.12 if i in (0,5) else .062,1.84,0)
            for i in range(4):spar(2.955,(i-1.5)*.58,2.99,.10 if i in (0,3) else .054,5)
    model={'format_version':'1.12.0','minecraft:geometry':[{'description':{'identifier':'geometry.'+key,'texture_width':256,'texture_height':128},
           'bones':[{'name':key,'pivot':[0,0,0],'poly_mesh':mesh}]}]}
    assert np.isfinite(mesh['normals']).all()
    (ROOT/'models/jet'/f'{key}.json').write_text(json.dumps(model,separators=(',',':')),encoding='utf8')
    tex.save(ROOT/'textures/jet'/f'{key}.png')
    print(key,len(mesh['polys']))
if __name__=='__main__':
    for name in SHAPES:store(name)

