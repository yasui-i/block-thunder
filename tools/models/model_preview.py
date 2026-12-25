"""Render Bedrock jet assets without perspective or aspect distortion."""
import json, math
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw, ImageFont
from scipy.spatial.transform import Rotation

BASE=Path(__file__).resolve().parents[2]
ROOT=BASE/'local-assets/assets/block_thunder'
FACES=dict(north=[3,2,1,0],south=[6,7,4,5],west=[2,6,5,1],east=[7,3,0,4],up=[7,6,2,3],down=[0,1,5,4])
CORNERS=np.array([[0,0,0],[1,0,0],[1,1,0],[0,1,0],[0,0,1],[1,0,1],[1,1,1],[0,1,1]])

def matrix(part):
    m=np.eye(4)
    if 'rotation' in part:
        p=np.asarray(part['pivot'])
        m[:3,:3]=Rotation.from_euler('xyz',np.array(part['rotation'])*[-1,1,-1],degrees=True).as_matrix()
        m[:3,3]=p-m[:3,:3]@p
    return m

def surfaces(model,tex):
    bones={b['name']:b for b in model['bones']}
    for name,b in bones.items():
        if name.startswith(('tank','disc')): continue
        m=matrix(b)
        parent=b.get('parent')
        while parent:
            m=matrix(bones[parent])@m
            parent=bones[parent].get('parent')
        for box in b.get('cubes',[]):
            f=box.get('inflate',0)
            coords=box['origin']+CORNERS*np.array(box['size'])+f*(2*CORNERS-1)
            t=m@matrix(box)
            pts=coords@t[:3,:3].T+t[:3,3]
            for side,uv in box['uv'].items():
                u,v=uv['uv']
                w,h=uv['uv_size']
                if not w*h:continue
                idx=np.roll(FACES[side],-uv.get('uv_rotation',0)//90)
                yield pts[idx],np.array([[u,v],[u+w,v],[u+w,v+h],[u,v+h]]),None
        if 'poly_mesh' in b:
            mesh=b['poly_mesh']
            pts=np.asarray(mesh['positions'])@m[:3,:3].T+m[:3,3]
            uv=np.array(mesh['uvs'],float)
            if mesh.get('normalized_uvs'):uv*=tex.shape[1::-1]
            uv[:,1]=tex.shape[0]-uv[:,1]
            for poly in mesh['polys']:
                i,n,j=np.array(poly).T
                yield pts[i],uv[j],name

def render(key,az=45,el=30,width=860):
    model=json.loads((ROOT/'models/jet'/f'{key}.json').read_bytes())['minecraft:geometry'][0]
    tex=np.asarray(Image.open(ROOT/'textures/jet'/f'{key}.png').convert('RGBA'))
    a,e=map(math.radians,(az,el))
    x=np.array([-math.cos(a),0,-math.sin(a)])
    z=np.array([math.sin(a)*math.cos(e),math.sin(e),-math.cos(a)*math.cos(e)])
    y=np.cross(x,z)
    proj=np.array([x,y,z])
    data=[(p@proj.T,uv,n) for p,uv,n in surfaces(model,tex)]
    allpts=np.vstack([p for p,_,_ in data])
    lo=allpts.min(0)
    extent=allpts.max(0)-lo
    k=(width-2)/extent[0]
    height=math.ceil(k*extent[1])+2
    rgba=np.zeros((height,width,4),np.uint8)
    depth=np.full((height,width),-np.inf)
    for pos,uv,name in data:
        pts=(pos-lo)*k+1
        for i in range(2,len(pts)):
            p,q,r=pts[[0,i-1,i]]
            normal=np.cross(q-p,r-p)
            if abs(normal[2])<1.e-7: continue
            normal*=np.sign(normal[2])/np.linalg.norm(normal)
            light=.60+.41*max(0,normal@[-.35,-.71,.61])
            left,top=np.floor(np.minimum(np.minimum(p,q),r)[:2]).astype(int)
            right,bottom=np.ceil(np.maximum(np.maximum(p,q),r)[:2]).astype(int)
            v,u=np.ogrid[top:bottom,left:right]
            s=((u+.5-p[0])*(r[1]-p[1])-(v+.5-p[1])*(r[0]-p[0]))/np.cross((q-p),(r-p))[2]
            t=((v+.5-p[1])*(q[0]-p[0])-(u+.5-p[0])*(q[1]-p[1]))/np.cross((q-p),(r-p))[2]
            d=p[2]+s*(q[2]-p[2])+t*(r[2]-p[2])
            iy,ix=np.where((s>=-1e-6)&(t>=-1e-6)&(s+t<=1.000001)&(d>=depth[top:bottom,left:right]))
            if not len(iy):continue
            st=uv[0]+s[iy,ix,None]*(uv[i-1]-uv[0])+t[iy,ix,None]*(uv[i]-uv[0])
            tu,tv=np.clip(st.astype(int),0,np.array(tex.shape[1::-1])-1).T
            col=tex[tv,tu].copy()
            if name=='glazing': col[:]=[62,86,101,255]
            use=col[:,3]>=48
            iy,ix=iy[use],ix[use]
            depth[iy+top,ix+left]=d[iy,ix]
            rgba[iy+top,ix+left,:3]=np.clip(col[use,:3]*light,0,255)
            rgba[iy+top,ix+left,3]=255
    im=Image.fromarray(rgba)
    return im.crop(im.getbbox())

def typhoon():
    plane=render('typhoon',46,31,1090)
    plane.save(BASE/'tools/models/typhoon_container.png')

if __name__=='__main__':typhoon()
