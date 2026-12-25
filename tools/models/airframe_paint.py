"""Airframe livery projection. Work in aircraft coordinates, not on old panel colours."""
import numpy as np
from PIL import Image, ImageFilter
from aircraft29 import ORDER, bones, points, project

J16_ENGINE_START = 78

FACES = {
    'j10c': ('all2 all3 all4 all5 all6 all7 all13 bone3 bone6 bb_main',
             'l r wingLB wingRB wingLR wingRR', 'weiyiR pw2', '1 2 5 8 bone2 bone4 bone13 Fuel Fuel2'),
    'j15t': ('mainbody leftinlet rightinlet LeftEngine RightEngine',
             'LeftWing RightWing wingLB wingRB wingLR wingRR FlapL FlapR',
             'LeftTailPlane2 RightTailPlane2 LeftVerticalTail RightVerticalTail',
             'ForwardHatch LeftTyreHatch RightTyreHatch bone6 bone7 hanger'),
    'j16': ('body inletL inletL2', 'wingL wingL2 wingflapL wingflapL2 flapL2 flapL3',
            'VFL VFL2 VFflapL VFflapL2', 'qjljcg group10 group4 group8 hanger diaocang')
}

# Flat panels sampled from the supplied paint kits, before Minecraft lighting.
COATS = {
    'j16': ((104,104,104),(143,143,143),(145,146,150)),
    'j15t': ((155,159,162),(153,158,161),(76,82,91)),
    'j10c': ((116,125,128),(140,147,148),(75,76,76)),
    'su30sm2': ((71,75,82),(148,190,215),(224,231,234))
}

def box_faces(c,mirror):
    uv=c.get('uv',{})
    if isinstance(uv,dict):return uv
    # Match BedrockMesh.bakeCube, including the negative lower-face height.
    u,v=uv
    x,y,z=map(int,c['size'])
    rect={'north':(z,z,x,y),'east':(0,z,z,y),'west':(z+x,z,z,y),
          'south':(z*2+x,z,x,y),'up':(z,0,x,z),'down':(z+x,z,x,-z)}
    flip=c.get('mirror',mirror)
    if flip:rect['east'],rect['west']=rect['west'],rect['east']
    return {key:dict(uv=[u+a+(w if flip else 0),v+b],uv_size=[-w if flip else w,h])
            for key,(a,b,w,h) in rect.items()}

def sheet(source):
    # Low-pass before resampling. Insignia and serials use the original DDS.
    return np.asarray(source.filter(ImageFilter.GaussianBlur(2.8)).resize(
        (1024,1024),Image.Resampling.LANCZOS),dtype=float)

def lookup(a,u,v):
    return a[v.clip(0,1023).astype(int),u.clip(0,1023).astype(int)]

def surface(a,u,v,base):
    # Reject marks belonging to adjacent UV islands. Keep broad panel shading.
    delta=lookup(a,u,v)-base
    light=delta.mean(-1)
    valid=(np.ptp(delta,axis=-1)<10)&(np.abs(light)<23)
    relief=np.sign(light)*np.clip((np.abs(light)-2)*.57,0,8)
    return base+np.where(valid,relief,0)[...,None]

def titanium(a,x,y,z,carrier):
    span=np.abs(x)
    end=118 if carrier else 125
    top=y>=(29 if carrier else 33.5)
    u=10+(end-z)*2.04
    v=57+(span-(16.4 if carrier else 19.6))*3.15
    # Lower engine access covers occupy the second, reversed nacelle island.
    low=289+(span-(16.4 if carrier else 19.6))*3.05
    value=lookup(a,np.where(top,u,216+(end-z)*2.12),
                 np.where(top,np.where(x<0,244-v,v),np.where(x>0,low,980-low)))
    grey=value.mean(-1)
    valid=(grey>55)&(grey<161)&(np.ptp(value,axis=-1)<32)
    metal=np.where(valid[...,None],value,[105,103,102])
    return np.array([105,104,105])+(metal-104)*.56

def sukhoi(a,k,x,y,z,below):
    span=np.abs(x)
    if k.startswith('flap'):
        t=((span-29)/50).clip(0,1)
        chord=((z-91-39*t)/(51-35*t)).clip(0,1)
        u=161-103*t+chord*(12-14*t)
        v=365-109*t-chord*(119-101*t)
    elif k.startswith('wing'):
        t=((span-26)/88).clip(0,1)
        chord=((z+7-72*t)/(87-57*t)).clip(0,1)
        if k.endswith('2'):
            u=380+166*t+(132-63*t)*chord
            v=963-199*t
        else:
            u=250-160*t-(125-49*t)*chord
            v=765+199*t
    elif k.startswith('inlet'):
        u=(572-(z+16)*2.67).clip(207,572)
        v=(306+(span-19)*2.6+(y-23)*1.65).clip(250,342)
        v=np.where(x>0,v,980-v)
    else:
        u=(358+z*2.7).clip(277,816)
        v=(490+x*1.75).clip(468,511)
    color=lookup(a,u,v)
    # The lower sheet also contains the jaws, vents and a transparent background.
    ok=(color[...,0]>77)&(color[...,2]>134)&(color[...,2]>color[...,0]+11)
    lower=np.where(ok[...,None],color,[149,190,216])
    upper=surface(a,(353-z*2.76).clip(12,663),122+2.8*x,[71,75,82])
    return np.where(below[...,None],lower,upper)

