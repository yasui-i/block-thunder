"""Build the tandem variant from the two local jets. All coordinates are model pixels."""
from pathlib import Path
import json, math
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps

ROOT=Path(__file__).resolve().parents[2]
ASSETS=ROOT/'local-assets/assets'
JET=ASSETS/'block_thunder'
TEX=JET/'textures/jet'
MODELS=JET/'models/jet'
def model(name):
    return json.loads((MODELS/(name+'.json')).read_text('utf8'))
def bones(data):
    return data['minecraft:geometry'][0]['bones']

def star(im,x,y,r):
    d=ImageDraw.Draw(im)
    for fraction,color in ((1,'#f5f5f6'),(.89,'#234379'),(.79,'#cc183a')):
        pts=[]
        for i in range(10):
            th=i*math.pi/5
            size=r*fraction*(.405 if i%2 else 1)
            pts.append((x+size*math.sin(th),y-size*math.cos(th)))
        d.polygon(pts,color)

def font(size):
    return ImageFont.truetype('arialbd.ttf',size)

def paint(src):
    a=np.array(src.convert('RGBA'))
    # Two original paint bands. Preserve alpha, cockpit glass, running lights,
    # weapons, tyres and interior instrumentation.
    x,y=np.meshgrid(np.arange(1024),np.arange(1024))
    rgb=a[:,:,:3]
    light=rgb[:,:,0].astype(int)
    paint=(x<640)&(y<635)&(a[:,:,3]>0)&(light>=108)&(light<=190)&(rgb[:,:,2]>light)&(rgb[:,:,2]-light<20)
    rgb[paint&(light<160)]=(71,75,82)
    rgb[paint&(light>=160)]=(148,190,215)
    a[(light==174)&(rgb[:,:,1]==174)&(rgb[:,:,2]==174)&(x<640)&(y<625),:3]=(74,76,82)
    out=Image.fromarray(a)
    # Registration and stars. Unused atlas space contains two projections of
    # the nose, with lettering kept legible on both sides after X reflection.
    out.paste((0,0,0,0),(704,655,1024,781))
    out.paste((0,0,0,0),(704,870,1024,970))
    star(out,850,718,46)
    d=ImageDraw.Draw(out)
    for x,y in [(195,392),(396,16)]:
        d.rounded_rectangle((x,y,x+22,y+17),radius=3,fill='#485262',outline='#613e4a')
    d.text((858,916),'МА ВМФ РОССИИ',fill='#d6d8cf',font=font(31),anchor='mm')
    for side in range(2):
        port=Image.new('RGBA',(244,122),'#474b52')
        d=ImageDraw.Draw(port)
        d.polygon([(0,94),(94,88),(188,81),(244,74),(244,122),(0,122)],fill='#96bcd8')
        for a in (20,69,125,184,215):
            d.line((a,5,a-3,105),fill='#424a59')
        d.line((10,77,235,65),fill='#444d59')
        d.polygon([(88,36),(124,33),(124,49),(88,53)],fill='#90959a')
        if side: port=ImageOps.mirror(port)
        d=ImageDraw.Draw(port)
        d.text((244-53 if side else 53,57),'82',font=font(43),anchor='mm',
               fill='#2446ac',stroke_width=2,stroke_fill='#e5edf2')
        x=244-146 if side else 146
        d.rectangle((x-13,28,x+13,43),fill='#e5e9ec')
        d.line((x-13,28,x+13,43),fill='#164a95',width=3)
        d.line((x-13,43,x+13,28),fill='#164a95',width=3)
        out.paste(port,(454,644+side*131))
    out.paste('#e4ebef',(710,800,732,830))
    out.paste('#465063',(740,800,760,830))
    out.paste('#99bcd6',(770,800,790,830))
    # The old straight J-16 shoulder strips (body cubes 40 and 69) peek
    # through under the new fillet. Keep their paint continuous underneath.
    for u,v in ((0,79),(509,117)):
        for xx in range(u,u+43):
            for yy in range(v,v+4):
                if out.getpixel((xx,yy))[0]>190:
                    out.putpixel((xx,yy),(71,75,82,255))
    skin(out)
    return out

