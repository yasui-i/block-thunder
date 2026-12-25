"""Import user-supplied airframes. Rebuild exterior panels and rig in Bedrock model pixels."""
import json, base64, io, sys, math
from pathlib import Path
from zipfile import ZipFile
import numpy as np
from PIL import Image, ImageDraw, ImageFont
import gear

BASE=Path(__file__).resolve().parents[2]
ROOT=BASE/'local-assets/assets/block_thunder'
ASH=ZipFile(sys.argv[1])
DR=ZipFile(sys.argv[2])
BB=json.loads(ASH.read('assets/ashvehicles/bbmodel/entity/eurofighter.bbmodel'))
PARTS={c['uuid']:c for c in BB['elements']}
SIZE=2048
FACES=('north','east','south','west','up','down')
COLORS=['#a6b0b5','#919ca3','#7f8b94','#64727b','#3a454d','#252933','#c8d3d4','#55626a',
        '#d6a031','#869296','#4c4d50','#78736e','#927a61','#272729','#d26336','#c9b89a',
        '#cf534a','#54b78c','#aeb9c0','#919699','#869193','#6d787b','#bac2c6','#555960']
def rect_uv(x,y,w,h):
    return dict(uv=[x,y],uv_size=[w,h])
def paint(col):
    return rect_uv(1550+16*(col%12),12+16*(col//12),4,4)
def bone(name,parent=None,**features):
    b=dict(name=name,pivot=[0,0,0],**features)
    if parent:b['parent']=parent
    bones.append(b)
    return b
def cube(b,pos,size,col,rot=None,pivot=None):
    c=dict(origin=[round(v-s/2,5) for v,s in zip(pos,size)],size=size,
           uv={face:paint(col) if isinstance(col,int) else col for face in FACES})
    if rot is not None:c.update(pivot=pivot if pivot is not None else pos,rotation=rot)
    b.setdefault('cubes',[]).append(c)
    return c
def face(b,pts,normal,col):
    mesh=b.setdefault('poly_mesh',dict(normals=[],positions=[],polys=[],uvs=[]))
    a=np.array(pts,dtype=float)
    n=np.cross(a[1]-a[0],a[2]-a[0])
    if np.linalg.norm(n)<1e-6:raise ValueError(b['name'])
    n/=np.linalg.norm(n)
    uvs=[paint(col)['uv']]*len(pts) if isinstance(col,int) else col
    if n@normal>0:a=a[::-1];uvs=uvs[::-1]
    else:n=-n
    ni=len(mesh['normals']);mesh['normals'].append(n.round(6).tolist());poly=[]
    for point,(u,v) in zip(a,uvs):
        i=len(mesh['positions']);poly.append([i,ni,i])
        mesh['positions'].append(point.round(5).tolist());mesh['uvs'].append([round(u,4),round(SIZE-v,4)])
    mesh['polys'].append(poly)
def slab(b,outline,normal,depth,top,bottom,edge):
    points=np.array(outline,float);n=np.array(normal,float)
    o=points.mean(axis=0)
    front,back=points+n*depth*.5,points-n*depth*.5
    face(b,front,n,top);face(b,back,-n,bottom)
    for i in range(len(points)):
        j=(i+1)%len(points)
        face(b,[front[i],back[i],back[j],front[j]],(points[i]+points[j])/2-o,edge)
def tube(b,rings,cols,n=12):
    def pt(i,ring):
        x,y,z,r=ring;a=(i+.5)*math.tau/n
        return (x+r*math.cos(a),y+r*math.sin(a),z)
    for i in range(n):
        for j,(a,c) in enumerate(zip(rings,rings[1:])):
            p=pt(i,a);q=pt(i+1,a)
            face(b,[p,q,pt(i+1,c),pt(i,c)],(p[0]-a[0],p[1]-a[1],0),cols[j%len(cols)])
        for r,sign,col in ((rings[0],-1,cols[0]),(rings[-1],1,cols[-1])):
            face(b,[pt(i,r),pt(i+1,r),r[:3]],(0,0,sign),col)
def base_atlas(texture):
    global atlas,pen
    atlas=Image.new('RGBA',(SIZE,SIZE))
    atlas.paste(texture,(0,0))
    pen=ImageDraw.Draw(atlas)
    for i,col in enumerate(COLORS):
        u,v=paint(i)['uv'];pen.rectangle((u-3,v-3,u+8,v+8),col)
    # Annular exhaust liner and hub, separate cold and lit states.
    for pos,lit in enumerate([False,True]):
        x=1630+pos*174;y=134
        for rad,color in [(78,'#2f3034'),(72,'#645e5e'),(70,'#302e32'),(66,'#e7804a' if lit else '#212024')]:
            pen.ellipse((x-rad,y-rad,x+rad,y+rad),color)
        for i in range(48):
            a=i*math.tau/48
            def pt(r,t):return x+r*math.cos(t),y+r*math.sin(t)
            pen.polygon([pt(18,a),pt(65,a+.14),pt(65,a+.20),pt(20,a+.06)],'#ffd18c' if lit else '#48474b')
        for r in (22,40,57,65):
            pen.ellipse((x-r,y-r,x+r,y+r),outline='#fff6cd' if lit else '#aaa193',width=2)
        pen.ellipse((x-14,y-14,x+14,y+14),'#fff4ce' if lit else '#17171b')
def discs(x,y,z,r):
    for sign,side in [(-1,'L'),(1,'R')]:
        base=bone('turbine'+side)
        for state in [0,1]:
            a=bone('disc'+side+str(state),base['name'])
            u=1630+174*state
            a['cubes']=[dict(origin=[x*sign-r,y-r,z],size=[2*r,2*r,0],
                        uv={'south':rect_uv(u-78,56,156,156)})]
def ef_group(g,parent=None):
    name=g['name']
    if name in ('Wings','WingFlaps','bone12','Verticalwing','Engine','Engines','flapLB','flapRB','bone18'):return
    def px(v):return [round(x*1.4,5) for x in v]
    def rot(v):return [-v[0],v[1],-v[2]]
    b=bone(name,parent)
    b.update(pivot=px(g['origin']),rotation=rot(g.get('rotation',[0]*3)))
    for i,k in enumerate(g['children']):
        if isinstance(k,dict):
            ef_group(k,name)
            continue
        el=PARTS[k]
        faces={}
        for face_name,f in el['faces'].items():
            u,v,u2,v2=[round(t*3,5) for t in f['uv']]
            if u==u2 or v==v2:continue
            dst={'west':'east','east':'west'}.get(face_name,face_name)
            if face_name in ('north','south','west','east'):u,u2=u2,u
            if face_name in ('up','down'):v,v2=v2,v
            faces[dst]=rect_uv(u,v,round(u2-u,5),round(v2-v,5))
            if 'rotation' in f:faces[dst]['uv_rotation']=-f['rotation']
        c=dict(origin=px(el['from']),size=px(np.array(el['to'])-el['from']),pivot=px(el['origin']),
               rotation=rot(el.get('rotation',[0,0,0])),uv=faces)
        if 'inflate' in el:c['inflate']=1.4*el['inflate']
        if name=='Fuselage' and i in (27,28,29,30,73,74,75,76):
            faces['up']=paint(18 if i in (27,76) else 0)
        if name=='Fuselage' and i in (36,214,213,222,194,199):
            # Small warning stencils padded by the surrounding skin on each island.
            x=1550+(0 if i in (36,214) else 90 if i in (213,222) else 180)
            y=340
            pen.rectangle((x,y,x+78,y+285),'#a4afb7')
            if i in (36,214):
                pen.rounded_rectangle((x+33,y+97,x+47,y+157),2,fill='#454b4c')
                pen.polygon([(x+36,y+147),(x+44,y+147),(x+44,y+112),(x+47,y+112),
                             (x+40,y+102),(x+33,y+112),(x+36,y+112)],'#c49d40')
                for j in range(4):pen.line((x+30,y+46+7*j,x+50,y+46+7*j),'#727e83',2)
            elif i in (213,222):
                pts=[(x+30,y+154),(x+50,y+154),(x+40,y+(136 if i==222 else 172))]
                pen.polygon(pts,fill='#a85d55',outline='#674941',width=2)
                pen.rectangle((x+39,y+152,x+41,y+157),'#dad1c7')
            else:
                sign=1 if i==194 else -1
                pen.polygon([(x+40+12*sign,y+242),(x+40-12*sign,y+242),(x+40,y+220)],
                    fill='#c2a05a',outline='#5a5851',width=2)
                pen.line((x+40,y+228,x+40,y+235),'#4d514f',2)
                pen.line((x+16,y+13,x+16,y+207),'#89969d',2)
                pen.line((x+64,y+13,x+64,y+207),'#89969d',2)
            faces['down' if i in (194,199) else 'up']=rect_uv(x+2,y+2,74,280)
        if name=='Fuselage' and i==233:continue
        if name=='Fuselage' and i in (234,240):
            # End the keel before it can intersect either exhaust liner.
            c['size'][2]-=15
        if name=='Fuselage' and (127<=i<=189 and i!=171 or i==202):
            for f in faces:faces[f]=paint(2)
        b.setdefault('cubes',[]).append(c)
def cross(x,y,r):
    for c,sz in [('#d6dcde',1),('#455058',.83)]:
        for i in range(4):
            def p(a,b):
                for _ in range(i):a,b=-b,a
                return x+a*r*sz,y+b*r*sz
            pen.polygon([p(-.18,-.18),p(-.35,-1),p(.35,-1),p(.18,-.18),p(.18,.18),p(-.18,.18)],c)
def glazing(rows):
    """Continuous exterior glass, sharing the curvature of each frame's bows."""
    canopy=bone('glazing')
    for t,val in [(0,(76,111,127,70)),(.45,(116,149,168,60)),(.75,(128,173,190,85)),(1,(103,151,176,90))]:
        pen.rectangle((1544,720+int(112*t),1952,850),val)
    for x,y,w,h in [(1660,803,73,5),(1665,794,44,3),(1790,785,53,3),(1824,773,40,2)]:
        pen.polygon([(x,y),(x+w,y),(x+w+10,y+h),(x+8,y+h)],(210,233,239,159))
    for side in (-1,1):
        for a,b in zip(rows,rows[1:]):
            for j in range(len(a)-1):
                points,chart=zip(a[j],a[j+1],b[j+1],b[j])
                face(canopy,[(side*x,y,z) for x,y,z in points],(side,1,0),chart)
def typhoon():
    global bones
    bones=[]
    # A 1.4x conversion brings the 183.6 px source into the fleet's 16 px/m scale.
    raw=Image.open(io.BytesIO(base64.b64decode(BB['textures'][0]['source'].partition(',')[2]))).convert('RGBA')
    a=np.array(raw.resize((1536,1536),Image.Resampling.NEAREST))
    r,g,b,alpha=a.transpose(2,0,1).astype('int16')
    skin=(b>r+13)&(g>r+5)&(r>57)&(alpha==255)
    for i,val in enumerate([164,175,183]):a[:,:,i][skin]=np.clip(val+(g[skin]-154)*.65,0,255)
    a[alpha<55]=0
    a[(alpha==255)&(r>250)&(g>250)&(b>250)]=[185,210,219,255]
    base_atlas(Image.fromarray(a))
    for g in BB['outliner']:ef_group(g)
    # The HUD is one independent mesh in HudCombiner. Drop only the two
    # original leaves (including their transparent inserts), never the console.
    forks={b['name']:b for b in bones if b['name'] in ('bone','bone13')}
    assert {k:b['parent'] for k,b in forks.items()}=={'bone':'Cockpitinterior','bone13':'Cockpitinterior2'}
    assert all(len(b['cubes'])==4 for b in forks.values())
    bones[:]=[b for b in bones if b['name'] not in forks]
    # The two undersides share a chart, with inspection covers around the
    # inboard tank and twin pylon. Keep the same mapping across each hinge.
    def lower(x,z):return (1510+4*x,1550+3.8*(z+46))
    pen.rectangle((1500,1540,1880,2047),'#a0abb3')
    for edge in [[(10,-39),(85,61)],[(20,-23),(20,60),(84,60)],
                 [(25,-13),(25,22),(44,22),(44,9)],[(47,10),(47,60)],
                 [(31,28),(43,28),(43,50),(31,50),(31,28)],[(67,38),(67,60)],
                 [(19,64),(84,64)],[(22,76),(49,76),(84,75)]]:
        pen.line([lower(x,z) for x,z in edge],'#839199',2)
    for x,z,rx,rz in [(27,1,6,9),(31,13,7,11),(32,34,4,8),(39,32,6,6),
                       (40,45,6,7),(51,45,7,12),(60,50,8,8),(72,54,4,7)]:
        u,v=lower(x,z)
        pen.rounded_rectangle((u-rx,v-rz,u+rx,v+rz),3,outline='#76858e',width=2)
    for x,z in [(38,24),(57.5,38),(76,53)]:
        u,v=lower(x,z)
        for d in (-1,1):
            pen.line((u+10*d,v-26,u+10*d,v+26),'#85939d',2)
    # Keep the canard leading-edge strip and the pivot access panel separate
    # from the fuselage. The whole chart moves with the control surface.
    def fore(x,z):return (1552+6*(x-8),890+6*(z+98))
    pen.rectangle((1540,880,1710,1060),'#a4afb7')
    for line,col,width in [([(8,-98),(31,-76)],'#c1cbd0',9),
                           ([(8,-96.5),(31,-74.5)],'#89969d',2),
                           ([(12,-94),(12,-75)],'#82919a',2),
                           ([(9,-76),(31,-73)],'#8f9ea5',2)]:
        pen.line([fore(*p) for p in line],col,width)
    u,v=fore(15,-82)
    pen.rounded_rectangle((u-6,v-8,u+6,v+8),3,outline='#88959c',width=2)
    # Continuous UV islands for the delta wings, leading edges and trailing panels.
    for side,s in [('L',-1),('R',1)]:
        parent=bone('portPanel' if s<0 else 'starboardPanel')['name']
        skin=bone('skin'+side,parent)
        x0=8 if s<0 else 389
        def uv(x,z):return (x0+4*x,1550+3.8*(z+46))
        pen.rectangle((x0,1540,x0+368,2047),'#a4afb7')
        def seam(path,col='#89979e',w=2):
            pen.line([uv(x,z) for x,z in path],col,width=w)
        seam([(12,-40),(85,60)],'#c5cfd3',7)
        seam([(12,-35),(85,64)])
        seam([(20,-17),(20,62),(83,62)],'#77858c')
        seam([(30,-11),(30,38),(22,38)])
        seam([(40,7),(40,60),(72,60)],'#93a0a8')
        seam([(18,27),(33,27),(33,54),(18,54)])
        seam([(52,18),(52,62)],'#95a1a8')
        seam([(16,64),(85,64)],'#7d8a92',3)
        seam([(16,65),(85,65)],'#bdc5cb')
        for x,z in [(26,11),(26,48),(36,33),(42,41),(25,60),(67,54)]:
            u,v=uv(x,z);pen.rounded_rectangle((u-7,v-10,u+7,v+10),3,outline='#829098',width=2)
            pen.line((u-3,v-6,u+3,v-6),'#74828a',2)
        for z in range(-12,55,3):
            u,v=uv(19,z);pen.point((u,v),'#5b6870')
        cross(*uv(56,47),27)
        def plane(group,outline,depth):
            slab(group,[(s*x,26.5,z) for x,z in outline],(0,1,0),depth,
                 [uv(*p) for p in outline],[lower(*p) for p in outline],2)
        plane(skin,[(10,-42),(86,59),(86,63),(10,63)],3.0)
        plane(bone('inFlap'+side,parent),[(19,63.1),(49,63.1),(49,78.2),(19,78.2)],2.24)
        plane(bone('elevon'+side,parent),[(49.2,63.1),(84,63.1),(84,77),(49.2,78.2)],2.0)
        # Root fairing, flap track fairings and tip-mounted defensive pods.
        for x,front,end in [(27,45,79),(48,51,80),(69,57,78)]:
            tube(skin,[(s*x,25,front,.24),(s*x,25,front+7,1.3),(s*x,25,end-6,1.2),(s*x,25,end,.28)],[1,2,1],8)
        tube(skin,[(s*85,26.5,z,r) for z,r in [(42,.32),(45,1.9),(50,2.3),(74,2.3),(79,1.25),(82,.38)]],[3,1,0,1,3],10)
        cube(skin,[s*87.25,26.5,60],[.45,.86,2.5],16 if s<0 else 17)
        c=bone('wingLR' if s>0 else 'wingRR')
        def canard(x,z):return (s*x,33.6-.224*(x-9),z)
        plan=[(8,-98),(31,-76),(31,-72),(9,-75)]
        chart=[fore(*p) for p in plan]
        slab(c,[canard(*p) for p in plan],(.224*s,1,0),1.58,chart,chart,2)
        cube(c,[s*10.8,33.1,-83.3],[4.8,2.35,4.5],1,[0,0,s*12])
    # Use a separate face chart on each side so the small flag reads both ways.
    for s,x0 in [(-1,800),(1,1130)]:
        def uv(y,z):return (x0+160-s*4*(z-83),1552+(85-y)*6)
        pen.rectangle((x0,1548,x0+324,1886),'#a2aeb6')
        def seam(points,col,w=2):pen.line([uv(y,z) for y,z in points],col,width=w)
        seam([(80,47),(80,120)],'#69747c',5)
        seam([(54,45),(54,120)],'#8998a0')
        seam([(40,44),(40,115)],'#7d8990')
        seam([(47,66),(76,98)],'#8998a0')
        seam([(55,70),(74,91)],'#c1bb86',4)
        u,v=uv(69,96)
        for j,color in enumerate(('#31353b','#a6463e','#d1a549')):
            pen.rectangle((u-8,v-6+4*j,u+8,v-3+4*j),color)
    for key,outline in [('fin',[(36,48),(83,97),(83,112),(40,85),(36,84)]),
                        ('finRudder',[(40,85.1),(81,111.3),(81,121),(40,99)])]:
        def chart(sign):return [((800 if sign<0 else 1130)+160-sign*4*(z-83),1552+(85-y)*6) for y,z in outline]
        slab(bone(key),[(0,y,z) for y,z in outline],(1,0,0),1.8,chart(1),chart(-1),2)
    cube(bone('finCap'),[0,82,111],[2.3,2.3,21],2)
    # The tactical number and cross are on the fuselage only.
    for s in (-1,1):
        x=1560
        pen.rectangle((x,241,x+145,280),(0,0,0,0))
        pen.text((x+51,260),'30',anchor='rm',font=ImageFont.truetype('arialbd.ttf',24),fill='#38464d')
        cross(x+72,259,13)
        pen.text((x+94,260),'68',anchor='lm',font=ImageFont.truetype('arialbd.ttf',24),fill='#38464d')
        # A continuous chart avoids sampling different rows on the two overlapping panels.
        serial=bone('codeL' if s<0 else 'codeR')
        pts=[(13.18,37.32,-43.33),(15.96,36.48,-17.59),(17.09,30.48,-17.77),(14.31,31.31,-43.51)]
        coords=[(s*(u+(.14 if s<0 else .76)),v,w) for u,v,w in pts]
        u1,u2=(x,x+144) if s<0 else (x+144,x)
        face(serial,coords,(s,0,0),[(u1,241),(u2,241),(u2,280),(u1,280)])
    # Join the spine to both nacelles without carrying the keel through either nozzle.
    cube(bone('tailFillet'),[0,30,91],[1.7,10,12],2)
    import delta_gear
    clips=delta_gear.build(bones,bone,cube,face,slab)
    # Keep the original hatch frame. Use an uninterrupted, tinted glass shell
    # with one chart per side, so adjacent sections share their reflection.
    next(b for b in bones if b['name']=='CockpitHatch').pop('cubes')
    stations=[(-101,1.3,40.3,41.3),(-96,5.7,40.8,45.5),(-90,8.26,41.2,47.9),(-83,8.32,41.8,50.6),
              (-74,8.34,42.35,53.25),(-69,8.3,42.66,53.6),(-58,7.32,43.3,51.85),(-47,6.5,44.25,49.42)]
    glazing([[((w*a,y+b*(cap-y),z),(1552+(z+101)*7.4,722+112*b))
              for a,b in [(1,0),(.99,.45),(.72,.8),(.34,.99),(0,1)]]
             for z,w,y,cap in stations])
    # Separate hot and cold liners, 16 overlapping petals per engine.
    for s,side in [(-1,'L'),(1,'R')]:
        duct=bone('fairing'+side)
        tube(duct,[(s*8,30.36,z,r) for z,r in [(81,8.2),(86,8.15),(90.5,7.8),(92,7.8)]],[2,10,11],16)
        petals=bone('petal'+side)
        for i in range(16):
            a=22.5*i
            cube(petals,[s*8,37.85,98.12],[3.16,.73,14.4],10 if i%2 else 11,[-7,0,a],[s*8,30.36,91])
    discs(8,30.36,92.1,7.58)
    seat=bone('headrest')
    for s in (-1,1):
        cube(seat,[s*3.1,44.4,-61.7],[.72,4.4,2.9],4)
        cube(seat,[s*3.1,46.1,-62.2],[.8,.52,2.2],8)
    cube(seat,[0,44.2,-61.3],[5.7,5,2.6],5)
    cube(seat,[18,30,-25],[2.4,2,10],2)
    cube(seat,[18,30,-30.15],[1.5,1.5,.4],5)
    return clips
def rafale_projector():
    # Bolt the projector into hud/13. Its top skin drops 0.3153 model pixels
    # per pixel forward. Side shoes straddle the tilted HudCombiner.RAFALE.
    base=bone('hudProjector','hud')
    section=[(37.24,-53.83),(37.89,-53.83),(38.18,-53.12),
             (38.18,-51.18),(37.93,-51.11),(37.72,-51.11)]
    slab(base,[(0,y,z) for y,z in section],(1,0,0),4.92,4,4,5)
    cube(base,(0,38.19,-52.13),(3.54,.08,1.40),13)
    cube(base,(0,38.24,-52.11),(2.70,.045,.83),4)
    cube(base,(0,38.27,-52.09),(2.42,.03,.61),7)
    for s,side in [(-1,'L'),(1,'R')]:
        arm=bone('hudBracket'+side,'hudProjector')
        outline=[(38.08,-53.53),(38.64,-53.44),(39.92,-52.27),
                 (40.06,-51.88),(40.02,-51.61),(39.73,-51.52),
                 (38.58,-51.26),(38.08,-51.26)]
        slab(arm,[(s*2.21,y,z) for y,z in outline],(s,0,0),.22,4,5,7)
        cube(arm,(s*2.20,38.25,-52.35),(.46,.35,2.29),4)
        cube(arm,(s*2.16,39.10,-52.01),(.23,1.82,.27),5,[-11.8,0,0])
        for y,z in [(39.78,-51.87),(38.65,-52.80)]:
            disc=[(s*2.345,y+.119*math.sin(i*math.pi/4),z+.119*math.cos(i*math.pi/4)) for i in range(8)]
            slab(arm,disc,(s,0,0),.078,3,4,7)
            cube(arm,(s*2.39,y,z),(.027,.045,.132),5)
        cube(arm,(s*2.19,39.98,-51.87),(.29,.142,.26),3)

def rafale():
    global bones
    src=json.loads(DR.read('assets/dragonrise_reforge/models/bedrock/vehicle/rafale.geo.json'))['minecraft:geometry'][0]
    skin=Image.open(io.BytesIO(DR.read('assets/dragonrise_reforge/textures/entity/rafale.png'))).convert('RGBA')
    base_atlas(skin)
    bones=[]
    skip={'aa','hanger','agbomb','engineon','wyl','wyr'}
    for b in src['bones']:
        key=b['name']
        if key in skip or b.get('parent') in skip:
            skip.add(key)
            continue
        if key in ('engineL','engineL2'):
            b['name']='petalR' if key=='engineL' else 'petalL'
            b['cubes']=b['cubes'][:15]
        if key=='bone7':
            # Keep the three original bows, including the last right upright.
            # The other thin boxes only contain opaque pixel highlights.
            b['cubes']=b['cubes'][:14]+[b['cubes'][21]]
        for index,c in enumerate(b.get('cubes',[])):
            if key in ('engineL','engineL2'):
                for f in c['uv']:c['uv'][f]=paint(23 if index%3==0 else 10)
                continue
            if isinstance(c['uv'],list):
                # The two box-UV antennae use the original 512 chart.
                u,v=c['uv'];x,y,z=map(int,c['size'])
                c['uv']=dict(north=rect_uv(u+z,v+z,x,y),south=rect_uv(u+2*z+x,v+z,x,y),
                    east=rect_uv(u,v+z,z,y),west=rect_uv(u+z+x,v+z,z,y),
                    up=rect_uv(u+z,v,x,z),down=rect_uv(u+z+x,v,x,-z))
            for f in c['uv'].values():
                for prop in ('uv','uv_size'):f[prop]=[round(2*a,5) for a in f[prop]]
            # The original outside panels carry baked darkening as well as
            # the game's directional shade. Match adjacent belly panels and
            # retain the source detail on the inside of each moving door.
            if key in ('shell0','shell1','shell2','shell3','shell4'):
                outside='north' if key in ('shell3','shell4') else 'down'
                c['uv'][outside]=paint(20)
        bones.append(b)
    # Each cross section follows bottom rail, shoulder, roof edge and ridge.
    # The windscreen feet sit further aft than the centre of the windscreen.
    bows=[
        [(3.8,32,-61.4),(3.5,32.5,-63.4),(2.9,32.6,-64.6),(0,32.6,-64.6)],
        [(7.4,33,-44.1),(6.7,41.1,-47.9),(3.2,44.4,-49.4),(0,44.5,-49.4)],
        [(8.3,34.8,-26),(7.6,42.4,-23.5),(3.6,46.1,-22.6),(0,46.2,-22.6)],
        [(8.6,36.5,-7.6),(7.9,39.8,-4.2),(4.1,43.45,-2.5),(0,43.5,-2.5)]]
    glazing([[(point,(1552+(point[2]+65)*6.1,722+112*t))
              for point,t in zip(row,[0,.45,.8,1])] for row in bows])
    rafale_projector()
    bone('portPanel')
    bone('starboardPanel')
    discs(9.78,28.2,125.85,7.94)
    return gear.clips(DR,'refale')
def racks(ef):
    def shoe(group,x,y,z,roof,body=1.3):
        top=y+body+1.2
        cube(group,[x,(roof+top)/2,z],[2.25,roof-top,19],1 if ef else 20)
        cube(group,[x,top-.66,z],[2.0,1.4,26],3)
        for dz in [-7,7]:cube(group,[x,y+body,z+dz],[2.05,.62,2.4],7)
    for s,side in [(-1,'L'),(1,'R')]:
        panel=bone(('rail'+side),('portPanel' if s<0 else 'starboardPanel'))
        if ef:
            # Recessed ventral stations have no exposed shoe. The wing pair
            # sits either side of a single tapered web with two short lugs.
            twin=bone('leftTwin' if s<0 else 'rightTwin',panel['name'])
            def web(x,y,z):
                return (s*x,y,z)
            outline=[(25.4,23.5),(25.4,46),(22.7,44),(19.1,37),(18.7,23.7),(20.5,21.2)]
            slab(twin,[web(57.5,y,z) for y,z in outline],(s,0,0),2.25,0,1,2)
            for z in [26.2,36.8]:
                for hand in (-1,1):
                    arm=[(0,21.05),(4.66,19.42),(5.15,18.56),(3.27,18.28),(0,19.23)]
                    slab(twin,[web(57.5+hand*x,y,z) for x,y in arm],(0,0,1),1.5,1,1,2)
                    cube(twin,web(57.5+hand*4.25,18.42,z),[1.53,1.09,2.8],2)
            shoe(bone('tipRail'+side,panel['name']),s*76,19.5,53,26,1.04)
        else:
            belly=bone('belly'+side)
            shoe(belly,16*s,13.4,81,19)
            shoe(panel,49*s,19.5,68,28)
            shoe(panel,68*s,19.5,83,27)
            cube(panel,[84.5*s,25.1,78],[2.8,1.32,24],21)
    for s,side in [(-1,'L'),(0,'C'),(1,'R')]:
        group=bone('tank'+side)
        x=s*(38 if ef else 33)
        y=15 if s else 8.5
        z=20 if ef else 43
        r=4.35 if ef else 5.5
        length=39 if ef else 45
        tube(group,[(x,y,z+t*length,r*h) for t,h in [(-1,.04),(-.94,.48),(-.76,.85),(-.55,1),
             (.29,1),(.5,.94),(.8,.64),(1,.15)]],[1 if ef else 20],12)
        top=(26 if ef else 29) if s else (15 if ef else 18)
        mid=y+r*.88
        cube(group,[x,(top+mid)/2,z+5],[2.8,top-mid,24],2)
        for side in [-1,1]:
            slab(group,[(x+side*dx,y,z+dz*length) for dx,dz in [(2,.63),(8,.92),(8,1.03),(1,.94)]],(0,1,0),.6,2,2,3)

def export(key):
    ef=key=='typhoon'
    clips=typhoon() if ef else rafale()
    racks(ef)
    names={b['name'] for b in bones}
    assert len(names)==len(bones)
    assert all(min(c['size'])>=0 for b in bones for c in b.get('cubes',[]))
    assert all(b.get('parent') in names or 'parent' not in b for b in bones)
    assert clips['up']['bones'].keys()==clips['down']['bones'].keys()<=names
    model={'format_version':'1.12.0','minecraft:geometry':[{'description':{
        'identifier':'geometry.'+key,'texture_width':SIZE,'texture_height':SIZE},'bones':bones}]}
    for dest,d in [('gear_clips',clips),('models/jet',model)]:
        (ROOT/dest/(key+'.json')).write_text(json.dumps(d,separators=(',',':'))+'\n','utf8')
    atlas.save(ROOT/f'textures/jet/{key}.png')
    # Glass uses its own translucent layer in both views.
    (ROOT/f'textures/jet/{key}_inside.png').write_bytes((ROOT/f'textures/jet/{key}.png').read_bytes())
    print(key,len(bones),'bones',sum(len(b.get('cubes',[])) for b in bones),'cubes',
          sum(len(b.get('poly_mesh',{}).get('polys',[])) for b in bones),'polygons')
def combiner_atlas():
    # A single transmission layer. The small bands beneath the main swatch
    # are the polished bevel and the darker edge seen from the side.
    v,u=np.mgrid[0:224,0:256]/np.array([223.,255.])[:,None,None]
    glint=np.exp(-((u+.63*v-.40)/.078)**2-((v-.24)/.31)**2)
    glint+=.28*np.exp(-((u+.63*v-.53)/.034)**2-((v-.20)/.28)**2)
    bloom=(2*u-1)**2+.56*(2*v-1)**2
    rgb=np.stack((173-21*v+48*glint,131-18*v+65*glint,207-25*v+39*glint,62+14*bloom+18*glint),axis=2)
    rgba=np.empty((256,256,4),dtype=np.uint8)
    rgba[:224]=rgb.round().clip(0,255)
    rgba[224:240]=(222,204,248,152)
    rgba[240:]=(98,78,136,146)
    Image.fromarray(rgba).save(ROOT/'textures/jet/hud_combiner.png')
    # Matte housing, bevels, gasket, dark violet recess, screw and highlight.
    colors=['#34333b','#51535c','#20202a','#17131f','#362c44','#817092','#8b8a83','#dedbcd']
    palette=Image.new('RGB',(16*len(colors),16))
    for i,c in enumerate(colors):palette.paste(c,(16*i,0,16*i+16,16))
    palette.save(ROOT/'textures/jet/hud_frame.png')

def canopy_atlas():
    # A low-contrast transmission tint inside, two soft streaks on the crown outside.
    v,u=np.mgrid[0:128,0:256]/np.array([127.,255.])[:,None,None]
    ridge=np.exp(-((v-.14-.28*u)**2/.0007+(u-.38)**2/.017))
    shine=ridge+.36*np.exp(-((v-.32-.21*u)**2/.0013+(u-.58)**2/.04))
    for suffix,alpha in [('',99+44*v+57*shine),('_inside',51+24*v+16*shine)]:
        spec=shine*(34 if suffix else 102)
        rgba=np.stack((134-57*v+spec,136-56*v+spec,140-54*v+spec,alpha),axis=2)
        Image.fromarray(rgba.clip(0,255).astype('uint8')).save(ROOT/f'textures/jet/canopy{suffix}.png')
canopy_atlas()
combiner_atlas()
for frame in ['typhoon','rafale']:export(frame)