def project_coat(frame,a,k,i,side,kind,normal,x,y,z,old):
    upper,lower,cone=COATS[frame]
    span=np.abs(x)
    carrier=frame=='j15t'
    delta=frame=='j10c'
    wing=kind==1
    # Some upper panels are local side faces on cubes rotated through 90 degrees.
    below=y<(24.9 if delta else 29.8 if carrier else 34)
    if wing and abs(normal[1])>.42:below=np.full(x.shape,normal[1]<0)
    if kind==3:below=np.ones_like(below)
    if kind==2:below=np.zeros_like(below)
    if kind==4:return np.broadcast_to(cone,old.shape)
    base=np.where(below[...,None],lower,upper)
    if delta:
        if wing:
            t=((span-9)/61).clip(0,1)
            chord=((z-5-79*t)/(86-69*t)).clip(0,1)
            u=np.where(below,176-110*t,211+388*t)
            v=35+260*chord*(1-t)
        elif kind==2:
            u,v=777+(z-101)*3.35,756-(y-37)*3.4
        else:
            u,v=(514-z*3.1).clip(12,855),np.where(below,365+x*1.9,472+x*2)
        paint=surface(a,u,v,base)
        if wing:paint-=np.where(np.abs(chord-.83)<.008,7,0)[...,None]
    elif frame=='su30sm2':
        paint=sukhoi(a,k,x,y,z,below)
    elif kind==2 and not carrier:
        t=((y-37)/61.5).clip(0,1)
        depth=(z-57.622-(y-40.368)*.8391).clip(0,64)
        inner=((x>0)&(side=='east'))|((x<0)&(side=='west'))
        vi=84+728*t
        strip=inner&(vi>=163)&(vi<=485)&(depth<13)
        paint=np.where((strip|(y>=86.5-.036*depth))[...,None],[88,88,90],upper)
    elif wing:
        t=((span-26)/(77 if carrier else 87)).clip(0,1)
        chord=((z+(0 if carrier else 6)-69*t)/(85-57*t)).clip(0,1)
        u=np.where(below,105-81*t+chord*(152-86*t),276-165*t+chord*(82+63*t))
        v=760+208*t
        paint=surface(a,u,v,base)
        if frame=='j16':
            # The 71001 kit has low-contrast insignia baked into each wing.
            # Mask those ink strokes before adding the separate model decals.
            for cx,cy in ((104,902),(271,834),(363,897),(531,829)):
                du,dv=u-cx,v-cy
                along=np.abs(.48*du-.877*dv)
                across=np.abs(.877*du+.48*dv)
                ink=((along<46)&(across<8))|((along<19)&(across<19))
                paint=np.where(ink[...,None],base,paint)
        paint-=np.where((np.abs(chord-.835)<.008)&(span>28),7,0)[...,None]
    else:
        u,v=(340-2.85*z).clip(10,693),122+x*3.9
        if kind==2:u,v=736+(z-95)*2.8,319-(y-60)*2.9
        paint=surface(a,u,v,base)
        if carrier and k=='mainbody':
            # Red maintenance boundaries on the two wing roots of No.100.
            edge=np.maximum(np.abs(u-287)/26,np.abs(np.abs(v-122)-70)/25)
            line=(np.abs(edge-1)<.065)&(y>30)&(np.mod(u+v,11)<8)
            paint=np.where(line[...,None],[123,67,64],paint)
    if k.startswith('inlet') or k in ('LeftEngine','RightEngine','leftinlet','rightinlet'):
        start,end=(72,118) if carrier else (J16_ENGINE_START,125)
        covers=(z>=start)&(z<end+.4)
        paint=np.where(covers[...,None],titanium(a,x,y,z,carrier),paint)
    r,g,b=old.transpose(2,0,1)
    shell=(r>91)&(r<224)&(np.ptp(old,axis=-1)<46)
    if frame=='su30sm2':shell|=(b>68)&(b-r>4)&(b-r<99)
    if delta and k in ('bone3','bone6','l','r'):shell|=(r>=42)&(b-r<24)
    if carrier and k.endswith('TailPlane2') and i in ((3,4) if k.startswith('Left') else (6,7)):
        paint=np.broadcast_to([177,181,184],old.shape)
        shell=True
    if (k=='body' and i in (47,63)) or (carrier and k=='mainbody' and i in (6,69,82,83)):
        shell=True
    if carrier and k.endswith('TailPlane2') and i==0:shell=True
    if k.startswith('inlet') and i<6 or k in ('LeftEngine','RightEngine'):shell=True
    return np.where(np.asarray(shell)[...,None],paint,old)