# Each cross section is (aft, outer edge, inner blend, inner crown,
# shoulder crown, edge crown, edge belly, inner belly), in model pixels.
# The chine starts inside the original skin. Its straight side is also
# the inboard edge of the moving foreplane. Leave the original gun exposed.
CHINE = [
    (-81, 15.6, 11, 37.2, 35.5, 35.1, 34.7, 34.5),
    (-73, 17.9, 12, 38.7, 36.7, 35.6, 34.8, 34.1),
    (-66, 20.0, 13, 39.2, 37.4, 36.1, 34.7, 33.9),
    (-60, 22.6, 14, 39.9, 38.0, 36.5, 34.7, 33.4),
    (-55, 25.6, 15, 40.4, 38.7, 36.9, 34.6, 33.2),
    (-51, 28.6, 16, 40.8, 39.0, 37.4, 34.5, 33.0),
    (-48.6, 30.5, 16.8, 41.1, 39.3, 37.8, 34.4, 32.7),
    (-42, 30.5, 17, 41.4, 39.6, 37.9, 34.3, 32.3),
    (-35, 30.5, 17, 41.8, 39.7, 38.0, 34.2, 32.1),
    (-28, 30.5, 18, 42.1, 39.7, 38.0, 34.1, 31.9),
    (-21, 30.5, 18, 42.4, 39.7, 38.0, 34.0, 31.9),
    (-16, 31.7, 19, 42.4, 39.6, 37.9, 34.3, 32.1),
    (-11, 33.0, 20, 42.1, 39.4, 37.8, 34.9, 32.5),
    (-6, 34.1, 20, 41.6, 38.9, 37.3, 35.3, 33.4),
    ( 1, 34.3, 21, 40.6, 38.0, 36.7, 35.6, 34.0),
]
HINGE=(30.5,36.16,-35)
# Root and tip chord follow the supplied overhead view. The J-15T
# mixing is retained, but the overlapping carrier cubes are not used.
FOIL=[(30.38,-48.6,-22.7,1.15),(32.0,-47.3,-22.05,1.12),
      (44.0,-30.8,-16.9,.84),(51.3,-20.9,-13.8,.56)]

def uv(x,z,lower):
    return (10+(abs(x)-10)*2.15+108*int(lower),810+(z+85)*2)

def skin(out):
    # Use a dedicated, opaque atlas island. No alpha cut-outs at the
    # moving root. Different tones distinguish the hinge and the fixed fillet.
    for lower in (False,True):
        panel=Image.new('RGBA',(106,204),'#9abed6' if lower else '#474b52')
        d=ImageDraw.Draw(panel)
        def pt(x,z):
            u,v=uv(x,z,False)
            return (round(u),round(v-800))
        def line(points,color):
            d.line([pt(x,z) for x,z in points],color,width=1)
        seam='#809fb9' if lower else '#394456'
        edge='#97b8d4' if lower else '#59657a'
        d.polygon([pt(30.5,-50),pt(54,-22),pt(54,-11),pt(30.5,-21)],
                  fill='#96bad3' if lower else '#474b52')
        for a,b,c in [(-49,17,30),(-37,17,30),(-23,19,30),(-10,21,34)]:
            line([(b,a),(c,a)],seam)
        line([(x-.6,z) for z,x,*_ in CHINE[:7]],edge)
        line([(30.4,-49),(30.4,-21)],seam)
        line([(31.0,-47.4),(31.0,-22.7)],edge)
        line([(31.4,-25.2),(50.6,-15.6)],seam)
        line([(31.6,-46.4),(51.1,-19.6)],edge)
        line([(21,-45),(22,-47),(26,-47),(27,-45),(27,-40),(21,-40),(21,-45)],seam)
        for z in [-34,-32,-30,-28]:
            line([(22,z),(24.5,z)],seam)
        if not lower:
            line([(25,-18),(27,-18)],'#b89b67')
            line([(20.6,-60),(23.6,-55)],'#8893a4')
            line([(23.6,-55),(28.2,-49)],'#98a3b5')
        out.paste(panel,(108*int(lower),800))

def shell(name,pivot):
    return {'name':name,'pivot':list(pivot),'poly_mesh':{
        'normalized_uvs':True,'positions':[],'normals':[],'uvs':[],'polys':[]}}

def face(bone,points,outward,lower=False):
    mesh=bone['poly_mesh']
    a,b,c=map(np.array,points[:3])
    n=np.cross(b-a,c-a)
    assert np.linalg.norm(n)>1e-6
    n=n/np.linalg.norm(n)
    if np.dot(n,outward)<0:
        n=-n
        points=points[::-1]
    ni=len(mesh['normals'])
    mesh['normals'].append(n.round(6).tolist())
    poly=[]
    # BedrockMesh uses the reverse triangle order when baking.
    for pos in points[::-1]:
        u,v=uv(pos[0],pos[2],lower)
        index=len(mesh['positions'])
        poly.append([index,ni,index])
        mesh['positions'].append([round(float(k),5) for k in pos])
        mesh['uvs'].append([u/1024,1-v/1024])
    mesh['polys'].append(poly)

