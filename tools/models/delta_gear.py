"""EF-2000 undercarriage for the supplied Ash model, in Blockbench coordinates."""
import math
import numpy as np

def build(bones,bone,cube,face,slab):
    removed={'gearL','gearR','gearF','bone8','bone9','LGDRearLeft','LGDRearRight','gearFL','LGDFrontRight'}
    bones[:]=[b for b in bones if b['name'] not in removed]
    motion={}
    def hinge(name,root,pivot,keys):
        group=bone(name,root)
        group['pivot']=pivot
        motion[name]=keys
        return group

    def rod(group,a,b,r,col,n=8):
        a,b=np.array(a),np.array(b)
        axis=b-a
        axis=axis/np.linalg.norm(axis)
        u=np.cross(axis,(0,0,1) if abs(axis[2])<.9 else (1,0,0))
        u/=np.linalg.norm(u)
        v=np.cross(axis,u)
        ring=[r*(math.cos(i*2*math.pi/n)*u+math.sin(i*2*math.pi/n)*v) for i in range(n)]
        for i,p in enumerate(ring):
            q=ring[i-1]
            face(group,[a+q,a+p,b+p,b+q],p+q,col)
        for x,sign in [(a,-1),(b,1)]:
            face(group,[x+p for p in ring],axis*sign,col)

    def wheel(key,parent,x,r,z,w):
        group=bone(key,parent)
        # Slightly rounded shoulders, circumferential tread, inset rim and dark brake disc.
        section=[(-.92,.54),(-1,.76),(-.85,.93),(-.57,1),(-.09,1),(.09,1),(.57,1),(.85,.93),(1,.76),(.92,.54)]
        def point(i,x0,h):
            a=math.pi*i/10
            return [x+w*x0,r+r*h*math.cos(a),z+r*h*math.sin(a)]
        for i in range(20):
            for j,((x1,h1),(x2,h2)) in enumerate(zip(section,section[1:])):
                a=math.pi*(i+.5)/10
                face(group,[point(i,x1,h1),point(i+1,x1,h1),point(i+1,x2,h2),point(i,x2,h2)],
                     [h1-h2,math.cos(a)*(x2-x1),math.sin(a)*(x2-x1)],5 if j in (1,2,6,7) else 13)
        for sign in [-1,1]:
            for j,(r0,r1,c) in enumerate([(.55,.465,6),(.465,.422,2),(.422,.394,6),(.394,.155,4),(.155,.02,19)]):
                for i in range(20):
                    a,b=(sign*(.96-j*.07),sign*(.96-(j+1)*.07))
                    face(group,[point(i,a,r0),point(i+1,a,r0),point(i+1,b,r1),point(i,b,r1)],
                         [sign,0,0],7 if j==3 and i%2 else (5 if j==3 else c))
            cube(group,[x+sign*w*1.005,r*1.70,z],[.04,.55,.32],19)
        rod(group,[x-1.04*w,r,z],[x+1.04*w,r,z],r*.147,23)
    def leg_keys(axis,angle):
        def value(f):
            vec=[0,0,0];vec[axis]=angle*f
            return vec
        return [(0,value(0)),(.11,value(0)),(.25,value(.10)),(.62,value(.86)),(.79,value(1)),(1,value(1))]
    def panel_keys(angle):
        return [(0,[0,0,angle]),(.1,[0,0,angle*1.04]),(.80,[0,0,angle*1.04]),(.94,[0,0,angle*.12]),(1,[0,0,0])]
    z=-50.23
    front=hinge('noseLeg','LandingGear',[0,21,-47.5],leg_keys(0,98))
    wheel('noseTyre','noseLeg',0,3.6,z,1.36)
    rod(front,[0,21.7,-47.5],[0,11.85,-49.15],1,19)
    rod(front,[0,13.2,-48.92],[0,7.88,z],.62,6)
    for y,k in [(10.7,-49.45),(13,-49),(16.4,-48.35)]:
        rod(front,[-1.53,y,k],[1.53,y,k],.51,7)
    rod(front,[0,7.65,z],[0,8.44,z],1.02,20)
    # Nose bay: the main leaf hinges on the port sill and runs aft of
    # the fork. The short forward leaf clears the wheel before it folds.
    liner=bone('gearWells')
    cube(liner,[0,27.75,25.17],[23.6,.5,13.93],4)
    cube(liner,[0,26.15,-37.35],[9.1,.42,32.45],4)
    # The narrow edge above the intake stays fixed behind the aft leaf.
    cube(liner,[0,16.91,-24.04],[8.75,.34,5.72],0)
    for side,s,za,zb in [('L',-1,-47.75,-26.93),('R',1,-53.53,-47.80)]:
        door=hinge('noseDoor'+side,'LandingGearDoor',[s*4.34,16.91,za],panel_keys(-s*88))
        # Trim the moving skins at the intake lip. Recess the stiffeners on the inner face.
        slab(door,[(s*x,16.91,z1) for x,z1 in [(4.38,za),(4.38,zb),(-4.36,zb),(-4.36,za+.63),(-3.83,za)]],
             (0,1,0),.34,22,0,2)
        for px in (-3.7,3.7):
            cube(door,[px,17.22,(za+zb)*.5],[.29,.35,zb-za-1.5],19)
        for dz in (za+1.35,zb-1.35):
            cube(door,[0,17.22,dz],[7.48,.35,.32],19)
            rod(door,[s*4.28,16.91,dz-.71],[s*4.28,16.91,dz+.71],.32,7)
    for side,s in [('L',-1),('R',1)]:
        rod(front,[0,8.05,z],[1.65*s,7.38,z],.46,19)
        rod(front,[1.65*s,7.38,z],[1.65*s,3.6,z],.46,19)
        rod(front,[s*.77,12.8,-49],[s*1.1,10.3,-52.5],.21,6)
        rod(front,[s*1.1,10.3,-52.5],[s*.64,8.25,z],.24,2)
        rod(front,[s*.76,12.9,-49],[s*1.95,19.4,-41.8],.44,19)
        x=s*28.5
        pivot=np.array([28.05,23.75])
        keys=leg_keys(2,s*90)
        leg=hinge('mainLeg'+side,'LandingGear',[s*pivot[0],pivot[1],24.3],keys)
        wheel('mainTyre'+side,'mainLeg'+side,x,5.15,24.3,1.78)
        rod(leg,[s*28.05,23.75,24.3],[s*25.57,13.45,24.3],1.16,19)
        cube(liner,[s*28.05,24.88,24.3],[2.75,2.83,5.85],2)
        rod(leg,[s*25.52,14.8,24.3],[s*25.88,5.15,24.3],.74,6)
        rod(leg,[s*25.88,5.15,24.3],[x,5.15,24.3],.96,20)
        rod(leg,[s*25.2,14.4,24.3],[s*25.9,8,21.9],.35,2)
        rod(leg,[s*25.9,8,21.9],[s*25.88,5.15,24.3],.41,19)
        # Fold the two links around a common elbow. Solve the two-circle
        # intersection along the gear clip, with the upper end fixed to the wing.
        anchor=np.array([21.78,25.55])
        def attachment(deg):
            a=math.radians(deg)
            return pivot+np.array([[math.cos(a),math.sin(a)],[-math.sin(a),math.cos(a)]])@([25.7,12]-pivot)
        def elbow(tip):
            v=tip-anchor
            return (anchor+tip)*.5+np.array([-v[1],v[0]])*math.sqrt(7.1**2/(v@v)-.25)
        def fork(p):
            return [s*p[0],p[1],26.05]
        path=[]
        for (t0,v0),(t1,v1) in zip(keys,keys[1:]):
            for t in np.linspace(t0,t1,1 if v0==v1 else 16,endpoint=False):
                p=attachment(s*(v0[2]+(v1[2]-v0[2])*(t-t0)/(t1-t0)))
                path.append((t,p,elbow(p)))
        p=attachment(90)
        path.append((1,p,elbow(p)))
        def angles(vectors):
            angles=np.unwrap([math.atan2(y,x) for x,y in vectors])
            return [(t,[0,0,float(round(-s*math.degrees(a-angles[0]),5))]) for (t,_,_),a in zip(path,angles)]
        _,end,joint=path[0]
        upper=hinge('stayUpper'+side,'LandingGear',fork(anchor),angles([k-anchor for _,p,k in path]))
        lower=hinge('stayLower'+side,upper['name'],fork(joint),angles([
            np.array([np.dot(p-k,k-anchor), (p[1]-k[1])*(k[0]-anchor[0])-(p[0]-k[0])*(k[1]-anchor[1])])
            for _,p,k in path]))
        rod(upper,fork(anchor),fork(joint),.48,19)
        rod(lower,fork(joint),fork(end),.39,6)
        rod(upper,[s*joint[0],joint[1],25.42],[s*joint[0],joint[1],26.68],.61,7)
        rod(leg,[s*25.7,12,24.3],fork(end),.42,7)
        for y in [13,16.1,21.9]:
            cube(leg,[s*(25.57+(y-13.45)*.24),y,24.3],[2.61,.6,2.57],7)
        # The narrow guard is attached to the leg. Sweep its lower edge
        # aft, cant it outboard, and turn the lip just above the tyre.
        guard=bone('legShield'+side,leg['name'])
        def stripe(y,z1,offset=0):
            return (s*(29.12+.186*(25-y)+offset),y,z1)
        shape=[(25,17.8),(25,25.35),(11.4,29.5),(10.95,24.5),(12.25,23.1)]
        slab(guard,[stripe(y,k) for y,k in shape],(s,.186,0),.35,0,22,2)
        slab(guard,[stripe(y,k,w) for y,k,w in [(10.98,24.45,0),(11.4,29.49,0),
             (11.25,29.55,.91),(10.83,24.52,.91)]],(0,-1,.085),.21,1,2,3)
        for y,k in [(14.15,25.4),(21.85,23.5)]:
            rod(leg,[s*(25.57+(y-13.45)*.24),y,24.3],stripe(y,k,-.17),.31,7)
        rod(leg,[s*28.05,23.75,20.92],[s*28.05,23.75,27.6],.78,7)
        rod(leg,[s*25.4,14.1,24],[s*25.6,8.3,21.06],.27,19)
        rod(leg,[s*25.6,8.3,21.06],[s*25.9,5.2,23.77],.25,7)
        # A single swept wheel door on each side, with a recessed frame
        # and two short hinge barrels. Match the 15 degree belly slope.
        def bay(x,z1,h=0):
            return (s*x,13.81+.268*x+h,z1)
        # Hinge inboard of the wheel sweep. Keep the tank's centre spine
        # fixed so the doors open freely even with the centre tank fitted.
        slab(liner,[bay(x,k) for x,k in [(0,18.4),(4.83,18.4),(4.83,31.95),(0,31.95)]],
             (-s*.259,.966,0),.34,2,0,2)
        cover=hinge('mainCover'+side,'LandingGearDoor',bay(4.9,25),panel_keys(s*96))
        outline=[(4.88,18.47),(12.28,18.47),(14.55,20.12),(14.55,30.8),(13.16,31.9),(4.88,31.9)]
        slab(cover,[bay(*v) for v in outline],(-s*.259,.966,0),.38,22,0,2)
        inset=[(5.66,19.24),(12,19.24),(13.8,20.58),(13.8,30.26),(12.97,31.08),(5.66,31.08)]
        for i,v in enumerate(inset):
            rod(cover,bay(*v,.27),bay(*inset[i-1],.27),.116,19,5)
        for k in (19.8,30.38):
            rod(cover,bay(4.9,k-.9),bay(4.9,k+.9),.31,7)
            rod(cover,bay(4.95,k,.29),bay(7.08,k,.29),.23,20)
        # Bridge the outer end of each well. The flaps swing out under
        # the wing to leave the middle clear for the inward wheel arc.
        def cuff(x,z1):
            return (s*x,17.71+.49*(x-14.55),z1)
        door=hinge('mainDoor'+side,'LandingGearDoor',cuff(21.46,25.2),panel_keys(-s*57))
        slab(door,[cuff(x,k) for x,k in [(14.6,18.45),(21.49,18.45),(21.49,31.9),(14.6,31.9)]],
             (-s*.44,.898,0),.33,22,0,2)
        for edge in [[(12.28,18.42),(14.6,18.42),(14.6,20.14)],[(13.16,31.93),(14.6,30.8),(14.6,31.93)]]:
            slab(liner,[bay(*v) for v in edge],(-s*.259,.966,0),.36,2,0,2)
    return {k:dict(length=1,bones={name:dict(rotation={str(round(1-t if rev else t,3)):v for t,v in keys})
            for name,keys in motion.items()}) for k,rev in [('up',False),('down',True)]}