def tint(frame,im,ref,data):
    scale=1 if frame=='su30sm2' else 2
    original=np.array(im.convert('RGBA').resize((1024*scale,)*2,Image.Resampling.NEAREST))
    if frame=='j10c':
        original[720:892,1410:1724]=original[772:944,660:974]
    atlas=original.copy()
    # Fallback for trim shared by polygon meshes and the movable canopy.
    upper,lower,cone=COATS[frame]
    r,g,b=original[:,:,:3].astype(np.int16).transpose(2,0,1)
    if frame=='j16':
        body=(r>=103)&(r<=196)&(b-r>=3)&(b-r<20)
        atlas[body&(r<158),:3]=upper
        atlas[body&(r>=158),:3]=lower
        atlas[(r==179)&(g==183)&(b==188),:3]=cone
    elif frame=='j15t':
        body=(r>=121)&(r<210)&(b-r>5)&(b-r<42)
        atlas[body,:3]=upper
    elif frame=='j10c':
        atlas[(r>=100)&(r<=219)&(np.abs(b-r)<5),:3]=upper
    groups=FACES['j16' if frame=='su30sm2' else frame]
    kinds={k:i for i,g in enumerate(groups) for k in g.split()}
    if frame in ('j10c','j15t'):kinds.update(dict.fromkeys(('bone8','bone9','bone10','bone11'),4))
    source=sheet(ref)
    for bone in bones(data):
        k=bone['name']
        if k not in kinds or frame=='su30sm2' and kinds[k]==2:continue
        for i,c in enumerate(bone.get('cubes',[])):
            if k in ('wingL','wingL2') and i==2 or k=='body' and i in (65,66,155,165,166):continue
            if frame=='j10c' and k=='l' and i>=3:continue
            if frame=='j15t':
                if k in ('LeftEngine','RightEngine') and i>6:continue
                if k in ('LeftWing','RightWing') and i in ((3,9) if k=='LeftWing' else (2,9)):continue
                if k.endswith('TailPlane2') and i>=18:continue
            pts=points(c)
            for side,f in box_faces(c,bone.get('mirror',False)).items():
                u,v=f['uv']
                if not f.get('uv_size'):continue
                if max(u,v)>=640 and not (k.startswith('inlet') or kinds[k]==4 or frame=='j10c' and k=='l'):continue
                p,q,_,d=pts[list(ORDER[side])]
                n=np.cross(q-p,d-p)
                normal=n/max(np.linalg.norm(n),1e-9)
                uv=dict(f,uv=[round(x*scale) for x in (u,v)],uv_size=[round(x*scale) for x in f['uv_size']])
                def shade(x,y,z,old):
                    return project_coat(frame,source,k,i,side,kinds[k],normal,x,y,z,old)
                project(dict(c,uv={side:uv}),side,atlas,shade)
    if frame=='j15t':
        # The insignia spans seven disconnected faces. Use the original masks,
        # but sample both inks from the same band on the No.100 sheet.
        for x,y,w,h in [(397,212,55,6),(397,224,55,6),(578,0,60,6),(416,363,44,7),
                        (134,37,44,11),(361,354,55,8),(365,232,55,8)]:
            dst=atlas[2*y:2*(y+h),2*x:2*(x+w),:3]
            ink=original[2*y:2*(y+h),2*x:2*(x+w),:3]
            colored=np.ptp(ink,axis=-1)>55
            dst[colored&(ink[...,1]>160)]=[234,172,3]
            dst[colored&(ink[...,1]<=160)]=[144,14,14]
        ports=original[160:170,88:106,:3]
        mask=ports[...,0]<100
        atlas[160:170,88:106,:3][mask]=ports[mask]
    out=Image.fromarray(atlas)
    if scale==2:out.paste((*lower,255),(1202,1286,1212,1296))
    gear_paint(out,frame)
    return out

def gear_paint(im,frame):
    k=im.width//1024
    for i,c in enumerate(((50,54,59),(83,90,98),(134,144,151),(205,211,214),{'j10c':(140,147,148),'j15t':(153,158,161),'j16':(143,143,143),'su30sm2':(148,190,215)}[frame])):
        x=960+i*5
        im.paste((*c,255),(x*k,994*k,(x+5)*k,999*k))