def loft(bone,rings,normal,ends):
    for a,b in zip(rings,rings[1:]):
        for i,(out,lower) in enumerate(normal):
            j=(i+1)%len(a)
            face(bone,[a[i],a[j],b[j],b[i]],out,lower)
    for r,out in zip((rings[0],rings[-1]),ends):
        for i in range(len(r)//2-1):
            face(bone,[r[i],r[i+1],r[-2-i],r[-1-i]],out)

def foreplanes(data):
    root=shell('CanardRoots',(0,HINGE[1],HINGE[2]))
    bones(data).append(root)
    for sign in (-1,1):
        rings=[]
        for z,x,inner,high,mid,top,low,floor in CHINE:
            rings.append([(sign*px,py,z) for px,py in [
                (inner,high),(inner+(x-inner)*.64,mid),(x,top),
                (x,low),(inner+(x-inner)*.64,(low+floor)*.5),(inner,floor)]])
        up,down=(0,1,0),(0,-1,0)
        loft(root,rings,[(up,False),(up,False),((sign,0,0),False),
            (down,True),(down,True),((-sign,0,0),True)],[(0,0,-1),(0,0,1)])
        wing=shell('CanardL' if sign>0 else 'CanardR',(sign*HINGE[0],*HINGE[1:]))
        rings=[]
        for x,lead,trail,h in FOIL:
            chord=trail-lead
            rings.append([(sign*x,HINGE[1]+y*h,z) for z,y in [
                (lead,.20),(lead+chord*.16,.94),(lead+chord*.56,1),(trail,.18),
                (trail,-.18),(lead+chord*.56,-.82),(lead+chord*.16,-.79),(lead,-.20)]])
        loft(wing,rings,[(up,False)]*3+[((0,0,1),False)]+[(down,True)]*3+
            [((0,0,-1),False)],[(-sign,0,0),(sign,0,0)])
        bones(data).append(wing)

def fit_combiner_base(data,carrier):
    if carrier:
        # Sit just above the sloping forward console.
        return -7.25
    # Trim the angled instrument tower along its own axis, then lower the
    # overhanging cover. Keep the screen UV and the bottom of the tower fixed.
    tower,cover=next(b for b in bones(data) if b['name']=='Cockpit')['cubes'][22:24]
    tower['size'][1]=2.16
    for field in ('origin','pivot'):
        cover[field][1]=round(cover[field][1]-.77,5)
    return 0

def combiner_fork(data,carrier=False):
    # Preserve cube indices used by the carrier's gear and dorsal brake.
    group,idx,dz,ink=('mainbody',33,14.15,[286,483]) if carrier else ('Cockpit',8,0,[590,592])
    dy=fit_combiner_base(data,carrier)
    next(b for b in bones(data) if b['name']==group)['cubes'][idx]['uv']={}
    support={'name':'CombinerFork','pivot':[0,53+dy,-100.25+dz],'cubes':[]}
    # Retain the foot. HudCombiner carries the curved rails, coaming and glazing.
    support['cubes'].append({'origin':[-1.81,round(52.26+dy,3),round(-100.4+dz,3)],'size':[3.62,.22,.24],
        'uv':{side:{'uv':ink,'uv_size':[1,2]} for side in ('north','east','up','south','west','down')}})
    bones(data).append(support)

def generate(mesh_only=False):
    data=model('j16')
    data['minecraft:geometry'][0]['description']['identifier']='geometry.su30sm2'
    parts={b['name']:b for b in bones(data)}
    body=parts['body']
    poly=body['poly_mesh']
    for i,face in enumerate(poly['polys']):
        if i<20:continue
        sector=(i-20)%36
        nose=sector in (*range(5),*range(10,15),*range(20,25))
        if not nose and sector not in (7,8,9,15,19,25,29):continue
        for vertex in face:
            x,y,z=poly['positions'][vertex[0]]
            if nose:u,v=720,813
            else:
                side=int(i>=56)
                t=(z+125)*3
                u=454+(244-t if side else t)
                v=644+side*131+(60-y)*3
            vertex[2]=len(poly['uvs'])
            poly['uvs'].append([u/1024,1-v/1024])
    # Use full height square UVs for the insignia instead of the original bar.
    for key in ('wingL','wingL2'):
        c=parts[key]['cubes'][2]
        c['origin'][0]+=5.875
        c['size'][0]=13.5
        c['origin'][2]-=1.475
        c['size'][2]=13.5
        c['uv']={'up':{'uv':[800,768],'uv_size':[100,-100]},'down':{'uv':[800,668],'uv_size':[100,100]}}
    fin=body['cubes'][65]
    fin.update(origin=[-35.35,72.2,95.8],size=[70.7,12.4,12.4])
    fin['uv']={k:{'uv':[800,668],'uv_size':[100,100]} for k in ('west','east')}
    serial=body['cubes'][66]
    serial.update(origin=[-35.35,50.05,73.2],size=[70.7,4.9,25.5],pivot=[0,52.5,85.95],rotation=[0,0,0])
    for key in ('west','east'):
        serial['uv'][key]={'uv':[716,887],'uv_size':[285,55]}
    combiner_fork(data)
    foreplanes(data)
    if mesh_only:return data
    (MODELS/'su30sm2.json').write_text(json.dumps(data,separators=(',',':')),encoding='utf8')
    for suffix in ('','_inside'):
        paint(Image.open(TEX/('j16'+suffix+'.png'))).save(TEX/('su30sm2'+suffix+'.png'))

if __name__=='__main__':generate()
